package plotgenerator.test;

import java.awt.geom.Point2D;
import java.io.File;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.regex.Pattern;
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
import plotgenerator.importer.EU5AdjacencyLoader;
import plotgenerator.importer.ParadoxMapImporter;
import plotgenerator.importer.ParadoxTerrainMapper;
import plotgenerator.persistence.AoHMapExporter;

/**
 * End-to-end regression test for a real Imperator: Rome map.
 */
public final class ImperatorRealMapDebug {

    private static final int EXPECTED_WIDTH = 8192;
    private static final int EXPECTED_HEIGHT = 4096;
    private static final int EXPECTED_DEFINITION_COUNT = 8062;
    private static final double EPSILON = 1.0e-7;
    private static final GeometryFactory GEOMETRY_FACTORY =
        new GeometryFactory();
    private static final Pattern NEIGHBOR_FILE_PATTERN = Pattern.compile(
        "ProvinceNeighboringProvinces(?:_\\d+)?\\.json");

    private ImperatorRealMapDebug() {
    }

    public static void main(String[] args) throws Exception {
        if (args.length < 1 || args.length > 3) {
            throw new IllegalArgumentException(
                "Usage: ImperatorRealMapDebug <sample-root|map_data>"
                    + " [output-directory] [tolerance]");
        }

        File sampleInput = new File(args[0]).getCanonicalFile();
        File mapDataDirectory = resolveMapDataDirectory(sampleInput);
        File sampleRoot = mapDataDirectory.getParentFile();
        File definitionFile = requireFile(
            mapDataDirectory, "definition.csv");
        File defaultMapFile = requireFile(
            mapDataDirectory, "default.map");
        File provincesFile = requireFile(
            mapDataDirectory, "provinces.png");
        File adjacencyFile = requireFile(
            mapDataDirectory, "adjacencies.csv");
        File ymlFile = requireYmlFile(sampleInput, sampleRoot);

        Path output = args.length >= 2
            ? new File(args[1]).getCanonicalFile().toPath()
            : Files.createTempDirectory("plotgenerator-imperator-real-");
        requireEmptyOutputDirectory(output);

        double tolerance =
            args.length >= 3 ? Double.parseDouble(args[2]) : 0.9;
        if (!Double.isFinite(tolerance) || tolerance < 0.0) {
            throw new IllegalArgumentException(
                "Tolerance must be a finite value >= 0");
        }

        long started = System.nanoTime();
        ParadoxMapImporter importer = new ParadoxMapImporter();
        importer.setProgressCallback(new ProgressLogger());
        importer.loadImperatorDefinitions(definitionFile, defaultMapFile);
        importer.loadImperatorProvinceNamesFromYML(ymlFile);
        importer.loadImperatorAdjacencies(adjacencyFile);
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
        assertTrue(!plots.isEmpty(), "real Imperator import is empty");

        ImportMetrics metrics = validateImport(
            plots, importer.getImageWidth(), importer.getImageHeight());
        verifyLocalizedRome(plots);
        verifyClassifications(metrics);
        verifyAdjacencies(importer, adjacencyFile, plots);
        long validatedAt = System.nanoTime();

        PlotManager manager = new PlotManager();
        for (PlotObject plot : plots) {
            manager.addPlot(plot);
        }

        AoHMapExporter exporter = new AoHMapExporter();
        exporter.setExportScaleFiles(false);
        exporter.setProgressCallback(new ExportProgressLogger());
        exporter.exportToAoHFormat(
            manager,
            output.toFile(),
            "ImperatorRealDebug",
            AoHMapExporter.ExportSettings.white(
                importer.getImageWidth(),
                importer.getImageHeight(),
                1,
                1,
                true,
                true));
        ExportMetrics exportMetrics =
            validateExport(output, plots, metrics);
        long finished = System.nanoTime();

        System.out.printf(
            Locale.ROOT,
            "[PASS] Real Imperator import/export: tolerance=%.3f,"
                + " %dx%d, definitions=%d, provinces=%d,"
                + " sourceRegions=%d, pieces=%d, points=%d,"
                + " land=%d, sea=%d, lake=%d, area=%.0f,"
                + " specialAdjacencies=%d, seaAdjacencies=%d,"
                + " skippedAdjacencies=%d, connections=%d,"
                + " files=%d, bytes=%d, import=%.2fs,"
                + " validate=%.2fs, export=%.2fs, total=%.2fs,"
                + " output=%s%n",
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
            metrics.totalArea,
            importer.getImperatorAdjacencyCount(),
            importer.getImperatorSeaAdjacencyCount(),
            importer.getImperatorSkippedAdjacencyCount(),
            exportMetrics.connectionCount,
            exportMetrics.fileCount,
            exportMetrics.totalBytes,
            seconds(importedAt - started),
            seconds(validatedAt - importedAt),
            seconds(finished - validatedAt),
            seconds(finished - started),
            output);
    }

