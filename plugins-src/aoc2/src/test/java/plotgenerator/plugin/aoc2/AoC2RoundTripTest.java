package plotgenerator.plugin.aoc2;

import java.awt.Color;
import java.awt.Graphics2D;
import java.awt.geom.Point2D;
import java.awt.image.BufferedImage;
import java.io.ByteArrayInputStream;
import java.io.ByteArrayOutputStream;
import java.io.DataInputStream;
import java.io.File;
import java.io.FileOutputStream;
import java.io.IOException;
import java.io.ObjectInputStream;
import java.io.OutputStreamWriter;
import java.io.Writer;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collections;
import java.util.List;
import java.util.regex.Matcher;
import java.util.regex.Pattern;
import java.util.zip.Inflater;

import javax.imageio.ImageIO;

import age.of.civilizations2.jakowski.lukasz.Province_Border_GameData;
import age.of.civilizations2.jakowski.lukasz.Province_GameData2;
import plotgenerator.core.PlotObject;
import plotgenerator.core.PlotType;
import plotgenerator.importer.ParadoxMapImporter;
import plotgenerator.plugin.ConversionContext;
import plotgenerator.plugin.FileChooserSpec;
import plotgenerator.plugin.InputCollector;

/**
 * AoC2 插件自测（不依赖 JUnit，直接 main 运行）。
 *
 * <p><b>读侧</b>（MAP_POINTS.txt / mapAoC2_v2.txt / definition.csv）覆盖：
 * 简单孔洞、桥接飞地、桥接孔洞、仅 editor_data 的目录、
 * 0 基 definition.csv 对齐、色块图导入模式。</p>
 *
 * <p><b>读侧</b>（游戏内地图目录 data/provinces/&lt;id&gt; + province_names/names）
 * 覆盖：导出→再导入闭环、孔洞还原、陆海湖泊分类、含空格的省份名称、
 * 无几何省份跳过、目录布局自动识别。</p>
 *
 * <p><b>写侧</b>输出游戏内地图目录（与 {@code example/aoc2/Europe/} 同构），
 * 核对：目录结构、省份序列化文件、比例遮罩（zlib + 0xFFFE）、
 * config.json、省份名称、城市与区域分组、湖泊判定。</p>
 */
public class AoC2RoundTripTest {

    private static int failures = 0;

    public static void main(String[] args) throws Exception {
        File temp = createTempDir("aoc2test");

        // 读侧（导入：AoC2 编辑器格式 → 地块）
        testDonutHole(temp);
        testBridgedIslands(temp);
        testBridgedHole(temp);
        testEditorDataOnly(temp);
        testZeroBasedDefinitions(temp);
        testRasterImportMode(temp);

        // 读侧（导入：AoC2 游戏内地图目录 → 地块，与导出产物同构）
        testIngameReadSimple(temp);
        testIngameReadHole(temp);
        testIngameReadLake(temp);
        testIngameReadNames(temp);
        testIngameReadDegenerate(temp);
        testIngameLayoutDetection(temp);

        // 写侧（导出：地块 → AoC2 游戏内地图目录）
        testSimpleMap(temp);
        testScenarioPlayable(temp);
        testWaterProvince(temp);
        testBorderSharing(temp);
        testNegativeCoordinates(temp);
        testDegenerateProvince(temp);
        testLakeProvince(temp);
        testHolePreservation(temp);

        // 写侧：游戏加载地图时的硬性约束（违反任一条都会让游戏闪退）
        testMapScaleAlwaysAvailable(temp);
        testTooLargeMapRejected(temp);
        testDanglingNeighborDropped(temp);
        testContinentClamped(temp);

        if (failures > 0) {
            System.out.println("FAILED: " + failures + " 个断言失败");
            System.exit(1);
        }
        System.out.println("ALL TESTS PASSED");
    }

    // ------------------------------------------------------------------
    // 读侧用例
    // ------------------------------------------------------------------

    private static void testDonutHole(File root) throws Exception {
        File mapDir = new File(root, "donut");
        mapDir.mkdirs();
        writePointsFile(new File(mapDir, "MAP_POINTS.txt"), new String[]{
                "0,200,200,0,50,150,150,50,50,0", "0,0,200,200,150,150,50,50,150,200"});

        List<PlotObject> plots = read(mapDir);
        check("donut: 省份数", plots.size() == 1);
        PlotObject p = plots.get(0);
        check("donut: 无定义时 id 取 1 基序号", p.getId() == 1);
        check("donut: 一个孔洞", p.getHoleCount() == 1);
        check("donut: 孔洞内不是陆地", !p.contains(point(100, 100)));
        check("donut: 环上是陆地", p.contains(point(25, 25)));
        check("donut: 面积=外-内",
                Math.abs(p.getArea() - (40000.0 - 10000.0)) < 1.0);
        System.out.println("[ok] 读：带孔洞省份（外环+孔洞）");
    }

    private static void testBridgedIslands(File root) throws Exception {
        File mapDir = new File(root, "islands");
        mapDir.mkdirs();
        // 手工构造桥接双飞地省份：A(0,0)(40,0)(40,40)(0,40) + B(100,0)(140,0)(140,40)(100,40)
        writePointsFile(new File(mapDir, "MAP_POINTS.txt"), new String[]{
                "0,40,40,0,100,140,140,100,100,0", "0,0,40,40,0,0,40,40,0,40"});
        try (Writer w = utf8(new File(mapDir, "definition.csv"))) {
            w.write("1;10;20;30;land;false;plains;0\n");
        }

        List<PlotObject> plots = read(mapDir);
        check("islands: 省份数", plots.size() == 1);
        PlotObject p = plots.get(0);
        check("islands: 飞地不变成孔洞", p.getHoleCount() == 0);
        check("islands: 岛 A", p.contains(point(20, 20)));
        check("islands: 岛 B", p.contains(point(120, 20)));
        check("islands: 两岛之间是海", !p.contains(point(70, 20)));
        check("islands: 颜色还原", p.getColorRGB() == 0x0A141E);
        System.out.println("[ok] 读：桥接双飞地省份（飞地不被误判为孔洞）");
    }

