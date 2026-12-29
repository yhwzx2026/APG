package plotgenerator.persistence;

import java.awt.Color;
import java.awt.Graphics2D;
import java.awt.geom.Path2D;
import java.awt.geom.Point2D;
import java.awt.geom.Rectangle2D;
import java.awt.image.BufferedImage;
import java.io.BufferedWriter;
import java.io.File;
import java.io.FileOutputStream;
import java.io.IOException;
import java.io.OutputStreamWriter;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.Locale;
import java.util.Set;

import javax.imageio.ImageIO;

import plotgenerator.core.PlotManager;
import plotgenerator.core.PlotObject;
import plotgenerator.core.PlotType;

/**
 * 把 {@link PlotObject} 列表写回 P 社游戏的省份图格式 ——
 * 「任意格式互转」体系中 P 社游戏一侧的<b>写入</b>实现。
 *
 * <p>对每种游戏产出两类文件：</p>
 * <ul>
 *   <li><b>省份色块图</b>（provinces.bmp / provinces.png / locations.png）：
 *       把每个地块按其唯一 RGB 栅格化到同一张画布上。未覆盖的像素保持
 *       哨兵色（纯黑），在 definition 中对应省份 0。</li>
 *   <li><b>省份定义</b>（definition.csv / 0_default.txt / province_terrains.txt）：
 *       按各游戏的列格式写出「id/颜色/名称/类型/地形」映射，
 *       确保本工具的读取侧（{@link plotgenerator.importer.ParadoxMapImporter}
 *       及各定义加载器）能把导出结果原样读回来。</li>
 * </ul>
 *
 * <p>需要 default.map 的游戏（英白拉多 / CK3 / 维多利亚3）会额外写出
 * 海洋、湖泊与不可通行分组；维多利亚3 还会写出最小的 state_regions 目录，
 * 因为它的定义加载器要求该目录存在且至少包含一个 STATE_* 定义。</p>
 *
 * <p>本类不接触 Swing，只通过 {@link ProgressCallback} 报告进度。</p>
 */
public final class ParadoxMapWriter {

    /** 支持写入的 P 社游戏。 */
    public enum Game {

        /** 欧陆风云4：provinces.bmp + definition.csv（6 列）。 */
        EU4("欧陆风云4", "provinces", "bmp", "definition.csv",
            CsvLayout.EU4, DefaultMapStyle.NONE),

        /** 钢铁雄心4：provinces.bmp + definition.csv（8 列）。 */
        HOI4("钢铁雄心4", "provinces", "bmp", "definition.csv",
            CsvLayout.HOI4, DefaultMapStyle.NONE),

        /** 英白拉多:罗马：provinces.png + definition.csv + default.map（整数分组）。 */
        IMPERATOR("英白拉多:罗马", "provinces", "png", "definition.csv",
            CsvLayout.GENERIC, DefaultMapStyle.INTEGER_IDS),

        /** 十字军之王3：provinces.png + definition.csv + default.map（整数分组）。 */
        CRUSADER_KINGS3("十字军之王3", "provinces", "png", "definition.csv",
            CsvLayout.GENERIC, DefaultMapStyle.INTEGER_IDS),

        /** 欧陆风云5：locations.png + named_locations/0_default.txt（key = 颜色）。 */
        EU5("欧陆风云5", "locations", "png",
            "named_locations/" + EU5_DEFINITION_NAME,
            CsvLayout.NONE, DefaultMapStyle.NONE),

        /** 维多利亚3：provinces.png + province_terrains.txt + default.map（颜色键）+ state_regions。 */
        VICTORIA3("维多利亚3", "provinces", "png", "province_terrains.txt",
            CsvLayout.NONE, DefaultMapStyle.COLOR_KEYS);

        private final String displayName;
        private final String imageBaseName;
        private final String imageExtension;
        private final String definitionPath;
        private final CsvLayout csvLayout;
        private final DefaultMapStyle defaultMapStyle;

