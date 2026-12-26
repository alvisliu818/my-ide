package local.autoclaw.core

import kotlin.js.JsExport

/** 单条 toc 定义：`(toc:1.2:节点名)`。 */
@JsExport
data class TocMarker(
    /** 规范化后的位置路径，如 `1.2`（数字段为整数，支持 0 和负数） */
    val path: String,
    val title: String,
    /** 标记所在文件（相对路径，由调用方传入） */
    val file: String,
    /** 1-based 行号 */
    val line: Int,
)

/** 同一位置号的一处具体标记（用于把位置重复的所有位置都展示出来）。 */
@JsExport
data class TocOccurrence(
    val title: String,
    val file: String,
    /** 1-based 行号 */
    val line: Int,
)

/** 定义标记在文本中的位置范围（用于编辑器重复定义告警/诊断）。 */
@JsExport
data class TocDefinitionSpan(
    val path: String,
    val title: String,
    /** 1-based 行号 */
    val line: Int,
    /** 0-based 行内起始列（UTF-16） */
    val startColumn: Int,
    /** 0-based 行内结束列（不含） */
    val endColumn: Int,
)

/** 大纲树节点。 */
@JsExport
data class TocNode(
    val path: String,
    val title: String,
    /** 标记所在文件；缺父节点自动生成的占位节点为 null */
    val file: String?,
    /** 1-based 行号；占位节点为 0 */
    val line: Int,
    /** 缺父节点自动生成的占位节点（不可跳转） */
    val placeholder: Boolean,
    /** 同一位置号的重复标记数（0 = 唯一；>0 表示冲突，节点指向排序后的第一条） */
    val duplicates: Int,
    /** 该位置号的全部标记（按 file、line 排序，第一条即主节点；占位节点为空） */
    val occurrences: Array<TocOccurrence>,
    val children: Array<TocNode>,
)

/** 定义标记：`(toc:1.2:节点名)`（序号各段为整数，支持 0 和负数；节点名不含圆括号与换行）。 */
private val TOC_DEFINITION_MARKER = Regex("""\(toc:(-?\d+(?:\.-?\d+)*):([^()\r\n]+)\)""")

/** 跳转链接：`[节点名](toc:1.2)`（序号各段为整数，支持 0 和负数；只用于跳转与改写链接目标，不产生节点）。 */
private val TOC_LINK_MARKER = Regex("""\[([^\[\]\r\n]+)\]\(\s*toc:(-?\d+(?:\.-?\d+)*)\s*\)""")

private val MARKDOWN_EXTENSIONS = setOf("md", "markdown", "mdx")

/**
 * HTML/XML 这类标记语言文档里可能包含原样展示的源码片段，对它们只认 `<!-- ... -->` 注释里的定义，
 * 避免把 `<pre>` 里的示例文本误当成真正的定义。
 */
private val HTML_COMMENT_ONLY_EXTENSIONS = setOf("html", "htm", "xhtml", "xml", "svg")

private fun fileExtension(file: String?): String? {
    if (file == null) {
        return null
    }
    val name = file.substringAfterLast('/').substringAfterLast('\\')
    val dot = name.lastIndexOf('.')
    if (dot <= 0 || dot == name.length - 1) {
        return null
    }
    return name.substring(dot + 1).lowercase()
}

private fun onlyHtmlCommentMarkers(file: String): Boolean =
    fileExtension(file) in HTML_COMMENT_ONLY_EXTENSIONS

private fun isMarkdownFile(file: String?): Boolean =
    fileExtension(file) in MARKDOWN_EXTENSIONS

/**
 * 把 HTML 注释 `<!-- ... -->` 之外的所有非换行字符替换成空格（保持文本长度与行号不变），
 * 得到只供 toc 定义匹配使用的等长文本；后续算出的行号/列号与原文本完全一致。
 */
private fun maskHtmlComments(text: String): String {
    val masked = StringBuilder(text.length)
    var i = 0
    while (i < text.length) {
        if (text.startsWith("<!--", i)) {
            masked.append("    ")
            i += 4
            val close = text.indexOf("-->", i)
            val end = if (close < 0) text.length else close
            masked.append(text, i, end)
            i = end
            if (close >= 0) {
                masked.append("   ")
                i += 3
            }
        } else {
            val c = text[i]
            masked.append(if (c == '\n' || c == '\r') c else ' ')
            i++
        }
    }
    return masked.toString()
}

private fun markerSearchText(text: String, file: String?): String =
    if (file != null && onlyHtmlCommentMarkers(file)) maskHtmlComments(text) else text

/** 解析位置路径为整数段（每段支持 0 和负数）；任一段不是整数或格式不对返回 null。 */
internal fun parseTocPath(path: String): IntArray? {
    if (path.isEmpty()) {
        return null
    }
    val parts = path.split('.')
    val segs = IntArray(parts.size)
    for (i in parts.indices) {
        segs[i] = parts[i].toIntOrNull() ?: return null
    }
    return segs
}

/** 把位置路径规范化（如 `01.2` → `1.2`、`-0` → `0`）；非法路径返回 null。 */
fun normalizeTocPath(path: String): String? = parseTocPath(path)?.joinToString(".")

/** 按数字段做自然序比较（`1.9` 在 `1.10` 之前）。 */
internal fun compareTocSegments(a: IntArray, b: IntArray): Int {
    val n = minOf(a.size, b.size)
    for (i in 0 until n) {
        if (a[i] != b[i]) {
            return a[i].compareTo(b[i])
        }
    }
    return a.size.compareTo(b.size)
}

private class TocRawMatch(
    val start: Int,
    val end: Int,
    val rawPath: String,
    val pathStart: Int,
    val pathEnd: Int,
    val path: String,
    val title: String,
)

private fun isEscapedAt(text: String, index: Int): Boolean {
    var backslashes = 0
    var i = index - 1
    while (i >= 0 && text[i] == '\\') {
        backslashes++
        i--
    }
    return backslashes % 2 == 1
}

