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
 * Loads Victoria 3 province colors, terrain, sea/lake categories and states.
 */
public final class Victoria3DefinitionLoader {

    private static final Pattern TERRAIN_PATTERN = Pattern.compile(
        "(?i)^\\s*(x[0-9a-f]{1,6})\\s*=\\s*\"?([A-Za-z0-9_.-]+)\"?\\s*$");
    private static final Pattern STATE_BLOCK_PATTERN = Pattern.compile(
        "(?i)\\b(STATE_[A-Za-z0-9_]+)\\s*=\\s*\\{");
    private static final Pattern STATE_ID_PATTERN = Pattern.compile(
        "(?i)\\bid\\s*=\\s*(-?\\d+)");
    private static final Pattern COLOR_KEY_PATTERN = Pattern.compile(
        "(?i)\\bx([0-9a-f]{1,6})\\b");
    private static final Pattern STATE_LOCALIZATION_PATTERN = Pattern.compile(
        "^\\s*(STATE_[A-Za-z0-9_]+)\\s*:\\s*"
            + "(?:\\d+\\s*)?(\"(?:\\\\.|[^\"\\\\])*\"|[^#]*?)"
            + "(?:\\s+#.*)?\\s*$");

    private Victoria3DefinitionLoader() {
    }

    public static Map<Integer, ProvinceDefinition> load(
            File provinceTerrainsFile,
            File defaultMapFile,
            File stateRegionsDirectory) throws IOException {
        requireFile(provinceTerrainsFile, "province_terrains.txt");
        requireFile(defaultMapFile, "default.map");
        if (stateRegionsDirectory == null
                || !stateRegionsDirectory.isDirectory()) {
            throw new IOException(
                "Victoria 3缺少state_regions目录: "
                    + pathOf(stateRegionsDirectory));
        }

        LinkedHashMap<String, TerrainDefinition> terrains =
            parseProvinceTerrains(provinceTerrainsFile);
        ProvinceCategories categories = parseCategories(defaultMapFile);
        StateCatalog states = parseStateRegions(stateRegionsDirectory);

        Map<Integer, ProvinceDefinition> result = new LinkedHashMap<>();
        int seaCount = 0;
        int lakeCount = 0;
        int stateCount = 0;
        int impassableCount = 0;
        int id = 1;

        for (TerrainDefinition terrainDefinition : terrains.values()) {
            String key = terrainDefinition.definitionKey;
            String provinceType =
                categories.lakes.contains(key)
                    ? "lake"
                    : categories.seas.contains(key) ? "sea" : "land";
            StateInfo state = states.byProvince.get(key);
            boolean impassable =
                state != null && state.impassableProvinces.contains(key);
            String stateKey = state == null ? "" : state.key;
            int stateId = state == null ? -1 : state.id;
            String regionName = stateKey;
            String name = stateKey.isEmpty() ? key : stateKey;

            String terrain = ParadoxTerrainMapper.canonicalize(
                terrainDefinition.terrain);
            if (terrain.isEmpty()) {
                terrain = terrainDefinition.terrain;
            }
            StringBuilder sourceTerrain = new StringBuilder(
                "terrain=" + terrainDefinition.terrain);
            if (!stateKey.isEmpty()) {
                sourceTerrain.append(" state=").append(stateKey);
            }
            if (impassable) {
                sourceTerrain.append(" impassable");
            }

            int rgb = terrainDefinition.rgb;
            ProvinceDefinition definition = new ProvinceDefinition(
                id++,
                (rgb >> 16) & 0xFF,
                (rgb >> 8) & 0xFF,
                rgb & 0xFF,
                name,
                provinceType,
                terrain,
                key,
                "",
                regionName,
                sourceTerrain.toString(),
                stateId,
                stateKey,
                impassable);
            result.put(rgb, definition);

            if ("lake".equals(provinceType)) {
                lakeCount++;
            } else if ("sea".equals(provinceType)) {
                seaCount++;
            }
            if (state != null) stateCount++;
            if (impassable) impassableCount++;
        }

        int unknownCategoryCount = countUnknown(
            terrains.keySet(), categories.seas, categories.lakes);
        int unknownStateProvinceCount =
            countUnknown(terrains.keySet(), states.byProvince.keySet());
        System.out.println(
            "[Victoria 3] Loaded definitions: " + result.size()
                + ", sea=" + seaCount
                + ", lake=" + lakeCount
                + ", state metadata=" + stateCount
                + ", impassable=" + impassableCount
                + ", states=" + states.statesByKey.size()
                + ", unknown category keys=" + unknownCategoryCount
                + ", unknown state keys=" + unknownStateProvinceCount);
        return result;
    }

