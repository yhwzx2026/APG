package plotgenerator.test;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.BeforeEach;
import static org.junit.jupiter.api.Assertions.*;

import java.awt.geom.Point2D;
import java.util.ArrayList;
import java.util.List;

import plotgenerator.core.PlotManager;
import plotgenerator.core.PlotObject;
import plotgenerator.core.PlotType;

public class PlotManagerTest {
    
    private PlotManager manager;
    
    @BeforeEach
    public void setUp() {
        manager = new PlotManager();
    }
    
    @Test
    public void testCreatePlot() {
        PlotObject plot = manager.createPlot();
        
        assertNotNull(plot);
        assertEquals(0, plot.getId());
        assertEquals(1, manager.getPlotCount());
    }
    
    @Test
    public void testCreateMultiplePlots() {
        manager.createPlot();
        manager.createPlot();
        manager.createPlot();
        
        assertEquals(3, manager.getPlotCount());
    }
    
    @Test
    public void testGetPlot() {
        PlotObject created = manager.createPlot();
        int id = created.getId();
        
        PlotObject retrieved = manager.getPlot(id);
        
        assertNotNull(retrieved);
        assertEquals(created, retrieved);
    }
    
    @Test
    public void testDeletePlot() {
        PlotObject plot = manager.createPlot();
        int id = plot.getId();
        
        manager.deletePlot(id);
        
        assertNull(manager.getPlot(id));
        assertEquals(0, manager.getPlotCount());
    }
    
    @Test
    public void testGetAllPlots() {
        manager.createPlot();
        manager.createPlot();
        manager.createPlot();
        
        List<PlotObject> plots = manager.getAllPlots();
        
        assertEquals(3, plots.size());
    }
    
    @Test
    public void testGetPlotsByType() {
        PlotObject plot1 = manager.createPlot();
        plot1.setType(PlotType.LAND);
        manager.updatePlot(plot1);
        
        PlotObject plot2 = manager.createPlot();
        plot2.setType(PlotType.WATER);
        manager.updatePlot(plot2);
        
        PlotObject plot3 = manager.createPlot();
        plot3.setType(PlotType.LAND);
        manager.updatePlot(plot3);
        
        List<PlotObject> landPlots = manager.getPlotsByType(PlotType.LAND);
        List<PlotObject> waterPlots = manager.getPlotsByType(PlotType.WATER);
        
        assertEquals(2, landPlots.size());
        assertEquals(1, waterPlots.size());
    }
    
    @Test
    public void testFindPlotAtPoint() {
        List<Point2D.Double> points = new ArrayList<>();
        points.add(new Point2D.Double(0, 0));
        points.add(new Point2D.Double(100, 0));
        points.add(new Point2D.Double(100, 100));
        points.add(new Point2D.Double(0, 100));
        
        PlotObject plot = manager.createPlot(points);
        
        Point2D.Double insidePoint = new Point2D.Double(50, 50);
        Point2D.Double outsidePoint = new Point2D.Double(200, 200);
        
        PlotObject foundInside = manager.findPlotAtPoint(insidePoint);
        PlotObject foundOutside = manager.findPlotAtPoint(outsidePoint);
        
        assertNotNull(foundInside);
        assertEquals(plot, foundInside);
        assertNull(foundOutside);
    }
    
    @Test
    public void testClear() {
        manager.createPlot();
        manager.createPlot();
        manager.createPlot();
        
        manager.clear();
        
        assertEquals(0, manager.getPlotCount());
    }
    
    @Test
    public void testProjectName() {
        manager.setProjectName("测试项目");
        assertEquals("测试项目", manager.getProjectName());
    }
    
    @Test
    public void testStatistics() {
        List<Point2D.Double> points1 = new ArrayList<>();
        points1.add(new Point2D.Double(0, 0));
        points1.add(new Point2D.Double(100, 0));
        points1.add(new Point2D.Double(100, 100));
        points1.add(new Point2D.Double(0, 100));
        
        PlotObject plot1 = manager.createPlot(points1);
        plot1.setType(PlotType.LAND);
        manager.updatePlot(plot1);
        
        List<Point2D.Double> points2 = new ArrayList<>();
        points2.add(new Point2D.Double(200, 0));
        points2.add(new Point2D.Double(300, 0));
        points2.add(new Point2D.Double(300, 100));
        points2.add(new Point2D.Double(200, 100));
        
        PlotObject plot2 = manager.createPlot(points2);
        plot2.setType(PlotType.WATER);
        manager.updatePlot(plot2);
        
        java.util.Map<String, Object> stats = manager.getStatistics();
        
        assertEquals(2, stats.get("totalPlots"));
        assertNotNull(stats.get("typeDistribution"));
        assertEquals(20000.0, (Double) stats.get("totalArea"), 0.01);
    }
}
