package plotgenerator.importer.definition;

import java.io.BufferedReader;
import java.io.File;
import java.io.FileInputStream;
import java.io.IOException;
import java.io.InputStreamReader;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Comparator;
import java.util.List;
import java.util.Map;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * YML 本地化文件的共享解析工具。
 *
 * <p>HOI4 胜利点、Imperator PROV、EU5 location 三种命名加载的文件格式一致
 * （P 社 YML：{@code KEY: "value"}），只是行匹配模式不同。本类抽出文件遍历、
 * 行解析与标量解码三件事，具体模式由各策略类提供。
 */
public final class YmlLocalizationSupport {

    private YmlLocalizationSupport() {
    }

    /** HOI4: {@code VICTORY_POINTS_123: 0 "Name"} */
    public static final Pattern VICTORY_POINT_PATTERN = Pattern.compile(
        "^\\s*VICTORY_POINTS_(\\d+)(_[^\\s:]*)?\\s*:\\s*"
            + "(?:\\d+\\s*)?(\"(?:\\\\.|[^\"\\\\])*\"|[^#]*?)"
            + "(?:\\s+#.*)?\\s*$");

    /** Imperator: {@code PROV123: 0 "Name"} */
    public static final Pattern IMPERATOR_PROVINCE_NAME_PATTERN =
        Pattern.compile(
            "^\\s*PROV(\\d+)(_[^\\s:]*)?\\s*:\\s*"
                + "(?:\\d+\\s*)?(\"(?:\\\\.|[^\"\\\\])*\"|[^#]*?)"
                + "(?:\\s+#.*)?\\s*$");

    /** EU5: 任意 {@code location_key: 0 "Name"} 标量行。 */
    public static final Pattern EU5_LOCATION_NAME_PATTERN =
        Pattern.compile(
            "^\\s*([A-Za-z0-9_.:-]+)\\s*:\\s*"
                + "(?:\\d+\\s*)?(\"(?:\\\\.|[^\"\\\\])*\"|[^#]*?)"
                + "(?:\\s+#.*)?\\s*$");

    /**
     * YML key 与定义 key 之间统一忽略大小写与首尾空白。
     */
    public static String normalizeKey(String value) {
        return value == null
            ? ""
            : value.trim().toLowerCase(java.util.Locale.ROOT);
    }

    /**
     * 收集某个文件或目录树下全部 .yml 文件。目录内按文件名不区分大小写排序，
     * 保证多次运行加载顺序稳定。
     */
    public static void collectYmlFiles(File source, List<File> ymlFiles) {
        if (source.isFile()) {
            if (source.getName().toLowerCase().endsWith(".yml")) {
                ymlFiles.add(source);
            }
            return;
        }
        File[] children = source.listFiles();
        if (children == null) return;
        Arrays.sort(
            children,
            Comparator.comparing(
                File::getName, String.CASE_INSENSITIVE_ORDER)
                .thenComparing(File::getName));
        for (File child : children) {
            collectYmlFiles(child, ymlFiles);
        }
    }

    /**
     * 收集并按完整路径排序（HOI4/Imperator 的加载顺序约定）。
     */
    public static List<File> collectSortedYmlFiles(File ymlSource) {
        List<File> ymlFiles = new ArrayList<>();
        collectYmlFiles(ymlSource, ymlFiles);
        ymlFiles.sort(
            Comparator.comparing(
                File::getAbsolutePath, String.CASE_INSENSITIVE_ORDER)
                .thenComparing(File::getAbsolutePath));
        return ymlFiles;
    }

    /**
     * 按 {@code pattern} 解析单个 YML 文件，把省份 id 拆进 base 与 variant
     * 两张表：不带文化/宗教后缀的裸 key 进 base，带后缀的进 variant。
     * 合并时 variant 先放、base 后放，base 优先。
     */
    public static void loadLocalizedNames(
            File ymlFile,
            Pattern pattern,
            Map<Integer, String> baseNames,
            Map<Integer, String> variantNames) throws IOException {
        try (BufferedReader reader = new BufferedReader(
                new InputStreamReader(
                    new FileInputStream(ymlFile), StandardCharsets.UTF_8))) {
            String line;
            while ((line = reader.readLine()) != null) {
                if (!line.isEmpty() && line.charAt(0) == '\uFEFF') {
                    line = line.substring(1);
                }
                Matcher matcher = pattern.matcher(line);
                if (!matcher.matches()) continue;

                int provinceId;
                try {
                    provinceId = Integer.parseInt(matcher.group(1));
                } catch (NumberFormatException e) {
                    continue;
                }

                String value = parseYmlScalar(matcher.group(3));
                if (value.isEmpty()) continue;
                Map<Integer, String> destination =
                    matcher.group(2) == null ? baseNames : variantNames;
                destination.putIfAbsent(provinceId, value);
            }
        }
    }

    /** 去掉 YML 标量两侧的引号并解码常见转义。 */
    public static String parseYmlScalar(String rawValue) {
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
            switch (escaped) {
                case '"':
                case '\\':
                    decoded.append(escaped);
                    break;
                case 'n':
                    decoded.append('\n');
                    break;
                case 'r':
                    decoded.append('\r');
                    break;
                case 't':
                    decoded.append('\t');
                    break;
                default:
                    decoded.append('\\').append(escaped);
                    break;
            }
        }
        return decoded.toString().trim();
    }
}
