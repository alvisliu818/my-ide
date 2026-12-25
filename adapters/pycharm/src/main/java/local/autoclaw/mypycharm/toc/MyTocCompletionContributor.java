package local.autoclaw.mypycharm.toc;

import com.intellij.codeInsight.completion.CompletionContributor;
import com.intellij.codeInsight.completion.CompletionInitializationContext;
import com.intellij.codeInsight.completion.CompletionParameters;
import com.intellij.codeInsight.completion.CompletionProvider;
import com.intellij.codeInsight.completion.CompletionResultSet;
import com.intellij.codeInsight.completion.CompletionType;
import com.intellij.codeInsight.completion.InsertHandler;
import com.intellij.codeInsight.completion.InsertionContext;
import com.intellij.codeInsight.completion.PrefixMatcher;
import com.intellij.codeInsight.completion.PrioritizedLookupElement;
import com.intellij.codeInsight.lookup.LookupElement;
import com.intellij.codeInsight.lookup.LookupElementBuilder;
import com.intellij.openapi.diagnostic.Logger;
import com.intellij.openapi.editor.Document;
import com.intellij.openapi.project.Project;
import com.intellij.openapi.util.Key;
import com.intellij.openapi.vfs.VirtualFile;
import com.intellij.patterns.PlatformPatterns;
import com.intellij.psi.PsiFile;
import com.intellij.util.ProcessingContext;
import org.jetbrains.annotations.NotNull;

import java.util.LinkedHashSet;
import java.util.List;
import java.util.Set;

/**
 * TOC 输入补全：
 * - `[toc:2.3` → 跳转候选，补成 `[节点名](toc:2.3)`；
 * - `[任意文字](toc:2.3` → 跳转目标候选，只补路径；
 * - `(toc:2.3` → 定义候选，补成 `(toc:2.3:节点名)`。
 * 候选来自项目内已有定义（当前编辑文档实时叠加），输入序号会自动过滤。
 */
public final class MyTocCompletionContributor extends CompletionContributor {
    private static final Logger LOG = Logger.getInstance(MyTocCompletionContributor.class);
    private static final Key<MyTocLinkResolver.Entry> ENTRY_KEY =
            Key.create("myPycharm.tocCompletionEntry");

    public MyTocCompletionContributor() {
        extend(CompletionType.BASIC, PlatformPatterns.psiElement(), new Provider());
    }

    @Override
    public void beforeCompletion(@NotNull CompletionInitializationContext init) {
        try {
            Document doc = init.getEditor().getDocument();
            int offset = init.getStartOffset();
            MyTocCompletionSupport.Ctx ctx = MyTocCompletionSupport.detect(doc, offset);
            if (ctx == null || !MyTocCompletionSupport.isAllowedContext(init.getFile(), offset)) {
                return;
            }
            // 让补全从 `[toc:` / `(toc:` / 目标前缀起点整体替换，而不是只替换最后一个标识符
            init.setReplacementOffset(ctx.replaceStart());
        } catch (Exception e) {
            LOG.warn("[my-pycharm] toc beforeCompletion 异常: " + e);
        }
    }

