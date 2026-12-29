package plotgenerator.test;

import java.awt.geom.Point2D;
import java.awt.image.BufferedImage;
import java.io.BufferedInputStream;
import java.io.DataInputStream;
import java.io.File;
import java.io.IOException;
import java.io.InputStream;
import java.nio.charset.Charset;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.zip.InflaterInputStream;

import javax.imageio.ImageIO;

import org.locationtech.jts.geom.Coordinate;
import org.locationtech.jts.geom.Geometry;
import org.locationtech.jts.geom.GeometryFactory;
import org.locationtech.jts.geom.LinearRing;
import org.locationtech.jts.geom.Polygon;
import org.locationtech.jts.operation.union.UnaryUnionOp;

import plotgenerator.core.PlotObject;
import plotgenerator.core.PlotManager;
import plotgenerator.core.PlotType;
import plotgenerator.importer.EU5AdjacencyLoader;
import plotgenerator.importer.EU5LocationDefinitionLoader;
import plotgenerator.importer.ParadoxMapImporter;
import plotgenerator.importer.ParadoxTerrainMapper;
import plotgenerator.importer.ProvinceDefinition;
import plotgenerator.persistence.AoHMapExporter;
import plotgenerator.persistence.ScaleFileExporter;

/**
 * Standalone EU5 parser/import smoke test. Run with assertions enabled or invoke
 * the main method directly; failures are reported as AssertionError.
 */
public final class EU5MapImporterDebug {

    private static final int FOREST_RGB = 0x225533;
    private static final int SEA_RGB = 0x174B9A;
    private static final int LAKE_RGB = 0x2A76C6;
    private static final int MOUNTAIN_RGB = 0x884422;
    private static final double EPSILON = 1.0e-7;
    private static final GeometryFactory GEOMETRY_FACTORY = new GeometryFactory();

    private EU5MapImporterDebug() {
    }

    public static void main(String[] args) throws Exception {
        File tempDir = Files.createTempDirectory("plotgenerator-eu5-test-").toFile();
        tempDir.deleteOnExit();

        File definitionsFile = writeFile(
            tempDir,
            "0_default.txt",
            "\uFEFFforest_location = 225533\n"
                + "sea_location = 174B9A\n"
                + "lake_location = 2A76C6\n"
                + "mountain_location = 884422\n");
        File defaultMapFile = writeBomFile(
            tempDir,
            "default.map",
            StandardCharsets.UTF_16LE,
            new byte[]{(byte) 0xFF, (byte) 0xFE},
            "sea_zones = { sea_location }\n"
                + "lakes = { lake_location }\n"
                + "impassable = { mountain_location }\n");
        File templatesFile = writeBomFile(
            tempDir,
            "location_templates.txt",
            StandardCharsets.UTF_16BE,
            new byte[]{(byte) 0xFE, (byte) 0xFF},
            "forest_template = {\n"
                + "    location = forest_location\n"
                + "    terrain = forest\n"
                + "}\n");
        File adjacenciesFile = writeFile(
            tempDir,
            "adjacencies.csv",
            "\uFEFFFrom;To;Type;Through;start_x;start_y;stop_x;stop_y;Comment\n"
                + "forest_location;mountain_location;sea;sea_location;"
                + "5;5;50;15;synthetic strait\n"
                + "forest_location;mountain_location;sea;sea_location;"
                + "5;5;50;15;duplicate\n"
                + "lake_location;mountain_location;impassable;-1;"
                + "8;10;50;15;blocked\n"
                + "-1;-1;;-1;-1;-1;-1;-1;\n");

        verifyDefinitionParsing(
            definitionsFile, defaultMapFile, templatesFile, tempDir);
        verifySemanticTypeParsing(tempDir);
        verifyLocalizedNames(
            definitionsFile, defaultMapFile, templatesFile, tempDir);
        verifyShortHexColorMatching(tempDir);
        verifyAdjacencyBomParsing(adjacenciesFile, tempDir);

        File locationsFile = new File(tempDir, "locations.png");
        locationsFile.deleteOnExit();
        BufferedImage image = createSyntheticLocationsImage();
        if (!ImageIO.write(image, "png", locationsFile)) {
            throw new IOException("No PNG ImageIO writer is available");
        }

        List<PlotObject> strictPlots = importStrict(
            definitionsFile,
            defaultMapFile,
            templatesFile,
            adjacenciesFile,
            locationsFile);
        verifyTopology(strictPlots, image.getWidth(), image.getHeight(), "strict EU5");
        verifyMetadata(strictPlots);
        verifyScaleExport(
            strictPlots, image.getWidth(), image.getHeight(), tempDir);
        verifyAdjacenciesAndAoHExport(strictPlots, image, tempDir);
        verifyStrictUnknownColor(
            definitionsFile, defaultMapFile, templatesFile, image, tempDir);

        ParadoxMapImporter fallbackImporter = new ParadoxMapImporter();
        fallbackImporter.useEU5ImageColorsAsDefinitions();
        fallbackImporter.loadProvinceImage(locationsFile);
        fallbackImporter.setBoundarySmoothness(0.9);
        fallbackImporter.setMinProvinceSize(1);
        List<PlotObject> fallbackPlots = fallbackImporter.extractProvinces();
        assertEquals(4, fallbackImporter.getColorToProvinceMap().size(),
            "fallback generated definition count");
        assertEquals(5, sourceRegionCount(fallbackPlots),
            "fallback connected-region count");
        assertEquals(8, fallbackPlots.size(),
            "fallback decomposed piece count");
        verifyTopology(
            fallbackPlots, image.getWidth(), image.getHeight(), "fallback EU5");
        verifyRealDefinitionsIfConfigured();

        long points = countPoints(strictPlots);
        System.out.println(
            "[PASS] EU5 parser/import: definitions=4, source regions="
                + sourceRegionCount(strictPlots) + ", pieces="
                + strictPlots.size() + ", points=" + points
                + ", area=" + (image.getWidth() * image.getHeight())
                + ", temp=" + tempDir.getAbsolutePath());
    }

