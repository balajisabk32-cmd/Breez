const fs = require("node:fs");
const vm = require("node:vm");
const assert = require("node:assert/strict");
const path = require("node:path");

const html = fs.readFileSync(path.join(__dirname, "../app/src/main/assets/shake/index.html"), "utf8");
const scripts = [...html.matchAll(/<script>([\s\S]*?)<\/script>/g)].map(match => match[1]);
for (const script of scripts) new vm.Script(script);

const {
  ShakeCounter,
  HandMotion,
  MultiHandTracker,
  BlueInhalerDetector,
  CameraMotionEstimator,
} = vm.runInNewContext(
  scripts[0] + "\n;({ShakeCounter, HandMotion, MultiHandTracker, BlueInhalerDetector, CameraMotionEstimator})"
);

function makeHand(x, yNorm, palm = 0.18) {
  // Build realistic 21-landmark palm geometry around (x, yNorm).
  const pts = Array.from({ length: 21 }, () => ({ x, y: yNorm, z: 0 }));
  pts[0] = { x, y: yNorm + palm * 0.55, z: 0 };
  pts[5] = { x: x - palm * 0.3, y: yNorm - palm * 0.25, z: 0 };
  pts[9] = { x, y: yNorm - palm * 0.35, z: 0 };
  pts[13] = { x: x + palm * 0.25, y: yNorm - palm * 0.28, z: 0 };
  pts[17] = { x: x + palm * 0.45, y: yNorm - palm * 0.15, z: 0 };
  pts[4] = { x: x - palm * 0.45, y: yNorm + palm * 0.05, z: 0 };
  pts[8] = { x: x - palm * 0.28, y: yNorm - palm * 0.65, z: 0 };
  pts[12] = { x, y: yNorm - palm * 0.72, z: 0 };
  pts[16] = { x: x + palm * 0.25, y: yNorm - palm * 0.65, z: 0 };
  pts[20] = { x: x + palm * 0.45, y: yNorm - palm * 0.5, z: 0 };
  return pts;
}

function legacyHand(y) {
  return Array.from({ length: 21 }, () => ({ x: 0.4, y: y / 180 }));
}

function handed(label, score = 0.95) {
  return [{ categoryName: label, displayName: label, score }];
}

// 1. Legacy single-hand & ShakeCounter checks
function countLegacy(points) {
  const c = new ShakeCounter();
  points.forEach((y, i) => c.observe(y, i * 180));
  return c;
}
assert.equal(countLegacy([30, 31, 29, 32, 28, 30]).count, 0);
assert.equal(countLegacy([30, 40, 50, 60, 70]).count, 0);
assert.equal(countLegacy([30, 50, 30, 50, 30, 50]).count, 2);
assert.ok(Math.abs(countLegacy([30, 50, 30, 50, 30, 50]).duration - 0.72) < 1e-6);

const legacyMotion = new HandMotion();
for (let i = 0; i < 8; i++) legacyMotion.update(null, i * 100);
assert.equal(legacyMotion.counter.count, 0);
[30, 50, 30, 50, 30, 50].forEach((y, i) => legacyMotion.update(legacyHand(y), 900 + i * 120));
assert.equal(legacyMotion.counter.count, 2);
legacyMotion.update(null, 1800);
legacyMotion.update(legacyHand(30), 1900);
assert.equal(legacyMotion.counter.count, 2);

// Fingertip flexion while palm is still -> 0 shakes
const fingers = new MultiHandTracker();
for (let i = 0; i < 20; i++) {
  const lm = makeHand(0.35, 0.5);
  for (const j of [4, 8, 12, 16, 20]) lm[j].y += 0.1 * (i % 2);
  fingers.update([lm], i * 100, { handednesses: [handed("Left")] });
}
assert.equal(fingers.mainShakeCount, 0);

// 2. Scenario: Only left hand visible & shaking
{
  const tr = new MultiHandTracker();
  const ys = [0.35, 0.55, 0.35, 0.55, 0.35, 0.55];
  let snap;
  ys.forEach((y, i) => {
    snap = tr.update([makeHand(0.28, y)], i * 140, { handednesses: [handed("Left")] });
  });
  assert.equal(snap.tracks.length, 1);
  assert.equal(snap.tracks[0].handedness, "Left");
  assert.equal(snap.leftCount, 2);
  assert.equal(snap.rightCount, 0);
  assert.equal(snap.mainShakeCount, 2);
}