    private static File resolveMapDataDirectory(File input)
            throws IOException {
        File directProvinces = new File(input, "provinces.png");
        if (directProvinces.isFile()) {
            return input;
        }
        File nested = new File(input, "map_data");
        if (new File(nested, "provinces.png").isFile()) {
            return nested.getCanonicalFile();
        }
        throw new IOException(
            "Cannot find map_data/provinces.png under "
                + input.getAbsolutePath());
    }

    private static File requireFile(File directory, String name)
            throws IOException {
        File file = new File(directory, name).getCanonicalFile();
        if (!file.isFile()) {
            throw new IOException(
                "Required real-map input is missing: "
                    + file.getAbsolutePath());
        }
        return file;
    }

    private static File requireYmlFile(
            File sampleInput,
            File sampleRoot) throws IOException {
        List<File> candidates = List.of(
            new File(sampleInput, "provincenames_l_simp_chinese.yml"),
            new File(sampleRoot, "provincenames_l_simp_chinese.yml"));
        for (File candidate : candidates) {
            if (candidate.isFile()) {
                return candidate.getCanonicalFile();
            }
        }
        throw new IOException(
            "Cannot find provincenames_l_simp_chinese.yml beside "
                + sampleInput.getAbsolutePath());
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

    private static ImportMetrics validateImport(
            List<PlotObject> plots,
            int width,
            int height) {
        ImportMetrics metrics = new ImportMetrics();
        List<Polygon> polygons = new ArrayList<>(plots.size());
        STRtree index = new STRtree();
        Set<Integer> plotIds = new HashSet<>();
        Map<Integer, String> provinceTypes = new HashMap<>();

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

            List<Point2D.Double> points = plot.getBoundaryPoints();
            assertTrue(
                points.size() >= 3,
                "plot has fewer than three points: " + plot.getId());
            metrics.pointCount += points.size();
            verifyCanvasBounds(points, width, height, plot.getId());

            Polygon polygon = toPolygon(points);
            assertTrue(
                polygon.isValid(),
                "invalid polygon for plot " + plot.getId());
            assertTrue(
                polygon.getArea() > EPSILON,
                "empty polygon for plot " + plot.getId());
            assertNear(
                polygon.getArea(),
                plot.getArea(),
                "cached plot area " + plot.getId());
            metrics.totalArea += polygon.getArea();
            polygons.add(polygon);
            index.insert(polygon.getEnvelopeInternal(), plotIndex);

            int provinceId = integerProperty(plot, "provinceId");
            int sourceRegionId =
                integerProperty(plot, "sourceRegionId");
            metrics.provinceIds.add(provinceId);
            metrics.sourceRegionIds.add(sourceRegionId);

            String provinceType =
                stringProperty(plot, "provinceType")
                    .toLowerCase(Locale.ROOT);
            String previousType =
                provinceTypes.putIfAbsent(provinceId, provinceType);
            assertTrue(
                previousType == null
                    || previousType.equals(provinceType),
                "province type changed between pieces for "
                    + provinceId);
            assertEquals(
                String.valueOf(provinceId),
                stringProperty(plot, "definitionKey"),
                "definition key for province " + provinceId);

            if ("land".equals(provinceType)) {
                metrics.landPieces++;
                PlotType expectedTerrainType =
                    ParadoxTerrainMapper.toPlotType(
                        stringProperty(plot, "terrainType"),
                        stringProperty(plot, "sourceTerrainType"));
                assertEquals(
                    expectedTerrainType,
                    plot.getType(),
                    "land PlotType for province " + provinceId);
            } else if ("sea".equals(provinceType)) {
                metrics.seaPieces++;
                assertEquals(
                    PlotType.WATER,
                    plot.getType(),
                    "sea PlotType for province " + provinceId);
            } else if ("lake".equals(provinceType)) {
                metrics.lakePieces++;
                assertEquals(
                    PlotType.WATER,
                    plot.getType(),
                    "lake PlotType for province " + provinceId);
            } else {
                throw new AssertionError(
                    "Unexpected provinceType '" + provinceType
                        + "' for province " + provinceId);
            }
        }
        index.build();

        int overlapCount = 0;
        double overlapArea = 0.0;
        for (int firstIndex = 0;
                firstIndex < polygons.size();
                firstIndex++) {
            Polygon first = polygons.get(firstIndex);
            @SuppressWarnings("unchecked")
            List<Integer> candidates =
                index.query(first.getEnvelopeInternal());
            for (int secondIndex : candidates) {
                if (secondIndex <= firstIndex) continue;
                Geometry intersection =
                    first.intersection(polygons.get(secondIndex));
                double area = intersection.getArea();
                if (area <= EPSILON) continue;
                overlapCount++;
                overlapArea += area;
                if (overlapCount <= 10) {
                    System.out.println(
                        "[DIAG] Imperator overlap: plots="
                            + plots.get(firstIndex).getId() + "/"
                            + plots.get(secondIndex).getId()
                            + ", provinces="
                            + integerProperty(
                                plots.get(firstIndex), "provinceId")
                            + "/"
                            + integerProperty(
                                plots.get(secondIndex), "provinceId")
                            + ", area=" + area
                            + ", envelope="
                            + intersection.getEnvelopeInternal());
                }
            }
        }

        double expectedArea = (double) width * height;
        assertEquals(0, overlapCount, "overlap count");
        assertNear(0.0, overlapArea, "overlap area");
        assertNear(expectedArea, metrics.totalArea, "summed area");
        return metrics;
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
                "plot " + plotId + " escaped the source canvas at "
                    + point);
        }
    }

    private static void verifyLocalizedRome(List<PlotObject> plots) {
        int pieceCount = 0;
        for (PlotObject plot : plots) {
            if (integerProperty(plot, "provinceId") != 1) {
                continue;
            }
            pieceCount++;
            assertEquals(
                "\u7F57\u9A6C",
                plot.getName(),
                "localized name for province 1");
        }
        assertTrue(pieceCount > 0, "province 1 was not rendered");
    }

    private static void verifyClassifications(ImportMetrics metrics) {
        assertTrue(
            metrics.provinceIds.size() > 7500,
            "too few rendered province definitions: "
                + metrics.provinceIds.size());
        assertTrue(
            metrics.sourceRegionIds.size() >= metrics.provinceIds.size(),
            "source region count is smaller than province count");
        assertTrue(
            metrics.landPieces > 6500,
            "land classification count is unreasonable: "
                + metrics.landPieces);
        assertTrue(
            metrics.seaPieces > 600,
            "sea classification count is unreasonable: "
                + metrics.seaPieces);
        assertTrue(
            metrics.lakePieces > 100,
            "lake classification count is unreasonable: "
                + metrics.lakePieces);
    }

    private static void verifyAdjacencies(
            ParadoxMapImporter importer,
            File adjacencyFile,
            List<PlotObject> plots) throws IOException {
        int loaded = EU5AdjacencyLoader.load(adjacencyFile).size();
        int applied = importer.getImperatorAdjacencyCount();
        int skipped = importer.getImperatorSkippedAdjacencyCount();
        int sea = importer.getImperatorSeaAdjacencyCount();

        assertEquals(
            loaded,
            applied + skipped,
            "loaded/applied/skipped adjacency accounting");
        assertTrue(
            applied > 100,
            "too few real special adjacencies applied: " + applied);
        assertTrue(
            sea > 50 && sea <= applied,
            "real sea adjacency count is unreasonable: " + sea);
        assertTrue(
            skipped < loaded,
            "all real special adjacencies were skipped");

        int endpointMetadataCount = 0;
        for (PlotObject plot : plots) {
            Object value =
                plot.getProperty("imperatorSpecialAdjacencyCount");
            if (value instanceof Number) {
                endpointMetadataCount +=
                    ((Number) value).intValue();
            }
        }
        assertEquals(
            applied * 2,
            endpointMetadataCount,
            "special adjacency endpoint metadata count");
    }

    private static ExportMetrics validateExport(
            Path output,
            List<PlotObject> plots,
            ImportMetrics importMetrics) throws IOException {
        Path detailsFile =
            output.resolve("data/ProvinceDetails.json");
        assertTrue(
            Files.isRegularFile(detailsFile),
            "ProvinceDetails.json was not exported");
        String details =
            Files.readString(detailsFile, StandardCharsets.UTF_8);
        assertEquals(
            plots.size(),
            countOccurrences(details, "{pid:"),
            "ProvinceDetails entry count");
        assertEquals(
            importMetrics.landPieces,
            countOccurrences(details, "lp:-1"),
            "exported land lp count");
        assertEquals(
            importMetrics.seaPieces,
            countOccurrences(details, "lp:-2"),
            "exported sea lp count");
        assertEquals(
            importMetrics.lakePieces,
            countOccurrences(details, "lp:-3"),
            "exported lake lp count");

        Path scaleDirectory = output.resolve("data/scales");
        long scaleFileCount;
        try (Stream<Path> files = Files.walk(scaleDirectory)) {
            scaleFileCount =
                files.filter(Files::isRegularFile).count();
        }
        assertEquals(
            3L,
            scaleFileCount,
            "only scale metadata should be exported");
        assertTrue(
            Files.isRegularFile(
                scaleDirectory.resolve("AvailableScales.txt")),
            "AvailableScales.txt was not exported");
        assertTrue(
            Files.isRegularFile(
                scaleDirectory.resolve("DefinedScales.json")),
            "DefinedScales.json was not exported");
        assertTrue(
            Files.isRegularFile(
                scaleDirectory.resolve("DefinedScales_Low.json")),
            "DefinedScales_Low.json was not exported");
        Path scaleLevelDirectory = scaleDirectory.resolve("1");
        assertTrue(
            Files.isDirectory(scaleLevelDirectory),
            "scale level directory was not initialized");
        try (Stream<Path> files = Files.list(scaleLevelDirectory)) {
            assertEquals(
                0L,
                files.filter(Files::isRegularFile).count(),
                "per-province scale files must remain disabled");
        }

        assertTrue(
            Files.isRegularFile(output.resolve("provinces/0.png")),
            "province raster tile was not exported");
        assertTrue(
            Files.isRegularFile(
                output.resolve("background/main/0_0.png")),
            "background tile was not exported");
        assertTrue(
            Files.isRegularFile(output.resolve("Config.json")),
            "Config.json was not exported");

        int connectionCount = 0;
        Path neighboring =
            output.resolve("data/ProvinceNeighboringProvinces");
        try (Stream<Path> files = Files.list(neighboring)) {
            for (Path file :
                    (Iterable<Path>) files
                        .filter(Files::isRegularFile)
                        .filter(path -> NEIGHBOR_FILE_PATTERN.matcher(
                            path.getFileName().toString()).matches())
                        ::iterator) {
                String content =
                    Files.readString(file, StandardCharsets.UTF_8);
                connectionCount +=
                    countOccurrences(content, "{pid:");
            }
        }
        assertTrue(
            connectionCount > plots.size(),
            "too few real shared-border connections exported: "
                + connectionCount);

        long fileCount;
        long totalBytes;
        try (Stream<Path> files = Files.walk(output)) {
            long[] totals = files
                .filter(Files::isRegularFile)
                .mapToLong(path -> {
                    try {
                        return Files.size(path);
                    } catch (IOException exception) {
                        throw new FileSizeException(exception);
                    }
                })
                .collect(
                    () -> new long[2],
                    (result, size) -> {
                        result[0]++;
                        result[1] += size;
                    },
                    (left, right) -> {
                        left[0] += right[0];
                        left[1] += right[1];
                    });
            fileCount = totals[0];
            totalBytes = totals[1];
        } catch (FileSizeException exception) {
            throw exception.ioException;
        }
        assertTrue(fileCount > 50, "AoH3 export produced too few files");
        assertTrue(totalBytes > 0, "AoH3 export is empty");
        return new ExportMetrics(
            connectionCount, fileCount, totalBytes);
    }

    private static Polygon toPolygon(List<Point2D.Double> points) {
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
        if (!(value instanceof Number)) {
            throw new AssertionError(
                "Plot " + plot.getId()
                    + " is missing numeric property " + key);
        }
        return ((Number) value).intValue();
    }

    private static String stringProperty(
            PlotObject plot, String key) {
        Object value = plot.getProperty(key);
        if (value == null) {
            throw new AssertionError(
                "Plot " + plot.getId()
                    + " is missing property " + key);
        }
        return String.valueOf(value);
    }

    private static int countOccurrences(
            String content, String marker) {
        int count = 0;
        int offset = 0;
        while ((offset = content.indexOf(marker, offset)) >= 0) {
            count++;
            offset += marker.length();
        }
        return count;
    }

    private static double seconds(long nanoseconds) {
        return nanoseconds / 1_000_000_000.0;
    }

    private static void assertNear(
            double expected, double actual, String label) {
        if (Math.abs(expected - actual) > EPSILON) {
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

    private static final class ImportMetrics {
        private final Set<Integer> provinceIds = new HashSet<>();
        private final Set<Integer> sourceRegionIds = new HashSet<>();
        private long pointCount;
        private int landPieces;
        private int seaPieces;
        private int lakePieces;
        private double totalArea;
    }

    private static final class ExportMetrics {
        private final int connectionCount;
        private final long fileCount;
        private final long totalBytes;

        private ExportMetrics(
                int connectionCount,
                long fileCount,
                long totalBytes) {
            this.connectionCount = connectionCount;
            this.fileCount = fileCount;
            this.totalBytes = totalBytes;
        }
    }

    private static final class FileSizeException
            extends RuntimeException {
        private final IOException ioException;

        private FileSizeException(IOException ioException) {
            super(ioException);
            this.ioException = ioException;
        }
    }

    private static final class ProgressLogger
            implements ParadoxMapImporter.ProgressCallback {
        private int lastProgress = -1;

        @Override
        public void onProgress(
                int current, int total, String message) {
            int progress =
                total <= 0 ? current : (int) ((long) current * 100 / total);
            if (progress == lastProgress
                    || (progress != 100 && progress % 5 != 0)) {
                return;
            }
            lastProgress = progress;
            System.out.println(
                "[IMPORT] " + progress + "% " + message);
        }
    }

    private static final class ExportProgressLogger
            implements AoHMapExporter.ProgressCallback {
        @Override
        public void onProgress(
                int current, int total, String stage) {
            System.out.println(
                "[EXPORT] " + current + "/" + total + " " + stage);
        }

        @Override
        public boolean isCancelled() {
            return false;
        }
    }
}
