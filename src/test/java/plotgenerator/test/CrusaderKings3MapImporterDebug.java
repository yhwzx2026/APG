package plotgenerator.test;

import java.awt.geom.Point2D;
import java.awt.image.BufferedImage;
import java.io.File;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;

import javax.imageio.ImageIO;

import org.locationtech.jts.geom.Coordinate;
import org.locationtech.jts.geom.Geometry;
import org.locationtech.jts.geom.GeometryFactory;
import org.locationtech.jts.geom.LinearRing;
import org.locationtech.jts.geom.Polygon;
import org.locationtech.jts.operation.union.UnaryUnionOp;

import plotgenerator.core.PlotManager;
import plotgenerator.core.PlotObject;
import plotgenerator.core.PlotType;
import plotgenerator.importer.CrusaderKings3DefinitionLoader;
import plotgenerator.importer.ParadoxMapImporter;
import plotgenerator.importer.ProvinceDefinition;
import plotgenerator.persistence.AoHMapExporter;

/**
 * Standalone CK3 parser/import/export regression test.
 */
public final class CrusaderKings3MapImporterDebug {

    private static final int LAND_RGB = 0x2A0380;
    private static final int SEA_RGB = 0x540601;
    private static final int LAKE_RGB = 0x7E0981;
    private static final int RIVER_RGB = 0xA80C02;
    private static final int MOUNTAIN_RGB = 0xA9A598;
    private static final int TARGET_RGB = 0x000F82;
    private static final int EXTRA_SEA_RGB = 0x2A1283;
    private static final double EPSILON = 1.0e-7;
    private static final GeometryFactory GEOMETRY_FACTORY =
        new GeometryFactory();

    private CrusaderKings3MapImporterDebug() {
    }

    public static void main(String[] args) throws Exception {
        File tempDir =
            Files.createTempDirectory("plotgenerator-ck3-test-").toFile();
        tempDir.deleteOnExit();

        File definitionFile = writeFile(
            tempDir,
            "definition.csv",
            "\uFEFF# CK3 active definitions\n"
                + "id;r;g;b;name;x\n"
                + "0;0;0;0;x;x;\n"
                + "1;42;3;128;VESTFIRDIR;x;\n"
                + "2;84;6;1;sea_gulf_riga;x;\n"
                + "3;126;9;129;lake_hjalmaren;x;\n"
                + "4;168;12;2;river_thames;x;\n"
                + "5;169;165;152;OGADEN_DESERT;x;\n"
                + "6;0;15;130;REYKJAVIK;x;\n"
                + "7;42;18;131;sea_extra;x;\n"
                + "#999;1;2;3;DISABLED;x;\n");
        File defaultMapFile = writeFile(
            tempDir,
            "default.map",
            "# repeated LIST and RANGE groups\n"
                + "sea_zones = LIST { 2 }\n"
                + "sea_zones = RANGE { 7 7 }\n"
                + "river_provinces = RANGE { 4 4 }\n"
                + "lakes = LIST { 3 }\n"
                + "impassable_mountains = RANGE { 5 5 }\n");
        File localizationDirectory =
            new File(tempDir, "localization");
        assertTrue(localizationDirectory.mkdirs(),
            "cannot create localization directory");
        writeFile(
            localizationDirectory,
            "titles_l_simp_chinese.yml",
            "\uFEFFl_simp_chinese:\n"
                + " vestfirdir: \"直接西峡湾\"\n"
                + " b_vestfirdir: \"男爵领西峡湾\"\n"
                + " b_reykjavik: \"雷克雅未克\"\n"
                + " b_ogaden_desert: \"欧加登荒漠\"\n");
        writeFile(
            localizationDirectory,
            "map_items_l_simp_chinese.yml",
            "l_simp_chinese:\n"
                + " sea_gulf_riga: \"里加湾\"\n"
                + " lake_hjalmaren: \"耶尔马伦湖\"\n"
                + " river_thames: \"泰晤士河\"\n"
                + " sea_extra: \"额外海域\"\n");
        File adjacencyFile = writeFile(
            tempDir,
            "adjacencies.csv",
            "\uFEFFFrom;To;Type;Through;start_x;start_y;"
                + "stop_x;stop_y;Comment\n"
                + "1;6;sea;2;4;4;62;34;strait\n"
                + "1;6;sea;2;4;4;62;34;duplicate\n"
                + "3;6;river_large;4;10;10;62;34;river crossing\n"
                + "4;5;impassable;-1;34;20;52;12;blocked\n"
                + "-1;-1;;-1;-1;-1;-1;-1;terminator\n");

        verifyDefinitionParsing(
            definitionFile, defaultMapFile, localizationDirectory);
        verifyInvalidInputs(tempDir);

        BufferedImage image = createSyntheticProvinceImage();
        File provincesFile = new File(tempDir, "provinces.png");
        provincesFile.deleteOnExit();
        assertTrue(
            ImageIO.write(image, "png", provincesFile),
            "PNG writer is unavailable");

        ParadoxMapImporter importer = new ParadoxMapImporter();
        importer.loadCrusaderKings3Definitions(
            definitionFile, defaultMapFile);
        importer.loadCrusaderKings3ProvinceNamesFromYML(
            localizationDirectory);
        importer.loadCrusaderKings3Adjacencies(adjacencyFile);
        importer.loadProvinceImage(provincesFile);
        importer.setBoundarySmoothness(0.9);
        importer.setMinProvinceSize(1);
        importer.setColorMatchThreshold(0);

        List<PlotObject> plots = importer.extractProvinces();
        assertEquals(7, importer.getColorToProvinceMap().size(),
            "CK3 definition count");
        assertEquals(2, importer.getCrusaderKings3AdjacencyCount(),
            "CK3 special adjacency count");
        assertEquals(1, importer.getCrusaderKings3SeaAdjacencyCount(),
            "CK3 sea adjacency count");
        assertEquals(2, importer.getCrusaderKings3SkippedAdjacencyCount(),
            "CK3 duplicate and blocked adjacency count");

        verifyTopology(plots, image.getWidth(), image.getHeight());
        verifyMetadata(plots);
        verifySpecialAdjacencies(plots);
        verifyAoHExport(plots, image, tempDir);

        System.out.println(
            "[PASS] CK3 parser/import/export: definitions=7, "
                + "source regions=" + sourceRegionCount(plots)
                + ", pieces=" + plots.size()
                + ", special adjacencies="
                + importer.getCrusaderKings3AdjacencyCount()
                + ", temp=" + tempDir.getAbsolutePath());
    }

