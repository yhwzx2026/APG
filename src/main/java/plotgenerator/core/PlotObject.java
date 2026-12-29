package plotgenerator.core;

import java.awt.geom.Point2D;
import java.awt.geom.Rectangle2D;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;

public class PlotObject {
    private int id;
    private String name;
    private PlotType type;
    private List<Point2D.Double> boundaryPoints;
    private List<List<Point2D.Double>> holeBoundaryPoints;
    private double area;
    private Point2D.Double center;
    private Rectangle2D.Double bounds;
    private List<Integer> neighbors;
    private Map<String, Object> properties;
    private int colorRGB;

    public PlotObject() {
        this.boundaryPoints = new ArrayList<>();
        this.holeBoundaryPoints = new ArrayList<>();
        this.neighbors = new ArrayList<>();
        this.properties = new HashMap<>();
        this.type = PlotType.LAND;
        this.name = "";
        this.area = 0.0;
        this.colorRGB = 0x808080;
    }

    public PlotObject(int id) {
        this();
        this.id = id;
        this.name = "Plot_" + id;
    }

    public PlotObject(int id, List<Point2D.Double> points) {
        this(id);
        setBoundaryPoints(points);
    }

    public int getId() {
        return id;
    }

    public void setId(int id) {
        this.id = id;
    }

    public String getName() {
        return name;
    }

    public void setName(String name) {
        this.name = name != null ? name : "";
    }

    public PlotType getType() {
        return type;
    }

    public void setType(PlotType type) {
        this.type = type != null ? type : PlotType.LAND;
    }

    public List<Point2D.Double> getBoundaryPoints() {
        return new ArrayList<>(boundaryPoints);
    }

    public void setBoundaryPoints(List<Point2D.Double> points) {
        this.boundaryPoints.clear();
        if (points != null) {
            this.boundaryPoints.addAll(points);
        }
        calculateGeometry();
    }

    public List<List<Point2D.Double>> getHoleBoundaryPoints() {
        List<List<Point2D.Double>> copy = new ArrayList<>(holeBoundaryPoints.size());
        for (List<Point2D.Double> hole : holeBoundaryPoints) {
            copy.add(new ArrayList<>(hole));
        }
        return copy;
    }

    public void setHoleBoundaryPoints(List<List<Point2D.Double>> holes) {
        this.holeBoundaryPoints.clear();
        if (holes != null) {
            for (List<Point2D.Double> hole : holes) {
                if (hole != null && hole.size() >= 3) {
                    this.holeBoundaryPoints.add(new ArrayList<>(hole));
                }
            }
        }
        calculateGeometry();
    }

    public void addHoleBoundaryPoints(List<Point2D.Double> hole) {
        if (hole != null && hole.size() >= 3) {
            holeBoundaryPoints.add(new ArrayList<>(hole));
            calculateGeometry();
        }
    }

    public int getHoleCount() {
        return holeBoundaryPoints.size();
    }

    public void addPoint(Point2D.Double point) {
        if (point != null) {
            boundaryPoints.add(point);
            calculateGeometry();
        }
    }

    public void addPoint(double x, double y) {
        addPoint(new Point2D.Double(x, y));
    }

    public double getArea() {
        return area;
    }

    public Point2D.Double getCenter() {
        return center != null ? new Point2D.Double(center.x, center.y) : null;
    }

    public Rectangle2D.Double getBounds() {
        return bounds != null ? new Rectangle2D.Double(bounds.x, bounds.y, bounds.width, bounds.height) : null;
    }

    public List<Integer> getNeighbors() {
        return new ArrayList<>(neighbors);
    }

    public void setNeighbors(List<Integer> neighbors) {
        this.neighbors.clear();
        if (neighbors != null) {
            this.neighbors.addAll(neighbors);
        }
    }

    public void addNeighbor(int neighborId) {
        if (neighborId >= 0 && !neighbors.contains(neighborId)) {
            neighbors.add(neighborId);
        }
    }

    public void removeNeighbor(int neighborId) {
        neighbors.remove(Integer.valueOf(neighborId));
    }

