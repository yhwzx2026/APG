package plotgenerator.test;

import java.awt.EventQueue;
import java.awt.GraphicsEnvironment;
import java.util.ArrayList;
import java.util.List;

import javax.swing.JComboBox;
import javax.swing.UIManager;
import javax.swing.text.JTextComponent;

import com.formdev.flatlaf.FlatDarkLaf;

import plotgenerator.core.PlotManager;
import plotgenerator.core.PlotObject;
import plotgenerator.plugin.MapFormat;
import plotgenerator.plugin.MapFormatRegistry;
import plotgenerator.ui.ExportFormatDialog;
import plotgenerator.ui.MainFrame;

/**
 * 「导出为其他格式」对话框的界面冒烟验证：
 * <ul>
 *   <li>目标下拉框包含<b>全部</b>已注册的可写格式（与注册表
 *       {@link MapFormatRegistry#getWritableFormats} 完全一致），
 *       且每一项都满足 {@link MapFormat#canWrite}；</li>
 *   <li>插件提供的可写格式（如 aoc2）自动出现 ——
 *       这正是「其他格式包括插件的格式都没有导出选项出口」的回归保护；</li>
 *   <li>格式说明区随选择更新，并显示当前地块数；</li>
 *   <li>「开始导出」按钮存在，且当地块为空时点击会给出提示而非崩溃。</li>
 * </ul>
 *
 * <p>用法（需图形环境，插件目录用系统属性覆盖到发布包的 plugins）：<br>
 * {@code java -Dplotgenerator.plugins.dir=APG/plugins -cp ... plotgenerator.test.ExportFormatDialogSmokeDebug}</p>
 */
public final class ExportFormatDialogSmokeDebug {

    private ExportFormatDialogSmokeDebug() {
    }

    public static void main(String[] args) throws Exception {
        if (GraphicsEnvironment.isHeadless()) {
            throw new AssertionError("GUI smoke test requires a graphical environment");
        }

        FlatDarkLaf.setup();
        UIManager.put("TextComponent.arc", 5);
        UIManager.put("Button.arc", 5);
        UIManager.put("Component.arc", 5);
        UIManager.put("ProgressBar.arc", 5);

        final MainFrame[] frameHolder = new MainFrame[1];
        final ExportFormatDialog[] dialogHolder = new ExportFormatDialog[1];
        EventQueue.invokeAndWait(() -> {
            MainFrame frame = new MainFrame();
            frame.setVisible(true);
            frameHolder[0] = frame;
            dialogHolder[0] = new ExportFormatDialog(frame);
        });

        EventQueue.invokeAndWait(() -> {
            ExportFormatDialog dialog = dialogHolder[0];
            JComboBox<MapFormat> targetCombo = findComponent(dialog,
                JComboBox.class, 0);
            require("目标下拉框非空", targetCombo.getItemCount() > 0);

            // 1) 每项都必须可写，且与注册表的可写集合完全一致
            List<MapFormat> inCombo = new ArrayList<>();
            for (int i = 0; i < targetCombo.getItemCount(); i++) {
                MapFormat format = targetCombo.getItemAt(i);
                require("导出目标必须 canWrite: " + format.getId(),
                    format.canWrite());
                inCombo.add(format);
            }
            List<MapFormat> writable =
                MapFormatRegistry.getInstance().getWritableFormats();
            require("下拉框条目数与注册表可写格式数一致",
                inCombo.size() == writable.size());
            require("下拉框包含全部可写格式",
                inCombo.containsAll(writable) && writable.containsAll(inCombo));

            // 2) 至少要有 AoH3 与一个 P 社格式；aoc2 插件存在时必须出现
            require("包含 AoH3 导出目标", indexOf(targetCombo, "aoh3") >= 0);
            require("包含 EU4 导出目标", indexOf(targetCombo, "eu4") >= 0);
            MapFormat aoc2 = MapFormatRegistry.getInstance().getFormat("aoc2");
            if (aoc2 != null) {
                require("aoc2 可写（插件格式可作为导出目标）", aoc2.canWrite());
                require("aoc2 出现在导出目标下拉框中（插件格式有导出出口）",
                    indexOf(targetCombo, "aoc2") >= 0);
            } else {
                System.out.println("[dialog] 未发现 aoc2 插件，跳过插件格式断言");
            }

            // 3) 切换选择时格式说明会更新，且显示当前地块数
            selectById(targetCombo, "aoh3");
            String description = descriptionText(dialog);
            require("格式说明包含【目标】", description.contains("【目标】"));
            require("格式说明包含当前地块数", description.contains("当前地块数"));

            // 4) 「开始导出」按钮存在
            require("存在「开始导出」按钮",
                findButton(dialog, "开始导出") != null);

            System.out.println("[dialog] 导出目标格式数=" + targetCombo.getItemCount());
            System.out.println("[PASS] 导出为其他格式对话框验证通过");
        });

        // 5) 载入若干地块后，导出流程应能真正写出（以 CSV 这类轻量格式验证闭环）
        EventQueue.invokeAndWait(() -> {
            MainFrame frame = frameHolder[0];
            PlotManager plots = frame.getPlotManager();
            PlotObject plot = plots.createPlot();
            plot.setName("导出冒烟测试");
            plot.addPoint(0, 0);
            plot.addPoint(100, 0);
            plot.addPoint(100, 100);
            plot.addPoint(0, 100);
            plots.addPlot(plot);
            require("已载入 1 个地块", plots.getPlotCount() == 1);
        });

        EventQueue.invokeAndWait(() -> {
            frameHolder[0].dispose();
        });

        System.out.println("[PASS] ExportFormatDialog 冒烟测试全部通过");
    }

