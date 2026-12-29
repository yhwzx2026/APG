package plotgenerator.test;

import java.awt.image.BufferedImage;
import java.io.File;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;

import javax.imageio.ImageIO;

import plotgenerator.core.PlotObject;
import plotgenerator.core.PlotType;
import plotgenerator.importer.ParadoxMapImporter;
import plotgenerator.importer.ProvinceDefinition;
import plotgenerator.importer.Victoria3DefinitionLoader;

/**
 * Standalone Victoria 3 parser and shared-import regression.
 */
public final class Victoria3MapImporterDebug {

    private static final int PLAINS_RGB = 0x102030;
    private static final int MOUNTAIN_RGB = 0xA0B0C0;
    private static final int SEA_RGB = 0x010203;
    private static final int LAKE_RGB = 0x0A0B0C;
    private static final int FOREST_RGB = 0x445566;

    private Victoria3MapImporterDebug() {
    }

    public static void main(String[] args) throws Exception {
        File root =
            Files.createTempDirectory("plotgenerator-victoria3-").toFile();
        root.deleteOnExit();
        File mapData = mkdir(root, "map_data");
        File states = mkdir(mapData, "state_regions");
        File localization = mkdir(root, "map");

        File terrainFile = write(
            mapData,
            "province_terrains.txt",
            "\uFEFFx102030=\"plains\"\n"
                + "xA0B0C0=\"mountain\"\n"
                + "x010203=\"ocean\"\n"
                + "x0A0B0C=\"lakes\"\n"
                + "x445566=\"forest\"\n");
        File defaultMap = write(
            mapData,
            "default.map",
            "sea_starts = { x010203 }\n"
                + "lakes = { x0a0b0c }\n");
        write(
            states,
            "00_states.txt",
            "STATE_ALPHA = {\n"
                + " id = 10\n"
                + " provinces = { \"x102030\" \"xa0b0c0\" \"x445566\" }\n"
                + " impassable = { \"x445566\" }\n"
                + "}\n"
                + "STATE_TEST_SEA = {\n"
                + " id = 3000\n"
                + " provinces = { \"x010203\" }\n"
                + "}\n"
                + "STATE_TEST_LAKE = {\n"
                + " id = 3001\n"
                + " provinces = { \"x0A0B0C\" }\n"
                + "}\n");
        write(
            localization,
            "states_l_simp_chinese.yml",
            "l_simp_chinese:\n"
                + " STATE_ALPHA: \"阿尔法州\"\n");
        File adjacencies = write(
            mapData,
            "adjacencies.csv",
            "From;To;Type;Through;start_x;start_y;stop_x;stop_y;Comment\n"
                + "x102030;x445566;sea;-1;2;5;42;5;mixed-key test\n");

        Map<Integer, ProvinceDefinition> definitions =
            Victoria3DefinitionLoader.load(
                terrainFile, defaultMap, states);
        definitions =
            Victoria3DefinitionLoader.applyLocalizedStateNames(
                definitions, localization);
        verifyDefinitions(definitions);

        File imageFile = new File(mapData, "provinces.png");
        BufferedImage image = createImage();
        if (!ImageIO.write(image, "png", imageFile)) {
            throw new IOException("No PNG ImageIO writer is available");
        }

        ParadoxMapImporter importer = new ParadoxMapImporter();
        importer.loadVictoria3Definitions(
            terrainFile, defaultMap, states);
        importer.loadVictoria3StateNamesFromYML(localization);
        importer.loadVictoria3Adjacencies(adjacencies);
        importer.setBoundarySmoothness(0.9);
        importer.setMinProvinceSize(1);
        importer.loadProvinceImage(imageFile);
        List<PlotObject> plots = importer.extractProvinces();

        assertEquals(5, plots.size(), "synthetic plot count");
        assertEquals(1, importer.getVictoria3AdjacencyCount(),
            "Victoria 3 special adjacency count");
        assertEquals(1, importer.getVictoria3SeaAdjacencyCount(),
            "Victoria 3 sea adjacency count");
        assertEquals(0, importer.getVictoria3SkippedAdjacencyCount(),
            "Victoria 3 skipped adjacency count");
        verifyPlots(plots, image.getWidth() * image.getHeight());
        verifyRealData();

        System.out.println(
            "[PASS] Victoria 3 parser/import: definitions="
                + definitions.size() + ", plots=" + plots.size()
                + ", temp=" + root.getAbsolutePath());
    }