    public static Map<Integer, ProvinceDefinition> applyLocalizedStateNames(
            Map<Integer, ProvinceDefinition> definitions,
            File ymlSource) throws IOException {
        if (definitions == null || definitions.isEmpty()
                || ymlSource == null || !ymlSource.exists()) {
            return definitions;
        }

        Map<String, String> localizedNames =
            loadLocalizedStateNames(ymlSource);
        Map<Integer, ProvinceDefinition> result = new LinkedHashMap<>();
        int applied = 0;
        for (ProvinceDefinition definition : definitions.values()) {
            String localizedName = localizedNames.get(
                definition.getSourceStateKey().toUpperCase(Locale.ROOT));
            String name = definition.getName();
            String regionName = definition.getRegionName();
            if (localizedName != null && !localizedName.isEmpty()) {
                name = localizedName;
                regionName = localizedName;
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
                regionName,
                definition.getSourceTerrainType(),
                definition.getSourceStateId(),
                definition.getSourceStateKey(),
                definition.isImpassable()));
        }

        System.out.println(
            "[Victoria 3 YML] Loaded " + localizedNames.size()
                + " state names, applied=" + applied);
        return result;
    }

    public static String normalizeDefinitionKey(String value)
            throws IOException {
        if (value == null) return "";
        String trimmed = value.trim();
        Matcher matcher = COLOR_KEY_PATTERN.matcher(trimmed);
        if (!matcher.matches()) {
            throw new IOException(
                "Victoria 3颜色key无效: " + value);
        }
        int rgb;
        try {
            rgb = Integer.parseInt(matcher.group(1), 16);
        } catch (NumberFormatException ex) {
            throw new IOException(
                "Victoria 3颜色key无效: " + value, ex);
        }
        return String.format(Locale.ROOT, "x%06X", rgb);
    }

    private static LinkedHashMap<String, TerrainDefinition>
            parseProvinceTerrains(File file) throws IOException {
        LinkedHashMap<String, TerrainDefinition> result =
            new LinkedHashMap<>();
        Map<Integer, String> keyByRgb = new HashMap<>();
        List<String> lines = BomAwareTextReader.readLines(file);
        int skipped = 0;

        for (int lineIndex = 0; lineIndex < lines.size(); lineIndex++) {
            String line = stripComment(lines.get(lineIndex)).trim();
            if (line.startsWith("\uFEFF")) {
                line = line.substring(1).trim();
            }
            if (line.isEmpty()) continue;

            Matcher matcher = TERRAIN_PATTERN.matcher(line);
            if (!matcher.matches()) {
                skipped++;
                continue;
            }
            String key = normalizeDefinitionKey(matcher.group(1));
            int rgb = rgbFromKey(key);
            String terrain =
                matcher.group(2).trim().toLowerCase(Locale.ROOT);

            TerrainDefinition previous = result.putIfAbsent(
                key, new TerrainDefinition(key, rgb, terrain));
            if (previous != null
                    && (!previous.terrain.equals(terrain)
                        || previous.rgb != rgb)) {
                throw new IOException(
                    "Victoria 3 province_terrains.txt重复定义 "
                        + key + "，第 " + (lineIndex + 1) + " 行");
            }
            String previousKey = keyByRgb.putIfAbsent(rgb, key);
            if (previousKey != null && !previousKey.equals(key)) {
                throw new IOException(String.format(
                    Locale.ROOT,
                    "Victoria 3颜色重复: %s 与 %s 都使用 #%06X",
                    previousKey,
                    key,
                    rgb));
            }
        }

        if (result.isEmpty()) {
            throw new IOException(
                "Victoria 3 province_terrains.txt中没有识别到颜色定义");
        }
        if (skipped > 0) {
            System.out.println(
                "[Victoria 3] province_terrains.txt ignored lines="
                    + skipped);
        }
        return result;
    }

    private static ProvinceCategories parseCategories(File file)
            throws IOException {
        String content = BomAwareTextReader.read(file);
        ProvinceCategories result = new ProvinceCategories();
        result.seas.addAll(
            extractColorKeys(extractNamedBlock(content, "sea_starts")));
        result.lakes.addAll(
            extractColorKeys(extractNamedBlock(content, "lakes")));
        if (result.seas.isEmpty() && result.lakes.isEmpty()) {
            throw new IOException(
                "Victoria 3 default.map中没有sea_starts或lakes颜色");
        }
        return result;
    }

    private static StateCatalog parseStateRegions(File directory)
            throws IOException {
        List<File> files = new ArrayList<>();
        collectFiles(directory, ".txt", files);
        files.sort(
            Comparator.comparing(
                    File::getAbsolutePath,
                    String.CASE_INSENSITIVE_ORDER)
                .thenComparing(File::getAbsolutePath));
        if (files.isEmpty()) {
            throw new IOException(
                "Victoria 3 state_regions目录中没有TXT文件");
        }

        StateCatalog result = new StateCatalog();
        for (File file : files) {
            parseStateFile(file, result);
        }
        if (result.statesByKey.isEmpty()) {
            throw new IOException(
                "Victoria 3 state_regions中没有识别到STATE_*定义");
        }
        return result;
    }

    private static void parseStateFile(
            File file, StateCatalog destination) throws IOException {
        String content = BomAwareTextReader.read(file);
        Matcher matcher = STATE_BLOCK_PATTERN.matcher(content);
        int searchStart = 0;
        while (matcher.find(searchStart)) {
            String stateKey =
                matcher.group(1).toUpperCase(Locale.ROOT);
            int openBrace = content.indexOf('{', matcher.start());
            int closeBrace = findMatchingBrace(content, openBrace);
            if (closeBrace < 0) {
                throw new IOException(
                    "Victoria 3州定义缺少右花括号: "
                        + file.getName() + " / " + stateKey);
            }

            String block = content.substring(openBrace + 1, closeBrace);
            Matcher idMatcher = STATE_ID_PATTERN.matcher(block);
            int stateId = -1;
            if (idMatcher.find()) {
                try {
                    stateId = Integer.parseInt(idMatcher.group(1));
                } catch (NumberFormatException ex) {
                    throw new IOException(
                        "Victoria 3州ID无效: "
                            + file.getName() + " / " + stateKey,
                        ex);
                }
            }

            Set<String> provinces = extractColorKeys(
                extractNamedBlock(block, "provinces"));
            Set<String> impassable = extractColorKeys(
                extractNamedBlock(block, "impassable"));
            StateInfo state = new StateInfo(
                stateKey, stateId, provinces, impassable);
            StateInfo previousState =
                destination.statesByKey.putIfAbsent(stateKey, state);
            if (previousState != null) {
                throw new IOException(
                    "Victoria 3州定义重复: " + stateKey);
            }
            for (String province : provinces) {
                StateInfo previous =
                    destination.byProvince.putIfAbsent(province, state);
                if (previous != null && previous != state) {
                    throw new IOException(
                        "Victoria 3颜色 " + province
                            + " 同时属于 " + previous.key
                            + " 与 " + stateKey);
                }
            }
            searchStart = closeBrace + 1;
        }
    }

    private static Map<String, String> loadLocalizedStateNames(
            File source) throws IOException {
        List<File> files = new ArrayList<>();
        if (source.isFile()) {
            files.add(source);
        } else {
            collectFiles(source, ".yml", files);
        }
        files.sort(
            Comparator.comparing(
                    File::getAbsolutePath,
                    String.CASE_INSENSITIVE_ORDER)
                .thenComparing(File::getAbsolutePath));

        Map<String, String> result = new LinkedHashMap<>();
        for (File file : files) {
            for (String rawLine : BomAwareTextReader.readLines(file)) {
                String line = rawLine;
                if (!line.isEmpty() && line.charAt(0) == '\uFEFF') {
                    line = line.substring(1);
                }
                Matcher matcher =
                    STATE_LOCALIZATION_PATTERN.matcher(line);
                if (!matcher.matches()) continue;
                String value = parseYmlScalar(matcher.group(2));
                if (!value.isEmpty()) {
                    result.putIfAbsent(
                        matcher.group(1).toUpperCase(Locale.ROOT),
                        value);
                }
            }
        }
        return result;
    }

    private static String extractNamedBlock(
            String content, String fieldName) throws IOException {
        if (content == null || content.isEmpty()) return "";
        Pattern pattern = Pattern.compile(
            "(?i)\\b" + Pattern.quote(fieldName)
                + "\\s*=\\s*\\{");
        Matcher matcher = pattern.matcher(content);
        if (!matcher.find()) return "";
        int openBrace = content.indexOf('{', matcher.start());
        int closeBrace = findMatchingBrace(content, openBrace);
        if (closeBrace < 0) {
            throw new IOException(
                "Victoria 3字段缺少右花括号: " + fieldName);
        }
        return content.substring(openBrace + 1, closeBrace);
    }

    private static int findMatchingBrace(String content, int openBrace) {
        if (openBrace < 0 || openBrace >= content.length()) return -1;
        int depth = 0;
        boolean quoted = false;
        boolean escaped = false;
        boolean comment = false;
        for (int i = openBrace; i < content.length(); i++) {
            char ch = content.charAt(i);
            if (comment) {
                if (ch == '\n' || ch == '\r') comment = false;
                continue;
            }
            if (quoted) {
                if (escaped) {
                    escaped = false;
                } else if (ch == '\\') {
                    escaped = true;
                } else if (ch == '"') {
                    quoted = false;
                }
                continue;
            }
            if (ch == '#') {
                comment = true;
            } else if (ch == '"') {
                quoted = true;
            } else if (ch == '{') {
                depth++;
            } else if (ch == '}') {
                depth--;
                if (depth == 0) return i;
            }
        }
        return -1;
    }

    private static Set<String> extractColorKeys(String content)
            throws IOException {
        Set<String> result = new LinkedHashSet<>();
        Matcher matcher = COLOR_KEY_PATTERN.matcher(
            content == null ? "" : content);
        while (matcher.find()) {
            result.add(normalizeDefinitionKey("x" + matcher.group(1)));
        }
        return result;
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

    private static int countUnknown(
            Set<String> known, Set<String> references) {
        Set<String> unknown = new HashSet<>(references);
        unknown.removeAll(known);
        return unknown.size();
    }

    private static int countUnknown(
            Set<String> known,
            Set<String> firstReferences,
            Set<String> secondReferences) {
        Set<String> allReferences = new HashSet<>();
        allReferences.addAll(firstReferences);
        allReferences.addAll(secondReferences);
        allReferences.removeAll(known);
        return allReferences.size();
    }

    private static int rgbFromKey(String key) {
        return Integer.parseInt(key.substring(1), 16);
    }

    private static void collectFiles(
            File source, String suffix, List<File> destination) {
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

    private static String stripComment(String line) {
        int comment = line.indexOf('#');
        return comment >= 0 ? line.substring(0, comment) : line;
    }

    private static void requireFile(File file, String label)
            throws IOException {
        if (file == null || !file.isFile()) {
            throw new IOException(
                "Victoria 3缺少" + label + ": " + pathOf(file));
        }
    }

    private static String pathOf(File file) {
        return file == null ? "null" : file.getPath();
    }

    private static final class TerrainDefinition {
        private final String definitionKey;
        private final int rgb;
        private final String terrain;

        private TerrainDefinition(
                String definitionKey, int rgb, String terrain) {
            this.definitionKey = definitionKey;
            this.rgb = rgb;
            this.terrain = terrain;
        }
    }

    private static final class ProvinceCategories {
        private final Set<String> seas = new LinkedHashSet<>();
        private final Set<String> lakes = new LinkedHashSet<>();
    }

    private static final class StateCatalog {
        private final Map<String, StateInfo> statesByKey =
            new LinkedHashMap<>();
        private final Map<String, StateInfo> byProvince =
            new HashMap<>();
    }

    private static final class StateInfo {
        private final String key;
        private final int id;
        private final Set<String> provinces;
        private final Set<String> impassableProvinces;

        private StateInfo(
                String key,
                int id,
                Set<String> provinces,
                Set<String> impassableProvinces) {
            this.key = key;
            this.id = id;
            this.provinces = provinces;
            this.impassableProvinces = impassableProvinces;
        }
    }
}
