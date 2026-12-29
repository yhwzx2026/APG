package plotgenerator.driver;

import java.io.File;
import java.io.IOException;
import java.lang.reflect.Method;
import java.util.List;

import plotgenerator.core.PlotManager;
import plotgenerator.core.PlotObject;
import plotgenerator.plugin.ConversionContext;
import plotgenerator.plugin.MapFormat;
import plotgenerator.plugin.ProgressSink;

/**
 * 无头驱动：AoH3 地图目录 -> AoC2 地图目录。
 *
 * <p>绕过 GUI，直接调用内置 AoH3MapFormat.readPlots() 与 aoc2 插件
 * AoC2MapWriter.write()，用反射加载插件 jar 中的格式实现，
 * 避免对 Swing 的任何依赖。</p>
 */
public final class HeadlessConvert {

    public static void main(String[] args) throws Exception {
        if (args.length < 2) {
            System.err.println("usage: HeadlessConvert <sourceMapDir> <outputDir>");
            System.exit(2);
            return;
        }
        File sourceDir = new File(args[0]);
        File outputDir = new File(args[1]);
        if (!sourceDir.isDirectory()) {
            System.err.println("[fatal] 源地图目录不存在: " + sourceDir);
            System.exit(2);
            return;
        }

        String mapName = args.length >= 3 ? args[2] : outputDir.getName();

        ProgressSink progress = new ProgressSink() {
            @Override
            public void setStatus(String status) {
                System.out.println("[progress] " + status);
            }
        };

        // ---- 1. 读取 AoH3 源（反射，避免编译期依赖内部类）----
        System.out.println("[step1] 读取 AoH3 源地图: " + sourceDir);
        Class<?> aoh3Cls = Class.forName("plotgenerator.plugin.builtin.format.AoH3MapFormat");
        Object aoh3 = aoh3Cls.getDeclaredConstructor().newInstance();
        Method readPlots = aoh3Cls.getMethod("readPlots", ConversionContext.class, ProgressSink.class);

        ConversionContext ctx = new ConversionContext();
        ctx.setAttribute("aoh3.mapDir", sourceDir);

        @SuppressWarnings("unchecked")
        List<PlotObject> plots = (List<PlotObject>) readPlots.invoke(aoh3, ctx, progress);
        if (plots == null || plots.isEmpty()) {
            System.err.println("[fatal] 读取到 0 个地块，源地图为空或解析失败");
            System.exit(3);
            return;
        }
        System.out.println("[step1] 读取完成: " + plots.size() + " 个地块");

        // ---- 2. 写出 AoC2（走插件 MapFormat 的公开 writePlots 接口）----
        System.out.println("[step2] 写出 AoC2 地图到: " + outputDir + " (mapName=" + mapName + ")");
        Class<?> fmtCls = Class.forName("plotgenerator.plugin.aoc2.AoC2MapFormat");
        Object fmt = fmtCls.getDeclaredConstructor().newInstance();
        Method writePlots = fmtCls.getMethod("writePlots",
                PlotManager.class, ConversionContext.class, ProgressSink.class);

        PlotManager manager = new PlotManager();
        for (PlotObject plot : plots) {
            manager.addPlot(plot);
        }
        System.out.println("[step2] PlotManager 装入 " + manager.getPlotCount() + " 个地块");

        ConversionContext outCtx = new ConversionContext();
        outCtx.setOutputDirectory(outputDir);
        outCtx.setOutputName(mapName);

        writePlots.invoke(fmt, manager, outCtx, progress);
        System.out.println("[done] 导出完成");
    }
}
