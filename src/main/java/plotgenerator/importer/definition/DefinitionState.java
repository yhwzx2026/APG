package plotgenerator.importer.definition;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

import plotgenerator.importer.EU5AdjacencyLoader;
import plotgenerator.importer.ProvinceDefinition;

/**
 * 定义加载阶段与矢量化阶段之间的共享状态容器。
 *
 * <p>重构前这些字段全部散落在 {@code ParadoxMapImporter} 的私有成员里，
 * 由 6 组 per-game 的 {@code loadXxxDefinitions} 方法直接赋值。
 * 阶段 2 把「定义加载」整体抽到 {@code plotgenerator.importer.definition}
 * 包后，{@code ParadoxMapImporter} 只负责矢量化，两者通过本类交互：
 * <ul>
 *   <li>策略类负责写入（加载省份定义、YML 本地化名称、特殊邻接）；</li>
 *   <li>矢量化核心负责读取（颜色表、严格校验开关、邻接表），并在应用邻接时
 *       更新三个计数器。</li>
 * </ul>
 *
 * <p>本类不解析任何文件格式，只承载状态与纯状态变更（例如把 YML 名称合并回
 * 颜色表、按图片颜色生成兜底定义），因此可以在不接触 IO 的前提下单独测试。
 */
public class DefinitionState {

    /** 颜色(RGB) -> 省份定义。所有定义加载的最终产物，也是矢量化的输入。 */
    private Map<Integer, ProvinceDefinition> colorToProvince = new HashMap<>();

    /** location key -> 省份组 key（EU5 的 location 可横跨多个省份组）。 */
    private Map<String, String> provinceGroupByLocation = new HashMap<>();

    /** 为 true 时，色块图中出现未定义颜色直接报错，不做近似色修复。 */
    private boolean strictColorDefinitions;

    /** 为 true 时，直接用图片里的唯一颜色生成内部定义（EU5 图片兜底）。 */
    private boolean generateDefinitionsFromImage;

    /** 近似色匹配阈值（像素 RGB 欧氏距离），0 表示只允许精确匹配。 */
    private int colorMatchThreshold = 50;

    /** 严格模式报错时提示的来源描述，例如 "definition.csv"。 */
    private String strictDefinitionDescription = "地块定义";

    /** adjacencies.csv 里声明的跨海/特殊邻接，矢量化后应用到地块邻居表。 */
    private List<EU5AdjacencyLoader.Adjacency> specialAdjacencies =
        new ArrayList<>();

    private int specialAdjacencyCount;
    private int specialSeaAdjacencyCount;
    private int specialSkippedAdjacencyCount;
    private String specialAdjacencyMode = "";

    public Map<Integer, ProvinceDefinition> getColorToProvince() {
        return colorToProvince;
    }

    public void setColorToProvince(
            Map<Integer, ProvinceDefinition> colorToProvince) {
        this.colorToProvince = colorToProvince;
    }

    public Map<String, String> getProvinceGroupByLocation() {
        return provinceGroupByLocation;
    }

    public void setProvinceGroupByLocation(
            Map<String, String> provinceGroupByLocation) {
        this.provinceGroupByLocation = provinceGroupByLocation;
    }

    public boolean isStrictColorDefinitions() {
        return strictColorDefinitions;
    }

    public void setStrictColorDefinitions(boolean strictColorDefinitions) {
        this.strictColorDefinitions = strictColorDefinitions;
    }

    public boolean isGenerateDefinitionsFromImage() {
        return generateDefinitionsFromImage;
    }

    public void setGenerateDefinitionsFromImage(
            boolean generateDefinitionsFromImage) {
        this.generateDefinitionsFromImage = generateDefinitionsFromImage;
    }

    public int getColorMatchThreshold() {
        return colorMatchThreshold;
    }

    public void setColorMatchThreshold(int colorMatchThreshold) {
        this.colorMatchThreshold = colorMatchThreshold;
    }

    public String getStrictDefinitionDescription() {
        return strictDefinitionDescription;
    }

    public void setStrictDefinitionDescription(
            String strictDefinitionDescription) {
        this.strictDefinitionDescription = strictDefinitionDescription;
    }

    public List<EU5AdjacencyLoader.Adjacency> getSpecialAdjacencies() {
        return specialAdjacencies;
    }

    public String getSpecialAdjacencyMode() {
        return specialAdjacencyMode;
    }

    public int getSpecialAdjacencyCount() {
        return specialAdjacencyCount;
    }

    public int getSpecialSeaAdjacencyCount() {
        return specialSeaAdjacencyCount;
    }

    public int getSpecialSkippedAdjacencyCount() {
        return specialSkippedAdjacencyCount;
    }

    public void incrementSpecialAdjacencyCount() {
        specialAdjacencyCount++;
    }

    public void incrementSpecialSeaAdjacencyCount() {
        specialSeaAdjacencyCount++;
    }

    public void incrementSpecialSkippedAdjacencyCount() {
        specialSkippedAdjacencyCount++;
    }

    /**
     * 清空特殊邻接表与全部计数器（模式标签也一并清空）。
     * 每次重新加载省份定义时由各策略调用，避免上一局的邻接残留。
     */
    public void resetSpecialAdjacencies() {
        specialAdjacencies = new ArrayList<>();
        specialAdjacencyCount = 0;
        specialSeaAdjacencyCount = 0;
        specialSkippedAdjacencyCount = 0;
        specialAdjacencyMode = "";
    }

    /** 只清零三个计数器，保留邻接表与模式标签（矢量化应用邻接前调用）。 */
    public void resetAdjacencyCounters() {
        specialAdjacencyCount = 0;
        specialSeaAdjacencyCount = 0;
        specialSkippedAdjacencyCount = 0;
    }

