const assert = require('node:assert/strict');
const cfg = require('./config.js');
const flow = require('./vision_flow.js')();
const engine = require('./breathing.js')(cfg, flow);

function makeSeededRng(seed = 42) {
  let s = seed | 0;
  return () => {
    s = (s + 0x6d2b79f5) | 0;
    let t = Math.imul(s ^ (s >>> 15), 1 | s);
    t = (t + Math.imul(t ^ (t >>> 7), 61 | t)) ^ t;
    return ((t ^ (t >>> 14)) >>> 0) / 4294967296;
  };
}

// Multi-scale value noise matching SyntheticScene.kt (coarse 11 px + fine 3 px fabric weave).
function makeTexturedPlane(seed = 7) {
  const S = 512;
  const plane = new Float32Array(S * S);
  const rng = makeSeededRng(seed);
  const layers = [[11, 30], [3, 16]];
  for (const [cell, amp] of layers) {
    const gw = Math.ceil(S / cell) + 2;
    const grid = new Float32Array(gw * gw);
    for (let i = 0; i < grid.length; i++) grid[i] = (rng() * 2 - 1) * amp;
    for (let y = 0; y < S; y++) {
      const gy = y / cell;
      const y0 = gy | 0, fy = gy - y0;
      const row = y * S;
      for (let x = 0; x < S; x++) {
        const gx = x / cell;
        const x0 = gx | 0, fx = gx - x0;
        const gi = y0 * gw + x0;
        const a = grid[gi], b = grid[gi + 1], c = grid[gi + gw], d = grid[gi + gw + 1];
        plane[row + x] += a + (b - a) * fx + (c - a) * fy + (a - b - c + d) * fx * fy;
      }
    }
  }
  return (x, y, base = 128) => {
    const wx = ((x + 128) % (S - 2) + (S - 2)) % (S - 2);
    const wy = ((y + 128) % (S - 2) + (S - 2)) % (S - 2);
    const x0 = wx | 0, y0 = wy | 0;
    const fx = wx - x0, fy = wy - y0;
    const i = y0 * S + x0;
    const a = plane[i], b = plane[i + 1], c = plane[i + S], d = plane[i + S + 1];
    const val = base + a + (b - a) * fx + (c - a) * fy + (a - b - c + d) * fx * fy;
    return val < 0 ? 0 : val > 255 ? 255 : Math.round(val);
  };
}

function renderSceneFrame(w, h, genBg, genTorso, opts) {
  const {
    camDx = 0, camDy = 0, torsoDy = 0,
    torsoLuma = 135, torsoContrastScale = 1,
    personRect = { left: 95, top: 35, right: 225, bottom: 239 }
  } = opts;
  const img = new Uint8Array(w * h);
  for (let y = 0; y < h; y++) {
    const row = y * w;
    for (let x = 0; x < w; x++) {
      const inPerson = x >= personRect.left && x <= personRect.right && y >= personRect.top && y <= personRect.bottom;
      if (inPerson) {
        const val = genTorso(x - camDx, y - camDy - torsoDy, 128) - 128;
        const scaled = torsoLuma + (val * torsoContrastScale);
        img[row + x] = scaled < 0 ? 0 : scaled > 255 ? 255 : Math.round(scaled);
      } else {
        img[row + x] = genBg(x - camDx, y - camDy, 125);
      }
    }
  }
  return img;
}

function makeSyntheticPose(tMs, cx = 160, sy = 88, sw = 96) {
  const lm = new Array(33).fill(null);
  lm[0] = { x: cx, y: sy - 42, visibility: 0.95 };
  lm[1] = { x: cx - 8, y: sy - 46, visibility: 0.95 };
  lm[2] = { x: cx + 8, y: sy - 46, visibility: 0.95 };
  lm[11] = { x: cx - sw / 2, y: sy, visibility: 0.96 };
  lm[12] = { x: cx + sw / 2, y: sy, visibility: 0.96 };
  lm[23] = { x: cx - sw * 0.42, y: sy + sw * 1.1, visibility: 0.92 };
  lm[24] = { x: cx + sw * 0.42, y: sy + sw * 1.1, visibility: 0.92 };
  return { tMs, landmarks: lm, mask: null };
}

