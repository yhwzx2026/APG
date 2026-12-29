package plotgenerator.ui;

import java.awt.BorderLayout;
import java.awt.Dimension;
import java.text.DecimalFormat;

import javax.swing.BorderFactory;
import javax.swing.JLabel;
import javax.swing.JPanel;

import plotgenerator.memory.MemoryMonitor.MemoryStatus;

public class StatusBar extends JPanel {
    
    private static final long serialVersionUID = 1L;
    
    private JLabel messageLabel;
    private JLabel memoryLabel;
    private JLabel plotCountLabel;
    private DecimalFormat memoryFormat;

    public StatusBar() {
        setLayout(new BorderLayout());
        setBackground(new java.awt.Color(30, 30, 30));
        setForeground(new java.awt.Color(153, 153, 153));
        setBorder(BorderFactory.createMatteBorder(
            1, 0, 0, 0, new java.awt.Color(52, 52, 52)));
        setPreferredSize(new Dimension(0, 25));
        
        memoryFormat = new DecimalFormat("#0.0");
        
        initializeComponents();
        layoutComponents();
    }

    private void initializeComponents() {
        messageLabel = new JLabel("就绪");
        memoryLabel = new JLabel("内存: --");
        plotCountLabel = new JLabel("地块: 0");
        messageLabel.setForeground(new java.awt.Color(153, 153, 153));
        memoryLabel.setForeground(new java.awt.Color(153, 153, 153));
        plotCountLabel.setForeground(new java.awt.Color(153, 153, 153));
    }

    private void layoutComponents() {
        JPanel leftPanel = new JPanel(new BorderLayout());
        leftPanel.setOpaque(false);
        leftPanel.add(messageLabel, BorderLayout.WEST);
        leftPanel.setBorder(BorderFactory.createEmptyBorder(2, 5, 2, 5));
        
        JPanel rightPanel = new JPanel(new BorderLayout());
        rightPanel.setOpaque(false);
        rightPanel.add(plotCountLabel, BorderLayout.WEST);
        JLabel separator = new JLabel("  |  ");
        separator.setForeground(new java.awt.Color(80, 80, 80));
        rightPanel.add(separator, BorderLayout.CENTER);
        rightPanel.add(memoryLabel, BorderLayout.EAST);
        rightPanel.setBorder(BorderFactory.createEmptyBorder(2, 5, 2, 5));
        
        add(leftPanel, BorderLayout.WEST);
        add(rightPanel, BorderLayout.EAST);
    }

    public void setMessage(String message) {
        messageLabel.setText(message != null ? message : "就绪");
    }

    public void updateMemoryStatus(MemoryStatus status) {
        if (status == null) {
            memoryLabel.setText("内存: --");
            return;
        }
        
        String usedMB = memoryFormat.format(status.getUsedMemoryMB());
        String maxMB = memoryFormat.format(status.getMaxMemoryMB());
        double usagePercent = status.getUsageRatio() * 100;
        
        String memoryText = String.format("内存: %s/%s MB (%.1f%%)", usedMB, maxMB, usagePercent);
        memoryLabel.setText(memoryText);
        
        if (usagePercent > 80) {
            memoryLabel.setForeground(new java.awt.Color(244, 135, 113));
        } else if (usagePercent > 60) {
            memoryLabel.setForeground(new java.awt.Color(220, 190, 120));
        } else {
            memoryLabel.setForeground(new java.awt.Color(137, 209, 133));
        }
    }

    public void updatePlotCount(int count) {
        plotCountLabel.setText("地块: " + count);
    }
}
