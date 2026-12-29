package plotgenerator.importer;

import java.io.File;
import java.io.IOException;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Comparator;
import java.util.HashMap;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * Loads Crusader Kings III province colors and default.map classifications.
 */
public final class CrusaderKings3DefinitionLoader {

    private static final Pattern MAP_GROUP_PATTERN = Pattern.compile(
        "(?is)\\b(sea_zones|river_provinces|lakes|impassable_mountains)"
            + "\\s*=\\s*(LIST|RANGE)?\\s*\\{([^}]*)\\}");
    private static final Pattern INTEGER_PATTERN = Pattern.compile("-?\\d+");
    private static final Pattern LOCALIZATION_PATTERN = Pattern.compile(
        "^\\s*([^\\s:#]+)\\s*:\\s*"
            + "(?:\\d+\\s*)?(\"(?:\\\\.|[^\"\\\\])*\"|[^#]*?)"
            + "(?:\\s+#.*)?\\s*$");
    private static final int MAX_EXPANDED_RANGE = 1_000_000;

    private CrusaderKings3DefinitionLoader() {
    }

    public static Map<Integer, ProvinceDefinition> load(
            File definitionFile,
            File defaultMapFile) throws IOException {
        requireFile(definitionFile, "definition.csv");
        requireFile(defaultMapFile, "default.map");

        ProvinceCategories categories = loadCategories(defaultMapFile);
        List<String> lines = BomAwareTextReader.readLines(definitionFile);
        Map<Integer, ProvinceDefinition> definitions = new LinkedHashMap<>();
        Map<Integer, Integer> provinceByRgb = new HashMap<>();
        Set<Integer> provinceIds = new HashSet<>();
        int comments = 0;
        int skipped = 0;
        int sentinels = 0;

        for (int lineIndex = 0; lineIndex < lines.size(); lineIndex++) {
            String line = lines.get(lineIndex).trim();
            if (line.startsWith("\uFEFF")) {
                line = line.substring(1).trim();
            }
            if (line.isEmpty()) continue;
            if (line.startsWith("#")) {
                comments++;
                continue;
            }

            String[] fields = line.split(";", -1);
            if (fields.length < 4 || !isInteger(fields[0].trim())) {
                skipped++;
                continue;
            }

            int lineNumber = lineIndex + 1;
            int provinceId = parseInteger(
                fields[0], lineNumber, "province id");
            int red = parseColorComponent(fields[1], lineNumber, "red");
            int green = parseColorComponent(fields[2], lineNumber, "green");
            int blue = parseColorComponent(fields[3], lineNumber, "blue");
            if (provinceId == 0) {
                sentinels++;
                continue;
            }
            if (provinceId < 0) {
                throw new IOException(
                    "CK3 definition.csv line " + lineNumber
                        + " has a negative province id: " + provinceId);
            }
            if (!provinceIds.add(provinceId)) {
                throw new IOException(
                    "CK3 definition.csv has duplicate province id "
                        + provinceId + " at line " + lineNumber);
            }

            String sourceName =
                fields.length >= 5 ? fields[4].trim() : "";
            if (sourceName.isEmpty()) {
                sourceName = "Province_" + provinceId;
            }

            boolean lake = categories.lakes.contains(provinceId);
            boolean river = categories.rivers.contains(provinceId);
            boolean sea = categories.seas.contains(provinceId);
            int waterCategoryCount =
                (lake ? 1 : 0) + (river ? 1 : 0) + (sea ? 1 : 0);
            if (waterCategoryCount > 1) {
                throw new IOException(
                    "CK3 default.map assigns province " + provinceId
                        + " to multiple water categories");
            }

            boolean impassable =
                categories.impassableMountains.contains(provinceId);
            String provinceType =
                lake ? "lake" : river ? "river" : sea ? "sea" : "land";
            String terrainType =
                lake ? "lake"
                    : river ? "river"
                    : sea ? "sea"
                    : impassable ? "mountains" : "";
            String sourceTerrainType =
                sourceCategory(lake, river, sea, impassable);

            ProvinceDefinition definition = new ProvinceDefinition(
                provinceId,
                red,
                green,
                blue,
                sourceName,
                provinceType,
                terrainType,
                String.valueOf(provinceId),
                "",
                "",
                sourceTerrainType,
                -1,
                "",
                impassable);

            Integer previousProvince =
                provinceByRgb.put(definition.getRGB(), provinceId);
            if (previousProvince != null
                    && previousProvince.intValue() != provinceId) {
                throw new IOException(String.format(
                    Locale.ROOT,
                    "CK3 definition.csv has duplicate RGB #%06X "
                        + "for provinces %d and %d",
                    definition.getRGB(),
                    previousProvince,
                    provinceId));
            }
            definitions.put(definition.getRGB(), definition);
        }

        if (definitions.isEmpty()) {
            throw new IOException(
                "CK3 definition.csv contains no active province definitions");
        }

        int seaCount = 0;
        int lakeCount = 0;
        int riverCount = 0;
        int impassableCount = 0;
        Set<Integer> knownProvinceIds = new HashSet<>();
        for (ProvinceDefinition definition : definitions.values()) {
            knownProvinceIds.add(definition.getProvinceId());
            if ("lake".equals(definition.getProvinceType())) {
                lakeCount++;
            } else if ("river".equals(definition.getProvinceType())) {
                riverCount++;
            } else if ("sea".equals(definition.getProvinceType())) {
                seaCount++;
            }
            if (definition.isImpassable()) impassableCount++;
        }

        Set<Integer> unknownCategoryIds = categories.allProvinceIds();
        unknownCategoryIds.removeAll(knownProvinceIds);
        System.out.println(
            "[CK3] Loaded definitions: " + definitions.size()
                + ", sea=" + seaCount
                + ", lake=" + lakeCount
                + ", river=" + riverCount
                + ", impassable=" + impassableCount
                + ", comments=" + comments
                + ", sentinels=" + sentinels
                + ", skipped=" + skipped
                + ", unknown category ids=" + unknownCategoryIds.size());
        return definitions;
    }

