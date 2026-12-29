package plotgenerator.ui;

import java.awt.BasicStroke;
import java.awt.Color;
import java.awt.Graphics;
import java.awt.Graphics2D;
import java.awt.Point;
import java.awt.Rectangle;
import java.awt.RenderingHints;
import java.awt.event.MouseAdapter;
import java.awt.event.MouseEvent;
import java.awt.event.MouseMotionAdapter;
import java.awt.event.MouseWheelEvent;
import java.awt.event.MouseWheelListener;
import java.awt.geom.AffineTransform;
import java.awt.geom.Path2D;
import java.awt.geom.Point2D;
import java.awt.geom.Rectangle2D;
import java.beans.PropertyChangeListener;
import java.beans.PropertyChangeSupport;
import java.util.ArrayList;
import java.util.List;

import javax.swing.JPanel;
import javax.swing.SwingUtilities;

import plotgenerator.core.PlotObject;
import plotgenerator.core.PlotManager;
import plotgenerator.memory.MemoryMonitor;
import plotgenerator.util.ConfigManager;

public class PlotEditorPanel extends JPanel {
    
    private static final long serialVersionUID = 1L;
    
    private final PlotManager plotManager;
    private final PropertyChangeSupport propertyChangeSupport;
    
    private double scale;
    private double offsetX;
    private double offsetY;
    
    private PlotObject selectedPlot;
    private List<PlotObject> selectedPlots;
    
    private boolean gridEnabled;
    private int gridSize;
    
    private boolean isDragging;
    private Point lastDragPoint;
    
    private boolean isSelecting;
    private Point selectionStart;
    private Point selectionEnd;

    public PlotEditorPanel(PlotManager plotManager) {
        this.plotManager = plotManager;
        this.propertyChangeSupport = new PropertyChangeSupport(this);
        
        this.scale = 1.0;
        this.offsetX = 0;
        this.offsetY = 0;
        this.selectedPlot = null;
        this.selectedPlots = new ArrayList<>();
        this.isDragging = false;
        this.lastDragPoint = null;
        this.isSelecting = false;
        this.selectionStart = null;
        this.selectionEnd = null;
        
        ConfigManager config = ConfigManager.getInstance();
        this.gridEnabled = config.getBoolean(ConfigManager.KEY_GRID_ENABLED, true);
        this.gridSize = config.getInt(ConfigManager.KEY_GRID_SIZE, 10);
        
        setupMouseListeners();
        setBackground(Color.WHITE);
    }

    private void setupMouseListeners() {
        addMouseListener(new MouseAdapter() {
            @Override
            public void mousePressed(MouseEvent e) {
                handleMousePressed(e);
            }
            
            @Override
            public void mouseReleased(MouseEvent e) {
                handleMouseReleased(e);
            }
        });
        
        addMouseMotionListener(new MouseMotionAdapter() {
            @Override
            public void mouseDragged(MouseEvent e) {
                handleMouseDragged(e);
            }
            
            @Override
            public void mouseMoved(MouseEvent e) {
                handleMouseMoved(e);
            }
        });
        
        addMouseWheelListener(new MouseWheelListener() {
            @Override
            public void mouseWheelMoved(MouseWheelEvent e) {
                handleMouseWheel(e);
            }
        });
    }

    @Override
    protected void paintComponent(Graphics g) {
        super.paintComponent(g);
        
        Graphics2D g2d = (Graphics2D) g.create();
        g2d.setRenderingHint(RenderingHints.KEY_ANTIALIASING, RenderingHints.VALUE_ANTIALIAS_ON);
        
        if (gridEnabled) {
            drawGrid(g2d);
        }
        
        AffineTransform transform = new AffineTransform();
        transform.translate(offsetX, offsetY);
        transform.scale(scale, scale);
        
        AffineTransform oldTransform = g2d.getTransform();
        g2d.transform(transform);
        
        drawPlots(g2d);
        
        g2d.setTransform(oldTransform);
        
        if (isSelecting && selectionStart != null && selectionEnd != null) {
            drawSelectionRect(g2d);
        }
        
        g2d.dispose();
        
        checkMemory();
    }

    private void drawGrid(Graphics2D g2d) {
        g2d.setColor(new Color(240, 240, 240));
        
        int scaledGridSize = (int) (gridSize * scale);
        if (scaledGridSize < 5) {
            scaledGridSize = 5;
        }
        
        int startX = (int) (offsetX % scaledGridSize);
        int startY = (int) (offsetY % scaledGridSize);
        
        for (int x = startX; x < getWidth(); x += scaledGridSize) {
            g2d.drawLine(x, 0, x, getHeight());
        }
        
        for (int y = startY; y < getHeight(); y += scaledGridSize) {
            g2d.drawLine(0, y, getWidth(), y);
        }
    }

