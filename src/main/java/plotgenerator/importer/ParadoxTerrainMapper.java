package plotgenerator.importer;

import java.util.LinkedHashSet;
import java.util.Locale;
import java.util.Set;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

import plotgenerator.core.PlotType;

/**
 * Normalizes terrain metadata shared by Paradox map import modes.
 *
 * <p>EU5 stores topography, vegetation and climate independently. Topography
 * is authoritative when it describes relief; vegetation and climate are only
 * used when topography is flat or otherwise non-specific.</p>
 */
public final class ParadoxTerrainMapper {

    private static final Pattern IDENTIFIER_PATTERN =
        Pattern.compile("[A-Za-z0-9_-]+");

    private ParadoxTerrainMapper() {
    }

    public static String mapEU5Terrain(
            String topography,
            String vegetation,
            String climate,
            String fallbackTerrain) {
        String topographyKey = normalizeIdentifier(topography);
        String topographyTerrain = mapEU5Topography(topographyKey);
        if (!topographyTerrain.isEmpty()) {
            return topographyTerrain;
        }

        String vegetationTerrain =
            mapEU5Vegetation(normalizeIdentifier(vegetation));
        if (!vegetationTerrain.isEmpty()) {
            return vegetationTerrain;
        }

        String fallback = canonicalize(fallbackTerrain);
        if (!fallback.isEmpty()) {
            return fallback;
        }

        String climateTerrain =
            mapEU5Climate(normalizeIdentifier(climate));
        if (!climateTerrain.isEmpty()) {
            return climateTerrain;
        }

        if ("flatland_wasteland".equals(topographyKey)) {
            return "drylands";
        }
        if ("flatland".equals(topographyKey)
                || "atoll".equals(topographyKey)) {
            return "plains";
        }
        return "";
    }

    public static String describeEU5Terrain(
            String topography,
            String vegetation,
            String climate,
            String fallbackTerrain) {
        StringBuilder result = new StringBuilder();
        appendField(result, "topography", topography);
        appendField(result, "vegetation", vegetation);
        appendField(result, "climate", climate);
        appendField(result, "terrain", fallbackTerrain);
        return result.toString();
    }

    public static String canonicalize(String value) {
        if (value == null || value.trim().isEmpty()) return "";

        String exact = canonicalIdentifier(normalizeIdentifier(value));
        if (!exact.isEmpty()) return exact;

        Set<String> identifiers = new LinkedHashSet<>();
        Matcher matcher = IDENTIFIER_PATTERN.matcher(value);
        while (matcher.find()) {
            identifiers.add(normalizeIdentifier(matcher.group()));
        }

        String[] priority = {
            "mountains",
            "hills",
            "wetland",
            "jungle",
            "taiga",
            "forest",
            "semidesert",
            "desert",
            "steppe",
            "savanna",
            "tundra",
            "drylands",
            "plains"
        };
        for (String canonical : priority) {
            for (String identifier : identifiers) {
                if (canonical.equals(canonicalIdentifier(identifier))) {
                    return canonical;
                }
            }
        }
        return "";
    }

    public static PlotType toPlotType(
            String terrainType, String sourceTerrainType) {
        String terrain = canonicalize(terrainType);
        if (terrain.isEmpty()) {
            terrain = canonicalize(sourceTerrainType);
        }

        if ("forest".equals(terrain)
                || "jungle".equals(terrain)
                || "taiga".equals(terrain)) {
            return PlotType.FOREST;
        }
        if ("tundra".equals(terrain)) {
            return PlotType.GLACIER;
        }
        if ("mountains".equals(terrain)
                || "hills".equals(terrain)) {
            return PlotType.MOUNTAIN;
        }
        if ("desert".equals(terrain)
                || "semidesert".equals(terrain)
                || "steppe".equals(terrain)
                || "drylands".equals(terrain)) {
            return PlotType.DESERT;
        }
        return PlotType.LAND;
    }

    public static int toAoHTerrainIndex(
            String terrainType, String sourceTerrainType) {
        String terrain = canonicalize(terrainType);
        if (terrain.isEmpty()) {
            terrain = canonicalize(sourceTerrainType);
        }

        if ("jungle".equals(terrain)) return 2;
        if ("drylands".equals(terrain)) return 3;
        if ("hills".equals(terrain)) return 4;
        if ("forest".equals(terrain)) return 5;
        if ("semidesert".equals(terrain)) return 6;
        if ("wetland".equals(terrain)) return 7;
        if ("desert".equals(terrain)) return 8;
        if ("steppe".equals(terrain)) return 9;
        if ("savanna".equals(terrain)) return 10;
        if ("tundra".equals(terrain)) return 11;
        if ("taiga".equals(terrain)) return 12;
        if ("mountains".equals(terrain)) return 13;
        return 1;
    }

