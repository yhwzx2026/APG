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
import java.util.List;
import java.util.Map;
import java.util.stream.Stream;

import javax.imageio.ImageIO;

import plotgenerator.core.PlotManager;
import plotgenerator.core.PlotObject;
import plotgenerator.core.PlotType;
import plotgenerator.importer.ParadoxMapImporter;
import plotgenerator.importer.ProvinceDefinition;
import plotgenerator.persistence.AoHMapExporter;

public final class ParadoxHoi4MetadataDebug {

    private static final int LAND_RGB = 0x507830;
    private static final int SEA_RGB = 0x2050A0;
    private static final int LAKE_RGB = 0x4090C0;

    private ParadoxHoi4MetadataDebug() {
    }

    public static void main(String[] args) throws Exception {
        Path temporaryDirectory =
            Files.createTempDirectory("plotgenerator-hoi4-metadata-debug-");
        try {
            Path definition = createDefinition(temporaryDirectory);
            Path localization = createLocalizationTree(temporaryDirectory);
            testYmlAndProvinceTypes(
                temporaryDirectory, definition, localization);
            testSplitProvinceMetadata(
                temporaryDirectory, definition, localization);
            testAoHConnectionsAndSwitches(temporaryDirectory);
            System.out.println(
                "[PASS] HOI4 YML names, province metadata inheritance, "
                    + "AoH3 sea conversion and shared-border connections");
        } finally {
            deleteRecursively(temporaryDirectory);
        }
    }

    private static Path createDefinition(Path directory)
            throws IOException {
        Path definition = directory.resolve("definition.csv");
        String csv =
            hoi4DefinitionLine(10, LAND_RGB, "land", "forest")
                + hoi4DefinitionLine(20, SEA_RGB, "sea", "ocean")
                + hoi4DefinitionLine(30, LAKE_RGB, "lake", "lakes");
        Files.writeString(definition, csv, StandardCharsets.UTF_8);
        return definition;
    }

    private static Path createLocalizationTree(Path directory)
            throws IOException {
        Path localization = directory.resolve("localization");
        Path nested = localization.resolve("nested");
        Files.createDirectories(nested);

        Files.writeString(
            localization.resolve("a-variants.yml"),
            "l_english:\n"
                + " VICTORY_POINTS_10_GERMAN: \"Variant Name\"\n"
                + " VICTORY_POINTS_30_ALT:0 \"Lake Variant\"\n",
            StandardCharsets.UTF_8);
        Files.writeString(
            nested.resolve("z-base.yml"),
            "\uFEFF VICTORY_POINTS_10:0 "
                + "\"Base \\\"Quoted\\\" \\\\ Path\"\n"
                + "  VICTORY_POINTS_20: \"Open Sea\"\n",
            StandardCharsets.UTF_8);
        return localization;
    }

    private static void testYmlAndProvinceTypes(
            Path temporaryDirectory,
            Path definition,
            Path localization) throws Exception {
        ParadoxMapImporter importer = new ParadoxMapImporter();
        importer.loadHOI4Definition(definition.toFile());
        importer.loadVictoryPointsFromYML(localization.toFile());

        Map<Integer, ProvinceDefinition> definitions =
            importer.getColorToProvinceMap();
        ProvinceDefinition land = definitions.get(LAND_RGB);
        ProvinceDefinition sea = definitions.get(SEA_RGB);
        ProvinceDefinition lake = definitions.get(LAKE_RGB);
        assertTrue(land != null && sea != null && lake != null,
            "HOI4 definition colors were not loaded");
        assertEquals(
            "Base \"Quoted\" \\ Path", land.getName(),
            "base VICTORY_POINTS key did not override its suffix variant");
        assertEquals("Open Sea", sea.getName(),
            "recursive YML directory name was not loaded");
        assertEquals("Lake Variant", lake.getName(),
            "suffix name was not used as a fallback");
        assertEquals("land", land.getProvinceType(),
            "land province type was lost");
        assertEquals("forest", land.getTerrainType(),
            "land terrain was not stored separately");
        assertEquals("sea", sea.getProvinceType(),
            "sea province type was lost");
        assertEquals("ocean", sea.getTerrainType(),
            "sea terrain source field was not preserved");
        assertTrue(sea.isSea() && !sea.isLake(),
            "sea province classification is incorrect");
        assertTrue(lake.isSea() && lake.isLake(),
            "lake province classification is incorrect");

        Path singleYml = temporaryDirectory.resolve("single.yml");
        Files.writeString(
            singleYml,
            "l_english:\n VICTORY_POINTS_30:0 \"Single File Lake\"\n",
            StandardCharsets.UTF_8);
        ParadoxMapImporter singleFileImporter = new ParadoxMapImporter();
        singleFileImporter.loadHOI4Definition(definition.toFile());
        singleFileImporter.loadVictoryPointsFromYML(singleYml.toFile());
        assertEquals(
            "Single File Lake",
            singleFileImporter.getColorToProvinceMap()
                .get(LAKE_RGB).getName(),
            "direct single-YML selection was not parsed");
    }

