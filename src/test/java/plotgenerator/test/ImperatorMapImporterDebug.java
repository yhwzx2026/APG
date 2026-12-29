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
import plotgenerator.importer.ImperatorDefinitionLoader;
import plotgenerator.importer.ParadoxMapImporter;
import plotgenerator.importer.ProvinceDefinition;
import plotgenerator.persistence.AoHMapExporter;

/**
 * Standalone Imperator parser/import/export regression test.
 */
public final class ImperatorMapImporterDebug {

    private static final int LAND_RGB = 0x3264FA;
    private static final int SEA_RGB = 0x0A5AB4;
    private static final int LAKE_RGB = 0x1478C8;
    private static final int TARGET_RGB = 0x8C501E;
    private static final int UPPER_LAKE_RGB = 0x4696D2;
    private static final double EPSILON = 1.0e-7;
    private static final GeometryFactory GEOMETRY_FACTORY =
        new GeometryFactory();

    private ImperatorMapImporterDebug() {
    }

    public static void main(String[] args) throws Exception {
        File tempDir =
            Files.createTempDirectory("plotgenerator-imperator-test-").toFile();
        tempDir.deleteOnExit();

        File definitionFile = writeFile(
            tempDir,
            "definition.csv",
            "\uFEFF# active Imperator definitions\n"
                + "id;r;g;b;name;x\n"
                + "0;0;0;0;;x\n"
                + "1;50;100;250;Latin Land;x\n"
                + "2;10;90;180;Mare Nostrum;x\n"
                + "3;20;120;200;Lacus Interior;x\n"
                + "4;140;80;30;Remote Target;x\n"
                + "5;70;150;210;Upper Lake;x\n"
                + "#999;1;2;3;Disabled Province;x\n");
        File defaultMapFile = writeFile(
            tempDir,
            "default.map",
            "# classification test\n"
                + "sea_zones = LIST { 2 }\n"
                + "lakes = RANGE { 3 3 }\n"
                + "LAKES = LIST { 5 }\n");
        File ymlFile = writeFile(
            tempDir,
            "provincenames_l_simp_chinese.yml",
            "\uFEFFl_simp_chinese:\n"
                + " PROV1_test_group:0 \"变体陆地\"\n"
                + " PROV1:0 \"本地化陆地\" # base key wins\n"
                + " PROV2:0 \"本地化海洋\"\n"
                + " PROV3:1 \"本地化湖泊\"\n"
                + " PROV4_roman:3 \"本地化目标\" # variant fallback\n"
                + " PROV5:0 \"大写湖泊\"\n");
        File adjacencyFile = writeFile(
            tempDir,
            "adjacencies.csv",
            "\uFEFFFrom;To;Type;Through;x;y;x;y;Comment\n"
                + "1;4;sea;2;5;5;50;15;mainland strait\n"
                + "1;4;sea;2;5;5;50;15;duplicate\n"
                + "3;4;river_large;-1;8;10;50;15;large river\n"
                + "3;4;impassable;-1;8;10;50;15;blocked\n"
                + "-1;-1;;-1;-1;-1;-1;-1;terminator\n");

        verifyDefinitionParsing(definitionFile, defaultMapFile);

        BufferedImage image = createSyntheticProvinceImage();
        File provincesFile = new File(tempDir, "provinces.png");
        provincesFile.deleteOnExit();
        assertTrue(
            ImageIO.write(image, "png", provincesFile),
            "PNG writer is unavailable");

        verifyTranslationIsOptional(
            definitionFile, defaultMapFile, provincesFile);

        ParadoxMapImporter importer = new ParadoxMapImporter();
        importer.loadImperatorDefinitions(definitionFile, defaultMapFile);
        importer.loadImperatorProvinceNamesFromYML(tempDir);
        importer.loadImperatorAdjacencies(adjacencyFile);
        importer.loadProvinceImage(provincesFile);
        importer.setBoundarySmoothness(0.9);
        importer.setMinProvinceSize(1);
        importer.setColorMatchThreshold(0);

        List<PlotObject> plots = importer.extractProvinces();
        assertEquals(5, importer.getColorToProvinceMap().size(),
            "Imperator definition count");
        assertEquals(2, importer.getImperatorAdjacencyCount(),
            "special adjacency count");
        assertEquals(1, importer.getImperatorSeaAdjacencyCount(),
            "sea adjacency count");
        assertEquals(2, importer.getImperatorSkippedAdjacencyCount(),
            "duplicate and blocked adjacency count");

        verifyTopology(
            plots, image.getWidth(), image.getHeight(), "Imperator");
        verifyMetadata(plots);
        verifySpecialAdjacencies(plots);
        verifyAoHExport(plots, image, tempDir);
        verifyStrictUnknownColor(
            definitionFile, defaultMapFile, image, tempDir);

        System.out.println(
            "[PASS] Imperator parser/import/export: definitions=5, "
                + "source regions=" + sourceRegionCount(plots)
                + ", pieces=" + plots.size()
                + ", special adjacencies="
                + importer.getImperatorAdjacencyCount()
                + ", temp=" + tempDir.getAbsolutePath());
    }

