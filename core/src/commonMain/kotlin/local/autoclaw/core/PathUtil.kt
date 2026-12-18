package local.autoclaw.core

import kotlin.js.JsExport

/** 统一路径分隔符为 '/'，去掉尾部斜杠（根路径除外）。 */
@JsExport
fun normalizePath(p: String?): String? {
    if (p == null) {
        return null
    }
    var s = p.trim().replace('\\', '/')
    while (s.length > 1 && s.endsWith("/")) {
        s = s.dropLast(1)
    }
    return if (s.isEmpty()) null else s
}

/** 小写化（用于大小写不敏感比较；JVM 上等价于 Locale.ROOT）。 */
@JsExport
fun lower(s: String?): String = s?.lowercase() ?: ""
