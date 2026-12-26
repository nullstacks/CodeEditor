package app.codeeditor

import android.content.Context
import android.content.res.Configuration
import android.graphics.Typeface

/** All user settings in one place. Every key has a default; the type of the default decides how it is stored. */
object S {
    val defaults: Map<String, Any> = mapOf(
        "theme" to "Midnight", "accent" to 0,
        "font" to 14f, "family" to "mono", "spacing" to 1.18f, "letter" to 0f,
        "tab" to 4, "useTabs" to false,
        "wrap" to false, "indent" to true, "syntax" to true, "pinch" to true,
        "lnums" to true, "curline" to true, "symbols" to true, "status" to true, "awake" to false,
        "autosave" to false, "trim" to false, "finalnl" to false,
        "sCase" to false, "sWord" to false, "sRegex" to false
    )

    private fun sp(c: Context) = c.getSharedPreferences("code_editor", Context.MODE_PRIVATE)
    fun bool(c: Context, k: String) = sp(c).getBoolean(k, defaults[k] as Boolean)
    fun int(c: Context, k: String) = sp(c).getInt(k, defaults[k] as Int)
    fun float(c: Context, k: String) = sp(c).getFloat(k, defaults[k] as Float)
    fun str(c: Context, k: String): String = sp(c).getString(k, defaults[k] as String) ?: (defaults[k] as String)
    fun any(c: Context, k: String): Any = when (defaults[k]) {
        is Boolean -> bool(c, k); is Int -> int(c, k); is Float -> float(c, k); else -> str(c, k)
    }

    /** Changes whenever a setting does, so a screen can tell if it has to apply them again. */
    var version = 0
        private set

    fun set(c: Context, k: String, v: Any) {
        if (any(c, k) == v) return
        version++
        sp(c).edit().also { e ->
            when (v) {
                is Boolean -> e.putBoolean(k, v)
                is Int -> e.putInt(k, v)
                is Float -> e.putFloat(k, v)
                is String -> e.putString(k, v)
                else -> Unit
            }
        }.apply()
    }

    fun reset(c: Context) { version++; sp(c).edit().clear().apply() }

    fun fontFor(kind: String): Typeface = when (kind) {
        "serifmono" -> Typeface.create("serif-monospace", Typeface.NORMAL)
        "sans" -> Typeface.SANS_SERIF
        "serif" -> Typeface.SERIF
        else -> Typeface.MONOSPACE
    }

    fun base(c: Context): Palette {
        val t = str(c, "theme")
        if (t == "System") {
            val night = (c.resources.configuration.uiMode and Configuration.UI_MODE_NIGHT_MASK) == Configuration.UI_MODE_NIGHT_YES
            return if (night) Palette.MIDNIGHT else Palette.PAPER
        }
        return Palette.ALL.firstOrNull { it.name == t } ?: Palette.MIDNIGHT
    }

    fun palette(c: Context): Palette {
        val b = base(c); val a = int(c, "accent")
        return if (a != 0) b.copy(accent = a) else b
    }
}
