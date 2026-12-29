package plotgenerator.ui;

import java.awt.BorderLayout;
import java.awt.Font;

import javax.swing.BorderFactory;
import javax.swing.JDialog;
import javax.swing.JLabel;
import javax.swing.JOptionPane;
import javax.swing.JPanel;
import javax.swing.JProgressBar;
import javax.swing.SwingUtilities;
import javax.swing.SwingWorker;

import plotgenerator.plugin.FeatureContext;
import plotgenerator.plugin.FeaturePlugin;
import plotgenerator.plugin.ProgressSink;

/**
 * 执行一个 {@link FeaturePlugin} 的 Swing 编排器（「工具 → 功能插件」菜单项的入口）。
 *
 * <p>它把框架的三条约定串起来：</p>
 * <ol>
 *   <li><b>界面线程</b>构造 {@link FeatureContext} 并调用 {@link FeaturePlugin#isAvailable}
 *       —— 不可用时向用户解释原因，不进入执行；</li>
 *   <li><b>工作线程</b>执行 {@link FeaturePlugin#execute}，期间通过
 *       {@link ProgressSink} 更新一个模态进度对话框的状态文字；</li>
 *   <li>执行结束后回到<b>界面线程</b>：成功时刷新编辑器视图；失败时弹出错误对话框
 *       （含异常类名与堆栈首行），并把异常信息写入标准错误。</li>
 * </ol>
 *
 * <p>功能插件本身完全不接触 Swing——所有界面交互都由本类与
 * {@code MainFrame} 代劳。{@link FeaturePlugin#execute} 抛出的任何异常
 * 都会被 {@link SwingWorker#done} 中的 {@code get()} 重新抛出并在此捕获。</p>
 *
 * @see FeaturePlugin
 * @see FeatureContext
 * @since 1.5.5
 */
public final class FeatureRunner {

    private FeatureRunner() {
    }

    /**
     * 执行一个功能插件。
     *
     * @param owner  主窗口（提供地块数据与输入收集器）
     * @param plugin 要执行的功能插件
     */
    public static void run(final MainFrame owner, final FeaturePlugin plugin) {
        if (owner == null || plugin == null) {
            return;
        }

        final JLabel stageLabel = new JLabel("正在执行「"
            + plugin.getDisplayName() + "」...");
        stageLabel.setFont(stageLabel.getFont().deriveFont(Font.BOLD, 13f));
        final JLabel statusLabel = new JLabel("正在初始化...");
        final JProgressBar progressBar = new JProgressBar();
        progressBar.setIndeterminate(true);
        progressBar.setString("执行中");
        progressBar.setStringPainted(true);
        progressBar.setPreferredSize(new java.awt.Dimension(380, 22));

        final JDialog progressDialog = new JDialog(owner,
            plugin.getDisplayName(), true);
        progressDialog.setDefaultCloseOperation(JDialog.DO_NOTHING_ON_CLOSE);

        JPanel content = new JPanel(new BorderLayout(8, 10));
        content.setBorder(BorderFactory.createEmptyBorder(14, 18, 14, 18));
        content.add(stageLabel, BorderLayout.NORTH);
        content.add(progressBar, BorderLayout.CENTER);
        content.add(statusLabel, BorderLayout.SOUTH);
        progressDialog.setContentPane(content);
        progressDialog.pack();
        progressDialog.setLocationRelativeTo(owner);

        final ProgressSink sink = new ProgressSink() {
            @Override
            public void setStatus(final String message) {
                SwingUtilities.invokeLater(() -> statusLabel.setText(message));
            }
        };

        final FeatureContext context = owner.createFeatureContext(sink);

        // 前置条件检查（界面线程，快且不抛异常——框架兜底）
        boolean available;
        try {
            available = plugin.isAvailable(context);
        } catch (Throwable t) {
            available = false;
            System.err.println("[feature] " + plugin.getId()
                + " 的 isAvailable 抛出异常: " + t);
        }
        if (!available) {
            JOptionPane.showMessageDialog(owner,
                "当前项目不满足该功能的运行条件：\n\n"
                    + plugin.getDescription(),
                plugin.getDisplayName() + " —— 无法执行",
                JOptionPane.INFORMATION_MESSAGE);
            return;
        }

        SwingWorker<Void, Void> worker = new SwingWorker<Void, Void>() {
            @Override
            protected Void doInBackground() throws Exception {
                plugin.execute(context);
                return null;
            }

            @Override
            protected void done() {
                progressDialog.dispose();
                try {
                    get();
                    // 成功：刷新编辑器视图，让地块增删改立即可见
                    SwingUtilities.invokeLater(owner::refreshEditorViews);
                } catch (Throwable t) {
                    // get() 抛出的 ExecutionException 已解包到 cause
                    Throwable cause = t.getCause() != null ? t.getCause() : t;
                    System.err.println("[feature] 执行「"
                        + plugin.getDisplayName() + "」失败: " + cause);
                    cause.printStackTrace(System.err);
                    JOptionPane.showMessageDialog(owner,
                        "执行「" + plugin.getDisplayName() + "」时出错：\n\n"
                            + cause.getClass().getSimpleName() + ": "
                            + cause.getMessage()
                            + "\n\n详细信息已写入控制台输出。",
                        plugin.getDisplayName() + " —— 执行失败",
                        JOptionPane.ERROR_MESSAGE);
                }
            }
        };
        worker.execute();
        progressDialog.setVisible(true); // 阻塞到 worker 的 done() 释放
    }
}