private fun findDefinitionTocMatches(line: String): List<TocRawMatch> {
    if (!line.contains("(toc:")) {
        return emptyList()
    }
    val out = ArrayList<TocRawMatch>()
    for (m in TOC_DEFINITION_MARKER.findAll(line)) {
        val start = m.range.first
        // `[节点名](toc:...)` / `![alt](toc:...)` 的圆括号是 Markdown 链接目标，不是定义
        if (start > 0 && line[start - 1] == ']') {
            continue
        }
        if (isEscapedAt(line, start)) {
            continue
        }
        val title = m.groupValues[2].trim()
        if (title.isEmpty()) {
            continue
        }
        val rawPath = m.groupValues[1]
        val segs = parseTocPath(rawPath) ?: continue
        // 匹配串形如 (toc:2.3:节点名)，位置号在 "toc:" 之后
        val pathStart = m.range.first + m.value.indexOf("toc:") + 4
        out.add(TocRawMatch(start, m.range.last + 1, rawPath, pathStart, pathStart + rawPath.length,
            segs.joinToString("."), title))
    }
    return out
}

private fun findLinkTocMatches(line: String): List<TocRawMatch> {
    if (!line.contains("toc:")) {
        return emptyList()
    }
    val out = ArrayList<TocRawMatch>()
    for (m in TOC_LINK_MARKER.findAll(line)) {
        val start = m.range.first
        // Markdown 图片 `![alt](toc:1)` 不是大纲节点
        if (start > 0 && line[start - 1] == '!') {
            continue
        }
        if (isEscapedAt(line, start)) {
            continue
        }
        val title = m.groupValues[1].trim()
        if (title.isEmpty()) {
            continue
        }
        val rawPath = m.groupValues[2]
        val segs = parseTocPath(rawPath) ?: continue
        // 匹配串形如 [节点名](toc:2.3)，位置号在最后一个 "toc:" 之后
        val pathStart = m.range.first + m.value.lastIndexOf("toc:") + 4
        out.add(TocRawMatch(start, m.range.last + 1, rawPath, pathStart, pathStart + rawPath.length,
            segs.joinToString("."), title))
    }
    return out
}

private fun markdownFenceOpener(s: String, start: Int, end: Int): Pair<Char, Int>? {
    var i = start
    var spaces = 0
    while (i < end && s[i] == ' ' && spaces < 4) {
        i++
        spaces++
    }
    if (spaces >= 4 || i >= end) {
        return null
    }
    val c = s[i]
    if (c != '`' && c != '~') {
        return null
    }
    var len = 0
    while (i + len < end && s[i + len] == c) {
        len++
    }
    if (len < 3) {
        return null
    }
    if (c == '`') {
        // CommonMark：反引号围栏的信息串里不能再出现反引号
        var k = i + len
        while (k < end) {
            if (s[k] == '`') {
                return null
            }
            k++
        }
    }
    return Pair(c, len)
}

private fun markdownClosingFence(s: String, start: Int, end: Int, fenceChar: Char, minLen: Int): Boolean {
    var i = start
    var spaces = 0
    while (i < end && s[i] == ' ' && spaces < 4) {
        i++
        spaces++
    }
    if (spaces >= 4 || i >= end || s[i] != fenceChar) {
        return false
    }
    var len = 0
    while (i + len < end && s[i + len] == fenceChar) {
        len++
    }
    if (len < minLen) {
        return false
    }
    var k = i + len
    while (k < end) {
        if (s[k] != ' ' && s[k] != '\t') {
            return false
        }
        k++
    }
    return true
}

private fun maskInlineCodeSpans(chars: CharArray, source: String, lineStart: Int, lineEnd: Int) {
    var i = lineStart
    while (i < lineEnd) {
        if (source[i] != '`' || isEscapedAt(source, i)) {
            i++
            continue
        }
        var run = 0
        while (i + run < lineEnd && source[i + run] == '`') {
            run++
        }
        var j = i + run
        var closeStart = -1
        while (j < lineEnd) {
            if (source[j] == '`') {
                var k = 0
                while (j + k < lineEnd && source[j + k] == '`') {
                    k++
                }
                if (k == run) {
                    closeStart = j
                    break
                }
                j += k
            } else {
                j++
            }
        }
        if (closeStart >= 0) {
            for (k in i until closeStart + run) {
                if (chars[k] != '\n' && chars[k] != '\r') {
                    chars[k] = ' '
                }
            }
            i = closeStart + run
        } else {
            i += run
        }
    }
}

/**
 * Markdown 可见内容的搜索文本：保留正文里的 `(toc:1.2:节点名)` 定义与 `[节点名](toc:1.2)` 跳转链接，
 * 把 HTML 注释、围栏代码块、行内代码替换成空格（保持长度与换行不变）。
 */
private fun maskMarkdownLinkSearchText(text: String): String {
    val chars = text.toCharArray()
    fun blank(from: Int, toExclusive: Int) {
        val end = minOf(toExclusive, chars.size)
        var k = maxOf(0, from)
        while (k < end) {
            val c = chars[k]
            if (c != '\n' && c != '\r') {
                chars[k] = ' '
            }
            k++
        }
    }
    // HTML 注释是隐藏内容，不当作可见链接
    var i = 0
    while (i < text.length) {
        val start = text.indexOf("<!--", i)
        if (start < 0) {
            break
        }
        val close = text.indexOf("-->", start + 4)
        val end = if (close < 0) text.length else close + 3
        blank(start, end)
        i = end
    }
    val snapshot = chars.concatToString()
    var lineStart = 0
    var fenceChar = '\u0000'
    var fenceLen = 0
    while (lineStart <= snapshot.length) {
        val nl = snapshot.indexOf('\n', lineStart)
        val lineEnd = if (nl < 0) snapshot.length else nl
        var contentEnd = lineEnd
        if (contentEnd > lineStart && snapshot[contentEnd - 1] == '\r') {
            contentEnd--
        }
        if (fenceLen > 0) {
            blank(lineStart, contentEnd)
            if (markdownClosingFence(snapshot, lineStart, contentEnd, fenceChar, fenceLen)) {
                fenceChar = '\u0000'
                fenceLen = 0
            }
        } else {
            val opener = markdownFenceOpener(snapshot, lineStart, contentEnd)
            if (opener != null) {
                blank(lineStart, contentEnd)
                fenceChar = opener.first
                fenceLen = opener.second
            } else {
                maskInlineCodeSpans(chars, snapshot, lineStart, contentEnd)
            }
        }
        if (nl < 0) {
            break
        }
        lineStart = nl + 1
    }
    return chars.concatToString()
}

private fun trimTrailingCr(line: String): String =
    if (line.endsWith("\r")) line.substring(0, line.length - 1) else line

