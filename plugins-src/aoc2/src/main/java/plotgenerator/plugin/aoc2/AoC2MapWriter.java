package plotgenerator.plugin.aoc2;

import java.awt.Color;
import java.awt.Graphics2D;
import java.awt.RenderingHints;
import java.awt.geom.Point2D;
import java.awt.image.BufferedImage;
import java.io.BufferedOutputStream;
import java.io.BufferedWriter;
import java.io.File;
import java.io.FileOutputStream;
import java.io.IOException;
import java.io.ObjectOutputStream;
import java.io.OutputStreamWriter;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.Collections;
import java.util.Comparator;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;

import javax.imageio.ImageIO;

import age.of.civilizations2.jakowski.lukasz.FormableCivs_GameData;
import age.of.civilizations2.jakowski.lukasz.Province_Border_GameData;
import age.of.civilizations2.jakowski.lukasz.Province_GameData2;
import age.of.civilizations2.jakowski.lukasz.Province_Info_GameData3;
import age.of.civilizations2.jakowski.lukasz.WastelandMap_GameData;
import plotgenerator.core.PlotObject;
import plotgenerator.core.PlotType;
import plotgenerator.plugin.ProgressSink;

/**
 * 把地块写成 AoH2 Definitive Edition（AoH2DE，Steam app 3381680）可加载、
 * 可游玩的游戏内地图目录。
 *
 * <p>输出结构对齐 AoH2DE 自带的 {@code Earth} 地图：</p>
 * <pre>
 *   输出目录/
 *   ├── config.json / config_Mobile.json  地图注册信息（含 AoH2DE 新增字段）
 *   ├── ico.png                           地图图标
 *   ├── backgrounds/&lt;地图名&gt;_L.png、_R.png  背景图（部署时复制到 map/backgrounds/）
 *   ├── army_boxes/                       军队框（空目录）
 *   ├── cities/
 *   │   ├── cities.json                   城市（每个陆地省份一个，名称 = 省份名）
 *   │   ├── cities_1..4.json              扩展城市集（空）
 *   │   └── mountains.json                山脉（空）
 *   ├── data/
 *   │   ├── DefinedScales.json            AoH2DE 比例等级定义
 *   │   ├── Lines_Sea.txt                 海上航线（空）
 *   │   ├── ProvinceNamePoints.json       省份名称标注点（pid/fX/fY/fX2/fY2/cx/cy）
 *   │   ├── provinces/&lt;id&gt;                 序列化 Province_GameData2（省份矢量数据）
 *   │   ├── scales/provinces/
 *   │   │   ├── Age_of_Civilizations      已写出的比例等级清单（"&lt;MapScale&gt;;"）
 *   │   │   └── &lt;MapScale&gt;/&lt;id&gt;              zlib 遮罩（0xFFFE=省份，0x0000=外部）
 *   │   ├── regions                       省份分组（按位置网格）
 *   │   ├── predefined_borders/           （空目录）
 *   │   └── wasteland_maps/               荒地地图（空清单 + 默认空地图）
 *   ├── formable_civs/Age_of_Civilizations 可成立文明清单（空）
 *   ├── overlays/low|high/*_mask.png      地形叠加遮罩（全透明，固定 5 张 × 2 档）
 *   ├── province_names/names              逐行对应省份 id 的纯名称（AoH2DE 格式）
 *   ├── scenarios/
 *   │   ├── Age_of_Civilizations          剧本清单（"main;"）
 *   │   └── main/                         AoH2DE 序列化剧本（见 AoC2ScenarioWriter）
 *   ├── suggested_owners/                 （空目录）
 *   └── wonders/                          wonders.json（空）+ images/
 * </pre>
 *
 * <p><b>与旧版 AoH2 的关键差异</b>（旧版导出在 AoH2DE 中无法加载/开局的原因）：</p>
 * <ul>
 *   <li>剧本从旧版纯文本改为 Java 序列化对象（{@code Scenario_GameData} 等），
 *       并生成 1..8 个文明、首都、省份归属与核心，开图即可选国游玩；</li>
 *   <li>{@code province_names/names} 改为「行号 = 省份 id，行内容 = 名称」的
 *       AoH2DE 格式（旧版 {@code PROV id name} 不再使用）；</li>
 *   <li>新增 {@code data/DefinedScales.json}、{@code ProvinceNamePoints.json}、
 *       {@code Lines_Sea.txt}、{@code wasteland_maps}、{@code overlays}、
 *       {@code config_Mobile.json}，以及 config.json 的
 *       {@code MapScaleExtra / ProvinceBorderNew / ProvinceNames / Scenario}；</li>
 *   <li>比例等级只写出 {@code MapScale} 这一档（与 AoH2DE 的 Earth 地图一致），
 *       {@code MapScale} 同时登记在 {@code DefinedScales.json} 的合法等级内；</li>
 *   <li>水域省份的地形标签写空串（AoH2DE 原版为 {@code ""} 而非 null）。</li>
 * </ul>
 *
 * <p>把输出目录整体复制到 {@code game/maps/<地图名>/}，把目录里的
 * {@code backgrounds/*.png} 复制到游戏根目录的 {@code map/backgrounds/}，
 * 并在游戏根目录的 {@code Age_of_Civilizations.json} 里登记
 * {@code { Folder: "<地图名>" }} 即可使用。</p>
 *
 * <p><b>孔洞</b>：游戏格式每个省份只有一条折线，孔洞按「桥接」约定并入外环
 * （外环顺时针、孔洞逆时针，桥正反各走一次，偶奇填充时面积相消），
 * 与地图编辑器的复合省份表示一致，读取侧的拆分逻辑与之对称。</p>
 */
final class AoC2MapWriter {

    private static final String LINE_SEPARATOR = "\r\n";
    private static final int REPORT_INTERVAL = 100;

    /** ContinentsPackage 固定为 Earth6：7 个大陆，合法 id 为 0..6。 */
    private static final int MAX_CONTINENT_ID = 6;

    /** 游戏内置地形标签。 */
    private static final Set<String> TERRAIN_TAGS = new HashSet<>(java.util.Arrays.asList(
            "plains", "forest", "hills", "mountains", "desert", "marsh", "steppe", "drylandst"));

    private static final float DEFAULT_GROWTH_RATE = 0.25f;

    /** AoH2DE overlays 目录下的 5 张地形叠加遮罩文件名。 */
    private static final String[] OVERLAY_MASKS = {
            "desert_mask.png", "farm_mask.png", "forest_mask.png",
            "mountains_mask.png", "plains_mask.png"
    };

    private final ProgressSink progress;

    /** 本次导出中丢弃的「指向不存在省份」的邻接关系计数（只用于提示）。 */
    private int danglingNeighbors;
    /** 本次导出中被回退到 Earth6 范围内的大陆编号计数（只用于提示）。 */
    private int clampedContinents;

