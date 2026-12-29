package plotgenerator.importer;

import java.awt.Point;
import java.awt.geom.Point2D;
import java.awt.image.BufferedImage;
import java.io.File;
import java.io.IOException;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;

import javax.imageio.ImageIO;

import plotgenerator.core.PlotObject;
import plotgenerator.core.PlotType;

public class ProvinceMapImporter {
    
    private static final int[] DX = {1, 1, 0, -1, -1, -1, 0, 1};
    private static final int[] DY = {0, 1, 1, 1, 0, -1, -1, -1};
    
    private Map<Integer, ProvinceDefinition> definitions;
    private double simplificationTolerance;
    private int minProvinceSize;
    
    public ProvinceMapImporter() {
        this.simplificationTolerance = 1.5;
        this.minProvinceSize = 10;
    }
    
    public ProvinceMapImporter(double simplificationTolerance, int minProvinceSize) {
        this.simplificationTolerance = simplificationTolerance;
        this.minProvinceSize = minProvinceSize;
    }
    
    public void loadDefinitions(File definitionFile) throws IOException {
        this.definitions = ProvinceDefinition.loadFromCSV(definitionFile);
    }
    
    public void loadDefinitions(String definitionPath) throws IOException {
        loadDefinitions(new File(definitionPath));
    }
    
    public List<PlotObject> importFromBMP(File bmpFile) throws IOException {
        BufferedImage image = ImageIO.read(bmpFile);
        if (image == null) {
            throw new IOException("无法读取BMP文件: " + bmpFile.getPath());
        }
        
        return importFromImage(image);
    }
    
    public List<PlotObject> importFromImage(BufferedImage image) {
        int width = image.getWidth();
        int height = image.getHeight();
        
        Map<Integer, List<Point>> provincePixels = new HashMap<>();
        
        for (int y = 0; y < height; y++) {
            for (int x = 0; x < width; x++) {
                int rgb = image.getRGB(x, y) & 0x00FFFFFF;
                
                provincePixels.computeIfAbsent(rgb, k -> new ArrayList<>()).add(new Point(x, y));
            }
        }
        
        List<PlotObject> plots = new ArrayList<>();
        int provinceId = 1;
        
        for (Map.Entry<Integer, List<Point>> entry : provincePixels.entrySet()) {
            int rgb = entry.getKey();
            List<Point> pixels = entry.getValue();
            
            if (pixels.size() < minProvinceSize) continue;
            
            ProvinceDefinition def = definitions != null ? definitions.get(rgb) : null;
            
            List<Point2D.Double> boundary = extractBoundary(image, rgb, width, height);
            
            if (boundary.size() < 3) continue;
            
            List<Point2D.Double> simplified = douglasPeucker(boundary, simplificationTolerance);
            
            if (simplified.size() < 3) continue;
            
            PlotObject plot = new PlotObject();
            plot.setId(def != null ? def.getProvinceId() : provinceId);
            plot.setName(def != null ? def.getName() : "Province_" + provinceId);
            plot.setBoundaryPoints(simplified);
            plot.setColorRGB(rgb);
            plot.setType(inferPlotType(rgb));
            
            plots.add(plot);
            provinceId++;
        }
        
        return plots;
    }
    
    private PlotType inferPlotType(int rgb) {
        int r = (rgb >> 16) & 0xFF;
        int g = (rgb >> 8) & 0xFF;
        int b = rgb & 0xFF;
        
        if (b > 200 && r < 100 && g < 150) {
            return PlotType.WATER;
        }
        if (g > r && g > b && g > 150) {
            return PlotType.LAND;
        }
        if (g > r && g > b) {
            return PlotType.FOREST;
        }
        if (r > 200 && g > 200 && b > 200) {
            return PlotType.GLACIER;
        }
        if (r > 150 && g < 100 && b < 100) {
            return PlotType.MOUNTAIN;
        }
        
        return PlotType.LAND;
    }
    
    private List<Point2D.Double> extractBoundary(BufferedImage image, int targetRGB, int width, int height) {
        Set<Point> boundaryPoints = new HashSet<>();
        
        for (int y = 0; y < height; y++) {
            for (int x = 0; x < width; x++) {
                int rgb = image.getRGB(x, y) & 0x00FFFFFF;
                
                if (rgb == targetRGB) {
                    boolean isBoundary = false;
                    
                    for (int d = 0; d < 8; d++) {
                        int nx = x + DX[d];
                        int ny = y + DY[d];
                        
                        if (nx < 0 || nx >= width || ny < 0 || ny >= height) {
                            isBoundary = true;
                            break;
                        }
                        
                        int neighborRGB = image.getRGB(nx, ny) & 0x00FFFFFF;
                        if (neighborRGB != targetRGB) {
                            isBoundary = true;
                            break;
                        }
                    }
                    
                    if (isBoundary) {
                        boundaryPoints.add(new Point(x, y));
                    }
                }
            }
        }
        
        return traceContour(boundaryPoints);
    }
    