    private static void verifyDefinitionParsing(
            File definitionFile,
            File defaultMapFile,
            File localizationDirectory) throws Exception {
        Map<Integer, ProvinceDefinition> definitions =
            CrusaderKings3DefinitionLoader.load(
                definitionFile, defaultMapFile);
        assertEquals(7, definitions.size(), "active definition count");
        assertDefinition(
            definitions.get(LAND_RGB),
            1, "VESTFIRDIR", "land", "", "", false);
        assertDefinition(
            definitions.get(SEA_RGB),
            2, "sea_gulf_riga", "sea", "sea", "sea_zones", false);
        assertDefinition(
            definitions.get(LAKE_RGB),
            3, "lake_hjalmaren", "lake", "lake", "lakes", false);
        assertDefinition(
            definitions.get(RIVER_RGB),
            4, "river_thames", "river", "river",
            "river_provinces", false);
        assertDefinition(
            definitions.get(MOUNTAIN_RGB),
            5, "OGADEN_DESERT", "land", "mountains",
            "impassable_mountains", true);

        definitions =
            CrusaderKings3DefinitionLoader.applyLocalizedNames(
                definitions, localizationDirectory);
        assertEquals(
            "直接西峡湾",
            definitions.get(LAND_RGB).getName(),
            "direct localization must beat b_ fallback");
        assertEquals(
            "雷克雅未克",
            definitions.get(TARGET_RGB).getName(),
            "b_ localization fallback");
        assertEquals(
            "泰晤士河",
            definitions.get(RIVER_RGB).getName(),
            "direct river localization");
    }

    private static void verifyInvalidInputs(File tempDir)
            throws Exception {
        File duplicateDefinition = writeFile(
            tempDir,
            "definition-duplicate.csv",
            "0;0;0;0;x;x;\n"
                + "1;1;2;3;ONE;x;\n"
                + "2;1;2;3;TWO;x;\n");
        File simpleDefault = writeFile(
            tempDir,
            "default-simple.map",
            "sea_zones = LIST { 2 }\n");
        assertIOExceptionContains(
            () -> CrusaderKings3DefinitionLoader.load(
                duplicateDefinition, simpleDefault),
            "duplicate RGB",
            "duplicate CK3 RGB");

        File malformedRange = writeFile(
            tempDir,
            "default-malformed.map",
            "sea_zones = RANGE { 1 2 3 }\n");
        File simpleDefinition = writeFile(
            tempDir,
            "definition-simple.csv",
            "0;0;0;0;x;x;\n"
                + "1;1;2;3;ONE;x;\n");
        assertIOExceptionContains(
            () -> CrusaderKings3DefinitionLoader.load(
                simpleDefinition, malformedRange),
            "incomplete RANGE",
            "malformed CK3 RANGE");
    }

