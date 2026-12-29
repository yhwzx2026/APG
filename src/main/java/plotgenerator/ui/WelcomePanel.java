package plotgenerator.ui;

import java.awt.BorderLayout;
import java.awt.Color;
import java.awt.Component;
import java.awt.Dimension;
import java.awt.FlowLayout;
import java.awt.Font;
import java.awt.GridBagConstraints;
import java.awt.GridBagLayout;
import java.awt.GridLayout;
import java.awt.Insets;
import java.awt.event.ActionEvent;
import java.io.File;
import java.util.ArrayList;
import java.util.List;

import javax.swing.BorderFactory;
import javax.swing.ButtonModel;
import javax.swing.JButton;
import javax.swing.Box;
import javax.swing.BoxLayout;
import javax.swing.JLabel;
import javax.swing.JMenuItem;
import javax.swing.JPanel;
import javax.swing.JScrollPane;
import javax.swing.SwingConstants;

import plotgenerator.util.ConfigManager;

/**
 * Dark welcome surface inspired by the VS Code start page.
 *
 * <p>The page keeps the existing actions and recent-project behavior, while
 * using a quieter editor-like layout instead of a centered wizard panel.</p>
 */
public class WelcomePanel extends JPanel {

    private static final long serialVersionUID = 1L;

    private static final Color BACKGROUND = new Color(24, 24, 24);
    private static final Color RAIL_BACKGROUND = new Color(30, 30, 30);
    private static final Color TAB_BACKGROUND = new Color(37, 37, 38);
    private static final Color ROW_BACKGROUND = new Color(45, 45, 46);
    private static final Color ROW_HOVER = new Color(55, 55, 56);
    private static final Color BORDER = new Color(52, 52, 52);
    private static final Color FOREGROUND = new Color(204, 204, 204);
    private static final Color MUTED = new Color(133, 133, 133);
    private static final Color BLUE = new Color(55, 148, 255);
    private static final Color ORANGE = new Color(206, 145, 120);

    private static final Font UI_FONT =
        new Font("Microsoft YaHei UI", Font.PLAIN, 13);
    private static final Font UI_BOLD_FONT =
        new Font("Microsoft YaHei UI", Font.BOLD, 13);
    private static final Font TITLE_FONT =
        new Font("Microsoft YaHei UI", Font.PLAIN, 30);

    private final MainFrame mainFrame;
    private JPanel recentFilesPanel;
    private JButton paradoxButton;

    public WelcomePanel(MainFrame mainFrame) {
        this.mainFrame = mainFrame;
        initializeUI();
    }

    private void initializeUI() {
        setLayout(new BorderLayout());
        setBackground(BACKGROUND);

        add(createActivityRail(), BorderLayout.WEST);
        add(createWelcomeWorkspace(), BorderLayout.CENTER);
    }

    private JPanel createActivityRail() {
        JPanel rail = new JPanel();
        rail.setLayout(new BorderLayout());
        rail.setBackground(RAIL_BACKGROUND);
        rail.setBorder(BorderFactory.createMatteBorder(0, 0, 0, 1, BORDER));
        rail.setPreferredSize(new Dimension(48, 0));

        JPanel topButtons = new JPanel(new GridLayout(0, 1, 0, 2));
        topButtons.setOpaque(false);
        topButtons.setBorder(BorderFactory.createEmptyBorder(8, 0, 0, 0));
        topButtons.add(createRailButton("▣", "打开矢量文件", e ->
            mainFrame.importVectorGraphics()));
        topButtons.add(createRailButton("⌕", "查找与定位", e ->
            mainFrame.showFindDialog()));
        topButtons.add(createRailButton("⑂", "地图转换", e ->
            showParadoxPopup((Component) e.getSource())));
        topButtons.add(createRailButton("▶", "运行导出", e ->
            mainFrame.exportAoHMap()));
        topButtons.add(createRailButton("▤", "项目文件", e ->
            mainFrame.openProject()));
        rail.add(topButtons, BorderLayout.NORTH);

        JPanel bottomButtons = new JPanel(new GridLayout(0, 1, 0, 2));
        bottomButtons.setOpaque(false);
        bottomButtons.setBorder(BorderFactory.createEmptyBorder(0, 0, 8, 0));
        bottomButtons.add(createRailButton("◉", "账户", e ->
            mainFrame.showAccountDialog()));
        bottomButtons.add(createRailButton("⚙", "设置", e ->
            mainFrame.showSettingsDialog()));
        rail.add(bottomButtons, BorderLayout.SOUTH);
        return rail;
    }

