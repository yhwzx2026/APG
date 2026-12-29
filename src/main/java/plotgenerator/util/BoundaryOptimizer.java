package plotgenerator.util;

import java.awt.geom.Point2D;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;

import plotgenerator.core.PlotObject;

public class BoundaryOptimizer {
    
    public static class Edge {
        public final int x1, y1, x2, y2;
        private final int hash;
        
        public Edge(int x1, int y1, int x2, int y2) {
            if (x1 < x2 || (x1 == x2 && y1 < y2)) {
                this.x1 = x1;
                this.y1 = y1;
                this.x2 = x2;
                this.y2 = y2;
            } else {
                this.x1 = x2;
                this.y1 = y2;
                this.x2 = x1;
                this.y2 = y1;
            }
            this.hash = 31 * (31 * (31 * this.x1 + this.y1) + this.x2) + this.y2;
        }
        
        @Override
        public int hashCode() { return hash; }
        
        @Override
        public boolean equals(Object obj) {
            if (this == obj) return true;
            if (!(obj instanceof Edge)) return false;
            Edge o = (Edge) obj;
            return x1 == o.x1 && y1 == o.y1 && x2 == o.x2 && y2 == o.y2;
        }
    }
    
    public static class PlotBoundaryData {
        public final int plotId;
        public final int[] xPoints;
        public final int[] yPoints;
        public final int pointCount;
        
        public PlotBoundaryData(int plotId, int[] xPoints, int[] yPoints, int pointCount) {
            this.plotId = plotId;
            this.xPoints = xPoints;
            this.yPoints = yPoints;
            this.pointCount = pointCount;
        }
    }
    
    public static Map<Edge, Integer> buildEdgeIndex(List<PlotObject> plots, int offsetX, int offsetY) {
        Map<Edge, Integer> edgeCount = new HashMap<>();
        for (PlotObject plot : plots) {
            List<Point2D.Double> points = plot.getBoundaryPoints();
            if (points.size() < 3) continue;
            for (int i = 0; i < points.size(); i++) {
                Point2D.Double p1 = points.get(i);
                Point2D.Double p2 = points.get((i + 1) % points.size());
                Edge edge = new Edge(
                    (int) Math.round(p1.x - offsetX), (int) Math.round(p1.y - offsetY),
                    (int) Math.round(p2.x - offsetX), (int) Math.round(p2.y - offsetY)
                );
                edgeCount.merge(edge, 1, Integer::sum);
            }
        }
        return edgeCount;
    }
    
    public static Map<Edge, Integer> buildEdgeOwnerMap(List<PlotObject> plots, int offsetX, int offsetY) {
        Map<Edge, Integer> edgeCount = buildEdgeIndex(plots, offsetX, offsetY);
        Map<Edge, Integer> edgeOwner = new HashMap<>();
        
        for (PlotObject plot : plots) {
            List<Point2D.Double> points = plot.getBoundaryPoints();
            if (points.size() < 3) continue;
            for (int i = 0; i < points.size(); i++) {
                Point2D.Double p1 = points.get(i);
                Point2D.Double p2 = points.get((i + 1) % points.size());
                Edge edge = new Edge(
                    (int) Math.round(p1.x - offsetX), (int) Math.round(p1.y - offsetY),
                    (int) Math.round(p2.x - offsetX), (int) Math.round(p2.y - offsetY)
                );
                if (edgeCount.getOrDefault(edge, 1) > 1) {
                    if (!edgeOwner.containsKey(edge) || plot.getId() < edgeOwner.get(edge)) {
                        edgeOwner.put(edge, plot.getId());
                    }
                }
            }
        }
        return edgeOwner;
    }
    
