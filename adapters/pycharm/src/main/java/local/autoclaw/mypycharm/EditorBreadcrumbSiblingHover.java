package local.autoclaw.mypycharm;

import com.intellij.ide.IdeTooltipManager;
import com.intellij.openapi.Disposable;
import com.intellij.openapi.application.ApplicationManager;
import com.intellij.openapi.application.ModalityState;
import com.intellij.openapi.application.ReadAction;
import com.intellij.openapi.diagnostic.Logger;
import com.intellij.openapi.fileEditor.OpenFileDescriptor;
import com.intellij.openapi.project.Project;
import com.intellij.openapi.ui.popup.JBPopup;
import com.intellij.openapi.ui.popup.JBPopupFactory;
import com.intellij.openapi.ui.popup.ListPopup;
import com.intellij.openapi.ui.popup.PopupStep;
import com.intellij.openapi.ui.popup.util.BaseListPopupStep;
import com.intellij.openapi.util.Disposer;
import com.intellij.openapi.util.Key;
import com.intellij.openapi.util.TextRange;
import com.intellij.openapi.vfs.VirtualFile;
import com.intellij.psi.PsiElement;
import com.intellij.psi.SmartPointerManager;
import com.intellij.psi.SmartPsiElementPointer;
import com.intellij.ui.breadcrumbs.BreadcrumbsProvider;
import com.intellij.ui.components.breadcrumbs.Breadcrumbs;
import com.intellij.ui.components.breadcrumbs.Crumb;
import com.intellij.ui.awt.RelativePoint;
import com.intellij.xml.breadcrumbs.BreadcrumbsPanel;
import org.jetbrains.annotations.NotNull;
import org.jetbrains.annotations.Nullable;

import javax.swing.Icon;
import javax.swing.SwingUtilities;
import javax.swing.Timer;
import java.awt.AWTEvent;
import java.awt.Component;
import java.awt.MouseInfo;
import java.awt.Point;
import java.awt.PointerInfo;
import java.awt.Rectangle;
import java.awt.Toolkit;
import java.awt.event.AWTEventListener;
import java.awt.event.MouseEvent;
import java.lang.reflect.Field;
import java.lang.reflect.Method;
import java.util.ArrayList;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Set;

/**
 * 编辑器顶部代码面包屑：鼠标悬浮在某个面包屑上时，弹出同级的函数/类等符号列表（和底部路径面包屑一致），
 * 点击同级项跳转。点击面包屑本身仍保持平台原有的导航行为，不做改动。
 */
public final class EditorBreadcrumbSiblingHover implements Disposable {
    private static final Logger LOG = Logger.getInstance(EditorBreadcrumbSiblingHover.class);
    private static final Key<EditorBreadcrumbSiblingHover> KEY =
            Key.create("local.autoclaw.mypycharm.EditorBreadcrumbSiblingHover");
    private static final int HOVER_DELAY_MS = 180;
    private static final int CLOSE_GRACE_MS = 260;

    private final Project project;
    private final AWTEventListener mouseListener;
    private final Timer hoverTimer;
    private final Timer watchTimer;

    private JBPopup activePopup;
    private Component popupBar;
    private Crumb activeCrumb;
    private Crumb pendingCrumb;
    private Breadcrumbs pendingBar;
    private boolean closingPopup;
    private long outsideSinceMs;
    private long lastChosenMs;
    private boolean disposed;

    public static void install(@NotNull Project project) {
        if (project.isDisposed() || project.getUserData(KEY) != null) {
            return;
        }
        EditorBreadcrumbSiblingHover instance = new EditorBreadcrumbSiblingHover(project);
        project.putUserData(KEY, instance);
        Disposer.register(project, instance);
    }

    private EditorBreadcrumbSiblingHover(@NotNull Project project) {
        this.project = project;
        this.hoverTimer = new Timer(HOVER_DELAY_MS, e -> onHoverTimer());
        this.hoverTimer.setRepeats(false);
        this.watchTimer = new Timer(80, e -> checkPointerStillInside());
        this.mouseListener = event -> onAwtEvent(event);
        Toolkit.getDefaultToolkit().addAWTEventListener(
                mouseListener,
                AWTEvent.MOUSE_EVENT_MASK | AWTEvent.MOUSE_MOTION_EVENT_MASK);
    }