// 3. Scenario: Only right hand visible & shaking
{
  const tr = new MultiHandTracker();
  const ys = [0.4, 0.62, 0.4, 0.62, 0.4, 0.62];
  let snap;
  ys.forEach((y, i) => {
    snap = tr.update([makeHand(0.72, y)], i * 140, { handednesses: [handed("Right")] });
  });
  assert.equal(snap.tracks.length, 1);
  assert.equal(snap.tracks[0].handedness, "Right");
  assert.equal(snap.rightCount, 2);
  assert.equal(snap.leftCount, 0);
  assert.equal(snap.mainShakeCount, 2);
}

// 4 & 5. Scenario: Stationary hand enters FIRST, both visible, only LEFT shakes, and detection array order swaps
{
  const tr = new MultiHandTracker();
  // Right hand enters first alone and stays stationary for 3 frames.
  for (let i = 0; i < 3; i++) {
    tr.update([makeHand(0.75, 0.5)], i * 120, { handednesses: [handed("Right")] });
  }
  const shakeYs = [0.35, 0.56, 0.35, 0.56, 0.35, 0.56];
  let snap;
  shakeYs.forEach((y, i) => {
    const t = 400 + i * 130;
    const right = makeHand(0.75, 0.5 + (i % 2) * 0.004); // slight stationary jitter
    const left = makeHand(0.25, y);
    // Flip array order on odd frames to prove index independence.
    if (i % 2 === 0) {
      snap = tr.update([right, left], t, { handednesses: [handed("Right"), handed("Left")] });
    } else {
      snap = tr.update([left, right], t, { handednesses: [handed("Left"), handed("Right")] });
    }
  });
  const rightTrack = snap.tracks.find(t => t.handedness === "Right");
  const leftTrack = snap.tracks.find(t => t.handedness === "Left");
  assert.equal(rightTrack.id, "H1");
  assert.equal(leftTrack.id, "H2");
  assert.equal(rightTrack.shakeCount, 0);
  assert.equal(leftTrack.shakeCount, 2);
  assert.equal(snap.mainShakeCount, 2);
}

// 6. Scenario: Both hands visible, stationary left enters first, only RIGHT shakes
{
  const tr = new MultiHandTracker();
  for (let i = 0; i < 3; i++) {
    tr.update([makeHand(0.25, 0.52)], i * 120, { handednesses: [handed("Left")] });
  }
  let snap;
  [0.35, 0.58, 0.35, 0.58, 0.35, 0.58].forEach((y, i) => {
    const left = makeHand(0.25, 0.52);
    const right = makeHand(0.75, y);
    snap = tr.update(
      i % 2 === 0 ? [left, right] : [right, left],
      400 + i * 130,
      { handednesses: i % 2 === 0 ? [handed("Left"), handed("Right")] : [handed("Right"), handed("Left")] }
    );
  });
  assert.equal(snap.leftCount, 0);
  assert.equal(snap.rightCount, 2);
}

// 7. Scenario: Both hands stationary (with realistic landmark jitter + finger flexion)
{
  const tr = new MultiHandTracker();
  let snap;
  for (let i = 0; i < 20; i++) {
    const l = makeHand(0.25, 0.5 + (i % 2) * 0.008);
    const r = makeHand(0.75, 0.5 - (i % 2) * 0.008);
    l[8].y += 0.08 * (i % 2);
    r[8].y -= 0.08 * (i % 2);
    snap = tr.update([l, r], i * 100, { handednesses: [handed("Left"), handed("Right")] });
  }
  assert.equal(snap.leftCount, 0);
  assert.equal(snap.rightCount, 0);
  assert.equal(snap.mainShakeCount, 0);
}

// 8. Scenario: Both hands moving / shaking simultaneously
{
  const tr = new MultiHandTracker();
  let snap;
  [0.35, 0.57, 0.35, 0.57, 0.35, 0.57].forEach((y, i) => {
    const l = makeHand(0.25, y);
    const r = makeHand(0.75, 0.92 - y); // opposite phase simultaneously
    snap = tr.update([l, r], i * 130, { handednesses: [handed("Left"), handed("Right")] });
  });
  assert.equal(snap.leftCount, 2);
  assert.equal(snap.rightCount, 2);
}

