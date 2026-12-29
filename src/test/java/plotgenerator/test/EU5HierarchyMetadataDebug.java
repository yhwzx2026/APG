package plotgenerator.test;

import java.io.File;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.Locale;
import java.util.Map;

import plotgenerator.importer.ParadoxMapImporter;
import plotgenerator.importer.ProvinceDefinition;

/**
 * Verifies EU5 definitions.txt hierarchy metadata and parent-province YML
 * localization without loading the 16384x8192 province image.
 */
public final class EU5HierarchyMetadataDebug {

    private EU5HierarchyMetadataDebug() {
    }

    public static void main(String[] args) throws Exception {
        if (args.length != 2) {
            throw new IllegalArgumentException(
                "Usage: EU5HierarchyMetadataDebug"
                    + " <map_data-directory> <province-names.yml>");
        }

        File mapData = new File(args[0]).getCanonicalFile();
        File yml = new File(args[1]).getCanonicalFile();
        File namedLocations = requireFile(
            mapData.toPath().resolve(
                "named_locations/00_default.txt"));
        File defaultMap = requireFile(
            mapData.toPath().resolve("default.map"));
        File templates = requireFile(
            mapData.toPath().resolve(
                "location_templates.txt"));
        requireFile(mapData.toPath().resolve("definitions.txt"));
        if (!yml.isFile()) {
            throw new IllegalArgumentException(
                "EU5 localization does not exist: " + yml);
        }

        ParadoxMapImporter importer =
            new ParadoxMapImporter();
        importer.loadEU5Definitions(
            namedLocations, defaultMap, templates);
        importer.loadEU5ProvinceNamesFromYML(yml);

        Map<Integer, ProvinceDefinition> definitions =
            importer.getColorToProvinceMap();
        ProvinceDefinition stockholm =
            findByKey(definitions, "stockholm");
        ProvinceDefinition kvarken =
            findByKey(definitions, "kvarken");

        assertEquals(
            "\u4e4c\u666e\u5170",
            stockholm.getName(),
            "parent province YML was not inherited by Stockholm");
        assertEquals(
            "europe",
            stockholm.getContinentName(),
            "EU5 continent hierarchy was not applied");
        assertEquals(
            "scandinavian_region",
            stockholm.getRegionName(),
            "EU5 region hierarchy was not applied");
        assertEquals(
            "\u6ce2\u7684\u5c3c\u4e9a\u6e7e",
            kvarken.getName(),
            "direct sea-group YML was not inherited by Kvarken");

        int translated = 0;
        int continents = 0;
        int regions = 0;
        int terrains = 0;
        for (ProvinceDefinition definition :
                definitions.values()) {
            if (!definition.getName().equals(
                    definition.getDefinitionKey())) {
                translated++;
            }
            if (!definition.getContinentName().isEmpty()) {
                continents++;
            }
            if (!definition.getRegionName().isEmpty()) {
                regions++;
            }
            if (!definition.getTerrainType().isEmpty()) {
                terrains++;
            }
        }

        assertTrue(translated > 0,
            "real EU5 YML did not translate any location");
        assertTrue(continents > 0,
            "real EU5 hierarchy did not assign continents");
        assertTrue(regions > 0,
            "real EU5 hierarchy did not assign regions");
        assertTrue(terrains > 0,
            "real EU5 templates did not assign terrain");

        System.out.printf(
            Locale.ROOT,
            "[PASS] Real EU5 hierarchy/YML metadata:"
                + " definitions=%d, translated=%d,"
                + " continents=%d, regions=%d, terrains=%d%n",
            definitions.size(),
            translated,
            continents,
            regions,
            terrains);
    }

    private static File requireFile(Path path)
            throws Exception {
        File file = path.toFile().getCanonicalFile();
        if (!file.isFile()) {
            throw new IllegalArgumentException(
                "Required EU5 file is missing: " + file);
        }
        return file;
    }

    private static ProvinceDefinition findByKey(
            Map<Integer, ProvinceDefinition> definitions,
            String key) {
        for (ProvinceDefinition definition :
                definitions.values()) {
            if (key.equals(definition.getDefinitionKey())) {
                return definition;
            }
        }
        throw new AssertionError(
            "EU5 definition key not found: " + key);
    }

    private static void assertEquals(
            String expected,
            String actual,
            String message) {
        if (!expected.equals(actual)) {
            throw new AssertionError(
                message + ": expected=" + expected
                    + ", actual=" + actual);
        }
    }

    private static void assertTrue(
            boolean condition, String message) {
        if (!condition) {
            throw new AssertionError(message);
        }
    }
}