    private JButton createRailButton(
            String icon, String tooltip,
            java.awt.event.ActionListener listener) {
        JButton button = new JButton(icon);
        button.setFont(new Font("Segoe UI Symbol", Font.PLAIN, 20));
        button.setForeground(MUTED);
        button.setToolTipText(tooltip);
        button.setPreferredSize(new Dimension(48, 42));
        button.setMinimumSize(new Dimension(48, 42));
        button.setMaximumSize(new Dimension(48, 42));
        button.setBorder(BorderFactory.createEmptyBorder());
        button.setContentAreaFilled(false);
        button.setFocusPainted(false);
        button.setOpaque(false);
        if (listener != null) {
            button.addActionListener(listener);
        }
        button.addChangeListener(e -> {
            ButtonModel model = button.getModel();
            button.setForeground(model.isRollover() ? FOREGROUND : MUTED);
        });
        return button;
    }

    private JPanel createWelcomeWorkspace() {
        JPanel workspace = new JPanel(new BorderLayout());
        workspace.setBackground(BACKGROUND);
        workspace.add(createWelcomeTab(), BorderLayout.NORTH);

        JPanel content = new JPanel(new GridBagLayout());
        content.setBackground(BACKGROUND);
        content.setBorder(BorderFactory.createEmptyBorder(68, 76, 42, 76));

        JPanel columns = new JPanel(new GridLayout(1, 2, 82, 0));
        columns.setOpaque(false);
        columns.setPreferredSize(new Dimension(980, 480));
        columns.add(createLaunchColumn());
        columns.add(createTutorialColumn());

        GridBagConstraints gbc = new GridBagConstraints();
        gbc.gridx = 0;
        gbc.gridy = 0;
        gbc.weightx = 1.0;
        gbc.weighty = 1.0;
        gbc.fill = GridBagConstraints.BOTH;
        content.add(columns, gbc);

        JScrollPane scrollPane = new JScrollPane(content);
        scrollPane.setBorder(BorderFactory.createEmptyBorder());
        scrollPane.setBackground(BACKGROUND);
        scrollPane.getViewport().setBackground(BACKGROUND);
        scrollPane.getVerticalScrollBar().setUnitIncrement(20);
        workspace.add(scrollPane, BorderLayout.CENTER);
        return workspace;
    }

    private JPanel createWelcomeTab() {
        JPanel tabBar = new JPanel(new FlowLayout(FlowLayout.LEFT, 0, 0));
        tabBar.setBackground(new Color(31, 31, 31));
        tabBar.setPreferredSize(new Dimension(0, 38));

        JPanel tab = new JPanel(new BorderLayout(8, 0));
        tab.setBackground(TAB_BACKGROUND);
        tab.setBorder(BorderFactory.createMatteBorder(0, 0, 1, 1, BORDER));
        tab.setPreferredSize(new Dimension(122, 38));

        JLabel tabIcon = new JLabel("◆");
        tabIcon.setForeground(BLUE);
        tabIcon.setBorder(BorderFactory.createEmptyBorder(0, 10, 0, 0));
        tab.add(tabIcon, BorderLayout.WEST);

        JLabel tabTitle = new JLabel("欢迎");
        tabTitle.setFont(UI_FONT);
        tabTitle.setForeground(FOREGROUND);
        tab.add(tabTitle, BorderLayout.CENTER);

        JLabel close = new JLabel("×");
        close.setFont(new Font("Segoe UI Symbol", Font.PLAIN, 17));
        close.setForeground(MUTED);
        close.setBorder(BorderFactory.createEmptyBorder(0, 0, 0, 9));
        tab.add(close, BorderLayout.EAST);
        tabBar.add(tab);
        return tabBar;
    }

    private JPanel createLaunchColumn() {
        JPanel column = new JPanel();
        column.setLayout(new BoxLayout(column, BoxLayout.Y_AXIS));
        column.setOpaque(false);

        JLabel title = new JLabel("自动化地块生成器");
        title.setFont(TITLE_FONT);
        title.setForeground(FOREGROUND);
        column.add(title);

        JLabel subtitle = new JLabel("编辑进化");
        subtitle.setFont(new Font("Microsoft YaHei UI", Font.PLAIN, 16));
        subtitle.setForeground(MUTED);
        column.add(BoxSpacer.vertical(3));
        column.add(subtitle);
        column.add(BoxSpacer.vertical(25));

        column.add(sectionLabel("启动"));
        column.add(BoxSpacer.vertical(8));
        column.add(createLinkButton("＋", "新建地图项目...", e ->
            mainFrame.importVectorGraphics()));
        column.add(createLinkButton("↗", "打开文件...", e ->
            mainFrame.importVectorGraphics()));
        column.add(createLinkButton("▣", "打开项目...", e ->
            mainFrame.openProject()));
        paradoxButton = createLinkButton("", "P社四萌地图转换", e ->
            showParadoxPopup((Component) e.getSource()));
        column.add(paradoxButton);

        column.add(BoxSpacer.vertical(28));
        column.add(sectionLabel("最近"));
        column.add(BoxSpacer.vertical(7));

        recentFilesPanel = new JPanel(new BorderLayout());
        recentFilesPanel.setOpaque(false);
        recentFilesPanel.setPreferredSize(new Dimension(440, 190));
        column.add(recentFilesPanel);
        refreshRecentFiles();

        return column;
    }

