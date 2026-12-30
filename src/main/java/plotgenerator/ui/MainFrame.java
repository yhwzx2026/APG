package plotgenerator.ui;

import java.awt.BorderLayout;
import java.awt.CardLayout;
import java.awt.Color;
import java.awt.Dimension;
import java.awt.Font;
import java.awt.event.ActionEvent;
import java.awt.event.KeyEvent;
import java.io.File;
import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.ExecutionException;

import javax.swing.JFileChooser;
import javax.swing.JFrame;
import javax.swing.JMenu;
import javax.swing.JMenuBar;
import javax.swing.JMenuItem;
import javax.swing.JOptionPane;
import javax.swing.JPanel;
import javax.swing.JProgressBar;
import javax.swing.JSplitPane;
import javax.swing.KeyStroke;
import javax.swing.SwingUtilities;
import javax.swing.SwingWorker;
import javax.swing.filechooser.FileNameExtensionFilter;

import plotgenerator.core.PlotManager;
import plotgenerator.importer.DXFImporter;
import plotgenerator.importer.IVectorImporter;
import plotgenerator.importer.ImportException;
import plotgenerator.importer.LineDrawingMapImporter;
import plotgenerator.importer.ParadoxMapImporter;
import plotgenerator.importer.SVGImporter;
import plotgenerator.importer.SvgLineDrawingImporter;
import plotgenerator.importer.VectorGraphicsData;
import plotgenerator.memory.MemoryMonitor;
import plotgenerator.persistence.AoHMapExporter;
import plotgenerator.recognizer.PlotRecognizer;
import plotgenerator.util.ConfigManager;

public class MainFrame extends JFrame {
    
    private static final long serialVersionUID = 1L;
    
    private static final String CARD_WELCOME = "welcome";
    private static final String CARD_EDITOR = "editor";
    
    private PlotManager plotManager;
    private PlotEditorPanel editorPanel;
    private PropertyPanel propertyPanel;
    private LayerTreePanel layerPanel;
    private StatusBar statusBar;
    private WelcomePanel welcomePanel;
    private JSplitPane mainSplit;
    private JPanel cardPanel;
    private CardLayout cardLayout;
    private boolean propertyPanelVisible = true;
    
    private String currentFilePath;
    private boolean hasUnsavedChanges;

    public MainFrame() {
        super("自动化地块生成器 v1.5.5");
        
        this.plotManager = new PlotManager();
        this.currentFilePath = null;
        this.hasUnsavedChanges = false;

        ConfigManager.getInstance().loadConfig();
        initializeUI();
        setupMenuBar();
        setupWindowListener();
        restoreWindowBounds();
        showWelcome();
    }

    private void initializeUI() {
        setLayout(new BorderLayout());
        
        welcomePanel = new WelcomePanel(this);
        editorPanel = new PlotEditorPanel(plotManager);
        propertyPanel = new PropertyPanel(plotManager, editorPanel);
        layerPanel = new LayerTreePanel(plotManager, editorPanel);
        statusBar = new StatusBar();
        
        JSplitPane leftSplit = new JSplitPane(JSplitPane.HORIZONTAL_SPLIT, layerPanel, editorPanel);
        leftSplit.setDividerLocation(200);
        leftSplit.setResizeWeight(0.2);
        leftSplit.setContinuousLayout(true);
        
        mainSplit = new JSplitPane(JSplitPane.HORIZONTAL_SPLIT, leftSplit, propertyPanel);
        mainSplit.setDividerLocation(getWidth() - 250);
        mainSplit.setResizeWeight(0.8);
        mainSplit.setContinuousLayout(true);
        
        cardLayout = new CardLayout();
        cardPanel = new JPanel(cardLayout);
        cardPanel.add(welcomePanel, CARD_WELCOME);
        cardPanel.add(mainSplit, CARD_EDITOR);
        
        add(cardPanel, BorderLayout.CENTER);
        add(statusBar, BorderLayout.SOUTH);
        
        editorPanel.addPropertyChangeListener("selectedPlot", evt -> {
            plotgenerator.core.PlotObject selected = editorPanel.getSelectedPlot();
            propertyPanel.updatePlot(selected);
            layerPanel.selectPlot(selected);
        });
        
        editorPanel.addPropertyChangeListener("selectedPlots", evt -> {
            @SuppressWarnings("unchecked")
            java.util.List<plotgenerator.core.PlotObject> selected = (java.util.List<plotgenerator.core.PlotObject>) evt.getNewValue();
            propertyPanel.updateSelectedPlots(selected);
        });
        
        editorPanel.addPropertyChangeListener("memoryUsage", evt -> {
            MemoryMonitor.MemoryStatus status = (MemoryMonitor.MemoryStatus) evt.getNewValue();
            statusBar.updateMemoryStatus(status);
        });
    }
    
    private void showWelcome() {
        cardLayout.show(cardPanel, CARD_WELCOME);
        welcomePanel.refreshRecentFiles();
    }
    
    private void showEditor() {
        cardLayout.show(cardPanel, CARD_EDITOR);
    }

    public void togglePropertyPanel() {
        propertyPanelVisible = !propertyPanelVisible;
        propertyPanel.setVisible(propertyPanelVisible);
        if (propertyPanelVisible) {
            mainSplit.setDividerLocation(getWidth() - 250);
        }
        mainSplit.setResizeWeight(0.8);
    }

    public void exportAoHMap() {
        exportPlots();
    }

    /**
     * 「导出为其他格式」—— 编辑器中当前地块的通用导出出口。
     *
     * <p>与 {@link #exportAoHMap()} 不同：本入口不绑定 AoH3，而是让用户
     * 从全部已注册的可写 {@link plotgenerator.plugin.MapFormat} 中选择目标，
     * 因此 P 社游戏、AoC2 等插件格式、GeoJSON/CSV、项目文件都能在此导出。
     * 填补了过去「除 AoH3 外其他格式（含插件格式）没有导出出口」的缺口。</p>
     */
    public void exportToOtherFormat() {
        ExportFormatDialog dialog = new ExportFormatDialog(this);
        dialog.setVisible(true);
    }

    /** 「地块格式转换」统一对话框：在任意两种地块格式之间互转。 */
    public void showFormatConversion() {
        FormatConversionDialog dialog = new FormatConversionDialog(this);
        dialog.setVisible(true);
    }

    public PlotManager getPlotManager() {
        return plotManager;
    }

    /** 仅刷新编辑器视图、图层树与属性面板，不切换卡片、不重置缩放。 */
    public void refreshEditorViews() {
        editorPanel.refreshView();
        layerPanel.refreshTree();
    }

    /**
     * 为功能插件（{@link plotgenerator.plugin.FeaturePlugin}）构造执行上下文。
     * 每次触发功能时新建一个，不跨调用复用。
     *
     * @param progressSink 执行期间的进度回调（由 {@code FeatureRunner} 提供并切回界面线程）
     */
    plotgenerator.plugin.FeatureContext createFeatureContext(
            plotgenerator.plugin.ProgressSink progressSink) {
        return new plotgenerator.plugin.FeatureContext.Builder()
            .plotManager(plotManager)
            .ownerWindow(this)
            .inputCollector(new plotgenerator.plugin.SwingInputCollector(this))
            .progressSink(progressSink != null ? progressSink
                : statusLabel -> { })
            .currentProjectFile(currentFilePath == null
                ? null : new File(currentFilePath))
            .projectName(plotManager.getProjectName())
            .editorRefresher(() -> SwingUtilities.invokeLater(
                this::refreshEditorViews))
            .unsavedMarker(() -> SwingUtilities.invokeLater(
                () -> setHasUnsavedChanges(true)))
            .infoReporter((title, message) -> SwingUtilities.invokeLater(
                () -> JOptionPane.showMessageDialog(this, message, title,
                    JOptionPane.INFORMATION_MESSAGE)))
            .errorReporter((title, message) -> SwingUtilities.invokeLater(
                () -> JOptionPane.showMessageDialog(this, message, title,
                    JOptionPane.ERROR_MESSAGE)))
            .build();
    }

    /** 导入/转换完成后刷新编辑器视图与状态栏。 */
    public void refreshEditorAfterLoad(int plotCount, String statusMessage) {
        showEditor();
        editorPanel.refreshView();
        layerPanel.refreshTree();
        if (plotCount > 0) {
            editorPanel.fitToView();
        }
        if (statusMessage != null) {
            statusBar.setMessage(statusMessage);
        }
        setHasUnsavedChanges(true);
    }

    /** 设置底部状态栏的瞬时提示信息（供对话框等外部入口使用）。 */
    public void setStatusMessage(String message) {
        statusBar.setMessage(message);
    }

    public void showFindDialog() {
        if (plotManager.getPlotCount() == 0) {
            JOptionPane.showMessageDialog(
                this,
                "当前项目没有可查找的地块。",
                "查找与定位",
                JOptionPane.INFORMATION_MESSAGE);
            return;
        }

        String query = JOptionPane.showInputDialog(
            this,
            "输入地块ID、名称或源数据标识：",
            "查找与定位",
            JOptionPane.QUESTION_MESSAGE);
        if (query == null || query.trim().isEmpty()) {
            return;
        }

        String normalized =
            query.trim().toLowerCase(java.util.Locale.ROOT);
        Integer requestedId = null;
        try {
            requestedId = Integer.valueOf(query.trim());
        } catch (NumberFormatException ignored) {
            // Text lookup continues below.
        }

        List<plotgenerator.core.PlotObject> matches =
            new ArrayList<>();
        for (plotgenerator.core.PlotObject plot :
                plotManager.getAllPlots()) {
            boolean matchesId =
                requestedId != null && plot.getId() == requestedId;
            String name = plot.getName() == null ? "" : plot.getName();
            boolean matchesName =
                name.toLowerCase(java.util.Locale.ROOT)
                    .contains(normalized);
            boolean matchesProperty = false;
            for (Object value : plot.getProperties().values()) {
                if (value != null
                        && value.toString()
                            .toLowerCase(java.util.Locale.ROOT)
                            .contains(normalized)) {
                    matchesProperty = true;
                    break;
                }
            }
            if (matchesId || matchesName || matchesProperty) {
                matches.add(plot);
            }
        }
        matches.sort(java.util.Comparator.comparingInt(
            plotgenerator.core.PlotObject::getId));

        if (matches.isEmpty()) {
            JOptionPane.showMessageDialog(
                this,
                "没有找到匹配“" + query.trim() + "”的地块。",
                "查找与定位",
                JOptionPane.INFORMATION_MESSAGE);
            return;
        }

        plotgenerator.core.PlotObject selected = matches.get(0);
        showEditor();
        editorPanel.focusOnPlot(selected);
        layerPanel.selectPlot(selected);
        statusBar.setMessage(
            matches.size() == 1
                ? "已定位地块 " + selected.getId()
                : "找到 " + matches.size()
                    + " 个匹配项，已定位第一个地块 "
                    + selected.getId());
    }

    public void showAccountDialog() {
        ConfigManager config = ConfigManager.getInstance();
        String message = "当前版本使用本地工作区，不需要登录账户。\n\n"
            + "项目和导出数据只保存在本机。\n"
            + "配置文件: " + config.getConfigPath() + "\n"
            + "Java最大内存: "
            + Math.round(Runtime.getRuntime().maxMemory()
                / (1024.0 * 1024.0))
            + " MB";
        JOptionPane.showMessageDialog(
            this,
            message,
            "账户与本地工作区",
            JOptionPane.INFORMATION_MESSAGE);
    }

    public void showMoreActions(java.awt.Component anchor) {
        javax.swing.JPopupMenu popup = new javax.swing.JPopupMenu();
        JMenuItem openItem = new JMenuItem("打开项目...");
        openItem.addActionListener(e -> openProject());
        popup.add(openItem);

        JMenuItem importItem = new JMenuItem("导入矢量图...");
        importItem.addActionListener(e -> importVectorGraphics());
        popup.add(importItem);

        JMenuItem exportItem = new JMenuItem("导出AoH3地图...");
        exportItem.addActionListener(e -> exportAoHMap());
        popup.add(exportItem);

        JMenuItem exportToAnyFormatItem = new JMenuItem("导出为其他格式...");
        exportToAnyFormatItem.setToolTipText(
            "把当前地块导出为任意已注册的可写格式（含插件提供的格式）");
        exportToAnyFormatItem.addActionListener(e -> exportToOtherFormat());
        popup.add(exportToAnyFormatItem);
        popup.addSeparator();

        JMenuItem settingsItem = new JMenuItem("设置...");
        settingsItem.addActionListener(e -> showSettingsDialog());
        popup.add(settingsItem);

        JMenuItem memoryItem = new JMenuItem("内存状态");
        memoryItem.addActionListener(e -> showMemoryStatus());
        popup.add(memoryItem);
        popup.show(anchor, 0, anchor.getHeight());
    }

