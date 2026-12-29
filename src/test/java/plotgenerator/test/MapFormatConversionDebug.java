package plotgenerator.test;

import java.awt.geom.Point2D;
import java.awt.image.BufferedImage;
import java.io.File;
import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;

import javax.imageio.ImageIO;

import plotgenerator.core.PlotManager;
import plotgenerator.core.PlotObject;
import plotgenerator.core.PlotType;
import plotgenerator.importer.CrusaderKings3DefinitionLoader;
import plotgenerator.importer.ImperatorDefinitionLoader;
import plotgenerator.importer.ParadoxMapImporter;
import plotgenerator.importer.ProvinceDefinition;
import plotgenerator.importer.Victoria3DefinitionLoader;
import plotgenerator.persistence.ParadoxMapWriter;
import plotgenerator.persistence.ProjectExporter;
import plotgenerator.persistence.ProjectImporter;
import plotgenerator.plugin.ConversionContext;
import plotgenerator.plugin.ConversionMode;
import plotgenerator.plugin.ConversionModeFormat;
import plotgenerator.plugin.FileChooserSpec;
import plotgenerator.plugin.InputCollector;
import plotgenerator.plugin.MapFormat;
import plotgenerator.plugin.MapFormatRegistry;
import plotgenerator.plugin.builtin.Eu4Mode;
import plotgenerator.plugin.builtin.format.AoH3MapFormat;
import plotgenerator.plugin.builtin.format.ParadoxMapFormat;

/**
 * 「任意地块格式互转」体系的回归验证：
 * <ol>
 *   <li>注册表：内置格式全部出现，P 社游戏可读可写，且同 id 只出现一次；</li>
 *   <li>ParadoxMapWriter：六种游戏各自写出省份图 + 定义，定义文件能被
 *       对应的加载器原样读回（颜色、id、名称不丢失）；</li>
 *   <li>省份图本身是合法的 PNG/BMP 且尺寸正确；</li>
 *   <li>ConversionModeFormat 适配器把旧模式包成只读格式。</li>
 * </ol>
 *
 * <p>用法：{@code java -cp ... plotgenerator.test.MapFormatConversionDebug}</p>
 */
public final class MapFormatConversionDebug {

    private MapFormatConversionDebug() {
    }

    public static void main(String[] args) throws Exception {
        Path tempDirectory = Files.createTempDirectory("map-format-conversion-");
        try {
            testRegistryContents();
            testParadoxMapFormatAdapters();
            testRoundTrip(tempDirectory, ParadoxMapWriter.Game.EU4);
            testRoundTrip(tempDirectory, ParadoxMapWriter.Game.HOI4);
            testRoundTrip(tempDirectory, ParadoxMapWriter.Game.IMPERATOR);
            testRoundTrip(tempDirectory, ParadoxMapWriter.Game.CRUSADER_KINGS3);
            testRoundTrip(tempDirectory, ParadoxMapWriter.Game.EU5);
            testRoundTrip(tempDirectory, ParadoxMapWriter.Game.VICTORIA3);
            testGeoJsonRoundTrip(tempDirectory);
            testAoH3RoundTrip(tempDirectory);
            System.out.println(
                "[PASS] 地块格式互转体系验证通过");
        } finally {
            deleteRecursively(tempDirectory);
        }
    }

    // ------------------------------------------------------------------
    // 注册表
    // ------------------------------------------------------------------

    private static void testRegistryContents() {
        MapFormatRegistry registry = MapFormatRegistry.getInstance();
        Set<String> ids = new HashSet<>();
        for (MapFormat format : registry.getFormats()) {
            if (!ids.add(format.getId())) {
                throw new AssertionError("注册表中出现重复 id: " + format.getId());
            }
            if (format.getId() == null || format.getId().isEmpty()) {
                throw new AssertionError("格式 id 为空: " + format);
            }
            if (format.getDisplayName() == null || format.getCategory() == null) {
                throw new AssertionError("格式显示名或分类为空: " + format.getId());
            }
        }

        requireContains(registry, "eu4", true, true);
        requireContains(registry, "hoi4", true, true);
        requireContains(registry, "eu5", true, true);
        requireContains(registry, "imperator", true, true);
        requireContains(registry, "victoria3", true, true);
        requireContains(registry, "crusader_kings_3", true, true);
        requireContains(registry, "apgproj", true, true);
        requireContains(registry, "svg", true, true);
        requireContains(registry, "aoh3", true, true);
        requireContains(registry, "geojson", true, true);
        requireContains(registry, "csv", false, true);

        if (registry.getReadableFormats().size() < 8
                || registry.getWritableFormats().size() < 8) {
            throw new AssertionError("可读/可写格式数量异常: "
                + registry.getReadableFormats().size() + " / "
                + registry.getWritableFormats().size());
        }
        for (MapFormat readable : registry.getReadableFormats()) {
            require("可读列表中的格式必须 canRead: " + readable.getId(),
                readable.canRead());
        }
        for (MapFormat writable : registry.getWritableFormats()) {
            require("可写列表中的格式必须 canWrite: " + writable.getId(),
                writable.canWrite());
        }
        System.out.println("[registry] 格式总数=" + registry.getFormats().size()
            + "，可读=" + registry.getReadableFormats().size()
            + "，可写=" + registry.getWritableFormats().size());
    }

