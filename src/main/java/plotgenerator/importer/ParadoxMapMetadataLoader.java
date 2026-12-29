package plotgenerator.importer;

import java.io.File;
import java.io.IOException;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;

/**
 * Loads optional province metadata shared by Paradox map formats.
 *
 * <p>The files are intentionally parsed as a small script language instead of
 * with line-oriented regular expressions. This handles LIST/RANGE markers,
 * nested blocks and comments in both HOI4 and Imperator-style map files.</p>
 */
public final class ParadoxMapMetadataLoader {

    private ParadoxMapMetadataLoader() {
    }

    public static Map<Integer, ProvinceDefinition> apply(
            Map<Integer, ProvinceDefinition> definitions,
            File mapDataDirectory) throws IOException {
        File metadataDirectory = resolveMapDataDirectory(mapDataDirectory);
        if (definitions == null || definitions.isEmpty()
                || metadataDirectory == null
                || !metadataDirectory.isDirectory()) {
            return definitions;
        }

        Metadata metadata = new Metadata();
        File areasFile = firstExisting(
            metadataDirectory, "areas.txt", "areas/00_default.txt");
        File regionsFile = firstExisting(
            metadataDirectory, "regions.txt", "regions/00_default.txt");
        File continentFile = firstExisting(
            metadataDirectory, "continent.txt", "continents.txt");
        File climateFile = firstExisting(
            metadataDirectory, "climate.txt");
        File eu5DefinitionsFile = firstExisting(
            metadataDirectory, "definitions.txt");

        if (areasFile != null) {
            parseAreas(areasFile, metadata);
        }
        if (regionsFile != null) {
            parseRegions(regionsFile, metadata);
        }
        if (continentFile != null) {
            parseContinents(continentFile, metadata);
        }
        if (climateFile != null) {
            parseClimate(climateFile, metadata);
        }
        if (eu5DefinitionsFile != null) {
            parseEU5Definitions(eu5DefinitionsFile, metadata);
        }

        Map<Integer, ProvinceDefinition> result = new LinkedHashMap<>();
        int continentCount = 0;
        int regionCount = 0;
        int terrainCount = 0;
        for (ProvinceDefinition definition : definitions.values()) {
            int id = definition.getProvinceId();
            String definitionKey =
                normalizeDefinitionKey(definition.getDefinitionKey());
            String continent = firstNonEmpty(
                metadata.continentByProvince.get(id),
                metadata.continentByDefinitionKey.get(definitionKey));
            continent = firstNonEmpty(
                continent,
                resolveContinentName(
                    definition.getContinentName(),
                    metadata.continentNames));
            String region = firstNonEmpty(
                metadata.regionByProvince.get(id),
                metadata.regionByDefinitionKey.get(definitionKey));
            region = firstNonEmpty(
                region, definition.getRegionName());
            String terrain = definition.getTerrainType();
            if (terrain == null || terrain.trim().isEmpty()) {
                terrain = metadata.terrainByProvince.get(id);
            }
            if (terrain == null) terrain = "";
            String sourceTerrain = definition.getSourceTerrainType();
            if (sourceTerrain == null || sourceTerrain.trim().isEmpty()) {
                sourceTerrain = terrain;
            }

            if (!continent.isEmpty()) continentCount++;
            if (!region.isEmpty()) regionCount++;
            if (!terrain.isEmpty()) terrainCount++;

            result.put(definition.getRGB(), new ProvinceDefinition(
                definition.getProvinceId(),
                definition.getRed(),
                definition.getGreen(),
                definition.getBlue(),
                definition.getName(),
                definition.getProvinceType(),
                terrain,
                definition.getDefinitionKey(),
                continent,
                region,
                sourceTerrain,
                definition.getSourceStateId(),
                definition.getSourceStateKey(),
                definition.isImpassable()));
        }

        boolean loadedAny = areasFile != null || regionsFile != null
            || continentFile != null || climateFile != null
            || eu5DefinitionsFile != null;
        if (loadedAny) {
            System.out.println(
                "[Paradox metadata] areas=" + metadata.areaByName.size()
                    + ", regions=" + metadata.regionByProvince.size()
                    + ", continents=" + metadata.continentByProvince.size()
                    + ", terrain=" + metadata.terrainByProvince.size()
                    + ", EU5 hierarchy="
                    + metadata.provinceGroupByDefinitionKey.size()
                    + ", applied(continent=" + continentCount
                    + ", region=" + regionCount
                    + ", terrain=" + terrainCount + ")");
        }
        return result;
    }