// 9. Scenario (strict "Require blue inhaler" toggle on): inhaler association + hand switching
{
  const tr = new MultiHandTracker({ strictInhaler: true });
  const boxAt = (x, y) => ({ box: [x - 0.05, y - 0.08, x + 0.05, y + 0.06], score: 1.5 });
  let t = 0;

  // Phase A: Left (H1) holds inhaler and shakes 2 full cycles; Right (H2) is empty and ALSO shakes 2 cycles!
  const twoCycles = [0.35, 0.56, 0.35, 0.56, 0.35];
  let snap;
  for (let i = 0; i < twoCycles.length; i++) {
    t += 130;
    const y = twoCycles[i];
    snap = tr.update(
      [makeHand(0.25, y), makeHand(0.75, y)],
      t,
      { handednesses: [handed("Left"), handed("Right")], inhalerBoxes: [boxAt(0.25, y)] }
    );
  }
  assert.equal(snap.inhalerHandId, "H1");
  assert.equal(snap.leftCount, 2);
  assert.equal(snap.rightCount, 2);
  // Only H1 holds the inhaler -> mainShakeCount must be 2, NOT 4!
  assert.equal(snap.mainShakeCount, 2);

  // Phase B: Transfer inhaler from Left (H1) to Right (H2) across 3 frames.
  for (let i = 0; i < 3; i++) {
    t += 110;
    snap = tr.update(
      [makeHand(0.32, 0.38), makeHand(0.68, 0.42)],
      t,
      { handednesses: [handed("Left"), handed("Right")], inhalerBoxes: [boxAt(0.68, 0.42)] }
    );
  }
  assert.equal(snap.inhalerHandId, "H2");
  // Main count must NOT reset or duplicate during transfer!
  assert.equal(snap.mainShakeCount, 2);

  // Phase C: Right (H2) shakes inhaler 2 times while Left (H1, now empty) shakes 2 times!
  for (let i = 0; i < twoCycles.length; i++) {
    t += 130;
    const y = twoCycles[i];
    snap = tr.update(
      [makeHand(0.25, y), makeHand(0.75, y)],
      t,
      { handednesses: [handed("Left"), handed("Right")], inhalerBoxes: [boxAt(0.75, y)] }
    );
  }
  assert.equal(snap.leftCount, 4);
  assert.equal(snap.rightCount, 4);
  // Main count advances from 2 -> 4 (only H2's 2 new inhaler shakes counted!)
  assert.equal(snap.mainShakeCount, 4);
}

// 10. Scenario: One hand temporarily leaves (> 800 ms) and re-enters -> preserves ID and count, no phantom shake
{
  const tr = new MultiHandTracker();
  let t = 0;
  [0.35, 0.56, 0.35, 0.56, 0.35, 0.56].forEach(y => {
    t += 130;
    tr.update([makeHand(0.25, y), makeHand(0.75, 0.5)], t, { handednesses: [handed("Left"), handed("Right")] });
  });
  // Left disappears for 900 ms while Right stays visible.
  for (let i = 0; i < 6; i++) {
    t += 150;
    tr.update([makeHand(0.75, 0.5)], t, { handednesses: [handed("Right")] });
  }
  // Left re-enters at a different height (0.70 -> 0.40) -> should keep ID "H1" and count 2, no phantom jump!
  t += 150;
  let snap = tr.update([makeHand(0.75, 0.5), makeHand(0.28, 0.7)], t, { handednesses: [handed("Right"), handed("Left")] });
  t += 130;
  snap = tr.update([makeHand(0.28, 0.4), makeHand(0.75, 0.5)], t, { handednesses: [handed("Left"), handed("Right")] });
  const leftTrack = snap.tracks.find(trItem => trItem.handedness === "Left");
  assert.equal(leftTrack.id, "H1");
  assert.equal(leftTrack.shakeCount, 2);
}

// 11. Crossing hands & array order flips -> stable identities, 0 false shakes
{
  const tr = new MultiHandTracker();
  let snap;
  for (let i = 0; i < 12; i++) {
    const frac = i / 11;
    const lx = 0.25 + frac * 0.5;
    const rx = 0.75 - frac * 0.5;
    const l = makeHand(lx, 0.5);
    const r = makeHand(rx, 0.52);
    snap = tr.update(
      i % 2 === 0 ? [l, r] : [r, l],
      i * 90,
      { handednesses: i % 2 === 0 ? [handed("Left"), handed("Right")] : [handed("Right"), handed("Left")] }
    );
  }
  assert.equal(snap.tracks.length, 2);
  assert.equal(snap.leftCount, 0);
  assert.equal(snap.rightCount, 0);
}