        Game(String displayName, String imageBaseName, String imageExtension,
             String definitionPath, CsvLayout csvLayout,
             DefaultMapStyle defaultMapStyle) {
            this.displayName = displayName;
            this.imageBaseName = imageBaseName;
            this.imageExtension = imageExtension;
            this.definitionPath = definitionPath;
            this.csvLayout = csvLayout;
            this.defaultMapStyle = defaultMapStyle;
        }

        public String getDisplayName() {
            return displayName;
        }

        /** 相对输出目录的省份图文件名。 */
        public String getImageFileName() {
            return imageBaseName + "." + imageExtension;
        }

        /** 相对输出目录的定义文件路径（可能含子目录）。 */
        public String getDefinitionPath() {
            return definitionPath;
        }

        /** 是否写出 state_regions 目录（仅维多利亚3）。 */
        public boolean writesStateRegions() {
            return this == VICTORIA3;
        }
    }

    private enum CsvLayout {
        NONE,       // 非 CSV 定义（EU5 / V3 的文本定义）
        EU4,        // id;r;g;b;name;x
        HOI4,       // id;r;g;b;type;coastal;terrain;continent
        GENERIC     // id;r;g;b;name（英白拉多 / CK3）
    }

    private enum DefaultMapStyle {
        NONE,           // 不写 default.map
        INTEGER_IDS,    // sea_zones/lakes/... = { 整数id ... }
        COLOR_KEYS      // sea_starts/lakes = { "xRRGGBB" ... }
    }

    /** 写入过程中的进度回调（在工作线程调用）。 */
    public interface ProgressCallback {
        void onProgress(int current, int total, String stage);

        boolean isCancelled();
    }

    /** 画布像素数上限（超过则拒绝，避免 OOM）。 */
    private static final long MAX_CANVAS_PIXELS = 120_000_000L;

    /** 画布尺寸上限（BufferedImage 单边上限）。 */
    private static final int MAX_CANVAS_SIDE = 32_000;

    /** 未被任何地块覆盖的像素颜色（纯黑），对应省份 0。 */
    private static final int SENTINEL_RGB = 0x000000;

    static final String EU5_DEFINITION_NAME = "0_default.txt";

    private ParadoxMapWriter() {
    }

    /**
     * 把地块仓库的内容写为目标游戏的地图格式。
     *
     * @param plotManager 地块仓库
     * @param outputDir   输出目录（不存在时自动创建）
     * @param game        目标游戏
     * @param callback    进度回调，可为 {@code null}
     */
    public static void write(PlotManager plotManager, File outputDir, Game game,
                             ProgressCallback callback) throws IOException {
        if (plotManager == null) {
            throw new IllegalArgumentException("plotManager must not be null");
        }
        if (outputDir == null) {
            throw new IllegalArgumentException("outputDir must not be null");
        }
        if (plotManager.getPlotCount() == 0) {
            throw new IOException("没有可导出的地块");
        }

        List<PlotObject> plots = plotManager.getAllPlots();
        List<PlotEntry> entries = prepareEntries(plots);

        if (!outputDir.exists() && !outputDir.mkdirs()) {
            throw new IOException("无法创建输出目录: " + outputDir.getAbsolutePath());
        }

        Rectangle2D canvas = computeCanvas(plots);
        int width = clampSide(Math.ceil(canvas.getMaxX()) - Math.floor(canvas.getMinX()));
        int height = clampSide(Math.ceil(canvas.getMaxY()) - Math.floor(canvas.getMinY()));

        BufferedImage image = rasterize(
            entries, canvas, width, height, game, callback);

        File imageFile = new File(outputDir, game.getImageFileName());
        notify(callback, 0, 1, "正在写入 " + imageFile.getName() + "...");
        if (!ImageIO.write(image, game.imageExtension, imageFile)) {
            throw new IOException("无法写出图片: " + imageFile.getAbsolutePath());
        }

        notify(callback, 0, 1, "正在写入 " + game.getDefinitionPath() + "...");
        File definitionFile = new File(outputDir, game.getDefinitionPath());
        File definitionParent = definitionFile.getParentFile();
        if (definitionParent != null && !definitionParent.exists()
                && !definitionParent.mkdirs()) {
            throw new IOException("无法创建目录: " + definitionParent.getAbsolutePath());
        }
        writeDefinition(definitionFile, entries, game);

        if (game.defaultMapStyle == DefaultMapStyle.INTEGER_IDS) {
            writeIntegerDefaultMap(new File(outputDir, "default.map"), entries, game);
        } else if (game.defaultMapStyle == DefaultMapStyle.COLOR_KEYS) {
            writeColorKeyDefaultMap(new File(outputDir, "default.map"), entries);
        }

        if (game.writesStateRegions()) {
            writeStateRegions(new File(outputDir, "state_regions"), entries);
        }

        notify(callback, 1, 1, game.getDisplayName() + " 地图已写出："
            + entries.size() + " 个地块，画布 " + width + " × " + height);
    }

