package app.codeeditor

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
import androidx.activity.OnBackPressedCallback
import androidx.activity.result.contract.ActivityResultContracts
import androidx.appcompat.app.AlertDialog
import androidx.appcompat.app.AppCompatActivity
import androidx.appcompat.widget.PopupMenu
import androidx.core.view.WindowCompat
import java.util.concurrent.Executors
import kotlin.math.max
import kotlin.math.min

private const val MATCH = ViewGroup.LayoutParams.MATCH_PARENT
private const val WRAP = ViewGroup.LayoutParams.WRAP_CONTENT
private const val LARGE_SEARCH_DOCUMENT = 200_000

class MainActivity : AppCompatActivity() {

    private class Doc(var uri: Uri?, var name: String, var text: String = "", var crlf: Boolean = false) {
        var dirty = false; var rev = 0; var sel = 0; var scroll = 0; var lines = 0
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
    private lateinit var titleV: TextView
    private lateinit var subV: TextView
    private lateinit var badgeV: ImageView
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
    private val io = Executors.newSingleThreadExecutor()

    private val openL = registerForActivityResult(ActivityResultContracts.OpenMultipleDocuments()) { l -> l.forEach { openUri(it) } }
    private val saveAsL = registerForActivityResult(ActivityResultContracts.CreateDocument("application/octet-stream")) { u ->
        if (u != null) {
            val d = docs[cur]
            d.uri = u; d.name = nameOf(u)
            editor.lang = Langs.forName(d.name)
            save()
        }
    }
    private val statsRun = Runnable {
        updateStatus()
        if (findBar.visibility == View.VISIBLE) refreshMatchUi()   // keep "3 of 12" and the highlights in step with edits / tab switches
    }

    private fun countLines(t: CharSequence): Int { var n = 1; for (i in 0 until t.length) if (t[i] == '\n') n++; return n }
    private fun newlines(t: CharSequence, from: Int, to: Int): Int { var n = 0; for (i in from until to) if (t[i] == '\n') n++; return n }

    // ------------------------------------------------------------ lifecycle
    override fun onCreate(b: Bundle?) {
        super.onCreate(b)
        pal = S.palette(this)
        optCase = S.bool(this, "sCase"); optWord = S.bool(this, "sWord"); optRegex = S.bool(this, "sRegex")
        buildUi()
        setContentView(root)
        applySettings(pal)
        docs.add(Doc(null, "untitled.txt"))
        loadDoc()
        onBackPressedDispatcher.addCallback(this, object : OnBackPressedCallback(true) {
            override fun handleOnBackPressed() {
                if (findBar.visibility == View.VISIBLE) toggleFind(false)
                else if (docs.any { it.dirty }) confirm("Discard unsaved changes and exit?", "Exit") { finish() }
                else finish()
            }
        })
        handleIntent(intent)
    }

    override fun onNewIntent(intent: Intent) { super.onNewIntent(intent); handleIntent(intent) }
    override fun onResume() {
        super.onResume()
        if (started) applySettings()
        started = true
    }

    override fun onConfigurationChanged(c: android.content.res.Configuration) {
        super.onConfigurationChanged(c)
        if (S.str(this, "theme") == "System") applySettings()
    }

    override fun onStop() {
        super.onStop()
        S.set(this, "font", fontSp)
        if (S.bool(this, "autosave")) autoSaveAll()
    }

