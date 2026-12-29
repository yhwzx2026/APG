package plotgenerator.plugin.aoc2;

import java.awt.geom.Point2D;
import java.io.BufferedReader;
import java.io.File;
import java.io.FileInputStream;
import java.io.IOException;
import java.io.InputStreamReader;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

import plotgenerator.core.PlotObject;
import plotgenerator.core.PlotType;
import plotgenerator.plugin.ProgressSink;

/**
 * AoC2（Age of Civilization 2 / Age of History 2）地图数据的读取器。
 *
 * <p>读取两种等价的地块几何文件：</p>
 * <ul>
 *   <li>{@code MAP_POINTS.txt} —— 游戏用的省份多边形，每省份两行
 *       （第一行逗号分隔的 X 坐标，第二行 Y 坐标），第 i 对（i 从 0 计）
 *       对应省份 ID i+1；没有几何的省份是 {@code "0"} / {@code "0"}。</li>
 *   <li>{@code editor_data/Provinces/mapAoC2_v2.txt} —— 地图编辑器数据，
 *       行格式相同，按省份顺序排列。</li>
 * </ul>
 *
 * <p>可选的 {@code definition.csv}（分号分隔）提供省份 ID、颜色、
 * 陆海类型、沿海标记、地形与大陆：{@code id;r;g;b;type;isCoastal;terrain;continent}。</p>
 *
 * <p><b>复合省份还原</b>：AoC2 把飞地与孔洞「桥接」进同一条折线。
 * 读取时按桥锚点拆分，再按「面积最大的环为外环、被其包含且朝向相反的子环
 * 为孔洞、其余为飞地」的规则重建为 {@link PlotObject} 的外环 + 孔洞结构。
 * 这段几何重建逻辑（{@link #buildPlotGeometry}）由本类与游戏内格式读取器
 * {@link AoC2IngameReader} 共享。</p>
 */
final class AoC2MapReader {

    /** 存入 PlotObject 的属性键：原始陆海类型（land/sea/lake）。 */
    static final String PROP_TYPE = "aoc2.type";
    /** 存入 PlotObject 的属性键：地形名称（plains/forest/…）。 */
    static final String PROP_TERRAIN = "aoc2.terrain";
    /** 存入 PlotObject 的属性键：是否沿海。 */
    static final String PROP_COASTAL = "aoc2.coastal";
    /** 存入 PlotObject 的属性键：大陆编号。 */
    static final String PROP_CONTINENT = "aoc2.continent";

    private static final int REPORT_INTERVAL = 200;

    /** 一行 definition.csv 的解析结果。 */
    private static final class Definition {

        final int id;
        final int rgb;
        final String type;
        final boolean coastal;
        final String terrain;
        final int continent;

        Definition(int id, int rgb, String type, boolean coastal,
                   String terrain, int continent) {
            this.id = id;
            this.rgb = rgb;
            this.type = type;
            this.coastal = coastal;
            this.terrain = terrain;
            this.continent = continent;
        }

        boolean isWater() {
            return "sea".equalsIgnoreCase(type)
                    || "lake".equalsIgnoreCase(type)
                    || "ocean".equalsIgnoreCase(type);
        }
    }

    /**
     * 读取地块文件（与可选的定义文件），返回重建的地块列表。
     *
     * @param pointsFile    MAP_POINTS.txt 或 mapAoC2_v2.txt
     * @param definitionFile definition.csv，可为 {@code null}
     */
    List<PlotObject> read(File pointsFile, File definitionFile, ProgressSink progress)
            throws IOException {
        if (pointsFile == null) {
            throw new IOException("未指定 AoC2 地块文件");
        }
        if (progress != null) {
            progress.setStatus("[AoC2] 正在解析 " + pointsFile.getName() + " ...");
        }
        List<List<Point2D.Double>> rawRings = parsePointsFile(pointsFile);
        Map<Integer, Definition> definitions =
                definitionFile != null ? parseDefinitions(definitionFile)
                        : Collections.emptyMap();
        int idBase = decideIdBase(definitions, rawRings.size());

        List<PlotObject> plots = new ArrayList<>();
        int total = rawRings.size();
        for (int i = 0; i < total; i++) {
            List<Point2D.Double> raw = rawRings.get(i);
            if (raw == null || raw.size() < 3) {
                // "0" 占位行或退化省份：没有几何，跳过
                continue;
            }
            int provinceId = i + idBase;
            PlotObject plot = buildPlot(provinceId, raw, definitions.get(provinceId));
            if (plot != null) {
                plots.add(plot);
            }
            if (progress != null && (i % REPORT_INTERVAL == 0 || i == total - 1)) {
                progress.setStatus("[AoC2] 正在重建省份多边形：" + (i + 1) + "/" + total);
            }
        }
        if (progress != null) {
            progress.setStatus("[AoC2] 读取完成：" + plots.size() + " 个省份");
        }
        return plots;
    }

