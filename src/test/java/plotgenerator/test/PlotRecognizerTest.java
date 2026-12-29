package plotgenerator.test;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.BeforeEach;
import static org.junit.jupiter.api.Assertions.*;

import java.awt.geom.Point2D;
import java.util.ArrayList;
import java.util.List;

import plotgenerator.core.PlotObject;
import plotgenerator.recognizer.PlotRecognizer;
import plotgenerator.recognizer.PlotRecognizer.RecognitionResult;
import plotgenerator.importer.VectorGraphicsData;
import plotgenerator.importer.VectorGraphicsData.PathData;

public class PlotRecognizerTest {
    
    private PlotRecognizer recognizer;
    
    @BeforeEach
    public void setUp() {
        recognizer = new PlotRecognizer(1.0, 0.5);
    }
    
    @Test
    public void testRecognizeClosedPolygon() {
        VectorGraphicsData data = new VectorGraphicsData();
        
        PathData path = new PathData();
        path.addPoint(0, 0);
        path.addPoint(100, 0);
        path.addPoint(100, 100);
        path.addPoint(0, 100);
        path.setClosed(true);
        
        data.addPath(path);
        
        List<PlotObject> plots = recognizer.recognizePlots(data);
        
        assertEquals(1, plots.size());
        assertTrue(plots.get(0).isClosed());
    }
    
    @Test
    public void testRecognizeOpenPath() {
        VectorGraphicsData data = new VectorGraphicsData();
        
        PathData path = new PathData();
        path.addPoint(0, 0);
        path.addPoint(100, 0);
        path.addPoint(100, 100);
        path.setClosed(false);
        
        data.addPath(path);
        
        List<PlotObject> plots = recognizer.recognizePlots(data);
        
        assertEquals(0, plots.size());
    }
    
    @Test
    public void testRecognizeMultipleClosedPaths() {
        VectorGraphicsData data = new VectorGraphicsData();
        
        PathData path1 = new PathData();
        path1.addPoint(0, 0);
        path1.addPoint(100, 0);
        path1.addPoint(100, 100);
        path1.addPoint(0, 100);
        path1.setClosed(true);
        
        PathData path2 = new PathData();
        path2.addPoint(200, 0);
        path2.addPoint(300, 0);
        path2.addPoint(300, 100);
        path2.addPoint(200, 100);
        path2.setClosed(true);
        
        data.addPath(path1);
        data.addPath(path2);
        
        List<PlotObject> plots = recognizer.recognizePlots(data);
        
        assertEquals(2, plots.size());
    }
    
    @Test
    public void testRecognizeWithConfidence() {
        VectorGraphicsData data = new VectorGraphicsData();
        
        PathData closedPath = new PathData();
        closedPath.addPoint(0, 0);
        closedPath.addPoint(100, 0);
        closedPath.addPoint(100, 100);
        closedPath.addPoint(0, 100);
        closedPath.setClosed(true);
        
        PathData openPath = new PathData();
        openPath.addPoint(0, 0);
        openPath.addPoint(100, 0);
        openPath.addPoint(100, 100);
        openPath.setClosed(false);
        
        data.addPath(closedPath);
        data.addPath(openPath);
        
        RecognitionResult result = recognizer.recognizeWithConfidence(data);
        
        assertTrue(result.isSuccess());
        assertEquals(2, result.getTotalPaths());
        assertEquals(1, result.getRecognizedPaths());
        assertEquals(1, result.getSkippedPaths());
        assertEquals(0.5, result.getAccuracy(), 0.01);
    }
    
    @Test
    public void testRecognizeEmptyData() {
        VectorGraphicsData data = new VectorGraphicsData();
        
        List<PlotObject> plots = recognizer.recognizePlots(data);
        
        assertEquals(0, plots.size());
    }
    
    @Test
    public void testRecognizeNullData() {
        List<PlotObject> plots = recognizer.recognizePlots(null);
        
        assertEquals(0, plots.size());
    }
    
    @Test
    public void testIsClosedPath() {
        List<Point2D.Double> closedPoints = new ArrayList<>();
        closedPoints.add(new Point2D.Double(0, 0));
        closedPoints.add(new Point2D.Double(100, 0));
        closedPoints.add(new Point2D.Double(100, 100));
        closedPoints.add(new Point2D.Double(0, 100));
        closedPoints.add(new Point2D.Double(0, 0));
        
        assertTrue(recognizer.isClosedPath(closedPoints));
        
        List<Point2D.Double> openPoints = new ArrayList<>();
        openPoints.add(new Point2D.Double(0, 0));
        openPoints.add(new Point2D.Double(100, 0));
        openPoints.add(new Point2D.Double(100, 100));
        openPoints.add(new Point2D.Double(0, 100));
        
        assertFalse(recognizer.isClosedPath(openPoints));
    }
    
    @Test
    public void testSetTolerance() {
        recognizer.setClosedPathTolerance(5.0);
        assertEquals(5.0, recognizer.getClosedPathTolerance(), 0.01);
        
        recognizer.setSimplificationTolerance(2.0);
        assertEquals(2.0, recognizer.getSimplificationTolerance(), 0.01);
    }
}