    AoC2MapWriter(ProgressSink progress) {
        this.progress = progress;
    }

    void write(List<PlotObject> plots, File outputDir, String mapName) throws IOException {
        if (plots == null || plots.isEmpty()) {
            throw new IOException("没有可导出的地块");
        }
        if (outputDir == null) {
            throw new IOException("未选择输出目录");
        }
        if (!outputDir.exists() && !outputDir.mkdirs()) {
            throw new IOException("无法创建输出目录: " + outputDir.getAbsolutePath());
        }
        String name = (mapName == null || mapName.isEmpty()) ? outputDir.getName() : mapName;
        if (name == null || name.isEmpty()) {
            name = "NewMap";
        }

        List<PlotObject> sorted = new ArrayList<>(plots);
        sorted.sort(Comparator.comparingInt(PlotObject::getId));
        Map<Integer, PlotObject> byId = new HashMap<>();
        for (PlotObject plot : sorted) {
            byId.put(Integer.valueOf(plot.getId()), plot);
        }

        // 邻居 id 是 short：省份 id 达到 32768 及以上时，(short)id 会截断成负数，
        // 游戏拿负数调 getProvince(int) 必然越界闪退。与其写出一个必然坏掉的地图，
        // 不如在这里明确拒绝（与坐标/遮罩超限时的处理一致）
        if (sorted.size() > Short.MAX_VALUE + 1 || maxProvinceId(sorted) > Short.MAX_VALUE) {
            throw new IOException("省份数量超出 AoC2 格式上限：共 " + sorted.size() + " 个省份，"
                    + "最大 id=" + maxProvinceId(sorted) + "（邻居 id 是 short，上限 32767）。"
                    + "请先把源地图的省份数降到 32768 以内再导出。");
        }

        setStatus("[AoC2] 正在准备省份几何 …");
        List<ExportProvince> provinces = prepareProvinces(sorted, byId);

        int imageWidth = 1;
        int imageHeight = 1;
        for (ExportProvince province : provinces) {
            for (int x : province.xs) {
                imageWidth = Math.max(imageWidth, x + 1);
            }
            for (int y : province.ys) {
                imageHeight = Math.max(imageHeight, y + 1);
            }
        }
        // 游戏省份顶点是 short：坐标超过 32767 会静默截断成负数，加载时必然闪退，
        // 必须在这里明确拒绝，而不是写出一个坏地图
        if (imageWidth - 1 > Short.MAX_VALUE || imageHeight - 1 > Short.MAX_VALUE) {
            throw new IOException("地图尺寸超出 AoC2 格式上限：最大坐标 " + (imageWidth - 1)
                    + "x" + (imageHeight - 1) + "（省份顶点是 short，上限 32767）。"
                    + "请先把源地图缩小到 32767 像素以内再导出。");
        }

        int mapScale = resolveMapScale(Math.max(imageWidth, imageHeight));
        List<List<ExportProvince>> regions = assignRegions(provinces, imageWidth, imageHeight);

        exportDirectoryLayout(outputDir, mapScale);
        exportProvinces(outputDir, provinces);
        exportScaleMasks(outputDir, provinces, mapScale);
        exportDefinedScales(outputDir);
        exportRegions(outputDir, regions);
        exportProvinceNames(outputDir, provinces);
        exportProvinceNamePoints(outputDir, provinces);
        exportLinesSea(outputDir);
        exportWastelandMaps(outputDir);
        exportCities(outputDir, provinces, name);
        exportEmptyLists(outputDir, provinces);
        new AoC2ScenarioWriter(progress).write(outputDir, provinces, name,
                imageWidth, imageHeight);
        exportConfig(outputDir, provinces, name, imageWidth, imageHeight, mapScale);
        exportIcon(outputDir, provinces, imageWidth, imageHeight);
        exportBackgrounds(outputDir, provinces, imageWidth, imageHeight, name);
        exportOverlays(outputDir, imageWidth, imageHeight);
        setStatus("[AoC2] 导出完成：" + provinces.size() + " 个省份，地图 "
                + imageWidth + "x" + imageHeight + "（比例等级 " + mapScale + "）");
    }

    // ------------------------------------------------------------------
    // 准备
    // ------------------------------------------------------------------

    static final class ExportProvince {

        final int id;
        final PlotObject plot;
        final int[] xs;
        final int[] ys;
        final List<Short> pointsX;
        final List<Short> pointsY;
        final List<Short> neighbors;
        final List<Short> seaNeighbors;
        final List<Province_Border_GameData> borders;
        final int levelOfPort;
        final int continentId;
        final String terrainTag;
        /** 所属区域编号（data/regions 的行号），导出时写入 provinceInfo.iRegionID。 */
        int regionId;

        ExportProvince(int id, PlotObject plot, int[] xs, int[] ys,
                       List<Short> pointsX, List<Short> pointsY,
                       List<Short> neighbors, List<Short> seaNeighbors,
                       List<Province_Border_GameData> borders,
                       int levelOfPort, int continentId, String terrainTag) {
            this.id = id;
            this.plot = plot;
            this.xs = xs;
            this.ys = ys;
            this.pointsX = pointsX;
            this.pointsY = pointsY;
            this.neighbors = neighbors;
            this.seaNeighbors = seaNeighbors;
            this.borders = borders;
            this.levelOfPort = levelOfPort;
            this.continentId = continentId;
            this.terrainTag = terrainTag;
        }

        boolean isWater() {
            return plot.getType() == PlotType.WATER;
        }
    }

    private static int maxProvinceId(List<PlotObject> sorted) {
        int max = 0;
        for (PlotObject plot : sorted) {
            max = Math.max(max, plot.getId());
        }
        return max;
    }