    public static Map<String, String> loadEU5ProvinceGroupByLocation(
            File mapDataDirectory) throws IOException {
        File metadataDirectory =
            resolveMapDataDirectory(mapDataDirectory);
        if (metadataDirectory == null
                || !metadataDirectory.isDirectory()) {
            return new HashMap<>();
        }
        File definitionsFile = firstExisting(
            metadataDirectory, "definitions.txt");
        if (definitionsFile == null) {
            return new HashMap<>();
        }
        Metadata metadata = new Metadata();
        parseEU5Definitions(definitionsFile, metadata);
        return new HashMap<>(
            metadata.provinceGroupByDefinitionKey);
    }

    private static void parseAreas(File file, Metadata metadata)
            throws IOException {
        ScriptBlock root = parse(file);
        for (Assignment entry : namedEntries(root, "areas")) {
            if (entry.block == null) continue;
            Set<Integer> provinces = findIntegerSet(
                entry.block, "provinces", "states", "locations");
            if (provinces.isEmpty()) {
                provinces = directIntegers(entry.block);
            }
            if (!provinces.isEmpty()) {
                metadata.areaByName.put(entry.key, provinces);
            }
        }
    }

    private static void parseRegions(File file, Metadata metadata)
            throws IOException {
        ScriptBlock root = parse(file);
        for (Assignment entry : namedEntries(root, "regions")) {
            if (entry.block == null) continue;
            Set<Integer> provinces = findIntegerSet(
                entry.block, "provinces", "states", "locations");
            Set<String> areaNames = findAtomSet(
                entry.block, "areas", "states", "locations");
            if (provinces.isEmpty()) {
                provinces = new LinkedHashSet<>();
            }
            for (String areaName : areaNames) {
                Set<Integer> area = findNamedSet(
                    metadata.areaByName, areaName);
                if (area != null) provinces.addAll(area);
            }
            if (!provinces.isEmpty()) {
                for (Integer province : provinces) {
                    metadata.regionByProvince.put(province, entry.key);
                }
                metadata.regionByName.put(entry.key, provinces);
            }
        }
    }

    private static void parseContinents(File file, Metadata metadata)
            throws IOException {
        ScriptBlock root = parse(file);
        collectOrderedContinentNames(root, metadata.continentNames);
        for (Assignment entry : namedEntries(root, "continents")) {
            if (entry.block == null) continue;
            Set<Integer> provinces = findIntegerSet(
                entry.block, "provinces", "states", "locations");
            Set<String> names = findAtomSet(
                entry.block, "regions", "areas", "states", "locations");

            if (provinces.isEmpty()) {
                provinces = new LinkedHashSet<>();
            }
            for (String name : names) {
                Set<Integer> region = findNamedSet(
                    metadata.regionByName, name);
                if (region != null) {
                    provinces.addAll(region);
                    continue;
                }
                Set<Integer> area = findNamedSet(
                    metadata.areaByName, name);
                if (area != null) provinces.addAll(area);
            }
            if (provinces.isEmpty()) {
                provinces = directIntegers(entry.block);
            }
            for (Integer province : provinces) {
                metadata.continentByProvince.put(province, entry.key);
            }
        }
    }

    private static void collectOrderedContinentNames(
            ScriptBlock root, List<String> destination) {
        for (Assignment entry : root.assignments) {
            if (entry.block == null
                    || !entry.key.equalsIgnoreCase("continents")) {
                continue;
            }
            for (String name : entry.block.atoms) {
                if (name != null && !name.trim().isEmpty()) {
                    destination.add(name.trim());
                }
            }
        }
    }