    private List<Point2D.Double> traceContour(Set<Point> boundaryPoints) {
        if (boundaryPoints.isEmpty()) {
            return new ArrayList<>();
        }
        
        List<Point2D.Double> contour = new ArrayList<>();
        
        Point start = findTopLeftPoint(boundaryPoints);
        if (start == null) return contour;
        
        Set<Point> visited = new HashSet<>();
        Point current = start;
        int dir = 0;
        
        int maxIterations = boundaryPoints.size() * 8;
        int iterations = 0;
        
        while (iterations < maxIterations) {
            iterations++;
            
            contour.add(new Point2D.Double(current.x, current.y));
            visited.add(current);
            
            Point next = null;
            int nextDir = -1;
            
            int searchDir = (dir + 5) % 8;
            for (int i = 0; i < 8; i++) {
                int d = (searchDir + i) % 8;
                int nx = current.x + DX[d];
                int ny = current.y + DY[d];
                Point neighbor = new Point(nx, ny);
                
                if (boundaryPoints.contains(neighbor) && !visited.contains(neighbor)) {
                    next = neighbor;
                    nextDir = d;
                    break;
                }
            }
            
            if (next == null) {
                for (int i = 0; i < 8; i++) {
                    int d = (searchDir + i) % 8;
                    int nx = current.x + DX[d];
                    int ny = current.y + DY[d];
                    Point neighbor = new Point(nx, ny);
                    
                    if (neighbor.equals(start) && contour.size() > 2) {
                        return contour;
                    }
                }
                break;
            }
            
            current = next;
            dir = nextDir;
        }
        
        return contour;
    }
    
    private Point findTopLeftPoint(Set<Point> points) {
        Point result = null;
        for (Point p : points) {
            if (result == null || p.y < result.y || (p.y == result.y && p.x < result.x)) {
                result = p;
            }
        }
        return result;
    }
    
    private List<Point2D.Double> douglasPeucker(List<Point2D.Double> points, double tolerance) {
        if (points.size() < 3) {
            return new ArrayList<>(points);
        }
        
        boolean[] keep = new boolean[points.size()];
        keep[0] = true;
        keep[points.size() - 1] = true;
        
        // Iterative Douglas-Peucker using explicit stack to avoid StackOverflowError
        java.util.Stack<int[]> stack = new java.util.Stack<>();
        stack.push(new int[]{0, points.size() - 1});
        
        while (!stack.isEmpty()) {
            int[] range = stack.pop();
            int first = range[0];
            int last = range[1];
            
            if (last <= first + 1) {
                continue;
            }
            
            double maxDist = 0;
            int maxIndex = first;
            
            Point2D.Double p1 = points.get(first);
            Point2D.Double p2 = points.get(last);
            
            for (int i = first + 1; i < last; i++) {
                double dist = perpendicularDistance(points.get(i), p1, p2);
                if (dist > maxDist) {
                    maxDist = dist;
                    maxIndex = i;
                }
            }
            
            if (maxDist > tolerance) {
                keep[maxIndex] = true;
                stack.push(new int[]{first, maxIndex});
                stack.push(new int[]{maxIndex, last});
            }
        }
        
        List<Point2D.Double> result = new ArrayList<>();
        for (int i = 0; i < points.size(); i++) {
            if (keep[i]) {
                result.add(points.get(i));
            }
        }
        
        return result;
    }
    
    private double perpendicularDistance(Point2D.Double point, Point2D.Double lineStart, Point2D.Double lineEnd) {
        double dx = lineEnd.x - lineStart.x;
        double dy = lineEnd.y - lineStart.y;
        
        if (dx == 0 && dy == 0) {
            return point.distance(lineStart);
        }
        
        double t = ((point.x - lineStart.x) * dx + (point.y - lineStart.y) * dy) / (dx * dx + dy * dy);
        t = Math.max(0, Math.min(1, t));
        
        double nearestX = lineStart.x + t * dx;
        double nearestY = lineStart.y + t * dy;
        
        return Math.sqrt((point.x - nearestX) * (point.x - nearestX) + (point.y - nearestY) * (point.y - nearestY));
    }
    
    public int getDefinitionCount() {
        return definitions != null ? definitions.size() : 0;
    }
    
    public void setSimplificationTolerance(double tolerance) {
        this.simplificationTolerance = tolerance;
    }
    
    public void setMinProvinceSize(int minSize) {
        this.minProvinceSize = minSize;
    }
}
