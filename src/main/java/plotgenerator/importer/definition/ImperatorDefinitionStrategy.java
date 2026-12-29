package plotgenerator.importer.definition;

import java.io.File;
import java.io.IOException;
import java.util.HashMap;
import java.util.Map;

import plotgenerator.importer.ImperatorDefinitionLoader;
import plotgenerator.importer.ParadoxMapMetadataLoader;
import plotgenerator.importer.ProvinceDefinition;

/**
 * Imperator: Rome：数字 {@code definition.csv} + {@code default.map} 的
 * 海/湖分组。颜色严格匹配（阈值强制为 0）。
 */
public final class ImperatorDefinitionStrategy
        extends AbstractGameDefinitionStrategy {

    public static final ImperatorDefinitionStrategy INSTANCE =
        new ImperatorDefinitionStrategy();

    private ImperatorDefinitionStrategy() {
    }

    @Override
    public String getGameId() {
        return "imperator";
    }

    public void load(
            DefinitionState state,
            File definitionFile,
            File defaultMapFile) throws IOException {
        Map<Integer, ProvinceDefinition> loaded =
            ImperatorDefinitionLoader.load(definitionFile, defaultMapFile);
        if (definitionFile != null) {
            loaded = ParadoxMapMetadataLoader.apply(
                loaded, definitionFile.getParentFile());
        }
        state.finishLoading(
            loaded, new HashMap<>(), true, 0,
            "Imperator definition.csv/default.map");
    }

    /** PROV{id} 形式的本地化省份名称（YML 文件或目录树）。 */
    public void loadProvinceNamesFromYml(
            DefinitionState state, File ymlSource) throws IOException {
        loadNumericNamesFromYml(
            state,
            ymlSource,
            YmlLocalizationSupport.IMPERATOR_PROVINCE_NAME_PATTERN,
            "Imperator YML",
            "province");
    }

    public void loadAdjacencies(
            DefinitionState state, File adjacenciesFile) throws IOException {
        if (state.getColorToProvince().isEmpty()) {
            throw new IOException(
                "请先加载英白拉多 definition.csv，再加载adjacencies.csv");
        }
        loadSpecialAdjacencies(
            state, adjacenciesFile,
            "Imperator", "definition.csv");
    }
}