    private static void verifyDefinitionParsing(
            File definitionsFile,
            File defaultMapFile,
            File templatesFile,
            File tempDir) throws Exception {
        Map<Integer, ProvinceDefinition> definitions =
            EU5LocationDefinitionLoader.load(
                definitionsFile, defaultMapFile, templatesFile);

        assertEquals(4, definitions.size(), "definition count");
        assertDefinition(
            definitions.get(FOREST_RGB), 1, "forest_location", "forest");
        assertDefinition(
            definitions.get(SEA_RGB), 2, "sea_location", "sea");
        assertDefinition(
            definitions.get(LAKE_RGB), 3, "lake_location", "lake");
        assertDefinition(
            definitions.get(MOUNTAIN_RGB), 4,
            "mountain_location", "impassable_mountain");

        File duplicateFile = writeFile(
            tempDir,
            "duplicate_colors.txt",
            "first_location = ABCDEF\nsecond_location = ABCDEF\n");
        boolean duplicateRejected = false;
        try {
            EU5LocationDefinitionLoader.load(duplicateFile, null, null);
        } catch (IOException ex) {
            duplicateRejected = ex.getMessage().contains("颜色重复");
        }
        assertTrue(duplicateRejected, "duplicate EU5 RGB must be rejected");
    }

    private static void verifyShortHexColorMatching(File tempDir) throws Exception {
        File definitionsFile = writeFile(
            tempDir,
            "short_hex_colors.txt",
            "four_digit_location = 1e05\n"
                + "five_digit_location = 0xe4d0f\n");
        Map<Integer, ProvinceDefinition> definitions =
            EU5LocationDefinitionLoader.load(definitionsFile, null, null);
        assertDefinition(
            definitions.get(0x001E05), 1, "four_digit_location", "");
        assertDefinition(
            definitions.get(0x0E4D0F), 2, "five_digit_location", "");

        BufferedImage image = new BufferedImage(
            4, 2, BufferedImage.TYPE_INT_RGB);
        for (int y = 0; y < image.getHeight(); y++) {
            for (int x = 0; x < image.getWidth(); x++) {
                image.setRGB(x, y, x < 2 ? 0x001E05 : 0x0E4D0F);
            }
        }
        File locationsFile = new File(tempDir, "short_hex_locations.png");
        locationsFile.deleteOnExit();
        if (!ImageIO.write(image, "png", locationsFile)) {
            throw new IOException("No PNG ImageIO writer is available");
        }

        ParadoxMapImporter importer = new ParadoxMapImporter();
        importer.loadEU5Definitions(definitionsFile, null, null);
        importer.loadProvinceImage(locationsFile);
        importer.setBoundarySmoothness(0.9);
        importer.setMinProvinceSize(1);
        importer.setColorMatchThreshold(0);
        List<PlotObject> plots = importer.extractProvinces();

        assertEquals(2, plots.size(), "short hex connected-region count");
        assertEquals(2, importer.getColorToProvinceMap().size(),
            "short hex strict image-color match count");
        verifyTopology(
            plots, image.getWidth(), image.getHeight(), "short hex EU5");
    }