    public void showSettingsDialog() {
        ConfigManager config = ConfigManager.getInstance();
        javax.swing.JDialog dialog =
            new javax.swing.JDialog(this, "设置", true);
        dialog.setLayout(new BorderLayout(12, 12));

        javax.swing.JPanel columns = new javax.swing.JPanel(
            new java.awt.GridLayout(1, 2, 18, 0));
        columns.setBorder(
            javax.swing.BorderFactory.createEmptyBorder(
                16, 18, 4, 18));

        javax.swing.JPanel recognitionPanel =
            createSettingsSection("识别与显示");
        java.awt.GridBagConstraints left =
            createSettingsConstraints();

        javax.swing.JSpinner recognitionTolerance =
            new javax.swing.JSpinner(
                new javax.swing.SpinnerNumberModel(
                    config.getDouble(
                        ConfigManager.KEY_RECOGNITION_TOLERANCE,
                        1.0),
                    0.1, 20.0, 0.1));
        addSettingsRow(
            recognitionPanel,
            left,
            0,
            "闭合识别容差",
            recognitionTolerance);

        javax.swing.JSpinner simplificationTolerance =
            new javax.swing.JSpinner(
                new javax.swing.SpinnerNumberModel(
                    config.getDouble(
                        ConfigManager.KEY_SIMPLIFICATION_TOLERANCE,
                        0.5),
                    0.0, 20.0, 0.1));
        addSettingsRow(
            recognitionPanel,
            left,
            1,
            "矢量导入简化容差",
            simplificationTolerance);

        javax.swing.JCheckBox gridEnabled =
            new javax.swing.JCheckBox(
                "显示编辑网格",
                config.getBoolean(
                    ConfigManager.KEY_GRID_ENABLED, true));
        left.gridx = 0;
        left.gridy = 2;
        left.gridwidth = 2;
        recognitionPanel.add(gridEnabled, left);

        javax.swing.JSpinner gridSize =
            new javax.swing.JSpinner(
                new javax.swing.SpinnerNumberModel(
                    config.getInt(ConfigManager.KEY_GRID_SIZE, 10),
                    2, 200, 1));
        addSettingsRow(
            recognitionPanel, left, 3, "网格间距", gridSize);

        javax.swing.JPanel memoryPanel =
            createSettingsSection("内存监控");
        java.awt.GridBagConstraints right =
            createSettingsConstraints();

        javax.swing.JSpinner warningPercent =
            new javax.swing.JSpinner(
                new javax.swing.SpinnerNumberModel(
                    (int) Math.round(
                        config.getDouble(
                            ConfigManager.KEY_MEMORY_THRESHOLD_WARNING,
                            0.6) * 100.0),
                    10, 95, 1));
        addSettingsRow(
            memoryPanel, right, 0, "警告阈值 (%)", warningPercent);

        javax.swing.JSpinner criticalPercent =
            new javax.swing.JSpinner(
                new javax.swing.SpinnerNumberModel(
                    (int) Math.round(
                        config.getDouble(
                            ConfigManager.KEY_MEMORY_THRESHOLD_CRITICAL,
                            0.8) * 100.0),
                    20, 99, 1));
        addSettingsRow(
            memoryPanel, right, 1, "危险阈值 (%)", criticalPercent);

        right.gridx = 0;
        right.gridy = 2;
        right.gridwidth = 2;
        right.weighty = 1.0;
        right.anchor = java.awt.GridBagConstraints.NORTHWEST;
        memoryPanel.add(
            new javax.swing.JLabel(
                "<html><div style='width:265px'>"
                    + "阈值按JVM可用最大内存计算。保存后立即更新"
                    + "编辑网格和内存监控；识别参数会用于之后新建的"
                    + "导入任务。</div></html>"),
            right);

        columns.add(recognitionPanel);
        columns.add(memoryPanel);
        dialog.add(columns, BorderLayout.CENTER);

        javax.swing.JPanel buttons =
            new javax.swing.JPanel(
                new java.awt.FlowLayout(
                    java.awt.FlowLayout.RIGHT, 8, 8));
        javax.swing.JButton resetButton =
            new javax.swing.JButton("恢复默认");
        javax.swing.JButton cancelButton =
            new javax.swing.JButton("取消");
        javax.swing.JButton saveButton =
            new javax.swing.JButton("保存");
        buttons.add(resetButton);
        buttons.add(cancelButton);
        buttons.add(saveButton);
        dialog.add(buttons, BorderLayout.SOUTH);

        resetButton.addActionListener(e -> {
            recognitionTolerance.setValue(1.0);
            simplificationTolerance.setValue(0.5);
            gridEnabled.setSelected(true);
            gridSize.setValue(10);
            warningPercent.setValue(60);
            criticalPercent.setValue(80);
        });
        cancelButton.addActionListener(e -> dialog.dispose());
        saveButton.addActionListener(e -> {
            int warning = (Integer) warningPercent.getValue();
            int critical = (Integer) criticalPercent.getValue();
            if (warning >= critical) {
                JOptionPane.showMessageDialog(
                    dialog,
                    "内存警告阈值必须低于危险阈值。",
                    "设置无效",
                    JOptionPane.ERROR_MESSAGE);
                return;
            }

            config.set(
                ConfigManager.KEY_RECOGNITION_TOLERANCE,
                ((Number) recognitionTolerance.getValue())
                    .doubleValue());
            config.set(
                ConfigManager.KEY_SIMPLIFICATION_TOLERANCE,
                ((Number) simplificationTolerance.getValue())
                    .doubleValue());
            config.set(
                ConfigManager.KEY_GRID_ENABLED,
                gridEnabled.isSelected());
            config.set(
                ConfigManager.KEY_GRID_SIZE,
                ((Number) gridSize.getValue()).intValue());
            config.set(
                ConfigManager.KEY_MEMORY_THRESHOLD_WARNING,
                warning / 100.0);
            config.set(
                ConfigManager.KEY_MEMORY_THRESHOLD_CRITICAL,
                critical / 100.0);
            config.saveConfig();
            editorPanel.reloadDisplaySettings();
            MemoryMonitor.getInstance().reloadFromConfig();
            statusBar.setMessage("设置已保存并应用");
            dialog.dispose();
        });

        dialog.getRootPane().setDefaultButton(saveButton);
        dialog.setSize(700, 365);
        dialog.setResizable(false);
        dialog.setLocationRelativeTo(this);
        dialog.setVisible(true);
    }

    private javax.swing.JPanel createSettingsSection(String title) {
        javax.swing.JPanel panel =
            new javax.swing.JPanel(new java.awt.GridBagLayout());
        panel.setBorder(
            javax.swing.BorderFactory.createTitledBorder(title));
        return panel;
    }

    private java.awt.GridBagConstraints createSettingsConstraints() {
        java.awt.GridBagConstraints gbc =
            new java.awt.GridBagConstraints();
        gbc.insets = new java.awt.Insets(7, 8, 7, 8);
        gbc.anchor = java.awt.GridBagConstraints.WEST;
        gbc.fill = java.awt.GridBagConstraints.HORIZONTAL;
        return gbc;
    }

    private void addSettingsRow(
            javax.swing.JPanel panel,
            java.awt.GridBagConstraints gbc,
            int row,
            String label,
            java.awt.Component editor) {
        gbc.gridx = 0;
        gbc.gridy = row;
        gbc.gridwidth = 1;
        gbc.weightx = 0.0;
        panel.add(new javax.swing.JLabel(label), gbc);

        gbc.gridx = 1;
        gbc.weightx = 1.0;
        panel.add(editor, gbc);
    }

    private void setupMenuBar() {
        JMenuBar menuBar = new JMenuBar();
        
        JMenu fileMenu = createFileMenu();
        JMenu editMenu = createEditMenu();
        JMenu viewMenu = createViewMenu();
        JMenu toolsMenu = createToolsMenu();
        JMenu helpMenu = createHelpMenu();
        
        menuBar.add(fileMenu);
        menuBar.add(editMenu);
        menuBar.add(viewMenu);
        menuBar.add(toolsMenu);
        menuBar.add(helpMenu);
        
        setJMenuBar(menuBar);
    }

    private JMenu createFileMenu() {
        JMenu menu = new JMenu("文件(F)");
        menu.setMnemonic(KeyEvent.VK_F);
        
        JMenuItem importItem = new JMenuItem("导入矢量图(I)...");
        importItem.setMnemonic(KeyEvent.VK_I);
        importItem.setAccelerator(KeyStroke.getKeyStroke(KeyEvent.VK_I, ActionEvent.CTRL_MASK));
        importItem.addActionListener(e -> importVectorGraphics());
        menu.add(importItem);
        
        JMenuItem openItem = new JMenuItem("打开项目(O)...");
        openItem.setMnemonic(KeyEvent.VK_O);
        openItem.setAccelerator(KeyStroke.getKeyStroke(KeyEvent.VK_O, ActionEvent.CTRL_MASK));
        openItem.addActionListener(e -> openProject());
        menu.add(openItem);
        
        JMenuItem saveItem = new JMenuItem("保存项目(S)");
        saveItem.setMnemonic(KeyEvent.VK_S);
        saveItem.setAccelerator(KeyStroke.getKeyStroke(KeyEvent.VK_S, ActionEvent.CTRL_MASK));
        saveItem.addActionListener(e -> saveProject());
        menu.add(saveItem);
        
        JMenuItem saveAsItem = new JMenuItem("另存为(A)...");
        saveAsItem.setMnemonic(KeyEvent.VK_A);
        saveAsItem.addActionListener(e -> saveProjectAs());
        menu.add(saveAsItem);
        
        menu.addSeparator();
        
        JMenu exportMenu = new JMenu("导出AoH数据(E)");
        exportMenu.setMnemonic(KeyEvent.VK_E);
        
        JMenuItem exportConfigItem = new JMenuItem("导出Config配置文件(C)...");
        exportConfigItem.setMnemonic(KeyEvent.VK_C);
        exportConfigItem.addActionListener(e -> exportConfigFiles());
        exportMenu.add(exportConfigItem);
        
        JMenuItem exportPlotDataItem = new JMenuItem("导出地块数据(P)...");
        exportPlotDataItem.setMnemonic(KeyEvent.VK_P);
        exportPlotDataItem.addActionListener(e -> exportPlotData());
        exportMenu.add(exportPlotDataItem);
        
        JMenuItem exportOtherItem = new JMenuItem("导出其他数据(O)...");
        exportOtherItem.setMnemonic(KeyEvent.VK_O);
        exportOtherItem.addActionListener(e -> exportOtherData());
        exportMenu.add(exportOtherItem);
        
        exportMenu.addSeparator();
        
        JMenuItem exportAllItem = new JMenuItem("导出全部(A)...");
        exportAllItem.setMnemonic(KeyEvent.VK_A);
        exportAllItem.addActionListener(e -> exportPlots());
        exportMenu.add(exportAllItem);

        menu.add(exportMenu);

        // 通用导出出口：当前地块 → 任意已注册的可写格式（含插件格式）。
        // 与上面的「导出AoH数据」互补：除 AoH3 外的其他格式在此导出。
        JMenuItem exportToAnyFormatItem = new JMenuItem("导出为其他格式...");
        exportToAnyFormatItem.setToolTipText(
            "把当前地块导出为任意已注册的可写格式（含插件提供的格式）");
        exportToAnyFormatItem.addActionListener(e -> exportToOtherFormat());
        menu.add(exportToAnyFormatItem);

        menu.addSeparator();
        
        JMenuItem exitItem = new JMenuItem("退出(X)");
        exitItem.setMnemonic(KeyEvent.VK_X);
        exitItem.addActionListener(e -> exitApplication());
        menu.add(exitItem);
        
        return menu;
    }

    private JMenu createEditMenu() {
        JMenu menu = new JMenu("编辑(E)");
        menu.setMnemonic(KeyEvent.VK_E);
        
        JMenuItem undoItem = new JMenuItem("撤销(U)");
        undoItem.setMnemonic(KeyEvent.VK_U);
        undoItem.setAccelerator(KeyStroke.getKeyStroke(KeyEvent.VK_Z, ActionEvent.CTRL_MASK));
        undoItem.addActionListener(e -> undo());
        menu.add(undoItem);
        
        JMenuItem redoItem = new JMenuItem("重做(R)");
        redoItem.setMnemonic(KeyEvent.VK_R);
        redoItem.setAccelerator(KeyStroke.getKeyStroke(KeyEvent.VK_Y, ActionEvent.CTRL_MASK));
        redoItem.addActionListener(e -> redo());
        menu.add(redoItem);
        
        menu.addSeparator();
        
        JMenuItem deleteItem = new JMenuItem("删除选中地块(D)");
        deleteItem.setMnemonic(KeyEvent.VK_D);
        deleteItem.setAccelerator(KeyStroke.getKeyStroke(KeyEvent.VK_DELETE, 0));
        deleteItem.addActionListener(e -> deleteSelectedPlot());
        menu.add(deleteItem);
        
        JMenuItem selectAllItem = new JMenuItem("全选(A)");
        selectAllItem.setMnemonic(KeyEvent.VK_A);
        selectAllItem.setAccelerator(KeyStroke.getKeyStroke(KeyEvent.VK_A, ActionEvent.CTRL_MASK));
        selectAllItem.addActionListener(e -> selectAllPlots());
        menu.add(selectAllItem);
        
        return menu;
    }

