package plotgenerator.plugin.builtin;

import java.io.File;
import java.io.IOException;

import plotgenerator.importer.ParadoxMapImporter;
import plotgenerator.plugin.ConversionContext;
import plotgenerator.plugin.FileChooserSpec;
import plotgenerator.plugin.InputCollector;
import plotgenerator.plugin.ProgressSink;

/**
 * HOI4 地块转换模式：provinces.bmp + definition.csv，可从 YML 胜利点文件读取地块名称。
 */
public class Hoi4Mode extends AbstractBmpCsvMode {

    @Override
    public String getId() {
        return "hoi4";
    }

    @Override
    public String getDisplayName() {
        return "HOI4地块转换";
    }

    @Override
    public boolean collectInputs(InputCollector collector, ConversionContext ctx) {
        if (!collectBmpAndCsv(collector, ctx)) {
            return false;
        }

        // HOI4模式: 可选单个YML文件或包含YML文件的目录
        collector.showInfoMessage(
            "HOI4模式: 可从.yml胜利点文件读取地块名称。\n"
                + "接下来可选择单个.yml文件或目录；取消则保留默认名称。",
            "提示");

        File ymlDir = collector.chooseFile(FileChooserSpec.fileOrDirectory(
            "选择.yml文件或其所在目录（可取消）",
            "HOI4本地化文件 (*.yml)", "yml")
            .currentDirectory(ctx.getDefinitionFile().getParentFile()));
        if (ymlDir != null) {
            ctx.setYmlDir(ymlDir);
        }
        return true;
    }

    @Override
    public void loadDefinitions(ParadoxMapImporter importer, ConversionContext ctx, ProgressSink progress)
            throws IOException {
        progress.setStatus("正在读取HOI4 definition.csv...");
        importer.loadHOI4Definition(ctx.getDefinitionFile());

        if (ctx.getYmlDir() != null) {
            progress.setStatus("正在读取YML地名文件...");
            importer.loadVictoryPointsFromYML(ctx.getYmlDir());
        }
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

    @Override
    public boolean supportsPreserveProvinceIds() {
        return true;
    }

    @Override
    public String describeResultStats(ParadoxMapImporter importer) {
        if (!importer.isPreserveProvinceIds()) {
            return "";
        }
        return "保持原地块ID: 保留 " + importer.getPreservedIdCount()
            + " 个，重分配 " + importer.getReallocatedIdCount() + " 个\n";
    }
}
