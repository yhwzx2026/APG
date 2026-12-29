package plotgenerator.plugin.builtin.format;

import java.io.File;
import java.io.IOException;
import java.util.List;

import plotgenerator.core.PlotManager;
import plotgenerator.core.PlotObject;
import plotgenerator.persistence.AoHMapExporter;
import plotgenerator.persistence.AoHMapImporter;
import plotgenerator.plugin.ConversionContext;
import plotgenerator.plugin.FileChooserSpec;
import plotgenerator.plugin.InputCollector;
import plotgenerator.plugin.MapFormat;
import plotgenerator.plugin.ProgressSink;

/**
 * Age of History 3 地图格式 —— 双向（可读可写）。
 *
 * <p><b>写入</b>侧复用 {@link AoHMapExporter} 的完整导出流水线（背景分片、
 * 省份切片、Scale 数据、Config 与剧本目录），把地块整理为可直接放进 AoH3
 * 的地图数据。</p>
 *
 * <p><b>读取</b>侧由 {@link AoHMapImporter} 把本工具导出的 AoH3 地图目录
 * 重新组装为地块：矢量多边形（含孔洞归属的自动重建）、省份名称（cities）、
 * 邻接关系、陆海类型与省份配色（provinces/0.png 采样）全部恢复，
 * 因此 AoH3 可以作为任意格式互转的输入源。</p>
 */
public final class AoH3MapFormat implements MapFormat {

    /** 目标切片边长上限：按需自动分片，单块不超过这个尺寸。 */
    private static final int TILE_TARGET = 2048;
    /** AoH3 MapEditor 限制：X/Y 方向切片数最多 10 个。 */
    private static final int MAX_TILES = 10;
    /** 导出地图长边上限（像素）。超过该尺寸的源地图会等比缩小。 */
    private static final int MAX_MAP_DIM = 8192;
    /** 小坐标范围（经纬度 / 归一化坐标 / 小图）至少放大到的长边尺寸。 */
    private static final int MIN_TARGET_DIM = 2048;
    /** 每个地块平均至少占用的像素面积，避免几千个地块挤在几百像素里糊成噪点。 */
    private static final double MIN_PROVINCE_AREA_PX = 64.0;

    private static final String ATTR_MAP_DIR = "aoh3.mapDir";

    @Override
    public String getId() {
        return "aoh3";
    }

    @Override
    public String getDisplayName() {
        return "Age of History 3 地图";
    }

    @Override
    public String getCategory() {
        return "AoH3";
    }

    @Override
    public boolean canRead() {
        return true;
    }

    @Override
    public boolean canWrite() {
        return true;
    }

    @Override
    public boolean collectReadInputs(InputCollector collector, ConversionContext ctx) {
        File mapDir = collector.chooseFile(FileChooserSpec.directory(
            "[AoH3] 选择 AoH3 地图目录（含 Config.json / data 的文件夹）"));
        if (mapDir == null) {
            return false;
        }
        if (!collector.requireDirectory(mapDir)) {
            return false;
        }
        File pointsDir = new File(mapDir, "data/ProvincePoints");
        if (!pointsDir.isDirectory()) {
            collector.showInfoMessage(
                "所选目录不像 AoH3 地图目录：缺少 data/ProvincePoints。\n"
                    + "请选择导出时生成的地图根目录（内含 Config.json、data、"
                    + "provinces 等子目录）。",
                "无法识别的 AoH3 地图目录");
            return false;
        }
        ctx.setAttribute(ATTR_MAP_DIR, mapDir);
        return true;
    }

    @Override
    public List<PlotObject> readPlots(ConversionContext ctx, ProgressSink progress)
            throws IOException {
        File mapDir = ctx.getAttribute(ATTR_MAP_DIR);
        if (mapDir == null) {
            throw new IOException("未选择 AoH3 地图目录");
        }
        AoHMapImporter importer = new AoHMapImporter();
        importer.setProgressListener(new ProgressAdapter(progress));
        return importer.importFromAoHMap(mapDir);
    }

