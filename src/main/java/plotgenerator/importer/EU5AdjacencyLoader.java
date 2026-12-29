package plotgenerator.importer;

import java.io.File;
import java.io.IOException;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;

/**
 * Parses EU5 {@code adjacencies.csv} rows.
 */
public final class EU5AdjacencyLoader {

    private static final int DEFAULT_FROM = 0;
    private static final int DEFAULT_TO = 1;
    private static final int DEFAULT_TYPE = 2;
    private static final int DEFAULT_THROUGH = 3;
    private static final int DEFAULT_START_X = 4;
    private static final int DEFAULT_START_Y = 5;
    private static final int DEFAULT_STOP_X = 6;
    private static final int DEFAULT_STOP_Y = 7;
    private static final int DEFAULT_COMMENT = 8;

    private EU5AdjacencyLoader() {
    }

    public static List<Adjacency> load(File file) throws IOException {
        return load(file, "EU5");
    }

    public static List<Adjacency> load(File file, String formatLabel)
            throws IOException {
        String label =
            formatLabel == null || formatLabel.trim().isEmpty()
                ? "Paradox"
                : formatLabel.trim();
        if (file == null || !file.isFile()) {
            throw new IOException(
                label + "缺少 adjacencies.csv: "
                    + (file == null ? "null" : file.getPath()));
        }

        List<String> lines = BomAwareTextReader.readLines(file);
        List<Adjacency> result = new ArrayList<>();
        Header header = null;
        int skipped = 0;

        for (int lineIndex = 0; lineIndex < lines.size(); lineIndex++) {
            int lineNumber = lineIndex + 1;
            String rawLine = lines.get(lineIndex);
            String trimmed = rawLine.trim();
            if (trimmed.isEmpty() || trimmed.startsWith("#")) continue;

            List<String> fields = parseCsvRow(rawLine, detectDelimiter(rawLine));
            if (header == null && looksLikeHeader(fields)) {
                header = Header.from(fields, lineNumber);
                continue;
            }
            if (header == null) header = Header.standard();

            String from = field(fields, header.from);
            String to = field(fields, header.to);
            if (from.isEmpty() || to.isEmpty()
                    || ("-1".equals(from) && "-1".equals(to))) {
                skipped++;
                continue;
            }

            String type = field(fields, header.type);
            String through = field(fields, header.through);
            if ("-1".equals(through)) through = "";

            result.add(new Adjacency(
                from,
                to,
                type,
                through,
                parseCoordinate(field(fields, header.startX), lineNumber, "start_x"),
                parseCoordinate(field(fields, header.startY), lineNumber, "start_y"),
                parseCoordinate(field(fields, header.stopX), lineNumber, "stop_x"),
                parseCoordinate(field(fields, header.stopY), lineNumber, "stop_y"),
                field(fields, header.comment),
                lineNumber));
        }

        if (result.isEmpty()) {
            throw new IOException(
                label + " adjacencies.csv 中没有识别到有效邻接记录");
        }
        System.out.println(
            "[" + label + "] 已加载 adjacencies.csv: " + result.size()
                + " 条, 跳过=" + skipped);
        return result;
    }

    private static char detectDelimiter(String line) {
        return countOutsideQuotes(line, ';') >= countOutsideQuotes(line, ',')
            ? ';' : ',';
    }

    private static int countOutsideQuotes(String line, char target) {
        int count = 0;
        boolean quoted = false;
        for (int i = 0; i < line.length(); i++) {
            char ch = line.charAt(i);
            if (ch == '"') {
                if (quoted && i + 1 < line.length() && line.charAt(i + 1) == '"') {
                    i++;
                } else {
                    quoted = !quoted;
                }
            } else if (!quoted && ch == target) {
                count++;
            }
        }
        return count;
    }

    private static List<String> parseCsvRow(String line, char delimiter)
            throws IOException {
        List<String> result = new ArrayList<>();
        StringBuilder field = new StringBuilder();
        boolean quoted = false;
        for (int i = 0; i < line.length(); i++) {
            char ch = line.charAt(i);
            if (ch == '"') {
                if (quoted && i + 1 < line.length() && line.charAt(i + 1) == '"') {
                    field.append('"');
                    i++;
                } else {
                    quoted = !quoted;
                }
            } else if (ch == delimiter && !quoted) {
                result.add(field.toString().trim());
                field.setLength(0);
            } else {
                field.append(ch);
            }
        }
        if (quoted) {
            throw new IOException("EU5 adjacencies.csv 存在未闭合的双引号: " + line);
        }
        result.add(field.toString().trim());
        return result;
    }

