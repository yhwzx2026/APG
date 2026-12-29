package plotgenerator.plugin.builtin;

import java.io.IOException;

import plotgenerator.importer.ParadoxMapImporter;
import plotgenerator.plugin.ConversionContext;
import plotgenerator.plugin.InputCollector;
import plotgenerator.plugin.ProgressSink;

/**
 * 欧陆风云（EU4）地块转换模式：provinces.bmp + definition.csv。
 */
public class Eu4Mode extends AbstractBmpCsvMode {

    @Override
    public String getId() {
        return "eu4";
    }

    @Override
    public String getDisplayName() {
        return "欧陆风云地块转换";
    }

    @Override
    public boolean collectInputs(InputCollector collector, ConversionContext ctx) {
        return collectBmpAndCsv(collector, ctx);
    }

    @Override
    public void loadDefinitions(ParadoxMapImporter importer, ConversionContext ctx, ProgressSink progress)
            throws IOException {
        progress.setStatus("正在读取definition.csv...");
        importer.loadDefinition(ctx.getDefinitionFile());
    }

    @Override
    public String describeResultStats(ParadoxMapImporter importer) {
        return "";
    }

    @Override
    public String describeExpectedInput() {
        return "- provinces.bmp：24位BMP色块图\n"
            + "- definition.csv：分号分隔的地块定义";
    }

    @Override
    public boolean usesYmlTranslationToggle() {
        return false;
    }
}