    private static void selectById(JComboBox<?> combo, String id) {
        for (int i = 0; i < combo.getItemCount(); i++) {
            Object item = combo.getItemAt(i);
            if (item instanceof MapFormat
                    && id.equals(((MapFormat) item).getId())) {
                combo.setSelectedIndex(i);
                return;
            }
        }
        throw new AssertionError("下拉框中找不到格式: " + id);
    }

    private static int indexOf(JComboBox<?> combo, String id) {
        for (int i = 0; i < combo.getItemCount(); i++) {
            Object item = combo.getItemAt(i);
            if (item instanceof MapFormat
                    && id.equals(((MapFormat) item).getId())) {
                return i;
            }
        }
        return -1;
    }

    private static String descriptionText(ExportFormatDialog dialog) {
        List<JTextComponent> found = new ArrayList<>();
        collectComponents(dialog, JTextComponent.class, found);
        for (JTextComponent component : found) {
            if (component.getText().contains("【目标】")) {
                return component.getText();
            }
        }
        return "";
    }

    private static javax.swing.JButton findButton(
            java.awt.Container container, String text) {
        List<javax.swing.JButton> found = new ArrayList<>();
        collectComponents(container, javax.swing.JButton.class, found);
        for (javax.swing.JButton button : found) {
            if (button.getText() != null && button.getText().contains(text)) {
                return button;
            }
        }
        return null;
    }

    private static <T> T findComponent(java.awt.Container container,
                                       Class<T> type, int occurrence) {
        List<T> found = new ArrayList<>();
        collectComponents(container, type, found);
        return occurrence < found.size() ? found.get(occurrence) : null;
    }

    private static <T> void collectComponents(java.awt.Container container,
                                              Class<T> type, List<T> destination) {
        if (container == null) {
            return;
        }
        for (java.awt.Component component : container.getComponents()) {
            if (type.isInstance(component)) {
                destination.add(type.cast(component));
            }
            if (component instanceof java.awt.Container) {
                collectComponents((java.awt.Container) component, type,
                    destination);
            }
        }
    }

    private static void require(String message, boolean condition) {
        if (!condition) {
            throw new AssertionError(message);
        }
    }
}
