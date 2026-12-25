package local.autoclaw.core

import kotlin.js.JsExport

/** 行尾形如 [[xxx 的前缀（xxx 内不允许再出现方括号）。 */
private val WIKI_PREFIX = Regex("""\[\[[^\[\]]*$""")

/** 行尾形如 ./xxx 或 ../a/b/xxx 的相对路径（引号、空白、反斜杠视为路径结束）。 */
private val REL_PATH = Regex("""^(\.{1,2}/(?:[^'"/\\\s]+/)*)([^'"/\\\s]*)$""")

@JsExport
data class WikiMatch(val start: Int, val end: Int, val query: String)

/** 在光标前文本里找未闭合的 `[[查询词`；找不到返回 null。 */
@JsExport
fun findWikiPrefix(before: String): WikiMatch? {
    val m = WIKI_PREFIX.find(before) ?: return null
    return WikiMatch(m.range.first, m.range.last + 1, m.value.substring(2))
}

@JsExport
data class RelPathMatch(val typed: String, val dirPart: String)

/** 光标前文本整体是 ./ 或 ../ 相对路径时返回匹配信息。 */
@JsExport
fun matchRelPath(before: String): RelPathMatch? {
    val m = REL_PATH.matchEntire(before) ?: return null
    return RelPathMatch(m.value, m.groupValues[1])
}

/** query 是否处于相对路径输入状态；返回目录前缀部分（'.' / '..' / './…/'），否则 null。 */
@JsExport
fun relDirPart(q: String): String? {
    if (q == "." || q == "..") {
        return q
    }
    return REL_PATH.matchEntire(q)?.groupValues?.get(1)
}

/** 光标后的同词尾巴长度（到方括号/空白/引号为止），补全时一并替换，避免插入后残留半截词。 */
@JsExport
fun trailingWordLen(rest: String): Int {
    var n = 0
    while (n < rest.length) {
        val c = rest[n]
        if (c == '[' || c == ']' || c == '\'' || c == '"' || c == '`' || c.isWhitespace()) {
            break
        }
        n++
    }
    return n
}

/** `[[` 内的查询：可带 `路径:` 成员后缀（文件内函数/类/变量/行号）。 */
@JsExport
data class WikiTarget(
    val pathPart: String,
    val memberPart: String,
    val hasMember: Boolean,
    val dirPart: String?,
)

@JsExport
fun parseWikiTarget(query: String): WikiTarget {
    val colon = query.indexOf(':')
    val pathPart = if (colon >= 0) query.substring(0, colon) else query
    val memberPart = if (colon >= 0) query.substring(colon + 1) else ""
    val dirPart = if (colon >= 0) null else relDirPart(pathPart)
    return WikiTarget(pathPart, memberPart, colon >= 0, dirPart)
}

/**
 * `[[` 中带目录的路径查询：
 * - 默认 mixed：目录下文件夹 + 文件混排（`[[./`、`[[src/`）；
 * - 目录前缀后跟 `.`：筛文件（`[[./.`、`[[./.py`、`[[src/.`）；
 * - 目录前缀后多一个 `/`：筛文件夹（`[[.//`、`[[.//sub`、`[[src//`）；
 * - `dirPart` 为目录前缀；`filter` 为过滤标记之后继续输入的搜索词。
 */
@JsExport
data class WikiPathQuery(
    val dirPart: String,
    val mode: String,
    val filter: String,
    val relative: Boolean,
)

@JsExport
fun parsePathQuery(query: String): WikiPathQuery? {
    val q = query
    if (q == "." || q == "..") {
        return WikiPathQuery(q, "mixed", "", true)
    }
    val slash = q.lastIndexOf('/')
    if (slash < 0) {
        return null
    }
    var base = q.substring(0, slash + 1)
    val tail = q.substring(slash + 1)
    var mode = "mixed"
    var filter = tail
    if (base.endsWith("//")) {
        base = base.substring(0, base.length - 1)
        mode = "dirs"
    } else if (tail.startsWith(".")) {
        mode = "files"
        filter = tail.substring(1)
    }
    val relative = base.startsWith("./") || base.startsWith("../") || base == "./" || base == "../"
    return WikiPathQuery(base, mode, filter, relative)
}