    // ------------------------------------------------------------------
    // 地块几何解析
    // ------------------------------------------------------------------

    /** 解析地块文件。每对行是一个省份；返回「每省份一个点列表」占位为 null。 */
    private List<List<Point2D.Double>> parsePointsFile(File file) throws IOException {
        List<List<Point2D.Double>> rings = new ArrayList<>();
        try (BufferedReader reader = new BufferedReader(new InputStreamReader(
                new FileInputStream(file), StandardCharsets.UTF_8))) {
            String lineX;
            while ((lineX = reader.readLine()) != null) {
                lineX = lineX.trim();
                if (lineX.isEmpty()) {
                    // 容忍零星的空行（文件开头/结尾）
                    continue;
                }
                String lineY = reader.readLine();
                if (lineY == null) {
                    // 只有 X 行的残缺尾部，忽略
                    break;
                }
                lineY = lineY.trim();
                List<Point2D.Double> ring = parsePointPair(lineX, lineY);
                rings.add(ring);
            }
        }
        return rings;
    }

    /** 把一对坐标行解析为点列表；X/Y 数量不一致时返回 null（省份被跳过）。 */
    private List<Point2D.Double> parsePointPair(String lineX, String lineY) {
        int[] xs = parseIntList(lineX);
        int[] ys = parseIntList(lineY);
        if (xs == null || ys == null || xs.length != ys.length || xs.length < 3) {
            return null;
        }
        List<Point2D.Double> ring = new ArrayList<>(xs.length);
        for (int i = 0; i < xs.length; i++) {
            ring.add(new Point2D.Double(xs[i], ys[i]));
        }
        return ring;
    }

    /** 解析逗号分隔的整数列表，忽略空白 token；非法内容返回 null。 */
    private static int[] parseIntList(String line) {
        String[] tokens = line.split(",");
        int[] values = new int[tokens.length];
        int count = 0;
        for (String token : tokens) {
            String text = token.trim();
            if (text.isEmpty()) {
                continue;
            }
            try {
                values[count++] = Integer.parseInt(text);
            } catch (NumberFormatException ex) {
                return null;
            }
        }
        if (count == 0) {
            // "0" 占位：单点，调用方按 < 3 处理
            return new int[]{0};
        }
        if (count < values.length) {
            int[] trimmed = new int[count];
            System.arraycopy(values, 0, trimmed, 0, count);
            return trimmed;
        }
        return values;
    }

    // ------------------------------------------------------------------
    // definition.csv 解析
    // ------------------------------------------------------------------

    private Map<Integer, Definition> parseDefinitions(File file) throws IOException {
        Map<Integer, Definition> definitions = new LinkedHashMap<>();
        try (BufferedReader reader = new BufferedReader(new InputStreamReader(
                new FileInputStream(file), StandardCharsets.UTF_8))) {
            String line;
            while ((line = reader.readLine()) != null) {
                line = line.trim();
                if (line.isEmpty()) {
                    continue;
                }
                Definition definition = parseDefinitionLine(line);
                if (definition != null) {
                    definitions.put(definition.id, definition);
                }
            }
        }
        return definitions;
    }

    /** 解析一行 {@code id;r;g;b;type;isCoastal;terrain;continent}；非法行返回 null。 */
    private static Definition parseDefinitionLine(String line) {
        String separator = line.indexOf(';') >= 0 ? ";" : ",";
        String[] parts = line.split(separator);
        if (parts.length < 5) {
            return null;
        }
        try {
            int id = Integer.parseInt(parts[0].trim());
            int r = Integer.parseInt(parts[1].trim());
            int g = Integer.parseInt(parts[2].trim());
            int b = Integer.parseInt(parts[3].trim());
            String type = parts[4].trim();
            boolean coastal = parts.length > 5
                    && Boolean.parseBoolean(parts[5].trim());
            String terrain = parts.length > 6 ? parts[6].trim() : "";
            int continent = 0;
            if (parts.length > 7) {
                continent = Integer.parseInt(parts[7].trim());
            }
            int rgb = ((r & 0xFF) << 16) | ((g & 0xFF) << 8) | (b & 0xFF);
            return new Definition(id, rgb, type, coastal, terrain, continent);
        } catch (NumberFormatException ex) {
            // 表头或注释行，忽略
            return null;
        }
    }

