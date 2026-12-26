package app.codeeditor

import android.app.Activity
import android.app.AlertDialog
import android.content.res.ColorStateList
import android.graphics.Color
import android.graphics.Typeface
import android.graphics.drawable.GradientDrawable
import android.graphics.drawable.RippleDrawable
import android.os.Bundle
import android.text.SpannableString
import android.text.Spanned
import android.text.style.ForegroundColorSpan
import android.util.TypedValue
import android.view.Gravity
import android.view.View
import android.view.ViewGroup
import android.widget.*

private const val MATCH = ViewGroup.LayoutParams.MATCH_PARENT
private const val WRAP = ViewGroup.LayoutParams.WRAP_CONTENT

private val accentNames = mapOf(
    0xFF7AA2F7 to "blue", 0xFFBB9AF7 to "purple", 0xFFFF79C6 to "pink", 0xFFFF6B6B to "red", 0xFFFF9E64 to "orange",
    0xFFF2C94C to "yellow", 0xFF9ECE6A to "green", 0xFF2AC3DE to "cyan", 0xFF3B5BDB to "dark blue"
).mapKeys { it.key.toInt() }

class SettingsActivity : Activity() {
    private lateinit var pal: Palette
    private lateinit var preview: TextView
    private var scroll: ScrollView? = null
    private val sample = "// Code Editor preview\nfun greet(name: String): String {\n    val answer = 42\n    return \"Hello, \$name! \$answer\"\n}\n"

    override fun onCreate(b: Bundle?) { super.onCreate(b); render() }

    // ------------------------------------------------------------ helpers
    private fun dp(v: Int) = (v * resources.displayMetrics.density).toInt()
    private fun lp(w: Int, h: Int, wt: Float = 0f) = LinearLayout.LayoutParams(w, h, wt)
    private fun rr(color: Int, r: Int) = GradientDrawable().apply { setColor(color); cornerRadius = dp(r).toFloat() }
    private fun ripple(r: Int) = RippleDrawable(ColorStateList.valueOf((pal.accent and 0xFFFFFF) or 0x33000000), null, rr(Color.WHITE, r))
    private fun onAccent() = if (pal.dark) pal.bg else Color.WHITE

    private fun tv(t: String, sp: Float, color: Int, bold: Boolean = false) = TextView(this).apply {
        text = t; textSize = sp; setTextColor(color)
        if (bold) typeface = Typeface.create("sans-serif-medium", Typeface.NORMAL)
    }

    private fun divider() = View(this).apply { setBackgroundColor(pal.divider) }

    private fun header(t: String) = tv(t, 15f, pal.accent, true).apply {
        setPadding(dp(16), dp(24), dp(16), dp(8))
        if (android.os.Build.VERSION.SDK_INT >= 28) isAccessibilityHeading = true
    }

