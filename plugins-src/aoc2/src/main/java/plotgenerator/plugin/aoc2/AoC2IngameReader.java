package plotgenerator.plugin.aoc2;

import java.awt.geom.Point2D;
import java.io.BufferedReader;
import java.io.File;
import java.io.FileInputStream;
import java.io.IOException;
import java.io.InputStreamReader;
import java.io.ObjectInputStream;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.util.ArrayList;
import java.util.Collections;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.TreeMap;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

import plotgenerator.core.PlotObject;
import plotgenerator.core.PlotType;
import plotgenerator.plugin.ProgressSink;

import age.of.civilizations2.jakowski.lukasz.Province_GameData2;

/**
 * 游戏内 AoC2/AoH2 地图目录的读取器（{@code data/provinces/<id>} 形态）。
 *
 * <p>读取结构与 {@link AoC2MapWriter} 导出的目录完全一致，因此「导出 → 再导入」
 * 构成一个闭环：省份几何、孔洞与飞地、陆海（含湖泊）类型、沿海标记、地形、
 * 大陆、邻居与省份名称都能原样还原。</p>
 *
 * <p><b>读取内容</b>：</p>
 * <ul>
 *   <li>{@code data/provinces/<id>} —— Java 序列化的
 *       {@link Province_GameData2}：{@code lPointsX/lPointsY} 是可能「桥接」的
 *       单条折线（孔洞与飞地被并入），由 {@link AoC2MapReader#buildPlotGeometry}
 *       拆分重建；{@code iLevelOfPort} 给出陆海与沿海类型
 *       （-3=湖泊、-2=海洋、-1=内陆陆地、0=沿海陆地）；两个邻居列表给出邻接关系；
 *       {@code provinceInfo} 给出地形、大陆与增长率。</li>
 *   <li>{@code province_names/names} —— 同时支持两种格式：
 *       <ul>
 *         <li>AoH2DE：<b>行号 = 省份 id，行内容 = 纯名称</b>（Earth 地图即此格式）；</li>
 *         <li>旧版 AoH2：{@code "PROV <id> <名称>"} 每省份一行。</li>
 *       </ul>
 *       若某陆地省份在名称文件里为空，则回退到 {@code cities/*.json} 里落在该省
 *       多边形内的城市名（AoH2DE 的陆地省份名称就存放在城市表中）。</li>
 * </ul>
 *
 * <p><b>不变的约定</b>：序列化文件里海洋与湖泊省份把全部邻居放进
 * {@code lNeighboringProvinces}（海邻居列表为空），读取时取并集，
 * 由写出侧按邻居的陆海类型重新拆分。</p>
 *
 * <p><b>不在读取范围内的内容</b>：{@code iRegionID}、{@code iShiftX/Y}、
 * 港口偏移与 {@code lProvinceBorder} 属于剧本 / 渲染层数据，导出时由写出侧
 * 按游戏约定重新生成，读取时也不需要。</p>
 */
final class AoC2IngameReader {

    private static final String PROVINCES_DIR = "data/provinces";
    private static final String NAMES_FILE = "province_names/names";

    private static final int REPORT_INTERVAL = 200;