    private JMenu createViewMenu() {
        JMenu menu = new JMenu("视图(V)");
        menu.setMnemonic(KeyEvent.VK_V);
        
        JMenuItem zoomInItem = new JMenuItem("放大(+)");
        zoomInItem.setAccelerator(KeyStroke.getKeyStroke(KeyEvent.VK_PLUS, 0));
        zoomInItem.addActionListener(e -> editorPanel.zoomIn());
        menu.add(zoomInItem);
        
        JMenuItem zoomOutItem = new JMenuItem("缩小(-)");
        zoomOutItem.setAccelerator(KeyStroke.getKeyStroke(KeyEvent.VK_MINUS, 0));
        zoomOutItem.addActionListener(e -> editorPanel.zoomOut());
        menu.add(zoomOutItem);
        
        JMenuItem fitViewItem = new JMenuItem("适应窗口(F)");
        fitViewItem.setMnemonic(KeyEvent.VK_F);
        fitViewItem.addActionListener(e -> editorPanel.fitToView());
        menu.add(fitViewItem);
        
        menu.addSeparator();
        
        JMenuItem toggleGridItem = new JMenuItem("显示/隐藏网格(G)");
        toggleGridItem.setMnemonic(KeyEvent.VK_G);
        toggleGridItem.addActionListener(e -> editorPanel.toggleGrid());
        menu.add(toggleGridItem);
        
        menu.addSeparator();
        
        JMenuItem togglePropertyPanelItem = new JMenuItem("显示/隐藏属性面板(P)");
        togglePropertyPanelItem.setMnemonic(KeyEvent.VK_P);
        togglePropertyPanelItem.addActionListener(e -> togglePropertyPanel());
        menu.add(togglePropertyPanelItem);
        
        return menu;
    }

    private JMenu createToolsMenu() {
        JMenu menu = new JMenu("工具(T)");
        menu.setMnemonic(KeyEvent.VK_T);
        
        JMenuItem recognizeItem = new JMenuItem("自动识别地块(R)");
        recognizeItem.setMnemonic(KeyEvent.VK_R);
        recognizeItem.addActionListener(e -> recognizePlots());
        menu.add(recognizeItem);
        
        JMenuItem calcNeighborsItem = new JMenuItem("计算邻接关系(N)");
        calcNeighborsItem.setMnemonic(KeyEvent.VK_N);
        calcNeighborsItem.addActionListener(e -> calculateNeighbors());
        menu.add(calcNeighborsItem);

        JMenu featurePluginMenu = createFeaturePluginMenu();
        if (featurePluginMenu != null) {
            menu.addSeparator();
            menu.add(featurePluginMenu);
        }

        menu.addSeparator();
        
        JMenuItem memoryItem = new JMenuItem("内存状态(M)");
        memoryItem.setMnemonic(KeyEvent.VK_M);
        memoryItem.addActionListener(e -> showMemoryStatus());
        menu.add(memoryItem);

        JMenuItem convertFormatItem = new JMenuItem("地块格式转换(F)...");
        convertFormatItem.setMnemonic(KeyEvent.VK_F);
        convertFormatItem.addActionListener(e -> showFormatConversion());
        menu.add(convertFormatItem);

        JMenuItem pluginManagerItem = new JMenuItem("插件管理(P)...");
        pluginManagerItem.setMnemonic(KeyEvent.VK_P);
        pluginManagerItem.addActionListener(e -> showPluginManager());
        menu.add(pluginManagerItem);

        JMenuItem settingsItem = new JMenuItem("设置(S)...");
        settingsItem.setMnemonic(KeyEvent.VK_S);
        settingsItem.addActionListener(e -> showSettingsDialog());
        menu.add(settingsItem);
        
        return menu;
    }

    /**
     * 「工具 → 功能插件」子菜单：按分类分组列出全部已启用的
     * {@link plotgenerator.plugin.FeaturePlugin}。
     *
     * <p>条目在<b>菜单每次展开时</b>重建（{@link javax.swing.event.MenuListener}），
     * 因此新建/打开项目、或插件启停状态变化后立即生效；{@link
     * FeaturePlugin#isAvailable} 不满足的条目显示为禁用，并把原因放入工具提示。</p>
     *
     * @return 子菜单；没有任何已启用功能时返回 {@code null}（菜单中不出现该项）
     */
    private JMenu createFeaturePluginMenu() {
        final JMenu menu = new JMenu("功能插件(G)");
        menu.setMnemonic(KeyEvent.VK_G);
        menu.setToolTipText("由插件提供的地块操作功能（可在插件管理中启停）");

        menu.addMenuListener(new javax.swing.event.MenuListener() {
            @Override
            public void menuSelected(javax.swing.event.MenuEvent e) {
                populateFeaturePluginMenu(menu);
            }

            @Override
            public void menuDeselected(javax.swing.event.MenuEvent e) {
                // 无需处理
            }

            @Override
            public void menuCanceled(javax.swing.event.MenuEvent e) {
                // 无需处理
            }
        });
        populateFeaturePluginMenu(menu);
        return menu;
    }

    private void populateFeaturePluginMenu(JMenu menu) {
        menu.removeAll();

        java.util.Map<String, java.util.List<plotgenerator.plugin.FeaturePlugin>>
            grouped = plotgenerator.plugin.FeaturePluginRegistry.getInstance()
                .getEnabledFeaturesByCategory();
        if (grouped.isEmpty()) {
            JMenuItem emptyItem = new JMenuItem("（没有可用的功能插件）");
            emptyItem.setEnabled(false);
            menu.add(emptyItem);
            return;
        }

        plotgenerator.plugin.FeatureContext context =
            createFeatureContext(progressMessage -> { });

        boolean firstGroup = true;
        for (java.util.Map.Entry<String,
                java.util.List<plotgenerator.plugin.FeaturePlugin>> group
                : grouped.entrySet()) {
            if (!firstGroup) {
                menu.addSeparator();
            }
            firstGroup = false;
            JMenuItem groupHeader = new JMenuItem(group.getKey());
            groupHeader.setEnabled(false);
            groupHeader.setFont(groupHeader.getFont().deriveFont(Font.BOLD));
            menu.add(groupHeader);

            for (plotgenerator.plugin.FeaturePlugin feature : group.getValue()) {
                JMenuItem item = new JMenuItem(feature.getDisplayName());
                boolean available;
                try {
                    available = feature.isAvailable(context);
                } catch (Throwable t) {
                    available = false;
                    System.err.println("[feature] " + feature.getId()
                        + " 的 isAvailable 抛出异常: " + t);
                }
                item.setEnabled(available);
                item.setToolTipText(buildFeatureTooltip(feature, available));
                item.addActionListener(e -> FeatureRunner.run(this, feature));
                menu.add(item);
            }
        }
    }

    private static String buildFeatureTooltip(
            plotgenerator.plugin.FeaturePlugin feature, boolean available) {
        String description = feature.getDescription();
        if (available) {
            return description;
        }
        return "（当前项目不满足运行条件）\n" + description;
    }

    private JMenu createHelpMenu() {
        JMenu menu = new JMenu("帮助(H)");
        menu.setMnemonic(KeyEvent.VK_H);
        
        JMenuItem aboutItem = new JMenuItem("关于(A)");
        aboutItem.setMnemonic(KeyEvent.VK_A);
        aboutItem.addActionListener(e -> showAboutDialog());
        menu.add(aboutItem);
        
        return menu;
    }

    private void setupWindowListener() {
        setDefaultCloseOperation(DO_NOTHING_ON_CLOSE);
        addWindowListener(new java.awt.event.WindowAdapter() {
            @Override
            public void windowClosing(java.awt.event.WindowEvent e) {
                exitApplication();
            }
        });
    }

    public void importVectorGraphics() {
        JFileChooser chooser = new JFileChooser();
        FileNameExtensionFilter svgFilter = new FileNameExtensionFilter("SVG文件 (*.svg)", "svg");
        FileNameExtensionFilter dxfFilter = new FileNameExtensionFilter("DXF文件 (*.dxf)", "dxf");
        FileNameExtensionFilter allFilter =
            new FileNameExtensionFilter(
                "所有支持格式 (*.svg, *.dxf, *.png)",
                "svg", "dxf", "png");
        
        FileNameExtensionFilter pngFilter =
            new FileNameExtensionFilter("PNG line drawing (*.png)", "png");
        chooser.addChoosableFileFilter(svgFilter);
        chooser.addChoosableFileFilter(dxfFilter);
        chooser.addChoosableFileFilter(pngFilter);
        chooser.addChoosableFileFilter(allFilter);
        chooser.setFileFilter(allFilter);
        
        int result = chooser.showOpenDialog(this);
        if (result != JFileChooser.APPROVE_OPTION) {
            return;
        }
        
        File file = chooser.getSelectedFile();
        String extension = getFileExtension(file).toLowerCase();
        if ("png".equals(extension)) {
            importLineDrawing(file);
            return;
        }
        if ("svg".equals(extension)) {
            Object[] svgModes = {
                "SVG线稿转换（推荐）",
                "闭合矢量地块导入",
                "取消"
            };
            int svgMode = JOptionPane.showOptionDialog(
                this,
                "请选择 SVG 的用途。线稿转换会把可见线条作为地块边界，"
                    + "不会把粗线轮廓识别为地块。",
                "SVG导入模式",
                JOptionPane.DEFAULT_OPTION,
                JOptionPane.QUESTION_MESSAGE,
                null,
                svgModes,
                svgModes[0]);
            if (svgMode == 0) {
                importLineDrawing(file);
                return;
            }
            if (svgMode != 1) return;
        }
        
        IVectorImporter importer;
        if ("svg".equals(extension)) {
            importer = new SVGImporter();
        } else if ("dxf".equals(extension)) {
            importer = new DXFImporter();
        } else {
            JOptionPane.showMessageDialog(this, "不支持的文件格式", "错误", JOptionPane.ERROR_MESSAGE);
            return;
        }
        
        try {
            statusBar.setMessage("正在导入文件...");
            
            VectorGraphicsData data = importer.importFile(file);
            
            statusBar.setMessage("正在识别地块...");
            
            PlotRecognizer recognizer = new PlotRecognizer();
            PlotRecognizer.RecognitionResult recognitionResult = recognizer.recognizeWithConfidence(data);
            
            if (recognitionResult.isSuccess()) {
                plotManager.clear();
                for (plotgenerator.core.PlotObject plot : recognitionResult.getPlots()) {
                    plotManager.addPlot(plot);
                }
                
                showEditor();
                editorPanel.refreshView();
                layerPanel.refreshTree();
                
                if (plotManager.getPlotCount() > 0) {
                    editorPanel.fitToView();
                }
                
                String message = String.format("导入成功！\n总路径数: %d\n识别地块数: %d\n准确率: %.1f%%",
                        recognitionResult.getTotalPaths(),
                        recognitionResult.getRecognizedPaths(),
                        recognitionResult.getAccuracy() * 100);
                
                JOptionPane.showMessageDialog(this, message, "导入完成", JOptionPane.INFORMATION_MESSAGE);
                statusBar.setMessage(String.format("已加载 %d 个地块", plotManager.getPlotCount()));
            }
            
        } catch (ImportException ex) {
            JOptionPane.showMessageDialog(this, "导入失败: " + ex.getMessage(), "错误", JOptionPane.ERROR_MESSAGE);
            statusBar.setMessage("导入失败");
        }
    }
    
