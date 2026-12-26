package app.codeeditor

import android.animation.ValueAnimator
import android.annotation.SuppressLint
import android.content.Context
import android.graphics.*
import android.graphics.drawable.GradientDrawable
import android.os.Build
import android.text.InputFilter
import android.text.InputType
import android.text.Layout
import android.text.Spanned
import android.text.TextPaint
import android.text.TextUtils
import android.text.style.CharacterStyle
import android.text.style.UpdateAppearance
import android.util.TypedValue
import android.view.Gravity
import android.view.KeyEvent
import android.view.MotionEvent
import android.view.ScaleGestureDetector
import android.view.inputmethod.EditorInfo
import android.widget.EditText
import kotlin.math.max
import kotlin.math.min

/** Colour span that can be recycled between highlight passes (no allocation, half the span notifications). */
class TokenSpan(@JvmField var color: Int) : CharacterStyle(), UpdateAppearance {
    override fun updateDrawState(tp: TextPaint) { tp.color = color }
}

/**
 * Fast code editor view.
 *  - Syntax highlighting only for the visible window (+ one screen of margin each side).
 *  - Line-number gutter drawn only for visible lines, with an incremental newline cache.
 */
@SuppressLint("AppCompatCustomView") // The editor manages its own styling and input filters.
class CodeEditText(ctx: Context) : EditText(ctx) {
    var tabStr = "    "
    var autoIndent = true
    var lang: Lang = Langs.PLAIN
        set(v) { field = v; rehighlight() }
    var pal: Palette = Palette.MIDNIGHT
    var showLineNumbers = true
        set(v) { field = v; if (ready) { gutterW = -1; updateGutter(); invalidate() } }
    var highlightLine = true
    var pinchZoom = true
    var syntaxOn = true
        set(v) { field = v; rehighlight() }
    var onCursor: (() -> Unit)? = null
    var onZoom: ((Float) -> Unit)? = null
    var wrap = false
        set(v) { if (field == v) return; field = v; setHorizontallyScrolling(!v); if (v) scrollTo(0, scrollY) }

    private val numPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply { typeface = Typeface.MONOSPACE; textAlign = Paint.Align.RIGHT }
    private val fill = Paint()
    private var gutterW = 0
    private val numCache = arrayOfNulls<String>(10_000)
    private fun numStr(n: Int): String {
        if (n !in 0 until 10_000) return n.toString()
        return numCache[n] ?: n.toString().also { numCache[n] = it }
    }
    private var lineIndex = LineIndex()

    internal fun loadText(part: CharSequence, index: LineIndex) {
        // setText sends change notifications. Keep both tabs' prepared indexes intact.
        lineIndex = LineIndex()
        setText(part, BufferType.EDITABLE)
        lineIndex = index
    }
    /** Lines in the whole document. Sets the gutter width before the text is in, since a width change lays everything out again. */
    var totalLines = 1
        set(v) { field = v; if (ready) updateGutter() }
    /** Asks the owner to add the part of a big file that is still waiting. */
    var onNeedAll: (() -> Unit)? = null
    private var appending = false
    /** More of the file is still being added after the current end. */
    var loadingMore = false

    /** Adds the next part of a file being opened. It is not an edit, so it skips the filters, undo history and full recolor. */
    fun appendLoaded(s: CharSequence) {
        val ed = text
        val a = selectionStart; val b = selectionEnd
        val atEnd = b == ed.length        // a cursor at the end follows the end of the file
        val f = ed.filters
        appending = true
        ed.filters = emptyArray()
        try { ed.append(s) } finally { ed.filters = f; appending = false }
        if (!atEnd && a >= 0 && (selectionStart != a || selectionEnd != b)) setSelection(a, b)
        if (!hlQueued && he < lastVisible()) scheduleHl(0)
    }

    override fun onTextContextMenuItem(id: Int): Boolean { onNeedAll?.invoke(); return super.onTextContextMenuItem(id) }
    private var hs = -1
    private var he = -1
    private var hlQueued = false
    private var ready = false
    private val hlRun = Runnable { hlQueued = false; highlight() }
    private val sgd = ScaleGestureDetector(ctx, object : ScaleGestureDetector.SimpleOnScaleGestureListener() {
        override fun onScale(d: ScaleGestureDetector): Boolean { onZoom?.invoke(d.scaleFactor); return true }
    })

    private fun dp(v: Int) = (v * resources.displayMetrics.density).toInt()

