package app.codeeditor

import android.graphics.*
import android.graphics.drawable.Drawable

data class Palette(
    val name: String, val dark: Boolean, val bg: Int, val surface: Int, val surface2: Int, val text: Int, val sub: Int,
    val accent: Int, val gutter: Int, val band: Int, val divider: Int, val sel: Int,
    val kw: Int, val str: Int, val num: Int, val cmt: Int, val typ: Int
) {
    companion object {
        private fun h(v: Long) = v.toInt()
        val MIDNIGHT = Palette("Midnight", true, h(0xFF0F1117), h(0xFF151823), h(0xFF222838), h(0xFFD5DAE8), h(0xFF7C869C),
            h(0xFF7AA2F7), h(0xFF656E88), h(0xFF171B28), h(0xFF232838), h(0x407AA2F7),
            h(0xFFBB9AF7), h(0xFF9ECE6A), h(0xFFFF9E64), h(0xFF7680A0), h(0xFF7DCFFF))
        val PAPER = Palette("Paper", false, h(0xFFFBFAF7), h(0xFFF2F0EB), h(0xFFE2DFD6), h(0xFF2B2D3A), h(0xFF62687C),
            h(0xFF3B5BDB), h(0xFF858A9C), h(0xFFF3F1EA), h(0xFFE4E1D9), h(0x403B5BDB),
            h(0xFF8250DF), h(0xFF2E7D32), h(0xFFB04A08), h(0xFF6B7188), h(0xFF0B7285))
        val AMOLED = Palette("AMOLED", true, h(0xFF000000), h(0xFF0A0A0A), h(0xFF1C1C1E), h(0xFFE6E6E6), h(0xFF8E8E96),
            h(0xFF7AA2F7), h(0xFF66666E), h(0xFF111114), h(0xFF1C1C1E), h(0x407AA2F7),
            h(0xFFBB9AF7), h(0xFF9ECE6A), h(0xFFFF9E64), h(0xFF7D8494), h(0xFF7DCFFF))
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

internal fun blend(a: Int, b: Int, t: Float): Int {
    fun mix(x: Int, y: Int) = (x + (y - x) * t).toInt()
    return Color.rgb(mix(Color.red(a), Color.red(b)), mix(Color.green(a), Color.green(b)), mix(Color.blue(a), Color.blue(b)))
}

/** Reads the small part of SVG path syntax the icons use: absolute M, L, H, V, Z and circular A. */
internal fun parsePath(d: String): Path {
    val p = Path()
    var i = 0; var x = 0f; var y = 0f; var sx = 0f; var sy = 0f
    fun num(): Float {
        while (d[i] == ' ' || d[i] == ',') i++
        val s = i
        if (d[i] == '-') i++
        while (i < d.length && (d[i].isDigit() || d[i] == '.')) i++
        return d.substring(s, i).toFloat()
    }
    while (i < d.length) {
        when (d[i++]) {
            'M' -> { x = num(); y = num(); sx = x; sy = y; p.moveTo(x, y) }
            'L' -> { x = num(); y = num(); p.lineTo(x, y) }
            'H' -> { x = num(); p.lineTo(x, y) }
            'V' -> { y = num(); p.lineTo(x, y) }
            'Z' -> { p.close(); x = sx; y = sy }
            'A' -> {
                val r0 = num().toDouble(); num(); num()
                val large = num() != 0f; val sweep = num() != 0f
                val nx = num(); val ny = num()
                val dx = (nx - x).toDouble(); val dy = (ny - y).toDouble()
                val len = Math.hypot(dx, dy); val r = maxOf(r0, len / 2)
                val h = Math.sqrt(maxOf(0.0, r * r - len * len / 4)) * if (large == sweep) -1 else 1
                val cx = (x + nx) / 2 - h * dy / len; val cy = (y + ny) / 2 + h * dx / len
                val a0 = Math.toDegrees(Math.atan2(y - cy, x - cx)); val a1 = Math.toDegrees(Math.atan2(ny - cy, nx - cx))
                var turn = (a1 - a0) % 360
                if (sweep && turn < 0) turn += 360 else if (!sweep && turn > 0) turn -= 360
                p.arcTo((cx - r).toFloat(), (cy - r).toFloat(), (cx + r).toFloat(), (cy + r).toFloat(), a0.toFloat(), turn.toFloat(), false)
                x = nx; y = ny
            }
        }
    }
    return p
}

/** Icon geometry on a 24-unit grid. [body] is tinted and outlined, [lines] are strokes, [solid] is filled. See ICONS.md. */
class Glyph(val body: String = "", val lines: String = "", val solid: String = "") {
    private fun parse(d: String): Path? = if (d.isEmpty()) null else parsePath(d)
    val bodyPath by lazy { parse(body) }
    val linesPath by lazy { parse(lines) }
    val solidPath by lazy { parse(solid) }
}

object Icons {
    val MORE = Glyph(solid = "M10.4 5.5A1.6 1.6 0 1 1 13.6 5.5A1.6 1.6 0 1 1 10.4 5.5ZM10.4 12A1.6 1.6 0 1 1 13.6 12A1.6 1.6 0 1 1 10.4 12ZM10.4 18.5A1.6 1.6 0 1 1 13.6 18.5A1.6 1.6 0 1 1 10.4 18.5Z")
    val OPEN = Glyph(body = "M3 17.5V6.5A2 2 0 0 1 5 4.5H9L11.5 7.5H19A2 2 0 0 1 21 9.5V17.5A2 2 0 0 1 19 19.5H5A2 2 0 0 1 3 17.5Z", lines = "M3 11.5H21")
    val SAVE = Glyph(body = "M4 6A2 2 0 0 1 6 4H15.5L20 8.5V18A2 2 0 0 1 18 20H6A2 2 0 0 1 4 18Z", lines = "M8 4V8.5H14V4M8 20V14H16V20")
    val UNDO = Glyph(lines = "M8.5 5L4 9.5L8.5 14M4 9.5H14.5A5 5 0 0 1 14.5 19.5H9")
    val REDO = Glyph(lines = "M15.5 5L20 9.5L15.5 14M20 9.5H9.5A5 5 0 0 0 9.5 19.5H15")
    val SEARCH = Glyph(body = "M4 10.5A6.5 6.5 0 1 1 17 10.5A6.5 6.5 0 1 1 4 10.5Z", lines = "M15.3 15.3L20 20")
    val BACK = Glyph(lines = "M11 5L4 12L11 19M4 12H20")
    val KEYBOARD = Glyph(body = "M3 8A2 2 0 0 1 5 6H19A2 2 0 0 1 21 8V16A2 2 0 0 1 19 18H5A2 2 0 0 1 3 16Z", lines = "M8.5 14.5H15.5", solid = "M6 10.2A1 1 0 1 1 8 10.2A1 1 0 1 1 6 10.2ZM9.3 10.2A1 1 0 1 1 11.3 10.2A1 1 0 1 1 9.3 10.2ZM12.7 10.2A1 1 0 1 1 14.7 10.2A1 1 0 1 1 12.7 10.2ZM16 10.2A1 1 0 1 1 18 10.2A1 1 0 1 1 16 10.2Z")
    val LOCK = Glyph(body = "M5 12.5A2 2 0 0 1 7 10.5H17A2 2 0 0 1 19 12.5V18A2 2 0 0 1 17 20H7A2 2 0 0 1 5 18Z", lines = "M8 10.5V7.5A4 4 0 0 1 16 7.5V10.5M12 14.5V16")
    val ADD = Glyph(lines = "M12 5V19M5 12H19")
    val CLOSE = Glyph(lines = "M6 6L18 18M18 6L6 18")
    val UP = Glyph(lines = "M5.5 15L12 8.5L18.5 15")
    val DOWN = Glyph(lines = "M5.5 9L12 15.5L18.5 9")
    val NEW_FILE = Glyph(body = "M5 5A2 2 0 0 1 7 3H13.5L19 8.5V19A2 2 0 0 1 17 21H7A2 2 0 0 1 5 19Z", lines = "M13.5 3V8.5H19M12 12V17M9.5 14.5H14.5")
    val SAVE_AS = Glyph(lines = "M12 4V14.5M7.5 10.5L12 15L16.5 10.5M4 15V18A2 2 0 0 0 6 20H18A2 2 0 0 0 20 18V15")
    val RENAME = Glyph(body = "M4 20L5 15.5L15.5 5A2.45 2.45 0 0 1 19 8.5L8.5 19Z", lines = "M13.2 7.3L16.7 10.8")
    val REPLACE = Glyph(lines = "M5 8H19M15.5 4.5L19 8L15.5 11.5M19 16H5M8.5 12.5L5 16L8.5 19.5")
    val GOTO = Glyph(lines = "M4 6H20M4 12H9M4 18H9M13 15H20M16.5 11.5L20 15L16.5 18.5")
    val WRAP = Glyph(lines = "M4 6H20M4 12H17A3 3 0 0 1 17 18H12M14.5 15.5L12 18L14.5 20.5M4 18H8")
    val SETTINGS = Glyph(body = "M10.21 5.54L10.48 3.13L13.52 3.13L13.79 5.54L15.30 6.17L17.20 4.65L19.35 6.80L17.83 8.70L18.46 10.21L20.87 10.48L20.87 13.52L18.46 13.79L17.83 15.30L19.35 17.20L17.20 19.35L15.30 17.83L13.79 18.46L13.52 20.87L10.48 20.87L10.21 18.46L8.70 17.83L6.80 19.35L4.65 17.20L6.17 15.30L5.54 13.79L3.13 13.52L3.13 10.48L5.54 10.21L6.17 8.70L4.65 6.80L6.80 4.65L8.70 6.17Z", lines = "M9.2 12A2.8 2.8 0 1 1 14.8 12A2.8 2.8 0 1 1 9.2 12Z")
    val CHECK = Glyph(lines = "M5 12.5L10 17.5L19 7")
}

/** Draws its shapes into a bitmap once and reuses it. Stroked paths are slow to redraw on every scrolled frame. */
abstract class CachedDrawable : Drawable() {
    private var cache: Bitmap? = null
    protected fun changed() { cache = null; invalidateSelf() }
    protected abstract fun paintTo(c: Canvas, w: Float, h: Float)
    override fun onBoundsChange(b: Rect) { cache = null }
    final override fun draw(c: Canvas) {
        val b = bounds
        if (b.isEmpty) return
        val bmp = cache ?: Bitmap.createBitmap(b.width(), b.height(), Bitmap.Config.ARGB_8888).also {
            it.density = Bitmap.DENSITY_NONE
            paintTo(Canvas(it), b.width().toFloat(), b.height().toFloat()); cache = it
        }
        c.drawBitmap(bmp, b.left.toFloat(), b.top.toFloat(), null)
    }
    override fun setAlpha(a: Int) {}
    override fun setColorFilter(f: ColorFilter?) {}
    @Deprecated("") override fun getOpacity() = PixelFormat.TRANSLUCENT
}

class PathIcon(private val glyph: Glyph, private val size: Int, tint: Int = Color.WHITE) : CachedDrawable() {
    var tintColor: Int = tint
        set(v) { if (field != v) { field = v; changed() } }
    private val paint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        strokeWidth = 1.8f; strokeCap = Paint.Cap.ROUND; strokeJoin = Paint.Join.ROUND
    }
    override fun paintTo(c: Canvas, w: Float, h: Float) {
        c.scale(w / 24f, h / 24f)
        glyph.bodyPath?.let {
            paint.style = Paint.Style.FILL; paint.color = (tintColor and 0xFFFFFF) or (41 shl 24); c.drawPath(it, paint)
            paint.style = Paint.Style.STROKE; paint.color = tintColor; c.drawPath(it, paint)
        }
        paint.color = tintColor
        glyph.linesPath?.let { paint.style = Paint.Style.STROKE; c.drawPath(it, paint) }
        glyph.solidPath?.let { paint.style = Paint.Style.FILL; c.drawPath(it, paint) }
    }
    override fun getIntrinsicWidth() = size
    override fun getIntrinsicHeight() = size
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
class FileBadge(private val label: String, private val color: Int, private val showLabel: Boolean = true) : CachedDrawable() {
    override fun paintTo(c: Canvas, w: Float, h: Float) {
        val paint = Paint(Paint.ANTI_ALIAS_FLAG)
        val r = w * 0.2f; val fold = w * 0.36f
        val body = Path().apply { addRoundRect(0f, 0f, w, h, r, r, Path.Direction.CW) }
        val cut = Path().apply { moveTo(w - fold, 0f); lineTo(w, 0f); lineTo(w, fold); close() }
        body.op(cut, Path.Op.DIFFERENCE)
        paint.shader = LinearGradient(0f, 0f, w, h, blend(color, Color.WHITE, 0.28f), blend(color, Color.BLACK, 0.18f), Shader.TileMode.CLAMP)
        c.drawPath(body, paint)
        paint.shader = null
        paint.color = Color.argb(95, 255, 255, 255)
        c.drawPath(Path().apply { moveTo(w - fold, 0f); lineTo(w - fold, fold); lineTo(w, fold); close() }, paint)
        if (showLabel) {
            val txt = Paint(Paint.ANTI_ALIAS_FLAG).apply {
                typeface = Typeface.create("sans-serif-medium", Typeface.BOLD); textAlign = Paint.Align.CENTER
            }
            txt.color = if (Color.luminance(color) > 0.55) 0xFF1B1B1B.toInt() else Color.WHITE
            txt.textSize = w * when (label.length) { 1 -> 0.5f; 2 -> 0.4f; else -> 0.32f }
            c.drawText(label, w / 2f, h * 0.68f + txt.textSize * 0.3f, txt)
        }
    }
}
