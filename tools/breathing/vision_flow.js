/**
 * Pure-JS computer vision kernels matching ShakeLab's OpenCV pipeline:
 * Shi-Tomasi corners (goodFeaturesToTrack), Gaussian image pyramids + Scharr gradients,
 * forward-backward pyramidal Lucas-Kanade optical flow, and RANSAC 2D similarity fit.
 */
(function (root) {
  function visionFlowApi() {
    function computeScharr(img, w, h) {
      const ix = new Float32Array(w * h);
      const iy = new Float32Array(w * h);
      for (let y = 1; y < h - 1; y++) {
        const rm = (y - 1) * w;
        const r0 = y * w;
        const rp = (y + 1) * w;
        for (let x = 1; x < w - 1; x++) {
          const tl = img[rm + x - 1], t = img[rm + x], tr = img[rm + x + 1];
          const l = img[r0 + x - 1], r = img[r0 + x + 1];
          const bl = img[rp + x - 1], b = img[rp + x], br = img[rp + x + 1];
          ix[r0 + x] = (3 * (tr - tl + br - bl) + 10 * (r - l)) * 0.03125;
          iy[r0 + x] = (3 * (bl - tl + br - tr) + 10 * (b - t)) * 0.03125;
        }
      }
      return { img, ix, iy, w, h };
    }

    function downsample2x(src, w, h) {
      const nw = (w + 1) >> 1;
      const nh = (h + 1) >> 1;
      const tmp = new Float32Array(w * nh);
      for (let dy = 0; dy < nh; dy++) {
        const sy = dy << 1;
        const ym2 = Math.max(0, sy - 2) * w;
        const ym1 = Math.max(0, sy - 1) * w;
        const y0 = sy * w;
        const yp1 = Math.min(h - 1, sy + 1) * w;
        const yp2 = Math.min(h - 1, sy + 2) * w;
        const rowOut = dy * w;
        for (let x = 0; x < w; x++) {
          tmp[rowOut + x] = (src[ym2 + x] + 4 * src[ym1 + x] + 6 * src[y0 + x] + 4 * src[yp1 + x] + src[yp2 + x]) * 0.0625;
        }
      }
      const dst = new Float32Array(nw * nh);
      for (let dy = 0; dy < nh; dy++) {
        const rowIn = dy * w;
        const rowOut = dy * nw;
        for (let dx = 0; dx < nw; dx++) {
          const sx = dx << 1;
          const xm2 = Math.max(0, sx - 2);
          const xm1 = Math.max(0, sx - 1);
          const x0 = sx;
          const xp1 = Math.min(w - 1, sx + 1);
          const xp2 = Math.min(w - 1, sx + 2);
          dst[rowOut + dx] = (tmp[rowIn + xm2] + 4 * tmp[rowIn + xm1] + 6 * tmp[rowIn + x0] + 4 * tmp[rowIn + xp1] + tmp[rowIn + xp2]) * 0.0625;
        }
      }
      return { data: dst, w: nw, h: nh };
    }

    function buildPyramid(gray, w, h, maxLevel = 2) {
      const f0 = new Float32Array(gray.length);
      for (let i = 0; i < gray.length; i++) f0[i] = gray[i];
      const levels = [computeScharr(f0, w, h)];
      let cur = f0, cw = w, ch = h;
      for (let l = 1; l <= maxLevel; l++) {
        const down = downsample2x(cur, cw, ch);
        levels.push(computeScharr(down.data, down.w, down.h));
        cur = down.data;
        cw = down.w;
        ch = down.h;
      }
      return levels;
    }

    function sampleBilinear(buf, w, h, x, y) {
      const x0 = Math.floor(x), y0 = Math.floor(y);
      if (x0 < 0 || y0 < 0 || x0 >= w - 1 || y0 >= h - 1) return NaN;
      const fx = x - x0, fy = y - y0;
      const idx = y0 * w + x0;
      const a = buf[idx], b = buf[idx + 1];
      const c = buf[idx + w], d = buf[idx + w + 1];
      return a + (b - a) * fx + (c - a) * fy + (a - b - c + d) * fx * fy;
    }

    function lkTrackSingleDirection(prevPyr, nextPyr, ptsFlat, winSize = 15, maxIter = 20, eps = 0.01) {
      const n = ptsFlat.length >> 1;
      const outPts = new Float32Array(2 * n);
      const ok = new Uint8Array(n);
      const half = winSize >> 1;
      const winCount = (2 * half + 1) * (2 * half + 1);
      const winI = new Float32Array(winCount);
      const winIx = new Float32Array(winCount);
      const winIy = new Float32Array(winCount);
      const epsSq = eps * eps;
      const maxLevel = prevPyr.length - 1;

      for (let p = 0; p < n; p++) {
        const x0 = ptsFlat[2 * p];
        const y0 = ptsFlat[2 * p + 1];
        let ux = 0, uy = 0;
        let alive = true;

        for (let l = maxLevel; l >= 0; l--) {
          const prev = prevPyr[l];
          const next = nextPyr[l];
          const scale = 1 / (1 << l);
          const px = x0 * scale;
          const py = y0 * scale;
          let vx = px + ux;
          let vy = py + uy;

          if (px < half + 1 || py < half + 1 || px >= prev.w - half - 2 || py >= prev.h - half - 2) {
            if (l === 0) { alive = false; break; }
            ux *= 2; uy *= 2;
            continue;
          }

          const pw = prev.w;
          const pImg = prev.img, pIx = prev.ix, pIy = prev.iy;
          const px0 = px | 0, py0 = py | 0;
          const pfx = px - px0, pfy = py - py0;
          const pw00 = (1 - pfx) * (1 - pfy);
          const pw10 = pfx * (1 - pfy);
          const pw01 = (1 - pfx) * pfy;
          const pw11 = pfx * pfy;

          let gxx = 0, gxy = 0, gyy = 0;
          let k = 0;
          for (let dy = -half; dy <= half; dy++) {
            const row0 = (py0 + dy) * pw + px0;
            const row1 = row0 + pw;
            for (let dx = -half; dx <= half; dx++) {
              const i0 = row0 + dx;
              const i1 = row1 + dx;
              winI[k] = pImg[i0] * pw00 + pImg[i0 + 1] * pw10 + pImg[i1] * pw01 + pImg[i1 + 1] * pw11;
              const ixv = pIx[i0] * pw00 + pIx[i0 + 1] * pw10 + pIx[i1] * pw01 + pIx[i1 + 1] * pw11;
              const iyv = pIy[i0] * pw00 + pIy[i0 + 1] * pw10 + pIy[i1] * pw01 + pIy[i1 + 1] * pw11;
              winIx[k] = ixv;
              winIy[k] = iyv;
              gxx += ixv * ixv;
              gxy += ixv * iyv;
              gyy += iyv * iyv;
              k++;
            }
          }

          const det = gxx * gyy - gxy * gxy;
          const trace = gxx + gyy;
          const eigMin = 0.5 * (trace - Math.sqrt(Math.max(0, (gxx - gyy) * (gxx - gyy) + 4 * gxy * gxy)));
          if (det < 1e-4 || eigMin < winCount * 1e-3) {
            if (l === 0) { alive = false; break; }
            ux *= 2; uy *= 2;
            continue;
          }
          const invDet = 1 / det;
          const nw = next.w, nh = next.h;
          const nImg = next.img;
          const xMax = nw - half - 2, yMax = nh - half - 2;

          for (let iter = 0; iter < maxIter; iter++) {
            if (vx < half + 1 || vy < half + 1 || vx >= xMax || vy >= yMax) {
              alive = false;
              break;
            }
            const vx0 = vx | 0, vy0 = vy | 0;
            const nfx = vx - vx0, nfy = vy - vy0;
            const nw00 = (1 - nfx) * (1 - nfy);
            const nw10 = nfx * (1 - nfy);
            const nw01 = (1 - nfx) * nfy;
            const nw11 = nfx * nfy;

            let bx = 0, by = 0;
            let wi = 0;
            for (let dy = -half; dy <= half; dy++) {
              const row0 = (vy0 + dy) * nw + vx0;
              const row1 = row0 + nw;
              for (let dx = -half; dx <= half; dx++) {
                const i0 = row0 + dx;
                const i1 = row1 + dx;
                const jv = nImg[i0] * nw00 + nImg[i0 + 1] * nw10 + nImg[i1] * nw01 + nImg[i1 + 1] * nw11;
                const diff = winI[wi] - jv;
                bx += diff * winIx[wi];
                by += diff * winIy[wi];
                wi++;
              }
            }

            const stepX = (gyy * bx - gxy * by) * invDet;
            const stepY = (-gxy * bx + gxx * by) * invDet;
            vx += stepX;
            vy += stepY;
            if (Math.abs(vx - (px + ux)) > winSize || Math.abs(vy - (py + uy)) > winSize) {
              alive = false;
              break;
            }
            if (stepX * stepX + stepY * stepY < epsSq) break;
          }

          if (!alive) break;
          if (l > 0) {
            ux = (vx - px) * 2;
            uy = (vy - py) * 2;
          } else {
            ux = vx - px;
            uy = vy - py;
          }
        }

        if (alive) {
          outPts[2 * p] = x0 + ux;
          outPts[2 * p + 1] = y0 + uy;
          ok[p] = 1;
        }
      }
      return { pts: outPts, ok };
    }

    function trackForwardBackward(prevPyr, nextPyr, ptsFlat, winSize = 15, fbMaxPx = 0.6) {
      const w = nextPyr[0].w, h = nextPyr[0].h;
      const fwd = lkTrackSingleDirection(prevPyr, nextPyr, ptsFlat, winSize, 20, 0.01);
      const bwd = lkTrackSingleDirection(nextPyr, prevPyr, fwd.pts, winSize, 20, 0.01);
      const limitSq = fbMaxPx * fbMaxPx;
      const from = [], to = [];
      const n = ptsFlat.length >> 1;
      for (let i = 0; i < n; i++) {
        if (!fwd.ok[i] || !bwd.ok[i]) continue;
        const x = fwd.pts[2 * i], y = fwd.pts[2 * i + 1];
        if (x < 1 || y < 1 || x > w - 2 || y > h - 2) continue;
        const ex = bwd.pts[2 * i] - ptsFlat[2 * i];
        const ey = bwd.pts[2 * i + 1] - ptsFlat[2 * i + 1];
        if (ex * ex + ey * ey > limitSq) continue;
        from.push(ptsFlat[2 * i], ptsFlat[2 * i + 1]);
        to.push(x, y);
      }
      return { from: new Float32Array(from), to: new Float32Array(to) };
    }

    function goodFeaturesToTrack(gray, w, h, mask, maxCorners, qualityLevel = 0.005, minDistance = 6) {
      if (w < 8 || h < 8 || maxCorners <= 0) return new Float32Array(0);
      let minX = w, minY = h, maxX = -1, maxY = -1;
      for (let y = 3; y < h - 3; y++) {
        const row = y * w;
        for (let x = 3; x < w - 3; x++) {
          if (mask[row + x]) {
            if (x < minX) minX = x;
            if (x > maxX) maxX = x;
            if (y < minY) minY = y;
            if (y > maxY) maxY = y;
          }
        }
      }
      if (maxX < minX || maxY < minY) return new Float32Array(0);

      const gxMin = Math.max(1, minX - 3), gxMax = Math.min(w - 2, maxX + 3);
      const gyMin = Math.max(1, minY - 3), gyMax = Math.min(h - 2, maxY + 3);
      const rw = gxMax - gxMin + 1;
      const rh = gyMax - gyMin + 1;
      const ixx = new Float32Array(rw * rh);
      const ixy = new Float32Array(rw * rh);
      const iyy = new Float32Array(rw * rh);

      for (let ry = 0; ry < rh; ry++) {
        const y = gyMin + ry;
        const rm = (y - 1) * w, r0 = y * w, rp = (y + 1) * w;
        const dstRow = ry * rw;
        for (let rx = 0; rx < rw; rx++) {
          const x = gxMin + rx;
          const gx = (gray[rm + x + 1] - gray[rm + x - 1] + 2 * (gray[r0 + x + 1] - gray[r0 + x - 1]) + gray[rp + x + 1] - gray[rp + x - 1]) * 0.125;
          const gy = (gray[rp + x - 1] - gray[rm + x - 1] + 2 * (gray[rp + x] - gray[rm + x]) + gray[rp + x + 1] - gray[rm + x + 1]) * 0.125;
          ixx[dstRow + rx] = gx * gx;
          ixy[dstRow + rx] = gx * gy;
          iyy[dstRow + rx] = gy * gy;
        }
      }

      // Separable 5x5 box sum for structure tensor.
      const tmpX = new Float32Array(rw * rh);
      const tmpXY = new Float32Array(rw * rh);
      const tmpY = new Float32Array(rw * rh);
      for (let ry = 0; ry < rh; ry++) {
        const row = ry * rw;
        for (let rx = 2; rx < rw - 2; rx++) {
          const i = row + rx;
          tmpX[i] = ixx[i - 2] + ixx[i - 1] + ixx[i] + ixx[i + 1] + ixx[i + 2];
          tmpXY[i] = ixy[i - 2] + ixy[i - 1] + ixy[i] + ixy[i + 1] + ixy[i + 2];
          tmpY[i] = iyy[i - 2] + iyy[i - 1] + iyy[i] + iyy[i + 1] + iyy[i + 2];
        }
      }

      const score = new Float32Array(rw * rh);
      let maxEig = 0;
      for (let ry = 2; ry < rh - 2; ry++) {
        const y = gyMin + ry;
        const mRow = y * w;
        const rM2 = (ry - 2) * rw, rM1 = (ry - 1) * rw, r0 = ry * rw, rP1 = (ry + 1) * rw, rP2 = (ry + 2) * rw;
        for (let rx = 2; rx < rw - 2; rx++) {
          const x = gxMin + rx;
          if (!mask[mRow + x]) continue;
          const sxx = tmpX[rM2 + rx] + tmpX[rM1 + rx] + tmpX[r0 + rx] + tmpX[rP1 + rx] + tmpX[rP2 + rx];
          const sxy = tmpXY[rM2 + rx] + tmpXY[rM1 + rx] + tmpXY[r0 + rx] + tmpXY[rP1 + rx] + tmpXY[rP2 + rx];
          const syy = tmpY[rM2 + rx] + tmpY[rM1 + rx] + tmpY[r0 + rx] + tmpY[rP1 + rx] + tmpY[rP2 + rx];
          const halfTr = 0.5 * (sxx + syy);
          const halfDiff = 0.5 * (sxx - syy);
          const eig = halfTr - Math.sqrt(halfDiff * halfDiff + sxy * sxy);
          if (eig > 0) {
            score[r0 + rx] = eig;
            if (eig > maxEig) maxEig = eig;
          }
        }
      }

      const cutoff = Math.max(1e-2, maxEig * qualityLevel);
      const candidates = [];
      for (let ry = 3; ry < rh - 3; ry++) {
        const r0 = ry * rw, rU = r0 - rw, rD = r0 + rw;
        for (let rx = 3; rx < rw - 3; rx++) {
          const v = score[r0 + rx];
          if (v < cutoff) continue;
          if (v < score[rU + rx - 1] || v < score[rU + rx] || v < score[rU + rx + 1] ||
              v < score[r0 + rx - 1] || v <= score[r0 + rx + 1] ||
              v <= score[rD + rx - 1] || v <= score[rD + rx] || v <= score[rD + rx + 1]) continue;
          candidates.push({ x: gxMin + rx, y: gyMin + ry, eig: v });
        }
      }
      candidates.sort((a, b) => b.eig - a.eig);

      const dist = Math.max(1, minDistance);
      const distSq = dist * dist;
      const cell = Math.max(1, Math.floor(dist));
      const gw = Math.ceil(w / cell);
      const gh = Math.ceil(h / cell);
      const grid = new Array(gw * gh);
      const chosen = [];

      for (const c of candidates) {
        const cx = Math.floor(c.x / cell);
        const cy = Math.floor(c.y / cell);
        let tooClose = false;
        for (let ny = Math.max(0, cy - 1); ny <= Math.min(gh - 1, cy + 1) && !tooClose; ny++) {
          for (let nx = Math.max(0, cx - 1); nx <= Math.min(gw - 1, cx + 1); nx++) {
            const bucket = grid[ny * gw + nx];
            if (!bucket) continue;
            for (const q of bucket) {
              const dx = c.x - q.x, dy = c.y - q.y;
              if (dx * dx + dy * dy < distSq) { tooClose = true; break; }
            }
            if (tooClose) break;
          }
        }
        if (tooClose) continue;
        chosen.push(c.x, c.y);
        const gi = cy * gw + cx;
        (grid[gi] || (grid[gi] = [])).push(c);
        if (chosen.length >= maxCorners * 2) break;
      }
      return new Float32Array(chosen);
    }

    function fitSimilarityTwoPoints(p1x, p1y, p2x, p2y, q1x, q1y, q2x, q2y) {
      const dpx = p2x - p1x, dpy = p2y - p1y;
      const lenSq = dpx * dpx + dpy * dpy;
      if (lenSq < 1e-4) return null;
      const dqx = q2x - q1x, dqy = q2y - q1y;
      const a = (dpx * dqx + dpy * dqy) / lenSq;
      const b = (dpx * dqy - dpy * dqx) / lenSq;
      const s2 = a * a + b * b;
      if (s2 < 0.25 || s2 > 4.0) return null;
      const tx = q1x - (a * p1x - b * p1y);
      const ty = q1y - (b * p1x + a * p1y);
      return [a, -b, tx, b, a, ty];
    }

    function fitSimilarityLSQ(from, to, indices) {
      const k = indices.length;
      if (k < 2) return null;
      let mpx = 0, mpy = 0, mqx = 0, mqy = 0;
      for (const i of indices) {
        mpx += from[2 * i]; mpy += from[2 * i + 1];
        mqx += to[2 * i]; mqy += to[2 * i + 1];
      }
      mpx /= k; mpy /= k; mqx /= k; mqy /= k;
      let numA = 0, numB = 0, den = 0;
      for (const i of indices) {
        const dpx = from[2 * i] - mpx, dpy = from[2 * i + 1] - mpy;
        const dqx = to[2 * i] - mqx, dqy = to[2 * i + 1] - mqy;
        den += dpx * dpx + dpy * dpy;
        numA += dpx * dqx + dpy * dqy;
        numB += dpx * dqy - dpy * dqx;
      }
      if (den < 1e-4) return null;
      const a = numA / den, b = numB / den;
      const s2 = a * a + b * b;
      if (s2 < 0.25 || s2 > 4.0) return null;
      const tx = mqx - (a * mpx - b * mpy);
      const ty = mqy - (b * mpx + a * mpy);
      return [a, -b, tx, b, a, ty];
    }

    function estimateAffinePartial2D(from, to, threshold = 1.0, minInliers = 8) {
      const n = from.length >> 1;
      if (n < 2) return null;
      const threshSq = threshold * threshold;
      let bestInliers = [];
      let seed = 0x9e3779b9;
      const nextRand = () => {
        seed = (seed + 0x6d2b79f5) | 0;
        let t = Math.imul(seed ^ (seed >>> 15), 1 | seed);
        t = (t + Math.imul(t ^ (t >>> 7), 61 | t)) ^ t;
        return ((t ^ (t >>> 14)) >>> 0) / 4294967296;
      };

      const scoreModel = m => {
        const inl = [];
        for (let i = 0; i < n; i++) {
          const x = from[2 * i], y = from[2 * i + 1];
          const ex = m[0] * x + m[1] * y + m[2] - to[2 * i];
          const ey = m[3] * x + m[4] * y + m[5] - to[2 * i + 1];
          if (ex * ex + ey * ey <= threshSq) inl.push(i);
        }
        return inl;
      };

      bestInliers = scoreModel([1, 0, 0, 0, 1, 0]);
      const maxIters = Math.min(200, Math.max(40, n * 4));
      for (let iter = 0; iter < maxIters && bestInliers.length < n; iter++) {
        const i1 = Math.floor(nextRand() * n);
        const i2 = (i1 + 1 + Math.floor(nextRand() * (n - 1))) % n;
        const m = fitSimilarityTwoPoints(
          from[2 * i1], from[2 * i1 + 1], from[2 * i2], from[2 * i2 + 1],
          to[2 * i1], to[2 * i1 + 1], to[2 * i2], to[2 * i2 + 1]
        );
        if (!m) continue;
        const inl = scoreModel(m);
        if (inl.length > bestInliers.length) bestInliers = inl;
      }

      if (bestInliers.length < minInliers || bestInliers.length < 0.5 * n) return null;
      const refined = fitSimilarityLSQ(from, to, bestInliers);
      if (!refined) return null;
      const finalInliers = scoreModel(refined);
      if (finalInliers.length < minInliers || finalInliers.length < 0.5 * n) return null;
      return { matrix: refined, inliers: finalInliers.length };
    }

    function regionMeanStd(gray, w, h, rx0, ry0, rx1, ry1) {
      const x0 = Math.max(0, Math.min(w - 1, Math.floor(rx0)));
      const y0 = Math.max(0, Math.min(h - 1, Math.floor(ry0)));
      const x1 = Math.max(x0 + 1, Math.min(w, Math.floor(rx1)));
      const y1 = Math.max(y0 + 1, Math.min(h, Math.floor(ry1)));
      let sum = 0, sumSq = 0, count = 0;
      for (let y = y0; y < y1; y++) {
        const row = y * w;
        for (let x = x0; x < x1; x++) {
          const v = gray[row + x];
          sum += v;
          sumSq += v * v;
          count++;
        }
      }
      if (!count) return { mean: 0, std: 0 };
      const mean = sum / count;
      const variance = Math.max(0, sumSq / count - mean * mean);
      return { mean, std: Math.sqrt(variance) };
    }

    return {
      buildPyramid,
      goodFeaturesToTrack,
      trackForwardBackward,
      estimateAffinePartial2D,
      regionMeanStd
    };
  }

  if (typeof module === 'object' && module.exports) module.exports = visionFlowApi;
  else root.visionFlowApi = visionFlowApi;
})(typeof self !== 'undefined' ? self : globalThis);