    private static void verifyDefinitionParsing(
            File definitionFile,
            File defaultMapFile) throws Exception {
        Map<Integer, ProvinceDefinition> definitions =
            ImperatorDefinitionLoader.load(definitionFile, defaultMapFile);

        assertEquals(5, definitions.size(), "active definition count");
        assertDefinition(
            definitions.get(LAND_RGB),
            1, "Latin Land", "land", "", "1");
        assertDefinition(
            definitions.get(SEA_RGB),
            2, "Mare Nostrum", "sea", "", "2");
        assertDefinition(
            definitions.get(LAKE_RGB),
            3, "Lacus Interior", "lake", "", "3");
        assertDefinition(
            definitions.get(TARGET_RGB),
            4, "Remote Target", "land", "", "4");
        assertDefinition(
            definitions.get(UPPER_LAKE_RGB),
            5, "Upper Lake", "lake", "", "5");
    }

    private static void verifyTranslationIsOptional(
            File definitionFile,
            File defaultMapFile,
            File provincesFile) throws Exception {
        ParadoxMapImporter importer = new ParadoxMapImporter();
        importer.loadImperatorDefinitions(definitionFile, defaultMapFile);
        importer.loadProvinceImage(provincesFile);
        importer.setBoundarySmoothness(0.9);
        importer.setMinProvinceSize(1);
        importer.setColorMatchThreshold(0);

        List<PlotObject> plots = importer.extractProvinces();
        PlotObject land = findPlotAt(plots, 5, 5);
        PlotObject target = findPlotAt(plots, 50, 15);
        assertTrue(land != null, "untranslated land plot");
        assertTrue(target != null, "untranslated target plot");
        assertEquals("Latin Land", land.getName(),
            "name when YML translation is disabled");
        assertEquals("Remote Target", target.getName(),
            "variant name when YML translation is disabled");
    }

