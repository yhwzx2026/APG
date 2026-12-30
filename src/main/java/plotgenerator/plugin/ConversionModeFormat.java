package plotgenerator.plugin;

import java.io.File;
import java.util.ArrayList;
import java.util.List;

import plotgenerator.core.PlotManager;
import plotgenerator.core.PlotObject;
import plotgenerator.importer.ParadoxMapImporter;

/**
 * 把旧的 {@link ConversionMode}（只描述「读取」一侧）适配为
 * 只读的 {@link MapFormat}。
 *
 * <p>适配后的格式：</p>
 * <ul>
 *   <li>{@link #canRead} 委托给模式的输入收集 + 定义加载 + 矢量化流程</li>
 *   <li>{@link #canWrite} 恒为 {@code false}（旧模式没有导出能力）</li>
 * </ul>
 *
 * <p>这样既有的 {@code ConversionMode} 插件（例如随附的 rawcolormap 示例）
 * 无需修改即可作为转换源参与新的「任意格式互转」体系。</p>
 */
public final class ConversionModeFormat implements MapFormat {

    private static final String CATEGORY = "地块转换模式（旧插件）";

    private final ConversionMode mode;

    public ConversionModeFormat(ConversionMode mode) {
        if (mode == null) {
            throw new IllegalArgumentException("mode must not be null");
        }
        this.mode = mode;
    }

    public ConversionMode getMode() {
        return mode;
    }

    @Override
    public String getId() {
        return mode.getId();
    }

    @Override
    public String getDisplayName() {
        return mode.getDisplayName();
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
        return false;
    }

    @Override
    public boolean collectReadInputs(InputCollector collector, ConversionContext ctx) {
        return mode.collectInputs(collector, ctx);
    }

    @Override
    public List<PlotObject> readPlots(ConversionContext ctx, ProgressSink progress)
            throws java.io.IOException {
        File mapImage = ctx.getMapImage();
        if (mapImage == null) {
            return new ArrayList<>();
        }

        ParadoxMapImporter importer = createImporter(ctx, progress);
        try {
            progress.setStatus("正在载入定义...");
            mode.loadDefinitions(importer, ctx, progress);

            progress.setStatus("正在读取 " + mapImage.getName() + "...");
            importer.loadProvinceImage(mapImage);

            return importer.extractProvinces();
        } finally {
            importer.releaseResources();
        }
    }

    @Override
    public String describeReadInputs() {
        return mode.describeExpectedInput();
    }

    @Override
    public boolean supportsPreserveProvinceIds() {
        return mode.supportsPreserveProvinceIds();
    }

    @Override
    public boolean collectWriteInputs(InputCollector collector, ConversionContext ctx,
                                      List<PlotObject> plots) {
        throw new UnsupportedOperationException(
            "旧版 ConversionMode 不支持导出: " + mode.getId());
    }

    @Override
    public void writePlots(PlotManager plots, ConversionContext ctx, ProgressSink progress) {
        throw new UnsupportedOperationException(
            "旧版 ConversionMode 不支持导出: " + mode.getId());
    }

    @Override
    public String describeWriteOutputs() {
        return "";
    }

    private ParadoxMapImporter createImporter(ConversionContext ctx, ProgressSink progress) {
        ParadoxMapImporter importer = new ParadoxMapImporter();
        Object sampleRate = ctx.getAttribute(ConversionEngine.ATTR_SAMPLE_RATE);
        Object tolerance = ctx.getAttribute(ConversionEngine.ATTR_BOUNDARY_TOLERANCE);
        if (sampleRate instanceof Integer) {
            importer.setSimplificationTolerance((Integer) sampleRate * 0.1);
        }
        if (tolerance instanceof Double) {
            importer.setBoundarySmoothness((Double) tolerance);
        }
        importer.setPreserveProvinceIds(ctx.isPreserveProvinceIds());
        importer.setProgressCallback(new ProgressSinkCallback(progress));
        return importer;
    }

    private static final class ProgressSinkCallback
            implements ParadoxMapImporter.ProgressCallback {

        private final ProgressSink sink;

        private ProgressSinkCallback(ProgressSink sink) {
            this.sink = sink;
        }

        @Override
        public void onProgress(int current, int total, String stage) {
            if (sink != null) {
                sink.setStatus(stage + " (" + current + "%)");
            }
        }
    }
}
