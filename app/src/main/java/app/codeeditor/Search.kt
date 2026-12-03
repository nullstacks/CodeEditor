package app.codeeditor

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
 *  - plain text: linear scan with a precomputed prefix table
 *  - regex     : java.util.regex, MULTILINE so ^ and $ work per line; replacement understands $1, \n, \t
 */
class Query(val text: String, val cs: Boolean, val word: Boolean, val regex: Boolean) {
    val error: String?
    private val pattern: Pattern?
    private val m = text.length
    private val qc = if (regex) CharArray(0) else CharArray(m) { fold(text[it]) }
    private val prefix = IntArray(qc.size)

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
        var matched = 0
        for (i in 1 until qc.size) {
            while (matched > 0 && qc[i] != qc[matched]) matched = prefix[matched - 1]
            if (qc[i] == qc[matched]) matched++
            prefix[i] = matched
        }
    }

    private fun fold(c: Char) = if (cs) c else Character.toLowerCase(c)
    private fun isWordCh(c: Char) = c == '_' || Character.isLetterOrDigit(c)
    private fun wordOk(t: String, a: Int, b: Int) =
        (a == 0 || !isWordCh(t[a - 1])) && (b >= t.length || !isWordCh(t[b]))

    /**
     * Calls emit(start, end) for every non-overlapping match starting at >= [from] and < [until],
     * in order, until emit returns false.
     */
    fun forEach(t: String, from: Int, until: Int = Int.MAX_VALUE, cancelled: () -> Boolean = { false }, emit: (Int, Int) -> Boolean) {
        if (error != null || m == 0) return
        if (!regex) forEachLit(t, from, until, cancelled, emit) else forEachRx(t, from, until, cancelled, emit)
    }

    private fun forEachLit(t: String, from: Int, until: Int, cancelled: () -> Boolean, emit: (Int, Int) -> Boolean) {
        val start = max(0, from)
        val lastStart = min(t.length - m, until - 1)
        if (start > lastStart || cancelled()) return
        var matched = 0
        for (i in start until lastStart + m) {
            if ((i and 4095) == 0 && cancelled()) return
            val c = fold(t[i])
            while (matched > 0 && c != qc[matched]) matched = prefix[matched - 1]
            if (c != qc[matched]) continue
            matched++
            if (matched != m) continue
            val end = i + 1
            val a = end - m
            if (word && !wordOk(t, a, end)) {
                matched = prefix[matched - 1] // A rejected match can overlap a later valid one.
            } else {
                if (!emit(a, end)) return
                matched = 0
            }
        }
    }

    private fun forEachRx(t: String, from: Int, until: Int, cancelled: () -> Boolean, emit: (Int, Int) -> Boolean) {
        val p = pattern ?: return
        val mt = p.matcher(t)
        if (from > 0) {
            mt.region(min(from, t.length), t.length)
            mt.useTransparentBounds(true)             // lookbehind / \b still see the text before the region
            mt.useAnchoringBounds(false)              // ^ must not match just because the region starts here
        }
        while (!cancelled() && mt.find()) {
            if (mt.start() >= until) break
            if (!emit(mt.start(), mt.end())) break
        }
    }

    /** First match starting at >= from (an empty match starting exactly at [skipEmptyAt] is skipped so Next always advances). */
    fun findNext(t: String, from: Int, skipEmptyAt: Int = -1, cancelled: () -> Boolean = { false }): IntArray? {
        var r: IntArray? = null
        forEach(t, from, cancelled = cancelled) { s, e ->
            if (e == s && s == skipEmptyAt) true else { r = intArrayOf(s, e); false }
        }
        return r
    }

    /** Last match starting before [before]. Looks at a small window first and widens it, so it is cheap near the cursor. */
    fun findPrev(t: String, before: Int, cancelled: () -> Boolean = { false }): IntArray? {
        var span = 4096
        while (!cancelled()) {
            val ws = max(0, before - span)
            var rs = -1; var re = -1
            forEach(t, ws, before, cancelled) { s, e -> rs = s; re = e; true }
            if (rs >= 0) return intArrayOf(rs, re)
            if (ws == 0) return null
            span *= 8
        }
        return null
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
