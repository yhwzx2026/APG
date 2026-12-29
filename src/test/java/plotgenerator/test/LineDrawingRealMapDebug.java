package plotgenerator.test;

import java.awt.BasicStroke;
import java.awt.Color;
import java.awt.Graphics2D;
import java.awt.RenderingHints;
import java.awt.geom.Point2D;
import java.awt.geom.Path2D;
import java.awt.image.BufferedImage;
import java.io.File;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.Locale;
import java.util.Set;

import javax.imageio.ImageIO;
import javax.swing.SwingUtilities;

import org.locationtech.jts.geom.Coordinate;
import org.locationtech.jts.geom.Geometry;
import org.locationtech.jts.geom.GeometryFactory;
import org.locationtech.jts.geom.LinearRing;
import org.locationtech.jts.geom.Polygon;
import org.locationtech.jts.operation.union.UnaryUnionOp;

import plotgenerator.core.PlotObject;
import plotgenerator.core.PlotManager;
import plotgenerator.importer.LineDrawingMapImporter;
import plotgenerator.ui.PlotEditorPanel;

/**
 * Lightweight end-to-end pressure test for a real PNG line drawing.
 */
public final class LineDrawingRealMapDebug {

    private static final GeometryFactory GEOMETRY_FACTORY =
        new GeometryFactory();

    private LineDrawingRealMapDebug() {
    }

    public static void main(String[] args) throws Exception {
        if (args.length < 1 || args.length > 6) {
            throw new IllegalArgumentException(
                "Usage: LineDrawingRealMapDebug <line-drawing.png>"
                    + " [black-threshold] [min-region-size]"
                    + " [simplification-tolerance] [boundary-smoothness]"
                    + " [preview.png]");
        }

        File image = new File(args[0]).getCanonicalFile();
        if (!image.isFile()) {
            throw new IllegalArgumentException(
                "Line drawing does not exist: " + image);
        }

        int blackThreshold =
            args.length >= 2 ? Integer.parseInt(args[1]) : 96;
        int minRegionSize =
            args.length >= 3 ? Integer.parseInt(args[2]) : 8;
        double simplificationTolerance =
            args.length >= 4 ? Double.parseDouble(args[3]) : 1.0;
        double boundarySmoothness =
            args.length >= 5 ? Double.parseDouble(args[4]) : 0.9;

        LineDrawingMapImporter importer =
            new LineDrawingMapImporter();
        importer.setBlackThreshold(blackThreshold);
        importer.setMinRegionSize(minRegionSize);
        importer.setSimplificationTolerance(
            simplificationTolerance);
        importer.setBoundarySmoothness(boundarySmoothness);
        long started = System.nanoTime();
        importer.setProgressCallback((current, total, message) -> {
            if (current == 0 || current == total
                    || current % 5 == 0) {
                System.out.printf(
                    Locale.ROOT,
                    "[PNG progress] %d/%d %s%n",
                    current, total, message);
            }
        });

        LineDrawingMapImporter.Result result =
            importer.importFile(image);
        List<PlotObject> plots = result.getPlots();
        assertTrue(result.getDetectedRegions() > 0,
            "no enclosed raster regions were detected");
        assertTrue(result.getOutputRegions() > 0,
            "all raster regions were removed");
        assertTrue(!plots.isEmpty(),
            "shared topology vectorization produced no plots");
        assertTrue(plots.size() == result.getOutputRegions(),
            "line mode split source regions into artificial pieces:"
                + " plots=" + plots.size()
                + ", sourceRegions=" + result.getOutputRegions());

        Set<Integer> plotIds = new HashSet<>();
        long pointCount = 0;
        int holeCount = 0;
        double totalArea = 0.0;
        List<Polygon> polygons = new ArrayList<>(plots.size());
        for (PlotObject plot : plots) {
            assertTrue(plotIds.add(plot.getId()),
                "duplicate plot id " + plot.getId());
            List<Point2D.Double> points =
                plot.getBoundaryPoints();
            assertTrue(points.size() >= 3,
                "plot has fewer than three points: " + plot.getId());
            pointCount += points.size();
            assertPointsInCanvas(
                points, result.getWidth(), result.getHeight());
            List<List<Point2D.Double>> holes =
                plot.getHoleBoundaryPoints();
            holeCount += holes.size();
            LinearRing[] holeRings = new LinearRing[holes.size()];
            for (int i = 0; i < holes.size(); i++) {
                List<Point2D.Double> hole = holes.get(i);
                assertPointsInCanvas(
                    hole, result.getWidth(), result.getHeight());
                pointCount += hole.size();
                holeRings[i] = toLinearRing(hole);
            }
            Polygon polygon = GEOMETRY_FACTORY.createPolygon(
                toLinearRing(points), holeRings);
            assertTrue(polygon.isValid(),
                "plot geometry is invalid: " + plot.getId());
            polygons.add(polygon);
            totalArea += polygon.getArea();
        }

        double expectedArea =
            (double) result.getWidth() * result.getHeight();
        if (args.length >= 6) {
            File preview = new File(args[5]).getCanonicalFile();
            renderPreview(
                plots, result.getWidth(), result.getHeight(), preview);
            System.out.println("[PNG preview] " + preview);
        }

        Geometry coverage = UnaryUnionOp.union(polygons);
        Polygon canvas = GEOMETRY_FACTORY.createPolygon(
            new Coordinate[] {
                new Coordinate(0.0, 0.0),
                new Coordinate(result.getWidth(), 0.0),
                new Coordinate(
                    result.getWidth(), result.getHeight()),
                new Coordinate(0.0, result.getHeight()),
                new Coordinate(0.0, 0.0)
            });
        Geometry missing = canvas.difference(coverage);
        Geometry outside = coverage.difference(canvas);
        double unionArea = coverage.getArea();
        double overlapArea = Math.max(0.0, totalArea - unionArea);
        double missingArea = missing.getArea();
        double outsideArea = outside.getArea();
        System.out.printf(
            Locale.ROOT,
            "[PNG coverage] summed=%.3f union=%.3f expected=%.3f"
                + " overlap=%.3f missing=%.3f outside=%.3f%n",
            totalArea,
            unionArea,
            expectedArea,
            overlapArea,
            missingArea,
            outsideArea);
        printCoverageDefects("missing", missing);
        printCoverageDefects("outside", outside);
        double areaTolerance =
            Math.max(1.0e-6, expectedArea * 1.0e-12);
        assertTrue(
            overlapArea <= areaTolerance
                && missingArea <= areaTolerance
                && outsideArea <= areaTolerance,
            "vector coverage differs from the PNG canvas:"
                + " overlap=" + overlapArea
                + ", missing=" + missingArea
                + ", outside=" + outsideArea);

        double elapsedSeconds =
            (System.nanoTime() - started) / 1_000_000_000.0;
        System.out.printf(
            Locale.ROOT,
            "[PASS] Real PNG line drawing: %dx%d,"
                + " linePixels=%d, detectedRegions=%d,"
                + " mergedRegions=%d, artifactCandidates=%d,"
                + " outputRegions=%d,"
                + " plots=%d, holes=%d, points=%d, area=%.0f,"
                + " threshold=%d, minRegion=%d,"
                + " simplify=%.3f, smooth=%.3f, elapsed=%.2fs%n",
            result.getWidth(),
            result.getHeight(),
            result.getLinePixels(),
            result.getDetectedRegions(),
            result.getMergedRegions(),
            result.getArtifactRegions(),
            result.getOutputRegions(),
            plots.size(),
            holeCount,
            pointCount,
            totalArea,
            blackThreshold,
            minRegionSize,
            simplificationTolerance,
            boundarySmoothness,
            elapsedSeconds);
    }