    private static boolean looksLikeHeader(List<String> fields) {
        for (String field : fields) {
            String normalized = normalizeHeader(field);
            if ("from".equals(normalized) || "start_x".equals(normalized)) {
                return true;
            }
        }
        return false;
    }

    private static String normalizeHeader(String value) {
        return value == null
            ? ""
            : value.replace("\uFEFF", "")
                .trim()
                .toLowerCase(Locale.ROOT)
                .replace(' ', '_');
    }

    private static String field(List<String> fields, int index) {
        return index >= 0 && index < fields.size() ? fields.get(index).trim() : "";
    }

    private static Double parseCoordinate(
            String value, int lineNumber, String column) throws IOException {
        if (value.isEmpty() || "-1".equals(value)) return null;
        try {
            double parsed = Double.parseDouble(value);
            if (!Double.isFinite(parsed)) throw new NumberFormatException(value);
            return parsed;
        } catch (NumberFormatException ex) {
            throw new IOException(
                "EU5 adjacencies.csv 第 " + lineNumber + " 行的 "
                    + column + " 不是有效坐标: " + value,
                ex);
        }
    }

    public static final class Adjacency {
        private final String from;
        private final String to;
        private final String type;
        private final String through;
        private final Double startX;
        private final Double startY;
        private final Double stopX;
        private final Double stopY;
        private final String comment;
        private final int lineNumber;

        private Adjacency(
                String from,
                String to,
                String type,
                String through,
                Double startX,
                Double startY,
                Double stopX,
                Double stopY,
                String comment,
                int lineNumber) {
            this.from = from;
            this.to = to;
            this.type = type == null ? "" : type;
            this.through = through == null ? "" : through;
            this.startX = startX;
            this.startY = startY;
            this.stopX = stopX;
            this.stopY = stopY;
            this.comment = comment == null ? "" : comment;
            this.lineNumber = lineNumber;
        }

        public String getFrom() {
            return from;
        }

        public String getTo() {
            return to;
        }

        public String getType() {
            return type;
        }

        public String getThrough() {
            return through;
        }

        public Double getStartX() {
            return startX;
        }

        public Double getStartY() {
            return startY;
        }

        public Double getStopX() {
            return stopX;
        }

        public Double getStopY() {
            return stopY;
        }

        public String getComment() {
            return comment;
        }

        public int getLineNumber() {
            return lineNumber;
        }

        public boolean isSea() {
            return "sea".equals(type.trim().toLowerCase(Locale.ROOT));
        }

        public boolean isTraversable() {
            String normalized = type.trim().toLowerCase(Locale.ROOT);
            return !normalized.contains("impassable")
                && !normalized.contains("blocked")
                && !"none".equals(normalized)
                && !"-1".equals(normalized);
        }
    }

    private static final class Header {
        private final int from;
        private final int to;
        private final int type;
        private final int through;
        private final int startX;
        private final int startY;
        private final int stopX;
        private final int stopY;
        private final int comment;

        private Header(
                int from,
                int to,
                int type,
                int through,
                int startX,
                int startY,
                int stopX,
                int stopY,
                int comment) {
            this.from = from;
            this.to = to;
            this.type = type;
            this.through = through;
            this.startX = startX;
            this.startY = startY;
            this.stopX = stopX;
            this.stopY = stopY;
            this.comment = comment;
        }

        private static Header standard() {
            return new Header(
                DEFAULT_FROM,
                DEFAULT_TO,
                DEFAULT_TYPE,
                DEFAULT_THROUGH,
                DEFAULT_START_X,
                DEFAULT_START_Y,
                DEFAULT_STOP_X,
                DEFAULT_STOP_Y,
                DEFAULT_COMMENT);
        }

        private static Header from(List<String> fields, int lineNumber)
                throws IOException {
            Map<String, Integer> positions = new HashMap<>();
            for (int i = 0; i < fields.size(); i++) {
                positions.put(normalizeHeader(fields.get(i)), i);
            }

            Integer from = positions.get("from");
            Integer to = positions.get("to");
            if (from == null || to == null) {
                throw new IOException(
                    "EU5 adjacencies.csv 第 " + lineNumber
                        + " 行表头缺少 From 或 To 列");
            }
            return new Header(
                from,
                to,
                positions.getOrDefault("type", DEFAULT_TYPE),
                positions.getOrDefault("through", DEFAULT_THROUGH),
                positions.getOrDefault("start_x", DEFAULT_START_X),
                positions.getOrDefault("start_y", DEFAULT_START_Y),
                positions.getOrDefault("stop_x", DEFAULT_STOP_X),
                positions.getOrDefault("stop_y", DEFAULT_STOP_Y),
                positions.getOrDefault("comment", DEFAULT_COMMENT));
        }
    }
}