private fun scanDefinitionTocLines(searchable: String, file: String): Array<TocMarker> {
    val out = mutableListOf<TocMarker>()
    val lines = searchable.split("\n")
    for ((index, raw) in lines.withIndex()) {
        val line = trimTrailingCr(raw)
        if (!line.contains("(toc:")) {
            continue
        }
        for (m in findDefinitionTocMatches(line)) {
            out.add(TocMarker(m.path, m.title, file, index + 1))
        }
    }
    return out.toTypedArray()
}

/**
 * 扫描整段文本里的全部 toc 定义 `(toc:1.2:节点名)`（按行扫描，行号 1-based）。
 * - Markdown：忽略围栏代码块、行内代码与 HTML 注释；
 * - HTML/XML/SVG：只识别 `<!-- -->` 注释里的定义，忽略 `<pre>` 等位置的源码片段；
 * - 其他文件按纯文本匹配，不校验语言注释符；同一行多条定义都会返回。
 * 跳转链接 `[节点名](toc:1.2)` 只作跳转引用，不产生节点。
 */
@JsExport
fun scanToc(text: String, file: String): Array<TocMarker> {
    val searchable = if (isMarkdownFile(file)) maskMarkdownLinkSearchText(text) else markerSearchText(text, file)
    return scanDefinitionTocLines(searchable, file)
}

private fun scanDefinitionSpans(searchable: String): Array<TocDefinitionSpan> {
    val out = ArrayList<TocDefinitionSpan>()
    var lineStart = 0
    var lineNo = 1
    while (lineStart <= searchable.length) {
        val nl = searchable.indexOf('\n', lineStart)
        val lineEnd = if (nl < 0) searchable.length else nl
        var contentEnd = lineEnd
        if (contentEnd > lineStart && searchable[contentEnd - 1] == '\r') {
            contentEnd--
        }
        val line = searchable.substring(lineStart, contentEnd)
        if (line.contains("(toc:")) {
            for (m in findDefinitionTocMatches(line)) {
                out.add(TocDefinitionSpan(m.path, m.title, lineNo, m.start, m.end))
            }
        }
        if (nl < 0) {
            break
        }
        lineStart = nl + 1
        lineNo++
    }
    return out.toTypedArray()
}

/** 扫描整段文本里的全部 toc 定义位置范围（行列号按原文本，1-based 行 / 0-based UTF-16 列）。 */
@JsExport
fun scanTocDefinitionSpans(text: String, file: String): Array<TocDefinitionSpan> {
    val searchable = if (isMarkdownFile(file)) maskMarkdownLinkSearchText(text) else markerSearchText(text, file)
    return scanDefinitionSpans(searchable)
}

private class TocNodeBuilder(
    val path: String,
    val segments: IntArray,
    val title: String,
    val file: String?,
    val line: Int,
    val placeholder: Boolean,
    val duplicates: Int,
    val occurrences: Array<TocOccurrence>,
) {
    val children = mutableListOf<TocNodeBuilder>()

    fun freeze(): TocNode {
        children.sortWith(Comparator { a, b -> compareTocSegments(a.segments, b.segments) })
        return TocNode(path, title, file, line, placeholder, duplicates, occurrences,
            children.map { it.freeze() }.toTypedArray())
    }
}

private fun parentPathOf(segments: IntArray): String =
    (0 until segments.size - 1).joinToString(".") { segments[it].toString() }

/**
 * 把标记列表组装成大纲树：
 * - 同层按数字大小排序（1.9 在 1.10 前）；
 * - 缺父节点时自动补「未命名」占位父节点（placeholder=true，显式带位置号，不可跳转）；
 * - 同一位置号重复出现时节点保留一条（按 file、line 排序取第一），duplicates = 其余条数。
 */
@JsExport
fun buildTocTree(markers: Array<TocMarker>): Array<TocNode> {
    // key = 规范化路径（"01.2" → "1.2"）
    val grouped = LinkedHashMap<String, Pair<IntArray, MutableList<TocMarker>>>()
    // 完全相同的标记（位置、节点名、文件、行号都一样）只保留一条：
    // 防止调用方重复收录同一文件时被误判成「位置重复」
    val seen = HashSet<String>()
    for (m in markers) {
        val segs = parseTocPath(m.path) ?: continue
        val key = segs.joinToString(".")
        val markerKey = "$key\u0000${m.title}\u0000${m.file}\u0000${m.line}"
        if (!seen.add(markerKey)) {
            continue
        }
        val g = grouped.getOrPut(key) { segs to mutableListOf() }
        g.second.add(m)
    }
    if (grouped.isEmpty()) {
        return emptyArray()
    }

    val builders = LinkedHashMap<String, TocNodeBuilder>()
    for ((path, g) in grouped) {
        val sorted = g.second.sortedWith(compareBy<TocMarker> { it.file }.thenBy { it.line })
        val first = sorted[0]
        val occurrences = sorted.map { TocOccurrence(it.title, it.file, it.line) }.toTypedArray()
        builders[path] = TocNodeBuilder(
            path, g.first, first.title, first.file, first.line,
            placeholder = false, duplicates = sorted.size - 1, occurrences = occurrences,
        )
    }

    fun ensurePlaceholder(path: String, segs: IntArray): TocNodeBuilder {
        builders[path]?.let { return it }
        val b = TocNodeBuilder(path, segs, "未命名", null, 0, placeholder = true,
            duplicates = 0, occurrences = emptyArray())
        builders[path] = b
        if (segs.size > 1) {
            val parent = ensurePlaceholder(parentPathOf(segs), segs.copyOfRange(0, segs.size - 1))
            parent.children.add(b)
        }
        return b
    }

    // 先收集现有路径的快照：ensurePlaceholder 可能新增占位节点
    for (path in builders.keys.toList()) {
        val b = builders[path] ?: continue
        if (b.segments.size > 1) {
            val parent = ensurePlaceholder(parentPathOf(b.segments), b.segments.copyOfRange(0, b.segments.size - 1))
            parent.children.add(b)
        }
    }

    val roots = builders.values.filter { it.segments.size == 1 }
        .sortedWith(Comparator { a, b -> compareTocSegments(a.segments, b.segments) })
    return roots.map { it.freeze() }.toTypedArray()
}

// —— 树的交互编辑（缩进/取消缩进/拖拽排序）与自动改序号 ——