    // ----------------------------------------------------------------------
    // 地块准备：唯一颜色、唯一 id、类型/地形映射
    // ----------------------------------------------------------------------

    private static final class PlotEntry {
        final PlotObject plot;
        final int rgb;
        final int provinceId;
        final String name;
        final String provinceType;
        final String terrain;

        PlotEntry(PlotObject plot, int rgb, int provinceId, String name,
                  String provinceType, String terrain) {
            this.plot = plot;
            this.rgb = rgb;
            this.provinceId = provinceId;
            this.name = name;
            this.provinceType = provinceType;
            this.terrain = terrain;
        }
    }

    private static List<PlotEntry> prepareEntries(List<PlotObject> plots) {
        Set<Integer> usedColors = new HashSet<>();
        Set<Integer> usedIds = new HashSet<>();
        int nextFreeId = 1;
        for (PlotObject plot : plots) {
            int id = plot.getId();
            if (id > 0) {
                nextFreeId = Math.max(nextFreeId, id + 1);
            }
        }

        List<PlotEntry> entries = new ArrayList<>(plots.size());
        for (PlotObject plot : plots) {
            int rgb = plot.getColorRGB() & 0x00FFFFFF;
            if (rgb == SENTINEL_RGB || !usedColors.add(rgb)) {
                rgb = pickFreeColor(usedColors);
                usedColors.add(rgb);
            }

            int id = plot.getId();
            if (id <= 0 || !usedIds.add(id)) {
                while (!usedIds.add(nextFreeId)) {
                    nextFreeId++;
                }
                id = nextFreeId;
            }

            String name = plot.getName();
            if (name == null || name.trim().isEmpty()) {
                name = "Province_" + id;
            }
            String type = provinceTypeOf(plot.getType());
            entries.add(new PlotEntry(plot, rgb, id, name.trim(), type,
                terrainOf(plot.getType())));
        }
        return entries;
    }

    /** 在已用颜色集合之外挑一个新颜色（确定性递增，避开哨兵色）。 */
    private static int pickFreeColor(Set<Integer> usedColors) {
        int candidate = 0x040302;
        while (candidate == SENTINEL_RGB || usedColors.contains(candidate)) {
            candidate = (candidate + 0x9E3779) & 0x00FFFFFF;
            if (candidate == 0) {
                candidate = 0x010101;
            }
        }
        return candidate;
    }

    private static String provinceTypeOf(PlotType type) {
        return type == PlotType.WATER ? "sea" : "land";
    }

    /** 地块类型 → P 社标准地形名（与 ParadoxTerrainMapper 的规范词表对齐）。 */
    private static String terrainOf(PlotType type) {
        switch (type) {
            case WATER: return "sea";
            case FOREST: return "forest";
            case GLACIER: return "tundra";
            case MOUNTAIN: return "mountains";
            case DESERT: return "desert";
            case URBAN: return "plains";
            case AGRICULTURAL: return "plains";
            default: return "plains";
        }
    }

    // ----------------------------------------------------------------------
    // 栅格化
    // ----------------------------------------------------------------------