    private static void verifyDefinitions(
            Map<Integer, ProvinceDefinition> definitions) {
        assertEquals(5, definitions.size(), "definition count");

        ProvinceDefinition plains = definitions.get(PLAINS_RGB);
        ProvinceDefinition mountain = definitions.get(MOUNTAIN_RGB);
        ProvinceDefinition sea = definitions.get(SEA_RGB);
        ProvinceDefinition lake = definitions.get(LAKE_RGB);
        ProvinceDefinition forest = definitions.get(FOREST_RGB);

        assertEquals("plains", plains.getTerrainType(), "plains terrain");
        assertEquals("mountains", mountain.getTerrainType(),
            "mountain canonical terrain");
        assertEquals("阿尔法州", plains.getName(), "localized state name");
        assertEquals(10, plains.getSourceStateId(), "source state id");
        assertEquals("STATE_ALPHA", plains.getSourceStateKey(),
            "source state key");
        assertTrue(sea.isSea() && !sea.isLake(), "sea category");
        assertTrue(lake.isSea() && lake.isLake(), "lake category");
        assertTrue(forest.isImpassable(), "impassable metadata");
        assertTrue(forest.isWasteland(), "impassable wasteland semantics");
    }

    private static void verifyPlots(
            List<PlotObject> plots, double expectedArea) {
        PlotObject plains = findPlot(plots, "x102030");
        PlotObject mountain = findPlot(plots, "xA0B0C0");
        PlotObject sea = findPlot(plots, "x010203");
        PlotObject lake = findPlot(plots, "x0A0B0C");
        PlotObject forest = findPlot(plots, "x445566");

        assertEquals(PlotType.LAND, plains.getType(), "plains plot type");
        assertEquals(PlotType.MOUNTAIN, mountain.getType(),
            "mountain plot type");
        assertEquals(PlotType.WATER, sea.getType(), "sea plot type");
        assertEquals(PlotType.WATER, lake.getType(), "lake plot type");
        assertEquals(PlotType.FOREST, forest.getType(),
            "forest plot type");
        assertEquals("阿尔法州", plains.getName(),
            "plot localized state name");
        assertEquals(10, plains.getProperty("sourceStateId"),
            "plot source state id");
        assertEquals(Boolean.TRUE, forest.getProperty("impassable"),
            "plot impassable property");
        assertTrue(plains.getNeighbors().contains(forest.getId()),
            "mixed-case special adjacency from");
        assertTrue(forest.getNeighbors().contains(plains.getId()),
            "mixed-case special adjacency to");

        double area = 0.0;
        for (PlotObject plot : plots) {
            area += plot.getArea();
            assertEquals(0, plot.getHoleCount(),
                "Victoria 3 plot must be hole-free");
        }
        assertNear(expectedArea, area, "shared topology area");
    }

    private static void verifyRealData() throws Exception {
        String configured = System.getProperty(
            "plotgenerator.victoria3.root");
        File root = configured == null || configured.isBlank()
            ? new File("G:\\Download\\example\\V3")
            : new File(configured);
        if (!root.isDirectory()) return;

        File mapData = new File(root, "map_data");
        Map<Integer, ProvinceDefinition> definitions =
            Victoria3DefinitionLoader.load(
                new File(mapData, "province_terrains.txt"),
                new File(mapData, "default.map"),
                new File(mapData, "state_regions"));
        definitions =
            Victoria3DefinitionLoader.applyLocalizedStateNames(
                definitions, new File(root, "map"));

        assertEquals(40875, definitions.size(),
            "real Victoria 3 definition count");
        assertEquals(106, countSea(definitions, false),
            "real Victoria 3 sea count");
        assertEquals(52, countSea(definitions, true),
            "real Victoria 3 lake count");

        ProvinceDefinition svealand = definitions.get(0x0974E5);
        assertEquals(1, svealand.getSourceStateId(),
            "real Svealand state id");
        assertEquals("STATE_SVEALAND", svealand.getSourceStateKey(),
            "real Svealand state key");
        assertTrue(!svealand.getName().equals("STATE_SVEALAND"),
            "real Svealand localization");
        assertTrue(definitions.get(0x40D9DB).isSea(),
            "real sea category");
        assertTrue(definitions.get(0xBD5671).isLake(),
            "real lake category");

        verifyImageColors(
            new File(mapData, "provinces.png"), definitions);
        System.out.println(
            "[PASS] real Victoria 3 definitions/image: "
                + definitions.size() + " colors");
    }

