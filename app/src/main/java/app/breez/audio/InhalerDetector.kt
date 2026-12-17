package app.breez.audio

/**
 * STUB. Nithin replaces this file with the Kotlin port of ml/detector/detect.py (due 19 Dec 12:00).
 * The real one must keep this signature and return app.breez.audio.DetectorResult, and set
 * IS_STUB = false. Until then it returns the fixed events from the contract example so the UI can
 * be built; the app shows a "test detector" banner while IS_STUB is true.
 */
object InhalerDetector {
    const val IS_STUB = true

    @Suppress("UNUSED_PARAMETER")
    fun detect(pcm: ShortArray, sampleRate: Int = SAMPLE_RATE): DetectorResult = DetectorResult(
        events = listOf(
            DetectorEvent("actuation", 3120, 0.93f),
            DetectorEvent("inhale_start", 3010, 0.81f),
            DetectorEvent("inhale_end", 6200, 0.77f),
            DetectorEvent("next_breath", 12400, 0.6f),
        ),
        noiseFloorDb = -52.1f,
        breathHeard = true,
    )
}
