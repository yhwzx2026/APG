package plotgenerator.importer.definition;

import java.io.File;
import java.io.IOException;
import java.util.HashMap;
import java.util.Map;

import plotgenerator.importer.ParadoxMapMetadataLoader;
import plotgenerator.importer.ProvinceDefinition;

/**
 * 欧陆风云4：{@code definition.csv}（标准 CSV 颜色表）。
 * 没有本地化名称加载，也没有特殊邻接。
 */
public final class Eu4DefinitionStrategy
        extends AbstractGameDefinitionStrategy {

    public static final Eu4DefinitionStrategy INSTANCE =
        new Eu4DefinitionStrategy();

    private Eu4DefinitionStrategy() {
    }

    @Override
    public String getGameId() {
        return "eu4";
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
            ProvinceDefinition.loadFromCSV(definitionFile, false);
        if (mapDataDirectory != null) {
            loaded = ParadoxMapMetadataLoader.apply(loaded, mapDataDirectory);
        }
        // EU4 不覆盖颜色匹配阈值：调用方可以通过 setColorMatchThreshold 调整。
        state.finishLoading(
            loaded, new HashMap<>(), false,
            state.getColorMatchThreshold(), "definition.csv");
    }
}
