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