    private void drawPlots(Graphics2D g2d) {
        List<PlotObject> plots = plotManager.getAllPlots();
        
        for (PlotObject plot : plots) {
            drawPlot(g2d, plot);
        }
    }

    private void drawPlot(Graphics2D g2d, PlotObject plot) {
        List<Point2D.Double> points = plot.getBoundaryPoints();
        if (points.isEmpty()) {
            return;
        }

        // 三态视觉（借鉴HOI4 Map Editor: SelectedProvince/StateStyle/ProvinceStyle）
        //  - 主选中 (selectedPlot): 黄色填充 + 红色边框 + 蓝色顶点
        //  - 多选成员 (selectedPlots): 橙色填充 + 深橙边框
        //  - 普通: 类型色填充 + 黑色边框
        boolean isPrimary = plot.equals(selectedPlot);
        boolean isMulti = !isPrimary && selectedPlots.contains(plot);

        Path2D.Double path = new Path2D.Double(Path2D.WIND_EVEN_ODD);
        appendRing(path, points);
        for (List<Point2D.Double> hole : plot.getHoleBoundaryPoints()) {
            appendRing(path, hole);
        }

        if (isPrimary) {
            g2d.setColor(new Color(255, 255, 0, 150));
        } else if (isMulti) {
            g2d.setColor(new Color(255, 165, 0, 120));
        } else {
            int rgb = plot.getColorRGB();
            if (rgb == 0x808080) {
                rgb = plot.getType().getDefaultColor();
            }
            g2d.setColor(new Color(rgb));
        }
        g2d.fill(path);

        if (isPrimary) {
            g2d.setColor(Color.RED);
            g2d.setStroke(new BasicStroke(2.0f / (float) scale));
        } else if (isMulti) {
            g2d.setColor(new Color(200, 100, 0));
            g2d.setStroke(new BasicStroke(1.5f / (float) scale));
        } else {
            g2d.setColor(Color.BLACK);
            boolean lineDrawingImport =
                Boolean.TRUE.equals(
                    plot.getProperty("lineDrawingImport"));
            float strokeWidth = lineDrawingImport
                ? (float) Math.min(
                    1.0, 1.0 / Math.max(scale, 1.0e-9))
                : 1.0f / (float) scale;
            g2d.setStroke(new BasicStroke(strokeWidth));
        }
        g2d.draw(path);

        if (isPrimary) {
            drawPlotPoints(g2d, points);
            for (List<Point2D.Double> hole : plot.getHoleBoundaryPoints()) {
                drawPlotPoints(g2d, hole);
            }
        }
    }

    private void appendRing(Path2D.Double path, List<Point2D.Double> points) {
        if (points.size() < 3) {
            return;
        }
        path.moveTo(points.get(0).x, points.get(0).y);
        for (int i = 1; i < points.size(); i++) {
            path.lineTo(points.get(i).x, points.get(i).y);
        }
        path.closePath();
    }

    private void drawPlotPoints(Graphics2D g2d, List<Point2D.Double> points) {
        g2d.setColor(Color.BLUE);
        int pointSize = Math.max(3, (int) (4 / scale));
        
        for (Point2D.Double pt : points) {
            g2d.fillRect((int) pt.x - pointSize / 2, (int) pt.y - pointSize / 2, pointSize, pointSize);
        }
    }

    private void drawSelectionRect(Graphics2D g2d) {
        g2d.setColor(new Color(0, 120, 215, 50));
        int x = Math.min(selectionStart.x, selectionEnd.x);
        int y = Math.min(selectionStart.y, selectionEnd.y);
        int width = Math.abs(selectionEnd.x - selectionStart.x);
        int height = Math.abs(selectionEnd.y - selectionStart.y);
        g2d.fillRect(x, y, width, height);
        
        g2d.setColor(new Color(0, 120, 215));
        g2d.setStroke(new BasicStroke(1.0f, BasicStroke.CAP_BUTT, BasicStroke.JOIN_MITER, 10.0f, new float[]{5.0f}, 0.0f));
        g2d.drawRect(x, y, width, height);
    }