    public static List<PlotBoundaryData> getOptimizedProvincePoints(List<PlotObject> plots, int offsetX, int offsetY) {
        Map<Edge, Integer> edgeCount = buildEdgeIndex(plots, offsetX, offsetY);
        Map<Edge, Integer> edgeOwner = buildEdgeOwnerMap(plots, offsetX, offsetY);
        List<PlotBoundaryData> result = new ArrayList<>();
        
        for (PlotObject plot : plots) {
            List<Point2D.Double> points = plot.getBoundaryPoints();
            if (points.size() < 3) continue;
            
            List<Integer> xList = new ArrayList<>();
            List<Integer> yList = new ArrayList<>();
            
            for (int i = 0; i < points.size(); i++) {
                Point2D.Double p1 = points.get(i);
                Point2D.Double p2 = points.get((i + 1) % points.size());
                
                int x1 = (int) Math.round(p1.x - offsetX);
                int y1 = (int) Math.round(p1.y - offsetY);
                int x2 = (int) Math.round(p2.x - offsetX);
                int y2 = (int) Math.round(p2.y - offsetY);
                
                Edge edge = new Edge(x1, y1, x2, y2);
                int count = edgeCount.getOrDefault(edge, 1);
                
                boolean shouldInclude;
                if (count == 1) {
                    shouldInclude = true;
                } else {
                    int owner = edgeOwner.getOrDefault(edge, -1);
                    shouldInclude = (owner == plot.getId());
                }
                
                if (shouldInclude) {
                    if (xList.isEmpty()) {
                        xList.add(x1);
                        yList.add(y1);
                    } else {
                        int lastX = xList.get(xList.size() - 1);
                        int lastY = yList.get(yList.size() - 1);
                        if (lastX != x1 || lastY != y1) {
                            xList.add(x1);
                            yList.add(y1);
                        }
                    }
                    xList.add(x2);
                    yList.add(y2);
                }
            }
            
            if (xList.size() >= 3) {
                int[] xArr = new int[xList.size()];
                int[] yArr = new int[yList.size()];
                for (int i = 0; i < xList.size(); i++) {
                    xArr[i] = xList.get(i);
                    yArr[i] = yList.get(i);
                }
                result.add(new PlotBoundaryData(plot.getId(), xArr, yArr, xArr.length));
            } else {
                int[] xArr = new int[points.size()];
                int[] yArr = new int[points.size()];
                for (int i = 0; i < points.size(); i++) {
                    xArr[i] = (int) Math.round(points.get(i).x - offsetX);
                    yArr[i] = (int) Math.round(points.get(i).y - offsetY);
                }
                result.add(new PlotBoundaryData(plot.getId(), xArr, yArr, points.size()));
            }
        }
        
        return result;
    }
    
    public static Set<Edge> getDrawnEdgeSet(List<PlotObject> plots, int offsetX, int offsetY) {
        Map<Edge, Integer> edgeCount = buildEdgeIndex(plots, offsetX, offsetY);
        Set<Edge> drawn = new HashSet<>();
        
        for (PlotObject plot : plots) {
            List<Point2D.Double> points = plot.getBoundaryPoints();
            if (points.size() < 3) continue;
            for (int i = 0; i < points.size(); i++) {
                Point2D.Double p1 = points.get(i);
                Point2D.Double p2 = points.get((i + 1) % points.size());
                Edge edge = new Edge(
                    (int) Math.round(p1.x - offsetX), (int) Math.round(p1.y - offsetY),
                    (int) Math.round(p2.x - offsetX), (int) Math.round(p2.y - offsetY)
                );
                if (edgeCount.getOrDefault(edge, 1) == 1 || !drawn.contains(edge)) {
                    drawn.add(edge);
                }
            }
        }
        return drawn;
    }
    
    public static List<Point2D.Double> simplifyBoundary(List<Point2D.Double> points, double tolerance) {
        if (points.size() < 3) return new ArrayList<>(points);
        
        boolean[] keep = new boolean[points.size()];
        keep[0] = true;
        keep[points.size() - 1] = true;
        
        // Iterative Douglas-Peucker using explicit stack to avoid StackOverflowError
        // Each stack entry: [first, last]
        java.util.Stack<int[]> stack = new java.util.Stack<>();
        stack.push(new int[]{0, points.size() - 1});
        
        while (!stack.isEmpty()) {
            int[] range = stack.pop();
            int first = range[0];
            int last = range[1];
            
            if (last <= first + 1) continue;
            
            double maxDist = 0;
            int maxIdx = first;
            for (int i = first + 1; i < last; i++) {
                double d = perpDist(points.get(i), points.get(first), points.get(last));
                if (d > maxDist) {
                    maxDist = d;
                    maxIdx = i;
                }
            }
            
            if (maxDist > tolerance) {
                keep[maxIdx] = true;
                // Push sub-ranges onto stack (order doesn't matter for correctness)
                stack.push(new int[]{first, maxIdx});
                stack.push(new int[]{maxIdx, last});
            }
        }
        
        List<Point2D.Double> result = new ArrayList<>();
        for (int i = 0; i < points.size(); i++) {
            if (keep[i]) result.add(points.get(i));
        }
        return result;
    }
    
    private static double perpDist(Point2D.Double pt, Point2D.Double a, Point2D.Double b) {
        double dx = b.x - a.x, dy = b.y - a.y;
        if (dx == 0 && dy == 0) return pt.distance(a);
        double t = Math.max(0, Math.min(1, ((pt.x - a.x) * dx + (pt.y - a.y) * dy) / (dx * dx + dy * dy)));
        return pt.distance(a.x + t * dx, a.y + t * dy);
    }
}
