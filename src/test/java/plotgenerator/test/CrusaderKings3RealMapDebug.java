package plotgenerator.test;

import java.awt.geom.Point2D;
import java.io.File;
import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.stream.Stream;

import org.locationtech.jts.geom.Coordinate;
import org.locationtech.jts.geom.Geometry;
import org.locationtech.jts.geom.GeometryFactory;
import org.locationtech.jts.geom.LinearRing;
import org.locationtech.jts.geom.Polygon;
import org.locationtech.jts.index.strtree.STRtree;

import plotgenerator.core.PlotManager;
import plotgenerator.core.PlotObject;
import plotgenerator.core.PlotType;
import plotgenerator.importer.ParadoxMapImporter;
import plotgenerator.importer.ProvinceDefinition;
import plotgenerator.persistence.AoHMapExporter;

/**
 * End-to-end regression for the supplied real Crusader Kings III map.
 */
public final class CrusaderKings3RealMapDebug {

    private static final int EXPECTED_WIDTH = 9216;
    private static final int EXPECTED_HEIGHT = 4608;
    private static final int EXPECTED_DEFINITION_COUNT = 13269;
    private static final int EXPECTED_RENDERED_PROVINCE_COUNT = 12750;
    private static final int EXPECTED_SEA_COUNT = 471;
    private static final int EXPECTED_LAKE_COUNT = 75;
    private static final int EXPECTED_RIVER_COUNT = 224;
    private static final int EXPECTED_IMPASSABLE_COUNT = 1189;
    private static final double EPSILON = 1.0e-7;
    private static final GeometryFactory GEOMETRY_FACTORY =
        new GeometryFactory();

    private CrusaderKings3RealMapDebug() {
    }

    public static void main(String[] args) throws Exception {
        if (args.length < 1 || args.length > 3) {
            throw new IllegalArgumentException(
                "Usage: CrusaderKings3RealMapDebug "
                    + "<sample-root|map_data> [output-directory] "
                    + "[tolerance]");
        }

        File sampleInput = new File(args[0]).getCanonicalFile();
        File mapDataDirectory = resolveMapDataDirectory(sampleInput);
        File sampleRoot = mapDataDirectory.getParentFile();
        File definitionFile =
            requireFile(mapDataDirectory, "definition.csv");
        File defaultMapFile =
            requireFile(mapDataDirectory, "default.map");
        File provincesFile =
            requireFile(mapDataDirectory, "provinces.png");
        File adjacencyFile =
            requireFile(mapDataDirectory, "adjacencies.csv");
        File ymlSource = requireYmlSource(sampleInput, sampleRoot);

        Path output = null;
        if (args.length >= 2) {
            output = new File(args[1]).getCanonicalFile().toPath();
            requireEmptyOutputDirectory(output);
        }
        double tolerance =
            args.length >= 3 ? Double.parseDouble(args[2]) : 0.9;
        if (!Double.isFinite(tolerance) || tolerance < 0.0) {
            throw new IllegalArgumentException(
                "Tolerance must be a finite value >= 0");
        }

        long started = System.nanoTime();
        ParadoxMapImporter importer = new ParadoxMapImporter();
        importer.setProgressCallback(new ProgressLogger());
        importer.loadCrusaderKings3Definitions(
            definitionFile, defaultMapFile);
        importer.loadCrusaderKings3ProvinceNamesFromYML(ymlSource);
        verifyDefinitionCatalog(importer.getColorToProvinceMap());
        importer.loadCrusaderKings3Adjacencies(adjacencyFile);
        importer.loadProvinceImage(provincesFile);
        importer.setBoundarySmoothness(tolerance);
        importer.setMinProvinceSize(1);
        importer.setColorMatchThreshold(0);

        List<PlotObject> plots = importer.extractProvinces();
        long importedAt = System.nanoTime();

        assertEquals(
            EXPECTED_WIDTH, importer.getImageWidth(), "image width");
        assertEquals(
            EXPECTED_HEIGHT, importer.getImageHeight(), "image height");
        assertEquals(
            EXPECTED_DEFINITION_COUNT,
            importer.getColorToProvinceMap().size(),
            "active definition count");
        assertTrue(!plots.isEmpty(), "real CK3 import is empty");

        ImportMetrics metrics = validateImport(
            plots, importer.getImageWidth(), importer.getImageHeight());
        verifyLocalizedSamples(plots);
        assertTrue(
            importer.getCrusaderKings3AdjacencyCount() > 0,
            "real CK3 special adjacencies were not applied");
        long validatedAt = System.nanoTime();

        if (output != null) {
            PlotManager manager = new PlotManager();
            for (PlotObject plot : plots) {
                manager.addPlot(plot);
            }
            AoHMapExporter exporter = new AoHMapExporter();
            exporter.setExportScaleFiles(false);
            exporter.exportToAoHFormat(
                manager,
                output.toFile(),
                "CK3RealDebug",
                AoHMapExporter.ExportSettings.white(
                    importer.getImageWidth(),
                    importer.getImageHeight(),
                    1,
                    1,
                    true,
                    true));
            validateExport(output);
        }
        long finished = System.nanoTime();

        System.out.printf(
            Locale.ROOT,
            "[PASS] Real CK3 import%s: tolerance=%.3f, %dx%d,"
                + " definitions=%d, provinces=%d, sourceRegions=%d,"
                + " pieces=%d, points=%d, land=%d, sea=%d, lake=%d,"
                + " river=%d, impassable=%d, area=%.0f,"
                + " specialAdjacencies=%d, seaAdjacencies=%d,"
                + " skippedAdjacencies=%d, import=%.2fs,"
                + " validate/export=%.2fs, total=%.2fs%s%n",
            output == null ? "" : "/export",
            tolerance,
            importer.getImageWidth(),
            importer.getImageHeight(),
            importer.getColorToProvinceMap().size(),
            metrics.provinceIds.size(),
            metrics.sourceRegionIds.size(),
            plots.size(),
            metrics.pointCount,
            metrics.landPieces,
            metrics.seaPieces,
            metrics.lakePieces,
            metrics.riverPieces,
            metrics.impassablePieces,
            metrics.totalArea,
            importer.getCrusaderKings3AdjacencyCount(),
            importer.getCrusaderKings3SeaAdjacencyCount(),
            importer.getCrusaderKings3SkippedAdjacencyCount(),
            seconds(importedAt - started),
            seconds(finished - importedAt),
            seconds(finished - started),
            output == null ? "" : ", output=" + output);
    }

