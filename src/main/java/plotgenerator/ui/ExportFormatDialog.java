package plotgenerator.ui;

import java.awt.BorderLayout;
import java.awt.FlowLayout;
import java.awt.Font;
import java.util.List;
import java.util.concurrent.CancellationException;
import java.util.concurrent.ExecutionException;

import javax.swing.BorderFactory;
import javax.swing.DefaultComboBoxModel;
import javax.swing.JButton;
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
 * 「导出为其他格式」对话框 —— 编辑器中当前地块的<b>通用导出出口</b>。
 *
 * <p>与「地块格式转换」对话框的区别：本对话框<b>不再重新读取源文件</b>，
 * 而是直接把地块仓库里已有的地块交给目标格式的
 * {@link MapFormat#writePlots} 写出（经 {@link ConversionEngine#writeOnly}）。
 * 因此任何来源载入的地块 —— P 社地图、AoC2 等插件格式、SVG/DXF 矢量图、
 * 线稿、项目文件 —— 都能在此导出为任意已注册的可写格式，<b>包括插件提供
 * 的格式</b>（它们会自动出现在下拉框中）。</p>
 *
 * <p>这解决了过去「只有 AoH3 有导出出口」的问题：除 {@code 文件 → 导出AoH数据}
 * 之外，其余格式（含全部插件格式）此前在编辑器里没有任何导出入口。</p>
 *
 * <p>执行流程：</p>
 * <ol>
 *   <li>界面线程：目标格式收集输出设定（可能弹文件选择器）；</li>
 *   <li>工作线程：{@link ConversionEngine#writeOnly} 把当前地块写出。</li>
 * </ol>
 *
 * @see FormatConversionDialog
 * @see MapFormatRegistry#getWritableFormats
 */
public final class ExportFormatDialog extends JDialog {

    private static final long serialVersionUID = 1L;

    private final MainFrame mainFrame;
    private final PlotManager plotManager;
    private final ConversionEngine engine;

    private final JComboBox<MapFormat> targetCombo;
    private final JTextArea descriptionArea;
    private final boolean[] cancelled = {false};

    public ExportFormatDialog(MainFrame owner) {
        super(owner, "导出为其他格式", true);
        if (owner == null) {
            throw new IllegalArgumentException("owner must not be null");
        }
        this.mainFrame = owner;
        this.plotManager = owner.getPlotManager();
        this.engine = new ConversionEngine(plotManager);

        JLabel hintLabel = new JLabel(
            "<html><div style='width:520px'>"
                + "把编辑器中<b>当前</b>的地块导出为指定的目标格式（无需重新读取源文件）。"
                + "下拉框包含全部已注册的可写格式，插件提供的格式会自动出现。<br>"
                + "地块来源不限：P 社地图、AoC2 等插件格式、矢量图、线稿、项目文件"
                + "载入的地块，都可在此导出为任意目标格式。</div></html>");
        hintLabel.setFont(hintLabel.getFont().deriveFont(Font.PLAIN, 12f));

        targetCombo = new JComboBox<>();
        fillCombo();
        targetCombo.setRenderer(new FormatListSupport.FormatComboRenderer());
        targetCombo.setPreferredSize(new java.awt.Dimension(300, 30));

        JPanel targetPanel = new JPanel(new BorderLayout(6, 6));
        targetPanel.setBorder(BorderFactory.createTitledBorder(
            BorderFactory.createEtchedBorder(), "目标格式（写出）"));
        targetPanel.add(targetCombo, BorderLayout.CENTER);
        targetPanel.add(new JLabel("可写入的格式（含插件格式）"), BorderLayout.SOUTH);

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

        JPanel formPanel = new JPanel(new BorderLayout(10, 10));
        formPanel.setBorder(BorderFactory.createEmptyBorder(10, 12, 4, 12));
        formPanel.add(hintLabel, BorderLayout.NORTH);
        formPanel.add(targetPanel, BorderLayout.CENTER);
        formPanel.add(descriptionScroll, BorderLayout.SOUTH);

        JButton exportButton = new JButton("⇥ 开始导出");
        exportButton.setFont(exportButton.getFont().deriveFont(Font.BOLD, 13f));
        exportButton.setToolTipText("把当前地块写入所选的目标格式");
        exportButton.addActionListener(e -> startExport());

        JButton closeButton = new JButton("关闭");
        closeButton.addActionListener(e -> dispose());

        JPanel buttonPanel = new JPanel(new FlowLayout(FlowLayout.RIGHT, 8, 8));
        buttonPanel.add(exportButton);
        buttonPanel.add(closeButton);

        getContentPane().setLayout(new BorderLayout());
        getContentPane().add(formPanel, BorderLayout.CENTER);
        getContentPane().add(buttonPanel, BorderLayout.SOUTH);

        targetCombo.addActionListener(e -> updateDescription());
        updateDescription();
        exportButton.setEnabled(targetCombo.getItemCount() > 0);

        pack();
        setLocationRelativeTo(owner);
        setResizable(false);
    }

    private void fillCombo() {
        MapFormatRegistry registry = MapFormatRegistry.getInstance();

        DefaultComboBoxModel<MapFormat> targetModel =
            new DefaultComboBoxModel<>();
        for (MapFormat format
                : FormatListSupport.orderByCategory(registry.getWritableFormats())) {
            targetModel.addElement(format);
        }
        targetCombo.setModel(targetModel);
    }

    private MapFormat getSelectedTarget() {
        Object selected = targetCombo.getSelectedItem();
        return selected instanceof MapFormat ? (MapFormat) selected : null;
    }

    private void updateDescription() {
        MapFormat target = getSelectedTarget();
        StringBuilder builder = new StringBuilder();
        builder.append("当前地块数：").append(plotManager.getPlotCount()).append('\n');
        if (target != null) {
            builder.append("\n【目标】").append(target.getDisplayName())
                .append("（").append(target.getCategory()).append("）\n")
                .append(target.describeWriteOutputs());
        } else {
            builder.append("\n没有已注册的可写格式。\n"
                + "请安装提供可写 MapFormat 的插件后再试。");
        }
        descriptionArea.setText(builder.toString());
        descriptionArea.setCaretPosition(0);
    }

    private void startExport() {
        if (plotManager.getPlotCount() == 0) {
            JOptionPane.showMessageDialog(this,
                "当前没有可导出的地块数据。\n请先载入或创建地块后再导出。",
                "无法导出", JOptionPane.WARNING_MESSAGE);
            return;
        }
        MapFormat target = getSelectedTarget();
        if (target == null) {
            JOptionPane.showMessageDialog(this, "请先选择目标格式",
                "提示", JOptionPane.WARNING_MESSAGE);
            return;
        }

        // 输出设定可能弹文件选择器，必须在界面线程执行（本方法即由界面线程触发）
        InputCollector collector = new SwingInputCollector(this);
        ConversionContext writeContext = new ConversionContext();
        List<PlotObject> plots = plotManager.getAllPlots();
        if (!target.collectWriteInputs(collector, writeContext, plots)) {
            return; // 用户取消或输出设定被拒绝
        }

        dispose();
        runExport(target, writeContext);
    }

    private void runExport(final MapFormat target,
                           final ConversionContext writeContext) {
        final int plotCount = plotManager.getPlotCount();
        final JLabel stageLabel = new JLabel("正在写入「"
            + target.getDisplayName() + "」...");
        stageLabel.setFont(stageLabel.getFont().deriveFont(Font.BOLD, 13f));
        final JLabel statusLabel = new JLabel("正在初始化...");
        final JProgressBar progressBar = new JProgressBar(0, 100);
        progressBar.setStringPainted(true);
        progressBar.setString("0%");
        progressBar.setPreferredSize(new java.awt.Dimension(460, 24));

        JButton cancelButton = new JButton("取消");
        final javax.swing.JDialog progressDialog =
            new javax.swing.JDialog(mainFrame, "导出为其他格式", true);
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

        SwingWorker<Void, Void> worker = new SwingWorker<Void, Void>() {
            @Override
            protected Void doInBackground() throws Exception {
                engine.writeOnly(target, writeContext, sink);
                return null;
            }

            @Override
            protected void done() {
                progressDialog.dispose();
                if (cancelled[0]) {
                    mainFrame.setStatusMessage("导出已取消");
                    return;
                }
                try {
                    get();
                    mainFrame.setStatusMessage("已导出 " + plotCount + " 个地块（"
                        + target.getDisplayName() + "）");
                    JOptionPane.showMessageDialog(mainFrame,
                        "导出完成：" + plotCount + " 个地块已写入「"
                            + target.getDisplayName() + "」。\n\n"
                            + target.describeWriteOutputs(),
                        "导出完成", JOptionPane.INFORMATION_MESSAGE);
                } catch (InterruptedException ex) {
                    Thread.currentThread().interrupt();
                } catch (ExecutionException ex) {
                    Throwable cause = ex.getCause() == null ? ex : ex.getCause();
                    while (cause.getCause() != null
                            && (cause instanceof ExecutionException
                                || cause instanceof RuntimeException)) {
                        Throwable deeper = cause.getCause();
                        if (deeper == null) {
                            break;
                        }
                        cause = deeper;
                    }
                    JOptionPane.showMessageDialog(mainFrame,
                        "导出失败：" + cause.getMessage() + "\n\n"
                            + "目标格式要求：\n" + target.describeWriteOutputs(),
                        "导出错误", JOptionPane.ERROR_MESSAGE);
                    mainFrame.setStatusMessage("导出失败");
                    cause.printStackTrace();
                } catch (CancellationException ex) {
                    mainFrame.setStatusMessage("导出已取消");
                }
            }
        };
        worker.execute();
        progressDialog.setVisible(true);
    }
}
