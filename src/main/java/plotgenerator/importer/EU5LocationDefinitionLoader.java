package plotgenerator.importer;

import java.io.File;
import java.io.IOException;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * Reads the EU5 location definition format.
 *
 * <p>EU5 does not use EU4/HOI4's numeric definition.csv. The authoritative
 * color mapping is written as {@code location_key = RRGGBB} assignments in
 * named_locations/0_default.txt or 00_default.txt. Optional map files add terrain flags, but
 * they are not needed to extract geometry.</p>
 */
public final class EU5LocationDefinitionLoader {

    private static final Pattern COLOR_ASSIGNMENT = Pattern.compile(
        "^\\s*([A-Za-z0-9_.:-]+)\\s*=\\s*(?:0[xX])?+"
            + "([0-9A-Fa-f]{1,6})(?![0-9A-Fa-f]).*$");

    private static final Set<String> SEA_GROUPS = setOf(
        "sea_zones", "sea_zone", "seas", "seas_zones", "ocean", "oceans");
    private static final Set<String> LAKE_GROUPS = setOf("lakes", "lake");
    private static final Set<String> IMPASSABLE_GROUPS = setOf(
        "impassable", "impassable_mountains", "wasteland", "wastelands");
    private static final Set<String> CORRIDOR_GROUPS = setOf(
        "corridors", "corridor");
    private static final Set<String> SEA_TOPOGRAPHIES = setOf(
        "coastal_ocean",
        "deep_ocean",
        "inland_sea",
        "narrows",
        "ocean",
        "ocean_wasteland");
    private static final Set<String> LAKE_TOPOGRAPHIES = setOf(
        "high_lakes", "lakes");
    private static final Set<String> DRY_LAND_TOPOGRAPHIES = setOf(
        "salt_pans");
    private static final Set<String> TERRAIN_FIELDS = setOf(
        "terrain", "terrain_type", "topography", "vegetation", "climate");

    private EU5LocationDefinitionLoader() {
    }

    public static Map<Integer, ProvinceDefinition> load(
            File namedLocationsFile,
            File defaultMapFile,
            File locationTemplatesFile) throws IOException {
        if (namedLocationsFile == null || !namedLocationsFile.isFile()) {
            throw new IOException(
                "EU5缺少 named_locations/0_default.txt 或 00_default.txt，"
                    + "无法建立颜色到地块key的映射");
        }

        LinkedHashMap<Integer, ProvinceDefinition> definitions = parseNamedLocations(
            namedLocationsFile);
        Set<String> knownKeys = new HashSet<>();
        for (ProvinceDefinition definition : definitions.values()) {
            knownKeys.add(definition.getDefinitionKey());
        }

        Map<String, String> terrainByKey = new HashMap<>();
        Map<String, String> sourceTerrainByKey = new HashMap<>();
        Map<String, String> provinceTypeByKey = new HashMap<>();
        if (defaultMapFile != null && defaultMapFile.isFile()) {
            applyDefaultMapFlags(
                readScript(defaultMapFile),
                knownKeys,
                terrainByKey,
                sourceTerrainByKey,
                provinceTypeByKey);
        }
        if (locationTemplatesFile != null && locationTemplatesFile.isFile()) {
            applyTemplateTerrain(
                readScript(locationTemplatesFile),
                knownKeys,
                terrainByKey,
                sourceTerrainByKey,
                provinceTypeByKey);
        }

        Map<Integer, ProvinceDefinition> result = new LinkedHashMap<>();
        for (ProvinceDefinition definition : definitions.values()) {
            String terrain = terrainByKey.get(definition.getDefinitionKey());
            if (terrain == null) terrain = "";
            String provinceType =
                provinceTypeByKey.getOrDefault(
                    definition.getDefinitionKey(), "land");
            String sourceTerrain = sourceTerrainByKey.get(
                definition.getDefinitionKey());
            if (sourceTerrain == null || sourceTerrain.isEmpty()) {
                sourceTerrain = terrain;
            }
            result.put(definition.getRGB(), new ProvinceDefinition(
                definition.getProvinceId(),
                definition.getRed(),
                definition.getGreen(),
                definition.getBlue(),
                definition.getName(),
                provinceType,
                terrain,
                definition.getDefinitionKey(),
                "",
                "",
                sourceTerrain));
        }

        System.out.println(
            "[EU5] 已加载 location 定义: " + result.size()
                + ", default.map=" + (defaultMapFile != null && defaultMapFile.isFile())
                + ", location_templates="
                + (locationTemplatesFile != null && locationTemplatesFile.isFile()));
        return result;
    }