/** 旧位置号 → 新位置号。 */
@JsExport
data class TocPathChange(
    val oldPath: String,
    val newPath: String,
)

/** 结构调整结果：操作后的新树 + 每个旧节点的编号变化。 */
@JsExport
data class TocEditPlan(
    /** 是否真的发生了结构变化 */
    val changed: Boolean,
    /** 未变化时的原因提示（如「第一个节点不能缩进」）；成功时为空串 */
    val message: String,
    /** 操作后的新树（已经按同层 1..N 重新编号） */
    val roots: Array<TocNode>,
    /** 旧路径 → 新路径（包含所有保留下来的节点，便于适配层同步选中项） */
    val changes: Array<TocPathChange>,
)

/** 文本里一处 toc 位置号替换（行号 1-based，列 0-based，UTF-16 code unit）。 */
@JsExport
data class TocTextEdit(
    val line: Int,
    val startColumn: Int,
    val endColumn: Int,
    val newText: String,
)

private class TocMutableNode(
    val oldPath: String,
    val title: String,
    val file: String?,
    val line: Int,
    val placeholder: Boolean,
    val duplicates: Int,
    val occurrences: Array<TocOccurrence>,
) {
    var parent: TocMutableNode? = null
    val children = mutableListOf<TocMutableNode>()
    var newPath: String = ""
}

private class TocEditModel(
    val forest: MutableList<TocMutableNode>,
    val byOldPath: Map<String, TocMutableNode>,
    /** 编辑前每个同级组的原槽位编号（key = 父节点旧路径，顶层为 ""）。 */
    val oldSlotsByParent: Map<String, List<Int>>,
)

private fun oldParentKeyOf(path: String): String {
    val dot = path.lastIndexOf('.')
    return if (dot < 0) "" else path.substring(0, dot)
}

private fun oldLastSegment(path: String): Int? = parseTocPath(path)?.lastOrNull()

private fun collectTocSlots(roots: Array<TocNode>): Map<String, List<Int>> {
    val out = HashMap<String, List<Int>>()
    fun walk(nodes: Array<TocNode>, parentKey: String) {
        out[parentKey] = nodes.mapNotNull { oldLastSegment(it.path) }.sorted()
        for (n in nodes) {
            walk(n.children, n.path)
        }
    }
    walk(roots, "")
    return out
}

private fun cloneTocForest(roots: Array<TocNode>): TocEditModel {
    val forest = mutableListOf<TocMutableNode>()
    val byPath = LinkedHashMap<String, TocMutableNode>()
    fun cloneNode(n: TocNode, parent: TocMutableNode?): TocMutableNode {
        val m = TocMutableNode(n.path, n.title, n.file, n.line, n.placeholder, n.duplicates, n.occurrences)
        m.parent = parent
        byPath[m.oldPath] = m
        for (c in n.children) {
            m.children.add(cloneNode(c, m))
        }
        return m
    }
    for (r in roots) {
        forest.add(cloneNode(r, null))
    }
    return TocEditModel(forest, byPath, collectTocSlots(roots))
}

private fun siblingsOf(node: TocMutableNode, model: TocEditModel): MutableList<TocMutableNode> {
    val p = node.parent
    return if (p == null) model.forest else p.children
}

private fun preorderIndex(forest: List<TocMutableNode>): Map<TocMutableNode, Int> {
    val order = LinkedHashMap<TocMutableNode, Int>()
    var next = 0
    fun walk(list: List<TocMutableNode>) {
        for (n in list) {
            order[n] = next++
            walk(n.children)
        }
    }
    walk(forest)
    return order
}

/** 选中的节点里，如果同时选了祖先和后代，只保留祖先（移动祖先会带着后代）；结果按树先序排序。 */
private fun normalizeTocSelection(model: TocEditModel, selected: Array<String>): List<TocMutableNode> {
    val requested = HashSet<String>()
    for (p in selected) {
        if (p.isNotEmpty()) {
            requested.add(p)
        }
    }
    if (requested.isEmpty()) {
        return emptyList()
    }
    val picked = ArrayList<TocMutableNode>()
    for ((oldPath, node) in model.byOldPath) {
        if (!requested.contains(oldPath)) {
            continue
        }
        var ancestor = node.parent
        var covered = false
        while (ancestor != null) {
            if (requested.contains(ancestor.oldPath)) {
                covered = true
                break
            }
            ancestor = ancestor.parent
        }
        if (!covered) {
            picked.add(node)
        }
    }
    val order = preorderIndex(model.forest)
    picked.sortWith(Comparator { a, b -> (order[a] ?: 0).compareTo(order[b] ?: 0) })
    return picked
}

private fun tocStructureSignature(forest: List<TocMutableNode>): String {
    val sb = StringBuilder()
    fun walk(list: List<TocMutableNode>, depth: Int) {
        for (n in list) {
            sb.append(depth).append(':').append(n.oldPath).append(';')
            walk(n.children, depth + 1)
        }
    }
    walk(forest, 0)
    return sb.toString()
}

private fun pruneEmptyPlaceholders(forest: MutableList<TocMutableNode>) {
    fun pruneList(list: MutableList<TocMutableNode>) {
        val it = list.iterator()
        while (it.hasNext()) {
            val n = it.next()
            pruneList(n.children)
            if (n.placeholder && n.children.isEmpty()) {
                it.remove()
            }
        }
    }
    pruneList(forest)
}

private fun isAncestorOrSelf(possibleAncestor: TocMutableNode, node: TocMutableNode): Boolean {
    var cur: TocMutableNode? = node
    while (cur != null) {
        if (cur === possibleAncestor) {
            return true
        }
        cur = cur.parent
    }
    return false
}

/** 原同级成员中旧末段编号最长递增子序列（保序锚点；通常全部成员都保留原编号）。 */
private fun longestIncreasingTocMemberIndices(indices: List<Int>, oldNums: IntArray): List<Int> {
    if (indices.isEmpty()) {
        return emptyList()
    }
    val prev = IntArray(indices.size) { -1 }
    val tails = ArrayList<Int>()
    for (p in indices.indices) {
        val value = oldNums[indices[p]]
        var lo = 0
        var hi = tails.size
        while (lo < hi) {
            val mid = (lo + hi) / 2
            if (oldNums[indices[tails[mid]]] < value) lo = mid + 1 else hi = mid
        }
        if (lo > 0) {
            prev[p] = tails[lo - 1]
        }
        if (lo == tails.size) tails.add(p) else tails[lo] = p
    }
    val out = ArrayList<Int>()
    var cur = tails.lastOrNull() ?: return emptyList()
    while (cur >= 0) {
        out.add(indices[cur])
        cur = prev[cur]
    }
    out.reverse()
    return out
}