    private static void verifySemanticTypeParsing(File tempDir) throws Exception {
        File definitionsFile = writeFile(
            tempDir,
            "semantic-types.txt",
            "oceanic_land = 010101\n"
                + "narrows_water = 020202\n"
                + "high_lake = 030303\n"
                + "salt_pan = 040404\n"
                + "ocean_fallback = 050505\n"
                + "mountain_forest = 060606\n"
                + "hill_forest = 070707\n"
                + "flat_forest = 080808\n"
                + "dry_lake_bed = 090909\n");
        File defaultMapFile = writeFile(
            tempDir,
            "semantic-default.map",
            "sea_zones = { narrows_water }\n"
                + "lakes = { high_lake dry_lake_bed }\n"
                + "impassable_mountains = { salt_pan }\n");
        File templatesFile = writeFile(
            tempDir,
            "semantic-templates.txt",
            "oceanic_land = {\n"
                + "    topography = wetlands\n"
                + "    vegetation = grasslands\n"
                + "    climate = oceanic\n"
                + "}\n"
                + "narrows_water = {\n"
                + "    topography = narrows\n"
                + "    climate = continental\n"
                + "}\n"
                + "high_lake = {\n"
                + "    topography = high_lakes\n"
                + "    climate = arctic\n"
                + "}\n"
                + "salt_pan = {\n"
                + "    topography = salt_pans\n"
                + "    climate = arid\n"
                + "}\n"
                + "ocean_fallback = {\n"
                + "    topography = deep_ocean\n"
                + "    climate = oceanic\n"
                + "}\n"
                + "mountain_forest = {\n"
                + "    topography = mountains\n"
                + "    vegetation = forest\n"
                + "    climate = continental\n"
                + "}\n"
                + "hill_forest = {\n"
                + "    topography = hills\n"
                + "    vegetation = woods\n"
                + "    climate = oceanic\n"
                + "}\n"
                + "flat_forest = {\n"
                + "    topography = flatland\n"
                + "    vegetation = forest\n"
                + "    climate = continental\n"
                + "}\n"
                + "dry_lake_bed = {\n"
                + "    topography = salt_pans\n"
                + "    climate = arid\n"
                + "}\n");

        Map<Integer, ProvinceDefinition> definitions =
            EU5LocationDefinitionLoader.load(
                definitionsFile, defaultMapFile, templatesFile);
        ProvinceDefinition oceanicLand =
            findDefinitionByKey(definitions, "oceanic_land");
        ProvinceDefinition narrows =
            findDefinitionByKey(definitions, "narrows_water");
        ProvinceDefinition highLake =
            findDefinitionByKey(definitions, "high_lake");
        ProvinceDefinition saltPan =
            findDefinitionByKey(definitions, "salt_pan");
        ProvinceDefinition oceanFallback =
            findDefinitionByKey(definitions, "ocean_fallback");
        ProvinceDefinition mountainForest =
            findDefinitionByKey(definitions, "mountain_forest");
        ProvinceDefinition hillForest =
            findDefinitionByKey(definitions, "hill_forest");
        ProvinceDefinition flatForest =
            findDefinitionByKey(definitions, "flat_forest");
        ProvinceDefinition dryLakeBed =
            findDefinitionByKey(definitions, "dry_lake_bed");

        assertEquals("land", oceanicLand.getProvinceType(),
            "oceanic climate must not make land a sea");
        assertTrue(!oceanicLand.isSea(),
            "oceanic climate must not make land water");
        assertEquals("wetland", oceanicLand.getTerrainType(),
            "EU5 wetlands canonical terrain");

        assertEquals("sea", narrows.getProvinceType(),
            "default.map sea_zones type");
        assertTrue(narrows.isSea() && !narrows.isLake(),
            "narrows must be sea");
        assertEquals("sea", narrows.getTerrainType(),
            "EU5 narrows canonical terrain");
        assertTrue(
            narrows.getSourceTerrainType().contains(
                "topography=narrows"),
            "EU5 source topography must be retained");

        assertEquals("lake", highLake.getProvinceType(),
            "default.map lakes type");
        assertTrue(highLake.isLake(),
            "high_lakes must be lake");

        assertEquals("land", saltPan.getProvinceType(),
            "impassable group must remain land");
        assertTrue(!saltPan.isSea() && !saltPan.isLake(),
            "salt_pans must not be inferred as lake");

        assertEquals("sea", oceanFallback.getProvinceType(),
            "ocean topography fallback");
        assertTrue(oceanFallback.isSea(),
            "deep_ocean topography fallback");

        assertEquals("mountains", mountainForest.getTerrainType(),
            "mountain topography must outrank forest vegetation");
        assertEquals("hills", hillForest.getTerrainType(),
            "hill topography must outrank woods vegetation");
        assertEquals("forest", flatForest.getTerrainType(),
            "flatland must defer to forest vegetation");

        assertEquals("land", dryLakeBed.getProvinceType(),
            "dry salt pan in the lakes group must remain land");
        assertTrue(!dryLakeBed.isSea() && !dryLakeBed.isLake(),
            "dry salt pan must not be inferred as water");
        assertEquals("desert", dryLakeBed.getTerrainType(),
            "EU5 salt_pans canonical terrain");
    }

