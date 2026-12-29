package plotgenerator.ui;

import java.awt.BorderLayout;
import java.awt.Color;
import java.awt.Dimension;
import java.awt.FlowLayout;
import java.awt.Font;
import java.awt.event.ActionEvent;
import java.awt.event.ActionListener;
import java.util.HashSet;
import java.util.List;
import java.util.Set;

import javax.swing.BorderFactory;
import javax.swing.JButton;
import javax.swing.JColorChooser;
import javax.swing.JComboBox;
import javax.swing.JLabel;
import javax.swing.JOptionPane;
import javax.swing.JPanel;
import javax.swing.JScrollPane;
import javax.swing.JTextArea;
import javax.swing.JTextField;

import plotgenerator.core.PlotObject;
import plotgenerator.core.PlotManager;
import plotgenerator.core.PlotType;

public class PropertyPanel extends JPanel {
    
    private static final long serialVersionUID = 1L;
    
    private final PlotManager plotManager;
    private final PlotEditorPanel editorPanel;
    
    private PlotObject currentPlot;
    private List<PlotObject> selectedPlots;
    
    private JTextField idField;
    private JTextField nameField;
    private JComboBox<PlotType> typeComboBox;
    private JTextField areaField;
    private JTextField centerField;
    private JButton colorButton;
    private JTextArea propertiesArea;
    private JButton saveButton;
    private JButton resetButton;
    private JButton batchTypeButton;
    private JLabel selectionLabel;
    private JLabel typeWarningLabel;
    private JButton addTerrainBtn;
    private JButton manageTerrainsBtn;
    
    public PropertyPanel(PlotManager plotManager, PlotEditorPanel editorPanel) {
        this.plotManager = plotManager;
        this.editorPanel = editorPanel;
        this.selectedPlots = new java.util.ArrayList<>();
        
        setLayout(new BorderLayout());
        setBorder(BorderFactory.createTitledBorder("属性面板"));
        setPreferredSize(new Dimension(250, 0));
        
        initializeComponents();
        layoutComponents();
    }

    private void initializeComponents() {
        idField = new JTextField();
        idField.setEditable(false);
        
        nameField = new JTextField();
        
        typeComboBox = new JComboBox<>(PlotType.values());
        
        areaField = new JTextField();
        areaField.setEditable(false);
        
        centerField = new JTextField();
        centerField.setEditable(false);
        
        colorButton = new JButton("选择颜色");
        colorButton.setBackground(Color.GRAY);
        colorButton.addActionListener(new ActionListener() {
            @Override
            public void actionPerformed(ActionEvent e) {
                chooseColor();
            }
        });
        
        propertiesArea = new JTextArea(5, 20);
        propertiesArea.setEditable(false);
        
        saveButton = new JButton("保存");
        saveButton.addActionListener(e -> saveProperties());
        
        resetButton = new JButton("重置");
        resetButton.addActionListener(e -> resetProperties());
        
        batchTypeButton = new JButton("批量设置类型");
        batchTypeButton.addActionListener(e -> batchSetType());
        batchTypeButton.setEnabled(false);
        
        selectionLabel = new JLabel("已选择: 0 个地块");
        selectionLabel.setFont(new Font("Microsoft YaHei UI", Font.BOLD, 12));
        
        typeWarningLabel = new JLabel("");
        typeWarningLabel.setFont(new Font("Microsoft YaHei UI", Font.PLAIN, 11));
        typeWarningLabel.setForeground(new Color(200, 120, 0));
        
        addTerrainBtn = new JButton("添加地形");
        addTerrainBtn.addActionListener(e -> addCustomTerrain());
        
        manageTerrainsBtn = new JButton("管理地形");
        manageTerrainsBtn.addActionListener(e -> manageCustomTerrains());
    }

