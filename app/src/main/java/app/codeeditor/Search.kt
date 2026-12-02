package app.codeeditor

import android.text.TextUtils
import java.util.regex.Matcher
import java.util.regex.Pattern
import java.util.regex.PatternSyntaxException
import kotlin.math.max
import kotlin.math.min

/** Result of a replace-all: only the span [start, end) of the document changes, [text] is its new content. */
class Replaced(val start: Int, val end: Int, val text: String, val count: Int)

/**
 * One search query: plain text or regex, optionally case sensitive and/or whole-word.
 *
 * Immutable and safe to share between the UI thread (match overlay) and the background counter.
 * All operations take a String snapshot (never the live Editable): String access is far cheaper, and the
 * platform regex engine copies its input to a String anyway.
 *
 *  - plain text: block-copy scanner with a reusable buffer (no regex, no per-match allocation)
 *  - regex     : java.util.regex, MULTILINE so ^ and $ work per line; replacement understands $1, \n, \t
 */
class Query(val text: String, val cs: Boolean, val word: Boolean, val regex: Boolean) {
    val error: String?
    private val pattern: Pattern?
    private val m = text.length
    private val qc = CharArray(text.length) { if (cs) text[it] else Character.toLowerCase(text[it]) }

    init {
        var p: Pattern? = null
        var err: String? = null
        if (regex) {
            try {
                val src = if (word) "\\b(?:$text)\\b" else text
                var fl = Pattern.MULTILINE
                if (!cs) fl = fl or Pattern.CASE_INSENSITIVE or Pattern.UNICODE_CASE
                p = Pattern.compile(src, fl)
            } catch (e: PatternSyntaxException) {
                err = e.description ?: "Invalid regex"
            }
        }
        pattern = p
        error = err
    }

    private fun fold(c: Char) = if (cs) c else Character.toLowerCase(c)
    private fun isWordCh(c: Char) = c == '_' || Character.isLetterOrDigit(c)
    private fun wordOk(t: String, a: Int, b: Int) =
        (a == 0 || !isWordCh(t[a - 1])) && (b >= t.length || !isWordCh(t[b]))

    /**
     * Calls emit(start, end) for every non-overlapping match starting at >= [from] and < [until],
     * in order, until emit returns false.
     */
    fun forEach(t: String, from: Int, until: Int = Int.MAX_VALUE, emit: (Int, Int) -> Boolean) {
        if (error != null || m == 0) return
        if (!regex) forEachLit(t, from, until, emit) else forEachRx(t, from, until, emit)
    }

    private fun forEachLit(t: String, from: Int, until: Int, emit: (Int, Int) -> Boolean) {
        val n = t.length
        if (m > n) return
        val lastStart = min(n - m, until - 1)
        val step = max(1, min(16384, lastStart - max(0, from) + 1))
        val buf = CharArray(step + m - 1)
        var s = max(0, from)
        var next = s                                  // earliest start allowed (matches never overlap)
        while (s <= lastStart) {
            val cnt = min(step, lastStart - s + 1)    // candidate starts in this block
            TextUtils.getChars(t, s, s + cnt + m - 1, buf, 0)
            for (i in 0 until cnt) {
                if (s + i < next) continue
                var k = 0
                while (k < m && fold(buf[i + k]) == qc[k]) k++
                if (k == m) {
                    val a = s + i
                    if (word && !wordOk(t, a, a + m)) continue
                    if (!emit(a, a + m)) return
                    next = a + m
                }
            }
            s += cnt
        }
    }

    private fun forEachRx(t: String, from: Int, until: Int, emit: (Int, Int) -> Boolean) {
        val p = pattern ?: return
        val mt = p.matcher(t)
        if (from > 0) {
            mt.region(min(from, t.length), t.length)
            mt.useTransparentBounds(true)             // lookbehind / \b still see the text before the region
            mt.useAnchoringBounds(false)              // ^ must not match just because the region starts here
        }
        while (mt.find()) {
            if (mt.start() >= until) break
            if (!emit(mt.start(), mt.end())) break
        }
    }

    /** First match starting at >= from (an empty match starting exactly at [skipEmptyAt] is skipped so Next always advances). */
    fun findNext(t: String, from: Int, skipEmptyAt: Int = -1): IntArray? {
        var r: IntArray? = null
        forEach(t, from) { s, e ->
            if (e == s && s == skipEmptyAt) true else { r = intArrayOf(s, e); false }
        }
        return r
    }

    /** Last match starting before [before]. Looks at a small window first and widens it, so it is cheap near the cursor. */
    fun findPrev(t: String, before: Int): IntArray? {
        var span = 4096
        while (true) {
            val ws = max(0, before - span)
            var rs = -1; var re = -1
            forEach(t, ws, before) { s, e -> rs = s; re = e; true }
            if (rs >= 0) return intArrayOf(rs, re)
            if (ws == 0) return null
            span *= 8
        }
    }

    /** The replacement text if a match spans exactly [a, b), else null. */
    fun replacementFor(t: String, a: Int, b: Int, rep: String): String? {
        if (error != null || a < 0 || b > t.length) return null
        if (!regex) {
            if (b - a != m) return null
            for (k in 0 until m) if (fold(t[a + k]) != qc[k]) return null
            if (word && !wordOk(t, a, b)) return null
            return rep
        }
        val mt = (pattern ?: return null).matcher(t)
        mt.region(a, t.length)
        mt.useTransparentBounds(true)
        mt.useAnchoringBounds(false)
        if (!mt.lookingAt() || mt.end() != b) return null
        val sb = StringBuilder()
        expand(mt, rep, sb)
        return sb.toString()
    }

    /** Replaces every match. Only the span from the first to the last match is rebuilt. Returns null if nothing matched. */
    fun replaceAll(t: String, rep: String): Replaced? {
        if (error != null) throw IllegalArgumentException(error)
        if (m == 0) return null
        var first = -1; var last = 0; var cnt = 0; var prev = 0
        val sb = StringBuilder()
        if (!regex) {
            forEach(t, 0) { s, e ->
                if (first < 0) first = s else sb.append(t, prev, s)
                sb.append(rep); prev = e; last = e; cnt++
                true
            }
        } else {
            val mt = (pattern ?: return null).matcher(t)
            while (mt.find()) {
                val s = mt.start()
                if (first < 0) first = s else sb.append(t, prev, s)
                expand(mt, rep, sb)
                prev = mt.end(); last = prev; cnt++
            }
        }
        return if (cnt == 0) null else Replaced(first, last, sb.toString(), cnt)
    }

    /** Regex replacement syntax: $0..$9 groups, \n \t \r, \\ and \$ for literals. */
    private fun expand(mt: Matcher, rep: String, out: StringBuilder) {
        var i = 0
        val n = rep.length
        while (i < n) {
            val c = rep[i]
            if (c == '\\' && i + 1 < n) {
                when (val d = rep[i + 1]) {
                    'n' -> out.append('\n')
                    't' -> out.append('\t')
                    'r' -> out.append('\r')
                    else -> out.append(d)
                }
                i += 2
            } else if (c == '$' && i + 1 < n && rep[i + 1] in '0'..'9') {
                var g = rep[i + 1] - '0'
                i += 2
                if (g > mt.groupCount()) throw IllegalArgumentException("No group $g in the pattern")
                while (i < n && rep[i] in '0'..'9') {
                    val ng = g * 10 + (rep[i] - '0')
                    if (ng > mt.groupCount()) break
                    g = ng; i++
                }
                mt.group(g)?.let { out.append(it) }
            } else { out.append(c); i++ }
        }
    }
}
