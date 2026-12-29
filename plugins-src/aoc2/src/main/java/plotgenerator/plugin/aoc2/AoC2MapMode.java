package plotgenerator.plugin.aoc2;

import java.io.File;
import java.io.IOException;

import plotgenerator.importer.ParadoxMapImporter;
import plotgenerator.plugin.ConversionContext;
import plotgenerator.plugin.ConversionMode;
import plotgenerator.plugin.FileChooserSpec;
import plotgenerator.plugin.InputCollector;
import plotgenerator.plugin.ProgressSink;

/**
 * Age of Civilization 2（AoH2）色块图转换模式（旧版 {@link ConversionMode}，只读导入）。
 *
 * <p>输入是一张「每个省份一种纯色」的省份色块图（{@code provinces.png} /
 * {@code provinces.bmp}，HOI4 风格）加上 {@code definition.csv}。
 * AoC2 的 definition.csv 列序与 HOI4 完全相同
 * （{@code id;r;g;b;type;isCoastal;terrain;continent}），
 * 因此定义加载直接复用 {@link ParadoxMapImporter#loadHOI4Definition}，
 * 矢量化（洪水填充 → 边界追踪 → 拓扑保持简化）由引擎统一完成。</p>
 *
 * <p>本模式与本插件的 {@link AoC2MapFormat}（新版可读可写的矢量地块格式）互补：</p>
 * <ul>
 *   <li>色块图（位图）导入：走欢迎页「地图转换」菜单（本模式）；</li>
 *   <li>矢量 {@code MAP_POINTS.txt} 读/写与互转：走「工具 → 地块格式转换」
 *       （{@link AoC2MapFormat}）。</li>
 * </ul>
 *
 * <p>两种 service 共存于同一个插件 jar，三套注册表各自独立加载，
 * 插件实现保持无状态。</p>
 */
public class AoC2MapMode implements ConversionMode {

    @Override
    public String getId() {
        return "aoc2";
    }

    @Override
    public String getDisplayName() {
        return "Age of Civilization 2（AoH2）色块图转换";
    }

    @Override
    public boolean collectInputs(InputCollector collector, ConversionContext ctx) {
        File mapImage = collector.chooseFile(FileChooserSpec.file(
            "[AoC2] 选择省份色块图",
            "省份色块图 (*.png;*.bmp;*.jpg)",
            "png", "bmp", "jpg", "jpeg"));
        if (mapImage == null) {
            return false;
        }
        ctx.setMapImage(mapImage);

        // 优先自动识别色块图同目录下的 definition.csv（H2AMap 的工作方式）
        File imageDir = mapImage.getParentFile();
        File definition = collector.firstExistingFile(
            imageDir != null ? new File(imageDir, "definition.csv") : null,
            imageDir != null ? new File(imageDir, "definitions.csv") : null);
        if (definition == null) {
            definition = collector.chooseFile(FileChooserSpec.file(
                "选择 definition.csv 文件",
                "CSV文件 (*.csv)", "csv")
                .currentDirectory(imageDir));
        }
        if (definition == null) {
            return false;
        }
        ctx.setDefinitionFile(definition);

        if (!collector.requireFile(mapImage)) {
            return false;
        }
        return collector.requireFile(definition);
    }

    @Override
    public void loadDefinitions(ParadoxMapImporter importer,
                                ConversionContext ctx,
                                ProgressSink progress) throws IOException {
        progress.setStatus("[AoC2] 正在读取 definition.csv...");
        // AoC2 的 definition.csv 与 HOI4 列序相同，直接复用
        importer.loadHOI4Definition(ctx.getDefinitionFile());
    }

    @Override
    public String describeResultStats(ParadoxMapImporter importer) {
        return "";
    }

    @Override
    public String describeExpectedInput() {
        return "- 省份色块图：每个省份填充一种唯一颜色（PNG / BMP / JPG）\n"
            + "- definition.csv：分号分隔，列序\n"
            + "  id;r;g;b;类型;沿海;地形;大陆（与 HOI4 相同）\n"
            + "- definition.csv 放在色块图同目录会自动识别";
    }

    @Override
    public boolean usesYmlTranslationToggle() {
        return false;
    }
}