    private static void testSplitProvinceMetadata(
            Path directory,
            Path definition,
            Path localization) throws Exception {
        BufferedImage image =
            new BufferedImage(24, 16, BufferedImage.TYPE_INT_RGB);
        fillRectangle(image, 0, 0, 24, 16, SEA_RGB);
        fillRectangle(image, 7, 5, 17, 12, LAND_RGB);
        Path bitmap = directory.resolve("split-provinces.bmp");
        assertTrue(ImageIO.write(image, "bmp", bitmap.toFile()),
            "BMP writer is unavailable");

        ParadoxMapImporter importer = new ParadoxMapImporter();
        importer.loadHOI4Definition(definition.toFile());
        importer.loadVictoryPointsFromYML(localization.toFile());
        importer.loadProvinceImage(bitmap.toFile());
        importer.setBoundarySmoothness(0.45);
        importer.setMinProvinceSize(1);
        importer.setColorMatchThreshold(0);
        List<PlotObject> plots = importer.extractProvinces();

        List<PlotObject> seaPieces = plotsByProvinceId(plots, 20);
        assertTrue(seaPieces.size() > 1,
            "province surrounding an enclave was not split");
        for (PlotObject piece : seaPieces) {
            assertEquals("Open Sea", piece.getName(),
                "split piece did not inherit the YML name");
            assertTrue(piece.getType() == PlotType.WATER,
                "split sea piece did not inherit water classification");
            assertEquals("sea", piece.getProperty("provinceType"),
                "split piece did not inherit provinceType");
            assertEquals("ocean", piece.getProperty("terrainType"),
                "split piece did not inherit terrainType");
            assertEquals(Integer.valueOf(20), piece.getProperty("provinceId"),
                "split piece did not inherit provinceId");
            assertEquals(
                "Province_20", piece.getProperty("definitionKey"),
                "split piece did not inherit definitionKey");
            assertEquals(
                Integer.valueOf(seaPieces.size()),
                piece.getProperty("provincePieceCount"),
                "split piece count metadata is incorrect");
        }

        List<PlotObject> landPieces = plotsByProvinceId(plots, 10);
        assertTrue(landPieces.size() == 1,
            "enclosed land province should remain a single piece");
        assertTrue(landPieces.get(0).getType() == PlotType.FOREST,
            "land terrain was not mapped independently of province type");
    }

    private static void testAoHConnectionsAndSwitches(
            Path directory) throws Exception {
        PlotManager manager = createThreeProvinceCoverage();

        Path automatic = directory.resolve("aoh-automatic");
        export(
            manager, automatic,
            AoHMapExporter.ExportSettings.white(
                30, 10, 1, 1, true, true));
        assertLandProvinceValues(automatic, -1, -2, -3);
        assertSharedConnections(automatic);

        Path connectionsOff = directory.resolve("aoh-connections-off");
        Path staleDirectory = connectionsOff.resolve(
            "data/ProvinceNeighboringProvinces");
        Files.createDirectories(staleDirectory);
        Files.writeString(
            staleDirectory.resolve(
                "ProvinceNeighboringProvinces_7.json"),
            "[stale]", StandardCharsets.UTF_8);
        export(
            manager, connectionsOff,
            AoHMapExporter.ExportSettings.white(
                30, 10, 1, 1, false, true));
        assertEquals(
            "[]",
            Files.readString(
                neighborFile(connectionsOff), StandardCharsets.UTF_8),
            "disabled connection generation did not write an empty array");
        assertTrue(
            !Files.exists(staleDirectory.resolve(
                "ProvinceNeighboringProvinces_7.json")),
            "disabled connection generation did not remove stale chunks");
        assertLandProvinceValues(connectionsOff, -1, -2, -3);

        Path seaOff = directory.resolve("aoh-sea-off");
        export(
            manager, seaOff,
            AoHMapExporter.ExportSettings.white(
                30, 10, 1, 1, true, false));
        assertLandProvinceValues(seaOff, -1, -1, -1);
        assertSharedConnections(seaOff);
    }

    private static PlotManager createThreeProvinceCoverage() {
        PlotManager manager = new PlotManager();
        PlotObject land = createPlot(
            10, "Land", PlotType.FOREST, "land",
            rectangle(0, 0, 10, 10));
        PlotObject sea = createPlot(
            20, "Sea", PlotType.WATER, "sea",
            rectangle(10, 0, 20, 10));
        PlotObject lake = createPlot(
            30, "Lake", PlotType.WATER, "lake",
            rectangle(20, 0, 30, 10));

        land.addNeighbor(20);
        sea.addNeighbor(10);
        sea.addNeighbor(30);
        lake.addNeighbor(20);
        manager.addPlot(land);
        manager.addPlot(sea);
        manager.addPlot(lake);
        return manager;
    }

