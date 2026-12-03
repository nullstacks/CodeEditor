package app.codeeditor

import java.util.regex.Pattern

/**
 * Regex groups in every pattern: 1 comment, 2 string, 3 number, 4 keyword, 5 type/tag/key.
 * For languages with a big keyword list, group 4 matches ANY identifier and [words] decides if it is a keyword
 * (one hash lookup instead of a 150-way regex alternation tried at every word).
 */
class Lang(
    val name: String,
    private val make: (() -> Pattern)?,
    val json: Boolean = false,
    private val makeWords: (() -> Set<String>)? = null,
    val ci: Boolean = false,
    val caps: Boolean = false
) {
    val pattern: Pattern? by lazy { make?.invoke() }
    val words: Set<String>? by lazy { makeWords?.invoke() }

    /** Tokenises [s]; calls emit(start, end, kind) with kind 1 comment, 2 string, 3 number, 4 keyword, 5 type/key. */
    inline fun scan(s: String, emit: (Int, Int, Int) -> Unit) {
        val p = pattern ?: return
        val w = words
        val m = p.matcher(s)
        while (m.find()) {
            var g = 1
            while (g <= 5 && m.start(g) < 0) g++
            if (g > 5) continue
            var kind = g
            if (g == 4 && w != null) {
                val id = s.substring(m.start(4), m.end(4))
                kind = if (w.contains(if (ci) id.lowercase() else id)) 4
                else if (caps && id[0] in 'A'..'Z') 5
                else 0
                if (kind == 0) continue
            } else if (g == 2 && json) {
                var k = m.end()
                while (k < s.length && s[k] != '\n' && s[k].isWhitespace()) k++
                if (k < s.length && s[k] == ':') kind = 5
            }
            emit(m.start(), m.end(), kind)
        }
    }
}

object Langs {
    private fun words(s: String): Set<String> = s.trim().split(Regex("\\s+")).toHashSet()
    private const val IDENT = "\\b[A-Za-z_][A-Za-z0-9_]*\\b"
    private const val STR = "\"(?:\\\\.|[^\"\\\\\\n])*\"|'(?:\\\\.|[^'\\\\\\n])*'"

    private const val C_KW = """abstract as async await break case catch class const continue data default do else enum export extends false final finally for fun function go goto if implements import in inline instanceof interface internal let lateinit new null object open operator override package private protected public return sealed static struct super switch this throw throws true try typealias typeof val var void when while yield def fn impl mod mut pub use where self nil int long float double boolean char string bool byte short unsigned signed auto extern namespace template typename using virtual volatile readonly declare type func defer chan range select"""
    private const val HASH_KW = """and as assert async await break class continue def del elif else except False finally for from global if import in is lambda None nonlocal not or pass raise return True try while with yield echo fi then done esac function local export do case unless end begin module require puts"""
    private const val SQL_KW = """select from where insert into values update set delete create alter drop table index view join left right inner outer full on group by order having limit offset union all distinct as and or not null is in like between exists case when then else end primary key foreign references default unique check begin commit rollback"""

