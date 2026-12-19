/**
 * Camera breathing core logic mirrored cleanly from ShakeLab breathing/*.kt:
 * Roi, PersonMask, ChestGeometry, ChestTracker, Biquad, BreathAnalyzer, BreathingDetector.
 */
(function (root) {
  function breathingEngine(cfg, flow) {
    const clamp = (v, lo, hi) => (v < lo ? lo : v > hi ? hi : v);
    const hypot = Math.hypot;

    class Roi {
      constructor(left, top, right, bottom) {
        this.left = left;
        this.top = top;
        this.right = right;
        this.bottom = bottom;
      }
      get width() { return this.right - this.left; }
      get height() { return this.bottom - this.top; }
      get cx() { return (this.left + this.right) / 2; }
      get cy() { return (this.top + this.bottom) / 2; }
      get area() { return Math.max(0, this.width) * Math.max(0, this.height); }
      contains(x, y) { return x >= this.left && x <= this.right && y >= this.top && y <= this.bottom; }
      translate(dx, dy) { return new Roi(this.left + dx, this.top + dy, this.right + dx, this.bottom + dy); }
      inflate(fraction) {
        const gx = this.width * fraction / 2;
        const gy = this.height * fraction / 2;
        return new Roi(this.left - gx, this.top - gy, this.right + gx, this.bottom + gy);
      }
      clip(w, h) {
        return new Roi(clamp(this.left, 0, w - 1), clamp(this.top, 0, h - 1),
          clamp(this.right, 0, w - 1), clamp(this.bottom, 0, h - 1));
      }
      intersects(o) {
        return Math.min(this.right, o.right) > Math.max(this.left, o.left) &&
          Math.min(this.bottom, o.bottom) > Math.max(this.top, o.top);
      }
      centerDistance(o) { return hypot(this.cx - o.cx, this.cy - o.cy); }
    }

    class PersonMask {
      constructor(width, height, values) {
        if (values.length !== width * height) throw Error('Invalid mask dimensions');
        this.width = width;
        this.height = height;
        this.values = values;
      }
      eroded(radius, threshold = 0.5) {
        const { width, height, values } = this;
        const inside = new Uint8Array(values.length);
        for (let i = 0; i < values.length; i++) inside[i] = values[i] >= threshold ? 1 : 0;
        if (radius <= 0) return inside;
        const rows = new Uint8Array(values.length);
        const left = new Int32Array(width);
        for (let y = 0; y < height; y++) {
          const row = y * width;
          let run = 0;
          for (let x = 0; x < width; x++) {
            run = inside[row + x] ? run + 1 : 0;
            left[x] = run;
          }
          run = 0;
          for (let x = width - 1; x >= 0; x--) {
            run = inside[row + x] ? run + 1 : 0;
            rows[row + x] = left[x] > radius && run > radius ? 1 : 0;
          }
        }
        const out = new Uint8Array(values.length);
        const up = new Int32Array(height);
        for (let x = 0; x < width; x++) {
          let run = 0;
          for (let y = 0; y < height; y++) {
            run = rows[y * width + x] ? run + 1 : 0;
            up[y] = run;
          }
          run = 0;
          for (let y = height - 1; y >= 0; y--) {
            run = rows[y * width + x] ? run + 1 : 0;
            out[y * width + x] = up[y] > radius && run > radius ? 1 : 0;
          }
        }
        return out;
      }
    }

    const PoseIdx = { NOSE: 0, LEFT_SHOULDER: 11, RIGHT_SHOULDER: 12, LEFT_HIP: 23, RIGHT_HIP: 24 };

    function chestGeometryFromPose(pose, width, height) {
      const lm = pose.landmarks || [];
      const l = lm[PoseIdx.LEFT_SHOULDER];
      const r = lm[PoseIdx.RIGHT_SHOULDER];
      if (!l || !r) return null;
      if (Math.min(l.visibility, r.visibility) < cfg.minShoulderVisibility) return null;
      const sw = hypot(l.x - r.x, l.y - r.y);
      if (sw < 24 || sw > 1.6 * Math.max(width, height)) return null;
      // Orient the shoulder axis left-to-right regardless of camera mirroring.
      const cos = Math.abs(l.x - r.x) / sw;
      const sin = (r.y - l.y) * Math.sign(r.x - l.x) / sw;
      if (cos < 0.6) return null;
      const shoulderY = (l.y + r.y) / 2;
      const hips = [lm[PoseIdx.LEFT_HIP], lm[PoseIdx.RIGHT_HIP]].filter(
        p => p && p.visibility >= cfg.minShoulderVisibility && p.y > shoulderY
      );
      const torso = hips.length === 2 ? (hips[0].y + hips[1].y) / 2 - shoulderY : 1.1 * sw;
      const torsoLength = clamp(torso, 0.6 * sw, 2.2 * sw);
      const x0 = Math.min(l.x, r.x), x1 = Math.max(l.x, r.x);
      const cx = (l.x + r.x) / 2;
      const half = (0.5 + cfg.roiSideMargin) * sw;
      const top = -cfg.roiAboveShoulders * sw, bottom = cfg.roiBelowShoulders * torsoLength;
      const corners = [[-half, top], [half, top], [half, bottom], [-half, bottom]]
        .map(([u, v]) => ({ x: cx + u * cos - v * sin, y: shoulderY + u * sin + v * cos }));
      const xs = corners.map(p => p.x), ys = corners.map(p => p.y);
      const roi = new Roi(Math.min(...xs), Math.min(...ys), Math.max(...xs), Math.max(...ys)).clip(width, height);
      const chest = { cx, cy: shoulderY, cos, sin, half, top, bottom, corners };
      if (roi.width < 24 || roi.height < 16) return null;

      const facePts = [];
      for (let i = 0; i <= 10; i++) {
        const p = lm[i];
        if (p && p.visibility >= 0.3) facePts.push(p);
      }
      let face = null;
      if (facePts.length >= 3) {
        let fx0 = Infinity, fx1 = -Infinity, fy0 = Infinity, fy1 = -Infinity;
        for (const p of facePts) {
          if (p.x < fx0) fx0 = p.x;
          if (p.x > fx1) fx1 = p.x;
          if (p.y < fy0) fy0 = p.y;
          if (p.y > fy1) fy1 = p.y;
        }
        const pad = 0.18 * sw;
        face = new Roi(fx0 - pad, fy0 - 2 * pad, fx1 + pad, Math.min(fy1 + 1.6 * pad, shoulderY - 0.02 * sw));
      }
      let minFaceY = Infinity;
      for (const p of facePts) if (p.y < minFaceY) minFaceY = p.y;
      const personTop = Number.isFinite(minFaceY) ? minFaceY - 0.6 * sw : shoulderY - 1.3 * sw;
      const person = new Roi(x0 - 0.4 * sw, personTop, x1 + 0.4 * sw, height);
      return { roi, chest, shoulderWidth: sw, person, face, visibility: Math.min(l.visibility, r.visibility) };
    }

    function medianFiltered(values, keep) {
      const s = [];
      for (let i = 0; i < values.length; i++) if (keep[i]) s.push(values[i]);
      if (!s.length) return NaN;
      s.sort((a, b) => a - b);
      const mid = s.length >> 1;
      return s.length % 2 === 1 ? s[mid] : (s[mid - 1] + s[mid]) / 2;
    }

    function madFiltered(values, keep, center) {
      const d = new Float32Array(values.length);
      for (let i = 0; i < values.length; i++) d[i] = Math.abs(values[i] - center);
      const m = medianFiltered(d, keep);
      return Number.isFinite(m) ? m : 0;
    }

    function occlusionFraction(r, boxes) {
      if (!boxes.length) return 0;
      let hit = 0;
      for (let j = 0; j < 16; j++) {
        for (let i = 0; i < 16; i++) {
          const x = r.left + (i + 0.5) * r.width / 16;
          const y = r.top + (j + 0.5) * r.height / 16;
          for (const b of boxes) {
            if (b.contains(x, y)) { hit++; break; }
          }
        }
      }
      return hit / 256;
    }

    class ChestTracker {
      constructor() { this.reset(); }
      reset() {
        this.prevPyr = null;
        this.prevW = 0;
        this.prevH = 0;
        this.chest = new Float32Array(0);
        this.rejectedPts = new Float32Array(0);
        this.background = new Float32Array(0);
        this.chestFrame = null;
        this.roi = null;
        this.person = null;
        this.face = null;
        this.shoulderWidth = 0;
        this.poseCenterX = 0;
        this.poseCenterY = 0;
        this.poseWidth = 0;
        this.lastPoseUsed = -Infinity;
        this.lastPoseOk = -Infinity;
        this.poseVisibility = 0;
        this.lastSeed = -Infinity;
        this.personMask = null;
        this.maskW = 0;
        this.maskH = 0;
        this.maskShiftX = 0;
        this.maskShiftY = 0;
        this.maskBuf = null;
        this.lastT = -Infinity;
        this.cameraSpeed = 0;
        this.bodySpeedX = 0;
        this.bodySpeedY = 0;
      }

      anchor(g, smoothed = false) {
        this.roi = smoothed
          ? new Roi(
            this.poseCenterX - this.poseWidth / 2,
            g.roi.top + (this.poseCenterY - g.roi.cy),
            this.poseCenterX + this.poseWidth / 2,
            g.roi.bottom + (this.poseCenterY - g.roi.cy)
          )
          : g.roi;
        if (!smoothed) {
          this.poseCenterX = g.roi.cx;
          this.poseCenterY = g.roi.cy;
          this.poseWidth = g.roi.width;
          this.shoulderWidth = g.shoulderWidth;
          this.chest = new Float32Array(0);
        }
        this.person = g.person;
        this.face = g.face;
        this.lastSeed = -Infinity;
      }

      ema(old, value, dt) {
        const a = 1 - Math.exp(-dt / 0.3);
        return old + a * (value - old);
      }

      fillRect(mask, w, h, r, val) {
        const x0 = clamp(Math.floor(r.left), 0, w - 1);
        const y0 = clamp(Math.floor(r.top), 0, h - 1);
        const x1 = clamp(Math.floor(r.right), x0 + 1, w);
        const y1 = clamp(Math.floor(r.bottom), y0 + 1, h);
        for (let y = y0; y < y1; y++) {
          const row = y * w;
          for (let x = x0; x < x1; x++) mask[row + x] = val;
        }
      }

      seed(gray, w, h, include, exclude, maxCorners, minDist, inside) {
        if (!this.maskBuf || this.maskBuf.length !== w * h) this.maskBuf = new Uint8Array(w * h);
        const mask = this.maskBuf;
        const pMask = this.personMask;
        if (inside && pMask) {
          mask.fill(0);
          for (const r of include) {
            const x0 = clamp(Math.floor(r.left), 0, w - 1);
            const y0 = clamp(Math.floor(r.top), 0, h - 1);
            const x1 = clamp(Math.floor(r.right), x0 + 1, w);
            const y1 = clamp(Math.floor(r.bottom), y0 + 1, h);
            for (let y = y0; y < y1; y++) {
              const my = Math.floor((y - this.maskShiftY) * this.maskH / h);
              if (my < 0 || my >= this.maskH) continue;
              const row = y * w;
              const mRow = my * this.maskW;
              for (let x = x0; x < x1; x++) {
                const mx = Math.floor((x - this.maskShiftX) * this.maskW / w);
                if (mx >= 0 && mx < this.maskW && pMask[mRow + mx]) mask[row + x] = 1;
              }
            }
          }
        } else if (inside) {
          mask.fill(0);
          for (const r of include) this.fillRect(mask, w, h, r, 1);
        } else {
          mask.fill(1);
          const frameBox = new Roi(0, 0, w, h);
          for (const r of include) if (r.intersects(frameBox)) this.fillRect(mask, w, h, r, 0);
        }
        const frameBox = new Roi(0, 0, w, h);
        // The axis-aligned bounds include empty corners when leaning.
        if (inside && this.chestFrame) {
          const c = this.chestFrame;
          for (let y = 0; y < h; y++) for (let x = 0; x < w; x++) {
            const i = y * w + x;
            if (!mask[i]) continue;
            const dx = x - c.cx, dy = y - c.cy;
            const u = dx * c.cos + dy * c.sin, v = dy * c.cos - dx * c.sin;
            if (Math.abs(u) > c.half || v < c.top || v > c.bottom) mask[i] = 0;
          }
        }
        for (const r of exclude) if (r.intersects(frameBox)) this.fillRect(mask, w, h, r, 0);
        return flow.goodFeaturesToTrack(gray, w, h, mask, maxCorners, 0.005, minDist);
      }

      update(gray, w, h, tMs, pose, exclusions = []) {
        const dt = this.lastT === -Infinity ? 0 : Math.max(1, tMs - this.lastT) / 1000;
        this.lastT = tMs;
        const blocked = exclusions.map(b => b.inflate(cfg.exclusionInflate));
        this.rejectedPts = new Float32Array(0);

        let reacquired = false, turning = false;
        const fresh = Boolean(pose && pose.landmarks && pose.landmarks.length && (tMs - pose.tMs) >= 0 && (tMs - pose.tMs) <= cfg.poseFreshMs);
        if (pose && pose.tMs !== this.lastPoseUsed && (tMs - pose.tMs) >= 0 && (tMs - pose.tMs) <= cfg.poseFreshMs) {
          this.lastPoseUsed = pose.tMs;
          const g = chestGeometryFromPose(pose, w, h);
          if (g) {
            // Reject a change of posture, but allow a steady tilted posture.
            const prior = this.chestFrame;
            if (this.roi && prior && (Math.abs(prior.sin - g.chest.sin) > 0.1 ||
                hypot(prior.cx - g.chest.cx, prior.cy - g.chest.cy) > 0.15 * g.shoulderWidth)) {
              turning = true;
              this.lastSeed = -Infinity;
            }
            this.chestFrame = g.chest;
            this.lastPoseOk = tMs;
            if (pose.mask) {
              const radius = Math.ceil(cfg.lkWindow / 2 * pose.mask.width / w);
              this.personMask = pose.mask.eroded(radius);
              this.maskW = pose.mask.width;
              this.maskH = pose.mask.height;
              this.maskShiftX = 0;
              this.maskShiftY = 0;
            } else {
              this.personMask = null;
            }
            this.poseVisibility = g.visibility;
            const current = this.roi;
            if (!current) {
              this.anchor(g, false);
              reacquired = true;
            } else {
              this.poseCenterX += 0.3 * (g.roi.cx - this.poseCenterX);
              this.poseCenterY += 0.3 * (g.roi.cy - this.poseCenterY);
              this.poseWidth += 0.3 * (g.roi.width - this.poseWidth);
              this.shoulderWidth += 0.2 * (g.shoulderWidth - this.shoulderWidth);
              const rawShift = g.roi.centerDistance(current) / this.shoulderWidth;
              const shift = hypot(this.poseCenterX - current.cx, this.poseCenterY - current.cy) / this.shoulderWidth;
              const size = this.poseWidth / Math.max(1, current.width);
              if (rawShift > cfg.roiResetShift && shift > cfg.roiResetShift * 0.5) {
                this.anchor(g, false);
                reacquired = true;
              } else if (shift > cfg.roiReanchorShift || size < 0.8 || size > 1.25) {
                const keepWidth = this.shoulderWidth;
                this.anchor(g, true);
                this.shoulderWidth = keepWidth;
              }
              this.face = g.face;
              this.person = g.person;
            }
          }
        }
        if (this.roi && tMs - this.lastPoseOk > cfg.holdWithoutPoseMs) {
          this.roi = null;
          this.chest = new Float32Array(0);
        }

        const current = this.roi;
        let dy = 0, sigma = NaN, measured = false, rejected = 0, compensated = false;
        let occluded = 0, luma = 0, contrast = 0;
        const sw = Math.max(1, this.shoulderWidth);

        if (current) {
          const stats = flow.regionMeanStd(gray, w, h, current.left, current.top, current.right, current.bottom);
          luma = stats.mean;
          contrast = stats.std;
          const occBoxes = this.face ? blocked.concat([this.face]) : blocked;
          occluded = occlusionFraction(current, occBoxes);
        }

        const curPyr = flow.buildPyramid(gray, w, h, cfg.lkLevels);
        if (this.prevPyr && this.prevW === w && this.prevH === h) {
          let transform = null;
          if ((this.background.length >> 1) >= cfg.minBackgroundInliers) {
            const bgTrack = flow.trackForwardBackward(this.prevPyr, curPyr, this.background, cfg.lkWindow, cfg.forwardBackwardMaxPx);
            if ((bgTrack.from.length >> 1) >= cfg.minBackgroundInliers) {
              const fit = flow.estimateAffinePartial2D(bgTrack.from, bgTrack.to, 1.0, cfg.minBackgroundInliers);
              if (fit) {
                transform = fit.matrix;
                this.background = bgTrack.to;
              } else {
                this.background = new Float32Array(0);
              }
            } else {
              this.background = new Float32Array(0);
            }
          }
          compensated = transform !== null;
          const m = transform || [1, 0, 0, 0, 1, 0];
          if (current && dt > 0) {
            const cx = current.cx, cy = current.cy;
            const camX = m[0] * cx + m[1] * cy + m[2] - cx;
            const camY = m[3] * cx + m[4] * cy + m[5] - cy;
            this.cameraSpeed = this.ema(this.cameraSpeed, hypot(camX, camY) / sw * 1000 / dt, dt);
          }

          if (current && (this.chest.length >> 1) >= cfg.minChestPoints) {
            const prevCount = this.chest.length >> 1;
            const tr = flow.trackForwardBackward(this.prevPyr, curPyr, this.chest, cfg.lkWindow, cfg.forwardBackwardMaxPx);
            const n = tr.from.length >> 1;
            const rx = new Float32Array(n), ry = new Float32Array(n);
            const tx = new Float32Array(n), ty = new Float32Array(n);
            const keep = new Uint8Array(n);
            for (let i = 0; i < n; i++) {
              const x = tr.from[2 * i], y = tr.from[2 * i + 1];
              const nx = tr.to[2 * i], ny = tr.to[2 * i + 1];
              rx[i] = nx - (m[0] * x + m[1] * y + m[2]);
              ry[i] = ny - (m[3] * x + m[4] * y + m[5]);
              // Project camera-compensated movement onto the torso axes.
              const c = this.chestFrame;
              const dx = rx[i], dy = ry[i];
              rx[i] = c.cos * dx + c.sin * dy;
              ry[i] = c.cos * dy - c.sin * dx;
              tx[i] = nx - x;
              ty[i] = ny - y;
              let ok = this.face ? !this.face.contains(nx, ny) : true;
              if (ok) {
                for (const b of blocked) if (b.contains(nx, ny)) { ok = false; break; }
              }
              keep[i] = ok ? 1 : 0;
            }
            const mx = medianFiltered(rx, keep), my = medianFiltered(ry, keep);
            const madX = madFiltered(rx, keep, mx), madY = madFiltered(ry, keep, my);
            const limX = Math.max(4 * 1.4826 * madX, 0.5);
            const limY = Math.max(4 * 1.4826 * madY, 0.5);
            let sumY = 0, sumX = 0, kept = 0;
            const rej = [];
            for (let i = 0; i < n; i++) {
              if (keep[i] && Math.abs(rx[i] - mx) <= limX && Math.abs(ry[i] - my) <= limY) {
                sumY += ry[i];
                sumX += rx[i];
                kept++;
              } else {
                keep[i] = 0;
                rej.push(tr.to[2 * i], tr.to[2 * i + 1]);
              }
            }
            this.rejectedPts = new Float32Array(rej);
            rejected = 1 - kept / Math.max(1, n);
            const lost = prevCount - kept;
            rejected = Math.max(rejected, lost / Math.max(1, prevCount));

            if (kept >= cfg.minChestPoints) {
              const meanY = sumY / kept;
              const meanX = sumX / kept;
              dy = -meanY / sw * 1000;
              sigma = 1.4826 * madY / Math.sqrt(kept) / sw * 1000;
              measured = true;
              if (dt > 0) {
                this.bodySpeedX = this.ema(this.bodySpeedX, Math.abs(meanX) / sw * 1000 / dt, dt);
                this.bodySpeedY = this.ema(this.bodySpeedY, Math.abs(meanY) / sw * 1000 / dt, dt);
              }
            }
            const nextPts = new Float32Array(2 * kept);
            let j = 0;
            for (let i = 0; i < n; i++) {
              if (keep[i]) { nextPts[j++] = tr.to[2 * i]; nextPts[j++] = tr.to[2 * i + 1]; }
            }
            this.chest = nextPts;
            if (n > 0) {
              const fx = medianFiltered(tx, keep), fy = medianFiltered(ty, keep);
              if (Number.isFinite(fx) && Number.isFinite(fy)) {
                this.roi = current.translate(fx, fy);
                if (this.lastPoseOk !== tMs) {
                  this.chestFrame.cx += fx;
                  this.chestFrame.cy += fy;
                  for (const p of this.chestFrame.corners) { p.x += fx; p.y += fy; }
                }
                this.maskShiftX += fx;
                this.maskShiftY += fy;
                if (this.face) this.face = this.face.translate(fx, fy);
                if (this.person) this.person = this.person.translate(fx, fy);
              }
            }
          } else if (current) {
            this.chest = new Float32Array(0);
          }
        }

        const active = this.roi;
        if (active && ((this.chest.length >> 1) < Math.max(2 * cfg.minChestPoints, Math.floor(cfg.maxChestPoints / 2)) ||
            tMs - this.lastSeed >= cfg.reseedMs)) {
          const exBoxes = this.face ? blocked.concat([this.face]) : blocked;
          this.chest = this.seed(gray, w, h, [active], exBoxes, cfg.maxChestPoints, Math.max(3, sw * 0.025), true);
          this.lastSeed = tMs;
        }
        if ((this.background.length >> 1) < Math.floor(cfg.maxBackgroundPoints / 2) && this.person) {
          this.background = this.seed(gray, w, h, [this.person.inflate(0.1)], blocked, cfg.maxBackgroundPoints, Math.max(6, sw * 0.05), false);
        }

        this.prevPyr = curPyr;
        this.prevW = w;
        this.prevH = h;

        return {
          tMs,
          roi: this.roi,
          corners: this.roi ? this.chestFrame.corners : null,
          dy,
          noiseSigma: sigma,
          points: this.chest.length >> 1,
          backgroundPoints: this.background.length >> 1,
          cameraCompensated: compensated,
          cameraSpeed: this.cameraSpeed,
          bodySpeedX: this.bodySpeedX,
          bodySpeedY: this.bodySpeedY,
          luma,
          contrast,
          occluded,
          rejected,
          poseFresh: fresh,
          poseVisibility: this.poseVisibility,
          poseAgeMs: this.lastPoseOk === -Infinity ? Infinity : tMs - this.lastPoseOk,
          reacquired,
          turning,
          measured,
          shoulderWidth: this.shoulderWidth,
          chestPts: this.chest,
          rejectedPts: this.rejectedPts,
          bgPts: this.background
        };
      }
    }

    class Biquad {
      constructor(b0, b1, b2, a1, a2) {
        this.b0 = b0; this.b1 = b1; this.b2 = b2; this.a1 = a1; this.a2 = a2;
        this.z1 = 0; this.z2 = 0;
      }
      process(x) {
        const y = this.b0 * x + this.z1;
        this.z1 = this.b1 * x - this.a1 * y + this.z2;
        this.z2 = this.b2 * x - this.a2 * y;
        return y;
      }
      settle(x) {
        const gain = (this.b0 + this.b1 + this.b2) / (1 + this.a1 + this.a2);
        const y = gain * x;
        this.z1 = y - this.b0 * x;
        this.z2 = this.b2 * x - this.a2 * y;
      }
      static make(fc, fs, high) {
        const w = 2 * Math.PI * clamp(fc / fs, 1e-5, 0.49);
        const alpha = Math.sin(w) / (2 * Math.SQRT1_2);
        const c = Math.cos(w);
        const a0 = 1 + alpha;
        const b0 = (high ? (1 + c) / 2 : (1 - c) / 2) / a0;
        const b1 = (high ? -(1 + c) : 1 - c) / a0;
        return new Biquad(b0, b1, b0, -2 * c / a0, (1 - alpha) / a0);
      }
      static lowPass(fc, fs) { return Biquad.make(fc, fs, false); }
      static highPass(fc, fs) { return Biquad.make(fc, fs, true); }
    }

    const Phase = Object.freeze({
      ACQUIRING: 'Acquiring',
      INHALATION: 'Inhalation',
      EXHALATION: 'Exhalation',
      PAUSE: 'Pause',
      NO_MOVEMENT: 'No detectable movement',
      UNCERTAIN: 'Uncertain'
    });

    class BreathAnalyzer {
      constructor() {
        this.fs = cfg.sampleRateHz;
        this.stepMs = 1000 / this.fs;
        this.smoothAlpha = 1 - Math.exp(-1 / (this.fs * Math.max(0.01, cfg.smoothingSec)));
        this.velocityAlpha = 1 - Math.exp(-1 / (this.fs * 0.1));
        this.lowPass = Biquad.lowPass(cfg.bandHighHz, this.fs);
        this.highPass = Biquad.highPass(cfg.bandLowHz, this.fs);
        this.capacity = Math.max(10, Math.floor(cfg.waveformSeconds * cfg.sampleRateHz));
        this.wave = new Float32Array(this.capacity);
        this.filterDelayMs = Math.floor((cfg.smoothingSec + Math.SQRT2 / (2 * Math.PI * cfg.bandHighHz) + 0.1) * 1000);
        this.onReject = null;
        this.clearAll();
      }

      get noiseAmplitude() { return this.noiseSigma * Math.sqrt(this.fps * 3); }

      reset(tMs) {
        this.needSettle = true;
        this.direction = 0;
        this.lastTrough = null;
        this.pendingPeak = null;
        this.lastResetMs = tMs;
        // Keep the session count, but learn rate and amplitude from fresh cycles.
        this.cycles.length = 0;
        this.invalidTimes.length = 0;
        this.lastGoodMs = null;
        this.rawPhase = Phase.ACQUIRING;
        this.candidate = Phase.ACQUIRING;
        this.candidateSince = tMs;
        this.rawSince = tMs;
        this.noMovementReported = false;
        this.nextGridMs = NaN;
      }

      clearAll() {
        this.wave.fill(NaN);
        this.waveHead = 0;
        this.lastT = 0;
        this.lastY = 0;
        this.lastValid = false;
        this.settledAt = 0;
        this.smooth = 0;
        this.previousLow = 0;
        this.velocity = 0;
        this.noiseSigma = 0.3;
        this.fps = 15;
        this.extreme = { t: 0, band: 0, low: 0 };
        this.runMin = { t: 0, band: 0, low: 0 };
        this.runMax = { t: 0, band: 0, low: 0 };
        this.invalidTimes = [];
        this.cycles = [];
        this.breathCount = 0;
        this.pending = [];
        this.amplitudeThreshold = cfg.minAmplitude;
        this.velocityThreshold = cfg.minVelocity;
        this.reset(-Infinity);
      }

      push(tMs, y, quality) {
        if (Number.isFinite(quality.noiseSigma)) {
          // Forget movement noise quickly while waiting for the first usable sample.
          // Keep the established smoothing once tracking has started.
          const alpha = this.needSettle ? 0.3 : 0.05;
          this.noiseSigma += alpha * (clamp(quality.noiseSigma, 0.01, 50) - this.noiseSigma);
        }
        if (quality.fps > 0) this.fps += 0.1 * (clamp(quality.fps, 2, 60) - this.fps);
        // Frames can keep arriving while the chest is hidden.
        if (tMs < this.lastT || tMs - (this.lastGoodMs ?? this.lastT) > cfg.maxFrameGapMs) {
          this.reset(tMs);
        }
        if (quality.valid) this.lastGoodMs = tMs;
        if (Number.isNaN(this.nextGridMs)) {
          this.nextGridMs = tMs;
          this.lastT = tMs;
          this.lastY = y;
          this.lastValid = quality.valid;
        }
        while (this.nextGridMs <= tMs) {
          const span = tMs - this.lastT;
          const f = span <= 0 ? 1 : clamp((this.nextGridMs - this.lastT) / span, 0, 1);
          this.sample(Math.trunc(this.nextGridMs), this.lastY + f * (y - this.lastY), quality.valid && this.lastValid);
          this.nextGridMs += this.stepMs;
        }
        this.lastT = tMs;
        this.lastY = y;
        this.lastValid = quality.valid;
      }

      storeWave(v) {
        this.wave[this.waveHead] = v;
        this.waveHead = (this.waveHead + 1) % this.capacity;
      }

      waveform() {
        const out = new Float32Array(this.capacity);
        for (let i = 0; i < this.capacity; i++) out[i] = this.wave[(this.waveHead + i) % this.capacity];
        return out;
      }

      drainEvents() {
        const out = this.pending;
        this.pending = [];
        return out;
      }

      sample(t, x, valid) {
        if (!valid) {
          if (!this.needSettle) this.invalidTimes.push(t);
          this.storeWave(NaN);
          return;
        }
        if (this.needSettle) {
          this.smooth = x;
          this.lowPass.settle(x);
          this.highPass.settle(x);
          this.previousLow = x;
          this.velocity = 0;
          this.needSettle = false;
          this.settledAt = t;
          this.runMin = { t, band: 0, low: x };
          this.runMax = this.runMin;
        }
        this.smooth += this.smoothAlpha * (x - this.smooth);
        const low = this.lowPass.process(this.smooth);
        const band = this.highPass.process(low);
        this.velocity += this.velocityAlpha * ((low - this.previousLow) * this.fs - this.velocity);
        this.previousLow = low;
        this.storeWave(band);
        while (this.invalidTimes.length && t - this.invalidTimes[0] > cfg.maxPeriodMs) this.invalidTimes.shift();

        this.updateThresholds(t);
        if (t - this.settledAt < cfg.warmupMs / 2) return;
        this.extrema({ t, band, low });
        this.updatePhase(t);
      }

      recentAmplitude(t) {
        const recent = this.cycles.filter(c => t - c.endMs < 40000).slice(-5);
        if (!recent.length) return null;
        const amps = recent.map(c => (c.inhaleAmplitude + c.exhaleAmplitude) / 2).sort((a, b) => a - b);
        return amps[recent.length >> 1];
      }

      updateThresholds(t) {
        const recent = this.recentAmplitude(t);
        const noiseVelocity = this.noiseSigma * Math.sqrt(2 * this.fps * cfg.bandHighHz);
        this.amplitudeThreshold = Math.max(
          cfg.minAmplitude,
          cfg.noiseAmplitudeFactor * this.noiseAmplitude,
          cfg.relativeAmplitudeFactor * (recent ?? 0)
        );
        const tail = this.cycles.slice(-5).map(c => c.periodMs).sort((a, b) => a - b);
        const recentPeriod = tail.length ? tail[tail.length >> 1] : null;
        const relativeVelocity = recent != null && recentPeriod != null
          ? cfg.relativeVelocityFactor * Math.PI * recent / (recentPeriod / 1000)
          : 0;
        this.velocityThreshold = Math.max(cfg.minVelocity, cfg.noiseVelocityFactor * noiseVelocity, relativeVelocity);
      }

      extrema(e) {
        const delta = this.amplitudeThreshold;
        const v = e.band;
        if (this.direction === 0) {
          if (v < this.runMin.band) this.runMin = e;
          if (v > this.runMax.band) this.runMax = e;
          if (v - this.runMin.band >= delta) {
            this.direction = 1;
            this.extreme = e;
            this.lastTrough = this.runMin;
          } else if (this.runMax.band - v >= delta) {
            this.direction = -1;
            this.extreme = e;
          }
        } else if (this.direction === 1) {
          if (v > this.extreme.band) this.extreme = e;
          else if (this.extreme.band - v >= delta) {
            const held = this.pendingPeak;
            if (this.lastTrough) {
              this.pendingPeak = (held && this.extreme.low - held.low < 0.5 * delta) ? held : this.extreme;
            }
            this.direction = -1;
            this.extreme = e;
          }
        } else {
          if (v < this.extreme.band) this.extreme = e;
          else if (v - this.extreme.band >= delta) {
            const trough = this.extreme;
            const start = this.lastTrough;
            const peak = this.pendingPeak;
            const spurious = Boolean(
              start && peak && peak.t > start.t && !this.validate(start, peak, trough) &&
              peak.low - trough.low < 0.5 * delta && trough.t - start.t < cfg.maxPeriodMs
            );
            if (spurious) {
              this.onReject?.(`trough at ${trough.t} ignored: no real descent`);
            } else {
              this.lastTrough = trough;
              this.pendingPeak = null;
            }
            this.direction = 1;
            this.extreme = e;
          }
        }
      }

      validate(start, peak, end) {
        const inhaleMs = peak.t - start.t;
        const exhaleMs = end.t - peak.t;
        const period = end.t - start.t;
        const baseline = start.low + (end.low - start.low) * (peak.t - start.t) / Math.max(1, period);
        const amplitude = peak.low - baseline;
        const inhaleAmp = peak.low - start.low;
        const exhaleAmp = peak.low - end.low;
        let invalid = 0;
        for (const it of this.invalidTimes) if (it >= start.t && it <= end.t) invalid++;
        let why = null;
        if (inhaleMs < cfg.minInhaleMs || inhaleMs > cfg.maxInhaleMs) why = `inhale ${inhaleMs} ms`;
        else if (exhaleMs < cfg.minExhaleMs || exhaleMs > cfg.maxExhaleMs) why = `exhale ${exhaleMs} ms`;
        else if (period < cfg.minPeriodMs || period > cfg.maxPeriodMs) why = `period ${period} ms`;
        else if (amplitude < this.amplitudeThreshold * 0.8) why = `amplitude ${amplitude.toFixed(2)} < ${(this.amplitudeThreshold * 0.8).toFixed(2)}`;
        else if (inhaleAmp <= 0 || exhaleAmp <= 0) why = 'peak below a trough';
        else if (start.t <= this.lastResetMs) why = 'spans a reset';
        else if (invalid > cfg.maxInvalidFractionInCycle * period / this.stepMs) why = `${invalid} invalid samples`;
        if (why) {
          this.onReject?.(`cycle ${start.t}-${end.t} rejected: ${why}`);
          return false;
        }
        this.cycles.push({ startMs: start.t, peakMs: peak.t, endMs: end.t, periodMs: period, inhaleAmplitude: inhaleAmp, exhaleAmplitude: exhaleAmp });
        if (this.cycles.length > 64) this.cycles.shift();
        this.breathCount++;
        this.pending.push({ type: 'CYCLE', tMs: end.t, startMs: start.t, endMs: end.t, amplitude });
        return true;
      }

      updatePhase(t) {
        const on = this.velocityThreshold;
        let next;
        if (this.velocity > on) next = Phase.INHALATION;
        else if (this.velocity < -on) next = Phase.EXHALATION;
        else if (Math.abs(this.velocity) < on * 0.5) next = Phase.PAUSE;
        else if (this.rawPhase === Phase.ACQUIRING) next = Phase.PAUSE;
        else next = this.rawPhase;

        if (next !== this.candidate) {
          this.candidate = next;
          this.candidateSince = t;
        }
        if (this.candidate !== this.rawPhase && t - this.candidateSince >= cfg.minPhaseMs) {
          this.rawPhase = this.candidate;
          this.rawSince = this.candidateSince;
          this.noMovementReported = false;
          const onset = this.rawSince - this.filterDelayMs;
          this.pending.push({
            type: this.rawPhase === Phase.INHALATION ? 'INHALE_ONSET'
              : this.rawPhase === Phase.EXHALATION ? 'EXHALE_ONSET' : 'MOVEMENT_STOPPED',
            tMs: onset, startMs: onset, endMs: onset, amplitude: 0
          });
        }
        if (this.rawPhase === Phase.PAUSE && !this.noMovementReported && t - this.rawSince >= cfg.noMovementMs) {
          this.noMovementReported = true;
          this.pending.push({ type: 'NO_MOVEMENT', tMs: t, startMs: this.rawSince, endMs: t, amplitude: 0 });
        }
      }

      phaseAt(t) {
        if (this.needSettle || t - this.settledAt < cfg.warmupMs) return Phase.ACQUIRING;
        if (this.rawPhase === Phase.PAUSE && t - this.rawSince >= cfg.noMovementMs) return Phase.NO_MOVEMENT;
        return this.rawPhase;
      }

      rate(t) {
        const win = this.cycles.filter(c => t - c.endMs <= cfg.rateWindowMs);
        if (win.length < cfg.minCyclesForRate) return { bpm: null, cycles: win.length };
        const periods = win.map(c => c.periodMs).sort((a, b) => a - b);
        const mid = periods.length >> 1;
        const median = periods.length % 2 === 1 ? periods[mid] : (periods[mid - 1] + periods[mid]) / 2;
        return { bpm: 60000 / median, cycles: win.length };
      }

      recentAmplitudeOrNull(t) { return this.recentAmplitude(t); }
    }

    class BreathingDetector {
      constructor() {
        this.tracker = new ChestTracker();
        this.analyzer = new BreathAnalyzer();
        this.reset();
      }
      set onDebug(fn) { this.analyzer.onReject = fn; }
      get onDebug() { return this.analyzer.onReject; }

      reset() {
        this.tracker.reset();
        this.analyzer.clearAll();
        this.cumulative = 0;
        this.artifactUntil = -Infinity;
        this.restartAfterArtifact = false;
        this.lastT = -Infinity;
        this.fps = 0;
        this.everTracked = false;
        this.lastPhase = Phase.ACQUIRING;
      }

      ramp(v, lo, hi) { return clamp((v - lo) / Math.max(1e-6, hi - lo), 0, 1); }

      computeConfidence(f, tMs) {
        const track = this.ramp(f.points, cfg.minChestPoints, cfg.goodChestPoints);
        const light = Math.min(
          this.ramp(f.luma, cfg.minLuma, cfg.minLuma + 25),
          this.ramp(255 - f.luma, 255 - cfg.maxLuma, 270 - cfg.maxLuma),
          this.ramp(f.contrast, cfg.minContrast, cfg.minContrast * 2.5)
        );
        const occR = clamp(f.occluded / cfg.maxOccludedFraction, 0, 1);
        const occlusion = 1 - occR * occR;
        const m = clamp(Math.max(
          f.cameraSpeed / cfg.maxCameraSpeed,
          f.bodySpeedY / cfg.maxBodySpeedVertical,
          f.bodySpeedX / cfg.maxBodySpeedHorizontal,
          f.rejected / cfg.maxRejectedFraction
        ), 0, 1);
        const motion = 1 - m * m;
        const age = !Number.isFinite(f.poseAgeMs) ? 1 : clamp(f.poseAgeMs / cfg.holdWithoutPoseMs, 0, 1);
        const pose = this.ramp(f.poseVisibility, 0.4, 0.8) * (1 - 0.5 * age);
        const camera = f.cameraCompensated ? 1 : 0.8;
        const expected = this.analyzer.recentAmplitudeOrNull(tMs) ?? (2 * cfg.minAmplitude);
        const noise = Math.max(1e-3, cfg.noiseAmplitudeFactor * this.analyzer.noiseAmplitude);
        // Noise already includes the configured 4x safety margin. Require
        // that margin for acquisition; cycle validation still uses measured amplitude.
        const snr = this.ramp(expected / noise, 1 - cfg.uncertainBelow, 2 - cfg.uncertainBelow);
        const settle = tMs < this.artifactUntil ? 0.3 : 1;
        // Weakest evidence limits confidence. Multiplying every factor penalized
        // the same partial loss of chest texture through both track and SNR.
        return clamp(Math.min(track, light, occlusion, motion, pose, snr) * camera * settle, 0, 1);
      }

      update(gray, w, h, tMs, pose, exclusions = []) {
        const started = performance.now();
        if (this.lastT !== -Infinity && tMs > this.lastT) {
          const instant = 1000 / (tMs - this.lastT);
          this.fps = this.fps === 0 ? instant : 0.9 * this.fps + 0.1 * instant;
        }
        this.lastT = tMs;
        const frame = this.tracker.update(gray, w, h, tMs, pose, exclusions);
        const events = [];
        if (frame.reacquired) {
          this.analyzer.reset(tMs);
          events.push({ type: 'REACQUIRED', tMs, startMs: tMs, endMs: tMs, amplitude: 0 });
        }
        if (frame.roi) this.everTracked = true;

        let motion = null;
        if (frame.roi) {
          if (frame.cameraSpeed > cfg.maxCameraSpeed) motion = 'Camera moving';
          else if (frame.turning) motion = 'Adjusting to shoulder tilt';
          else if (frame.bodySpeedY > cfg.maxBodySpeedVertical || frame.bodySpeedX > cfg.maxBodySpeedHorizontal) motion = 'Body moving';
          else if (frame.measured && frame.rejected > cfg.maxRejectedFraction) motion = 'Movement over the chest';
        }
        if (motion) {
          this.artifactUntil = tMs + cfg.artifactHoldMs;
          this.restartAfterArtifact = true;
        }

        let reason = null;
        if (!frame.roi) reason = this.everTracked ? 'Reacquiring chest: keep both shoulders in view' : 'Finding chest: show both shoulders';
        else if (frame.luma < cfg.minLuma) reason = 'Too dark';
        else if (frame.luma > cfg.maxLuma) reason = 'Overexposed';
        else if (frame.contrast < cfg.minContrast) reason = 'Poor lighting or low contrast';
        else if (frame.occluded > cfg.maxOccludedFraction) reason = 'Chest occluded';
        else if (motion) reason = motion;
        else if (tMs < this.artifactUntil) reason = 'Settling after movement';
        else if (!frame.measured) reason = 'Too few trackable chest features';

        if (!reason && this.restartAfterArtifact) {
          this.analyzer.reset(tMs);
          this.restartAfterArtifact = false;
        }
        const confidence = frame.roi ? this.computeConfidence(frame, tMs) : 0;
        const valid = !reason && confidence >= cfg.uncertainBelow;
        if (valid) this.cumulative += frame.dy;
        this.analyzer.push(tMs, this.cumulative, { valid, noiseSigma: frame.noiseSigma, fps: this.fps });
        for (const ev of this.analyzer.drainEvents()) events.push(ev);

        let why = reason || '';
        let phase;
        if (!frame.roi) phase = Phase.ACQUIRING;
        else if (reason) phase = Phase.UNCERTAIN;
        else if (confidence < cfg.uncertainBelow) { phase = Phase.UNCERTAIN; why = 'Low signal quality'; }
        else phase = this.analyzer.phaseAt(tMs);

        if (phase === Phase.NO_MOVEMENT) {
          if (cfg.noiseAmplitudeFactor * this.analyzer.noiseAmplitude > 2 * cfg.minAmplitude || confidence < 0.5) {
            phase = Phase.UNCERTAIN;
            why = 'Movement below detection limit';
          } else if (frame.points < Math.floor(cfg.goodChestPoints * 3 / 4)) {
            phase = Phase.UNCERTAIN;
            why = 'Too little chest texture to confirm stillness';
          } else {
            why = 'No chest movement detected (not a confirmed breath-hold)';
          }
        }
        if (phase === Phase.ACQUIRING && !why) why = 'Measuring signal';
        if (phase === Phase.UNCERTAIN && this.lastPhase !== Phase.UNCERTAIN) {
          events.push({ type: 'UNCERTAIN', tMs, startMs: tMs, endMs: tMs, amplitude: 0 });
        }
        this.lastPhase = phase;
        const { bpm, cycles } = this.analyzer.rate(tMs);

        return {
          tMs,
          phase,
          reason: why,
          breathCount: this.analyzer.breathCount,
          breathsPerMinute: bpm,
          cyclesInWindow: cycles,
          confidence,
          roi: frame.roi ? { left: frame.roi.left, top: frame.roi.top, right: frame.roi.right, bottom: frame.roi.bottom } : null,
          corners: frame.corners,
          frameWidth: w,
          frameHeight: h,
          waveform: this.analyzer.waveform(),
          sampleRateHz: cfg.sampleRateHz,
          trackedPoints: frame.points,
          amplitudeThreshold: this.analyzer.amplitudeThreshold,
          noiseAmplitude: this.analyzer.noiseAmplitude,
          backgroundPoints: frame.backgroundPoints,
          processingMs: performance.now() - started,
          events,
          certain: phase !== Phase.UNCERTAIN && phase !== Phase.ACQUIRING,
          chestPts: Array.from(frame.chestPts),
          rejectedPts: Array.from(frame.rejectedPts),
          bgPts: Array.from(frame.bgPts)
        };
      }
    }

    return { Roi, PersonMask, Phase, chestGeometryFromPose, ChestTracker, BreathAnalyzer, BreathingDetector };
  }

  if (typeof module === 'object' && module.exports) module.exports = breathingEngine;
  else root.breathingEngine = breathingEngine;
})(typeof self !== 'undefined' ? self : globalThis);