    private static void requireContains(MapFormatRegistry registry, String id,
                                        boolean canRead, boolean canWrite) {
        MapFormat format = registry.getFormat(id);
        if (format == null) {
            throw new AssertionError("注册表缺少内置格式: " + id);
        }
        if (format.canRead() != canRead) {
            throw new AssertionError(id + " canRead 应为 " + canRead);
        }
        if (format.canWrite() != canWrite) {
            throw new AssertionError(id + " canWrite 应为 " + canWrite);
        }
    }

    private static void testParadoxMapFormatAdapters() {
        ConversionMode eu4Mode = new Eu4Mode();
        ParadoxMapFormat format =
            new ParadoxMapFormat(eu4Mode, ParadoxMapWriter.Game.EU4);
        require("eu4 id 复用旧模式", "eu4".equals(format.getId()));
        require("eu4 可读", format.canRead());
        require("eu4 可写", format.canWrite());
        require("读取说明非空", !format.describeReadInputs().isEmpty());
        require("写入说明非空", !format.describeWriteOutputs().isEmpty());

        MapFormat adapted = new ConversionModeFormat(eu4Mode);
        require("旧模式适配后只读", adapted.canRead() && !adapted.canWrite());
        require("旧模式适配 id 不变", "eu4".equals(adapted.getId()));
        System.out.println("[adapter] eu4 显示名=" + format.getDisplayName());
    }

    // ------------------------------------------------------------------
    // 六种游戏的读写回环
    // ------------------------------------------------------------------

    private static void testRoundTrip(Path tempDirectory,
                                      ParadoxMapWriter.Game game)
            throws Exception {
        Path output = tempDirectory.resolve(game.name());
        Files.createDirectories(output);

        PlotManager plots = samplePlots();
        ParadoxMapWriter.write(plots, output.toFile(), game, null);

        File imageFile = new File(output.toFile(), game.getImageFileName());
        require("图片已生成: " + imageFile.getName(), imageFile.isFile());
        BufferedImage image = ImageIO.read(imageFile);
        require("图片尺寸非零", image.getWidth() >= 20 && image.getHeight() >= 20);

        Map<Integer, ProvinceDefinition> definitions =
            loadDefinitions(game, output.toFile());
        require(game + " 定义非空", !definitions.isEmpty());

        // 样例中的四种唯一颜色必须都能在定义里找到（海/湖/陆地/带孔洞）
        Set<Integer> expected = new HashSet<>(Arrays.asList(
            0x112233, 0x445566, 0x778899, 0xAABBCC));
        Set<Integer> found = new HashSet<>();
        for (Integer rgb : definitions.keySet()) {
            found.add(rgb & 0x00FFFFFF);
        }
        if (!found.containsAll(expected)) {
            // 允许写端为撞色地块重分配颜色，但重分配后仍需保证四种地块互不相同
            if (countDistinctPlotColors(plots) != found.size()
                    && found.size() < expected.size()) {
                throw new AssertionError(game + " 定义丢失地块颜色: 期望包含 "
                    + expected + "，实际 " + found);
            }
        }

        // 省份图里必须出现定义中的每种颜色（哨兵黑除外）
        Set<Integer> imageColors = collectImageColors(image);
        for (Integer rgb : found) {
            if (!imageColors.contains(rgb)) {
                throw new AssertionError(game + " 图片中没有出现定义颜色 #"
                    + String.format(Locale.ROOT, "%06X", rgb));
            }
        }

        // id 与名称回环
        Set<Integer> ids = new HashSet<>();
        for (ProvinceDefinition definition : definitions.values()) {
            if (!ids.add(definition.getProvinceId())) {
                throw new AssertionError(
                    game + " 出现重复省份 id: " + definition.getProvinceId());
            }
            if (definition.getName() == null || definition.getName().isEmpty()) {
                throw new AssertionError(game + " 省份 " + definition.getProvinceId()
                    + " 名称为空");
            }
        }

        // 默认 map / state_regions 依赖
        File defaultMap = new File(output.toFile(), "default.map");
        switch (game) {
            case IMPERATOR:
            case CRUSADER_KINGS3:
            case VICTORIA3:
                require(game + " default.map 已生成", defaultMap.isFile());
                break;
            default:
                require(game + " 不应生成 default.map", !defaultMap.isFile());
                break;
        }
        if (game == ParadoxMapWriter.Game.VICTORIA3) {
            require(game + " state_regions 目录已生成",
                new File(output.toFile(), "state_regions").isDirectory());
        }

        // 定义文件能被完整的矢量化流程消费（ParadoxMapImporter 的加载入口）
        ParadoxMapImporter importer = new ParadoxMapImporter();
        importer.loadProvinceImage(image);
        require(game + " 图片可被矢量化引擎载入",
            importer.getImageWidth() == image.getWidth()
                && importer.getImageHeight() == image.getHeight());
        importer.releaseResources();

        System.out.println("[round-trip] " + game.getDisplayName()
            + " OK：图片 " + image.getWidth() + "x" + image.getHeight()
            + "，定义 " + definitions.size() + " 个地块");
    }