    @Override
    public String describeReadInputs() {
        return "- AoH3 地图目录：本工具导出的地图根目录（含 Config.json、\n"
            + "  data/ProvincePoints、cities、provinces 等）。\n"
            + "恢复内容：矢量边界、孔洞（自动归属）、名称、邻接、陆海类型与颜色。";
    }

    @Override
    public boolean collectWriteInputs(InputCollector collector, ConversionContext ctx,
                                      List<PlotObject> plots) {
        File outputDir = collector.chooseFile(FileChooserSpec.saveDirectory(
            "[AoH3] 选择地图输出目录（地图名取目录名）"));
        if (outputDir == null) {
            return false;
        }
        ctx.setOutputDirectory(outputDir);
        String name = outputDir.getName();
        ctx.setOutputName(name == null || name.isEmpty() ? "NewMap" : name);
        return collector.requireDirectory(outputDir);
    }

    @Override
    public void writePlots(PlotManager plots, ConversionContext ctx, ProgressSink progress)
            throws IOException {
        File outputDir = ctx.getOutputDirectory();
        if (outputDir == null) {
            throw new IOException("未选择输出目录");
        }
        String mapName = ctx.getOutputName();
        if (mapName == null || mapName.isEmpty()) {
            mapName = outputDir.getName();
            if (mapName == null || mapName.isEmpty()) {
                mapName = "NewMap";
            }
        }
        int[] grid = resolveExportGrid(plots);
        int tileWidth = grid[0];
        int tileHeight = grid[1];
        int bgSizeX = grid[2];
        int bgSizeY = grid[3];
        if (progress != null) {
            progress.setStatus("导出 AoH3 地图：" + (tileWidth * bgSizeX) + " × "
                + (tileHeight * bgSizeY) + " 像素（"
                + bgSizeX + "×" + bgSizeY + " 切片，每片 "
                + tileWidth + "×" + tileHeight + "）");
        }
        // 地块携带背景图（如 PSD 插件的卫星底图）时，用它切分 background/ 底图，
        // 否则维持原来的纯白底图。可用 -Dplotgenerator.aoh3.useBackground=false 关闭。
        boolean useBackground = !"false".equalsIgnoreCase(
            System.getProperty("plotgenerator.aoh3.useBackground", "true"));
        File backgroundPng = null;
        if (useBackground && plots != null) {
            String backgroundPath = plots.getBackgroundPath();
            if (backgroundPath != null && !backgroundPath.trim().isEmpty()) {
                File candidate = new File(backgroundPath.trim());
                if (candidate.isFile()) {
                    backgroundPng = candidate;
                }
            }
        }
        AoHMapExporter.ExportSettings settings = backgroundPng != null
            ? AoHMapExporter.ExportSettings.png(
                tileWidth, tileHeight, bgSizeX, bgSizeY, backgroundPng)
            : AoHMapExporter.ExportSettings.white(
                tileWidth, tileHeight, bgSizeX, bgSizeY);
        if (progress != null && backgroundPng != null) {
            progress.setStatus("导出 AoH3 地图：" + (tileWidth * bgSizeX) + " × "
                + (tileHeight * bgSizeY) + " 像素（使用底图背景 "
                + backgroundPng.getName() + "）");
        }
        AoHMapExporter exporter = new AoHMapExporter();
        exporter.setExportScaleFiles(true);
        if (progress != null) {
            exporter.setProgressCallback(new ProgressAdapter(progress));
        }
        exporter.exportToAoHFormat(plots, outputDir, mapName, settings);
    }