/**
 * 按新结构写入路径，同时尽量保留各层原编号槽位与空号：
 * - 每层沿用编辑前该层编号集合/起始号，不压平已有空号；
 * - 成员不变的纯排序直接复用原编号集合按新顺序分配；
 * - 移出节点不重排留下节点；移入节点优先沿用不冲突的旧末段编号，其次用空位，无空位才顺移后面的同级节点；
 * - 原本没有子节点的新层默认从 1 开始。
 */
private fun assignPathsPreservingGaps(
    list: List<TocMutableNode>,
    parentPath: String,
    parentOldKey: String,
    oldSlotsByParent: Map<String, List<Int>>,
    changes: MutableList<TocPathChange>,
) {
    if (list.isEmpty()) {
        return
    }
    val oldSlots = oldSlotsByParent[parentOldKey].orEmpty()
    val membership = BooleanArray(list.size) { oldParentKeyOf(list[it].oldPath) == parentOldKey }
    val oldNums = IntArray(list.size) { oldLastSegment(list[it].oldPath) ?: 0 }
    val assigned = IntArray(list.size)
    if (oldSlots.isEmpty()) {
        for (i in list.indices) assigned[i] = i + 1
    } else if (list.size == oldSlots.size && membership.all { it }) {
        for (i in list.indices) assigned[i] = oldSlots[i]
    } else {
        val memberIndices = list.indices.filter { membership[it] }
        val anchors = longestIncreasingTocMemberIndices(memberIndices, oldNums)
        val base = oldSlots.first()
        if (anchors.isEmpty()) {
            for (i in list.indices) assigned[i] = base + i
        } else {
            val firstAnchorIdx = anchors.first()
            for (i in 0 until firstAnchorIdx) assigned[i] = base + i
            val anchorValues = IntArray(list.size) { Int.MIN_VALUE }
            for (idx in anchors) anchorValues[idx] = oldNums[idx] + firstAnchorIdx
            var prev: Int? = if (firstAnchorIdx > 0) assigned[firstAnchorIdx - 1] else null
            var i = firstAnchorIdx
            while (i < list.size) {
                if (anchorValues[i] != Int.MIN_VALUE) {
                    assigned[i] = anchorValues[i]
                    prev = assigned[i]
                    i++
                    continue
                }
                var j = i
                while (j < list.size && anchorValues[j] == Int.MIN_VALUE) j++
                var rightVal: Int? = if (j < list.size) anchorValues[j] else null
                for (k in i until j) {
                    val prevVal = prev
                    val oldCand = oldNums[k]
                    var cand: Int
                    if (prevVal != null && oldCand > prevVal && (rightVal == null || oldCand < rightVal)) {
                        cand = oldCand
                    } else {
                        cand = if (prevVal == null) base else prevVal + 1
                    }
                    if (rightVal != null && cand >= rightVal) {
                        val delta = cand - rightVal + 1
                        for (a in j until list.size) {
                            if (anchorValues[a] != Int.MIN_VALUE) anchorValues[a] += delta
                        }
                        rightVal += delta
                    }
                    assigned[k] = cand
                    prev = cand
                }
                i = j
            }
        }
    }
    for (i in list.indices) {
        val n = list[i]
        val np = if (parentPath.isEmpty()) assigned[i].toString() else "$parentPath.${assigned[i]}"
        n.newPath = np
        changes.add(TocPathChange(n.oldPath, np))
    }
    for (n in list) {
        assignPathsPreservingGaps(n.children, n.newPath, n.oldPath, oldSlotsByParent, changes)
    }
}

private fun toTocNodes(list: List<TocMutableNode>): Array<TocNode> =
    list.map { n ->
        TocNode(
            n.newPath, n.title, n.file, n.line, n.placeholder, n.duplicates, n.occurrences,
            toTocNodes(n.children),
        )
    }.toTypedArray()

private fun finishTocEdit(
    model: TocEditModel,
    beforeSignature: String,
    fallbackRoots: Array<TocNode>,
    noChangeMessage: String,
): TocEditPlan {
    pruneEmptyPlaceholders(model.forest)
    if (tocStructureSignature(model.forest) == beforeSignature) {
        return TocEditPlan(false, noChangeMessage, fallbackRoots, emptyArray())
    }
    val changes = ArrayList<TocPathChange>()
    assignPathsPreservingGaps(model.forest, "", "", model.oldSlotsByParent, changes)
    return TocEditPlan(true, "", toTocNodes(model.forest), changes.toTypedArray())
}

/** 缩进：选中节点（或连续选区块）变成前一个同级节点的最后一个子节点；整棵树按新顺序重新编号。 */
@JsExport
fun editTocIndent(roots: Array<TocNode>, selected: Array<String>): TocEditPlan {
    val model = cloneTocForest(roots)
    val before = tocStructureSignature(model.forest)
    val picked = normalizeTocSelection(model, selected)
    if (picked.isEmpty()) {
        return TocEditPlan(false, "请先选择要缩进的节点", roots, emptyArray())
    }
    val pickedSet = picked.toHashSet()
    var moved = false
    fun processChildren(children: MutableList<TocMutableNode>) {
        // 先处理更深层，避免外层移动改变当前列表
        for (child in children.toList()) {
            processChildren(child.children)
        }
        var i = 0
        while (i < children.size) {
            if (!pickedSet.contains(children[i])) {
                i++
                continue
            }
            var j = i
            while (j + 1 < children.size && pickedSet.contains(children[j + 1])) {
                j++
            }
            if (i == 0) {
                // 同级第一个节点无法再缩进（连续块首节点也一样）
                i = j + 1
                continue
            }
            val dest = children[i - 1]
            val block = children.subList(i, j + 1).toList()
            repeat(block.size) { children.removeAt(i) }
            for (b in block) {
                b.parent = dest
                dest.children.add(b)
            }
            moved = true
            // 删除后 i 指向未处理的下一个同级节点
        }
    }
    processChildren(model.forest)
    if (!moved) {
        return TocEditPlan(false, "第一个节点不能缩进（前面没有同级节点）", roots, emptyArray())
    }
    return finishTocEdit(model, before, roots, "位置没有变化")
}