    private void onAwtEvent(AWTEvent event) {
        if (disposed || project.isDisposed() || !(event instanceof MouseEvent me)) {
            return;
        }
        int id = me.getID();
        if (id != MouseEvent.MOUSE_MOVED && id != MouseEvent.MOUSE_ENTERED && id != MouseEvent.MOUSE_EXITED
                && id != MouseEvent.MOUSE_PRESSED) {
            return;
        }
        Object source = me.getSource();
        if (!(source instanceof Breadcrumbs breadcrumbs) || !belongsToThisProject(breadcrumbs)) {
            return;
        }
        if (id == MouseEvent.MOUSE_PRESSED) {
            cancelPending();
            if (activePopup != null) {
                closePopup();
            }
            return;
        }
        if (id == MouseEvent.MOUSE_EXITED) {
            if (activePopup == null && pendingBar == breadcrumbs) {
                cancelPending();
            }
            return;
        }
        Crumb crumb = breadcrumbs.getCrumbAt(me.getX(), me.getY());
        if (activePopup != null && activePopup.isDisposed()) {
            resetPopupState();
        }
        if (crumb == null) {
            cancelPending();
            if (activePopup != null && popupBar == breadcrumbs) {
                closePopup();
            }
            return;
        }
        if (crumb == activeCrumb && activePopup != null && popupBar == breadcrumbs) {
            cancelPending();
            return;
        }
        if (crumb == pendingCrumb && pendingBar == breadcrumbs) {
            return;
        }
        if (System.currentTimeMillis() - lastChosenMs < 450) {
            return;
        }
        cancelPending();
        if (activePopup != null) {
            closePopup();
        }
        pendingCrumb = crumb;
        pendingBar = breadcrumbs;
        hoverTimer.restart();
    }

    private void onHoverTimer() {
        Crumb crumb = pendingCrumb;
        Breadcrumbs bar = pendingBar;
        pendingCrumb = null;
        pendingBar = null;
        if (disposed || project.isDisposed() || crumb == null || bar == null || !bar.isShowing()) {
            return;
        }
        boolean stillPresent = false;
        for (Crumb c : bar.getCrumbs()) {
            if (c == crumb) {
                stillPresent = true;
                break;
            }
        }
        if (!stillPresent) {
            return;
        }
        showSiblings(bar, crumb);
    }

    private void showSiblings(@NotNull Breadcrumbs bar, @NotNull Crumb crumb) {
        SiblingData data = ReadAction.compute(() -> computeSiblings(crumb));
        if (data == null || data.items.size() <= 1) {
            return;
        }
        IdeTooltipManager.getInstance().hideCurrentNow(true);
        SiblingItem current = null;
        for (SiblingItem item : data.items) {
            if (item.current) {
                current = item;
                break;
            }
        }
        int defaultIndex = current == null ? 0 : data.items.indexOf(current);
        BaseListPopupStep<SiblingItem> step = new BaseListPopupStep<>(null, data.items) {
            @Override
            public String getTextFor(SiblingItem value) {
                return value.text;
            }

            @Override
            public Icon getIconFor(SiblingItem value) {
                return value.icon;
            }

            @Override
            public PopupStep<?> onChosen(SiblingItem selectedValue, boolean finalChoice) {
                if (selectedValue != null) {
                    lastChosenMs = System.currentTimeMillis();
                    ApplicationManager.getApplication().invokeLater(
                            () -> navigateTo(selectedValue),
                            ModalityState.current());
                }
                return FINAL_CHOICE;
            }
        };
        step.setDefaultOptionIndex(defaultIndex);
        ListPopup popup = JBPopupFactory.getInstance().createListPopup(step);
        popup.setRequestFocus(false);
        Rectangle bounds = crumbBounds(bar, crumb);
        Point anchor = new Point(bounds.x, bounds.y + bounds.height + 2);
        activePopup = popup;
        popupBar = bar;
        activeCrumb = crumb;
        outsideSinceMs = 0;
        watchTimer.restart();
        LOG.info("[my-pycharm] [面包屑] 悬浮同级 " + data.fileName + " " + data.currentText
                + " -> " + describe(data.items));
        popup.show(new RelativePoint(bar, anchor));
    }

