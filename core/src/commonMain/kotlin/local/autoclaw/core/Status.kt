package local.autoclaw.core

import kotlin.js.JsExport

/** git status --porcelain v1 的一条记录。 */
@JsExport
data class StatusEntry(
    /** index 状态位（X） */
    val x: String,
    /** 工作树状态位（Y） */
    val y: String,
    /** 相对工作树的 POSIX 路径（重命名/复制时为新路径） */
    val path: String,
    /** 重命名/复制时的原路径 */
    val origPath: String?,
)

@JsExport
data class ParsedStatus(
    val branch: String?,
    val upstream: String?,
    val ahead: Int?,
    val behind: Int?,
    val entries: Array<StatusEntry>,
)

@JsExport
class GroupedStatus(
    val index: Array<StatusEntry>,
    val worktree: Array<StatusEntry>,
    val conflict: Array<StatusEntry>,
)

/** porcelain v1 的冲突码（XY 组合）。 */
private val CONFLICT_CODES = setOf("DD", "AU", "UD", "UA", "DU", "AA", "UU")

@JsExport
fun isConflict(x: String, y: String): Boolean = CONFLICT_CODES.contains(x + y)

private val AHEAD_RE = Regex("""\[ahead (\d+)(?:, behind (\d+))?\]""")
private val BEHIND_RE = Regex("""\[behind (\d+)\]""")
private val NO_COMMITS = "No commits yet on "

/** 解析 `git status --porcelain -z -b` 的输出。 */
@JsExport
fun parseStatus(zText: String): ParsedStatus {
    val fields = zText.split('\u0000')
    var i = 0
    var branch: String? = null
    var upstream: String? = null
    var ahead: Int? = null
    var behind: Int? = null
    val entries = mutableListOf<StatusEntry>()

    if (fields.isNotEmpty() && fields[0].startsWith("## ")) {
        val head = fields[0].substring(3).trim()
        val ab = AHEAD_RE.find(head)
        val bh = BEHIND_RE.find(head)
        if (ab != null) {
            ahead = ab.groupValues[1].toInt()
            if (ab.groupValues[2].isNotEmpty()) {
                behind = ab.groupValues[2].toInt()
            }
        } else if (bh != null) {
            behind = bh.groupValues[1].toInt()
        }
        val dots = head.indexOf("...")
        val b0: String
        if (dots >= 0) {
            b0 = head.substring(0, dots)
            val up = head.substring(dots + 3)
            val sp = up.indexOf(' ')
            upstream = (if (sp >= 0) up.substring(0, sp) else up).ifEmpty { null }
        } else {
            b0 = head
        }
        var br = b0
        val bi = br.indexOf(" [")
        if (bi >= 0) {
            br = br.substring(0, bi)
        }
        br = br.trim()
        if (br.startsWith(NO_COMMITS)) {
            br = br.substring(NO_COMMITS.length).trim()
        }
        branch = br.ifEmpty { null }
        i = 1
    }

    while (i < fields.size) {
        val f = fields[i]
        if (f.length < 3 || f[2] != ' ') {
            i++
            continue
        }
        val x = f.substring(0, 1)
        val y = f.substring(1, 2)
        val p = f.substring(3).replace('\\', '/')
        var orig: String? = null
        if (x == "R" || x == "C") {
            i++
            orig = fields.getOrNull(i)?.replace('\\', '/')?.ifEmpty { null }
        }
        entries.add(StatusEntry(x, y, p, orig))
        i++
    }
    return ParsedStatus(branch, upstream, ahead, behind, entries.toTypedArray())
}

/** 把 status 条目拆进「暂存 / 工作树 / 冲突」三组；MM 这类条目会同时进两组。 */
@JsExport
fun splitGroups(entries: Array<StatusEntry>): GroupedStatus {
    val index = mutableListOf<StatusEntry>()
    val worktree = mutableListOf<StatusEntry>()
    val conflict = mutableListOf<StatusEntry>()
    for (e in entries) {
        if (isConflict(e.x, e.y)) {
            conflict.add(e)
        } else if (e.x == "?") {
            worktree.add(e)
        } else {
            if (e.x != " ") {
                index.add(e)
            }
            if (e.y != " ") {
                worktree.add(e)
            }
        }
    }
    return GroupedStatus(index.toTypedArray(), worktree.toTypedArray(), conflict.toTypedArray())
}