    /** 计算每个省份的整数顶点、邻居、边界与元数据；必要时整体平移使坐标非负。 */
    private List<ExportProvince> prepareProvinces(List<PlotObject> sorted,
                                                  Map<Integer, PlotObject> byId) throws IOException {
        int shiftX = 0;
        int shiftY = 0;
        for (PlotObject plot : sorted) {
            for (Point2D.Double point : plot.getBoundaryPoints()) {
                shiftX = Math.min(shiftX, (int) Math.floor(point.x));
                shiftY = Math.min(shiftY, (int) Math.floor(point.y));
            }
        }
        if (shiftX < 0 || shiftY < 0) {
            setStatus("[AoC2] 检测到负坐标，已整体平移 ("
                    + (-shiftX) + ", " + (-shiftY) + ")");
        }

        List<ExportProvince> provinces = new ArrayList<>(sorted.size());
        for (PlotObject plot : sorted) {
            int id = plot.getId();
            // 游戏格式只有一条折线：孔洞通过「桥接」并入外环
            // （桥正反各走一次，偶奇填充时面积相消），与地图编辑器一致
            List<Point2D.Double> boundary = plot.getHoleCount() > 0
                    ? buildBridgedRing(plot)
                    : plot.getBoundaryPoints();
            int n = boundary.size();
            int[] xs = new int[n];
            int[] ys = new int[n];
            List<Short> pointsX = new ArrayList<>(n);
            List<Short> pointsY = new ArrayList<>(n);
            for (int i = 0; i < n; i++) {
                Point2D.Double point = boundary.get(i);
                xs[i] = round(point.x) - shiftX;
                ys[i] = round(point.y) - shiftY;
                pointsX.add(Short.valueOf((short) xs[i]));
                pointsY.add(Short.valueOf((short) ys[i]));
            }

            boolean water = plot.getType() == PlotType.WATER;
            List<Short> landNeighbors = new ArrayList<>();
            List<Short> seaNeighbors = new ArrayList<>();
            for (Integer neighborId : plot.getNeighbors()) {
                if (neighborId == null) {
                    continue;
                }
                PlotObject neighbor = byId.get(neighborId);
                if (neighbor == null) {
                    // 邻居引用了不存在的省份：游戏按 id 解析邻居时会越界闪退，必须丢弃
                    danglingNeighbors++;
                    continue;
                }
                boolean neighborWater = neighbor.getType() == PlotType.WATER;
                short value = neighborId.shortValue();
                if (neighborId.intValue() != value) {
                    // 与 write() 开头的总数检查互为兜底：id 稀疏时总数检查看不到越界
                    throw new IOException("省份 " + id + " 的邻居 id=" + neighborId
                            + " 超出 AoC2 格式上限（邻居 id 是 short，上限 32767）");
                }
                if (neighborWater) {
                    seaNeighbors.add(value);
                } else {
                    landNeighbors.add(value);
                }
            }
            // 游戏约定：海洋省份把全部邻居放进 lNeighboringProvinces，海邻居列表留空
            List<Short> neighbors = water
                    ? unionShorts(landNeighbors, seaNeighbors)
                    : landNeighbors;

            List<Province_Border_GameData> borders = buildBorders(plot, byId, xs, ys, shiftX, shiftY);

            int levelOfPort;
            String terrain;
            String typeTag = stringProperty(plot, AoC2MapReader.PROP_TYPE);
            if (water) {
                if ("lake".equalsIgnoreCase(typeTag)) {
                    // 游戏的湖泊：iLevelOfPort = -3，地形为空串
                    levelOfPort = -3;
                    terrain = "";
                } else {
                    levelOfPort = -2;
                    // AoH2DE 原版海洋省份的 sTerrainTAG 是空串（不是 null）
                    terrain = "";
                }
            } else if (!seaNeighbors.isEmpty()) {
                levelOfPort = 0;
                terrain = resolveTerrainTag(plot);
            } else {
                levelOfPort = -1;
                terrain = resolveTerrainTag(plot);
            }
            // ContinentsPackage 固定为 Earth6（7 个大陆，id 0..6），
            // iContinentID 超出范围会让游戏加载大陆数据时越界闪退
            int rawContinent = integerProperty(plot, "aoc2.continent", 0);
            int continent = clamp(rawContinent, 0, MAX_CONTINENT_ID);
            if (continent != rawContinent) {
                clampedContinents++;
            }

            if (continent < 0 || continent > MAX_CONTINENT_ID) {
                throw new IOException("省份 " + id + " 大陆编号越界: " + continent + " (Earth6 上限 6)");
            }
            if (!water && terrain == null) {
                terrain = "plains"; // 退化回默认地形，防止 provinceInfo 为 null
            }
            provinces.add(new ExportProvince(id, plot, xs, ys, pointsX, pointsY,
                    neighbors, water ? Collections.emptyList() : seaNeighbors,
                    borders, levelOfPort, continent, terrain));
        }
        if (danglingNeighbors > 0) {
            setStatus("[AoC2] 已丢弃 " + danglingNeighbors + " 个指向不存在省份的邻接关系"
                    + "（游戏无法解析这类引用）");
        }
        if (clampedContinents > 0) {
            setStatus("[AoC2] 已把 " + clampedContinents + " 个超出 Earth6 范围的大陆编号回退为 0..6");
        }
        return provinces;
    }

    /**
     * 把外环与全部孔洞桥接成一条折线（外环顺时针、孔洞逆时针，
     * 桥正反各走一次，偶奇填充时孔洞面积相消）。读取侧的拆分逻辑与之对称。
     */
    private List<Point2D.Double> buildBridgedRing(PlotObject plot) {
        List<Point2D.Double> ring = AoC2Geometry.orient(
                AoC2Geometry.cleanRing(plot.getBoundaryPoints()), true);
        for (List<Point2D.Double> hole : plot.getHoleBoundaryPoints()) {
            List<Point2D.Double> cleanHole = AoC2Geometry.cleanRing(hole);
            if (cleanHole.size() < 3) {
                continue;
            }
            AoC2Geometry.attachRing(ring, AoC2Geometry.orient(cleanHole, false));
        }
        return ring;
    }

    /**
     * 计算与各邻居的共享边界：省份外环上「与邻居外环重合的连续顶点段」。
     * 每个邻居一条记录（无共享顶点时为空），与游戏数据结构一致。
     */
    private List<Province_Border_GameData> buildBorders(PlotObject plot,
                                                        Map<Integer, PlotObject> byId,
                                                        int[] xs, int[] ys,
                                                        int shiftX, int shiftY) {
        List<Province_Border_GameData> borders = new ArrayList<>();
        for (Integer neighborId : plot.getNeighbors()) {
            if (neighborId == null) {
                continue;
            }
            PlotObject neighbor = byId.get(neighborId);
            if (neighbor == null) {
                continue;
            }
            Set<Long> neighborPoints = new HashSet<>();
            for (Point2D.Double point : neighbor.getBoundaryPoints()) {
                neighborPoints.add(key(round(point.x) - shiftX, round(point.y) - shiftY));
            }
            int n = xs.length;
            List<Short> borderX = new ArrayList<>();
            List<Short> borderY = new ArrayList<>();
            if (n >= 2) {
                boolean[] shared = new boolean[n];
                for (int i = 0; i < n; i++) {
                    shared[i] = neighborPoints.contains(key(xs[i], ys[i]));
                }
                // 从第一个「非共享」位置开始遍历，使跨越首尾的段不会被拆断
                int start = 0;
                for (int i = 0; i < n; i++) {
                    if (!shared[i]) {
                        start = i;
                        break;
                    }
                }
                for (int step = 0; step < n; step++) {
                    int i = (start + step) % n;
                    if (!shared[i]) {
                        continue;
                    }
                    borderX.add(Short.valueOf((short) xs[i]));
                    borderY.add(Short.valueOf((short) ys[i]));
                }
            }
            int borderTarget = neighborId.intValue();
            if (borderTarget < 0) {
                // 邻居 id 被截断成负数（极端情况防护，虽已在 prepareProvinces 拦截）
                continue;
            }
            borders.add(new Province_Border_GameData(borderTarget, borderX, borderY));
        }
        return borders;
    }