/** 取消缩进：选中节点变成其父节点之后的同级节点；父节点是占位节点时自动清理空占位。 */
@JsExport
fun editTocOutdent(roots: Array<TocNode>, selected: Array<String>): TocEditPlan {
    val model = cloneTocForest(roots)
    val before = tocStructureSignature(model.forest)
    val picked = normalizeTocSelection(model, selected)
    if (picked.isEmpty()) {
        return TocEditPlan(false, "请先选择要取消缩进的节点", roots, emptyArray())
    }
    val pickedSet = picked.toHashSet()
    val parentOrder = LinkedHashSet<TocMutableNode>()
    for (n in picked) {
        val p = n.parent
        if (p != null) {
            parentOrder.add(p)
        }
    }
    if (parentOrder.isEmpty()) {
        return TocEditPlan(false, "顶层节点不能取消缩进", roots, emptyArray())
    }
    var moved = false
    for (parent in parentOrder) {
        val block = parent.children.filter { pickedSet.contains(it) }
        if (block.isEmpty()) {
            continue
        }
        parent.children.removeAll(block)
        val gp = parent.parent
        val gpList = if (gp == null) model.forest else gp.children
        val idx = gpList.indexOf(parent)
        if (idx < 0) {
            // 理论上不会发生：把子节点还回去避免丢失
            parent.children.addAll(block)
            continue
        }
        gpList.addAll(idx + 1, block)
        for (b in block) {
            b.parent = gp
        }
        moved = true
    }
    if (!moved) {
        return TocEditPlan(false, "顶层节点不能取消缩进", roots, emptyArray())
    }
    return finishTocEdit(model, before, roots, "位置没有变化")
}

private fun moveTocRelative(
    roots: Array<TocNode>,
    selected: Array<String>,
    targetPath: String,
    after: Boolean,
): TocEditPlan {
    val model = cloneTocForest(roots)
    val before = tocStructureSignature(model.forest)
    val picked = normalizeTocSelection(model, selected)
    if (picked.isEmpty()) {
        return TocEditPlan(false, "请先选择要移动的节点", roots, emptyArray())
    }
    val target = model.byOldPath[targetPath]
        ?: return TocEditPlan(false, "找不到目标节点", roots, emptyArray())
    for (sel in picked) {
        if (isAncestorOrSelf(sel, target)) {
            return TocEditPlan(false, "不能移动到自身或子节点旁边", roots, emptyArray())
        }
    }
    for (sel in picked) {
        siblingsOf(sel, model).remove(sel)
    }
    val targetList = siblingsOf(target, model)
    val idx = targetList.indexOf(target)
    if (idx < 0) {
        return TocEditPlan(false, "找不到目标节点", roots, emptyArray())
    }
    val insertAt = if (after) idx + 1 else idx
    targetList.addAll(insertAt, picked)
    for (sel in picked) {
        sel.parent = target.parent
    }
    return finishTocEdit(model, before, roots, "位置没有变化")
}

/** 把选中节点移动到目标节点之前（成为同级）。 */
@JsExport
fun editTocMoveBefore(roots: Array<TocNode>, selected: Array<String>, targetPath: String): TocEditPlan =
    moveTocRelative(roots, selected, targetPath, after = false)

/** 把选中节点移动到目标节点之后（成为同级）。 */
@JsExport
fun editTocMoveAfter(roots: Array<TocNode>, selected: Array<String>, targetPath: String): TocEditPlan =
    moveTocRelative(roots, selected, targetPath, after = true)

/** 把选中节点移动为目标节点的最后一个子节点。 */
@JsExport
fun editTocMoveInto(roots: Array<TocNode>, selected: Array<String>, targetPath: String): TocEditPlan {
    val model = cloneTocForest(roots)
    val before = tocStructureSignature(model.forest)
    val picked = normalizeTocSelection(model, selected)
    if (picked.isEmpty()) {
        return TocEditPlan(false, "请先选择要移动的节点", roots, emptyArray())
    }
    val target = model.byOldPath[targetPath]
        ?: return TocEditPlan(false, "找不到目标节点", roots, emptyArray())
    for (sel in picked) {
        if (isAncestorOrSelf(sel, target)) {
            return TocEditPlan(false, "不能移动到自身或子节点下", roots, emptyArray())
        }
    }
    for (sel in picked) {
        siblingsOf(sel, model).remove(sel)
    }
    for (sel in picked) {
        sel.parent = target
        target.children.add(sel)
    }
    return finishTocEdit(model, before, roots, "位置没有变化")
}

/** 把选中节点移动到最顶层末尾。 */
@JsExport
fun editTocMoveToRoot(roots: Array<TocNode>, selected: Array<String>): TocEditPlan {
    val model = cloneTocForest(roots)
    val before = tocStructureSignature(model.forest)
    val picked = normalizeTocSelection(model, selected)
    if (picked.isEmpty()) {
        return TocEditPlan(false, "请先选择要移动的节点", roots, emptyArray())
    }
    for (sel in picked) {
        siblingsOf(sel, model).remove(sel)
    }
    for (sel in picked) {
        sel.parent = null
        model.forest.add(sel)
    }
    return finishTocEdit(model, before, roots, "位置没有变化")
}

/**
 * 节点往下移 `gap` 个序号并空出 `gap` 个空号：该节点及它后面的所有同级节点、以及它们的后代
 * 序号统一加上 `gap`（保留已有空号与后代相对序号）；节点以前的同级节点不变。
 * 例：同级 A(1)、B(2)、C(3)，对 B 下移 2 → A(1)、B(4)、C(5)，2、3 空出，B/C 的后代前缀也同步变。
 */
