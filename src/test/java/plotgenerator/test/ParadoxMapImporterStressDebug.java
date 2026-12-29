package plotgenerator.test;

import java.awt.geom.Point2D;
import java.io.BufferedOutputStream;
import java.io.DataOutputStream;
import java.io.File;
import java.io.FileOutputStream;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;

import org.locationtech.jts.geom.Coordinate;
import org.locationtech.jts.geom.Geometry;
import org.locationtech.jts.geom.GeometryCollection;
import org.locationtech.jts.geom.GeometryFactory;
import org.locationtech.jts.geom.LinearRing;
import org.locationtech.jts.geom.MultiPolygon;
import org.locationtech.jts.geom.Polygon;
import org.locationtech.jts.index.strtree.STRtree;
import org.locationtech.jts.operation.union.UnaryUnionOp;

import plotgenerator.core.BoundaryQualityValidator;
import plotgenerator.core.PlotObject;
import plotgenerator.importer.ParadoxMapImporter;

/**
 * Runs the real EU4/HOI4 import path, or EU5's image-color fallback path.
 */
public final class ParadoxMapImporterStressDebug {

    private static final double EPSILON = 1.0e-7;
    private static final double OVERLAP_THRESHOLD =
        BoundaryQualityValidator.OVERLAP_AREA_THRESHOLD;
    private static final double GAP_THRESHOLD =
        BoundaryQualityValidator.GAP_AREA_THRESHOLD;
    private static final GeometryFactory GEOMETRY_FACTORY = new GeometryFactory();

    private ParadoxMapImporterStressDebug() {
    }

    public static void main(String[] args) throws Exception {
        boolean eu5Files = args.length > 0
            && "--eu5-files".equalsIgnoreCase(args[0]);
        if ((!eu5Files && (args.length < 2 || args.length > 4))
                || (eu5Files && (args.length < 4 || args.length > 6))) {
            throw new IllegalArgumentException(
                "Usage: ParadoxMapImporterStressDebug <definition.csv> <provinces.bmp>"
                    + " [tolerance] [cache.bin]\n"
                    + "   or: ParadoxMapImporterStressDebug --eu5 <locations.png>"
                    + " [tolerance] [cache.bin]\n"
                    + "   or: ParadoxMapImporterStressDebug --eu5-files"
                    + " <0_default.txt|00_default.txt> <locations.png>"
                    + " <adjacencies.csv> [tolerance] [cache.bin]");
        }

        boolean eu5ImageColors = !eu5Files && "--eu5".equalsIgnoreCase(args[0]);
        File definition =
            eu5ImageColors ? null : new File(eu5Files ? args[1] : args[0]);
        File provinces = new File(eu5Files ? args[2] : args[1]);
        File adjacencies = eu5Files ? new File(args[3]) : null;
        int toleranceIndex = eu5Files ? 4 : 2;
        int cacheIndex = eu5Files ? 5 : 3;
        double tolerance = args.length > toleranceIndex
            ? Double.parseDouble(args[toleranceIndex]) : 0.9;
        if (!Double.isFinite(tolerance) || tolerance < 0.0) {
            throw new IllegalArgumentException("Tolerance must be a finite value >= 0");
        }
        if ((!eu5ImageColors && !definition.isFile())
                || !provinces.isFile()
                || (eu5Files && !adjacencies.isFile())) {
            throw new IllegalArgumentException("Definition or provinces bitmap does not exist");
        }

        long started = System.nanoTime();
        ParadoxMapImporter importer = new ParadoxMapImporter();
        boolean eu4Definition =
            !eu5ImageColors && !eu5Files && isEu4Definition(definition);
        if (eu5Files) {
            File mapDataDir = provinces.getParentFile();
            importer.loadEU5Definitions(
                definition,
                existingFile(mapDataDir, "default.map"),
                existingFile(mapDataDir, "location_templates.txt"));
            importer.loadEU5Adjacencies(adjacencies);
        } else if (eu5ImageColors) {
            importer.useEU5ImageColorsAsDefinitions();
        } else if (eu4Definition) {
            importer.loadDefinition(definition);
        } else {
            importer.loadHOI4Definition(definition);
        }
        importer.loadProvinceImage(provinces);
        importer.setBoundarySmoothness(tolerance);
        importer.setMinProvinceSize(1);
        importer.setColorMatchThreshold(0);

        List<PlotObject> plots = importer.extractProvinces();
        String gameName = eu5Files
            ? "EU5 strict"
            : (eu5ImageColors ? "EU5" : (eu4Definition ? "EU4" : "HOI4"));
        long pointCount = 0;
        double totalArea = 0.0;
        for (PlotObject plot : plots) {
            List<Point2D.Double> points = plot.getBoundaryPoints();
            if (points.size() < 3) {
                throw new AssertionError("Province has fewer than three boundary points");
            }
            pointCount += points.size();
            for (List<Point2D.Double> hole : plot.getHoleBoundaryPoints()) {
                if (hole.size() < 3) {
                    throw new AssertionError("Province has a hole with fewer than three points");
                }
                pointCount += hole.size();
            }
            totalArea += plot.getArea();
        }

        if (plots.isEmpty()) {
            throw new AssertionError("Real " + gameName + " import produced no provinces");
        }
        if (args.length > cacheIndex) {
            writeCache(
                new File(args[cacheIndex]),
                importer.getImageWidth(),
                importer.getImageHeight(),
                plots);
        }

        TopologyMetrics topology =
            diagnoseTopology(plots, importer.getImageWidth(), importer.getImageHeight());
        double expectedArea = (double) importer.getImageWidth() * importer.getImageHeight();
        double areaTolerance = Math.max(
            EPSILON, expectedArea * 1.0e-12);
        if (topology.overlapCount != 0 || topology.gapCount != 0
                || Math.abs(totalArea - expectedArea) > areaTolerance
                || Math.abs(topology.unionArea - expectedArea) > areaTolerance) {
            throw new AssertionError(
                "Real " + gameName + " topology failed: overlaps=" + topology.overlapCount
                    + ", overlapArea=" + topology.overlapArea
                    + ", gaps=" + topology.gapCount
                    + ", gapArea=" + topology.gapArea
                    + ", summedArea=" + totalArea
                    + ", unionArea=" + topology.unionArea
                    + ", expectedArea=" + expectedArea);
        }

        double elapsedSeconds = (System.nanoTime() - started) / 1_000_000_000.0;
        System.out.printf(
            "[PASS] Real %s import: tolerance=%.3f, %dx%d, plots=%d, points=%d,"
                + " area=%.0f, specialAdjacencies=%d, seaAdjacencies=%d,"
                + " skippedAdjacencies=%d, elapsed=%.2fs%n",
            gameName,
            tolerance,
            importer.getImageWidth(), importer.getImageHeight(), plots.size(), pointCount,
            totalArea,
            importer.getEU5AdjacencyCount(),
            importer.getEU5SeaAdjacencyCount(),
            importer.getEU5SkippedAdjacencyCount(),
            elapsedSeconds);
    }

