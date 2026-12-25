package local.autoclaw.mypycharm.toc;

import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * TOC 补全的纯文本上下文判定（不依赖 IntelliJ 平台，便于冒烟测试）：
 * - `[toc:2.3`：跳转完整候选；
 * - `[任意文字](toc:2.3`：跳转目标候选（`](` 与 `toc:` 之间不允许空格）；
 * - `(toc:2.3`：定义候选。
 */
final class TocCompletionDetector {
    enum Mode {
        JUMP_FULL,
        LINK_TARGET,
        DEF_FULL,
    }

    /** replaceStart 为文档绝对偏移，补全插入时从该处替换到光标（含已输入的 `[toc:` / `(toc:` / 目标前缀）。 */
    record Ctx(Mode mode, String partial, int replaceStart) {
    }

    private static final Pattern LINK_TARGET_PATTERN =
            Pattern.compile("(?<!!)\\[[^\\[\\]\\r\\n]+\\]\\(toc:([-0-9.]*)$");
    private static final Pattern JUMP_FULL_PATTERN =
            Pattern.compile("(?<!!)\\[toc:([-0-9.]*)$");
    private static final Pattern DEF_FULL_PATTERN =
            Pattern.compile("(?<!\\])\\(toc:([-0-9.]*)$");

    static Ctx detectInText(String text, int offset) {
        if (text == null || offset < 0 || offset > text.length()) {
            return null;
        }
        int lineStart = offset == 0 ? 0 : text.lastIndexOf('\n', offset - 1) + 1;
        String before = text.substring(lineStart, offset);

        Matcher link = LINK_TARGET_PATTERN.matcher(before);
        if (link.find()) {
            return new Ctx(Mode.LINK_TARGET, link.group(1), lineStart + link.start(1));
        }
        Matcher jump = JUMP_FULL_PATTERN.matcher(before);
        if (jump.find()) {
            return new Ctx(Mode.JUMP_FULL, jump.group(1), lineStart + jump.start());
        }
        Matcher def = DEF_FULL_PATTERN.matcher(before);
        if (def.find()) {
            return new Ctx(Mode.DEF_FULL, def.group(1), lineStart + def.start());
        }
        return null;
    }

    /** 只有刚输入的正是 `(toc:` / `[toc:` / `[文字](toc:` 里的那个冒号时才返回 true。 */
    static boolean isColonTrigger(String text, int offset) {
        if (text == null || offset <= 0 || offset > text.length() || text.charAt(offset - 1) != ':') {
            return false;
        }
        Ctx ctx = detectInText(text, offset);
        return ctx != null && ctx.partial().isEmpty();
    }

    static String trailingPathPrefix(String prefix) {
        if (prefix == null) {
            return "";
        }
        int i = prefix.length();
        while (i > 0) {
            char c = prefix.charAt(i - 1);
            if ((c >= '0' && c <= '9') || c == '.' || c == '-') {
                i--;
            } else {
                break;
            }
        }
        return prefix.substring(i);
    }

    private TocCompletionDetector() {
    }
}