    private fun card(vararg rows: View): View {
        val c = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL; background = rr(pal.surface, 16) }
        rows.forEachIndexed { i, r ->
            if (i > 0) c.addView(divider(), lp(MATCH, 1).apply { leftMargin = dp(16) })
            c.addView(r)
        }
        return c
    }

    private fun changed(key: String) { if (key == "theme" || key == "accent") render() else refreshPreview() }

    // ------------------------------------------------------------ rows
    private fun switchRow(title: String, sub: String?, key: String): View {
        val ctx = this
        val row = LinearLayout(ctx).apply { orientation = LinearLayout.HORIZONTAL; gravity = Gravity.CENTER_VERTICAL; setPadding(dp(16), dp(12), dp(12), dp(12)); minimumHeight = dp(56)
            background = ripple(16) }
        val col = LinearLayout(ctx).apply { orientation = LinearLayout.VERTICAL }
        col.addView(tv(title, 16f, pal.text))
        if (sub != null) col.addView(tv(sub, 13f, pal.sub))
        val states = arrayOf(intArrayOf(android.R.attr.state_checked), intArrayOf())
        val sw = Switch(ctx).apply {
            isChecked = S.bool(ctx, key); contentDescription = title
            thumbTintList = ColorStateList(states, intArrayOf(pal.accent, pal.sub))
            trackTintList = ColorStateList(states, intArrayOf((pal.accent and 0xFFFFFF) or 0x55000000, pal.divider))
            setOnCheckedChangeListener { _, v -> S.set(ctx, key, v); changed(key) }
        }
        row.setOnClickListener { sw.toggle() }
        row.addView(col, lp(0, WRAP, 1f)); row.addView(sw)
        return row
    }

    private fun slider(title: String, key: String, lo: Float, hi: Float, step: Float, fmt: (Float) -> String): View {
        val ctx = this
        val cur = S.float(ctx, key)
        val box = LinearLayout(ctx).apply { orientation = LinearLayout.VERTICAL; setPadding(dp(16), dp(12), dp(16), dp(6)) }
        val head = LinearLayout(ctx).apply { orientation = LinearLayout.HORIZONTAL }
        val label = tv(fmt(cur), 14f, pal.accent, true)
        head.addView(tv(title, 16f, pal.text), lp(0, WRAP, 1f)); head.addView(label)
        val sb = SeekBar(ctx).apply {
            max = Math.round((hi - lo) / step)
            progress = Math.round((cur - lo) / step); contentDescription = title
            progressTintList = ColorStateList.valueOf(pal.accent)
            thumbTintList = ColorStateList.valueOf(pal.accent)
            progressBackgroundTintList = ColorStateList.valueOf(pal.divider)
            setOnSeekBarChangeListener(object : SeekBar.OnSeekBarChangeListener {
                override fun onProgressChanged(s: SeekBar?, p: Int, u: Boolean) {
                    val v = Math.round((lo + p * step) * 100) / 100f
                    S.set(ctx, key, v); label.text = fmt(v); changed(key)
                }
                override fun onStartTrackingTouch(s: SeekBar?) {}
                override fun onStopTrackingTouch(s: SeekBar?) {}
            })
        }
        box.addView(head); box.addView(sb, lp(MATCH, dp(36)))
        return box
    }

    private fun chips(title: String, key: String, opts: List<Pair<String, Any>>): View {
        val ctx = this
        val box = LinearLayout(ctx).apply { orientation = LinearLayout.VERTICAL; setPadding(dp(16), dp(12), dp(16), dp(12)) }
        box.addView(tv(title, 16f, pal.text))
        val row = LinearLayout(ctx).apply { orientation = LinearLayout.HORIZONTAL; setPadding(0, dp(8), 0, 0) }
        val hs = HorizontalScrollView(ctx).apply { isHorizontalScrollBarEnabled = false; addView(row) }
        val views = ArrayList<TextView>()
        fun paint() {
            views.forEachIndexed { i, v ->
                val sel = S.any(ctx, key) == opts[i].second
                v.background = rr(if (sel) pal.accent else pal.surface2, 22); v.isSelected = sel
                v.setTextColor(if (sel) onAccent() else pal.text)
            }
        }
        opts.forEachIndexed { i, (label, value) ->
            val v = tv(label, 14f, pal.text).apply {
                gravity = Gravity.CENTER; setPadding(dp(16), 0, dp(16), 0)
                setOnClickListener { S.set(ctx, key, value); paint(); changed(key) }
            }
            views.add(v); row.addView(v, lp(WRAP, dp(44)).apply { rightMargin = dp(8) })
        }
        paint(); box.addView(hs)
        return box
    }

    private fun themeRow(): View {
        val ctx = this
        val box = LinearLayout(ctx).apply { orientation = LinearLayout.VERTICAL; setPadding(dp(16), dp(12), dp(8), dp(14)) }
        box.addView(tv("Theme", 16f, pal.text))
        val row = LinearLayout(ctx).apply { orientation = LinearLayout.HORIZONTAL; setPadding(0, dp(10), 0, 0) }
        val hs = HorizontalScrollView(ctx).apply { isHorizontalScrollBarEnabled = false; addView(row) }
        val cur = S.str(ctx, "theme")
        for (n in listOf("System") + Palette.ALL.map { it.name }) {
            val p = if (n == "System") S.base(ctx) else Palette.ALL.first { it.name == n }
            val sel = cur == n
            val card = LinearLayout(ctx).apply {
                orientation = LinearLayout.VERTICAL; setPadding(dp(12), dp(10), dp(12), dp(10))
                background = GradientDrawable().apply { setColor(p.bg); cornerRadius = dp(14).toFloat(); setStroke(dp(2), if (sel) pal.accent else pal.divider) }
                contentDescription = "$n theme"; isSelected = sel
                setOnClickListener { S.set(ctx, "theme", n); render() }
            }
            card.addView(TextView(ctx).apply { text = "Aa"; textSize = 17f; setTextColor(p.text); typeface = Typeface.create("sans-serif-medium", Typeface.NORMAL) })
            for ((w, col) in listOf(44 to p.kw, 30 to p.str, 52 to p.num)) {
                card.addView(View(ctx).apply { background = rr(col, 3) }, lp(dp(w), dp(5)).apply { topMargin = dp(6) })
            }
            card.addView(TextView(ctx).apply { text = n; textSize = 12f; setTextColor(p.sub); setPadding(0, dp(8), 0, 0); maxLines = 1 })
            row.addView(card, lp(dp(112), WRAP).apply { rightMargin = dp(10) })
        }
        box.addView(hs)
        return box
    }

    private fun accentRow(): View {
        val ctx = this
        val box = LinearLayout(ctx).apply { orientation = LinearLayout.VERTICAL; setPadding(dp(16), dp(12), dp(8), dp(14)) }
        box.addView(tv("Accent colour", 16f, pal.text))
        val row = LinearLayout(ctx).apply { orientation = LinearLayout.HORIZONTAL; setPadding(0, dp(10), 0, 0) }
        val hs = HorizontalScrollView(ctx).apply { isHorizontalScrollBarEnabled = false; addView(row) }
        val cur = S.int(ctx, "accent")
        val opts = listOf(0 to S.base(ctx).accent) + listOf(
            0xFF7AA2F7, 0xFFBB9AF7, 0xFFFF79C6, 0xFFFF6B6B, 0xFFFF9E64, 0xFFF2C94C, 0xFF9ECE6A, 0xFF2AC3DE, 0xFF3B5BDB
        ).map { it.toInt() to it.toInt() }
        for ((value, color) in opts) {
            val v = TextView(ctx).apply {
                gravity = Gravity.CENTER; textSize = 13f; text = if (value == 0) "A" else ""
                setTextColor(if (Color.luminance(color) > 0.5) Color.BLACK else Color.WHITE)
                typeface = Typeface.create("sans-serif-medium", Typeface.NORMAL)
                background = GradientDrawable().apply {
                    shape = GradientDrawable.OVAL; setColor(color)
                    if (cur == value) setStroke(dp(3), pal.text)
                }
                isSelected = cur == value
                contentDescription = if (value == 0) "Theme accent" else "Accent ${accentNames[value]}"
                setOnClickListener { S.set(ctx, "accent", value); render() }
            }
            row.addView(v, lp(dp(44), dp(44)).apply { rightMargin = dp(12) })
        }
        box.addView(hs)
        return box
    }

    private fun refreshPreview() {
        val c = this
        preview.typeface = S.fontFor(S.str(c, "family"))
        preview.setTextSize(TypedValue.COMPLEX_UNIT_SP, S.float(c, "font").coerceIn(8f, 22f))
        preview.setLineSpacing(0f, S.float(c, "spacing"))
        preview.letterSpacing = S.float(c, "letter")
        preview.setTextColor(pal.text)
        val sp = SpannableString(sample)
        if (S.bool(c, "syntax")) {
            Langs.forName("a.kt").scan(sample) { a, b, kind ->
                val col = when (kind) { 1 -> pal.cmt; 2 -> pal.str; 3 -> pal.num; 4 -> pal.kw; else -> pal.typ }
                sp.setSpan(ForegroundColorSpan(col), a, b, Spanned.SPAN_EXCLUSIVE_EXCLUSIVE)
            }
        }
        preview.text = sp
    }

    // ------------------------------------------------------------ screen
    private fun render() {
        val sy = scroll?.scrollY ?: 0
        pal = S.palette(this)
        setContentView(build())
        window.statusBarColor = pal.surface
        window.navigationBarColor = pal.bg
        systemBarIcons(dark = !pal.dark)
        scroll?.post { scroll?.scrollTo(0, sy) }
    }

    private fun build(): View {
        val ctx = this
        val root = LinearLayout(ctx).apply { orientation = LinearLayout.VERTICAL; fitsSystemWindows = true; setBackgroundColor(pal.bg) }

        val top = LinearLayout(ctx).apply { orientation = LinearLayout.HORIZONTAL; gravity = Gravity.CENTER_VERTICAL; setPadding(dp(6), 0, dp(16), 0); setBackgroundColor(pal.surface) }
        val back = ImageView(ctx).apply {
            setImageDrawable(PathIcon(Icons.BACK, dp(24), pal.text)); scaleType = ImageView.ScaleType.CENTER
            background = ripple(22); describe("Back"); setOnClickListener { finish() }
        }
        top.addView(back, lp(dp(48), dp(48)))
        top.addView(tv("Settings", 19f, pal.text, true), lp(0, WRAP, 1f).apply { leftMargin = dp(6) })
        root.addView(top, lp(MATCH, dp(56)))

        val sv = ScrollView(ctx).apply { isVerticalScrollBarEnabled = false; overScrollMode = View.OVER_SCROLL_NEVER }
        scroll = sv
        val col = LinearLayout(ctx).apply { orientation = LinearLayout.VERTICAL; setPadding(dp(14), dp(14), dp(14), dp(36)) }
        sv.addView(col)
        root.addView(sv, lp(MATCH, 0, 1f))

        preview = TextView(ctx).apply {
            setPadding(dp(16), dp(14), dp(16), dp(14))
            background = GradientDrawable().apply { setColor(pal.bg); cornerRadius = dp(16).toFloat(); setStroke(dp(1), pal.divider) }
        }
        refreshPreview()
        col.addView(preview, lp(MATCH, WRAP))

        col.addView(header("Appearance"))
        col.addView(card(themeRow(), accentRow()))

        col.addView(header("Text"))
        col.addView(card(
            slider("Font size", "font", 8f, 32f, 1f) { "${it.toInt()} sp" },
            chips("Font", "family", listOf("Monospace" to "mono", "Serif mono" to "serifmono", "Sans" to "sans", "Serif" to "serif")),
            slider("Line spacing", "spacing", 1.0f, 2.0f, 0.05f) { "×%.2f".format(it) },
            slider("Letter spacing", "letter", 0f, 0.1f, 0.01f) { "%.2f".format(it) }
        ))

        col.addView(header("Editing"))
        col.addView(card(
            switchRow("Word wrap", "Wrap long lines instead of scrolling sideways", "wrap"),
            switchRow("Auto-indent", "Keep indentation and indent after { ( [ :", "indent"),
            switchRow("Syntax highlighting", "Colour code by language", "syntax"),
            chips("Tab size", "tab", listOf("2 spaces" to 2, "4 spaces" to 4, "8 spaces" to 8)),
            switchRow("Insert tab character", "Tab key inserts \\t instead of spaces", "useTabs"),
            switchRow("Pinch to zoom", "Two-finger zoom changes text size", "pinch")
        ))

        col.addView(header("Display"))
        col.addView(card(
            switchRow("Line numbers", null, "lnums"),
            switchRow("Highlight current line", null, "curline"),
            switchRow("Symbol bar", "Quick keys above the keyboard", "symbols"),
            switchRow("Status bar", "Line, column, language and encoding", "status"),
            switchRow("Keep screen on", "Prevent the screen from sleeping while editing", "awake")
        ))

        col.addView(header("Files"))
        col.addView(card(
            switchRow("Auto-save", "Save changed files when you leave the app", "autosave"),
            switchRow("Trim trailing whitespace", "Applied when saving", "trim"),
            switchRow("Newline at end of file", "Add a final line break when saving", "finalnl")
        ))

        val reset = tv("Reset all settings", 16f, if (pal.dark) 0xFFFF6B6B.toInt() else 0xFFC0272D.toInt(), true).apply {
            gravity = Gravity.CENTER; setPadding(0, dp(16), 0, dp(16)); background = rr(pal.surface, 16)
            setOnClickListener {
                AlertDialog.Builder(ctx, dialogTheme(pal))
                    .setMessage("Restore every setting to its default?")
                    .setPositiveButton("Reset") { _, _ -> S.reset(ctx); render() }
                    .setNegativeButton("Cancel", null).showStyled(pal)
            }
        }
        col.addView(reset, lp(MATCH, WRAP).apply { topMargin = dp(24) })
        col.addView(tv("Code Editor ${BuildConfig.VERSION_NAME}", 12f, pal.sub).apply { gravity = Gravity.CENTER; setPadding(0, dp(16), 0, 0) }, lp(MATCH, WRAP))
        return root
    }
}
