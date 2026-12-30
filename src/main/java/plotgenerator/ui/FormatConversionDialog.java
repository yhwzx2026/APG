package plotgenerator.ui;

import java.awt.BorderLayout;
import java.awt.FlowLayout;
import java.awt.Font;

import javax.swing.BorderFactory;
import javax.swing.DefaultComboBoxModel;
import javax.swing.JButton;
import javax.swing.JCheckBox;
import javax.swing.JComboBox;
import javax.swing.JDialog;
import javax.swing.JLabel;
import javax.swing.JOptionPane;
import javax.swing.JPanel;
import javax.swing.JProgressBar;
import javax.swing.JScrollPane;
import javax.swing.JTextArea;
import javax.swing.SwingUtilities;
import javax.swing.SwingWorker;
import javax.swing.border.TitledBorder;

import plotgenerator.core.PlotManager;
import plotgenerator.core.PlotObject;
import plotgenerator.plugin.ConversionContext;
import plotgenerator.plugin.ConversionEngine;
import plotgenerator.plugin.InputCollector;
import plotgenerator.plugin.MapFormat;
import plotgenerator.plugin.MapFormatRegistry;
import plotgenerator.plugin.ProgressSink;
import plotgenerator.plugin.SwingInputCollector;

/**
 * 「地块格式转换」统一对话框 ——「任意格式互转」的界面入口。
 *
 * <p>左侧选择<b>源格式</b>（全部 {@link MapFormat#canRead} 的格式，
 * 按分类分组并包含旧版插件模式），右侧选择<b>目标格式</b>
 * （全部 {@link MapFormat#canWrite} 的格式，外加「仅载入编辑器」）。</p>
 *
 * <p>确认后的执行流程（{@link ConversionEngine} 编排）：</p>
 * <ol>
 *   <li>界面线程：源格式收集输入（弹文件选择器）；</li>
 *   <li>工作线程：读取地块 → 载入地块仓库；</li>
 *   <li>界面线程（阻塞等待）：目标格式收集输出设定；</li>
 *   <li>工作线程：目标格式写出。</li>
 * </ol>
 * <p>插件提供的格式自动出现在两侧列表中，无需本类做任何特殊处理。</p>
 */
public final class FormatConversionDialog extends JDialog {

    private static final long serialVersionUID = 1L;

    /** 目标下拉框中「仅载入编辑器」的特殊条目 id。 */
    private static final String EDITOR_ONLY_ID = "__editor_only__";

    private final MainFrame mainFrame;
    private final PlotManager plotManager;
    private final ConversionEngine engine;

    private final JComboBox<MapFormat> sourceCombo;
    private final JComboBox<Object> targetCombo;
    private final JTextArea descriptionArea;
    private final JButton swapButton;
    private final JCheckBox preserveIdsCheckBox;
    private final boolean[] cancelled = {false};