/** 已闭合的 wiki 链接 `[[目标]]`；start/end 为在所在文本中的范围（含方括号）。 */
@JsExport
data class WikiLink(
    val rawTarget: String,
    val pathPart: String,
    val memberPart: String,
    val hasMember: Boolean,
    val start: Int,
    val end: Int,
)

/** 扫描文本里的 `[[路径]]` / `[[路径:成员]]` 链接（不跨行，不嵌套方括号）。 */
@JsExport
fun scanWikiLinks(text: String): Array<WikiLink> {
    val out = ArrayList<WikiLink>()
    var i = 0
    while (i < text.length - 3) {
        val start = text.indexOf("[[", i)
        if (start < 0) {
            break
        }
        val close = text.indexOf("]]", start + 2)
        if (close < 0) {
            break
        }
        val raw = text.substring(start + 2, close)
        if (raw.contains('[') || raw.contains(']') || raw.contains('\n') || raw.contains('\r')) {
            i = start + 2
            continue
        }
        val trimmed = raw.trim()
        if (trimmed.isNotEmpty()) {
            val target = parseWikiTarget(trimmed)
            out.add(WikiLink(trimmed, target.pathPart, target.memberPart, target.hasMember, start, close + 2))
        }
        i = close + 2
    }
    return out.toTypedArray()
}

/** 轻量 Python 符号（供 VS Code 补全与测试共用；PyCharm 侧用 PSI 精确解析）。 */
@JsExport
data class CodeSymbol(val name: String, val kind: String, val line: Int, val preview: String)

private val PY_DEF = Regex("""^\s*(?:async\s+)?def\s+([A-Za-z_][A-Za-z0-9_]*)""")
private val PY_CLASS = Regex("""^\s*class\s+([A-Za-z_][A-Za-z0-9_]*)""")
private val PY_LOOP = Regex("""^\s*(?:async\s+)?(?:for|while)\b""")
private val PY_VAR = Regex("""^\s*([A-Za-z_][A-Za-z0-9_]*)\s*(?::[^=\n]+)?=(?!=)""")
private val PY_KEYWORDS = setOf(
    "if", "else", "elif", "for", "while", "with", "def", "class", "return", "import", "from", "as",
    "try", "except", "finally", "raise", "pass", "break", "continue", "yield", "lambda", "global",
    "nonlocal", "del", "assert", "not", "and", "or", "in", "is", "None", "True", "False", "async",
    "await",
)

@JsExport
fun scanPythonSymbols(text: String): Array<CodeSymbol> {
    val out = ArrayList<CodeSymbol>()
    val seen = HashSet<String>()
    var triple: String? = null
    val lines = text.split("\n")
    for ((idx, raw) in lines.withIndex()) {
        val line = raw.trimEnd('\r')
        val trimmed = line.trim()
        if (triple != null) {
            if (line.contains(triple)) {
                triple = null
            }
            continue
        }
        if (trimmed.startsWith("\"\"\"") || trimmed.startsWith("'''")) {
            val q = if (trimmed.startsWith("\"\"\"")) "\"\"\"" else "'''"
            val rest = trimmed.substring(3)
            if (!rest.contains(q)) {
                triple = q
                continue
            }
            continue
        }
        if (trimmed.isEmpty() || trimmed.startsWith("#")) {
            continue
        }
        var name = ""
        var kind = ""
        if (PY_LOOP.containsMatchIn(line)) {
            name = (idx + 1).toString()
            kind = "loop"
        } else {
            for ((re, k) in listOf(PY_DEF to "function", PY_CLASS to "class", PY_VAR to "variable")) {
                val m = re.find(line)
                if (m != null) {
                    val candidate = m.groupValues[1]
                    if (k != "variable" || !PY_KEYWORDS.contains(candidate)) {
                        name = candidate
                        kind = k
                        break
                    }
                }
            }
        }
        if (name.isEmpty()) {
            continue
        }
        if (!seen.add("$kind:$name")) {
            continue
        }
        out.add(CodeSymbol(name, kind, idx + 1, trimmed.take(120)))
    }
    return out.toTypedArray()
}
