package plotgenerator.plugin.builtin;

import java.io.File;

import plotgenerator.plugin.ConversionContext;
import plotgenerator.plugin.ConversionMode;
import plotgenerator.plugin.FileChooserSpec;
import plotgenerator.plugin.InputCollector;

/**
 * 「BMP 色块图 + definition.csv」类模式（EU4 / HOI4）的公共输入收集逻辑。
 */
abstract class AbstractBmpCsvMode implements ConversionMode {

    protected boolean collectBmpAndCsv(InputCollector collector, ConversionContext ctx) {
        String modeName = getDisplayName();

        File mapImage = collector.chooseFile(FileChooserSpec.file(
            "[" + modeName + "] 选择provinces.bmp文件",
            "BMP图片 (*.bmp)", "bmp"));
        if (mapImage == null) {
            return false;
        }
        ctx.setMapImage(mapImage);

        File definitionFile = collector.chooseFile(FileChooserSpec.file(
            "选择definition.csv文件",
            "CSV文件 (*.csv)", "csv")
            .currentDirectory(mapImage.getParentFile()));
        if (definitionFile == null) {
            return false;
        }
        ctx.setDefinitionFile(definitionFile);

        if (!collector.requireFile(mapImage)) {
            return false;
        }
        return collector.requireFile(definitionFile);
    }
}