    private fun cLike() = Pattern.compile(
        """(//[^\n]*|/\*[\s\S]*?\*/)|($STR|`(?:\\.|[^`\\])*`)|(\b0[xX][0-9a-fA-F]+\b|\b\d+(?:\.\d+)?(?:[eE][+-]?\d+)?[fFlLuU]*\b)|($IDENT)|(@\w+)"""
    )
    private val hash = {
        Pattern.compile(
            """(#[^\n]*)|("{3}[\s\S]*?"{3}|'{3}[\s\S]*?'{3}|$STR)|(\b\d+(?:\.\d+)?\b)|($IDENT)|(@\w+|[$]\w+)"""
        )
    }
    private val conf = {
        Pattern.compile(
            """(#[^\n]*)|($STR)|(-?\b\d+(?:\.\d+)?\b)|(\b(?:true|false|null|yes|no|on|off)\b)|((?m)^[ \t]*(?:-[ \t]+)?[\w.\-/]+(?=[ \t]*[:=]))"""
        )
    }
    private val markup = {
        Pattern.compile("""(<!--[\s\S]*?-->)|("[^"\n]*"|'[^'\n]*')|(&#?\w+;)|([\w:-]+(?=\s*=))|(</?[\w:.-]+|/?>|<[?!][\w-]*)""")
    }
    private val json = {
        Pattern.compile("""((?!))|("(?:\\.|[^"\\\n])*")|(-?\b\d+(?:\.\d+)?(?:[eE][+-]?\d+)?\b)|(\b(?:true|false|null)\b)|((?!))""")
    }
    private val css = {
        Pattern.compile("""(/\*[\s\S]*?\*/)|($STR)|(#[0-9a-fA-F]{3,8}\b|-?\b\d+(?:\.\d+)?(?:px|em|rem|vh|vw|pt|ms|s|deg|%)?)|([\w-]+(?=\s*:))|([.#@][\w-]+)""")
    }
    private val md = {
        Pattern.compile(
            """((?!))|(`{3}[\s\S]*?`{3}|`[^`\n]*`)|(^[ \t]*(?:[-*+]|\d+\.)[ \t])|(^#{1,6}[^\n]*)|(\*\*[^*\n]+\*\*|__[^_\n]+__|\[[^\]\n]*\]\([^)\n]*\))""",
            Pattern.MULTILINE
        )
    }
    private val sql = {
        Pattern.compile(
            """(--[^\n]*|/\*[\s\S]*?\*/)|('(?:''|[^'])*'|"[^"\n]*")|(\b\d+(?:\.\d+)?\b)|($IDENT)|((?!))""",
            Pattern.CASE_INSENSITIVE
        )
    }

    private val cSet by lazy { words(C_KW) }
    private val hashSet by lazy { words(HASH_KW) }
    private val sqlSet by lazy { words(SQL_KW) }
    private fun cl(n: String) = Lang(n, { cLike() }, makeWords = { cSet }, caps = true)
    private fun hl(n: String) = Lang(n, hash, makeWords = { hashSet }, caps = true)

    val PLAIN = Lang("Plain text", null)
    private val map by lazy {
        val languages = HashMap<String, Lang>()
        fun reg(language: Lang, vararg extensions: String) {
            extensions.forEach { languages[it] = language }
        }
        reg(cl("Kotlin"), "kt", "kts"); reg(cl("Java"), "java")
        reg(cl("JavaScript"), "js", "mjs", "cjs", "jsx"); reg(cl("TypeScript"), "ts", "tsx")
        reg(cl("C"), "c", "h"); reg(cl("C++"), "cpp", "cc", "cxx", "hpp", "hh")
        reg(cl("C#"), "cs"); reg(cl("Go"), "go"); reg(cl("Rust"), "rs")
        reg(cl("Swift"), "swift"); reg(cl("Dart"), "dart"); reg(cl("PHP"), "php")
        reg(cl("Scala"), "scala"); reg(cl("Groovy"), "gradle", "groovy")
        reg(hl("Python"), "py", "pyw"); reg(hl("Shell"), "sh", "bash", "zsh")
        reg(hl("Ruby"), "rb"); reg(hl("Perl"), "pl"); reg(hl("R"), "r")
        reg(hl("Makefile"), "makefile", "mk"); reg(hl("Dockerfile"), "dockerfile")
        reg(Lang("YAML", conf), "yml", "yaml"); reg(Lang("TOML", conf), "toml")
        reg(Lang("Config", conf), "ini", "cfg", "conf", "properties", "env", "gitignore")
        reg(Lang("HTML", markup), "html", "htm", "xhtml"); reg(Lang("XML", markup), "xml", "xsd", "xsl", "plist", "iml", "xaml")
        reg(Lang("SVG", markup), "svg")
        reg(Lang("JSON", json, true), "json", "jsonc", "geojson")
        reg(Lang("CSS", css), "css", "scss", "less")
        reg(Lang("Markdown", md), "md", "markdown")
        reg(Lang("SQL", sql, makeWords = { sqlSet }, ci = true), "sql")
        languages
    }

    fun forName(name: String): Lang {
        val n = name.lowercase()
        val extension = n.substringAfterLast('.', n)
        return if (extension == "txt") PLAIN else map[extension] ?: PLAIN
    }
}
