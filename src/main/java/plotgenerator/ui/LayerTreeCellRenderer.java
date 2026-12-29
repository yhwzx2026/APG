package plotgenerator.ui;

import java.awt.Color;
import java.awt.Component;

import javax.swing.JLabel;
import javax.swing.JTree;
import javax.swing.tree.DefaultMutableTreeNode;
import javax.swing.tree.TreeCellRenderer;

import plotgenerator.core.PlotObject;
import plotgenerator.core.PlotType;

public class LayerTreeCellRenderer extends JLabel implements TreeCellRenderer {
    
    private static final long serialVersionUID = 1L;

    public LayerTreeCellRenderer() {
        setOpaque(true);
    }

    @Override
    public Component getTreeCellRendererComponent(JTree tree, Object value, 
            boolean sel, boolean expanded, boolean leaf, int row, boolean hasFocus) {
        
        DefaultMutableTreeNode node = (DefaultMutableTreeNode) value;
        Object userObject = node.getUserObject();
        
        if (userObject instanceof PlotObject) {
            PlotObject plot = (PlotObject) userObject;
            setText(plot.getName());
            setBackground(new Color(plot.getColorRGB()));
            setForeground(getContrastColor(new Color(plot.getColorRGB())));
        } else if (userObject instanceof PlotType) {
            PlotType type = (PlotType) userObject;
            setText(type.getDisplayName());
            setBackground(Color.WHITE);
            setForeground(Color.BLACK);
        } else if (userObject instanceof String) {
            setText((String) userObject);
            setBackground(Color.WHITE);
            setForeground(Color.BLACK);
        } else {
            setText(value.toString());
            setBackground(Color.WHITE);
            setForeground(Color.BLACK);
        }
        
        if (sel) {
            setBackground(new Color(51, 153, 255));
            setForeground(Color.WHITE);
        }
        
        return this;
    }

    private Color getContrastColor(Color color) {
        double luminance = (0.299 * color.getRed() + 0.587 * color.getGreen() + 0.114 * color.getBlue()) / 255;
        return luminance > 0.5 ? Color.BLACK : Color.WHITE;
    }
}