@JsExport
fun editTocShiftDown(roots: Array<TocNode>, targetPath: String, gap: Int): TocEditPlan {
    val model = cloneTocForest(roots)
    val target = model.byOldPath[targetPath]
        ?: return TocEditPlan(false, "找不到目标节点", roots, emptyArray())
    if (gap <= 0) {
        return TocEditPlan(false, "下移的序号数必须大于 0", roots, emptyArray())
    }
    val siblings = siblingsOf(target, model)
    val targetIdx = siblings.indexOf(target)
    if (targetIdx < 0) {
        return TocEditPlan(false, "找不到目标节点", roots, emptyArray())
    }
    val targetSegs = parseTocPath(target.oldPath)
        ?: return TocEditPlan(false, "目标节点位置号无效", roots, emptyArray())
    val parentPath = parentPathOf(targetSegs)

    val mapping = LinkedHashMap<String, String>()
    fun recordUnchanged(list: List<TocMutableNode>) {
        for (n in list) {
            n.newPath = n.oldPath
            mapping[n.oldPath] = n.oldPath
            recordUnchanged(n.children)
        }
    }
    fun remapSubtree(n: TocMutableNode, newPath: String) {
        n.newPath = newPath
        mapping[n.oldPath] = newPath
        for (c in n.children) {
            val segs = parseTocPath(c.oldPath) ?: continue
            remapSubtree(c, "$newPath.${segs.last()}")
        }
    }
    recordUnchanged(model.forest)
    for (i in targetIdx until siblings.size) {
        val s = siblings[i]
        val segs = parseTocPath(s.oldPath) ?: continue
        val newNumber = segs.last() + gap
        val newPath = if (parentPath.isEmpty()) newNumber.toString() else "$parentPath.$newNumber"
        remapSubtree(s, newPath)
    }

    val changes = ArrayList<TocPathChange>()
    fun emitChanges(list: List<TocMutableNode>) {
        for (n in list) {
            changes.add(TocPathChange(n.oldPath, n.newPath))
            emitChanges(n.children)
        }
    }
    emitChanges(model.forest)
    fun toNodes(list: List<TocMutableNode>): Array<TocNode> =
        list.map { n ->
            TocNode(
                n.newPath, n.title, n.file, n.line, n.placeholder, n.duplicates, n.occurrences,
                toNodes(n.children),
            )
        }.toTypedArray()
    return TocEditPlan(true, "", toNodes(model.forest), changes.toTypedArray())
}

/**
 * 通用「拖到某个节点上」：同一父级下按越过目标的方向重排（从目标前面拖过来 → 放到目标后面；
 * 从后面拖过来 → 放到目标前面），跨父级则挂到目标节点末尾；目标为空时由调用方走 MoveToRoot。
 */
@JsExport
fun editTocDropOn(roots: Array<TocNode>, selected: Array<String>, targetPath: String): TocEditPlan {
    val model = cloneTocForest(roots)
    val picked = normalizeTocSelection(model, selected)
    if (picked.isEmpty()) {
        return TocEditPlan(false, "请先选择要移动的节点", roots, emptyArray())
    }
    val target = model.byOldPath[targetPath]
        ?: return TocEditPlan(false, "找不到目标节点", roots, emptyArray())
    for (sel in picked) {
        if (isAncestorOrSelf(sel, target)) {
            return TocEditPlan(false, "不能移动到自身或子节点下", roots, emptyArray())
        }
    }
    val targetParent = target.parent
    val sameParent = picked.all { it.parent === targetParent }
    if (!sameParent) {
        return editTocMoveInto(roots, selected, targetPath)
    }
    val list = if (targetParent == null) model.forest else targetParent.children
    val targetIdx = list.indexOf(target)
    val firstPickedIdx = list.indexOf(picked.first())
    if (targetIdx < 0 || firstPickedIdx < 0) {
        return TocEditPlan(false, "找不到目标节点", roots, emptyArray())
    }
    return if (firstPickedIdx < targetIdx) {
        moveTocRelative(roots, selected, targetPath, after = true)
    } else {
        moveTocRelative(roots, selected, targetPath, after = false)
    }
}

/** 右键「重新编号」：整棵树从 1 开始按当前顺序逐层连续重编号（顶层 1、2…，子层 .1、.2…），不保留空号与负数。 */
@JsExport
fun renumberTocFromOne(roots: Array<TocNode>): TocEditPlan {
    if (roots.isEmpty()) {
        return TocEditPlan(false, "没有可重新编号的 TOC 节点", roots, emptyArray())
    }
    val changes = ArrayList<TocPathChange>()
    var changedAny = false
    fun rebuild(list: Array<TocNode>, parentPath: String): Array<TocNode> =
        list.mapIndexed { index, n ->
            val np = if (parentPath.isEmpty()) (index + 1).toString() else "$parentPath.${index + 1}"
            if (np != n.path) {
                changedAny = true
            }
            changes.add(TocPathChange(n.path, np))
            n.copy(path = np, children = rebuild(n.children, np))
        }.toTypedArray()
    val newRoots = rebuild(roots, "")
    if (!changedAny) {
        return TocEditPlan(false, "已经是 1 开始的顺序编号", roots, emptyArray())
    }
    return TocEditPlan(true, "", newRoots, changes.toTypedArray())
}

/**
 * 右键「改序号」：只修改节点所在层级的末段序号（支持 0 与负数），同层其它节点保持原序号与空号；
 * 该节点的后代前缀和所有定义/跳转链接同步改写。目标序号已被同级节点占用时拒绝修改，保持编号唯一。
 */