    private static void verifyMetadata(List<PlotObject> plots) {
        Map<Integer, ExpectedMetadata> expected = new HashMap<>();
        expected.put(
            1,
            new ExpectedMetadata(
                "本地化陆地", "land", "", "1", PlotType.LAND));
        expected.put(
            2,
            new ExpectedMetadata(
                "本地化海洋", "sea", "", "2", PlotType.WATER));
        expected.put(
            3,
            new ExpectedMetadata(
                "本地化湖泊", "lake", "", "3", PlotType.WATER));
        expected.put(
            4,
            new ExpectedMetadata(
                "本地化目标", "land", "", "4", PlotType.LAND));

        Map<Integer, List<PlotObject>> piecesByRegion = new HashMap<>();
        Map<Integer, Set<Integer>> regionsByProvince = new HashMap<>();
        boolean decomposedRegionFound = false;

        for (PlotObject plot : plots) {
            Object provinceValue = plot.getProperty("provinceId");
            Object regionValue = plot.getProperty("sourceRegionId");
            assertTrue(
                provinceValue instanceof Integer,
                "plot is missing provinceId");
            assertTrue(
                regionValue instanceof Integer,
                "plot is missing sourceRegionId");

            int provinceId = (Integer) provinceValue;
            int sourceRegionId = (Integer) regionValue;
            ExpectedMetadata metadata = expected.get(provinceId);
            assertTrue(
                metadata != null,
                "unexpected rendered province " + provinceId);
            assertEquals(metadata.name, plot.getName(),
                "localized name for province " + provinceId);
            assertEquals(metadata.provinceType,
                plot.getProperty("provinceType"),
                "provinceType for province " + provinceId);
            assertEquals(metadata.terrainType,
                plot.getProperty("terrainType"),
                "terrainType for province " + provinceId);
            assertEquals(metadata.definitionKey,
                plot.getProperty("definitionKey"),
                "definitionKey for province " + provinceId);
            assertEquals(metadata.plotType, plot.getType(),
                "PlotType for province " + provinceId);
            assertEquals(0, plot.getHoleCount(),
                "decomposed plot retained a hole");

            piecesByRegion
                .computeIfAbsent(sourceRegionId, ignored -> new ArrayList<>())
                .add(plot);
            regionsByProvince
                .computeIfAbsent(provinceId, ignored -> new HashSet<>())
                .add(sourceRegionId);
        }

        assertEquals(2, regionsByProvince.get(1).size(),
            "same-color disconnected land components");

        for (List<PlotObject> regionPieces : piecesByRegion.values()) {
            Set<Integer> pieceIndexes = new HashSet<>();
            if (regionPieces.size() > 1) {
                decomposedRegionFound = true;
            }
            for (PlotObject plot : regionPieces) {
                int provinceId =
                    (Integer) plot.getProperty("provinceId");
                assertEquals(
                    regionPieces.size(),
                    plot.getProperty("provincePieceCount"),
                    "provincePieceCount");
                assertEquals(
                    regionsByProvince.get(provinceId).size(),
                    plot.getProperty("provinceComponentCount"),
                    "provinceComponentCount");
                Object pieceIndex =
                    plot.getProperty("provincePieceIndex");
                assertTrue(
                    pieceIndex instanceof Integer,
                    "plot is missing provincePieceIndex");
                pieceIndexes.add((Integer) pieceIndex);
            }
            assertEquals(regionPieces.size(), pieceIndexes.size(),
                "unique piece indexes");
        }
        assertTrue(
            decomposedRegionFound,
            "synthetic Imperator holes were not decomposed into pieces");
    }

    private static void verifySpecialAdjacencies(List<PlotObject> plots) {
        PlotObject mainland = findPlotAt(plots, 5, 5);
        PlotObject landIsland = findPlotAt(plots, 14, 18);
        PlotObject lake = findPlotAt(plots, 8, 10);
        PlotObject target = findPlotAt(plots, 50, 15);

        assertTrue(mainland != null, "mainland adjacency endpoint");
        assertTrue(landIsland != null, "land island endpoint");
        assertTrue(lake != null, "lake adjacency endpoint");
        assertTrue(target != null, "target adjacency endpoint");

        assertTrue(
            mainland.getNeighbors().contains(target.getId()),
            "sea adjacency was not added to the selected land component");
        assertTrue(
            target.getNeighbors().contains(mainland.getId()),
            "sea adjacency was not added symmetrically");
        assertTrue(
            !landIsland.getNeighbors().contains(target.getId()),
            "CSV coordinates selected the wrong disconnected land component");
        assertTrue(
            lake.getNeighbors().contains(target.getId()),
            "river_large adjacency was incorrectly blocked");
        assertEquals(
            1,
            mainland.getProperty("imperatorSpecialAdjacencyCount"),
            "mainland Imperator adjacency metadata");
        assertEquals(
            2,
            target.getProperty("imperatorSpecialAdjacencyCount"),
            "target Imperator adjacency metadata");
    }

