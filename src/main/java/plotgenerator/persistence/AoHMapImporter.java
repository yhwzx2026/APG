package plotgenerator.persistence;

import java.awt.geom.Point2D;
import java.awt.image.BufferedImage;
import java.io.File;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

import javax.imageio.ImageIO;

import plotgenerator.core.PlotObject;
import plotgenerator.core.PlotType;

/**
 * Age of History 3 地图目录的读取器 —— {@link AoHMapExporter} 的逆操作。
 *
 * <p>本工具导出 AoH3 地图时会把省份的完整矢量多边形写进
 * {@code data/ProvincePoints/}（按省份 id 分片），把孔洞写进
 * {@code data/ProvincePoints_Cut/}，名称写进 {@code cities/cities.json}，
 * 邻接写进 {@code data/ProvinceNeighboringProvinces/}，陆海类型写进
 * {@code data/ProvinceDetails.json}，而省份配色写进 {@code provinces/0.png}。
 * 本类把这些文件重新组装成 {@link PlotObject} 列表，坐标为导出时的
 * 图像坐标系（整数像素）。</p>
 *
 * <h3>孔洞归属</h3>
 * <p>孔洞在导出时是所有地块共用的扁平列表，没有记录归属。本类对每个孔洞
 * 取若干顶点，找出所有「外环严格包含该顶点」的候选省份，取其中外环面积
 * 最小者作为归属——这套规则对任意层级的嵌套（省份 A 套省份 B，B 再套 C）
 * 都能给出正确结果。</p>
 *
 * @since 1.5.5
 */
public class AoHMapImporter {

    /** 分片文件名模式：基础名（分片 0）或 基础名_数字（后续分片）。 */
    private static final Pattern CHUNK_PATTERN = Pattern.compile(
        "^(.+?)(?:_(\\d+))?\\.json$");

    private ProgressListener progressListener;

    /** 可选的进度回调（工作线程调用）。 */
    public void setProgressListener(ProgressListener listener) {
        this.progressListener = listener;
    }

    /**
     * 从 AoH3 地图目录读回全部地块。
     *
     * @param mapDir 包含 Config.json / data / provinces 的地图目录
     * @return 地块列表（id 从 0 开始，顺序与导出时一致）
     */
    public List<PlotObject> importFromAoHMap(File mapDir) throws IOException {
        if (mapDir == null) {
            throw new IOException("未选择 AoH3 地图目录");
        }
        if (!mapDir.isDirectory()) {
            throw new IOException("不是有效的目录: " + mapDir.getAbsolutePath());
        }

        File pointsDir = new File(mapDir, "data/ProvincePoints");
        List<File> pointChunks = collectChunks(pointsDir, "ProvincePoints");
        if (pointChunks.isEmpty()) {
            throw new IOException("目录中找不到省份坐标数据 (data/ProvincePoints/*.json)："
                + mapDir.getAbsolutePath());
        }

        report(1, 6, "正在读取省份坐标（" + pointChunks.size() + " 个分片）...");
        List<List<Point2D.Double>> shells = readRingChunks(pointChunks);
        if (shells.isEmpty()) {
            throw new IOException("省份坐标数据为空: " + mapDir.getAbsolutePath());
        }

        report(2, 6, "正在读取省份名称与类型...");
        Map<Integer, String> names = readCityNames(mapDir);
        Map<Integer, PlotType> types = readProvinceTypes(mapDir, shells.size());

        report(3, 6, "正在读取省份邻接关系...");
        Map<Integer, List<Integer>> adjacency =
            readAdjacency(mapDir, shells.size());

        report(4, 6, "正在读取孔洞数据...");
        List<List<Point2D.Double>> holeRings =
            readRingChunks(collectChunks(
                new File(mapDir, "data/ProvincePoints_Cut"),
                "ProvincePoints_Cut"));

        report(5, 6, "正在重建孔洞归属...");
        Map<Integer, List<List<Point2D.Double>>> holesByPlot =
            assignHoles(shells, holeRings);

        report(6, 6, "正在读取省份颜色...");
        BufferedImage provinceImage = loadProvinceImage(mapDir);

        List<PlotObject> plots = new ArrayList<>(shells.size());
        for (int id = 0; id < shells.size(); id++) {
            List<Point2D.Double> shell = shells.get(id);
            PlotObject plot = new PlotObject(id);
            plot.setName(nameFor(names, id));
            plot.setType(types.getOrDefault(id, PlotType.LAND));
            plot.setBoundaryPoints(shell);
            List<List<Point2D.Double>> holes = holesByPlot.get(id);
            if (holes != null) {
                plot.setHoleBoundaryPoints(holes);
            }
            List<Integer> neighbors = adjacency.get(id);
            if (neighbors != null) {
                plot.setNeighbors(neighbors);
            }
            plot.setColorRGB(resolveColor(provinceImage, plot, id));
            plots.add(plot);
        }
        return plots;
    }

