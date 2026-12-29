package plotgenerator.importer;

import java.awt.geom.Point2D;
import java.util.ArrayList;
import java.util.List;

public class VectorGraphicsData {
    private String sourceFile;
    private String format;
    private List<PathData> paths;
    private double width;
    private double height;
    private List<String> layers;

    public VectorGraphicsData() {
        this.paths = new ArrayList<>();
        this.layers = new ArrayList<>();
        this.width = 0;
        this.height = 0;
    }

    public String getSourceFile() {
        return sourceFile;
    }

    public void setSourceFile(String sourceFile) {
        this.sourceFile = sourceFile;
    }

    public String getFormat() {
        return format;
    }

    public void setFormat(String format) {
        this.format = format;
    }

    public List<PathData> getPaths() {
        return new ArrayList<>(paths);
    }

    public void addPath(PathData path) {
        if (path != null) {
            paths.add(path);
        }
    }

    public void setPaths(List<PathData> paths) {
        this.paths.clear();
        if (paths != null) {
            this.paths.addAll(paths);
        }
    }

    public int getPathCount() {
        return paths.size();
    }

    public double getWidth() {
        return width;
    }

    public void setWidth(double width) {
        this.width = width;
    }

    public double getHeight() {
        return height;
    }

    public void setHeight(double height) {
        this.height = height;
    }

    public List<String> getLayers() {
        return new ArrayList<>(layers);
    }

    public void addLayer(String layer) {
        if (layer != null && !layers.contains(layer)) {
            layers.add(layer);
        }
    }

    public static class PathData {
        private List<Point2D.Double> points;
        private boolean closed;
        private String layer;
        private String style;
        private int fillColor;
        private int strokeColor;
        private double strokeWidth;

        public PathData() {
            this.points = new ArrayList<>();
            this.closed = false;
            this.fillColor = 0x000000;
            this.strokeColor = 0x000000;
            this.strokeWidth = 1.0;
        }

        public PathData(List<Point2D.Double> points) {
            this();
            if (points != null) {
                this.points.addAll(points);
            }
        }

        public List<Point2D.Double> getPoints() {
            return new ArrayList<>(points);
        }

        public void setPoints(List<Point2D.Double> points) {
            this.points.clear();
            if (points != null) {
                this.points.addAll(points);
            }
        }

        public void addPoint(Point2D.Double point) {
            if (point != null) {
                points.add(point);
            }
        }

        public void addPoint(double x, double y) {
            points.add(new Point2D.Double(x, y));
        }

        public int getPointCount() {
            return points.size();
        }

        public boolean isClosed() {
            return closed;
        }

        public void setClosed(boolean closed) {
            this.closed = closed;
        }

        public String getLayer() {
            return layer;
        }

        public void setLayer(String layer) {
            this.layer = layer;
        }

        public String getStyle() {
            return style;
        }

        public void setStyle(String style) {
            this.style = style;
        }

        public int getFillColor() {
            return fillColor;
        }

        public void setFillColor(int fillColor) {
            this.fillColor = fillColor;
        }

        public int getStrokeColor() {
            return strokeColor;
        }

        public void setStrokeColor(int strokeColor) {
            this.strokeColor = strokeColor;
        }

        public double getStrokeWidth() {
            return strokeWidth;
        }

        public void setStrokeWidth(double strokeWidth) {
            this.strokeWidth = strokeWidth;
        }

        @Override
        public String toString() {
            return String.format("PathData{points=%d, closed=%s, layer='%s'}",
                    points.size(), closed, layer);
        }
    }
}