// 12. Camera motion suppression -> world-stationary hand moving in pixels with camera gives 0 shakes
{
  const tr = new MultiHandTracker();
  let prevOffset = 0;
  let snap;
  [0, 0.15, 0, 0.15, 0, 0.15].forEach((offset, i) => {
    const camDy = offset - prevOffset;
    prevOffset = offset;
    snap = tr.update(
      [makeHand(0.3, 0.45 + offset)],
      i * 130,
      { handednesses: [handed("Left")], cameraMotion: { dx: 0, dy: camDy, unstable: false } }
    );
  });
  assert.equal(snap.leftCount, 0);
  assert.equal(snap.mainShakeCount, 0);
}

// 13. Smoke test for BlueInhalerDetector and CameraMotionEstimator on synthetic RGBA frames
{
  const w = 160, h = 120;
  const rgba = new Uint8ClampedArray(w * h * 4);
  for (let i = 0; i < rgba.length; i += 4) { rgba[i] = 225; rgba[i + 1] = 185; rgba[i + 2] = 145; rgba[i + 3] = 255; }
  // Draw an angled blue pMDI actuator + pale cap on warm background.
  for (let y = 30; y < 90; y++) {
    for (let x = 50; x < 110; x++) {
      const u = (x - 80) * 0.7 + (y - 60) * 0.7;
      const v = -(x - 80) * 0.7 + (y - 60) * 0.7;
      const p = (y * w + x) * 4;
      if (Math.abs(u) < 10 && v > -24 && v < 16) {
        rgba[p] = 25; rgba[p + 1] = 85; rgba[p + 2] = 210;
      } else if (Math.abs(u) < 8 && v >= 16 && v < 28) {
        rgba[p] = 235; rgba[p + 1] = 235; rgba[p + 2] = 235;
      }
    }
  }
  const det = new BlueInhalerDetector(320);
  const boxes = det.detect(rgba, w, h);
  assert.ok(boxes.length >= 1, "Expected synthetic blue inhaler detection");
  const [x1, y1, x2, y2] = boxes[0].box;
  assert.ok(x1 < 0.45 && x2 > 0.55 && y1 < 0.4 && y2 > 0.6);

  // Full solid blue wall/frame should be rejected by size/shape/SVM.
  const allBlue = new Uint8ClampedArray(w * h * 4);
  for (let i = 0; i < allBlue.length; i += 4) { allBlue[i] = 25; allBlue[i + 1] = 85; allBlue[i + 2] = 210; allBlue[i + 3] = 255; }
  assert.equal(det.detect(allBlue, w, h).length, 0);

  const est = new CameraMotionEstimator(80, 60);
  const frameA = new Uint8ClampedArray(80 * 60 * 4);
  const frameB = new Uint8ClampedArray(80 * 60 * 4);
  for (let y = 0; y < 60; y++) {
    for (let x = 0; x < 80; x++) {
      const valA = ((x * 17 + y * 31) % 255);
      const p = (y * 80 + x) * 4;
      frameA[p] = frameA[p + 1] = frameA[p + 2] = valA; frameA[p + 3] = 255;
      const sx = Math.max(0, x - 2), sy = Math.max(0, y - 2);
      const valB = ((sx * 17 + sy * 31) % 255);
      frameB[p] = frameB[p + 1] = frameB[p + 2] = valB; frameB[p + 3] = 255;
    }
  }
  est.estimate(frameA);
  const mot = est.estimate(frameB);
  assert.ok(mot.dy > 0.02, "Expected camera shift detection on shifted textured frame");
}

// ---------- Dual-hand regression scenarios (shared counter, no inhaler required) ----------
function makeFist(x, yNorm, palm = 0.16) {
  // Closed fist: fingertips curled back over the knuckles, compact bounding box.
  const pts = makeHand(x, yNorm, palm);
  pts[8] = { x: x - palm * 0.25, y: yNorm - palm * 0.05, z: 0 };
  pts[12] = { x, y: yNorm - palm * 0.08, z: 0 };
  pts[16] = { x: x + palm * 0.22, y: yNorm - palm * 0.05, z: 0 };
  pts[20] = { x: x + palm * 0.38, y: yNorm, z: 0 };
  pts[4] = { x: x - palm * 0.15, y: yNorm + palm * 0.05, z: 0 };
  return pts;
}
const SHAKE = [0.35, 0.56, 0.35, 0.56, 0.35]; // two complete cycles at 130 ms per frame
const hL = handed("Left"), hR = handed("Right");
const byId = (snap, id) => snap.tracks.find(tr => tr.id === id);

