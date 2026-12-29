package plotgenerator.test;

import java.awt.EventQueue;
import java.awt.GraphicsEnvironment;
import java.awt.Window;
import java.io.File;
import java.nio.charset.Charset;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.TimeUnit;

import javax.swing.JButton;
import javax.swing.JComboBox;
import javax.swing.JDialog;
import javax.swing.JFileChooser;
import javax.swing.JOptionPane;
import javax.swing.UIManager;
import javax.swing.text.JTextComponent;

import com.formdev.flatlaf.FlatDarkLaf;

import plotgenerator.core.PlotManager;
import plotgenerator.core.PlotObject;
import plotgenerator.plugin.MapFormat;
import plotgenerator.ui.ExportFormatDialog;
import plotgenerator.ui.MainFrame;

/**
 * 「导出为其他格式」的<b>端到端</b>验证：载入地块 → 打开导出对话框 → 选择
 * CSV 目标 → 自动确认文件选择器 → 等待写出完成 → 校验产物文件。
 *
 * <p>这条路径与用户在编辑器里点「文件 → 导出为其他格式...」完全一致，
 * 用来证明新的通用导出出口（尤其对非 AoH3 格式）<b>真的能写出文件</b>，
 * 而不是只在下拉框里列出格式。</p>
 *
 * <p>用法：{@code java -cp ... plotgenerator.test.ExportFormatDialogEndToEndDebug}</p>
 */
public final class ExportFormatDialogEndToEndDebug {

    private ExportFormatDialogEndToEndDebug() {
    }

    public static void main(String[] args) throws Exception {
        if (GraphicsEnvironment.isHeadless()) {
            throw new AssertionError("GUI test requires a graphical environment");
        }

        FlatDarkLaf.setup();
        UIManager.put("TextComponent.arc", 5);
        UIManager.put("Button.arc", 5);
        UIManager.put("Component.arc", 5);
        UIManager.put("ProgressBar.arc", 5);

        final Path tempDir = Files.createTempDirectory("export-e2e-");
        final File csvFile = tempDir.resolve("exported.csv").toFile();

        final MainFrame[] frameHolder = new MainFrame[1];
        final ExportFormatDialog[] dialogHolder = new ExportFormatDialog[1];
        EventQueue.invokeAndWait(() -> {
            MainFrame frame = new MainFrame();
            frame.setVisible(true);
            frameHolder[0] = frame;

            PlotManager plots = frame.getPlotManager();
            plots.addPlot(square(plots.createPlot(), "导出端到端A", 0));
            plots.addPlot(square(plots.createPlot(), "导出端到端B", 1));
            require("已载入 2 个地块", plots.getPlotCount() == 2);

            dialogHolder[0] = new ExportFormatDialog(frame);
        });

        // 后台助手：在界面线程被模态对话框阻塞时，替用户确认选择器与结果框
        final CountDownLatch chooserHandled = new CountDownLatch(1);
        final CountDownLatch resultHandled = new CountDownLatch(1);
        final String[] resultMessage = {null};

        Thread assistant = new Thread(() -> {
            try {
                // 1) 收集输出设定时弹出的文件选择器
                JFileChooser chooser = waitForFileChooser(20000);
                if (chooser != null) {
                    EventQueue.invokeAndWait(() -> {
                        chooser.setSelectedFile(csvFile);
                        chooser.approveSelection();
                    });
                }
                chooserHandled.countDown();

                // 2) 导出完成 / 失败的结果框
                JDialog result = waitForOptionPaneDialog(60000);
                if (result != null) {
                    EventQueue.invokeAndWait(() -> {
                        resultMessage[0] = collectText(result);
                        result.dispose();
                    });
                }
                resultHandled.countDown();
            } catch (Throwable ex) {
                ex.printStackTrace();
            }
        });
        assistant.setDaemon(true);
        assistant.start();

        // 选择 CSV 并点击「开始导出」（同步触发收集 → 写出流程）
        EventQueue.invokeAndWait(() -> {
            JComboBox<MapFormat> combo = findComponent(dialogHolder[0],
                JComboBox.class, 0);
            selectById(combo, "csv");
            JButton exportButton = findButton(dialogHolder[0], "开始导出");
            require("存在「开始导出」按钮", exportButton != null);
            exportButton.doClick();
        });

        try {
            require("文件选择器已被处理",
                chooserHandled.await(40, TimeUnit.SECONDS));
            require("导出结果对话框已出现",
                resultHandled.await(90, TimeUnit.SECONDS));

            require("结果框报告导出完成，实际: " + resultMessage[0],
                resultMessage[0] != null && resultMessage[0].contains("导出完成"));
            require("CSV 文件已写出", csvFile.isFile());
            require("CSV 文件非空", csvFile.length() > 0);

            List<String> lines = Files.readAllLines(csvFile.toPath(),
                java.nio.charset.Charset.defaultCharset());
            require("CSV 含表头", !lines.isEmpty());
            long dataRows = lines.stream()
                .filter(line -> line.contains("导出端到端"))
                .count();
            require("CSV 含全部 2 个地块的数据行，实际 " + dataRows,
                dataRows == 2);

            System.out.println("[e2e] 结果框内容: "
                + resultMessage[0].replace("\n", " / "));
            System.out.println("[e2e] CSV 行数=" + lines.size()
                + "，产物=" + csvFile.getAbsolutePath());
            System.out.println("[PASS] 导出为其他格式端到端验证通过");
        } finally {
            EventQueue.invokeAndWait(() -> {
                if (frameHolder[0] != null) {
                    frameHolder[0].dispose();
                }
            });
        }
    }