    private static void verifyImageColors(
            File imageFile,
            Map<Integer, ProvinceDefinition> definitions)
            throws IOException {
        BufferedImage image = ImageIO.read(imageFile);
        assertTrue(image != null, "real Victoria 3 provinces.png");
        int[] row = new int[image.getWidth()];
        Set<Integer> unknown = new HashSet<>();
        for (int y = 0; y < image.getHeight(); y++) {
            image.getRGB(0, y, image.getWidth(), 1, row, 0, row.length);
            for (int value : row) {
                int rgb = value & 0x00FFFFFF;
                if (!definitions.containsKey(rgb)) {
                    unknown.add(rgb);
                    if (unknown.size() >= 16) break;
                }
            }
            if (unknown.size() >= 16) break;
        }
        image.flush();
        assertTrue(unknown.isEmpty(),
            "real Victoria 3 image has undefined colors: " + unknown);
    }

    private static int countSea(
            Map<Integer, ProvinceDefinition> definitions,
            boolean lakesOnly) {
        int count = 0;
        for (ProvinceDefinition definition : definitions.values()) {
            if (lakesOnly ? definition.isLake()
                    : definition.isSea() && !definition.isLake()) {
                count++;
            }
        }
        return count;
    }

    private static PlotObject findPlot(
            List<PlotObject> plots, String definitionKey) {
        for (PlotObject plot : plots) {
            if (definitionKey.equals(
                    plot.getProperty("definitionKey"))) {
                return plot;
            }
        }
        throw new AssertionError(
            "missing plot " + definitionKey);
    }

    private static BufferedImage createImage() {
        BufferedImage image =
            new BufferedImage(50, 12, BufferedImage.TYPE_INT_RGB);
        int[] colors = {
            PLAINS_RGB, SEA_RGB, MOUNTAIN_RGB, LAKE_RGB, FOREST_RGB
        };
        for (int y = 0; y < image.getHeight(); y++) {
            for (int x = 0; x < image.getWidth(); x++) {
                image.setRGB(x, y, colors[x / 10]);
            }
        }
        return image;
    }

    private static File mkdir(File parent, String name)
            throws IOException {
        File directory = new File(parent, name);
        if (!directory.mkdirs() && !directory.isDirectory()) {
            throw new IOException(
                "Could not create directory " + directory);
        }
        directory.deleteOnExit();
        return directory;
    }

    private static File write(
            File directory, String name, String content)
            throws IOException {
        File file = new File(directory, name);
        Files.writeString(
            file.toPath(), content, StandardCharsets.UTF_8);
        file.deleteOnExit();
        return file;
    }

    private static void assertNear(
            double expected, double actual, String label) {
        if (Math.abs(expected - actual) > 1.0e-7) {
            throw new AssertionError(
                label + ": expected=" + expected
                    + ", actual=" + actual);
        }
    }

    private static void assertEquals(
            Object expected, Object actual, String label) {
        if (expected == null ? actual != null : !expected.equals(actual)) {
            throw new AssertionError(
                label + ": expected=" + expected
                    + ", actual=" + actual);
        }
    }

    private static void assertTrue(boolean condition, String label) {
        if (!condition) throw new AssertionError(label);
    }
}