    public FormatConversionDialog(MainFrame owner) {
        super(owner, "地块格式转换", true);
        if (owner == null) {
            throw new IllegalArgumentException("owner must not be null");
        }
        this.mainFrame = owner;
        this.plotManager = owner.getPlotManager();
        this.engine = new ConversionEngine(plotManager);

        JLabel hintLabel = new JLabel(
            "<html><div style='width:520px'>"
                + "选择源格式与目标格式，即可在任意两种地块格式之间转换。"
                + "源格式负责读取地块，目标格式负责写出；只要各自具备能力即可双向互转。<br>"
                + "插件提供的格式会自动出现在列表中。</div></html>");
        hintLabel.setFont(hintLabel.getFont().deriveFont(Font.PLAIN, 12f));

        sourceCombo = new JComboBox<>();
        targetCombo = new JComboBox<>();
        fillCombos();

        descriptionArea = new JTextArea(8, 40);
        descriptionArea.setEditable(false);
        descriptionArea.setLineWrap(true);
        descriptionArea.setWrapStyleWord(true);
        descriptionArea.setFont(new Font(Font.MONOSPACED, Font.PLAIN, 12));
        descriptionArea.setBorder(BorderFactory.createEmptyBorder(8, 8, 8, 8));
        JScrollPane descriptionScroll = new JScrollPane(descriptionArea);
        descriptionScroll.setBorder(
            BorderFactory.createTitledBorder(BorderFactory.createEtchedBorder(),
                "格式说明",
                TitledBorder.DEFAULT_JUSTIFICATION,
                TitledBorder.DEFAULT_POSITION,
                new Font(Font.DIALOG, Font.PLAIN, 12)));

        preserveIdsCheckBox = new JCheckBox(
            "保持原地块ID（数字部分）与转换前一致", false);
        preserveIdsCheckBox.setToolTipText(
            "仅源格式支持时可用：勾选后读取出的地块 ID 直接沿用源数据里的"
                + "省份数字编号（如 HoI4 definition.csv 的 id），"
                + "不再从 0 连续重排。");
        preserveIdsCheckBox.setEnabled(false);
        JPanel optionPanel = new JPanel(new FlowLayout(FlowLayout.LEFT, 0, 0));
        optionPanel.add(preserveIdsCheckBox);

        JPanel formPanel = new JPanel(new BorderLayout(10, 10));
        formPanel.setBorder(BorderFactory.createEmptyBorder(10, 12, 4, 12));
        formPanel.add(buildComboPanel("① 源格式（读取）", sourceCombo, true),
            BorderLayout.WEST);
        formPanel.add(buildComboPanel("② 目标格式（写出）", targetCombo, false),
            BorderLayout.EAST);
        formPanel.add(hintLabel, BorderLayout.NORTH);
        formPanel.add(optionPanel, BorderLayout.CENTER);
        formPanel.add(descriptionScroll, BorderLayout.SOUTH);

        swapButton = new JButton("⇅ 交换方向");
        swapButton.setToolTipText("把当前源格式与目标格式互换");
        swapButton.addActionListener(e -> swapDirections());

        JButton convertButton = new JButton("⇄ 开始转换");
        convertButton.setFont(convertButton.getFont().deriveFont(Font.BOLD, 13f));
        convertButton.addActionListener(e -> startConversion(false));

        JButton loadOnlyButton = new JButton("▶ 仅载入编辑器");
        loadOnlyButton.setToolTipText("只读取源格式并载入编辑器，不导出任何文件");
        loadOnlyButton.addActionListener(e -> startConversion(true));

        JButton closeButton = new JButton("关闭");
        closeButton.addActionListener(e -> dispose());

        JPanel buttonPanel = new JPanel(new FlowLayout(FlowLayout.RIGHT, 8, 8));
        buttonPanel.add(swapButton);
        buttonPanel.add(loadOnlyButton);
        buttonPanel.add(convertButton);
        buttonPanel.add(closeButton);

        getContentPane().setLayout(new BorderLayout());
        getContentPane().add(formPanel, BorderLayout.CENTER);
        getContentPane().add(buttonPanel, BorderLayout.SOUTH);

        sourceCombo.addActionListener(e -> updateDescription());
        targetCombo.addActionListener(e -> updateDescription());
        updateDescription();
        updateSwapEnabled();

        pack();
        setLocationRelativeTo(owner);
        setResizable(false);
    }

    private JPanel buildComboPanel(String title, JComboBox<?> combo, boolean source) {
        JPanel panel = new JPanel(new BorderLayout(6, 6));
        panel.setBorder(BorderFactory.createTitledBorder(
            BorderFactory.createEtchedBorder(), title));
        combo.setRenderer(new FormatListSupport.FormatComboRenderer());
        combo.setPreferredSize(new java.awt.Dimension(260, 30));
        panel.add(combo, BorderLayout.CENTER);
        panel.add(new JLabel(source
                ? "可读取的格式（含旧版插件模式）"
                : "可写入的格式，或仅载入编辑器"),
            BorderLayout.SOUTH);
        return panel;
    }

    private void fillCombos() {
        MapFormatRegistry registry = MapFormatRegistry.getInstance();

        DefaultComboBoxModel<MapFormat> sourceModel =
            new DefaultComboBoxModel<>();
        for (MapFormat format : FormatListSupport.orderByCategory(
                registry.getReadableFormats())) {
            sourceModel.addElement(format);
        }
        sourceCombo.setModel(sourceModel);

        DefaultComboBoxModel<Object> targetModel =
            new DefaultComboBoxModel<>();
        targetModel.addElement(new EditorOnlyItem());
        for (MapFormat format : FormatListSupport.orderByCategory(
                registry.getWritableFormats())) {
            targetModel.addElement(format);
        }
        targetCombo.setModel(targetModel);
    }

    private MapFormat getSelectedSource() {
        Object selected = sourceCombo.getSelectedItem();
        return selected instanceof MapFormat ? (MapFormat) selected : null;
    }

    private MapFormat getSelectedTarget() {
        Object selected = targetCombo.getSelectedItem();
        return selected instanceof MapFormat ? (MapFormat) selected : null;
    }

