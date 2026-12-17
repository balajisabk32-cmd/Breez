package app.breez.speech

import android.content.Context
import android.util.Log

/**
 * STUB with the agreed signatures (docs/team/03-santhosh-data-pitch.md section 2b).
 * Santhosh replaces this file with the real TTS + clip fallback (due 18 Dec 21:00).
 */
object FixSpeaker {
    fun init(ctx: Context) {}

    /** fixId: early, late, short, nohold, headdown, all_ok, no_breath, no_press. lang: "en" | "hi". */
    fun speak(fixId: String, lang: String) {
        Log.i("FixSpeaker", "STUB speak $fixId ($lang)")
    }

    fun shutdown() {}
}
