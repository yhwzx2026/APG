package plotgenerator.plugin.builtin.feature;

import java.util.ArrayList;
import java.util.List;

import plotgenerator.core.PlotObject;
import plotgenerator.plugin.FeatureContext;
import plotgenerator.plugin.FeaturePlugin;

/**
 * 内置功能插件样板之三：删除零面积退化地块（破坏性操作，带确认）。
 *
 * <p>找出面积近似为零或顶点数不足以构成多边形的地块，经用户确认后删除。
 * 演示了 {@link FeaturePlugin} 的<b>破坏性</b>用法：删除前通过
 * {@link plotgenerator.plugin.InputCollector#confirmYesNo} 让用户确认；
 * 用户选「否」时安静返回，不删除任何东西。</p>
 *
 * <p>判定规则（任一满足即视为退化）：</p>
 * <ul>
 *   <li>边界顶点数 &lt; 3（无法构成多边形）</li>
 *   <li>面积的绝对值 &lt; {@value #DEGENERATE_AREA_THRESHOLD}（退化为线段或点）</li>
 * </ul>
 *
 * @since 1.5.5
 */
public class RemoveDegeneratePlotsFeature implements FeaturePlugin {

    /** 面积绝对值小于此值即视为退化地块。 */
    private static final double DEGENERATE_AREA_THRESHOLD = 1.0;

    @Override
    public String getId() {
        return "builtin.remove_degenerate";
    }

    @Override
    public String getDisplayName() {
        return "删除零面积退化地块";
    }

    @Override
    public String getCategory() {
        return "地块编辑";
    }

    @Override
    public String getDescription() {
        return "找出边界顶点数不足 3 个、或面积近似为零的退化地块，确认后删除。\n"
            + "这类地块在矢量化中通常是噪声或追踪失败产物，导出时可能引发问题。\n"
            + "前提：项目中至少有一个地块。删除不可撤销，执行前会请求确认。";
    }

    @Override
    public boolean isAvailable(FeatureContext context) {
        return context != null
            && context.getPlotManager() != null
            && context.getPlotManager().getPlotCount() > 0;
    }

    @Override
    public void execute(FeatureContext context) {
        List<PlotObject> plots = context.getPlotManager().getAllPlots();
        if (plots.isEmpty()) {
            context.reportInfo(getDisplayName(), "当前项目没有地块。");
            return;
        }

        context.getProgressSink().setStatus("正在扫描退化地块...");

        List<PlotObject> degenerate = new ArrayList<>();
        List<Integer> degenerateIds = new ArrayList<>();
        for (PlotObject plot : plots) {
            boolean tooFewPoints = plot.getPointCount() < 3;
            boolean zeroArea =
                Math.abs(plot.getArea()) < DEGENERATE_AREA_THRESHOLD;
            if (tooFewPoints || zeroArea) {
                degenerate.add(plot);
                degenerateIds.add(plot.getId());
            }
        }

        if (degenerate.isEmpty()) {
            context.reportInfo(getDisplayName(),
                "没有发现退化地块——全部 " + plots.size()
                    + " 个地块的顶点数与面积均正常。");
            return;
        }

        StringBuilder sb = new StringBuilder();
        sb.append("发现 ").append(degenerate.size()).append(" 个退化地块：\n");
        int shown = Math.min(degenerate.size(), 10);
        for (int i = 0; i < shown; i++) {
            PlotObject plot = degenerate.get(i);
            sb.append("  · ID ").append(plot.getId()).append("：")
                .append(plot.getPointCount()).append(" 个顶点，面积 ")
                .append(String.format(java.util.Locale.ROOT, "%.2f",
                    Math.abs(plot.getArea()))).append('\n');
        }
        if (degenerate.size() > shown) {
            sb.append("  · ……（其余 ")
                .append(degenerate.size() - shown).append(" 个略）\n");
        }
        sb.append("\n确定删除这些地块吗？此操作不可撤销。");

        if (!context.getInputCollector().confirmYesNo(getDisplayName() + "（"
                + degenerate.size() + " 个）", sb.toString())) {
            return; // 用户取消
        }

        context.getProgressSink().setStatus(
            "正在删除 " + degenerate.size() + " 个退化地块...");
        context.getPlotManager().deletePlots(degenerateIds);

        context.markUnsavedChanges();
        context.refreshEditor();
        context.reportInfo(getDisplayName(),
            "已删除 " + degenerate.size() + " 个退化地块，剩余 "
                + context.getPlotManager().getPlotCount() + " 个地块。");
    }
}