    private static void verifyRealDefinitionsIfConfigured() throws Exception {
        String configuredDirectory =
            System.getProperty("plotgenerator.eu5.mapData");
        if (configuredDirectory == null || configuredDirectory.isBlank()) {
            return;
        }

        File mapData = new File(configuredDirectory);
        File namedLocations = new File(
            mapData, "named_locations/00_default.txt");
        File defaultMap = new File(mapData, "default.map");
        File templates = new File(mapData, "location_templates.txt");
        Map<Integer, ProvinceDefinition> definitions =
            EU5LocationDefinitionLoader.load(
                namedLocations, defaultMap, templates);

        ProvinceDefinition ribe =
            findDefinitionByKey(definitions, "ribe");
        ProvinceDefinition limfjorden =
            findDefinitionByKey(definitions, "limfjorden");
        ProvinceDefinition malaren =
            findDefinitionByKey(definitions, "malaren");

        assertEquals("land", ribe.getProvinceType(),
            "real EU5 ribe type");
        assertTrue(!ribe.isSea(), "real EU5 ribe must be land");
        assertEquals("sea", limfjorden.getProvinceType(),
            "real EU5 limfjorden type");
        assertTrue(limfjorden.isSea(), "real EU5 limfjorden must be sea");
        assertEquals("lake", malaren.getProvinceType(),
            "real EU5 malaren type");
        assertTrue(malaren.isLake(), "real EU5 malaren must be lake");

        List<String> landWaterConflicts = new ArrayList<>();
        for (ProvinceDefinition definition : definitions.values()) {
            if ("land".equals(definition.getProvinceType())
                    && ParadoxTerrainMapper.toPlotType(
                        definition.getTerrainType(),
                        definition.getSourceTerrainType())
                        == PlotType.WATER) {
                landWaterConflicts.add(
                    definition.getDefinitionKey()
                        + "[" + definition.getSourceTerrainType() + "]");
            }
        }
        System.out.println(
            "[PASS] real EU5 semantic types: definitions="
                + definitions.size()
                + ", ribe=land, limfjorden=sea, malaren=lake");
        if (!landWaterConflicts.isEmpty()) {
            System.out.println(
                "[AUDIT] EU5 explicit-land/water-terrain conflicts="
                    + landWaterConflicts.size() + ": "
                    + landWaterConflicts.subList(
                        0, Math.min(80, landWaterConflicts.size())));
        }
        assertTrue(landWaterConflicts.isEmpty(),
            "real EU5 land definitions still map to water terrain");

        int saltPanCount = 0;
        for (ProvinceDefinition definition : definitions.values()) {
            if (definition.getSourceTerrainType().contains(
                    "topography=salt_pans")) {
                saltPanCount++;
                assertEquals("land", definition.getProvinceType(),
                    "real EU5 dry salt pan type: "
                        + definition.getDefinitionKey());
                assertTrue(!definition.isSea() && !definition.isLake(),
                    "real EU5 dry salt pan became water: "
                        + definition.getDefinitionKey());
            }
        }
        assertTrue(saltPanCount >= 32,
            "real EU5 salt-pan audit did not cover the known dry locations");
    }

    private static ProvinceDefinition findDefinitionByKey(
            Map<Integer, ProvinceDefinition> definitions,
            String key) {
        for (ProvinceDefinition definition : definitions.values()) {
            if (key.equals(definition.getDefinitionKey())) {
                return definition;
            }
        }
        throw new AssertionError("missing EU5 definition " + key);
    }

    private static void verifyLocalizedNames(
            File definitionsFile,
            File defaultMapFile,
            File templatesFile,
            File tempDir) throws Exception {
        File ymlFile = writeFile(
            tempDir,
            "province_names_l_simp_chinese.yml",
            "\uFEFFl_simp_chinese:\n"
                + " forest_location_province: \"森林地块\"\n"
                + " sea_location: \"近海\"\n"
                + " forest_location_province_ADJ: \"森林的\"\n"
                + " unknown_location_province: \"未知\"\n");

        ParadoxMapImporter importer = new ParadoxMapImporter();
        importer.loadEU5Definitions(
            definitionsFile, defaultMapFile, templatesFile);
        importer.loadEU5ProvinceNamesFromYML(ymlFile);

        Map<Integer, ProvinceDefinition> definitions =
            importer.getColorToProvinceMap();
        assertEquals(
            "森林地块", definitions.get(FOREST_RGB).getName(),
            "EU5 _province localized name");
        assertEquals(
            "近海", definitions.get(SEA_RGB).getName(),
            "EU5 exact-key localized name");
        assertEquals(
            "lake_location", definitions.get(LAKE_RGB).getName(),
            "EU5 unmatched name fallback");
    }

