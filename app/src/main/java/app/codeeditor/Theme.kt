package app.codeeditor

import android.graphics.*
import android.graphics.drawable.Drawable
import androidx.core.graphics.ColorUtils
import androidx.core.graphics.PathParser

data class Palette(
    val name: String, val dark: Boolean, val bg: Int, val surface: Int, val surface2: Int, val text: Int, val sub: Int,
    val accent: Int, val gutter: Int, val band: Int, val divider: Int, val sel: Int,
    val kw: Int, val str: Int, val num: Int, val cmt: Int, val typ: Int
) {
    companion object {
        private fun h(v: Long) = v.toInt()
        val MIDNIGHT = Palette("Midnight", true, h(0xFF0F1117), h(0xFF151823), h(0xFF222838), h(0xFFD5DAE8), h(0xFF7C869C),
            h(0xFF7AA2F7), h(0xFF454D63), h(0xFF171B28), h(0xFF232838), h(0x407AA2F7),
            h(0xFFBB9AF7), h(0xFF9ECE6A), h(0xFFFF9E64), h(0xFF5C6685), h(0xFF7DCFFF))
        val PAPER = Palette("Paper", false, h(0xFFFBFAF7), h(0xFFF2F0EB), h(0xFFE2DFD6), h(0xFF2B2D3A), h(0xFF80869A),
            h(0xFF3B5BDB), h(0xFFB8BBC8), h(0xFFF3F1EA), h(0xFFE4E1D9), h(0x403B5BDB),
            h(0xFF8250DF), h(0xFF2E7D32), h(0xFFC2570C), h(0xFF9AA0B4), h(0xFF0B7285))
        val AMOLED = Palette("AMOLED", true, h(0xFF000000), h(0xFF0A0A0A), h(0xFF1C1C1E), h(0xFFE6E6E6), h(0xFF7A7A80),
            h(0xFF7AA2F7), h(0xFF3A3A40), h(0xFF111114), h(0xFF1C1C1E), h(0x407AA2F7),
            h(0xFFBB9AF7), h(0xFF9ECE6A), h(0xFFFF9E64), h(0xFF5C6370), h(0xFF7DCFFF))
        val DRACULA = Palette("Dracula", true, h(0xFF282A36), h(0xFF21222C), h(0xFF343746), h(0xFFF8F8F2), h(0xFF9AA0C0),
            h(0xFFBD93F9), h(0xFF5A6080), h(0xFF2F3140), h(0xFF343746), h(0x40BD93F9),
            h(0xFFFF79C6), h(0xFFF1FA8C), h(0xFFFFB86C), h(0xFF6272A4), h(0xFF8BE9FD))
        val NORD = Palette("Nord", true, h(0xFF2E3440), h(0xFF3B4252), h(0xFF434C5E), h(0xFFD8DEE9), h(0xFF8D97AB),
            h(0xFF88C0D0), h(0xFF5B667C), h(0xFF333A47), h(0xFF434C5E), h(0x4088C0D0),
            h(0xFF81A1C1), h(0xFFA3BE8C), h(0xFFB48EAD), h(0xFF616E88), h(0xFF8FBCBB))
        val MONOKAI = Palette("Monokai", true, h(0xFF272822), h(0xFF1E1F1A), h(0xFF3E3D32), h(0xFFF8F8F2), h(0xFF90908A),
            h(0xFFA6E22E), h(0xFF5A5A50), h(0xFF2F302A), h(0xFF3E3D32), h(0x40A6E22E),
            h(0xFFF92672), h(0xFFE6DB74), h(0xFFAE81FF), h(0xFF75715E), h(0xFF66D9EF))
        val SOLAR_DARK = Palette("Solarized Dark", true, h(0xFF002B36), h(0xFF073642), h(0xFF0F4452), h(0xFF93A1A1), h(0xFF657B83),
            h(0xFF268BD2), h(0xFF586E75), h(0xFF053642), h(0xFF0F4452), h(0x40268BD2),
            h(0xFF859900), h(0xFF2AA198), h(0xFFD33682), h(0xFF586E75), h(0xFFB58900))
        val SOLAR_LIGHT = Palette("Solarized Light", false, h(0xFFFDF6E3), h(0xFFEEE8D5), h(0xFFDDD6C1), h(0xFF586E75), h(0xFF93A1A1),
            h(0xFF268BD2), h(0xFF93A1A1), h(0xFFF5EEDA), h(0xFFE3DCC6), h(0x40268BD2),
            h(0xFF859900), h(0xFF2AA198), h(0xFFD33682), h(0xFF93A1A1), h(0xFFB58900))
        val ALL = listOf(MIDNIGHT, PAPER, AMOLED, DRACULA, NORD, MONOKAI, SOLAR_DARK, SOLAR_LIGHT)
    }
}