    /**
     * 计算默认比例等级：理想值按「最大边长 / 600」估算（AoH2DE 的 Earth 地图
     * 4435×2601 → 7，旧版 Europe 2260×1854 → 4），限制在 DefinedScales.json
     * 列出的整数等级 1..10 内。
     *
     * <p>与旧版不同：AoH2DE 的地图只写出一档比例遮罩（Earth 只有
     * {@code data/scales/provinces/7/}），因此这里返回的等级就是唯一写出的
     * 目录，{@code data/scales/provinces/Age_of_Civilizations} 也只登记它。</p>
     */
    private static int resolveMapScale(int maxDim) {
        int ideal = (int) Math.round((double) maxDim / 600.0);
        return clamp(ideal, 1, 10);
    }

    // ------------------------------------------------------------------
    // 目录骨架
    // ------------------------------------------------------------------

    private void exportDirectoryLayout(File outputDir, int mapScale) throws IOException {
        String[] paths = {
                "army_boxes",
                "cities",
                "civs_template",
                "data/provinces",
                "data/scales/provinces",
                "data/predefined_borders",
                "data/wasteland_maps",
                "formable_civs",
                "overlays/low",
                "overlays/high",
                "province_names",
                "provinces",
                "scenarios",
                "suggested_owners",
                "wonders/images",
        };
        for (String path : paths) {
            File dir = new File(outputDir, path);
            if (!dir.exists() && !dir.mkdirs()) {
                throw new IOException("无法创建目录: " + dir.getAbsolutePath());
            }
        }
        File scaleDir = new File(outputDir, "data/scales/provinces/" + mapScale);
        if (!scaleDir.exists() && !scaleDir.mkdirs()) {
            throw new IOException("无法创建目录: " + scaleDir.getAbsolutePath());
        }
    }

    // ------------------------------------------------------------------
    // data/provinces/<id>：序列化 Province_GameData2
    // ------------------------------------------------------------------

    private void exportProvinces(File outputDir, List<ExportProvince> provinces)
            throws IOException {
        File dir = new File(outputDir, "data/provinces");
        for (int i = 0; i < provinces.size(); i++) {
            ExportProvince province = provinces.get(i);
            Province_Info_GameData3 info = new Province_Info_GameData3(
                    province.isWater() ? 1.0f : DEFAULT_GROWTH_RATE,
                    province.continentId, province.regionId, 0, 0, province.terrainTag);
            Province_GameData2 data = new Province_GameData2(
                    province.levelOfPort, 0, 0,
                    province.neighbors, province.seaNeighbors,
                    province.pointsX, province.pointsY, province.borders, info);
            File file = new File(dir, Integer.toString(province.id));
            try (ObjectOutputStream out = new ObjectOutputStream(
                    new BufferedOutputStream(new FileOutputStream(file)))) {
                out.writeObject(data);
            }
            if (i % REPORT_INTERVAL == 0 || i == provinces.size() - 1) {
                setStatus("[AoC2] 正在写出省份数据：" + (i + 1) + "/" + provinces.size());
            }
        }
    }

    // ------------------------------------------------------------------
    // data/scales/provinces/<level>/<id>
    // ------------------------------------------------------------------

    private void exportScaleMasks(File outputDir, List<ExportProvince> provinces, int mapScale)
            throws IOException {
        File root = new File(outputDir, "data/scales/provinces");
        File levelDir = new File(root, Integer.toString(mapScale));
        for (int i = 0; i < provinces.size(); i++) {
            ExportProvince province = provinces.get(i);
            Aoc2ScaleMaskWriter.writeMask(province.xs, province.ys, mapScale,
                    new File(levelDir, Integer.toString(province.id)));
            if (i % REPORT_INTERVAL == 0 || i == provinces.size() - 1) {
                setStatus("[AoC2] 正在写出比例 " + mapScale + " 遮罩："
                        + (i + 1) + "/" + provinces.size());
            }
        }
        writeText(new File(root, "Age_of_Civilizations"), mapScale + ";");
    }

    // ------------------------------------------------------------------
    // data/DefinedScales.json
    // ------------------------------------------------------------------

    private void exportDefinedScales(File outputDir) throws IOException {
        StringBuilder sb = new StringBuilder();
        sb.append("{\t").append(LINE_SEPARATOR)
                .append("\tdefinedScales: [10,").append(LINE_SEPARATOR);
        String[] values = {
                "9", "8", "7", "6", "5", "4", "3.52", "3", "2.52", "2", "1.76",
                "1.52", "1.24", "1", "0.92", "0.8", "0.68", "0.6", "0.52", "0.44",
                "0.4", "0.32", "0.24", "0.16", "0.12", "0.092", "0.08", "0.06", "0.06"
        };
        for (String value : values) {
            sb.append("                ").append(value).append(",").append(LINE_SEPARATOR);
        }
        sb.append("],").append(LINE_SEPARATOR)
                .append("\t").append(LINE_SEPARATOR)
                .append("\tdefinedScale_Default: 15,").append(LINE_SEPARATOR)
                .append("}");
        writeText(new File(outputDir, "data/DefinedScales.json"), sb.toString());
    }

    // ------------------------------------------------------------------
    // data/regions：按位置网格分组（同时回填 province.regionId）
    // ------------------------------------------------------------------

    private List<List<ExportProvince>> assignRegions(List<ExportProvince> provinces,
                                                     int imageWidth, int imageHeight) {
        int groupCount = Math.max(1, (provinces.size() + 48) / 48);
        double aspect = imageHeight > 0 ? (double) imageWidth / (double) imageHeight : 1.0;
        int cols = Math.max(1, (int) Math.ceil(Math.sqrt(groupCount * aspect)));
        int rows = Math.max(1, (int) Math.ceil((double) groupCount / cols));
        @SuppressWarnings("unchecked")
        List<ExportProvince>[] cells = new List[cols * rows];
        for (ExportProvince province : provinces) {
            Point2D.Double center = province.plot.getCenter();
            if (center == null) {
                continue;
            }
            int cellX = clamp((int) Math.floor(center.x / imageWidth * cols), 0, cols - 1);
            int cellY = clamp((int) Math.floor(center.y / imageHeight * rows), 0, rows - 1);
            int index = cellY * cols + cellX;
            if (cells[index] == null) {
                cells[index] = new ArrayList<>();
            }
            cells[index].add(province);
        }
        List<List<ExportProvince>> groups = new ArrayList<>();
        for (List<ExportProvince> cell : cells) {
            if (cell == null || cell.isEmpty()) {
                continue;
            }
            int regionId = groups.size();
            for (ExportProvince province : cell) {
                province.regionId = regionId;
            }
            groups.add(cell);
        }
        return groups;
    }

