package plotgenerator.plugin.builtin.feature;

import java.util.List;

import plotgenerator.core.PlotObject;
import plotgenerator.plugin.FeatureContext;
import plotgenerator.plugin.FeaturePlugin;

/**
 * 内置功能插件样板之二：按 ID 批量命名空名地块（修改操作）。
 *
 * <p>把项目中所有名称为空（或全空白）的地块命名为 {@code P<id>}。
 * 演示了 {@link FeaturePlugin} 的<b>修改</b>用法：执行后调用
 * {@link FeatureContext#markUnsavedChanges()} 标记项目已修改，
 * 并调用 {@link FeatureContext#refreshEditor()} 让图层树立即反映新名称。</p>
 *
 * @since 1.5.5
 */
public class AutoNameFeature implements FeaturePlugin {

    @Override
    public String getId() {
        return "builtin.auto_name";
    }

    @Override
    public String getDisplayName() {
        return "按 ID 批量命名空名地块";
    }

    @Override
    public String getCategory() {
        return "地块编辑";
    }

    @Override
    public String getDescription() {
        return "把所有名称为空（或全空白）的地块批量命名为 P<id>（例如 P1、P23）。\n"
            + "已有名称的地块保持不变。\n"
            + "前提：项目中至少有一个地块。会修改地块数据并标记项目为未保存。";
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

        context.getProgressSink().setStatus("正在扫描待命名的地块...");

        int renamed = 0;
        for (PlotObject plot : plots) {
            String name = plot.getName();
            if (name == null || name.trim().isEmpty()) {
                plot.setName("P" + plot.getId());
                renamed++;
            }
        }

        if (renamed == 0) {
            context.reportInfo(getDisplayName(),
                "没有需要命名的地块——全部 " + plots.size() + " 个地块都已有名称。");
            return;
        }

        context.markUnsavedChanges();
        context.refreshEditor();
        context.reportInfo(getDisplayName(),
            "已把 " + renamed + " 个空名地块命名为 P<id>。\n"
                + "项目已标记为未保存，可用「文件 → 保存」写回。");
    }
}