    // ------------------------------------------------------------------
    // 分片文件枚举
    // ------------------------------------------------------------------

    /**
     * 枚举某个目录下的同名分片：{@code base.json}（分片 0）、
     * {@code base_1.json}、{@code base_2.json}…… 按分片序升序返回。
     */
    private static List<File> collectChunks(File dir, String base) {
        List<File> chunks = new ArrayList<>();
        File[] files = dir.listFiles();
        if (files == null) {
            return chunks;
        }
        for (File file : files) {
            if (!file.isFile()) {
                continue;
            }
            Matcher matcher = CHUNK_PATTERN.matcher(file.getName());
            if (!matcher.matches()) {
                continue;
            }
            if (!base.equals(matcher.group(1))) {
                continue;
            }
            chunks.add(file);
        }
        chunks.sort(new ChunkComparator(base));
        return chunks;
    }

    /** 分片排序：无后缀的为基础文件（序号 0），其余按数字升序。 */
    private static final class ChunkComparator implements Comparator<File> {

        private final String base;

        private ChunkComparator(String base) {
            this.base = base;
        }

        @Override
        public int compare(File first, File second) {
            return Integer.compare(indexOf(first), indexOf(second));
        }

        private int indexOf(File file) {
            Matcher matcher = CHUNK_PATTERN.matcher(file.getName());
            if (!matcher.matches() || !base.equals(matcher.group(1))) {
                return Integer.MAX_VALUE;
            }
            String suffix = matcher.group(2);
            return suffix == null ? 0 : Integer.parseInt(suffix);
        }
    }

    // ------------------------------------------------------------------
    // 省份坐标 / 孔洞
    // ------------------------------------------------------------------

    private static List<List<Point2D.Double>> readRingChunks(List<File> chunks)
            throws IOException {
        List<List<Point2D.Double>> rings = new ArrayList<>();
        for (File chunk : chunks) {
            Object root = AoHDataParser.parse(readText(chunk));
            List<Object> data = AoHDataParser.asArray(
                AoHDataParser.asObject(root).get("Data"));
            for (Object entry : data) {
                Map<String, Object> fields = AoHDataParser.asObject(entry);
                rings.add(readRing(fields));
            }
        }
        return rings;
    }

    private static List<Point2D.Double> readRing(Map<String, Object> fields) {
        List<Object> xs = AoHDataParser.asArray(fields.get("pX"));
        List<Object> ys = AoHDataParser.asArray(fields.get("pY"));
        int count = Math.min(xs.size(), ys.size());
        List<Point2D.Double> ring = new ArrayList<>(count);
        for (int i = 0; i < count; i++) {
            double x = AoHDataParser.asInt(xs.get(i), 0);
            double y = AoHDataParser.asInt(ys.get(i), 0);
            if (ring.isEmpty()
                    || ring.get(ring.size() - 1).x != x
                    || ring.get(ring.size() - 1).y != y) {
                ring.add(new Point2D.Double(x, y));
            }
        }
        // 去掉与首点重复的闭合点
        if (ring.size() > 1) {
            Point2D.Double first = ring.get(0);
            Point2D.Double last = ring.get(ring.size() - 1);
            if (first.x == last.x && first.y == last.y) {
                ring.remove(ring.size() - 1);
            }
        }
        return ring;
    }