    private JPanel createTutorialColumn() {
        JPanel column = new JPanel();
        column.setLayout(new BoxLayout(column, BoxLayout.Y_AXIS));
        column.setOpaque(false);

        column.add(sectionLabel("演练"));
        column.add(BoxSpacer.vertical(10));
        column.add(createWorkflowRow(
            "◆", "P社地图转换",
            "载入 HOI4、欧陆风云、欧陆风云5、英白拉多、维多利亚3或王国风云3地图",
            e -> showParadoxPopup((Component) e.getSource())));
        column.add(BoxSpacer.vertical(10));
        column.add(createWorkflowRow(
            "✦", "矢量地图导入", "从 SVG、DXF 或手绘线稿开始新的地图项目",
            e -> mainFrame.importVectorGraphics()));
        column.add(BoxSpacer.vertical(10));
        column.add(createWorkflowRow(
            "◈", "项目工作区", "打开已有 AoH3 项目并继续编辑地块与属性",
            e -> mainFrame.openProject()));
        column.add(BoxSpacer.vertical(10));
        column.add(createWorkflowRow(
            "↥", "导出 AoH3", "将当前项目整理为可直接使用的地图数据",
            e -> mainFrame.exportAoHMap()));
        column.add(BoxSpacer.vertical(10));
        column.add(createWorkflowRow(
            "▶", "导出为其他格式",
            "把当前地块导出为任意已注册格式：P社游戏、AoC2 等插件格式、GeoJSON…",
            e -> mainFrame.exportToOtherFormat()));
        column.add(BoxSpacer.vertical(10));
        column.add(createWorkflowRow(
            "⇄", "地块格式转换",
            "在任意两种地块格式之间互转：P社游戏、矢量图、项目文件、AoH3",
            e -> mainFrame.showFormatConversion()));

        JButton more = createTextLink(
            "更多...",
            e -> mainFrame.showMoreActions((Component) e.getSource()));
        more.setAlignmentX(LEFT_ALIGNMENT);
        column.add(BoxSpacer.vertical(8));
        column.add(more);
        return column;
    }

    private JLabel sectionLabel(String text) {
        JLabel label = new JLabel(text);
        label.setFont(new Font("Microsoft YaHei UI", Font.PLAIN, 18));
        label.setForeground(FOREGROUND);
        label.setAlignmentX(LEFT_ALIGNMENT);
        return label;
    }

    private JButton createLinkButton(
            String icon, String text, java.awt.event.ActionListener listener) {
        String label = icon == null || icon.isEmpty()
            ? text
            : icon + "  " + text;
        JButton button = new JButton(label);
        button.setFont(UI_FONT);
        button.setForeground(BLUE);
        button.setHorizontalAlignment(SwingConstants.LEFT);
        button.setAlignmentX(LEFT_ALIGNMENT);
        button.setBorder(BorderFactory.createEmptyBorder(5, 0, 5, 0));
        button.setContentAreaFilled(false);
        button.setFocusPainted(false);
        button.setOpaque(false);
        if (listener != null) {
            button.addActionListener(listener);
        }
        button.addChangeListener(e -> {
            ButtonModel model = button.getModel();
            button.setForeground(model.isRollover()
                ? FOREGROUND : BLUE);
        });
        return button;
    }

    private JButton createTextLink(
            String text,
            java.awt.event.ActionListener listener) {
        return createLinkButton("", text, listener);
    }

    private JButton createWorkflowRow(
            String icon,
            String title,
            String description,
            java.awt.event.ActionListener listener) {
        String html = "<html><table cellpadding='0' cellspacing='0'>"
            + "<tr><td width='28'><font color='#3794ff' size='5'>"
            + icon
            + "</font></td><td><font color='#d4d4d4'><b>"
            + title
            + "</b></font><br><font color='#a0a0a0' size='3'>"
            + description
            + "</font></td></tr></table></html>";
        JButton button = new JButton(html);
        button.setFont(UI_FONT);
        button.setHorizontalAlignment(SwingConstants.LEFT);
        button.setVerticalAlignment(SwingConstants.CENTER);
        button.setAlignmentX(LEFT_ALIGNMENT);
        button.setPreferredSize(new Dimension(440, 58));
        button.setMinimumSize(new Dimension(260, 58));
        button.setMaximumSize(new Dimension(Integer.MAX_VALUE, 58));
        button.setBorder(BorderFactory.createEmptyBorder(8, 10, 8, 10));
        button.setBackground(ROW_BACKGROUND);
        button.setContentAreaFilled(true);
        button.setFocusPainted(false);
        button.setOpaque(true);
        if (listener != null) {
            button.addActionListener(listener);
        }
        button.addChangeListener(e -> {
            ButtonModel model = button.getModel();
            button.setBackground(model.isRollover()
                ? ROW_HOVER : ROW_BACKGROUND);
        });
        return button;
    }

