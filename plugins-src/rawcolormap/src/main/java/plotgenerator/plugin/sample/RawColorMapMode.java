package plotgenerator.plugin.sample;

import java.io.File;

import plotgenerator.importer.ParadoxMapImporter;
import plotgenerator.plugin.ConversionContext;
import plotgenerator.plugin.ConversionMode;
import plotgenerator.plugin.InputCollector;
import plotgenerator.plugin.FileChooserSpec;
import plotgenerator.plugin.ProgressSink;

/**
 * 示例外部插件：通用色块图转换（不需要任何定义文件）。
 *
 * <p>用途：当手头只有一张「每个区域一种纯色」的色块图（自己画的、别的游戏导出的、
 * 或者任何无需省份定义的位图）时，直接按图片中的唯一颜色生成内部定义并矢量化。
 * 复用引擎已有的「图片颜色兜底」路径（与 EU5 无 00_default.txt 时的行为相同）。</p>
 *
 * <p>本插件与主工程分开编译，打成独立 jar 放进 {@code plugins/} 目录，
 * 作为「如何实现一个外部 ConversionMode」的参考。</p>
 */
public class RawColorMapMode implements ConversionMode {

    @Override
    public String getId() {
        return "raw_color_map";
    }

    @Override
    public String getDisplayName() {
        return "通用色块图转换（插件示例）";
    }

    @Override
    public boolean collectInputs(InputCollector collector, ConversionContext ctx) {
        File image = collector.chooseFile(
            FileChooserSpec.file("选择色块图",
                "色块图 (*.png;*.bmp;*.jpg)",
                "png", "bmp", "jpg", "jpeg"));
        if (!collector.requireFile(image)) {
            return false;
        }
        ctx.setMapImage(image);
        return true;
    }

    @Override
    public void loadDefinitions(ParadoxMapImporter importer,
                                ConversionContext ctx,
                                ProgressSink progress) {
        progress.setStatus("按图片颜色生成地块定义...");
        // 复用引擎的图片兜底路径：枚举唯一颜色后自动生成内部定义
        importer.useEU5ImageColorsAsDefinitions();
    }

    @Override
    public String describeResultStats(ParadoxMapImporter importer) {
        return "按图片颜色自动生成定义: "
            + importer.getColorToProvinceMap().size() + " 种颜色";
    }

    @Override
    public String describeExpectedInput() {
        return "- 一张色块图：每个区域填充一种唯一颜色（PNG/BMP/JPG）\n"
            + "- 不需要任何定义文件，地块定义由图片颜色自动生成";
    }

    @Override
    public boolean usesYmlTranslationToggle() {
        return false;
    }
}
