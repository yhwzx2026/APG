package plotgenerator.test;

import java.awt.Component;
import java.awt.Container;
import java.awt.EventQueue;
import java.awt.GraphicsEnvironment;
import java.awt.Rectangle;
import java.awt.Window;
import java.awt.image.BufferedImage;
import java.io.File;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;

import javax.swing.JButton;
import javax.swing.JDialog;
import javax.swing.JMenu;
import javax.swing.JMenuItem;
import javax.swing.JPopupMenu;
import javax.swing.JScrollPane;
import javax.swing.SwingUtilities;
import javax.swing.UIManager;
import javax.imageio.ImageIO;

import com.formdev.flatlaf.FlatDarkLaf;

import plotgenerator.core.PlotManager;
import plotgenerator.ui.MainFrame;

/**
 * Creates the production main window from the packaged JAR and verifies its
 * Swing peer state without relying on native window enumeration.
 */
public final class MainFrameSmokeDebug {

    private static final List<String> EXPECTED_PARADOX_MENU = List.of(
        "HOI4地块转换",
        "欧陆风云地块转换",
        "欧陆风云5地块转换",
        "英白拉多模式转换",
        "维多利亚3地块转换",
        "王国风云3地块转换");

    private MainFrameSmokeDebug() {
    }

    public static void main(String[] args) throws Exception {
        System.out.println("headless=" + GraphicsEnvironment.isHeadless());
        System.out.println("MainFrame source="
                + MainFrame.class.getProtectionDomain().getCodeSource().getLocation());

        if (GraphicsEnvironment.isHeadless()) {
            throw new AssertionError("GUI smoke test requires a graphical environment");
        }

        FlatDarkLaf.setup();
        UIManager.put("TextComponent.arc", 5);
        UIManager.put("Button.arc", 5);
        UIManager.put("Component.arc", 5);
        UIManager.put("ProgressBar.arc", 5);
        UIManager.put("CheckBox.arc", 5);
        UIManager.put("SplitPane.dividerSize", 6);
        UIManager.put("SplitPaneDivider.gripDotCount", 3);
        UIManager.put("TitlePane.showIcon", true);
        UIManager.put("TitlePane.unifiedBackground", true);
        UIManager.put("MenuItem.selectionType", "underline");
        UIManager.put("Tree.showCellFocusIndicator", true);
        UIManager.put("ScrollPane.smoothScrolling", true);
        UIManager.put("Table.showHorizontalLines", true);
        UIManager.put("Table.showVerticalLines", true);
        UIManager.put("Table.intercellSpacing", new java.awt.Dimension(1, 1));

        final MainFrame[] frameHolder = new MainFrame[1];
        try {
            EventQueue.invokeAndWait(() -> {
                MainFrame frame = new MainFrame();
                frame.setVisible(true);
                frame.toFront();
                frameHolder[0] = frame;
            });

            EventQueue.invokeAndWait(() -> {
                MainFrame frame = frameHolder[0];
                Rectangle bounds = frame.getBounds();
                long showingWindows = Arrays.stream(Window.getWindows())
                        .filter(Window::isShowing)
                        .count();

                System.out.println("title=" + frame.getTitle());
                System.out.println("bounds=" + bounds.x + "," + bounds.y + ","
                        + bounds.width + "x" + bounds.height);
                System.out.println("displayable=" + frame.isDisplayable());
                System.out.println("visible=" + frame.isVisible());
                System.out.println("showing=" + frame.isShowing());
                System.out.println("active=" + frame.isActive());
                System.out.println("showingWindows=" + showingWindows);
                System.out.println("edt=" + EventQueue.isDispatchThread());

                require(frame.isDisplayable(), "MainFrame has no native peer");
                require(frame.isVisible(), "MainFrame is not visible");
                require(frame.isShowing(), "MainFrame is not showing");
                require(bounds.width > 0 && bounds.height > 0,
                        "MainFrame has invalid dimensions: " + bounds);
                require(showingWindows > 0, "AWT reports no showing windows");
                require(EventQueue.isDispatchThread(), "verification did not run on EDT");

                requireBoundTooltipButton(frame, "查找与定位");
                requireBoundTooltipButton(frame, "运行导出");
                requireBoundTooltipButton(frame, "项目文件");
                requireBoundTooltipButton(frame, "账户");
                requireBoundTooltipButton(frame, "设置");
                requireBoundButton(frame, "更多...");
                requireBoundContainingButton(frame, "导出 AoH3");

                JButton paradoxButton = findButton(
                    frame, "P社四萌地图转换");
                require(
                    paradoxButton != null,
                    "P社四萌地图转换 button was not found");
                paradoxButton.doClick();
            });

            EventQueue.invokeAndWait(() -> {
                MainFrame frame = frameHolder[0];
                JPopupMenu popup = findVisiblePopup(frame);
                require(popup != null, "Paradox conversion popup did not open");

                List<String> menuItems = new ArrayList<>();
                for (Component component : popup.getComponents()) {
                    if (component instanceof JMenuItem) {
                        menuItems.add(((JMenuItem) component).getText());
                    }
                }
                System.out.println(
                    "paradoxMenu=" + String.join(" > ", menuItems));
                require(
                    EXPECTED_PARADOX_MENU.equals(menuItems),
                    "Unexpected Paradox menu order: " + menuItems);
                popup.setVisible(false);
            });

            // 工具菜单的「功能插件」子菜单：内置功能应按分类分组出现
            EventQueue.invokeAndWait(() -> {
                MainFrame frame = frameHolder[0];
                javax.swing.JMenuBar bar = frame.getJMenuBar();
                require(bar != null, "MainFrame has no menu bar");

                JMenu toolsMenu = null;
                for (int i = 0; i < bar.getMenuCount(); i++) {
                    JMenu candidate = bar.getMenu(i);
                    if (candidate != null && "工具(T)".equals(candidate.getText())) {
                        toolsMenu = candidate;
                    }
                }
                require(toolsMenu != null, "工具(T) menu not found");

                JMenu featureMenu = null;
                for (Component component : toolsMenu.getMenuComponents()) {
                    if (component instanceof JMenu
                            && "功能插件(G)".equals(((JMenu) component).getText())) {
                        featureMenu = (JMenu) component;
                    }
                }
                require(featureMenu != null,
                    "工具菜单下没有「功能插件」子菜单");

                List<String> featureItems = new ArrayList<>();
                for (Component component : featureMenu.getMenuComponents()) {
                    if (component instanceof JMenuItem) {
                        featureItems.add(((JMenuItem) component).getText());
                    }
                }
                System.out.println(
                    "featureMenu=" + String.join(" > ", featureItems));
                require(featureItems.contains("地块统计报告"),
                    "功能插件子菜单缺少「地块统计报告」");
                require(featureItems.contains("按 ID 批量命名空名地块"),
                    "功能插件子菜单缺少「按 ID 批量命名空名地块」");
                require(featureItems.contains("删除零面积退化地块"),
                    "功能插件子菜单缺少「删除零面积退化地块」");
                require(featureItems.contains("导出 ID/名称清单 CSV"),
                    "功能插件子菜单缺少「导出 ID/名称清单 CSV」");
                require(featureItems.contains("地块分析")
                        && featureItems.contains("地块编辑")
                        && featureItems.contains("数据交换"),
                    "功能插件子菜单缺少分类分组标题");
            });

            EventQueue.invokeAndWait(() ->
                verifyExportSettingsDialog(frameHolder[0]));

            System.out.println("PASS");
        } finally {
            EventQueue.invokeAndWait(() -> {
                if (frameHolder[0] != null) {
                    frameHolder[0].dispose();
                }
            });
        }
    }

