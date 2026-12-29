package plotgenerator.persistence;

import java.awt.Color;
import java.awt.Dimension;
import java.awt.Graphics2D;
import java.awt.Rectangle;
import java.awt.RenderingHints;
import java.awt.geom.Path2D;
import java.awt.geom.Point2D;
import java.awt.image.BufferedImage;
import java.io.File;
import java.io.IOException;
import java.io.OutputStreamWriter;
import java.io.FileOutputStream;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.Collections;
import java.util.Comparator;
import java.util.HashMap;
import java.util.HashSet;
import java.util.Set;
import java.util.Iterator;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.TreeSet;

import javax.imageio.ImageReadParam;
import javax.imageio.ImageIO;
import javax.imageio.ImageReader;
import javax.imageio.stream.ImageInputStream;

import org.locationtech.jts.geom.Coordinate;
import org.locationtech.jts.geom.Envelope;
import org.locationtech.jts.geom.Geometry;
import org.locationtech.jts.geom.GeometryCollection;
import org.locationtech.jts.geom.GeometryFactory;
import org.locationtech.jts.geom.LineString;
import org.locationtech.jts.geom.LinearRing;
import org.locationtech.jts.geom.Polygon;
import org.locationtech.jts.geom.prep.PreparedGeometry;
import org.locationtech.jts.geom.prep.PreparedGeometryFactory;
import org.locationtech.jts.algorithm.Orientation;
import org.locationtech.jts.index.strtree.STRtree;
import org.locationtech.jts.operation.distance.DistanceOp;
import org.locationtech.jts.operation.linemerge.LineMerger;
import org.locationtech.jts.triangulate.polygon.PolygonHoleJoiner;

import plotgenerator.core.PlotManager;
import plotgenerator.core.PlotObject;
import plotgenerator.core.PlotType;
import plotgenerator.importer.ParadoxTerrainMapper;

public class AoHMapExporter {

    private static final GeometryFactory GEOMETRY_FACTORY =
        new GeometryFactory();
    private static final double AREA_EPSILON = 1.0e-7;

    private int imageWidth = 4340;
    private int imageHeight = 2160;
    private int bgSizeX = 2;
    private int bgSizeY = 1;
    private int offsetX = 0;
    private int offsetY = 0;
    private int tileWidth = 2170;
    private int tileHeight = 2160;
    private double sourceMinX = 0.0;
    private double sourceMinY = 0.0;
    private double sourceWidth = 1.0;
    private double sourceHeight = 1.0;
    private double scaleX = 1.0;
    private double scaleY = 1.0;
    private BackgroundMode backgroundMode = BackgroundMode.WHITE;
    private File backgroundPng;
    private boolean exportScaleFiles = true;
    private boolean autoProvinceConnections = true;
    private boolean autoSeaConversion = true;
    private boolean autoTerrainConversion;
    private boolean autoContinentConversion;
    private boolean autoRegionConversion;
    private boolean mergeSameProvinceExclaves = true;

    public boolean isMergeSameProvinceExclaves() {
        return mergeSameProvinceExclaves;
    }

    public void setMergeSameProvinceExclaves(boolean mergeSameProvinceExclaves) {
        this.mergeSameProvinceExclaves = mergeSameProvinceExclaves;
    }
    public enum BackgroundMode {
        WHITE,
        PNG
    }

    public static final class ExportSettings {
        private final int tileWidth;
        private final int tileHeight;
        private final int bgSizeX;
        private final int bgSizeY;
        private final BackgroundMode backgroundMode;
        private final File backgroundPng;
        private final boolean autoProvinceConnections;
        private final boolean autoSeaConversion;
        private final boolean autoTerrainConversion;
        private final boolean autoContinentConversion;
        private final boolean autoRegionConversion;

        public ExportSettings(
                int tileWidth,
                int tileHeight,
                int bgSizeX,
                int bgSizeY,
                BackgroundMode backgroundMode,
                File backgroundPng) {
            this(
                tileWidth, tileHeight, bgSizeX, bgSizeY,
                backgroundMode, backgroundPng,
                true, true, false, false, false);
        }

        public ExportSettings(
                int tileWidth,
                int tileHeight,
                int bgSizeX,
                int bgSizeY,
                BackgroundMode backgroundMode,
                File backgroundPng,
                boolean autoProvinceConnections,
                boolean autoSeaConversion) {
            this.tileWidth = tileWidth;
            this.tileHeight = tileHeight;
            this.bgSizeX = bgSizeX;
            this.bgSizeY = bgSizeY;
            this.backgroundMode =
                backgroundMode != null ? backgroundMode : BackgroundMode.WHITE;
            this.backgroundPng = backgroundPng;
            this.autoProvinceConnections = autoProvinceConnections;
            this.autoSeaConversion = autoSeaConversion;
            this.autoTerrainConversion = false;
            this.autoContinentConversion = false;
            this.autoRegionConversion = false;
        }

        public ExportSettings(
                int tileWidth,
                int tileHeight,
                int bgSizeX,
                int bgSizeY,
                BackgroundMode backgroundMode,
                File backgroundPng,
                boolean autoProvinceConnections,
                boolean autoSeaConversion,
                boolean autoTerrainConversion,
                boolean autoContinentConversion,
                boolean autoRegionConversion) {
            this.tileWidth = tileWidth;
            this.tileHeight = tileHeight;
            this.bgSizeX = bgSizeX;
            this.bgSizeY = bgSizeY;
            this.backgroundMode =
                backgroundMode != null ? backgroundMode : BackgroundMode.WHITE;
            this.backgroundPng = backgroundPng;
            this.autoProvinceConnections = autoProvinceConnections;
            this.autoSeaConversion = autoSeaConversion;
            this.autoTerrainConversion = autoTerrainConversion;
            this.autoContinentConversion = autoContinentConversion;
            this.autoRegionConversion = autoRegionConversion;
        }

        public static ExportSettings white(
                int tileWidth, int tileHeight, int bgSizeX, int bgSizeY) {
            return new ExportSettings(
                tileWidth, tileHeight, bgSizeX, bgSizeY, BackgroundMode.WHITE, null);
        }

        public static ExportSettings white(
                int tileWidth,
                int tileHeight,
                int bgSizeX,
                int bgSizeY,
                boolean autoProvinceConnections,
                boolean autoSeaConversion) {
            return new ExportSettings(
                tileWidth, tileHeight, bgSizeX, bgSizeY,
                BackgroundMode.WHITE, null,
                autoProvinceConnections, autoSeaConversion);
        }

        public static ExportSettings white(
                int tileWidth,
                int tileHeight,
                int bgSizeX,
                int bgSizeY,
                boolean autoProvinceConnections,
                boolean autoSeaConversion,
                boolean autoTerrainConversion,
                boolean autoContinentConversion,
                boolean autoRegionConversion) {
            return new ExportSettings(
                tileWidth, tileHeight, bgSizeX, bgSizeY,
                BackgroundMode.WHITE, null,
                autoProvinceConnections, autoSeaConversion,
                autoTerrainConversion, autoContinentConversion,
                autoRegionConversion);
        }

        public static ExportSettings png(
                int tileWidth,
                int tileHeight,
                int bgSizeX,
                int bgSizeY,
                File backgroundPng) {
            return new ExportSettings(
                tileWidth, tileHeight, bgSizeX, bgSizeY,
                BackgroundMode.PNG, backgroundPng);
        }

        public static ExportSettings png(
                int tileWidth,
                int tileHeight,
                int bgSizeX,
                int bgSizeY,
                File backgroundPng,
                boolean autoProvinceConnections,
                boolean autoSeaConversion) {
            return new ExportSettings(
                tileWidth, tileHeight, bgSizeX, bgSizeY,
                BackgroundMode.PNG, backgroundPng,
                autoProvinceConnections, autoSeaConversion);
        }

        public static ExportSettings png(
                int tileWidth,
                int tileHeight,
                int bgSizeX,
                int bgSizeY,
                File backgroundPng,
                boolean autoProvinceConnections,
                boolean autoSeaConversion,
                boolean autoTerrainConversion,
                boolean autoContinentConversion,
                boolean autoRegionConversion) {
            return new ExportSettings(
                tileWidth, tileHeight, bgSizeX, bgSizeY,
                BackgroundMode.PNG, backgroundPng,
                autoProvinceConnections, autoSeaConversion,
                autoTerrainConversion, autoContinentConversion,
                autoRegionConversion);
        }

        public int getTileWidth() {
            return tileWidth;
        }

        public int getTileHeight() {
            return tileHeight;
        }

        public int getBgSizeX() {
            return bgSizeX;
        }

        public int getBgSizeY() {
            return bgSizeY;
        }

        public BackgroundMode getBackgroundMode() {
            return backgroundMode;
        }

        public File getBackgroundPng() {
            return backgroundPng;
        }

        public boolean isAutoProvinceConnectionsEnabled() {
            return autoProvinceConnections;
        }

        public boolean isAutoSeaConversionEnabled() {
            return autoSeaConversion;
        }

        public boolean isAutoTerrainConversionEnabled() {
            return autoTerrainConversion;
        }

        public boolean isAutoContinentConversionEnabled() {
            return autoContinentConversion;
        }

        public boolean isAutoRegionConversionEnabled() {
            return autoRegionConversion;
        }

        public boolean isAutoProvinceConnections() {
            return autoProvinceConnections;
        }

        public boolean isAutoSeaConversion() {
            return autoSeaConversion;
        }

        public boolean isAutoTerrainConversion() {
            return autoTerrainConversion;
        }

        public boolean isAutoContinentConversion() {
            return autoContinentConversion;
        }

        public boolean isAutoRegionConversion() {
            return autoRegionConversion;
        }
    }

    public static Dimension readPngDimensions(File file) throws IOException {
        if (file == null) {
            throw new IOException("未选择PNG底图");
        }
        if (!file.isFile()) {
            throw new IOException("PNG底图不存在: " + file.getAbsolutePath());
        }

        try (ImageInputStream input = ImageIO.createImageInputStream(file)) {
            if (input == null) {
                throw new IOException("无法读取PNG底图: " + file.getAbsolutePath());
            }
            Iterator<ImageReader> readers = ImageIO.getImageReaders(input);
            if (!readers.hasNext()) {
                throw new IOException("所选文件不是可读取的PNG图片: " + file.getAbsolutePath());
            }

            ImageReader reader = readers.next();
            try {
                reader.setInput(input, true, true);
                if (!"png".equalsIgnoreCase(reader.getFormatName())) {
                    throw new IOException("底图必须是PNG格式: " + file.getAbsolutePath());
                }
                return new Dimension(reader.getWidth(0), reader.getHeight(0));
            } finally {
                reader.dispose();
            }
        }
    }

    public void setExportScaleFiles(boolean export) {
        this.exportScaleFiles = export;
    }

    
    // Progress callback interface
    public interface ProgressCallback {
        void onProgress(int current, int total, String stage);
        boolean isCancelled();
    }
    
    private ProgressCallback progressCallback;
    
    public void setProgressCallback(ProgressCallback callback) {
        this.progressCallback = callback;
    }
    
    private void reportProgress(int current, int total, String stage) {
        if (progressCallback != null) {
            progressCallback.onProgress(current, total, stage);
        }
    }
    
    private boolean isCancelled() {
        return progressCallback != null && progressCallback.isCancelled();
    }
    
    private void ensureParentExists(File file) {
        File parent = file.getParentFile();
        if (parent != null && !parent.exists()) {
            parent.mkdirs();
        }
    }
    
    private void writeTextFile(File file, String content) throws IOException {
        ensureParentExists(file);
        try (OutputStreamWriter writer = new OutputStreamWriter(
                new FileOutputStream(file), StandardCharsets.UTF_8)) {
            writer.write(content);
        }
    }
    
    public void exportToAoHFormat(
            PlotManager plotManager,
            File outputDir,
            String mapName,
            int userTileWidth,
            int userTileHeight,
            int userBgSizeX,
            int userBgSizeY) throws IOException {
        exportToAoHFormat(
            plotManager,
            outputDir,
            mapName,
            ExportSettings.white(
                userTileWidth, userTileHeight, userBgSizeX, userBgSizeY));
    }