function makeAnalyticGen(seed = 11) {
  const rng = makeSeededRng(seed);
  const terms = [];
  for (let i = 0; i < 20; i++) {
    terms.push({
      fx: 0.08 + rng() * 0.25,
      fy: 0.08 + rng() * 0.25,
      ph: rng() * Math.PI * 2,
      amp: 6 + rng() * 9
    });
  }
  return (x, y, base = 128) => {
    let v = base;
    for (let i = 0; i < terms.length; i++) {
      const t = terms[i];
      v += t.amp * Math.sin(x * t.fx + y * t.fy + t.ph);
    }
    return v < 0 ? 0 : v > 255 ? 255 : Math.round(v);
  };
}

{
  const a = new engine.BreathAnalyzer();
  const push = (t, y, valid) => a.push(t, y, { valid, noiseSigma: 0.1, fps: 10 });
  for (let t = 0; t < 30000; t += 100) push(t, 6 * Math.sin(2 * Math.PI * t / 4000), true);
  assert.ok(a.rate(30000).bpm > 0);
  const count = a.breathCount;
  for (let t = 30000; t <= 32000; t += 100) push(t, 0, false);
  assert.equal(a.rate(32000).bpm, null, 'stale rate after lost signal');
  push(32100, 20, true);
  assert.equal(a.phaseAt(32100), engine.Phase.ACQUIRING);
  assert.equal(a.breathCount, count);
  for (let t = 32200; t <= 62000; t += 100) push(t, 20 + 6 * Math.sin(2 * Math.PI * t / 3000), true);
  assert.ok(Math.abs(a.rate(62000).bpm - 20) < 1);
}

// Start from a clean chest, then move and settle again at 10 fps.
{
  const detector = new engine.BreathingDetector();
  const update = (t, moving = false) => {
    detector.tracker.update = () => ({
      roi: {}, measured: true, points: 60, luma: 120, contrast: 30, occluded: 0,
      cameraSpeed: 0, bodySpeedY: moving ? 200 : 0, bodySpeedX: 0, rejected: 0,
      poseAgeMs: 0, poseVisibility: 1, cameraCompensated: true,
      noiseSigma: moving ? 1 : 0.02, dy: 0, chestPts: [], rejectedPts: [], bgPts: []
    });
    return detector.update(null, 320, 240, t, null);
  };
  let obs;
  for (let t = 0; t <= 1800; t += 100) obs = update(t);
  assert.equal(obs.phase, engine.Phase.PAUSE);
  for (let t = 1900; t <= 3200; t += 100) assert.equal(update(t, true).certain, false);
  for (let t = 3300; t <= 5500; t += 100) obs = update(t);
  assert.equal(obs.phase, engine.Phase.PAUSE);
  assert.equal(obs.breathCount, 0);
}

console.log('1. Testing Shi-Tomasi + subpixel forward-backward LK...');
{
  const w = 160, h = 120;
  const gen = makeAnalyticGen(11);
  const f1 = new Uint8Array(w * h);
  const f2 = new Uint8Array(w * h);
  const shiftY = -1.35;
  const shiftX = 0.65;
  for (let y = 0; y < h; y++) {
    for (let x = 0; x < w; x++) {
      f1[y * w + x] = gen(x, y);
      f2[y * w + x] = gen(x - shiftX, y - shiftY);
    }
  }
  const mask = new Uint8Array(w * h).fill(1);
  const pts = flow.goodFeaturesToTrack(f1, w, h, mask, 40, 0.005, 8);
  assert.ok(pts.length >= 20, `expected >= 10 corners, got ${pts.length / 2}`);
  const p1 = flow.buildPyramid(f1, w, h, 2);
  const p2 = flow.buildPyramid(f2, w, h, 2);
  const tr = flow.trackForwardBackward(p1, p2, pts, 15, 0.6);
  const n = tr.from.length >> 1;
  assert.ok(n >= 10, `expected >= 10 tracked corners, got ${n}`);
  let errSum = 0;
  for (let i = 0; i < n; i++) {
    const dx = tr.to[2 * i] - tr.from[2 * i];
    const dy = tr.to[2 * i + 1] - tr.from[2 * i + 1];
    errSum += Math.hypot(dx - shiftX, dy - shiftY);
  }
  const meanErr = errSum / n;
  console.log(`   tracked=${n} points, mean subpixel LK error=${meanErr.toFixed(4)} px`);
  assert.ok(meanErr < 0.12, `subpixel error too high: ${meanErr}`);
}