    private static void parseClimate(File file, Metadata metadata)
            throws IOException {
        ScriptBlock root = parse(file);
        List<Assignment> entries = namedEntries(root, "climates");
        for (Assignment entry : entries) {
            if (entry.block == null) continue;
            Set<Integer> provinces = allIntegers(entry.block);
            if (provinces.isEmpty()) continue;
            String terrain = entry.key;
            for (Integer province : provinces) {
                metadata.terrainByProvince.putIfAbsent(province, terrain);
            }
        }
    }

    private static void parseEU5Definitions(
            File file, Metadata metadata) throws IOException {
        ScriptBlock root = parse(file);
        for (Assignment entry : root.assignments) {
            if (entry.block == null) continue;
            if ("continents".equalsIgnoreCase(entry.key)) {
                for (Assignment continent :
                        entry.block.assignments) {
                    if (continent.block != null) {
                        collectEU5DefinitionHierarchy(
                            continent.block,
                            continent.key,
                            "",
                            "",
                            continent.key,
                            metadata);
                    }
                }
            } else {
                collectEU5DefinitionHierarchy(
                    entry.block,
                    entry.key,
                    "",
                    "",
                    entry.key,
                    metadata);
            }
        }
    }

    private static void collectEU5DefinitionHierarchy(
            ScriptBlock block,
            String continent,
            String region,
            String area,
            String provinceGroup,
            Metadata metadata) {
        String effectiveRegion = firstNonEmpty(region, area);
        for (String location : block.atoms) {
            registerEU5Location(
                location,
                continent,
                effectiveRegion,
                provinceGroup,
                metadata);
        }

        for (Assignment entry : block.assignments) {
            if (entry.block == null) continue;
            String nextRegion = region;
            String nextArea = area;
            String normalized =
                entry.key.toLowerCase(Locale.ROOT);
            if (normalized.endsWith("_region")) {
                nextRegion = entry.key;
            }
            if (normalized.endsWith("_area")) {
                nextArea = entry.key;
            }
            collectEU5DefinitionHierarchy(
                entry.block,
                continent,
                nextRegion,
                nextArea,
                entry.key,
                metadata);
        }
    }

    private static void registerEU5Location(
            String location,
            String continent,
            String region,
            String provinceGroup,
            Metadata metadata) {
        String key = normalizeDefinitionKey(location);
        if (key.isEmpty()) return;
        if (continent != null && !continent.trim().isEmpty()) {
            metadata.continentByDefinitionKey.putIfAbsent(
                key, continent.trim());
        }
        if (region != null && !region.trim().isEmpty()) {
            metadata.regionByDefinitionKey.putIfAbsent(
                key, region.trim());
        }
        if (provinceGroup != null
                && !provinceGroup.trim().isEmpty()) {
            metadata.provinceGroupByDefinitionKey.putIfAbsent(
                key, provinceGroup.trim());
        }
    }

    private static List<Assignment> namedEntries(
            ScriptBlock root, String wrapperName) {
        List<Assignment> result = new ArrayList<>();
        for (Assignment entry : root.assignments) {
            if (entry.block != null
                    && entry.key.equalsIgnoreCase(wrapperName)) {
                result.addAll(entry.block.assignments);
            } else {
                result.add(entry);
            }
        }
        return result;
    }

    private static Set<Integer> findIntegerSet(
            ScriptBlock block, String... names) {
        for (Assignment entry : block.assignments) {
            if (!matches(entry.key, names) || entry.block == null) continue;
            Set<Integer> result = allIntegers(entry.block);
            if (!result.isEmpty()) return result;
        }
        return new LinkedHashSet<>();
    }

    private static Set<String> findAtomSet(
            ScriptBlock block, String... names) {
        Set<String> result = new LinkedHashSet<>();
        for (Assignment entry : block.assignments) {
            if (!matches(entry.key, names)) continue;
            if (entry.block != null) {
                result.addAll(entry.block.atoms);
                for (Assignment child : entry.block.assignments) {
                    if (child.block == null && child.scalar != null) {
                        result.add(child.scalar);
                    }
                }
            } else if (entry.scalar != null) {
                result.add(entry.scalar);
            }
        }
        return result;
    }

