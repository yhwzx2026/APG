package plotgenerator.plugin.builtin;

import java.io.IOException;

import plotgenerator.importer.ParadoxMapImporter;
import plotgenerator.plugin.ConversionContext;
import plotgenerator.plugin.InputCollector;
import plotgenerator.plugin.ProgressSink;

/**
 * Imperator: Rome 地块转换模式：provinces.png + definition.csv + default.map。
 */
public class ImperatorMode extends AbstractDefinitionMapMode {

    @Override
    public String getId() {
        return "imperator";
    }

    @Override
    public String getDisplayName() {
        return "英白拉多模式转换";
    }

    @Override
    protected boolean selectProjectDirAsYmlSelection() {
        return false;
    }

    @Override
    public boolean collectInputs(InputCollector collector, ConversionContext ctx) {
        return collectDefinitionMapInputs(collector, ctx);
    }

    @Override
    public void loadDefinitions(ParadoxMapImporter importer, ConversionContext ctx, ProgressSink progress)
            throws IOException {
        progress.setStatus("正在读取英白拉多 definition.csv/default.map...");
        importer.loadImperatorDefinitions(ctx.getDefinitionFile(), ctx.getDefaultMapFile());

        if (ctx.getYmlDir() != null) {
            progress.setStatus("正在读取英白拉多YML地名...");
            importer.loadImperatorProvinceNamesFromYML(ctx.getYmlDir());
        }
        if (ctx.getAdjacenciesFile() != null) {
            progress.setStatus("正在读取英白拉多 adjacencies.csv...");
            importer.loadImperatorAdjacencies(ctx.getAdjacenciesFile());
        }
    }

    @Override
    public String describeResultStats(ParadoxMapImporter importer) {
        return "英白拉多特殊邻接: " + importer.getImperatorAdjacencyCount()
            + "（海路: " + importer.getImperatorSeaAdjacencyCount()
            + "，跳过: " + importer.getImperatorSkippedAdjacencyCount() + "）\n";
    }

    @Override
    public String describeExpectedInput() {
        return "- provinces.png：24位RGB PNG色块图\n"
            + "- definition.csv：数字省份ID与RGB定义\n"
            + "- default.map：sea_zones与lakes自动海陆分类\n"
            + "- adjacencies.csv：可选的特殊邻接\n"
            + "- *.yml：可选的PROV{id}翻译地名";
    }

    @Override
    public boolean usesYmlTranslationToggle() {
        return true;
    }
}