    private static String mapEU5Topography(String value) {
        if ("mountains".equals(value)
                || "mountain_wasteland".equals(value)) {
            return "mountains";
        }
        if ("hills".equals(value)
                || "hills_wasteland".equals(value)
                || "plateau".equals(value)
                || "plateau_wasteland".equals(value)
                || "mesa_wasteland".equals(value)) {
            return "hills";
        }
        if ("wetlands".equals(value)
                || "wetlands_wasteland".equals(value)) {
            return "wetland";
        }
        if ("dune_wasteland".equals(value)
                || "salt_pans".equals(value)) {
            return "desert";
        }
        if ("coastal_ocean".equals(value)
                || "deep_ocean".equals(value)
                || "inland_sea".equals(value)
                || "narrows".equals(value)
                || "ocean".equals(value)
                || "ocean_wasteland".equals(value)) {
            return "sea";
        }
        if ("high_lakes".equals(value)
                || "lakes".equals(value)) {
            return "lake";
        }
        return "";
    }

    private static String mapEU5Vegetation(String value) {
        if ("jungle".equals(value)) return "jungle";
        if ("forest".equals(value) || "woods".equals(value)) {
            return "forest";
        }
        if ("desert".equals(value)) return "desert";
        if ("sparse".equals(value)) return "drylands";
        if ("farmland".equals(value)
                || "grasslands".equals(value)) {
            return "plains";
        }
        return "";
    }

    private static String mapEU5Climate(String value) {
        if ("arctic".equals(value)) return "tundra";
        if ("arid".equals(value) || "cold_arid".equals(value)) {
            return "drylands";
        }
        if ("tropical".equals(value)) return "jungle";
        if ("continental".equals(value)
                || "mediterranean".equals(value)
                || "oceanic".equals(value)
                || "subtropical".equals(value)) {
            return "plains";
        }
        return "";
    }

    private static String canonicalIdentifier(String value) {
        if (value.isEmpty()) return "";
        if ("mountain".equals(value)
                || "mountains".equals(value)
                || "alpine".equals(value)
                || "impassable_mountain".equals(value)
                || "mountain_wasteland".equals(value)) {
            return "mountains";
        }
        if ("hill".equals(value)
                || "hills".equals(value)
                || "highland".equals(value)
                || "highlands".equals(value)
                || "plateau".equals(value)
                || "plateau_wasteland".equals(value)
                || "mesa".equals(value)
                || "mesa_wasteland".equals(value)) {
            return "hills";
        }
        if ("jungle".equals(value)
                || "rainforest".equals(value)
                || "tropical_forest".equals(value)) {
            return "jungle";
        }
        if ("taiga".equals(value) || "boreal".equals(value)) {
            return "taiga";
        }
        if ("forest".equals(value)
                || "woods".equals(value)
                || "woodland".equals(value)) {
            return "forest";
        }
        if ("marsh".equals(value)
                || "wetland".equals(value)
                || "wetlands".equals(value)
                || "wetlands_wasteland".equals(value)
                || "swamp".equals(value)) {
            return "wetland";
        }
        if ("semidesert".equals(value)
                || "semi_desert".equals(value)) {
            return "semidesert";
        }
        if ("desert".equals(value)
                || "dune".equals(value)
                || "dunes".equals(value)
                || "dune_wasteland".equals(value)
                || "salt_pan".equals(value)
                || "salt_pans".equals(value)) {
            return "desert";
        }
        if ("steppe".equals(value) || "steppes".equals(value)) {
            return "steppe";
        }
        if ("savanna".equals(value) || "savannah".equals(value)) {
            return "savanna";
        }
        if ("tundra".equals(value)
                || "snow".equals(value)
                || "arctic".equals(value)
                || "polar".equals(value)
                || "frigid".equals(value)
                || "glacier".equals(value)
                || "glacial".equals(value)
                || "ice".equals(value)) {
            return "tundra";
        }
        if ("dryland".equals(value)
                || "drylands".equals(value)
                || "sparse".equals(value)
                || "arid".equals(value)
                || "cold_arid".equals(value)) {
            return "drylands";
        }
        if ("farmland".equals(value)
                || "plain".equals(value)
                || "plains".equals(value)
                || "grassland".equals(value)
                || "grasslands".equals(value)
                || "flatland".equals(value)) {
            return "plains";
        }
        if ("sea".equals(value)
                || "ocean".equals(value)
                || "coastal_ocean".equals(value)
                || "deep_ocean".equals(value)
                || "inland_sea".equals(value)
                || "narrows".equals(value)
                || "ocean_wasteland".equals(value)) {
            return "sea";
        }
        if ("lake".equals(value)
                || "lakes".equals(value)
                || "high_lakes".equals(value)) {
            return "lake";
        }
        return "";
    }

    private static String normalizeIdentifier(String value) {
        return value == null
            ? ""
            : value.trim()
                .toLowerCase(Locale.ROOT)
                .replace('-', '_')
                .replace(' ', '_');
    }

    private static void appendField(
            StringBuilder destination, String name, String value) {
        if (value == null || value.trim().isEmpty()) return;
        if (destination.length() > 0) destination.append(' ');
        destination.append(name).append('=').append(value.trim());
    }
}