    override fun onDestroy() {
        if (::findField.isInitialized) findField.removeCallbacks(findRun)
        editor.removeCallbacks(statsRun)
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
                if (changed) { refreshTabs(); updateTitle() }
            }
        }
    }

    private fun refreshLock() {
        val fg = if (kbLocked) (if (pal.dark) pal.bg else Color.WHITE) else pal.text
        lockBtn.setImageDrawable(PathIcon(if (kbLocked) Icons.LOCK else Icons.KEYBOARD, dp(22), fg))
        lockBtn.background = if (kbLocked) rr(pal.accent, 12) else ripple(pal.accent, 22)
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
        applyTheme()
        editor.apply {
            wrap = S.bool(context, "wrap")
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
        if (docs.isNotEmpty()) { refreshTabs(); updateTitle() }
    }

    override fun dispatchKeyEvent(e: KeyEvent): Boolean {
        if (e.action == KeyEvent.ACTION_DOWN && e.isCtrlPressed) {
            when (e.keyCode) {
                KeyEvent.KEYCODE_S -> { save(); return true }
                KeyEvent.KEYCODE_F -> { toggleFind(true); return true }
                KeyEvent.KEYCODE_H -> { toggleFind(true, true); return true }
                KeyEvent.KEYCODE_O -> { openL.launch(arrayOf("*/*")); return true }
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
    private fun dlgTheme() = if (pal.dark) androidx.appcompat.R.style.Theme_AppCompat_Dialog_Alert
        else androidx.appcompat.R.style.Theme_AppCompat_Light_Dialog_Alert

    private fun rr(color: Int, r: Int) = GradientDrawable().apply { setColor(color); cornerRadius = dp(r).toFloat() }
    private fun ripple(color: Int, r: Int, base: Drawable? = null): Drawable =
        RippleDrawable(ColorStateList.valueOf((color and 0xFFFFFF) or 0x33000000), base, rr(Color.WHITE, r))

    private fun mkIcon(path: String, glyph: Int, color: Int, click: () -> Unit) =
        ImageView(this).apply {
            val ic = PathIcon(path, dp(glyph), color)
            setImageDrawable(ic); tag = ic
            scaleType = ImageView.ScaleType.CENTER
            background = ripple(pal.accent, 22)
            setOnClickListener { click() }
        }

    private fun barIcon(path: String, click: () -> Unit): ImageView {
        val v = mkIcon(path, 22, pal.text, click)
        themed { (v.tag as PathIcon).tintColor = pal.text; v.background = ripple(pal.accent, 22); v.invalidate() }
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

        // ---- top bar
        val top = LinearLayout(this).apply { orientation = LinearLayout.HORIZONTAL; gravity = Gravity.CENTER_VERTICAL; setPadding(dp(14), 0, dp(6), 0) }
        themed { top.setBackgroundColor(pal.surface) }
        badgeV = ImageView(this).apply { scaleType = ImageView.ScaleType.FIT_XY }
        top.addView(badgeV, lp(dp(34), dp(40)))
        val col = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL; setPadding(dp(12), 0, dp(8), 0) }
        titleV = TextView(this).apply { textSize = 15f; maxLines = 1; ellipsize = TextUtils.TruncateAt.MIDDLE; typeface = Typeface.create("sans-serif-medium", Typeface.NORMAL) }
        subV = TextView(this).apply { textSize = 11f; maxLines = 1 }
        themed { titleV.setTextColor(pal.text); subV.setTextColor(pal.sub) }
        col.addView(titleV); col.addView(subV)
        top.addView(col, lp(0, WRAP, 1f))
        top.addView(barIcon(Icons.SEARCH) { toggleFind() }, lp(dp(42), dp(42)))
        top.addView(barIcon(Icons.OPEN) { openL.launch(arrayOf("*/*")) }, lp(dp(42), dp(42)))
        top.addView(barIcon(Icons.SAVE) { save() }, lp(dp(42), dp(42)))
        val more = barIcon(Icons.MORE) { }
        more.setOnClickListener { showMenu(more) }
        top.addView(more, lp(dp(42), dp(42)))
        root.addView(top, lp(MATCH, dp(56)))

        // ---- tabs
        tabsScroll = HorizontalScrollView(this).apply { isHorizontalScrollBarEnabled = false; overScrollMode = View.OVER_SCROLL_NEVER }
        tabsRow = LinearLayout(this).apply { orientation = LinearLayout.HORIZONTAL; gravity = Gravity.CENTER_VERTICAL; setPadding(dp(8), dp(4), dp(8), dp(4)) }
        tabsScroll.addView(tabsRow, FrameLayout.LayoutParams(WRAP, MATCH))
        themed { tabsScroll.setBackgroundColor(pal.surface) }
        root.addView(tabsScroll, lp(MATCH, dp(42)))
        root.addView(divider(), lp(MATCH, 1))

        findBar = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL; visibility = View.GONE; setPadding(dp(10), dp(5), dp(4), dp(5)) }
        root.addView(findBar, lp(MATCH, WRAP))

        // ---- editor
        editor = CodeEditText(this)
        editor.onCursor = { updateStatus() }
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
                if (!loading && s != null) lines += newlines(s, a, a + c)
            }
            override fun afterTextChanged(s: android.text.Editable?) {
                if (loading || docs.isEmpty()) return
                val d = docs[cur]
                d.rev++
                invalidateSearch()
                if (!d.dirty) { d.dirty = true; refreshTabs(); updateTitle() }
                scheduleStats()
            }
        })
        root.addView(editor, lp(MATCH, 0, 1f))

        // ---- symbol bar
        symDiv = divider()
        root.addView(symDiv, lp(MATCH, 1))
        val sym = HorizontalScrollView(this).apply { isHorizontalScrollBarEnabled = false; overScrollMode = View.OVER_SCROLL_NEVER }
        val symRow = LinearLayout(this).apply { orientation = LinearLayout.HORIZONTAL; gravity = Gravity.CENTER_VERTICAL; setPadding(dp(6), 0, dp(6), 0) }
        sym.addView(symRow, FrameLayout.LayoutParams(WRAP, MATCH))
        themed { sym.setBackgroundColor(pal.surface) }
        symRow.addView(barIcon(Icons.UNDO) { editor.onTextContextMenuItem(android.R.id.undo) }, lp(dp(44), dp(44)))
        symRow.addView(barIcon(Icons.REDO) { editor.onTextContextMenuItem(android.R.id.redo) }, lp(dp(44), dp(44)))
        val keys = listOf("TAB", "{", "}", "(", ")", "[", "]", "<", ">", ";", ":", "\"", "'", "=", "+", "-", "*", "/", "\\", "|", "&", "!", "?", "#", "\$", "%", "_", "~", "`", ",", ".")
        for (k in keys) {
            val t = TextView(this).apply {
                text = k; gravity = Gravity.CENTER; textSize = if (k == "TAB") 12f else 17f; typeface = Typeface.MONOSPACE
                setOnClickListener { editor.insert(if (k == "TAB") editor.tabStr else k) }
            }
            themed { t.setTextColor(if (k == "TAB") pal.accent else pal.text); t.background = ripple(pal.accent, 10) }
            symRow.addView(t, lp(if (k == "TAB") dp(50) else dp(38), dp(38)))
        }
        val wrapBar = LinearLayout(this).apply { orientation = LinearLayout.HORIZONTAL; gravity = Gravity.CENTER_VERTICAL }
        themed { wrapBar.setBackgroundColor(pal.surface) }
        lockBtn = mkIcon(Icons.KEYBOARD, 22, pal.text) { setKbLock(!kbLocked) }
        themed { refreshLock() }
        wrapBar.addView(lockBtn, lp(dp(44), dp(38)).apply { leftMargin = dp(6); rightMargin = dp(2) })
        wrapBar.addView(divider(), lp(1, dp(22)))
        wrapBar.addView(sym, lp(0, MATCH, 1f))
        symBar = wrapBar
        root.addView(wrapBar, lp(MATCH, dp(44)))

        // ---- status bar
        val st = LinearLayout(this).apply { orientation = LinearLayout.HORIZONTAL; gravity = Gravity.CENTER_VERTICAL; setPadding(dp(14), 0, dp(14), 0) }
        st1 = TextView(this).apply { textSize = 11f }
        st2 = TextView(this).apply { textSize = 11f }
        themed { st.setBackgroundColor(pal.surface); st1.setTextColor(pal.sub); st2.setTextColor(pal.sub) }
        st.addView(st1, lp(0, WRAP, 1f)); st.addView(st2)
        statusBar = st
        root.addView(st, lp(MATCH, dp(26)))
    }

    private fun applyTheme() {
        themers.forEach { it() }
        editor.applyPalette(pal)
        window.statusBarColor = pal.surface
        window.navigationBarColor = pal.surface
        window.setBackgroundDrawable(ColorDrawable(pal.bg))
        val c = WindowCompat.getInsetsController(window, root)
        c.isAppearanceLightStatusBars = !pal.dark
        c.isAppearanceLightNavigationBars = !pal.dark
    }

    private fun refreshTabs() {
        tabsRow.removeAllViews()
        var activeChip: View? = null
        docs.forEachIndexed { i, d ->
            val active = i == cur
            val chip = LinearLayout(this).apply {
                orientation = LinearLayout.HORIZONTAL; gravity = Gravity.CENTER_VERTICAL
                setPadding(dp(12), 0, dp(2), 0)
                background = ripple(pal.accent, 10, if (active) rr(pal.surface2, 10) else null)
                setOnClickListener { switchTo(i) }
                setOnLongClickListener { renameDoc(i); true }
            }
            val t = TextView(this).apply {
                text = (if (d.dirty) "● " else "") + d.name; textSize = 13f; maxLines = 1
                ellipsize = TextUtils.TruncateAt.MIDDLE; maxWidth = dp(160)
                setTextColor(if (active) pal.text else pal.sub)
            }
            val (bl, bc) = Badges.of(Langs.forName(d.name).name)
            chip.addView(ImageView(this).apply { scaleType = ImageView.ScaleType.FIT_XY; setImageDrawable(FileBadge(bl, bc, false)) },
                lp(dp(13), dp(16)).apply { rightMargin = dp(8) })
            chip.addView(t, lp(WRAP, WRAP))
            chip.addView(mkIcon(Icons.CLOSE, 12, pal.sub) { closeTab(i) }, lp(dp(28), dp(28)))
            if (active) activeChip = chip
            tabsRow.addView(chip, lp(WRAP, dp(32)).apply { setMargins(dp(2), 0, dp(2), 0) })
        }
        tabsRow.addView(mkIcon(Icons.ADD, 18, pal.sub) { newFile() }, lp(dp(34), dp(34)))
        val ac = activeChip
        tabsScroll.post { if (ac != null) tabsScroll.smoothScrollTo(max(0, ac.left - dp(24)), 0) }
    }

    private fun updateTitle() {
        val d = docs[cur]
        titleV.text = d.name + if (d.dirty) "  ●" else ""
        val (bl, bc) = Badges.of(editor.lang.name)
        badgeV.setImageDrawable(FileBadge(bl, bc))
        subV.text = editor.lang.name + if (d.uri == null) " · not saved yet" else ""
    }

    private fun updateStatus() {
        if (docs.isEmpty()) return
        val d = docs[cur]
        val (ln, col) = editor.lineCol(max(0, editor.selectionStart))
        val sel = kotlin.math.abs(editor.selectionEnd - editor.selectionStart)
        st1.text = "Ln $ln, Col $col" + if (sel > 0) "  ·  $sel selected" else ""
        st2.text = "${editor.lang.name}  ·  UTF-8  ·  ${if (d.crlf) "CRLF" else "LF"}" + if (lines > 0) "  ·  %,d lines".format(lines) else ""
    }

    private fun scheduleStats() { editor.removeCallbacks(statsRun); editor.postDelayed(statsRun, 350) }

    // ------------------------------------------------------------ documents
    private fun saveState() {
        docs.getOrNull(cur)?.let { it.text = editor.text.toString(); it.sel = editor.selectionStart; it.scroll = editor.scrollY; it.lines = lines }
    }

    private fun loadDoc() {
        invalidateSearch()
        val d = docs[cur]
        loading = true
        editor.lang = Langs.forName(d.name)
        editor.setText(d.text, TextView.BufferType.EDITABLE)
        loading = false
        lines = if (d.lines > 0) d.lines else countLines(d.text)
        d.text = ""
        editor.setSelection(d.sel.coerceIn(0, editor.length()))
        val sy = d.scroll
        editor.post { editor.scrollTo(editor.scrollX, sy) }
        refreshTabs(); updateTitle(); updateStatus(); scheduleStats()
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
        AlertDialog.Builder(this, dlgTheme()).setMessage(msg)
            .setPositiveButton(ok) { _, _ -> run() }.setNegativeButton("Cancel", null).show()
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

    private fun openUri(uri: Uri) {
        try {
            contentResolver.takePersistableUriPermission(uri, Intent.FLAG_GRANT_READ_URI_PERMISSION or Intent.FLAG_GRANT_WRITE_URI_PERMISSION)
        } catch (_: Exception) {}
        val existing = docs.indexOfFirst { it.uri == uri }
        if (existing >= 0) { switchTo(existing); return }
        val name = nameOf(uri)
        io.execute {
            try {
                val bytes = contentResolver.openInputStream(uri)!!.use { readCapped(it, 24_000_000) }
                val utf16 = bytes.size >= 2 && ((bytes[0] == 0xFF.toByte() && bytes[1] == 0xFE.toByte()) || (bytes[0] == 0xFE.toByte() && bytes[1] == 0xFF.toByte()))
                if (!utf16) for (i in 0 until min(bytes.size, 8192)) if (bytes[i] == 0.toByte()) throw Exception("This looks like a binary file")
                var s = decode(bytes)
                val crlf = s.contains("\r\n")
                if (crlf) s = s.replace("\r\n", "\n")
                val nl = countLines(s)
                runOnUiThread { addDoc(Doc(uri, name, s, crlf).also { it.lines = nl }, true) }
            } catch (e: Exception) {
                runOnUiThread { toast("Can't open $name: ${e.message}") }
            }
        }
    }

    private fun save() {
        val d = docs[cur]
        if (d.uri == null) { saveAsL.launch(d.name); return }
        val raw = editor.text.toString()
        val rev = d.rev
        io.execute {
            try {
                writeDocument(d.uri!!, raw, d.crlf)
                runOnUiThread { if (d.rev == rev) d.dirty = false; refreshTabs(); updateTitle(); toast("Saved") }
            } catch (e: Exception) {
                runOnUiThread { toast("Couldn't save here — choose Save as…"); saveAsL.launch(d.name) }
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
            findBar.setBackgroundColor(pal.surface)
            findField.background = rr(pal.bg, 10); findField.setTextColor(pal.text); findField.setHintTextColor(pal.sub)
            replaceField.background = rr(pal.bg, 10); replaceField.setTextColor(pal.text); replaceField.setHintTextColor(pal.sub)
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
        rowA.addView(findField, lp(0, dp(38), 1f))
        rowA.addView(barIcon(Icons.UP) { find(false) }, lp(dp(40), dp(40)))
        rowA.addView(barIcon(Icons.DOWN) { find(true) }, lp(dp(40), dp(40)))
        rowA.addView(barIcon(Icons.CLOSE) { toggleFind(false) }, lp(dp(40), dp(40)))
        findBar.addView(rowA, lp(MATCH, WRAP))

        val rowB = LinearLayout(this).apply { orientation = LinearLayout.HORIZONTAL; gravity = Gravity.CENTER_VERTICAL; setPadding(0, dp(4), dp(6), 0) }
        val chipLp = { lp(WRAP, dp(30)).apply { rightMargin = dp(6) } }
        rowB.addView(toggleChip("Aa", { optCase }) { optCase = it; S.set(this, "sCase", it); find(true, true) }, chipLp())
        rowB.addView(toggleChip("W", { optWord }) { optWord = it; S.set(this, "sWord", it); find(true, true) }, chipLp())
        rowB.addView(toggleChip(".*", { optRegex }) { optRegex = it; S.set(this, "sRegex", it); find(true, true) }, chipLp())
        rowB.addView(toggleChip("Replace", { replaceOn }) { setReplaceVisible(it) }, chipLp())
        rowB.addView(countV, lp(0, WRAP, 1f))
        findBar.addView(rowB, lp(MATCH, WRAP))

        replaceRow = LinearLayout(this).apply { orientation = LinearLayout.HORIZONTAL; gravity = Gravity.CENTER_VERTICAL; visibility = View.GONE; setPadding(0, dp(4), 0, 0) }
        replaceRow.addView(replaceField, lp(0, dp(38), 1f))
        replaceRow.addView(textBtn("Replace") { replaceOne() }, lp(WRAP, dp(38)).apply { leftMargin = dp(6) })
        replaceRow.addView(textBtn("All") { replaceAll() }, lp(WRAP, dp(38)).apply { leftMargin = dp(2); rightMargin = dp(6) })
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
    private fun toggleChip(label: String, get: () -> Boolean, set: (Boolean) -> Unit): TextView {
        val t = TextView(this).apply {
            text = label; gravity = Gravity.CENTER; textSize = 13f; typeface = Typeface.MONOSPACE
            setPadding(dp(10), 0, dp(10), 0)
        }
        val paint = {
            val on = get()
            t.setTextColor(if (on) pal.accent else pal.sub)
            t.background = if (on) rr((pal.accent and 0xFFFFFF) or 0x33000000, 8) else ripple(pal.accent, 8)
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
        val dlg = AlertDialog.Builder(this, dlgTheme()).setTitle("Rename file").setView(box)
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
        dlg.show()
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
        refreshTabs(); updateTitle()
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
        val et = EditText(this).apply { inputType = InputType.TYPE_CLASS_NUMBER; hint = "Line number" }
        val box = FrameLayout(this).apply { setPadding(dp(20), dp(8), dp(20), 0); addView(et) }
        AlertDialog.Builder(this, dlgTheme()).setTitle("Go to line").setView(box)
            .setPositiveButton("Go") { _, _ ->
                val n = et.text.toString().toIntOrNull()
                if (n != null) {
                    val t = editor.text; var off = 0; var ln = 1
                    while (ln < n && off < t.length) { if (t[off] == '\n') ln++; off++ }
                    editor.requestFocus(); editor.setSelection(off); reveal(off)
                }
            }.setNegativeButton("Cancel", null).show()
    }

    // ------------------------------------------------------------ menu
    private fun font(f: Float) { fontSp = (fontSp * f).coerceIn(8f, 32f); editor.setTextSize(TypedValue.COMPLEX_UNIT_SP, fontSp) }

    private fun showMenu(anchor: View) {
        val ctx = ContextThemeWrapper(this, if (pal.dark) androidx.appcompat.R.style.Theme_AppCompat else androidx.appcompat.R.style.Theme_AppCompat_Light)
        val pm = PopupMenu(ctx, anchor, Gravity.END)
        val m = pm.menu
        m.add(0, 1, 0, "New file")
        m.add(0, 2, 1, "Save as…")
        m.add(0, 6, 2, "Rename file…")
        m.add(0, 7, 3, "Find & replace…")
        m.add(0, 3, 4, "Go to line…")
        m.add(0, 4, 5, "Word wrap").apply { isCheckable = true; isChecked = editor.wrap }
        m.add(0, 5, 6, "Settings")
        m.add(0, 8, 7, "Close tab")
        pm.setOnMenuItemClickListener {
            when (it.itemId) {
                1 -> newFile()
                2 -> saveAsL.launch(docs[cur].name)
                6 -> renameDoc(cur)
                7 -> toggleFind(true, true)
                3 -> gotoLine()
                4 -> { editor.wrap = !editor.wrap; S.set(this, "wrap", editor.wrap) }
                5 -> startActivity(Intent(this, SettingsActivity::class.java))
                8 -> closeTab(cur)
            }
            true
        }
        pm.show()
    }
}
