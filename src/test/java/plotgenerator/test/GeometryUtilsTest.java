package plotgenerator.test;

import org.junit.jupiter.api.Test;
import static org.junit.jupiter.api.Assertions.*;

import java.awt.geom.Point2D;
import java.util.ArrayList;
import java.util.List;

import plotgenerator.util.GeometryUtils;

public class GeometryUtilsTest {
    
    @Test
    public void testCalculateAreaSquare() {
        List<Point2D.Double> points = new ArrayList<>();
        points.add(new Point2D.Double(0, 0));
        points.add(new Point2D.Double(100, 0));
        points.add(new Point2D.Double(100, 100));
        points.add(new Point2D.Double(0, 100));
        
        double area = GeometryUtils.calculateArea(points);
        
        assertEquals(10000.0, area, 0.01);
    }
    
    @Test
    public void testCalculateAreaTriangle() {
        List<Point2D.Double> points = new ArrayList<>();
        points.add(new Point2D.Double(0, 0));
        points.add(new Point2D.Double(100, 0));
        points.add(new Point2D.Double(50, 100));
        
        double area = GeometryUtils.calculateArea(points);
        
        assertEquals(5000.0, area, 0.01);
    }
    
    @Test
    public void testCalculateCentroid() {
        List<Point2D.Double> points = new ArrayList<>();
        points.add(new Point2D.Double(0, 0));
        points.add(new Point2D.Double(100, 0));
        points.add(new Point2D.Double(100, 100));
        points.add(new Point2D.Double(0, 100));
        
        Point2D.Double centroid = GeometryUtils.calculateCentroid(points);
        
        assertNotNull(centroid);
        assertEquals(50.0, centroid.x, 0.01);
        assertEquals(50.0, centroid.y, 0.01);
    }
    
    @Test
    public void testCalculateBounds() {
        List<Point2D.Double> points = new ArrayList<>();
        points.add(new Point2D.Double(10, 20));
        points.add(new Point2D.Double(110, 20));
        points.add(new Point2D.Double(110, 120));
        points.add(new Point2D.Double(10, 120));
        
        java.awt.geom.Rectangle2D.Double bounds = GeometryUtils.calculateBounds(points);
        
        assertNotNull(bounds);
        assertEquals(10.0, bounds.x, 0.01);
        assertEquals(20.0, bounds.y, 0.01);
        assertEquals(100.0, bounds.width, 0.01);
        assertEquals(100.0, bounds.height, 0.01);
    }
    
    @Test
    public void testIsClosedPathTrue() {
        List<Point2D.Double> points = new ArrayList<>();
        points.add(new Point2D.Double(0, 0));
        points.add(new Point2D.Double(100, 0));
        points.add(new Point2D.Double(100, 100));
        points.add(new Point2D.Double(0, 100));
        points.add(new Point2D.Double(0, 0));
        
        assertTrue(GeometryUtils.isClosedPath(points, 1.0));
    }
    
    @Test
    public void testIsClosedPathFalse() {
        List<Point2D.Double> points = new ArrayList<>();
        points.add(new Point2D.Double(0, 0));
        points.add(new Point2D.Double(100, 0));
        points.add(new Point2D.Double(100, 100));
        points.add(new Point2D.Double(0, 100));
        
        assertFalse(GeometryUtils.isClosedPath(points, 0.1));
    }
    
    @Test
    public void testPointInPolygonTrue() {
        List<Point2D.Double> polygon = new ArrayList<>();
        polygon.add(new Point2D.Double(0, 0));
        polygon.add(new Point2D.Double(100, 0));
        polygon.add(new Point2D.Double(100, 100));
        polygon.add(new Point2D.Double(0, 100));
        
        Point2D.Double point = new Point2D.Double(50, 50);
        
        assertTrue(GeometryUtils.pointInPolygon(point, polygon));
    }
    
    @Test
    public void testPointInPolygonFalse() {
        List<Point2D.Double> polygon = new ArrayList<>();
        polygon.add(new Point2D.Double(0, 0));
        polygon.add(new Point2D.Double(100, 0));
        polygon.add(new Point2D.Double(100, 100));
        polygon.add(new Point2D.Double(0, 100));
        
        Point2D.Double point = new Point2D.Double(200, 200);
        
        assertFalse(GeometryUtils.pointInPolygon(point, polygon));
    }
    
    @Test
    public void testDistance() {
        Point2D.Double p1 = new Point2D.Double(0, 0);
        Point2D.Double p2 = new Point2D.Double(3, 4);
        
        double distance = GeometryUtils.distance(p1, p2);
        
        assertEquals(5.0, distance, 0.01);
    }
    
    @Test
    public void testSimplifyDouglasPeucker() {
        List<Point2D.Double> points = new ArrayList<>();
        points.add(new Point2D.Double(0, 0));
        points.add(new Point2D.Double(50, 1));
        points.add(new Point2D.Double(100, 0));
        
        List<Point2D.Double> simplified = GeometryUtils.simplifyDouglasPeucker(points, 2.0);
        
        assertEquals(2, simplified.size());
    }
    
    @Test
    public void testClosePath() {
        List<Point2D.Double> points = new ArrayList<>();
        points.add(new Point2D.Double(0, 0));
        points.add(new Point2D.Double(100, 0));
        points.add(new Point2D.Double(100, 100));
        points.add(new Point2D.Double(0, 100));
        
        List<Point2D.Double> closed = GeometryUtils.closePath(points);
        
        assertEquals(5, closed.size());
        assertEquals(closed.get(0), closed.get(closed.size() - 1));
    }
    
    @Test
    public void testConvexHull() {
        List<Point2D.Double> points = new ArrayList<>();
        points.add(new Point2D.Double(0, 0));
        points.add(new Point2D.Double(50, 50));
        points.add(new Point2D.Double(100, 0));
        points.add(new Point2D.Double(100, 100));
        points.add(new Point2D.Double(0, 100));
        
        List<Point2D.Double> hull = GeometryUtils.convexHull(points);
        
        assertNotNull(hull);
        assertTrue(hull.size() >= 3);
    }
}