    private void importLineDrawing(File file) {
        boolean svgLineDrawing =
            "svg".equalsIgnoreCase(getFileExtension(file));
        String formatName = svgLineDrawing ? "SVG" : "PNG";
        javax.swing.JSlider thresholdSlider =
            new javax.swing.JSlider(0, 220, 96);
        thresholdSlider.setMajorTickSpacing(50);
        thresholdSlider.setMinorTickSpacing(10);
        thresholdSlider.setPaintTicks(true);
        thresholdSlider.setPaintLabels(true);
        javax.swing.JSpinner minRegionSpinner =
            new javax.swing.JSpinner(
                new javax.swing.SpinnerNumberModel(8, 1, 100000, 1));
        javax.swing.JSlider detailSlider =
            new javax.swing.JSlider(1, 50, 10);
        detailSlider.setMajorTickSpacing(10);
        detailSlider.setMinorTickSpacing(1);
        detailSlider.setPaintTicks(true);
        detailSlider.setPaintLabels(true);
        javax.swing.JSlider smoothSlider =
            new javax.swing.JSlider(1, 20, 2);
        smoothSlider.setMajorTickSpacing(5);
        smoothSlider.setMinorTickSpacing(1);
        smoothSlider.setPaintTicks(true);
        smoothSlider.setPaintLabels(true);

        JPanel settings = new JPanel(
            new java.awt.GridLayout(0, 1, 6, 4));
        settings.add(new javax.swing.JLabel(
            svgLineDrawing
                ? "Black-line threshold (higher accepts lighter gray lines)"
                : "Base black-line threshold (PNG gray layers adapt automatically)"));
        settings.add(thresholdSlider);
        settings.add(new javax.swing.JLabel(
            "Merge regions smaller than this pixel count"));
        settings.add(minRegionSpinner);
        settings.add(new javax.swing.JLabel(
            "Boundary sampling/detail (lower keeps more vertices)"));
        settings.add(detailSlider);
        settings.add(new javax.swing.JLabel(
            "Shared-boundary simplification (default 0.9 px)"));
        settings.add(smoothSlider);

        int choice = JOptionPane.showConfirmDialog(
            this,
            settings,
            formatName + " line drawing conversion",
            JOptionPane.OK_CANCEL_OPTION,
            JOptionPane.PLAIN_MESSAGE);
        if (choice != JOptionPane.OK_OPTION) return;

        int blackThreshold = thresholdSlider.getValue();
        int minRegionSize = (Integer) minRegionSpinner.getValue();
        double simplificationTolerance =
            detailSlider.getValue() * 0.1;
        double boundarySmoothness =
            0.6 + (smoothSlider.getValue() - 1) * 0.3;

        javax.swing.JDialog progressDialog =
            new javax.swing.JDialog(
                this,
                formatName + " line drawing conversion",
                true);
        progressDialog.setDefaultCloseOperation(
            javax.swing.JDialog.DO_NOTHING_ON_CLOSE);
        JPanel progressPanel = new JPanel(
            new java.awt.BorderLayout(8, 8));
        progressPanel.setBorder(
            javax.swing.BorderFactory.createEmptyBorder(
                14, 18, 14, 18));
        javax.swing.JLabel statusLabel =
            new javax.swing.JLabel(
                "Preparing " + formatName + " conversion...");
        JProgressBar progressBar = new JProgressBar(0, 100);
        progressBar.setStringPainted(true);
        progressPanel.add(statusLabel, java.awt.BorderLayout.NORTH);
        progressPanel.add(progressBar, java.awt.BorderLayout.CENTER);
        progressDialog.setContentPane(progressPanel);
        progressDialog.setSize(460, 120);
        progressDialog.setLocationRelativeTo(this);

        LineDrawingMapImporter pngImporter =
            svgLineDrawing ? null : new LineDrawingMapImporter();
        SvgLineDrawingImporter svgImporter =
            svgLineDrawing ? new SvgLineDrawingImporter() : null;
        LineDrawingMapImporter.ProgressCallback progressCallback =
            (current, total, message) ->
            SwingUtilities.invokeLater(() -> {
                int percent =
                    total <= 0 ? 0 : current * 100 / total;
                progressBar.setValue(percent);
                progressBar.setString(percent + "%");
                statusLabel.setText(message);
            });
        if (svgLineDrawing) {
            svgImporter.setBlackThreshold(blackThreshold);
            svgImporter.setMinRegionSize(minRegionSize);
            svgImporter.setSimplificationTolerance(
                simplificationTolerance);
            svgImporter.setBoundarySmoothness(boundarySmoothness);
            svgImporter.setProgressCallback(progressCallback);
        } else {
            pngImporter.setBlackThreshold(blackThreshold);
            pngImporter.setMinRegionSize(minRegionSize);
            pngImporter.setSimplificationTolerance(
                simplificationTolerance);
            pngImporter.setBoundarySmoothness(boundarySmoothness);
            pngImporter.setProgressCallback(progressCallback);
        }

        SwingWorker<LineDrawingMapImporter.Result, Void> worker =
            new SwingWorker<>() {
                @Override
                protected LineDrawingMapImporter.Result doInBackground()
                        throws Exception {
                    return svgLineDrawing
                        ? svgImporter.importFile(file)
                        : pngImporter.importFile(file);
                }

                @Override
                protected void done() {
                    progressDialog.dispose();
                    try {
                        LineDrawingMapImporter.Result result = get();
                        plotManager.clear();
                        for (plotgenerator.core.PlotObject plot
                                : result.getPlots()) {
                            plotManager.addPlot(plot);
                        }
                        showEditor();
                        editorPanel.refreshView();
                        layerPanel.refreshTree();
                        if (plotManager.getPlotCount() > 0) {
                            editorPanel.fitToView();
                        }
                        JOptionPane.showMessageDialog(
                            MainFrame.this,
                            formatName + " line drawing converted.\n\n"
                                + "Image: " + result.getWidth() + " x "
                                + result.getHeight() + "\n"
                                + "Detected regions: "
                                + result.getDetectedRegions() + "\n"
                                + "Merged tiny regions: "
                                + result.getMergedRegions() + "\n"
                                + "Output regions: "
                                + result.getOutputRegions() + "\n"
                                + "Generated plots: "
                                + result.getPlots().size(),
                            "Conversion complete",
                            JOptionPane.INFORMATION_MESSAGE);
                        statusBar.setMessage(
                            "Loaded " + plotManager.getPlotCount()
                                + " plots from " + formatName
                                + " line drawing");
                    } catch (InterruptedException exception) {
                        Thread.currentThread().interrupt();
                    } catch (ExecutionException exception) {
                        Throwable cause =
                            exception.getCause() == null
                                ? exception
                                : exception.getCause();
                        JOptionPane.showMessageDialog(
                            MainFrame.this,
                            formatName + " conversion failed: "
                                + cause.getMessage(),
                            "Import error",
                            JOptionPane.ERROR_MESSAGE);
                        statusBar.setMessage(
                            formatName
                                + " line drawing conversion failed");
                        cause.printStackTrace();
                    }
                }
            };
        worker.execute();
        progressDialog.setVisible(true);
    }

    /** 地块转换模式公共入口：由欢迎页或注册表驱动，按模式收集输入后弹出转换设置。 */
    public void importConversionMode(plotgenerator.plugin.ConversionMode mode) {
        String modeName = mode.getDisplayName();

        plotgenerator.plugin.ConversionContext ctx =
            new plotgenerator.plugin.ConversionContext();
        plotgenerator.plugin.InputCollector collector =
            new plotgenerator.plugin.SwingInputCollector(this);
        if (!mode.collectInputs(collector, ctx)) {
            return;
        }
        final File mapImage = ctx.getMapImage();
        if (mapImage == null) {
            return;
        }

        javax.swing.JDialog settingsDialog =
            new javax.swing.JDialog(
                this, modeName + " - 转换设置", true);
        settingsDialog.setLayout(new BorderLayout(12, 12));

        javax.swing.JPanel columns = new javax.swing.JPanel(
            new java.awt.GridLayout(1, 2, 18, 0));
        columns.setBorder(
            javax.swing.BorderFactory.createEmptyBorder(
                16, 18, 4, 18));

        javax.swing.JPanel samplingPanel =
            new javax.swing.JPanel(new java.awt.GridBagLayout());
        samplingPanel.setBorder(
            javax.swing.BorderFactory.createTitledBorder(
                "采样与共享边界"));
        java.awt.GridBagConstraints left =
            new java.awt.GridBagConstraints();
        left.gridx = 0;
        left.gridy = 0;
        left.weightx = 1.0;
        left.fill = java.awt.GridBagConstraints.HORIZONTAL;
        left.insets = new java.awt.Insets(7, 8, 7, 8);

        javax.swing.JLabel sampleLabel =
            new javax.swing.JLabel(
                "取样率（越低越精确，资源占用越大）");
        sampleLabel.setFont(
            sampleLabel.getFont().deriveFont(
                java.awt.Font.BOLD, 13f));
        samplingPanel.add(sampleLabel, left);

        left.gridy = 1;
        javax.swing.JSlider sampleSlider = new javax.swing.JSlider(1, 50, 10);
        sampleSlider.setMajorTickSpacing(10);
        sampleSlider.setMinorTickSpacing(1);
        sampleSlider.setPaintTicks(true);
        sampleSlider.setPaintLabels(true);
        samplingPanel.add(sampleSlider, left);

        left.gridy = 2;
        javax.swing.JLabel sampleValueLabel =
            new javax.swing.JLabel("当前取样率: 10 (默认值)");
        samplingPanel.add(sampleValueLabel, left);

        sampleSlider.addChangeListener(e -> {
            int val = sampleSlider.getValue();
            String desc;
            if (val <= 5) desc = "极高精度 (低性能)";
            else if (val <= 10) desc = "高精度 (推荐)";
            else if (val <= 20) desc = "中等精度";
            else if (val <= 35) desc = "低精度 (高性能)";
            else desc = "极低精度 (最高性能)";
            sampleValueLabel.setText("当前取样率: " + val + " - " + desc);
        });

        left.gridy = 3;
        left.insets = new java.awt.Insets(18, 8, 7, 8);
        javax.swing.JLabel smoothLabel =
            new javax.swing.JLabel(
                "共享边界简化强度（越高顶点越少）");
        smoothLabel.setFont(
            smoothLabel.getFont().deriveFont(
                java.awt.Font.BOLD, 13f));
        samplingPanel.add(smoothLabel, left);

        left.gridy = 4;
        left.insets = new java.awt.Insets(7, 8, 7, 8);
        javax.swing.JSlider smoothSlider = new javax.swing.JSlider(1, 20, 2);
        smoothSlider.setMajorTickSpacing(5);
        smoothSlider.setMinorTickSpacing(1);
        smoothSlider.setPaintTicks(true);
        smoothSlider.setPaintLabels(true);
        samplingPanel.add(smoothSlider, left);

        java.util.function.IntToDoubleFunction smoothToleranceForValue =
            value -> 0.6 + (value - 1) * 0.3;

        left.gridy = 5;
        javax.swing.JLabel smoothValueLabel =
            new javax.swing.JLabel(
                "当前容差: 0.90px - 曲线细节优先 (推荐)");
        samplingPanel.add(smoothValueLabel, left);

        smoothSlider.addChangeListener(e -> {
            int val = smoothSlider.getValue();
            double tolerance = smoothToleranceForValue.applyAsDouble(val);
            String desc;
            if (tolerance <= 0.6) desc = "保留最多细节";
            else if (tolerance <= 1.0) desc = "曲线细节优先 (推荐)";
            else if (tolerance <= 2.0) desc = "均衡抽稀";
            else if (tolerance <= 3.5) desc = "高度抽稀";
            else desc = "激进抽稀";
            smoothValueLabel.setText(String.format(
                "当前容差: %.2fpx - %s", tolerance, desc));
        });

        javax.swing.JCheckBox useYmlTranslationCheckBox =
            new javax.swing.JCheckBox(
                ctx.getYmlDir() == null
                    ? "使用YML翻译地名（未选择YML）"
                    : "使用YML翻译地名",
                ctx.getYmlDir() != null);

        javax.swing.JPanel optionsPanel =
            new javax.swing.JPanel(new java.awt.GridBagLayout());
        optionsPanel.setBorder(
            javax.swing.BorderFactory.createTitledBorder(
                "转换说明"));
        java.awt.GridBagConstraints right =
            new java.awt.GridBagConstraints();
        right.gridx = 0;
        right.gridy = 0;
        right.weightx = 1.0;
        right.fill = java.awt.GridBagConstraints.HORIZONTAL;
        right.anchor = java.awt.GridBagConstraints.NORTHWEST;
        right.insets = new java.awt.Insets(7, 8, 7, 8);

        if (mode.usesYmlTranslationToggle()) {
            useYmlTranslationCheckBox.setEnabled(ctx.getYmlDir() != null);
            optionsPanel.add(useYmlTranslationCheckBox, right);
            right.gridy++;
        }

        javax.swing.JCheckBox preserveIdsCheckBox = null;
        if (mode.supportsPreserveProvinceIds()) {
            preserveIdsCheckBox = new javax.swing.JCheckBox(
                "保持原地块ID（数字部分）与转换前一致", false);
            preserveIdsCheckBox.setToolTipText(
                "勾选后，转换得到的地块 ID 直接沿用 definition.csv 里的省份数字编号"
                    + "（例如 1234），不再从 0 重新连续编号；"
                    + "同一省份被拆成多个地块时，面积最大的一块保留原编号，"
                    + "其余自动分配新编号。");
            optionsPanel.add(preserveIdsCheckBox, right);
            right.gridy++;
        }

        String infoHtml = "取样率控制边界提取的采样间隔。默认值10在"
            + "速度与精度之间保持平衡。<br><br>"
            + "共享边界只提取和简化一次，再同时回填到两侧"
            + "地块，因此不会因独立抽稀产生缝隙。<br><br>"
            + "默认0.9像素优先消除像素阶梯，并保留曲线细节"
            + "锚点，避免长弧被压成少数直线。";
        if (mode.supportsPreserveProvinceIds()) {
            infoHtml += "<br><br>勾选「保持原地块ID」后，地块 ID 直接使用"
                + " definition.csv 中的省份数字编号；不勾选则按原有规则"
                + "从 0 连续编号。";
        }
        javax.swing.JLabel infoLabel = new javax.swing.JLabel(
            "<html><div style='width:320px'>" + infoHtml + "</div></html>");
        infoLabel.setFont(
            infoLabel.getFont().deriveFont(
                java.awt.Font.PLAIN, 11f));
        infoLabel.setForeground(new Color(100, 100, 100));
        right.weighty = 1.0;
        optionsPanel.add(infoLabel, right);

        columns.add(samplingPanel);
        columns.add(optionsPanel);
        settingsDialog.add(columns, BorderLayout.CENTER);

        javax.swing.JPanel buttonPanel =
            new javax.swing.JPanel(
                new java.awt.FlowLayout(
                    java.awt.FlowLayout.RIGHT, 8, 8));
        javax.swing.JButton cancelBtn =
            new javax.swing.JButton("取消");
        javax.swing.JButton startBtn =
            new javax.swing.JButton("开始转换");
        startBtn.setPreferredSize(new java.awt.Dimension(120, 34));
        startBtn.setFont(
            startBtn.getFont().deriveFont(
                java.awt.Font.BOLD, 13f));
        buttonPanel.add(cancelBtn);
        buttonPanel.add(startBtn);
        settingsDialog.add(buttonPanel, BorderLayout.SOUTH);

        cancelBtn.addActionListener(e -> settingsDialog.dispose());
        settingsDialog.getRootPane().setDefaultButton(startBtn);
        settingsDialog.setSize(790,
            mode.supportsPreserveProvinceIds() ? 470 : 430);
        settingsDialog.setResizable(false);
        settingsDialog.setLocationRelativeTo(this);

        final javax.swing.JCheckBox preserveIdsBox = preserveIdsCheckBox;
        startBtn.addActionListener(e -> {
            double boundaryTolerance =
                smoothToleranceForValue.applyAsDouble(smoothSlider.getValue());
            File selectedYmlSource =
                mode.resolveYmlSource(ctx, useYmlTranslationCheckBox.isSelected());
            ctx.setYmlDir(selectedYmlSource);
            ctx.setPreserveProvinceIds(
                preserveIdsBox != null && preserveIdsBox.isSelected());
            settingsDialog.dispose();
            startParadoxConversion(
                mode,
                ctx,
                sampleSlider.getValue(),
                boundaryTolerance);
        });

        settingsDialog.setVisible(true);
    }

