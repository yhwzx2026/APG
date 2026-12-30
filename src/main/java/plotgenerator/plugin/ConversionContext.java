package plotgenerator.plugin;

import java.io.File;
import java.util.HashMap;
import java.util.Map;

/**
 * 一次地块转换的上下文：保存 {@link ConversionMode#collectInputs} 阶段得到的文件，
 * 供随后的 {@link ConversionMode#loadDefinitions} 阶段使用。
 *
 * <p>提供模式间通用的显式槽位（色块图、定义文件、YML、default.map 等），
 * 另附一个泛型属性表，供需要额外输入的模式自由扩展。</p>
 */
public class ConversionContext {

    /**
     * 地图背景图路径（String 或 File，可选）：源格式在读取阶段生成的背景图
     * （例如 PSD 插件的卫星底图），由转换引擎写入 {@code PlotManager.backgroundPath}，
     * 目标格式（如 AoH3）导出时作为地图底图使用。
     */
    public static final String ATTR_BACKGROUND_IMAGE = "map.backgroundImage";

    private File mapImage;
    private File definitionFile;
    private File ymlDir;
    private File defaultMapFile;
    private File locationTemplatesFile;
    private File adjacenciesFile;
    private File stateRegionsDirectory;

    private File outputDirectory;
    private String outputName;

    /**
     * 是否保持原地块 ID（数字部分）与转换前一致：为 {@code true} 时，
     * 读取侧会把源数据里的数字省份编号直接作为 {@code PlotObject} 的 ID，
     * 而不是从 0 连续重排。默认 {@code false}（保持历史行为）。
     */
    private boolean preserveProvinceIds;

    private final Map<String, Object> attributes = new HashMap<>();

    public File getMapImage() {
        return mapImage;
    }

    public void setMapImage(File mapImage) {
        this.mapImage = mapImage;
    }

    public File getDefinitionFile() {
        return definitionFile;
    }

    public void setDefinitionFile(File definitionFile) {
        this.definitionFile = definitionFile;
    }

    public File getYmlDir() {
        return ymlDir;
    }

    public void setYmlDir(File ymlDir) {
        this.ymlDir = ymlDir;
    }

    public File getDefaultMapFile() {
        return defaultMapFile;
    }

    public void setDefaultMapFile(File defaultMapFile) {
        this.defaultMapFile = defaultMapFile;
    }

    public File getLocationTemplatesFile() {
        return locationTemplatesFile;
    }

    public void setLocationTemplatesFile(File locationTemplatesFile) {
        this.locationTemplatesFile = locationTemplatesFile;
    }

    public File getAdjacenciesFile() {
        return adjacenciesFile;
    }

    public void setAdjacenciesFile(File adjacenciesFile) {
        this.adjacenciesFile = adjacenciesFile;
    }

    public File getStateRegionsDirectory() {
        return stateRegionsDirectory;
    }

    public void setStateRegionsDirectory(File stateRegionsDirectory) {
        this.stateRegionsDirectory = stateRegionsDirectory;
    }

    /** 导出（写入）侧：目标输出目录。 */
    public File getOutputDirectory() {
        return outputDirectory;
    }

    public void setOutputDirectory(File outputDirectory) {
        this.outputDirectory = outputDirectory;
    }

    /** 导出（写入）侧：输出名称（地图名/文件名，不含扩展名）。 */
    public String getOutputName() {
        return outputName;
    }

    public void setOutputName(String outputName) {
        this.outputName = outputName;
    }

    /** 是否保持原地块 ID 与转换前一致（仅支持该选项的模式会读取此标志）。 */
    public boolean isPreserveProvinceIds() {
        return preserveProvinceIds;
    }

    public void setPreserveProvinceIds(boolean preserveProvinceIds) {
        this.preserveProvinceIds = preserveProvinceIds;
    }

    /** 存入一个模式特有的自定义属性。 */
    public void setAttribute(String key, Object value) {
        attributes.put(key, value);
    }

    /** 读取模式特有的自定义属性。 */
    @SuppressWarnings("unchecked")
    public <T> T getAttribute(String key) {
        return (T) attributes.get(key);
    }
}