    private static void testBridgedHole(File root) throws Exception {
        File mapDir = new File(root, "bridgedhole");
        mapDir.mkdirs();
        // 外环 (0,0)(200,0)(200,200)(0,200) + 桥接孔洞 (50,150)(150,150)(150,50)(50,50)
        writePointsFile(new File(mapDir, "MAP_POINTS.txt"), new String[]{
                "0,200,200,0,50,150,150,50,50,0", "0,0,200,200,150,150,50,50,150,200"});

        List<PlotObject> plots = read(mapDir);
        check("bridgedhole: 省份数", plots.size() == 1);
        PlotObject p = plots.get(0);
        check("bridgedhole: 孔洞被还原", p.getHoleCount() == 1);
        check("bridgedhole: 孔洞内不是陆地", !p.contains(point(100, 100)));
        check("bridgedhole: 环上是陆地", p.contains(point(20, 20)));
        System.out.println("[ok] 读：桥接孔洞省份（孔洞被正确还原）");
    }

    private static void testEditorDataOnly(File root) throws Exception {
        File mapDir = new File(root, "editordata");
        File provDir = new File(mapDir, "editor_data/Provinces");
        provDir.mkdirs();
        writePointsFile(new File(provDir, "mapAoC2_v2.txt"), new String[]{
                "0,100,0", "0,100,100",
                "200,300,300,200", "200,200,300,300"});

        List<PlotObject> plots = read(mapDir);
        check("editordata: 从编辑器数据读取", plots.size() == 2);
        check("editordata: 省份 1 面积",
                Math.abs(plots.get(0).getArea() - 5000.0) < 1.0);
        check("editordata: 省份 2 面积",
                Math.abs(plots.get(1).getArea() - 10000.0) < 1.0);
        System.out.println("[ok] 读：仅 editor_data 的地图目录");
    }

    private static void testZeroBasedDefinitions(File root) throws Exception {
        File mapDir = new File(root, "zerobased");
        mapDir.mkdirs();
        writePointsFile(new File(mapDir, "MAP_POINTS.txt"), new String[]{
                "0,30,0", "0,30,30",
                "100,130,130,100", "100,100,130,130",
                "200,230,240,220,210", "200,200,210,230,230"});
        try (Writer w = utf8(new File(mapDir, "definition.csv"))) {
            w.write("0;255;0;0;sea;false;ocean;0\n");
            w.write("1;0;255;0;land;false;plains;3\n");
            w.write("2;0;0;255;land;true;forest;3\n");
        }

        List<PlotObject> plots = read(mapDir);
        check("zerobased: 3 个省份", plots.size() == 3);
        PlotObject p0 = findById(plots, 0);
        PlotObject p1 = findById(plots, 1);
        PlotObject p2 = findById(plots, 2);
        check("zerobased: id 0 是三角形", p0 != null && p0.getPointCount() == 3);
        check("zerobased: id 0 是海", p0 != null && p0.getType() == PlotType.WATER);
        check("zerobased: id 1 是正方形", p1 != null && p1.getPointCount() == 4);
        check("zerobased: id 1 颜色还原", p1 != null && p1.getColorRGB() == 0x00FF00);
        check("zerobased: id 2 是五边形", p2 != null && p2.getPointCount() == 5);
        check("zerobased: id 2 大陆编号",
                p2 != null && Integer.valueOf(3).equals(
                        p2.getProperty(AoC2MapReader.PROP_CONTINENT)));
        System.out.println("[ok] 读：0 基 definition.csv 的 ID 自动对齐");
    }

    private static void testRasterImportMode(File root) throws Exception {
        // 旧版 ConversionMode（色块图导入）：三块纯色 + definition.csv
        File mapDir = new File(root, "raster");
        mapDir.mkdirs();
        File image = new File(mapDir, "provinces.png");
        BufferedImage img = new BufferedImage(60, 20, BufferedImage.TYPE_INT_RGB);
        Graphics2D graphics = img.createGraphics();
        try {
            graphics.setColor(new Color(255, 0, 0));
            graphics.fillRect(0, 0, 20, 20);
            graphics.setColor(new Color(0, 255, 0));
            graphics.fillRect(20, 0, 20, 20);
            graphics.setColor(new Color(0, 0, 255));
            graphics.fillRect(40, 0, 20, 20);
        } finally {
            graphics.dispose();
        }
        ImageIO.write(img, "png", image);
        try (Writer w = utf8(new File(mapDir, "definition.csv"))) {
            w.write("1;255;0;0;land;false;plains;0\n");
            w.write("2;0;255;0;land;false;forest;0\n");
            w.write("3;0;0;255;sea;false;ocean;0\n");
        }

        AoC2MapMode mode = new AoC2MapMode();
        ConversionContext ctx = new ConversionContext();
        InputCollector collector = new FakeInputCollector(image);
        check("raster: 输入收集成功", mode.collectInputs(collector, ctx));
        check("raster: definition.csv 自动识别",
                ctx.getDefinitionFile() != null
                        && ctx.getDefinitionFile().getName().equals("definition.csv"));

        ParadoxMapImporter importer = new ParadoxMapImporter();
        mode.loadDefinitions(importer, ctx, message -> { });
        importer.loadProvinceImage(ctx.getMapImage());
        List<PlotObject> plots = importer.extractProvinces();
        check("raster: 矢量化出 3 个地块", plots != null && plots.size() == 3);
        System.out.println("[ok] 读：AoC2 色块图导入模式（真实矢量化引擎）");
    }

    // ------------------------------------------------------------------
    // 读侧用例：游戏内地图目录（data/provinces/<id> + province_names/names）
    // ------------------------------------------------------------------