    /**
     * 把扁平的孔洞列表分配给各自的外环。
     *
     * <p>规则：孔洞归属 = 外环严格包含孔洞某顶点的省份中，外环面积最小者。
     * 这对嵌套情形正确：内层省份的外环不会「严格包含」孔洞顶点
     * （孔洞环与内层省份的外环重合或更靠外），而更外层的省份会被排除，
     * 因为它的面积大于紧邻的归属省份。</p>
     */
    private static Map<Integer, List<List<Point2D.Double>>> assignHoles(
            List<List<Point2D.Double>> shells,
            List<List<Point2D.Double>> holeRings) {
        Map<Integer, List<List<Point2D.Double>>> result = new HashMap<>();
        if (holeRings.isEmpty()) {
            return result;
        }

        double[] shellAreas = new double[shells.size()];
        double[][] shellEnvelopes = new double[shells.size()][];
        for (int i = 0; i < shells.size(); i++) {
            shellAreas[i] = ringArea(shells.get(i));
            shellEnvelopes[i] = envelope(shells.get(i));
        }

        int associated = 0;
        for (List<Point2D.Double> hole : holeRings) {
            if (hole.size() < 3) {
                continue;
            }
            int owner = findOwner(shells, shellAreas, shellEnvelopes, hole);
            if (owner < 0) {
                continue;
            }
            result.computeIfAbsent(owner, k -> new ArrayList<>()).add(hole);
            associated++;
        }
        if (associated != holeRings.size()) {
            System.err.println("[AoH3] 有 " + (holeRings.size() - associated)
                + " 个孔洞无法确定归属，已跳过");
        }
        return result;
    }

    private static int findOwner(List<List<Point2D.Double>> shells,
                                 double[] shellAreas,
                                 double[][] shellEnvelopes,
                                 List<Point2D.Double> hole) {
        // 取孔洞的几个代表性顶点；只要有一个能定位到候选省份即可
        int[] sampleIndexes = {0, hole.size() / 2, hole.size() - 1};
        for (int sampleIndex : sampleIndexes) {
            Point2D.Double vertex = hole.get(sampleIndex);
            int bestOwner = -1;
            double bestArea = Double.POSITIVE_INFINITY;
            for (int id = 0; id < shells.size(); id++) {
                List<Point2D.Double> shell = shells.get(id);
                if (shell.size() < 3 || shellAreas[id] <= 0.0) {
                    continue;
                }
                // 先用包围盒剔除绝大部分省份，再做精确射线法
                if (!envelopeContains(shellEnvelopes[id], vertex)) {
                    continue;
                }
                if (!strictlyContains(shell, vertex)) {
                    continue;
                }
                // 取候选中外环面积最小者
                if (shellAreas[id] < bestArea) {
                    bestArea = shellAreas[id];
                    bestOwner = id;
                }
            }
            if (bestOwner >= 0) {
                return bestOwner;
            }
        }
        return -1;
    }

    private static double[] envelope(List<Point2D.Double> ring) {
        double minX = Double.POSITIVE_INFINITY;
        double minY = Double.POSITIVE_INFINITY;
        double maxX = Double.NEGATIVE_INFINITY;
        double maxY = Double.NEGATIVE_INFINITY;
        for (Point2D.Double point : ring) {
            minX = Math.min(minX, point.x);
            minY = Math.min(minY, point.y);
            maxX = Math.max(maxX, point.x);
            maxY = Math.max(maxY, point.y);
        }
        return new double[]{minX, minY, maxX, maxY};
    }

    private static boolean envelopeContains(double[] envelope,
                                            Point2D.Double point) {
        return point.x >= envelope[0] && point.x <= envelope[2]
            && point.y >= envelope[1] && point.y <= envelope[3];
    }

    // ------------------------------------------------------------------
    // 名称 / 类型 / 邻接
    // ------------------------------------------------------------------