    private static BufferedImage createSyntheticProvinceImage() {
        int width = 80;
        int height = 48;
        BufferedImage image =
            new BufferedImage(width, height, BufferedImage.TYPE_INT_RGB);

        for (int y = 0; y < height; y++) {
            int sharedBoundary =
                44 + (int) Math.round(4.0 * Math.sin(y * 0.35));
            for (int x = 0; x < width; x++) {
                image.setRGB(
                    x, y, x < sharedBoundary ? LAND_RGB : SEA_RGB);
            }
        }

        fillRect(image, 8, 8, 29, 36, LAKE_RGB);
        fillRect(image, 13, 14, 21, 23, LAND_RGB);
        fillRect(image, 32, 2, 37, 46, RIVER_RGB);
        fillRect(image, 49, 6, 59, 19, MOUNTAIN_RGB);
        fillRect(image, 55, 27, 74, 43, TARGET_RGB);
        fillRect(image, 70, 2, 78, 11, EXTRA_SEA_RGB);
        return image;
    }

    private static void fillRect(
            BufferedImage image,
            int minX,
            int minY,
            int maxX,
            int maxY,
            int rgb) {
        for (int y = minY; y < maxY; y++) {
            for (int x = minX; x < maxX; x++) {
                image.setRGB(x, y, rgb);
            }
        }
    }

    private static void verifyMetadata(List<PlotObject> plots) {
        Map<Integer, ExpectedMetadata> expected = new HashMap<>();
        expected.put(
            1,
            new ExpectedMetadata(
                "直接西峡湾", "land", "", "", false, PlotType.LAND));
        expected.put(
            2,
            new ExpectedMetadata(
                "里加湾", "sea", "sea", "sea_zones",
                false, PlotType.WATER));
        expected.put(
            3,
            new ExpectedMetadata(
                "耶尔马伦湖", "lake", "lake", "lakes",
                false, PlotType.WATER));
        expected.put(
            4,
            new ExpectedMetadata(
                "泰晤士河", "river", "river", "river_provinces",
                false, PlotType.WATER));
        expected.put(
            5,
            new ExpectedMetadata(
                "欧加登荒漠", "land", "mountains",
                "impassable_mountains", true, PlotType.MOUNTAIN));
        expected.put(
            6,
            new ExpectedMetadata(
                "雷克雅未克", "land", "", "", false, PlotType.LAND));
        expected.put(
            7,
            new ExpectedMetadata(
                "额外海域", "sea", "sea", "sea_zones",
                false, PlotType.WATER));

        Map<Integer, List<PlotObject>> piecesByRegion = new HashMap<>();
        boolean decomposedRegionFound = false;
        for (PlotObject plot : plots) {
            int provinceId =
                integerProperty(plot, "provinceId");
            int sourceRegionId =
                integerProperty(plot, "sourceRegionId");
            ExpectedMetadata metadata = expected.get(provinceId);
            assertTrue(metadata != null,
                "unexpected CK3 province " + provinceId);
            assertEquals(metadata.name, plot.getName(),
                "localized name " + provinceId);
            assertEquals(metadata.provinceType,
                plot.getProperty("provinceType"),
                "provinceType " + provinceId);
            assertEquals(metadata.terrainType,
                plot.getProperty("terrainType"),
                "terrainType " + provinceId);
            assertEquals(metadata.sourceTerrainType,
                plot.getProperty("sourceTerrainType"),
                "sourceTerrainType " + provinceId);
            assertEquals(String.valueOf(provinceId),
                plot.getProperty("definitionKey"),
                "definitionKey " + provinceId);
            assertEquals(metadata.impassable,
                plot.getProperty("impassable"),
                "impassable " + provinceId);
            assertEquals(metadata.plotType, plot.getType(),
                "PlotType " + provinceId);
            assertEquals(0, plot.getHoleCount(),
                "CK3 plot retained a hole");

            piecesByRegion
                .computeIfAbsent(
                    sourceRegionId, ignored -> new ArrayList<>())
                .add(plot);
        }

        for (List<PlotObject> regionPieces : piecesByRegion.values()) {
            if (regionPieces.size() > 1) {
                decomposedRegionFound = true;
            }
            Set<Integer> pieceIndexes = new HashSet<>();
            for (PlotObject plot : regionPieces) {
                assertEquals(
                    regionPieces.size(),
                    plot.getProperty("provincePieceCount"),
                    "provincePieceCount");
                pieceIndexes.add(
                    integerProperty(plot, "provincePieceIndex"));
            }
            assertEquals(
                regionPieces.size(), pieceIndexes.size(),
                "unique piece indexes");
        }
        assertTrue(
            decomposedRegionFound,
            "synthetic CK3 holes were not decomposed");
    }

