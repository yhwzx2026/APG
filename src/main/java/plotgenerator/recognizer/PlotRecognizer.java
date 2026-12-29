package plotgenerator.recognizer;

import java.awt.geom.Point2D;
import java.util.ArrayList;
import java.util.List;

import plotgenerator.core.PlotObject;
import plotgenerator.importer.VectorGraphicsData;
import plotgenerator.importer.VectorGraphicsData.PathData;
import plotgenerator.util.ConfigManager;
import plotgenerator.util.GeometryUtils;

public class PlotRecognizer {
    
    private double closedPathTolerance;
    private double simplificationTolerance;
    private boolean simplifyEnabled;

    public PlotRecognizer() {
        ConfigManager config = ConfigManager.getInstance();
        this.closedPathTolerance = config.getDouble(ConfigManager.KEY_RECOGNITION_TOLERANCE, 1.0);
        this.simplificationTolerance = config.getDouble(ConfigManager.KEY_SIMPLIFICATION_TOLERANCE, 0.5);
        this.simplifyEnabled = true;
    }

    public PlotRecognizer(double closedPathTolerance, double simplificationTolerance) {
        this.closedPathTolerance = closedPathTolerance;
        this.simplificationTolerance = simplificationTolerance;
        this.simplifyEnabled = true;
    }

    public List<PlotObject> recognizePlots(VectorGraphicsData data) {
        List<PlotObject> plots = new ArrayList<>();
        
        if (data == null || data.getPaths().isEmpty()) {
            return plots;
        }

        int plotId = 0;
        for (PathData path : data.getPaths()) {
            List<Point2D.Double> points = path.getPoints();
            
            if (points.size() < 3) {
                continue;
            }

            if (!isClosedPath(points) && !path.isClosed()) {
                continue;
            }

            List<Point2D.Double> processedPoints = processPoints(points);

            if (processedPoints.size() >= 3) {
                PlotObject plot = new PlotObject(plotId++, processedPoints);
                plot.setName("Plot_" + plot.getId());
                plots.add(plot);
            }
        }

        return plots;
    }

    public RecognitionResult recognizeWithConfidence(VectorGraphicsData data) {
        RecognitionResult result = new RecognitionResult();
        
        if (data == null) {
            result.setSuccess(false);
            result.setErrorMessage("输入数据为空");
            return result;
        }

        int totalPaths = data.getPathCount();
        int recognizedPaths = 0;
        int skippedPaths = 0;
        List<String> warnings = new ArrayList<>();

        int plotId = 0;
        for (PathData path : data.getPaths()) {
            List<Point2D.Double> points = path.getPoints();
            
            if (points.size() < 3) {
                skippedPaths++;
                warnings.add("路径点数不足3，跳过");
                continue;
            }

            boolean isClosed = isClosedPath(points) || path.isClosed();
            
            if (!isClosed) {
                skippedPaths++;
                warnings.add("路径未闭合，跳过");
                continue;
            }

            List<Point2D.Double> processedPoints = processPoints(points);

            if (processedPoints.size() >= 3) {
                PlotObject plot = new PlotObject(plotId++, processedPoints);
                plot.setName("Plot_" + plot.getId());
                result.addPlot(plot);
                recognizedPaths++;
            }
        }

        result.setTotalPaths(totalPaths);
        result.setRecognizedPaths(recognizedPaths);
        result.setSkippedPaths(skippedPaths);
        result.setWarnings(warnings);
        result.setSuccess(true);
        
        double accuracy = totalPaths > 0 ? (double) recognizedPaths / totalPaths : 0;
        result.setAccuracy(accuracy);

        return result;
    }

    public boolean isClosedPath(List<Point2D.Double> points) {
        return GeometryUtils.isClosedPath(points, closedPathTolerance);
    }

    private List<Point2D.Double> processPoints(List<Point2D.Double> points) {
        List<Point2D.Double> processed = new ArrayList<>(points);

        processed = GeometryUtils.closePath(processed);

        if (simplifyEnabled && processed.size() > 10) {
            processed = GeometryUtils.simplifyDouglasPeucker(processed, simplificationTolerance);
        }

        processed = removeDuplicatePoints(processed);

        return processed;
    }

    private List<Point2D.Double> removeDuplicatePoints(List<Point2D.Double> points) {
        List<Point2D.Double> result = new ArrayList<>();
        
        if (points.isEmpty()) {
            return result;
        }

        result.add(points.get(0));
        
        for (int i = 1; i < points.size(); i++) {
            Point2D.Double current = points.get(i);
            Point2D.Double last = result.get(result.size() - 1);
            
            if (current.distance(last) > 0.001) {
                result.add(current);
            }
        }

        return result;
    }

    public void setClosedPathTolerance(double tolerance) {
        this.closedPathTolerance = Math.max(0, tolerance);
    }

    public void setSimplificationTolerance(double tolerance) {
        this.simplificationTolerance = Math.max(0, tolerance);
    }

    public void setSimplifyEnabled(boolean enabled) {
        this.simplifyEnabled = enabled;
    }

    public double getClosedPathTolerance() {
        return closedPathTolerance;
    }

    public double getSimplificationTolerance() {
        return simplificationTolerance;
    }

    public boolean isSimplifyEnabled() {
        return simplifyEnabled;
    }

    public static class RecognitionResult {
        private boolean success;
        private String errorMessage;
        private List<PlotObject> plots;
        private int totalPaths;
        private int recognizedPaths;
        private int skippedPaths;
        private double accuracy;
        private List<String> warnings;

        public RecognitionResult() {
            this.plots = new ArrayList<>();
            this.warnings = new ArrayList<>();
            this.success = false;
            this.totalPaths = 0;
            this.recognizedPaths = 0;
            this.skippedPaths = 0;
            this.accuracy = 0.0;
        }

        public boolean isSuccess() {
            return success;
        }

        public void setSuccess(boolean success) {
            this.success = success;
        }

        public String getErrorMessage() {
            return errorMessage;
        }

        public void setErrorMessage(String errorMessage) {
            this.errorMessage = errorMessage;
        }

        public List<PlotObject> getPlots() {
            return new ArrayList<>(plots);
        }

        public void addPlot(PlotObject plot) {
            if (plot != null) {
                plots.add(plot);
            }
        }

        public int getTotalPaths() {
            return totalPaths;
        }

        public void setTotalPaths(int totalPaths) {
            this.totalPaths = totalPaths;
        }

        public int getRecognizedPaths() {
            return recognizedPaths;
        }

        public void setRecognizedPaths(int recognizedPaths) {
            this.recognizedPaths = recognizedPaths;
        }

        public int getSkippedPaths() {
            return skippedPaths;
        }

        public void setSkippedPaths(int skippedPaths) {
            this.skippedPaths = skippedPaths;
        }

        public double getAccuracy() {
            return accuracy;
        }

        public void setAccuracy(double accuracy) {
            this.accuracy = accuracy;
        }

        public List<String> getWarnings() {
            return new ArrayList<>(warnings);
        }

        public void setWarnings(List<String> warnings) {
            this.warnings = warnings != null ? new ArrayList<>(warnings) : new ArrayList<>();
        }

        public void addWarning(String warning) {
            if (warning != null) {
                warnings.add(warning);
            }
        }

        @Override
        public String toString() {
            return String.format("RecognitionResult{success=%s, total=%d, recognized=%d, accuracy=%.2f%%}",
                    success, totalPaths, recognizedPaths, accuracy * 100);
        }
    }
}