    // Find overlay: matches in the visible window are found on demand and painted, nothing is stored per match in the text.
    private var mq: Query? = null
    private var curS = -1
    private var curE = -1
    private var mcS = -1
    private var mcE = -1
    private var mcN = 0
    private var mcValid = false
    private val mc = IntArray(2048)
    private val matchPaint = Paint(Paint.ANTI_ALIAS_FLAG)
    private val matchPath = Path()
    /** True while the app itself edits the text (replace): skips the auto-indent filter. */
    private var rawEdit = false

    init {
        inputType = InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_FLAG_MULTI_LINE or
            InputType.TYPE_TEXT_FLAG_NO_SUGGESTIONS or InputType.TYPE_TEXT_VARIATION_VISIBLE_PASSWORD
        typeface = Typeface.MONOSPACE
        imeOptions = EditorInfo.IME_FLAG_NO_EXTRACT_UI or EditorInfo.IME_FLAG_NO_FULLSCREEN
        setHorizontallyScrolling(true)
        background = null
        gravity = Gravity.TOP or Gravity.START
        overScrollMode = OVER_SCROLL_NEVER
        isVerticalScrollBarEnabled = false
        setLineSpacing(0f, 1.18f)
        hyphenationFrequency = android.text.Layout.HYPHENATION_FREQUENCY_NONE
        // Autofill and content capture would send the whole document to other processes, and block the first frame doing it.
        if (Build.VERSION.SDK_INT >= 26) importantForAutofill = IMPORTANT_FOR_AUTOFILL_NO
        if (Build.VERSION.SDK_INT >= 30) importantForContentCapture = IMPORTANT_FOR_CONTENT_CAPTURE_NO
        filters = arrayOf(InputFilter { src, s, e, dest, ds, de ->
            // More of the file belongs after the current end, so nothing may be typed, replaced or deleted up to it yet.
            if (loadingMore && !rawEdit && dest.isNotEmpty() && de == dest.length) dest.subSequence(ds, de)
            else if (e - s > 1000) {
                // Pasted, replaced or restored by undo: fold it on the way in, before it is laid out.
                if (src is Spanned && src.getSpans(s, e, Fold::class.java).isNotEmpty()) null
                else {
                    val str = TextUtils.substring(src, s, e)
                    val folds = Fold.find(str)
                    if (folds.isEmpty()) null else Fold.apply(str, folds, 0, str.length)
                }
            } else if (!rawEdit && autoIndent && e - s == 1 && src[s] == '\n') {
                var ls = ds
                while (ls > 0 && dest[ls - 1] != '\n') ls--
                var i = ls
                while (i < ds && (dest[i] == ' ' || dest[i] == '\t')) i++
                val p = if (ds > 0) dest[ds - 1] else ' '
                "\n" + dest.subSequence(ls, i) + (if (p == '{' || p == '(' || p == '[' || p == ':') tabStr else "")
            } else null
        })
        ready = true
        setTextSize(TypedValue.COMPLEX_UNIT_SP, 14f)
    }

    fun setFont(kind: String) {
        typeface = S.fontFor(kind)
        if (ready) { updateGutter(); invalidate() }
    }

    fun applyPalette(p: Palette) {
        pal = p
        setTextColor(p.text)
        highlightColor = p.sel
        Fold.back = p.surface2; Fold.quiet = p.sub; Fold.strong = p.accent
        if (Build.VERSION.SDK_INT >= 29) {
            textCursorDrawable = GradientDrawable().apply { setColor(p.accent); setSize(dp(2), -1) }
        }
        rehighlight(); invalidate()
    }

    /** Query whose matches are painted behind the text (null = none). */
    fun setMatches(q: Query?) {
        val validQuery = q?.takeIf { it.error == null }
        if (mq === validQuery) return
        mq = validQuery
        mcValid = false
        invalidate()
    }

    /** The "current" match, painted stronger even while the find field has focus. -1 clears it. */
    fun setCurrent(s: Int, e: Int) { curS = s; curE = e; invalidate() }

    /** Replaces a range without running the input filters (so a lone "\n" replacement is not auto-indented). */
    fun replaceRaw(a: Int, b: Int, s: CharSequence) {
        rawEdit = true
        try { text.replace(a, b, s) } finally { rawEdit = false }
    }

    fun insert(s: String) {
        val a = min(selectionStart, selectionEnd); val b = max(selectionStart, selectionEnd)
        text.replace(max(a, 0), max(b, 0), s)
    }

