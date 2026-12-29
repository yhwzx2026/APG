package plotgenerator.importer.definition;

import java.io.File;
import java.io.IOException;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.regex.Pattern;

import plotgenerator.importer.EU5AdjacencyLoader;
import plotgenerator.importer.ProvinceDefinition;

/**
 * 各游戏定义加载策略的公共基类，承载两种跨游戏共享的加载序列：
 *
 * <ol>
 *   <li>数字 id 的 YML 本地化名称加载（HOI4 胜利点、Imperator PROV）；</li>
 *   <li>adjacencies.csv 特殊邻接加载与校验（EU5/Imperator/CK3/Victoria 3）。</li>
 * </ol>
 *
 * <p>子类是 无状态单例（游戏中途不保存任何字段，全部状态写入传入的
 * {@link DefinitionState}），因此可以安全地在多个导入器实例间共享。
 */
public abstract class AbstractGameDefinitionStrategy {

    /** 游戏唯一标识，用于日志与策略查找。 */
    public abstract String getGameId();

    /**
     * 加载「省份 id -> 名称」形式的 YML 本地化名称。
     *
     * @param pattern  行匹配模式（决定从哪一部分取省份 id）
     * @param logLabel 日志前缀，例如 "YML" / "Imperator YML"
     * @param noun     日志里的名称名词，例如 "victory point" / "province"
     */
    protected final void loadNumericNamesFromYml(
            DefinitionState state,
            File ymlSource,
            Pattern pattern,
            String logLabel,
            String noun) throws IOException {
        if (ymlSource == null || !ymlSource.exists()) return;

        List<File> ymlFiles =
            YmlLocalizationSupport.collectSortedYmlFiles(ymlSource);

        Map<Integer, String> baseNames = new HashMap<>();
        Map<Integer, String> variantNames = new HashMap<>();
        for (File ymlFile : ymlFiles) {
            YmlLocalizationSupport.loadLocalizedNames(
                ymlFile, pattern, baseNames, variantNames);
        }

        Map<Integer, String> nameMap = new HashMap<>(variantNames);
        nameMap.putAll(baseNames);
        int applied = state.applyLocalizedProvinceNames(nameMap);

        System.out.println(
            "[" + logLabel + "] Loaded " + nameMap.size() + " " + noun
                + " names from " + ymlFiles.size()
                + " file(s), applied=" + applied);
    }

    /**
     * 加载 adjacencies.csv 并校验其引用的每个地块 key 都在当前定义表中。
     * 校验失败立刻抛出，避免矢量化后才报错。
     *
     * @param modeLabel      邻接表所属模式标签（写入地块属性与日志）
     * @param definitionLabel 报错信息里提示的来源文件名
     */
    protected final void loadSpecialAdjacencies(
            DefinitionState state,
            File adjacenciesFile,
            String modeLabel,
            String definitionLabel) throws IOException {
        List<EU5AdjacencyLoader.Adjacency> loaded =
            EU5AdjacencyLoader.load(adjacenciesFile, modeLabel);
        Set<String> knownKeys = new HashSet<>();
        for (ProvinceDefinition definition :
                state.getColorToProvince().values()) {
            knownKeys.add(normalizeAdjacencyKey(
                definition.getDefinitionKey()));
        }

        List<String> unknown = new ArrayList<>();
        for (EU5AdjacencyLoader.Adjacency adjacency : loaded) {
            collectUnknownAdjacencyKey(
                unknown, knownKeys, adjacency.getFrom(),
                adjacency.getLineNumber(), "From");
            collectUnknownAdjacencyKey(
                unknown, knownKeys, adjacency.getTo(),
                adjacency.getLineNumber(), "To");
            collectUnknownAdjacencyKey(
                unknown, knownKeys, adjacency.getThrough(),
                adjacency.getLineNumber(), "Through");
            if (unknown.size() >= 12) break;
        }
        if (!unknown.isEmpty()) {
            throw new IOException(
                modeLabel + " adjacencies.csv引用了"
                    + definitionLabel + "中不存在的地块: "
                    + String.join(", ", unknown));
        }

        state.setSpecialAdjacencies(loaded, modeLabel);
    }

    private static void collectUnknownAdjacencyKey(
            List<String> unknown,
            Set<String> knownKeys,
            String key,
            int lineNumber,
            String column) {
        String normalized = normalizeAdjacencyKey(key);
        if (normalized.isEmpty() || "-1".equals(normalized)
                || knownKeys.contains(normalized)) {
            return;
        }
        unknown.add("第" + lineNumber + "行" + column + "=" + key);
    }

    /** 邻接 key 归一化：十六进制颜色统一成大写 {@code xRRGGBB}，其余小写。 */
    public static String normalizeAdjacencyKey(String value) {
        if (value == null) return "";
        String trimmed = value.trim();
        if (trimmed.matches("(?i)x[0-9a-f]{1,6}")) {
            int rgb = Integer.parseInt(trimmed.substring(1), 16);
            return String.format(Locale.ROOT, "x%06X", rgb);
        }
        return trimmed.toLowerCase(Locale.ROOT);
    }
}
