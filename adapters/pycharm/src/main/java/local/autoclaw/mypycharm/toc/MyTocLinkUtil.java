package local.autoclaw.mypycharm.toc;

import local.autoclaw.core.TocKt;
import org.jetbrains.annotations.Nullable;

import java.util.ArrayList;
import java.util.List;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/** TOC 跳转链接 `[节点名](toc:2.3)` 的文本解析。 */
final class MyTocLinkUtil {
    private static final Pattern DEST_PATTERN =
            Pattern.compile("^\\s*<?\\s*toc:(-?\\d+(?:\\.-?\\d+)*)\\s*>?\\s*$");
    private static final Pattern LINK_PATTERN = Pattern.compile(
            "\\[[^\\[\\]\\r\\n]+\\]\\(\\s*toc:(-?\\d+(?:\\.-?\\d+)*)\\s*\\)");

    record Destination(String path, int start, int end) {
    }

    /** 文本中一处完整的 `[节点名](toc:2.3)` 链接（start/end 相对传入文本）。 */
    record LinkRange(int start, int end, String path) {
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

    /** 找出文本中所有 TOC 跳转链接，跳过图片链接 `![...](toc:...)`。 */
    static List<LinkRange> findLinks(@Nullable String text) {
        if (text == null || !text.contains("(toc:") && !text.contains("( toc:")) {
            return List.of();
        }
        List<LinkRange> out = new ArrayList<>();
        Matcher m = LINK_PATTERN.matcher(text);
        while (m.find()) {
            if (m.start() > 0 && text.charAt(m.start() - 1) == '!') {
                continue;
            }
            String normalized = TocKt.normalizeTocPath(m.group(1));
            if (normalized != null) {
                out.add(new LinkRange(m.start(), m.end(), normalized));
            }
        }
        return out;
    }

    private MyTocLinkUtil() {
    }
}