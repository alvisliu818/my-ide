package local.autoclaw.mypycharm.completion;

/**
 * `[[` 补全的平台 auto-popup 触发字符规则（纯逻辑，便于冒烟测试）：
 * 只保留 `[`、`.`、`/`、`\`；不包含 `:`，避免普通文本里输入冒号也弹出补全，
 * `[[路径:` 的冒号由 {@link MyTypedHandler} 在上下文内触发。
 */
public final class CompletionAutoPopupRules {
    public static boolean isAutoPopupTriggerChar(char typeChar) {
        return typeChar == '[' || typeChar == '.' || typeChar == '/' || typeChar == '\\';
    }

    private CompletionAutoPopupRules() {
    }
}