    /**
     * 读取游戏内地图目录，返回重建的地块列表。
     *
     * @param mapDir 地图根目录（包含 {@code data/provinces/}）
     * @throws IOException 目录结构不符合游戏内地图格式，或省份文件反序列化失败
     */
    List<PlotObject> read(File mapDir, ProgressSink progress) throws IOException {
        if (mapDir == null) {
            throw new IOException("未指定 AoC2 地图目录");
        }
        File provincesDir = new File(mapDir, PROVINCES_DIR);
        if (!provincesDir.isDirectory()) {
            throw new IOException("不是游戏内的 AoC2/AoH2 地图目录（缺少 "
                    + PROVINCES_DIR + "/）: " + mapDir.getAbsolutePath());
        }
        File[] files = provincesDir.listFiles();
        if (files == null) {
            throw new IOException("无法读取省份数据目录: " + provincesDir);
        }
        List<File> provinceFiles = new ArrayList<>();
        for (File file : files) {
            if (file.isFile() && isProvinceId(file.getName())) {
                provinceFiles.add(file);
            }
        }
        if (provinceFiles.isEmpty()) {
            throw new IOException("省份数据目录里没有任何省份文件: " + provincesDir);
        }
        // 按省份 ID 排序，使进度提示与日志有序
        Collections.sort(provinceFiles, (a, b) ->
                Integer.compare(Integer.parseInt(a.getName()), Integer.parseInt(b.getName())));

        Map<Integer, String> names = readProvinceNames(new File(mapDir, NAMES_FILE));

        if (progress != null) {
            progress.setStatus("[AoC2] 正在读取省份数据（" + provinceFiles.size() + " 个）…");
        }
        List<PlotObject> plots = new ArrayList<>();
        Set<Integer> namedIds = new HashSet<>();
        int total = provinceFiles.size();
        for (int i = 0; i < total; i++) {
            File file = provinceFiles.get(i);
            int provinceId = Integer.parseInt(file.getName());
            String name = names.get(Integer.valueOf(provinceId));
            PlotObject plot = readProvince(file, provinceId, name);
            if (plot != null) {
                plots.add(plot);
                if (name != null && !name.isEmpty()) {
                    namedIds.add(Integer.valueOf(provinceId));
                }
            }
            if (progress != null && (i % REPORT_INTERVAL == 0 || i == total - 1)) {
                progress.setStatus("[AoC2] 正在读取省份数据：" + (i + 1) + "/" + total);
            }
        }
        applyCityNames(mapDir, plots, namedIds);
        if (progress != null) {
            progress.setStatus("[AoC2] 读取完成：" + plots.size() + " 个省份");
        }
        return plots;
    }

    // ------------------------------------------------------------------
    // 单省份
    // ------------------------------------------------------------------

    private PlotObject readProvince(File file, int provinceId, String name)
            throws IOException {
        Province_GameData2 data;
        try (ObjectInputStream in = new ObjectInputStream(new FileInputStream(file))) {
            Object obj = in.readObject();
            if (!(obj instanceof Province_GameData2)) {
                throw new IOException("省份文件不是 Province_GameData2: "
                        + file.getAbsolutePath());
            }
            data = (Province_GameData2) obj;
        } catch (ClassNotFoundException ex) {
            // 插件 jar 缺少游戏数据类（不应该发生：本插件自带这些类）
            throw new IOException("反序列化省份文件失败: " + file.getAbsolutePath(), ex);
        }

        List<Point2D.Double> rawRing = buildRawRing(data);
        PlotObject plot = AoC2MapReader.buildPlotGeometry(provinceId, rawRing);
        if (plot == null) {
            // 无几何的省份（占位 / 退化），与编辑器格式的 "0"/"0" 占位同样跳过
            return null;
        }
        if (name != null && !name.isEmpty()) {
            plot.setName(name);
        }
        applyGameData(plot, data);
        return plot;
    }

    /** 把 {@code lPointsX/lPointsY}（Short 列表）转成点列表；数量不一致时取较短者。 */
    private static List<Point2D.Double> buildRawRing(Province_GameData2 data) {
        List<Short> xs = data.lPointsX;
        List<Short> ys = data.lPointsY;
        if (xs == null || ys == null) {
            return Collections.emptyList();
        }
        int n = Math.min(xs.size(), ys.size());
        List<Point2D.Double> ring = new ArrayList<>(n);
        for (int i = 0; i < n; i++) {
            Short x = xs.get(i);
            Short y = ys.get(i);
            if (x == null || y == null) {
                continue;
            }
            ring.add(new Point2D.Double(x.doubleValue(), y.doubleValue()));
        }
        return ring;
    }

    /** 用游戏数据填充地块的陆海类型、沿海标记、地形、大陆与邻居。 */
    private static void applyGameData(PlotObject plot, Province_GameData2 data) {
        int level = data.iLevelOfPort;
        boolean water = (level == -2 || level == -3);
        plot.setType(water ? PlotType.WATER : PlotType.LAND);
        // PROP_TYPE 是写出侧判定湖泊的唯一依据，必须与 iLevelOfPort 保持一致
        plot.setProperty(AoC2MapReader.PROP_TYPE,
                level == -3 ? "lake" : (water ? "sea" : "land"));
        plot.setProperty(AoC2MapReader.PROP_COASTAL, Boolean.valueOf(level == 0));

        if (data.provinceInfo != null) {
            String terrain = data.provinceInfo.sTerrainTAG;
            if (terrain != null) {
                plot.setProperty(AoC2MapReader.PROP_TERRAIN, terrain);
            }
            plot.setProperty(AoC2MapReader.PROP_CONTINENT,
                    Integer.valueOf(data.provinceInfo.iContinentID));
        }
        // 陆地邻居与海邻居取并集（写出侧按邻居的陆海类型重新拆分）
        addNeighbors(plot, data.lNeighboringProvinces);
        addNeighbors(plot, data.lNeighboringSeaProvinces);
    }

