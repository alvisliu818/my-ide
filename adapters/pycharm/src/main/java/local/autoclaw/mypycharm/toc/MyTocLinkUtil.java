package local.autoclaw.mypycharm.toc;

import local.autoclaw.core.TocKt;
import org.jetbrains.annotations.Nullable;

import java.util.regex.Matcher;
import java.util.regex.Pattern;

/** Markdown 可见链接 `[节点名](toc:2.3)` 的目标文本解析。 */
final class MyTocLinkUtil {
    private static final Pattern DEST_PATTERN =
            Pattern.compile("^\\s*<?\\s*toc:(\\d+(?:\\.\\d+)*)\\s*>?\\s*$");

    record Destination(String path, int start, int end) {
    }

    @Nullable
    static Destination parseDestination(@Nullable String text) {
        if (text == null) {
            return null;
        }
        Matcher m = DEST_PATTERN.matcher(text);
        if (!m.matches()) {
            return null;
        }
        String normalized = TocKt.normalizeTocPath(m.group(1));
        if (normalized == null) {
            return null;
        }
        return new Destination(normalized, m.start(1), m.end(1));
    }

    private MyTocLinkUtil() {
    }
}