package app.breez.audio

/** File-name form from the shared contract: S{speaker:02d}_d{distance_cm}_{noise}_{condition}_r{rep:02d}.wav */
object RecordingName {
    val NOISES = listOf("quiet", "fan", "tv", "street")
    val CONDITIONS = listOf("ok", "early", "late", "short", "nohold", "headdown")
    val DISTANCES = listOf(15, 30)

    fun of(speaker: Int, distanceCm: Int, noise: String, condition: String, rep: Int): String {
        require(noise in NOISES) { "Unknown noise: $noise" }
        require(condition in CONDITIONS) { "Unknown condition: $condition" }
        return "S%02d_d%d_%s_%s_r%02d.wav".format(speaker, distanceCm, noise, condition, rep)
    }
}