    private static LinkedHashMap<Integer, ProvinceDefinition> parseNamedLocations(
            File file) throws IOException {
        List<String> lines = BomAwareTextReader.readLines(file);
        LinkedHashMap<Integer, ProvinceDefinition> result = new LinkedHashMap<>();
        Map<Integer, String> keyByRgb = new HashMap<>();
        Map<String, Integer> rgbByKey = new HashMap<>();
        int lineNumber = 0;
        int skipped = 0;

        for (String rawLine : lines) {
            lineNumber++;
            String line = stripComment(rawLine);
            if (line.startsWith("\uFEFF")) line = line.substring(1);
            Matcher matcher = COLOR_ASSIGNMENT.matcher(line);
            if (!matcher.matches()) {
                if (!line.trim().isEmpty()
                        && !line.trim().equals("{")
                        && !line.trim().equals("}")) {
                    skipped++;
                }
                continue;
            }

            String key = matcher.group(1);
            int rgb;
            try {
                rgb = Integer.parseInt(matcher.group(2), 16);
            } catch (NumberFormatException ex) {
                throw new IOException(
                    "EU5颜色解析失败，第 " + lineNumber + " 行: " + rawLine, ex);
            }
            String previousKey = keyByRgb.putIfAbsent(rgb, key);
            if (previousKey != null && !previousKey.equals(key)) {
                throw new IOException(String.format(
                    Locale.ROOT,
                    "EU5颜色重复：%s 与 %s 都使用 #%06X",
                    previousKey, key, rgb));
            }
            Integer previousRgb = rgbByKey.putIfAbsent(key, rgb);
            if (previousRgb != null && previousRgb != rgb) {
                throw new IOException(String.format(
                    Locale.ROOT,
                    "EU5地块key重复：%s 同时定义为 #%06X 与 #%06X",
                    key, previousRgb, rgb));
            }
            if (previousRgb != null) {
                continue;
            }

            int id = result.size() + 1;
            result.put(rgb, new ProvinceDefinition(
                id,
                (rgb >> 16) & 0xFF,
                (rgb >> 8) & 0xFF,
                rgb & 0xFF,
                key,
                "",
                key));
        }

        if (result.isEmpty()) {
            throw new IOException(
                "EU5 0_default.txt/00_default.txt 中没有识别到"
                    + "“地块key = 六位十六进制颜色”定义");
        }
        if (skipped > 0) {
            System.out.println(
                "[EU5] 0_default.txt/00_default.txt 忽略非颜色定义行: " + skipped);
        }
        return result;
    }

    private static void applyDefaultMapFlags(
            String content,
            Set<String> knownKeys,
            Map<String, String> terrainByKey,
            Map<String, String> sourceTerrainByKey,
            Map<String, String> provinceTypeByKey) {
        ScriptBlock root = parseScript(content);
        walkGroups(
            root,
            knownKeys,
            terrainByKey,
            sourceTerrainByKey,
            provinceTypeByKey);
    }

    private static void walkGroups(
            ScriptBlock block,
            Set<String> knownKeys,
            Map<String, String> terrainByKey,
            Map<String, String> sourceTerrainByKey,
            Map<String, String> provinceTypeByKey) {
        for (ScriptAssignment assignment : block.assignments) {
            String group = assignment.key.toLowerCase(Locale.ROOT);
            if (assignment.value.block != null) {
                Set<String> references = collectKnownAtoms(
                    assignment.value.block, knownKeys);
                String terrain = terrainForGroup(group);
                String provinceType = provinceTypeForGroup(group);
                if (terrain != null) {
                    for (String key : references) {
                        terrainByKey.putIfAbsent(key, terrain);
                        sourceTerrainByKey.putIfAbsent(
                            key, "default.map=" + terrain);
                    }
                }
                if (provinceType != null) {
                    for (String key : references) {
                        putProvinceType(
                            provinceTypeByKey, key, provinceType);
                    }
                }
                walkGroups(
                    assignment.value.block,
                    knownKeys,
                    terrainByKey,
                    sourceTerrainByKey,
                    provinceTypeByKey);
            }
        }
    }

    private static void applyTemplateTerrain(
            String content,
            Set<String> knownKeys,
            Map<String, String> terrainByKey,
            Map<String, String> sourceTerrainByKey,
            Map<String, String> provinceTypeByKey) {
        ScriptBlock root = parseScript(content);
        walkTemplateBlocks(
            root,
            knownKeys,
            terrainByKey,
            sourceTerrainByKey,
            provinceTypeByKey);
    }