    private static Map<Integer, String> readCityNames(File mapDir) {
        Map<Integer, String> names = new HashMap<>();
        File citiesFile = new File(mapDir, "cities/cities.json");
        if (!citiesFile.isFile()) {
            return names;
        }
        try {
            Object root = AoHDataParser.parse(readText(citiesFile));
            for (Object entry : AoHDataParser.asArray(root)) {
                Map<String, Object> fields = AoHDataParser.asObject(entry);
                int provinceId = AoHDataParser.asInt(fields.get("p"), -1);
                String name = AoHDataParser.asString(fields.get("Name"));
                if (provinceId >= 0 && name != null) {
                    names.put(provinceId, name);
                }
            }
        } catch (IOException ex) {
            System.err.println("[AoH3] 无法读取 cities.json: "
                + ex.getMessage());
        }
        return names;
    }

    private static Map<Integer, PlotType> readProvinceTypes(File mapDir,
                                                            int plotCount) {
        Map<Integer, PlotType> types = new HashMap<>();
        File details = new File(mapDir, "data/ProvinceDetails.json");
        if (!details.isFile()) {
            return types;
        }
        try {
            Object root = AoHDataParser.parse(readText(details));
            for (Object entry : AoHDataParser.asArray(root)) {
                Map<String, Object> fields = AoHDataParser.asObject(entry);
                int provinceId = AoHDataParser.asInt(fields.get("pid"), -1);
                int landProvince = AoHDataParser.asInt(fields.get("lp"), -1);
                if (provinceId < 0 || provinceId >= plotCount) {
                    continue;
                }
                // 与 AoHMapExporter.resolveLandProvinceValue 对称：
                // -2 海、-3 湖/封闭海 → 水域；其余（含 -1 陆地）→ 陆地
                types.put(provinceId,
                    (landProvince == -2 || landProvince == -3)
                        ? PlotType.WATER
                        : PlotType.LAND);
            }
        } catch (IOException ex) {
            System.err.println("[AoH3] 无法读取 ProvinceDetails.json: "
                + ex.getMessage());
        }
        return types;
    }

    private static Map<Integer, List<Integer>> readAdjacency(File mapDir,
                                                             int plotCount) {
        Map<Integer, List<Integer>> adjacency = new HashMap<>();
        List<File> chunks = collectChunks(
            new File(mapDir, "data/ProvinceNeighboringProvinces"),
            "ProvinceNeighboringProvinces");
        for (File chunk : chunks) {
            try {
                Object root = AoHDataParser.parse(readText(chunk));
                for (Object entry : AoHDataParser.asArray(root)) {
                    Map<String, Object> fields = AoHDataParser.asObject(entry);
                    int first = AoHDataParser.asInt(fields.get("pid"), -1);
                    int second = AoHDataParser.asInt(fields.get("wp"), -1);
                    if (first < 0 || second < 0
                            || first >= plotCount || second >= plotCount
                            || first == second) {
                        continue;
                    }
                    adjacency.computeIfAbsent(first, k -> new ArrayList<>())
                        .add(second);
                    adjacency.computeIfAbsent(second, k -> new ArrayList<>())
                        .add(first);
                }
            } catch (IOException ex) {
                System.err.println("[AoH3] 无法读取邻接分片 " + chunk.getName()
                    + ": " + ex.getMessage());
            }
        }
        // 去重并排序
        for (Map.Entry<Integer, List<Integer>> entry : adjacency.entrySet()) {
            List<Integer> neighbors = entry.getValue();
            List<Integer> unique = new ArrayList<>(new java.util.LinkedHashSet<>(neighbors));
            unique.sort(Integer::compareTo);
            entry.setValue(unique);
        }
        return adjacency;
    }

    // ------------------------------------------------------------------
    // 省份颜色（从 provinces/0.png 采样）
    // ------------------------------------------------------------------

    private static BufferedImage loadProvinceImage(File mapDir) {
        File imageFile = new File(mapDir, "provinces/0.png");
        if (!imageFile.isFile()) {
            return null;
        }
        try {
            return ImageIO.read(imageFile);
        } catch (IOException ex) {
            System.err.println("[AoH3] 无法读取省份图 provinces/0.png: "
                + ex.getMessage());
            return null;
        }
    }

