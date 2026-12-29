package plotgenerator.importer.definition;

import java.io.File;
import java.io.IOException;
import java.util.HashMap;
import java.util.Map;

import plotgenerator.importer.ParadoxMapMetadataLoader;
import plotgenerator.importer.ProvinceDefinition;

/**
 * 钢铁雄心4：HOI4 格式的 {@code definition.csv}（列序与 EU4 不同），
 * 可选加载 VICTORY_POINTS 本地化胜利点名称。没有特殊邻接。
 */
public final class Hoi4DefinitionStrategy
        extends AbstractGameDefinitionStrategy {

    public static final Hoi4DefinitionStrategy INSTANCE =
        new Hoi4DefinitionStrategy();

    private Hoi4DefinitionStrategy() {
    }

    @Override
    public String getGameId() {
        return "hoi4";
    }

    public void load(DefinitionState state, File definitionFile)
            throws IOException {
        load(
            state,
            definitionFile,
            definitionFile == null ? null : definitionFile.getParentFile());
    }

    public void load(
            DefinitionState state,
            File definitionFile,
            File mapDataDirectory) throws IOException {
        Map<Integer, ProvinceDefinition> loaded =
            ProvinceDefinition.loadFromCSV(definitionFile, true);
        if (mapDataDirectory != null) {
            loaded = ParadoxMapMetadataLoader.apply(loaded, mapDataDirectory);
        }
        // 与 EU4 一样不覆盖颜色匹配阈值。
        state.finishLoading(
            loaded, new HashMap<>(), false,
            state.getColorMatchThreshold(), "HOI4 definition.csv");
    }

    /** HOI4 胜利点名称（YML 文件或目录树），合并回省份定义的名称字段。 */
    public void loadVictoryPointsFromYml(
            DefinitionState state, File ymlSource) throws IOException {
        loadNumericNamesFromYml(
            state,
            ymlSource,
            YmlLocalizationSupport.VICTORY_POINT_PATTERN,
            "YML",
            "victory point");
    }
}