    private static void require(boolean condition, String message) {
        if (!condition) {
            throw new AssertionError(message);
        }
    }

    private static JButton findButton(
            Container container, String text) {
        for (Component component : container.getComponents()) {
            if (component instanceof JButton
                    && text.equals(((JButton) component).getText())) {
                return (JButton) component;
            }
            if (component instanceof Container) {
                JButton found = findButton((Container) component, text);
                if (found != null) return found;
            }
        }
        return null;
    }

    private static JButton findButtonByTooltip(
            Container container, String tooltip) {
        for (Component component : container.getComponents()) {
            if (component instanceof JButton
                    && tooltip.equals(
                        ((JButton) component).getToolTipText())) {
                return (JButton) component;
            }
            if (component instanceof Container) {
                JButton found =
                    findButtonByTooltip(
                        (Container) component, tooltip);
                if (found != null) return found;
            }
        }
        return null;
    }

    private static JButton findButtonContaining(
            Container container, String text) {
        for (Component component : container.getComponents()) {
            if (component instanceof JButton) {
                String buttonText = ((JButton) component).getText();
                if (buttonText != null
                        && buttonText.contains(text)) {
                    return (JButton) component;
                }
            }
            if (component instanceof Container) {
                JButton found =
                    findButtonContaining(
                        (Container) component, text);
                if (found != null) return found;
            }
        }
        return null;
    }