// S1: first hand enters and stays still; second hand enters later and shakes -> shared counter increments.
{
  const tr = new MultiHandTracker();
  let t = 0, snap;
  for (let i = 0; i < 6; i++) snap = tr.update([makeHand(0.25, 0.5)], (t += 100), { handednesses: [hL], inhalerBoxes: [] });
  assert.equal(snap.tracks.length, 1);
  for (const y of SHAKE) {
    snap = tr.update([makeHand(0.25, 0.5), makeHand(0.75, y)], (t += 130), { handednesses: [hL, hR], inhalerBoxes: [] });
  }
  assert.equal(snap.tracks.filter(x => x.active).length, 2);
  assert.equal(byId(snap, "H1").shakeCount, 0);
  assert.equal(byId(snap, "H2").shakeCount, 2);
  assert.equal(snap.mainShakeCount, 2, "S1 second hand must drive the shared counter");
}

// S2 + S3 + S4: both visible; only first shakes, then only second (with swapped detection order), then alternate.
{
  const tr = new MultiHandTracker();
  let t = 0, snap;
  const step = (ly, ry, swap) => {
    const hands = [makeHand(0.25, ly), makeHand(0.75, ry)];
    const hs = [hL, hR];
    snap = tr.update(swap ? hands.reverse() : hands, (t += 130), { handednesses: swap ? hs.reverse() : hs, inhalerBoxes: [] });
  };
  for (let i = 0; i < 3; i++) step(0.35, 0.35, false);
  const leftId = snap.tracks.find(x => x.handedness === "Left").id;
  const rightId = snap.tracks.find(x => x.handedness === "Right").id;
  SHAKE.forEach((y, i) => step(y, 0.35, i % 2 === 1));
  assert.equal(snap.mainShakeCount, 2, "S2 only first hand shakes");
  assert.equal(byId(snap, rightId).shakeCount, 0);
  SHAKE.forEach((y, i) => step(0.35, y, i % 2 === 0));
  assert.equal(snap.mainShakeCount, 4, "S3 only second hand shakes");
  assert.equal(byId(snap, leftId).shakeCount, 2);
  assert.equal(byId(snap, rightId).shakeCount, 2);
  for (let round = 0; round < 2; round++) {
    SHAKE.forEach(y => step(y, 0.35, false));
    SHAKE.forEach(y => step(0.35, y, true));
  }
  assert.equal(snap.mainShakeCount, 12, "S4 alternating hands keeps counting without reset");
  assert.equal(snap.tracks.length, 2, "identities stay stable when detection order changes");
  assert.equal(byId(snap, leftId).handedness, "Left");
  assert.equal(byId(snap, rightId).handedness, "Right");
  // Per-hand state is independent.
  assert.ok(byId(snap, leftId).lastShakeMs < byId(snap, rightId).lastShakeMs);
  assert.ok(byId(snap, leftId).history.every(p => p.x < 0.5));
  assert.ok(byId(snap, rightId).history.every(p => p.x > 0.5));
}

// S5: both hands stationary with jitter and a false blue box near one hand -> no increment.
{
  const tr = new MultiHandTracker();
  let snap;
  for (let i = 0; i < 30; i++) {
    const j = (i % 2) * 0.01;
    snap = tr.update([makeHand(0.25, 0.5 + j), makeHand(0.75, 0.5 - j)], i * 66, {
      handednesses: [hL, hR], inhalerBoxes: [{ box: [0.2, 0.45, 0.3, 0.58], score: 0.5 }],
    });
  }
  assert.equal(snap.mainShakeCount, 0, "S5 stationary hands must not count");
}

// A false blue box near one hand must not stop the other hand from counting (strict toggle off).
{
  const tr = new MultiHandTracker();
  let t = 0, snap;
  for (const y of SHAKE) {
    snap = tr.update([makeHand(0.25, 0.5), makeHand(0.75, y)], (t += 130), {
      handednesses: [hL, hR], inhalerBoxes: [{ box: [0.2, 0.45, 0.3, 0.58], score: 0.5 }],
    });
  }
  assert.equal(snap.inhalerHandId, "H1");
  assert.equal(snap.mainShakeCount, 2, "auto blue-box association must not gate the shared counter");
  // After the box disappears for longer than the grace period, counting still works.
  for (let i = 0; i < 15; i++) snap = tr.update([makeHand(0.25, 0.5), makeHand(0.75, 0.5)], (t += 130), { handednesses: [hL, hR], inhalerBoxes: [] });
  for (const y of SHAKE) snap = tr.update([makeHand(0.25, 0.5), makeHand(0.75, y)], (t += 130), { handednesses: [hL, hR], inhalerBoxes: [] });
  assert.equal(snap.mainShakeCount, 4);
}