    private static void verifyDefinitionCatalog(
            Map<Integer, ProvinceDefinition> definitions) {
        assertEquals(
            EXPECTED_DEFINITION_COUNT,
            definitions.size(),
            "CK3 definition catalog size");
        int sea = 0;
        int lake = 0;
        int river = 0;
        int impassable = 0;
        Map<Integer, ProvinceDefinition> byId = new HashMap<>();
        for (ProvinceDefinition definition : definitions.values()) {
            byId.put(definition.getProvinceId(), definition);
            if ("sea".equals(definition.getProvinceType())) sea++;
            if ("lake".equals(definition.getProvinceType())) lake++;
            if ("river".equals(definition.getProvinceType())) river++;
            if (definition.isImpassable()) impassable++;
        }
        assertEquals(EXPECTED_SEA_COUNT, sea, "CK3 sea definitions");
        assertEquals(EXPECTED_LAKE_COUNT, lake, "CK3 lake definitions");
        assertEquals(EXPECTED_RIVER_COUNT, river, "CK3 river definitions");
        assertEquals(
            EXPECTED_IMPASSABLE_COUNT,
            impassable,
            "CK3 impassable definitions");
        assertEquals("西峡湾", byId.get(1).getName(),
            "localized VESTFIRDIR");
        assertEquals("雷克雅未克", byId.get(2).getName(),
            "localized REYKJAVIK");
        assertEquals("泰晤士河", byId.get(628).getName(),
            "localized river_thames");
        assertEquals("里加湾", byId.get(632).getName(),
            "localized sea_gulf_riga");
        assertEquals("耶尔马伦湖", byId.get(961).getName(),
            "localized lake_hjalmaren");
    }