    private static void requireBoundTooltipButton(
            Container container, String tooltip) {
        JButton button = findButtonByTooltip(container, tooltip);
        require(button != null, "Button not found: " + tooltip);
        require(
            button.getActionListeners().length > 0,
            "Button has no action listener: " + tooltip);
    }

    private static void requireBoundButton(
            Container container, String text) {
        JButton button = findButton(container, text);
        require(button != null, "Button not found: " + text);
        require(
            button.getActionListeners().length > 0,
            "Button has no action listener: " + text);
    }

    private static void requireBoundContainingButton(
            Container container, String text) {
        JButton button = findButtonContaining(container, text);
        require(button != null, "Button not found containing: " + text);
        require(
            button.getActionListeners().length > 0,
            "Button has no action listener containing: " + text);
    }

    private static void verifyExportSettingsDialog(
            MainFrame frame) {
        try {
            Class<?> type = Class.forName(
                "plotgenerator.ui.MainFrame$ExportSettingsDialog");
            java.lang.reflect.Constructor<?> constructor =
                type.getDeclaredConstructor(
                    java.awt.Frame.class, PlotManager.class);
            constructor.setAccessible(true);
            JDialog dialog = (JDialog) constructor.newInstance(
                frame, new PlotManager());
            try {
                dialog.setModal(false);
                dialog.setLocationRelativeTo(frame);
                dialog.setVisible(true);
                dialog.validate();
                layoutTree(dialog.getContentPane());
                JButton confirm = findButton(dialog, "确定");
                JButton cancel = findButton(dialog, "取消");
                require(confirm != null, "Export confirm button missing");
                require(cancel != null, "Export cancel button missing");
                require(
                    countComponents(dialog, JScrollPane.class) >= 2,
                    "Export settings are not split into two scroll columns");

                Rectangle confirmBounds =
                    SwingUtilities.convertRectangle(
                        confirm.getParent(),
                        confirm.getBounds(),
                        dialog.getContentPane());
                require(
                    confirmBounds.y + confirmBounds.height
                        <= dialog.getContentPane().getHeight(),
                    "Export confirm button is outside the dialog");
                File screenshot =
                    new File(
                        "build-debug/export-settings.png")
                        .getCanonicalFile();
                File parent = screenshot.getParentFile();
                if (parent != null) {
                    parent.mkdirs();
                }
                BufferedImage image = new BufferedImage(
                    dialog.getWidth(),
                    dialog.getHeight(),
                    BufferedImage.TYPE_INT_ARGB);
                java.awt.Graphics2D graphics =
                    image.createGraphics();
                try {
                    dialog.printAll(graphics);
                } finally {
                    graphics.dispose();
                }
                ImageIO.write(image, "png", screenshot);
                System.out.println(
                    "exportDialog="
                        + dialog.getWidth() + "x"
                        + dialog.getHeight()
                        + ", confirmY=" + confirmBounds.y
                        + ", screenshot=" + screenshot);
            } finally {
                dialog.dispose();
            }
        } catch (ReflectiveOperationException
                | java.io.IOException e) {
            throw new AssertionError(
                "Could not inspect export settings dialog", e);
        }
    }

    private static void layoutTree(Container container) {
        container.doLayout();
        for (Component component : container.getComponents()) {
            if (component instanceof Container) {
                layoutTree((Container) component);
            }
        }
    }

    private static int countComponents(
            Container container, Class<?> type) {
        int count = 0;
        for (Component component : container.getComponents()) {
            if (type.isInstance(component)) {
                count++;
            }
            if (component instanceof Container) {
                count += countComponents(
                    (Container) component, type);
            }
        }
        return count;
    }

    private static JPopupMenu findVisiblePopup(Container container) {
        JPopupMenu found = findVisiblePopupIn(container);
        if (found != null) return found;
        for (Component component : container.getComponents()) {
            if (component instanceof Window
                    && component != container
                    && component.isShowing()) {
                found = findVisiblePopupIn((Container) component);
                if (found != null) return found;
            }
        }
        for (Window window : Window.getWindows()) {
            if (window != container && window.isShowing()) {
                found = findVisiblePopupIn(window);
                if (found != null) return found;
            }
        }
        return null;
    }

    private static JPopupMenu findVisiblePopupIn(Container container) {
        for (Component component : container.getComponents()) {
            if (component instanceof JPopupMenu
                    && component.isVisible()) {
                return (JPopupMenu) component;
            }
            if (component instanceof Container) {
                JPopupMenu found =
                    findVisiblePopupIn((Container) component);
                if (found != null) return found;
            }
        }
        return null;
    }
}