    /**
     * 按源地图范围与地块密度自动选择导出分辨率与切片网格。
     *
     * <p>旧实现固定 256×256 切片 × 2×2 = 512×512 画布：上万地块的世界地图
     * 会被压成每地块 1–2 像素，省份图糊成噪点、ProvincePoints 退化成三角碎片，
     * 游戏里只看到一片虚线网格。这里改为：</p>
     * <ul>
     *   <li>按源坐标范围等比缩放到合适尺寸（长边默认 8192，超过才缩小）；</li>
     *   <li>经纬度 / 归一化坐标 / 小图（长边 &lt; 2048）放大到 2048 级别；</li>
     *   <li>保证平均每个地块至少 64px²（约 8×8），地块特别密的图会自动加分辨率；</li>
     *   <li>按 2048 目标切片数切分，切片数受 AoH3 的 10×10 上限约束。</li>
     * </ul>
     *
     * @return {@code {tileWidth, tileHeight, bgSizeX, bgSizeY}}
     */
    private static int[] resolveExportGrid(PlotManager plots) {
        double minX = Double.POSITIVE_INFINITY;
        double minY = Double.POSITIVE_INFINITY;
        double maxX = Double.NEGATIVE_INFINITY;
        double maxY = Double.NEGATIVE_INFINITY;
        int count = 0;
        if (plots != null) {
            for (PlotObject plot : plots.getAllPlots()) {
                if (plot == null) {
                    continue;
                }
                java.awt.geom.Rectangle2D bounds = plot.getBounds();
                if (bounds == null) {
                    continue;
                }
                minX = Math.min(minX, bounds.getMinX());
                minY = Math.min(minY, bounds.getMinY());
                maxX = Math.max(maxX, bounds.getMaxX());
                maxY = Math.max(maxY, bounds.getMaxY());
                count++;
            }
        }
        double width = maxX - minX;
        double height = maxY - minY;
        if (!(width > 0.0) || !(height > 0.0)) {
            width = 1.0;
            height = 1.0;
        }
        double maxExtent = Math.max(width, height);
        double scale;
        if (maxExtent < MIN_TARGET_DIM) {
            // 小坐标范围：经纬度、归一化坐标或很小的图，放大到 2048 级别。
            scale = MIN_TARGET_DIM / maxExtent;
        } else {
            scale = Math.min(1.0, (double) MAX_MAP_DIM / maxExtent);
        }
        if (count > 0) {
            double averageArea = width * height / (double) count;
            if (averageArea > 0.0) {
                double densityScale = Math.sqrt(MIN_PROVINCE_AREA_PX / averageArea);
                if (densityScale > scale) {
                    scale = Math.min(densityScale, (double) MAX_MAP_DIM / maxExtent);
                }
            }
        }
        int targetWidth = (int) Math.max(1L, Math.min(MAX_MAP_DIM,
            Math.round(width * scale)));
        int targetHeight = (int) Math.max(1L, Math.min(MAX_MAP_DIM,
            Math.round(height * scale)));

        int bgSizeX = Math.min(MAX_TILES, Math.max(1,
            (int) Math.ceil(targetWidth / (double) TILE_TARGET)));
        int bgSizeY = Math.min(MAX_TILES, Math.max(1,
            (int) Math.ceil(targetHeight / (double) TILE_TARGET)));
        int tileWidth = Math.max(1, (int) Math.ceil(targetWidth / (double) bgSizeX));
        int tileHeight = Math.max(1, (int) Math.ceil(targetHeight / (double) bgSizeY));
        return new int[]{tileWidth, tileHeight, bgSizeX, bgSizeY};
    }

    @Override
    public String describeWriteOutputs() {
        return "- background/、provinces/、cities/：背景与省份切片\n"
            + "- data/scales/：多级缩放数据（含省份归属与连接）\n"
            + "- data/：ProvincePoints、ProvinceNeighboringProvinces 等 JSON\n"
            + "- scenarios/Default/：默认剧本\n"
            + "- Config.json、Maps.json 等：模组配置\n\n"
            + "分辨率按源地图范围与地块密度自动选择（长边最多 8192 像素，\n"
            + "平均每地块不少于约 8×8 像素），不再固定压成 512×512。\n"
            + "若地块带有背景图（如 PSD 插件的卫星底图），background/ 底图\n"
            + "切片改用该图片（尺寸不同会自动缩放），否则生成纯白底图。\n"
            + "输出目录可直接作为 AoH3 的 map 目录使用。";
    }

    private static final class ProgressAdapter
            implements AoHMapExporter.ProgressCallback,
                       AoHMapImporter.ProgressListener {

        private final ProgressSink sink;

        private ProgressAdapter(ProgressSink sink) {
            this.sink = sink;
        }

        @Override
        public void onProgress(int current, int total, String stage) {
            if (sink != null) {
                sink.setStatus(stage);
            }
        }

        @Override
        public boolean isCancelled() {
            return false;
        }
    }
}