    public static Map<Integer, ProvinceDefinition> applyLocalizedNames(
            Map<Integer, ProvinceDefinition> definitions,
            File ymlSource) throws IOException {
        if (definitions == null || definitions.isEmpty()
                || ymlSource == null || !ymlSource.exists()) {
            return definitions;
        }

        List<File> ymlFiles = new ArrayList<>();
        collectFiles(ymlSource, ".yml", ymlFiles);
        ymlFiles.sort(
            Comparator.comparing(
                    File::getAbsolutePath,
                    String.CASE_INSENSITIVE_ORDER)
                .thenComparing(File::getAbsolutePath));

        Map<String, String> localizedNames = new LinkedHashMap<>();
        for (File ymlFile : ymlFiles) {
            for (String rawLine : BomAwareTextReader.readLines(ymlFile)) {
                String line = rawLine;
                if (!line.isEmpty() && line.charAt(0) == '\uFEFF') {
                    line = line.substring(1);
                }
                Matcher matcher = LOCALIZATION_PATTERN.matcher(line);
                if (!matcher.matches()) continue;
                String value = parseYmlScalar(matcher.group(2));
                if (!value.isEmpty()) {
                    localizedNames.putIfAbsent(
                        normalizeLocalizationKey(matcher.group(1)),
                        value);
                }
            }
        }

        Map<Integer, ProvinceDefinition> result = new LinkedHashMap<>();
        int applied = 0;
        for (ProvinceDefinition definition : definitions.values()) {
            String sourceKey =
                normalizeLocalizationKey(definition.getName());
            String localizedName = localizedNames.get(sourceKey);
            if (localizedName == null || localizedName.isEmpty()) {
                localizedName = localizedNames.get("b_" + sourceKey);
            }
            String name = definition.getName();
            if (localizedName != null && !localizedName.isEmpty()) {
                name = localizedName;
                applied++;
            }
            result.put(definition.getRGB(), new ProvinceDefinition(
                definition.getProvinceId(),
                definition.getRed(),
                definition.getGreen(),
                definition.getBlue(),
                name,
                definition.getProvinceType(),
                definition.getTerrainType(),
                definition.getDefinitionKey(),
                definition.getContinentName(),
                definition.getRegionName(),
                definition.getSourceTerrainType(),
                definition.getSourceStateId(),
                definition.getSourceStateKey(),
                definition.isImpassable()));
        }

        System.out.println(
            "[CK3 YML] Loaded " + localizedNames.size()
                + " localization entries from " + ymlFiles.size()
                + " file(s), applied=" + applied);
        return result;
    }

    private static ProvinceCategories loadCategories(File defaultMapFile)
            throws IOException {
        String content = stripComments(BomAwareTextReader.read(defaultMapFile));
        ProvinceCategories result = new ProvinceCategories();
        Matcher groupMatcher = MAP_GROUP_PATTERN.matcher(content);
        int groupCount = 0;

        while (groupMatcher.find()) {
            groupCount++;
            String group =
                groupMatcher.group(1).toLowerCase(Locale.ROOT);
            String mode = groupMatcher.group(2);
            List<Integer> values = parseIntegers(groupMatcher.group(3));
            Set<Integer> destination = result.forGroup(group);

            if (mode != null
                    && "RANGE".equals(mode.toUpperCase(Locale.ROOT))) {
                if ((values.size() & 1) != 0) {
                    throw new IOException(
                        "CK3 default.map has an incomplete RANGE for "
                            + group + ": " + groupMatcher.group());
                }
                for (int i = 0; i < values.size(); i += 2) {
                    addRange(
                        destination, values.get(i), values.get(i + 1), group);
                }
            } else {
                destination.addAll(values);
            }
        }

        if (groupCount == 0) {
            throw new IOException(
                "CK3 default.map contains no sea_zones, river_provinces, "
                    + "lakes or impassable_mountains groups");
        }
        return result;
    }

    private static String sourceCategory(
            boolean lake,
            boolean river,
            boolean sea,
            boolean impassable) {
        String category =
            lake ? "lakes"
                : river ? "river_provinces"
                : sea ? "sea_zones" : "";
        if (!impassable) return category;
        return category.isEmpty()
            ? "impassable_mountains"
            : category + " impassable_mountains";
    }

