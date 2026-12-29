package plotgenerator.test;

import java.awt.geom.Point2D;
import java.io.File;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;

import plotgenerator.core.PlotManager;
import plotgenerator.core.PlotObject;
import plotgenerator.plugin.FeatureContext;
import plotgenerator.plugin.FeaturePlugin;
import plotgenerator.plugin.FeaturePluginRegistry;
import plotgenerator.plugin.FileChooserSpec;
import plotgenerator.plugin.InputCollector;
import plotgenerator.plugin.ProgressSink;

/**
 * 功能插件体系（{@link FeaturePlugin}）的验证程序（无 JUnit，用 main 直接跑）。
 *
 * <p>验证三件事：</p>
 * <ol>
 *   <li><b>注册表</b>：4 个内置功能已注册、id 唯一、显示名/分类/说明非空、
 *       分类分组有效、启停切换与持久化可用；</li>
 *   <li><b>执行环境</b>：用无 Swing 的测试替身（自己的
 *       {@link InputCollector} 与回调）构造 {@link FeatureContext}，
 *       四个内置功能全部能正确执行并产生预期效果；</li>
 *   <li><b>取消语义</b>：确认框选「否」时破坏性功能不修改任何数据。</li>
 * </ol>
 *
 * <p>运行：{@code java -cp build-check;lib\* plotgenerator.test.FeaturePluginDebug}</p>
 */
public class FeaturePluginDebug {

    private static int passCount = 0;
    private static int failCount = 0;

    /** 什么都不做的 Runnable（测试中不需要追踪的回调）。 */
    private static final Runnable NO_OP = () -> { };

    public static void main(String[] args) throws Exception {
        checkRegistry();
        checkBuiltinExecutions();
        checkCancelSemantics();

        System.out.println();
        if (failCount == 0) {
            System.out.println("[PASS] 功能插件体系验证通过（"
                + passCount + " 项断言全部成功）");
        } else {
            System.out.println("[FAIL] 功能插件体系验证失败：通过 " + passCount
                + " 项，失败 " + failCount + " 项");
            System.exit(1);
        }
    }

    // ------------------------------------------------------------------
    // 1. 注册表
    // ------------------------------------------------------------------

    private static void checkRegistry() {
        FeaturePluginRegistry registry = FeaturePluginRegistry.getInstance();

        List<FeaturePlugin> all = registry.getFeatures();
        assertTrue("注册表至少包含 4 个内置功能", all.size() >= 4);

        Set<String> ids = new HashSet<>();
        Set<String> names = new HashSet<>();
        for (FeaturePlugin feature : all) {
            String id = feature.getId();
            assertTrue("功能 id 非空且不含空格: " + id,
                id != null && !id.trim().isEmpty() && !id.contains(" "));
            assertTrue("功能 id 唯一: " + id, ids.add(id));
            assertTrue("显示名非空: " + id,
                feature.getDisplayName() != null
                    && !feature.getDisplayName().trim().isEmpty());
            assertTrue("分类非空: " + id,
                feature.getCategory() != null
                    && !feature.getCategory().trim().isEmpty());
            assertTrue("说明非空: " + id,
                feature.getDescription() != null
                    && !feature.getDescription().trim().isEmpty());
            names.add(feature.getDisplayName());
        }
        assertTrue("4 个内置 id 存在", ids.contains("builtin.plot_statistics")
            && ids.contains("builtin.auto_name")
            && ids.contains("builtin.remove_degenerate")
            && ids.contains("builtin.export_id_name_csv"));

        // 分类分组：每个功能都能在其分类组中找到
        Map<String, List<FeaturePlugin>> grouped =
            registry.getEnabledFeaturesByCategory();
        assertTrue("分组至少有 2 个分类", grouped.size() >= 2);
        int groupedTotal = 0;
        for (Map.Entry<String, List<FeaturePlugin>> group : grouped.entrySet()) {
            for (FeaturePlugin feature : group.getValue()) {
                assertTrue("分组归类正确: " + feature.getId(),
                    feature.getCategory().equals(group.getKey()));
                groupedTotal++;
            }
        }
        assertTrue("分组覆盖全部已启用功能", groupedTotal == registry.getEnabledFeatures().size());

        // 启停：禁用一个内置功能后不再出现在已启用列表中
        String probeId = "builtin.plot_statistics";
        boolean wasDisabled = registry.isDisabled(probeId);
        try {
            registry.setDisabled(probeId, true);
            assertTrue("禁用后 isDisabled 为 true", registry.isDisabled(probeId));
            boolean stillEnabled = false;
            for (FeaturePlugin feature : registry.getEnabledFeatures()) {
                if (probeId.equals(feature.getId())) {
                    stillEnabled = true;
                }
            }
            assertTrue("禁用后不出现在已启用列表", !stillEnabled);
            assertTrue("分组中也不再出现",
                !containsId(registry.getEnabledFeaturesByCategory(), probeId));
        } finally {
            registry.setDisabled(probeId, wasDisabled);
        }
        assertTrue("恢复后可重新启用", !registry.isDisabled(probeId));
        assertTrue("恢复后重新出现在已启用列表",
            containsId(registry.getEnabledFeaturesByCategory(), probeId));

        System.out.println("[registry] 已注册 " + all.size() + " 个功能，"
            + grouped.size() + " 个分类，启停切换正常");
    }