    private void startParadoxConversion(
            plotgenerator.plugin.ConversionMode mode,
            plotgenerator.plugin.ConversionContext ctx,
            int sampleRate,
            double boundaryTolerance) {
        String modeName = mode.getDisplayName();
        final File mapImage = ctx.getMapImage();
        javax.swing.JDialog progressDialog = new javax.swing.JDialog(this, modeName, true);
        progressDialog.setDefaultCloseOperation(javax.swing.JDialog.DO_NOTHING_ON_CLOSE);
        progressDialog.setLayout(new java.awt.BorderLayout(10, 10));
        
        javax.swing.JPanel contentPanel = new javax.swing.JPanel(new java.awt.GridBagLayout());
        contentPanel.setBorder(javax.swing.BorderFactory.createEmptyBorder(15, 20, 15, 20));
        java.awt.GridBagConstraints gbc = new java.awt.GridBagConstraints();
        gbc.gridx = 0; gbc.gridy = 0;
        gbc.gridwidth = 2;
        gbc.fill = java.awt.GridBagConstraints.HORIZONTAL;
        gbc.insets = new java.awt.Insets(5, 5, 5, 5);
        
        javax.swing.JLabel stageLabel = new javax.swing.JLabel("阶段 1/2: 省份识别");
        stageLabel.setFont(stageLabel.getFont().deriveFont(java.awt.Font.BOLD, 14f));
        contentPanel.add(stageLabel, gbc);
        
        gbc.gridy = 1;
        javax.swing.JLabel statusLabel = new javax.swing.JLabel("正在初始化...");
        contentPanel.add(statusLabel, gbc);
        
        gbc.gridy = 2;
        gbc.fill = java.awt.GridBagConstraints.HORIZONTAL;
        gbc.weightx = 1.0;
        JProgressBar progressBar = new JProgressBar(0, 100);
        progressBar.setStringPainted(true);
        progressBar.setString("0%");
        progressBar.setPreferredSize(new Dimension(400, 25));
        contentPanel.add(progressBar, gbc);
        
        gbc.gridy = 3;
        gbc.weightx = 0;
        javax.swing.JLabel detailLabel = new javax.swing.JLabel(" ");
        detailLabel.setFont(detailLabel.getFont().deriveFont(java.awt.Font.PLAIN, 11f));
        contentPanel.add(detailLabel, gbc);
        
        progressDialog.add(contentPanel, java.awt.BorderLayout.CENTER);
        progressDialog.pack();
        progressDialog.setLocationRelativeTo(this);
        
        ParadoxMapImporter importer = new ParadoxMapImporter();
        importer.setPreserveProvinceIds(ctx.isPreserveProvinceIds());
        // 根据取样率计算简化容差: 取样率越高(值大)，容差越大(精度低但顶点少)
        // sampleRate=1 → tol=0.1(极高精度), =10 → tol=1.0(默认,消除阶梯), =50 → tol=5.0(极简)
        double tolerance = sampleRate * 0.1;
        importer.setSimplificationTolerance(tolerance);
        importer.setBoundarySmoothness(boundaryTolerance);
        System.out.println("[" + modeName + "] 取样率=" + sampleRate
            + ", 简化容差=" + tolerance
            + ", 共享边界容差=" + boundaryTolerance + "px");

        importer.setProgressCallback((current, total, message) -> {
            SwingUtilities.invokeLater(() -> {
                progressBar.setValue(current);
                progressBar.setString(current + "%");
                statusLabel.setText(message);
            });
        });

        SwingWorker<List<plotgenerator.core.PlotObject>, Void> worker = new SwingWorker<>() {
            @Override
            protected List<plotgenerator.core.PlotObject> doInBackground() throws Exception {
                plotgenerator.plugin.ProgressSink progress = statusLabel::setText;
                mode.loadDefinitions(importer, ctx, progress);

                statusLabel.setText("正在读取" + mapImage.getName() + "...");
                importer.loadProvinceImage(mapImage);

                return importer.extractProvinces();
            }
            
            @Override
            protected void done() {
                progressDialog.dispose();
                
                try {
                    List<plotgenerator.core.PlotObject> plots = get();
                    
                    if (plots == null || plots.isEmpty()) {
                        JOptionPane.showMessageDialog(MainFrame.this, 
                            "未能识别任何地块\n\n可能原因：\n"
                                + "1. 地块定义与色块图不匹配\n"
                                + "2. 图片格式不正确", 
                            "提取结果为空", JOptionPane.WARNING_MESSAGE);
                        statusBar.setMessage("提取失败");
                        return;
                    }
                    
                    plotManager.clear();
                    for (plotgenerator.core.PlotObject plot : plots) {
                        plotManager.addPlot(plot);
                    }
                    
                    showEditor();
                    editorPanel.refreshView();
                    layerPanel.refreshTree();
                    
                    if (plotManager.getPlotCount() > 0) {
                        editorPanel.fitToView();
                    }
                    
                    String message = String.format(
                        modeName + " 成功！\n\n" +
                        "图片尺寸: %d × %d\n" +
                        "地块定义数: %d\n" +
                        "成功提取: %d 个地块\n" +
                        "取样率: %d\n" +
                        "%s\n" +
                        "提示: 可在属性面板中批量修改地块类型",
                        importer.getImageWidth(),
                        importer.getImageHeight(),
                        importer.getColorToProvinceMap().size(),
                        plotManager.getPlotCount(),
                        sampleRate,
                        mode.describeResultStats(importer)
                    );
                    
                    JOptionPane.showMessageDialog(MainFrame.this, message, "转换完成", JOptionPane.INFORMATION_MESSAGE);
                    statusBar.setMessage(String.format("已加载 %d 个省份 (%s)", plotManager.getPlotCount(), modeName));
                    
                } catch (InterruptedException ex) {
                    Thread.currentThread().interrupt();
                    importer.releaseResources();
                    showParadoxImportFailure(mode, ex);
                } catch (ExecutionException ex) {
                    importer.releaseResources();
                    showParadoxImportFailure(
                        mode, ex.getCause() == null ? ex : ex.getCause());
                } catch (OutOfMemoryError ex) {
                    importer.releaseResources();
                    showParadoxImportFailure(mode, ex);
                } catch (Exception ex) {
                    importer.releaseResources();
                    JOptionPane.showMessageDialog(MainFrame.this, 
                        "导入失败: " + ex.getMessage() + "\n\n" +
                        "请确保文件格式正确:\n" + mode.describeExpectedInput(),
                        "错误", JOptionPane.ERROR_MESSAGE);
                    statusBar.setMessage("导入失败");
                    ex.printStackTrace();
                }
            }
        };
        
        worker.execute();
        progressDialog.setVisible(true);
    }

    private void showParadoxImportFailure(
            plotgenerator.plugin.ConversionMode mode, Throwable failure) {
        Throwable root = failure;
        while (root.getCause() != null
                && (root instanceof ExecutionException
                    || root instanceof java.util.concurrent.CompletionException)) {
            root = root.getCause();
        }

        boolean memoryFailure = root instanceof OutOfMemoryError;
        String message;
        if (memoryFailure) {
            message = "导入失败：处理地图时内存不足。\n\n"
                + "大型P社地图请先关闭其他占用内存的程序，并使用以下命令启动：\n"
                + "java -Xmx1400m -XX:+UseSerialGC -jar "
                + "automated-plot-generator-1.5.5.jar\n\n"
                + "EU4、HOI4、EU5、英白拉多、维多利亚3、王国风云3"
                + "现在共用紧凑的拓扑保持算法。";
        } else {
            String detail = root.getMessage();
            if (detail == null || detail.trim().isEmpty()) {
                detail = root.getClass().getSimpleName();
            }
            String expectedFiles = mode.describeExpectedInput();
            message = "导入失败：" + detail + "\n\n"
                + "请检查输入文件：\n" + expectedFiles;
        }

        JOptionPane.showMessageDialog(
            MainFrame.this, message, "导入错误", JOptionPane.ERROR_MESSAGE);
        statusBar.setMessage("导入失败");
        root.printStackTrace();
    }

    public void openProject() {
        JFileChooser chooser = new JFileChooser();
        FileNameExtensionFilter filter = new FileNameExtensionFilter("项目文件 (*.apgproj)", "apgproj");
        chooser.setFileFilter(filter);
        
        int result = chooser.showOpenDialog(this);
        if (result == JFileChooser.APPROVE_OPTION) {
            File file = chooser.getSelectedFile();
            loadProject(file);
        }
    }

    public void loadProject(File file) {
        try {
            plotgenerator.persistence.ProjectImporter importer = new plotgenerator.persistence.ProjectImporter();
            importer.importFromJson(plotManager, file);
            
            currentFilePath = file.getPath();
            hasUnsavedChanges = false;
            
            addRecentFile(file.getPath());
            
            showEditor();
            editorPanel.refreshView();
            layerPanel.refreshTree();
            
            if (plotManager.getPlotCount() > 0) {
                editorPanel.fitToView();
            }
            
            statusBar.setMessage("已加载项目: " + file.getName() + " (" + plotManager.getPlotCount() + " 个地块)");
            setHasUnsavedChanges(false);
            
        } catch (Exception e) {
            JOptionPane.showMessageDialog(this, "加载失败: " + e.getMessage(), "错误", JOptionPane.ERROR_MESSAGE);
            statusBar.setMessage("加载失败");
        }
    }
    
    private void addRecentFile(String filePath) {
        ConfigManager config = ConfigManager.getInstance();
        String recentStr = config.getString(ConfigManager.KEY_RECENT_FILES);
        List<String> files = new ArrayList<>();
        
        if (recentStr != null && !recentStr.isEmpty()) {
            for (String part : recentStr.split("\\|")) {
                String trimmed = part.trim();
                if (!trimmed.isEmpty() && !trimmed.equals(filePath)) {
                    files.add(trimmed);
                }
            }
        }
        
        files.add(0, filePath);
        
        if (files.size() > 10) {
            files = files.subList(0, 10);
        }
        
        StringBuilder sb = new StringBuilder();
        for (int i = 0; i < files.size(); i++) {
            if (i > 0) sb.append("|");
            sb.append(files.get(i));
        }
        config.set(ConfigManager.KEY_RECENT_FILES, sb.toString());
        config.saveConfig();
    }

    private void saveProject() {
        if (currentFilePath == null) {
            saveProjectAs();
        } else {
            saveProjectToFile(new File(currentFilePath));
        }
    }