object Icons {
    const val MORE = "M12,8c1.1,0 2,-0.9 2,-2s-0.9,-2 -2,-2 -2,0.9 -2,2 0.9,2 2,2zM12,10c-1.1,0 -2,0.9 -2,2s0.9,2 2,2 2,-0.9 2,-2 -0.9,-2 -2,-2zM12,16c-1.1,0 -2,0.9 -2,2s0.9,2 2,2 2,-0.9 2,-2 -0.9,-2 -2,-2z"
    const val OPEN = "M20,6h-8l-2,-2H4c-1.1,0 -1.99,0.9 -1.99,2L2,18c0,1.1 0.9,2 2,2h16c1.1,0 2,-0.9 2,-2V8c0,-1.1 -0.9,-2 -2,-2zM20,18H4V8h16v10z"
    const val SAVE = "M17,3H5c-1.11,0 -2,0.9 -2,2v14c0,1.1 0.89,2 2,2h14c1.1,0 2,-0.9 2,-2V7l-4,-4zM12,19c-1.66,0 -3,-1.34 -3,-3s1.34,-3 3,-3 3,1.34 3,3 -1.34,3 -3,3zM15,9H5V5h10v4z"
    const val UNDO = "M12.5,8c-2.65,0 -5.05,0.99 -6.9,2.6L2,7v9h9l-3.62,-3.62c1.39,-1.16 3.16,-1.88 5.12,-1.88 3.54,0 6.55,2.31 7.6,5.5l2.37,-0.78C21.08,11.03 17.15,8 12.5,8z"
    const val REDO = "M18.4,10.6C16.55,8.99 14.15,8 11.5,8c-4.65,0 -8.58,3.03 -9.96,7.22L3.9,16c1.05,-3.19 4.05,-5.5 7.6,-5.5 1.95,0 3.73,0.72 5.12,1.88L13,16h9V7l-3.6,3.6z"
    const val SEARCH = "M15.5,14h-0.79l-0.28,-0.27C15.41,12.59 16,11.11 16,9.5 16,5.91 13.09,3 9.5,3S3,5.91 3,9.5 5.91,16 9.5,16c1.61,0 3.09,-0.59 4.23,-1.57l0.27,0.28v0.79l5,4.99L20.49,19l-4.99,-5zM9.5,14C7.01,14 5,11.99 5,9.5S7.01,5 9.5,5 14,7.01 14,9.5 11.99,14 9.5,14z"
    const val BACK = "M20,11H7.83l5.59,-5.59L12,4l-8,8 8,8 1.41,-1.41L7.83,13H20v-2z"
    const val KEYBOARD = "M20,5H4c-1.1,0 -1.99,0.9 -1.99,2L2,17c0,1.1 0.9,2 2,2h16c1.1,0 2,-0.9 2,-2V7c0,-1.1 -0.9,-2 -2,-2zM11,8h2v2h-2V8zM11,11h2v2h-2v-2zM8,8h2v2H8V8zM8,11h2v2H8v-2zM7,13H5v-2h2v2zM7,10H5V8h2v2zM16,17H8v-2h8v2zM16,13h-2v-2h2v2zM16,10h-2V8h2v2zM19,13h-2v-2h2v2zM19,10h-2V8h2v2z"
    const val LOCK = "M18,8h-1V6c0,-2.76 -2.24,-5 -5,-5S7,3.24 7,6v2H6c-1.1,0 -2,0.9 -2,2v10c0,1.1 0.9,2 2,2h12c1.1,0 2,-0.9 2,-2V10c0,-1.1 -0.9,-2 -2,-2zM12,17c-1.1,0 -2,-0.9 -2,-2s0.9,-2 2,-2 2,0.9 2,2 -0.9,2 -2,2zM15.1,8H8.9V6c0,-1.71 1.39,-3.1 3.1,-3.1 1.71,0 3.1,1.39 3.1,3.1v2z"
    const val ADD = "M19,13h-6v6h-2v-6H5v-2h6V5h2v6h6v2z"
    const val CLOSE = "M19,6.41L17.59,5 12,10.59 6.41,5 5,6.41 10.59,12 5,17.59 6.41,19 12,13.41 17.59,19 19,17.59 13.41,12z"
    const val UP = "M4,12l1.41,1.41L11,7.83V20h2V7.83l5.58,5.59L20,12l-8,-8 -8,8z"
    const val DOWN = "M20,12l-1.41,-1.41L13,16.17V4h-2v12.17l-5.58,-5.59L4,12l8,8 8,-8z"
}