console.log('2. Testing RANSAC 2D similarity with 25% gross outliers...');
{
  const trueDx = 2.4, trueDy = -1.7;
  const from = [], to = [];
  const rng = makeSeededRng(99);
  for (let i = 0; i < 32; i++) {
    const x = 20 + rng() * 280;
    const y = 20 + rng() * 200;
    from.push(x, y);
    if (i < 8) to.push(x + 25, y - 30);
    else to.push(x + trueDx, y + trueDy);
  }
  const fit = flow.estimateAffinePartial2D(new Float32Array(from), new Float32Array(to), 1.0, 8);
  assert.ok(fit, 'expected RANSAC fit to succeed');
  assert.ok(fit.inliers >= 24, `expected >=24 inliers, got ${fit.inliers}`);
  assert.ok(Math.abs(fit.matrix[2] - trueDx) < 0.05 && Math.abs(fit.matrix[5] - trueDy) < 0.05);
  console.log(`   inliers=${fit.inliers}/32, tx=${fit.matrix[2].toFixed(3)}, ty=${fit.matrix[5].toFixed(3)}`);
}

console.log('3. Testing end-to-end normal breathing scenario (15 bpm)...');
{
  const w = 320, h = 240;
  const genBg = makeTexturedPlane(3);
  const genTorso = makeTexturedPlane(17);
  const detector = new engine.BreathingDetector();
  const fps = 15;
  const durationMs = 62000;
  let lastObs = null;
  const phasesSeen = new Set();
  for (let t = 0; t <= durationMs; t += Math.round(1000 / fps)) {
    const rise = 2.8 * (1 - Math.cos(2 * Math.PI * (t / 4000))) / 2;
    const frame = renderSceneFrame(w, h, genBg, genTorso, { torsoDy: -rise });
    lastObs = detector.update(frame, w, h, t, makeSyntheticPose(t), []);
    phasesSeen.add(lastObs.phase);
  }
  console.log(`   counted=${lastObs.breathCount} breaths, bpm=${lastObs.breathsPerMinute?.toFixed(2)}, phases=${Array.from(phasesSeen).join(',')}`);
  assert.ok(lastObs.breathCount >= 12 && lastObs.breathCount <= 15, `unexpected breath count ${lastObs.breathCount}`);
  assert.ok(lastObs.breathsPerMinute != null && Math.abs(lastObs.breathsPerMinute - 15) < 1.5, `unexpected bpm ${lastObs.breathsPerMinute}`);
  assert.ok(phasesSeen.has('Inhalation') && phasesSeen.has('Exhalation'));
}

console.log('4. Testing 15s breath-hold scenario...');
{
  const w = 320, h = 240;
  const genBg = makeTexturedPlane(21);
  const genTorso = makeTexturedPlane(31);
  const detector = new engine.BreathingDetector();
  const fps = 15;
  const holdStart = 20000;
  const holdEnd = 35000;
  const cyclesDuringHold = [];
  let noMovementDuringHold = 0;
  let holdFrames = 0;
  let lastObs = null;
  for (let t = 0; t <= 51000; t += Math.round(1000 / fps)) {
    let rise = 0;
    if (t < holdStart) rise = 2.6 * (1 - Math.cos(2 * Math.PI * (t / 4000))) / 2;
    else if (t < holdEnd) rise = 0;
    else rise = 2.6 * (1 - Math.cos(2 * Math.PI * ((t - holdEnd) / 4000))) / 2;

    const frame = renderSceneFrame(w, h, genBg, genTorso, { torsoDy: -rise });
    const obs = detector.update(frame, w, h, t, makeSyntheticPose(t), []);
    lastObs = obs;
    for (const ev of obs.events) {
      if (ev.type === 'CYCLE' && ev.endMs >= holdStart + 1000 && ev.endMs < holdEnd) {
        cyclesDuringHold.push(ev);
      }
    }
    if (t >= holdStart + 6500 && t <= holdEnd) {
      holdFrames++;
      if (obs.phase === 'No detectable movement') noMovementDuringHold++;
    }
  }
  console.log(`   totalCounted=${lastObs.breathCount}, cyclesInsideHold=${cyclesDuringHold.length}, noMovementInLateHold=${noMovementDuringHold}/${holdFrames}`);
  assert.equal(cyclesDuringHold.length, 0, 'expected zero cycles confirmed inside the hold');
  assert.ok(noMovementDuringHold >= holdFrames * 0.7, 'expected No detectable movement during late breath-hold');
}