    fun lineCol(off: Int): Pair<Int, Int> {
        val t = text
        val offset = off.coerceIn(0, t.length)
        val position = lineIndex.positionAt(t, offset)
        return Pair(position.line, offset - position.lineStart + 1)
    }

    /** Text offset just past the last line on screen. */
    fun lastVisible(): Int {
        val l = layout ?: return 0
        return l.getLineEnd(l.getLineForVertical(max(0, scrollY + height - paddingTop)))
    }

    // ---------- highlighting ----------
    private fun scheduleHl(delay: Long) {
        if (hlQueued) removeCallbacks(hlRun)
        hlQueued = true
        if (delay == 0L) postOnAnimation(hlRun) else postDelayed(hlRun, delay)
    }
    private fun rehighlight() { hs = -1; he = -1; if (ready) scheduleHl(0) }
    private fun clearSpans(ed: android.text.Editable) {
        for (sp in ed.getSpans(0, ed.length, TokenSpan::class.java)) ed.removeSpan(sp)
    }

    private fun highlight() {
        val ed = text ?: return
        val l = layout ?: return
        val lg = lang
        if (!syntaxOn || lg.pattern == null || ed.length > 8_000_000) { clearSpans(ed); hs = 0; he = Int.MAX_VALUE; invalidate(); return }
        val n = l.lineCount
        val f = l.getLineForVertical(max(0, scrollY - paddingTop))
        val la = min(n - 1, l.getLineForVertical(max(0, scrollY + height - paddingTop)))
        if (l.getLineStart(f) >= hs && l.getLineEnd(la) <= he) return
        val span = la - f + 1
        val e = min(ed.length, l.getLineEnd(min(n - 1, la + span)))
        val s = min(e, l.getLineStart(max(0, f - span - 30)))
        // Pathological window (e.g. a multi-MB minified line): leave it plain instead of freezing the UI.
        val folds = ed.getSpans(s, e, Fold::class.java).map { intArrayOf(ed.getSpanStart(it), ed.getSpanEnd(it)) }.sortedBy { it[0] }
        if (e - s - folds.sumOf { it[1] - it[0] } > 300_000) { clearSpans(ed); hs = s; he = e; invalidate(); return }
        // Match on a small String copy of the window: String.charAt is far cheaper than going through the Editable.
        // A fold becomes one character, and [real] turns a position in the copy back into one in the text.
        val win = if (folds.isEmpty()) TextUtils.substring(ed, s, e) else StringBuilder().also { b ->
            var at = s
            for (f in folds) if (f[0] >= at && f[1] <= e) { b.append(TextUtils.substring(ed, at, f[0])).append('x'); at = f[1] }
            b.append(TextUtils.substring(ed, at, e))
        }.toString()
        fun real(p: Int, end: Boolean): Int {
            var r = s + p
            for (f in folds) { if (r < f[0] || (end && r == f[0])) break; if (r > f[0]) r += f[1] - f[0] - 1 }
            return r
        }
        // Every span change makes TextView redraw, so touch only the tokens that differ from what is already there.
        val old = HashMap<Int, TokenSpan>()
        val spare = ArrayList<TokenSpan>()
        for (sp in ed.getSpans(0, ed.length, TokenSpan::class.java)) old.put(ed.getSpanStart(sp), sp)?.let { spare.add(it) }
        val fresh = ArrayList<IntArray>()
        lg.scan(win) { a0, b0, kind ->
            val a = real(a0, false); val b = real(b0, true)
            val col = when (kind) { 1 -> pal.cmt; 2 -> pal.str; 3 -> pal.num; 4 -> pal.kw; else -> pal.typ }
            val sp = old[a]
            if (sp != null && sp.color == col && ed.getSpanEnd(sp) == b) old.remove(a)
            else fresh.add(intArrayOf(a, b, col))
        }
        spare.addAll(old.values)
        for (t in fresh) {
            val sp = (if (spare.isEmpty()) null else spare.removeAt(spare.size - 1))?.also { it.color = t[2] } ?: TokenSpan(t[2])
            ed.setSpan(sp, t[0], t[1], Spanned.SPAN_EXCLUSIVE_EXCLUSIVE)
        }
        for (sp in spare) ed.removeSpan(sp)
        hs = s; he = e
        invalidate()
    }