    private static void verifySpecialAdjacencies(
            List<PlotObject> plots) {
        PlotObject mainland = findPlotAt(plots, 4, 4);
        PlotObject landIsland = findPlotAt(plots, 16, 18);
        PlotObject lake = findPlotAt(plots, 10, 10);
        PlotObject target = findPlotAt(plots, 62, 34);

        assertTrue(mainland != null, "CK3 mainland endpoint");
        assertTrue(landIsland != null, "CK3 land island endpoint");
        assertTrue(lake != null, "CK3 lake endpoint");
        assertTrue(target != null, "CK3 target endpoint");
        assertTrue(
            mainland.getNeighbors().contains(target.getId()),
            "CK3 sea adjacency was not applied");
        assertTrue(
            !landIsland.getNeighbors().contains(target.getId()),
            "CK3 adjacency selected the wrong disconnected component");
        assertTrue(
            lake.getNeighbors().contains(target.getId()),
            "CK3 river_large adjacency was incorrectly blocked");
        assertEquals(
            1,
            mainland.getProperty("ck3SpecialAdjacencyCount"),
            "CK3 adjacency metadata on mainland");
        assertEquals(
            2,
            target.getProperty("ck3SpecialAdjacencyCount"),
            "CK3 adjacency metadata on target");
        assertEquals(
            1,
            mainland.getProperty("ck3SeaAdjacencyCount"),
            "CK3 sea adjacency metadata");
    }

    private static void verifyTopology(
            List<PlotObject> plots,
            int width,
            int height) {
        List<Polygon> polygons = new ArrayList<>();
        double summedArea = 0.0;
        for (PlotObject plot : plots) {
            Polygon polygon = toPolygon(plot);
            assertTrue(
                polygon.isValid(),
                "CK3 contains invalid polygon " + plot.getId());
            polygons.add(polygon);
            summedArea += polygon.getArea();
        }

        for (int first = 0; first < polygons.size(); first++) {
            for (int second = first + 1;
                    second < polygons.size();
                    second++) {
                assertNear(
                    0.0,
                    polygons.get(first)
                        .intersection(polygons.get(second))
                        .getArea(),
                    "CK3 overlap " + first + "/" + second);
            }
        }

        double expectedArea = (double) width * height;
        Geometry union = UnaryUnionOp.union(polygons);
        assertNear(expectedArea, summedArea, "CK3 summed area");
        assertNear(expectedArea, union.getArea(), "CK3 union area");
    }

    private static void verifyAoHExport(
            List<PlotObject> plots,
            BufferedImage image,
            File tempDir) throws Exception {
        PlotObject sea = findPlotAt(plots, 45, 1);
        PlotObject lake = findPlotAt(plots, 10, 10);
        PlotObject river = findPlotAt(plots, 34, 30);
        assertTrue(sea != null, "AoH CK3 sea");
        assertTrue(lake != null, "AoH CK3 lake");
        assertTrue(river != null, "AoH CK3 river");

        PlotManager manager = new PlotManager();
        for (PlotObject plot : plots) {
            manager.addPlot(plot);
        }

        Path output = new File(tempDir, "aoh-ck3").toPath();
        AoHMapExporter exporter = new AoHMapExporter();
        exporter.setExportScaleFiles(false);
        exporter.exportToAoHFormat(
            manager,
            output.toFile(),
            "CK3Debug",
            AoHMapExporter.ExportSettings.white(
                image.getWidth(), image.getHeight(), 1, 1));

        String details = Files.readString(
            output.resolve("data/ProvinceDetails.json"),
            StandardCharsets.UTF_8);
        assertProvinceLp(
            details, exportedId(plots, sea), -2, "CK3 sea lp");
        assertProvinceLp(
            details, exportedId(plots, lake), -3, "CK3 lake lp");
        assertProvinceLp(
            details, exportedId(plots, river), -2, "CK3 river lp");
    }