    private void showParadoxPopup(Component anchor) {
        javax.swing.JPopupMenu popup = new javax.swing.JPopupMenu();
        for (plotgenerator.plugin.ConversionMode mode
                : plotgenerator.plugin.ConversionModeRegistry.getInstance().getEnabledModes()) {
            addParadoxItem(popup, mode.getDisplayName(), e ->
                mainFrame.importConversionMode(mode));
        }
        popup.show(anchor, 0, anchor.getHeight());
    }

    private void addParadoxItem(
            javax.swing.JPopupMenu popup,
            String text,
            java.awt.event.ActionListener listener) {
        JMenuItem item = new JMenuItem(text);
        item.setFont(UI_FONT);
        item.addActionListener(listener);
        popup.add(item);
    }

    public void refreshRecentFiles() {
        recentFilesPanel.removeAll();
        List<String> recentFiles = getRecentFiles();

        if (recentFiles.isEmpty()) {
            recentFilesPanel.add(
                createMutedLabel("暂无最近打开的项目"),
                BorderLayout.NORTH);
        } else {
            JPanel listPanel = new JPanel();
            listPanel.setLayout(new BoxLayout(listPanel, BoxLayout.Y_AXIS));
            listPanel.setOpaque(false);

            int count = 0;
            for (String filePath : recentFiles) {
                if (count >= 10) break;
                File file = new File(filePath);
                if (!file.exists()) continue;
                listPanel.add(createRecentFileButton(file));
                count++;
            }

            if (count == 0) {
                recentFilesPanel.add(
                    createMutedLabel("暂无最近打开的项目"),
                    BorderLayout.NORTH);
            } else {
                JScrollPane scrollPane = new JScrollPane(listPanel);
                scrollPane.setBorder(BorderFactory.createEmptyBorder());
                scrollPane.setBackground(BACKGROUND);
                scrollPane.getViewport().setBackground(BACKGROUND);
                scrollPane.getVerticalScrollBar().setUnitIncrement(16);
                recentFilesPanel.add(scrollPane, BorderLayout.CENTER);
            }
        }

        recentFilesPanel.revalidate();
        recentFilesPanel.repaint();
    }

    private JLabel createMutedLabel(String text) {
        JLabel label = new JLabel(text);
        label.setFont(UI_FONT);
        label.setForeground(MUTED);
        return label;
    }

    private JButton createRecentFileButton(File file) {
        String name = escapeHtml(file.getName());
        String path = escapeHtml(file.getParent());
        JButton button = new JButton(
            "<html><font color='#3794ff'><b>" + name
                + "</b></font><br><font color='#858585' size='3'>"
                + path + "</font></html>");
        button.setFont(UI_FONT);
        button.setHorizontalAlignment(SwingConstants.LEFT);
        button.setAlignmentX(LEFT_ALIGNMENT);
        button.setPreferredSize(new Dimension(440, 43));
        button.setMaximumSize(new Dimension(Integer.MAX_VALUE, 43));
        button.setBorder(BorderFactory.createEmptyBorder(2, 0, 2, 0));
        button.setContentAreaFilled(false);
        button.setFocusPainted(false);
        button.setOpaque(false);
        button.addChangeListener(e -> {
            if (button.getModel().isRollover()) {
                button.setBackground(ROW_BACKGROUND);
                button.setContentAreaFilled(true);
            } else {
                button.setContentAreaFilled(false);
            }
        });
        button.addActionListener(e -> mainFrame.loadProject(file));
        return button;
    }

    private String escapeHtml(String value) {
        if (value == null) return "";
        return value.replace("&", "&amp;")
            .replace("<", "&lt;")
            .replace(">", "&gt;")
            .replace("\"", "&quot;");
    }

    private List<String> getRecentFiles() {
        ConfigManager config = ConfigManager.getInstance();
        String recentStr = config.getString(ConfigManager.KEY_RECENT_FILES);
        List<String> files = new ArrayList<>();

        if (recentStr != null && !recentStr.isEmpty()) {
            for (String part : recentStr.split("\\|")) {
                String trimmed = part.trim();
                if (!trimmed.isEmpty()) files.add(trimmed);
            }
        }
        return files;
    }

    /**
     * Small local spacer helper for the welcome page.
     */
    private static final class BoxSpacer {
        private BoxSpacer() {
        }

        private static Component vertical(int height) {
            return Box.createRigidArea(new Dimension(1, height));
        }
    }
}
