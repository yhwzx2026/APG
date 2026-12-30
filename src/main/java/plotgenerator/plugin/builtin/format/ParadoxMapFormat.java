package plotgenerator.plugin.builtin.format;

import java.io.File;
import java.io.IOException;
import java.util.List;

import plotgenerator.core.PlotManager;
import plotgenerator.core.PlotObject;
import plotgenerator.persistence.ParadoxMapWriter;
import plotgenerator.plugin.ConversionContext;
import plotgenerator.plugin.ConversionMode;
import plotgenerator.plugin.ConversionModeFormat;
import plotgenerator.plugin.FileChooserSpec;
import plotgenerator.plugin.InputCollector;
import plotgenerator.plugin.MapFormat;
import plotgenerator.plugin.ProgressSink;

/**
 * P 社游戏省份图格式 ——「任意格式互转」体系的内置双向格式。
 *
 * <p><b>读取</b>侧完全复用旧版 {@link ConversionMode}（欧陆风云4、钢铁雄心4、
 * 欧陆风云5、英白拉多、十字军之王3、维多利亚3 各自的输入收集与定义加载逻辑），
 * 通过 {@link ConversionModeFormat} 适配，因此本类只关心<b>写入</b>侧：
 * 用 {@link ParadoxMapWriter} 把地块栅格化成省份色块图并写出对应的定义文件。</p>
 *
 * <p>这样同一种游戏在注册表中只出现一次（既能作为转换源，也能作为转换目标），
 * 而旧版只读的 {@code ConversionMode} 插件仍由注册表单独适配。</p>
 *
 * @see ParadoxMapWriter
 */
public final class ParadoxMapFormat implements MapFormat {

    private static final String CATEGORY = "P社游戏省份图";

    private final ConversionMode mode;
    private final ConversionModeFormat readDelegate;
    private final ParadoxMapWriter.Game game;

    public ParadoxMapFormat(ConversionMode mode, ParadoxMapWriter.Game game) {
        if (mode == null || game == null) {
            throw new IllegalArgumentException("mode and game must not be null");
        }
        this.mode = mode;
        this.readDelegate = new ConversionModeFormat(mode);
        this.game = game;
    }

    @Override
    public String getId() {
        return mode.getId();
    }

    @Override
    public String getDisplayName() {
        return game.getDisplayName() + " 省份图（读+写）";
    }

    @Override
    public String getCategory() {
        return CATEGORY;
    }

    @Override
    public boolean canRead() {
        return true;
    }

    @Override
    public boolean canWrite() {
        return true;
    }

    // ---------------- 读取（委托给旧版模式） ----------------

    @Override
    public boolean collectReadInputs(InputCollector collector, ConversionContext ctx) {
        return readDelegate.collectReadInputs(collector, ctx);
    }

    @Override
    public List<PlotObject> readPlots(ConversionContext ctx, ProgressSink progress)
            throws IOException {
        return readDelegate.readPlots(ctx, progress);
    }

    @Override
    public String describeReadInputs() {
        return readDelegate.describeReadInputs();
    }

    @Override
    public boolean supportsPreserveProvinceIds() {
        return readDelegate.supportsPreserveProvinceIds();
    }

    // ---------------- 写入 ----------------

    @Override
    public boolean collectWriteInputs(InputCollector collector, ConversionContext ctx,
                                      List<PlotObject> plots) {
        File outputDir = collector.chooseFile(FileChooserSpec.saveDirectory(
            "[" + getDisplayName() + "] 选择输出目录（地图数据将写入其中）"));
        if (outputDir == null) {
            return false;
        }
        ctx.setOutputDirectory(outputDir);
        String name = outputDir.getName();
        ctx.setOutputName(name == null || name.isEmpty() ? "NewMap" : name);
        return collector.requireDirectory(outputDir);
    }

    @Override
    public void writePlots(PlotManager plots, ConversionContext ctx, ProgressSink progress)
            throws IOException {
        File outputDir = ctx.getOutputDirectory();
        if (outputDir == null) {
            throw new IOException("未选择输出目录");
        }
        ParadoxMapWriter.write(plots, outputDir, game, new ProgressAdapter(progress));
    }

    @Override
    public String describeWriteOutputs() {
        StringBuilder builder = new StringBuilder();
        builder.append("- ").append(game.getImageFileName())
            .append("：省份色块图（每省唯一 RGB）\n");
        builder.append("- ").append(game.getDefinitionPath())
            .append("：省份颜色→id/名称/地形定义\n");
        switch (game) {
            case IMPERATOR:
            case CRUSADER_KINGS3:
                builder.append("- default.map：海洋、湖泊与不可通行分组\n");
                break;
            case VICTORIA3:
                builder.append("- default.map：sea_starts/lakes 颜色分组\n");
                builder.append("- state_regions/：最小的州区域定义\n");
                break;
            default:
                break;
        }
        builder.append("\n导出后可直接作为同名游戏的 map/ 目录使用，"
            + "也可被本工具重新读回。");
        return builder.toString();
    }

    /** {@link ProgressSink} → {@link ParadoxMapWriter.ProgressCallback}。 */
    private static final class ProgressAdapter
            implements ParadoxMapWriter.ProgressCallback {

        private final ProgressSink sink;

        private ProgressAdapter(ProgressSink sink) {
            this.sink = sink;
        }

        @Override
        public void onProgress(int current, int total, String stage) {
            if (sink != null) {
                sink.setStatus(stage);
            }
        }

        @Override
        public boolean isCancelled() {
            return false;
        }
    }
}