    public void exportToAoHFormat(
            PlotManager plotManager,
            File outputDir,
            String mapName,
            ExportSettings settings) throws IOException {
        outputDir.mkdirs();

        calculateMapSize(plotManager, settings);
        validateBackgroundImage();
        PlotManager exportPlotManager = createExportPlotManager(plotManager);
        MetadataCatalog metadataCatalog =
            buildMetadataCatalog(exportPlotManager);
        
        File dataDir = new File(outputDir, "data");
        File provincePointsDir = new File(dataDir, "ProvincePoints");
        File provincePointsCutDir = new File(dataDir, "ProvincePoints_Cut");
        File provinceNeighborsDir = new File(dataDir, "ProvinceNeighboringProvinces");
        File backgroundDir = new File(outputDir, "background");
        File mainBgDir = new File(backgroundDir, "main");
        File mapEditorBgDir = new File(backgroundDir, "mapEditor");
        File zoomOutDir = new File(backgroundDir, "zoomOut");
        File minimapHDir = new File(backgroundDir, "minimap/H");
        File minimapXHDir = new File(backgroundDir, "minimap/XH");
        File minimapXXHDir = new File(backgroundDir, "minimap/XXH");
        File overlaysDir = new File(backgroundDir, "overlays");
        File overlaysHighDir = new File(backgroundDir, "overlays/high");
        File overlaysLowDir = new File(backgroundDir, "overlays/low");
        File provincesDir = new File(outputDir, "provinces");
        File scalesDir = new File(dataDir, "scales");
        File scale1Dir = new File(scalesDir, "1");
        File formableCivsDir = new File(outputDir, "formableCivs");
        File suggestedCivsDir = new File(outputDir, "suggestedCivilizations");
        
        // 创建所有必要目录
        provincePointsDir.mkdirs();
        provincePointsCutDir.mkdirs();
        provinceNeighborsDir.mkdirs();
        mainBgDir.mkdirs();
        mapEditorBgDir.mkdirs();
        zoomOutDir.mkdirs();
        minimapHDir.mkdirs();
        minimapXHDir.mkdirs();
        minimapXXHDir.mkdirs();
        overlaysDir.mkdirs();
        overlaysHighDir.mkdirs();
        overlaysLowDir.mkdirs();
        provincesDir.mkdirs();
        scale1Dir.mkdirs();
        formableCivsDir.mkdirs();
        suggestedCivsDir.mkdirs();
        
        // Total steps: 14
        int totalSteps = 14;
        int currentStep = 0;
        
        reportProgress(++currentStep, totalSteps, "导出Config配置...");
        if (isCancelled()) return;
        exportConfig(outputDir, mapName, exportPlotManager.getPlotCount());
        
        reportProgress(++currentStep, totalSteps, "导出ConfigLow配置...");
        if (isCancelled()) return;
        exportConfigLow(outputDir, mapName, exportPlotManager.getPlotCount());
        
        reportProgress(++currentStep, totalSteps, "导出省份坐标数据...");
        if (isCancelled()) return;
        exportProvincePointsChunked(exportPlotManager, provincePointsDir);
        exportProvincePointsCutChunked(exportPlotManager, provincePointsCutDir);
        
        reportProgress(++currentStep, totalSteps, "导出省份名称坐标...");
        if (isCancelled()) return;
        exportProvinceNamePoints(exportPlotManager, dataDir);
        exportProvinceDetails(
            exportPlotManager, dataDir, metadataCatalog);
        
        reportProgress(++currentStep, totalSteps, "导出省份邻接关系...");
        if (isCancelled()) return;
        exportProvinceNeighborsChunked(exportPlotManager, provinceNeighborsDir);
        
        reportProgress(++currentStep, totalSteps, "导出大陆和地理数据...");
        if (isCancelled()) return;
        exportContinents(outputDir, metadataCatalog);
        exportGeographicalRegions(outputDir, metadataCatalog);
        exportScenariosTxt(outputDir);
        
        reportProgress(++currentStep, totalSteps, "导出Maps.json...");
        if (isCancelled()) return;
        exportMapsJson(outputDir.getParentFile(), outputDir.getName());
        
        reportProgress(++currentStep, totalSteps, "生成背景图片...");
        if (isCancelled()) return;
        exportBackgroundImages(mainBgDir, mapEditorBgDir);
        exportBackgroundZoomOut(zoomOutDir, exportPlotManager);
        exportMinimapImages(
            minimapHDir, minimapXHDir, minimapXXHDir, exportPlotManager);
        exportOverlays(overlaysDir, overlaysHighDir, overlaysLowDir);
        exportIcon(outputDir, exportPlotManager);
        
        reportProgress(++currentStep, totalSteps, "生成省份图片...");
        if (isCancelled()) return;
        exportProvinceImage(provincesDir, exportPlotManager);
        
        reportProgress(++currentStep, totalSteps, "导出缩放数据...");
        if (isCancelled()) return;
        exportScalesFiles(scalesDir, exportPlotManager);
        exportLinesSea(dataDir);
        exportProvinceOptimizationRegions(dataDir, exportPlotManager);
        
        reportProgress(++currentStep, totalSteps, "导出城市数据...");
        if (isCancelled()) return;
        exportCitiesFile(exportPlotManager, new File(outputDir, "cities"));
        
        reportProgress(++currentStep, totalSteps, "导出场景默认数据...");
        if (isCancelled()) return;
        exportScenarioDefault(exportPlotManager, outputDir);
    }
    
    public void exportConfigFiles(File outputDir, String mapName, int provinceCount) throws IOException {
        outputDir.mkdirs();
        
        exportConfig(outputDir, mapName, provinceCount);
        exportConfigLow(outputDir, mapName, provinceCount);
        exportContinents(outputDir);
        exportMapsJson(outputDir.getParentFile(), outputDir.getName());
    }
    
    public void exportPlotDataFiles(PlotManager plotManager, File outputDir) throws IOException {
        outputDir.mkdirs();
        PlotManager exportPlotManager =
            createExportPlotManager(plotManager, false);
        
        File dataDir = new File(outputDir, "data");
        File provincePointsDir = new File(dataDir, "ProvincePoints");
        File provincePointsCutDir = new File(dataDir, "ProvincePoints_Cut");
        File provinceNeighborsDir = new File(dataDir, "ProvinceNeighboringProvinces");
        
        provincePointsDir.mkdirs();
        provincePointsCutDir.mkdirs();
        provinceNeighborsDir.mkdirs();
        
        exportProvincePoints(exportPlotManager, provincePointsDir);
        exportProvincePointsCut(exportPlotManager, provincePointsCutDir);
        exportProvinceNamePoints(exportPlotManager, dataDir);
        exportProvinceNeighbors(exportPlotManager, provinceNeighborsDir);
    }
    
    public void exportOtherFiles(
            PlotManager plotManager,
            File outputDir,
            int userTileWidth,
            int userTileHeight,
            int userBgSizeX,
            int userBgSizeY) throws IOException {
        exportOtherFiles(
            plotManager,
            outputDir,
            ExportSettings.white(
                userTileWidth, userTileHeight, userBgSizeX, userBgSizeY));
    }

    public void exportOtherFiles(
            PlotManager plotManager,
            File outputDir,
            ExportSettings settings) throws IOException {
        outputDir.mkdirs();

        calculateMapSize(plotManager, settings);
        validateBackgroundImage();
        PlotManager exportPlotManager = createExportPlotManager(plotManager);
        
        File dataDir = new File(outputDir, "data");
        File backgroundDir = new File(outputDir, "background");
        File mainBgDir = new File(backgroundDir, "main");
        File mapEditorBgDir = new File(backgroundDir, "mapEditor");
        File provincesDir = new File(outputDir, "provinces");
        File scalesDir = new File(dataDir, "scales");
        File scale1Dir = new File(scalesDir, "1");
        
        mainBgDir.mkdirs();
        mapEditorBgDir.mkdirs();
        provincesDir.mkdirs();
        scale1Dir.mkdirs();
        
        exportBackgroundImages(mainBgDir, mapEditorBgDir);
        exportProvinceImage(provincesDir, exportPlotManager);
        exportScalesFiles(scalesDir, exportPlotManager);
        exportCitiesFile(exportPlotManager, new File(outputDir, "cities"));
        exportScenarioDefault(exportPlotManager, outputDir);
    }

    private void calculateMapSize(
            PlotManager plotManager, ExportSettings settings) throws IOException {
        if (plotManager == null) {
            throw new IOException("地块数据为空");
        }
        if (settings == null) {
            throw new IOException("导出设置为空");
        }
        if (settings.tileWidth <= 0 || settings.tileHeight <= 0
                || settings.bgSizeX <= 0 || settings.bgSizeY <= 0) {
            throw new IOException("切片尺寸和切片数量必须大于0");
        }

        long requestedWidth = (long) settings.tileWidth * settings.bgSizeX;
        long requestedHeight = (long) settings.tileHeight * settings.bgSizeY;
        if (requestedWidth > Integer.MAX_VALUE || requestedHeight > Integer.MAX_VALUE) {
            throw new IOException("目标地图分辨率超出Java图像尺寸限制");
        }

        tileWidth = settings.tileWidth;
        tileHeight = settings.tileHeight;
        bgSizeX = settings.bgSizeX;
        bgSizeY = settings.bgSizeY;
        imageWidth = (int) requestedWidth;
        imageHeight = (int) requestedHeight;
        backgroundMode = settings.backgroundMode;
        backgroundPng = settings.backgroundPng;
        autoProvinceConnections = settings.autoProvinceConnections;
        autoSeaConversion = settings.autoSeaConversion;
        autoTerrainConversion = settings.autoTerrainConversion;
        autoContinentConversion = settings.autoContinentConversion;
        autoRegionConversion = settings.autoRegionConversion;
        offsetX = 0;
        offsetY = 0;

        List<PlotObject> plots = getPlotsSortedById(plotManager);
        if (plots.isEmpty()) {
            sourceMinX = 0.0;
            sourceMinY = 0.0;
            sourceWidth = imageWidth;
            sourceHeight = imageHeight;
            scaleX = 1.0;
            scaleY = 1.0;
            return;
        }
        
        double minX = Double.POSITIVE_INFINITY;
        double minY = Double.POSITIVE_INFINITY;
        double maxX = Double.NEGATIVE_INFINITY;
        double maxY = Double.NEGATIVE_INFINITY;
        
        for (PlotObject plot : plots) {
            java.awt.geom.Rectangle2D bounds = plot.getBounds();
            if (bounds != null) {
                minX = Math.min(minX, bounds.getX());
                minY = Math.min(minY, bounds.getY());
                maxX = Math.max(maxX, bounds.getX() + bounds.getWidth());
                maxY = Math.max(maxY, bounds.getY() + bounds.getHeight());
            }
        }

        if (!Double.isFinite(minX) || !Double.isFinite(minY)
                || !Double.isFinite(maxX) || !Double.isFinite(maxY)) {
            throw new IOException("无法计算地块坐标范围");
        }

        sourceMinX = minX;
        sourceMinY = minY;
        sourceWidth = maxX - minX;
        sourceHeight = maxY - minY;
        if (sourceWidth <= 0.0 || sourceHeight <= 0.0) {
            throw new IOException("地块坐标范围无效: "
                + sourceWidth + " x " + sourceHeight);
        }

        scaleX = imageWidth / sourceWidth;
        scaleY = imageHeight / sourceHeight;
        System.out.printf(
            "[导出] 坐标变换: source=(%.3f, %.3f) %.3fx%.3f, target=%dx%d, scale=%.6fx%.6f%n",
            sourceMinX, sourceMinY, sourceWidth, sourceHeight,
            imageWidth, imageHeight, scaleX, scaleY);
    }

    private void validateBackgroundImage() throws IOException {
        if (backgroundMode != BackgroundMode.PNG) {
            return;
        }
        Dimension dimensions = readPngDimensions(backgroundPng);
        if (dimensions.width != imageWidth || dimensions.height != imageHeight) {
            // 尺寸不同不再报错：导出时按目标尺寸自动缩放（PSD 底图等来源
            // 的分辨率与导出分辨率通常不一致）。
            System.out.printf(
                "[导出] PNG底图尺寸 %d x %d 与导出尺寸 %d x %d 不同，"
                    + "导出时自动缩放到目标尺寸%n",
                dimensions.width, dimensions.height, imageWidth, imageHeight);
        }
    }

    private PlotManager createExportPlotManager(PlotManager source) {
        return createExportPlotManager(source, true);
    }

