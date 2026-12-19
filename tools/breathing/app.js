const el = id => document.getElementById(id);
const video = document.querySelector('video');
const canvas = el('view');
const ctx = canvas.getContext('2d');
const waveCanvas = el('wave');
const wCtx = waveCanvas.getContext('2d');
const capture = document.createElement('canvas');
const draw = capture.getContext('2d');

let session = null;
let recording = null;
let poseModelBytes = null;
const fixed = (n, d = 2) => (n == null || !Number.isFinite(n) ? '—' : n.toFixed(d));

function phaseColor(phase) {
  switch (phase) {
    case 'Inhalation': return '#135b55';
    case 'Exhalation': return '#1c6b8c';
    case 'Pause': return '#5b6770';
    case 'No detectable movement': return '#2f5e4e';
    case 'Uncertain': return '#ac3900';
    default: return '#806000';
  }
}

function getPoseModelBytes() {
  // Classic scripts load from file:// even when fetch of a local .task is blocked.
  if (!poseModelBytes) {
    if (typeof poseModelBase64 !== 'string') throw Error('Missing pose-model.js in tools/breathing');
    const binary = atob(poseModelBase64);
    const bytes = new Uint8Array(binary.length);
    for (let i = 0; i < bytes.length; i++) bytes[i] = binary.charCodeAt(i);
    poseModelBytes = bytes.buffer;
  }
  return poseModelBytes;
}

function stop(message = 'Camera off') {
  const old = session;
  session = null;
  old?.worker?.terminate();
  video.onseeked = video.onloadeddata = video.onerror = null;
  old?.stream?.getTracks().forEach(t => t.stop());
  video.pause();
  video.srcObject = null;
  video.removeAttribute('src');
  video.load();
  el('message').textContent = message;
  el('start').disabled = false;
  el('stop').disabled = true;
  el('reset').disabled = true;
  el('again').disabled = !recording;
}

function drawWaveform(obs) {
  const w = waveCanvas.width;
  const h = waveCanvas.height;
  wCtx.clearRect(0, 0, w, h);
  wCtx.fillStyle = '#f1f4f4';
  wCtx.fillRect(0, 0, w, h);

  const vals = obs.waveform;
  const n = vals.length;
  if (!n) return;

  let peak = 3;
  for (let i = 0; i < n; i++) {
    const v = vals[i];
    if (Number.isFinite(v) && Math.abs(v) > peak) peak = Math.abs(v);
  }
  peak *= 1.15;

  const step = w / Math.max(1, n - 1);
  wCtx.fillStyle = 'rgba(172, 57, 0, 0.14)';
  for (let i = 0; i < n; i++) {
    if (!Number.isFinite(vals[i])) wCtx.fillRect(i * step, 0, Math.ceil(step), h);
  }

  wCtx.strokeStyle = 'rgba(21, 60, 66, 0.2)';
  wCtx.lineWidth = 1;
  wCtx.beginPath();
  wCtx.moveTo(0, h / 2);
  wCtx.lineTo(w, h / 2);
  wCtx.stroke();

  wCtx.strokeStyle = phaseColor(obs.phase);
  wCtx.lineWidth = 2.5;
  let started = false;
  wCtx.beginPath();
  for (let i = 0; i < n; i++) {
    const v = vals[i];
    if (!Number.isFinite(v)) {
      if (started) { wCtx.stroke(); wCtx.beginPath(); started = false; }
      continue;
    }
    const x = i * step;
    const y = h / 2 - (v / peak) * (h * 0.42);
    if (!started) { wCtx.moveTo(x, y); started = true; }
    else wCtx.lineTo(x, y);
  }
  if (started) wCtx.stroke();
}