    private static int resolveColor(BufferedImage image, PlotObject plot,
                                    int plotId) {
        if (image == null) {
            return fallbackColor(plot.getType(), plotId);
        }
        // 收集若干「省份内部」候选点，取出现次数最多的颜色
        List<Point2D.Double> samples = interiorPoints(plot, 12);
        Map<Integer, Integer> colorVotes = new HashMap<>();
        for (Point2D.Double sample : samples) {
            Integer color = sampleProvinceColor(image, sample);
            if (color != null) {
                colorVotes.merge(color, 1, Integer::sum);
            }
        }
        if (colorVotes.isEmpty()) {
            return fallbackColor(plot.getType(), plotId);
        }
        int bestColor = 0;
        int bestVotes = -1;
        for (Map.Entry<Integer, Integer> entry : colorVotes.entrySet()) {
            if (entry.getValue() > bestVotes) {
                bestVotes = entry.getValue();
                bestColor = entry.getKey();
            }
        }
        return bestColor;
    }

    private static Integer sampleProvinceColor(BufferedImage image,
                                               Point2D.Double point) {
        int x = (int) Math.round(point.x);
        int y = (int) Math.round(point.y);
        if (x < 0 || y < 0 || x >= image.getWidth() || y >= image.getHeight()) {
            return null;
        }
        int argb = image.getRGB(x, y);
        if ((argb >>> 24) < 128) {
            // 透明 = 省份外（背景或孔洞），不能代表该省份颜色
            return null;
        }
        return argb & 0x00FFFFFF;
    }

    private static int fallbackColor(PlotType type, int plotId) {
        // 无省份图时给一个与 id 相关的稳定颜色，避免下游全部撞色
        int base = type.getDefaultColor();
        int salt = (plotId * 265443576) & 0x00FFFFFF;
        return (base & 0x00FFFFFF) ^ (salt & 0x101010);
    }

    /**
     * 在「外环内部但不在任何孔洞内」的区域中找若干内部点。
     *
     * <p>沿水平扫描线计算外环内的 x 区间，扣除孔洞区间，取每条扫描线上
     * 最长剩余区间的中点作为候选内部点。这种点保证落在省份的实际填充区内，
     * 因此采样得到的颜色就是该省份自身的颜色（不会被嵌套省份污染）。</p>
     */
    private static List<Point2D.Double> interiorPoints(PlotObject plot,
                                                       int scanlineCount) {
        List<Point2D.Double> points = new ArrayList<>();
        List<Point2D.Double> shell = plot.getBoundaryPoints();
        if (shell.size() < 3) {
            return points;
        }
        double minY = Double.POSITIVE_INFINITY;
        double maxY = Double.NEGATIVE_INFINITY;
        for (Point2D.Double point : shell) {
            minY = Math.min(minY, point.y);
            maxY = Math.max(maxY, point.y);
        }
        if (maxY - minY < 1.0) {
            return points;
        }
        List<List<Point2D.Double>> holes = plot.getHoleBoundaryPoints();
        double step = (maxY - minY) / (scanlineCount + 1);
        if (step < 1.0) {
            step = 1.0;
            scanlineCount = (int) Math.min(scanlineCount,
                Math.max(1, maxY - minY - 1));
        }
        for (int i = 1; i <= scanlineCount; i++) {
            double y = minY + i * step;
            List<double[]> runs = insideRuns(shell, y);
            if (runs.isEmpty()) {
                continue;
            }
            for (List<Point2D.Double> hole : holes) {
                if (hole.size() < 3) {
                    continue;
                }
                runs = subtractRuns(runs, insideRuns(hole, y));
            }
            double[] longest = longestRun(runs);
            if (longest != null) {
                points.add(new Point2D.Double(
                    0.5 * (longest[0] + longest[1]), y));
            }
        }
        return points;
    }