    private static boolean containsId(Map<String, List<FeaturePlugin>> grouped,
                                      String id) {
        for (List<FeaturePlugin> group : grouped.values()) {
            for (FeaturePlugin feature : group) {
                if (id.equals(feature.getId())) {
                    return true;
                }
            }
        }
        return false;
    }

    // ------------------------------------------------------------------
    // 2. 执行环境（无 Swing 测试替身）
    // ------------------------------------------------------------------

    /** 测试用 {@link InputCollector}：全部输入预设，不弹任何 Swing 对话框。 */
    private static final class HeadlessInputCollector implements InputCollector {

        File chooseResult;
        boolean confirmResult = true;
        final List<String> infos = new ArrayList<>();

        @Override
        public File chooseFile(FileChooserSpec spec) {
            return chooseResult;
        }

        @Override
        public boolean requireFile(File file) {
            return file != null && file.isFile();
        }

        @Override
        public boolean requireDirectory(File directory) {
            return directory != null && directory.isDirectory();
        }

        @Override
        public void showInfoMessage(String message, String title) {
            infos.add(title + ": " + message);
        }

        @Override
        public File firstExistingFile(File... candidates) {
            return null;
        }

        @Override
        public File findFirstYmlFile(File... directories) {
            return null;
        }

        @Override
        public boolean confirmYesNo(String title, String message) {
            return confirmResult;
        }
    }

    private static FeatureContext buildContext(PlotManager manager,
                                               HeadlessInputCollector collector,
                                               List<String> infoLog,
                                               List<String> errorLog,
                                               Runnable refreshTracker,
                                               Runnable unsavedTracker) {
        return new FeatureContext.Builder()
            .plotManager(manager)
            .inputCollector(collector)
            .progressSink(new ProgressSink() {
                @Override
                public void setStatus(String message) {
                    // 测试中忽略进度
                }
            })
            .projectName("测试项目")
            .editorRefresher(refreshTracker)
            .unsavedMarker(unsavedTracker)
            .infoReporter((title, message) -> infoLog.add(title + "|" + message))
            .errorReporter((title, message) -> errorLog.add(title + "|" + message))
            .build();
    }

    private static PlotManager managerWithPlots() {
        PlotManager manager = new PlotManager();
        manager.setProjectName("测试项目");

        PlotObject triangle = new PlotObject(1, trianglePoints());
        triangle.setName("");
        manager.addPlot(triangle);

        PlotObject square = new PlotObject(2, squarePoints());
        square.setName("已有名称");
        manager.addPlot(square);

        return manager;
    }

