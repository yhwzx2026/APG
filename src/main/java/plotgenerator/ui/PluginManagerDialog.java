package plotgenerator.ui;

import java.awt.BorderLayout;
import java.awt.Desktop;
import java.io.File;
import java.util.List;

import javax.swing.JButton;
import javax.swing.JDialog;
import javax.swing.JFileChooser;
import javax.swing.JLabel;
import javax.swing.JOptionPane;
import javax.swing.JPanel;
import javax.swing.JScrollPane;
import javax.swing.JTabbedPane;
import javax.swing.JTable;
import javax.swing.ListSelectionModel;
import javax.swing.filechooser.FileNameExtensionFilter;
import javax.swing.table.AbstractTableModel;

import plotgenerator.plugin.ConversionMode;
import plotgenerator.plugin.ConversionModeRegistry;
import plotgenerator.plugin.FeaturePlugin;
import plotgenerator.plugin.FeaturePluginRegistry;
import plotgenerator.plugin.MapFormatRegistry;
import plotgenerator.plugin.PluginDirectory;

/**
 * 插件管理对话框（工具菜单 → 插件管理）。
 *
 * <p>应用有三套插件 SPI，本对话框统一管理它们的启停与热插拔：</p>
 * <ul>
 *   <li><b>「转换模式」页</b>：旧版 {@link ConversionMode}（只读导入）。
 *       勾选「启用」控制欢迎页菜单中出现的转换模式；可热安装/卸载外部插件。</li>
 *   <li><b>「功能插件」页</b>：新版 {@link FeaturePlugin}（对当前项目执行操作）。
 *       勾选「启用」控制「工具 → 功能插件」子菜单中出现的条目；同样可热安装/卸载。</li>
 * </ul>
 *
 * <p>两页共用的操作：</p>
 * <ul>
 *   <li>从本地 jar 热安装（拷入插件目录，两种 SPI 同时尝试注册——
 *       一个 jar 可以同时提供多种 service）</li>
 *   <li>卸载外部插件（删除 jar 并从注册表移除；内置条目只能禁用）</li>
 *   <li>打开插件目录、打开插件开发文档</li>
 * </ul>
 */
public class PluginManagerDialog extends JDialog {

    private final ConversionModeRegistry modeRegistry;
    private final FeaturePluginRegistry featureRegistry;
    private final MapFormatRegistry formatRegistry;
    private final ModeTableModel tableModel;
    private final FeatureTableModel featureTableModel;

    private JTabbedPane tabbedPane;
    private JTable modeTable;
    private JTable featureTable;

    public PluginManagerDialog(MainFrame owner) {
        super(owner, "插件管理", true);
        this.modeRegistry = ConversionModeRegistry.getInstance();
        this.featureRegistry = FeaturePluginRegistry.getInstance();
        this.formatRegistry = MapFormatRegistry.getInstance();

        setLayout(new BorderLayout(10, 10));

        JLabel hintLabel = new JLabel(
            "勾选「启用」控制插件条目的显示：转换模式作用于欢迎页菜单，"
            + "功能插件作用于「工具 → 功能插件」子菜单；外部插件可热安装/卸载。");
        hintLabel.setBorder(javax.swing.BorderFactory.createEmptyBorder(8, 12, 0, 12));
        add(hintLabel, BorderLayout.NORTH);

        tabbedPane = new JTabbedPane();

        tableModel = new ModeTableModel();
        modeTable = new JTable(tableModel);
        modeTable.setSelectionMode(ListSelectionModel.SINGLE_SELECTION);
        tableModel.setColumnWidths(modeTable);
        tabbedPane.addTab("转换模式", new JScrollPane(modeTable));

        featureTableModel = new FeatureTableModel();
        featureTable = new JTable(featureTableModel);
        featureTable.setSelectionMode(ListSelectionModel.SINGLE_SELECTION);
        featureTableModel.setColumnWidths(featureTable);
        tabbedPane.addTab("功能插件", new JScrollPane(featureTable));

        add(tabbedPane, BorderLayout.CENTER);

        add(buildButtonPanel(), BorderLayout.SOUTH);

        setSize(640, 400);
        setLocationRelativeTo(owner);
    }