    /** 计算环在某条水平线上的「内部」x 区间（扫描线与环求交后排序配对）。 */
    private static List<double[]> insideRuns(List<Point2D.Double> ring,
                                             double y) {
        List<Double> crossings = new ArrayList<>();
        int count = ring.size();
        for (int i = 0; i < count; i++) {
            Point2D.Double a = ring.get(i);
            Point2D.Double b = ring.get((i + 1) % count);
            if (a.y == b.y) {
                continue;
            }
            double t = (y - a.y) / (b.y - a.y);
            if (t < 0.0 || t >= 1.0) {
                continue;
            }
            crossings.add(a.x + t * (b.x - a.x));
        }
        crossings.sort(Double::compareTo);
        List<double[]> runs = new ArrayList<>();
        for (int i = 0; i + 1 < crossings.size(); i += 2) {
            runs.add(new double[]{crossings.get(i), crossings.get(i + 1)});
        }
        return runs;
    }

    private static List<double[]> subtractRuns(List<double[]> runs,
                                               List<double[]> holes) {
        if (holes.isEmpty()) {
            return runs;
        }
        List<double[]> result = new ArrayList<>(runs);
        for (double[] hole : holes) {
            List<double[]> next = new ArrayList<>();
            for (double[] run : result) {
                if (hole[1] <= run[0] || hole[0] >= run[1]) {
                    next.add(run);
                } else {
                    if (hole[0] > run[0]) {
                        next.add(new double[]{run[0], hole[0]});
                    }
                    if (hole[1] < run[1]) {
                        next.add(new double[]{hole[1], run[1]});
                    }
                }
            }
            result = next;
        }
        return result;
    }

    private static double[] longestRun(List<double[]> runs) {
        double[] longest = null;
        double maxLength = 0.0;
        for (double[] run : runs) {
            double length = run[1] - run[0];
            if (length > maxLength) {
                maxLength = length;
                longest = run;
            }
        }
        return longest;
    }

    // ------------------------------------------------------------------
    // 几何工具
    // ------------------------------------------------------------------

    private static double ringArea(List<Point2D.Double> ring) {
        if (ring.size() < 3) {
            return 0.0;
        }
        double doubled = 0.0;
        int count = ring.size();
        for (int i = 0; i < count; i++) {
            Point2D.Double a = ring.get(i);
            Point2D.Double b = ring.get((i + 1) % count);
            doubled += a.x * b.y - b.x * a.y;
        }
        return Math.abs(doubled) * 0.5;
    }

    /** 射线法判断点是否严格落在环内部（恰好在边界上返回 false）。 */
    private static boolean strictlyContains(List<Point2D.Double> ring,
                                            Point2D.Double point) {
        boolean inside = false;
        int count = ring.size();
        for (int i = 0, j = count - 1; i < count; j = i++) {
            Point2D.Double a = ring.get(i);
            Point2D.Double b = ring.get(j);
            if (a.y == b.y) {
                // 水平边：在线上的点视为边界，不算严格内部
                if (point.y == a.y
                        && point.x > Math.min(a.x, b.x)
                        && point.x < Math.max(a.x, b.x)) {
                    return false;
                }
                continue;
            }
            if ((a.y > point.y) != (b.y > point.y)) {
                double intersectionX = a.x
                    + (point.y - a.y) * (b.x - a.x) / (b.y - a.y);
                if (point.x < intersectionX) {
                    inside = !inside;
                } else if (point.x == intersectionX) {
                    // 恰在边上 → 不严格内部
                    return false;
                }
            }
        }
        return inside;
    }

    // ------------------------------------------------------------------
    // 文件与进度
    // ------------------------------------------------------------------

    private static String readText(File file) throws IOException {
        return new String(Files.readAllBytes(file.toPath()),
            StandardCharsets.UTF_8);
    }

    private static String nameFor(Map<Integer, String> names, int id) {
        String name = names.get(id);
        if (name != null && !name.isEmpty()) {
            return name;
        }
        return "Province_" + id;
    }

    private void report(int current, int total, String stage) {
        if (progressListener != null) {
            progressListener.onProgress(current, total, stage);
        } else {
            System.out.println("[AoH3] " + stage);
        }
    }

    /** 导入进度回调（工作线程调用）。 */
    public interface ProgressListener {

        void onProgress(int current, int total, String stage);

        default boolean isCancelled() {
            return false;
        }
    }
}