    private void exportRegions(File outputDir, List<List<ExportProvince>> groups)
            throws IOException {
        StringBuilder text = new StringBuilder();
        for (List<ExportProvince> group : groups) {
            for (ExportProvince province : group) {
                text.append(province.id).append(';');
            }
            text.append('\n');
        }
        writeText(new File(outputDir, "data/regions"), text.toString());
    }

    // ------------------------------------------------------------------
    // province_names/names（AoH2DE：行号 = 省份 id，行内容 = 名称）
    // ------------------------------------------------------------------

    private void exportProvinceNames(File outputDir, List<ExportProvince> provinces)
            throws IOException {
        Map<Integer, ExportProvince> byId = new HashMap<>();
        int maxId = 0;
        for (ExportProvince province : provinces) {
            byId.put(Integer.valueOf(province.id), province);
            maxId = Math.max(maxId, province.id);
        }
        StringBuilder text = new StringBuilder();
        for (int id = 0; id <= maxId; id++) {
            ExportProvince province = byId.get(Integer.valueOf(id));
            if (province != null) {
                text.append(provinceName(province));
            }
            text.append(LINE_SEPARATOR);
        }
        writeText(new File(outputDir, "province_names/names"), text.toString());
    }

    private static String provinceName(ExportProvince province) {
        String name = province.plot.getName();
        if (name == null || name.isEmpty()) {
            return "Province " + province.id;
        }
        // 名称里不能有换行，否则会破坏「一行一个省份」的格式
        return name.replace('\r', ' ').replace('\n', ' ').trim();
    }

    // ------------------------------------------------------------------
    // data/ProvinceNamePoints.json（省份名称标注位置）
    // ------------------------------------------------------------------

    private void exportProvinceNamePoints(File outputDir, List<ExportProvince> provinces)
            throws IOException {
        StringBuilder sb = new StringBuilder();
        sb.append('[');
        boolean first = true;
        for (ExportProvince province : provinces) {
            Point2D.Double center = interiorPoint(province.plot);
            if (center == null) {
                continue;
            }
            int minX = Integer.MAX_VALUE;
            int maxX = Integer.MIN_VALUE;
            int minY = Integer.MAX_VALUE;
            int maxY = Integer.MIN_VALUE;
            for (int i = 0; i < province.xs.length; i++) {
                minX = Math.min(minX, province.xs[i]);
                maxX = Math.max(maxX, province.xs[i]);
                minY = Math.min(minY, province.ys[i]);
                maxY = Math.max(maxY, province.ys[i]);
            }
            if (minX == Integer.MAX_VALUE) {
                minX = maxX = (int) Math.round(center.x);
                minY = maxY = (int) Math.round(center.y);
            }
            double cx = round4(center.x);
            double cy = round4(center.y);
            double halfSpan = (maxX - minX) * 0.25;
            double fx = round4(Math.min(center.x, Math.max(minX, center.x - halfSpan)));
            double fx2 = round4(Math.max(center.x, Math.min(maxX, center.x + halfSpan)));
            double fy = cy;
            double fy2 = cy;
            if (!first) {
                sb.append(',');
            }
            first = false;
            sb.append("{pid:").append(province.id)
                    .append(",fX:").append(fmt4(fx))
                    .append(",fY:").append(fmt4(fy))
                    .append(",fX2:").append(fmt4(fx2))
                    .append(",fY2:").append(fmt4(fy2))
                    .append(",cx:").append(fmt4(cx))
                    .append(",cy:").append(fmt4(cy))
                    .append('}');
        }
        sb.append(']');
        writeText(new File(outputDir, "data/ProvinceNamePoints.json"), sb.toString());
    }

    private static double round4(double value) {
        return Math.round(value * 10000.0) / 10000.0;
    }

    private static String fmt4(double value) {
        String text = String.format(Locale.ROOT, "%.4f", value);
        // 去掉多余的尾随 0（对齐 AoH2DE 原版文件风格：1982 而非 1982.0000）
        if (text.indexOf('.') >= 0) {
            int end = text.length();
            while (end > 0 && text.charAt(end - 1) == '0') {
                end--;
            }
            if (end > 0 && text.charAt(end - 1) == '.') {
                end--;
            }
            text = text.substring(0, end);
        }
        return text;
    }

    // ------------------------------------------------------------------
    // data/Lines_Sea.txt（海上航线，空）
    // ------------------------------------------------------------------

    private void exportLinesSea(File outputDir) throws IOException {
        writeText(new File(outputDir, "data/Lines_Sea.txt"), "");
    }

    // ------------------------------------------------------------------
    // data/wasteland_maps（荒地地图：写一个空默认地图，清单不写空）
    // ------------------------------------------------------------------

    private void exportWastelandMaps(File outputDir) throws IOException {
        File dir = new File(outputDir, "data/wasteland_maps");
        if (!dir.exists() && !dir.mkdirs()) {
            throw new IOException("无法创建目录: " + dir.getAbsolutePath());
        }
        WastelandMap_GameData map = new WastelandMap_GameData();
        map.lWastelandProvincesIDs = new ArrayList<Integer>();
        map.sName = "Default";
        try (ObjectOutputStream out = new ObjectOutputStream(
                new BufferedOutputStream(new FileOutputStream(new File(dir, "default"))))) {
            out.writeObject(map);
        }
        writeText(new File(dir, "Age_of_Civilizations"), "default;");
    }

    // ------------------------------------------------------------------
    // province_names / cities
    // ------------------------------------------------------------------