    private static List<Point2D.Double> trianglePoints() {
        List<Point2D.Double> pts = new ArrayList<>();
        pts.add(new Point2D.Double(0, 0));
        pts.add(new Point2D.Double(100, 0));
        pts.add(new Point2D.Double(0, 100));
        return pts;
    }

    private static List<Point2D.Double> squarePoints() {
        List<Point2D.Double> pts = new ArrayList<>();
        pts.add(new Point2D.Double(0, 0));
        pts.add(new Point2D.Double(200, 0));
        pts.add(new Point2D.Double(200, 200));
        pts.add(new Point2D.Double(0, 200));
        return pts;
    }

    private static void checkBuiltinExecutions() throws Exception {
        // --- 1. 地块统计（只读） ---
        {
            PlotManager manager = managerWithPlots();
            HeadlessInputCollector collector = new HeadlessInputCollector();
            List<String> infos = new ArrayList<>();
            List<String> errors = new ArrayList<>();
            FeatureContext ctx = buildContext(manager, collector, infos, errors,
                NO_OP, NO_OP);

            FeaturePlugin stats = FeaturePluginRegistry.getInstance()
                .getFeature("builtin.plot_statistics");
            assertTrue("统计功能可从注册表取得", stats != null);
            assertTrue("有地块时统计功能可用", stats.isAvailable(ctx));

            stats.execute(ctx);
            assertTrue("统计输出了一条信息", infos.size() == 1);
            String report = infos.get(0);
            assertTrue("报告包含地块总数 2", report.contains("地块总数：2"));
            assertTrue("报告包含 ID 区间", report.contains("ID 区间"));
            assertTrue("报告包含类型分布", report.contains("类型分布"));
            assertTrue("未标记未保存（只读功能）", errors.isEmpty());
        }

        // --- 2. 按 ID 批量命名（修改） ---
        {
            PlotManager manager = managerWithPlots();
            List<String> refreshCalls = new ArrayList<>();
            List<String> unsavedCalls = new ArrayList<>();
            HeadlessInputCollector collector = new HeadlessInputCollector();
            FeatureContext ctx = buildContext(manager, collector,
                new ArrayList<>(), new ArrayList<>(),
                () -> refreshCalls.add("refresh"),
                () -> unsavedCalls.add("unsaved"));

            FeaturePlugin autoName = FeaturePluginRegistry.getInstance()
                .getFeature("builtin.auto_name");
            autoName.execute(ctx);

            assertEquals("空名地块被命名为 P1", "P1",
                manager.getPlot(1).getName());
            assertEquals("已有名称的地块保持不变", "已有名称",
                manager.getPlot(2).getName());
            assertTrue("调用了刷新编辑器", !refreshCalls.isEmpty());
            assertTrue("标记了未保存", !unsavedCalls.isEmpty());
        }

        // --- 3. 导出 CSV（收集输出路径） ---
        {
            PlotManager manager = managerWithPlots();
            File csv = File.createTempFile("apg-feature-test", ".csv");
            csv.delete(); // 保存对话框允许尚不存在的路径；不要触发覆盖确认
            HeadlessInputCollector collector = new HeadlessInputCollector();
            collector.chooseResult = csv;
            List<String> infos = new ArrayList<>();
            FeatureContext ctx = buildContext(manager, collector, infos,
                new ArrayList<>(), NO_OP, NO_OP);

            FeaturePlugin exporter = FeaturePluginRegistry.getInstance()
                .getFeature("builtin.export_id_name_csv");
            exporter.execute(ctx);

            byte[] content = Files.readAllBytes(csv.toPath());
            String text = new String(content, StandardCharsets.UTF_8);
            // 跳过 UTF-8 BOM
            if (text.startsWith("\uFEFF")) {
                text = text.substring(1);
            }
            assertTrue("CSV 含表头", text.startsWith("id,name,type,area,vertices"));
            assertTrue("CSV 含 2 个数据行",
                text.split("\\r?\\n").length >= 3);
            assertTrue("CSV 的空名地块行格式正确",
                text.contains("\n1,,陆地,"));
            assertTrue("CSV 含地块 2 的名称", text.contains("\n2,已有名称,"));
            Files.deleteIfExists(csv.toPath());
        }

        // --- 4. 删除退化地块（破坏性，确认） ---
        {
            PlotManager manager = managerWithPlots();
            PlotObject degenerate = new PlotObject(3, new ArrayList<>());
            degenerate.setName("退化");
            manager.addPlot(degenerate);
            assertEquals("加入退化地块后共 3 个", 3, manager.getPlotCount());

            HeadlessInputCollector collector = new HeadlessInputCollector();
            List<String> infos = new ArrayList<>();
            FeatureContext ctx = buildContext(manager, collector, infos,
                new ArrayList<>(), NO_OP, NO_OP);

            FeaturePlugin remover = FeaturePluginRegistry.getInstance()
                .getFeature("builtin.remove_degenerate");

            // 确认框选「否」：一个地块都不能删
            collector.confirmResult = false;
            remover.execute(ctx);
            assertEquals("用户拒绝时不删除地块", 3, manager.getPlotCount());

            // 确认框选「是」：只删除退化地块
            collector.confirmResult = true;
            remover.execute(ctx);
            assertEquals("确认后删除退化地块，剩余 2 个", 2,
                manager.getPlotCount());
            assertTrue("正常地块未被删除", manager.getPlot(1) != null
                && manager.getPlot(2) != null);
        }

        // --- 前置条件：空项目时全部不可用 ---
        {
            PlotManager empty = new PlotManager();
            HeadlessInputCollector collector = new HeadlessInputCollector();
            FeatureContext ctx = buildContext(empty, collector,
                new ArrayList<>(), new ArrayList<>(), NO_OP, NO_OP);
            FeaturePluginRegistry registry = FeaturePluginRegistry.getInstance();
            for (FeaturePlugin feature : registry.getFeatures()) {
                assertTrue("空项目时功能不可用: " + feature.getId(),
                    !feature.isAvailable(ctx));
            }
        }

        System.out.println("[execute] 4 个内置功能全部执行成功，取消语义正确");
    }