    private void updateDescription() {
        MapFormat source = getSelectedSource();
        MapFormat target = getSelectedTarget();
        StringBuilder builder = new StringBuilder();
        if (source != null) {
            builder.append("【源】").append(source.getDisplayName())
                .append("（").append(source.getCategory()).append("）\n")
                .append(source.describeReadInputs()).append("\n\n");
        }
        if (target != null) {
            builder.append("【目标】").append(target.getDisplayName())
                .append("（").append(target.getCategory()).append("）\n")
                .append(target.describeWriteOutputs());
        } else {
            builder.append("【目标】仅载入编辑器：读取后直接进入地块编辑器，"
                + "不写出任何文件。可随后用「文件 → 导出为其他格式...」"
                + "另存为任意格式（含插件格式）。");
        }
        descriptionArea.setText(builder.toString());
        descriptionArea.setCaretPosition(0);
        boolean canPreserveIds = source != null && source.supportsPreserveProvinceIds();
        preserveIdsCheckBox.setEnabled(canPreserveIds);
        if (!canPreserveIds) {
            preserveIdsCheckBox.setSelected(false);
        }
        updateSwapEnabled();
    }

    private void updateSwapEnabled() {
        MapFormat source = getSelectedSource();
        MapFormat target = getSelectedTarget();
        swapButton.setEnabled(source != null && target != null
            && source.canWrite() && target.canRead());
    }

    private void swapDirections() {
        MapFormat source = getSelectedSource();
        MapFormat target = getSelectedTarget();
        if (source == null || target == null) {
            return;
        }
        if (!source.canWrite() || !target.canRead()) {
            JOptionPane.showMessageDialog(this,
                "交换后源格式必须可读取、目标格式必须可写入，当前组合不满足。",
                "无法交换方向", JOptionPane.WARNING_MESSAGE);
            return;
        }
        for (int i = 0; i < sourceCombo.getItemCount(); i++) {
            if (sourceCombo.getItemAt(i) == target) {
                sourceCombo.setSelectedIndex(i);
                break;
            }
        }
        for (int i = 0; i < targetCombo.getItemCount(); i++) {
            if (targetCombo.getItemAt(i) == source) {
                targetCombo.setSelectedIndex(i);
                break;
            }
        }
    }

    private void startConversion(boolean editorOnly) {
        MapFormat source = getSelectedSource();
        if (source == null) {
            JOptionPane.showMessageDialog(this, "请先选择源格式",
                "提示", JOptionPane.WARNING_MESSAGE);
            return;
        }
        MapFormat target = editorOnly ? null : getSelectedTarget();

        InputCollector collector = new SwingInputCollector(this);
        ConversionContext readContext = new ConversionContext();
        // 使用与主界面一致的推荐转换质量参数
        readContext.setAttribute(
            ConversionEngine.ATTR_SAMPLE_RATE, Integer.valueOf(10));
        readContext.setAttribute(
            ConversionEngine.ATTR_BOUNDARY_TOLERANCE, Double.valueOf(0.9));
        readContext.setPreserveProvinceIds(
            preserveIdsCheckBox.isEnabled() && preserveIdsCheckBox.isSelected());

        if (!source.collectReadInputs(collector, readContext)) {
            return; // 用户取消或输入非法
        }

        dispose();
        runConversion(source, readContext, target);
    }