    private void saveProjectAs() {
        JFileChooser chooser = new JFileChooser();
        FileNameExtensionFilter filter = new FileNameExtensionFilter("项目文件 (*.apgproj)", "apgproj");
        chooser.setFileFilter(filter);
        
        int result = chooser.showSaveDialog(this);
        if (result == JFileChooser.APPROVE_OPTION) {
            File file = chooser.getSelectedFile();
            if (!file.getName().endsWith(".apgproj")) {
                file = new File(file.getPath() + ".apgproj");
            }
            saveProjectToFile(file);
        }
    }

    private void saveProjectToFile(File file) {
        try {
            plotgenerator.persistence.ProjectExporter exporter = new plotgenerator.persistence.ProjectExporter();
            exporter.exportToJson(plotManager, file);
            currentFilePath = file.getPath();
            hasUnsavedChanges = false;
            addRecentFile(file.getPath());
            statusBar.setMessage("项目已保存: " + file.getName());
            setHasUnsavedChanges(false);
        } catch (Exception e) {
            JOptionPane.showMessageDialog(this, "保存失败: " + e.getMessage(), "错误", JOptionPane.ERROR_MESSAGE);
            statusBar.setMessage("保存失败");
        }
    }

    private void exportConfigFiles() {
        JFileChooser chooser = new JFileChooser();
        chooser.setFileSelectionMode(JFileChooser.DIRECTORIES_ONLY);
        chooser.setDialogTitle("选择Config配置文件输出目录");
        
        int result = chooser.showSaveDialog(this);
        if (result != JFileChooser.APPROVE_OPTION) {
            return;
        }
        
        File outputDir = chooser.getSelectedFile();
        String mapName = outputDir.getName();
        if (mapName.isEmpty()) {
            mapName = "NewMap";
        }
        
        try {
            plotgenerator.persistence.AoHMapExporter exporter = new plotgenerator.persistence.AoHMapExporter();
            exporter.exportConfigFiles(outputDir, mapName, plotManager.getPlotCount());
            
            JOptionPane.showMessageDialog(this, 
                "Config配置文件导出成功！\n\n" +
                "输出目录: " + outputDir.getPath() + "\n" +
                "已生成: Config.json, ConfigLow.json, Continents.json, Maps.json",
                "导出完成", JOptionPane.INFORMATION_MESSAGE);
            statusBar.setMessage("Config配置文件已导出");
            
        } catch (Exception e) {
            JOptionPane.showMessageDialog(this, 
                "导出失败: " + e.getMessage() + "\n\n" + 
                "异常类型: " + e.getClass().getName(),
                "错误", JOptionPane.ERROR_MESSAGE);
            e.printStackTrace();
        }
    }
    
    private void exportPlotData() {
        if (plotManager.getPlotCount() == 0) {
            JOptionPane.showMessageDialog(this, "没有可导出的地块数据", "提示", JOptionPane.WARNING_MESSAGE);
            return;
        }
        
        JFileChooser chooser = new JFileChooser();
        chooser.setFileSelectionMode(JFileChooser.DIRECTORIES_ONLY);
        chooser.setDialogTitle("选择地块数据输出目录");
        
        int result = chooser.showSaveDialog(this);
        if (result != JFileChooser.APPROVE_OPTION) {
            return;
        }
        
        File outputDir = chooser.getSelectedFile();
        
        try {
            plotgenerator.persistence.AoHMapExporter exporter = new plotgenerator.persistence.AoHMapExporter();
            exporter.exportPlotDataFiles(plotManager, outputDir);
            
            JOptionPane.showMessageDialog(this, 
                "地块数据导出成功！\n\n" +
                "输出目录: " + outputDir.getPath() + "\n" +
                "地块数量: " + plotManager.getPlotCount() + "\n" +
                "已生成: ProvincePoints.json, ProvinceNamePoints.json, ProvinceNeighboringProvinces.json",
                "导出完成", JOptionPane.INFORMATION_MESSAGE);
            statusBar.setMessage("地块数据已导出");
            
        } catch (Exception e) {
            JOptionPane.showMessageDialog(this, 
                "导出失败: " + e.getMessage() + "\n\n" + 
                "异常类型: " + e.getClass().getName(),
                "错误", JOptionPane.ERROR_MESSAGE);
            e.printStackTrace();
        }
    }
    
    private void exportOtherData() {
        if (plotManager.getPlotCount() == 0) {
            JOptionPane.showMessageDialog(this, "没有可导出的地块数据", "提示", JOptionPane.WARNING_MESSAGE);
            return;
        }
        
        ExportSettingsDialog settingsDialog = new ExportSettingsDialog(this, plotManager);
        settingsDialog.setVisible(true);
        
        if (!settingsDialog.isConfirmed()) {
            return;
        }
        
        int tileWidth = settingsDialog.getTileWidth();
        int tileHeight = settingsDialog.getTileHeight();
        int bgSizeX = settingsDialog.getBgSizeX();
        int bgSizeY = settingsDialog.getBgSizeY();
        boolean exportScales = settingsDialog.getExportScaleFiles();
        AoHMapExporter.ExportSettings exportSettings =
            settingsDialog.getExportSettings();

        JFileChooser chooser = new JFileChooser();
        chooser.setFileSelectionMode(JFileChooser.DIRECTORIES_ONLY);
        chooser.setDialogTitle("选择其他数据输出目录");

        int result = chooser.showSaveDialog(this);
        if (result != JFileChooser.APPROVE_OPTION) {
            return;
        }

        File outputDir = chooser.getSelectedFile();

        try {
            plotgenerator.persistence.AoHMapExporter exporter = new plotgenerator.persistence.AoHMapExporter();
            exporter.setExportScaleFiles(exportScales);
            exporter.exportOtherFiles(plotManager, outputDir, exportSettings);
            
            JOptionPane.showMessageDialog(this, 
                "其他数据导出成功！\n\n" +
                "输出目录: " + outputDir.getPath() + "\n" +
                "切片大小: " + tileWidth + " × " + tileHeight + " 像素\n" +
                "背景分片: " + bgSizeX + " × " + bgSizeY + "\n" +
                "已生成: background/, provinces/, cities/, data/scales/, scenarios/Default/",
                "导出完成", JOptionPane.INFORMATION_MESSAGE);
            statusBar.setMessage("其他数据已导出");
            
        } catch (Exception e) {
            JOptionPane.showMessageDialog(this, 
                "导出失败: " + e.getMessage() + "\n\n" + 
                "异常类型: " + e.getClass().getName(),
                "错误", JOptionPane.ERROR_MESSAGE);
            e.printStackTrace();
        }
    }

    private void exportPlots() {
        if (plotManager.getPlotCount() == 0) {
            JOptionPane.showMessageDialog(this, "没有可导出的地块数据", "提示", JOptionPane.WARNING_MESSAGE);
            return;
        }
        
        ExportSettingsDialog settingsDialog = new ExportSettingsDialog(this, plotManager);
        settingsDialog.setVisible(true);
        
        if (!settingsDialog.isConfirmed()) {
            return;
        }
        
        int bgSizeX = settingsDialog.getBgSizeX();
        int bgSizeY = settingsDialog.getBgSizeY();
        boolean exportScales = settingsDialog.getExportScaleFiles();
        AoHMapExporter.ExportSettings exportSettings =
            settingsDialog.getExportSettings();
        
        JFileChooser chooser = new JFileChooser();
        chooser.setFileSelectionMode(JFileChooser.DIRECTORIES_ONLY);
        chooser.setDialogTitle("选择AoH地图输出目录");
        
        int result = chooser.showSaveDialog(this);
        if (result != JFileChooser.APPROVE_OPTION) {
            return;
        }
        
        File outputDir = chooser.getSelectedFile();
        String mapName = outputDir.getName();
        
        if (mapName.isEmpty()) {
            mapName = "NewMap";
        }
        
        // Create progress dialog
        javax.swing.JDialog progressDialog = new javax.swing.JDialog(
            this,
            "导出AoH地图",
            true);
        progressDialog.setDefaultCloseOperation(javax.swing.JDialog.DO_NOTHING_ON_CLOSE);
        progressDialog.setLayout(new java.awt.BorderLayout(10, 10));
        
        javax.swing.JPanel contentPanel = new javax.swing.JPanel(new java.awt.GridBagLayout());
        contentPanel.setBorder(javax.swing.BorderFactory.createEmptyBorder(15, 20, 15, 20));
        java.awt.GridBagConstraints gbc = new java.awt.GridBagConstraints();
        gbc.gridx = 0; gbc.gridy = 0;
        gbc.gridwidth = 2;
        gbc.fill = java.awt.GridBagConstraints.HORIZONTAL;
        gbc.insets = new java.awt.Insets(5, 5, 5, 5);
        
        javax.swing.JLabel stageLabel = new javax.swing.JLabel("准备导出...");
        stageLabel.setFont(stageLabel.getFont().deriveFont(java.awt.Font.BOLD, 14f));
        contentPanel.add(stageLabel, gbc);
        
        gbc.gridy = 1;
        JProgressBar progressBar = new JProgressBar(0, 100);
        progressBar.setStringPainted(true);
        progressBar.setString("0%");
        progressBar.setPreferredSize(new Dimension(400, 25));
        contentPanel.add(progressBar, gbc);
        
        gbc.gridy = 2;
        gbc.weightx = 0;
        javax.swing.JLabel detailLabel = new javax.swing.JLabel(" ");
        detailLabel.setFont(detailLabel.getFont().deriveFont(java.awt.Font.PLAIN, 11f));
        contentPanel.add(detailLabel, gbc);
        
        gbc.gridy = 3;
        gbc.insets = new java.awt.Insets(15, 5, 5, 5);
        javax.swing.JButton cancelButton = new javax.swing.JButton("取消");
        cancelButton.addActionListener(e -> progressDialog.dispose());
        javax.swing.JPanel buttonPanel = new javax.swing.JPanel(new java.awt.FlowLayout(java.awt.FlowLayout.CENTER));
        buttonPanel.add(cancelButton);
        contentPanel.add(buttonPanel, gbc);
        
        progressDialog.add(contentPanel, java.awt.BorderLayout.CENTER);
        progressDialog.pack();
        progressDialog.setLocationRelativeTo(this);
        
        final String finalMapName = mapName;
        final boolean finalExportScales = exportScales;
        final AoHMapExporter.ExportSettings finalExportSettings = exportSettings;

        SwingWorker<Boolean, String> worker = new SwingWorker<>() {
            private boolean success = false;
            private String errorMessage = null;

            @Override
            protected Boolean doInBackground() throws Exception {
                final SwingWorker<Boolean, String> workerRef = this;
                AoHMapExporter.ProgressCallback callback =
                    new AoHMapExporter.ProgressCallback() {
                    @Override
                    public void onProgress(int current, int total, String stage) {
                        SwingUtilities.invokeLater(() -> {
                            int percent = total > 0 ? (current * 100 / total) : 0;
                            progressBar.setValue(percent);
                            progressBar.setString(percent + "%");
                            stageLabel.setText(stage);
                        });
                    }
                    
                    @Override
                    public boolean isCancelled() {
                        return workerRef.isCancelled();
                    }
                };
                
                try {
                    AoHMapExporter exporter =
                        new AoHMapExporter();
                    exporter.setExportScaleFiles(
                        finalExportScales);
                    exporter.setProgressCallback(callback);
                    exporter.exportToAoHFormat(
                        plotManager,
                        outputDir,
                        finalMapName,
                        finalExportSettings);
                    success = !isCancelled();
                } catch (OutOfMemoryError e) {
                    errorMessage = "内存不足: " + e.getMessage();
                    System.err.println("[导出错误] OutOfMemoryError: " + e.getMessage());
                    e.printStackTrace();
                    success = false;
                } catch (StackOverflowError e) {
                    errorMessage = "栈溢出: 递归调用过深";
                    System.err.println("[导出错误] StackOverflowError!");
                    System.err.println("=== 堆栈跟踪 (前50层) ===");
                    StackTraceElement[] stack = e.getStackTrace();
                    for (int i = 0; i < Math.min(50, stack.length); i++) {
                        System.err.println("  at " + stack[i].toString());
                    }
                    if (stack.length > 50) {
                        System.err.println("  ... 还有 " + (stack.length - 50) + " 层");
                    }
                    success = false;
                } catch (Exception e) {
                    errorMessage = e.getMessage();
                    System.err.println("[导出错误] Exception: " + e.getMessage());
                    e.printStackTrace();
                    success = false;
                }
                
                return success;
            }
            
            @Override
            protected void done() {
                progressDialog.dispose();
                
                try {
                    Boolean result = get();
                    
                    if (result != null && result) {
                        StringBuilder message = new StringBuilder();
                        message.append("导出成功！\n\n");
                        message.append("输出目录: ").append(outputDir.getPath()).append("\n");
                        message.append("地图名称: ").append(finalMapName).append("\n");
                        message.append("省份数量: ").append(plotManager.getPlotCount()).append("\n");
                        message.append("背景分片: ")
                            .append(finalExportSettings.getBgSizeX())
                            .append(" × ")
                            .append(finalExportSettings.getBgSizeY())
                            .append("\n\n");
                        message.append("已生成文件:\n");
                        message.append("├── config.json\n");
                        message.append("├── configLow.json\n");
                        message.append("├── Continents.json\n");
                        message.append("├── Maps.json\n");
                        message.append("├── background/\n");
                        message.append("├── provinces/0.png\n");
                        message.append("├── cities/cities.json\n");
                        message.append("└── data/\n");
                        
                        JOptionPane.showMessageDialog(MainFrame.this, message.toString(), 
                                "导出完成 - AoH地图格式",
                                JOptionPane.INFORMATION_MESSAGE);
                        statusBar.setMessage(
                            "已导出 AoH 地图: " + finalMapName + " ("
                                + plotManager.getPlotCount() + " 省份)");
                    } else if (errorMessage != null) {
                        JOptionPane.showMessageDialog(MainFrame.this, "导出失败: " + errorMessage, "错误", JOptionPane.ERROR_MESSAGE);
                        statusBar.setMessage("导出失败");
                    } else {
                        statusBar.setMessage("导出已取消");
                    }
                } catch (Exception e) {
                    JOptionPane.showMessageDialog(MainFrame.this, "导出失败: " + e.getMessage(), "错误", JOptionPane.ERROR_MESSAGE);
                    statusBar.setMessage("导出失败");
                }
            }
        };
        
        worker.execute();
        progressDialog.setVisible(true);
    }
    