    /**
     * 决定地块文件的行对编号基准（0 或 1）。
     *
     * <p>标准 AoC2 与 H2A 转换器输出都是 1 基（第 0 对 = 省份 1）；
     * 从 HOI4 定义文件直接改名的地图可能 0 基（第 0 对 = 省份 0）。
     * 优先用定义文件的 ID 范围与行对数对齐来判定。</p>
     */
    private static int decideIdBase(Map<Integer, Definition> definitions, int pairCount) {
        if (definitions.isEmpty()) {
            return 1;
        }
        int minId = Integer.MAX_VALUE;
        int maxId = Integer.MIN_VALUE;
        for (int id : definitions.keySet()) {
            minId = Math.min(minId, id);
            maxId = Math.max(maxId, id);
        }
        if (minId == 0 && maxId == pairCount - 1) {
            return 0;
        }
        if (minId >= 1 && maxId == pairCount) {
            return 1;
        }
        return definitions.containsKey(0) ? 0 : 1;
    }

    // ------------------------------------------------------------------
    // 地块重建
    // ------------------------------------------------------------------

    private PlotObject buildPlot(int provinceId, List<Point2D.Double> rawRing,
                                 Definition definition) {
        PlotObject plot = buildPlotGeometry(provinceId, rawRing);
        if (plot == null) {
            return null;
        }
        if (definition != null) {
            plot.setColorRGB(definition.rgb);
            plot.setType(definition.isWater() ? PlotType.WATER : PlotType.LAND);
            plot.setProperty(PROP_TYPE, definition.type);
            plot.setProperty(PROP_TERRAIN, definition.terrain);
            plot.setProperty(PROP_COASTAL, Boolean.valueOf(definition.coastal));
            plot.setProperty(PROP_CONTINENT, Integer.valueOf(definition.continent));
        }
        return plot;
    }

    /**
     * 从一条（可能「桥接」的）原始折线重建地块几何：清理、按桥锚点拆分、
     * 按面积与朝向分类外环 / 孔洞 / 飞地，最后把外环组件桥接回单条边界。
     *
     * <p>返回的地块只含几何与默认名称 {@code "Province_" + provinceId}；
     * 陆海类型、地形等元数据由调用方按数据来源（编辑器格式或游戏内格式）补充。
     * 退化（有效点少于 3 个）时返回 {@code null}。</p>
     */
    static PlotObject buildPlotGeometry(int provinceId, List<Point2D.Double> rawRing) {
        List<Point2D.Double> cleaned = AoC2Geometry.cleanRing(rawRing);
        if (cleaned.size() < 3) {
            return null;
        }

        AoC2Geometry.SplitResult split = AoC2Geometry.splitBridgedRing(cleaned);

        // 收集全部有效子环（清理拆分留下的尖点伪影）
        List<List<Point2D.Double>> loops = new ArrayList<>();
        for (List<Point2D.Double> loop : split.loops) {
            List<Point2D.Double> clean = AoC2Geometry.cleanRing(loop);
            if (clean.size() >= 3) {
                loops.add(clean);
            }
        }
        List<Point2D.Double> spine = AoC2Geometry.cleanRing(split.spine);
        if (spine.size() >= 3) {
            loops.add(0, spine);
        }
        if (loops.isEmpty()) {
            return null;
        }

        // 主外环 = 面积最大的环（外岸面积必然大于其孔洞；飞地互不相交）
        List<Point2D.Double> primary = loops.get(0);
        double primaryArea = AoC2Geometry.area(primary);
        for (List<Point2D.Double> loop : loops) {
            double area = AoC2Geometry.area(loop);
            if (area > primaryArea) {
                primaryArea = area;
                primary = loop;
            }
        }

        List<List<Point2D.Double>> outers = new ArrayList<>();
        List<List<Point2D.Double>> holes = new ArrayList<>();
        outers.add(AoC2Geometry.orient(primary, true));

        double primarySigned = AoC2Geometry.signedArea(primary);
        for (List<Point2D.Double> loop : loops) {
            if (loop == primary) {
                continue;
            }
            double signed = AoC2Geometry.signedArea(loop);
            boolean sameOrientation = primarySigned != 0.0 && signed != 0.0
                    && (primarySigned > 0.0) == (signed > 0.0);
            Point2D.Double center = AoC2Geometry.centroid(loop);
            boolean contained = AoC2Geometry.contains(primary, center.x, center.y);
            if (!sameOrientation && contained) {
                holes.add(AoC2Geometry.orient(loop, false));
            } else {
                outers.add(AoC2Geometry.orient(loop, true));
            }
        }

        PlotObject plot = new PlotObject(provinceId);
        plot.setBoundaryPoints(bridgeOuters(outers));
        plot.setHoleBoundaryPoints(holes);
        plot.setName("Province_" + provinceId);
        return plot;
    }

    /** 把多个外环组件（飞地）桥接成一条折线；只有一个时直接返回。 */
    private static List<Point2D.Double> bridgeOuters(List<List<Point2D.Double>> outers) {
        if (outers.size() == 1) {
            return outers.get(0);
        }
        List<Point2D.Double> result = new ArrayList<>(outers.get(0));
        for (int i = 1; i < outers.size(); i++) {
            AoC2Geometry.attachRing(result, outers.get(i));
        }
        return result;
    }
}