    private static void addNeighbors(PlotObject plot, List<Short> neighbors) {
        if (neighbors == null) {
            return;
        }
        for (Short id : neighbors) {
            if (id != null) {
                plot.addNeighbor(id.intValue());
            }
        }
    }

    // ------------------------------------------------------------------
    // province_names/names
    // ------------------------------------------------------------------

    /**
     * 读取 {@code province_names/names}。自动识别两种格式：
     * <ul>
     *   <li>旧版 AoH2：行内容为 {@code "PROV <id> <名称>"}；</li>
     *   <li>AoH2DE：行号（0 起）即省份 id，行内容为纯名称（空行表示未命名）。</li>
     * </ul>
     * 文件缺失或读取失败时返回空表（名称是附加信息，不中断整个地图的读取）。
     */
    private static Map<Integer, String> readProvinceNames(File file) {
        Map<Integer, String> names = new TreeMap<>();
        if (!file.isFile()) {
            return names;
        }
        List<String> lines;
        try {
            lines = Files.readAllLines(file.toPath(), StandardCharsets.UTF_8);
        } catch (IOException ex) {
            return names;
        }
        boolean oldFormat = false;
        for (String line : lines) {
            if (parseProvisionalPrefix(line.trim()) != null) {
                oldFormat = true;
                break;
            }
        }
        if (oldFormat) {
            for (String line : lines) {
                line = line.trim();
                if (line.isEmpty()) {
                    continue;
                }
                String rest = parseProvisionalPrefix(line);
                if (rest == null) {
                    continue;
                }
                int space = rest.indexOf(' ');
                String idText = space < 0 ? rest : rest.substring(0, space);
                String name = space < 0 ? "" : rest.substring(space + 1).trim();
                try {
                    names.put(Integer.valueOf(idText.trim()), name);
                } catch (NumberFormatException ex) {
                    // 不是 "PROV <id> …" 形式的行，忽略
                }
            }
        } else {
            for (int i = 0; i < lines.size(); i++) {
                String line = lines.get(i);
                // 去掉可能存在的 BOM 与首尾空白
                if (i == 0 && !line.isEmpty() && line.charAt(0) == '\uFEFF') {
                    line = line.substring(1);
                }
                line = line.trim();
                if (!line.isEmpty()) {
                    names.put(Integer.valueOf(i), line);
                }
            }
        }
        return names;
    }

    // ------------------------------------------------------------------
    // AoH2DE 陆地省份名称回退：cities/cities*.json 中落在省份内的城市名
    // ------------------------------------------------------------------

    private static final Pattern CITY_PATTERN = Pattern.compile(
            "Name:\\s*\"((?:\\\\.|[^\"\\\\])*)\"\\s*,\\s*x:\\s*(-?[0-9]+(?:\\.[0-9]+)?)\\s*,\\s*y:\\s*(-?[0-9]+(?:\\.[0-9]+)?)",
            Pattern.DOTALL);

    private static final class City {
        final String name;
        final double x;
        final double y;

        City(String name, double x, double y) {
            this.name = name;
            this.x = x;
            this.y = y;
        }
    }