// S6: one hand leaves the frame and returns elsewhere -> same identity, no false increment, then counts again.
{
  const tr = new MultiHandTracker();
  let t = 0, snap;
  for (let i = 0; i < 4; i++) snap = tr.update([makeHand(0.25, 0.5), makeHand(0.75, 0.38)], (t += 100), { handednesses: [hL, hR], inhalerBoxes: [] });
  const rightId = snap.tracks.find(x => x.handedness === "Right").id;
  for (let i = 0; i < 10; i++) snap = tr.update([makeHand(0.25, 0.5)], (t += 100), { handednesses: [hL], inhalerBoxes: [] });
  assert.equal(byId(snap, rightId).active, false);
  // Returns lower in the frame, then goes back up once: must not form a shake.
  snap = tr.update([makeHand(0.25, 0.5), makeHand(0.78, 0.6)], (t += 100), { handednesses: [hL, hR], inhalerBoxes: [] });
  snap = tr.update([makeHand(0.25, 0.5), makeHand(0.78, 0.5)], (t += 100), { handednesses: [hL, hR], inhalerBoxes: [] });
  snap = tr.update([makeHand(0.25, 0.5), makeHand(0.78, 0.5)], (t += 100), { handednesses: [hL, hR], inhalerBoxes: [] });
  assert.equal(byId(snap, rightId).active, true, "S6 returning hand recovers its identity");
  assert.equal(snap.tracks.length, 2);
  assert.equal(snap.mainShakeCount, 0, "S6 re-entry must not count");
  assert.equal(byId(snap, rightId).history[0].t > t - 1000, true, "trail restarts after a gap");
  for (const y of SHAKE) snap = tr.update([makeHand(0.25, 0.5), makeHand(0.78, y)], (t += 130), { handednesses: [hL, hR], inhalerBoxes: [] });
  assert.equal(snap.mainShakeCount, 2);
}

// S7: both hands as closed fists are tracked separately and either fist can shake.
{
  const tr = new MultiHandTracker();
  let t = 0, snap;
  for (let i = 0; i < 3; i++) snap = tr.update([makeFist(0.28, 0.35), makeFist(0.72, 0.35)], (t += 130), { handednesses: [hL, hR], inhalerBoxes: [] });
  assert.equal(snap.tracks.filter(x => x.active).length, 2, "S7 two fists -> two tracks");
  for (const y of SHAKE) snap = tr.update([makeFist(0.28, y), makeFist(0.72, 0.35)], (t += 130), { handednesses: [hL, hR], inhalerBoxes: [] });
  for (const y of SHAKE) snap = tr.update([makeFist(0.28, 0.35), makeFist(0.72, y)], (t += 130), { handednesses: [hL, hR], inhalerBoxes: [] });
  assert.equal(snap.mainShakeCount, 4);
}

// Duplicate detections of one physical hand collapse to one track and do not block the real second hand.
{
  const tr = new MultiHandTracker();
  const a = makeHand(0.3, 0.5), dup = makeHand(0.305, 0.505);
  let snap = tr.update([a, dup], 0, { handednesses: [hL, handed("Left", 0.7)], inhalerBoxes: [] });
  assert.equal(snap.tracks.length, 1);
  assert.equal(snap.duplicatesDropped, 1);
  snap = tr.update([makeHand(0.3, 0.5), makeHand(0.7, 0.5)], 100, { handednesses: [hL, hR], inhalerBoxes: [] });
  assert.equal(snap.tracks.filter(x => x.active).length, 2);
  assert.equal(snap.duplicatesDropped, 0);
}

// Identity flip between vertically separated hands on one track must not count as a shake.
{
  const tr = new MultiHandTracker();
  let snap;
  [0.3, 0.75, 0.3, 0.75, 0.3, 0.75].forEach((y, i) => {
    snap = tr.update([makeHand(0.5, y)], i * 130, { handednesses: [{ categoryName: "Unknown", score: 0 }], inhalerBoxes: [] });
  });
  assert.equal(snap.mainShakeCount, 0);
}

