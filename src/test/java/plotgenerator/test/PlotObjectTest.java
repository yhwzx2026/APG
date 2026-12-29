package plotgenerator.test;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.BeforeEach;
import static org.junit.jupiter.api.Assertions.*;

import java.awt.geom.Point2D;
import java.util.ArrayList;
import java.util.List;

import plotgenerator.core.PlotObject;
import plotgenerator.core.PlotType;
import plotgenerator.core.PlotManager;

public class PlotObjectTest {
    
    private PlotObject plot;
    
    @BeforeEach
    public void setUp() {
        plot = new PlotObject(1);
    }
    
    @Test
    public void testPlotCreation() {
        assertNotNull(plot);
        assertEquals(1, plot.getId());
        assertEquals("Plot_1", plot.getName());
        assertEquals(PlotType.LAND, plot.getType());
    }
    
    @Test
    public void testAddPoints() {
        plot.addPoint(0, 0);
        plot.addPoint(100, 0);
        plot.addPoint(100, 100);
        plot.addPoint(0, 100);
        
        assertEquals(4, plot.getPointCount());
        assertTrue(plot.isClosed());
    }
    
    @Test
    public void testAreaCalculation() {
        List<Point2D.Double> points = new ArrayList<>();
        points.add(new Point2D.Double(0, 0));
        points.add(new Point2D.Double(100, 0));
        points.add(new Point2D.Double(100, 100));
        points.add(new Point2D.Double(0, 100));
        
        plot.setBoundaryPoints(points);
        
        assertEquals(10000.0, plot.getArea(), 0.01);
    }
    
    @Test
    public void testTriangleArea() {
        List<Point2D.Double> points = new ArrayList<>();
        points.add(new Point2D.Double(0, 0));
        points.add(new Point2D.Double(100, 0));
        points.add(new Point2D.Double(50, 100));
        
        plot.setBoundaryPoints(points);
        
        assertEquals(5000.0, plot.getArea(), 0.01);
    }
    
    @Test
    public void testCenterCalculation() {
        List<Point2D.Double> points = new ArrayList<>();
        points.add(new Point2D.Double(0, 0));
        points.add(new Point2D.Double(100, 0));
        points.add(new Point2D.Double(100, 100));
        points.add(new Point2D.Double(0, 100));
        
        plot.setBoundaryPoints(points);
        
        assertNotNull(plot.getCenter());
        assertEquals(50.0, plot.getCenter().x, 0.01);
        assertEquals(50.0, plot.getCenter().y, 0.01);
    }
    
    @Test
    public void testBoundsCalculation() {
        List<Point2D.Double> points = new ArrayList<>();
        points.add(new Point2D.Double(10, 20));
        points.add(new Point2D.Double(110, 20));
        points.add(new Point2D.Double(110, 120));
        points.add(new Point2D.Double(10, 120));
        
        plot.setBoundaryPoints(points);
        
        assertNotNull(plot.getBounds());
        assertEquals(10.0, plot.getBounds().getX(), 0.01);
        assertEquals(20.0, plot.getBounds().getY(), 0.01);
        assertEquals(100.0, plot.getBounds().getWidth(), 0.01);
        assertEquals(100.0, plot.getBounds().getHeight(), 0.01);
    }
    
    @Test
    public void testPointInPolygon() {
        List<Point2D.Double> points = new ArrayList<>();
        points.add(new Point2D.Double(0, 0));
        points.add(new Point2D.Double(100, 0));
        points.add(new Point2D.Double(100, 100));
        points.add(new Point2D.Double(0, 100));
        
        plot.setBoundaryPoints(points);
        
        assertTrue(plot.contains(new Point2D.Double(50, 50)));
        assertTrue(plot.contains(new Point2D.Double(10, 10)));
        assertFalse(plot.contains(new Point2D.Double(200, 200)));
        assertFalse(plot.contains(new Point2D.Double(-10, -10)));
    }
    
    @Test
    public void testNeighbors() {
        plot.addNeighbor(2);
        plot.addNeighbor(3);
        
        assertEquals(2, plot.getNeighbors().size());
        assertTrue(plot.getNeighbors().contains(2));
        assertTrue(plot.getNeighbors().contains(3));
        
        plot.removeNeighbor(2);
        assertEquals(1, plot.getNeighbors().size());
        assertFalse(plot.getNeighbors().contains(2));
    }
    
    @Test
    public void testProperties() {
        plot.setProperty("key1", "value1");
        plot.setProperty("key2", 123);
        
        assertEquals("value1", plot.getProperty("key1"));
        assertEquals(123, plot.getProperty("key2"));
        assertNull(plot.getProperty("nonexistent"));
    }
    
    @Test
    public void testTypeChange() {
        plot.setType(PlotType.WATER);
        assertEquals(PlotType.WATER, plot.getType());
        
        plot.setType(PlotType.FOREST);
        assertEquals(PlotType.FOREST, plot.getType());
    }
    
    @Test
    public void testColor() {
        plot.setColorRGB(0xFF0000);
        assertEquals(0xFF0000, plot.getColorRGB());
    }
    
    @Test
    public void testEqualsAndHashCode() {
        PlotObject plot1 = new PlotObject(1);
        PlotObject plot2 = new PlotObject(1);
        PlotObject plot3 = new PlotObject(2);
        
        assertEquals(plot1, plot2);
        assertNotEquals(plot1, plot3);
        assertEquals(plot1.hashCode(), plot2.hashCode());
    }
}