    /** 「导出 → 再导入」闭环：写出的游戏内目录读回来应与原地块一致。 */
    private static void testIngameReadSimple(File root) throws Exception {
        File dir = new File(root, "ingame-simple");
        List<PlotObject> source = new ArrayList<>();
        PlotObject land = plot(1, "Alpha", PlotType.LAND, square(0, 0, 40, 40));
        land.setProperty(AoC2MapReader.PROP_TERRAIN, "plains");
        land.setProperty(AoC2MapReader.PROP_CONTINENT, 2);
        PlotObject sea = plot(2, "Bravo Sea", PlotType.WATER, square(40, 0, 80, 40));
        sea.setProperty(AoC2MapReader.PROP_TYPE, "sea");
        land.addNeighbor(2);
        sea.addNeighbor(1);
        source.add(land);
        source.add(sea);

        write(dir, source);

        List<PlotObject> back = new AoC2IngameReader().read(dir, null);
        check("ingame-simple: 省份数", back != null && back.size() == 2);
        PlotObject b1 = findById(back, 1);
        PlotObject b2 = findById(back, 2);
        check("ingame-simple: id 1 存在", b1 != null);
        check("ingame-simple: 名称", b1 != null && "Alpha".equals(b1.getName()));
        check("ingame-simple: 陆地类型", b1 != null && b1.getType() == PlotType.LAND);
        // 写出侧按「有没有海邻居」判定沿海，读回后海邻居在列表里 → 沿海
        check("ingame-simple: 沿海标记", b1 != null && Boolean.TRUE.equals(
                b1.getProperty(AoC2MapReader.PROP_COASTAL)));
        check("ingame-simple: 地形", b1 != null && "plains".equals(
                b1.getProperty(AoC2MapReader.PROP_TERRAIN)));
        check("ingame-simple: 大陆", b1 != null && Integer.valueOf(2).equals(
                b1.getProperty(AoC2MapReader.PROP_CONTINENT)));
        check("ingame-simple: 邻居", b1 != null && b1.getNeighbors().size() == 1
                && b1.getNeighbors().get(0) == 2);
        check("ingame-simple: 海洋类型", b2 != null && b2.getType() == PlotType.WATER);
        check("ingame-simple: 海洋不沿海", b2 != null && Boolean.FALSE.equals(
                b2.getProperty(AoC2MapReader.PROP_COASTAL)));
        check("ingame-simple: 几何一致",
                b1 != null && b1.getPointCount() == 4 && b1.contains(point(20, 20)));
        System.out.println("[ok] 读：游戏内地图目录（导出→再导入闭环）");
    }

    /** 孔洞在游戏内格式里被桥接进外环，读回时应重新拆出来。 */
    private static void testIngameReadHole(File root) throws Exception {
        File dir = new File(root, "ingame-hole");
        PlotObject donut = plot(1, "Donut", PlotType.LAND, square(0, 0, 100, 100));
        donut.addHoleBoundaryPoints(square(25, 25, 75, 75));

        write(dir, Arrays.asList(donut));

        List<PlotObject> back = new AoC2IngameReader().read(dir, null);
        PlotObject b = findById(back, 1);
        check("ingame-hole: 省份存在", b != null);
        check("ingame-hole: 孔洞还原", b != null && b.getHoleCount() == 1);
        check("ingame-hole: 孔洞内不是陆地", b != null && !b.contains(point(50, 50)));
        check("ingame-hole: 环上是陆地", b != null && b.contains(point(10, 10)));
        check("ingame-hole: 面积=外-内", b != null
                && Math.abs(b.getArea() - (10000.0 - 2500.0)) < 2.0);
        System.out.println("[ok] 读：游戏内格式的桥接孔洞还原");
    }

    /** 湖泊（iLevelOfPort = -3）读回后仍是水域且类型标记为 lake。 */
    private static void testIngameReadLake(File root) throws Exception {
        File dir = new File(root, "ingame-lake");
        PlotObject lake = plot(7, "Caspian", PlotType.WATER, square(0, 0, 50, 50));
        lake.setProperty(AoC2MapReader.PROP_TYPE, "lake");

        write(dir, Arrays.asList(lake));

        List<PlotObject> back = new AoC2IngameReader().read(dir, null);
        PlotObject b = findById(back, 7);
        check("ingame-lake: 水域", b != null && b.getType() == PlotType.WATER);
        check("ingame-lake: 类型为湖泊", b != null
                && "lake".equals(b.getProperty(AoC2MapReader.PROP_TYPE)));
        check("ingame-lake: 名称", b != null && "Caspian".equals(b.getName()));
        System.out.println("[ok] 读：湖泊省份（iLevelOfPort = -3）");
    }

    /** province_names/names 里含空格的名称、CRLF 行尾与文件缺失容错。 */
    private static void testIngameReadNames(File root) throws Exception {
        File dir = new File(root, "ingame-names");
        List<PlotObject> source = new ArrayList<>();
        source.add(plot(1, "New York", PlotType.LAND, square(0, 0, 40, 40)));
        source.add(plot(2, "Paris", PlotType.LAND, square(40, 0, 80, 40)));
        write(dir, source);

        // 写出侧用 LF；手动改成 CRLF 验证容错
        File names = namesFile(dir);
        byte[] raw = Files.readAllBytes(names.toPath());
        String crlf = new String(raw, StandardCharsets.UTF_8).replace("\n", "\r\n");
        Files.write(names.toPath(), crlf.getBytes(StandardCharsets.UTF_8));

        List<PlotObject> back = new AoC2IngameReader().read(dir, null);
        PlotObject b1 = findById(back, 1);
        check("ingame-names: 含空格的名称（CRLF）",
                b1 != null && "New York".equals(b1.getName()));

        // 名称文件缺失时，AoH2DE 会从 cities/*.json 里落在省份内的城市名回退
        Files.delete(names.toPath());
        List<PlotObject> back2 = new AoC2IngameReader().read(dir, null);
        PlotObject b2 = findById(back2, 2);
        check("ingame-names: 无名称文件时用城市名回退",
                b2 != null && "Paris".equals(b2.getName()));
        System.out.println("[ok] 读：省份名称（含空格、CRLF、缺失容错 + 城市名回退）");
    }

    /** 没有几何的省份（写出侧的退化用例）在读回时被跳过。 */
    private static void testIngameReadDegenerate(File root) throws Exception {
        File dir = new File(root, "ingame-degenerate");
        List<PlotObject> source = new ArrayList<>();
        source.add(plot(1, "Empty", PlotType.LAND, new ArrayList<>()));
        source.add(plot(2, "Real", PlotType.LAND, square(0, 0, 40, 40)));
        write(dir, source);

        List<PlotObject> back = new AoC2IngameReader().read(dir, null);
        check("ingame-degenerate: 无几何省份被跳过",
                back != null && back.size() == 1 && findById(back, 2) != null);
        System.out.println("[ok] 读：无几何省份被跳过（与编辑器格式的占位一致）");
    }

