package app.codeeditor

import android.graphics.Canvas
import android.graphics.Paint
import android.graphics.Typeface
import android.text.Spannable
import android.text.SpannableString
import android.text.Spanned
import android.text.style.ReplacementSpan

/**
 * Draws a small label in place of a long stretch of one line. Android lays out a line of 100,000 characters very slowly,
 * so embedded data and the far end of enormous lines are not laid out at all. The text itself stays in the document.
 */
class Fold(@JvmField val data: Boolean) : ReplacementSpan() {
    // Where the label was last drawn, in layout coordinates, for taps.
    private var x0 = 0f; private var x1 = 0f; private var y0 = 0; private var y1 = 0
    fun hit(x: Float, y: Float) = x in x0..x1 && y >= y0 && y <= y1

    private var labelLength = -1
    private var cachedLabel = ""
    private fun label(n: Int): String {
        if (n == labelLength) return cachedLabel
        val size = if (n < 1024) "$n characters" else "%,d KB".format(n / 1024)
        labelLength = n
        cachedLabel = if (data) "$size of data hidden" else "Show more ($size left)"
        return cachedLabel
    }

    private fun Paint.small(): Paint { own.set(this); own.typeface = Typeface.SANS_SERIF; own.textSize = textSize * 0.85f; own.letterSpacing = 0f; return own }

    override fun getSize(p: Paint, t: CharSequence?, s: Int, e: Int, fm: Paint.FontMetricsInt?): Int {
        if (fm != null) p.getFontMetricsInt(fm)
        return (p.small().measureText(label(e - s)) + p.textSize * 1.4f).toInt()
    }

    override fun draw(c: Canvas, t: CharSequence?, s: Int, e: Int, x: Float, top: Int, y: Int, bottom: Int, p: Paint) {
        val size = p.textSize; val text = label(e - s)
        val q = p.small()
        val w = q.measureText(text)
        x0 = x; x1 = x + w + size * 1.4f; y0 = top; y1 = bottom
        q.color = back
        c.drawRoundRect(x + size * 0.2f, y - size * 1.0f, x1 - size * 0.2f, y + size * 0.32f, size * 0.4f, size * 0.4f, q)
        q.color = if (data) quiet else strong
        c.drawText(text, x + size * 0.7f, y.toFloat() - size * 0.04f, q)
    }

    companion object {
        private val own = Paint(Paint.ANTI_ALIAS_FLAG)
        @JvmField var back = 0
        @JvmField var quiet = 0
        @JvmField var strong = 0

        private const val DATA_RUN = 1_000      // no word or number in real code is this long
        private const val LINE_MAX = 6_000
        const val LINE_SHOWN = 4_000

        // Android remeasures blocks with ReplacementSpans on every horizontal-mode draw,
        // including offscreen blocks. Large folds need the same fallback as minified files.
        internal fun needsWrap(t: String, folds: List<IntArray>): Boolean {
            if (folds.sumOf { it[1] - it[0] } >= 64 * 1024) return true
            var i = 0; var f = 0
            while (t.length - i > 3_500) {
                var e = t.indexOf('\n', i); if (e < 0) e = t.length
                var hidden = 0
                while (f < folds.size && folds[f][1] <= e) { hidden += folds[f][1] - folds[f][0]; f++ }
                if (e - i - hidden > 3_500) return true
                i = e + 1
            }
            return false
        }

        private fun isData(c: Char) = c in 'a'..'z' || c in 'A'..'Z' || c in '0'..'9' || c == '+' || c == '/' || c == '=' || c == '_' || c == '-' || c == '%'

        /** Finds what to fold in [t] as (start, end, 1 for data) triples. No fold crosses a line break. */
        fun find(t: String, shown: Int = LINE_SHOWN): List<IntArray> {
            val out = ArrayList<IntArray>()
            var s = 0
            while (t.length - s > DATA_RUN) {
                var e = t.indexOf('\n', s); if (e < 0) e = t.length
                if (e - s > DATA_RUN) line(t, s, e, shown, out)
                s = e + 1
            }
            return out
        }

        private fun line(t: String, s: Int, e: Int, shown: Int, out: ArrayList<IntArray>) {
            val first = out.size
            var visible = 0; var i = s; var cut = -1
            while (i < e) {
                var k = i
                while (k < e && isData(t[k])) k++
                if (k - i >= DATA_RUN) { out.add(intArrayOf(i, k, 1)); visible += 20 }
                else {
                    if (k == i) k++
                    visible += k - i
                }
                i = k
                if (cut < 0 && visible >= shown) cut = i
            }
            if (visible <= shown + LINE_MAX - LINE_SHOWN || cut < 0 || cut >= e) return
            while (out.size > first && out.last()[0] >= cut) out.removeAt(out.size - 1)
            out.add(intArrayOf(cut, e, 0))
        }

        /** The part of [t] from [from] to [to], with its folds in place. */
        fun apply(t: String, folds: List<IntArray>, from: Int, to: Int): CharSequence {
            val part = if (from == 0 && to == t.length) t else t.substring(from, to)
            var sp: Spannable? = null
            for (f in folds) if (f[0] >= from && f[1] <= to) {
                val target = sp ?: SpannableString(part).also { sp = it }
                target.setSpan(Fold(f[2] == 1), f[0] - from, f[1] - from, Spanned.SPAN_EXCLUSIVE_EXCLUSIVE)
            }
            return sp ?: part
        }
    }
}