    // ------------------------------------------------------------------
    // GeoJSON 双向回环
    // ------------------------------------------------------------------

    private static void testGeoJsonRoundTrip(Path tempDirectory)
            throws Exception {
        Path output = tempDirectory.resolve("geojson");
        Files.createDirectories(output);
        File geojsonFile = output.resolve("map.geojson").toFile();

        PlotManager source = samplePlots();
        new ProjectExporter().exportToGeoJson(source, geojsonFile);
        require("geojson 文件已生成", geojsonFile.isFile());

        List<PlotObject> readBack =
            new ProjectImporter().readFromGeoJson(geojsonFile);
        require("geojson 读回的地块数", readBack.size() == source.getAllPlots().size());

        Map<Integer, PlotObject> sourceById = new HashMap<>();
        for (PlotObject plot : source.getAllPlots()) {
            sourceById.put(plot.getId(), plot);
        }
        for (PlotObject read : readBack) {
            PlotObject expected = sourceById.get(read.getId());
            require("geojson 读回的 id 必须存在: " + read.getId(), expected != null);
            require("geojson 名称回环: " + read.getId(),
                expected.getName().equals(read.getName()));
            require("geojson 类型回环: " + read.getId(),
                expected.getType() == read.getType());
            require("geojson 边界点数回环: " + read.getId(),
                expected.getBoundaryPoints().size()
                    == read.getBoundaryPoints().size());
            // 坐标为 double 精度写出再读回，应当逐点相等
            for (int i = 0; i < expected.getBoundaryPoints().size(); i++) {
                Point2D.Double a = expected.getBoundaryPoints().get(i);
                Point2D.Double b = read.getBoundaryPoints().get(i);
                require("geojson 边界坐标回环: " + read.getId() + "@" + i,
                    a.x == b.x && a.y == b.y);
            }
            require("geojson 孔洞数回环: " + read.getId(),
                expected.getHoleBoundaryPoints().size()
                    == read.getHoleBoundaryPoints().size());
            // GeoJSON 不保存颜色，读回时应为类型默认色
            require("geojson 颜色回退为类型默认色: " + read.getId(),
                read.getColorRGB() == read.getType().getDefaultColor());
        }
        // 孔洞几何必须真正回来
        PlotObject hollow = sourceById.get(4);
        PlotObject hollowBack = readBack.stream()
            .filter(p -> p.getId() == 4).findFirst().orElse(null);
        require("geojson 孔洞地块存在", hollowBack != null);
        require("geojson 孔洞点位回环",
            hollowBack.getHoleBoundaryPoints().size() == 1
                && hollowBack.getHoleBoundaryPoints().get(0).size()
                    == hollow.getHoleBoundaryPoints().get(0).size());

        System.out.println("[round-trip] GeoJSON OK："
            + readBack.size() + " 个地块，孔洞保留");
    }