    private static List<PlotObject> importStrict(
            File definitionsFile,
            File defaultMapFile,
            File templatesFile,
            File adjacenciesFile,
            File locationsFile) throws Exception {
        ParadoxMapImporter importer = new ParadoxMapImporter();
        importer.loadEU5Definitions(
            definitionsFile, defaultMapFile, templatesFile);
        importer.loadEU5Adjacencies(adjacenciesFile);
        importer.loadProvinceImage(locationsFile);
        importer.setBoundarySmoothness(0.9);
        importer.setMinProvinceSize(1);
        importer.setColorMatchThreshold(0);

        List<PlotObject> plots = importer.extractProvinces();
        assertEquals(4, importer.getColorToProvinceMap().size(),
            "strict definition count");
        assertEquals(5, sourceRegionCount(plots),
            "strict connected-region count");
        assertEquals(8, plots.size(), "strict decomposed piece count");
        assertEquals(1, importer.getEU5AdjacencyCount(),
            "deduplicated special adjacency count");
        assertEquals(1, importer.getEU5SeaAdjacencyCount(),
            "sea adjacency count");
        assertEquals(2, importer.getEU5SkippedAdjacencyCount(),
            "duplicate and blocked adjacency count");
        return plots;
    }

    private static void verifyAdjacencyBomParsing(
            File utf8BomFile, File tempDir) throws Exception {
        assertEquals(3, EU5AdjacencyLoader.load(utf8BomFile).size(),
            "UTF-8 BOM adjacency count");

        String content =
            "From;To;Type;Through;start_x;start_y;stop_x;stop_y;Comment\n"
                + "forest_location;mountain_location;sea;sea_location;"
                + "5;5;50;15;UTF-16 test\n";
        File utf16Le = writeBomFile(
            tempDir,
            "adjacencies-utf16le.csv",
            StandardCharsets.UTF_16LE,
            new byte[]{(byte) 0xFF, (byte) 0xFE},
            content);
        File utf16Be = writeBomFile(
            tempDir,
            "adjacencies-utf16be.csv",
            StandardCharsets.UTF_16BE,
            new byte[]{(byte) 0xFE, (byte) 0xFF},
            content);
        assertEquals(1, EU5AdjacencyLoader.load(utf16Le).size(),
            "UTF-16LE BOM adjacency count");
        assertEquals(1, EU5AdjacencyLoader.load(utf16Be).size(),
            "UTF-16BE BOM adjacency count");
    }

    private static void verifyAdjacenciesAndAoHExport(
            List<PlotObject> plots,
            BufferedImage image,
            File tempDir) throws Exception {
        PlotObject mainlandForest = findPlotAt(plots, 5, 5);
        PlotObject forestIsland = findPlotAt(plots, 14, 18);
        List<PlotObject> seaPieces =
            findPlotsByKey(plots, "sea_location");
        List<PlotObject> lakePieces =
            findPlotsByKey(plots, "lake_location");
        PlotObject mountain = onlyPlotByKey(
            plots, "mountain_location");

        assertTrue(mainlandForest != null, "mainland forest endpoint");
        assertTrue(forestIsland != null, "forest island endpoint");
        assertTrue(!seaPieces.isEmpty(), "sea pieces");
        assertTrue(!lakePieces.isEmpty(), "lake pieces");
        assertTrue(mountain != null, "mountain plot");

        assertTrue(mainlandForest.getNeighbors().contains(mountain.getId()),
            "EU5 sea adjacency was not added to From");
        assertTrue(mountain.getNeighbors().contains(mainlandForest.getId()),
            "EU5 sea adjacency was not added to To");
        assertTrue(!forestIsland.getNeighbors().contains(mountain.getId()),
            "CSV coordinates did not select the correct disconnected location");
        List<PlotObject> mainlandForestPieces =
            piecesInSourceRegion(plots, mainlandForest);
        assertTrue(groupsAreNeighbors(
                mainlandForestPieces, seaPieces),
            "normal shared-edge adjacency was lost");
        assertTrue(hasNeighborIn(
                forestIsland, lakePieces),
            "normal hole-boundary adjacency was lost");

        PlotManager manager = new PlotManager();
        for (PlotObject plot : plots) manager.addPlot(plot);
        Path output = new File(tempDir, "aoh-eu5-adjacency").toPath();
        AoHMapExporter exporter = new AoHMapExporter();
        exporter.setExportScaleFiles(false);
        exporter.exportToAoHFormat(
            manager,
            output.toFile(),
            "EU5AdjacencyDebug",
            AoHMapExporter.ExportSettings.white(
                image.getWidth(), image.getHeight(), 1, 1));

        String neighbors = Files.readString(
            output.resolve(
                "data/ProvinceNeighboringProvinces/"
                    + "ProvinceNeighboringProvinces.json"),
            StandardCharsets.UTF_8);
        PlotObject[] sharedBorderPair =
            findSharedBorderPair(mainlandForestPieces, seaPieces);
        assertTrue(sharedBorderPair != null,
            "normal shared-edge pair was not found for AoH3 export");
        assertConnectionEntry(
            neighbors,
            exportedId(plots, sharedBorderPair[0]),
            exportedId(plots, sharedBorderPair[1]),
            "AoH3 real shared-edge connection");
        assertNoConnectionEntry(
            neighbors,
            exportedId(plots, mainlandForest),
            exportedId(plots, mountain),
            "AoH3 special sea adjacency without a shared border");
    }