    private static PlotObject square(PlotObject plot, String name, int index) {
        plot.setName(name);
        int x = index * 60;
        plot.addPoint(x, 0);
        plot.addPoint(x + 50, 0);
        plot.addPoint(x + 50, 40);
        plot.addPoint(x, 40);
        return plot;
    }

    /** 轮询所有窗口，找到其中的文件选择器（showSaveDialog 会把它包在对话框里）。 */
    private static JFileChooser waitForFileChooser(long timeoutMs)
            throws InterruptedException {
        long deadline = System.currentTimeMillis() + timeoutMs;
        while (System.currentTimeMillis() < deadline) {
            for (Window window : Window.getWindows()) {
                JFileChooser found = findComponent(window, JFileChooser.class, 0);
                if (found != null) {
                    return found;
                }
            }
            Thread.sleep(100);
        }
        return null;
    }

    /** 轮询所有窗口，找到包含 JOptionPane 的对话框（导出结果提示）。 */
    private static JDialog waitForOptionPaneDialog(long timeoutMs)
            throws InterruptedException {
        long deadline = System.currentTimeMillis() + timeoutMs;
        while (System.currentTimeMillis() < deadline) {
            for (Window window : Window.getWindows()) {
                if (window instanceof JDialog
                        && window.isShowing()
                        && findComponent(window, JOptionPane.class, 0) != null) {
                    return (JDialog) window;
                }
            }
            Thread.sleep(100);
        }
        return null;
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

    /** 收集容器内全部文本组件与标签的文本（JOptionPane 的字符串消息渲染为标签）。 */
    private static String collectText(java.awt.Container container) {
        StringBuilder builder = new StringBuilder();
        List<JTextComponent> texts = new ArrayList<>();
        collectComponents(container, JTextComponent.class, texts);
        for (JTextComponent component : texts) {
            builder.append(component.getText()).append('\n');
        }
        List<javax.swing.JLabel> labels = new ArrayList<>();
        collectComponents(container, javax.swing.JLabel.class, labels);
        for (javax.swing.JLabel label : labels) {
            if (label.getText() != null) {
                builder.append(label.getText()).append('\n');
            }
        }
        return builder.toString();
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