    private void handleMousePressed(MouseEvent e) {
        if (SwingUtilities.isLeftMouseButton(e)) {
            Point2D.Double worldPoint = screenToWorld(e.getPoint());
            PlotObject clickedPlot = plotManager.findPlotAtPoint(worldPoint);

            if (e.isShiftDown()) {
                // Shift+click: 切换多选成员（借鉴HOI4 Shift+click多选转移）
                if (clickedPlot != null) {
                    if (selectedPlots.contains(clickedPlot)) {
                        selectedPlots.remove(clickedPlot);
                        if (clickedPlot.equals(selectedPlot)) {
                            setSelectedPlot(selectedPlots.isEmpty() ? null : selectedPlots.get(0));
                        }
                    } else {
                        selectedPlots.add(clickedPlot);
                        if (selectedPlot == null) {
                            setSelectedPlot(clickedPlot);
                        }
                    }
                    propertyChangeSupport.firePropertyChange("selectedPlots", null, selectedPlots);
                    repaint();
                }
            } else if (clickedPlot != null) {
                // 普通点击：单选，清空多选
                selectedPlots.clear();
                setSelectedPlot(clickedPlot);
            } else {
                // 空白处：框选
                setSelectedPlot(null);
                selectedPlots.clear();
                isSelecting = true;
                selectionStart = e.getPoint();
                selectionEnd = e.getPoint();
            }
        } else if (SwingUtilities.isMiddleMouseButton(e) || SwingUtilities.isRightMouseButton(e)) {
            // 中键或右键：拖拽平移（借鉴HOI4 Canvas_Drop中键拖拽）
            isDragging = true;
            lastDragPoint = e.getPoint();
        }
    }

    private void handleMouseReleased(MouseEvent e) {
        if (isSelecting) {
            selectPlotsInRect();
            isSelecting = false;
            selectionStart = null;
            selectionEnd = null;
            repaint();
        }
        isDragging = false;
        lastDragPoint = null;
    }

    private void handleMouseDragged(MouseEvent e) {
        if (isDragging && lastDragPoint != null) {
            int dx = e.getX() - lastDragPoint.x;
            int dy = e.getY() - lastDragPoint.y;
            
            offsetX += dx;
            offsetY += dy;
            
            lastDragPoint = e.getPoint();
            repaint();
        } else if (isSelecting) {
            selectionEnd = e.getPoint();
            repaint();
        }
    }

    private void handleMouseMoved(MouseEvent e) {
    }

    private void handleMouseWheel(MouseWheelEvent e) {
        double zoomFactor = 1.1;
        
        Point mousePoint = e.getPoint();
        Point2D.Double worldBefore = screenToWorld(mousePoint);
        
        if (e.getWheelRotation() < 0) {
            scale *= zoomFactor;
        } else {
            scale /= zoomFactor;
        }
        
        scale = Math.max(0.1, Math.min(10.0, scale));
        
        Point2D.Double worldAfter = screenToWorld(mousePoint);
        
        offsetX += (worldAfter.x - worldBefore.x) * scale;
        offsetY += (worldAfter.y - worldBefore.y) * scale;
        
        repaint();
    }

    private void selectPlotsInRect() {
        if (selectionStart == null || selectionEnd == null) {
            return;
        }
        
        int x = Math.min(selectionStart.x, selectionEnd.x);
        int y = Math.min(selectionStart.y, selectionEnd.y);
        int width = Math.abs(selectionEnd.x - selectionStart.x);
        int height = Math.abs(selectionEnd.y - selectionStart.y);
        
        if (width < 5 && height < 5) {
            return;
        }
        
        Rectangle screenRect = new Rectangle(x, y, width, height);
        
        selectedPlots.clear();
        
        for (PlotObject plot : plotManager.getAllPlots()) {
            if (isPlotInSelection(plot, screenRect)) {
                selectedPlots.add(plot);
            }
        }
        
        if (!selectedPlots.isEmpty()) {
            setSelectedPlot(selectedPlots.get(0));
        }
        
        propertyChangeSupport.firePropertyChange("selectedPlots", null, selectedPlots);
        
        repaint();
    }
    
    private boolean isPlotInSelection(PlotObject plot, Rectangle screenRect) {
        Rectangle2D bounds = plot.getBounds();
        if (bounds == null) return false;
        
        Rectangle screenBounds = worldToScreen(bounds);
        if (screenRect.intersects(screenBounds)) {
            return true;
        }
        
        java.awt.geom.Point2D.Double center = plot.getCenter();
        if (center != null) {
            int cx = (int) (center.x * scale + offsetX);
            int cy = (int) (center.y * scale + offsetY);
            if (screenRect.contains(cx, cy)) {
                return true;
            }
        }
        
        return false;
    }

    private Point2D.Double screenToWorld(Point screenPoint) {
        double x = (screenPoint.x - offsetX) / scale;
        double y = (screenPoint.y - offsetY) / scale;
        return new Point2D.Double(x, y);
    }

    private Rectangle worldToScreen(Rectangle2D worldRect) {
        int x = (int) (worldRect.getX() * scale + offsetX);
        int y = (int) (worldRect.getY() * scale + offsetY);
        int width = (int) (worldRect.getWidth() * scale);
        int height = (int) (worldRect.getHeight() * scale);
        return new Rectangle(x, y, width, height);
    }

    public void zoomIn() {
        scale *= 1.2;
        scale = Math.min(10.0, scale);
        repaint();
    }