    private static void walkTemplateBlocks(
            ScriptBlock block,
            Set<String> knownKeys,
            Map<String, String> terrainByKey,
            Map<String, String> sourceTerrainByKey,
            Map<String, String> provinceTypeByKey) {
        for (ScriptAssignment assignment : block.assignments) {
            if (assignment.value.block != null) {
                ScriptBlock child = assignment.value.block;
                Set<String> references = collectKnownAtoms(child, knownKeys);
                if (knownKeys.contains(assignment.key)) {
                    references.add(assignment.key);
                }
                TemplateTerrain templateTerrain =
                    findTemplateTerrain(child);
                if (templateTerrain.terrain != null
                        && !references.isEmpty()) {
                    for (String key : references) {
                        putTemplateTerrain(
                            terrainByKey,
                            sourceTerrainByKey,
                            key,
                            templateTerrain.terrain,
                            templateTerrain.sourceTerrain);
                        String fallbackType =
                            provinceTypeForTopography(
                                templateTerrain.topography);
                        if (fallbackType != null) {
                            putTemplateProvinceType(
                                provinceTypeByKey,
                                key,
                                fallbackType);
                        }
                    }
                }
                walkTemplateBlocks(
                    child,
                    knownKeys,
                    terrainByKey,
                    sourceTerrainByKey,
                    provinceTypeByKey);
            }
        }
    }

    private static TemplateTerrain findTemplateTerrain(ScriptBlock block) {
        String fallbackTerrain = null;
        String topography = null;
        String vegetation = null;
        String climate = null;
        for (ScriptAssignment assignment : block.assignments) {
            String key = assignment.key.toLowerCase(Locale.ROOT);
            if (!TERRAIN_FIELDS.contains(key)) continue;
            if (assignment.value.scalar != null
                    && !assignment.value.scalar.isEmpty()) {
                if ("topography".equals(key)) {
                    topography = assignment.value.scalar;
                } else if ("vegetation".equals(key)) {
                    vegetation = assignment.value.scalar;
                } else if ("climate".equals(key)) {
                    climate = assignment.value.scalar;
                } else {
                    fallbackTerrain = assignment.value.scalar;
                }
            }
        }
        String terrain = ParadoxTerrainMapper.mapEU5Terrain(
            topography, vegetation, climate, fallbackTerrain);
        String sourceTerrain = ParadoxTerrainMapper.describeEU5Terrain(
            topography, vegetation, climate, fallbackTerrain);
        return new TemplateTerrain(
            terrain.isEmpty() ? null : terrain,
            sourceTerrain,
            topography == null
                ? null
                : topography.toLowerCase(Locale.ROOT));
    }

    private static Set<String> collectKnownAtoms(
            ScriptBlock block, Set<String> knownKeys) {
        Set<String> result = new HashSet<>();
        for (String atom : block.atoms) {
            if (knownKeys.contains(atom)) result.add(atom);
        }
        for (ScriptAssignment assignment : block.assignments) {
            if (knownKeys.contains(assignment.key)) result.add(assignment.key);
            if (assignment.value.block != null) {
                result.addAll(collectKnownAtoms(assignment.value.block, knownKeys));
            }
            if (assignment.value.scalar != null
                    && knownKeys.contains(assignment.value.scalar)) {
                result.add(assignment.value.scalar);
            }
        }
        return result;
    }

    private static String terrainForGroup(String group) {
        if (SEA_GROUPS.contains(group)) return "sea";
        if (LAKE_GROUPS.contains(group)) return "lake";
        if (IMPASSABLE_GROUPS.contains(group)) return "impassable_mountain";
        if (CORRIDOR_GROUPS.contains(group)) return "corridor";
        return null;
    }

    private static String provinceTypeForGroup(String group) {
        if (SEA_GROUPS.contains(group)) return "sea";
        if (LAKE_GROUPS.contains(group)) return "lake";
        if (IMPASSABLE_GROUPS.contains(group)
                || CORRIDOR_GROUPS.contains(group)) {
            return "land";
        }
        return null;
    }

    private static String provinceTypeForTopography(String topography) {
        if (topography == null) return null;
        if (DRY_LAND_TOPOGRAPHIES.contains(topography)) return "land";
        if (SEA_TOPOGRAPHIES.contains(topography)) return "sea";
        if (LAKE_TOPOGRAPHIES.contains(topography)) return "lake";
        return null;
    }

    private static void putTemplateProvinceType(
            Map<String, String> provinceTypeByKey,
            String key,
            String provinceType) {
        /*
         * EU5's default.map lakes group also contains dry salt pans.
         * A direct salt-pans topography is more specific than that broad
         * group, while water topographies remain fallbacks behind explicit
         * default.map classifications.
         */
        if ("land".equals(provinceType)) {
            provinceTypeByKey.put(key, provinceType);
        } else {
            provinceTypeByKey.putIfAbsent(key, provinceType);
        }
    }