    private static PlotObject createPlot(
            int id,
            String name,
            PlotType type,
            String provinceType,
            List<Point2D.Double> boundary) {
        PlotObject plot = new PlotObject(id);
        plot.setName(name);
        plot.setType(type);
        plot.setBoundaryPoints(boundary);
        plot.setProperty("provinceType", provinceType);
        plot.setProperty("terrainType", "");
        return plot;
    }

    private static void export(
            PlotManager manager,
            Path output,
            AoHMapExporter.ExportSettings settings) throws Exception {
        AoHMapExporter exporter = new AoHMapExporter();
        exporter.setExportScaleFiles(false);
        exporter.exportToAoHFormat(
            manager, output.toFile(), output.getFileName().toString(),
            settings);
    }

    private static void assertLandProvinceValues(
            Path output, int land, int sea, int lake) throws IOException {
        String details = Files.readString(
            output.resolve("data/ProvinceDetails.json"),
            StandardCharsets.UTF_8);
        assertTrue(details.contains("{pid:0,co:0,re:0,tr:0,lp:" + land + ","),
            "land lp value is incorrect");
        assertTrue(details.contains("{pid:1,co:0,re:0,tr:0,lp:" + sea + ","),
            "sea lp value is incorrect");
        assertTrue(details.contains("{pid:2,co:0,re:0,tr:0,lp:" + lake + ","),
            "lake lp value is incorrect");
    }

    private static void assertSharedConnections(Path output)
            throws IOException {
        String connections = Files.readString(
            neighborFile(output), StandardCharsets.UTF_8);
        assertTrue(countOccurrences(connections, "{pid:") == 2,
            "connection export did not contain exactly two shared borders");
        assertTrue(
            connections.contains(
                "{pid:0,wp:1,px:[10,10],py:[0,10]}")
                && connections.contains(
                    "{pid:1,wp:2,px:[20,20],py:[0,10]}"),
            "connection export does not contain the real shared border lines");
        assertTrue(!connections.contains("pid:0,wp:2"),
            "non-adjacent provinces received a fabricated connection");
    }

    private static Path neighborFile(Path output) {
        return output.resolve(
            "data/ProvinceNeighboringProvinces/"
                + "ProvinceNeighboringProvinces.json");
    }

    private static List<PlotObject> plotsByProvinceId(
            List<PlotObject> plots, int provinceId) {
        List<PlotObject> matches = new ArrayList<>();
        for (PlotObject plot : plots) {
            if (Integer.valueOf(provinceId).equals(
                    plot.getProperty("provinceId"))) {
                matches.add(plot);
            }
        }
        return matches;
    }

    private static String hoi4DefinitionLine(
            int provinceId, int rgb, String type, String terrain) {
        return provinceId + ";"
            + ((rgb >>> 16) & 0xFF) + ";"
            + ((rgb >>> 8) & 0xFF) + ";"
            + (rgb & 0xFF) + ";"
            + type + ";false;" + terrain + ";1\n";
    }

    private static void fillRectangle(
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

    private static List<Point2D.Double> rectangle(
            double minX, double minY, double maxX, double maxY) {
        return List.of(
            new Point2D.Double(minX, minY),
            new Point2D.Double(maxX, minY),
            new Point2D.Double(maxX, maxY),
            new Point2D.Double(minX, maxY));
    }

    private static int countOccurrences(String text, String token) {
        int count = 0;
        int index = 0;
        while ((index = text.indexOf(token, index)) >= 0) {
            count++;
            index += token.length();
        }
        return count;
    }

    private static void assertEquals(
            Object expected, Object actual, String message) {
        if (expected == null ? actual != null : !expected.equals(actual)) {
            throw new AssertionError(
                message + ": expected=" + expected + ", actual=" + actual);
        }
    }

    private static void assertTrue(boolean condition, String message) {
        if (!condition) throw new AssertionError(message);
    }

    private static void deleteRecursively(Path root) throws IOException {
        if (root == null || !Files.exists(root)) return;
        try (Stream<Path> paths = Files.walk(root)) {
            paths.sorted(Comparator.reverseOrder()).forEach(path -> {
                try {
                    Files.deleteIfExists(path);
                } catch (IOException exception) {
                    throw new RuntimeException(exception);
                }
            });
        } catch (RuntimeException exception) {
            if (exception.getCause() instanceof IOException) {
                throw (IOException) exception.getCause();
            }
            throw exception;
        }
    }
}