    private void runConversion(final MapFormat source,
                               final ConversionContext readContext,
                               final MapFormat target) {
        final JLabel stageLabel = new JLabel("正在从「"
            + source.getDisplayName() + "」读取地块...");
        stageLabel.setFont(stageLabel.getFont().deriveFont(Font.BOLD, 13f));
        final JLabel statusLabel = new JLabel("正在初始化...");
        // ProgressSink 只有文字状态、没有百分比，进度条用不确定动画表示“正在处理”，
        // 避免一直显示静止的 0% 让人误以为卡死。
        final JProgressBar progressBar = new JProgressBar();
        progressBar.setIndeterminate(true);
        progressBar.setStringPainted(false);
        progressBar.setPreferredSize(new java.awt.Dimension(460, 24));

        JButton cancelButton = new JButton("取消");
        final javax.swing.JDialog progressDialog =
            new javax.swing.JDialog(mainFrame, "地块格式转换", true);
        progressDialog.setDefaultCloseOperation(
            javax.swing.JDialog.DO_NOTHING_ON_CLOSE);
        cancelButton.addActionListener(e -> {
            cancelled[0] = true;
            progressDialog.dispose();
        });

        JPanel progressContent = new JPanel(new BorderLayout(8, 8));
        progressContent.setBorder(BorderFactory.createEmptyBorder(14, 18, 14, 18));
        progressContent.add(stageLabel, BorderLayout.NORTH);
        progressContent.add(progressBar, BorderLayout.CENTER);
        progressContent.add(statusLabel, BorderLayout.SOUTH);
        JPanel progressButtons = new JPanel(new FlowLayout(FlowLayout.CENTER));
        progressButtons.add(cancelButton);
        progressContent.add(progressButtons, BorderLayout.EAST);
        progressDialog.setContentPane(progressContent);
        progressDialog.pack();
        progressDialog.setLocationRelativeTo(mainFrame);

        final ProgressSink sink = new ProgressSink() {
            @Override
            public void setStatus(final String message) {
                SwingUtilities.invokeLater(() -> statusLabel.setText(message));
            }
        };

        SwingWorker<int[], Void> worker = new SwingWorker<int[], Void>() {
            @Override
            protected int[] doInBackground() throws Exception {
                // 阶段 1+2：读取源格式并载入地块仓库
                int loaded = engine.readOnly(source, readContext, sink);

                if (target == null) {
                    return new int[] {loaded, 0};
                }
                stageLabelSetText("正在写入「"
                    + target.getDisplayName() + "」...");
                final ConversionContext writeContext = new ConversionContext();
                final boolean[] writeAccepted = {false};
                // 输出设定可能弹文件选择器，必须在界面线程执行
                SwingUtilities.invokeAndWait(() -> {
                    InputCollector collector =
                        new SwingInputCollector(progressDialog);
                    writeAccepted[0] = target.collectWriteInputs(
                        collector, writeContext,
                        plotManager.getAllPlots());
                });
                if (!writeAccepted[0]) {
                    return new int[] {loaded, 0};
                }
                // 阶段 4：目标格式写出
                engine.writeOnly(target, writeContext, sink);
                return new int[] {loaded, loaded};
            }

            private void stageLabelSetText(final String text) {
                SwingUtilities.invokeLater(() -> stageLabel.setText(text));
            }

            @Override
            protected void done() {
                progressDialog.dispose();
                if (cancelled[0]) {
                    mainFrame.refreshEditorAfterLoad(plotManager.getPlotCount(),
                        "格式转换已取消（已载入 "
                            + plotManager.getPlotCount() + " 个地块）");
                    return;
                }
                try {
                    int[] result = get();
                    int loaded = result[0];
                    int written = result[1];
                    mainFrame.refreshEditorAfterLoad(loaded,
                        target == null
                            ? "已载入 " + loaded + " 个地块（"
                                + source.getDisplayName() + "）"
                            : "转换完成：" + loaded + " 个地块，"
                                + source.getDisplayName() + " → "
                                + target.getDisplayName());
                    if (target == null) {
                        JOptionPane.showMessageDialog(mainFrame,
                            "已从「" + source.getDisplayName()
                                + "」载入 " + loaded + " 个地块到编辑器。\n\n"
                                + "可用「文件 → 导出为其他格式...」或再次打开本对话框"
                                + "导出为其他格式（含插件格式）。",
                            "载入完成", JOptionPane.INFORMATION_MESSAGE);
                    } else if (written == 0) {
                        JOptionPane.showMessageDialog(mainFrame,
                            "已从「" + source.getDisplayName()
                                + "」载入 " + loaded + " 个地块到编辑器。\n\n"
                                + "目标格式的输出设定被取消，因此没有写出文件；\n"
                                + "地块仍保留在编辑器中，可稍后导出。",
                            "载入完成", JOptionPane.INFORMATION_MESSAGE);
                    } else {
                        JOptionPane.showMessageDialog(mainFrame,
                            "转换完成：" + loaded + " 个地块，\n"
                                + source.getDisplayName() + " → "
                                + target.getDisplayName() + "\n\n"
                                + target.describeWriteOutputs(),
                            "转换完成", JOptionPane.INFORMATION_MESSAGE);
                    }
                } catch (InterruptedException ex) {
                    Thread.currentThread().interrupt();
                } catch (java.util.concurrent.ExecutionException ex) {
                    Throwable cause = ex.getCause() == null ? ex : ex.getCause();
                    while (cause.getCause() != null
                            && (cause instanceof java.util.concurrent.ExecutionException
                                || cause instanceof RuntimeException)) {
                        Throwable deeper = cause.getCause();
                        if (deeper == null) {
                            break;
                        }
                        cause = deeper;
                    }
                    JOptionPane.showMessageDialog(mainFrame,
                        "转换失败：" + cause.getMessage() + "\n\n"
                            + "请检查源文件格式：\n"
                            + source.describeReadInputs(),
                        "转换错误", JOptionPane.ERROR_MESSAGE);
                    mainFrame.refreshEditorAfterLoad(
                        plotManager.getPlotCount(), "格式转换失败");
                    cause.printStackTrace();
                } catch (java.util.concurrent.CancellationException ex) {
                    mainFrame.refreshEditorAfterLoad(plotManager.getPlotCount(),
                        "格式转换已取消");
                }
            }
        };
        worker.execute();
        progressDialog.setVisible(true);
    }

    /** 「仅载入编辑器」条目。 */
    private static final class EditorOnlyItem {
        @Override
        public String toString() {
            return "▶ 仅载入编辑器（不导出）";
        }
    }
}