    private void layoutComponents() {
        JPanel formPanel = new JPanel();
        formPanel.setLayout(new BorderLayout());
        
        JPanel fieldsPanel = new JPanel();
        fieldsPanel.setLayout(new java.awt.GridLayout(0, 2, 5, 5));
        fieldsPanel.setBorder(BorderFactory.createEmptyBorder(10, 10, 10, 10));
        
        fieldsPanel.add(new JLabel("ID:"));
        fieldsPanel.add(idField);
        
        fieldsPanel.add(new JLabel("名称:"));
        fieldsPanel.add(nameField);
        
        fieldsPanel.add(new JLabel("类型:"));
        fieldsPanel.add(typeComboBox);
        
        fieldsPanel.add(new JLabel("面积:"));
        fieldsPanel.add(areaField);
        
        fieldsPanel.add(new JLabel("中心点:"));
        fieldsPanel.add(centerField);
        
        fieldsPanel.add(new JLabel("颜色:"));
        fieldsPanel.add(colorButton);
        
        formPanel.add(fieldsPanel, BorderLayout.NORTH);
        
        JScrollPane scrollPane = new JScrollPane(propertiesArea);
        scrollPane.setBorder(BorderFactory.createTitledBorder("详细信息"));
        formPanel.add(scrollPane, BorderLayout.CENTER);
        
        JPanel terrainPanel = new JPanel(new FlowLayout(FlowLayout.LEFT, 5, 2));
        terrainPanel.setBorder(BorderFactory.createTitledBorder("地形颜色"));
        terrainPanel.add(addTerrainBtn);
        terrainPanel.add(manageTerrainsBtn);
        
        JPanel buttonPanel = new JPanel(new FlowLayout(FlowLayout.RIGHT));
        buttonPanel.add(resetButton);
        buttonPanel.add(saveButton);
        
        JPanel batchPanel = new JPanel(new BorderLayout());
        batchPanel.add(selectionLabel, BorderLayout.WEST);
        batchPanel.add(batchTypeButton, BorderLayout.EAST);
        
        JPanel warningPanel = new JPanel(new BorderLayout());
        warningPanel.add(typeWarningLabel, BorderLayout.WEST);
        
        JPanel southPanel = new JPanel(new BorderLayout());
        southPanel.add(terrainPanel, BorderLayout.NORTH);
        southPanel.add(warningPanel, BorderLayout.CENTER);
        southPanel.add(batchPanel, BorderLayout.SOUTH);
        
        JPanel bottomPanel = new JPanel(new BorderLayout());
        bottomPanel.add(southPanel, BorderLayout.NORTH);
        bottomPanel.add(buttonPanel, BorderLayout.SOUTH);
        
        formPanel.add(bottomPanel, BorderLayout.SOUTH);
        
        add(formPanel, BorderLayout.CENTER);
    }

    public void updatePlot(PlotObject plot) {
        this.currentPlot = plot;
        
        if (plot == null) {
            clearFields();
            return;
        }
        
        idField.setText(String.valueOf(plot.getId()));
        nameField.setText(plot.getName());
        typeComboBox.setSelectedItem(plot.getType());
        areaField.setText(String.format("%.2f", plot.getArea()));
        
        if (plot.getCenter() != null) {
            centerField.setText(String.format("(%.2f, %.2f)", plot.getCenter().x, plot.getCenter().y));
        } else {
            centerField.setText("-");
        }
        
        colorButton.setBackground(new Color(plot.getColorRGB()));
        
        StringBuilder details = new StringBuilder();
        details.append("点数: ").append(plot.getPointCount()).append("\n");
        details.append("邻接数: ").append(plot.getNeighbors().size()).append("\n");
        if (plot.getBounds() != null) {
            details.append(String.format("边界: (%.1f, %.1f) - (%.1f, %.1f)\n",
                    plot.getBounds().getX(), plot.getBounds().getY(),
                    plot.getBounds().getX() + plot.getBounds().getWidth(),
                    plot.getBounds().getY() + plot.getBounds().getHeight()));
        }
        
        if (!plot.getProperties().isEmpty()) {
            details.append("\n自定义属性:\n");
            for (java.util.Map.Entry<String, Object> entry : plot.getProperties().entrySet()) {
                details.append("  ").append(entry.getKey()).append(": ").append(entry.getValue()).append("\n");
            }
        }
        
        propertiesArea.setText(details.toString());
    }
    