    private PlotManager createExportPlotManager(
            PlotManager source, boolean transformCoordinates) {
        PlotManager transformed = new PlotManager();
        transformed.setProjectName(source.getProjectName());
        transformed.setBackgroundPath(source.getBackgroundPath());

        List<PlotObject> rawOriginals = getPlotsInRenderOrder(source);
        List<PlotObject> originals = new ArrayList<>(rawOriginals.size());
        Map<Integer, Double> maxAreaByProvinceId = new HashMap<>();
        Map<Integer, Integer> countByProvinceId = new HashMap<>();
        for (PlotObject plot : rawOriginals) {
            Object pidObj = plot.getProperty("provinceId");
            if (pidObj instanceof Integer) {
                int pid = (Integer) pidObj;
                double area = Math.max(plot.getArea(), ringArea(plot.getBoundaryPoints()));
                maxAreaByProvinceId.merge(pid, area, Math::max);
                countByProvinceId.merge(pid, 1, Integer::sum);
            }
        }

        int filteredMicroExclaves = 0;
        Map<Integer, List<PlotObject>> keptByProvinceId = new HashMap<>();
        for (PlotObject plot : rawOriginals) {
            Object pidObj = plot.getProperty("provinceId");
            if (pidObj instanceof Integer) {
                int pid = (Integer) pidObj;
                int groupCount = countByProvinceId.getOrDefault(pid, 1);
                if (groupCount > 1) {
                    double maxArea = maxAreaByProvinceId.getOrDefault(pid, 0.0);
                    double area = Math.max(plot.getArea(), ringArea(plot.getBoundaryPoints()));
                    if (area < maxArea * 0.02 && area < 25.0) {
                        filteredMicroExclaves++;
                        continue;
                    }
                    keptByProvinceId
                        .computeIfAbsent(pid, k -> new ArrayList<>())
                        .add(plot);
                }
            }
            originals.add(plot);
        }
        if (filteredMicroExclaves > 0) {
            System.out.println("[导出] 已过滤同省微型沿海碎岛/毛刺: "
                + filteredMicroExclaves + " 个");
        }

        Map<Integer, String> normalizedExclaveNames = new HashMap<>();
        Map<Integer, List<Point2D.Double>> mergedBoundaryByMasterId = new HashMap<>();
        Map<Integer, List<List<Point2D.Double>>> mergedHolesByMasterId = new HashMap<>();
        Map<Integer, List<Integer>> mergedExtraNeighborsByMasterId = new HashMap<>();
        Map<Integer, Integer> absorbedToMasterId = new HashMap<>();
        int bridgedExclaveGroups = 0;
        int absorbedExclavePlots = 0;

        for (List<PlotObject> group : keptByProvinceId.values()) {
            if (group.size() <= 1) {
                continue;
            }
            group.sort((a, b) -> Double.compare(
                Math.max(b.getArea(), ringArea(b.getBoundaryPoints())),
                Math.max(a.getArea(), ringArea(a.getBoundaryPoints()))));

            List<Point2D.Double> bridgedRing =
                mergeSameProvinceExclaves && areSeparateIslands(group)
                    ? bridgeSeparateIslandsToSingleRing(group)
                    : null;
            if (bridgedRing != null) {
                PlotObject master = group.get(0);
                mergedBoundaryByMasterId.put(master.getId(), bridgedRing);
                List<List<Point2D.Double>> combinedHoles =
                    new ArrayList<>(master.getHoleBoundaryPoints());
                List<Integer> extraNeighbors = new ArrayList<>();
                for (int idx = 1; idx < group.size(); idx++) {
                    PlotObject child = group.get(idx);
                    absorbedToMasterId.put(child.getId(), master.getId());
                    combinedHoles.addAll(child.getHoleBoundaryPoints());
                    extraNeighbors.addAll(child.getNeighbors());
                    absorbedExclavePlots++;
                }
                mergedHolesByMasterId.put(master.getId(), combinedHoles);
                mergedExtraNeighborsByMasterId.put(master.getId(), extraNeighbors);
                bridgedExclaveGroups++;
            } else {
                for (int idx = 1; idx < group.size(); idx++) {
                    PlotObject exclave = group.get(idx);
                    String baseName = exclave.getName();
                    if (baseName != null && !baseName.isEmpty()) {
                        normalizedExclaveNames.put(
                            exclave.getId(), baseName + " (" + (idx + 1) + ")");
                    }
                }
            }
        }
        if (bridgedExclaveGroups > 0) {
            System.out.println("[导出] 已将同 provinceId 群岛/飞地跨海桥接合并: "
                + bridgedExclaveGroups + " 组 (合并 "
                + absorbedExclavePlots + " 个分离地块为单省份)");
        }

        if (!absorbedToMasterId.isEmpty()) {
            originals.removeIf(p -> absorbedToMasterId.containsKey(p.getId()));
        }

        Map<Integer, Integer> exportedIds = new HashMap<>();
        for (int i = 0; i < originals.size(); i++) {
            exportedIds.put(originals.get(i).getId(), i);
        }

        for (PlotObject original : originals) {
            int selfExportedId = exportedIds.get(original.getId());
            PlotObject copy = new PlotObject(selfExportedId);
            String overrideName = normalizedExclaveNames.get(original.getId());
            copy.setName(overrideName != null ? overrideName : original.getName());
            copy.setType(original.getType());
            copy.setColorRGB(original.getColorRGB());
            copy.setProperties(original.getProperties());

            Set<Integer> exportedNeighborSet = new HashSet<>();
            List<Integer> combinedRawNeighbors = new ArrayList<>(original.getNeighbors());
            List<Integer> extra = mergedExtraNeighborsByMasterId.get(original.getId());
            if (extra != null) {
                combinedRawNeighbors.addAll(extra);
            }
            for (Integer neighborId : combinedRawNeighbors) {
                Integer resolvedId = absorbedToMasterId.getOrDefault(neighborId, neighborId);
                Integer exportedNeighborId = exportedIds.get(resolvedId);
                if (exportedNeighborId != null && exportedNeighborId != selfExportedId) {
                    exportedNeighborSet.add(exportedNeighborId);
                }
            }
            List<Integer> exportedNeighbors = new ArrayList<>(exportedNeighborSet);
            exportedNeighbors.sort(Integer::compareTo);
            copy.setNeighbors(exportedNeighbors);

            List<Point2D.Double> rawBoundary = mergedBoundaryByMasterId.getOrDefault(
                original.getId(), original.getBoundaryPoints());
            copy.setBoundaryPoints(copyRing(rawBoundary, transformCoordinates));

            List<List<Point2D.Double>> transformedHoles = new ArrayList<>();
            List<List<Point2D.Double>> rawHoles = mergedHolesByMasterId.getOrDefault(
                original.getId(), original.getHoleBoundaryPoints());
            for (List<Point2D.Double> hole : rawHoles) {
                transformedHoles.add(copyRing(hole, transformCoordinates));
            }
            copy.setHoleBoundaryPoints(transformedHoles);
            transformed.addPlot(copy);
        }
        return transformed;
    }

    /**
     * 仅当同 provinceId 的地块两两互不接触时才视为分离岛屿/飞地。
     * 带洞省份拆分产生的相邻片段共享切口边界，不能被误判为飞地而重新桥接。
     */
    private boolean areSeparateIslands(List<PlotObject> group) {
        List<Polygon> polygons = new ArrayList<>(group.size());
        for (PlotObject plot : group) {
            Polygon polygon = createConnectionPolygon(plot);
            if (polygon == null) {
                return false;
            }
            polygons.add(polygon);
        }
        for (int i = 0; i < polygons.size(); i++) {
            for (int j = i + 1; j < polygons.size(); j++) {
                if (polygons.get(i).distance(polygons.get(j)) <= AREA_EPSILON) {
                    return false;
                }
            }
        }
        return true;
    }

    /**
     * 使用 JTS DistanceOp 寻找最短跨海距离，按最小生成树顺序将同省分离岛屿
     * 桥接合并为单一闭合环（各岛均采用逆时针 CCW 方向，保证面积相加守恒）。
     */
    private List<Point2D.Double> bridgeSeparateIslandsToSingleRing(
            List<PlotObject> group) {
        if (group == null || group.size() < 2) {
            return null;
        }
        try {
            List<Point2D.Double> mergedRing =
                orientRingCCW(group.get(0).getBoundaryPoints());
            if (mergedRing.size() < 3) {
                return null;
            }
            double expectedTotalArea = Math.abs(signedRingAreaSimple(mergedRing));

            List<List<Point2D.Double>> remaining = new ArrayList<>(group.size() - 1);
            for (int i = 1; i < group.size(); i++) {
                List<Point2D.Double> island =
                    orientRingCCW(group.get(i).getBoundaryPoints());
                if (island.size() < 3) {
                    return null;
                }
                expectedTotalArea += Math.abs(signedRingAreaSimple(island));
                remaining.add(island);
            }

            while (!remaining.isEmpty()) {
                LineString mergedLine = toClosedLineStringSimple(mergedRing);
                int bestIndex = -1;
                double bestDistance = Double.POSITIVE_INFINITY;
                Coordinate bestMergedPt = null;
                Coordinate bestIslandPt = null;

                for (int i = 0; i < remaining.size(); i++) {
                    LineString islandLine = toClosedLineStringSimple(remaining.get(i));
                    DistanceOp distOp = new DistanceOp(mergedLine, islandLine);
                    double dist = distOp.distance();
                    if (dist < bestDistance) {
                        Coordinate[] pair = distOp.nearestPoints();
                        if (pair != null && pair.length >= 2) {
                            bestDistance = dist;
                            bestMergedPt = pair[0];
                            bestIslandPt = pair[1];
                            bestIndex = i;
                        }
                    }
                }

                if (bestIndex < 0 || bestMergedPt == null || bestIslandPt == null) {
                    return null;
                }

                List<Point2D.Double> island = remaining.remove(bestIndex);
                Point2D.Double mergedPt =
                    new Point2D.Double(bestMergedPt.x, bestMergedPt.y);
                Point2D.Double islandPt =
                    new Point2D.Double(bestIslandPt.x, bestIslandPt.y);

                int mergedInsertIdx = insertBridgePointOnRing(mergedRing, mergedPt);
                int islandInsertIdx = insertBridgePointOnRing(island, islandPt);
                if (mergedInsertIdx < 0 || islandInsertIdx < 0) {
                    return null;
                }

                List<Point2D.Double> combined =
                    new ArrayList<>(mergedRing.size() + island.size() + 2);
                for (int i = 0; i <= mergedInsertIdx; i++) {
                    combined.add(mergedRing.get(i));
                }
                for (int offset = 0; offset < island.size(); offset++) {
                    combined.add(island.get((islandInsertIdx + offset) % island.size()));
                }
                combined.add(new Point2D.Double(islandPt.x, islandPt.y));
                combined.add(new Point2D.Double(mergedPt.x, mergedPt.y));
                for (int i = mergedInsertIdx + 1; i < mergedRing.size(); i++) {
                    combined.add(mergedRing.get(i));
                }
                mergedRing = combined;
            }

            double actualArea = Math.abs(signedRingAreaSimple(mergedRing));
            double tolerance = Math.max(1.0e-4, expectedTotalArea * 1.0e-5);
            if (Math.abs(actualArea - expectedTotalArea) > tolerance) {
                return null;
            }
            return mergedRing;
        } catch (RuntimeException ex) {
            return null;
        }
    }

    private List<Point2D.Double> orientRingCCW(List<Point2D.Double> ring) {
        List<Point2D.Double> open = new ArrayList<>(ring.size());
        for (int i = 0; i < ring.size(); i++) {
            Point2D.Double pt = ring.get(i);
            if (i == ring.size() - 1 && i > 0
                    && Math.abs(pt.x - ring.get(0).x) <= 1.0e-9
                    && Math.abs(pt.y - ring.get(0).y) <= 1.0e-9) {
                continue;
            }
            open.add(new Point2D.Double(pt.x, pt.y));
        }
        if (open.size() < 3) {
            return open;
        }
        Coordinate[] coords = new Coordinate[open.size() + 1];
        for (int i = 0; i < open.size(); i++) {
            Point2D.Double p = open.get(i);
            coords[i] = new Coordinate(p.x, p.y);
        }
        coords[open.size()] = new Coordinate(coords[0].x, coords[0].y);
        if (!Orientation.isCCW(coords)) {
            Collections.reverse(open);
        }
        return open;
    }

    private LineString toClosedLineStringSimple(List<Point2D.Double> openRing) {
        Coordinate[] coords = new Coordinate[openRing.size() + 1];
        for (int i = 0; i < openRing.size(); i++) {
            Point2D.Double p = openRing.get(i);
            coords[i] = new Coordinate(p.x, p.y);
        }
        coords[openRing.size()] = new Coordinate(coords[0].x, coords[0].y);
        return GEOMETRY_FACTORY.createLineString(coords);
    }

    private int insertBridgePointOnRing(
            List<Point2D.Double> openRing, Point2D.Double target) {
        int n = openRing.size();
        if (n < 3) {
            return -1;
        }
        for (int i = 0; i < n; i++) {
            Point2D.Double p = openRing.get(i);
            if (Math.hypot(p.x - target.x, p.y - target.y) <= 1.0e-6) {
                return i;
            }
        }
        int bestSeg = -1;
        double bestDistSq = Double.POSITIVE_INFINITY;
        for (int i = 0; i < n; i++) {
            Point2D.Double a = openRing.get(i);
            Point2D.Double b = openRing.get((i + 1) % n);
            double dx = b.x - a.x;
            double dy = b.y - a.y;
            double lenSq = dx * dx + dy * dy;
            double t = lenSq > 1.0e-12
                ? ((target.x - a.x) * dx + (target.y - a.y) * dy) / lenSq
                : 0.0;
            t = Math.max(0.0, Math.min(1.0, t));
            double px = a.x + t * dx;
            double py = a.y + t * dy;
            double dSq = (target.x - px) * (target.x - px)
                + (target.y - py) * (target.y - py);
            if (dSq < bestDistSq) {
                bestDistSq = dSq;
                bestSeg = i;
            }
        }
        if (bestSeg < 0) {
            return -1;
        }
        int insertAt = bestSeg + 1;
        openRing.add(insertAt, new Point2D.Double(target.x, target.y));
        return insertAt;
    }

    private double signedRingAreaSimple(List<Point2D.Double> openRing) {
        int n = openRing.size();
        if (n < 3) {
            return 0.0;
        }
        double sum = 0.0;
        for (int i = 0; i < n; i++) {
            Point2D.Double a = openRing.get(i);
            Point2D.Double b = openRing.get((i + 1) % n);
            sum += a.x * b.y - b.x * a.y;
        }
        return sum * 0.5;
    }