    private static File existingFile(File directory, String name) {
        if (directory == null) return null;
        File file = new File(directory, name);
        return file.isFile() ? file : null;
    }

    private static boolean isEu4Definition(File definition) throws IOException {
        try (var reader = Files.newBufferedReader(
                definition.toPath(), StandardCharsets.UTF_8)) {
            String firstLine = reader.readLine();
            return firstLine != null
                && firstLine.toLowerCase(Locale.ROOT).startsWith("province;");
        }
    }

    private static TopologyMetrics diagnoseTopology(
            List<PlotObject> plots, int width, int height) {
        List<Polygon> polygons = new ArrayList<>(plots.size());
        STRtree index = new STRtree();
        for (int i = 0; i < plots.size(); i++) {
            Polygon polygon = toPolygon(plots.get(i));
            polygons.add(polygon);
            index.insert(polygon.getEnvelopeInternal(), i);
        }

        int overlapCount = 0;
        double overlapArea = 0.0;
        for (int i = 0; i < polygons.size(); i++) {
            Polygon first = polygons.get(i);
            @SuppressWarnings("unchecked")
            List<Integer> candidates = index.query(first.getEnvelopeInternal());
            for (int j : candidates) {
                if (j <= i) continue;
                Geometry overlap = first.intersection(polygons.get(j));
                double area = overlap.getArea();
                if (area <= OVERLAP_THRESHOLD) continue;
                overlapCount++;
                overlapArea += area;
                System.out.println("[DIAG] overlap #" + overlapCount
                    + ": plots=" + i + "/" + j
                    + ", provinces=" + provinceId(plots.get(i))
                    + "/" + provinceId(plots.get(j))
                    + ", area=" + area
                    + ", envelope=" + overlap.getEnvelopeInternal());
            }
        }

        Geometry union = UnaryUnionOp.union(polygons);
        List<Polygon> gaps = new ArrayList<>();
        collectInteriorRings(union, gaps);
        double gapArea = 0.0;
        for (int i = 0; i < gaps.size(); i++) {
            Polygon gap = gaps.get(i);
            gapArea += gap.getArea();
            @SuppressWarnings("unchecked")
            List<Integer> candidates = index.query(gap.getEnvelopeInternal());
            List<Integer> nearbyProvinces = new ArrayList<>();
            for (int plotIndex : candidates) {
                int provinceId = provinceId(plots.get(plotIndex));
                if (!nearbyProvinces.contains(provinceId)) {
                    nearbyProvinces.add(provinceId);
                }
            }
            System.out.println("[DIAG] gap #" + (i + 1)
                + ": area=" + gap.getArea()
                + ", envelope=" + gap.getEnvelopeInternal()
                + ", nearbyProvinces=" + nearbyProvinces);
        }
        double expectedArea = (double) width * height;
        System.out.println("[DIAG] topology: overlaps=" + overlapCount
            + ", overlapArea=" + overlapArea
            + ", gaps=" + gaps.size()
            + ", gapArea=" + gapArea
            + ", unionArea=" + union.getArea()
            + ", expectedArea=" + expectedArea);
        return new TopologyMetrics(
            overlapCount, overlapArea, gaps.size(), gapArea, union.getArea());
    }

