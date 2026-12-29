package plotgenerator.recognizer;

import java.awt.geom.Point2D;
import java.awt.geom.Rectangle2D;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;

import plotgenerator.core.PlotObject;
import plotgenerator.util.GeometryUtils;

public class TopologyAnalyzer {
    
    private double proximityThreshold;

    public TopologyAnalyzer() {
        this.proximityThreshold = 2.0;
    }

    public TopologyAnalyzer(double proximityThreshold) {
        this.proximityThreshold = proximityThreshold;
    }

    public Map<Integer, List<Integer>> buildAdjacencyMap(List<PlotObject> plots) {
        Map<Integer, List<Integer>> adjacencyMap = new HashMap<>();
        
        if (plots == null || plots.isEmpty()) {
            return adjacencyMap;
        }

        for (PlotObject plot : plots) {
            adjacencyMap.put(plot.getId(), new ArrayList<>());
        }

        for (int i = 0; i < plots.size(); i++) {
            for (int j = i + 1; j < plots.size(); j++) {
                PlotObject p1 = plots.get(i);
                PlotObject p2 = plots.get(j);
                
                if (areAdjacent(p1, p2)) {
                    adjacencyMap.get(p1.getId()).add(p2.getId());
                    adjacencyMap.get(p2.getId()).add(p1.getId());
                }
            }
        }

        return adjacencyMap;
    }

    public boolean areAdjacent(PlotObject p1, PlotObject p2) {
        if (p1 == null || p2 == null) {
            return false;
        }

        Rectangle2D bounds1 = p1.getBounds();
        Rectangle2D bounds2 = p2.getBounds();
        
        if (bounds1 == null || bounds2 == null) {
            return false;
        }

        Rectangle2D expanded1 = new Rectangle2D.Double(
            bounds1.getX() - proximityThreshold,
            bounds1.getY() - proximityThreshold,
            bounds1.getWidth() + 2 * proximityThreshold,
            bounds1.getHeight() + 2 * proximityThreshold
        );

        if (!expanded1.intersects(bounds2)) {
            return false;
        }

        return checkPointProximity(p1.getBoundaryPoints(), p2.getBoundaryPoints());
    }

    private boolean checkPointProximity(List<Point2D.Double> points1, List<Point2D.Double> points2) {
        for (Point2D.Double pt1 : points1) {
            for (Point2D.Double pt2 : points2) {
                if (pt1.distance(pt2) <= proximityThreshold) {
                    return true;
                }
            }
        }
        return false;
    }

    public boolean contains(PlotObject outer, PlotObject inner) {
        if (outer == null || inner == null) {
            return false;
        }

        List<Point2D.Double> innerPoints = inner.getBoundaryPoints();
        
        for (Point2D.Double point : innerPoints) {
            if (!outer.contains(point)) {
                return false;
            }
        }

        return true;
    }

    public boolean overlaps(PlotObject p1, PlotObject p2) {
        if (p1 == null || p2 == null) {
            return false;
        }

        List<Point2D.Double> points1 = p1.getBoundaryPoints();
        List<Point2D.Double> points2 = p2.getBoundaryPoints();

        for (Point2D.Double pt : points2) {
            if (p1.contains(pt)) {
                return true;
            }
        }

        for (Point2D.Double pt : points1) {
            if (p2.contains(pt)) {
                return true;
            }
        }

        return false;
    }

    public List<Set<Integer>> findConnectedComponents(List<PlotObject> plots) {
        List<Set<Integer>> components = new ArrayList<>();
        
        if (plots == null || plots.isEmpty()) {
            return components;
        }

        Map<Integer, List<Integer>> adjacencyMap = buildAdjacencyMap(plots);
        Set<Integer> visited = new HashSet<>();

        for (PlotObject plot : plots) {
            int id = plot.getId();
            if (!visited.contains(id)) {
                Set<Integer> component = new HashSet<>();
                dfs(id, adjacencyMap, visited, component);
                components.add(component);
            }
        }

        return components;
    }

    private void dfs(int nodeId, Map<Integer, List<Integer>> adjacencyMap, 
                     Set<Integer> visited, Set<Integer> component) {
        visited.add(nodeId);
        component.add(nodeId);

        List<Integer> neighbors = adjacencyMap.get(nodeId);
        if (neighbors != null) {
            for (Integer neighbor : neighbors) {
                if (!visited.contains(neighbor)) {
                    dfs(neighbor, adjacencyMap, visited, component);
                }
            }
        }
    }

    public List<Integer> findIsolatedPlots(List<PlotObject> plots) {
        List<Integer> isolated = new ArrayList<>();
        
        if (plots == null || plots.isEmpty()) {
            return isolated;
        }

        Map<Integer, List<Integer>> adjacencyMap = buildAdjacencyMap(plots);
        
        for (PlotObject plot : plots) {
            List<Integer> neighbors = adjacencyMap.get(plot.getId());
            if (neighbors == null || neighbors.isEmpty()) {
                isolated.add(plot.getId());
            }
        }

        return isolated;
    }

    public Map<Integer, Integer> calculateNeighborCounts(List<PlotObject> plots) {
        Map<Integer, Integer> counts = new HashMap<>();
        
        if (plots == null || plots.isEmpty()) {
            return counts;
        }

        Map<Integer, List<Integer>> adjacencyMap = buildAdjacencyMap(plots);
        
        for (Map.Entry<Integer, List<Integer>> entry : adjacencyMap.entrySet()) {
            counts.put(entry.getKey(), entry.getValue().size());
        }

        return counts;
    }

    public List<PlotObject> findNeighborsOf(PlotObject plot, List<PlotObject> allPlots) {
        List<PlotObject> neighbors = new ArrayList<>();
        
        if (plot == null || allPlots == null) {
            return neighbors;
        }

        for (PlotObject other : allPlots) {
            if (!other.equals(plot) && areAdjacent(plot, other)) {
                neighbors.add(other);
            }
        }

        return neighbors;
    }

    public double calculateTotalSharedBoundary(PlotObject p1, PlotObject p2) {
        if (!areAdjacent(p1, p2)) {
            return 0.0;
        }

        double sharedLength = 0.0;
        List<Point2D.Double> points1 = p1.getBoundaryPoints();
        List<Point2D.Double> points2 = p2.getBoundaryPoints();

        for (int i = 0; i < points1.size(); i++) {
            Point2D.Double pt = points1.get(i);
            
            for (Point2D.Double otherPt : points2) {
                if (pt.distance(otherPt) <= proximityThreshold) {
                    int nextIdx = (i + 1) % points1.size();
                    sharedLength += pt.distance(points1.get(nextIdx)) / 2;
                    break;
                }
            }
        }

        return sharedLength;
    }

    public void setProximityThreshold(double threshold) {
        this.proximityThreshold = Math.max(0, threshold);
    }

    public double getProximityThreshold() {
        return proximityThreshold;
    }
}