    private List<PlotObject> getPlotsInRenderOrder(PlotManager plotManager) {
        List<PlotObject> plots = getPlotsSortedById(plotManager);
        if (plots.size() < 2) {
            return plots;
        }

        List<RenderOrderEntry> entries = new ArrayList<>(plots.size());
        STRtree shellIndex = new STRtree();
        for (int sourceIndex = 0;
                sourceIndex < plots.size();
                sourceIndex++) {
            RenderOrderEntry entry =
                createRenderOrderEntry(plots.get(sourceIndex), sourceIndex);
            entries.add(entry);
            if (entry.shell != null) {
                shellIndex.insert(entry.envelope, entry);
            }
        }

        int nestedPlotCount = 0;
        int maxDepth = 0;
        for (RenderOrderEntry child : entries) {
            if (child.shell == null) {
                continue;
            }
            for (Object candidateObject : shellIndex.query(child.envelope)) {
                RenderOrderEntry parent = (RenderOrderEntry) candidateObject;
                if (parent == child
                        || parent.shellArea
                            <= child.shellArea + AREA_EPSILON
                        || !parent.envelope.covers(child.envelope)) {
                    continue;
                }
                if (parent.preparedShell.covers(child.shell)) {
                    child.depth++;
                }
            }
            if (child.depth > 0) {
                nestedPlotCount++;
                maxDepth = Math.max(maxDepth, child.depth);
            }
        }

        entries.sort(
            Comparator.comparingInt((RenderOrderEntry entry) -> entry.depth)
                .thenComparing(
                    (first, second) ->
                        Double.compare(
                            second.shellArea, first.shellArea))
                .thenComparingInt(entry -> entry.plot.getId()));

        int movedPlotCount = 0;
        List<PlotObject> ordered = new ArrayList<>(entries.size());
        for (int exportedIndex = 0;
                exportedIndex < entries.size();
                exportedIndex++) {
            RenderOrderEntry entry = entries.get(exportedIndex);
            ordered.add(entry.plot);
            if (entry.sourceIndex != exportedIndex) {
                movedPlotCount++;
            }
        }
        if (nestedPlotCount > 0 || movedPlotCount > 0) {
            System.out.println(
                "[Export] Geometry render order: nested="
                    + nestedPlotCount + ", maxDepth=" + maxDepth
                    + ", reordered=" + movedPlotCount + "/"
                    + entries.size());
        }
        return ordered;
    }

    private RenderOrderEntry createRenderOrderEntry(
            PlotObject plot, int sourceIndex) {
        List<Point2D.Double> ring = plot.getBoundaryPoints();
        double shellArea = ringArea(ring);
        if (ring.size() < 3) {
            return new RenderOrderEntry(
                plot, sourceIndex, shellArea, null, null, null);
        }

        Coordinate[] coordinates = toClosedCoordinates(ring);
        try {
            LinearRing shell =
                GEOMETRY_FACTORY.createLinearRing(coordinates);
            Polygon polygon = GEOMETRY_FACTORY.createPolygon(shell);
            if (polygon.isEmpty() || !polygon.isValid()) {
                return new RenderOrderEntry(
                    plot, sourceIndex, shellArea, null, null, null);
            }
            return new RenderOrderEntry(
                plot,
                sourceIndex,
                polygon.getArea(),
                polygon.getEnvelopeInternal(),
                polygon,
                PreparedGeometryFactory.prepare(polygon));
        } catch (IllegalArgumentException exception) {
            return new RenderOrderEntry(
                plot, sourceIndex, shellArea, null, null, null);
        }
    }

    private Coordinate[] toClosedCoordinates(
            List<Point2D.Double> ring) {
        Point2D.Double first = ring.get(0);
        Point2D.Double last = ring.get(ring.size() - 1);
        boolean alreadyClosed =
            Double.compare(first.x, last.x) == 0
                && Double.compare(first.y, last.y) == 0;
        Coordinate[] coordinates =
            new Coordinate[ring.size() + (alreadyClosed ? 0 : 1)];
        for (int i = 0; i < ring.size(); i++) {
            Point2D.Double point = ring.get(i);
            coordinates[i] = new Coordinate(point.x, point.y);
        }
        if (!alreadyClosed) {
            coordinates[coordinates.length - 1] =
                new Coordinate(first.x, first.y);
        }
        return coordinates;
    }

    private double ringArea(List<Point2D.Double> ring) {
        if (ring.size() < 3) {
            return 0.0;
        }
        double doubledArea = 0.0;
        for (int i = 0; i < ring.size(); i++) {
            Point2D.Double first = ring.get(i);
            Point2D.Double second =
                ring.get((i + 1) % ring.size());
            doubledArea +=
                first.x * second.y - second.x * first.y;
        }
        return Math.abs(doubledArea) * 0.5;
    }

    private List<PlotObject> getPlotsSortedById(PlotManager plotManager) {
        List<PlotObject> plots = plotManager.getAllPlots();
        plots.sort(Comparator.comparingInt(PlotObject::getId));
        return plots;
    }

    private List<Point2D.Double> copyRing(
            List<Point2D.Double> ring, boolean transformCoordinates) {
        if (transformCoordinates) {
            return transformRing(ring);
        }
        List<Point2D.Double> copy = new ArrayList<>(ring.size());
        for (Point2D.Double point : ring) {
            copy.add(new Point2D.Double(point.x, point.y));
        }
        return copy;
    }

    private List<Point2D.Double> transformRing(List<Point2D.Double> ring) {
        List<Point2D.Double> transformed = new ArrayList<>(ring.size());
        for (Point2D.Double point : ring) {
            transformed.add(new Point2D.Double(
                (point.x - sourceMinX) * scaleX,
                (point.y - sourceMinY) * scaleY));
        }
        return transformed;
    }

    private static final class RenderOrderEntry {
        private final PlotObject plot;
        private final int sourceIndex;
        private final double shellArea;
        private final Envelope envelope;
        private final Polygon shell;
        private final PreparedGeometry preparedShell;
        private int depth;

        private RenderOrderEntry(
                PlotObject plot,
                int sourceIndex,
                double shellArea,
                Envelope envelope,
                Polygon shell,
                PreparedGeometry preparedShell) {
            this.plot = plot;
            this.sourceIndex = sourceIndex;
            this.shellArea = shellArea;
            this.envelope = envelope;
            this.shell = shell;
            this.preparedShell = preparedShell;
        }
    }
    
    private void exportConfig(File dir, String mapName, int provinceCount) throws IOException {
        StringBuilder sb = new StringBuilder();
        sb.append("{\n");
        sb.append("\tName: \"").append(mapName).append("\",\n");
        sb.append("\tAuthor: \"Automated Plot Generator\",\n");
        sb.append("\t\n");
        sb.append("\tNumOfProvinces: ").append(provinceCount).append(",\n");
        sb.append("\tDefaultMapScale: 1,\n");
        sb.append("\tExtraMapScale: 4,\n");
        sb.append("\tWorldMap: true,\n");
        sb.append("\t\n");
        sb.append("\tResearchCost: 1.0,\n");
        sb.append("\tUnitsRecruitCost: 1.0,\n");
        sb.append("\tUnitsMaintenanceCost: 1.0,\n");
        sb.append("\tBuildingsCost: 1.0,\n");
        sb.append("\tBuildingsMaintenanceCost: 1.0,\n");
        sb.append("\tBuildingsConstructionTime: 1.0,\n");
        sb.append("\t\n");
        sb.append("\tBackgroundSize_X: ").append(bgSizeX).append(",\n");
        sb.append("\tBackgroundSize_Y: ").append(bgSizeY).append(",\n");
        sb.append("\tBackgroundScale: 1.0,\n");
        sb.append("\t\n");
        sb.append("\tBackgroundZoomOut_Enable: false,\n");
        sb.append("\tBackgroundZoomOut_Size_X: 4,\n");
        sb.append("\tBackgroundZoomOut_Size_Y: 2,\n");
        sb.append("\tBackgroundZoomOut_Scale: 0.13,\n");
        sb.append("\t\n");
        sb.append("\tBackgroundZoomOut_AnimationDuration: 600,\n");
        sb.append("\t\n");
        sb.append("\tBackgroundColor: [18, 42, 66],\n");
        sb.append("\tBackgroundColor_ZoomIn: [45, 80, 100],\n");
        sb.append("\tBackgroundColor_ZoomOut: [28, 36, 41],\n");
        sb.append("\t\n");
        sb.append("\tSeaOverAlpha: 0.75,\n");
        sb.append("\t\n");
        sb.append("\tDistanceKm: 1.95,\n");
        sb.append("\t\n");
        sb.append("\tWastelandColor: [200, 165, 130],\n");
        sb.append("\t\n");
        sb.append("\tDRAW_CITIES_MIN_SCALE: 1.3,\n");
        sb.append("\tDRAW_CIV_NAMES_START_DRAWING_MAP_SCALE: 0.4,\n");
        sb.append("\tDRAW_INNER_BORDERS: 0.4,\n");
        sb.append("\tDRAW_OCCUPIED_PROVINCES_MIN_SCALE: 0.15,\n");
        sb.append("\tDRAW_ARMY_MIN_SCALE: 0.4,\n");
        sb.append("\tDRAW_OCCUPIED_SCALE: 8,\n");
        sb.append("\t\n");
        sb.append("\tDefaultScenario: \"Default\",\n");
        sb.append("\tWiki: \"").append(mapName).append("\",\n");
        sb.append("}\n");
        
        writeTextFile(new File(dir, "Config.json"), sb.toString());
    }

    private void exportConfigLow(File dir, String mapName, int provinceCount) throws IOException {
        StringBuilder sb = new StringBuilder();
        sb.append("{\n");
        sb.append("\tName: \"").append(mapName).append("\",\n");
        sb.append("\tAuthor: \"Automated Plot Generator\",\n");
        sb.append("\t\n");
        sb.append("\tNumOfProvinces: ").append(provinceCount).append(",\n");
        sb.append("\tDefaultMapScale: 1,\n");
        sb.append("\tExtraMapScale: 4,\n");
        sb.append("\tWorldMap: true,\n");
        sb.append("\t\n");
        sb.append("\tResearchCost: 1.0,\n");
        sb.append("\tUnitsRecruitCost: 1.0,\n");
        sb.append("\tUnitsMaintenanceCost: 1.0,\n");
        sb.append("\tBuildingsCost: 1.0,\n");
        sb.append("\tBuildingsMaintenanceCost: 1.0,\n");
        sb.append("\tBuildingsConstructionTime: 1.0,\n");
        sb.append("\t\n");
        sb.append("\tBackgroundSize_X: ").append(bgSizeX).append(",\n");
        sb.append("\tBackgroundSize_Y: ").append(bgSizeY).append(",\n");
        sb.append("\tBackgroundScale: 1.0,\n");
        sb.append("\t\n");
        sb.append("\tBackgroundZoomOut_Enable: false,\n");
        sb.append("\tBackgroundZoomOut_Size_X: 4,\n");
        sb.append("\tBackgroundZoomOut_Size_Y: 2,\n");
        sb.append("\tBackgroundZoomOut_Scale: 0.13,\n");
        sb.append("\t\n");
        sb.append("\tBackgroundZoomOut_AnimationDuration: 600,\n");
        sb.append("\t\n");
        sb.append("\tBackgroundColor: [18, 42, 66],\n");
        sb.append("\tBackgroundColor_ZoomIn: [45, 80, 100],\n");
        sb.append("\tBackgroundColor_ZoomOut: [28, 36, 41],\n");
        sb.append("\t\n");
        sb.append("\tSeaOverAlpha: 0.75,\n");
        sb.append("\t\n");
        sb.append("\tDistanceKm: 1.95,\n");
        sb.append("\t\n");
        sb.append("\tWastelandColor: [200, 165, 130],\n");
        sb.append("\t\n");
        sb.append("\tDRAW_CITIES_MIN_SCALE: 1.3,\n");
        sb.append("\tDRAW_CIV_NAMES_START_DRAWING_MAP_SCALE: 0.4,\n");
        sb.append("\tDRAW_INNER_BORDERS: 0.4,\n");
        sb.append("\tDRAW_OCCUPIED_PROVINCES_MIN_SCALE: 0.15,\n");
        sb.append("\tDRAW_ARMY_MIN_SCALE: 0.4,\n");
        sb.append("\tDRAW_OCCUPIED_SCALE: 8,\n");
        sb.append("\t\n");
        sb.append("\tDefaultScenario: \"Default\",\n");
        sb.append("\tWiki: \"").append(mapName).append("\",\n");
        sb.append("}\n");
        
        writeTextFile(new File(dir, "ConfigLow.json"), sb.toString());
    }
    
    private void exportProvincePoints(PlotManager plotManager, File dir) throws IOException {
        System.out.println("[导出] 开始导出省份坐标数据...");
        StringBuilder sb = new StringBuilder();
        sb.append("{\n");
        sb.append("Age_of_History: Data,\n");
        sb.append("Data: [\n");
        
        List<PlotObject> plots = getPlotsSortedById(plotManager);
        System.out.println("[导出] 地块数量: " + plots.size());
        
        // Export FULL polygon points for each province (not optimized/shared-edge-removed)
        // AoH3 needs complete closed polygons for province shapes
        for (int i = 0; i < plots.size(); i++) {
            PlotObject plot = plots.get(i);
            List<java.awt.geom.Point2D.Double> points = foldHolesIntoRing(plot);
            
            sb.append("{\n");
            
            StringBuilder pX = new StringBuilder("pX:[");
            StringBuilder pY = new StringBuilder("pY:[");

            for (int j = 0; j < points.size(); j++) {
                if (j > 0) {
                    pX.append(",");
                    pY.append(",");
                }
                pX.append((int) Math.round(points.get(j).x - offsetX));
                pY.append((int) Math.round(points.get(j).y - offsetY));
            }

            
            pX.append("]");
            pY.append("]");
            
            sb.append(pX.toString()).append(",\n");
            sb.append(pY.toString()).append("\n");
            sb.append("}");
            
            if (i < plots.size() - 1) {
                sb.append(",");
            }
            sb.append("\n");
        }
        
        sb.append("]\n");
        sb.append("}\n");
        
        writeTextFile(new File(dir, "ProvincePoints.json"), sb.toString());
        System.out.println("[导出] 省份坐标数据导出完成");
    }
    