class PathIcon(d: String, private val size: Int, var tintColor: Int = Color.WHITE) : Drawable() {
    private val path: Path = PathParser.createPathFromPathData(d)!!
    private val paint = Paint(Paint.ANTI_ALIAS_FLAG)
    override fun draw(c: Canvas) {
        val b = bounds
        val s = b.width() / 24f
        val n = c.save()
        c.translate(b.left.toFloat(), b.top.toFloat()); c.scale(s, s)
        paint.color = tintColor
        c.drawPath(path, paint)
        c.restoreToCount(n)
    }
    override fun getIntrinsicWidth() = size
    override fun getIntrinsicHeight() = size
    override fun setAlpha(a: Int) {}
    override fun setColorFilter(f: ColorFilter?) {}
    @Deprecated("") override fun getOpacity() = PixelFormat.TRANSLUCENT
}

object Badges {
    private fun c(v: Long) = v.toInt()
    fun of(lang: String): Pair<String, Int> = when (lang) {
        "Kotlin" -> "Kt" to c(0xFF7F52FF); "Java" -> "Jv" to c(0xFFE76F00)
        "JavaScript" -> "JS" to c(0xFFF7DF1E); "TypeScript" -> "TS" to c(0xFF3178C6)
        "C" -> "C" to c(0xFF5C6BC0); "C++" -> "C+" to c(0xFF00599C); "C#" -> "C#" to c(0xFF68217A)
        "Go" -> "Go" to c(0xFF00ADD8); "Rust" -> "Rs" to c(0xFFCE422B); "Swift" -> "Sw" to c(0xFFF05138)
        "Dart" -> "Da" to c(0xFF0175C2); "PHP" -> "php" to c(0xFF777BB4); "Scala" -> "Sc" to c(0xFFDC322F)
        "Groovy" -> "Gr" to c(0xFF4298B8); "Python" -> "Py" to c(0xFF3776AB); "Shell" -> "Sh" to c(0xFF4EAA25)
        "Ruby" -> "Rb" to c(0xFFCC342D); "Perl" -> "Pl" to c(0xFF39457E); "R" -> "R" to c(0xFF276DC3)
        "Makefile" -> "Mk" to c(0xFF6D8086); "Dockerfile" -> "Dk" to c(0xFF2496ED)
        "YAML" -> "Ym" to c(0xFFCB171E); "TOML" -> "To" to c(0xFF9C4221); "Config" -> "Cf" to c(0xFF8A8F9E)
        "HTML" -> "<>" to c(0xFFE34F26); "XML" -> "<>" to c(0xFF0C8CE9); "SVG" -> "Sv" to c(0xFFFFB13B)
        "JSON" -> "{}" to c(0xFFF2A93B); "CSS" -> "#" to c(0xFF2965F1); "Markdown" -> "Md" to c(0xFF519ABA)
        "SQL" -> "Sq" to c(0xFFE48E00)
        else -> "Tx" to c(0xFF7C869C)
    }
}

/** File-shaped badge: gradient page, folded corner, language label. */
class FileBadge(private val label: String, private val color: Int, private val showLabel: Boolean = true) : Drawable() {
    private val paint = Paint(Paint.ANTI_ALIAS_FLAG)
    private val txt = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        typeface = Typeface.create("sans-serif-medium", Typeface.BOLD); textAlign = Paint.Align.CENTER
    }
    override fun draw(c: Canvas) {
        val b = bounds
        val w = b.width().toFloat(); val h = b.height().toFloat()
        val r = w * 0.2f; val fold = w * 0.36f
        val body = Path().apply { addRoundRect(0f, 0f, w, h, r, r, Path.Direction.CW) }
        val cut = Path().apply { moveTo(w - fold, 0f); lineTo(w, 0f); lineTo(w, fold); close() }
        body.op(cut, Path.Op.DIFFERENCE)
        val n = c.save()
        c.translate(b.left.toFloat(), b.top.toFloat())
        paint.shader = LinearGradient(0f, 0f, w, h, ColorUtils.blendARGB(color, Color.WHITE, 0.28f), ColorUtils.blendARGB(color, Color.BLACK, 0.18f), Shader.TileMode.CLAMP)
        c.drawPath(body, paint)
        paint.shader = null
        val flap = Path().apply { moveTo(w - fold, 0f); lineTo(w - fold, fold); lineTo(w, fold); close() }
        paint.color = Color.argb(95, 255, 255, 255)
        c.drawPath(flap, paint)
        if (showLabel) {
            txt.color = if (ColorUtils.calculateLuminance(color) > 0.55) 0xFF1B1B1B.toInt() else Color.WHITE
            txt.textSize = w * when (label.length) { 1 -> 0.5f; 2 -> 0.4f; else -> 0.32f }
            c.drawText(label, w / 2f, h * 0.68f + txt.textSize * 0.3f, txt)
        }
        c.restoreToCount(n)
    }
    override fun setAlpha(a: Int) {}
    override fun setColorFilter(f: ColorFilter?) {}
    @Deprecated("") override fun getOpacity() = PixelFormat.TRANSLUCENT
}