@JsExport
fun editTocSetNumber(roots: Array<TocNode>, targetPath: String, newNumber: Int): TocEditPlan {
    val targetSegs = parseTocPath(targetPath)
        ?: return TocEditPlan(false, "找不到要改序号的节点", roots, emptyArray())
    var target: TocNode? = null
    fun findTarget(list: Array<TocNode>) {
        for (n in list) {
            if (n.path == targetPath) {
                target = n
                return
            }
            findTarget(n.children)
            if (target != null) {
                return
            }
        }
    }
    findTarget(roots)
    if (target == null) {
        return TocEditPlan(false, "找不到要改序号的节点", roots, emptyArray())
    }
    val oldNumber = targetSegs.last()
    if (oldNumber == newNumber) {
        return TocEditPlan(false, "序号没有变化", roots, emptyArray())
    }
    val parentPath = parentPathOf(targetSegs)
    val siblings: Array<TocNode> = if (parentPath.isEmpty()) {
        roots
    } else {
        var parent: TocNode? = null
        fun findParent(list: Array<TocNode>) {
            for (n in list) {
                if (n.path == parentPath) {
                    parent = n
                    return
                }
                findParent(n.children)
                if (parent != null) {
                    return
                }
            }
        }
        findParent(roots)
        parent?.children ?: return TocEditPlan(false, "找不到父级节点", roots, emptyArray())
    }
    val occupied = siblings.firstOrNull { it.path != targetPath && oldLastSegment(it.path) == newNumber }
    if (occupied != null) {
        return TocEditPlan(false, "序号 $newNumber 已被同级节点「${occupied.title}」占用", roots, emptyArray())
    }
    val newPrefix = if (parentPath.isEmpty()) newNumber.toString() else "$parentPath.$newNumber"
    val changes = ArrayList<TocPathChange>()
    fun rebuild(n: TocNode): TocNode {
        val np = when {
            n.path == targetPath -> newPrefix
            n.path.startsWith("$targetPath.") -> newPrefix + n.path.substring(targetPath.length)
            else -> n.path
        }
        changes.add(TocPathChange(n.path, np))
        return n.copy(path = np, children = n.children.map { rebuild(it) }.toTypedArray())
    }
    val remapped = roots.map { rebuild(it) }.toTypedArray()
    fun sortForest(list: Array<TocNode>): Array<TocNode> =
        list.sortedWith(Comparator { a, b ->
            compareTocSegments(parseTocPath(a.path) ?: IntArray(0), parseTocPath(b.path) ?: IntArray(0))
        }).map { it.copy(children = sortForest(it.children)) }.toTypedArray()
    // 改号后按新数字大小重排同级（与原树重扫后的顺序一致），选中项由 changes 映射到新路径
    return TocEditPlan(true, "", sortForest(remapped), changes.toTypedArray())
}

/** 定位结果：当前行所属的 TOC 树节点；occurrenceIndex = 0 表示节点主定义，>0 表示该节点的「同位置」重复定义。 */
@JsExport
data class TocLocateResult(
    val path: String,
    val title: String,
    val file: String,
    /** 1-based 行号 */
    val line: Int,
    val occurrenceIndex: Int,
)

/**
 * 在指定文件里定位 [line]（1-based）所属的 TOC 树节点：
 * 取该文件中定义行号 <= line 的最后一个节点（包含同位置重复定义），
 * 如果前面没有节点（光标/视口在文件中第一个定义之前），取该文件里第一个节点。
 * 没有匹配节点时返回 null。
 */
@JsExport
fun locateTocNode(roots: Array<TocNode>, file: String, line: Int): TocLocateResult? {
    val candidates = ArrayList<TocLocateResult>()
    fun visit(n: TocNode) {
        if (!n.placeholder) {
            val occs = n.occurrences
            if (occs.isNotEmpty()) {
                occs.forEachIndexed { idx, occ ->
                    if (occ.file == file && occ.line > 0) {
                        candidates.add(TocLocateResult(n.path, occ.title, occ.file, occ.line, idx))
                    }
                }
            } else if (n.file == file && n.line > 0) {
                candidates.add(TocLocateResult(n.path, n.title, n.file, n.line, 0))
            }
        }
        n.children.forEach { visit(it) }
    }
    roots.forEach { visit(it) }
    if (candidates.isEmpty()) {
        return null
    }
    candidates.sortWith(compareBy<TocLocateResult> { it.line }.thenBy { it.occurrenceIndex })
    var chosen = candidates.first()
    for (c in candidates) {
        if (c.line <= line) {
            chosen = c
        } else {
            break
        }
    }
    return chosen
}

/**
 * 按「旧位置号 → 新位置号」映射扫描文本，返回所有需要替换的 toc 位置号数字段区间
 * （定义 `(toc:位置号:标题)` 与 Markdown 跳转链接 `](toc:位置号)`）。
 * 一次性匹配原始文本（不做顺序字符串替换），因此交换序号等环形映射也不会互相覆盖。
 */
@JsExport
fun computeTocTextEdits(text: String, changes: Array<TocPathChange>): Array<TocTextEdit> =
    computeTocTextEditsInternal(text, changes, null)

/** 按文件类型过滤后计算文本改写（Markdown 同时改写定义与跳转链接，HTML/XML 只改写注释内定义），行列号与原文本一致。 */
@JsExport
fun computeTocTextEditsForFile(
    text: String,
    file: String,
    changes: Array<TocPathChange>,
): Array<TocTextEdit> = computeTocTextEditsInternal(text, changes, file)

private fun collectDefinitionTocEdits(searchable: String, map: Map<String, String>, out: MutableList<TocTextEdit>) {
    val lines = searchable.split("\n")
    for ((index, rawLine) in lines.withIndex()) {
        val line = trimTrailingCr(rawLine)
        if (!line.contains("(toc:")) {
            continue
        }
        for (m in findDefinitionTocMatches(line)) {
            val newPath = map[m.path] ?: continue
            if (m.rawPath == newPath) {
                continue
            }
            out.add(TocTextEdit(index + 1, m.pathStart, m.pathEnd, newPath))
        }
    }
}

private fun collectLinkTocEdits(searchable: String, map: Map<String, String>, out: MutableList<TocTextEdit>) {
    val lines = searchable.split("\n")
    for ((index, rawLine) in lines.withIndex()) {
        val line = trimTrailingCr(rawLine)
        if (!line.contains("toc:")) {
            continue
        }
        for (m in findLinkTocMatches(line)) {
            val newPath = map[m.path] ?: continue
            if (m.rawPath == newPath) {
                continue
            }
            out.add(TocTextEdit(index + 1, m.pathStart, m.pathEnd, newPath))
        }
    }
}

private fun computeTocTextEditsInternal(
    text: String,
    changes: Array<TocPathChange>,
    file: String?,
): Array<TocTextEdit> {
    if (changes.isEmpty()) {
        return emptyArray()
    }
    val map = HashMap<String, String>()
    for (c in changes) {
        map[c.oldPath] = c.newPath
    }
    val out = ArrayList<TocTextEdit>()
    if (file != null && isMarkdownFile(file)) {
        // Markdown 里定义与跳转链接目标都要改写；用等长遮罩文本匹配，行列号直接对应原文
        val visibleMasked = maskMarkdownLinkSearchText(text)
        collectDefinitionTocEdits(visibleMasked, map, out)
        collectLinkTocEdits(visibleMasked, map, out)
        out.sortWith(compareBy<TocTextEdit> { it.line }.thenBy { it.startColumn })
        return out.toTypedArray()
    }
    collectDefinitionTocEdits(markerSearchText(text, file), map, out)
    return out.toTypedArray()
}