    private static void verifyScaleExport(
            List<PlotObject> plots,
            int width,
            int height,
            File tempDir) throws Exception {
        Path scaleDirectory =
            new File(tempDir, "eu5-scales/1").toPath();
        new ScaleFileExporter()
            .setCanvasSize(width, height)
            .setLogInterval(plots.size())
            .addScaleLevel(1, scaleDirectory.toFile())
            .exportAll(plots);

        try (var files = Files.list(scaleDirectory)) {
            assertEquals(
                plots.size(),
                (int) files.filter(Files::isRegularFile).count(),
                "EU5 scale file count");
        }
        for (PlotObject plot : plots) {
            Path scaleFile =
                scaleDirectory.resolve(String.valueOf(plot.getId()));
            assertTrue(
                Files.isRegularFile(scaleFile),
                "missing EU5 scale file for plot " + plot.getId());
            assertScaleMaskHasForeground(scaleFile);
        }
    }

    private static void assertScaleMaskHasForeground(
            Path scaleFile) throws IOException {
        try (InputStream input =
                new InflaterInputStream(
                    new BufferedInputStream(
                        Files.newInputStream(scaleFile)));
             DataInputStream data = new DataInputStream(input)) {
            int width = data.readInt();
            int height = data.readInt();
            int channels = data.readInt();
            assertTrue(
                width > 0 && height > 0 && channels == 1,
                "invalid scale mask header in " + scaleFile);

            long pixelCount = (long) width * height;
            boolean foreground = false;
            for (long i = 0; i < pixelCount; i++) {
                int value = data.readUnsignedByte();
                assertTrue(
                    value == 0 || value == 0xFF,
                    "invalid scale mask pixel in " + scaleFile);
                foreground |= value == 0xFF;
            }
            assertTrue(
                foreground,
                "empty EU5 scale mask in " + scaleFile);
        }
    }

    private static PlotObject findPlotAt(
            List<PlotObject> plots, double x, double y) {
        Point2D.Double point = new Point2D.Double(x, y);
        for (PlotObject plot : plots) {
            if (plot.contains(point)) return plot;
        }
        return null;
    }

    private static List<PlotObject> findPlotsByKey(
            List<PlotObject> plots, String key) {
        List<PlotObject> matches = new ArrayList<>();
        for (PlotObject plot : plots) {
            if (key.equals(String.valueOf(plot.getProperty("definitionKey")))) {
                matches.add(plot);
            }
        }
        return matches;
    }

    private static PlotObject onlyPlotByKey(
            List<PlotObject> plots, String key) {
        List<PlotObject> matches = findPlotsByKey(plots, key);
        assertEquals(1, matches.size(), key + " piece count");
        return matches.get(0);
    }

    private static boolean hasNeighborIn(
            PlotObject source,
            List<PlotObject> candidates) {
        for (PlotObject candidate : candidates) {
            if (source.getNeighbors().contains(candidate.getId())) {
                return true;
            }
        }
        return false;
    }

    private static List<PlotObject> piecesInSourceRegion(
            List<PlotObject> plots,
            PlotObject member) {
        Object sourceRegionId =
            member.getProperty("sourceRegionId");
        List<PlotObject> matches = new ArrayList<>();
        for (PlotObject plot : plots) {
            if (sourceRegionId.equals(
                    plot.getProperty("sourceRegionId"))) {
                matches.add(plot);
            }
        }
        return matches;
    }

