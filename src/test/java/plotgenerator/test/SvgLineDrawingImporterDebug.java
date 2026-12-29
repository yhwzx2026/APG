package plotgenerator.test;

import java.awt.geom.Point2D;
import java.awt.geom.Rectangle2D;
import java.io.File;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;

import org.locationtech.jts.geom.Coordinate;
import org.locationtech.jts.geom.Geometry;
import org.locationtech.jts.geom.GeometryFactory;
import org.locationtech.jts.geom.LinearRing;
import org.locationtech.jts.geom.Polygon;
import org.locationtech.jts.operation.union.UnaryUnionOp;

import plotgenerator.core.PlotObject;
import plotgenerator.importer.LineDrawingMapImporter;
import plotgenerator.importer.SVGImporter;
import plotgenerator.importer.SvgLineDrawingImporter;
import plotgenerator.recognizer.PlotRecognizer;

public final class SvgLineDrawingImporterDebug {

    private static final GeometryFactory GEOMETRY_FACTORY =
        new GeometryFactory();

    private SvgLineDrawingImporterDebug() {
    }

    public static void main(String[] args) throws Exception {
        File svgFile = args.length > 0
            ? new File(args[0]).getCanonicalFile()
            : new File(
                "src/test/resources/line-drawing-regression.svg")
                    .getCanonicalFile();
        assertTrue(svgFile.isFile(),
            "SVG regression fixture does not exist: " + svgFile);

        List<PlotObject> genericPlots =
            new PlotRecognizer(1.0, 0.0).recognizePlots(
                new SVGImporter().importFile(svgFile));
        assertTrue(hasStrokeShapedPlot(genericPlots),
            "fixture no longer reproduces the generic SVG "
                + "closed-stroke bug");

        SvgLineDrawingImporter importer =
            new SvgLineDrawingImporter();
        importer.setBlackThreshold(96);
        importer.setMinRegionSize(1);
        importer.setSimplificationTolerance(0.8);
        importer.setBoundarySmoothness(0.9);

        LineDrawingMapImporter.Result first =
            importer.importFile(svgFile);
        LineDrawingMapImporter.Result second =
            importer.importFile(svgFile);

        assertTrue(first.getWidth() == 120
                && first.getHeight() == 80,
            "SVG viewport was not preserved");
        assertTrue(first.getDetectedRegions() == 5,
            "expected five regions separated by SVG boundary ink, got "
                + first.getDetectedRegions());
        assertTrue(first.getOutputRegions() == 5,
            "SVG line-art conversion changed the region count");
        assertTrue(!first.getPlots().isEmpty(),
            "SVG line-art conversion produced no plots");
        assertTrue(!hasStrokeShapedPlot(first.getPlots()),
            "a thick SVG stroke was emitted as a plot");
        assertTrue(
            signature(first.getPlots()).equals(
                signature(second.getPlots())),
            "SVG line-art conversion is not deterministic");

        for (PlotObject plot : first.getPlots()) {
            assertTrue(plot.getHoleCount() == 0,
                "SVG line-art plot contains a hole: "
                    + plot.getId());
            assertTrue(plot.getBoundaryPoints().size() >= 3,
                "SVG line-art plot has fewer than three points");
        }

        Geometry coverage = UnaryUnionOp.union(
            toPolygons(first.getPlots()));
        double expectedArea =
            (double) first.getWidth() * first.getHeight();
        assertTrue(
            Math.abs(coverage.getArea() - expectedArea) < 1.0e-6,
            "SVG vector coverage contains a gap or overlap: area="
                + coverage.getArea() + ", expected=" + expectedArea);

        System.out.printf(
            Locale.ROOT,
            "[PASS] SVG file line drawing: regions=%d, plots=%d, "
                + "linePixels=%d, area=%.0f; generic mode remains "
                + "separate and still recognizes the closed stroke%n",
            first.getOutputRegions(),
            first.getPlots().size(),
            first.getLinePixels(),
            coverage.getArea());
    }

    private static boolean hasStrokeShapedPlot(
            List<PlotObject> plots) {
        for (PlotObject plot : plots) {
            Rectangle2D bounds = plot.getBounds();
            if (bounds == null) continue;
            boolean verticalStroke =
                bounds.getWidth() <= 6.0
                    && bounds.getHeight() >= 75.0;
            boolean horizontalStroke =
                bounds.getHeight() <= 6.0
                    && bounds.getWidth() >= 110.0;
            if (verticalStroke || horizontalStroke) {
                return true;
            }
        }
        return false;
    }

    private static String signature(List<PlotObject> plots) {
        StringBuilder result = new StringBuilder();
        for (PlotObject plot : plots) {
            result.append(plot.getId()).append(':');
            for (Point2D.Double point
                    : plot.getBoundaryPoints()) {
                result.append(
                    String.format(
                        Locale.ROOT,
                        "%.6f,%.6f;",
                        point.x,
                        point.y));
            }
            result.append('|');
        }
        return result.toString();
    }

    private static List<Polygon> toPolygons(
            List<PlotObject> plots) {
        List<Polygon> result = new ArrayList<>();
        for (PlotObject plot : plots) {
            List<Point2D.Double> points =
                plot.getBoundaryPoints();
            Coordinate[] coordinates =
                new Coordinate[points.size() + 1];
            for (int i = 0; i < points.size(); i++) {
                Point2D.Double point = points.get(i);
                coordinates[i] =
                    new Coordinate(point.x, point.y);
            }
            coordinates[points.size()] =
                new Coordinate(coordinates[0]);
            LinearRing shell =
                GEOMETRY_FACTORY.createLinearRing(coordinates);
            result.add(
                GEOMETRY_FACTORY.createPolygon(shell));
        }
        return result;
    }

    private static void assertTrue(
            boolean condition, String message) {
        if (!condition) {
            throw new AssertionError(message);
        }
    }
}