    public Map<String, Object> getProperties() {
        return new HashMap<>(properties);
    }

    public void setProperties(Map<String, Object> properties) {
        this.properties.clear();
        if (properties != null) {
            this.properties.putAll(properties);
        }
    }

    public Object getProperty(String key) {
        return properties.get(key);
    }

    public void setProperty(String key, Object value) {
        if (key != null) {
            properties.put(key, value);
        }
    }

    public int getColorRGB() {
        return colorRGB;
    }

    public void setColorRGB(int colorRGB) {
        this.colorRGB = colorRGB;
    }

    public int getPointCount() {
        return boundaryPoints.size();
    }

    public boolean isClosed() {
        return boundaryPoints.size() >= 3;
    }

    public boolean contains(Point2D.Double point) {
        if (point == null || boundaryPoints.size() < 3) {
            return false;
        }
        if (!rayCasting(point, boundaryPoints)) {
            return false;
        }
        for (List<Point2D.Double> hole : holeBoundaryPoints) {
            if (rayCasting(point, hole)) {
                return false;
            }
        }
        return true;
    }

    private boolean rayCasting(Point2D.Double point, List<Point2D.Double> ring) {
        int n = ring.size();
        boolean inside = false;
        
        for (int i = 0, j = n - 1; i < n; j = i++) {
            Point2D.Double pi = ring.get(i);
            Point2D.Double pj = ring.get(j);
            
            if (((pi.y > point.y) != (pj.y > point.y)) &&
                (point.x < (pj.x - pi.x) * (point.y - pi.y) / (pj.y - pi.y) + pi.x)) {
                inside = !inside;
            }
        }
        
        return inside;
    }

    private void calculateGeometry() {
        if (boundaryPoints.isEmpty()) {
            this.bounds = null;
            this.center = null;
            this.area = 0.0;
            return;
        }

        calculateBounds();
        calculateCenter();
        calculateArea();
    }

    private void calculateBounds() {
        if (boundaryPoints.isEmpty()) {
            bounds = null;
            return;
        }

        double minX = Double.MAX_VALUE;
        double minY = Double.MAX_VALUE;
        double maxX = Double.NEGATIVE_INFINITY;
        double maxY = Double.NEGATIVE_INFINITY;

        for (Point2D.Double p : boundaryPoints) {
            minX = Math.min(minX, p.x);
            minY = Math.min(minY, p.y);
            maxX = Math.max(maxX, p.x);
            maxY = Math.max(maxY, p.y);
        }

        bounds = new Rectangle2D.Double(minX, minY, maxX - minX, maxY - minY);
    }

    private void calculateCenter() {
        if (bounds == null) {
            center = null;
            return;
        }
        center = new Point2D.Double(bounds.getCenterX(), bounds.getCenterY());
    }

    private void calculateArea() {
        if (boundaryPoints.size() < 3) {
            area = 0.0;
            return;
        }

        area = Math.max(0.0, ringArea(boundaryPoints) - holesArea());
    }

    private double holesArea() {
        double result = 0.0;
        for (List<Point2D.Double> hole : holeBoundaryPoints) {
            result += ringArea(hole);
        }
        return result;
    }

    private double ringArea(List<Point2D.Double> ring) {
        double sum = 0.0;
        int n = ring.size();
        
        for (int i = 0; i < n; i++) {
            Point2D.Double p1 = ring.get(i);
            Point2D.Double p2 = ring.get((i + 1) % n);
            sum += (p1.x * p2.y) - (p2.x * p1.y);
        }
        return Math.abs(sum) / 2.0;
    }

    @Override
    public String toString() {
        return String.format("PlotObject{id=%d, name='%s', type=%s, points=%d, holes=%d, area=%.2f}",
                id, name, type, boundaryPoints.size(), holeBoundaryPoints.size(), area);
    }

    @Override
    public boolean equals(Object obj) {
        if (this == obj) return true;
        if (obj == null || getClass() != obj.getClass()) return false;
        PlotObject other = (PlotObject) obj;
        return id == other.id;
    }

    @Override
    public int hashCode() {
        return Integer.hashCode(id);
    }
}
