package plotgenerator.plugin;

import java.util.List;

import plotgenerator.core.PlotManager;
import plotgenerator.core.PlotObject;

/**
 * 「源格式 → 地块 → 目标格式」的转换引擎。
 *
 * <p>这是整个互转体系的唯一执行路径：任意两种格式之间的转换都被归约为
 * {@link MapFormat#readPlots} 与 {@link MapFormat#writePlots} 的拼接，
 * 内部以 {@link PlotObject} 列表作为中介。因此：</p>
 * <ul>
 *   <li>源只需 {@link MapFormat#canRead}，目标只需 {@link MapFormat#canWrite}；</li>
 *   <li>方向可交换（「反之亦然」），只要交换后的源/目标各自具备能力；</li>
 *   <li>插件提供的格式自动参与，无需在此注册任何分支。</li>
 * </ul>
 *
 * <p>引擎本身无状态、不接触 Swing；界面层（MainFrame 的转换对话框）负责
 * 收集输入、弹出进度条，并把 {@link ConversionContext} 在阶段间传递。</p>
 */
public final class ConversionEngine {

    /** 转换质量参数的上下文属性键：取样率（整数，1–50）。 */
    public static final String ATTR_SAMPLE_RATE = "sampleRate";

    /** 转换质量参数的上下文属性键：共享边界简化容差（像素，double）。 */
    public static final String ATTR_BOUNDARY_TOLERANCE = "boundaryTolerance";

    /** 转换质量参数的上下文属性键：是否使用 YML 翻译地名（Boolean）。 */
    public static final String ATTR_USE_YML_TRANSLATION = "useYmlTranslation";

    private final PlotManager plotManager;

    public ConversionEngine(PlotManager plotManager) {
        if (plotManager == null) {
            throw new IllegalArgumentException("plotManager must not be null");
        }
        this.plotManager = plotManager;
    }

    /**
     * 执行一次完整转换（工作线程调用）。
     *
     * <p>步骤：读取源格式地块 → 载入地块仓库 → 由目标格式写出。
     * 读取阶段得到的场地块会替换地块仓库的当前内容（与历史导入行为一致）。</p>
     *
     * @param source     源格式（必须 canRead）
     * @param readCtx    已完成输入收集的读取上下文
     * @param target     目标格式（必须 canWrite）
     * @param writeCtx   已完成输出收集的写入上下文
     * @return           转换出的地块数（&lt;0 或异常表示失败）
     */
    public int convert(MapFormat source, ConversionContext readCtx,
                       MapFormat target, ConversionContext writeCtx,
                       ProgressSink progress) throws java.io.IOException {
        if (source == null || !source.canRead()) {
            throw new IllegalArgumentException(
                "源格式不可读取: " + (source == null ? "null" : source.getId()));
        }
        if (target == null || !target.canWrite()) {
            throw new IllegalArgumentException(
                "目标格式不可写入: " + (target == null ? "null" : target.getId()));
        }

        progress.setStatus("正在从「" + source.getDisplayName() + "」读取地块...");
        List<PlotObject> plots = source.readPlots(readCtx, progress);
        if (plots == null || plots.isEmpty()) {
            throw new java.io.IOException(
                "源格式「" + source.getDisplayName() + "」没有识别到任何地块");
        }

        plotManager.clear();
        for (PlotObject plot : plots) {
            plotManager.addPlot(plot);
        }
        applyBackgroundImage(readCtx);

        progress.setStatus("正在写入「" + target.getDisplayName() + "」...");
        target.writePlots(plotManager, writeCtx, progress);

        progress.setStatus("转换完成：" + plots.size() + " 个地块");
        return plots.size();
    }

    /**
     * 只执行读取一侧（导入），不写出。用于「仅导入到编辑器」的场景。
     */
    public int readOnly(MapFormat source, ConversionContext ctx, ProgressSink progress)
            throws java.io.IOException {
        if (source == null || !source.canRead()) {
            throw new IllegalArgumentException(
                "源格式不可读取: " + (source == null ? "null" : source.getId()));
        }
        progress.setStatus("正在从「" + source.getDisplayName() + "」读取地块...");
        List<PlotObject> plots = source.readPlots(ctx, progress);
        if (plots == null || plots.isEmpty()) {
            throw new java.io.IOException(
                "源格式「" + source.getDisplayName() + "」没有识别到任何地块");
        }
        plotManager.clear();
        for (PlotObject plot : plots) {
            plotManager.addPlot(plot);
        }
        applyBackgroundImage(ctx);
        progress.setStatus("已载入 " + plots.size() + " 个地块");
        return plots.size();
    }

    /**
     * 把源格式通过 {@link ConversionContext#ATTR_BACKGROUND_IMAGE} 提供的
     * 背景图路径写入地块仓库（没有提供时清空，避免沿用上一次导入的底图）。
     */
    private void applyBackgroundImage(ConversionContext ctx) {
        Object value = ctx == null
            ? null : ctx.getAttribute(ConversionContext.ATTR_BACKGROUND_IMAGE);
        String path = null;
        if (value instanceof java.io.File) {
            path = ((java.io.File) value).getAbsolutePath();
        } else if (value != null) {
            String text = value.toString().trim();
            if (!text.isEmpty()) {
                path = text;
            }
        }
        plotManager.setBackgroundPath(path);
    }

    /**
     * 只执行写入一侧（导出），使用地块仓库中的当前地块。
     */
    public void writeOnly(MapFormat target, ConversionContext ctx, ProgressSink progress)
            throws java.io.IOException {
        if (target == null || !target.canWrite()) {
            throw new IllegalArgumentException(
                "目标格式不可写入: " + (target == null ? "null" : target.getId()));
        }
        if (plotManager.getPlotCount() == 0) {
            throw new java.io.IOException("当前没有可导出的地块");
        }
        progress.setStatus("正在写入「" + target.getDisplayName() + "」...");
        target.writePlots(plotManager, ctx, progress);
        progress.setStatus("导出完成");
    }
}