function drawOverlay(data) {
  const { bitmap, obs, poseNorm, exclusions } = data;
  const w = canvas.width;
  const h = canvas.height;
  ctx.drawImage(bitmap, 0, 0, w, h);
  bitmap.close();

  const sx = w / obs.frameWidth;
  const sy = h / obs.frameHeight;

  if (obs.roi) {
    const r = obs.roi;
    ctx.strokeStyle = phaseColor(obs.phase);
    ctx.lineWidth = 3;
    if (obs.corners) {
      ctx.beginPath();
      for (const p of obs.corners) ctx.lineTo(p.x * sx, p.y * sy);
      ctx.closePath();
      ctx.stroke();
    } else ctx.strokeRect(r.left * sx, r.top * sy, (r.right - r.left) * sx, (r.bottom - r.top) * sy);
  }

  if (exclusions && exclusions.length) {
    ctx.save();
    ctx.setLineDash([5, 4]);
    ctx.strokeStyle = '#ff9800';
    ctx.lineWidth = 1.5;
    for (const r of exclusions) {
      ctx.strokeRect(r.left * sx, r.top * sy, (r.right - r.left) * sx, (r.bottom - r.top) * sy);
    }
    ctx.restore();
  }

  ctx.fillStyle = '#39ff98';
  for (let i = 0; i < obs.chestPts.length; i += 2) {
    ctx.fillRect(obs.chestPts[i] * sx - 2, obs.chestPts[i + 1] * sy - 2, 4, 4);
  }
  ctx.fillStyle = '#ff5265';
  for (let i = 0; i < obs.rejectedPts.length; i += 2) {
    ctx.fillRect(obs.rejectedPts[i] * sx - 2, obs.rejectedPts[i + 1] * sy - 2, 4, 4);
  }
  ctx.fillStyle = '#42aaff';
  for (let i = 0; i < obs.bgPts.length; i += 2) {
    ctx.fillRect(obs.bgPts[i] * sx - 2, obs.bgPts[i + 1] * sy - 2, 4, 4);
  }

  if (poseNorm && poseNorm.length >= 25) {
    const l = poseNorm[11], r = poseNorm[12];
    if (l && r && Math.min(l.visibility, r.visibility) >= 0.5) {
      ctx.strokeStyle = 'rgba(255,255,255,0.85)';
      ctx.lineWidth = 2;
      ctx.beginPath();
      ctx.moveTo(l.x * w, l.y * h);
      ctx.lineTo(r.x * w, r.y * h);
      ctx.stroke();
      for (const p of [l, r]) {
        ctx.fillStyle = '#ffda39';
        ctx.beginPath();
        ctx.arc(p.x * w, p.y * h, 5, 0, Math.PI * 2);
        ctx.fill();
      }
    }
  }
}

function show(s, data) {
  const { obs, poseMs } = data;
  drawOverlay(data);
  drawWaveform(obs);

  const now = performance.now();
  if (!s.frames) s.start = now;
  else s.longest = Math.max(s.longest, now - s.last);
  s.frames++;
  s.last = now;
  s.total += obs.processingMs;
  const avgFps = (s.frames - 1) * 1000 / Math.max(1, now - s.start);

  const phaseEl = el('phase');
  const status = obs.phase === 'Uncertain' ? obs.reason || 'Checking chest motion' : obs.phase;
  phaseEl.textContent = status;
  phaseEl.style.color = phaseColor(obs.phase);
  el('reason').textContent = obs.phase !== 'Uncertain' ? obs.reason || 'Tracking normally'
    : obs.reason === 'Low signal quality' ? 'Keep both shoulders visible and light your upper chest evenly.'
    : 'Waiting for clear chest motion before counting.';

  const bpmStr = obs.breathsPerMinute == null ? '—' : fixed(obs.breathsPerMinute, 1);
  el('result').textContent = `${obs.breathCount} breaths · ${bpmStr} /min (${obs.cyclesInWindow} cycles in window) · signal quality ${Math.round(obs.confidence * 100)}%`;

  el('stats').textContent =
    `Chest points ${obs.trackedPoints} · background ${obs.backgroundPoints} · flow ${fixed(obs.processingMs)} ms (avg ${fixed(s.total / s.frames)} ms) · pose ${fixed(poseMs)} ms\n` +
    `Threshold ${fixed(obs.amplitudeThreshold)} / noise ${fixed(obs.noiseAmplitude)} mSW · FPS current ${fixed(s.fps)} / avg ${fixed(avgFps)} / min ${fixed(s.longest ? 1000 / s.longest : 0)}`;

  el('message').textContent = `${s.replay ? 'Replay' : 'Live'} · ${(obs.tMs / 1000).toFixed(1)} s · ${status}`;

  if (obs.events && obs.events.length) {
    const log = el('log');
    for (const ev of obs.events) {
      if (ev.type === 'UNCERTAIN') continue;
      const amp = ev.type === 'CYCLE' ? ` · amplitude ${fixed(ev.amplitude)} mSW` : '';
      log.value += `${(ev.tMs / 1000).toFixed(2)} s · ${ev.type}${amp}\n`;
    }
    log.scrollTop = log.scrollHeight;
  }
}