    public void updateSelectedPlots(List<PlotObject> plots) {
        this.selectedPlots = new java.util.ArrayList<>(plots);
        selectionLabel.setText("已选择: " + selectedPlots.size() + " 个地块");
        batchTypeButton.setEnabled(selectedPlots.size() > 1);
        
        if (selectedPlots.size() > 1) {
            Set<PlotType> types = new HashSet<>();
            for (PlotObject p : selectedPlots) {
                types.add(p.getType());
            }
            if (types.size() > 1) {
                typeWarningLabel.setText("当前选中地块包含不同类型");
            } else {
                typeWarningLabel.setText("");
            }
        } else {
            typeWarningLabel.setText("");
        }
    }

    private void clearFields() {
        idField.setText("");
        nameField.setText("");
        typeComboBox.setSelectedIndex(0);
        areaField.setText("");
        centerField.setText("");
        colorButton.setBackground(Color.GRAY);
        propertiesArea.setText("未选中地块");
    }

    private void chooseColor() {
        Color currentColor = colorButton.getBackground();
        Color newColor = JColorChooser.showDialog(this, "选择颜色", currentColor);
        if (newColor != null) {
            colorButton.setBackground(newColor);
        }
    }

    private void saveProperties() {
        if (currentPlot == null) {
            return;
        }
        
        currentPlot.setName(nameField.getText());
        currentPlot.setType((PlotType) typeComboBox.getSelectedItem());
        currentPlot.setColorRGB(colorButton.getBackground().getRGB());
        
        plotManager.updatePlot(currentPlot);
        editorPanel.refreshView();
    }
    
    private void batchSetType() {
        if (selectedPlots.size() <= 1) {
            JOptionPane.showMessageDialog(this, "请先框选多个地块", "提示", JOptionPane.INFORMATION_MESSAGE);
            return;
        }
        
        PlotType selectedType = (PlotType) typeComboBox.getSelectedItem();
        
        int result = JOptionPane.showConfirmDialog(this, 
            "确定将 " + selectedPlots.size() + " 个地块的类型设置为 \"" + selectedType.getDisplayName() + "\"？",
            "批量设置类型", 
            JOptionPane.YES_NO_OPTION);
        
        if (result == JOptionPane.YES_OPTION) {
            for (PlotObject plot : selectedPlots) {
                plot.setType(selectedType);
                plotManager.updatePlot(plot);
            }
            editorPanel.refreshView();
            typeWarningLabel.setText("");
            JOptionPane.showMessageDialog(this, 
                "已成功设置 " + selectedPlots.size() + " 个地块的类型", 
                "完成", JOptionPane.INFORMATION_MESSAGE);
        }
    }
    
    private void addCustomTerrain() {
        String name = JOptionPane.showInputDialog(this, "输入地形名称:", "添加自定义地形", JOptionPane.QUESTION_MESSAGE);
        if (name == null || name.trim().isEmpty()) return;
        
        Color color = JColorChooser.showDialog(this, "选择地形颜色", Color.GRAY);
        if (color == null) return;
        
        PlotType.addCustomTerrain(name.trim(), color.getRGB());
        JOptionPane.showMessageDialog(this, 
            "已添加自定义地形: " + name, "完成", JOptionPane.INFORMATION_MESSAGE);
    }
    
    private void manageCustomTerrains() {
        List<PlotType.CustomTerrain> terrains = PlotType.getCustomTerrains();
        if (terrains.isEmpty()) {
            JOptionPane.showMessageDialog(this, "暂无自定义地形", "管理地形", JOptionPane.INFORMATION_MESSAGE);
            return;
        }
        
        StringBuilder sb = new StringBuilder("自定义地形列表:\n\n");
        for (int i = 0; i < terrains.size(); i++) {
            PlotType.CustomTerrain t = terrains.get(i);
            sb.append(String.format("%d. %s (颜色: #%06X)\n", i + 1, t.getName(), t.getColor()));
        }
        
        JOptionPane.showMessageDialog(this, sb.toString(), "管理地形", JOptionPane.INFORMATION_MESSAGE);
    }

    private void resetProperties() {
        updatePlot(currentPlot);
    }
}