    public void setSpecialAdjacencies(
            List<EU5AdjacencyLoader.Adjacency> specialAdjacencies,
            String specialAdjacencyMode) {
        this.specialAdjacencies = specialAdjacencies;
        this.specialAdjacencyMode = specialAdjacencyMode;
    }

    /**
     * 每组 per-game 策略加载完省份定义后的公共收尾：写入颜色表、重置省份组表、
     * 填充严格校验开关与阈值、清空上一局的特殊邻接。
     */
    public void finishLoading(
            Map<Integer, ProvinceDefinition> loadedColorToProvince,
            Map<String, String> loadedProvinceGroupByLocation,
            boolean strict, int threshold, String description) {
        this.colorToProvince = loadedColorToProvince;
        this.provinceGroupByLocation = loadedProvinceGroupByLocation;
        this.strictColorDefinitions = strict;
        this.generateDefinitionsFromImage = false;
        this.colorMatchThreshold = threshold;
        this.strictDefinitionDescription = description;
        resetSpecialAdjacencies();
    }

    /**
     * 没有定义文件时，按图片里出现的唯一 RGB 自动生成稳定的内部 location 定义。
     * 矢量化核心在枚举完图片颜色后调用。
     */
    public void registerGeneratedDefinitions(int[] knownColors) {
        Map<Integer, ProvinceDefinition> generated = new LinkedHashMap<>();
        for (int i = 0; i < knownColors.length; i++) {
            int rgb = knownColors[i];
            String key = String.format("eu5_location_%06X", rgb);
            generated.put(rgb, new ProvinceDefinition(
                i + 1,
                (rgb >> 16) & 0xFF,
                (rgb >> 8) & 0xFF,
                rgb & 0xFF,
                key,
                "",
                key));
        }
        colorToProvince = generated;
        System.out.println("[EU5] 未提供0_default.txt/00_default.txt，已按图片颜色生成 "
            + generated.size() + " 个内部location定义");
    }

    /**
     * 黑线手绘导入路径：调用方已经把图片转成无缝彩色覆盖图，直接按唯一颜色
     * 生成定义。与 {@link #registerGeneratedDefinitions} 的区别是这里输入的
     * 是原始颜色数组（含重复），内部去重后再生成。
     */
    public void useImageColorsAsDefinitions(int[] colors) {
        int[] sorted = colors == null
            ? new int[0]
            : Arrays.copyOf(colors, colors.length);
        Arrays.sort(sorted);
        int uniqueCount = 0;
        for (int color : sorted) {
            int rgb = color & 0x00FFFFFF;
            if (uniqueCount == 0
                    || sorted[uniqueCount - 1] != rgb) {
                sorted[uniqueCount++] = rgb;
            }
        }
        registerGeneratedDefinitions(Arrays.copyOf(sorted, uniqueCount));
        this.provinceGroupByLocation = new HashMap<>();
        this.strictColorDefinitions = true;
        this.generateDefinitionsFromImage = false;
        this.colorMatchThreshold = 0;
        this.strictDefinitionDescription = "图片颜色定义";
        resetSpecialAdjacencies();
    }

    /**
     * 把「省份 id -> 名称」的映射合并回颜色表（HOI4 胜利点、Imperator PROV
     * 走这条路径）。
     */
    public int applyLocalizedProvinceNames(Map<Integer, String> nameMap) {
        int applied = 0;
        for (ProvinceDefinition def :
                new ArrayList<>(colorToProvince.values())) {
            String ymlName = nameMap.get(def.getProvinceId());
            if (ymlName == null || ymlName.isEmpty()) continue;
            ProvinceDefinition newDef = new ProvinceDefinition(
                def.getProvinceId(), def.getRed(), def.getGreen(), def.getBlue(),
                ymlName, def.getProvinceType(), def.getTerrainType(),
                def.getDefinitionKey(), def.getContinentName(),
                def.getRegionName(), def.getSourceTerrainType(),
                def.getSourceStateId(), def.getSourceStateKey(),
                def.isImpassable());
            colorToProvince.put(def.getRGB(), newDef);
            applied++;
        }
        return applied;
    }

    /**
     * 把「定义 key -> 名称」的映射合并回颜色表（EU5 location 名称走这条路径，
     * 找不到直接 key 时再回退到省份组 key）。
     */
    public int applyLocalizedProvinceNamesByDefinitionKey(
            Map<String, String> nameMap) {
        int applied = 0;
        for (ProvinceDefinition def :
                new ArrayList<>(colorToProvince.values())) {
            String definitionKey =
                YmlLocalizationSupport.normalizeKey(
                    def.getDefinitionKey());
            String ymlName = nameMap.get(definitionKey);
            if (ymlName == null || ymlName.isEmpty()) {
                String provinceGroup =
                    provinceGroupByLocation.get(definitionKey);
                if (provinceGroup != null) {
                    ymlName = nameMap.get(
                        YmlLocalizationSupport.normalizeKey(
                            provinceGroup));
                }
            }
            if (ymlName == null || ymlName.isEmpty()) continue;
            ProvinceDefinition newDef = new ProvinceDefinition(
                def.getProvinceId(), def.getRed(), def.getGreen(), def.getBlue(),
                ymlName, def.getProvinceType(), def.getTerrainType(),
                def.getDefinitionKey(), def.getContinentName(),
                def.getRegionName(), def.getSourceTerrainType(),
                def.getSourceStateId(), def.getSourceStateKey(),
                def.isImpassable());
            colorToProvince.put(def.getRGB(), newDef);
            applied++;
        }
        return applied;
    }
}
