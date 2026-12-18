package local.autoclaw.core

import kotlin.js.JsExport

/** 包装脚本解析结果；两者都齐才算有效绑定。 */
@JsExport
data class WrapperMatch(val gitDir: String?, val workTree: String?)

private val GIT_DIR_RE = Regex("""--git-dir\s*=\s*(?:"([^"]*)"|'([^']*)'|(\S+))""")
private val WORK_TREE_RE = Regex("""--work-tree\s*=\s*(?:"([^"]*)"|'([^']*)'|(\S+))""")
private val COMMENT_LINE_RE = Regex("""^\s*#.*""")
private val SCRIPT_NAME_RE = Regex("""(?:[\w.-]+-)?gl\.sh""")

/**
 * 解析 *-gl.sh 包装脚本中的 --git-dir / --work-tree。
 * 注释行忽略；纯转发脚本会被自然跳过。
 */
@JsExport
fun parseWrapperScript(text: String): WrapperMatch {
    val body = text.split(Regex("\r?\n"))
        .filter { !COMMENT_LINE_RE.matches(it) }
        .joinToString("\n")
    return WrapperMatch(pick(GIT_DIR_RE, body), pick(WORK_TREE_RE, body))
}

private fun pick(re: Regex, body: String): String? {
    val m = re.find(body) ?: return null
    val v = m.groups[1]?.value ?: m.groups[2]?.value ?: m.groups[3]?.value
    return normalizePath(v)
}

/** *-gl.sh / gl.sh 文件名判定。 */
@JsExport
fun isWrapperScriptName(name: String?): Boolean = name != null && SCRIPT_NAME_RE.matches(name)
