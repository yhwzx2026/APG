package plotgenerator.importer.definition;

import java.io.File;
import java.io.IOException;
import java.util.HashMap;
import java.util.Map;

import plotgenerator.importer.CrusaderKings3DefinitionLoader;
import plotgenerator.importer.ParadoxMapMetadataLoader;
import plotgenerator.importer.ProvinceDefinition;

/**
 * 十字军之王3：数字 {@code definition.csv} + {@code default.map} 的
 * 海/湖/河流/不可通行山脉分组。颜色严格匹配（阈值强制为 0）。
 */
public final class CrusaderKings3DefinitionStrategy
        extends AbstractGameDefinitionStrategy {

    public static final CrusaderKings3DefinitionStrategy INSTANCE =
        new CrusaderKings3DefinitionStrategy();

    private CrusaderKings3DefinitionStrategy() {
    }

    @Override
    public String getGameId() {
        return "ck3";
    }

    public void load(
            DefinitionState state,
            File definitionFile,
            File defaultMapFile) throws IOException {
        Map<Integer, ProvinceDefinition> loaded =
            CrusaderKings3DefinitionLoader.load(
                definitionFile, defaultMapFile);
        if (definitionFile != null) {
            loaded = ParadoxMapMetadataLoader.apply(
                loaded, definitionFile.getParentFile());
        }
        state.finishLoading(
            loaded, new HashMap<>(), true, 0,
            "CK3 definition.csv/default.map");
    }

    /** CK3 本地化省份名称（YML 文件或目录树）。 */
    public void loadProvinceNamesFromYml(
            DefinitionState state, File ymlSource) throws IOException {
        state.setColorToProvince(
            CrusaderKings3DefinitionLoader.applyLocalizedNames(
                state.getColorToProvince(), ymlSource));
    }

    public void loadAdjacencies(
            DefinitionState state, File adjacenciesFile) throws IOException {
        if (state.getColorToProvince().isEmpty()) {
            throw new IOException(
                "Please load CK3 definition.csv before adjacencies.csv");
        }
        loadSpecialAdjacencies(
            state, adjacenciesFile,
            "CK3", "definition.csv");
    }
}
