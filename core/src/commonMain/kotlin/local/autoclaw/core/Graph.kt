package local.autoclaw.core

import kotlin.js.JsExport

@JsExport
data class GraphCommit(
    val graph: String,
    val id: String,
    val parents: Array<String>,
    val shortId: String,
    val author: String,
    /** unix 秒（用 Double 以保证 Kotlin/JS 直接可读） */
    val time: Double,
    val subject: String,
)

/** 解析 `git log --graph --pretty=format:%x01...%x1f...` 的输出。 */
@JsExport
fun parseGraphLog(stdout: String): Array<GraphCommit> {
    val out = mutableListOf<GraphCommit>()
    for (line in stdout.split(Regex("\r?\n"))) {
        val i = line.indexOf('\u0001')
        if (i < 0) {
            continue // 提交体续行（graph 补白），忽略
        }
        val graph = line.substring(0, i)
        val f = line.substring(i + 1).split('\u001f')
        if (f.size < 6 || f[0].isEmpty()) {
            continue
        }
        val parents = if (f[1].isEmpty()) emptyArray() else f[1].split(' ').toTypedArray()
        val t = f[4].trim().toDoubleOrNull() ?: 0.0
        out.add(GraphCommit(graph, f[0], parents, f[2], f[3], t, f[5]))
    }
    return out.toTypedArray()
}

/** 平台当前毫秒时间戳（JVM / JS 各一份 actual）。 */
expect fun currentTimeMillis(): Double

@JsExport
fun relTime(sec: Double): String {
    val d = currentTimeMillis() / 1000.0 - sec
    return when {
        d < 60 -> "刚刚"
        d < 3600 -> "${(d / 60).toInt()} 分钟前"
        d < 86400 -> "${(d / 3600).toInt()} 小时前"
        d < 86400.0 * 30 -> "${(d / 86400).toInt()} 天前"
        d < 86400.0 * 365 -> "${(d / 86400 / 30).toInt()} 个月前"
        else -> "${(d / 86400 / 365).toInt()} 年前"
    }
}