    private static void applyCityNames(File mapDir, List<PlotObject> plots,
                                       Set<Integer> namedIds) {
        if (plots.isEmpty()) {
            return;
        }
        List<City> cities = readCities(mapDir);
        if (cities.isEmpty()) {
            return;
        }
        // 需要补名字的陆地省份
        List<PlotObject> pending = new ArrayList<>();
        for (PlotObject plot : plots) {
            if (plot.getType() == PlotType.LAND
                    && !namedIds.contains(Integer.valueOf(plot.getId()))) {
                pending.add(plot);
            }
        }
        if (pending.isEmpty()) {
            return;
        }
        // 均匀网格加速：每个格子记录包围盒覆盖该格的待命名省份
        final double cellSize = 64.0;
        Map<Long, List<Integer>> grid = new HashMap<>();
        for (int i = 0; i < pending.size(); i++) {
            java.awt.geom.Rectangle2D.Double bounds = pending.get(i).getBounds();
            if (bounds == null) {
                continue;
            }
            int minCellX = (int) Math.floor(bounds.getMinX() / cellSize);
            int maxCellX = (int) Math.floor(bounds.getMaxX() / cellSize);
            int minCellY = (int) Math.floor(bounds.getMinY() / cellSize);
            int maxCellY = (int) Math.floor(bounds.getMaxY() / cellSize);
            for (int cy = minCellY; cy <= maxCellY; cy++) {
                for (int cx = minCellX; cx <= maxCellX; cx++) {
                    long key = (((long) cx) << 32) ^ (cy & 0xFFFFFFFFL);
                    List<Integer> bucket = grid.get(Long.valueOf(key));
                    if (bucket == null) {
                        bucket = new ArrayList<>();
                        grid.put(Long.valueOf(key), bucket);
                    }
                    bucket.add(Integer.valueOf(i));
                }
            }
        }
        boolean[] assigned = new boolean[pending.size()];
        for (City city : cities) {
            int cx = (int) Math.floor(city.x / cellSize);
            int cy = (int) Math.floor(city.y / cellSize);
            List<Integer> bucket = grid.get(Long.valueOf((((long) cx) << 32) ^ (cy & 0xFFFFFFFFL)));
            if (bucket == null) {
                continue;
            }
            Point2D.Double point = new Point2D.Double(city.x, city.y);
            for (Integer index : bucket) {
                int i = index.intValue();
                if (assigned[i]) {
                    continue;
                }
                PlotObject plot = pending.get(i);
                if (plot.contains(point)) {
                    plot.setName(city.name);
                    assigned[i] = true;
                    break;
                }
            }
        }
    }

    private static List<City> readCities(File mapDir) {
        List<City> cities = new ArrayList<>();
        String[] files = {
                "cities/cities.json", "cities/cities_1.json", "cities/cities_2.json",
                "cities/cities_3.json", "cities/cities_4.json"
        };
        for (String relative : files) {
            File file = new File(mapDir, relative);
            if (!file.isFile()) {
                continue;
            }
            String text;
            try {
                text = new String(Files.readAllBytes(file.toPath()), StandardCharsets.UTF_8);
            } catch (IOException ex) {
                continue;
            }
            Matcher matcher = CITY_PATTERN.matcher(text);
            while (matcher.find()) {
                String name = unescapeJson(matcher.group(1)).trim();
                if (name.isEmpty()) {
                    continue;
                }
                try {
                    double x = Double.parseDouble(matcher.group(2));
                    double y = Double.parseDouble(matcher.group(3));
                    cities.add(new City(name, x, y));
                } catch (NumberFormatException ex) {
                    // 忽略坏行
                }
            }
        }
        return cities;
    }

    private static String unescapeJson(String value) {
        StringBuilder sb = new StringBuilder(value.length());
        for (int i = 0; i < value.length(); i++) {
            char c = value.charAt(i);
            if (c == '\\' && i + 1 < value.length()) {
                char next = value.charAt(++i);
                switch (next) {
                    case 'n':
                        sb.append('\n');
                        break;
                    case 'r':
                        sb.append('\r');
                        break;
                    case 't':
                        sb.append('\t');
                        break;
                    case '"':
                        sb.append('"');
                        break;
                    case '\\':
                        sb.append('\\');
                        break;
                    case 'u':
                        if (i + 4 < value.length()) {
                            try {
                                sb.append((char) Integer.parseInt(
                                        value.substring(i + 1, i + 5), 16));
                                i += 4;
                            } catch (NumberFormatException ex) {
                                sb.append('u');
                            }
                        } else {
                            sb.append('u');
                        }
                        break;
                    default:
                        sb.append(next);
                }
            } else {
                sb.append(c);
            }
        }
        return sb.toString();
    }

    /** 行以 "PROV" 开头时返回去掉该前缀后的内容，否则返回 null（大小写不敏感）。 */
    private static String parseProvisionalPrefix(String line) {
        if (line.length() < "PROV".length()) {
            return null;
        }
        String head = line.substring(0, "PROV".length());
        if (!"PROV".equalsIgnoreCase(head)) {
            return null;
        }
        String rest = line.substring("PROV".length());
        return rest.startsWith(" ") || rest.startsWith("\t") ? rest.trim() : null;
    }

    private static boolean isProvinceId(String name) {
        try {
            Integer.parseInt(name);
            return true;
        } catch (NumberFormatException ex) {
            return false;
        }
    }
}