    // ---------- gutter ----------
    private fun updateGutter() {
        val digits = max(3, totalLines.toString().length)
        val w = if (!showLineNumbers) 0 else (numPaint.measureText("0") * digits + dp(22)).toInt()
        if (w != gutterW) { gutterW = w; setPadding(if (w == 0) dp(14) else w + dp(10), dp(8), dp(6), dp(8)) }
    }

    override fun setTextSize(unit: Int, size: Float) {
        super.setTextSize(unit, size)
        if (ready) { numPaint.textSize = textSize * 0.8f; updateGutter(); invalidate(); rehighlight() }
    }

    override fun setText(t: CharSequence?, type: BufferType?) {
        if (ready) lineIndex.invalidateFrom(0)
        hs = -1; he = -1; mcValid = false; curS = -1; curE = -1
        super.setText(t, type)
    }

    override fun onTextChanged(t: CharSequence?, start: Int, before: Int, count: Int) {
        super.onTextChanged(t, start, before, count)
        if (!ready) return
        // Tail slices are already in the prepared index. Real edits invalidate the suffix.
        if (appending) { mcValid = false; return }
        lineIndex.invalidateFrom(start)
        mcValid = false; curS = -1; curE = -1
        hs = -1; he = -1
        scheduleHl(if (count + before > 200) 0 else 50)
    }

    override fun onSelectionChanged(selStart: Int, selEnd: Int) {
        super.onSelectionChanged(selStart, selEnd)
        if (ready) onCursor?.invoke()
    }

    override fun onScrollChanged(l: Int, t: Int, oldl: Int, oldt: Int) {
        super.onScrollChanged(l, t, oldl, oldt)
        if (!ready) return
        if (t != oldt && he != Int.MAX_VALUE) {
            // Avoid recoloring entire windows that fly past during a scrollbar jump.
            if (dragging || kotlin.math.abs(t - oldt) > height / 2) scheduleHl(60)
            else if (!hlQueued) {
                val layout = layout
                if (layout != null && (layout.getLineStart(layout.getLineForVertical(max(0, t - paddingTop))) < hs ||
                            lastVisible() > he)) scheduleHl(0)
            }
        }
        showThumb()
    }

    // ---------- fast scroller ----------
    private var thumbAlpha = 0f
    private var dragging = false
    private var grab = 0f
    private var hideAnim: ValueAnimator? = null
    private val hideRun = Runnable { fadeThumb() }
    private val thumbPaint = Paint(Paint.ANTI_ALIAS_FLAG)
    private val bubbleText = Paint(Paint.ANTI_ALIAS_FLAG).apply { textAlign = Paint.Align.CENTER; typeface = Typeface.DEFAULT_BOLD }

    private fun contentH() = (layout?.height ?: 0) + paddingTop + paddingBottom
    private fun maxScroll() = max(0, contentH() - height)
    private fun thumbH() = max(dp(48), (height.toLong() * height / max(1, contentH())).toInt())
    private fun thumbTop(): Float { val m = maxScroll(); return if (m == 0) 0f else scrollY.toFloat() / m * (height - thumbH()) }

    private fun showThumb() {
        if (maxScroll() <= 0) return
        hideAnim?.cancel(); hideAnim = null; thumbAlpha = 1f
        removeCallbacks(hideRun)
        if (!dragging) postDelayed(hideRun, 1100)
        invalidate()
    }

    private fun fadeThumb() {
        hideAnim = ValueAnimator.ofFloat(1f, 0f).apply {
            duration = 260
            addUpdateListener { thumbAlpha = it.animatedValue as Float; invalidate() }
            start()
        }
    }

    private fun dragTo(y: Float) {
        val th = thumbH()
        val f = ((y - th / 2f) / max(1, height - th)).coerceIn(0f, 1f)
        scrollTo(scrollX, (f * maxScroll()).toInt())
    }