    private static Rectangle2D computeCanvas(List<PlotObject> plots) throws IOException {
        double minX = Double.POSITIVE_INFINITY;
        double minY = Double.POSITIVE_INFINITY;
        double maxX = Double.NEGATIVE_INFINITY;
        double maxY = Double.NEGATIVE_INFINITY;
        for (PlotObject plot : plots) {
            Rectangle2D bounds = plot.getBounds();
            if (bounds == null || bounds.isEmpty()) {
                continue;
            }
            minX = Math.min(minX, bounds.getMinX());
            minY = Math.min(minY, bounds.getMinY());
            maxX = Math.max(maxX, bounds.getMaxX());
            maxY = Math.max(maxY, bounds.getMaxY());
        }
        if (!Double.isFinite(minX) || !Double.isFinite(maxX)
                || maxX <= minX || maxY <= minY) {
            throw new IOException("无法计算地图边界：地块没有有效几何形状");
        }
        return new Rectangle2D.Double(minX, minY, maxX - minX, maxY - minY);
    }

    private static int clampSide(double value) throws IOException {
        if (value <= 0) {
            throw new IOException("地图边界尺寸非法");
        }
        int side = (int) Math.min(value, MAX_CANVAS_SIDE);
        if (side <= 0) {
            throw new IOException("地图边界尺寸非法");
        }
        return side;
    }

    private static BufferedImage rasterize(List<PlotEntry> entries,
                                           Rectangle2D canvas,
                                           int width, int height, Game game,
                                           ProgressCallback callback)
            throws IOException {
        if ((long) width * height > MAX_CANVAS_PIXELS) {
            throw new IOException(String.format(Locale.ROOT,
                "地图画布过大（%d × %d = %,d 像素），超过写入上限 %,d 像素。"
                    + "请先缩小地块或减少导出范围。",
                width, height, (long) width * height, MAX_CANVAS_PIXELS));
        }

        BufferedImage image = new BufferedImage(width, height,
            BufferedImage.TYPE_INT_RGB);
        Graphics2D graphics = image.createGraphics();
        try {
            graphics.setRenderingHint(java.awt.RenderingHints.KEY_ANTIALIASING,
                java.awt.RenderingHints.VALUE_ANTIALIAS_OFF);
            graphics.setColor(new Color(SENTINEL_RGB));
            graphics.fillRect(0, 0, width, height);

            double originX = Math.floor(canvas.getMinX());
            double originY = Math.floor(canvas.getMinY());
            int cancelled = 0;
            for (int i = 0; i < entries.size(); i++) {
                if (callback != null && callback.isCancelled()) {
                    throw new IOException("导出已被取消");
                }
                PlotEntry entry = entries.get(i);
                Path2D path = buildPath(entry.plot, originX, originY);
                if (path == null) {
                    continue;
                }
                graphics.setColor(new Color(entry.rgb, false));
                graphics.fill(path);
                if (cancelled++ % 200 == 0) {
                    notify(callback, i, entries.size(),
                        "正在栅格化省份 " + (i + 1) + "/" + entries.size());
                }
            }
        } finally {
            graphics.dispose();
        }
        return image;
    }

    /** 外环 + 孔洞，使用奇偶填充规则；坐标平移到画布原点。 */
    private static Path2D buildPath(PlotObject plot, double originX, double originY) {
        List<Point2D.Double> outer = plot.getBoundaryPoints();
        if (outer == null || outer.size() < 3) {
            return null;
        }
        Path2D path = new Path2D.Double(Path2D.WIND_EVEN_ODD);
        appendRing(path, outer, originX, originY);
        for (List<Point2D.Double> hole : plot.getHoleBoundaryPoints()) {
            if (hole != null && hole.size() >= 3) {
                appendRing(path, hole, originX, originY);
            }
        }
        return path;
    }

    private static void appendRing(Path2D path, List<Point2D.Double> ring,
                                   double originX, double originY) {
        Point2D.Double first = ring.get(0);
        path.moveTo(first.x - originX, first.y - originY);
        for (int i = 1; i < ring.size(); i++) {
            Point2D.Double point = ring.get(i);
            path.lineTo(point.x - originX, point.y - originY);
        }
        path.closePath();
    }

    // ----------------------------------------------------------------------
    // 定义文件
    // ----------------------------------------------------------------------