    private void exportProvinceNamePoints(PlotManager plotManager, File dir) throws IOException {
        StringBuilder sb = new StringBuilder();
        sb.append("[");
        
        List<PlotObject> plots = getPlotsSortedById(plotManager);
        for (int i = 0; i < plots.size(); i++) {
            PlotObject plot = plots.get(i);
            java.awt.geom.Rectangle2D bounds = plot.getBounds();
            java.awt.geom.Point2D center = plot.getCenter();
            
            if (i > 0) sb.append(",");
            sb.append("{");
            
            if (bounds != null && center != null) {
                sb.append("pid:").append(plot.getId()).append(",");
                sb.append("fX:").append((int) Math.round(bounds.getX() - offsetX)).append(",");
                sb.append("fY:").append((int) Math.round(bounds.getY() - offsetY)).append(",");
                sb.append("fX2:").append((int) Math.round(bounds.getX() + bounds.getWidth() - offsetX)).append(",");
                sb.append("fY2:").append((int) Math.round(bounds.getY() + bounds.getHeight() - offsetY)).append(",");
                sb.append("cx:").append((int) Math.round(center.getX() - offsetX)).append(",");
                sb.append("cy:").append((int) Math.round(center.getY() - offsetY));
            } else {
                sb.append("pid:").append(plot.getId());
            }
            
            sb.append("}");
        }
        
        sb.append("]");
        
        writeTextFile(new File(dir, "ProvinceNamePoints.json"), sb.toString());
    }
    
    private void exportProvinceNeighbors(PlotManager plotManager, File dir) throws IOException {
        exportProvinceNeighborsChunked(plotManager, dir);
    }
    
    private void exportContinents(File dir) throws IOException {
        exportContinents(dir, MetadataCatalog.legacy());
    }

    private void exportContinents(
            File dir, MetadataCatalog catalog) throws IOException {
        StringBuilder sb = new StringBuilder();
        sb.append("{\n");
        sb.append("\tAge_of_History: Data,\n");
        sb.append("\t\tData: [\n");
        for (int i = 0; i < catalog.continents.size(); i++) {
            String name = catalog.continents.get(i);
            Color color = i == 0
                ? Color.WHITE
                : deterministicMetadataColor(name, i);
            if (catalog.legacy && i == 1) {
                color = new Color(34, 139, 34);
            }
            sb.append("\t\t{\n");
            sb.append("\t\t\tsName: \"")
                .append(escapeJsonString(name))
                .append("\",\n");
            sb.append("\t\t\tiR: ").append(color.getRed()).append(",\n");
            sb.append("\t\t\tiG: ").append(color.getGreen()).append(",\n");
            sb.append("\t\t\tiB: ").append(color.getBlue()).append(",\n");
            sb.append("\t\t\t\n");
            sb.append("\t\t\tprioritizeColonization: false,\n");
            sb.append("\t\t},\n");
        }
        sb.append("\t]\n");
        sb.append("}\n");
        
        writeTextFile(new File(dir, "Continents.json"), sb.toString());
    }
    
    private void exportMapsJson(File parentDir, String folderName) throws IOException {
        StringBuilder sb = new StringBuilder();
        sb.append("{\n");
        sb.append("\tMap: [\n");
        sb.append("\t\t{\n");
        sb.append("\t\t\tFolder: \"").append(folderName).append("\"\n");
        sb.append("\t\t},\n");
        sb.append("\t],\n");
        sb.append("\t\n");
        sb.append("\tAge_of_History: Maps\n");
        sb.append("}\n");
        
        writeTextFile(new File(parentDir, "Maps.json"), sb.toString());
    }
    
    private void exportBackgroundImages(File mainDir, File mapEditorDir)
            throws IOException {
        mainDir.mkdirs();
        mapEditorDir.mkdirs();
        if (backgroundMode == BackgroundMode.PNG) {
            exportPngBackgroundTiles(mainDir, mapEditorDir);
        } else {
            exportWhiteBackgroundTiles(mainDir, mapEditorDir);
        }
    }

    private void exportWhiteBackgroundTiles(File mainDir, File mapEditorDir)
            throws IOException {
        for (int y = 0; y < bgSizeY; y++) {
            for (int x = 0; x < bgSizeX; x++) {
                BufferedImage tile =
                    new BufferedImage(tileWidth, tileHeight, BufferedImage.TYPE_INT_RGB);
                Graphics2D graphics = tile.createGraphics();
                try {
                    graphics.setColor(Color.WHITE);
                    graphics.fillRect(0, 0, tileWidth, tileHeight);
                } finally {
                    graphics.dispose();
                }
                writeBackgroundTile(tile, mainDir, mapEditorDir, x, y);
            }
        }
    }

    private void exportPngBackgroundTiles(File mainDir, File mapEditorDir)
            throws IOException {
        try (ImageInputStream input = ImageIO.createImageInputStream(backgroundPng)) {
            if (input == null) {
                throw new IOException(
                    "无法读取PNG底图: " + backgroundPng.getAbsolutePath());
            }
            Iterator<ImageReader> readers = ImageIO.getImageReaders(input);
            if (!readers.hasNext()) {
                throw new IOException(
                    "所选文件不是可读取的PNG图片: " + backgroundPng.getAbsolutePath());
            }

            ImageReader reader = readers.next();
            try {
                reader.setInput(input, true, true);
                if (!"png".equalsIgnoreCase(reader.getFormatName())) {
                    throw new IOException(
                        "底图必须是PNG格式: " + backgroundPng.getAbsolutePath());
                }
                int sourceWidth = reader.getWidth(0);
                int sourceHeight = reader.getHeight(0);
                boolean sameSize =
                    sourceWidth == imageWidth && sourceHeight == imageHeight;
                BufferedImage scaledSource = null;
                if (!sameSize) {
                    // 尺寸不同：整张底图只解码一次（过大时先子采样到 ≤4096，
                    // 约 67MB），之后每个切片直接从这张内存图缩放绘制，
                    // 避免逐片重读 PNG 反复解码整个文件。
                    int subsample = 1;
                    int maxSourceDim = 4096;
                    while (Math.max(sourceWidth, sourceHeight) / subsample
                            > maxSourceDim) {
                        subsample++;
                    }
                    ImageReadParam parameters = reader.getDefaultReadParam();
                    if (subsample > 1) {
                        parameters.setSourceSubsampling(
                            subsample, subsample, 0, 0);
                    }
                    scaledSource = reader.read(0, parameters);
                }
                for (int y = 0; y < bgSizeY; y++) {
                    for (int x = 0; x < bgSizeX; x++) {
                        BufferedImage tile;
                        if (sameSize) {
                            ImageReadParam parameters = reader.getDefaultReadParam();
                            parameters.setSourceRegion(new Rectangle(
                                x * tileWidth, y * tileHeight, tileWidth, tileHeight));
                            tile = reader.read(0, parameters);
                            if (tile.getWidth() != tileWidth
                                    || tile.getHeight() != tileHeight) {
                                throw new IOException(
                                    "PNG切片尺寸异常: " + tile.getWidth() + " x "
                                        + tile.getHeight() + "，要求 "
                                        + tileWidth + " x " + tileHeight);
                            }
                        } else {
                            tile = renderScaledBackgroundTile(
                                scaledSource, x, y);
                        }
                        writeBackgroundTile(tile, mainDir, mapEditorDir, x, y);
                    }
                }
            } finally {
                reader.dispose();
            }
        }
    }

    /**
     * 从已解码的底图（尺寸与导出尺寸不同）中取一个切片并双线性缩放到
     * 切片尺寸：按目标切片对应的源矩形用 drawImage 缩放绘制。
     */
    private BufferedImage renderScaledBackgroundTile(
            BufferedImage source, int tileX, int tileY) {
        int dstX = tileX * tileWidth;
        int dstY = tileY * tileHeight;
        double scaleX = (double) source.getWidth() / imageWidth;
        double scaleY = (double) source.getHeight() / imageHeight;
        int srcX0 = (int) Math.floor(dstX * scaleX);
        int srcY0 = (int) Math.floor(dstY * scaleY);
        int srcX1 = (int) Math.ceil((dstX + tileWidth) * scaleX);
        int srcY1 = (int) Math.ceil((dstY + tileHeight) * scaleY);
        srcX0 = Math.max(0, Math.min(source.getWidth() - 1, srcX0));
        srcY0 = Math.max(0, Math.min(source.getHeight() - 1, srcY0));
        srcX1 = Math.max(srcX0 + 1, Math.min(source.getWidth(), srcX1));
        srcY1 = Math.max(srcY0 + 1, Math.min(source.getHeight(), srcY1));

        BufferedImage tile =
            new BufferedImage(tileWidth, tileHeight, BufferedImage.TYPE_INT_RGB);
        Graphics2D graphics = tile.createGraphics();
        try {
            graphics.setColor(Color.WHITE);
            graphics.fillRect(0, 0, tileWidth, tileHeight);
            graphics.setRenderingHint(RenderingHints.KEY_INTERPOLATION,
                RenderingHints.VALUE_INTERPOLATION_BILINEAR);
            graphics.setRenderingHint(RenderingHints.KEY_RENDERING,
                RenderingHints.VALUE_RENDER_QUALITY);
            graphics.drawImage(source, 0, 0, tileWidth, tileHeight,
                srcX0, srcY0, srcX1, srcY1, null);
        } finally {
            graphics.dispose();
        }
        return tile;
    }

    private void writeBackgroundTile(
            BufferedImage tile, File mainDir, File mapEditorDir, int x, int y)
            throws IOException {
        String fileName = y + "_" + x + ".png";
        if (!ImageIO.write(tile, "PNG", new File(mainDir, fileName))
                || !ImageIO.write(tile, "PNG", new File(mapEditorDir, fileName))) {
            throw new IOException("当前Java环境缺少PNG写入器");
        }
    }

    private void drawProvincesOnImage(
            Graphics2D g2d, PlotManager plotManager) {
        List<PlotObject> plots = getPlotsSortedById(plotManager);

        for (PlotObject plot : plots) {
            Path2D.Double path = createProvincePath(plot);
            if (path == null) continue;
            g2d.setColor(new Color(plot.getColorRGB()));
            g2d.fill(path);
        }
    }

    private Path2D.Double createProvincePath(PlotObject plot) {
        List<Point2D.Double> outer = plot.getBoundaryPoints();
        if (outer.size() < 3) {
            return null;
        }
        Path2D.Double path = new Path2D.Double(Path2D.WIND_EVEN_ODD);
        appendRing(path, outer);
        for (List<Point2D.Double> hole : plot.getHoleBoundaryPoints()) {
            appendRing(path, hole);
        }
        return path;
    }

    private void appendRing(Path2D.Double path, List<Point2D.Double> ring) {
        if (ring == null || ring.size() < 3) {
            return;
        }
        path.moveTo(ring.get(0).x, ring.get(0).y);
        for (int i = 1; i < ring.size(); i++) {
            path.lineTo(ring.get(i).x, ring.get(i).y);
        }
        path.closePath();
    }
    
    private void exportProvinceImage(File provincesDir, PlotManager plotManager) throws IOException {
        BufferedImage provinceImage = new BufferedImage(imageWidth, imageHeight, BufferedImage.TYPE_INT_ARGB);
        Graphics2D g2d = provinceImage.createGraphics();
        g2d.setColor(new Color(0, 0, 0, 0));
        g2d.fillRect(0, 0, imageWidth, imageHeight);
        g2d.translate(-offsetX, -offsetY);
        drawProvincesOnImage(g2d, plotManager);
        g2d.dispose();
        
        File provinceFile = new File(provincesDir, "0.png");
        ImageIO.write(provinceImage, "PNG", provinceFile);
    }
    
    private void exportScalesFiles(File scalesDir, PlotManager plotManager) throws IOException {
        System.out.println("[导出] 开始导出缩放数据...");

        // 始终导出元数据文件 — 手机版只支持 scale level 1
        ScaleFileExporter.exportScaleMetadata(scalesDir, new int[]{1});

        if (!exportScaleFiles) {
            System.out.println("[导出] 用户选择不生成缩放文件，已跳过");
            return;
        }

        // 只生成 scale level 1（手机版不支持 level 2）
        File scale1Dir = new File(scalesDir, "1");

        ScaleFileExporter scaleExporter = new ScaleFileExporter()
            .addScaleLevel(1, scale1Dir)
            .setCanvasSize(imageWidth, imageHeight)
            .setProgressListener(new ScaleFileExporter.ProgressListener() {
                @Override
                public void onProgress(int current, int total) {
                    // 进度由外层 ProgressCallback 管理
                }
                @Override
                public boolean isCancelled() {
                    return AoHMapExporter.this.isCancelled();
                }
            });

        List<PlotObject> plots = getPlotsSortedById(plotManager);
        scaleExporter.exportAll(plots);
        System.out.println("[导出] 缩放数据导出完成");
    }
    
