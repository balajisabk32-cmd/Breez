function breathingWorkerMain() {
  const vision = {};
  loadVision(vision);
  const flow = visionFlowApi();
  const engine = breathingEngine(cfg, flow);

  let model = null;
  let detector = new engine.BreathingDetector();
  let lastPoseAt = -Infinity;
  let lastMpTs = -1;
  let latestPose = null;
  let lastPoseMs = 0;
  let grayCanvas = null;
  let grayCtx = null;
  let grayBuf = null;
  let filtered = null;
  let previousMs = -Infinity;

  async function initPose(wasmBinary, loaderText, poseModelBuffer, withMask) {
    const wasm = URL.createObjectURL(new Blob([wasmBinary], { type: 'application/wasm' }));
    const loader = URL.createObjectURL(new Blob([loaderText], { type: 'application/javascript' }));
    try {
      return await vision.PoseLandmarker.createFromOptions(
        { wasmLoaderPath: loader, wasmBinaryPath: wasm },
        {
          baseOptions: { modelAssetBuffer: new Uint8Array(poseModelBuffer) },
          runningMode: 'VIDEO',
          numPoses: 1,
          minPoseDetectionConfidence: 0.5,
          minPosePresenceConfidence: 0.5,
          minTrackingConfidence: 0.5,
          outputSegmentationMasks: withMask
        }
      );
    } finally {
      URL.revokeObjectURL(wasm);
      URL.revokeObjectURL(loader);
    }
  }

  function decodeBase64(s) {
    const raw = atob(s);
    const out = new Uint8Array(raw.length);
    for (let i = 0; i < raw.length; i++) out[i] = raw.charCodeAt(i);
    return out;
  }

  function toGray(bitmap, targetW, targetH, t) {
    if (!grayCanvas || grayCanvas.width !== targetW || grayCanvas.height !== targetH) {
      grayCanvas = new OffscreenCanvas(targetW, targetH);
      grayCtx = grayCanvas.getContext('2d', { willReadFrequently: true });
      grayBuf = new Uint8Array(targetW * targetH);
      filtered = new Float32Array(grayBuf.length);
      previousMs = -Infinity;
    }
    grayCtx.drawImage(bitmap, 0, 0, targetW, targetH);
    const rgba = grayCtx.getImageData(0, 0, targetW, targetH).data;
    // Time-based smoothing suppresses camera flicker without delaying pose inference.
    const dt = t - previousMs;
    const alpha = dt <= 0 || dt > 300 ? 1 : 1 - Math.exp(-dt / 250);
    previousMs = t;
    const len = targetW * targetH;
    for (let i = 0, p = 0; i < len; i++, p += 4) {
      const value = (77 * rgba[p] + 150 * rgba[p + 1] + 29 * rgba[p + 2]) >> 8;
      filtered[i] += alpha * (value - filtered[i]);
      grayBuf[i] = Math.round(filtered[i]);
    }
    return grayBuf;
  }

  function poseExclusions(landmarks, w, h) {
    if (!landmarks || landmarks.length < 23) return [];
    const l = landmarks[11], r = landmarks[12];
    const sw = (l && r) ? Math.hypot((l.x - r.x) * w, (l.y - r.y) * h) : 0.25 * w;
    const pad = Math.max(12, 0.14 * sw);
    const out = [];
    for (const group of [[15, 17, 19, 21], [16, 18, 20, 22]]) {
      const pts = [];
      for (const idx of group) {
        const p = landmarks[idx];
        if (p && (p.visibility ?? 0) >= 0.45) pts.push({ x: p.x * w, y: p.y * h });
      }
      if (pts.length >= 2) {
        let x0 = Infinity, x1 = -Infinity, y0 = Infinity, y1 = -Infinity;
        for (const p of pts) {
          if (p.x < x0) x0 = p.x;
          if (p.x > x1) x1 = p.x;
          if (p.y < y0) y0 = p.y;
          if (p.y > y1) y1 = p.y;
        }
        out.push(new engine.Roi(x0 - pad, y0 - pad, x1 + pad, y1 + pad));
      }
    }
    return out;
  }

  function scalePose(normPose, w, h) {
    if (!normPose) return null;
    const landmarks = normPose.norm.map(p => ({
      x: p.x * w,
      y: p.y * h,
      visibility: p.visibility ?? 0
    }));
    return { tMs: normPose.tMs, landmarks, mask: normPose.mask };
  }

  onmessage = async ({ data }) => {
    if (data.reset) {
      previousMs = -Infinity;
      detector.reset();
      latestPose = null;
      lastPoseAt = -Infinity;
      postMessage({ resetDone: true });
      return;
    }

    const { bitmap, t, assets } = data;
    try {
      if (assets) {
        const wasmBytes = decodeBase64(assets.wasm);
        try {
          model = await initPose(wasmBytes, assets.loader, assets.poseModel, true);
        } catch (err) {
          model = await initPose(wasmBytes, assets.loader, assets.poseModel, false);
        }
        postMessage({ ready: true });
        return;
      }

      const w = bitmap.width;
      const h = bitmap.height;
      const maxDim = Math.max(w, h);
      const scale = maxDim > cfg.analysisMaxSide ? cfg.analysisMaxSide / maxDim : 1;
      const aw = Math.max(32, Math.round(w * scale));
      const ah = Math.max(32, Math.round(h * scale));

      if (!data.live || t - lastPoseAt >= cfg.poseIntervalMs) {
        const pStart = performance.now();
        const mpTs = Math.max(lastMpTs + 1, Math.round(t));
        lastMpTs = mpTs;
        lastPoseAt = t;
        const res = model.detectForVideo(bitmap, mpTs);
        try {
          const first = res.landmarks && res.landmarks[0];
          if (first && first.length) {
            const norm = first.map(p => ({ x: p.x, y: p.y, visibility: p.visibility ?? 0 }));
            let mask = null;
            const rawMask = res.segmentationMasks && res.segmentationMasks[0];
            if (rawMask) {
              try {
                const mwFull = rawMask.width;
                const mhFull = rawMask.height;
                const floats = rawMask.getAsFloat32Array();
                const mw = Math.max(1, mwFull >> 1);
                const mh = Math.max(1, mhFull >> 1);
                const half = new Float32Array(mw * mh);
                for (let my = 0; my < mh; my++) {
                  const sRow = (my << 1) * mwFull;
                  const dRow = my * mw;
                  for (let mx = 0; mx < mw; mx++) half[dRow + mx] = floats[sRow + (mx << 1)];
                }
                mask = new engine.PersonMask(mw, mh, half);
              } catch (_) {
                mask = null;
              }
            }
            latestPose = { tMs: t, norm, mask };
          } else {
            latestPose = { tMs: t, norm: [], mask: null };
          }
        } finally {
          if (typeof res.close === 'function') res.close();
        }
        lastPoseMs = performance.now() - pStart;
      }

      const gray = toGray(bitmap, aw, ah, t);
      const poseInput = scalePose(latestPose, aw, ah);
      const exclusions = latestPose ? poseExclusions(latestPose.norm, aw, ah) : [];
      const obs = detector.update(gray, aw, ah, t, poseInput, exclusions);

      postMessage({
        bitmap,
        obs,
        poseMs: lastPoseMs,
        poseNorm: latestPose ? latestPose.norm : [],
        exclusions: exclusions.map(r => ({ left: r.left, top: r.top, right: r.right, bottom: r.bottom }))
      }, [bitmap]);
    } catch (error) {
      if (bitmap) bitmap.close();
      postMessage({ error: String(error && error.stack ? error.stack : error) });
    }
  };
}

function makeBreathingWorker() {
  const source = [
    'const cfg=' + JSON.stringify(breathingConfig) + ';',
    loadVision.toString(),
    visionFlowApi.toString(),
    breathingEngine.toString(),
    '(' + breathingWorkerMain.toString() + ')()'
  ];
  const url = URL.createObjectURL(new Blob(source, { type: 'application/javascript' }));
  const worker = new Worker(url);
  URL.revokeObjectURL(url);
  return worker;
}