    private static ImportMetrics validateImport(
            List<PlotObject> plots,
            int width,
            int height) {
        ImportMetrics metrics = new ImportMetrics();
        List<Polygon> polygons = new ArrayList<>(plots.size());
        STRtree index = new STRtree();
        Set<Integer> plotIds = new HashSet<>();
        Map<Integer, String> typeByProvince = new HashMap<>();

        for (int plotIndex = 0;
                plotIndex < plots.size();
                plotIndex++) {
            PlotObject plot = plots.get(plotIndex);
            assertTrue(
                plotIds.add(plot.getId()),
                "duplicate plot id " + plot.getId());
            assertEquals(
                0, plot.getHoleCount(),
                "hole decomposition for plot " + plot.getId());
            assertTrue(
                plot.getBoundaryPoints().size() >= 3,
                "plot has fewer than three points " + plot.getId());
            metrics.pointCount += plot.getBoundaryPoints().size();
            verifyCanvasBounds(
                plot.getBoundaryPoints(), width, height, plot.getId());

            Polygon polygon = toPolygon(plot.getBoundaryPoints());
            assertTrue(
                polygon.isValid(),
                "invalid CK3 polygon " + plot.getId());
            assertTrue(
                polygon.getArea() > EPSILON,
                "empty CK3 polygon " + plot.getId());
            assertNear(
                polygon.getArea(),
                plot.getArea(),
                "cached CK3 area " + plot.getId());
            metrics.totalArea += polygon.getArea();

            polygons.add(polygon);
            index.insert(polygon.getEnvelopeInternal(), plotIndex);

            int provinceId = integerProperty(plot, "provinceId");
            int sourceRegionId =
                integerProperty(plot, "sourceRegionId");
            metrics.provinceIds.add(provinceId);
            metrics.sourceRegionIds.add(sourceRegionId);
            assertEquals(
                String.valueOf(provinceId),
                stringProperty(plot, "definitionKey"),
                "definitionKey " + provinceId);

            String provinceType =
                stringProperty(plot, "provinceType")
                    .toLowerCase(Locale.ROOT);
            String previousType =
                typeByProvince.putIfAbsent(provinceId, provinceType);
            assertTrue(
                previousType == null
                    || previousType.equals(provinceType),
                "provinceType changed between pieces " + provinceId);
            if ("sea".equals(provinceType)) {
                metrics.seaPieces++;
                assertEquals(
                    PlotType.WATER, plot.getType(),
                    "sea PlotType " + provinceId);
            } else if ("lake".equals(provinceType)) {
                metrics.lakePieces++;
                assertEquals(
                    PlotType.WATER, plot.getType(),
                    "lake PlotType " + provinceId);
            } else if ("river".equals(provinceType)) {
                metrics.riverPieces++;
                assertEquals(
                    PlotType.WATER, plot.getType(),
                    "river PlotType " + provinceId);
            } else if ("land".equals(provinceType)) {
                metrics.landPieces++;
            } else {
                throw new AssertionError(
                    "unexpected CK3 provinceType " + provinceType);
            }
            if (Boolean.TRUE.equals(
                    plot.getProperty("impassable"))) {
                metrics.impassablePieces++;
            }
        }
        index.build();
        for (int firstIndex = 0;
                firstIndex < polygons.size();
                firstIndex++) {
            Polygon first = polygons.get(firstIndex);
            for (Object candidate : index.query(
                    first.getEnvelopeInternal())) {
                int secondIndex = (Integer) candidate;
                if (secondIndex <= firstIndex) continue;
                double overlap = first
                    .intersection(polygons.get(secondIndex))
                    .getArea();
                assertNear(
                    0.0,
                    overlap,
                    "CK3 polygon overlap "
                        + firstIndex + "/" + secondIndex);
            }
        }

        assertEquals(
            EXPECTED_RENDERED_PROVINCE_COUNT,
            metrics.provinceIds.size(),
            "rendered CK3 provinces");
        assertTrue(metrics.seaPieces > 0, "no CK3 sea pieces");
        assertTrue(metrics.lakePieces > 0, "no CK3 lake pieces");
        assertTrue(metrics.riverPieces > 0, "no CK3 river pieces");
        assertTrue(
            metrics.impassablePieces > 0,
            "no CK3 impassable pieces");
        assertNear(
            (double) width * height,
            metrics.totalArea,
            "real CK3 full-canvas area");
        return metrics;
    }

    private static void verifyLocalizedSamples(
            List<PlotObject> plots) {
        Map<Integer, String> expected = Map.of(
            1, "西峡湾",
            2, "雷克雅未克",
            628, "泰晤士河",
            632, "里加湾",
            961, "耶尔马伦湖");
        Set<Integer> found = new HashSet<>();
        for (PlotObject plot : plots) {
            int provinceId = integerProperty(plot, "provinceId");
            String expectedName = expected.get(provinceId);
            if (expectedName == null) continue;
            assertEquals(
                expectedName,
                plot.getName(),
                "localized plot name " + provinceId);
            found.add(provinceId);
        }
        assertEquals(
            expected.keySet(),
            found,
            "localized CK3 samples");
    }

    private static void validateExport(Path output)
            throws IOException {
        requireNonEmptyFile(
            output.resolve("data/ProvinceDetails.json"));
        requireNonEmptyFile(
            output.resolve(
                "data/ProvinceNeighboringProvinces/"
                    + "ProvinceNeighboringProvinces.json"));
        requireNonEmptyFile(
            output.resolve(
                "data/ProvincePoints/ProvincePoints.json"));
        requireNonEmptyFile(
            output.resolve(
                "data/ProvincePoints_Cut/ProvincePoints_Cut.json"));
    }

    private static void requireNonEmptyFile(Path file)
            throws IOException {
        assertTrue(
            Files.isRegularFile(file) && Files.size(file) > 0L,
            "missing or empty export file " + file);
    }

    private static File resolveMapDataDirectory(File input)
            throws IOException {
        if (isMapDataDirectory(input)) {
            return input;
        }
        File nested = new File(input, "map_data");
        if (isMapDataDirectory(nested)) {
            return nested.getCanonicalFile();
        }
        throw new IOException(
            "Cannot find map_data/provinces.png under "
                + input.getAbsolutePath());
    }