    /** collectReadInputs 应自动识别目录布局，readPlots 按布局分派。 */
    private static void testIngameLayoutDetection(File root) throws Exception {
        AoC2MapFormat format = new AoC2MapFormat();

        // 游戏内布局：有 data/provinces/<id>
        File ingameDir = new File(root, "detect-ingame");
        write(ingameDir, Arrays.asList(
                plot(1, "One", PlotType.LAND, square(0, 0, 40, 40))));
        ConversionContext ctx = new ConversionContext();
        boolean ok = format.collectReadInputs(new FakeInputCollector(ingameDir), ctx);
        check("detect: 游戏内目录被接受", ok);
        List<PlotObject> plots = format.readPlots(ctx, null);
        check("detect: 游戏内布局读出省份",
                plots != null && plots.size() == 1 && plots.get(0).getId() == 1);

        // 编辑器布局：有 MAP_POINTS.txt、无 data/provinces
        File editorDir = new File(root, "detect-editor");
        editorDir.mkdirs();
        writePointsFile(new File(editorDir, "MAP_POINTS.txt"),
                new String[]{"0,40,40,0", "0,0,40,40"});
        ctx = new ConversionContext();
        ok = format.collectReadInputs(new FakeInputCollector(editorDir), ctx);
        check("detect: 编辑器目录被接受", ok);
        plots = format.readPlots(ctx, null);
        check("detect: 编辑器布局读出省份（id 取 1 基序号）",
                plots != null && plots.size() == 1 && plots.get(0).getId() == 1);

        // 两种布局都没有的目录应被拒绝
        File emptyDir = new File(root, "detect-empty");
        emptyDir.mkdirs();
        ctx = new ConversionContext();
        check("detect: 空目录被拒绝",
                !format.collectReadInputs(new FakeInputCollector(emptyDir), ctx));
        System.out.println("[ok] 读：目录布局自动识别（游戏内 / 编辑器 / 拒绝空目录）");
    }

    // ------------------------------------------------------------------
    // 写侧用例
    // ------------------------------------------------------------------
    // 用例
    // ------------------------------------------------------------------

    private static void testSimpleMap(File root) throws Exception {
        File dir = new File(root, "simple");
        PlotObject land = plot(1, "Alpha", PlotType.LAND, square(10, 10, 60, 60));

        write(dir, Arrays.asList(land));

        checkStructure(dir);
        check("simple: config 省份数", configValue(dir, "NumberOfProvinces").equals("1"));
        check("simple: config 地图名", configValue(dir, "MapName").equals("simple"));
        check("simple: config Scenario", "main".equals(configValue(dir, "Scenario")));
        check("simple: config ProvinceNames", "true".equals(configValue(dir, "ProvinceNames")));
        check("simple: config ProvinceBorderNew",
                "true".equals(configValue(dir, "ProvinceBorderNew")));
        check("simple: config MapScaleExtra", "1.0".equals(configValue(dir, "MapScaleExtra")));
        // AoH2DE 的 province_names/names：行号 = 省份 id（id=1 在第 2 行）
        check("simple: 名称文件（行号=id）", "Alpha".equals(namesLine(dir, 1)));
        check("simple: 名称文件（缺失 id 为空行）", namesLine(dir, 0).isEmpty());

        Province_GameData2 data = readProvince(dir, 1);
        check("simple: 顶点数", data.lPointsX.size() == 4);
        check("simple: 无海邻居", data.lNeighboringSeaProvinces.isEmpty());
        check("simple: 内陆港口等级", data.iLevelOfPort == -1);
        check("simple: 地形", "plains".equals(data.provinceInfo.sTerrainTAG));
        check("simple: 首顶点", data.lPointsX.get(0).intValue() == 10);
        check("simple: regionId 回填", data.provinceInfo.iRegionID >= 0);

        int scale = readMapScale(dir);
        checkMask(dir, 1, scale);
        // 只写出一档比例遮罩（与 AoH2DE Earth 一致），清单只登记这一档
        check("simple: 比例清单只含 MapScale",
                readFile(new File(dir, "data/scales/provinces/Age_of_Civilizations"))
                        .equals(scale + ";"));
        check("simple: 未写多余比例目录",
                !new File(dir, "data/scales/provinces/3").exists());
        System.out.println("[ok] 简单地图：AoH2DE 结构、序列化省份、遮罩、config 全部正确");
    }

    private static void testScenarioPlayable(File root) throws Exception {
        File dir = new File(root, "scenario");
        List<PlotObject> plots = new ArrayList<>();
        for (int i = 0; i < 10; i++) {
            int x0 = (i % 5) * 40;
            int y0 = (i / 5) * 40;
            plots.add(plot(i, "Land" + i, PlotType.LAND, square(x0, y0, x0 + 40, y0 + 40)));
        }
        PlotObject sea = plot(10, "Ocean", PlotType.WATER, square(200, 0, 240, 80));
        plots.add(sea);
        write(dir, plots);

        List<String> tags = readScenarioTags(dir);
        check("scenario: 生成多个文明（上限 8）", tags.size() == 8);
        check("scenario: 标签均为原版文明", tags.contains("ger") && tags.contains("fra"));
        int[] owners = readScenarioOwners(dir, 11);
        boolean allLandOwned = true;
        java.util.Set<Integer> usedCivs = new java.util.HashSet<>();
        for (int i = 0; i < 10; i++) {
            if (owners[i] <= 0 || owners[i] > tags.size()) {
                allLandOwned = false;
            } else {
                usedCivs.add(Integer.valueOf(owners[i]));
            }
        }
        check("scenario: 全部陆地省份都有合法归属", allLandOwned);
        check("scenario: 每个文明都分到省份", usedCivs.size() == tags.size());
        check("scenario: 海洋省份无主", owners[10] == 0);
        String info = readFile(new File(dir, "scenarios/main/main_INFO.json"));
        check("scenario: INFO 无 BOM", !info.isEmpty() && info.charAt(0) == '{');
        check("scenario: INFO 文明数", info.contains("\"Civs\": " + tags.size()));
        System.out.println("[ok] 剧本：序列化 Scenario_GameData + 归属 + 多文明可开局");
    }

