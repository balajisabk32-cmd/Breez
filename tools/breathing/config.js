/** Browser defaults. Acquisition timing is tuned separately from ShakeLab. */
(function (root) {
  const breathingConfig = Object.freeze({
    analysisMaxSide: 480,
    poseIntervalMs: 200,
    poseFreshMs: 800,
    minShoulderVisibility: 0.5,

    roiAboveShoulders: 0.08,
    roiBelowShoulders: 0.55,
    roiSideMargin: 0,
    roiReanchorShift: 0.12,
    roiResetShift: 0.5,
    holdWithoutPoseMs: 2000,

    maxChestPoints: 80,
    minChestPoints: 12,
    goodChestPoints: 40,
    maxBackgroundPoints: 50,
    minBackgroundInliers: 8,
    lkWindow: 15,
    lkLevels: 2,
    forwardBackwardMaxPx: 0.6,
    reseedMs: 3000,
    exclusionInflate: 0.3,
    maxOccludedFraction: 0.45,
    maxRejectedFraction: 0.5,

    minLuma: 35,
    maxLuma: 235,
    minContrast: 6,

    maxCameraSpeed: 180,
    maxBodySpeedVertical: 140,
    maxBodySpeedHorizontal: 70,
    artifactHoldMs: 600,
    maxFrameGapMs: 800,

    sampleRateHz: 10,
    smoothingSec: 0.1,
    bandLowHz: 0.05,
    bandHighHz: 1.0,

    minAmplitude: 2.0,
    noiseAmplitudeFactor: 4,
    relativeAmplitudeFactor: 0.3,
    minVelocity: 1.6,
    noiseVelocityFactor: 4,
    relativeVelocityFactor: 0.15,

    minPhaseMs: 200,
    noMovementMs: 5000,
    warmupMs: 1000,

    minInhaleMs: 500,
    maxInhaleMs: 12000,
    minExhaleMs: 500,
    maxExhaleMs: 25000,
    minPeriodMs: 1500,
    maxPeriodMs: 30000,
    maxInvalidFractionInCycle: 0.2,

    rateWindowMs: 30000,
    minCyclesForRate: 2,

    uncertainBelow: 0.35,
    waveformSeconds: 30,
    replayRate: 15
  });

  if (typeof module === 'object' && module.exports) module.exports = breathingConfig;
  else root.breathingConfig = breathingConfig;
})(typeof self !== 'undefined' ? self : globalThis);