    private void exportCities(File outputDir, List<ExportProvince> provinces,
                              String mapName) throws IOException {
        // 城市包名称固定为 Earth（与游戏自带地图一致，config 不单独引用）
        String packageName = "Earth";
        StringBuilder cities = new StringBuilder();
        cities.append('{').append(LINE_SEPARATOR)
                .append('\t').append("cities:").append(LINE_SEPARATOR)
                .append('\t').append('[').append(LINE_SEPARATOR);
        int count = 0;
        for (ExportProvince province : provinces) {
            if (province.isWater()) {
                continue;
            }
            Point2D.Double center = interiorPoint(province.plot);
            if (center == null) {
                continue;
            }
            cities.append("\t\t{").append(LINE_SEPARATOR)
                    .append("\t\t\tName: \"").append(escapeJson(provinceName(province)))
                    .append("\",").append(LINE_SEPARATOR)
                    .append("\t\t\tx: ").append(round(center.x)).append(',').append(LINE_SEPARATOR)
                    .append("\t\t\ty: ").append(round(center.y)).append(LINE_SEPARATOR)
                    .append("\t\t},").append(LINE_SEPARATOR);
            count++;
        }
        cities.append("\t],").append(LINE_SEPARATOR)
                .append('\t').append("name: ").append(packageName).append(LINE_SEPARATOR)
                .append('}');
        writeText(new File(outputDir, "cities/cities.json"), cities.toString());

        // cities_1..4.json：扩展城市集留空（游戏按缩放等级使用）
        for (int i = 1; i <= 4; i++) {
            StringBuilder extra = new StringBuilder();
            extra.append('{').append(LINE_SEPARATOR)
                    .append('\t').append("cities:").append(LINE_SEPARATOR)
                    .append('\t').append('[').append(LINE_SEPARATOR)
                    .append("\t],").append(LINE_SEPARATOR)
                    .append('\t').append("name: ").append(packageName).append(LINE_SEPARATOR)
                    .append('}');
            writeText(new File(outputDir, "cities/cities_" + i + ".json"), extra.toString());
        }

        // mountains.json：无数据（与游戏空地图一致）
        StringBuilder mountains = new StringBuilder();
        mountains.append('{').append(LINE_SEPARATOR)
                .append('\t').append("mountains:").append(LINE_SEPARATOR)
                .append('\t').append('[').append(LINE_SEPARATOR)
                .append("\t],").append(LINE_SEPARATOR)
                .append('\t').append(LINE_SEPARATOR)
                .append('\t').append("name: ").append(packageName).append(LINE_SEPARATOR)
                .append('}');
        writeText(new File(outputDir, "cities/mountains.json"), mountains.toString());
        setStatus("[AoC2] 城市数据：" + count + " 个省会");
    }

    // ------------------------------------------------------------------
    // 空清单文件
    // ------------------------------------------------------------------

    private void exportEmptyLists(File outputDir, List<ExportProvince> provinces)
            throws IOException {
        // 可成立文明：AoH2DE 按清单逐行加载 formable_civs/<tag>，清单写空会让
        // 游戏尝试加载空文件名（与剧本清单同一个坑）。这里写一个合法条目
        // （使用原版存在且未占用的 ind 标签，领土 = 全部陆地省份，宣称者 = 当前各文明）。
        List<Integer> landIds = new ArrayList<>();
        for (ExportProvince province : provinces) {
            if (!province.isWater()) {
                landIds.add(Integer.valueOf(province.id));
            }
        }
        if (!landIds.isEmpty()) {
            int civCount = Math.min(AoC2ScenarioWriter.MAX_CIVS, landIds.size());
            FormableCivs_GameData formable = new FormableCivs_GameData();
            formable.iCapitalProvinceID = landIds.get(0).intValue();
            formable.lProvinces = new ArrayList<Integer>(landIds);
            formable.sClaimants = new ArrayList<String>(
                    AoC2ScenarioWriter.civTags(civCount));
            formable.sFormableCivTag = "ind";
            File formableDir = new File(outputDir, "formable_civs");
            if (!formableDir.exists() && !formableDir.mkdirs()) {
                throw new IOException("无法创建目录: " + formableDir.getAbsolutePath());
            }
            try (ObjectOutputStream out = new ObjectOutputStream(
                    new BufferedOutputStream(new FileOutputStream(
                            new File(formableDir, "ind"))))) {
                out.writeObject(formable);
            }
            writeText(new File(formableDir, "Age_of_Civilizations"), "ind;");
        } else {
            writeText(new File(outputDir, "formable_civs/Age_of_Civilizations"), "");
        }
        // 奇观：空列表（AoH2DE 自带 wonders/wonders.json + images/）
        StringBuilder wonders = new StringBuilder();
        wonders.append('{').append(LINE_SEPARATOR)
                .append('\t').append("wonders:").append(LINE_SEPARATOR)
                .append('\t').append('[').append(LINE_SEPARATOR)
                .append("\t],").append(LINE_SEPARATOR)
                .append('\t').append(LINE_SEPARATOR)
                .append('\t').append("name: Earth").append(LINE_SEPARATOR)
                .append('}');
        writeText(new File(outputDir, "wonders/wonders.json"), wonders.toString());
    }

    // ------------------------------------------------------------------
    // config.json / config_Mobile.json
    // ------------------------------------------------------------------

    private void exportConfig(File outputDir, List<ExportProvince> provinces,
                              String mapName, int imageWidth, int imageHeight, int mapScale)
            throws IOException {
        StringBuilder text = new StringBuilder();
        text.append('{').append(LINE_SEPARATOR)
                .append('\t').append("Map: [").append(LINE_SEPARATOR)
                .append("\t\t{").append(LINE_SEPARATOR)
                .append("\t\t\tMapName: \"").append(escapeJson(mapName)).append("\",").append(LINE_SEPARATOR)
                .append("\t\t\tAuthor: \"PlotGenerator\",").append(LINE_SEPARATOR)
                .append("\t\t\tBackgroundName: \"").append(escapeJson(mapName)).append("\",").append(LINE_SEPARATOR)
                .append("\t\t\tContinentsPackage: \"Earth6\",").append(LINE_SEPARATOR)
                .append("\t\t\tRegionsPackage: \"Earth_AoC2\",").append(LINE_SEPARATOR)
                .append("\t\t\tNumberOfProvinces: ").append(provinces.size()).append(',').append(LINE_SEPARATOR)
                .append("\t\t\tMapScale: ").append(mapScale).append(',').append(LINE_SEPARATOR)
                .append("\t\t\tMapScaleExtra: 1.0,").append(LINE_SEPARATOR)
                .append("\t\t\tProvinceBorderNew: true,").append(LINE_SEPARATOR)
                .append("\t\t\tProvinceNames: true,").append(LINE_SEPARATOR)
                .append("\t\t\tWorldMap: false,").append(LINE_SEPARATOR)
                .append("\t\t\tScenario: \"").append(AoC2ScenarioWriter.SCENARIO_NAME)
                .append("\",").append(LINE_SEPARATOR)
                .append("\t\t\tWiki: \"").append(escapeJson(mapName)).append("\"").append(LINE_SEPARATOR)
                .append("\t\t},").append(LINE_SEPARATOR)
                .append("\t],").append(LINE_SEPARATOR)
                .append('\t').append(LINE_SEPARATOR)
                .append('\t').append("Age_of_Civilizations: Map").append(LINE_SEPARATOR)
                .append('}');
        String content = text.toString();
        writeText(new File(outputDir, "config.json"), content);
        // AoH2DE 移动端读取 config_Mobile.json（内容与桌面端一致）
        writeText(new File(outputDir, "config_Mobile.json"), content);
    }