console.log('5. Testing camera tremor subtraction during breathing...');
{
  const w = 320, h = 240;
  const genBg = makeTexturedPlane(51);
  const genTorso = makeTexturedPlane(61);
  const detector = new engine.BreathingDetector();
  const fps = 15;
  let lastObs = null;
  for (let t = 0; t <= 42000; t += Math.round(1000 / fps)) {
    const rise = 2.8 * (1 - Math.cos(2 * Math.PI * (t / 4000))) / 2;
    const camDx = 1.6 * Math.sin(t / 350);
    const camDy = 1.8 * Math.cos(t / 290);
    const frame = renderSceneFrame(w, h, genBg, genTorso, { camDx, camDy, torsoDy: -rise });
    lastObs = detector.update(frame, w, h, t, makeSyntheticPose(t, 160 + camDx, 88 + camDy), []);
  }
  console.log(`   camera-tremor counted=${lastObs.breathCount}, bpm=${lastObs.breathsPerMinute?.toFixed(2)}`);
  assert.ok(lastObs.breathCount >= 8 && lastObs.breathCount <= 10, `camera tremor broke count: ${lastObs.breathCount}`);
}

console.log('6. Testing dark frame and plain low-texture shirt rejection...');
{
  const w = 320, h = 240;
  const genBg = makeTexturedPlane(71);
  const genTorso = makeTexturedPlane(81);
  const detectorDark = new engine.BreathingDetector();
  let darkObs = null;
  for (let t = 0; t <= 8000; t += 100) {
    const frame = renderSceneFrame(w, h, genBg, genTorso, { torsoLuma: 15, torsoContrastScale: 0.2 });
    darkObs = detectorDark.update(frame, w, h, t, makeSyntheticPose(t), []);
  }
  assert.equal(darkObs.phase, 'Uncertain');
  assert.equal(darkObs.reason, 'Too dark');
  assert.equal(darkObs.breathCount, 0);

  const detectorPlain = new engine.BreathingDetector();
  let plainObs = null;
  for (let t = 0; t <= 8000; t += 100) {
    const frame = renderSceneFrame(w, h, genBg, genTorso, { torsoLuma: 130, torsoContrastScale: 0 });
    plainObs = detectorPlain.update(frame, w, h, t, makeSyntheticPose(t), []);
  }
  assert.equal(plainObs.phase, 'Uncertain');
  assert.equal(plainObs.breathCount, 0);
  console.log(`   dark=${darkObs.reason}, plain=${plainObs.reason}`);
}

// A posture change alone must not count as a breath.
{
  const d = new engine.BreathingDetector();
  const frame = renderSceneFrame(320, 240, makeTexturedPlane(8), makeTexturedPlane(10), {});
  let obs;
  for (let t = 0; t <= 6000; t += 100) {
    const pose = makeSyntheticPose(t);
    if (t >= 2000) {
      pose.landmarks[11].y -= 18;
      pose.landmarks[12].y += 18;
    }
    obs = d.update(frame, 320, 240, t, pose, []);
    if (t === 2000) assert.equal(obs.reason, 'Adjusting to shoulder tilt');
  }
  assert.equal(obs.breathCount, 0);
  assert.equal(obs.certain, true);
}

// Roll the shoulder line and translate the texture along its normal.
for (const angle of [-40, 25]) {
  const a = angle * Math.PI / 180, c = Math.cos(a), sn = Math.sin(a);
  const bg = makeTexturedPlane(11), fabric = makeTexturedPlane(13);
  const d = new engine.BreathingDetector();
  let obs;
  for (let t = 0; t <= 24000; t += 100) {
    const pose = makeSyntheticPose(t);
    for (const p of pose.landmarks.filter(Boolean)) {
      const dx = p.x - 160, dy = p.y - 88;
      p.x = 160 + c * dx - sn * dy;
      p.y = 88 + sn * dx + c * dy;
    }
    const rise = 1.4 * (1 - Math.cos(2 * Math.PI * t / 4000));
    const frame = renderSceneFrame(320, 240, bg, (x,y,b) => fabric(x - sn * rise, y + c * rise, b),
      { personRect: { left: 60, top: 15, right: 260, bottom: 239 } });
    obs = d.update(frame, 320, 240, t, pose, []);
    assert.ok(obs.corners);
    const [left, right] = obs.corners;
    assert.ok(Math.abs(Math.atan2(right.y - left.y, right.x - left.x) - a) < 0.001);
  }
  console.log('Tilt', angle, 'cycles', obs.breathCount, 'rate', obs.breathsPerMinute);
  assert.ok(obs.breathCount >= 4 && obs.breathCount <= 6);
  assert.ok(Math.abs(obs.breathsPerMinute - 15) < 1);
}

console.log('All breathing regression tests PASSED.');