    private static void writeDefinition(File file, List<PlotEntry> entries, Game game)
            throws IOException {
        switch (game.csvLayout) {
            case EU4:
                writeCsv(file, entries, writer -> {
                    writer.write("0;0;0;0;Unknown;x");
                    writer.newLine();
                    for (PlotEntry entry : entries) {
                        writer.write(String.format(Locale.ROOT,
                            "%d;%d;%d;%d;%s;x",
                            entry.provinceId,
                            (entry.rgb >> 16) & 0xFF,
                            (entry.rgb >> 8) & 0xFF,
                            entry.rgb & 0xFF,
                            csvSafe(entry.name)));
                        writer.newLine();
                    }
                });
                break;

            case HOI4:
                writeCsv(file, entries, writer -> {
                    writer.write("0;0;0;0;sea;false;ocean;");
                    writer.newLine();
                    for (PlotEntry entry : entries) {
                        writer.write(String.format(Locale.ROOT,
                            "%d;%d;%d;%d;%s;false;%s;",
                            entry.provinceId,
                            (entry.rgb >> 16) & 0xFF,
                            (entry.rgb >> 8) & 0xFF,
                            entry.rgb & 0xFF,
                            entry.provinceType,
                            entry.terrain));
                        writer.newLine();
                    }
                });
                break;

            case GENERIC:
                writeCsv(file, entries, writer -> {
                    for (PlotEntry entry : entries) {
                        writer.write(String.format(Locale.ROOT,
                            "%d;%d;%d;%d;%s",
                            entry.provinceId,
                            (entry.rgb >> 16) & 0xFF,
                            (entry.rgb >> 8) & 0xFF,
                            entry.rgb & 0xFF,
                            csvSafe(entry.name)));
                        writer.newLine();
                    }
                });
                break;

            case NONE:
                if (game == Game.EU5) {
                    writeEU5Locations(file, entries);
                } else if (game == Game.VICTORIA3) {
                    writeVictoria3Terrains(file, entries);
                }
                break;

            default:
                throw new IOException("未知的定义布局: " + game.csvLayout);
        }
    }

    private interface CsvLineWriter {
        void write(BufferedWriter writer) throws IOException;
    }

    private static void writeCsv(File file, List<PlotEntry> entries,
                                 CsvLineWriter lineWriter) throws IOException {
        try (BufferedWriter writer = newWriter(file)) {
            lineWriter.write(writer);
        }
    }

    /** EU5：{@code location_key = RRGGBB}，key 必须唯一。 */
    private static void writeEU5Locations(File file, List<PlotEntry> entries)
            throws IOException {
        Set<String> usedKeys = new HashSet<>();
        try (BufferedWriter writer = newWriter(file)) {
            writer.write("# 由地块格式转换导出的 EU5 location 定义");
            writer.newLine();
            for (PlotEntry entry : entries) {
                String key = uniqueKey(sanitizeKey(entry.name), entry.provinceId, usedKeys);
                writer.write(String.format(Locale.ROOT,
                    "%s = %06X", key, entry.rgb));
                writer.newLine();
            }
        }
    }

    /** 维多利亚3：{@code xRRGGBB = "terrain"}。 */
    private static void writeVictoria3Terrains(File file, List<PlotEntry> entries)
            throws IOException {
        try (BufferedWriter writer = newWriter(file)) {
            for (PlotEntry entry : entries) {
                writer.write(String.format(Locale.ROOT,
                    "x%06X = \"%s\"", entry.rgb, entry.terrain));
                writer.newLine();
            }
        }
    }

    // ----------------------------------------------------------------------
    // default.map
    // ----------------------------------------------------------------------

    private static void writeIntegerDefaultMap(File file, List<PlotEntry> entries,
                                               Game game) throws IOException {
        List<Integer> seas = new ArrayList<>();
        for (PlotEntry entry : entries) {
            if ("sea".equals(entry.provinceType)) {
                seas.add(entry.provinceId);
            }
        }
        try (BufferedWriter writer = newWriter(file)) {
            writer.write("# 由地块格式转换导出的 default.map");
            writer.newLine();
            writeIntegerGroup(writer, "sea_zones", seas);
            writeIntegerGroup(writer, "lakes", new ArrayList<>());
            if (game == Game.CRUSADER_KINGS3) {
                writeIntegerGroup(writer, "river_provinces", new ArrayList<>());
                writeIntegerGroup(writer, "impassable_mountains", new ArrayList<>());
            }
        }
    }