    private static void addRange(
            Set<Integer> destination,
            int first,
            int second,
            String group) throws IOException {
        int start = Math.min(first, second);
        int end = Math.max(first, second);
        long length = (long) end - start + 1L;
        if (length > MAX_EXPANDED_RANGE) {
            throw new IOException(
                "CK3 default.map " + group
                    + " RANGE is too large: " + first + " " + second);
        }
        for (int value = start; value <= end; value++) {
            destination.add(value);
        }
    }

    private static List<Integer> parseIntegers(String value)
            throws IOException {
        List<Integer> result = new ArrayList<>();
        Matcher matcher = INTEGER_PATTERN.matcher(value);
        while (matcher.find()) {
            try {
                result.add(Integer.parseInt(matcher.group()));
            } catch (NumberFormatException ex) {
                throw new IOException(
                    "CK3 default.map contains an invalid province id: "
                        + matcher.group(),
                    ex);
            }
        }
        return result;
    }

    private static void collectFiles(
            File source,
            String suffix,
            List<File> destination) {
        if (source == null || !source.exists()) return;
        if (source.isFile()) {
            if (source.getName().toLowerCase(Locale.ROOT)
                    .endsWith(suffix)) {
                destination.add(source);
            }
            return;
        }
        File[] children = source.listFiles();
        if (children == null) return;
        Arrays.sort(
            children,
            Comparator.comparing(
                    File::getName,
                    String.CASE_INSENSITIVE_ORDER)
                .thenComparing(File::getName));
        for (File child : children) {
            collectFiles(child, suffix, destination);
        }
    }

    private static String parseYmlScalar(String rawValue) {
        String value = rawValue == null ? "" : rawValue.trim();
        if (value.length() < 2
                || value.charAt(0) != '"'
                || value.charAt(value.length() - 1) != '"') {
            return value;
        }

        StringBuilder decoded = new StringBuilder(value.length() - 2);
        for (int i = 1; i < value.length() - 1; i++) {
            char ch = value.charAt(i);
            if (ch != '\\' || i + 1 >= value.length() - 1) {
                decoded.append(ch);
                continue;
            }
            char escaped = value.charAt(++i);
            if (escaped == '"' || escaped == '\\') {
                decoded.append(escaped);
            } else if (escaped == 'n') {
                decoded.append('\n');
            } else if (escaped == 'r') {
                decoded.append('\r');
            } else if (escaped == 't') {
                decoded.append('\t');
            } else {
                decoded.append('\\').append(escaped);
            }
        }
        return decoded.toString().trim();
    }

    private static String normalizeLocalizationKey(String value) {
        return value == null
            ? ""
            : value.trim().toLowerCase(Locale.ROOT);
    }

    private static String stripComments(String content) {
        return content.replaceAll("(?m)#.*$", "");
    }

    private static int parseInteger(
            String value,
            int lineNumber,
            String field) throws IOException {
        try {
            return Integer.parseInt(value.trim());
        } catch (NumberFormatException ex) {
            throw new IOException(
                "CK3 definition.csv line " + lineNumber
                    + " has an invalid " + field + ": " + value,
                ex);
        }
    }

    private static int parseColorComponent(
            String value,
            int lineNumber,
            String field) throws IOException {
        int component = parseInteger(value, lineNumber, field);
        if (component < 0 || component > 255) {
            throw new IOException(
                "CK3 definition.csv line " + lineNumber
                    + " has an out-of-range " + field + ": " + component);
        }
        return component;
    }

    private static boolean isInteger(String value) {
        if (value == null || value.isEmpty()) return false;
        int start = value.charAt(0) == '-' ? 1 : 0;
        if (start == value.length()) return false;
        for (int i = start; i < value.length(); i++) {
            if (!Character.isDigit(value.charAt(i))) return false;
        }
        return true;
    }

    private static void requireFile(File file, String label)
            throws IOException {
        if (file == null || !file.isFile()) {
            throw new IOException(
                "CK3 " + label + " does not exist: "
                    + (file == null ? "null" : file.getPath()));
        }
    }

    private static final class ProvinceCategories {
        private final Set<Integer> seas = new LinkedHashSet<>();
        private final Set<Integer> rivers = new LinkedHashSet<>();
        private final Set<Integer> lakes = new LinkedHashSet<>();
        private final Set<Integer> impassableMountains =
            new LinkedHashSet<>();

        private Set<Integer> forGroup(String group) throws IOException {
            if ("sea_zones".equals(group)) return seas;
            if ("river_provinces".equals(group)) return rivers;
            if ("lakes".equals(group)) return lakes;
            if ("impassable_mountains".equals(group)) {
                return impassableMountains;
            }
            throw new IOException(
                "Unsupported CK3 default.map group: " + group);
        }

        private Set<Integer> allProvinceIds() {
            Set<Integer> result = new HashSet<>();
            result.addAll(seas);
            result.addAll(rivers);
            result.addAll(lakes);
            result.addAll(impassableMountains);
            return result;
        }
    }
}