    private static void testWaterProvince(File root) throws Exception {
        File dir = new File(root, "water");
        PlotObject land = plot(1, "Coast", PlotType.LAND, square(0, 0, 50, 50));
        PlotObject sea = plot(2, "Bay", PlotType.WATER, square(50, 0, 100, 50));
        land.addNeighbor(2);
        sea.addNeighbor(1);

        write(dir, Arrays.asList(land, sea));

        Province_GameData2 landData = readProvince(dir, 1);
        Province_GameData2 seaData = readProvince(dir, 2);
        check("water: 陆地的海邻居", landData.lNeighboringSeaProvinces.size() == 1);
        check("water: 陆地无陆邻居", landData.lNeighboringProvinces.isEmpty());
        check("water: 沿海港口等级", landData.iLevelOfPort == 0);
        check("water: 海洋把全部邻居放进邻居列表",
            seaData.lNeighboringProvinces.size() == 1);
        check("water: 海洋的海邻居列表为空", seaData.lNeighboringSeaProvinces.isEmpty());
        check("water: 海洋港口等级", seaData.iLevelOfPort == -2);
        // AoH2DE 原版海洋省份的 sTerrainTAG 是空串（不是 null）
        check("water: 海洋地形为空串", "".equals(seaData.provinceInfo.sTerrainTAG));
        check("water: 陆地有与海省的边界",
            !landData.lProvinceBorder.isEmpty()
                && landData.lProvinceBorder.get(0).withProvinceID == 2);
        check("water: 边界顶点都在外环上",
            borderPointsAreSubset(landData, 2));
        check("water: 城市只有陆地省份", countCities(dir) == 1);
        // 剧本：陆地省份有主（1..N），海洋省份为 0（无主）
        int[] owners = readScenarioOwners(dir, 3);
        check("water: 陆地省份归属文明 1", owners[1] == 1);
        check("water: 海洋省份无主", owners[2] == 0);
        System.out.println("[ok] 陆海省份：邻居约定、地形与共享边界正确");
    }

    private static void testBorderSharing(File root) throws Exception {
        File dir = new File(root, "borders");
        PlotObject a = plot(1, "A", PlotType.LAND, square(0, 0, 40, 40));
        PlotObject b = plot(2, "B", PlotType.LAND, square(40, 0, 80, 40));
        a.addNeighbor(2);
        b.addNeighbor(1);

        write(dir, Arrays.asList(a, b));

        Province_GameData2 aData = readProvince(dir, 1);
        Province_GameData2 bData = readProvince(dir, 2);
        check("borders: A 有 1 条边界", aData.lProvinceBorder.size() == 1);
        check("borders: B 有 1 条边界", bData.lProvinceBorder.size() == 1);
        List<Short> ax = aData.lProvinceBorder.get(0).lPointsX;
        check("borders: 共享边为 2 个顶点", ax.size() == 2);
        check("borders: 共享边 X 坐标",
            ax.get(0).intValue() == 40 && ax.get(1).intValue() == 40);
        List<Short> ay = aData.lProvinceBorder.get(0).lPointsY;
        check("borders: 共享边 Y 坐标",
            ay.get(0).intValue() == 0 && ay.get(1).intValue() == 40);
        System.out.println("[ok] 两省共享边被识别为边界折线");
    }

    private static void testNegativeCoordinates(File root) throws Exception {
        File dir = new File(root, "negative");
        PlotObject plot = plot(1, "Shifted", PlotType.LAND, square(-30, -20, 20, 30));

        write(dir, Arrays.asList(plot));

        Province_GameData2 data = readProvince(dir, 1);
        check("negative: 坐标已平移为非负",
            data.lPointsX.get(0).intValue() == 0 && data.lPointsY.get(0).intValue() == 0);
        check("negative: 遮罩仍能解压", checkMask(dir, 1, 1));
        System.out.println("[ok] 负坐标被整体平移");
    }

    private static void testHolePreservation(File root) throws Exception {
        File dir = new File(root, "hole");
        PlotObject donut = plot(1, "Atoll", PlotType.LAND, square(0, 0, 100, 100));
        donut.addHoleBoundaryPoints(square(30, 30, 70, 70));

        write(dir, Arrays.asList(donut));

        Province_GameData2 data = readProvince(dir, 1);
        // 桥接环：外环 4 点 + 孔洞桥（孔洞 4 点 + 2 个桥锚点重复）+ 外环锚点
        check("hole: 桥接环顶点数 > 外环",
            data.lPointsX.size() > 4);
        check("hole: 孔洞顶点都在折线上",
            ringContains(data, 30, 30) && ringContains(data, 70, 70));
        // 遮罩：中央孔洞必须是「外部」
        check("hole: 遮罩中央为外部", !isMaskInside(dir, 1, 1, 50, 50));
        check("hole: 遮罩边缘为省份", isMaskInside(dir, 1, 1, 10, 10));
        System.out.println("[ok] 带孔洞省份被桥接写回，遮罩里孔洞保持镂空");
    }

    private static boolean ringContains(Province_GameData2 data, int x, int y) {
        for (int i = 0; i < data.lPointsX.size(); i++) {
            if (data.lPointsX.get(i) == x && data.lPointsY.get(i) == y) {
                return true;
            }
        }
        return false;
    }

    private static boolean isMaskInside(File dir, int provinceId, int level,
                                        int x, int y) throws Exception {
        File file = new File(dir, "data/scales/provinces/" + level + "/" + provinceId);
        byte[] raw = Files.readAllBytes(file.toPath());
        java.util.zip.Inflater inflater = new java.util.zip.Inflater(true);
        inflater.setInput(raw, 2, raw.length - 2);
        ByteArrayOutputStream out = new ByteArrayOutputStream();
        byte[] buffer = new byte[8192];
        while (!inflater.finished()) {
            int n = inflater.inflate(buffer);
            if (n == 0) break;
            out.write(buffer, 0, n);
        }
        inflater.end();
        byte[] payload = out.toByteArray();
        int width = (payload[0] & 0xFF) << 24 | (payload[1] & 0xFF) << 16
                | (payload[2] & 0xFF) << 8 | (payload[3] & 0xFF);
        if (x < 0 || y < 0 || x >= width) {
            return false;
        }
        int offset = 12 + (y * width + x) * 2;
        if (offset + 1 >= payload.length) {
            return false;
        }
        int value = ((payload[offset] & 0xFF) << 8) | (payload[offset + 1] & 0xFF);
        return value == 0xFFFE;
    }

