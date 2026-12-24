package local.autoclaw.core

import kotlin.js.JsExport

/** 单条 toc 标记：`toc[1.2][节点名]`。 */
@JsExport
data class TocMarker(
    /** 规范化后的位置路径，如 `1.2`（数字段从 1 开始） */
    val path: String,
    val title: String,
    /** 标记所在文件（相对路径，由调用方传入） */
    val file: String,
    /** 1-based 行号 */
    val line: Int,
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
    val children: Array<TocNode>,
)

/** 行内 toc 标记：`toc[1.2][节点名]`（节点名不含方括号与换行）。 */
private val TOC_MARKER = Regex("""toc\[(\d+(?:\.\d+)*)\]\[([^\[\]\r\n]+)\]""")

/** 解析位置路径为数字段；任一段非正整数（含 0）或格式不对返回 null。 */
internal fun parseTocPath(path: String): IntArray? {
    if (path.isEmpty()) {
        return null
    }
    val parts = path.split('.')
    val segs = IntArray(parts.size)
    for (i in parts.indices) {
        val v = parts[i].toIntOrNull() ?: return null
        if (v <= 0) {
            return null
        }
        segs[i] = v
    }
    return segs
}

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

/**
 * 扫描整段文本里的全部 toc 标记（按行扫描，行号 1-based）。
 * 只做文本模式匹配，不校验语言注释符；同一行多条标记都会返回。
 */
@JsExport
fun scanToc(text: String, file: String): Array<TocMarker> {
    val out = mutableListOf<TocMarker>()
    val lines = text.split("\n")
    for ((index, raw) in lines.withIndex()) {
        if (!raw.contains("toc[")) {
            continue
        }
        val line = if (raw.endsWith("\r")) raw.substring(0, raw.length - 1) else raw
        for (m in TOC_MARKER.findAll(line)) {
            val segs = parseTocPath(m.groupValues[1]) ?: continue
            val title = m.groupValues[2].trim()
            if (title.isEmpty()) {
                continue
            }
            out.add(TocMarker(segs.joinToString("."), title, file, index + 1))
        }
    }
    return out.toTypedArray()
}

private class TocNodeBuilder(
    val path: String,
    val segments: IntArray,
    val title: String,
    val file: String?,
    val line: Int,
    val placeholder: Boolean,
    val duplicates: Int,
) {
    val children = mutableListOf<TocNodeBuilder>()

    fun freeze(): TocNode {
        children.sortWith(Comparator { a, b -> compareTocSegments(a.segments, b.segments) })
        return TocNode(path, title, file, line, placeholder, duplicates,
            children.map { it.freeze() }.toTypedArray())
    }
}

private fun parentPathOf(segments: IntArray): String =
    (0 until segments.size - 1).joinToString(".") { segments[it].toString() }

/**
 * 把标记列表组装成大纲树：
 * - 同层按数字大小排序（1.9 在 1.10 前）；
 * - 缺父节点时自动补「未命名 #1.2」占位父节点（placeholder=true，不可跳转）；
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
        builders[path] = TocNodeBuilder(
            path, g.first, first.title, first.file, first.line,
            placeholder = false, duplicates = sorted.size - 1,
        )
    }

    fun ensurePlaceholder(path: String, segs: IntArray): TocNodeBuilder {
        builders[path]?.let { return it }
        val b = TocNodeBuilder(path, segs, "未命名 #$path", null, 0, placeholder = true, duplicates = 0)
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