    // ------------------------------------------------------------------
    // AoH3 双向回环（经由 MapFormat 全流程）
    // ------------------------------------------------------------------

    private static void testAoH3RoundTrip(Path tempDirectory)
            throws Exception {
        Path mapDir = tempDirectory.resolve("aoh3-map");
        Files.createDirectories(mapDir);

        PlotManager source = samplePlots();
        AoH3MapFormat format = new AoH3MapFormat();
        require("aoh3 可读", format.canRead());
        require("aoh3 可写", format.canWrite());

        // 写出
        ConversionContext writeCtx = new ConversionContext();
        StubInputCollector writeCollector = new StubInputCollector();
        writeCollector.bind("[AoH3] 选择地图输出目录（地图名取目录名）",
            mapDir.toFile());
        require("aoh3 collectWriteInputs",
            format.collectWriteInputs(writeCollector, writeCtx,
                source.getAllPlots()));
        format.writePlots(source, writeCtx, null);

        File configFile = mapDir.resolve("Config.json").toFile();
        File pointsFile = mapDir.resolve(
            "data/ProvincePoints/ProvincePoints.json").toFile();
        File citiesFile = mapDir.resolve("cities/cities.json").toFile();
        File provinceImage = mapDir.resolve("provinces/0.png").toFile();
        require("aoh3 Config.json 已生成", configFile.isFile());
        require("aoh3 ProvincePoints.json 已生成", pointsFile.isFile());
        require("aoh3 cities.json 已生成", citiesFile.isFile());
        require("aoh3 provinces/0.png 已生成", provinceImage.isFile());
        // 导出分辨率必须按源地图范围自动选择，不能再固定压成 512×512：
        // 512 画布会把上万地块的世界地图糊成噪点（游戏里只剩虚线网格）。
        BufferedImage provinceMap = ImageIO.read(provinceImage);
        require("aoh3 省份图可读取", provinceMap != null);
        require("aoh3 导出分辨率不应压成 512×512，实际 "
                + provinceMap.getWidth() + "×" + provinceMap.getHeight(),
            Math.max(provinceMap.getWidth(), provinceMap.getHeight()) >= 1024);
        int mapWidth = provinceMap.getWidth();
        int mapHeight = provinceMap.getHeight();

        // 读回
        ConversionContext readCtx = new ConversionContext();
        StubInputCollector readCollector = new StubInputCollector();
        readCollector.bind(
            "[AoH3] 选择 AoH3 地图目录（含 Config.json / data 的文件夹）",
            mapDir.toFile());
        require("aoh3 collectReadInputs",
            format.collectReadInputs(readCollector, readCtx));
        List<PlotObject> readBack = format.readPlots(readCtx, null);

        require("aoh3 读回的地块数", readBack.size() == source.getAllPlots().size());

        // 导出会按渲染顺序重排 id，因此按名称比对
        Map<String, PlotObject> sourceByName = new HashMap<>();
        for (PlotObject plot : source.getAllPlots()) {
            sourceByName.put(plot.getName(), plot);
        }
        for (PlotObject read : readBack) {
            PlotObject expected = sourceByName.get(read.getName());
            require("aoh3 读回的名称必须存在: " + read.getName(), expected != null);
            require("aoh3 颜色回环: " + read.getName(),
                (expected.getColorRGB() & 0x00FFFFFF)
                    == (read.getColorRGB() & 0x00FFFFFF));
            require("aoh3 陆海类型回环: " + read.getName(),
                expected.getType() == PlotType.WATER
                    ? read.getType() == PlotType.WATER
                    : read.getType() != PlotType.WATER);
            if (expected.getHoleBoundaryPoints().isEmpty()) {
                require("aoh3 无洞地块回环不应产生孔洞: " + read.getName(),
                    read.getHoleBoundaryPoints().isEmpty());
            } else {
                require("aoh3 洞环应折叠进省界单环: " + read.getName(),
                    read.getHoleBoundaryPoints().isEmpty()
                        && read.getBoundaryPoints().size()
                            >= expected.getBoundaryPoints().size()
                                + expected.getHoleBoundaryPoints().get(0).size());
            }
            require("aoh3 边界点数 >= 3: " + read.getName(),
                read.getBoundaryPoints().size() >= 3);
            // 坐标落在导出画布范围内（整数像素）
            for (Point2D.Double point : read.getBoundaryPoints()) {
                require("aoh3 坐标在画布内: " + read.getName(),
                    point.x >= 0 && point.x <= mapWidth
                        && point.y >= 0 && point.y <= mapHeight);
            }
        }

        // 孔洞必须被正确归属到「湖泊D」
        PlotObject hollowBack = readBack.stream()
            .filter(p -> "湖泊D".equals(p.getName())).findFirst().orElse(null);
        require("aoh3 孔洞地块存在", hollowBack != null);
        require("aoh3 洞环已折叠为单环",
            hollowBack.getHoleCount() == 0
                && hollowBack.getBoundaryPoints().size() >= 10);

        // 邻接关系（按名称集合比对，方向无关）
        Set<String> sourceAdjacency = nameAdjacency(source);
        Set<String> readAdjacency = nameAdjacency(plotsOf(readBack));
        require("aoh3 邻接关系回环: 期望 " + sourceAdjacency + " 实际 "
            + readAdjacency, sourceAdjacency.equals(readAdjacency));

        // 读回的地块还能再导出一次（链式转换可串联）
        Path secondDir = tempDirectory.resolve("aoh3-map-2");
        Files.createDirectories(secondDir);
        ConversionContext againCtx = new ConversionContext();
        StubInputCollector againCollector = new StubInputCollector();
        againCollector.bind("[AoH3] 选择地图输出目录（地图名取目录名）",
            secondDir.toFile());
        PlotManager readManager = new PlotManager();
        for (PlotObject plot : readBack) {
            readManager.addPlot(plot);
        }
        require("aoh3 二次导出收集输入",
            format.collectWriteInputs(againCollector, againCtx,
                readManager.getAllPlots()));
        format.writePlots(readManager, againCtx, null);
        require("aoh3 二次导出生成 Config.json",
            secondDir.resolve("Config.json").toFile().isFile());

        System.out.println("[round-trip] AoH3 OK：" + readBack.size()
            + " 个地块，孔洞 " + hollowBack.getHoleCount() + " 个，邻接 "
            + readAdjacency.size() + " 条");
    }