    private static boolean isMapDataDirectory(File directory) {
        return directory != null
            && new File(directory, "provinces.png").isFile()
            && new File(directory, "definition.csv").isFile()
            && new File(directory, "default.map").isFile();
    }

    private static File requireFile(
            File directory, String name) throws IOException {
        File file = new File(directory, name).getCanonicalFile();
        if (!file.isFile()) {
            throw new IOException(
                "Required real CK3 input is missing: "
                    + file.getAbsolutePath());
        }
        return file;
    }

    private static File requireYmlSource(
            File sampleInput,
            File sampleRoot) throws IOException {
        File[] candidates = {
            sampleInput,
            sampleRoot
        };
        for (File candidate : candidates) {
            if (candidate != null
                    && candidate.isDirectory()
                    && containsYml(candidate)) {
                return candidate.getCanonicalFile();
            }
        }
        throw new IOException(
            "Cannot find CK3 localization YML files beside "
                + sampleInput.getAbsolutePath());
    }

    private static boolean containsYml(File directory) {
        File[] children = directory.listFiles();
        if (children == null) return false;
        for (File child : children) {
            if (child.isFile()
                    && child.getName().toLowerCase(Locale.ROOT)
                        .endsWith(".yml")) {
                return true;
            }
        }
        return false;
    }

    private static void requireEmptyOutputDirectory(Path output)
            throws IOException {
        if (Files.exists(output)) {
            if (!Files.isDirectory(output)) {
                throw new IOException(
                    "Output path is not a directory: " + output);
            }
            try (Stream<Path> entries = Files.list(output)) {
                if (entries.findAny().isPresent()) {
                    throw new IOException(
                        "Output directory must be empty: " + output);
                }
            }
            return;
        }
        Files.createDirectories(output);
    }

    private static void verifyCanvasBounds(
            List<Point2D.Double> points,
            int width,
            int height,
            int plotId) {
        for (Point2D.Double point : points) {
            assertTrue(
                point.x >= -EPSILON
                    && point.x <= width + EPSILON
                    && point.y >= -EPSILON
                    && point.y <= height + EPSILON,
                "out-of-canvas point on plot " + plotId
                    + ": " + point);
        }
    }

    private static Polygon toPolygon(
            List<Point2D.Double> points) {
        Coordinate[] coordinates =
            new Coordinate[points.size() + 1];
        for (int index = 0; index < points.size(); index++) {
            Point2D.Double point = points.get(index);
            coordinates[index] =
                new Coordinate(point.x, point.y);
        }
        coordinates[points.size()] =
            new Coordinate(coordinates[0]);
        LinearRing shell =
            GEOMETRY_FACTORY.createLinearRing(coordinates);
        return GEOMETRY_FACTORY.createPolygon(shell);
    }

    private static int integerProperty(
            PlotObject plot, String key) {
        Object value = plot.getProperty(key);
        assertTrue(
            value instanceof Integer,
            "missing integer property " + key);
        return (Integer) value;
    }

    private static String stringProperty(
            PlotObject plot, String key) {
        Object value = plot.getProperty(key);
        return value == null ? "" : String.valueOf(value);
    }

    private static double seconds(long nanoseconds) {
        return nanoseconds / 1_000_000_000.0;
    }

    private static void assertNear(
            double expected, double actual, String label) {
        double tolerance = Math.max(EPSILON, Math.abs(expected) * 1.0e-10);
        if (Math.abs(expected - actual) > tolerance) {
            throw new AssertionError(
                label + ": expected=" + expected
                    + ", actual=" + actual);
        }
    }

    private static void assertEquals(
            Object expected, Object actual, String label) {
        if (expected == null
                ? actual != null
                : !expected.equals(actual)) {
            throw new AssertionError(
                label + ": expected=" + expected
                    + ", actual=" + actual);
        }
    }

    private static void assertTrue(
            boolean condition, String label) {
        if (!condition) {
            throw new AssertionError(label);
        }
    }

    private static final class ProgressLogger
            implements ParadoxMapImporter.ProgressCallback {
        private int previous = -10;

        @Override
        public void onProgress(
                int current, int total, String message) {
            if (current >= previous + 10 || current >= total) {
                System.out.println(
                    "[CK3 real] " + current + "/" + total
                        + " " + message);
                previous = current;
            }
        }
    }

    private static final class ImportMetrics {
        private final Set<Integer> provinceIds = new HashSet<>();
        private final Set<Integer> sourceRegionIds = new HashSet<>();
        private long pointCount;
        private int landPieces;
        private int seaPieces;
        private int lakePieces;
        private int riverPieces;
        private int impassablePieces;
        private double totalArea;
    }
}