    private static class ExportSettingsDialog extends javax.swing.JDialog {
        private boolean confirmed = false;
        private javax.swing.JSpinner spTileWidth;
        private javax.swing.JSpinner spTileHeight;
        private javax.swing.JSpinner spBgSizeX;
        private javax.swing.JSpinner spBgSizeY;
        private javax.swing.JCheckBox chkExportScaleFiles;
        private javax.swing.JCheckBox chkAutoProvinceConnections;
        private javax.swing.JCheckBox chkAutoSeaConversion;
        private javax.swing.JCheckBox chkAutoTerrainConversion;
        private javax.swing.JCheckBox chkAutoContinentConversion;
        private javax.swing.JCheckBox chkAutoRegionConversion;
        private javax.swing.JRadioButton rbWhiteBackground;
        private javax.swing.JRadioButton rbPngBackground;
        private javax.swing.JButton btnChoosePng;
        private javax.swing.JLabel lblPngPath;
        private javax.swing.JLabel lblPngValidation;
        private javax.swing.JLabel lblTotalSize;
        private javax.swing.JLabel lblPlotSize;
        private javax.swing.JLabel lblScale;
        private javax.swing.JLabel lblWarning;
        private final PlotManager plotManager;
        private File backgroundPng;
        
        public ExportSettingsDialog(java.awt.Frame parent, PlotManager pm) {
            super(parent, "导出设置", true);
            this.plotManager = pm;
            initComponents();
            setLocationRelativeTo(parent);
        }
        
        private void initComponents() {
            javax.swing.JPanel root =
                new javax.swing.JPanel(new BorderLayout(12, 12));
            javax.swing.JPanel columns =
                new javax.swing.JPanel(
                    new java.awt.GridLayout(1, 2, 12, 0));
            columns.setBorder(
                javax.swing.BorderFactory.createEmptyBorder(
                    14, 14, 0, 14));

            javax.swing.JPanel dimensionsPanel =
                new javax.swing.JPanel(new java.awt.GridBagLayout());
            java.awt.GridBagConstraints left =
                new java.awt.GridBagConstraints();
            left.insets = new java.awt.Insets(7, 9, 7, 9);
            left.anchor = java.awt.GridBagConstraints.WEST;
            left.fill = java.awt.GridBagConstraints.HORIZONTAL;

            left.gridx = 0;
            left.gridy = 0;
            left.gridwidth = 3;
            left.weightx = 1.0;
            dimensionsPanel.add(
                new javax.swing.JLabel(
                    "<html><b>背景图分片与缩放</b></html>"),
                left);

            left.gridy = 1;
            lblPlotSize = new javax.swing.JLabel();
            updatePlotSize();
            dimensionsPanel.add(lblPlotSize, left);

            spTileWidth = new javax.swing.JSpinner(
                new javax.swing.SpinnerNumberModel(
                    2048, 256, 4096, 256));
            spTileHeight = new javax.swing.JSpinner(
                new javax.swing.SpinnerNumberModel(
                    2048, 256, 4096, 256));
            spBgSizeX = new javax.swing.JSpinner(
                new javax.swing.SpinnerNumberModel(
                    2, 1, 10, 1));
            spBgSizeY = new javax.swing.JSpinner(
                new javax.swing.SpinnerNumberModel(
                    1, 1, 10, 1));
            spTileWidth.setPreferredSize(
                new java.awt.Dimension(110, 28));
            spTileHeight.setPreferredSize(
                new java.awt.Dimension(110, 28));
            spBgSizeX.setPreferredSize(
                new java.awt.Dimension(110, 28));
            spBgSizeY.setPreferredSize(
                new java.awt.Dimension(110, 28));

            addExportSettingRow(
                dimensionsPanel, left, 2,
                "切片宽度 (像素):", spTileWidth, "px");
            addExportSettingRow(
                dimensionsPanel, left, 3,
                "切片高度 (像素):", spTileHeight, "px");
            addExportSettingRow(
                dimensionsPanel, left, 4,
                "横排切片数 (X):", spBgSizeX, "个");
            addExportSettingRow(
                dimensionsPanel, left, 5,
                "竖排切片数 (Y):", spBgSizeY, "个");

            left.gridx = 0;
            left.gridy = 6;
            left.gridwidth = 3;
            lblTotalSize = new javax.swing.JLabel();
            dimensionsPanel.add(lblTotalSize, left);

            left.gridy = 7;
            lblScale = new javax.swing.JLabel();
            dimensionsPanel.add(lblScale, left);

            left.gridy = 8;
            lblWarning = new javax.swing.JLabel();
            dimensionsPanel.add(lblWarning, left);

            left.gridy = 9;
            left.weighty = 1.0;
            left.anchor = java.awt.GridBagConstraints.NORTHWEST;
            dimensionsPanel.add(
                new javax.swing.JLabel(
                    "<html><font color='gray'><i>"
                        + "X/Y方向切片数最多10个"
                        + "（MapEditor限制）"
                        + "</i></font></html>"),
                left);

            javax.swing.JPanel optionsPanel =
                new javax.swing.JPanel(new java.awt.GridBagLayout());
            java.awt.GridBagConstraints right =
                new java.awt.GridBagConstraints();
            right.gridx = 0;
            right.gridy = 0;
            right.weightx = 1.0;
            right.fill = java.awt.GridBagConstraints.HORIZONTAL;
            right.anchor = java.awt.GridBagConstraints.NORTHWEST;
            right.insets = new java.awt.Insets(7, 9, 7, 9);
            optionsPanel.add(
                new javax.swing.JLabel(
                    "<html><b>底图来源</b></html>"),
                right);

            rbWhiteBackground =
                new javax.swing.JRadioButton("自动生成纯白PNG切片", true);
            rbPngBackground =
                new javax.swing.JRadioButton("切分完整PNG底图");
            javax.swing.ButtonGroup backgroundGroup = new javax.swing.ButtonGroup();
            backgroundGroup.add(rbWhiteBackground);
            backgroundGroup.add(rbPngBackground);
            javax.swing.JPanel modePanel =
                new javax.swing.JPanel();
            modePanel.setLayout(
                new javax.swing.BoxLayout(
                    modePanel, javax.swing.BoxLayout.Y_AXIS));
            modePanel.add(rbWhiteBackground);
            modePanel.add(rbPngBackground);

            right.gridy = 1;
            optionsPanel.add(modePanel, right);

            btnChoosePng = new javax.swing.JButton("选择PNG...");
            lblPngPath = new javax.swing.JLabel("未选择文件");
            lblPngPath.setToolTipText(null);
            javax.swing.JPanel pngPanel =
                new javax.swing.JPanel(new java.awt.BorderLayout(8, 0));
            pngPanel.add(btnChoosePng, java.awt.BorderLayout.WEST);
            pngPanel.add(lblPngPath, java.awt.BorderLayout.CENTER);

            right.gridy = 2;
            optionsPanel.add(pngPanel, right);

            lblPngValidation = new javax.swing.JLabel();
            right.gridy = 3;
            optionsPanel.add(lblPngValidation, right);

            right.gridy = 4;
            right.insets = new java.awt.Insets(16, 9, 7, 9);
            optionsPanel.add(
                new javax.swing.JLabel(
                    "<html><b>自动转换项目</b></html>"),
                right);
            right.insets = new java.awt.Insets(4, 9, 4, 9);

            chkExportScaleFiles =
                new javax.swing.JCheckBox(
                    "生成缩放数据文件 (data/scales/)", true);
            right.gridy = 5;
            optionsPanel.add(chkExportScaleFiles, right);

            chkAutoProvinceConnections =
                new javax.swing.JCheckBox("自动生成省份连接线", true);
            right.gridy = 6;
            optionsPanel.add(chkAutoProvinceConnections, right);

            chkAutoSeaConversion =
                new javax.swing.JCheckBox(
                    "自动转换海陆属性（P社 sea/lake）", true);
            right.gridy = 7;
            optionsPanel.add(chkAutoSeaConversion, right);

            chkAutoTerrainConversion =
                new javax.swing.JCheckBox(
                    "自动转换陆地地貌（P社 terrain/climate/topography）",
                    true);
            right.gridy = 8;
            optionsPanel.add(chkAutoTerrainConversion, right);

            chkAutoContinentConversion =
                new javax.swing.JCheckBox(
                    "自动转换大洲并生成 Continents.json",
                    true);
            right.gridy = 9;
            optionsPanel.add(chkAutoContinentConversion, right);

            chkAutoRegionConversion =
                new javax.swing.JCheckBox(
                    "自动转换地区并生成 GeographicalRegions.json",
                    true);
            right.gridy = 10;
            optionsPanel.add(chkAutoRegionConversion, right);

            right.gridy = 11;
            right.weighty = 1.0;
            optionsPanel.add(
                javax.swing.Box.createVerticalGlue(), right);

            javax.swing.JScrollPane dimensionsScroll =
                new javax.swing.JScrollPane(dimensionsPanel);
            dimensionsScroll.setBorder(
                javax.swing.BorderFactory.createEmptyBorder());
            dimensionsScroll.setHorizontalScrollBarPolicy(
                javax.swing.JScrollPane
                    .HORIZONTAL_SCROLLBAR_NEVER);
            dimensionsScroll.getVerticalScrollBar()
                .setUnitIncrement(16);

            javax.swing.JScrollPane optionsScroll =
                new javax.swing.JScrollPane(optionsPanel);
            optionsScroll.setBorder(
                javax.swing.BorderFactory.createEmptyBorder());
            optionsScroll.setHorizontalScrollBarPolicy(
                javax.swing.JScrollPane
                    .HORIZONTAL_SCROLLBAR_NEVER);
            optionsScroll.getVerticalScrollBar()
                .setUnitIncrement(16);

            columns.add(dimensionsScroll);
            columns.add(optionsScroll);
            root.add(columns, BorderLayout.CENTER);

            javax.swing.JPanel buttonPanel =
                new javax.swing.JPanel(
                    new java.awt.FlowLayout(
                        java.awt.FlowLayout.RIGHT, 8, 8));
            javax.swing.JButton btnCancel = new javax.swing.JButton("取消");
            javax.swing.JButton btnOk = new javax.swing.JButton("确定");

            btnOk.addActionListener(e -> {
                String validationError = validateSelection();
                if (validationError != null) {
                    JOptionPane.showMessageDialog(
                        this, validationError, "导出设置无效",
                        JOptionPane.ERROR_MESSAGE);
                    return;
                }
                confirmed = true;
                dispose();
            });

            btnCancel.addActionListener(e -> {
                confirmed = false;
                dispose();
            });

            buttonPanel.add(btnCancel);
            buttonPanel.add(btnOk);
            root.add(buttonPanel, BorderLayout.SOUTH);

            javax.swing.event.ChangeListener listener = e -> updateTotalSize();
            spTileWidth.addChangeListener(listener);
            spTileHeight.addChangeListener(listener);
            spBgSizeX.addChangeListener(listener);
            spBgSizeY.addChangeListener(listener);
            rbWhiteBackground.addActionListener(e -> updateBackgroundControls());
            rbPngBackground.addActionListener(e -> updateBackgroundControls());
            btnChoosePng.addActionListener(e -> chooseBackgroundPng());

            // 地块带有背景图（例如 PSD 插件提取的卫星底图）时，默认选中
            // 「切分完整PNG底图」并填入该文件。
            String presetBackground = plotManager.getBackgroundPath();
            if (presetBackground != null && !presetBackground.trim().isEmpty()) {
                File presetFile = new File(presetBackground.trim());
                if (presetFile.isFile()) {
                    backgroundPng = presetFile;
                    rbPngBackground.setSelected(true);
                    lblPngPath.setText(
                        shortenPath(presetFile.getAbsolutePath(), 68));
                    lblPngPath.setToolTipText(presetFile.getAbsolutePath());
                }
            }

            updateTotalSize();
            updateBackgroundControls();

            setContentPane(root);
            getRootPane().setDefaultButton(btnOk);
            java.awt.Rectangle usable =
                java.awt.GraphicsEnvironment
                    .getLocalGraphicsEnvironment()
                    .getMaximumWindowBounds();
            int width = Math.min(880, Math.max(620, usable.width - 40));
            int height =
                Math.min(560, Math.max(420, usable.height - 40));
            setSize(width, height);
            setMinimumSize(
                new java.awt.Dimension(
                    Math.min(720, width),
                    Math.min(440, height)));
            setResizable(true);
        }

