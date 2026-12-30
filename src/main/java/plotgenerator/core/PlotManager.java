package plotgenerator.core;

import java.util.ArrayList;
import java.util.Collections;
import java.util.Comparator;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.concurrent.atomic.AtomicInteger;

public class PlotManager {
    private final Map<Integer, PlotObject> plots;
    private final AtomicInteger idGenerator;
    private String projectName;
    private String backgroundPath;

    public PlotManager() {
        this.plots = new HashMap<>();
        this.idGenerator = new AtomicInteger(0);
        this.projectName = "未命名项目";
        this.backgroundPath = null;
    }

    public PlotObject createPlot() {
        int id = idGenerator.getAndIncrement();
        while (plots.containsKey(Integer.valueOf(id))) {
            id = idGenerator.getAndIncrement();
        }
        PlotObject plot = new PlotObject(id);
        plots.put(id, plot);
        return plot;
    }

    public PlotObject createPlot(List<java.awt.geom.Point2D.Double> points) {
        PlotObject plot = createPlot();
        plot.setBoundaryPoints(points);
        return plot;
    }

    public PlotObject getPlot(int id) {
        return plots.get(id);
    }

    public void updatePlot(PlotObject plot) {
        if (plot != null) {
            plots.put(plot.getId(), plot);
        }
    }
    
    public void addPlot(PlotObject plot) {
        if (plot != null) {
            plots.put(plot.getId(), plot);
            advanceIdGenerator(plot.getId());
        }
    }

    /**
     * 让 {@link #createPlot()} 的下一个 ID 落在已有地块之后，
     * 避免导入的 ID 稀疏/不连续（例如保持原地块 ID）时新建地块覆盖已有地块。
     */
    private void advanceIdGenerator(int usedId) {
        if (usedId < 0 || usedId == Integer.MAX_VALUE) {
            return;
        }
        int next = usedId + 1;
        idGenerator.updateAndGet(current -> Math.max(current, next));
    }

    public void deletePlot(int id) {
        PlotObject removed = plots.remove(id);
        if (removed != null) {
            for (PlotObject plot : plots.values()) {
                plot.removeNeighbor(id);
            }
        }
    }

    public void deletePlots(List<Integer> ids) {
        if (ids != null) {
            for (Integer id : ids) {
                deletePlot(id);
            }
        }
    }

    public List<PlotObject> getAllPlots() {
        return new ArrayList<>(plots.values());
    }

    public List<PlotObject> getPlotsByType(PlotType type) {
        List<PlotObject> result = new ArrayList<>();
        for (PlotObject plot : plots.values()) {
            if (plot.getType() == type) {
                result.add(plot);
            }
        }
        return result;
    }

    public List<PlotObject> getPlotsInBounds(java.awt.geom.Rectangle2D bounds) {
        List<PlotObject> result = new ArrayList<>();
        for (PlotObject plot : plots.values()) {
            java.awt.geom.Rectangle2D plotBounds = plot.getBounds();
            if (plotBounds != null && bounds.intersects(plotBounds)) {
                result.add(plot);
            }
        }
        return result;
    }

    public PlotObject findPlotAtPoint(java.awt.geom.Point2D.Double point) {
        for (PlotObject plot : plots.values()) {
            if (plot.contains(point)) {
                return plot;
            }
        }
        return null;
    }

    public List<PlotObject> findPlotsAtPoint(java.awt.geom.Point2D.Double point) {
        List<PlotObject> result = new ArrayList<>();
        for (PlotObject plot : plots.values()) {
            if (plot.contains(point)) {
                result.add(plot);
            }
        }
        return result;
    }

    public void mergePlots(List<Integer> plotIds) {
        if (plotIds == null || plotIds.size() < 2) {
            return;
        }

        List<PlotObject> toMerge = new ArrayList<>();
        for (Integer id : plotIds) {
            PlotObject plot = plots.get(id);
            if (plot != null) {
                toMerge.add(plot);
            }
        }

        if (toMerge.size() < 2) {
            return;
        }

        PlotObject merged = createPlot();
        merged.setName("Merged_" + merged.getId());

        List<java.awt.geom.Point2D.Double> allPoints = new ArrayList<>();
        for (PlotObject plot : toMerge) {
            allPoints.addAll(plot.getBoundaryPoints());
            merged.addNeighbor(plot.getId());
        }

        for (PlotObject neighbor : toMerge) {
            for (Integer nid : neighbor.getNeighbors()) {
                if (!plotIds.contains(nid)) {
                    merged.addNeighbor(nid);
                }
            }
        }

        for (Integer id : plotIds) {
            deletePlot(id);
        }

        updatePlot(merged);
    }

    public void calculateAllNeighbors() {
        List<PlotObject> allPlots = getAllPlots();
        
        for (PlotObject plot : allPlots) {
            plot.setNeighbors(new ArrayList<>());
        }

        for (int i = 0; i < allPlots.size(); i++) {
            for (int j = i + 1; j < allPlots.size(); j++) {
                PlotObject p1 = allPlots.get(i);
                PlotObject p2 = allPlots.get(j);
                
                if (areNeighbors(p1, p2)) {
                    p1.addNeighbor(p2.getId());
                    p2.addNeighbor(p1.getId());
                }
            }
        }
    }

    private boolean areNeighbors(PlotObject p1, PlotObject p2) {
        List<java.awt.geom.Point2D.Double> points1 = p1.getBoundaryPoints();
        List<java.awt.geom.Point2D.Double> points2 = p2.getBoundaryPoints();

        double threshold = 2.0;

        for (java.awt.geom.Point2D.Double pt1 : points1) {
            for (java.awt.geom.Point2D.Double pt2 : points2) {
                if (pt1.distance(pt2) <= threshold) {
                    return true;
                }
            }
        }

        return false;
    }

    public int getPlotCount() {
        return plots.size();
    }

    public void clear() {
        plots.clear();
        idGenerator.set(0);
    }

    public String getProjectName() {
        return projectName;
    }

    public void setProjectName(String projectName) {
        this.projectName = projectName != null ? projectName : "未命名项目";
    }

    public String getBackgroundPath() {
        return backgroundPath;
    }

    public void setBackgroundPath(String backgroundPath) {
        this.backgroundPath = backgroundPath;
    }

    public Map<String, Object> getStatistics() {
        Map<String, Object> stats = new HashMap<>();
        stats.put("totalPlots", plots.size());
        
        Map<PlotType, Integer> typeCount = new HashMap<>();
        for (PlotType type : PlotType.values()) {
            typeCount.put(type, 0);
        }
        
        double totalArea = 0.0;
        for (PlotObject plot : plots.values()) {
            typeCount.merge(plot.getType(), 1, Integer::sum);
            totalArea += plot.getArea();
        }
        
        stats.put("typeDistribution", typeCount);
        stats.put("totalArea", totalArea);
        stats.put("averageArea", plots.isEmpty() ? 0 : totalArea / plots.size());
        
        return stats;
    }

    public List<PlotObject> getSortedPlots(Comparator<PlotObject> comparator) {
        List<PlotObject> sorted = getAllPlots();
        sorted.sort(comparator);
        return sorted;
    }

    public List<PlotObject> getPlotsSortedByArea() {
        return getSortedPlots((a, b) -> Double.compare(b.getArea(), a.getArea()));
    }

    public List<PlotObject> getPlotsSortedByName() {
        return getSortedPlots(Comparator.comparing(PlotObject::getName));
    }
}