    /**
     * 返回一个一定落在多边形内部的点（用于城市坐标与省份名称标注）。
     * 凹多边形的几何中心可能落在多边形外，此时在包围盒内按多条水平扫描线
     * 求交点区间，取最宽区间的中点并验证 {@link PlotObject#contains}。
     */
    private static Point2D.Double interiorPoint(PlotObject plot) {
        Point2D.Double center = plot.getCenter();
        if (center == null) {
            return null;
        }
        if (plot.contains(center)) {
            return center;
        }
        java.awt.geom.Rectangle2D.Double bounds = plot.getBounds();
        if (bounds == null) {
            return center;
        }
        List<Point2D.Double> ring = plot.getBoundaryPoints();
        int n = ring.size();
        if (n < 3) {
            return center;
        }
        double minY = bounds.getMinY();
        double maxY = bounds.getMaxY();
        for (int step = 1; step <= 9; step++) {
            double y = minY + (maxY - minY) * (step / 10.0);
            List<Double> xs = new ArrayList<>();
            for (int i = 0, j = n - 1; i < n; j = i++) {
                Point2D.Double a = ring.get(j);
                Point2D.Double b = ring.get(i);
                if ((a.y > y) != (b.y > y)) {
                    xs.add(Double.valueOf(a.x + (y - a.y) * (b.x - a.x) / (b.y - a.y)));
                }
            }
            Collections.sort(xs);
            double bestWidth = -1;
            Point2D.Double best = null;
            for (int i = 0; i + 1 < xs.size(); i += 2) {
                double x0 = xs.get(i).doubleValue();
                double x1 = xs.get(i + 1).doubleValue();
                if (x1 - x0 <= bestWidth) {
                    continue;
                }
                Point2D.Double candidate = new Point2D.Double((x0 + x1) * 0.5, y);
                if (plot.contains(candidate)) {
                    bestWidth = x1 - x0;
                    best = candidate;
                }
            }
            if (best != null) {
                return best;
            }
        }
        return center;
    }

    // ------------------------------------------------------------------
    // ico.png
    // ------------------------------------------------------------------

    private void exportIcon(File outputDir, List<ExportProvince> provinces,
                            int imageWidth, int imageHeight) throws IOException {
        int height = 160;
        int width = Math.max(48, (int) Math.round(height * (double) imageHeight / imageWidth));
        BufferedImage image = new BufferedImage(width, height, BufferedImage.TYPE_INT_RGB);
        Graphics2D graphics = image.createGraphics();
        try {
            graphics.setColor(new Color(18, 42, 66));
            graphics.fillRect(0, 0, width, height);
            graphics.setRenderingHint(RenderingHints.KEY_ANTIALIASING,
                    RenderingHints.VALUE_ANTIALIAS_ON);
            double scaleX = (double) width / imageWidth;
            double scaleY = (double) height / imageHeight;
            for (ExportProvince province : provinces) {
                graphics.setColor(province.isWater()
                        ? new Color(38, 82, 124)
                        : new Color(province.plot.getColorRGB() & 0x00FFFFFF));
                int[] xs = province.xs;
                int[] ys = province.ys;
                java.awt.Polygon polygon = new java.awt.Polygon();
                for (int i = 0; i < xs.length; i++) {
                    polygon.addPoint((int) Math.round(xs[i] * scaleX),
                            (int) Math.round(ys[i] * scaleY));
                }
                graphics.fill(polygon);
            }
        } finally {
            graphics.dispose();
        }
        File file = new File(outputDir, "ico.png");
        if (!ImageIO.write(image, "png", file)) {
            throw new IOException("无法写出 ico.png");
        }
    }

    // ------------------------------------------------------------------
    // map/backgrounds/<mapName>_L.png、_R.png
    // ------------------------------------------------------------------

    private void exportBackgrounds(File outputDir, List<ExportProvince> provinces,
                                   int imageWidth, int imageHeight, String mapName)
            throws IOException {
        // 世界宽 = 2 × 左半宽，因此左半宽必须 >= ceil(imageWidth/2) 才能覆盖全部省份
        int leftWidth = (imageWidth + 1) / 2;
        int rightWidth = imageWidth - leftWidth;
        if (leftWidth < 1) {
            leftWidth = 1;
            rightWidth = Math.max(0, imageWidth - leftWidth);
        }
        File backgroundsDir = new File(outputDir, "backgrounds");
        if (!backgroundsDir.exists() && !backgroundsDir.mkdirs()) {
            throw new IOException("无法创建目录: " + backgroundsDir.getAbsolutePath());
        }

        setStatus("[AoC2] 正在写出背景图：" + imageWidth + "x" + imageHeight);
        // 左半 [0, leftWidth)
        BufferedImage left = renderBackgroundHalf(provinces, leftWidth, imageHeight, 0, imageWidth);
        File leftFile = new File(backgroundsDir, mapName + "_L.png");
        if (!ImageIO.write(left, "png", leftFile)) {
            throw new IOException("无法写出 " + leftFile.getAbsolutePath());
        }
        left.flush();
        // 右半 [leftWidth, imageWidth)
        if (rightWidth > 0) {
            BufferedImage right = renderBackgroundHalf(provinces, rightWidth, imageHeight,
                    leftWidth, imageWidth);
            File rightFile = new File(backgroundsDir, mapName + "_R.png");
            if (!ImageIO.write(right, "png", rightFile)) {
                throw new IOException("无法写出 " + rightFile.getAbsolutePath());
            }
            right.flush();
        } else {
            BufferedImage right = new BufferedImage(1, imageHeight, BufferedImage.TYPE_INT_RGB);
            Graphics2D graphics = right.createGraphics();
            try {
                graphics.setColor(SEA_COLOR);
                graphics.fillRect(0, 0, 1, imageHeight);
            } finally {
                graphics.dispose();
            }
            File rightFile = new File(backgroundsDir, mapName + "_R.png");
            if (!ImageIO.write(right, "png", rightFile)) {
                throw new IOException("无法写出 " + rightFile.getAbsolutePath());
            }
            right.flush();
        }
        setStatus("[AoC2] 背景图已写出：backgrounds/" + mapName + "_L.png、_R.png"
                + "（部署时需复制到游戏的 map/backgrounds/）");
    }