    private static void testLakeProvince(File root) throws Exception {
        File dir = new File(root, "lake");
        PlotObject lake = plot(1, "Caspian", PlotType.WATER, square(0, 0, 50, 50));
        lake.setProperty(AoC2MapReader.PROP_TYPE, "lake");

        write(dir, Arrays.asList(lake));

        Province_GameData2 data = readProvince(dir, 1);
        check("lake: 湖泊港口等级为 -3", data.iLevelOfPort == -3);
        check("lake: 湖泊地形为空串", "".equals(data.provinceInfo.sTerrainTAG));
        check("lake: 水域增长率为 1.0",
            Math.abs(data.provinceInfo.fGrowthRate - 1.0f) < 1e-6);
        System.out.println("[ok] 湖泊省份（aoc2.type=lake）被识别为 -3");
    }

    private static void testDegenerateProvince(File root) throws Exception {
        File dir = new File(root, "degenerate");
        PlotObject plot = plot(1, "Empty", PlotType.LAND, new ArrayList<>());

        write(dir, Arrays.asList(plot));

        Province_GameData2 data = readProvince(dir, 1);
        check("degenerate: 省份文件仍可读", data != null);
        check("degenerate: 无顶点", data.lPointsX.isEmpty());
        check("degenerate: 遮罩存在且可解压", checkMask(dir, 1, 1, false));
        System.out.println("[ok] 退化省份不会让导出崩溃");
    }

    // ------------------------------------------------------------------
    // 写侧用例：游戏加载的硬性约束（导入游戏闪退的根因）
    // ------------------------------------------------------------------

    private static void testMapScaleAlwaysAvailable(File root) throws Exception {
        // 游戏按 config.json 的 MapScale 读取 data/scales/provinces/<MapScale>/，
        // 该等级必须真实存在，否则游戏加载地图时找不到遮罩会闪退
        // 公式：round(max(宽,高) / 600)，限制在 1..10
        int[][] cases = {{540, 540, 1}, {1080, 1080, 2}, {1620, 900, 3},
                {2260, 1854, 4}, {2700, 2700, 5}, {3240, 3240, 5},
                {4000, 2000, 7}, {4435, 2601, 7}, {17695, 8584, 10}};
        for (int[] c : cases) {
            File dir = new File(root, "scale-" + c[0]);
            write(dir, Arrays.asList(
                    plot(0, "A", PlotType.LAND, square(0, 0, 200, 200)),
                    plot(1, "B", PlotType.LAND,
                            square(c[0] - 200, c[1] - 200, c[0] - 1, c[1] - 1))));
            int scale = readMapScale(dir);
            check("mapScale: " + c[0] + "x" + c[1] + " -> " + c[2]
                    + "（实际 " + scale + "）", scale == c[2]);
            check("mapScale: " + c[0] + " 比例等级目录存在",
                    new File(dir, "data/scales/provinces/" + scale).isDirectory());
            check("mapScale: " + c[0] + " 清单登记该等级",
                    readFile(new File(dir, "data/scales/provinces/Age_of_Civilizations"))
                            .equals(scale + ";"));
        }
        System.out.println("[ok] MapScale 永远落在已写出的比例等级（1..10，单档）");
    }

    private static void testTooLargeMapRejected(File root) throws Exception {
        // 省份顶点是 short，超过 32767 会静默截断成负数，游戏必然闪退，必须拒绝
        File dir = new File(root, "toolarge");
        boolean thrown = false;
        try {
            write(dir, Collections.singletonList(
                    plot(0, "Big", PlotType.LAND, square(0, 0, 40000, 1000))));
        } catch (IOException ex) {
            thrown = true;
        }
        check("bounds: 超大地图被拒绝", thrown);
        System.out.println("[ok] 坐标超过 32767 的地图被明确拒绝，不再静默截断");
    }

    private static void testDanglingNeighborDropped(File root) throws Exception {
        // 邻居引用了不存在的省份，游戏按 id 解析时会越界，必须丢弃
        File dir = new File(root, "dangling");
        PlotObject a = plot(0, "A", PlotType.LAND, square(0, 0, 100, 100));
        a.setNeighbors(Arrays.asList(1, 99));
        write(dir, Arrays.asList(a, plot(1, "B", PlotType.LAND, square(100, 0, 200, 100))));

        Province_GameData2 data = readProvince(dir, 0);
        check("dangling: 邻居列表不含缺失省份 99",
                !data.lNeighboringProvinces.contains(Short.valueOf((short) 99)));
        check("dangling: 边界列表不含缺失省份 99", data.lProvinceBorder.stream()
                .noneMatch(b -> b.withProvinceID == 99));
        System.out.println("[ok] 指向不存在省份的邻接关系被丢弃");
    }

    private static void testContinentClamped(File root) throws Exception {
        // ContinentsPackage 固定 Earth6（0..6），越界的大陆编号会让游戏越界闪退
        File dir = new File(root, "continent");
        PlotObject a = plot(0, "A", PlotType.LAND, square(0, 0, 100, 100));
        a.setProperty(AoC2MapReader.PROP_CONTINENT, Integer.valueOf(42));
        write(dir, Collections.singletonList(a));

        Province_GameData2 data = readProvince(dir, 0);
        check("continent: 越界编号被回退到 0..6",
                data.provinceInfo.iContinentID >= 0
                        && data.provinceInfo.iContinentID <= 6);
        System.out.println("[ok] 超出 Earth6 范围的大陆编号被回退");
    }