    private fun drawThumb(c: Canvas, sx: Float, sy: Float) {
        if (thumbAlpha <= 0.01f || maxScroll() <= 0) return
        val tw = dp(if (dragging) 8 else 5).toFloat()
        val th = thumbH().toFloat(); val tt = thumbTop()
        val right = sx + width - dp(3)
        thumbPaint.color = pal.accent
        thumbPaint.alpha = (thumbAlpha * (if (dragging) 255 else 190)).toInt()
        c.drawRoundRect(right - tw, sy + tt, right, sy + tt + th, tw / 2, tw / 2, thumbPaint)
        if (dragging) {
            val l = layout ?: return
            val t = text
            val label = if (t.length > 2_000_000) "${(100f * scrollY / max(1, maxScroll())).toInt()}%"
                else "Ln ${lineIndex.positionAt(t, l.getLineStart(l.getLineForVertical(max(0, scrollY - paddingTop)))).line}"
            bubbleText.textSize = dp(13).toFloat()
            val w = bubbleText.measureText(label) + dp(24); val h = dp(32).toFloat()
            val r = right - tw - dp(10)
            val top = (sy + tt + th / 2 - h / 2).coerceIn(sy + dp(4), sy + height - h - dp(4))
            thumbPaint.color = pal.surface2; thumbPaint.alpha = 245
            c.drawRoundRect(r - w, top, r, top + h, h / 2, h / 2, thumbPaint)
            bubbleText.color = pal.text
            c.drawText(label, r - w / 2, top + h / 2 + bubbleText.textSize * 0.35f, bubbleText)
        }
    }

    private fun drawMatches(c: Canvas, l: Layout, t: CharSequence) {
        val q = mq
        val n = t.length
        if (n == 0 || (q == null && curS < 0)) return
        val first = l.getLineForVertical(max(0, scrollY - paddingTop))
        val last = min(l.lineCount - 1, l.getLineForVertical(max(0, scrollY + height - paddingTop)))
        // Extend to whole logical lines (bounded) so ^, $ and whole-word tests see the real neighbours.
        var ws = l.getLineStart(first)
        val lo = max(0, ws - 2000)
        while (ws > lo && t[ws - 1] != '\n') ws--
        var we = min(n, l.getLineEnd(last))
        val hi = min(n, we + 2000)
        while (we < hi && t[we] != '\n') we++
        if (we - ws > 800_000) return                       // pathological window (huge minified line): skip
        if (q != null && (!mcValid || ws != mcS || we != mcE)) {
            mcS = ws; mcE = we; mcN = 0
            try {
                val win = TextUtils.substring(t, ws, we)
                q.forEach(win, 0) { s, e ->
                    if (e > s) { mc[mcN++] = ws + s; mc[mcN++] = ws + e }
                    mcN < mc.size - 2
                }
            } catch (_: Throwable) { mcN = 0 }
            mcValid = true
        }
        val n0 = c.save()
        c.translate(paddingLeft.toFloat(), paddingTop.toFloat())
        if (q != null && mcN > 0) {
            matchPaint.color = (pal.accent and 0xFFFFFF) or 0x44000000
            var i = 0
            while (i < mcN) {
                if (mc[i] != curS || mc[i + 1] != curE) { l.getSelectionPath(mc[i], mc[i + 1], matchPath); c.drawPath(matchPath, matchPaint) }
                i += 2
            }
        }
        if (curS in 0 until curE && curE <= n && curS < we && curE > ws) {
            matchPaint.color = (pal.accent and 0xFFFFFF) or 0x70000000
            l.getSelectionPath(curS, curE, matchPath); c.drawPath(matchPath, matchPaint)
        }
        c.restoreToCount(n0)
    }

    private fun drawGutter(c: Canvas, l: android.text.Layout, t: CharSequence, curLine: Int, sx: Float, sy: Int) {
        fill.color = pal.bg
        c.drawRect(sx, sy.toFloat(), sx + gutterW, (sy + height).toFloat(), fill)
        fill.color = pal.divider
        c.drawRect(sx + gutterW - 1, sy.toFloat(), sx + gutterW, (sy + height).toFloat(), fill)
        val first = l.getLineForVertical(max(0, sy - paddingTop))
        val last = min(l.lineCount - 1, l.getLineForVertical(max(0, sy + height - paddingTop)))
        var ln = lineIndex.positionAt(t, l.getLineStart(first)).line
        for (i in first..last) {
            val s = l.getLineStart(i)
            val start = s == 0 || t[s - 1] == '\n'
            if (i > first && start) ln++
            if (start) {
                numPaint.color = if (i == curLine) pal.accent else pal.gutter
                c.drawText(numStr(ln), sx + gutterW - dp(10), (paddingTop + l.getLineBaseline(i)).toFloat(), numPaint)
            }
        }
    }