    private void exportCitiesFile(PlotManager plotManager, File citiesDir) throws IOException {
        citiesDir.mkdirs();
        
        StringBuilder sb = new StringBuilder();
        sb.append("[\n");
        
        List<PlotObject> plots = getPlotsSortedById(plotManager);
        for (int i = 0; i < plots.size(); i++) {
            PlotObject plot = plots.get(i);
            java.awt.geom.Point2D center = plot.getCenter();
            
            if (i > 0) sb.append(",\n");
            sb.append("{\n");
            sb.append("\tName: \"").append(plot.getName()).append("\",\n");
            if (center != null) {
                sb.append("\tx: ").append((int) Math.round(center.getX() - offsetX)).append(",\n");
                sb.append("\ty: ").append((int) Math.round(center.getY() - offsetY)).append(",\n");
            } else {
                sb.append("\tx: 0,\n");
                sb.append("\ty: 0,\n");
            }
            sb.append("\tp: ").append(plot.getId()).append("\n");
            sb.append("}");
        }
        
        sb.append("\n]\n");
        
        writeTextFile(new File(citiesDir, "cities.json"), sb.toString());
        writeTextFile(new File(citiesDir, "build_cities.txt"), "");
    }
    
    public void exportScenarioDefault(PlotManager plotManager, File outputDir) throws IOException {
        System.out.println("[导出] 开始导出场景默认数据...");
        File scenariosDir = new File(outputDir, "scenarios");
        File defaultDir = new File(scenariosDir, "Default");
        defaultDir.mkdirs();
        
        exportScenarioData(plotManager, defaultDir);
        exportScenarioDataProvinces(plotManager, defaultDir);
        exportScenarioDetails(defaultDir);
        exportEmptyScenarioFiles(defaultDir);

        // 直接按预览尺寸渲染，避免为高分辨率地图额外分配完整画布
        int previewW = Math.min(256, imageWidth);
        int previewH = Math.min(256, imageHeight);
        double previewScale = Math.min((double) previewW / imageWidth, (double) previewH / imageHeight);
        previewW = (int) Math.max(1, Math.round(imageWidth * previewScale));
        previewH = (int) Math.max(1, Math.round(imageHeight * previewScale));
        BufferedImage preview =
            renderProvincePreview(plotManager, previewW, previewH);
        ImageIO.write(preview, "png", new File(defaultDir, "preview.png"));

        System.out.println("[导出] 场景默认数据导出完成");
    }
    
    private void exportScenarioData(PlotManager plotManager, File dir) throws IOException {
        StringBuilder sb = new StringBuilder();
        sb.append("[\n");
        sb.append("{\n");
        sb.append("\tCivTAG: \"REB\",\n");
        sb.append("\tCivID: 0,\n");
        sb.append("\tPCID: 0,\n");
        sb.append("\tCPID: 0\n");
        sb.append("}\n");
        sb.append("]\n");
        
        writeTextFile(new File(dir, "Data.json"), sb.toString());
    }
    
    private void exportScenarioDataProvinces(PlotManager plotManager, File dir) throws IOException {
        StringBuilder sb = new StringBuilder();
        sb.append("[\n");
        
        List<PlotObject> plots = getPlotsSortedById(plotManager);
        for (int i = 0; i < plots.size(); i++) {
            PlotObject plot = plots.get(i);
            sb.append("{\n");
            sb.append("\tProvinces: [ ").append(plot.getId()).append(" ]\n");
            sb.append("}");
            if (i < plots.size() - 1) {
                sb.append(",");
            }
            sb.append("\n");
        }
        
        sb.append("]\n");
        
        writeTextFile(new File(dir, "DataProvinces.json"), sb.toString());
    }
    
    private void exportScenarioDetails(File dir) throws IOException {
        StringBuilder sb = new StringBuilder();
        sb.append("{\n");
        sb.append("Name: \"Default Scenario\",\n");
        sb.append("Author: \"Automated Plot Generator\",\n");
        sb.append("Civs: 1,\n");
        sb.append("Age: 1,\n");
        sb.append("Day: 1,\n");
        sb.append("Month: 1,\n");
        sb.append("Year: 1,\n");
        sb.append("Campaign: false,\n");
        sb.append("CivDefault_Gold: 1250,\n");
        sb.append("CivDefault_GoldRandom: 500,\n");
        sb.append("CivDefault_Legacy: 125,\n");
        sb.append("CivDefault_LegacyRandom: 50,\n");
        sb.append("CivDefault_ManpowerPercentage: 85,\n");
        sb.append("CivDefault_Technology: 81,\n");
        sb.append("ProvinceDefault_Population: 900000,\n");
        sb.append("ProvinceDefault_Economy: 25,\n");
        sb.append("ProvinceDefault_TaxEfficiency: 25,\n");
        sb.append("ProvinceDefault_Manpower: 20,\n");
        sb.append("HoursPerTurn: 24\n");
        sb.append("}\n");
        
        writeTextFile(new File(dir, "Details.json"), sb.toString());
    }
    
    private void exportEmptyScenarioFiles(File dir) throws IOException {
        String[] emptyFiles = {
            "Alliances.json", "AlliancesSpecial.json", "Armies.json",
            "Buildings.json", "Cores.json", "Defensive.json",
            "Guarantee.json", "MilitaryAccess.json", "NonAggression.json",
            "Relations.json", "Religions.json", "Truces.json"
        };
        
        for (String fileName : emptyFiles) {
            writeTextFile(new File(dir, fileName), "[]\n");
        }
        
        writeTextFile(new File(dir, "Wasteland.txt"), "");
    }

    // ===== 新增：补齐示范目录中缺失的文件 =====

    /**
     * 导出 ProvincePoints_Cut.json。
     *
     * <p>洞环已经通过零宽桥折叠进各省份自己的 ProvincePoints 环（见
     * {@link #foldHolesIntoRing(PlotObject)}），不再需要 Cut 数据：
     * AoH3 的 Cut 环只对非海洋省份生效（海洋/湖泊省份直接跳过），而且它是
     * 全局裁剪，会把洞里的陆地省份一起裁掉。保留空文件以兼容旧读取逻辑。</p>
     */
    private void exportProvincePointsCut(PlotManager plotManager, File dir) throws IOException {
        writeEmptyProvincePointsCut(dir);
        System.out.println("[导出] ProvincePoints_Cut.json 已生成 (洞环已并入省界单环，无裁剪环)");
    }

    private void writeEmptyProvincePointsCut(File dir) throws IOException {
        File[] stale = dir.listFiles((parent, name) ->
            name.matches("ProvincePoints_Cut(?:_\\d+)?\\.json"));
        if (stale != null) {
            for (File file : stale) {
                if (!file.delete() && file.exists()) {
                    throw new IOException("无法清理旧 ProvincePoints_Cut 文件: " + file);
                }
            }
        }
        String content = "{\nAge_of_History: Data,\nData: []\n}\n";
        writeTextFile(new File(dir, "ProvincePoints_Cut.json"), content);
    }

    /**
     * 把地块的洞环折叠进外环，得到一条“钥匙孔”形单环。
     *
     * <p>AoH3 的 ProvincePoints 每条记录只有一个环，而 ProvincePoints_Cut
     * 对海洋/湖泊省份不生效且会全局裁剪其他陆地省份。这里用零宽桥把洞环
     * 并入外环（按奇偶规则填充时洞内仍视为外部），使每个省份的形状完全由
     * 自己的环决定，岛屿、飞地和湖泊都不会被外层省份覆盖或裁掉。</p>
     */
    private List<Point2D.Double> foldHolesIntoRing(PlotObject plot) {
        List<List<Point2D.Double>> holes = plot.getHoleBoundaryPoints();
        if (holes == null || holes.isEmpty()) {
            return plot.getBoundaryPoints();
        }
        Polygon polygon = createConnectionPolygon(plot);
        if (polygon != null) {
            try {
                Polygon joined = PolygonHoleJoiner.joinAsPolygon(polygon);
                Coordinate[] coordinates =
                    joined.getExteriorRing().getCoordinates();
                if (coordinates.length >= 4) {
                    List<Point2D.Double> ring =
                        new ArrayList<>(coordinates.length - 1);
                    for (int i = 0; i + 1 < coordinates.length; i++) {
                        ring.add(new Point2D.Double(
                            coordinates[i].x, coordinates[i].y));
                    }
                    return ring;
                }
            } catch (RuntimeException ignored) {
                // 退化多边形：走下面的手工桥接
            }
        }
        return bridgeHolesManually(plot.getBoundaryPoints(), holes);
    }

    private List<Point2D.Double> bridgeHolesManually(
            List<Point2D.Double> shell,
            List<List<Point2D.Double>> holes) {
        List<Point2D.Double> merged = orientRingCCW(shell);
        if (merged.size() < 3) {
            return shell;
        }
        try {
            for (List<Point2D.Double> hole : holes) {
                if (hole == null || hole.size() < 3) {
                    continue;
                }
                List<Point2D.Double> holeRing = orientRingCW(hole);
                LineString mergedLine = toClosedLineStringSimple(merged);
                LineString holeLine = toClosedLineStringSimple(holeRing);
                Coordinate[] nearest =
                    new DistanceOp(mergedLine, holeLine).nearestPoints();
                if (nearest == null || nearest.length < 2) {
                    return shell;
                }
                Point2D.Double mergedPoint =
                    new Point2D.Double(nearest[0].x, nearest[0].y);
                Point2D.Double holePoint =
                    new Point2D.Double(nearest[1].x, nearest[1].y);
                int mergedIndex = insertBridgePointOnRing(merged, mergedPoint);
                int holeIndex = insertBridgePointOnRing(holeRing, holePoint);
                if (mergedIndex < 0 || holeIndex < 0) {
                    return shell;
                }
                List<Point2D.Double> combined = new ArrayList<>(
                    merged.size() + holeRing.size() + 2);
                for (int i = 0; i <= mergedIndex; i++) {
                    combined.add(merged.get(i));
                }
                for (int offset = 0; offset < holeRing.size(); offset++) {
                    combined.add(
                        holeRing.get((holeIndex + offset) % holeRing.size()));
                }
                combined.add(new Point2D.Double(holePoint.x, holePoint.y));
                combined.add(new Point2D.Double(mergedPoint.x, mergedPoint.y));
                for (int i = mergedIndex + 1; i < merged.size(); i++) {
                    combined.add(merged.get(i));
                }
                merged = combined;
            }
            return merged;
        } catch (RuntimeException ex) {
            return shell;
        }
    }

    private List<Point2D.Double> orientRingCW(List<Point2D.Double> ring) {
        List<Point2D.Double> open = new ArrayList<>(ring.size());
        for (int i = 0; i < ring.size(); i++) {
            Point2D.Double point = ring.get(i);
            if (i == ring.size() - 1 && i > 0
                    && Math.abs(point.x - ring.get(0).x) <= 1.0e-9
                    && Math.abs(point.y - ring.get(0).y) <= 1.0e-9) {
                continue;
            }
            open.add(new Point2D.Double(point.x, point.y));
        }
        if (open.size() < 3) {
            return open;
        }
        Coordinate[] coords = new Coordinate[open.size() + 1];
        for (int i = 0; i < open.size(); i++) {
            Point2D.Double point = open.get(i);
            coords[i] = new Coordinate(point.x, point.y);
        }
        coords[open.size()] = new Coordinate(coords[0].x, coords[0].y);
        if (Orientation.isCCW(coords)) {
            Collections.reverse(open);
        }
        return open;
    }

    /** 导出 GeographicalRegions.json — 地理区域定义 */
    private void exportGeographicalRegions(File dir) throws IOException {
        exportGeographicalRegions(dir, MetadataCatalog.legacy());
    }

    private void exportGeographicalRegions(
            File dir, MetadataCatalog catalog) throws IOException {
        StringBuilder sb = new StringBuilder();
        sb.append("{\n");
        sb.append("\tAge_of_History: Data,\n");
        sb.append("\t\tData: [\n");
        for (int i = 0; i < catalog.regions.size(); i++) {
            String name = catalog.regions.get(i);
            Color color = i == 0
                ? new Color(128, 128, 128)
                : deterministicMetadataColor(name, i + 101);
            sb.append("\t\t{\n");
            sb.append("\t\t\tsName: \"")
                .append(escapeJsonString(name))
                .append("\",\n");
            sb.append("\t\t\tiR: ").append(color.getRed()).append(",\n");
            sb.append("\t\t\tiG: ").append(color.getGreen()).append(",\n");
            sb.append("\t\t\tiB: ").append(color.getBlue()).append(",\n");
            sb.append("\t\t},\n");
        }
        sb.append("\t]\n");
        sb.append("}\n");

        writeTextFile(new File(dir, "GeographicalRegions.json"), sb.toString());
        System.out.println("[导出] GeographicalRegions.json 已生成");
    }

    /** 导出 Scenarios.txt — 场景列表 */
    private void exportScenariosTxt(File dir) throws IOException {
        writeTextFile(new File(dir, "Scenarios.txt"), "Default;\n");
        System.out.println("[导出] Scenarios.txt 已生成");
    }