    private void navigateTo(@Nullable SiblingItem item) {
        if (item == null || disposed || project.isDisposed()) {
            return;
        }
        PsiElement element = ReadAction.compute(item.pointer::getElement);
        if (element == null || !element.isValid()) {
            return;
        }
        VirtualFile file = element.getContainingFile() == null ? null : element.getContainingFile().getVirtualFile();
        if (file == null || !file.isValid()) {
            return;
        }
        int max = (int) Math.min(Integer.MAX_VALUE, file.getLength());
        int offset = Math.max(0, Math.min(element.getTextOffset(), max));
        new OpenFileDescriptor(project, file, offset).navigate(true);
    }

    private @Nullable SiblingData computeSiblings(@NotNull Crumb crumb) {
        PsiElement element = crumbElement(crumb);
        if (element == null || !element.isValid()) {
            return null;
        }
        BreadcrumbsProvider provider = crumbProvider(crumb, element);
        if (provider == null) {
            return null;
        }
        PsiElement parent = provider.getParent(element);
        if (parent == null) {
            parent = element.getParent();
        }
        if (parent == null) {
            return null;
        }
        List<PsiElement> candidates = provider.getChildren(parent);
        if (candidates == null || candidates.isEmpty()) {
            candidates = new ArrayList<>();
            for (PsiElement child : parent.getChildren()) {
                if (child.getTextLength() <= 0) {
                    continue;
                }
                try {
                    if (provider.acceptElement(child)) {
                        candidates.add(child);
                    }
                } catch (RuntimeException ignored) {
                }
            }
        }
        List<SiblingItem> items = new ArrayList<>();
        Set<String> seen = new LinkedHashSet<>();
        TextRange currentRange = element.getTextRange();
        SmartPointerManager pointerManager = SmartPointerManager.getInstance(project);
        for (PsiElement child : candidates) {
            if (child == null || !child.isValid() || child.getTextLength() <= 0) {
                continue;
            }
            String text;
            try {
                text = provider.getElementInfo(child);
            } catch (RuntimeException e) {
                continue;
            }
            if (text == null || text.isEmpty()) {
                continue;
            }
            TextRange range = child.getTextRange();
            if (range == null) {
                continue;
            }
            String key = range.getStartOffset() + ":" + range.getEndOffset() + ":" + text;
            if (!seen.add(key)) {
                continue;
            }
            boolean current = range.equals(currentRange) && child.getContainingFile() == element.getContainingFile();
            Icon icon = null;
            try {
                icon = provider.getElementIcon(child);
            } catch (RuntimeException ignored) {
            }
            SmartPsiElementPointer<PsiElement> pointer = pointerManager.createSmartPsiElementPointer(child);
            items.add(new SiblingItem(pointer, text, icon, current));
        }
        if (items.isEmpty()) {
            return null;
        }
        String currentText = provider.getElementInfo(element);
        String fileName = element.getContainingFile() == null || element.getContainingFile().getVirtualFile() == null
                ? "" : element.getContainingFile().getVirtualFile().getName();
        return new SiblingData(items, currentText == null ? "" : currentText, fileName);
    }

    private void checkPointerStillInside() {
        if (activePopup == null || activePopup.isDisposed()) {
            resetPopupState();
            return;
        }
        Point mouse = screenPointer();
        if (mouse == null) {
            return;
        }
        boolean insidePopup = containsScreenPoint(activePopup.getContent(), mouse);
        boolean insideBar = activePopup != null && popupBar != null && containsScreenPoint(popupBar, mouse);
        if (!insidePopup && !insideBar) {
            long now = System.currentTimeMillis();
            if (outsideSinceMs == 0) {
                outsideSinceMs = now;
            } else if (now - outsideSinceMs >= CLOSE_GRACE_MS) {
                closePopup();
            }
        } else {
            outsideSinceMs = 0;
        }
        // 悬浮同级列表打开时，压住面包屑自带的单行 tooltip，避免两个浮层叠在一起。
        IdeTooltipManager tooltips = IdeTooltipManager.getInstance();
        if (tooltips.hasCurrent()) {
            tooltips.hideCurrentNow(true);
        }
    }

    private void closePopup() {
        if (closingPopup) {
            return;
        }
        closingPopup = true;
        try {
            JBPopup popup = activePopup;
            resetPopupState();
            if (popup != null && !popup.isDisposed()) {
                popup.cancel();
            }
        } finally {
            closingPopup = false;
        }
    }