    private static void verifyAoHExport(
            List<PlotObject> plots,
            BufferedImage image,
            File tempDir) throws Exception {
        PlotObject mainland = findPlotAt(plots, 5, 5);
        PlotObject lake = findPlotAt(plots, 8, 10);
        PlotObject sea = findPlotAt(plots, 60, 5);
        PlotObject target = findPlotAt(plots, 50, 15);
        assertTrue(mainland != null, "AoH mainland");
        assertTrue(lake != null, "AoH lake");
        assertTrue(sea != null, "AoH sea");
        assertTrue(target != null, "AoH target");

        PlotManager manager = new PlotManager();
        for (PlotObject plot : plots) {
            manager.addPlot(plot);
        }

        Path output = new File(tempDir, "aoh-imperator").toPath();
        AoHMapExporter exporter = new AoHMapExporter();
        exporter.setExportScaleFiles(false);
        exporter.exportToAoHFormat(
            manager,
            output.toFile(),
            "ImperatorDebug",
            AoHMapExporter.ExportSettings.white(
                image.getWidth(), image.getHeight(), 1, 1));

        String details = Files.readString(
            output.resolve("data/ProvinceDetails.json"),
            StandardCharsets.UTF_8);
        assertProvinceLp(
            details, exportedId(plots, mainland), -1, "land lp");
        assertProvinceLp(
            details, exportedId(plots, sea), -2, "sea lp");
        assertProvinceLp(
            details, exportedId(plots, lake), -3, "lake lp");

        String neighbors = Files.readString(
            output.resolve(
                "data/ProvinceNeighboringProvinces/"
                    + "ProvinceNeighboringProvinces.json"),
            StandardCharsets.UTF_8);
        PlotObject[] sharedPair = findSharedBorderPair(
            findPlotsByProvinceId(plots, 1),
            findPlotsByProvinceId(plots, 2));
        assertTrue(
            sharedPair != null,
            "normal shared land/sea boundary pair");
        assertConnectionEntry(
            neighbors,
            exportedId(plots, sharedPair[0]),
            exportedId(plots, sharedPair[1]),
            "real shared-boundary connection");
        assertNoConnectionEntry(
            neighbors,
            exportedId(plots, mainland),
            exportedId(plots, target),
            "special sea adjacency");
        assertNoConnectionEntry(
            neighbors,
            exportedId(plots, lake),
            exportedId(plots, target),
            "special river adjacency");
    }

    private static void verifyStrictUnknownColor(
            File definitionFile,
            File defaultMapFile,
            BufferedImage source,
            File tempDir) throws Exception {
        BufferedImage unknown = new BufferedImage(
            source.getWidth(),
            source.getHeight(),
            BufferedImage.TYPE_INT_RGB);
        unknown.getGraphics().drawImage(source, 0, 0, null);
        unknown.setRGB(0, 0, 0x010203);

        File unknownFile = new File(tempDir, "provinces-unknown.png");
        unknownFile.deleteOnExit();
        ImageIO.write(unknown, "png", unknownFile);

        ParadoxMapImporter importer = new ParadoxMapImporter();
        importer.loadImperatorDefinitions(definitionFile, defaultMapFile);
        importer.loadProvinceImage(unknownFile);

        boolean rejected = false;
        try {
            importer.extractProvinces();
        } catch (IllegalStateException exception) {
            rejected = exception.getMessage() != null
                && exception.getMessage().contains("#010203");
        }
        assertTrue(
            rejected,
            "strict Imperator import must report unknown colors");
    }

