package local.autoclaw.mypycharm.toc;

/** TOC 补全冒号触发条件冒烟测试：只在 `(toc:` / `[toc:` / `[文字](toc:` 的冒号自动触发。 */
public final class TocCompletionSelfTest {
    public static void run() {
        trigger("(toc:", TocCompletionDetector.Mode.DEF_FULL);
        trigger("    (toc:", TocCompletionDetector.Mode.DEF_FULL);
        trigger("# 说明 (toc:", TocCompletionDetector.Mode.DEF_FULL);
        trigger("[toc:", TocCompletionDetector.Mode.JUMP_FULL);
        trigger("[后置 校验 v2](toc:", TocCompletionDetector.Mode.LINK_TARGET);
        trigger("见 [后置 校验 v2](toc:", TocCompletionDetector.Mode.LINK_TARGET);

        partial("(toc:2.3", TocCompletionDetector.Mode.DEF_FULL, "2.3");
        partial("(toc:-1", TocCompletionDetector.Mode.DEF_FULL, "-1");
        partial("[toc:0", TocCompletionDetector.Mode.JUMP_FULL, "0");
        partial("[后置 校验 v2](toc:2.", TocCompletionDetector.Mode.LINK_TARGET, "2.");

        noTrigger("时间:");
        noTrigger("foo:");
        noTrigger("toc:");
        noTrigger("(toc：");
        noTrigger("(TOC:");
        noTrigger("[TOC:");
        noTrigger("[文字]( toc:");
        noTrigger("[文字](  toc:");
        noTrigger("[](toc:");
        noTrigger("![图片](toc:");
        noTrigger("![toc:");
        noTrigger("(toc");
        noTrigger("[toc");
        noTrigger("[文字](toc");
        noTrigger("(toc:2.3:");

        System.out.println("OK TOC 补全仅 (toc: / [toc: / [文字](toc: 的冒号触发（严格无空格/排除图片语法）正确");
    }

    private static void trigger(String text, TocCompletionDetector.Mode mode) {
        int offset = text.length();
        TocCompletionDetector.Ctx ctx = TocCompletionDetector.detectInText(text, offset);
        check(ctx != null, "应识别 TOC 上下文: " + text);
        eq(ctx.mode(), mode, "触发模式: " + text);
        eq(ctx.partial(), "", "冒号后部分: " + text);
        check(TocCompletionDetector.isColonTrigger(text, offset), "冒号应触发: " + text);
    }

    private static void partial(String text, TocCompletionDetector.Mode mode, String expectPartial) {
        int offset = text.length();
        TocCompletionDetector.Ctx ctx = TocCompletionDetector.detectInText(text, offset);
        check(ctx != null, "序号输入中应保持上下文: " + text);
        eq(ctx.mode(), mode, "序号输入模式: " + text);
        eq(ctx.partial(), expectPartial, "序号输入部分: " + text);
        check(!TocCompletionDetector.isColonTrigger(text, offset), "序号输入不应再次触发: " + text);
    }

    private static void noTrigger(String text) {
        int offset = text.length();
        check(TocCompletionDetector.detectInText(text, offset) == null, "不应识别为 TOC 上下文: " + text);
        check(!TocCompletionDetector.isColonTrigger(text, offset), "不应触发冒号补全: " + text);
    }

    private static void check(boolean ok, String msg) {
        if (!ok) {
            throw new AssertionError(msg);
        }
    }

    private static void eq(Object actual, Object expected, String msg) {
        if (actual == null ? expected != null : !actual.equals(expected)) {
            throw new AssertionError(msg + "（实际 " + actual + "，期望 " + expected + "）");
        }
    }

    private TocCompletionSelfTest() {
    }
}