    private JPanel buildButtonPanel() {
        JPanel panel = new JPanel(new java.awt.FlowLayout(java.awt.FlowLayout.LEFT, 8, 8));

        JButton installButton = new JButton("安装插件...");
        installButton.addActionListener(e -> installPlugin());
        panel.add(installButton);

        JButton uninstallButton = new JButton("卸载选中");
        uninstallButton.addActionListener(e -> uninstallSelected());
        panel.add(uninstallButton);

        panel.add(new JLabel("  |  "));

        JButton openDirButton = new JButton("打开插件目录");
        openDirButton.addActionListener(e -> openPluginsDirectory());
        panel.add(openDirButton);

        JButton openDocsButton = new JButton("插件开发文档");
        openDocsButton.addActionListener(e -> openPluginDocs());
        panel.add(openDocsButton);

        panel.add(new JLabel("  |  "));

        JButton closeButton = new JButton("关闭");
        closeButton.addActionListener(e -> dispose());
        panel.add(closeButton);

        return panel;
    }

    /**
     * 热安装一个插件 jar：三套 SPI 各自尝试注册。
     * 一个 jar 可以同时提供 ConversionMode、MapFormat 与 FeaturePlugin。
     */
    private void installPlugin() {
        JFileChooser chooser = new JFileChooser();
        chooser.setDialogTitle("选择要安装的插件 jar");
        chooser.setFileFilter(new FileNameExtensionFilter(
            "插件 jar (*.jar)", "jar"));
        chooser.setAcceptAllFileFilterUsed(false);
        if (chooser.showOpenDialog(this) != JFileChooser.APPROVE_OPTION) {
            return;
        }
        File jar = chooser.getSelectedFile();

        String modeMessage = modeRegistry.installPlugin(jar);
        String formatMessage = formatRegistry.installPlugin(jar);
        String featureMessage = featureRegistry.installPlugin(jar);

        StringBuilder sb = new StringBuilder();
        sb.append("【转换模式】").append(modeMessage).append('\n');
        sb.append("【地块格式】").append(formatMessage).append('\n');
        sb.append("【功能插件】").append(featureMessage);
        boolean anySuccess = modeMessage.startsWith("安装成功")
            || formatMessage.startsWith("安装成功")
            || featureMessage.startsWith("安装成功");

        JOptionPane.showMessageDialog(this, sb.toString(), "安装结果",
            anySuccess ? JOptionPane.INFORMATION_MESSAGE
                : JOptionPane.WARNING_MESSAGE);
        tableModel.refresh();
        featureTableModel.refresh();
    }

    private void uninstallSelected() {
        if (tabbedPane.getSelectedIndex() == 1) {
            uninstallSelectedFeature();
        } else {
            uninstallSelectedMode();
        }
    }

    private void uninstallSelectedMode() {
        int row = modeTable.getSelectedRow();
        if (row < 0) {
            JOptionPane.showMessageDialog(this, "请先在列表中选中一个外部插件",
                "未选择", JOptionPane.INFORMATION_MESSAGE);
            return;
        }
        ConversionMode mode = tableModel.getModeAt(row);
        if (ConversionModeRegistry.SOURCE_BUILTIN.equals(
                modeRegistry.getSource(mode.getId()))) {
            JOptionPane.showMessageDialog(this, "内置模式不能卸载（可以禁用）",
                "不支持", JOptionPane.INFORMATION_MESSAGE);
            return;
        }
        int choice = JOptionPane.showConfirmDialog(this,
            "确定卸载「" + mode.getDisplayName() + "」吗？\n"
                + "这会删除插件 jar 并从本会话移除该模式。",
            "确认卸载", JOptionPane.YES_NO_OPTION);
        if (choice != JOptionPane.YES_OPTION) {
            return;
        }
        String message = modeRegistry.uninstallPlugin(mode.getId());
        JOptionPane.showMessageDialog(this, message, "卸载结果",
            JOptionPane.INFORMATION_MESSAGE);
        tableModel.refresh();
        featureTableModel.refresh();
    }