    private static Set<Integer> directIntegers(ScriptBlock block) {
        Set<Integer> result = new LinkedHashSet<>();
        for (String atom : block.atoms) {
            addInteger(result, atom);
        }
        return result;
    }

    private static Set<Integer> allIntegers(ScriptBlock block) {
        Set<Integer> result = new LinkedHashSet<>();
        collectIntegers(block, result);
        return result;
    }

    private static void collectIntegers(
            ScriptBlock block, Set<Integer> destination) {
        directIntegersInto(block, destination);
        for (Assignment entry : block.assignments) {
            if (entry.scalar != null) addInteger(destination, entry.scalar);
            if (entry.block != null) {
                collectIntegers(entry.block, destination);
            }
        }
    }

    private static void directIntegersInto(
            ScriptBlock block, Set<Integer> destination) {
        for (String atom : block.atoms) {
            addInteger(destination, atom);
        }
    }

    private static void addInteger(Set<Integer> destination, String token) {
        if (token == null || token.isEmpty()) return;
        try {
            destination.add(Integer.valueOf(token));
        } catch (NumberFormatException ignored) {
            // Names and script keywords are expected here.
        }
    }

    private static boolean matches(String value, String[] names) {
        for (String name : names) {
            if (value.equalsIgnoreCase(name)) return true;
        }
        return false;
    }

    private static Set<Integer> findNamedSet(
            Map<String, Set<Integer>> values, String name) {
        Set<Integer> result = values.get(name);
        if (result != null) return result;
        String normalized = normalizeName(name);
        for (Map.Entry<String, Set<Integer>> entry : values.entrySet()) {
            if (normalizeName(entry.getKey()).equals(normalized)) {
                return entry.getValue();
            }
        }
        return null;
    }

    private static String normalizeName(String value) {
        String result = value == null ? "" : value.trim().toLowerCase(Locale.ROOT);
        if (result.endsWith("_area")) {
            result = result.substring(0, result.length() - 5);
        } else if (result.endsWith("_region")) {
            result = result.substring(0, result.length() - 7);
        }
        return result;
    }

    private static String normalizeDefinitionKey(String value) {
        return value == null
            ? ""
            : value.trim().toLowerCase(Locale.ROOT);
    }

    private static String firstNonEmpty(String first, String second) {
        if (first != null && !first.trim().isEmpty()) return first.trim();
        return second == null ? "" : second.trim();
    }

    private static String resolveContinentName(
            String value, List<String> orderedNames) {
        String trimmed = value == null ? "" : value.trim();
        if (trimmed.isEmpty()) return "";
        try {
            int oneBasedIndex = Integer.parseInt(trimmed);
            if (oneBasedIndex == 0) return "";
            if (oneBasedIndex > 0 && oneBasedIndex <= orderedNames.size()) {
                return orderedNames.get(oneBasedIndex - 1);
            }
        } catch (NumberFormatException ignored) {
            // Named continent values are already usable.
        }
        return trimmed;
    }

    private static File resolveMapDataDirectory(File directory) {
        if (directory == null) return null;
        if (directory.isFile()) directory = directory.getParentFile();
        if (directory == null) return null;
        if ("named_locations".equalsIgnoreCase(directory.getName())
                && directory.getParentFile() != null) {
            return directory.getParentFile();
        }
        return directory;
    }

    private static File firstExisting(File directory, String... paths) {
        for (String path : paths) {
            File candidate = new File(directory, path);
            if (candidate.isFile()) return candidate;
        }
        return null;
    }

    private static ScriptBlock parse(File file) throws IOException {
        try {
            return parseTokens(tokenize(BomAwareTextReader.read(file)));
        } catch (RuntimeException exception) {
            throw new IOException(
                "Unable to parse Paradox metadata file: " + file.getPath(),
                exception);
        }
    }

    private static ScriptBlock parseTokens(List<String> tokens) {
        Cursor cursor = new Cursor(tokens);
        return parseBlock(cursor, false);
    }

