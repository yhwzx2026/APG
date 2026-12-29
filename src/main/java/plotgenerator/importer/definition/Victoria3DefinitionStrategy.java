package plotgenerator.importer.definition;

import java.io.File;
import java.io.IOException;
import java.util.HashMap;
import java.util.Map;

import plotgenerator.importer.ProvinceDefinition;
import plotgenerator.importer.Victoria3DefinitionLoader;

/**
 * 维多利亚3：{@code province_terrains.txt} 的地形颜色 + {@code default.map}
 * + 州区域目录。注意 V3 的定义加载不再套用 areas/regions/continent 元数据，
 * 因此与其它 CSV 游戏的加载序列不同。颜色严格匹配（阈值强制为 0）。
 */
public final class Victoria3DefinitionStrategy
        extends AbstractGameDefinitionStrategy {

    public static final Victoria3DefinitionStrategy INSTANCE =
        new Victoria3DefinitionStrategy();

    private Victoria3DefinitionStrategy() {
    }

    @Override
    public String getGameId() {
        return "victoria3";
    }

    public void load(
            DefinitionState state,
            File provinceTerrainsFile,
            File defaultMapFile,
            File stateRegionsDirectory) throws IOException {
        Map<Integer, ProvinceDefinition> loaded = Victoria3DefinitionLoader.load(
            provinceTerrainsFile,
            defaultMapFile,
            stateRegionsDirectory);
        state.finishLoading(
            loaded, new HashMap<>(), true, 0,
            "Victoria 3 province_terrains.txt/default.map");
    }

    /** 州名 YML：把州名归一化后合并到省份定义的名称字段。 */
    public void loadStateNamesFromYml(
            DefinitionState state, File ymlSource) throws IOException {
        state.setColorToProvince(
            Victoria3DefinitionLoader.applyLocalizedStateNames(
                state.getColorToProvince(), ymlSource));
    }

    public void loadAdjacencies(
            DefinitionState state, File adjacenciesFile) throws IOException {
        if (state.getColorToProvince().isEmpty()) {
            throw new IOException(
                "请先加载Victoria 3 province_terrains.txt，"
                    + "再加载adjacencies.csv");
        }
        loadSpecialAdjacencies(
            state, adjacenciesFile,
            "Victoria 3", "province_terrains.txt");
    }
}