    private static Polygon toPolygon(PlotObject plot) {
        LinearRing shell = toLinearRing(plot.getBoundaryPoints());
        List<List<Point2D.Double>> holes = plot.getHoleBoundaryPoints();
        LinearRing[] holeRings = new LinearRing[holes.size()];
        for (int i = 0; i < holes.size(); i++) {
            holeRings[i] = toLinearRing(holes.get(i));
        }
        return GEOMETRY_FACTORY.createPolygon(shell, holeRings);
    }

    private static LinearRing toLinearRing(List<Point2D.Double> points) {
        Coordinate[] coordinates = new Coordinate[points.size() + 1];
        for (int i = 0; i < points.size(); i++) {
            Point2D.Double point = points.get(i);
            coordinates[i] = new Coordinate(point.x, point.y);
        }
        coordinates[coordinates.length - 1] = new Coordinate(coordinates[0]);
        return GEOMETRY_FACTORY.createLinearRing(coordinates);
    }

    private static void collectInteriorRings(Geometry geometry, List<Polygon> output) {
        if (geometry instanceof Polygon) {
            Polygon polygon = (Polygon) geometry;
            for (int i = 0; i < polygon.getNumInteriorRing(); i++) {
                LinearRing ring = GEOMETRY_FACTORY.createLinearRing(
                    polygon.getInteriorRingN(i).getCoordinates());
                Polygon gap = GEOMETRY_FACTORY.createPolygon(ring);
                if (gap.getArea() > GAP_THRESHOLD) {
                    output.add(gap);
                }
            }
            return;
        }
        if (geometry instanceof MultiPolygon || geometry instanceof GeometryCollection) {
            for (int i = 0; i < geometry.getNumGeometries(); i++) {
                collectInteriorRings(geometry.getGeometryN(i), output);
            }
        }
    }

    private static int provinceId(PlotObject plot) {
        Object value = plot.getProperty("provinceId");
        return value instanceof Integer ? (Integer) value : -1;
    }

    private static void writeCache(
            File cache, int width, int height, List<PlotObject> plots) throws IOException {
        try (DataOutputStream output = new DataOutputStream(
                new BufferedOutputStream(new FileOutputStream(cache)))) {
            output.writeInt(width);
            output.writeInt(height);
            output.writeInt(plots.size());
            for (PlotObject plot : plots) {
                output.writeInt(provinceId(plot));
                List<Point2D.Double> points = plot.getBoundaryPoints();
                output.writeInt(points.size());
                for (Point2D.Double point : points) {
                    output.writeDouble(point.x);
                    output.writeDouble(point.y);
                }
                List<List<Point2D.Double>> holes = plot.getHoleBoundaryPoints();
                output.writeInt(holes.size());
                for (List<Point2D.Double> hole : holes) {
                    output.writeInt(hole.size());
                    for (Point2D.Double point : hole) {
                        output.writeDouble(point.x);
                        output.writeDouble(point.y);
                    }
                }
            }
        }
        System.out.println("[DIAG] wrote boundary cache: " + cache.getAbsolutePath());
    }

    private static final class TopologyMetrics {
        private final int overlapCount;
        private final double overlapArea;
        private final int gapCount;
        private final double gapArea;
        private final double unionArea;

        private TopologyMetrics(
                int overlapCount,
                double overlapArea,
                int gapCount,
                double gapArea,
                double unionArea) {
            this.overlapCount = overlapCount;
            this.overlapArea = overlapArea;
            this.gapCount = gapCount;
            this.gapArea = gapArea;
            this.unionArea = unionArea;
        }
    }
}