    public void zoomOut() {
        scale /= 1.2;
        scale = Math.max(0.1, scale);
        repaint();
    }

    public void fitToView() {
        List<PlotObject> plots = plotManager.getAllPlots();
        if (plots.isEmpty()) {
            return;
        }
        
        double minX = Double.MAX_VALUE;
        double minY = Double.MAX_VALUE;
        double maxX = Double.MIN_VALUE;
        double maxY = Double.MIN_VALUE;
        int validCount = 0;
        
        for (PlotObject plot : plots) {
            Rectangle2D bounds = plot.getBounds();
            if (bounds != null && bounds.getWidth() > 0 && bounds.getHeight() > 0) {
                minX = Math.min(minX, bounds.getX());
                minY = Math.min(minY, bounds.getY());
                maxX = Math.max(maxX, bounds.getX() + bounds.getWidth());
                maxY = Math.max(maxY, bounds.getY() + bounds.getHeight());
                validCount++;
            }
        }
        
        if (validCount == 0) {
            return;
        }
        
        double width = maxX - minX;
        double height = maxY - minY;
        
        if (width <= 0 || height <= 0) {
            return;
        }
        
        int panelWidth = getWidth();
        int panelHeight = getHeight();
        
        if (panelWidth <= 0 || panelHeight <= 0) {
            panelWidth = 800;
            panelHeight = 600;
        }
        
        double scaleX = panelWidth / width;
        double scaleY = panelHeight / height;
        scale = Math.min(scaleX, scaleY) * 0.9;
        
        if (scale <= 0 || Double.isInfinite(scale) || Double.isNaN(scale)) {
            scale = 1.0;
        }
        
        offsetX = (panelWidth - width * scale) / 2 - minX * scale;
        offsetY = (panelHeight - height * scale) / 2 - minY * scale;
        
        repaint();
    }

    public void toggleGrid() {
        gridEnabled = !gridEnabled;
        repaint();
    }

    public void reloadDisplaySettings() {
        ConfigManager config = ConfigManager.getInstance();
        gridEnabled =
            config.getBoolean(ConfigManager.KEY_GRID_ENABLED, true);
        gridSize = Math.max(
            2, config.getInt(ConfigManager.KEY_GRID_SIZE, 10));
        repaint();
    }

    public void focusOnPlot(PlotObject plot) {
        if (plot == null) {
            return;
        }

        java.awt.geom.Rectangle2D bounds = plot.getBounds();
        if (bounds != null && getWidth() > 0 && getHeight() > 0) {
            double width = Math.max(1.0, bounds.getWidth());
            double height = Math.max(1.0, bounds.getHeight());
            double targetScale = Math.min(
                getWidth() * 0.65 / width,
                getHeight() * 0.65 / height);
            scale = Math.max(0.02, Math.min(20.0, targetScale));
            offsetX =
                getWidth() / 2.0 - bounds.getCenterX() * scale;
            offsetY =
                getHeight() / 2.0 - bounds.getCenterY() * scale;
        }
        setSelectedPlot(plot);
        repaint();
    }

    public void refreshView() {
        repaint();
    }

    public PlotObject getSelectedPlot() {
        return selectedPlot;
    }

    /** 获取当前多选列表（Shift+click 或框选产生的多选集合） */
    public List<PlotObject> getSelectedPlots() {
        return new ArrayList<>(selectedPlots);
    }

    /** 清空所有选择（主选 + 多选） */
    public void clearSelection() {
        selectedPlots.clear();
        setSelectedPlot(null);
    }

    public void setSelectedPlot(PlotObject plot) {
        PlotObject oldSelected = this.selectedPlot;
        this.selectedPlot = plot;
        propertyChangeSupport.firePropertyChange("selectedPlot", oldSelected, plot);
        repaint();
    }

    public void selectAllPlots() {
        selectedPlots.clear();
        selectedPlots.addAll(plotManager.getAllPlots());
        if (!selectedPlots.isEmpty()) {
            setSelectedPlot(selectedPlots.get(0));
        }
        repaint();
    }

    private void checkMemory() {
        MemoryMonitor monitor = MemoryMonitor.getInstance();
        MemoryMonitor.MemoryStatus status = monitor.checkMemoryUsage();
        propertyChangeSupport.firePropertyChange("memoryUsage", null, status);
    }

    @Override
    public void addPropertyChangeListener(PropertyChangeListener listener) {
        if (propertyChangeSupport != null) {
            propertyChangeSupport.addPropertyChangeListener(listener);
        }
        super.addPropertyChangeListener(listener);
    }

    @Override
    public void removePropertyChangeListener(PropertyChangeListener listener) {
        if (propertyChangeSupport != null) {
            propertyChangeSupport.removePropertyChangeListener(listener);
        }
        super.removePropertyChangeListener(listener);
    }
}