    private void uninstallSelectedFeature() {
        int row = featureTable.getSelectedRow();
        if (row < 0) {
            JOptionPane.showMessageDialog(this, "请先在列表中选中一个外部功能插件",
                "未选择", JOptionPane.INFORMATION_MESSAGE);
            return;
        }
        FeaturePlugin feature = featureTableModel.getFeatureAt(row);
        if (FeaturePluginRegistry.SOURCE_BUILTIN.equals(
                featureRegistry.getSource(feature.getId()))) {
            JOptionPane.showMessageDialog(this, "内置功能不能卸载（可以禁用）",
                "不支持", JOptionPane.INFORMATION_MESSAGE);
            return;
        }
        int choice = JOptionPane.showConfirmDialog(this,
            "确定卸载「" + feature.getDisplayName() + "」吗？\n"
                + "这会删除插件 jar 并从本会话移除该功能（「工具 → 功能插件」菜单随即不再显示）。",
            "确认卸载", JOptionPane.YES_NO_OPTION);
        if (choice != JOptionPane.YES_OPTION) {
            return;
        }
        String message = featureRegistry.uninstallPlugin(feature.getId());
        JOptionPane.showMessageDialog(this, message, "卸载结果",
            JOptionPane.INFORMATION_MESSAGE);
        tableModel.refresh();
        featureTableModel.refresh();
    }

    private void openPluginsDirectory() {
        File dir = PluginDirectory.ensurePluginRoot();
        if (dir == null) {
            JOptionPane.showMessageDialog(this, "无法确定或创建插件目录",
                "打开失败", JOptionPane.WARNING_MESSAGE);
            return;
        }
        openFile(dir);
    }

    private void openPluginDocs() {
        File home = applicationHome();
        File docs = home != null
            ? new File(home, "docs" + File.separator + "plugin-development.md")
            : null;
        if (docs == null || !docs.isFile()) {
            File cwdDocs = new File("docs" + File.separator
                + "plugin-development.md");
            if (cwdDocs.isFile()) {
                docs = cwdDocs;
            } else {
                JOptionPane.showMessageDialog(this,
                    "找不到插件开发文档（预期位置：docs/plugin-development.md）",
                    "打开失败", JOptionPane.WARNING_MESSAGE);
                return;
            }
        }
        openFile(docs);
    }

    private void openFile(File file) {
        try {
            if (Desktop.isDesktopSupported()
                    && Desktop.getDesktop().isSupported(Desktop.Action.OPEN)) {
                Desktop.getDesktop().open(file);
            } else {
                JOptionPane.showMessageDialog(this,
                    "当前平台不支持自动打开，请手动访问：\n" + file.getAbsolutePath(),
                    "无法打开", JOptionPane.INFORMATION_MESSAGE);
            }
        } catch (Exception ex) {
            JOptionPane.showMessageDialog(this,
                "打开失败: " + ex.getMessage() + "\n路径: " + file.getAbsolutePath(),
                "打开失败", JOptionPane.WARNING_MESSAGE);
        }
    }

    private File applicationHome() {
        try {
            java.security.CodeSource source = PluginManagerDialog.class
                .getProtectionDomain().getCodeSource();
            if (source == null || source.getLocation() == null) {
                return null;
            }
            return new File(source.getLocation().toURI()).getParentFile();
        } catch (Exception ex) {
            return null;
        }
    }

    /** 转换模式表模型：启用 / 显示名 / id / 来源。 */
    private final class ModeTableModel extends AbstractTableModel {

        private final String[] columnNames = {"启用", "模式名称", "模式 id", "来源"};

        private List<ConversionMode> modes = java.util.Collections.emptyList();

        private ModeTableModel() {
            refresh();
        }

        private void setColumnWidths(JTable table) {
            table.getColumnModel().getColumn(0).setPreferredWidth(50);
            table.getColumnModel().getColumn(1).setPreferredWidth(180);
            table.getColumnModel().getColumn(2).setPreferredWidth(100);
            table.getColumnModel().getColumn(3).setPreferredWidth(120);
        }

