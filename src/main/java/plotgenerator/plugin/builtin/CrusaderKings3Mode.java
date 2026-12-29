package plotgenerator.plugin.builtin;

import java.io.IOException;

import plotgenerator.importer.ParadoxMapImporter;
import plotgenerator.plugin.ConversionContext;
import plotgenerator.plugin.InputCollector;
import plotgenerator.plugin.ProgressSink;

/**
 * Crusader Kings III 地块转换模式：provinces.png + definition.csv + default.map。
 */
public class CrusaderKings3Mode extends AbstractDefinitionMapMode {

    @Override
    public String getId() {
        return "crusader_kings_3";
    }

    @Override
    public String getDisplayName() {
        return "王国风云3地块转换";
    }

    @Override
    protected boolean selectProjectDirAsYmlSelection() {
        return true;
    }

    @Override
    public boolean collectInputs(InputCollector collector, ConversionContext ctx) {
        return collectDefinitionMapInputs(collector, ctx);
    }

    @Override
    public void loadDefinitions(ParadoxMapImporter importer, ConversionContext ctx, ProgressSink progress)
            throws IOException {
        progress.setStatus("正在读取王国风云3 definition.csv/default.map...");
        importer.loadCrusaderKings3Definitions(ctx.getDefinitionFile(), ctx.getDefaultMapFile());

        if (ctx.getYmlDir() != null) {
            progress.setStatus("正在读取王国风云3 YML地名...");
            importer.loadCrusaderKings3ProvinceNamesFromYML(ctx.getYmlDir());
        }
        if (ctx.getAdjacenciesFile() != null) {
            progress.setStatus("正在读取王国风云3 adjacencies.csv...");
            importer.loadCrusaderKings3Adjacencies(ctx.getAdjacenciesFile());
        }
    }

    @Override
    public String describeResultStats(ParadoxMapImporter importer) {
        return "王国风云3特殊邻接: " + importer.getCrusaderKings3AdjacencyCount()
            + "（海路: " + importer.getCrusaderKings3SeaAdjacencyCount()
            + "，跳过: " + importer.getCrusaderKings3SkippedAdjacencyCount() + "）\n";
    }

    @Override
    public String describeExpectedInput() {
        return "- provinces.png：24位RGB PNG色块图\n"
            + "- definition.csv：数字省份ID、RGB与原始名称\n"
            + "- default.map：海域、湖泊、大河与不可通行山地分类\n"
            + "- adjacencies.csv：可选的特殊邻接\n"
            + "- *.yml或目录：可选的b_*、sea_*、lake_*、river_*翻译";
    }

    @Override
    public boolean usesYmlTranslationToggle() {
        return true;
    }
}