    /** 导出 Lines_Sea.txt — 海洋线数据（空文件） */
    private void exportLinesSea(File dataDir) throws IOException {
        writeTextFile(new File(dataDir, "Lines_Sea.txt"), "");
        System.out.println("[导出] Lines_Sea.txt 已生成");
    }

    /** 导出 ProvinceOptimizationRegions.txt — 地块优化区域分组 */
    private void exportProvinceOptimizationRegions(File dataDir, PlotManager plotManager) throws IOException {
        // 将地块按ID范围分组，每组约500个，用分号分隔
        List<PlotObject> plots = getPlotsSortedById(plotManager);
        StringBuilder sb = new StringBuilder();
        int groupSize = 500;
        for (int i = 0; i < plots.size(); i += groupSize) {
            int end = Math.min(i + groupSize, plots.size());
            for (int j = i; j < end; j++) {
                sb.append(plots.get(j).getId()).append(";");
            }
            sb.append("\n");
        }
        writeTextFile(new File(dataDir, "ProvinceOptimizationRegions.txt"), sb.toString());
        System.out.println("[导出] ProvinceOptimizationRegions.txt 已生成");
    }

    /** 导出 background/zoomOut 缩小视图背景图 */
    private void exportBackgroundZoomOut(
            File zoomOutDir, PlotManager plotManager) throws IOException {
        // 生成缩小版背景图
        int zoomOutScaleX = bgSizeX * 2;
        int zoomOutScaleY = bgSizeY * 2;
        int zoomOutTileW = tileWidth;
        int zoomOutTileH = tileHeight;

        // 缩小到 0.13 倍（与 Config 中 BackgroundZoomOut_Scale 一致）
        double scale = 0.13;
        int scaledW = (int) Math.max(1, Math.round(imageWidth * scale));
        int scaledH = (int) Math.max(1, Math.round(imageHeight * scale));

        BufferedImage scaledMap =
            renderProvincePreview(plotManager, scaledW, scaledH);

        // 切片
        for (int ty = 0; ty < zoomOutScaleY; ty++) {
            for (int tx = 0; tx < zoomOutScaleX; tx++) {
                int srcX = tx * zoomOutTileW;
                int srcY = ty * zoomOutTileH;
                int tileW = Math.min(zoomOutTileW, scaledW - srcX);
                int tileH = Math.min(zoomOutTileH, scaledH - srcY);
                if (tileW <= 0 || tileH <= 0) continue;

                BufferedImage tile = scaledMap.getSubimage(srcX, srcY, tileW, tileH);
                ImageIO.write(tile, "png", new File(zoomOutDir, tx + "_" + ty + ".png"));
            }
        }
        System.out.println("[导出] background/zoomOut 已生成");
    }

    /** 导出 background/minimap 小地图图片 */
    private void exportMinimapImages(
            File hDir,
            File xhDir,
            File xxhDir,
            PlotManager plotManager) throws IOException {
        exportMinimapSet(hDir, plotManager, 0.25);
        exportMinimapSet(xhDir, plotManager, 0.15);
        exportMinimapSet(xxhDir, plotManager, 0.08);
        System.out.println("[导出] background/minimap 已生成");
    }

    private void exportMinimapSet(
            File dir, PlotManager plotManager, double scale) throws IOException {
        int w = (int) Math.max(1, Math.round(imageWidth * scale));
        int h = (int) Math.max(1, Math.round(imageHeight * scale));

        BufferedImage minimap = renderProvincePreview(plotManager, w, h);

        // minimapBG.png — 地图背景
        ImageIO.write(minimap, "png", new File(dir, "minimapBG.png"));

        // minimapOver.png — 透明覆盖层（与地图同尺寸，半透明）
        BufferedImage over = new BufferedImage(w, h, BufferedImage.TYPE_INT_ARGB);
        ImageIO.write(over, "png", new File(dir, "minimapOver.png"));

        // scenarioBG.png — 场景背景
        ImageIO.write(minimap, "png", new File(dir, "scenarioBG.png"));

        // scenarioMask.png — 场景蒙版
        BufferedImage mask = new BufferedImage(w, h, BufferedImage.TYPE_INT_ARGB);
        ImageIO.write(mask, "png", new File(dir, "scenarioMask.png"));

        // scenarioOver.png — 场景覆盖
        ImageIO.write(over, "png", new File(dir, "scenarioOver.png"));
    }

    /** 导出 background/overlays 覆盖层文件 */
    private void exportOverlays(File overlaysDir, File highDir, File lowDir) throws IOException {
        // Overlays.json
        writeTextFile(new File(overlaysDir, "Overlays.json"), "{\n\toverlays: []\n}\n");
        // OverlaysSea.json
        writeTextFile(new File(overlaysDir, "OverlaysSea.json"), "{\n\toverlays: []\n}\n");

        // 生成空的 overlay 图片（1x1 透明像素）
        BufferedImage emptyTile = new BufferedImage(1, 1, BufferedImage.TYPE_INT_ARGB);
        ImageIO.write(emptyTile, "png", new File(overlaysDir, "farm_tile.png"));
        ImageIO.write(emptyTile, "png", new File(overlaysDir, "forest_tile.png"));

        BufferedImage emptyMask = new BufferedImage(1, 1, BufferedImage.TYPE_INT_ARGB);
        ImageIO.write(emptyMask, "png", new File(highDir, "farm_mask.png"));
        ImageIO.write(emptyMask, "png", new File(highDir, "forest_mask.png"));
        ImageIO.write(emptyMask, "png", new File(lowDir, "farm_mask.png"));
        ImageIO.write(emptyMask, "png", new File(lowDir, "forest_mask.png"));

        System.out.println("[导出] background/overlays 已生成");
    }

    /** 导出 icon.png — 地图图标 */
    private void exportIcon(File dir, PlotManager plotManager) throws IOException {
        int iconSize = 128;
        BufferedImage icon =
            renderProvincePreview(plotManager, iconSize, iconSize);
        ImageIO.write(icon, "png", new File(dir, "icon.png"));
        System.out.println("[导出] icon.png 已生成");
    }

    // ===== 分片导出方法（手机版兼容） =====

    /** 每个分片文件包含的最大地块数 */
    private static final int CHUNK_SIZE = 500;

    /** 导出 ProvinceDetails.json — 地块详情（手机版必需） */
    private void exportProvinceDetails(
            PlotManager plotManager,
            File dataDir,
            MetadataCatalog catalog) throws IOException {
        List<PlotObject> plots = getPlotsSortedById(plotManager);

        StringBuilder sb = new StringBuilder();
        sb.append("[");
        for (int i = 0; i < plots.size(); i++) {
            PlotObject plot = plots.get(i);
            int landProvince = resolveLandProvinceValue(plot);
            if (i > 0) sb.append(",");
            sb.append("{pid:").append(plot.getId());
            sb.append(",co:").append(resolveContinentIndex(
                    plot, landProvince, catalog));
            sb.append(",re:").append(resolveRegionIndex(
                    plot, landProvince, catalog));
            sb.append(",tr:").append(resolveTerrainIndex(
                    plot, landProvince));
            sb.append(",lp:")
                .append(landProvince)
                .append(",rs:0,gr:0,bd:0,sx:0,sy:0}");
        }
        sb.append("]");

        writeTextFile(new File(dataDir, "ProvinceDetails.json"), sb.toString());
        System.out.println("[导出] ProvinceDetails.json 已生成 (" + plots.size() + " 个地块)");
    }

    private int resolveLandProvinceValue(PlotObject plot) {
        if (!autoSeaConversion) {
            return -1;
        }
        Object rawType = plot.getProperty("provinceType");
        String provinceType =
            rawType == null
                ? ""
                : rawType.toString().trim().toLowerCase(Locale.ROOT);
        if (provinceType.equals("lake")
                || provinceType.equals("closed sea")
                || provinceType.equals("closed_sea")) {
            return -3;
        }
        if (provinceType.equals("sea")) {
            return -2;
        }
        if (provinceType.equals("land")) {
            return -1;
        }
        return plot.getType() == PlotType.WATER ? -2 : -1;
    }

    private int resolveContinentIndex(
            PlotObject plot,
            int landProvince,
            MetadataCatalog catalog) {
        if (!autoContinentConversion || landProvince < -1) {
            return 0;
        }
        String continent = propertyString(plot, "continentName");
        if (continent.isEmpty()) continent = "Land";
        Integer index = catalog.continentIndexes.get(
            normalizeMetadataName(continent));
        return index == null ? catalog.landContinentIndex : index;
    }

    private int resolveRegionIndex(
            PlotObject plot,
            int landProvince,
            MetadataCatalog catalog) {
        if (!autoRegionConversion || landProvince < -1) {
            return 0;
        }
        String region = propertyString(plot, "regionName");
        if (region.isEmpty()) return 0;
        Integer index = catalog.regionIndexes.get(
            normalizeMetadataName(region));
        return index == null ? 0 : index;
    }

    private int resolveTerrainIndex(
            PlotObject plot, int landProvince) {
        if (!autoTerrainConversion || landProvince < -1) {
            return 0;
        }
        String terrain = propertyString(plot, "terrainType");
        String sourceTerrain = propertyString(plot, "sourceTerrainType");
        return ParadoxTerrainMapper.toAoHTerrainIndex(
            terrain, sourceTerrain);
    }

    private MetadataCatalog buildMetadataCatalog(
            PlotManager plotManager) {
        TreeSet<String> continentNames = new TreeSet<>(
            String.CASE_INSENSITIVE_ORDER.thenComparing(
                Comparator.naturalOrder()));
        TreeSet<String> regionNames = new TreeSet<>(
            String.CASE_INSENSITIVE_ORDER.thenComparing(
                Comparator.naturalOrder()));

        for (PlotObject plot : getPlotsSortedById(plotManager)) {
            if (autoContinentConversion) {
                String continent =
                    propertyString(plot, "continentName");
                if (!continent.isEmpty()) continentNames.add(continent);
            }
            if (autoRegionConversion) {
                String region = propertyString(plot, "regionName");
                if (!region.isEmpty()
                        && !"default".equalsIgnoreCase(region)) {
                    regionNames.add(region);
                }
            }
        }

        List<String> continents = new ArrayList<>();
        continents.add("Ocean");
        if (autoContinentConversion) {
            continentNames.add("Land");
            continents.addAll(continentNames);
        } else {
            continents.add("Land");
        }

        List<String> regions = new ArrayList<>();
        regions.add("Default");
        if (autoRegionConversion) {
            regions.addAll(regionNames);
        }
        return new MetadataCatalog(continents, regions, false);
    }

    private static String propertyString(
            PlotObject plot, String propertyName) {
        Object value = plot.getProperty(propertyName);
        return value == null ? "" : value.toString().trim();
    }

    private static String normalizeMetadataName(String value) {
        return value == null
            ? ""
            : value.trim().toLowerCase(Locale.ROOT);
    }

    private static Color deterministicMetadataColor(
            String name, int salt) {
        int hash = name == null ? 0 : name.hashCode();
        int hueDegrees = Math.floorMod(
            hash * 31 + salt * 137, 360);
        float saturation =
            0.48f + Math.floorMod(hash >>> 8, 22) / 100.0f;
        float brightness =
            0.72f + Math.floorMod(hash >>> 16, 19) / 100.0f;
        return new Color(Color.HSBtoRGB(
            hueDegrees / 360.0f, saturation, brightness));
    }

    private static String escapeJsonString(String value) {
        if (value == null || value.isEmpty()) return "";
        return value
            .replace("\\", "\\\\")
            .replace("\"", "\\\"");
    }

    private static final class MetadataCatalog {
        private final List<String> continents;
        private final List<String> regions;
        private final Map<String, Integer> continentIndexes;
        private final Map<String, Integer> regionIndexes;
        private final int landContinentIndex;
        private final boolean legacy;

        private MetadataCatalog(
                List<String> continents,
                List<String> regions,
                boolean legacy) {
            this.continents = continents;
            this.regions = regions;
            this.legacy = legacy;
            this.continentIndexes = indexNames(continents);
            this.regionIndexes = indexNames(regions);
            Integer land = continentIndexes.get("land");
            this.landContinentIndex = land == null ? 0 : land;
        }

        private static MetadataCatalog legacy() {
            return new MetadataCatalog(
                List.of("Ocean", "Land"),
                List.of("Default"),
                true);
        }

        private static Map<String, Integer> indexNames(
                List<String> names) {
            Map<String, Integer> result = new LinkedHashMap<>();
            for (int i = 0; i < names.size(); i++) {
                result.put(normalizeMetadataName(names.get(i)), i);
            }
            return result;
        }
    }