        private void addExportSettingRow(
                javax.swing.JPanel panel,
                java.awt.GridBagConstraints gbc,
                int row,
                String label,
                java.awt.Component editor,
                String unit) {
            gbc.gridy = row;
            gbc.gridwidth = 1;
            gbc.weighty = 0.0;

            gbc.gridx = 0;
            gbc.weightx = 0.0;
            panel.add(new javax.swing.JLabel(label), gbc);

            gbc.gridx = 1;
            gbc.weightx = 1.0;
            panel.add(editor, gbc);

            gbc.gridx = 2;
            gbc.weightx = 0.0;
            panel.add(new javax.swing.JLabel(unit), gbc);
        }
        
        private void updatePlotSize() {
            if (plotManager == null || plotManager.getPlotCount() == 0) {
                lblPlotSize.setText("<html><font color='gray'>地块实际大小: 无地块数据</font></html>");
                return;
            }
            
            double[] bounds = getPlotBounds();
            int width = (int) Math.ceil(bounds[2] - bounds[0]);
            int height = (int) Math.ceil(bounds[3] - bounds[1]);
            lblPlotSize.setText("<html><b>地块实际大小: " + width + " × " + height + " 像素</b></html>");
        }
        
        private void updateTotalSize() {
            int tw = (Integer) spTileWidth.getValue();
            int th = (Integer) spTileHeight.getValue();
            int bx = (Integer) spBgSizeX.getValue();
            int by = (Integer) spBgSizeY.getValue();
            int totalW = tw * bx;
            int totalH = th * by;
            lblTotalSize.setText("<html><b>总图像大小: " + totalW + " × " + totalH + " 像素</b></html>");
            
            if (plotManager != null && plotManager.getPlotCount() > 0) {
                double[] bounds = getPlotBounds();
                double plotW = bounds[2] - bounds[0];
                double plotH = bounds[3] - bounds[1];
                double sx = totalW / plotW;
                double sy = totalH / plotH;
                lblScale.setText(
                    "<html>导出缩放: X=" + String.format("%.4f", sx)
                        + "，Y=" + String.format("%.4f", sy) + "</html>");

                double ratioChange = Math.abs(sx / sy - 1.0);
                if (ratioChange > 0.005) {
                    lblWarning.setText(
                        "<html><font color='#B06000'><b>目标宽高比不同，地块会发生非等比缩放。</b></font></html>");
                } else {
                    lblWarning.setText(
                        "<html><font color='#16733A'>目标宽高比一致，地块将等比缩放。</font></html>");
                }
            } else {
                lblScale.setText("");
                lblWarning.setText("");
            }
            updatePngValidation();
        }

        private double[] getPlotBounds() {
            double minX = Double.POSITIVE_INFINITY;
            double minY = Double.POSITIVE_INFINITY;
            double maxX = Double.NEGATIVE_INFINITY;
            double maxY = Double.NEGATIVE_INFINITY;
            for (var plot : plotManager.getAllPlots()) {
                var bounds = plot.getBounds();
                if (bounds != null) {
                    minX = Math.min(minX, bounds.getMinX());
                    minY = Math.min(minY, bounds.getMinY());
                    maxX = Math.max(maxX, bounds.getMaxX());
                    maxY = Math.max(maxY, bounds.getMaxY());
                }
            }
            return new double[]{minX, minY, maxX, maxY};
        }

        private void chooseBackgroundPng() {
            JFileChooser chooser = new JFileChooser();
            chooser.setDialogTitle("选择完整PNG底图");
            chooser.setFileFilter(
                new FileNameExtensionFilter("PNG图片 (*.png)", "png"));
            chooser.setAcceptAllFileFilterUsed(false);
            if (chooser.showOpenDialog(this) == JFileChooser.APPROVE_OPTION) {
                backgroundPng = chooser.getSelectedFile();
                String path = backgroundPng.getAbsolutePath();
                lblPngPath.setText(shortenPath(path, 68));
                lblPngPath.setToolTipText(path);
                updatePngValidation();
            }
        }

        private String shortenPath(String path, int maxLength) {
            if (path == null || path.length() <= maxLength) {
                return path;
            }
            return "..." + path.substring(path.length() - maxLength + 3);
        }

        private void updateBackgroundControls() {
            boolean pngMode = rbPngBackground.isSelected();
            btnChoosePng.setEnabled(pngMode);
            lblPngPath.setEnabled(pngMode);
            lblPngValidation.setEnabled(pngMode);
            updatePngValidation();
        }

        private void updatePngValidation() {
            if (!rbPngBackground.isSelected()) {
                lblPngValidation.setText(
                    "<html><font color='gray'>将为 main 和 mapEditor 生成纯白PNG切片。</font></html>");
                return;
            }
            if (backgroundPng == null) {
                lblPngValidation.setText(
                    "<html><font color='red'>请选择完整PNG底图。</font></html>");
                return;
            }

            int requiredWidth = getTileWidth() * getBgSizeX();
            int requiredHeight = getTileHeight() * getBgSizeY();
            try {
                Dimension actual =
                    AoHMapExporter.readPngDimensions(backgroundPng);
                if (actual.width == requiredWidth
                        && actual.height == requiredHeight) {
                    lblPngValidation.setText(
                        "<html><font color='#16733A'>PNG尺寸匹配: "
                            + actual.width + " × " + actual.height
                            + "</font></html>");
                } else {
                    lblPngValidation.setText(
                        "<html><font color='#B06000'>PNG实际尺寸 "
                            + actual.width + " × " + actual.height
                            + "，导出时自动缩放到 " + requiredWidth + " × "
                            + requiredHeight + "。</font></html>");
                }
            } catch (Exception ex) {
                lblPngValidation.setText(
                    "<html><font color='red'>PNG无法读取: "
                        + ex.getMessage() + "</font></html>");
            }
        }

        private String validateSelection() {
            if (!rbPngBackground.isSelected()) {
                return null;
            }
            if (backgroundPng == null) {
                return "请选择完整PNG底图。";
            }
            try {
                AoHMapExporter.readPngDimensions(backgroundPng);
            } catch (Exception ex) {
                return "PNG底图无法读取: " + ex.getMessage();
            }
            return null;
        }
        
        public boolean isConfirmed() {
            return confirmed;
        }
        
        public int getTileWidth() {
            return (Integer) spTileWidth.getValue();
        }
        
        public int getTileHeight() {
            return (Integer) spTileHeight.getValue();
        }
        
        public int getBgSizeX() {
            return (Integer) spBgSizeX.getValue();
        }
        
        public int getBgSizeY() {
            return (Integer) spBgSizeY.getValue();
        }

        public boolean getExportScaleFiles() {
            return chkExportScaleFiles.isSelected();
        }

        public AoHMapExporter.ExportSettings getExportSettings() {
            if (rbPngBackground.isSelected()) {
                return AoHMapExporter.ExportSettings.png(
                    getTileWidth(), getTileHeight(),
                    getBgSizeX(), getBgSizeY(), backgroundPng,
                    chkAutoProvinceConnections.isSelected(),
                    chkAutoSeaConversion.isSelected(),
                    chkAutoTerrainConversion.isSelected(),
                    chkAutoContinentConversion.isSelected(),
                    chkAutoRegionConversion.isSelected());
            }
            return AoHMapExporter.ExportSettings.white(
                getTileWidth(), getTileHeight(), getBgSizeX(), getBgSizeY(),
                chkAutoProvinceConnections.isSelected(),
                chkAutoSeaConversion.isSelected(),
                chkAutoTerrainConversion.isSelected(),
                chkAutoContinentConversion.isSelected(),
                chkAutoRegionConversion.isSelected());
        }
    }

    private void recognizePlots() {
        statusBar.setMessage("地块已识别");
    }

    private void calculateNeighbors() {
        plotManager.calculateAllNeighbors();
        statusBar.setMessage("邻接关系已计算");
        editorPanel.refreshView();
    }

    private void showMemoryStatus() {
        MemoryMonitor monitor = MemoryMonitor.getInstance();
        String report = monitor.getMemoryReport();
        JOptionPane.showMessageDialog(this, report, "内存状态", JOptionPane.INFORMATION_MESSAGE);
    }

    private void showPluginManager() {
        new PluginManagerDialog(this).setVisible(true);
    }

    private void undo() {
        statusBar.setMessage("撤销功能待实现");
    }

    private void redo() {
        statusBar.setMessage("重做功能待实现");
    }

    private void deleteSelectedPlot() {
        plotgenerator.core.PlotObject selected = editorPanel.getSelectedPlot();
        if (selected != null) {
            int confirm = JOptionPane.showConfirmDialog(this,
                    "确定要删除选中的地块吗？", "确认删除",
                    JOptionPane.YES_NO_OPTION);
            if (confirm == JOptionPane.YES_OPTION) {
                plotManager.deletePlot(selected.getId());
                editorPanel.setSelectedPlot(null);
                editorPanel.refreshView();
                layerPanel.refreshTree();
                statusBar.setMessage("地块已删除");
            }
        }
    }

    private void selectAllPlots() {
        editorPanel.selectAllPlots();
        statusBar.setMessage("已选择所有地块");
    }

    private void showAboutDialog() {
        String message = "自动化地块生成器 v1.5.5\n\n" +
                "功能特性:\n" +
                "- 支持SVG/DXF矢量图导入\n" +
                "- 自动识别封闭图形生成地块\n" +
                "- 内存优化管理\n" +
                "- 地块属性编辑\n" +
                "- 地形颜色自定义\n\n" +
                "基于Java Swing + FlatLaf开发";
        
        JOptionPane.showMessageDialog(this, message, "关于", JOptionPane.INFORMATION_MESSAGE);
    }

    private void exitApplication() {
        if (hasUnsavedChanges) {
            int result = JOptionPane.showConfirmDialog(this,
                    "项目有未保存的更改，是否保存？",
                    "确认退出",
                    JOptionPane.YES_NO_CANCEL_OPTION);
            
            if (result == JOptionPane.YES_OPTION) {
                saveProject();
            } else if (result == JOptionPane.CANCEL_OPTION) {
                return;
            }
        }
        
        saveWindowBounds();
        ConfigManager.getInstance().saveConfig();
        dispose();
        System.exit(0);
    }

    private void saveWindowBounds() {
        ConfigManager config = ConfigManager.getInstance();
        config.set(ConfigManager.KEY_WINDOW_WIDTH, getWidth());
        config.set(ConfigManager.KEY_WINDOW_HEIGHT, getHeight());
        config.set(ConfigManager.KEY_WINDOW_X, getX());
        config.set(ConfigManager.KEY_WINDOW_Y, getY());
    }

    private void restoreWindowBounds() {
        ConfigManager config = ConfigManager.getInstance();
        int width = config.getInt(ConfigManager.KEY_WINDOW_WIDTH, 1280);
        int height = config.getInt(ConfigManager.KEY_WINDOW_HEIGHT, 720);
        int x = config.getInt(ConfigManager.KEY_WINDOW_X, -1);
        int y = config.getInt(ConfigManager.KEY_WINDOW_Y, -1);
        
        setSize(width, height);
        if (x >= 0 && y >= 0) {
            setLocation(x, y);
        } else {
            setLocationRelativeTo(null);
        }
    }

    private String getFileExtension(File file) {
        String name = file.getName();
        int lastDot = name.lastIndexOf('.');
        return lastDot > 0 ? name.substring(lastDot + 1) : "";
    }

    public void setHasUnsavedChanges(boolean hasChanges) {
        this.hasUnsavedChanges = hasChanges;
        String title = "自动化地块生成器 v1.5.5";
        if (hasChanges) {
            title += " *";
        }
        if (currentFilePath != null) {
            title += " - " + new File(currentFilePath).getName();
        }
        setTitle(title);
    }
}