    private static void assertPointsInCanvas(
            List<Point2D.Double> points, int width, int height) {
        for (Point2D.Double point : points) {
            assertTrue(
                point.x >= 0.0 && point.x <= width
                    && point.y >= 0.0 && point.y <= height,
                "plot point is outside the PNG canvas");
        }
    }

    private static void printCoverageDefects(
            String label, Geometry geometry) {
        if (geometry.isEmpty()) return;
        int count = geometry.getNumGeometries();
        for (int i = 0; i < count; i++) {
            Geometry part = geometry.getGeometryN(i);
            System.out.printf(
                Locale.ROOT,
                "[PNG coverage %s] part=%d area=%.6f points=%d"
                    + " envelope=%s%n",
                label,
                i,
                part.getArea(),
                part.getNumPoints(),
                part.getEnvelopeInternal());
            if (part.getNumPoints() <= 20) {
                System.out.println(
                    "[PNG coverage " + label + " coordinates] "
                        + part);
            }
        }
    }

    private static LinearRing toLinearRing(
            List<Point2D.Double> points) {
        Coordinate[] coordinates =
            new Coordinate[points.size() + 1];
        for (int i = 0; i < points.size(); i++) {
            Point2D.Double point = points.get(i);
            coordinates[i] =
                new Coordinate(point.x, point.y);
        }
        coordinates[points.size()] =
            new Coordinate(coordinates[0]);
        return GEOMETRY_FACTORY.createLinearRing(coordinates);
    }

    private static void renderPreview(
            List<PlotObject> plots,
            int width,
            int height,
            File output) throws Exception {
        final int previewWidth = 728;
        final int previewHeight = 677;
        BufferedImage image = new BufferedImage(
            previewWidth, previewHeight, BufferedImage.TYPE_INT_RGB);
        SwingUtilities.invokeAndWait(() -> {
            PlotManager manager = new PlotManager();
            for (PlotObject plot : plots) {
                manager.addPlot(plot);
            }
            PlotEditorPanel panel =
                new PlotEditorPanel(manager);
            panel.setSize(previewWidth, previewHeight);
            panel.doLayout();
            panel.fitToView();
            Graphics2D graphics = image.createGraphics();
            try {
                panel.printAll(graphics);
            } finally {
                graphics.dispose();
            }
        });
        File parent = output.getParentFile();
        if (parent != null && !parent.isDirectory()
                && !parent.mkdirs()) {
            throw new IllegalStateException(
                "Could not create preview directory: " + parent);
        }
        ImageIO.write(image, "png", output);
    }

    private static void assertTrue(
            boolean condition, String message) {
        if (!condition) {
            throw new AssertionError(message);
        }
    }
}