    private static int readMapScale(File dir) throws Exception {
        String text = readFile(new File(dir, "config.json"));
        Matcher matcher = Pattern.compile("MapScale:\\s*(\\d+)").matcher(text);
        if (!matcher.find()) {
            return -1;
        }
        return Integer.parseInt(matcher.group(1));
    }

    // ------------------------------------------------------------------
    // 校验
    // ------------------------------------------------------------------

    private static void checkStructure(File dir) throws Exception {
        String[] dirs = {
                "army_boxes", "cities", "data/provinces", "data/scales/provinces",
                "data/predefined_borders", "data/wasteland_maps", "formable_civs",
                "province_names", "scenarios", "scenarios/main",
                "scenarios/main/events", "suggested_owners", "wonders",
                "wonders/images", "overlays/low", "overlays/high",
        };
        for (String path : dirs) {
            check("结构: 目录 " + path, new File(dir, path).isDirectory());
        }
        String[] files = {
                "config.json", "config_Mobile.json", "ico.png", "data/regions",
                "data/DefinedScales.json", "data/Lines_Sea.txt",
                "data/ProvinceNamePoints.json", "data/scales/provinces/Age_of_Civilizations",
                "data/wasteland_maps/Age_of_Civilizations", "data/wasteland_maps/default",
                "province_names/names", "cities/cities.json",
                "cities/cities_1.json", "cities/cities_2.json",
                "cities/cities_3.json", "cities/cities_4.json",
                "cities/mountains.json", "formable_civs/Age_of_Civilizations",
                "formable_civs/ind", "wonders/wonders.json",
                "scenarios/Age_of_Civilizations",
                "scenarios/main/main", "scenarios/main/main_PD", "scenarios/main/main_C",
                "scenarios/main/main_D", "scenarios/main/main_A", "scenarios/main/main_W",
                "scenarios/main/main_O", "scenarios/main/main_HRE",
                "scenarios/main/main_INFO.json", "scenarios/main/events/main_E",
                "scenarios/main/preview.png", "scenarios/main/previewSpecial.png",
        };
        for (String path : files) {
            check("结构: 文件 " + path, new File(dir, path).isFile());
        }
        for (String mask : new String[]{"desert_mask.png", "farm_mask.png",
                "forest_mask.png", "mountains_mask.png", "plains_mask.png"}) {
            check("结构: overlay high " + mask,
                    new File(dir, "overlays/high/" + mask).isFile());
            check("结构: overlay low " + mask,
                    new File(dir, "overlays/low/" + mask).isFile());
        }
        check("结构: 剧本清单", readFile(new File(dir,
                "scenarios/Age_of_Civilizations")).equals("main;"));
        check("结构: 可成立文明清单非空", readFile(new File(dir,
                "formable_civs/Age_of_Civilizations")).equals("ind;"));
        check("结构: 省份名称文件为行号格式（无 PROV 前缀）",
                !readFile(namesFile(dir)).contains("PROV "));
    }

    private static boolean checkMask(File dir, int provinceId, int level) throws Exception {
        return checkMask(dir, provinceId, level, true);
    }

    private static boolean checkMask(File dir, int provinceId, int level,
                                     boolean requireInside) throws Exception {
        File file = new File(dir, "data/scales/provinces/" + level + "/" + provinceId);
        if (!file.isFile()) {
            check("遮罩 " + level + "/" + provinceId + " 存在", false);
            return false;
        }
        byte[] raw = Files.readAllBytes(file.toPath());
        byte[] payload;
        try {
            Inflater inflater = new Inflater(true);
            inflater.setInput(raw, 2, raw.length - 2);
            ByteArrayOutputStream out = new ByteArrayOutputStream();
            byte[] buffer = new byte[8192];
            while (!inflater.finished()) {
                int n = inflater.inflate(buffer);
                if (n == 0) {
                    break;
                }
                out.write(buffer, 0, n);
            }
            inflater.end();
            payload = out.toByteArray();
        } catch (Exception e) {
            check("遮罩 " + level + "/" + provinceId + " 可解压", false);
            return false;
        }
        DataInputStream in = new DataInputStream(new ByteArrayInputStream(payload));
        int width = in.readInt();
        int height = in.readInt();
        int format = in.readInt();
        check("遮罩 " + level + "/" + provinceId + " 标记", format == 2);
        check("遮罩 " + level + "/" + provinceId + " 尺寸",
                width > 0 && height > 0 && payload.length == 12 + width * height * 2);
        boolean insideFound = false;
        boolean outsideFound = false;
        for (int i = 12; i + 1 < payload.length; i += 2) {
            int value = ((payload[i] & 0xFF) << 8) | (payload[i + 1] & 0xFF);
            if (value == 0xFFFE) {
                insideFound = true;
            } else if (value == 0) {
                outsideFound = true;
            } else {
                check("遮罩 " + level + "/" + provinceId + " 只含 0xFFFE/0x0000", false);
                return false;
            }
        }
        check("遮罩 " + level + "/" + provinceId + " 有省份像素", !requireInside || insideFound);
        // 某些整块填满的外包矩形可能没有外部像素，不强制要求
        return !requireInside || insideFound;
    }

    /** 读取 province_names/names 的第 index 行（行号 = 省份 id）。 */
    private static String namesLine(File dir, int index) throws Exception {
        String text = readFile(namesFile(dir));
        String[] lines = text.split("\r?\n", -1);
        return index < lines.length ? lines[index] : null;
    }

    /** 读取 main_PD 的 lProvinceOwners。 */
    private static int[] readScenarioOwners(File dir, int count) throws Exception {
        File file = new File(dir, "scenarios/main/main_PD");
        try (ObjectInputStream in = new ObjectInputStream(new ByteArrayInputStream(
                Files.readAllBytes(file.toPath())))) {
            Object obj = in.readObject();
            java.lang.reflect.Field field = obj.getClass().getDeclaredField("lProvinceOwners");
            field.setAccessible(true);
            @SuppressWarnings("unchecked")
            List<Integer> owners = (List<Integer>) field.get(obj);
            int[] result = new int[count];
            for (int i = 0; i < count && i < owners.size(); i++) {
                result[i] = owners.get(i).intValue();
            }
            return result;
        }
    }

