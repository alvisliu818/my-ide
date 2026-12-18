package local.autoclaw.core

import kotlin.js.JsExport

/** 弹框默认输入：去掉原扩展名，保留 base 并补一个点号（光标随后落在点号后）。 */
@JsExport
fun defaultSameNameInput(fileName: String?): String {
    if (fileName == null) {
        return ""
    }
    val dot = fileName.lastIndexOf('.')
    val base = if (dot > 0) fileName.substring(0, dot) else fileName
    return "$base."
}

/**
 * 目标文件名：未被占用则原样返回；已占用则取 <base>_<最小未占用序号><ext>；
 * 序号用尽返回 null。taken 为小写文件名数组（Windows 文件名大小写不敏感），
 * 返回值保留用户输入的大小写。
 */
@JsExport
fun pickSameNameTarget(rawName: String?, taken: Array<String>, maxSeq: Int): String? {
    val name = (rawName ?: "").trim()
    if (name.isEmpty()) {
        return null
    }
    val used = HashSet<String>(taken.size)
    for (t in taken) {
        used.add(t.lowercase())
    }
    if (!used.contains(name.lowercase())) {
        return name
    }
    val dot = name.lastIndexOf('.')
    val base = if (dot > 0) name.substring(0, dot) else name
    val ext = if (dot > 0) name.substring(dot) else ""
    var n = 0
    while (n < maxSeq) {
        val cand = "${base}_$n$ext"
        if (!used.contains(cand.lowercase())) {
            return cand
        }
        n++
    }
    return null
}

/** 数据文件基准名：<base>_data<ext>（保留原扩展名）；无扩展名时 <base>_data。 */
@JsExport
fun defaultDataFileName(fileName: String?): String {
    if (fileName == null) {
        return ""
    }
    val dot = fileName.lastIndexOf('.')
    val base = if (dot > 0) fileName.substring(0, dot) else fileName
    val ext = if (dot > 0) fileName.substring(dot) else ""
    if (base.isBlank()) {
        return ""
    }
    return "${base}_data$ext"
}

/** 数据文件目标名：基准名未占用原样返回，已占用取最小未占用序号。 */
@JsExport
fun pickDataFileTarget(fileName: String?, taken: Array<String>, maxSeq: Int): String? {
    val name = defaultDataFileName(fileName)
    return if (name.isEmpty()) null else pickSameNameTarget(name, taken, maxSeq)
}

/** 后缀合法性：非空、不含空白与 Windows 文件名非法字符（允许点号，如 .data）。 */
@JsExport
fun isValidCustomSuffix(suffix: String?): Boolean {
    if (suffix == null) {
        return false
    }
    val s = suffix.trim()
    if (s.isEmpty()) {
        return false
    }
    for (c in s) {
        if (c == '\\' || c == '/' || c == ':' || c == '*' || c == '?' ||
            c == '"' || c == '<' || c == '>' || c == '|' || c.isWhitespace()
        ) {
            return false
        }
    }
    return true
}

/** 规则基准名：<base><suffix><ext>（test.py + _data → test_data.py）。 */
@JsExport
fun customRuleBaseName(fileName: String?, suffix: String?): String {
    if (fileName == null || !isValidCustomSuffix(suffix)) {
        return ""
    }
    val dot = fileName.lastIndexOf('.')
    val base = if (dot > 0) fileName.substring(0, dot) else fileName
    val ext = if (dot > 0) fileName.substring(dot) else ""
    if (base.isBlank()) {
        return ""
    }
    return base + (suffix as String).trim() + ext
}

/** 规则目标名：未占用返回基准名，已占用取最小未占用序号；非法后缀/用尽返回 null。 */
@JsExport
fun pickCustomRuleTarget(
    fileName: String?,
    suffix: String?,
    taken: Array<String>,
    maxSeq: Int,
): String? {
    val name = customRuleBaseName(fileName, suffix)
    return if (name.isEmpty()) null else pickSameNameTarget(name, taken, maxSeq)
}

/**
 * 渲染初始内容模板：\n 转换行，{{source}} 源文件名、{{base}} 源文件名去掉扩展名、
 * {{target}} 实际生成的文件名。
 */
@JsExport
fun renderCustomTemplate(template: String?, sourceName: String?, targetName: String?): String {
    if (template.isNullOrEmpty()) {
        return ""
    }
    val source = sourceName ?: ""
    val dot = source.lastIndexOf('.')
    val base = if (dot > 0) source.substring(0, dot) else source
    return template
        .replace("\\n", "\n")
        .replace("{{source}}", source)
        .replace("{{base}}", base)
        .replace("{{target}}", targetName ?: "")
}
