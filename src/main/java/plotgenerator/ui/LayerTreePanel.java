package plotgenerator.ui;

import java.awt.BorderLayout;
import java.awt.Dimension;
import java.awt.event.ActionEvent;
import java.awt.event.ActionListener;
import java.awt.event.MouseAdapter;
import java.awt.event.MouseEvent;

import javax.swing.BorderFactory;
import javax.swing.JCheckBox;
import javax.swing.JMenuItem;
import javax.swing.JPanel;
import javax.swing.JPopupMenu;
import javax.swing.JScrollPane;
import javax.swing.JTree;
import javax.swing.tree.DefaultMutableTreeNode;
import javax.swing.tree.DefaultTreeModel;
import javax.swing.tree.TreePath;

import plotgenerator.core.PlotObject;
import plotgenerator.core.PlotManager;
import plotgenerator.core.PlotType;

public class LayerTreePanel extends JPanel {
    
    private static final long serialVersionUID = 1L;
    
    private final PlotManager plotManager;
    private final PlotEditorPanel editorPanel;
    
    private JTree layerTree;
    private DefaultMutableTreeNode rootNode;
    private DefaultMutableTreeNode plotsNode;
    private DefaultTreeModel treeModel;

    public LayerTreePanel(PlotManager plotManager, PlotEditorPanel editorPanel) {
        this.plotManager = plotManager;
        this.editorPanel = editorPanel;
        
        setLayout(new BorderLayout());
        setBorder(BorderFactory.createTitledBorder("图层"));
        setPreferredSize(new Dimension(200, 0));
        
        initializeTree();
        layoutComponents();
    }

    private void initializeTree() {
        rootNode = new DefaultMutableTreeNode("项目");
        plotsNode = new DefaultMutableTreeNode("地块");
        rootNode.add(plotsNode);
        
        treeModel = new DefaultTreeModel(rootNode);
        layerTree = new JTree(treeModel);
        
        layerTree.setCellRenderer(new LayerTreeCellRenderer());
        
        layerTree.addMouseListener(new MouseAdapter() {
            @Override
            public void mouseClicked(MouseEvent e) {
                if (e.getClickCount() == 1) {
                    handleTreeClick(e);
                } else if (e.getClickCount() == 2) {
                    handleTreeDoubleClick(e);
                }
            }
            
            @Override
            public void mousePressed(MouseEvent e) {
                if (e.isPopupTrigger()) {
                    showPopupMenu(e);
                }
            }
            
            @Override
            public void mouseReleased(MouseEvent e) {
                if (e.isPopupTrigger()) {
                    showPopupMenu(e);
                }
            }
        });
    }

    private void layoutComponents() {
        JScrollPane scrollPane = new JScrollPane(layerTree);
        add(scrollPane, BorderLayout.CENTER);
    }

    public void refreshTree() {
        plotsNode.removeAllChildren();
        
        for (PlotType type : PlotType.values()) {
            DefaultMutableTreeNode typeNode = new DefaultMutableTreeNode(type.getDisplayName());
            boolean hasPlots = false;
            
            for (PlotObject plot : plotManager.getPlotsByType(type)) {
                DefaultMutableTreeNode plotNode = new DefaultMutableTreeNode(plot);
                typeNode.add(plotNode);
                hasPlots = true;
            }
            
            if (hasPlots) {
                plotsNode.add(typeNode);
            }
        }
        
        treeModel.reload();
        expandAll();
    }

    private void expandAll() {
        for (int i = 0; i < layerTree.getRowCount(); i++) {
            layerTree.expandRow(i);
        }
    }

    private void handleTreeClick(MouseEvent e) {
        TreePath path = layerTree.getPathForLocation(e.getX(), e.getY());
        if (path == null) {
            return;
        }
        
        DefaultMutableTreeNode node = (DefaultMutableTreeNode) path.getLastPathComponent();
        Object userObject = node.getUserObject();
        
        if (userObject instanceof PlotObject) {
            PlotObject plot = (PlotObject) userObject;
            editorPanel.setSelectedPlot(plot);
        }
    }

    private void handleTreeDoubleClick(MouseEvent e) {
        TreePath path = layerTree.getPathForLocation(e.getX(), e.getY());
        if (path == null) {
            return;
        }
        
        DefaultMutableTreeNode node = (DefaultMutableTreeNode) path.getLastPathComponent();
        Object userObject = node.getUserObject();
        
        if (userObject instanceof PlotObject) {
            PlotObject plot = (PlotObject) userObject;
            editorPanel.setSelectedPlot(plot);
            editorPanel.fitToView();
        }
    }

    private void showPopupMenu(MouseEvent e) {
        TreePath path = layerTree.getPathForLocation(e.getX(), e.getY());
        if (path == null) {
            return;
        }
        
        DefaultMutableTreeNode node = (DefaultMutableTreeNode) path.getLastPathComponent();
        Object userObject = node.getUserObject();
        
        if (userObject instanceof PlotObject) {
            JPopupMenu popup = new JPopupMenu();
            
            JMenuItem editItem = new JMenuItem("编辑属性");
            editItem.addActionListener(new ActionListener() {
                @Override
                public void actionPerformed(ActionEvent ev) {
                    editorPanel.setSelectedPlot((PlotObject) userObject);
                }
            });
            popup.add(editItem);
            
            JMenuItem deleteItem = new JMenuItem("删除");
            deleteItem.addActionListener(new ActionListener() {
                @Override
                public void actionPerformed(ActionEvent ev) {
                    PlotObject plot = (PlotObject) userObject;
                    plotManager.deletePlot(plot.getId());
                    refreshTree();
                    editorPanel.refreshView();
                }
            });
            popup.add(deleteItem);
            
            popup.show(layerTree, e.getX(), e.getY());
        }
    }

    public void selectPlot(PlotObject plot) {
        if (plot == null) {
            layerTree.clearSelection();
            return;
        }
        
        for (int i = 0; i < plotsNode.getChildCount(); i++) {
            DefaultMutableTreeNode typeNode = (DefaultMutableTreeNode) plotsNode.getChildAt(i);
            for (int j = 0; j < typeNode.getChildCount(); j++) {
                DefaultMutableTreeNode plotNode = (DefaultMutableTreeNode) typeNode.getChildAt(j);
                if (plotNode.getUserObject() instanceof PlotObject) {
                    PlotObject p = (PlotObject) plotNode.getUserObject();
                    if (p.getId() == plot.getId()) {
                        TreePath path = new TreePath(plotNode.getPath());
                        layerTree.setSelectionPath(path);
                        layerTree.scrollPathToVisible(path);
                        return;
                    }
                }
            }
        }
    }
}