    private static PlotObject findPlotAt(
            List<PlotObject> plots, double x, double y) {
        Point2D.Double point = new Point2D.Double(x, y);
        for (PlotObject plot : plots) {
            if (plot.contains(point)) return plot;
        }
        return null;
    }

    private static int exportedId(
            List<PlotObject> plots,
            PlotObject target) {
        List<PlotObject> exportOrder = new ArrayList<>(plots);
        exportOrder.sort(
            Comparator.comparingDouble(
                    (PlotObject plot) -> toPolygon(plot).getArea())
                .reversed()
                .thenComparingInt(PlotObject::getId));
        int index = exportOrder.indexOf(target);
        assertTrue(index >= 0, "plot is missing from export order");
        return index;
    }

    private static void assertProvinceLp(
            String details,
            int provinceId,
            int expectedLp,
            String label) {
        String marker = "{pid:" + provinceId + ",co:0,re:0,tr:0,lp:"
            + expectedLp + ",";
        assertTrue(details.contains(marker), label + " is incorrect");
    }

    private static int sourceRegionCount(List<PlotObject> plots) {
        Set<Integer> sourceRegions = new HashSet<>();
        for (PlotObject plot : plots) {
            sourceRegions.add(
                integerProperty(plot, "sourceRegionId"));
        }
        return sourceRegions.size();
    }

    private static int integerProperty(
            PlotObject plot, String key) {
        Object value = plot.getProperty(key);
        assertTrue(
            value instanceof Integer,
            "missing integer property " + key);
        return (Integer) value;
    }

    private static Polygon toPolygon(PlotObject plot) {
        LinearRing shell = toLinearRing(plot.getBoundaryPoints());
        List<List<Point2D.Double>> holePoints =
            plot.getHoleBoundaryPoints();
        LinearRing[] holes = new LinearRing[holePoints.size()];
        for (int index = 0; index < holes.length; index++) {
            holes[index] = toLinearRing(holePoints.get(index));
        }
        return GEOMETRY_FACTORY.createPolygon(shell, holes);
    }

    private static LinearRing toLinearRing(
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
        return GEOMETRY_FACTORY.createLinearRing(coordinates);
    }

    private static void assertDefinition(
            ProvinceDefinition definition,
            int expectedId,
            String expectedName,
            String expectedProvinceType,
            String expectedTerrainType,
            String expectedSourceTerrainType,
            boolean expectedImpassable) {
        assertTrue(
            definition != null,
            "missing definition " + expectedId);
        assertEquals(
            expectedId, definition.getProvinceId(), "definition id");
        assertEquals(
            expectedName, definition.getName(), "definition name");
        assertEquals(
            expectedProvinceType,
            definition.getProvinceType(),
            "definition provinceType");
        assertEquals(
            expectedTerrainType,
            definition.getTerrainType(),
            "definition terrainType");
        assertEquals(
            expectedSourceTerrainType,
            definition.getSourceTerrainType(),
            "definition sourceTerrainType");
        assertEquals(
            String.valueOf(expectedId),
            definition.getDefinitionKey(),
            "definition key");
        assertEquals(
            expectedImpassable,
            definition.isImpassable(),
            "definition impassable");
    }

    private static File writeFile(
            File directory,
            String name,
            String content) throws IOException {
        File file = new File(directory, name);
        Files.writeString(
            file.toPath(), content, StandardCharsets.UTF_8);
        file.deleteOnExit();
        return file;
    }

    private static void assertIOExceptionContains(
            ThrowingRunnable runnable,
            String expected,
            String label) throws Exception {
        boolean rejected = false;
        try {
            runnable.run();
        } catch (IOException exception) {
            rejected = exception.getMessage() != null
                && exception.getMessage().contains(expected);
        }
        assertTrue(rejected, label + " was not rejected");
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

    @FunctionalInterface
    private interface ThrowingRunnable {
        void run() throws Exception;
    }

    private static final class ExpectedMetadata {
        private final String name;
        private final String provinceType;
        private final String terrainType;
        private final String sourceTerrainType;
        private final boolean impassable;
        private final PlotType plotType;

        private ExpectedMetadata(
                String name,
                String provinceType,
                String terrainType,
                String sourceTerrainType,
                boolean impassable,
                PlotType plotType) {
            this.name = name;
            this.provinceType = provinceType;
            this.terrainType = terrainType;
            this.sourceTerrainType = sourceTerrainType;
            this.impassable = impassable;
            this.plotType = plotType;
        }
    }
}