    private static void writeIntegerGroup(BufferedWriter writer, String name,
                                          List<Integer> ids) throws IOException {
        writer.write(name + " = {");
        writer.newLine();
        for (int id : ids) {
            writer.write("  " + id);
            writer.newLine();
        }
        writer.write("}");
        writer.newLine();
    }

    private static void writeColorKeyDefaultMap(File file, List<PlotEntry> entries)
            throws IOException {
        List<String> seas = new ArrayList<>();
        for (PlotEntry entry : entries) {
            if ("sea".equals(entry.provinceType)) {
                seas.add(String.format(Locale.ROOT, "x%06X", entry.rgb));
            }
        }
        try (BufferedWriter writer = newWriter(file)) {
            writer.write("# 由地块格式转换导出的 default.map");
            writer.newLine();
            writeColorKeyGroup(writer, "sea_starts", seas);
            writeColorKeyGroup(writer, "lakes", new ArrayList<>());
        }
    }

    private static void writeColorKeyGroup(BufferedWriter writer, String name,
                                           List<String> keys) throws IOException {
        writer.write(name + " = {");
        writer.newLine();
        for (String key : keys) {
            writer.write("  \"" + key + "\"");
            writer.newLine();
        }
        writer.write("}");
        writer.newLine();
    }

    // ----------------------------------------------------------------------
    // 维多利亚3 state_regions
    // ----------------------------------------------------------------------

    private static void writeStateRegions(File directory, List<PlotEntry> entries)
            throws IOException {
        if (!directory.exists() && !directory.mkdirs()) {
            throw new IOException("无法创建 state_regions 目录: "
                + directory.getAbsolutePath());
        }
        File file = new File(directory, "0_generated_states.txt");
        try (BufferedWriter writer = newWriter(file)) {
            writer.write("STATE_GENERATED = {");
            writer.newLine();
            writer.write("  id = 1");
            writer.newLine();
            writer.write("  provinces = {");
            writer.newLine();
            for (PlotEntry entry : entries) {
                writer.write(String.format(Locale.ROOT,
                    "    \"x%06X\"", entry.rgb));
                writer.newLine();
            }
            writer.write("  }");
            writer.newLine();
            writer.write("}");
            writer.newLine();
        }
    }

    // ----------------------------------------------------------------------
    // 工具
    // ----------------------------------------------------------------------

    private static BufferedWriter newWriter(File file) throws IOException {
        return new BufferedWriter(new OutputStreamWriter(
            new FileOutputStream(file), StandardCharsets.UTF_8));
    }

    /** CSV 名称列：去掉分号与换行，避免破坏行结构。 */
    private static String csvSafe(String value) {
        return value.replace(';', ',').replace("\r", " ")
            .replace("\n", " ").trim();
    }

    /** EU5/V3 键只允许字母、数字与 _ . : -。 */
    private static String sanitizeKey(String value) {
        StringBuilder builder = new StringBuilder(value.length());
        for (int i = 0; i < value.length(); i++) {
            char character = value.charAt(i);
            if (character >= 'a' && character <= 'z'
                    || character >= 'A' && character <= 'Z'
                    || character >= '0' && character <= '9'
                    || character == '_' || character == '.'
                    || character == ':' || character == '-') {
                builder.append(character);
            } else if (builder.length() == 0) {
                builder.append('p');
            } else {
                builder.append('_');
            }
        }
        if (builder.length() == 0) {
            builder.append("province");
        }
        return builder.toString();
    }

    private static String uniqueKey(String base, int provinceId, Set<String> usedKeys) {
        String key = base;
        while (key.isEmpty() || !usedKeys.add(key)) {
            key = base + "_" + provinceId;
            if (!usedKeys.add(key)) {
                key = base + "_p" + provinceId + "_" + usedKeys.size();
            }
        }
        return key;
    }

    private static void notify(ProgressCallback callback, int current, int total,
                               String stage) {
        if (callback != null) {
            callback.onProgress(current, total, stage);
        }
    }
}