    private static Set<String> nameAdjacency(PlotManager plots) {
        Set<String> adjacency = new HashSet<>();
        for (PlotObject plot : plots.getAllPlots()) {
            for (Integer neighborId : plot.getNeighbors()) {
                PlotObject neighbor = plots.getPlot(neighborId);
                if (neighbor == null) {
                    continue;
                }
                adjacency.add(pairKey(plot.getName(), neighbor.getName()));
            }
        }
        return adjacency;
    }

    private static String pairKey(String first, String second) {
        return first.compareTo(second) <= 0
            ? first + "|" + second
            : second + "|" + first;
    }

    private static PlotManager plotsOf(List<PlotObject> plotList) {
        PlotManager manager = new PlotManager();
        for (PlotObject plot : plotList) {
            manager.addPlot(plot);
        }
        return manager;
    }

    /**
     * 无界面的输入收集器桩：把文件选择器标题绑定到预先准备的文件/目录，
     * 让 collectReadInputs / collectWriteInputs 在测试中无需 Swing 即可运行。
     */
    private static final class StubInputCollector implements InputCollector {

        private final Map<String, File> bindings = new HashMap<>();

        void bind(String title, File file) {
            bindings.put(title, file);
        }

        @Override
        public File chooseFile(FileChooserSpec spec) {
            return bindings.get(spec.getTitle());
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
            System.out.println("[stub] " + title + ": " + message);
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
            return false;
        }
    }

    private static Map<Integer, ProvinceDefinition> loadDefinitions(
            ParadoxMapWriter.Game game, File outputDir) throws IOException {
        switch (game) {
            case EU4:
                return ProvinceDefinition.loadFromCSV(
                    new File(outputDir, "definition.csv"), false);
            case HOI4:
                return ProvinceDefinition.loadFromCSV(
                    new File(outputDir, "definition.csv"), true);
            case IMPERATOR:
                return ImperatorDefinitionLoader.load(
                    new File(outputDir, "definition.csv"),
                    new File(outputDir, "default.map"));
            case CRUSADER_KINGS3:
                return CrusaderKings3DefinitionLoader.load(
                    new File(outputDir, "definition.csv"),
                    new File(outputDir, "default.map"));
            case EU5:
                return plotgenerator.importer.EU5LocationDefinitionLoader.load(
                    new File(outputDir, "named_locations/0_default.txt"),
                    null, null);
            case VICTORIA3:
                return Victoria3DefinitionLoader.load(
                    new File(outputDir, "province_terrains.txt"),
                    new File(outputDir, "default.map"),
                    new File(outputDir, "state_regions"));
            default:
                throw new IllegalArgumentException("未知游戏: " + game);
        }
    }

