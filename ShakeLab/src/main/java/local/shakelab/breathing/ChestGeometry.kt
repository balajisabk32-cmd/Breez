package local.shakelab.breathing

import kotlin.math.abs
import kotlin.math.hypot
import kotlin.math.max
import kotlin.math.min

/** Chest ROI, body box and face box derived from one pose result, in detector pixels. */
data class ChestGeometry(val roi: Roi, val shoulderWidth: Float, val person: Roi, val face: Roi?,
                         val visibility: Float) {
    companion object {
        /**
         * Uses shoulders (11, 12) and, when visible, hips (23, 24). At close range the hips are
         * usually outside the frame, so the torso length falls back to 1.1 shoulder widths.
         * The ROI covers the shoulder line and upper chest, where respiratory rise is largest
         * in a frontal view, and stops above the waist where hands usually hold the inhaler.
         */
        fun fromPose(pose: PoseInput, width: Int, height: Int, cfg: BreathingConfig): ChestGeometry? {
            val l = pose.point(PoseInput.LEFT_SHOULDER) ?: return null
            val r = pose.point(PoseInput.RIGHT_SHOULDER) ?: return null
            if (min(l.visibility, r.visibility) < cfg.minShoulderVisibility) return null
            val sw = hypot(l.x - r.x, l.y - r.y)
            if (sw < 24f || sw > 1.6f * max(width, height)) return null
            // Implausibly tilted shoulder line (lying down, wrong person) is not supported.
            if (abs(l.y - r.y) > .6f * sw) return null
            val shoulderY = (l.y + r.y) / 2
            val hips = listOfNotNull(pose.point(PoseInput.LEFT_HIP), pose.point(PoseInput.RIGHT_HIP))
                .filter { it.visibility >= cfg.minShoulderVisibility && it.y > shoulderY }
            val torso = if (hips.size == 2) (hips[0].y + hips[1].y) / 2 - shoulderY else 1.1f * sw
            val torsoLength = torso.coerceIn(.6f * sw, 2.2f * sw)
            val x0 = min(l.x, r.x)
            val x1 = max(l.x, r.x)
            val roi = Roi(x0 - cfg.roiSideMargin * sw, shoulderY - cfg.roiAboveShoulders * sw,
                x1 + cfg.roiSideMargin * sw, shoulderY + cfg.roiBelowShoulders * torsoLength).clip(width, height)
            if (roi.width < 24f || roi.height < 16f) return null

            val facePoints = PoseInput.FACE.mapNotNull { pose.point(it) }.filter { it.visibility >= .3f }
            val face = if (facePoints.size >= 3) {
                val fx0 = facePoints.minOf { it.x }; val fx1 = facePoints.maxOf { it.x }
                val fy0 = facePoints.minOf { it.y }; val fy1 = facePoints.maxOf { it.y }
                val pad = .18f * sw
                // Extend down to cover the chin and an inhaler mouthpiece, but not past the shoulders.
                Roi(fx0 - pad, fy0 - 2 * pad, fx1 + pad, min(fy1 + 1.6f * pad, shoulderY - .02f * sw))
            } else null
            val top = facePoints.minOfOrNull { it.y }?.let { it - .6f * sw } ?: (shoulderY - 1.3f * sw)
            val person = Roi(x0 - .4f * sw, top, x1 + .4f * sw, height.toFloat())
            return ChestGeometry(roi, sw, person, face, min(l.visibility, r.visibility))
        }
    }
}