    private static void putProvinceType(
            Map<String, String> provinceTypeByKey,
            String key,
            String provinceType) {
        String previous = provinceTypeByKey.get(key);
        if (previous == null
                || ("land".equals(previous) && !"land".equals(provinceType))) {
            provinceTypeByKey.put(key, provinceType);
        }
    }

    private static void putTemplateTerrain(
            Map<String, String> terrainByKey,
            Map<String, String> sourceTerrainByKey,
            String key,
            String terrain,
            String sourceTerrain) {
        terrainByKey.put(key, terrain);
        if (sourceTerrain != null && !sourceTerrain.isEmpty()) {
            sourceTerrainByKey.put(key, sourceTerrain);
        }
    }

    private static String readScript(File file) throws IOException {
        return BomAwareTextReader.read(file);
    }

    private static String stripComment(String line) {
        int comment = line.indexOf('#');
        return comment >= 0 ? line.substring(0, comment) : line;
    }

    private static Set<String> setOf(String... values) {
        Set<String> result = new HashSet<>();
        for (String value : values) result.add(value);
        return result;
    }

    private static ScriptBlock parseScript(String content) {
        List<String> tokens = tokenize(content);
        ParseCursor cursor = new ParseCursor(tokens);
        return parseBlock(cursor, false);
    }

    private static ScriptBlock parseBlock(ParseCursor cursor, boolean stopAtBrace) {
        ScriptBlock block = new ScriptBlock();
        while (cursor.hasNext()) {
            String token = cursor.next();
            if ("}".equals(token)) {
                if (stopAtBrace) return block;
                continue;
            }
            if ("{".equals(token) || "=".equals(token)) {
                continue;
            }

            if (cursor.hasNext() && "=".equals(cursor.peek())) {
                cursor.next();
                ScriptValue value = parseValue(cursor);
                block.assignments.add(new ScriptAssignment(token, value));
            } else {
                block.atoms.add(token);
            }
        }
        return block;
    }

    private static ScriptValue parseValue(ParseCursor cursor) {
        if (!cursor.hasNext()) return ScriptValue.scalar("");
        String token = cursor.next();
        if ("{".equals(token)) {
            return ScriptValue.block(parseBlock(cursor, true));
        }
        return ScriptValue.scalar(token);
    }

    private static List<String> tokenize(String content) {
        List<String> tokens = new ArrayList<>();
        StringBuilder current = new StringBuilder();
        boolean quoted = false;
        for (int i = 0; i < content.length(); i++) {
            char ch = content.charAt(i);
            if (!quoted && ch == '#') {
                while (i < content.length() && content.charAt(i) != '\n') i++;
                continue;
            }
            if (ch == '"') {
                if (quoted) {
                    tokens.add(current.toString());
                    current.setLength(0);
                }
                quoted = !quoted;
                continue;
            }
            if (!quoted && (Character.isWhitespace(ch)
                    || ch == '{' || ch == '}' || ch == '=')) {
                flushToken(tokens, current);
                if (ch == '{' || ch == '}' || ch == '=') {
                    tokens.add(String.valueOf(ch));
                }
                continue;
            }
            current.append(ch);
        }
        flushToken(tokens, current);
        return tokens;
    }

    private static void flushToken(List<String> tokens, StringBuilder current) {
        if (current.length() > 0) {
            tokens.add(current.toString());
            current.setLength(0);
        }
    }

    private static final class ParseCursor {
        private final List<String> tokens;
        private int index;

        private ParseCursor(List<String> tokens) {
            this.tokens = tokens;
        }

        private boolean hasNext() {
            return index < tokens.size();
        }

        private String peek() {
            return tokens.get(index);
        }

        private String next() {
            return tokens.get(index++);
        }
    }

    private static final class ScriptBlock {
        private final List<String> atoms = new ArrayList<>();
        private final List<ScriptAssignment> assignments = new ArrayList<>();
    }

    private static final class ScriptAssignment {
        private final String key;
        private final ScriptValue value;

        private ScriptAssignment(String key, ScriptValue value) {
            this.key = key;
            this.value = value;
        }
    }

    private static final class ScriptValue {
        private final String scalar;
        private final ScriptBlock block;

        private ScriptValue(String scalar, ScriptBlock block) {
            this.scalar = scalar;
            this.block = block;
        }

        private static ScriptValue scalar(String value) {
            return new ScriptValue(value, null);
        }

        private static ScriptValue block(ScriptBlock value) {
            return new ScriptValue(null, value);
        }
    }

    private static final class TemplateTerrain {
        private final String terrain;
        private final String sourceTerrain;
        private final String topography;

        private TemplateTerrain(
                String terrain,
                String sourceTerrain,
                String topography) {
            this.terrain = terrain;
            this.sourceTerrain = sourceTerrain;
            this.topography = topography;
        }
    }
}