    private static final class Provider extends CompletionProvider<CompletionParameters> {
        @Override
        protected void addCompletions(@NotNull CompletionParameters parameters,
                                      @NotNull ProcessingContext context,
                                      @NotNull CompletionResultSet result) {
            try {
                PsiFile file = parameters.getOriginalFile();
                Document doc = parameters.getEditor().getDocument();
                int offset = parameters.getOffset();
                MyTocCompletionSupport.Ctx ctx = MyTocCompletionSupport.detect(doc, offset);
                if (ctx == null || !MyTocCompletionSupport.isAllowedContext(file, offset)) {
                    return;
                }
                Project project = file.getProject();
                VirtualFile vf = file.getVirtualFile() != null ? file.getVirtualFile()
                        : (file.getOriginalFile() != null ? file.getOriginalFile().getVirtualFile() : null);
                CompletionResultSet rs = result.withPrefixMatcher(new TocPrefixMatcher(""));
                Set<String> seen = new LinkedHashSet<>();
                List<MyTocLinkResolver.Entry> entries =
                        MyTocLinkResolver.completionEntries(project, vf);
                for (MyTocLinkResolver.Entry entry : entries) {
                    if (!ctx.partial().isEmpty() && !entry.path().startsWith(ctx.partial())) {
                        continue;
                    }
                    String insertText = switch (ctx.mode()) {
                        case JUMP_FULL -> "[" + entry.title() + "](toc:" + entry.path() + ")";
                        case DEF_FULL -> "(toc:" + entry.path() + ":" + entry.title() + ")";
                        case LINK_TARGET -> entry.path();
                    };
                    String typeText = switch (ctx.mode()) {
                        case JUMP_FULL -> "跳转 · " + entry.rel() + ":" + entry.line();
                        case DEF_FULL -> "定义 · " + entry.rel() + ":" + entry.line();
                        case LINK_TARGET -> entry.title() + " · " + entry.rel() + ":" + entry.line();
                    };
                    if (!seen.add(insertText + "\u0000" + typeText)) {
                        continue;
                    }
                    LookupElementBuilder builder = LookupElementBuilder.create(insertText)
                            .withTypeText(typeText, true)
                            .withInsertHandler(cleanupAfterInsert(ctx));
                    if (ctx.mode() == MyTocCompletionSupport.Mode.LINK_TARGET) {
                        builder = builder.withTailText(" " + entry.title(), true);
                    }
                    LookupElement el = PrioritizedLookupElement.withPriority(builder, 1000.0);
                    el.putUserData(ENTRY_KEY, entry);
                    rs.addElement(el);
                }
                result.stopHere();
            } catch (Exception e) {
                LOG.warn("[my-pycharm] toc 补全异常: " + e);
            }
        }
    }

    private static InsertHandler<LookupElement> cleanupAfterInsert(MyTocCompletionSupport.Ctx ctx) {
        return (InsertionContext ic, LookupElement le) -> {
            try {
                Document doc = ic.getDocument();
                int tail = ic.getTailOffset();
                // 光标在序号中间触发补全时，删掉残留的后半截序号（如 `(toc:2|.3)` 的 `.3`）
                int end = tail;
                while (end < doc.getTextLength()) {
                    char c = doc.getCharsSequence().charAt(end);
                    if ((c >= '0' && c <= '9') || c == '.' || c == '-') {
                        end++;
                    } else {
                        break;
                    }
                }
                if (end > tail) {
                    doc.deleteString(tail, end);
                }
                // 已输入了闭合符号时吞掉一个，避免出现 `))` / `]]`
                int at = Math.min(tail, doc.getTextLength());
                if (at < doc.getTextLength()) {
                    char next = doc.getCharsSequence().charAt(at);
                    if (ctx.mode() == MyTocCompletionSupport.Mode.DEF_FULL && next == ')') {
                        doc.deleteString(at, at + 1);
                    } else if (ctx.mode() == MyTocCompletionSupport.Mode.JUMP_FULL
                            && (next == ']' || next == ')')) {
                        doc.deleteString(at, at + 1);
                    }
                }
                ic.commitDocument();
            } catch (Exception e) {
                LOG.warn("[my-pycharm] toc 插入清理异常: " + e);
            }
        };
    }

    /** 只按路径前缀过滤（忽略 `[toc:` / `(toc:` 等前缀）；未输入序号时显示全部。 */
    private static final class TocPrefixMatcher extends PrefixMatcher {
        TocPrefixMatcher(String prefix) {
            super(prefix == null ? "" : prefix);
        }

        private String partial() {
            return MyTocCompletionSupport.trailingPathPrefix(getPrefix());
        }

        @Override
        public boolean prefixMatches(@NotNull String name) {
            String p = partial();
            return p.isEmpty() || name.contains("toc:" + p) || name.startsWith(p);
        }

        @Override
        public boolean prefixMatches(@NotNull LookupElement element) {
            MyTocLinkResolver.Entry entry = element.getUserData(ENTRY_KEY);
            String p = partial();
            if (p.isEmpty()) {
                return true;
            }
            if (entry != null) {
                return entry.path().startsWith(p);
            }
            return prefixMatches(element.getLookupString());
        }

        @Override
        public @NotNull PrefixMatcher cloneWithPrefix(@NotNull String prefix) {
            return new TocPrefixMatcher(prefix);
        }
    }
}