    private BufferedImage renderBackgroundHalf(List<ExportProvince> provinces,
                                               int width, int height,
                                               int offset, int imageWidth) {
        BufferedImage image = new BufferedImage(Math.max(1, width), Math.max(1, height),
                BufferedImage.TYPE_INT_RGB);
        Graphics2D graphics = image.createGraphics();
        try {
            graphics.setRenderingHint(RenderingHints.KEY_ANTIALIASING,
                    RenderingHints.VALUE_ANTIALIAS_ON);
            // 海洋底色
            graphics.setColor(SEA_COLOR);
            graphics.fillRect(0, 0, image.getWidth(), image.getHeight());

            // 只画与这一半相交的省份，避免无谓的多边形填充
            for (ExportProvince province : provinces) {
                int minX = minX(province.xs);
                int maxX = maxX(province.xs);
                if (maxX < offset || minX >= offset + width) {
                    continue;
                }
                java.awt.Polygon polygon = new java.awt.Polygon();
                for (int i = 0; i < province.xs.length; i++) {
                    polygon.addPoint(province.xs[i] - offset, province.ys[i]);
                }
                graphics.setColor(province.isWater() ? SEA_COLOR : landColor(province));
                graphics.fill(polygon);
            }
            // 海岸线：用稍亮的描边突出陆地轮廓，贴近自带背景的视觉效果
            for (ExportProvince province : provinces) {
                if (province.isWater()) {
                    continue;
                }
                int minX = minX(province.xs);
                int maxX = maxX(province.xs);
                if (maxX < offset || minX >= offset + width) {
                    continue;
                }
                java.awt.Polygon polygon = new java.awt.Polygon();
                for (int i = 0; i < province.xs.length; i++) {
                    polygon.addPoint(province.xs[i] - offset, province.ys[i]);
                }
                graphics.setColor(COAST_COLOR);
                graphics.draw(polygon);
            }
        } finally {
            graphics.dispose();
        }
        return image;
    }

    private static int minX(int[] values) {
        int min = Integer.MAX_VALUE;
        for (int v : values) {
            min = Math.min(min, v);
        }
        return min == Integer.MAX_VALUE ? 0 : min;
    }

    private static int maxX(int[] values) {
        int max = Integer.MIN_VALUE;
        for (int v : values) {
            max = Math.max(max, v);
        }
        return max == Integer.MIN_VALUE ? 0 : max;
    }

    /** 陆地填色：自带背景是绿色系（主色 #10a800 一带），按省份 id 做轻微明暗变化。 */
    private static Color landColor(ExportProvince province) {
        int hash = (int) ((province.id * 2654435761L) >>> 24);
        int r = clamp(0x10 + (hash & 0x0F) - 8, 0x00, 0x40);
        int g = clamp(0xA8 + ((hash >>> 4) & 0x3F) - 0x20, 0x60, 0xE0);
        return new Color(r, g, 0x08);
    }

    private static final Color SEA_COLOR = new Color(0x10, 0x10, 0x20);
    private static final Color COAST_COLOR = new Color(0x18, 0xC0, 0x18);

    // ------------------------------------------------------------------
    // overlays/low|high/<terrain>_mask.png（全透明）
    // ------------------------------------------------------------------

    private void exportOverlays(File outputDir, int imageWidth, int imageHeight)
            throws IOException {
        setStatus("[AoC2] 正在写出地形叠加遮罩（overlays）…");
        // 与背景图的世界尺寸保持一致：世界宽 = 2 × 左半宽（左半宽 = ceil(w/2)）
        int halfWidth = Math.max(1, (imageWidth + 1) / 2);
        int worldWidth = halfWidth * 2;
        int lowWidth = halfWidth;
        int lowHeight = Math.max(1, (imageHeight + 1) / 2);
        File lowDir = new File(outputDir, "overlays/low");
        File highDir = new File(outputDir, "overlays/high");
        File[] highFiles = new File[OVERLAY_MASKS.length];
        File[] lowFiles = new File[OVERLAY_MASKS.length];
        for (int i = 0; i < OVERLAY_MASKS.length; i++) {
            highFiles[i] = new File(highDir, OVERLAY_MASKS[i]);
            lowFiles[i] = new File(lowDir, OVERLAY_MASKS[i]);
        }
        Aoc2PngWriter.writeTransparent(highFiles, worldWidth, imageHeight);
        Aoc2PngWriter.writeTransparent(lowFiles, lowWidth, lowHeight);
    }

    // ------------------------------------------------------------------
    // 工具
    // ------------------------------------------------------------------

    private void setStatus(String message) {
        if (progress != null) {
            progress.setStatus(message);
        }
    }

    private static int round(double value) {
        return (int) Math.floor(value + 0.5);
    }

    private static long key(int x, int y) {
        return ((long) x << 32) | (y & 0xFFFFFFFFL);
    }

    private static int clamp(int value, int min, int max) {
        return Math.max(min, Math.min(max, value));
    }

    private static List<Short> unionShorts(List<Short> a, List<Short> b) {
        List<Short> result = new ArrayList<>(a.size() + b.size());
        result.addAll(a);
        result.addAll(b);
        return result;
    }

    private static void writeText(File file, String text) throws IOException {
        File parent = file.getParentFile();
        if (parent != null && !parent.exists() && !parent.mkdirs()) {
            throw new IOException("无法创建目录: " + parent.getAbsolutePath());
        }
        try (BufferedWriter writer = new BufferedWriter(new OutputStreamWriter(
                new FileOutputStream(file), StandardCharsets.UTF_8))) {
            writer.write(text);
        }
    }

    private static String escapeJson(String value) {
        if (value == null) {
            return "";
        }
        StringBuilder sb = new StringBuilder(value.length());
        for (int i = 0; i < value.length(); i++) {
            char c = value.charAt(i);
            switch (c) {
                case '"':
                    sb.append("\\\"");
                    break;
                case '\\':
                    sb.append("\\\\");
                    break;
                case '\n':
                    sb.append("\\n");
                    break;
                case '\r':
                    sb.append("\\r");
                    break;
                case '\t':
                    sb.append("\\t");
                    break;
                default:
                    if (c < 0x20) {
                        sb.append(String.format("\\u%04x", Integer.valueOf(c)));
                    } else {
                        sb.append(c);
                    }
            }
        }
        return sb.toString();
    }

    private static String resolveTerrainTag(PlotObject plot) {
        Object value = plot.getProperty("aoc2.terrain");
        if (value == null) {
            value = plot.getProperty("terrainType");
        }
        if (value == null) {
            value = plot.getProperty("sourceTerrainType");
        }
        String tag = value instanceof String ? (String) value : null;
        if (tag == null || tag.isEmpty()) {
            return "plains";
        }
        String normalized = tag.trim().toLowerCase();
        if ("ocean".equals(normalized) || "sea".equals(normalized)) {
            return null;
        }
        if (TERRAIN_TAGS.contains(normalized)) {
            return normalized;
        }
        // 未知标签原样保留（游戏会回退到默认地形）
        return tag;
    }

    private static Integer integerProperty(PlotObject plot, String key, int defaultValue) {
        Object value = plot.getProperty(key);
        if (value instanceof Number) {
            return Integer.valueOf(((Number) value).intValue());
        }
        return Integer.valueOf(defaultValue);
    }

    private static String stringProperty(PlotObject plot, String key) {
        Object value = plot.getProperty(key);
        return value instanceof String ? (String) value : null;
    }
}