function send(s, t) {
  if (session !== s || s.busy || t <= s.sent) return;
  s.busy = true;
  s.sent = t;
  draw.drawImage(video, 0, 0, capture.width, capture.height);
  createImageBitmap(capture).then(bitmap => {
    if (session !== s) { bitmap.close(); return; }
    s.worker.postMessage({ bitmap, t, live: !s.replay }, [bitmap]);
  }).catch(s.fail);
}

function next(s) {
  if (session !== s) return;
  if (s.replay) {
    const time = s.frames / breathingConfig.replayRate;
    if (time >= video.duration) { stop(`Replay complete · ${s.frames} frames`); return; }
    video.onseeked = () => send(s, video.currentTime * 1000);
    video.currentTime = time;
  } else {
    const step = (_, meta) => {
      if (session !== s) return;
      send(s, (meta?.mediaTime ?? video.currentTime) * 1000);
      if (video.requestVideoFrameCallback) video.requestVideoFrameCallback(step);
      else requestAnimationFrame(step);
    };
    step();
  }
}

async function openSource(s) {
  if (s.replay) {
    await new Promise((resolve, reject) => {
      video.onloadeddata = resolve;
      video.onerror = () => reject(Error('Cannot decode this video'));
      video.src = recording;
    });
  } else {
    const stream = await navigator.mediaDevices.getUserMedia({
      video: { facingMode: 'user', width: { ideal: 640 }, height: { ideal: 480 } },
      audio: false
    });
    if (session !== s) { stream.getTracks().forEach(t => t.stop()); return; }
    s.stream = stream;
    video.srcObject = stream;
    await video.play();
  }
  if (session !== s) return;
  const vw = video.videoWidth || 640;
  const vh = video.videoHeight || 480;
  const maxSide = breathingConfig.analysisMaxSide;
  const scale = Math.max(vw, vh) > maxSide ? maxSide / Math.max(vw, vh) : 1;
  capture.width = Math.round(vw * scale);
  capture.height = Math.round(vh * scale);
  canvas.width = vw;
  canvas.height = vh;
  draw.imageSmoothingQuality = 'high';
  next(s);
}

async function start(replay) {
  stop('Loading pose model & optical flow…');
  el('start').disabled = true;
  el('again').disabled = true;
  el('stop').disabled = false;
  el('reset').disabled = false;
  el('log').value = '';
  const s = session = { replay, frames: 0, total: 0, longest: 0, fps: 0, sent: -1, busy: false };
  s.fail = e => { if (session === s) stop('Error · ' + (e?.message || e)); };
  try {
    const poseModel = getPoseModelBytes();
    if (session !== s) return;
    s.worker = makeBreathingWorker();
    s.worker.onerror = s.fail;
    s.worker.onmessage = ({ data }) => {
      if (session !== s) { data.bitmap?.close(); return; }
      if (data.error) return s.fail(data.error);
      if (data.ready) return openSource(s).catch(s.fail);
      if (data.resetDone) { el('log').value += '--- Reset ---\n'; return; }
      if (s.last) s.fps = 1000 / Math.max(1, performance.now() - s.last);
      show(s, data);
      s.busy = false;
      if (replay) next(s);
    };
    const poseCopy = poseModel.slice(0);
    s.worker.postMessage({
      assets: { wasm: handAssets.wasm, loader: handAssets.loader, poseModel: poseCopy }
    }, [poseCopy]);
  } catch (err) {
    s.fail(err);
  }
}

el('start').onclick = () => start(false);
el('stop').onclick = () => stop();
el('reset').onclick = () => session?.worker?.postMessage({ reset: true });
el('again').onclick = () => start(true);
el('file').onchange = e => {
  const file = e.target.files[0];
  if (!file) return;
  if (recording) URL.revokeObjectURL(recording);
  recording = URL.createObjectURL(file);
  e.target.value = '';
  start(true);
};
window.addEventListener('pagehide', () => stop());
document.addEventListener('visibilitychange', () => { if (document.hidden && session && !session.replay) stop(); });
