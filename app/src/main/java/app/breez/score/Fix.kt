package app.breez.score

import android.content.Context
import android.content.res.Configuration
import app.breez.R
import java.util.Locale

/** The fix ids FixSpeaker understands, and their on-screen sentences in the chosen language. */
object Fix {
    val IDS = listOf("early", "late", "short", "nohold", "headdown", "all_ok", "no_breath", "no_press")

    private val RES = mapOf(
        "early" to R.string.fix_early,
        "late" to R.string.fix_late,
        "short" to R.string.fix_short,
        "nohold" to R.string.fix_nohold,
        "headdown" to R.string.fix_headdown,
        "all_ok" to R.string.fix_all_ok,
        "no_breath" to R.string.fix_no_breath,
        "no_press" to R.string.fix_no_press,
    )

    fun text(ctx: Context, fixId: String, lang: String): String {
        val res = RES[fixId] ?: return fixId
        val conf = Configuration(ctx.resources.configuration).apply { setLocale(Locale.forLanguageTag(lang)) }
        return ctx.createConfigurationContext(conf).getString(res)
    }
}