    /** 分片导出 ProvincePoints — 每CHUNK_SIZE个地块一个文件 */
    private void exportProvincePointsChunked(PlotManager plotManager, File dir) throws IOException {
        List<PlotObject> plots = getPlotsSortedById(plotManager);
        int totalChunks = (plots.size() + CHUNK_SIZE - 1) / CHUNK_SIZE;

        for (int chunk = 0; chunk < totalChunks; chunk++) {
            int start = chunk * CHUNK_SIZE;
            int end = Math.min(start + CHUNK_SIZE, plots.size());

            StringBuilder sb = new StringBuilder();
            sb.append("{\n");
            sb.append("Age_of_History: Data,\n");
            sb.append("Data: [\n");

            for (int i = start; i < end; i++) {
                PlotObject plot = plots.get(i);
                List<java.awt.geom.Point2D.Double> points = foldHolesIntoRing(plot);

                sb.append("{\n");
                sb.append("pX:[");
                for (int j = 0; j < points.size(); j++) {
                    if (j > 0) sb.append(",");
                    sb.append((int) Math.round(points.get(j).x - offsetX));
                }
                sb.append("],\n");

                sb.append("pY:[");
                for (int j = 0; j < points.size(); j++) {
                    if (j > 0) sb.append(",");
                    sb.append((int) Math.round(points.get(j).y - offsetY));
                }
                sb.append("]\n");

                sb.append("}");
                if (i < end - 1) sb.append(",");
                sb.append("\n");
            }

            sb.append("]\n");
            sb.append("}\n");

            String fileName = (chunk == 0) ? "ProvincePoints.json" : "ProvincePoints_" + chunk + ".json";
            writeTextFile(new File(dir, fileName), sb.toString());
        }
        System.out.println("[导出] ProvincePoints 分片完成: " + totalChunks + " 个文件");
    }

    /** 分片导出 ProvincePoints_Cut（洞环已折叠进省界环，只保留空文件） */
    private void exportProvincePointsCutChunked(PlotManager plotManager, File dir) throws IOException {
        writeEmptyProvincePointsCut(dir);
        System.out.println(
            "[导出] ProvincePoints_Cut.json 已生成 (洞环已并入省界单环，无裁剪环)");
    }

    /** 分片导出 ProvinceNeighboringProvinces */
    private void exportProvinceNeighborsChunked(PlotManager plotManager, File dir) throws IOException {
        clearProvinceNeighborFiles(dir);
        if (!autoProvinceConnections) {
            writeTextFile(
                new File(dir, "ProvinceNeighboringProvinces.json"), "[]");
            System.out.println("[导出] ProvinceNeighboringProvinces 自动生成已关闭");
            return;
        }

        List<ProvinceConnection> connections =
            calculateProvinceConnections(plotManager);
        int totalChunks = Math.max(
            1, (connections.size() + CHUNK_SIZE - 1) / CHUNK_SIZE);
        for (int chunk = 0; chunk < totalChunks; chunk++) {
            int start = chunk * CHUNK_SIZE;
            int end = Math.min(start + CHUNK_SIZE, connections.size());

            StringBuilder sb = new StringBuilder();
            sb.append("[");
            for (int i = start; i < end; i++) {
                ProvinceConnection connection = connections.get(i);
                if (i > start) sb.append(",");
                sb.append("{pid:").append(connection.provinceId)
                    .append(",wp:").append(connection.withProvinceId)
                    .append(",px:[");
                for (int j = 0; j < connection.points.size(); j++) {
                    if (j > 0) sb.append(",");
                    sb.append(connection.points.get(j).x);
                }
                sb.append("],py:[");
                for (int j = 0; j < connection.points.size(); j++) {
                    if (j > 0) sb.append(",");
                    sb.append(connection.points.get(j).y);
                }
                sb.append("]}");
            }
            sb.append("]");

            String fileName = chunk == 0
                ? "ProvinceNeighboringProvinces.json"
                : "ProvinceNeighboringProvinces_" + chunk + ".json";
            writeTextFile(new File(dir, fileName), sb.toString());
        }
        System.out.println(
            "[导出] ProvinceNeighboringProvinces 分片完成: "
                + connections.size() + " 条共享边界, "
                + totalChunks + " 个文件");
    }

    private void clearProvinceNeighborFiles(File dir) throws IOException {
        File[] files = dir.listFiles((parent, name) ->
            name.matches(
                "ProvinceNeighboringProvinces(?:_\\d+)?\\.json"));
        if (files == null) return;
        for (File file : files) {
            if (!file.delete() && file.exists()) {
                throw new IOException(
                    "无法清理旧省份连接文件: " + file.getAbsolutePath());
            }
        }
    }

    private List<ProvinceConnection> calculateProvinceConnections(
            PlotManager plotManager) {
        List<PlotObject> plots = getPlotsSortedById(plotManager);
        Map<Integer, Geometry> boundariesById = new HashMap<>();
        for (PlotObject plot : plots) {
            Polygon polygon = createConnectionPolygon(plot);
            if (polygon != null) {
                boundariesById.put(plot.getId(), polygon.getBoundary());
            }
        }

        List<ProvinceConnection> connections = new ArrayList<>();
        for (PlotObject plot : plots) {
            Geometry firstBoundary = boundariesById.get(plot.getId());
            if (firstBoundary == null) continue;

            List<Integer> neighborIds = new ArrayList<>(plot.getNeighbors());
            neighborIds.sort(Integer::compareTo);
            for (Integer neighborId : neighborIds) {
                if (neighborId == null || plot.getId() >= neighborId) continue;
                Geometry secondBoundary = boundariesById.get(neighborId);
                if (secondBoundary == null) continue;

                Geometry sharedBoundary;
                try {
                    sharedBoundary =
                        firstBoundary.intersection(secondBoundary);
                } catch (RuntimeException exception) {
                    System.err.println(
                        "[导出] 无法计算省份 " + plot.getId() + " 与 "
                            + neighborId + " 的共享边界: "
                            + exception.getMessage());
                    continue;
                }

                List<LineString> lines =
                    mergeConnectedLineStrings(sharedBoundary);
                for (LineString line : lines) {
                    List<IntPoint> points =
                        normalizeConnectionPoints(line.getCoordinates());
                    if (hasAtLeastTwoDistinctPoints(points)) {
                        connections.add(
                            new ProvinceConnection(
                                plot.getId(), neighborId, points));
                    }
                }
            }
        }

        connections.sort((first, second) -> {
            int compared =
                Integer.compare(first.provinceId, second.provinceId);
            if (compared != 0) return compared;
            compared = Integer.compare(
                first.withProvinceId, second.withProvinceId);
            if (compared != 0) return compared;
            return comparePointLists(first.points, second.points);
        });
        return connections;
    }

    private List<LineString> mergeConnectedLineStrings(Geometry geometry) {
        List<LineString> parts = new ArrayList<>();
        collectLineStrings(geometry, parts);
        if (parts.size() < 2) return parts;

        LineMerger merger = new LineMerger();
        merger.add(parts);
        List<LineString> merged = new ArrayList<>();
        for (Object line : merger.getMergedLineStrings()) {
            merged.add((LineString) line);
        }
        return merged;
    }

    private Polygon createConnectionPolygon(PlotObject plot) {
        List<Point2D.Double> shellPoints = plot.getBoundaryPoints();
        if (shellPoints.size() < 3) return null;
        try {
            LinearRing shell = GEOMETRY_FACTORY.createLinearRing(
                toClosedCoordinates(shellPoints));
            List<LinearRing> validHoles = new ArrayList<>();
            for (List<Point2D.Double> holePoints :
                    plot.getHoleBoundaryPoints()) {
                if (holePoints.size() < 3) continue;
                validHoles.add(GEOMETRY_FACTORY.createLinearRing(
                    toClosedCoordinates(holePoints)));
            }
            Polygon polygon = GEOMETRY_FACTORY.createPolygon(
                shell, validHoles.toArray(new LinearRing[0]));
            return polygon.isEmpty() || !polygon.isValid() ? null : polygon;
        } catch (IllegalArgumentException exception) {
            return null;
        }
    }

    private void collectLineStrings(
            Geometry geometry, List<LineString> lines) {
        if (geometry == null || geometry.isEmpty()) return;
        if (geometry instanceof LineString) {
            lines.add((LineString) geometry);
            return;
        }
        if (!(geometry instanceof GeometryCollection)) return;
        for (int i = 0; i < geometry.getNumGeometries(); i++) {
            collectLineStrings(geometry.getGeometryN(i), lines);
        }
    }

    private List<IntPoint> normalizeConnectionPoints(
            Coordinate[] coordinates) {
        List<IntPoint> points = new ArrayList<>(coordinates.length);
        for (Coordinate coordinate : coordinates) {
            IntPoint point = new IntPoint(
                (int) Math.round(coordinate.x - offsetX),
                (int) Math.round(coordinate.y - offsetY));
            if (points.isEmpty()
                    || !points.get(points.size() - 1).equals(point)) {
                points.add(point);
            }
        }
        if (points.size() < 2) return points;

        if (points.size() > 2
                && points.get(0).equals(points.get(points.size() - 1))) {
            return canonicalizeClosedConnection(points);
        }

        int endpointComparison =
            points.get(0).compareTo(points.get(points.size() - 1));
        if (endpointComparison > 0
                || (endpointComparison == 0
                    && compareForwardToReverse(points) > 0)) {
            reverse(points);
        }
        return points;
    }

    private List<IntPoint> canonicalizeClosedConnection(
            List<IntPoint> closedPoints) {
        int ringSize = closedPoints.size() - 1;
        int bestStart = 0;
        int bestDirection = 1;
        for (int start = 0; start < ringSize; start++) {
            if (closedPoints.get(start).compareTo(
                    closedPoints.get(bestStart)) > 0) {
                continue;
            }
            for (int direction : new int[]{1, -1}) {
                int firstComparison = closedPoints.get(start).compareTo(
                    closedPoints.get(bestStart));
                if (firstComparison < 0
                        || (firstComparison == 0
                            && compareCyclicPointSequences(
                                closedPoints,
                                ringSize,
                                start,
                                direction,
                                bestStart,
                                bestDirection) < 0)) {
                    bestStart = start;
                    bestDirection = direction;
                }
            }
        }

        List<IntPoint> canonical = new ArrayList<>(ringSize + 1);
        for (int offset = 0; offset < ringSize; offset++) {
            canonical.add(closedPoints.get(
                cyclicIndex(bestStart + bestDirection * offset, ringSize)));
        }
        canonical.add(canonical.get(0));
        return canonical;
    }

    private int compareCyclicPointSequences(
            List<IntPoint> points,
            int ringSize,
            int firstStart,
            int firstDirection,
            int secondStart,
            int secondDirection) {
        for (int offset = 0; offset < ringSize; offset++) {
            IntPoint first = points.get(cyclicIndex(
                firstStart + firstDirection * offset, ringSize));
            IntPoint second = points.get(cyclicIndex(
                secondStart + secondDirection * offset, ringSize));
            int compared = first.compareTo(second);
            if (compared != 0) return compared;
        }
        return 0;
    }

    private int cyclicIndex(int index, int size) {
        int normalized = index % size;
        return normalized < 0 ? normalized + size : normalized;
    }

    private boolean hasAtLeastTwoDistinctPoints(
            List<IntPoint> points) {
        if (points.size() < 2) return false;
        IntPoint first = points.get(0);
        for (int i = 1; i < points.size(); i++) {
            if (!first.equals(points.get(i))) return true;
        }
        return false;
    }

    private int compareForwardToReverse(List<IntPoint> points) {
        for (int i = 0; i < points.size(); i++) {
            int compared =
                points.get(i).compareTo(points.get(points.size() - 1 - i));
            if (compared != 0) return compared;
        }
        return 0;
    }

    private int comparePointLists(
            List<IntPoint> first, List<IntPoint> second) {
        int length = Math.min(first.size(), second.size());
        for (int i = 0; i < length; i++) {
            int compared = first.get(i).compareTo(second.get(i));
            if (compared != 0) return compared;
        }
        return Integer.compare(first.size(), second.size());
    }

    private void reverse(List<IntPoint> points) {
        for (int left = 0, right = points.size() - 1;
                left < right;
                left++, right--) {
            IntPoint temporary = points.get(left);
            points.set(left, points.get(right));
            points.set(right, temporary);
        }
    }

    private static final class ProvinceConnection {
        private final int provinceId;
        private final int withProvinceId;
        private final List<IntPoint> points;

        private ProvinceConnection(
                int provinceId,
                int withProvinceId,
                List<IntPoint> points) {
            this.provinceId = provinceId;
            this.withProvinceId = withProvinceId;
            this.points = points;
        }
    }

    private static final class IntPoint implements Comparable<IntPoint> {
        private final int x;
        private final int y;

        private IntPoint(int x, int y) {
            this.x = x;
            this.y = y;
        }

        @Override
        public int compareTo(IntPoint other) {
            int compared = Integer.compare(x, other.x);
            return compared != 0 ? compared : Integer.compare(y, other.y);
        }

        @Override
        public boolean equals(Object other) {
            if (this == other) return true;
            if (!(other instanceof IntPoint)) return false;
            IntPoint point = (IntPoint) other;
            return x == point.x && y == point.y;
        }

        @Override
        public int hashCode() {
            return 31 * x + y;
        }
    }

    private BufferedImage renderProvincePreview(
            PlotManager plotManager, int width, int height) {
        BufferedImage image =
            new BufferedImage(width, height, BufferedImage.TYPE_INT_RGB);
        Graphics2D g2d = image.createGraphics();
        try {
            g2d.setColor(new Color(18, 42, 66));
            g2d.fillRect(0, 0, width, height);
            g2d.setRenderingHint(
                RenderingHints.KEY_ANTIALIASING,
                RenderingHints.VALUE_ANTIALIAS_ON);
            g2d.scale((double) width / imageWidth, (double) height / imageHeight);
            drawProvincesOnImage(g2d, plotManager);
        } finally {
            g2d.dispose();
        }
        return image;
    }
}