    private static ScriptBlock parseBlock(Cursor cursor, boolean stopAtBrace) {
        ScriptBlock block = new ScriptBlock();
        while (cursor.hasNext()) {
            String token = cursor.peek();
            if ("}".equals(token)) {
                if (stopAtBrace) cursor.next();
                return block;
            }
            cursor.next();
            if ("{".equals(token) || "=".equals(token)) continue;

            if (cursor.hasNext() && "=".equals(cursor.peek())) {
                cursor.next();
                String marker = cursor.hasNext() ? cursor.peek() : "";
                if (("LIST".equalsIgnoreCase(marker)
                        || "RANGE".equalsIgnoreCase(marker))
                        && cursor.hasNext(2)
                        && "{".equals(cursor.peek(1))) {
                    cursor.next();
                }
                if (cursor.hasNext() && "{".equals(cursor.peek())) {
                    cursor.next();
                    block.assignments.add(
                        new Assignment(token, parseBlock(cursor, true)));
                } else if (cursor.hasNext()) {
                    block.assignments.add(
                        new Assignment(token, cursor.next()));
                } else {
                    block.assignments.add(new Assignment(token, ""));
                }
            } else {
                block.atoms.add(token);
            }
        }
        return block;
    }

    private static List<String> tokenize(String content) {
        List<String> tokens = new ArrayList<>();
        StringBuilder current = new StringBuilder();
        boolean inQuote = false;
        boolean escaped = false;
        for (int i = 0; i < content.length(); i++) {
            char ch = content.charAt(i);
            if (!inQuote && ch == '#') {
                flushToken(current, tokens);
                while (i < content.length() && content.charAt(i) != '\n') i++;
                continue;
            }
            if (inQuote) {
                if (escaped) {
                    current.append(ch);
                    escaped = false;
                } else if (ch == '\\') {
                    escaped = true;
                } else if (ch == '"') {
                    inQuote = false;
                    tokens.add(current.toString());
                    current.setLength(0);
                } else {
                    current.append(ch);
                }
                continue;
            }
            if (ch == '"') {
                flushToken(current, tokens);
                inQuote = true;
                continue;
            }
            if (ch == '=' || ch == '{' || ch == '}') {
                flushToken(current, tokens);
                tokens.add(String.valueOf(ch));
                continue;
            }
            if (Character.isWhitespace(ch)) {
                flushToken(current, tokens);
            } else {
                current.append(ch);
            }
        }
        flushToken(current, tokens);
        return tokens;
    }

    private static void flushToken(
            StringBuilder current, List<String> tokens) {
        if (current.length() > 0) {
            tokens.add(current.toString());
            current.setLength(0);
        }
    }

    private static final class Metadata {
        private final Map<String, Set<Integer>> areaByName = new LinkedHashMap<>();
        private final Map<String, Set<Integer>> regionByName = new LinkedHashMap<>();
        private final Map<Integer, String> regionByProvince = new HashMap<>();
        private final Map<Integer, String> continentByProvince = new HashMap<>();
        private final Map<Integer, String> terrainByProvince = new HashMap<>();
        private final Map<String, String> continentByDefinitionKey =
            new HashMap<>();
        private final Map<String, String> regionByDefinitionKey =
            new HashMap<>();
        private final Map<String, String> provinceGroupByDefinitionKey =
            new HashMap<>();
        private final List<String> continentNames = new ArrayList<>();
    }

    private static final class Assignment {
        private final String key;
        private final ScriptBlock block;
        private final String scalar;

        private Assignment(String key, ScriptBlock block) {
            this.key = key;
            this.block = block;
            this.scalar = null;
        }

        private Assignment(String key, String scalar) {
            this.key = key;
            this.block = null;
            this.scalar = scalar;
        }
    }

    private static final class ScriptBlock {
        private final List<Assignment> assignments = new ArrayList<>();
        private final List<String> atoms = new ArrayList<>();
    }

    private static final class Cursor {
        private final List<String> tokens;
        private int index;

        private Cursor(List<String> tokens) {
            this.tokens = tokens;
        }

        private boolean hasNext() {
            return index < tokens.size();
        }

        private boolean hasNext(int count) {
            return index + count <= tokens.size();
        }

        private String peek() {
            return tokens.get(index);
        }

        private String peek(int offset) {
            return tokens.get(index + offset);
        }

        private String next() {
            return tokens.get(index++);
        }
    }
}