        private void refresh() {
            modes = modeRegistry.getModes();
            fireTableDataChanged();
        }

        @Override
        public int getRowCount() {
            return modes.size();
        }

        @Override
        public int getColumnCount() {
            return columnNames.length;
        }

        @Override
        public String getColumnName(int column) {
            return columnNames[column];
        }

        @Override
        public Class<?> getColumnClass(int columnIndex) {
            return columnIndex == 0 ? Boolean.class : String.class;
        }

        @Override
        public boolean isCellEditable(int rowIndex, int columnIndex) {
            return columnIndex == 0;
        }

        @Override
        public Object getValueAt(int rowIndex, int columnIndex) {
            ConversionMode mode = modes.get(rowIndex);
            switch (columnIndex) {
                case 0:
                    return !modeRegistry.isDisabled(mode.getId());
                case 1:
                    return mode.getDisplayName();
                case 2:
                    return mode.getId();
                case 3:
                    return modeRegistry.getSource(mode.getId());
                default:
                    return "";
            }
        }

        @Override
        public void setValueAt(Object aValue, int rowIndex, int columnIndex) {
            if (columnIndex != 0 || !(aValue instanceof Boolean)) {
                return;
            }
            ConversionMode mode = modes.get(rowIndex);
            modeRegistry.setDisabled(mode.getId(), !(Boolean) aValue);
            fireTableRowsUpdated(rowIndex, rowIndex);
        }

        private ConversionMode getModeAt(int rowIndex) {
            return modes.get(rowIndex);
        }
    }

    /** 功能插件表模型：启用 / 显示名 / id / 分类 / 来源。 */
    private final class FeatureTableModel extends AbstractTableModel {

        private final String[] columnNames = {"启用", "功能名称", "功能 id", "分类", "来源"};

        private List<FeaturePlugin> features = java.util.Collections.emptyList();

        private FeatureTableModel() {
            refresh();
        }

        private void setColumnWidths(JTable table) {
            table.getColumnModel().getColumn(0).setPreferredWidth(50);
            table.getColumnModel().getColumn(1).setPreferredWidth(180);
            table.getColumnModel().getColumn(2).setPreferredWidth(150);
            table.getColumnModel().getColumn(3).setPreferredWidth(90);
            table.getColumnModel().getColumn(4).setPreferredWidth(120);
        }

        private void refresh() {
            features = featureRegistry.getFeatures();
            fireTableDataChanged();
        }

        @Override
        public int getRowCount() {
            return features.size();
        }

        @Override
        public int getColumnCount() {
            return columnNames.length;
        }

        @Override
        public String getColumnName(int column) {
            return columnNames[column];
        }

        @Override
        public Class<?> getColumnClass(int columnIndex) {
            return columnIndex == 0 ? Boolean.class : String.class;
        }

        @Override
        public boolean isCellEditable(int rowIndex, int columnIndex) {
            return columnIndex == 0;
        }

        @Override
        public Object getValueAt(int rowIndex, int columnIndex) {
            FeaturePlugin feature = features.get(rowIndex);
            switch (columnIndex) {
                case 0:
                    return !featureRegistry.isDisabled(feature.getId());
                case 1:
                    return feature.getDisplayName();
                case 2:
                    return feature.getId();
                case 3:
                    return feature.getCategory();
                case 4:
                    return featureRegistry.getSource(feature.getId());
                default:
                    return "";
            }
        }

        @Override
        public void setValueAt(Object aValue, int rowIndex, int columnIndex) {
            if (columnIndex != 0 || !(aValue instanceof Boolean)) {
                return;
            }
            FeaturePlugin feature = features.get(rowIndex);
            featureRegistry.setDisabled(feature.getId(), !(Boolean) aValue);
            fireTableRowsUpdated(rowIndex, rowIndex);
        }

        private FeaturePlugin getFeatureAt(int rowIndex) {
            return features.get(rowIndex);
        }
    }
}
