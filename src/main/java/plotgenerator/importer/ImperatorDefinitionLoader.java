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
 * Loads Imperator: Rome province colors and sea/lake classifications.
 */
public final class ImperatorDefinitionLoader {

    private static final Pattern MAP_GROUP_PATTERN = Pattern.compile(
        "(?is)\\b(sea_zones|lakes)\\s*=\\s*(LIST|RANGE)?\\s*\\{([^}]*)\\}");
    private static final Pattern INTEGER_PATTERN = Pattern.compile("-?\\d+");
    private static final int MAX_EXPANDED_RANGE = 1_000_000;

    private ImperatorDefinitionLoader() {
    }

    public static Map<Integer, ProvinceDefinition> load(
            File definitionFile,
            File defaultMapFile) throws IOException {
        if (definitionFile == null || !definitionFile.isFile()) {
            throw new IOException(
                "Imperator definition.csv does not exist: "
                    + (definitionFile == null
                        ? "null"
                        : definitionFile.getPath()));
        }

        ProvinceCategories categories =
            defaultMapFile != null && defaultMapFile.isFile()
                ? loadCategories(defaultMapFile)
                : new ProvinceCategories();
        List<String> lines = BomAwareTextReader.readLines(definitionFile);
        Map<Integer, ProvinceDefinition> definitions = new LinkedHashMap<>();
        Map<Integer, Integer> provinceByRgb = new HashMap<>();
        int skipped = 0;
        int comments = 0;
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
            String name =
                fields.length >= 5 ? fields[4].trim() : "";
            if (name.isEmpty()) name = "Province_" + provinceId;

            String provinceType = categories.lakes.contains(provinceId)
                ? "lake"
                : categories.seas.contains(provinceId) ? "sea" : "land";
            ProvinceDefinition definition = new ProvinceDefinition(
                provinceId,
                red,
                green,
                blue,
                name,
                provinceType,
                "",
                String.valueOf(provinceId));

            Integer previousProvince =
                provinceByRgb.put(definition.getRGB(), provinceId);
            if (previousProvince != null
                    && previousProvince.intValue() != provinceId) {
                throw new IOException(String.format(
                    Locale.ROOT,
                    "Imperator definition.csv has duplicate RGB #%06X "
                        + "for provinces %d and %d",
                    definition.getRGB(),
                    previousProvince,
                    provinceId));
            }
            definitions.put(definition.getRGB(), definition);
        }

        if (definitions.isEmpty()) {
            throw new IOException(
                "Imperator definition.csv contains no active province definitions");
        }

        int seaCount = 0;
        int lakeCount = 0;
        for (ProvinceDefinition definition : definitions.values()) {
            if (definition.isLake()) {
                lakeCount++;
            } else if (definition.isSea()) {
                seaCount++;
            }
        }
        System.out.println(
            "[Imperator] Loaded definitions: " + definitions.size()
                + ", sea=" + seaCount
                + ", lake=" + lakeCount
                + ", comments=" + comments
                + ", sentinels=" + sentinels
                + ", skipped=" + skipped
                + ", default.map="
                + (defaultMapFile != null && defaultMapFile.isFile()));
        return definitions;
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
            Set<Integer> destination =
                "lakes".equals(group) ? result.lakes : result.seas;

            if (mode != null
                    && "RANGE".equals(mode.toUpperCase(Locale.ROOT))) {
                if ((values.size() & 1) != 0) {
                    throw new IOException(
                        "Imperator default.map has an incomplete RANGE for "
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
                "Imperator default.map contains no sea_zones or lakes groups");
        }
        return result;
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
                "Imperator default.map " + group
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
                    "Imperator default.map contains an invalid province id: "
                        + matcher.group(),
                    ex);
            }
        }
        return result;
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
                "Imperator definition.csv line " + lineNumber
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
                "Imperator definition.csv line " + lineNumber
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

    private static final class ProvinceCategories {
        private final Set<Integer> seas = new HashSet<>();
        private final Set<Integer> lakes = new HashSet<>();
    }
}