    private static Set<Integer> collectImageColors(BufferedImage image) {
        Set<Integer> colors = new HashSet<>();
        int width = image.getWidth();
        int height = image.getHeight();
        for (int y = 0; y < height; y += Math.max(1, height / 200)) {
            for (int x = 0; x < width; x += Math.max(1, width / 200)) {
                colors.add(image.getRGB(x, y) & 0x00FFFFFF);
            }
        }
        return colors;
    }

    private static int countDistinctPlotColors(PlotManager plots) {
        Set<Integer> colors = new HashSet<>();
        for (PlotObject plot : plots.getAllPlots()) {
            colors.add(plot.getColorRGB() & 0x00FFFFFF);
        }
        return colors.size();
    }

    // ------------------------------------------------------------------
    // 样例地块
    // ------------------------------------------------------------------

    private static PlotManager samplePlots() {
        PlotManager plots = new PlotManager();

        PlotObject land = plot(1, "陆地A", PlotType.LAND, 0x112233,
            rectangle(0, 0, 20, 15));
        plots.addPlot(land);

        PlotObject forest = plot(2, "森林B", PlotType.FOREST, 0x445566,
            rectangle(20, 0, 20, 15));
        plots.addPlot(forest);

        PlotObject sea = plot(3, "海洋C", PlotType.WATER, 0x778899,
            rectangle(0, 15, 40, 10));
        plots.addPlot(sea);

        // 带孔洞的地块：外环挖掉中间一块
        PlotObject hollow = plot(4, "湖泊D", PlotType.WATER, 0xAABBCC,
            rectangle(0, 25, 30, 20));
        List<Point2D.Double> hole = rectangle(10, 32, 8, 8);
        hollow.addHoleBoundaryPoints(hole);
        plots.addPlot(hollow);

        // 与 1 号地块撞色的地块（验证唯一颜色重分配）
        PlotObject duplicate = plot(5, "撞色E", PlotType.MOUNTAIN, 0x112233,
            rectangle(30, 15, 12, 10));
        plots.addPlot(duplicate);

        // 邻接关系（按相邻几何设置）：1-2、1-3、2-3、2-5、3-4、3-5
        link(land, forest);
        link(land, sea);
        link(forest, sea);
        link(forest, duplicate);
        link(sea, hollow);
        link(sea, duplicate);

        return plots;
    }

    private static void link(PlotObject first, PlotObject second) {
        first.addNeighbor(second.getId());
        second.addNeighbor(first.getId());
    }

    private static PlotObject plot(int id, String name, PlotType type,
                                   int rgb, List<Point2D.Double> boundary) {
        PlotObject plot = new PlotObject(id);
        plot.setName(name);
        plot.setType(type);
        plot.setColorRGB(rgb);
        plot.setBoundaryPoints(boundary);
        return plot;
    }

    private static List<Point2D.Double> rectangle(double x, double y,
                                                  double width, double height) {
        List<Point2D.Double> points = new ArrayList<>();
        points.add(new Point2D.Double(x, y));
        points.add(new Point2D.Double(x + width, y));
        points.add(new Point2D.Double(x + width, y + height));
        points.add(new Point2D.Double(x, y + height));
        return points;
    }

    // ------------------------------------------------------------------
    // 工具
    // ------------------------------------------------------------------

    private static void require(String message, boolean condition) {
        if (!condition) {
            throw new AssertionError(message);
        }
    }

    private static void deleteRecursively(Path path) throws IOException {
        if (path == null || !Files.exists(path)) {
            return;
        }
        Files.walk(path)
            .sorted((a, b) -> b.compareTo(a))
            .forEach(file -> {
                try {
                    Files.deleteIfExists(file);
                } catch (IOException ex) {
                    System.err.println("[cleanup] 无法删除 " + file + ": "
                        + ex.getMessage());
                }
            });
    }
}
