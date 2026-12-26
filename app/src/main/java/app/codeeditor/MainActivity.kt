package app.codeeditor

import android.app.Activity
import android.app.AlertDialog
import android.content.*
import android.content.res.ColorStateList
import android.graphics.*
import android.graphics.drawable.*
import android.net.Uri
import android.os.Bundle
import android.provider.OpenableColumns
import android.text.InputType
import android.text.TextUtils
import android.util.TypedValue
import android.view.*
import android.view.inputmethod.EditorInfo
import android.view.inputmethod.InputMethodManager
import android.widget.*
import java.util.concurrent.Executors
import java.util.concurrent.Future
import java.util.concurrent.TimeUnit
import kotlin.math.max
import kotlin.math.min

private const val MATCH = ViewGroup.LayoutParams.MATCH_PARENT
private const val WRAP = ViewGroup.LayoutParams.WRAP_CONTENT
private const val LARGE_SEARCH_DOCUMENT = 200_000
private const val OPEN = 1
private const val SAVE_AS = 2
private const val TAB_TOP = 6         // dp above the tabs

class MainActivity : Activity() {

    private class Doc(var uri: Uri?, var name: String, var text: String = "", var crlf: Boolean = false) {
        var dirty = false; var rev = 0; var sel = 0; var scroll = 0; var seen = 0; var lines = 0; var longLine = false; var folds: List<IntArray> = emptyList()
    }

    private data class AutoSave(val doc: Doc, val uri: Uri, val text: String, val crlf: Boolean, val revision: Int)

    private val docs = ArrayList<Doc>()
    private var cur = 0
    private var loading = false
    private var fontSp = 14f
    private var lines = 1
    private var appliedSp = 0f
    private val findRun = Runnable { find(true, true) }
    // search state
    private var optCase = false
    private var optWord = false
    private var optRegex = false
    private var replaceOn = false
    private var snap: String? = null          // String copy of the document, rebuilt only after an edit
    private var snapDoc: Doc? = null
    private var snapRev = -1
    private var cachedQuery: Query? = null
    @Volatile private var findGen = 0
    @Volatile private var searchGen = 0
    private val searchEx = Executors.newSingleThreadExecutor()
    private val chipPainters = ArrayList<() -> Unit>()
    private lateinit var pal: Palette
    private var started = false
    private var kbLocked = false
    private lateinit var lockBtn: ImageView
    private lateinit var symBar: View
    private lateinit var symDiv: View
    private lateinit var statusBar: View
    private lateinit var root: LinearLayout
    private lateinit var editor: CodeEditText
    private lateinit var findBtn: ImageView
    private lateinit var addBtn: ImageView
    private lateinit var tabsRow: LinearLayout
    private lateinit var tabsScroll: HorizontalScrollView
    private lateinit var findBar: LinearLayout
    private lateinit var findField: EditText
    private lateinit var replaceField: EditText
    private lateinit var replaceRow: LinearLayout
    private lateinit var countV: TextView
    private lateinit var st1: TextView
    private lateinit var st2: TextView
    private val themers = ArrayList<() -> Unit>()
    private val tabLabels = ArrayList<TextView>()
    private val tabDots = ArrayList<View>()
    private lateinit var symRow: LinearLayout
    private val io = Executors.newSingleThreadExecutor()

    /** The part of a big file that is not in the editor yet, from [tailAt] on. The first page is shown without waiting for it. */
    private var tail: String? = null
    private var tailAt = 0
    private var tailFolds: List<IntArray> = emptyList()
    private var tailStep = 0
    private val tailRun = Runnable { addTail(false) }
    private var appliedVersion = -1

    private fun pickFiles() = launch(OPEN, Intent(Intent.ACTION_OPEN_DOCUMENT).setType("*/*").putExtra(Intent.EXTRA_ALLOW_MULTIPLE, true))
    private fun pickTarget(name: String) =
        launch(SAVE_AS, Intent(Intent.ACTION_CREATE_DOCUMENT).setType("application/octet-stream").putExtra(Intent.EXTRA_TITLE, name))
    private fun launch(code: Int, i: Intent) {
        try { startActivityForResult(i, code) } catch (_: ActivityNotFoundException) { toast("No file picker found on this device") }
    }

    override fun onActivityResult(code: Int, result: Int, data: Intent?) {
        super.onActivityResult(code, result, data)
        if (result != RESULT_OK || data == null) return
        if (code == OPEN) {
            val found = LinkedHashSet<Uri>()
            data.data?.let { found.add(it) }
            data.clipData?.let { c -> for (i in 0 until c.itemCount) c.getItemAt(i).uri?.let { found.add(it) } }
            found.forEach { openUri(it) }
        } else if (code == SAVE_AS) {
            val u = data.data ?: return
            val d = docs[cur]
            d.uri = u; d.name = nameOf(u)
            editor.lang = Langs.forName(d.name)
            refreshTabs(); updateStatus()
            save()
        }
    }

    private val statsRun = Runnable {
        updateStatus()
        if (findBar.visibility == View.VISIBLE) refreshMatchUi()   // keep "3 of 12" and the highlights in step with edits / tab switches
    }

