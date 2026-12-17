package app.breez

import android.content.Context
import android.content.SharedPreferences
import app.breez.score.Calibration
import java.util.Locale

/** Small settings store: calibration, language, team mode and Recorder-mode fields. */
class Prefs(ctx: Context) {
    private val p: SharedPreferences = ctx.getSharedPreferences("breez", Context.MODE_PRIVATE)

    var calibration: Calibration?
        get() = if (!p.contains("cal_neutral")) null else Calibration(
            p.getFloat("cal_neutral", 0f), p.getFloat("cal_chinup", 0f), p.getFloat("cal_noise_db", -96f),
        )
        set(c) {
            p.edit().apply {
                if (c == null) remove("cal_neutral").remove("cal_chinup").remove("cal_noise_db")
                else putFloat("cal_neutral", c.neutralPitch).putFloat("cal_chinup", c.chinUpPitch).putFloat("cal_noise_db", c.noiseFloorDb)
            }.apply()
        }

    /** "en" or "hi". Defaults to the device language. */
    var lang: String
        get() = p.getString("lang", null) ?: if (Locale.getDefault().language == "hi") "hi" else "en"
        set(v) = p.edit().putString("lang", v).apply()

    /** Shows Recorder, Replay and Perf on Home. Toggled by a long-press on the title. */
    var teamMode: Boolean
        get() = p.getBoolean("team_mode", true)
        set(v) = p.edit().putBoolean("team_mode", v).apply()

    var recSpeaker: Int
        get() = p.getInt("rec_speaker", 1)
        set(v) = p.edit().putInt("rec_speaker", v).apply()
    var recDistance: Int
        get() = p.getInt("rec_distance", 15)
        set(v) = p.edit().putInt("rec_distance", v).apply()
    var recNoise: String
        get() = p.getString("rec_noise", "quiet")!!
        set(v) = p.edit().putString("rec_noise", v).apply()
    var recCondition: String
        get() = p.getString("rec_condition", "ok")!!
        set(v) = p.edit().putString("rec_condition", v).apply()
    var recRep: Int
        get() = p.getInt("rec_rep", 1)
        set(v) = p.edit().putInt("rec_rep", v).apply()
}