    private void resetPopupState() {
        activePopup = null;
        popupBar = null;
        activeCrumb = null;
        outsideSinceMs = 0;
        watchTimer.stop();
    }

    private void cancelPending() {
        hoverTimer.stop();
        pendingCrumb = null;
        pendingBar = null;
    }

    @Override
    public void dispose() {
        disposed = true;
        cancelPending();
        closePopup();
        Toolkit.getDefaultToolkit().removeAWTEventListener(mouseListener);
    }

    private boolean belongsToThisProject(@NotNull Component component) {
        BreadcrumbsPanel panel = (BreadcrumbsPanel) SwingUtilities.getAncestorOfClass(BreadcrumbsPanel.class, component);
        if (panel == null) {
            return false;
        }
        try {
            Field field = BreadcrumbsPanel.class.getDeclaredField("myProject");
            field.setAccessible(true);
            return field.get(panel) == project;
        } catch (ReflectiveOperationException e) {
            return false;
        }
    }

    private static @Nullable Point screenPointer() {
        PointerInfo info = MouseInfo.getPointerInfo();
        return info == null ? null : info.getLocation();
    }

    private static boolean containsScreenPoint(@Nullable Component component, @NotNull Point screenPoint) {
        if (component == null || !component.isShowing()) {
            return false;
        }
        Point local = new Point(screenPoint);
        SwingUtilities.convertPointFromScreen(local, component);
        return component.contains(local);
    }

    private static @NotNull Rectangle crumbBounds(@NotNull Breadcrumbs bar, @NotNull Crumb crumb) {
        try {
            Method method = Breadcrumbs.class.getDeclaredMethod("getCrumbBounds", Crumb.class);
            method.setAccessible(true);
            Object result = method.invoke(bar, crumb);
            if (result instanceof Rectangle) {
                return (Rectangle) result;
            }
        } catch (ReflectiveOperationException | RuntimeException ignored) {
        }
        Point p = bar.getMousePosition();
        int x = p == null ? 0 : Math.max(0, p.x - 40);
        return new Rectangle(x, 0, 80, Math.max(1, bar.getHeight()));
    }

    private static @Nullable PsiElement crumbElement(@NotNull Crumb crumb) {
        try {
            Class<?> psiCrumb = Class.forName("com.intellij.xml.breadcrumbs.PsiCrumb");
            Method method = psiCrumb.getDeclaredMethod("getElement", Crumb.class);
            method.setAccessible(true);
            Object element = method.invoke(null, crumb);
            return element instanceof PsiElement ? (PsiElement) element : null;
        } catch (ReflectiveOperationException | RuntimeException ignored) {
            return null;
        }
    }

    private static @Nullable BreadcrumbsProvider crumbProvider(@NotNull Crumb crumb, @NotNull PsiElement element) {
        try {
            Field field = crumb.getClass().getDeclaredField("provider");
            field.setAccessible(true);
            Object provider = field.get(crumb);
            if (provider instanceof BreadcrumbsProvider) {
                return (BreadcrumbsProvider) provider;
            }
        } catch (ReflectiveOperationException | RuntimeException ignored) {
        }
        for (BreadcrumbsProvider provider : BreadcrumbsProvider.EP_NAME.getExtensionList()) {
            try {
                if (provider.acceptElement(element)) {
                    return provider;
                }
            } catch (RuntimeException ignored) {
            }
        }
        return null;
    }

    private static @NotNull String describe(@NotNull List<SiblingItem> items) {
        StringBuilder sb = new StringBuilder();
        for (SiblingItem item : items) {
            if (sb.length() > 0) {
                sb.append(" | ");
            }
            sb.append(item.text);
        }
        return sb.toString();
    }

    private static final class SiblingItem {
        final SmartPsiElementPointer<PsiElement> pointer;
        final String text;
        final Icon icon;
        final boolean current;

        SiblingItem(SmartPsiElementPointer<PsiElement> pointer, String text, Icon icon, boolean current) {
            this.pointer = pointer;
            this.text = text;
            this.icon = icon;
            this.current = current;
        }

        @Override
        public String toString() {
            return text;
        }
    }

    private static final class SiblingData {
        final List<SiblingItem> items;
        final String currentText;
        final String fileName;

        SiblingData(List<SiblingItem> items, String currentText, String fileName) {
            this.items = items;
            this.currentText = currentText;
            this.fileName = fileName;
        }
    }
}