    private fun countLines(t: String): Int { var n = 1; var i = t.indexOf('\n'); while (i >= 0) { n++; i = t.indexOf('\n', i + 1) }; return n }
    /** True if a line is still long once its data is folded. */
    private fun hasLongLine(t: String, folds: List<IntArray>): Boolean {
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
    private fun newlines(t: CharSequence, from: Int, to: Int): Int { var n = 0; for (i in from until to) if (t[i] == '\n') n++; return n }

    // ------------------------------------------------------------ lifecycle
    override fun onCreate(b: Bundle?) {
        super.onCreate(b)
        // Read the file while the screen is being built, so a normal-sized one is there in the first frame.
        val uri = intent?.takeIf { it.action == Intent.ACTION_VIEW }?.data
        val early = uri?.let { keepAccess(it); io.submit(java.util.concurrent.Callable { readDoc(it) }) }
        pal = S.palette(this)
        optCase = S.bool(this, "sCase"); optWord = S.bool(this, "sWord"); optRegex = S.bool(this, "sRegex")
        buildUi()
        setContentView(root)
        editor.requestFocus()
        applySettings(pal)
        val first = early?.let { try { it.get(120, TimeUnit.MILLISECONDS) } catch (_: Exception) { null } }
        docs.add(first ?: Doc(null, "untitled.txt"))
        loadDoc()
        if (early != null && first == null) io.execute { deliver(uri, early) }
    }

    @Deprecated("Deprecated in Java")
    override fun onBackPressed() {
        if (findBar.visibility == View.VISIBLE) toggleFind(false)
        else if (docs.any { it.dirty }) confirm("Discard unsaved changes and exit?", "Exit") { finish() }
        else finish()
    }

    override fun onNewIntent(intent: Intent) { super.onNewIntent(intent); handleIntent(intent) }
    override fun onResume() {
        super.onResume()
        if (started && appliedVersion != S.version) applySettings()
        started = true
    }

    override fun onConfigurationChanged(c: android.content.res.Configuration) {
        super.onConfigurationChanged(c)
        if (S.str(this, "theme") == "System") applySettings() else refreshTabs()        // tab widths follow the screen
    }

    /** Keeps the cursor in the editor after a menu or dialog, instead of letting the first button take the focus. */
    override fun onWindowFocusChanged(hasFocus: Boolean) {
        super.onWindowFocusChanged(hasFocus)
        if (hasFocus && findBar.visibility != View.VISIBLE && currentFocus !is EditText) editor.requestFocus()
    }

    override fun onStop() {
        super.onStop()
        S.set(this, "font", fontSp)
        if (S.bool(this, "autosave")) autoSaveAll()
    }

    override fun onDestroy() {
        if (::findField.isInitialized) findField.removeCallbacks(findRun)
        editor.removeCallbacks(statsRun); editor.removeCallbacks(tailRun)
        invalidateSearch()
        searchEx.shutdownNow()
        super.onDestroy()
    }

    private fun prepare(t0: String, crlf: Boolean): String {
        var t = t0
        if (S.bool(this, "trim")) t = trimTrailing(t)
        if (S.bool(this, "finalnl") && t.isNotEmpty() && !t.endsWith("\n")) t += "\n"
        return if (crlf) t.replace("\n", "\r\n") else t
    }

    private fun writeDocument(uri: Uri, text: String, crlf: Boolean) {
        val bytes = prepare(text, crlf).toByteArray(Charsets.UTF_8)
        val stream = contentResolver.openOutputStream(uri, "wt") ?: throw java.io.IOException("No output stream")
        stream.use { it.write(bytes) }
    }

    private fun trimTrailing(t: String): String {
        val sb = StringBuilder(t.length)
        var i = 0; val n = t.length
        while (i < n) {
            var e = t.indexOf('\n', i); if (e < 0) e = n
            var k = e
            while (k > i && t[k - 1].isWhitespace()) k--
            sb.append(t, i, k)
            if (e < n) sb.append('\n')
            i = e + 1
        }
        return sb.toString()
    }

    private fun autoSaveAll() {
        if (docs[cur].dirty) addTail(true)
        val pending = docs.mapIndexedNotNull { i, d ->
            val uri = d.uri ?: return@mapIndexedNotNull null
            if (!d.dirty) return@mapIndexedNotNull null
            AutoSave(d, uri, if (i == cur) editor.text.toString() else d.text, d.crlf, d.rev)
        }
        if (pending.isEmpty()) return
        io.execute {
            val saved = pending.filter { entry ->
                try {
                    writeDocument(entry.uri, entry.text, entry.crlf)
                    true
                } catch (_: Exception) { false }
            }
            if (saved.isEmpty()) return@execute
            runOnUiThread {
                if (isDestroyed) return@runOnUiThread
                var changed = false
                for (entry in saved) {
                    val d = entry.doc
                    if (d in docs && d.uri == entry.uri && d.rev == entry.revision && d.dirty) {
                        d.dirty = false
                        changed = true
                    }
                }
                if (changed) { markTabs(); updateStatus() }
            }
        }
    }

    private fun refreshLock() {
        val fg = if (kbLocked) (if (pal.dark) pal.bg else Color.WHITE) else pal.text
        lockBtn.setImageDrawable(PathIcon(if (kbLocked) Icons.LOCK else Icons.KEYBOARD, dp(22), fg))
        lockBtn.describe(if (kbLocked) "Unlock keyboard" else "Lock keyboard")
        lockBtn.discRipple(pal.accent, fill = if (kbLocked) pal.accent else null)
    }

    private fun setKbLock(on: Boolean) {
        kbLocked = on
        editor.setShowSoftInputOnFocus(!on)
        val imm = getSystemService(INPUT_METHOD_SERVICE) as InputMethodManager
        if (on) imm.hideSoftInputFromWindow(editor.windowToken, 0)
        else { editor.requestFocus(); imm.showSoftInput(editor, 0) }
        refreshLock()
        toast(if (on) "Keyboard locked" else "Keyboard unlocked")
    }

    private fun applySettings(palette: Palette = S.palette(this)) {
        pal = palette
        appliedVersion = S.version
        applyTheme()
        editor.apply {
            applyWrap(docs.getOrNull(cur))
            showLineNumbers = S.bool(context, "lnums")
            highlightLine = S.bool(context, "curline")
            syntaxOn = S.bool(context, "syntax")
            autoIndent = S.bool(context, "indent")
            pinchZoom = S.bool(context, "pinch")
            tabStr = if (S.bool(context, "useTabs")) "\t" else " ".repeat(S.int(context, "tab"))
            setFont(S.str(context, "family"))
            letterSpacing = S.float(context, "letter")
            setLineSpacing(0f, S.float(context, "spacing"))
        }
        fontSp = S.float(this, "font")
        appliedSp = fontSp
        editor.setTextSize(TypedValue.COMPLEX_UNIT_SP, fontSp)
        val sym = if (S.bool(this, "symbols")) View.VISIBLE else View.GONE
        symBar.visibility = sym; symDiv.visibility = sym
        statusBar.visibility = if (S.bool(this, "status")) View.VISIBLE else View.GONE
        if (S.bool(this, "awake")) window.addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)
        else window.clearFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)
        if (docs.isNotEmpty()) { refreshTabs(); updateStatus() }
    }

    override fun dispatchKeyEvent(e: KeyEvent): Boolean {
        if (e.action == KeyEvent.ACTION_DOWN && e.isCtrlPressed) {
            when (e.keyCode) {
                KeyEvent.KEYCODE_S -> { save(); return true }
                KeyEvent.KEYCODE_F -> { toggleFind(true); return true }
                KeyEvent.KEYCODE_H -> { toggleFind(true, true); return true }
                KeyEvent.KEYCODE_O -> { pickFiles(); return true }
            }
        }
        if (e.action == KeyEvent.ACTION_DOWN && e.keyCode == KeyEvent.KEYCODE_F3 && findBar.visibility == View.VISIBLE) {
            find(!e.isShiftPressed); return true
        }
        return super.dispatchKeyEvent(e)
    }

    private fun handleIntent(i: Intent?) {
        if (i != null && i.action == Intent.ACTION_VIEW) i.data?.let { openUri(it) }
    }

    // ------------------------------------------------------------ UI helpers
    private fun dp(v: Int) = (v * resources.displayMetrics.density).toInt()
    private fun lp(w: Int, h: Int, wt: Float = 0f) = LinearLayout.LayoutParams(w, h, wt)
    private fun themed(f: () -> Unit) { themers.add(f) }
    private fun toast(s: String) = Toast.makeText(this, s, Toast.LENGTH_SHORT).show()

    private fun rr(color: Int, r: Int) = GradientDrawable().apply { setColor(color); cornerRadius = dp(r).toFloat() }
    private fun ripple(color: Int, r: Int, base: Drawable? = null): Drawable =
        RippleDrawable(ColorStateList.valueOf((color and 0xFFFFFF) or 0x33000000), base, rr(Color.WHITE, r))

    private fun mkIcon(path: Glyph, label: String, glyph: Int, color: Int, click: () -> Unit) =
        ImageView(this).apply {
            val ic = PathIcon(path, dp(glyph), color)
            setImageDrawable(ic); tag = ic
            scaleType = ImageView.ScaleType.CENTER
            discRipple(pal.accent, if (glyph < 20) 32 else 40)
            describe(label)
            setOnClickListener { click() }
        }

    private fun barIcon(path: Glyph, label: String, click: () -> Unit): ImageView {
        val v = mkIcon(path, label, 22, pal.text, click)
        themed { (v.tag as PathIcon).tintColor = pal.text; v.discRipple(pal.accent); v.invalidate() }
        return v
    }

    private fun divider(): View {
        val v = View(this)
        themed { v.setBackgroundColor(pal.divider) }
        return v
    }

    private fun buildUi() {
        root = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL; fitsSystemWindows = true }
        themed { root.setBackgroundColor(pal.bg) }

        // ---- top bar: tabs on the left, actions on the right
        val top = LinearLayout(this).apply { orientation = LinearLayout.HORIZONTAL; setPadding(0, 0, dp(4), 0) }
        // The line under the bar is part of its background, so the active tab can cover it and run into the code.
        themed { top.background = LayerDrawable(arrayOf(ColorDrawable(pal.divider), ColorDrawable(pal.surface))).apply { setLayerInset(1, 0, 0, 0, 1) } }
        tabsScroll = HorizontalScrollView(this).apply { isHorizontalScrollBarEnabled = false; overScrollMode = View.OVER_SCROLL_NEVER }
        tabsRow = LinearLayout(this).apply { orientation = LinearLayout.HORIZONTAL; setPadding(dp(8), 0, dp(8), 0) }
        tabsScroll.addView(tabsRow, FrameLayout.LayoutParams(WRAP, MATCH))
        top.addView(tabsScroll, lp(0, MATCH, 1f))
        tabsScroll.isHorizontalFadingEdgeEnabled = true; tabsScroll.setFadingEdgeLength(dp(20))
        addBtn = barIcon(Icons.ADD, "New or open") { }
        addBtn.setOnClickListener { showActionMenu(addBtn, pal, addActions()) }
        findBtn = barIcon(Icons.SEARCH, "Find") { toggleFind() }
        themed { paintFindButton() }
        val more = barIcon(Icons.MORE, "More options") { }
        more.setOnClickListener { showMenu(more) }
        for (b in listOf(addBtn, findBtn, barIcon(Icons.SAVE, "Save") { save() }, more)) {
            b.setPadding(0, dp(TAB_TOP), 0, 0)      // same center line as the tabs
            top.addView(b, lp(dp(44), MATCH))
        }
        root.addView(top, lp(MATCH, dp(52)))

        findBar = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL; visibility = View.GONE; setPadding(dp(10), dp(5), dp(4), dp(5)) }
        root.addView(findBar, lp(MATCH, WRAP))

        // ---- editor
        editor = CodeEditText(this)
        editor.onNeedAll = { addTail(true) }
        editor.onCursor = { if (!loading) updateStatus() }
        editor.onZoom = { f ->
            fontSp = (fontSp * f).coerceIn(8f, 32f)
            val q = Math.round(fontSp * 2f) / 2f           // each size change re-lays-out the whole document
            if (q != appliedSp) { appliedSp = q; editor.setTextSize(TypedValue.COMPLEX_UNIT_SP, q) }
        }
        editor.addTextChangedListener(object : android.text.TextWatcher {
            override fun beforeTextChanged(s: CharSequence?, a: Int, b: Int, c: Int) {
                if (!loading && s != null) lines -= newlines(s, a, a + b)
            }
            override fun onTextChanged(s: CharSequence?, a: Int, b: Int, c: Int) {
                if (!loading && s != null) { lines += newlines(s, a, a + c); editor.totalLines = lines }
            }
            override fun afterTextChanged(s: android.text.Editable?) {
                if (loading || docs.isEmpty()) return
                val d = docs[cur]
                d.rev++
                invalidateSearch()
                if (!d.dirty) { d.dirty = true; markTabs(); updateStatus() }
                scheduleStats()
            }
        })
        root.addView(editor, lp(MATCH, 0, 1f))

        // ---- symbol bar
        symDiv = divider()
        root.addView(symDiv, lp(MATCH, 1))
        val sym = HorizontalScrollView(this).apply { isHorizontalScrollBarEnabled = false; overScrollMode = View.OVER_SCROLL_NEVER }
        symRow = LinearLayout(this).apply { orientation = LinearLayout.HORIZONTAL; gravity = Gravity.CENTER_VERTICAL; setPadding(dp(5), 0, dp(5), 0) }
        sym.isHorizontalFadingEdgeEnabled = true; sym.setFadingEdgeLength(dp(20))
        sym.addView(symRow, FrameLayout.LayoutParams(WRAP, MATCH))
        themed { sym.setBackgroundColor(pal.surface) }
        // Offscreen for the first frame and cheap to add right after it, so the editor appears sooner.
        symRow.post { addSymbolKeys() }
        val wrapBar = LinearLayout(this).apply { orientation = LinearLayout.HORIZONTAL; gravity = Gravity.CENTER_VERTICAL }
        themed { wrapBar.setBackgroundColor(pal.surface) }
        lockBtn = mkIcon(Icons.KEYBOARD, "Lock keyboard", 22, pal.text) { setKbLock(!kbLocked) }
        themed { refreshLock() }
        wrapBar.addView(lockBtn, lp(dp(44), MATCH).apply { leftMargin = dp(4) })
        wrapBar.addView(barIcon(Icons.UNDO, "Undo") { editor.onTextContextMenuItem(android.R.id.undo) }, lp(dp(44), MATCH))
        wrapBar.addView(barIcon(Icons.REDO, "Redo") { editor.onTextContextMenuItem(android.R.id.redo) }, lp(dp(44), MATCH).apply { rightMargin = dp(4) })
        wrapBar.addView(divider(), lp(1, dp(22)))
        wrapBar.addView(sym, lp(0, MATCH, 1f))
        symBar = wrapBar
        root.addView(wrapBar, lp(MATCH, dp(46)))

        // ---- status bar
        val st = LinearLayout(this).apply { orientation = LinearLayout.HORIZONTAL; gravity = Gravity.CENTER_VERTICAL; setPadding(dp(7), 0, dp(14), 0) }
        st1 = TextView(this).apply {
            textSize = 11f; maxLines = 1; includeFontPadding = false; ellipsize = TextUtils.TruncateAt.END; gravity = Gravity.CENTER_VERTICAL; setPadding(dp(8), 0, dp(4), 0)
            describe(null, "Go to line"); setOnClickListener { gotoLine() }
        }
        st2 = TextView(this).apply { textSize = 11f; maxLines = 1; includeFontPadding = false; ellipsize = TextUtils.TruncateAt.START; gravity = Gravity.END }
        themed { st.setBackgroundColor(pal.surface); st1.setTextColor(pal.sub); st2.setTextColor(pal.sub); st1.background = ripple(pal.accent, 6) }
        // Shared by weight: with WRAP every cursor move would lay out the whole screen again.
        st.addView(st1, lp(0, MATCH, 1f)); st.addView(st2, lp(0, WRAP, 1.6f))
        statusBar = st
        root.addView(st, lp(MATCH, max(dp(22), st1.lineHeight + dp(6))))        // taller only for large text
    }

    private fun addSymbolKeys() {
        val firstThemer = themers.size
        val gap = dp(5) / 2
        val keys = listOf("TAB", "{", "}", "(", ")", "[", "]", "<", ">", ";", ":", "\"", "'", "=", "+", "-", "*", "/", "\\", "|", "&", "!", "?", "#", "\$", "%", "_", "~", "`", ",", ".")
        for (k in keys) {
            val t = TextView(this).apply {
                text = k; gravity = Gravity.CENTER; textSize = if (k == "TAB") 12f else 16f; includeFontPadding = false; typeface = Typeface.MONOSPACE
                describe(symbolNames[k])
                setOnClickListener { editor.insert(if (k == "TAB") editor.tabStr else k) }
            }
            themed {
                t.setTextColor(if (k == "TAB") pal.accent else pal.text)
                // The key is drawn smaller than the view, so the gaps between keys can be tapped too.
                t.background = InsetDrawable(ripple(pal.accent, 8, rr(pal.surface2, 8)), gap, dp(6), gap, dp(6))
                t.setPadding(0, 0, 0, 0)
            }
            symRow.addView(t, lp(if (k == "TAB") dp(51) else dp(41), MATCH))
        }
        themers.subList(firstThemer, themers.size).forEach { it() }
    }

    private fun applyTheme() {
        themers.forEach { it() }
        editor.applyPalette(pal)
        window.statusBarColor = pal.surface
        window.navigationBarColor = pal.surface
        window.setBackgroundDrawable(ColorDrawable(pal.bg))
        systemBarIcons(dark = !pal.dark)
    }

    private fun paintFindButton() {
        (findBtn.tag as PathIcon).tintColor = if (findBar.visibility == View.VISIBLE) pal.accent else pal.text
        findBtn.isSelected = findBar.visibility == View.VISIBLE
        findBtn.invalidate()
    }

    private fun refreshTabs() {
        tabsRow.removeAllViews(); tabLabels.clear(); tabDots.clear()
        var activeChip: View? = null
        val screen = resources.configuration.screenWidthDp
        val icons = !narrow()
        addBtn.visibility = if (narrow()) View.GONE else View.VISIBLE
        // What the bar leaves for a name: the screen without the four buttons, the rest of a tab, and a peek at the next one.
        val nameMax = dp((screen - 12 - 69 - if (icons) 4 * 44 + 24 + (if (docs.size > 1) 16 else 0) else 3 * 44).coerceIn(64, 200))
        docs.forEachIndexed { i, d ->
            val active = i == cur
            if (i > 0 && !active && i - 1 != cur) {
                tabsRow.addView(View(this).apply { setBackgroundColor(pal.sub and 0xFFFFFF or 0x40000000) },
                    lp(dp(1), dp(18)).apply { gravity = Gravity.CENTER_VERTICAL; topMargin = dp(TAB_TOP / 2) })
            }
            val chip = LinearLayout(this).apply {
                orientation = LinearLayout.HORIZONTAL; gravity = Gravity.CENTER_VERTICAL
                background = RippleDrawable(ColorStateList.valueOf((pal.accent and 0xFFFFFF) or 0x33000000),
                    if (active) tabShape(pal.bg) else null, tabShape(Color.WHITE))
                setPadding(dp(14), 0, if (active) 0 else dp(6), 0)       // after the background, which brings its own
                isSelected = active
                setOnClickListener { switchTo(i) }
                setOnLongClickListener { renameDoc(i); true }
            }
            if (icons) {
                val (bl, bc) = Badges.of(Langs.forName(d.name).name)
                chip.addView(ImageView(this).apply { scaleType = ImageView.ScaleType.FIT_XY; setImageDrawable(FileBadge(bl, bc, false)) },
                    lp(dp(16), dp(19)).apply { rightMargin = dp(8) })
            }
            val t = TextView(this).apply {
                textSize = 14f; maxLines = 1; text = d.name
                ellipsize = TextUtils.TruncateAt.MIDDLE; maxWidth = nameMax
                setTextColor(if (active) pal.text else pal.sub)
                if (active) typeface = Typeface.create("sans-serif-medium", Typeface.NORMAL)
            }
            tabLabels.add(t)
            chip.addView(t, lp(WRAP, WRAP))
            val dot = View(this).apply { background = rr(pal.accent, 4) }
            tabDots.add(dot)
            chip.addView(dot, lp(dp(7), dp(7)).apply { leftMargin = dp(8) })
            if (active) {
                chip.addView(mkIcon(Icons.CLOSE, "Close ${d.name}", 14, pal.sub) { closeTab(i) }, lp(dp(40), MATCH))
                activeChip = chip
            }
            tabsRow.addView(chip, lp(WRAP, MATCH).apply { topMargin = dp(TAB_TOP) })
        }
        markTabs()
        val ac = activeChip ?: return
        tabsScroll.post {
            val from = tabsScroll.scrollX; val w = tabsScroll.width
            if (ac.left < from || ac.width > w) tabsScroll.smoothScrollTo(max(0, ac.left - dp(8)), 0)
            else if (ac.right > from + w) tabsScroll.smoothScrollTo(ac.right - w, 0)
        }
    }

    /** Rounded at the top, square where it meets the code. The lower corners are pushed out of view, as mixed corners draw slowly. */
    private fun tabShape(color: Int): Drawable = InsetDrawable(rr(color, 12), 0, 0, 0, -dp(12))

    /** Shows which files are unsaved without rebuilding or moving the tabs. */
    private fun markTabs() {
        if (tabLabels.size != docs.size) { refreshTabs(); return }
        docs.forEachIndexed { i, d ->
            tabDots[i].visibility = if (d.dirty) View.VISIBLE else View.INVISIBLE
            tabLabels[i].contentDescription = d.name + if (d.dirty) ", unsaved" else ""
        }
    }

    private fun updateStatus() {
        if (docs.isEmpty()) return
        val d = docs[cur]
        val (ln, col) = editor.lineCol(max(0, editor.selectionStart))
        val sel = kotlin.math.abs(editor.selectionEnd - editor.selectionStart)
        st1.text = "Ln $ln, Col $col" + if (sel > 0) "  ·  $sel selected" else ""
        st2.text = if (d.uri == null) "Not saved yet  ·  ${editor.lang.name}" else "${editor.lang.name}  ·  UTF-8  ·  ${if (d.crlf) "CRLF" else "LF"}" + if (lines > 0) (if (lines == 1) "  ·  1 line" else "  ·  %,d lines".format(lines)) else ""
    }

    private fun scheduleStats() { editor.removeCallbacks(statsRun); editor.postDelayed(statsRun, 350) }

    // ------------------------------------------------------------ documents
    private fun saveState() {
        addTail(true)
        docs.getOrNull(cur)?.let { it.seen = editor.lastVisible(); it.folds = editor.folds(); it.text = editor.text.toString(); it.sel = editor.selectionStart; it.scroll = editor.scrollY; it.lines = lines }
    }

    private fun loadDoc() {
        invalidateSearch()
        val d = docs[cur]
        loading = true
        editor.lang = Langs.forName(d.name)
        val full = d.text
        lines = if (d.lines > 0) d.lines else countLines(full)
        editor.totalLines = lines
        val cut = firstPart(full, max(d.sel, d.seen))
        editor.removeCallbacks(tailRun)
        tail = if (cut < full.length) full else null
        tailAt = cut; tailStep = 16_000
        editor.loadingMore = false      // setText runs the input filters too, so the guard goes on after it
        applyWrap(d)
        tailFolds = d.folds
        editor.setText(Fold.apply(full, d.folds, 0, cut), TextView.BufferType.EDITABLE)
        if (tail != null) { editor.loadingMore = true; editor.postDelayed(tailRun, 30) }
        loading = false
        d.text = ""
        editor.setSelection(d.sel.coerceIn(0, editor.length()))
        val sy = d.scroll
        editor.post { editor.scrollTo(editor.scrollX, sy) }
        refreshTabs(); updateStatus(); scheduleStats()
    }

    /** Minified files keep everything on one huge line, which Android can only draw quickly when it is wrapped. */
    private fun applyWrap(d: Doc?) { editor.wrap = d?.longLine == true || S.bool(this, "wrap") }

    /** Where to stop the part shown at once: past [need], with a few screens of lines, and always after a line break. */
    private fun firstPart(t: String, need: Int): Int {
        if (t.length < 24_000) return t.length
        var i = max(need, 0); var n = 0
        while (i < need + 8_000 || (n < 200 && i < need + 48_000)) {
            i = t.indexOf('\n', i) + 1
            if (i == 0) return t.length
            n++
        }
        return i
    }

    /** Adds more of a big file, a slice per frame so scrolling stays smooth, or [all] of it when something needs the whole text. */
    private fun addTail(all: Boolean) {
        val t = tail ?: return
        editor.removeCallbacks(tailRun)
        val nl = if (all || t.length - tailAt <= tailStep) -1 else t.indexOf('\n', tailAt + tailStep)
        val end = if (nl < 0) t.length else nl + 1
        val began = System.nanoTime()
        loading = true
        try { editor.appendLoaded(Fold.apply(t, tailFolds, tailAt, end)) } finally { loading = false }
        // Aim for 10 ms a frame, whatever the speed of the phone.
        val speed = 10_000_000f / max(1L, System.nanoTime() - began)
        tailStep = (tailStep * speed.coerceIn(0.5f, 2f)).toInt().coerceIn(12_000, 1_000_000)
        tailAt = end
        if (end == t.length) { tail = null; editor.loadingMore = false; updateStatus() } else editor.postOnAnimation(tailRun)
    }

    private fun switchTo(i: Int) {
        if (i == cur) return
        saveState(); cur = i; loadDoc()
    }

    private fun addDoc(d: Doc, replaceBlank: Boolean) {
        val c = docs.getOrNull(cur)
        if (replaceBlank && docs.size == 1 && c != null && c.uri == null && !c.dirty && editor.length() == 0) { docs[0] = d; cur = 0 }
        else { saveState(); docs.add(d); cur = docs.size - 1 }
        loadDoc()
    }

    private fun newFile() {
        var n = 1; var name = "untitled.txt"
        while (docs.any { it.name == name }) { n++; name = "untitled-$n.txt" }
        addDoc(Doc(null, name), false)
    }

    private fun closeTab(i: Int) {
        val go = {
            docs.removeAt(i)
            if (docs.isEmpty()) { docs.add(Doc(null, "untitled.txt")); cur = 0; loadDoc() }
            else if (i < cur) { cur--; refreshTabs() }
            else if (i == cur) { cur = min(cur, docs.size - 1); loadDoc() }
            else refreshTabs()
        }
        val d = docs[i]
        if (d.dirty) confirm("Close ${d.name} without saving?", "Discard") { go() } else go()
    }

    private fun confirm(msg: String, ok: String, run: () -> Unit) {
        AlertDialog.Builder(this, dialogTheme(pal)).setMessage(msg)
            .setPositiveButton(ok) { _, _ -> run() }.setNegativeButton("Cancel", null).showStyled(pal)
    }

    private fun nameOf(u: Uri, fallback: String = u.lastPathSegment?.substringAfterLast('/') ?: "file.txt"): String {
        try {
            contentResolver.query(u, arrayOf(OpenableColumns.DISPLAY_NAME), null, null, null)?.use {
                if (it.moveToFirst()) it.getString(0)?.takeIf { name -> name.isNotBlank() }?.let { return it }
            }
        } catch (_: Exception) {}
        return fallback
    }

    private fun decode(b: ByteArray): String = when {
        b.size >= 2 && b[0] == 0xFF.toByte() && b[1] == 0xFE.toByte() -> String(b, 2, b.size - 2, Charsets.UTF_16LE)
        b.size >= 2 && b[0] == 0xFE.toByte() && b[1] == 0xFF.toByte() -> String(b, 2, b.size - 2, Charsets.UTF_16BE)
        b.size >= 3 && b[0] == 0xEF.toByte() && b[1] == 0xBB.toByte() && b[2] == 0xBF.toByte() -> String(b, 3, b.size - 3, Charsets.UTF_8)
        else -> String(b, Charsets.UTF_8)
    }

    /** Reads at most [cap] bytes; fails as soon as the stream is bigger instead of loading a huge file into memory first. */
    private fun readCapped(ins: java.io.InputStream, cap: Int): ByteArray {
        val out = java.io.ByteArrayOutputStream(1 shl 16)
        val buf = ByteArray(1 shl 16)
        var total = 0
        while (true) {
            val n = ins.read(buf)
            if (n < 0) break
            total += n
            if (total > cap) throw Exception("File is larger than 24 MB")
            out.write(buf, 0, n)
        }
        return out.toByteArray()
    }

    private fun keepAccess(uri: Uri) {
        try {
            contentResolver.takePersistableUriPermission(uri, Intent.FLAG_GRANT_READ_URI_PERMISSION or Intent.FLAG_GRANT_WRITE_URI_PERMISSION)
        } catch (_: Exception) {}
    }

    private fun openUri(uri: Uri) {
        keepAccess(uri)
        val existing = docs.indexOfFirst { it.uri == uri }
        if (existing >= 0) { switchTo(existing); return }
        val job = java.util.concurrent.FutureTask { readDoc(uri) }
        io.execute { job.run(); deliver(uri, job) }
    }

    /** Runs on [io]. */
    private fun deliver(uri: Uri, job: Future<Doc>) {
        try {
            val d = job.get()
            runOnUiThread { if (!isDestroyed) addDoc(d, true) }
        } catch (e: Exception) {
            val why = (e.cause ?: e).message
            val name = nameOf(uri)
            runOnUiThread { toast("Can't open $name: $why") }
        }
    }

    private fun readDoc(uri: Uri): Doc {
        val name = nameOf(uri)
        val bytes = contentResolver.openInputStream(uri)!!.use { readCapped(it, 24_000_000) }
        val utf16 = bytes.size >= 2 && ((bytes[0] == 0xFF.toByte() && bytes[1] == 0xFE.toByte()) || (bytes[0] == 0xFE.toByte() && bytes[1] == 0xFF.toByte()))
        if (!utf16) for (i in 0 until min(bytes.size, 8192)) if (bytes[i] == 0.toByte()) throw Exception("This looks like a binary file")
        var s = decode(bytes)
        val crlf = s.contains("\r\n")
        if (crlf) s = s.replace("\r\n", "\n")
        Langs.forName(name).let { it.pattern; it.words }        // compile the highlighting rules here, not on the UI thread
        return Doc(uri, name, s, crlf).also { it.lines = countLines(s); it.folds = Fold.find(s); it.longLine = hasLongLine(s, it.folds) }
    }

    private fun save() {
        val d = docs[cur]
        if (d.uri == null) { pickTarget(d.name); return }
        addTail(true)
        val raw = editor.text.toString()
        val rev = d.rev
        io.execute {
            try {
                writeDocument(d.uri!!, raw, d.crlf)
                runOnUiThread { if (d.rev == rev) d.dirty = false; markTabs(); updateStatus(); toast("Saved") }
            } catch (e: Exception) {
                runOnUiThread { toast("Couldn't save here — choose Save as…"); pickTarget(d.name) }
            }
        }
    }

    // ------------------------------------------------------------ find / goto
    private fun buildFindControls() {
        val firstThemer = themers.size
        findField = EditText(this).apply {
            hint = "Find"; textSize = 14f; isSingleLine = true
            imeOptions = EditorInfo.IME_ACTION_SEARCH; setPadding(dp(12), 0, dp(12), 0)
        }
        replaceField = EditText(this).apply {
            hint = "Replace with"; textSize = 14f; isSingleLine = true
            imeOptions = EditorInfo.IME_ACTION_DONE; setPadding(dp(12), 0, dp(12), 0)
        }
        countV = TextView(this).apply { textSize = 12f; maxLines = 1; gravity = Gravity.END or Gravity.CENTER_VERTICAL; ellipsize = TextUtils.TruncateAt.END }
        themed {
            findBar.background = LayerDrawable(arrayOf(ColorDrawable(pal.divider), ColorDrawable(pal.bg))).apply { setLayerInset(1, 0, 0, 0, 1) }
            findField.background = rr(pal.surface, 10); findField.setTextColor(pal.text); findField.setHintTextColor(pal.sub)
            replaceField.background = rr(pal.surface, 10); replaceField.setTextColor(pal.text); replaceField.setHintTextColor(pal.sub)
            countV.setTextColor(pal.sub)
        }
        findField.setOnEditorActionListener { _, _, _ -> find(true); true }
        replaceField.setOnEditorActionListener { _, _, _ -> replaceOne(); true }
        findField.addTextChangedListener(object : android.text.TextWatcher {
            override fun beforeTextChanged(s: CharSequence?, a: Int, b: Int, c: Int) {}
            override fun onTextChanged(s: CharSequence?, a: Int, b: Int, c: Int) {}
            override fun afterTextChanged(s: android.text.Editable?) {
                invalidateSearch()
                findField.removeCallbacks(findRun)
                if (editor.length() > LARGE_SEARCH_DOCUMENT) findField.postDelayed(findRun, 220) else find(true, true)
            }
        })
        val rowA = LinearLayout(this).apply { orientation = LinearLayout.HORIZONTAL; gravity = Gravity.CENTER_VERTICAL }
        rowA.addView(findField, lp(0, dp(44), 1f))
        rowA.addView(barIcon(Icons.UP, "Previous match") { find(false) }, lp(dp(44), dp(44)))
        rowA.addView(barIcon(Icons.DOWN, "Next match") { find(true) }, lp(dp(44), dp(44)))
        rowA.addView(barIcon(Icons.CLOSE, "Close find") { toggleFind(false) }, lp(dp(44), dp(44)))
        findBar.addView(rowA, lp(MATCH, WRAP))

        val rowB = LinearLayout(this).apply { orientation = LinearLayout.HORIZONTAL; gravity = Gravity.CENTER_VERTICAL; setPadding(0, dp(4), dp(6), 0) }
        val chipLp = { lp(WRAP, dp(40)).apply { rightMargin = dp(6) } }
        rowB.addView(toggleChip("Aa", "Match case", { optCase }) { optCase = it; S.set(this, "sCase", it); find(true, true) }, chipLp())
        rowB.addView(toggleChip("W", "Whole word", { optWord }) { optWord = it; S.set(this, "sWord", it); find(true, true) }, chipLp())
        rowB.addView(toggleChip(".*", "Regular expression", { optRegex }) { optRegex = it; S.set(this, "sRegex", it); find(true, true) }, chipLp())
        rowB.addView(toggleChip("Replace", "Show replace", { replaceOn }) { setReplaceVisible(it) }, chipLp())
        rowB.addView(countV, lp(0, WRAP, 1f))
        findBar.addView(rowB, lp(MATCH, WRAP))

        replaceRow = LinearLayout(this).apply { orientation = LinearLayout.HORIZONTAL; gravity = Gravity.CENTER_VERTICAL; visibility = View.GONE; setPadding(0, dp(4), 0, 0) }
        replaceRow.addView(replaceField, lp(0, dp(44), 1f))
        replaceRow.addView(textBtn("Replace") { replaceOne() }, lp(WRAP, dp(44)).apply { leftMargin = dp(6) })
        replaceRow.addView(textBtn("All") { replaceAll() }, lp(WRAP, dp(44)).apply { leftMargin = dp(2); rightMargin = dp(6) })
        findBar.addView(replaceRow, lp(MATCH, WRAP))
        themers.subList(firstThemer, themers.size).forEach { it() }
    }

    private fun textBtn(label: String, click: () -> Unit): TextView {
        val t = TextView(this).apply {
            text = label; gravity = Gravity.CENTER; textSize = 13f; setPadding(dp(12), 0, dp(12), 0)
            typeface = Typeface.create("sans-serif-medium", Typeface.NORMAL)
        }
        themed { t.setTextColor(pal.accent); t.background = ripple(pal.accent, 10) }
        t.setOnClickListener { click() }
        return t
    }

    /** Small on/off chip. [set] receives the new value and does whatever the toggle means. */
    private fun toggleChip(label: String, name: String, get: () -> Boolean, set: (Boolean) -> Unit): TextView {
        val t = TextView(this).apply {
            text = label; gravity = Gravity.CENTER; textSize = 13f; typeface = Typeface.MONOSPACE
            setPadding(dp(12), 0, dp(12), 0); minWidth = dp(44)
        }
        val paint = {
            val on = get()
            t.describe("$name, ${if (on) "on" else "off"}", name)
            t.setTextColor(if (on) pal.accent else pal.sub)
            t.background = if (on) rr((pal.accent and 0xFFFFFF) or 0x33000000, 12) else ripple(pal.accent, 12)
        }
        themed(paint)
        chipPainters.add(paint)
        t.setOnClickListener { set(!get()); paint() }
        return t
    }

    private fun setReplaceVisible(on: Boolean) {
        replaceOn = on
        replaceRow.visibility = if (on) View.VISIBLE else View.GONE
        if (on) replaceField.requestFocus()
    }

    private fun toggleFind(show: Boolean = findBar.visibility != View.VISIBLE, replace: Boolean = false) {
        if (show && !::findField.isInitialized) buildFindControls()
        findBar.visibility = if (show) View.VISIBLE else View.GONE
        paintFindButton()
        if (show) {
            val a = min(editor.selectionStart, editor.selectionEnd); val b = max(editor.selectionStart, editor.selectionEnd)
            var prefilled = false
            if (a >= 0 && b - a in 1..200) {
                val sel = editor.text.subSequence(a, b).toString()
                if (!sel.contains('\n')) { findField.setText(sel); prefilled = true }   // the text watcher runs the search
            }
            if (replace) { setReplaceVisible(true); chipPainters.forEach { it() } }
            if (!prefilled) refreshMatchUi()
            val f = if (replace) replaceField else findField
            f.requestFocus()
            if (f === findField) findField.selectAll()
            (getSystemService(INPUT_METHOD_SERVICE) as InputMethodManager).showSoftInput(f, 0)
        } else {
            findField.removeCallbacks(findRun)
            editor.setMatches(null); editor.setCurrent(-1, -1)
            invalidateSearch()
            snap = null; snapDoc = null                     // free the String copy of the document
            editor.requestFocus()
        }
    }

    private fun query(): Query? {
        val q = findField.text.toString()
        if (q.isEmpty()) { cachedQuery = null; return null }
        val previous = cachedQuery
        if (previous != null && previous.text == q && previous.cs == optCase &&
            previous.word == optWord && previous.regex == optRegex) return previous
        return Query(q, optCase, optWord, optRegex).also { cachedQuery = it }
    }

    private fun invalidateSearch() {
        findGen++
        searchGen++
    }

    /** String copy of the document; reused until the next edit (search never touches the live Editable). */
    private fun snapshot(): String {
        addTail(true)
        val d = docs[cur]
        val s = snap
        if (s != null && snapDoc === d && snapRev == d.rev) return s
        return editor.text.toString().also { snap = it; snapDoc = d; snapRev = d.rev }
    }

    /** Re-applies the highlights and the match count without moving the cursor. */
    private fun refreshMatchUi() {
        val q = query()
        editor.setMatches(q)
        if (q == null || q.error != null) {
            countV.text = if (q != null) "Invalid pattern" else ""
            editor.setCurrent(-1, -1)
            searchGen++
            return
        }
        updateCount(q, snapshot())
    }

    /** Counts matches on a background thread; a newer search cancels an older one. */
    private fun updateCount(q: Query, t: String) {
        val gen = ++searchGen
        val ss = editor.selectionStart; val se = editor.selectionEnd
        val lim = 100_000
        searchEx.execute {
            if (gen != searchGen) return@execute
            var total = 0; var before = 0; var atSel = false
            try {
                q.forEach(t, 0, cancelled = { gen != searchGen }) { s, e ->
                    total++
                    if (s < ss) before++
                    if (s == ss && e == se) atSel = true
                    total < lim
                }
            } catch (_: Throwable) { return@execute }
            if (gen != searchGen) return@execute
            val all = if (total >= lim) "%,d+".format(lim) else "%,d".format(total)
            val label = when {
                total == 0 -> "No results"
                atSel -> "%,d of %s".format(before + 1, all)
                else -> "$all found"
            }
            runOnUiThread { if (gen == searchGen) countV.text = label }
        }
    }

    private fun find(fwd: Boolean, incremental: Boolean = false) {
        findField.removeCallbacks(findRun)
        invalidateSearch()
        val gen = findGen
        val q = query()
        editor.setMatches(q)
        if (q == null || q.error != null) {
            countV.text = if (q != null) "Invalid pattern" else ""
            editor.setCurrent(-1, -1)
            return
        }
        val t = snapshot()
        val ss = max(0, editor.selectionStart); val se = max(0, editor.selectionEnd)
        val cancelled = { gen != findGen }
        val locate = {
            if (fwd) q.findNext(t, if (incremental) ss else se, if (incremental) -1 else se, cancelled)
                ?: q.findNext(t, 0, cancelled = cancelled)
            else q.findPrev(t, ss, cancelled) ?: q.findPrev(t, t.length + 1, cancelled)
        }
        if (t.length > LARGE_SEARCH_DOCUMENT || q.regex) {
            searchEx.execute {
                if (cancelled()) return@execute
                val result = try { locate() } catch (_: Exception) { return@execute }
                runOnUiThread { if (!cancelled()) showFindResult(result, q, t) }
            }
        } else showFindResult(locate(), q, t)
    }

    private fun showFindResult(r: IntArray?, q: Query, t: String) {
        if (r == null) {
            editor.setCurrent(-1, -1); countV.text = "No results"; searchGen++
            return
        }
        editor.setSelection(r[0], r[1])
        editor.setCurrent(r[0], r[1])
        reveal(r[0])
        updateCount(q, t)
    }

    /** Replaces the selected match (if the selection is one) and moves on to the next; otherwise just selects the next match. */
    private fun replaceOne() {
        val q = query() ?: return
        if (q.error != null) { toast(q.error ?: "Invalid pattern"); return }
        val t = snapshot()
        val a = min(editor.selectionStart, editor.selectionEnd); val b = max(editor.selectionStart, editor.selectionEnd)
        val rep = replaceField.text.toString()
        val r = try { if (a >= 0 && b > a) q.replacementFor(t, a, b, rep) else null }
            catch (e: Exception) { toast("Replace failed: ${e.message}"); return }
        if (r == null) { find(true); return }
        editor.replaceRaw(a, b, r)
        editor.setSelection(a + r.length)
        find(true, true)
    }

    private fun replaceAll() {
        val q = query() ?: return
        if (q.error != null) { toast(q.error ?: "Invalid pattern"); return }
        val d = docs[cur]
        val t = snapshot()
        val rev = d.rev
        val rep = replaceField.text.toString()
        val ss = max(0, editor.selectionStart)
        toast("Replacing…")
        searchEx.execute {
            val res = try { q.replaceAll(t, rep) }
                catch (e: Throwable) { runOnUiThread { toast("Replace failed: ${e.message}") }; return@execute }
            runOnUiThread {
                if (docs.getOrNull(cur) !== d || d.rev != rev) { toast("Text changed meanwhile — run it again"); return@runOnUiThread }
                if (res == null) { toast("No matches"); return@runOnUiThread }
                editor.replaceRaw(res.start, res.end, res.text)
                // keep the cursor where it was, shifted by the size change
                val delta = res.text.length - (res.end - res.start)
                val pos = when { ss <= res.start -> ss; ss >= res.end -> ss + delta; else -> res.start }
                editor.setSelection(pos.coerceIn(0, editor.length()))
                toast("Replaced %,d occurrence%s".format(res.count, if (res.count == 1) "" else "s"))
            }
        }
    }

    // ------------------------------------------------------------ rename
    private fun renameDoc(i: Int) {
        val d = docs.getOrNull(i) ?: return
        val et = EditText(this).apply { setText(d.name); isSingleLine = true; imeOptions = EditorInfo.IME_ACTION_DONE }
        val box = FrameLayout(this).apply { setPadding(dp(20), dp(8), dp(20), 0); addView(et) }
        val dlg = AlertDialog.Builder(this, dialogTheme(pal)).setTitle("Rename file").setView(box)
            .setPositiveButton("Rename") { _, _ -> doRename(d, et.text.toString().trim()) }
            .setNegativeButton("Cancel", null).create()
        et.setOnEditorActionListener { _, actionId, event ->
            if (event?.keyCode == KeyEvent.KEYCODE_ENTER) {
                if (event.action == KeyEvent.ACTION_UP) dlg.getButton(AlertDialog.BUTTON_POSITIVE).performClick()
                true
            } else if (actionId == EditorInfo.IME_ACTION_DONE) {
                dlg.getButton(AlertDialog.BUTTON_POSITIVE).performClick()
                true
            } else false
        }
        dlg.setOnShowListener {
            et.requestFocus()
            val dot = d.name.lastIndexOf('.')
            et.setSelection(0, if (dot > 0) dot else d.name.length)     // select the base name, keep the extension
            dlg.window?.setSoftInputMode(WindowManager.LayoutParams.SOFT_INPUT_STATE_ALWAYS_VISIBLE)
        }
        dlg.show(); dlg.style(pal)
    }

    private fun doRename(d: Doc, newName: String) {
        if (newName.isEmpty() || newName == d.name) return
        if (newName.contains('/') || newName.contains('\u0000')) { toast("Invalid file name"); return }
        val u = d.uri
        if (u == null) { applyRename(d, null, newName); return }        // not saved yet: only the suggested name changes
        io.execute {
            try {
                val res: Uri = if (u.scheme == "file") {
                    val f = java.io.File(u.path ?: throw Exception("Bad path"))
                    val target = java.io.File(f.parentFile, newName)
                    if (target.exists()) throw Exception("A file with that name already exists")
                    if (!f.renameTo(target)) throw Exception("Rename failed")
                    Uri.fromFile(target)
                } else {
                    android.provider.DocumentsContract.renameDocument(contentResolver, u, newName)
                        ?: throw Exception("this location doesn't support renaming — use Save as…")
                }
                // Some providers return a new URI before its display name is available.
                val displayName = nameOf(res, newName)
                runOnUiThread { applyRename(d, res, displayName) }
            } catch (e: Exception) {
                runOnUiThread { toast("Can't rename: ${e.message ?: "not supported here"}") }
            }
        }
    }

    private fun applyRename(d: Doc, nu: Uri?, displayName: String) {
        if (nu != null) {
            d.uri = nu
            try { contentResolver.takePersistableUriPermission(nu, Intent.FLAG_GRANT_READ_URI_PERMISSION or Intent.FLAG_GRANT_WRITE_URI_PERMISSION) } catch (_: Exception) {}
        }
        d.name = displayName
        if (docs.getOrNull(cur) === d) editor.lang = Langs.forName(d.name)     // new extension → new syntax highlighting
        refreshTabs(); updateStatus()
        toast("Renamed to ${d.name}")
    }

    private fun reveal(off: Int) {
        val l = editor.layout ?: return
        val y = l.getLineTop(l.getLineForOffset(off)) + editor.paddingTop
        val maxY = max(0, l.height + editor.paddingTop + editor.paddingBottom - editor.height)
        if (y < editor.scrollY || y > editor.scrollY + editor.height - dp(160))
            editor.scrollTo(editor.scrollX, (y - editor.height / 3).coerceIn(0, maxY))
        if (!editor.wrap) {
            val x = l.getPrimaryHorizontal(off).toInt() + editor.paddingLeft
            if (x < editor.scrollX + dp(8) || x > editor.scrollX + editor.width - dp(60))
                editor.scrollTo(max(0, x - editor.width / 3), editor.scrollY)
        }
    }

    private fun gotoLine() {
        addTail(true)
        val et = EditText(this).apply { inputType = InputType.TYPE_CLASS_NUMBER; hint = "Line number" }
        val box = FrameLayout(this).apply { setPadding(dp(20), dp(8), dp(20), 0); addView(et) }
        AlertDialog.Builder(this, dialogTheme(pal)).setTitle("Go to line").setView(box)
            .setPositiveButton("Go") { _, _ ->
                val n = et.text.toString().toIntOrNull()
                if (n != null) {
                    val t = editor.text; var off = 0; var ln = 1
                    while (ln < n && off < t.length) { if (t[off] == '\n') ln++; off++ }
                    editor.requestFocus(); editor.setSelection(off); reveal(off)
                }
            }.setNegativeButton("Cancel", null).showStyled(pal)
        et.requestFocus()
        et.postDelayed({ (getSystemService(INPUT_METHOD_SERVICE) as InputMethodManager).showSoftInput(et, 0) }, 100)
    }

    // ------------------------------------------------------------ menu
    private fun font(f: Float) { fontSp = (fontSp * f).coerceIn(8f, 32f); editor.setTextSize(TypedValue.COMPLEX_UNIT_SP, fontSp) }

    /** On small screens the file name needs the room of the + button, so its actions move into the More menu. */
    private fun narrow() = resources.configuration.screenWidthDp < 360

    private fun addActions() = listOf(
        MenuAction(Icons.NEW_FILE, "New file") { newFile() },
        MenuAction(Icons.OPEN, "Open files…") { pickFiles() },
    )

    private fun showMenu(anchor: View) = showActionMenu(anchor, pal, (if (narrow()) addActions() else emptyList()) + listOf(
        MenuAction(Icons.SAVE_AS, "Save as…") { pickTarget(docs[cur].name) },
        MenuAction(Icons.RENAME, "Rename file…") { renameDoc(cur) },
        null,
        MenuAction(Icons.REPLACE, "Find & replace…") { toggleFind(true, true) },
        MenuAction(Icons.GOTO, "Go to line…") { gotoLine() },
        MenuAction(Icons.WRAP, "Word wrap", editor.wrap) { editor.wrap = !editor.wrap; S.set(this, "wrap", editor.wrap) },
        null,
        MenuAction(Icons.SETTINGS, "Settings") { startActivity(Intent(this, SettingsActivity::class.java)) },
        MenuAction(Icons.CLOSE, "Close tab") { closeTab(cur) },
    ))
}

private val symbolNames = mapOf(
    "TAB" to "Tab", "{" to "Open brace", "}" to "Close brace", "(" to "Open parenthesis", ")" to "Close parenthesis",
    "[" to "Open bracket", "]" to "Close bracket", "<" to "Less than", ">" to "Greater than", ";" to "Semicolon", ":" to "Colon",
    "\"" to "Double quote", "'" to "Single quote", "=" to "Equals", "+" to "Plus", "-" to "Minus", "*" to "Asterisk",
    "/" to "Slash", "\\" to "Backslash", "|" to "Vertical bar", "&" to "Ampersand", "!" to "Exclamation mark",
    "?" to "Question mark", "#" to "Hash", "$" to "Dollar", "%" to "Percent", "_" to "Underscore", "~" to "Tilde",
    "`" to "Backtick", "," to "Comma", "." to "Period",
)
