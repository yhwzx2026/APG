package plotgenerator.plugin.builtin.feature;

import java.util.List;
import java.util.Map;

import plotgenerator.core.PlotObject;
import plotgenerator.core.PlotType;
import plotgenerator.plugin.FeatureContext;
import plotgenerator.plugin.FeaturePlugin;

/**
 * 内置功能插件样板之一：地块统计报告（只读）。
 *
 * <p>统计当前项目的地块数量、ID 区间、面积分布、类型分布、名称覆盖率与邻接计算覆盖率，
 * 以信息对话框展示。演示了 {@link FeaturePlugin} 的只读用法：
 * {@link #isAvailable} 只要求项目里有地块，{@link #execute} 不修改任何数据，
 * 通过 {@link FeatureContext#reportInfo} 输出多行结果。</p>
 *
 * @since 1.5.5
 */
public class PlotStatisticsFeature implements FeaturePlugin {

    @Override
    public String getId() {
        return "builtin.plot_statistics";
    }

    @Override
    public String getDisplayName() {
        return "地块统计报告";
    }

    @Override
    public String getCategory() {
        return "地块分析";
    }

    @Override
    public String getDescription() {
        return "统计当前项目的地块数量、ID 区间、面积分布（最大/最小/平均）、\n"
            + "类型分布、名称覆盖率与邻接关系计算覆盖率。\n"
            + "前提：项目中至少有一个地块。只读操作，不修改任何数据。";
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

        context.getProgressSink().setStatus("正在统计 " + plots.size() + " 个地块...");

        int minId = Integer.MAX_VALUE;
        int maxId = Integer.MIN_VALUE;
        int named = 0;
        int withNeighbors = 0;
        int withHoles = 0;
        double minArea = Double.POSITIVE_INFINITY;
        double maxArea = Double.NEGATIVE_INFINITY;
        double totalArea = 0.0;
        Map<PlotType, Integer> typeCount = new java.util.EnumMap<>(PlotType.class);

        for (PlotObject plot : plots) {
            minId = Math.min(minId, plot.getId());
            maxId = Math.max(maxId, plot.getId());
            double area = Math.abs(plot.getArea());
            totalArea += area;
            minArea = Math.min(minArea, area);
            maxArea = Math.max(maxArea, area);
            String name = plot.getName();
            if (name != null && !name.trim().isEmpty()) {
                named++;
            }
            if (plot.getNeighbors() != null && !plot.getNeighbors().isEmpty()) {
                withNeighbors++;
            }
            if (plot.getHoleCount() > 0) {
                withHoles++;
            }
            typeCount.merge(plot.getType(), 1, Integer::sum);
        }

        StringBuilder sb = new StringBuilder();
        sb.append("地块总数：").append(plots.size()).append('\n');
        sb.append("ID 区间：").append(minId).append(" ~ ").append(maxId);
        int span = maxId - minId + 1;
        if (span > plots.size()) {
            sb.append("（区间内有 ").append(span - plots.size()).append(" 个空缺 ID）");
        }
        sb.append('\n');
        sb.append("总面积：").append(formatArea(totalArea)).append('\n');
        sb.append("面积范围：").append(formatArea(minArea)).append(" ~ ")
            .append(formatArea(maxArea)).append("，平均 ")
            .append(formatArea(totalArea / plots.size())).append('\n');
        sb.append("已命名地块：").append(named).append(" / ").append(plots.size());
        if (named < plots.size()) {
            sb.append("（").append(plots.size() - named).append(" 个名称为空）");
        }
        sb.append('\n');
        sb.append("已计算邻接关系：").append(withNeighbors).append(" / ")
            .append(plots.size()).append('\n');
        sb.append("含孔洞的地块：").append(withHoles).append('\n');
        sb.append("类型分布：");
        boolean first = true;
        for (Map.Entry<PlotType, Integer> entry : typeCount.entrySet()) {
            if (entry.getValue() == 0) {
                continue;
            }
            if (!first) {
                sb.append("、");
            }
            first = false;
            sb.append(entry.getKey().getDisplayName()).append(' ')
                .append(entry.getValue());
        }

        context.reportInfo(getDisplayName() + "（" + plots.size() + " 个地块）",
            sb.toString());
    }

    private static String formatArea(double area) {
        if (area >= 1_000_000) {
            return String.format(java.util.Locale.ROOT, "%,.2f km²(地图单位)",
                area / 1_000_000);
        }
        if (area >= 10_000) {
            return String.format(java.util.Locale.ROOT, "%,.1f 万单位²",
                area / 10_000);
        }
        return String.format(java.util.Locale.ROOT, "%,.0f 单位²", area);
    }
}