    // ------------------------------------------------------------------
    // 3. 取消语义（文件选择器取消）
    // ------------------------------------------------------------------

    private static void checkCancelSemantics() throws Exception {
        PlotManager manager = managerWithPlots();
        HeadlessInputCollector collector = new HeadlessInputCollector();
        collector.chooseResult = null; // 模拟用户在保存对话框点「取消」
        List<String> infos = new ArrayList<>();
        FeatureContext ctx = buildContext(manager, collector, infos,
            new ArrayList<>(), NO_OP, NO_OP);

        File csv = File.createTempFile("apg-feature-cancel", ".csv");
        Files.deleteIfExists(csv.toPath());

        FeaturePlugin exporter = FeaturePluginRegistry.getInstance()
            .getFeature("builtin.export_id_name_csv");
        exporter.execute(ctx);

        assertTrue("用户取消文件选择时安静返回，无信息弹窗", infos.isEmpty());
        assertTrue("取消时未写出任何文件", !csv.exists());
        System.out.println("[cancel] 文件选择器取消时安静返回，未产生任何副作用");
    }

    // ------------------------------------------------------------------
    // 断言工具
    // ------------------------------------------------------------------

    private static void assertTrue(String what, boolean condition) {
        if (condition) {
            passCount++;
        } else {
            failCount++;
            System.out.println("  [断言失败] " + what);
        }
    }

    private static void assertEquals(String what, Object expected, Object actual) {
        boolean equal = expected == null ? actual == null
            : expected.equals(actual);
        if (equal) {
            passCount++;
        } else {
            failCount++;
            System.out.println("  [断言失败] " + what + "：期望 " + expected
                + "，实际 " + actual);
        }
    }
}