// A smooth sinusoidal shake counts once per full cycle (no double count from the end of the return stroke).
for (const [hz, fps] of [[2.2, 30], [3, 24], [1.5, 15]]) {
  const tr = new MultiHandTracker();
  let snap;
  const seconds = 4;
  for (let k = 0; k <= seconds * fps; k++) {
    const t = (k * 1000) / fps;
    const y = 0.5 + 0.12 * Math.sin(2 * Math.PI * hz * (t / 1000));
    snap = tr.update([makeHand(0.7, y)], t, { handednesses: [hR], inhalerBoxes: [] });
  }
  const cycles = hz * seconds;
  assert.ok(snap.mainShakeCount >= Math.floor(cycles) - 1 && snap.mainShakeCount <= Math.ceil(cycles),
    `${hz} Hz @ ${fps} fps: expected ~${cycles} shakes, got ${snap.mainShakeCount}`);
}

// ---------- Shake-ACTION detection (priority: detect shaking at any speed, no false positives) ----------
{
  let seed = 11;
  const rnd = () => (seed = (seed * 16807) % 2147483647) / 2147483647;
  const noise = sd => { let u = 0; for (let k = 0; k < 6; k++) u += rnd(); return (u - 3) * sd * Math.sqrt(2); };
  const jitterHand = (x, y, sd) => makeHand(x + noise(sd), y + noise(sd)).map(p => ({ x: p.x + noise(sd), y: p.y + noise(sd), z: 0 }));
  // Returns { detectedAt (ms from motion start or null), ever, count, snap }
  function simulate({ hz = 0, amp = 0, fps = 30, seconds = 1.5, sd = 0.003, drop = 0, pre = 0.5, hands = 1, shaker = 0, yFn = null }) {
    const tr = new MultiHandTracker();
    let snap, detectedAt = null, ever = false;
    const n = Math.round((pre + seconds) * fps);
    for (let k = 0; k <= n; k++) {
      const t = 1000 + (k * 1000) / fps, ts = k / fps - pre;
      const moving = ts >= 0;
      const y = yFn ? yFn(ts) : 0.5 + (moving ? (amp / 2) * Math.sin(2 * Math.PI * hz * ts) : 0);
      const list = [], hs = [];
      for (let hIdx = 0; hIdx < hands; hIdx++) {
        const sh = typeof shaker === 'function' ? shaker(ts) : shaker;
        list.push(jitterHand(hIdx ? 0.75 : 0.25, hIdx === sh ? y : 0.5, sd));
        hs.push(handed(hIdx ? "Right" : "Left"));
      }
      if (drop && moving && rnd() < drop) snap = tr.update([], t, { handednesses: [], inhalerBoxes: [] });
      else snap = tr.update(list, t, { handednesses: hs, inhalerBoxes: [] });
      if (snap.shakingDetected) { ever = true; if (detectedAt === null) detectedAt = Math.round(ts * 1000); }
    }
    return { detectedAt, ever, count: snap.mainShakeCount, snap };
  }

  // Slow, normal, fast and very fast shaking at 30 fps and 15 fps.
  for (const fps of [30, 15]) {
    for (const [hz, amp, maxLatency] of [[1.2, 0.22, 1400], [2.5, 0.16, 800], [5, 0.1, 500], [8, 0.07, 450], [10, 0.05, 450]]) {
      if (hz * 2 > fps) continue; // above Nyquist the camera cannot represent the motion
      const r = simulate({ hz, amp, fps });
      assert.ok(r.ever, `${hz} Hz amp ${amp} @ ${fps} fps not detected`);
      assert.ok(r.detectedAt <= maxLatency, `${hz} Hz @ ${fps} fps detected late: ${r.detectedAt} ms`);
    }
  }
  // Small-amplitude shaking (~3% of frame height ≈ 0.17 palm).
  assert.ok(simulate({ hz: 5, amp: 0.03 }).ever, "small 5 Hz shake");
  assert.ok(simulate({ hz: 8, amp: 0.03 }).ever, "small 8 Hz shake");
  // Short-duration shaking: 0.4 s burst at 6 Hz, then still.
  {
    const r = simulate({ seconds: 1.5, yFn: ts => 0.5 + (ts >= 0 && ts < 0.4 ? 0.04 * Math.sin(2 * Math.PI * 6 * ts) : 0) });
    assert.ok(r.ever && r.detectedAt <= 400, "short burst detected");
    assert.equal(r.snap.shakingDetected, false, "state clears after the burst + hold");
  }
  // Brief tracking losses during fast shaking (20% dropped frames) still detect and never over-count.
  {
    const r = simulate({ hz: 6, amp: 0.08, drop: 0.2, seconds: 2 });
    assert.ok(r.ever, "detects through dropouts");
    assert.ok(r.count <= 12, "dropouts must not inflate the count");
  }
  // Alternating shaking between both hands: each hand's own state flips, combined state stays on.
  {
    const r = simulate({ hz: 4, amp: 0.12, hands: 2, seconds: 3, shaker: ts => (ts < 1.5 ? 0 : 1) });
    assert.ok(r.ever);
    const L = r.snap.tracks.find(x => x.handedness === "Left"), R = r.snap.tracks.find(x => x.handedness === "Right");
    assert.equal(R.shaking, true, "second hand shaking at the end");
    assert.equal(L.shaking, false, "first hand no longer shaking");
    assert.ok(L.shakeCount > 0 && R.shakeCount > 0);
    assert.equal(r.snap.tracks.length, 2, "dual-hand identities unchanged");
  }
  // Combined state while one hand shakes and the other is still.
  {
    const r = simulate({ hz: 5, amp: 0.1, hands: 2, shaker: 1 });
    assert.equal(r.snap.shakingDetected, true);
    assert.equal(r.snap.tracks.find(x => x.handedness === "Left").shaking, false);
  }

  // ---- False positives ----
  const never = (name, opts) => { const r = simulate(opts); assert.equal(r.ever, false, `${name}: false shaking`); assert.equal(r.count, 0, `${name}: false count`); };
  never("stationary + jitter", { seconds: 6, sd: 0.004 });
  never("heavy tracking jitter", { seconds: 6, sd: 0.007 });
  never("natural tremor 9 Hz", { seconds: 6, yFn: ts => 0.5 + 0.003 * Math.sin(2 * Math.PI * 9 * ts) });
  never("single slow raise", { seconds: 3, yFn: ts => 0.6 - 0.25 * clampT(ts / 0.8) });
  never("quick raise then lower once", { seconds: 2, yFn: ts => 0.6 - 0.3 * (ts < 0 ? 0 : ts < 0.3 ? ts / 0.3 : ts < 0.6 ? 1 - (ts - 0.3) / 0.3 : 0) });
  never("raise and hold, then lower and hold", { seconds: 4, yFn: ts => ts < 0 ? 0.6 : ts < 0.4 ? 0.6 - 0.25 * ts / 0.4 : ts < 2 ? 0.35 : ts < 2.4 ? 0.35 + 0.25 * (ts - 2) / 0.4 : 0.6 });
  never("slow drifting", { seconds: 6, yFn: ts => 0.5 + 0.06 * Math.sin(2 * Math.PI * 0.3 * ts) });
  function clampT(v) { return v < 0 ? 0 : v > 1 ? 1 : v; }
  // Finger-only movement (fingers open/close at 3 Hz, palm still).
  {
    const tr = new MultiHandTracker();
    let snap, ever = false;
    for (let k = 0; k < 180; k++) {
      const h = makeHand(0.5, 0.5), c = (Math.sin(2 * Math.PI * 3 * k / 30) + 1) / 2;
      for (const j of [4, 8, 12, 16, 20]) h[j].y += 0.13 * c;
      for (const j of [5, 9, 13, 17]) h[j].y += 0.01 * c;
      snap = tr.update([h], k * 33.3, { handednesses: [hR], inhalerBoxes: [] });
      ever = ever || snap.shakingDetected;
    }
    assert.equal(ever, false, "finger movement alone");
    assert.equal(snap.mainShakeCount, 0);
  }
  // Horizontal side-to-side waving is not an up/down shake.
  {
    const tr = new MultiHandTracker();
    let ever = false, snap;
    for (let k = 0; k < 90; k++) {
      snap = tr.update([makeHand(0.5 + 0.08 * Math.sin(2 * Math.PI * 3 * k / 30), 0.5)], k * 33.3, { handednesses: [hR], inhalerBoxes: [] });
      ever = ever || snap.shakingDetected;
    }
    assert.equal(ever, false, "horizontal wave");
  }
  // Sudden identity changes: a single track bouncing between two far-apart hands is not shaking.
  {
    const tr = new MultiHandTracker();
    let ever = false, snap;
    for (let k = 0; k < 40; k++) {
      snap = tr.update([makeHand(0.5, k % 2 ? 0.25 : 0.8)], k * 33.3, { handednesses: [{ categoryName: "Unknown", score: 0 }], inhalerBoxes: [] });
      ever = ever || snap.shakingDetected;
    }
    assert.equal(ever, false, "identity flip");
    assert.equal(snap.mainShakeCount, 0);
  }
}

console.log("Passed all shake-action detection (speed/amplitude/false-positive), dual-hand S1-S7 regression, tracking, shake, handedness, reappearance, crossing, camera-motion, and inhaler-association tests.");