    override fun onDraw(c: Canvas) {
        val l = layout
        if (!ready || l == null) { super.onDraw(c); return }
        if (hs < 0 && !hlQueued) scheduleHl(0)
        val sx = scrollX.toFloat(); val sy = scrollY
        val t = text
        val sel = max(0, selectionStart)
        val curLine = l.getLineForOffset(min(sel, t.length))
        if (highlightLine) {
            fill.color = pal.band
            c.drawRect(sx, (paddingTop + l.getLineTop(curLine)).toFloat(), sx + width, (paddingTop + l.getLineBottom(curLine)).toFloat(), fill)
        }
        drawMatches(c, l, t)
        super.onDraw(c)
        if (gutterW > 0) drawGutter(c, l, t, curLine, sx, sy)
        drawThumb(c, sx, sy.toFloat())
    }

    override fun onTouchEvent(e: MotionEvent): Boolean {
        when (e.actionMasked) {
            MotionEvent.ACTION_DOWN -> if (e.x >= width - dp(30) && maxScroll() > 0 && thumbAlpha > 0.05f) {
                val tt = thumbTop()
                if (e.y >= tt - dp(14) && e.y <= tt + thumbH() + dp(14)) {
                    dragging = true
                    grab = e.y - (tt + thumbH() / 2f)
                    hideAnim?.cancel(); removeCallbacks(hideRun); thumbAlpha = 1f
                    parent?.requestDisallowInterceptTouchEvent(true)
                    invalidate()
                    return true
                }
            }
            MotionEvent.ACTION_MOVE -> if (dragging) { dragTo(e.y - grab); return true }
            MotionEvent.ACTION_UP, MotionEvent.ACTION_CANCEL -> if (dragging) {
                dragging = false
                postDelayed(hideRun, 900); invalidate()
                return true
            }
        }
        if (e.actionMasked == MotionEvent.ACTION_DOWN) { downX = e.x; downY = e.y }
        if (e.actionMasked == MotionEvent.ACTION_UP) {
            val shown = tapFold(e)
            if (shown >= 0) { cancelTouch(e); requestFocus(); setSelection(shown); return true }
        }
        if (pinchZoom) {
            sgd.onTouchEvent(e)
            if (sgd.isInProgress) return true
        }
        return super.onTouchEvent(e)
    }

    /** What is folded now, as (start, end, 1 for data). */
    fun folds(): List<IntArray> {
        val ed = text
        return ed.getSpans(0, ed.length, Fold::class.java).map { intArrayOf(ed.getSpanStart(it), ed.getSpanEnd(it), if (it.data) 1 else 0) }
    }

    private var downX = 0f
    private var downY = 0f

    private fun cancelTouch(e: MotionEvent) {
        val c = MotionEvent.obtain(e); c.action = MotionEvent.ACTION_CANCEL
        super.onTouchEvent(c); c.recycle()
    }

    /** Shows the next part of a long line when its label is tapped. Returns where that part starts, or -1. */
    private fun tapFold(e: MotionEvent): Int {
        val slop = android.view.ViewConfiguration.get(context).scaledTouchSlop
        if (e.eventTime - e.downTime > android.view.ViewConfiguration.getLongPressTimeout() || Math.abs(e.x - downX) > slop || Math.abs(e.y - downY) > slop) return -1
        val l = layout ?: return -1
        val x = e.x + scrollX - paddingLeft; val y = e.y + scrollY - paddingTop
        val line = l.getLineForVertical(y.toInt())
        val ed = text
        val f = ed.getSpans(l.getLineStart(line), l.getLineEnd(line), Fold::class.java).firstOrNull { !it.data && it.hit(x, y) } ?: return -1
        val s = ed.getSpanStart(f); val end = ed.getSpanEnd(f)
        val next = Fold.find(TextUtils.substring(ed, s, end))
        val more = next.lastOrNull()?.takeIf { it[2] == 0 }
        // Fold the data in the new part first, so it is never laid out unfolded.
        for (n in next) if (n[2] == 1) ed.setSpan(Fold(true), s + n[0], s + n[1], Spanned.SPAN_EXCLUSIVE_EXCLUSIVE)
        if (more != null) ed.setSpan(f, s + more[0], end, Spanned.SPAN_EXCLUSIVE_EXCLUSIVE) else ed.removeSpan(f)
        rehighlight()
        return s
    }

    override fun onKeyDown(k: Int, e: KeyEvent): Boolean {
        if (k == KeyEvent.KEYCODE_TAB && !e.isShiftPressed) { insert(tabStr); return true }
        return super.onKeyDown(k, e)
    }
}