    private static boolean groupsAreNeighbors(
            List<PlotObject> first,
            List<PlotObject> second) {
        for (PlotObject source : first) {
            if (hasNeighborIn(source, second)) {
                return true;
            }
        }
        return false;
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

    private static int sourceRegionCount(
            List<PlotObject> plots) {
        Set<Integer> sourceRegions = new HashSet<>();
        for (PlotObject plot : plots) {
            Object value = plot.getProperty("sourceRegionId");
            assertTrue(value instanceof Integer,
                "plot is missing sourceRegionId metadata");
            sourceRegions.add((Integer) value);
        }
        return sourceRegions.size();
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
                Geometry shared =
                    firstBoundary.intersection(toPolygon(second).getBoundary());
                if (shared.getLength() > EPSILON) {
                    return new PlotObject[]{first, second};
                }
            }
        }
        return null;
    }

    private static void assertConnectionEntry(
            String content, int firstId, int secondId, String label) {
        int provinceId = Math.min(firstId, secondId);
        int withProvinceId = Math.max(firstId, secondId);
        String marker =
            "{pid:" + provinceId + ",wp:" + withProvinceId + ",px:[";
        int start = content.indexOf(marker);
        assertTrue(start >= 0, label + " missing connection entry");
        int pyStart = content.indexOf("],py:[", start);
        int end = content.indexOf("]}", pyStart);
        assertTrue(pyStart > start && end > pyStart,
            label + " malformed connection entry");
    }

    private static void assertNoConnectionEntry(
            String content, int firstId, int secondId, String label) {
        int provinceId = Math.min(firstId, secondId);
        int withProvinceId = Math.max(firstId, secondId);
        String marker =
            "{pid:" + provinceId + ",wp:" + withProvinceId + ",px:[";
        assertTrue(!content.contains(marker),
            label + " was exported as a fabricated connection line");
    }

    private static BufferedImage createSyntheticLocationsImage() {
        int width = 64;
        int height = 36;
        BufferedImage image =
            new BufferedImage(width, height, BufferedImage.TYPE_INT_RGB);

        for (int y = 0; y < height; y++) {
            int sharedBoundary =
                33 + (int) Math.round(5.0 * Math.sin(y * 0.45));
            for (int x = 0; x < width; x++) {
                image.setRGB(x, y, x < sharedBoundary ? FOREST_RGB : SEA_RGB);
            }
        }

        fillRect(image, 7, 8, 24, 28, LAKE_RGB);
        fillRect(image, 12, 14, 18, 22, FOREST_RGB);
        fillRect(image, 45, 11, 55, 24, MOUNTAIN_RGB);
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
        Set<Integer> forestRegions = new HashSet<>();
        boolean seaFound = false;
        boolean lakeFound = false;
        boolean mountainFound = false;

        for (PlotObject plot : plots) {
            String key = String.valueOf(plot.getProperty("definitionKey"));
            if ("forest_location".equals(key)) {
                forestRegions.add(
                    (Integer) plot.getProperty("sourceRegionId"));
                assertEquals(PlotType.FOREST, plot.getType(), "forest type");
            } else if ("sea_location".equals(key)) {
                seaFound = true;
                assertEquals(PlotType.WATER, plot.getType(), "sea type");
            } else if ("lake_location".equals(key)) {
                lakeFound = true;
                assertEquals(PlotType.WATER, plot.getType(), "lake type");
            } else if ("mountain_location".equals(key)) {
                mountainFound = true;
                assertEquals(PlotType.MOUNTAIN, plot.getType(), "mountain type");
            }
        }

        assertEquals(2, forestRegions.size(),
            "same-color disconnected forest regions");
        assertTrue(seaFound, "sea metadata");
        assertTrue(lakeFound, "lake metadata");
        assertTrue(mountainFound, "mountain metadata");
        verifyPieceMetadata(plots);
    }

    private static void verifyStrictUnknownColor(
            File definitionsFile,
            File defaultMapFile,
            File templatesFile,
            BufferedImage source,
            File tempDir) throws Exception {
        BufferedImage unknown =
            new BufferedImage(source.getWidth(), source.getHeight(), BufferedImage.TYPE_INT_RGB);
        unknown.getGraphics().drawImage(source, 0, 0, null);
        unknown.setRGB(0, 0, 0x010203);

        File unknownFile = new File(tempDir, "locations-unknown.png");
        unknownFile.deleteOnExit();
        ImageIO.write(unknown, "png", unknownFile);

        ParadoxMapImporter importer = new ParadoxMapImporter();
        importer.loadEU5Definitions(
            definitionsFile, defaultMapFile, templatesFile);
        importer.loadProvinceImage(unknownFile);

        boolean rejected = false;
        try {
            importer.extractProvinces();
        } catch (IllegalStateException ex) {
            rejected = ex.getMessage().contains("#010203");
        }
        assertTrue(rejected, "strict EU5 import must report unknown colors");
    }

    private static void verifyTopology(
            List<PlotObject> plots,
            int width,
            int height,
            String label) {
        List<Polygon> polygons = new ArrayList<>();
        double summedArea = 0.0;
        for (PlotObject plot : plots) {
            assertEquals(0, plot.getHoleCount(),
                label + " retained a hole on plot " + plot.getId());
            Polygon polygon = toPolygon(plot);
            assertTrue(polygon.isValid(), label + " contains invalid polygon");
            polygons.add(polygon);
            summedArea += polygon.getArea();
        }

        for (int i = 0; i < polygons.size(); i++) {
            for (int j = i + 1; j < polygons.size(); j++) {
                double overlap =
                    polygons.get(i).intersection(polygons.get(j)).getArea();
                assertNear(0.0, overlap, label + " overlap " + i + "/" + j);
            }
        }

        Geometry union = UnaryUnionOp.union(polygons);
        double expectedArea = (double) width * height;
        assertNear(expectedArea, summedArea, label + " summed area");
        assertNear(expectedArea, union.getArea(), label + " union area");
        verifyPieceMetadata(plots);
    }

    private static void verifyPieceMetadata(
            List<PlotObject> plots) {
        Map<Integer, List<PlotObject>> piecesByRegion =
            new java.util.HashMap<>();
        Map<Integer, Set<Integer>> regionsByProvince =
            new java.util.HashMap<>();
        for (PlotObject plot : plots) {
            Object provinceValue = plot.getProperty("provinceId");
            Object regionValue = plot.getProperty("sourceRegionId");
            assertTrue(provinceValue instanceof Integer,
                "plot is missing provinceId metadata");
            assertTrue(regionValue instanceof Integer,
                "plot is missing sourceRegionId metadata");
            int provinceId = (Integer) provinceValue;
            int sourceRegionId = (Integer) regionValue;
            piecesByRegion.computeIfAbsent(
                sourceRegionId, key -> new ArrayList<>()).add(plot);
            regionsByProvince.computeIfAbsent(
                provinceId, key -> new HashSet<>()).add(sourceRegionId);
        }

        for (List<PlotObject> regionPieces :
                piecesByRegion.values()) {
            Set<Integer> indexes = new HashSet<>();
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
                Object index =
                    plot.getProperty("provincePieceIndex");
                assertTrue(index instanceof Integer,
                    "plot is missing provincePieceIndex metadata");
                indexes.add((Integer) index);
            }
            assertEquals(regionPieces.size(), indexes.size(),
                "piece indexes within source region");
        }
    }

    private static Polygon toPolygon(PlotObject plot) {
        LinearRing shell = toLinearRing(plot.getBoundaryPoints());
        List<List<Point2D.Double>> holePoints = plot.getHoleBoundaryPoints();
        LinearRing[] holes = new LinearRing[holePoints.size()];
        for (int i = 0; i < holes.length; i++) {
            holes[i] = toLinearRing(holePoints.get(i));
        }
        return GEOMETRY_FACTORY.createPolygon(shell, holes);
    }

    private static LinearRing toLinearRing(List<Point2D.Double> points) {
        Coordinate[] coordinates = new Coordinate[points.size() + 1];
        for (int i = 0; i < points.size(); i++) {
            Point2D.Double point = points.get(i);
            coordinates[i] = new Coordinate(point.x, point.y);
        }
        coordinates[points.size()] = new Coordinate(coordinates[0]);
        return GEOMETRY_FACTORY.createLinearRing(coordinates);
    }

    private static long countPoints(List<PlotObject> plots) {
        long count = 0;
        for (PlotObject plot : plots) {
            count += plot.getBoundaryPoints().size();
            for (List<Point2D.Double> hole : plot.getHoleBoundaryPoints()) {
                count += hole.size();
            }
        }
        return count;
    }

    private static void assertDefinition(
            ProvinceDefinition definition,
            int expectedId,
            String expectedKey,
            String expectedTerrain) {
        assertTrue(definition != null, "missing definition " + expectedKey);
        assertEquals(expectedId, definition.getProvinceId(), expectedKey + " id");
        assertEquals(expectedKey, definition.getDefinitionKey(), expectedKey + " key");
        assertEquals(expectedKey, definition.getName(), expectedKey + " name");
        assertEquals(expectedTerrain, definition.getTerrainType(), expectedKey + " terrain");
    }

    private static File writeFile(File directory, String name, String content)
            throws IOException {
        File file = new File(directory, name);
        Files.writeString(file.toPath(), content, StandardCharsets.UTF_8);
        file.deleteOnExit();
        return file;
    }

    private static File writeBomFile(
            File directory,
            String name,
            Charset charset,
            byte[] bom,
            String content) throws IOException {
        File file = new File(directory, name);
        byte[] encoded = content.getBytes(charset);
        byte[] bytes = new byte[bom.length + encoded.length];
        System.arraycopy(bom, 0, bytes, 0, bom.length);
        System.arraycopy(encoded, 0, bytes, bom.length, encoded.length);
        Files.write(file.toPath(), bytes);
        file.deleteOnExit();
        return file;
    }

    private static void assertNear(double expected, double actual, String label) {
        if (Math.abs(expected - actual) > EPSILON) {
            throw new AssertionError(
                label + ": expected=" + expected + ", actual=" + actual);
        }
    }

    private static void assertEquals(Object expected, Object actual, String label) {
        if (expected == null ? actual != null : !expected.equals(actual)) {
            throw new AssertionError(
                label + ": expected=" + expected + ", actual=" + actual);
        }
    }

    private static void assertTrue(boolean condition, String label) {
        if (!condition) {
            throw new AssertionError(label);
        }
    }
}