    /** 读取 main（Scenario_GameData）并返回文明标签列表。 */
    private static List<String> readScenarioTags(File dir) throws Exception {
        File file = new File(dir, "scenarios/main/main");
        try (ObjectInputStream in = new ObjectInputStream(new ByteArrayInputStream(
                Files.readAllBytes(file.toPath())))) {
            Object obj = in.readObject();
            java.lang.reflect.Field field = obj.getClass().getDeclaredField("lCivsTags");
            field.setAccessible(true);
            @SuppressWarnings("unchecked")
            List<String> tags = (List<String>) field.get(obj);
            return new ArrayList<>(tags);
        }
    }

    private static Province_GameData2 readProvince(File dir, int id) throws Exception {
        File file = new File(dir, "data/provinces/" + id);
        try (ObjectInputStream in = new ObjectInputStream(new ByteArrayInputStream(
                Files.readAllBytes(file.toPath())))) {
            return (Province_GameData2) in.readObject();
        }
    }

    private static boolean borderPointsAreSubset(Province_GameData2 data, int neighborId) {
        List<Short> xs = new ArrayList<>(data.lPointsX);
        List<Short> ys = new ArrayList<>(data.lPointsY);
        for (Province_Border_GameData border : data.lProvinceBorder) {
            if (border.withProvinceID != neighborId) {
                continue;
            }
            for (int i = 0; i < border.lPointsX.size(); i++) {
                short x = border.lPointsX.get(i);
                short y = border.lPointsY.get(i);
                boolean found = false;
                for (int j = 0; j < xs.size(); j++) {
                    if (xs.get(j) == x && ys.get(j) == y) {
                        found = true;
                        break;
                    }
                }
                if (!found) {
                    return false;
                }
            }
        }
        return true;
    }

    private static String configValue(File dir, String key) throws Exception {
        String text = readFile(new File(dir, "config.json"));
        int index = text.indexOf(key + ":");
        if (index < 0) {
            return null;
        }
        int start = index + key.length() + 1;
        while (start < text.length() && (text.charAt(start) == ' '
                || text.charAt(start) == '"')) {
            start++;
        }
        int end = start;
        while (end < text.length()) {
            char c = text.charAt(end);
            if (c == ',' || c == '"' || c == '\n' || c == '\r' || c == '}') {
                break;
            }
            end++;
        }
        return text.substring(start, end).trim();
    }

    private static int countCities(File dir) throws Exception {
        String text = readFile(new File(dir, "cities/cities.json"));
        int count = 0;
        int index = 0;
        while ((index = text.indexOf("Name:", index)) >= 0) {
            count++;
            index += 6;
        }
        return count;
    }

    // ------------------------------------------------------------------
    // 工具
    // ------------------------------------------------------------------

    private static List<Point2D.Double> square(int x0, int y0, int x1, int y1) {
        List<Point2D.Double> points = new ArrayList<>();
        points.add(point(x0, y0));
        points.add(point(x1, y0));
        points.add(point(x1, y1));
        points.add(point(x0, y1));
        return points;
    }

    private static Point2D.Double point(double x, double y) {
        return new Point2D.Double(x, y);
    }

    private static PlotObject plot(int id, String name, PlotType type,
                                   List<Point2D.Double> boundary) {
        PlotObject plot = new PlotObject(id);
        plot.setName(name);
        plot.setType(type);
        plot.setBoundaryPoints(boundary);
        return plot;
    }

    private static void write(File dir, List<PlotObject> plots) throws Exception {
        new AoC2MapWriter(message -> { }).write(plots, dir, dir.getName());
    }

    private static List<PlotObject> read(File mapDir) throws Exception {
        File points = new File(mapDir, "MAP_POINTS.txt");
        if (!points.exists()) {
            points = new File(mapDir, "editor_data/Provinces/mapAoC2_v2.txt");
        }
        File definition = new File(mapDir, "definition.csv");
        return new AoC2MapReader().read(points,
                definition.exists() ? definition : null, null);
    }

    private static PlotObject findById(List<PlotObject> plots, int id) {
        for (PlotObject plot : plots) {
            if (plot.getId() == id) {
                return plot;
            }
        }
        return null;
    }

    private static void writePointsFile(File file, String[] pairs)
            throws Exception {
        try (Writer w = utf8(file)) {
            for (String pair : pairs) {
                w.write(pair);
                w.write("\n");
            }
        }
    }

    private static Writer utf8(File file) throws Exception {
        return new OutputStreamWriter(new FileOutputStream(file),
                StandardCharsets.UTF_8);
    }

    private static File namesFile(File dir) {
        return new File(dir, "province_names/names");
    }

    private static String readFile(File file) throws Exception {
        return new String(Files.readAllBytes(file.toPath()), StandardCharsets.UTF_8);
    }

    private static File createTempDir(String prefix) throws Exception {
        File base = new File(System.getProperty("java.io.tmpdir"), prefix);
        int suffix = 0;
        File dir;
        do {
            dir = new File(base, "run" + (suffix++));
        } while (dir.exists());
        if (!dir.mkdirs()) {
            throw new IllegalStateException("无法创建临时目录: " + dir);
        }
        System.out.println("测试输出目录: " + dir.getAbsolutePath());
        return dir;
    }

    private static void check(String name, boolean condition) {
        if (!condition) {
            failures++;
            System.out.println("  [断言失败] " + name);
        }
    }

    /** 测试用的 InputCollector：第一次 chooseFile 返回预设文件。 */
    private static final class FakeInputCollector implements InputCollector {

        private final File firstChoice;
        private int chooseCount = 0;

        FakeInputCollector(File firstChoice) {
            this.firstChoice = firstChoice;
        }

        @Override
        public File chooseFile(FileChooserSpec spec) {
            return chooseCount++ == 0 ? firstChoice : null;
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
            // 测试中不弹窗
        }

        @Override
        public File firstExistingFile(File... candidates) {
            for (File candidate : candidates) {
                if (candidate != null && candidate.isFile()) {
                    return candidate;
                }
            }
            return null;
        }

        @Override
        public File findFirstYmlFile(File... directories) {
            return null;
        }

        @Override
        public boolean confirmYesNo(String title, String message) {
            return true;
        }
    }
}