    private static BufferedImage createSyntheticProvinceImage() {
        int width = 64;
        int height = 36;
        BufferedImage image =
            new BufferedImage(width, height, BufferedImage.TYPE_INT_RGB);

        for (int y = 0; y < height; y++) {
            int sharedBoundary =
                33 + (int) Math.round(5.0 * Math.sin(y * 0.45));
            for (int x = 0; x < width; x++) {
                image.setRGB(
                    x, y, x < sharedBoundary ? LAND_RGB : SEA_RGB);
            }
        }

        fillRect(image, 7, 8, 24, 28, LAKE_RGB);
        fillRect(image, 12, 14, 18, 22, LAND_RGB);
        fillRect(image, 45, 11, 55, 24, TARGET_RGB);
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

    private static void verifyTopology(
            List<PlotObject> plots,
            int width,
            int height,
            String label) {
        List<Polygon> polygons = new ArrayList<>();
        double summedArea = 0.0;
        for (PlotObject plot : plots) {
            Polygon polygon = toPolygon(plot);
            assertTrue(
                polygon.isValid(),
                label + " contains an invalid polygon " + plot.getId());
            polygons.add(polygon);
            summedArea += polygon.getArea();
        }

        for (int first = 0; first < polygons.size(); first++) {
            for (int second = first + 1;
                    second < polygons.size();
                    second++) {
                double overlap = polygons.get(first)
                    .intersection(polygons.get(second))
                    .getArea();
                assertNear(
                    0.0,
                    overlap,
                    label + " overlap " + first + "/" + second);
            }
        }

        Geometry union = UnaryUnionOp.union(polygons);
        double expectedArea = (double) width * height;
        assertNear(expectedArea, summedArea, label + " summed area");
        assertNear(expectedArea, union.getArea(), label + " union area");
    }

    private static PlotObject findPlotAt(
            List<PlotObject> plots, double x, double y) {
        Point2D.Double point = new Point2D.Double(x, y);
        for (PlotObject plot : plots) {
            if (plot.contains(point)) {
                return plot;
            }
        }
        return null;
    }

    private static List<PlotObject> findPlotsByProvinceId(
            List<PlotObject> plots, int provinceId) {
        List<PlotObject> result = new ArrayList<>();
        for (PlotObject plot : plots) {
            if (Integer.valueOf(provinceId).equals(
                    plot.getProperty("provinceId"))) {
                result.add(plot);
            }
        }
        return result;
    }

    private static PlotObject[] findSharedBorderPair(
            List<PlotObject> firstGroup,
            List<PlotObject> secondGroup) {
        for (PlotObject first : firstGroup) {
            Geometry firstBoundary = toPolygon(first).getBoundary();
            for (PlotObject second : secondGroup) {
                if (!first.getNeighbors().contains(second.getId())) {
                    continue;
                }
                Geometry shared = firstBoundary.intersection(
                    toPolygon(second).getBoundary());
                if (shared.getLength() > EPSILON) {
                    return new PlotObject[]{first, second};
                }
            }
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
        assertTrue(index >= 0, "plot is missing from AoH export order");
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

    private static void assertConnectionEntry(
            String content,
            int firstId,
            int secondId,
            String label) {
        int provinceId = Math.min(firstId, secondId);
        int withProvinceId = Math.max(firstId, secondId);
        String marker =
            "{pid:" + provinceId + ",wp:" + withProvinceId + ",px:[";
        int start = content.indexOf(marker);
        assertTrue(start >= 0, label + " is missing");
        int pyStart = content.indexOf("],py:[", start);
        int end = content.indexOf("]}", pyStart);
        assertTrue(
            pyStart > start && end > pyStart,
            label + " is malformed");
    }

    private static void assertNoConnectionEntry(
            String content,
            int firstId,
            int secondId,
            String label) {
        int provinceId = Math.min(firstId, secondId);
        int withProvinceId = Math.max(firstId, secondId);
        String marker =
            "{pid:" + provinceId + ",wp:" + withProvinceId + ",px:[";
        assertTrue(
            !content.contains(marker),
            label + " was exported as a fabricated line");
    }

    private static int sourceRegionCount(List<PlotObject> plots) {
        Set<Integer> sourceRegions = new HashSet<>();
        for (PlotObject plot : plots) {
            Object value = plot.getProperty("sourceRegionId");
            assertTrue(
                value instanceof Integer,
                "plot is missing sourceRegionId");
            sourceRegions.add((Integer) value);
        }
        return sourceRegions.size();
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
            String expectedDefinitionKey) {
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
            expectedDefinitionKey,
            definition.getDefinitionKey(),
            "definition key");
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

    private static final class ExpectedMetadata {
        private final String name;
        private final String provinceType;
        private final String terrainType;
        private final String definitionKey;
        private final PlotType plotType;

        private ExpectedMetadata(
                String name,
                String provinceType,
                String terrainType,
                String definitionKey,
                PlotType plotType) {
            this.name = name;
            this.provinceType = provinceType;
            this.terrainType = terrainType;
            this.definitionKey = definitionKey;
            this.plotType = plotType;
        }
    }
}
