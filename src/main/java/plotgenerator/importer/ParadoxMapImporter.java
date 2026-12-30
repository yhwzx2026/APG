package plotgenerator.importer;

import java.awt.geom.Point2D;
import java.awt.image.BufferedImage;
import java.awt.image.DataBufferInt;
import java.awt.image.SinglePixelPackedSampleModel;
import java.io.File;
import java.io.IOException;
import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.BitSet;
import java.util.Comparator;
import java.util.HashMap;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;

import javax.imageio.ImageIO;

import org.locationtech.jts.geom.Coordinate;
import org.locationtech.jts.geom.Envelope;
import org.locationtech.jts.geom.Geometry;
import org.locationtech.jts.geom.GeometryCollection;
import org.locationtech.jts.geom.GeometryFactory;
import org.locationtech.jts.geom.LinearRing;
import org.locationtech.jts.geom.Polygon;
import org.locationtech.jts.geom.LineString;
import org.locationtech.jts.index.strtree.STRtree;
import org.locationtech.jts.operation.union.UnaryUnionOp;
import org.locationtech.jts.triangulate.polygon.PolygonTriangulator;

import plotgenerator.core.PlotObject;
import plotgenerator.core.PlotType;
import plotgenerator.importer.definition.AbstractGameDefinitionStrategy;
import plotgenerator.importer.definition.CrusaderKings3DefinitionStrategy;
import plotgenerator.importer.definition.DefinitionState;
import plotgenerator.importer.definition.Eu4DefinitionStrategy;
import plotgenerator.importer.definition.Eu5DefinitionStrategy;
import plotgenerator.importer.definition.Hoi4DefinitionStrategy;
import plotgenerator.importer.definition.ImperatorDefinitionStrategy;
import plotgenerator.importer.definition.Victoria3DefinitionStrategy;
import plotgenerator.util.CoverageGapFiller;
import plotgenerator.util.TopologyPreservingCoverageSimplifier;

public class ParadoxMapImporter {

    public enum HoleHandling {
        DECOMPOSE_TO_SINGLE_RINGS,
        PRESERVE_HOLE_RINGS
    }

    private static final int[] DX4 = {1, 0, -1, 0};
    private static final int[] DY4 = {0, 1, 0, -1};
    private static final int EDGE_RIGHT = 0;
    private static final int EDGE_DOWN = 1;
    private static final int EDGE_LEFT = 2;
    private static final int EDGE_UP = 3;
    private static final int RGB_MASK = 0x00FFFFFF;
    private static final int RGB_COLOR_SPACE_SIZE = 1 << 24;
    private static final int UNKNOWN_COLOR_FLAG = 0x80000000;
    private static final int REPAIRED_COLOR_FLAG = 0x40000000;
    private static final int REGION_ID_FLAG = 0xC0000000;
    private static final int REGION_ID_MASK = 0x3FFFFFFF;
    private static final int[] EDGE_DX = {1, 0, -1, 0};
    private static final int[] EDGE_DY = {0, 1, 0, -1};
    private static final double GEOMETRY_EPSILON = 1.0e-7;
    private static final GeometryFactory GEOMETRY_FACTORY = new GeometryFactory();

    private static final int BIN_SIZE = 16;
    private static final int BINS = 256 / BIN_SIZE + 1;

    /** 定义加载阶段的全部状态由各游戏策略类写入，矢量化阶段只读。 */
    private final DefinitionState definitions = new DefinitionState();

    private BufferedImage provinceImage;
    private boolean reuseProvinceImagePixelBuffer;
    private int imageWidth;
    private int imageHeight;
    private double simplificationTolerance;
    private int minProvinceSize;
    private double boundarySmoothness = 0.9; // 共享边界线网简化容差（像素）
    /** 是否让转换后的地块 ID 沿用源 definition.csv 的数字省份编号。 */
    private boolean preserveProvinceIds;
    private int preservedIdCount;
    private int reallocatedIdCount;
    private HoleHandling holeHandling =
        HoleHandling.DECOMPOSE_TO_SINGLE_RINGS;
    private ProgressCallback progressCallback;
    
    public interface ProgressCallback {
        void onProgress(int current, int total, String message);
    }
    
    public ParadoxMapImporter() {
        this.simplificationTolerance = 0.5;  // Lower tolerance for higher resolution
        this.minProvinceSize = 1;  // Lower threshold to capture all regions
    }

    /**
     * EU4格式加载definition.csv。颜色表交给 {@link Eu4DefinitionStrategy}，
     * 阈值沿用调用方之前的设置（与重构前行为一致）。
     */
    public void loadDefinition(File definitionFile) throws IOException {
        Eu4DefinitionStrategy.INSTANCE.load(definitions, definitionFile);
    }

    public void loadDefinition(
            File definitionFile, File mapDataDirectory) throws IOException {
        Eu4DefinitionStrategy.INSTANCE.load(
            definitions, definitionFile, mapDataDirectory);
    }

    /** HOI4格式加载definition.csv */
    public void loadHOI4Definition(File definitionFile) throws IOException {
        Hoi4DefinitionStrategy.INSTANCE.load(definitions, definitionFile);
    }

    public void loadHOI4Definition(
            File definitionFile, File mapDataDirectory) throws IOException {
        Hoi4DefinitionStrategy.INSTANCE.load(
            definitions, definitionFile, mapDataDirectory);
    }

    /** EU5格式：从named_locations和可选地图元数据加载location定义。 */
    public void loadEU5Definitions(
            File namedLocationsFile,
            File defaultMapFile,
            File locationTemplatesFile) throws IOException {
        Eu5DefinitionStrategy.INSTANCE.load(
            definitions, namedLocationsFile, defaultMapFile,
            locationTemplatesFile);
    }

    /** Imperator format: numeric definition.csv plus default.map sea/lake groups. */
    public void loadImperatorDefinitions(
            File definitionFile,
            File defaultMapFile) throws IOException {
        ImperatorDefinitionStrategy.INSTANCE.load(
            definitions, definitionFile, defaultMapFile);
    }

    /**
     * Victoria 3 format: province_terrains colors plus default.map and states.
     */
    public void loadVictoria3Definitions(
            File provinceTerrainsFile,
            File defaultMapFile,
            File stateRegionsDirectory) throws IOException {
        Victoria3DefinitionStrategy.INSTANCE.load(
            definitions, provinceTerrainsFile, defaultMapFile,
            stateRegionsDirectory);
    }

    /**
     * Crusader Kings III format: numeric definitions plus default.map
     * sea, lake, river and impassable-mountain groups.
     */
    public void loadCrusaderKings3Definitions(
            File definitionFile,
            File defaultMapFile) throws IOException {
        CrusaderKings3DefinitionStrategy.INSTANCE.load(
            definitions, definitionFile, defaultMapFile);
    }

    public void loadCrusaderKings3ProvinceNamesFromYML(File ymlSource)
            throws IOException {
        CrusaderKings3DefinitionStrategy.INSTANCE.loadProvinceNamesFromYml(
            definitions, ymlSource);
    }

    public void loadVictoria3StateNamesFromYML(File ymlSource)
            throws IOException {
        Victoria3DefinitionStrategy.INSTANCE.loadStateNamesFromYml(
            definitions, ymlSource);
    }

    /**
     * EU5格式：加载按location key描述的跨海及特殊邻接。
     */
    public void loadEU5Adjacencies(File adjacenciesFile) throws IOException {
        Eu5DefinitionStrategy.INSTANCE.loadAdjacencies(
            definitions, adjacenciesFile);
    }

    /**
     * Imperator format: load numeric province-id special adjacencies.
     */
    public void loadImperatorAdjacencies(File adjacenciesFile)
            throws IOException {
        ImperatorDefinitionStrategy.INSTANCE.loadAdjacencies(
            definitions, adjacenciesFile);
    }

    public void loadCrusaderKings3Adjacencies(File adjacenciesFile)
            throws IOException {
        CrusaderKings3DefinitionStrategy.INSTANCE.loadAdjacencies(
            definitions, adjacenciesFile);
    }

    public void loadVictoria3Adjacencies(File adjacenciesFile)
            throws IOException {
        Victoria3DefinitionStrategy.INSTANCE.loadAdjacencies(
            definitions, adjacenciesFile);
    }

    /**
     * EU5图片兜底模式。没有00_default.txt时，按locations.png中的唯一RGB
     * 自动生成稳定的内部location定义。
     */
    public void useEU5ImageColorsAsDefinitions() {
        Eu5DefinitionStrategy.INSTANCE.useImageColorsAsDefinitions(definitions);
    }

    /** 黑线手绘导入路径：直接按已知的唯一颜色生成内部定义。 */
    void useImageColorsAsDefinitions(int[] colors) {
        definitions.useImageColorsAsDefinitions(colors);
    }

    /** Load HOI4 VICTORY_POINTS names from one YML file or a directory tree. */
    public void loadVictoryPointsFromYML(File ymlSource) throws IOException {
        Hoi4DefinitionStrategy.INSTANCE.loadVictoryPointsFromYml(
            definitions, ymlSource);
    }

    /**
     * Load Imperator PROV{id} localized names from one YML file or directory.
     * Base keys take priority over suffixed culture/religion variants.
     */
    public void loadImperatorProvinceNamesFromYML(File ymlSource)
            throws IOException {
        ImperatorDefinitionStrategy.INSTANCE.loadProvinceNamesFromYml(
            definitions, ymlSource);
    }

    /**
     * Load EU5 localized location names. Most land location keys use the
     * localization form {@code location_key_province}, while map definitions
     * use {@code location_key}.
     */
    public void loadEU5ProvinceNamesFromYML(File ymlSource)
            throws IOException {
        Eu5DefinitionStrategy.INSTANCE.loadLocationNamesFromYml(
            definitions, ymlSource);
    }

    public void loadProvinceImage(File imageFile) throws IOException {
        BufferedImage image = ImageIO.read(imageFile);
        if (image == null) {
            throw new IOException("无法读取图片文件: " + imageFile.getPath());
        }
        loadProvinceImage(image);
    }

    public void loadProvinceImage(BufferedImage image) {
        if (image == null) {
            throw new IllegalArgumentException("province image is null");
        }
        this.provinceImage = image;
        this.reuseProvinceImagePixelBuffer = false;
        this.imageWidth = image.getWidth();
        this.imageHeight = image.getHeight();
    }

    void loadProvinceImageForInPlaceConversion(
            BufferedImage image) {
        loadProvinceImage(image);
        this.reuseProvinceImagePixelBuffer = true;
    }
    
    public void setProgressCallback(ProgressCallback callback) {
        this.progressCallback = callback;
    }
    
    private void reportProgress(int current, int total, String message) {
        if (progressCallback != null) {
            progressCallback.onProgress(current, total, message);
        }
    }
    
    public List<PlotObject> extractProvinces() {
        if (provinceImage == null) {
            throw new IllegalStateException("请先调用loadProvinceImage加载图片");
        }

        Map<Integer, ProvinceDefinition> colorToProvince =
            definitions.getColorToProvince();

        int width = imageWidth;
        int height = imageHeight;
        long totalPixelCount = (long) width * height;
        if (totalPixelCount > Integer.MAX_VALUE) {
            throw new IllegalArgumentException(
                "图片像素数超过当前导入器上限: " + width + "x" + height);
        }
        int totalPixels = (int) totalPixelCount;
        
        reportProgress(0, 100, "正在读取像素数据...");

        System.out.println("[P社转换] 图片尺寸: " + width + "x" + height + ", 总像素: " + totalPixels);
        System.out.println("[P社转换] 已加载地块定义数: " + colorToProvince.size());

        int[] remapped =
            takeReusableProvinceImagePixels(totalPixels);
        if (remapped == null) {
            remapped = new int[totalPixels];
        }
        int[] rowPixels = new int[width];
        int[] knownColors;
        Map<Integer, Integer> exactLookup;
        int[] colorBuckets;
        int exactMatchCount = 0;
        BitSet unknownColors = null;
        int progressRowInterval = Math.max(1, height / 20);

        if (colorToProvince.isEmpty()) {
            reportProgress(5, 100, "正在枚举图片中的EU5地块颜色...");
            Map<Integer, Integer> rgbCounts = new HashMap<>();
            for (int y = 0; y < height; y++) {
                provinceImage.getRGB(0, y, width, 1, rowPixels, 0, width);
                int offset = y * width;
                for (int x = 0; x < width; x++) {
                    int rgb = rowPixels[x] & RGB_MASK;
                    remapped[offset + x] = rgb;
                    rgbCounts.put(rgb, rgbCounts.getOrDefault(rgb, 0) + 1);
                }
                if (y % progressRowInterval == 0) {
                    reportProgress(
                        5 + (int) (10.0 * y / height),
                        100,
                        "正在枚举颜色 " + y + "/" + height + " 行");
                }
            }

            int uniqueColorCount = rgbCounts.size();
            knownColors = new int[uniqueColorCount];
            colorBuckets = new int[uniqueColorCount];
            int colorIndex = 0;
            for (Integer rgb : rgbCounts.keySet()) {
                knownColors[colorIndex++] = rgb;
            }
            Arrays.sort(knownColors);
            exactLookup = new HashMap<>(uniqueColorCount * 2);
            for (colorIndex = 0; colorIndex < knownColors.length;
                    colorIndex++) {
                int rgb = knownColors[colorIndex];
                colorBuckets[colorIndex] = rgbCounts.get(rgb);
                exactLookup.put(rgb, colorIndex + 1);
            }
            exactMatchCount = totalPixels;
            if (definitions.isGenerateDefinitionsFromImage()
                    || colorToProvince.isEmpty()) {
                definitions.registerGeneratedDefinitions(knownColors);
                colorToProvince = definitions.getColorToProvince();
            }
        } else {
            reportProgress(5, 100, "正在构建24位RGB颜色索引...");
            knownColors = new int[colorToProvince.size()];
            int colorIndex = 0;
            for (ProvinceDefinition definition : colorToProvince.values()) {
                knownColors[colorIndex++] = definition.getRGB();
            }
            exactLookup = new HashMap<>(knownColors.length * 2);
            for (int i = 0; i < knownColors.length; i++) {
                exactLookup.put(knownColors[i], i + 1);
            }
            colorBuckets = new int[knownColors.length];
            unknownColors = new BitSet(RGB_COLOR_SPACE_SIZE);

            reportProgress(10, 100, "正在匹配像素到地块颜色...");
            for (int y = 0; y < height; y++) {
                provinceImage.getRGB(0, y, width, 1, rowPixels, 0, width);
                int offset = y * width;
                for (int x = 0; x < width; x++) {
                    int rgb = rowPixels[x] & RGB_MASK;
                    Integer mappedValue = exactLookup.get(rgb);
                    int mappedIndex =
                        mappedValue == null ? -1 : mappedValue.intValue() - 1;
                    if (mappedIndex >= 0) {
                        remapped[offset + x] = rgb;
                        colorBuckets[mappedIndex]++;
                        exactMatchCount++;
                    } else {
                        remapped[offset + x] = UNKNOWN_COLOR_FLAG | rgb;
                        unknownColors.set(rgb);
                    }
                }
                if (y % progressRowInterval == 0) {
                    reportProgress(
                        10 + (int) (10.0 * y / height),
                        100,
                        "正在匹配像素 " + y + "/" + height + " 行");
                }
            }
        }

        provinceImage.flush();
        provinceImage = null;
        rowPixels = null;

        StringBuilder sampleColors = new StringBuilder("[P社转换] 前10个像素RGB: ");
        for (int i = 0; i < Math.min(10, totalPixels); i++) {
            if (i > 0) sampleColors.append(' ');
            sampleColors.append(String.format("#%06X", originalRgb(remapped[i])));
        }
        System.out.println(sampleColors);

        System.out.println("[P社转换] 已知颜色数: " + knownColors.length);
        if (knownColors.length > 0) {
            StringBuilder sb = new StringBuilder("[P社转换] 前5个已知颜色: ");
            for (int i = 0; i < Math.min(5, knownColors.length); i++) {
                if (i > 0) sb.append(" ");
                sb.append(String.format("#%06X", knownColors[i]));
            }
            System.out.println(sb.toString());
        }

        int thresholdSq =
            definitions.getColorMatchThreshold()
                * definitions.getColorMatchThreshold() * 3;
        int neighborhoodRepairCount = 0;
        int cubeMatchCount = 0;
        int unmatchedCount = totalPixels - exactMatchCount;
        int noMatchCount = unmatchedCount;
        int progressInterval = totalPixels / 10;

        if (definitions.isStrictColorDefinitions() && unmatchedCount > 0) {
            throw new IllegalStateException(
                "色块图中有 " + unmatchedCount
                    + " 个像素（" + unknownColors.cardinality()
                    + " 种颜色）未在"
                    + definitions.getStrictDefinitionDescription()
                    + "中定义。示例: "
                    + formatColorSample(unknownColors, 12));
        }

        // Second pass: repair isolated malformed pixels from exact colors in the
        // original four-neighborhood. A strict majority leaves 2-2 borders unresolved.
        if (unmatchedCount > 0) {
            reportProgress(20, 100, "正在按相邻省份修复异常颜色...");
            for (int i = 0; i < totalPixels; i++) {
                if (isResolvedColor(remapped[i])) continue;

                int x = i % width;
                int y = i / width;
                int leftIdx = x > 0
                    ? originalExactColorIndex(remapped[i - 1], exactLookup) : -1;
                int rightIdx = x + 1 < width
                    ? originalExactColorIndex(remapped[i + 1], exactLookup) : -1;
                int upIdx = y > 0
                    ? originalExactColorIndex(remapped[i - width], exactLookup) : -1;
                int downIdx = y + 1 < height
                    ? originalExactColorIndex(remapped[i + width], exactLookup) : -1;
                int majorityIdx =
                    findStrictNeighborMajority(leftIdx, rightIdx, upIdx, downIdx);
                if (majorityIdx >= 0) {
                    remapped[i] = REPAIRED_COLOR_FLAG | knownColors[majorityIdx];
                    colorBuckets[majorityIdx]++;
                    neighborhoodRepairCount++;
                }

                if (progressInterval > 0 && i % progressInterval == 0) {
                    int pct = 20 + (int)(5.0 * i / totalPixels);
                    reportProgress(pct, 100, "正在修复异常颜色 " + (i / 1000) + "K/" + (totalPixels / 1000) + "K");
                }
            }
            unmatchedCount -= neighborhoodRepairCount;
        }

        // Third pass: use the configured RGB tolerance only when topology context
        // cannot identify a unique surrounding province.
        Map<Integer, List<int[]>> colorCube = null;
        noMatchCount = unmatchedCount;
        if (unmatchedCount > 0) {
            colorCube = buildColorCube(knownColors);
            noMatchCount = 0;
            reportProgress(25, 100, "正在容差匹配剩余颜色...");
            for (int i = 0; i < totalPixels; i++) {
                if (isResolvedColor(remapped[i])) continue;

                int nearestIdx = findNearestInCube(
                    originalRgb(remapped[i]), colorCube, thresholdSq);
                if (nearestIdx >= 0) {
                    remapped[i] = knownColors[nearestIdx];
                    colorBuckets[nearestIdx]++;
                    cubeMatchCount++;
                } else {
                    noMatchCount++;
                }

                if (progressInterval > 0 && i % progressInterval == 0) {
                    int pct = 25 + (int)(5.0 * i / totalPixels);
                    reportProgress(pct, 100, "正在容差匹配 " + (i / 1000) + "K/" + (totalPixels / 1000) + "K");
                }
            }
        }
        
        System.out.println("[P社转换] 颜色匹配: 精确=" + exactMatchCount
            + ", 邻域修复=" + neighborhoodRepairCount
            + ", 立方体=" + cubeMatchCount + ", 无匹配=" + noMatchCount);
        
        // If too many pixels have no match, try without threshold (force nearest color)
        if (noMatchCount > totalPixels / 2 && knownColors.length > 0) {
            System.out.println("[P社转换] 警告: 超过半数像素无匹配，尝试无阈值强制匹配...");
            for (int i = 0; i < totalPixels; i++) {
                if (isResolvedColor(remapped[i])) continue;
                int rgb = originalRgb(remapped[i]);
                int nearestIdx = findNearestInCube(rgb, colorCube, Integer.MAX_VALUE);
                if (nearestIdx >= 0) {
                    remapped[i] = knownColors[nearestIdx];
                    colorBuckets[nearestIdx]++;
                }
            }
        }

        if (neighborhoodRepairCount > 0) {
            for (int i = 0; i < totalPixels; i++) {
                if (isResolvedColor(remapped[i])) {
                    remapped[i] &= RGB_MASK;
                }
            }
        }

        unknownColors = null;
        colorCube = null;
        
        reportProgress(30, 100, "正在过滤有效省份...");
        
        boolean[] validColorIndexes = new boolean[knownColors.length];
        int validColorCount = 0;
        for (int i = 0; i < knownColors.length; i++) {
            if (colorBuckets[i] >= minProvinceSize) {
                validColorIndexes[i] = true;
                validColorCount++;
            }
        }
        System.out.println("[P社转换] 有效颜色数(像素>=" + minProvinceSize + "): " + validColorCount + "/" + knownColors.length);
        colorBuckets = null;
        
        reportProgress(35, 100, "正在扫描连通区域...");
        
        /*
         * Reuse the remapped pixel array for connected-component labels.
         * At 16384x8192 a second int[totalPixels] costs another 512 MiB and
         * can exhaust the default JVM before boundary extraction begins.
         */
        int[] regionMap = remapped;
        
        int nextRegionId = 0;
        List<Integer> regionColor = new ArrayList<>();
        List<Integer> regionSize = new ArrayList<>();
        
        int[] queueBuf = new int[Math.min(totalPixels, 1 << 20)];
        
        for (int i = 0; i < totalPixels; i++) {
            if (isRegionId(regionMap[i])) continue;
            if (!isValidMappedColor(
                    regionMap[i], exactLookup, validColorIndexes)) continue;
            
            int color = regionMap[i];
            int size = 0;
            int head = 0, tail = 0;
            queueBuf[tail++] = i;
            regionMap[i] = encodeRegionId(nextRegionId);
            
            while (head < tail) {
                int ci = queueBuf[head++];
                size++;
                
                int cx = ci % width;
                int cy = ci / width;
                
                for (int d = 0; d < 4; d++) {
                    int nx = cx + DX4[d];
                    int ny = cy + DY4[d];
                    if (nx < 0 || nx >= width || ny < 0 || ny >= height) continue;
                    int ni = ny * width + nx;
                    if (isRegionId(regionMap[ni])) continue;
                    if (regionMap[ni] != color) continue;
                    regionMap[ni] = encodeRegionId(nextRegionId);
                    if (tail == queueBuf.length) {
                        int newLength = Math.min(
                            totalPixels, Math.max(queueBuf.length + 1, queueBuf.length << 1));
                        queueBuf = Arrays.copyOf(queueBuf, newLength);
                    }
                    queueBuf[tail++] = ni;
                }
            }
            
            regionColor.add(color);
            regionSize.add(size);
            nextRegionId++;
        }
        
        queueBuf = null;
        remapped = null;
        exactLookup = null;
        validColorIndexes = null;
        
        int totalRegions = nextRegionId;
        
        System.out.println("[P社转换] 连通区域数: " + totalRegions);
        
        reportProgress(50, 100, "正在提取全局边界边（共享边机制）...");

        // === Phase 1: 全局边提取 ===
        // 每条单位边编码为 (起点网格顶点ID << 2) | 方向，避免为每条边创建 long[6]。
        // 每条物理边只扫描一次；相邻双方各保存一个方向相反的编码边。
        LongEdgeList[] regionEdges = new LongEdgeList[totalRegions];
        LongPairSet geometricAdjacency = new LongPairSet();
        int edgeCount = 0;
        int vertexStride = width + 1;

        // 纵向网格线。左侧区域沿边向下，右侧区域沿边向上。
        for (int y = 0; y < height; y++) {
            int rowOffset = y * width;
            for (int x = 0; x <= width; x++) {
                int leftRegion = x > 0
                    ? decodeRegionId(regionMap[rowOffset + x - 1]) : -1;
                int rightRegion = x < width
                    ? decodeRegionId(regionMap[rowOffset + x]) : -1;
                if (leftRegion == rightRegion) continue;

                boolean leftIncluded = isIncludedRegion(leftRegion, regionSize);
                boolean rightIncluded = isIncludedRegion(rightRegion, regionSize);
                if (leftIncluded && rightIncluded) {
                    geometricAdjacency.add(leftRegion, rightRegion);
                }
                boolean added = false;
                if (leftIncluded) {
                    addRegionEdge(regionEdges, leftRegion, x, y, EDGE_DOWN, vertexStride);
                    added = true;
                }
                if (rightIncluded) {
                    addRegionEdge(regionEdges, rightRegion, x, y + 1, EDGE_UP, vertexStride);
                    added = true;
                }
                if (added) edgeCount++;
            }
        }

        // 横向网格线。上侧区域沿边向左，下侧区域沿边向右。
        for (int y = 0; y <= height; y++) {
            int topOffset = (y - 1) * width;
            int bottomOffset = y * width;
            for (int x = 0; x < width; x++) {
                int topRegion = y > 0
                    ? decodeRegionId(regionMap[topOffset + x]) : -1;
                int bottomRegion = y < height
                    ? decodeRegionId(regionMap[bottomOffset + x]) : -1;
                if (topRegion == bottomRegion) continue;

                boolean topIncluded = isIncludedRegion(topRegion, regionSize);
                boolean bottomIncluded = isIncludedRegion(bottomRegion, regionSize);
                if (topIncluded && bottomIncluded) {
                    geometricAdjacency.add(topRegion, bottomRegion);
                }
                boolean added = false;
                if (topIncluded) {
                    addRegionEdge(regionEdges, topRegion, x + 1, y, EDGE_LEFT, vertexStride);
                    added = true;
                }
                if (bottomIncluded) {
                    addRegionEdge(regionEdges, bottomRegion, x, y, EDGE_RIGHT, vertexStride);
                    added = true;
                }
                if (added) edgeCount++;
            }
        }

        regionMap = null;

        int regionsWithEdges = 0;
        for (LongEdgeList edges : regionEdges) {
            if (edges != null && !edges.isEmpty()) regionsWithEdges++;
        }
        System.out.println("[P社转换] 全局边数: " + edgeCount
            + ", 有边区域数: " + regionsWithEdges);

        // === Phase 2: 逐区域轮廓追踪 ===
        // 借鉴OpenGS MapTool按掩码独立处理每个区域的思路：
        // 对每个区域，从其边集合用方块边界追踪直接提取闭合外轮廓，
        // 再由Phase 2b对所有共享边界统一简化。

        // 2a. 逐区域追踪全部闭环。外环和洞环都必须进入共享线网，
        // 否则包围内部省份的区域会丢洞并覆盖内部省份。
        reportProgress(55, 100, "正在追踪区域轮廓...");
        List<List<Point2D.Double>> allRings = new ArrayList<>();
        List<int[]> ringMeta = new ArrayList<>(); // [rid, rgb, isShell]
        int tracedRegionCount = 0;
        int holeCount = 0;

        for (int rid = 0; rid < totalRegions; rid++) {
            if (regionSize.get(rid) < minProvinceSize) continue;
            LongEdgeList edges = regionEdges[rid];
            if (edges == null || edges.isEmpty()) continue;

            List<List<Point2D.Double>> contours = traceRings(edges, vertexStride);
            regionEdges[rid] = null;
            if (contours.isEmpty()) continue;

            int shellIndex = largestRingIndex(contours);
            for (int ringIndex = 0; ringIndex < contours.size(); ringIndex++) {
                List<Point2D.Double> contour = contours.get(ringIndex);
                if (contour.size() < 3) continue;
                allRings.add(contour);
                ringMeta.add(new int[]{
                    rid,
                    regionColor.get(rid),
                    ringIndex == shellIndex ? 1 : 0
                });
                if (ringIndex != shellIndex) holeCount++;
            }
            tracedRegionCount++;

            if (rid % 500 == 0) {
                reportProgress(55 + (int)(20.0 * rid / totalRegions), 100,
                    "正在追踪区域轮廓 " + rid + "/" + totalRegions);
            }
        }
        System.out.println("[P社转换] 轮廓追踪: 区域=" + tracedRegionCount + "/" + totalRegions
            + ", 闭环=" + allRings.size() + ", 洞=" + holeCount);
        regionEdges = null;
        knownColors = null;

        int totalBefore = 0;
        for (List<Point2D.Double> ring : allRings) totalBefore += ring.size();
        System.out.println("[P社转换] 原始总顶点数: " + totalBefore);

        // 2b. 将所有原始单位边构造成唯一共享边界线网，整网简化后再回填各地块。
        // 洞环也在同一线网中，因此它和内部省份外环引用同一条简化链。
        double tolerance = Math.max(0.0, boundarySmoothness);
        reportProgress(80, 100, "正在简化共享边界线网(tol=" + tolerance + "px)...");
        TopologyPreservingCoverageSimplifier.Result topologyResult =
            TopologyPreservingCoverageSimplifier.simplify(allRings, tolerance);
        allRings = topologyResult.getPolygons();

        System.out.println("[P社转换] 覆盖拓扑简化:"
            + " 单位边=" + topologyResult.getEdgeCount()
            + ", 边界链=" + topologyResult.getChainCount()
            + ", 共享链=" + topologyResult.getSharedChainCount()
            + ", 固定拓扑节点=" + topologyResult.getJunctionCount());
        System.out.println("[P社转换] 顶点数: "
            + topologyResult.getVerticesBefore() + " → " + topologyResult.getVerticesAfter()
            + " (保留率=" + String.format("%.1f%%",
                topologyResult.getRetentionRatio() * 100.0) + ", tol=" + tolerance + "px)");

        int totalAfter = 0;
        for (List<Point2D.Double> ring : allRings) totalAfter += ring.size();
        System.out.println("[P社转换] 简化后总顶点数: " + totalAfter);

        // 2c. P社模式沿用无洞单环拆分；线描模式保留真实洞环，避免人工切线成为可见边界。
        List<List<Point2D.Double>> allPolygons = new ArrayList<>();
        List<List<List<Point2D.Double>>> allPolygonHoles =
            new ArrayList<>();
        List<int[]> polyMeta = new ArrayList<>(); // [rid, rgb]
        int regionWithHolesCount = 0;
        int decomposedHoleCount = 0;
        int decomposedPieceCount = 0;
        boolean preserveHoleRings =
            holeHandling == HoleHandling.PRESERVE_HOLE_RINGS;
        for (int ringIndex = 0; ringIndex < allRings.size();) {
            int rid = ringMeta.get(ringIndex)[0];
            int rgb = ringMeta.get(ringIndex)[1];
            List<Point2D.Double> shell = null;
            List<List<Point2D.Double>> holes = new ArrayList<>();

            int groupEnd = ringIndex;
            while (groupEnd < allRings.size() && ringMeta.get(groupEnd)[0] == rid) {
                if (ringMeta.get(groupEnd)[2] == 1) {
                    shell = allRings.get(groupEnd);
                } else {
                    holes.add(allRings.get(groupEnd));
                }
                groupEnd++;
            }

            if (shell != null && shell.size() >= 3) {
                if (!holes.isEmpty()) {
                    regionWithHolesCount++;
                    decomposedHoleCount += holes.size();
                }
                if (preserveHoleRings) {
                    allPolygons.add(shell);
                    allPolygonHoles.add(holes);
                    polyMeta.add(new int[]{rid, rgb});
                } else {
                    List<List<Point2D.Double>> pieces =
                        decomposeHoles(shell, holes);
                    if (pieces.isEmpty()) {
                        throw new IllegalStateException(
                            "Province decomposition produced no pieces: region=" + rid);
                    }
                    for (List<Point2D.Double> piece : pieces) {
                        allPolygons.add(piece);
                        allPolygonHoles.add(new ArrayList<>());
                        polyMeta.add(new int[]{rid, rgb});
                    }
                    if (!holes.isEmpty()) {
                        decomposedPieceCount += pieces.size();
                    }
                }
            }
            ringIndex = groupEnd;
        }
        allRings = null;
        ringMeta = null;
        if (preserveHoleRings) {
            System.out.println("[P社转换] 洞环处理: 保留模式, 带洞区域="
                + regionWithHolesCount
                + ", 保留洞环=" + decomposedHoleCount
                + ", 总地块=" + allPolygons.size());
            reportProgress(90, 100, "正在验证带洞拓扑地块...");
        } else {
            System.out.println("[P社转换] 洞环拆分: 带洞区域=" + regionWithHolesCount
                + ", 已消除洞环=" + decomposedHoleCount
                + ", 拆分片段=" + decomposedPieceCount
                + ", 总地块=" + allPolygons.size());
            reportProgress(90, 100, "正在验证无洞单环地块...");
        }

        // 2d. 覆盖缝隙修复：排除极小区域（minProvinceSize）或共享边界简化后，
        // 三叉/多叉接头处可能残留 1–4px² 的空洞；把面积不超过阈值的缝隙
        // 并入共享边界最长的相邻地块，保证整张图无缝覆盖。
        int gapFilled = fillCoverageGaps(allPolygons, allPolygonHoles);
        if (gapFilled > 0) {
            System.out.println("[P社转换] 已自动修复 " + gapFilled
                + " 个地块交界处缝隙");
        }

        // === Phase 4: 创建 PlotObject ===
        reportProgress(92, 100, "正在创建地块对象...");
        List<PlotObject> plots = new ArrayList<>();
        Map<Integer, List<PlotObject>> plotsByRegion = new LinkedHashMap<>();
        // 地块 ID：默认从 0 连续编号；勾选「保持原地块ID」后改用源 definition.csv
        // 里的数字省份编号（同省多块时最大的一块保留原编号，其余顺延分配新编号）。
        int polygonCount = allPolygons.size();
        int[] polygonIds = new int[polygonCount];
        if (preserveProvinceIds) {
            assignPreservedIds(allPolygons, polyMeta, colorToProvince, polygonIds);
        } else {
            preservedIdCount = 0;
            reallocatedIdCount = 0;
            for (int i = 0; i < polygonCount; i++) {
                polygonIds[i] = i;
            }
        }
        for (int i = 0; i < allPolygons.size(); i++) {
            int rid = polyMeta.get(i)[0];
            int rgb = polyMeta.get(i)[1];
            ProvinceDefinition def = colorToProvince.get(rgb);
            List<Point2D.Double> boundaryPoints = allPolygons.get(i);

            PlotObject plot = new PlotObject();
            plot.setId(polygonIds[i]);
            plot.setName(def != null ? def.getName() : "Province_" + (rid + 1));
            plot.setBoundaryPoints(boundaryPoints);
            plot.setHoleBoundaryPoints(allPolygonHoles.get(i));
            plot.setColorRGB(rgb);
            plot.setType(inferPlotType(rgb, def));
            plot.setProperty("sourceRegionId", rid);
            if (def != null) {
                plot.setProperty("provinceId", def.getProvinceId());
                plot.setProperty("provinceType", def.getProvinceType());
                plot.setProperty("terrainType", def.getTerrainType());
                plot.setProperty("sourceTerrainType", def.getSourceTerrainType());
                plot.setProperty("continentName", def.getContinentName());
                plot.setProperty("regionName", def.getRegionName());
                plot.setProperty("definitionKey", def.getDefinitionKey());
                plot.setProperty("sourceStateId", def.getSourceStateId());
                plot.setProperty("sourceStateKey", def.getSourceStateKey());
                plot.setProperty("impassable", def.isImpassable());
            } else {
                plot.setProperty("provinceId", rid + 1);
                plot.setProperty("provinceType", "");
                plot.setProperty("terrainType", "");
                plot.setProperty("sourceTerrainType", "");
                plot.setProperty("continentName", "");
                plot.setProperty("regionName", "");
                plot.setProperty("definitionKey", "");
                plot.setProperty("sourceStateId", -1);
                plot.setProperty("sourceStateKey", "");
                plot.setProperty("impassable", false);
            }
            plots.add(plot);
            plotsByRegion
                .computeIfAbsent(rid, key -> new ArrayList<>())
                .add(plot);
        }

        for (Map.Entry<Integer, List<PlotObject>> entry :
                plotsByRegion.entrySet()) {
            List<PlotObject> pieces = entry.getValue();
            for (int pieceIndex = 0; pieceIndex < pieces.size(); pieceIndex++) {
                PlotObject piece = pieces.get(pieceIndex);
                piece.setProperty("provincePieceIndex", pieceIndex);
                piece.setProperty("provincePieceCount", pieces.size());
            }
        }

        Map<Integer, List<Integer>> componentRegionsByProvince =
            new LinkedHashMap<>();
        for (Map.Entry<Integer, List<PlotObject>> entry :
                plotsByRegion.entrySet()) {
            PlotObject plot = entry.getValue().get(0);
            Object provinceId = plot.getProperty("provinceId");
            if (provinceId instanceof Integer) {
                componentRegionsByProvince
                    .computeIfAbsent(
                        (Integer) provinceId,
                        key -> new ArrayList<>())
                    .add(entry.getKey());
            }
        }
        int disconnectedProvinceCount = 0;
        int disconnectedComponentCount = 0;
        for (Map.Entry<Integer, List<Integer>> entry :
                componentRegionsByProvince.entrySet()) {
            List<Integer> componentRegions = entry.getValue();
            for (int componentIndex = 0;
                    componentIndex < componentRegions.size();
                    componentIndex++) {
                for (PlotObject piece :
                        plotsByRegion.get(componentRegions.get(componentIndex))) {
                    piece.setProperty(
                        "provinceComponentIndex", componentIndex);
                    piece.setProperty(
                        "provinceComponentCount", componentRegions.size());
                }
            }
            if (componentRegions.size() > 1) {
                disconnectedProvinceCount++;
                disconnectedComponentCount += componentRegions.size();
            }
        }
        if (disconnectedProvinceCount > 0) {
            System.out.println(
                "[P社转换] 同色非连通地块: source provinces="
                    + disconnectedProvinceCount + ", independent plots="
                    + disconnectedComponentCount);
        }

        int geometricAdjacencyCount =
            applyGeometricAdjacencies(plotsByRegion, geometricAdjacency);
        applySpecialAdjacencies(plots);

        System.out.println("[P社转换] 多边形生成统计:");
        System.out.println("[P社转换]   成功生成: " + plots.size());
        System.out.println(
            "[P社转换]   几何邻接: " + geometricAdjacencyCount
                + ", 特殊邻接: " + definitions.getSpecialAdjacencyCount()
                + " (模式="
                + (definitions.getSpecialAdjacencyMode().isEmpty()
                    ? "none"
                    : definitions.getSpecialAdjacencyMode())
                + ", 海路=" + definitions.getSpecialSeaAdjacencyCount()
                + ", 跳过=" + definitions.getSpecialSkippedAdjacencyCount()
                + ")");

        reportProgress(100, 100, "完成");

        return plots;
    }

    /**
     * 「保持原地块 ID」模式下为每个多边形分配 ID。
     *
     * <p>规则：</p>
     * <ul>
     *   <li>源省份编号（{@link ProvinceDefinition#getProvinceId()}，纯数字）直接
     *       作为地块 ID；</li>
     *   <li>同一编号对应多个多边形（带洞拆分、同省多块）时，面积最大的一块
     *       保留原编号，其余块从「所有保留编号的最大值 + 1」开始顺延分配；</li>
     *   <li>定义缺失或编号为负的多边形同样顺延分配，保证 ID 唯一且不与保留编号冲突。</li>
     * </ul>
     */
    private void assignPreservedIds(
            List<List<Point2D.Double>> polygons,
            List<int[]> polyMeta,
            Map<Integer, ProvinceDefinition> colorToProvince,
            int[] outIds) {
        int count = polygons.size();
        int[] sourceIds = new int[count];
        Map<Integer, Integer> mainIndexBySourceId = new HashMap<>();
        Set<Integer> reservedIds = new HashSet<>();
        for (int i = 0; i < count; i++) {
            ProvinceDefinition def = colorToProvince.get(polyMeta.get(i)[1]);
            int sourceId = def == null ? -1 : def.getProvinceId();
            sourceIds[i] = sourceId;
            if (sourceId < 0) {
                continue;
            }
            reservedIds.add(Integer.valueOf(sourceId));
            Integer current = mainIndexBySourceId.get(Integer.valueOf(sourceId));
            if (current == null
                    || Math.abs(signedArea(polygons.get(i)))
                        > Math.abs(signedArea(polygons.get(current.intValue())))) {
                mainIndexBySourceId.put(Integer.valueOf(sourceId), Integer.valueOf(i));
            }
        }
        long nextCandidate = 1L;
        for (Integer reserved : reservedIds) {
            nextCandidate = Math.max(nextCandidate,
                (long) reserved.intValue() + 1L);
        }
        Set<Integer> usedIds = new HashSet<>();
        int preserved = 0;
        int reallocated = 0;
        for (int i = 0; i < count; i++) {
            int sourceId = sourceIds[i];
            Integer main = sourceId < 0
                ? null : mainIndexBySourceId.get(Integer.valueOf(sourceId));
            if (main != null && main.intValue() == i
                    && usedIds.add(Integer.valueOf(sourceId))) {
                outIds[i] = sourceId;
                preserved++;
                continue;
            }
            int allocated = allocatePlotId(usedIds, nextCandidate);
            nextCandidate = (long) allocated + 1L;
            outIds[i] = allocated;
            reallocated++;
        }
        preservedIdCount = preserved;
        reallocatedIdCount = reallocated;
        System.out.println("[P社转换] 保持原地块ID: 保留 " + preserved
            + " 个，重分配 " + reallocated
            + " 个（源编号缺失/重复或同省多块）");
    }

    /** 从 {@code start} 起找一个未被占用的正整数地块 ID（极端情况下允许回退到 0）。 */
    private static int allocatePlotId(Set<Integer> usedIds, long start) {
        long candidate = Math.max(1L, start);
        while (candidate <= Integer.MAX_VALUE) {
            int id = (int) candidate;
            if (usedIds.add(Integer.valueOf(id))) {
                return id;
            }
            candidate++;
        }
        if (usedIds.add(Integer.valueOf(0))) {
            return 0;
        }
        throw new IllegalStateException("无法为地块分配唯一 ID：正整数编号已耗尽");
    }

    /**
     * 从一个连通区域的有向边中追踪全部闭环。外环和每个洞环共用同一组used标记，
     * 每条单位边只消费一次；degree>2的网格顶点继续按最左转规则保持环配对稳定。
     */
    private List<List<Point2D.Double>> traceRings(LongEdgeList edges, int vertexStride) {
        List<List<Point2D.Double>> rings = new ArrayList<>();
        if (edges.isEmpty()) return rings;
        edges.sort();

        boolean[] used = new boolean[edges.size()];
        int usedCount = 0;
        for (int firstEdgeIndex = 0; firstEdgeIndex < edges.size(); firstEdgeIndex++) {
            if (used[firstEdgeIndex]) continue;

            long firstEdge = edges.get(firstEdgeIndex);
            long startVertex = firstEdge >>> 2;
            long currentVertex = startVertex;
            int currentEdgeIndex = firstEdgeIndex;
            List<Point2D.Double> ring =
                new ArrayList<>(Math.min(edges.size() - usedCount, 4096));
            boolean closed = false;

            for (int iter = 0; iter < edges.size(); iter++) {
                if (used[currentEdgeIndex]) break;

                long currentEdge = edges.get(currentEdgeIndex);
                long edgeStart = currentEdge >>> 2;
                if (edgeStart != currentVertex) {
                    throw new IllegalStateException("区域轮廓边未首尾相接");
                }

                ring.add(new Point2D.Double(
                    edgeStart % vertexStride, edgeStart / vertexStride));
                used[currentEdgeIndex] = true;
                usedCount++;

                int incomingDirection = (int) (currentEdge & 3L);
                currentVertex = edgeEndVertex(currentEdge, vertexStride);
                if (currentVertex == startVertex) {
                    closed = true;
                    break;
                }

                int bestEdgeIndex = -1;
                double bestScore = Double.MAX_VALUE;
                int candidateStart = edges.lowerBound(currentVertex << 2);
                int candidateEnd = edges.lowerBound((currentVertex + 1) << 2);
                for (int edgeIndex = candidateStart; edgeIndex < candidateEnd; edgeIndex++) {
                    if (used[edgeIndex]) continue;
                    int outgoingDirection = (int) (edges.get(edgeIndex) & 3L);
                    double score = turnScore(
                        EDGE_DX[incomingDirection],
                        EDGE_DY[incomingDirection],
                        EDGE_DX[outgoingDirection],
                        EDGE_DY[outgoingDirection]);
                    if (score < bestScore) {
                        bestScore = score;
                        bestEdgeIndex = edgeIndex;
                    }
                }
                if (bestEdgeIndex < 0) break;
                currentEdgeIndex = bestEdgeIndex;
            }

            if (!closed) {
                throw new IllegalStateException(
                    "区域轮廓未闭合: startVertex=" + startVertex
                        + ", 已追踪顶点=" + ring.size());
            }
            if (ring.size() >= 3 && Math.abs(signedArea(ring)) > GEOMETRY_EPSILON) {
                rings.add(ring);
            }
        }

        if (usedCount != edges.size()) {
            throw new IllegalStateException(
                "区域轮廓追踪未消费全部边: " + usedCount + "/" + edges.size());
        }
        return rings;
    }

    private int largestRingIndex(List<List<Point2D.Double>> rings) {
        int largestIndex = -1;
        double largestArea = -1.0;
        for (int i = 0; i < rings.size(); i++) {
            double area = Math.abs(signedArea(rings.get(i)));
            if (area > largestArea) {
                largestArea = area;
                largestIndex = i;
            }
        }
        if (largestIndex < 0) {
            throw new IllegalStateException("区域没有可用的外轮廓");
        }
        return largestIndex;
    }

    /**
     * AoH3地块只能保存单环。沿洞内部的纵线或横线切开Polygon，递归消除洞；
     * 新增切口是同一坐标上的直线，原始共享边界不会被重新栅格化。
     */
    /**
     * 修复地块覆盖中的细小缝隙。像素级追踪得到的覆盖本身是无缝的，
     * 但被 minProvinceSize 排除的极小区域，以及共享边界简化后的接头，
     * 都可能在多块交界处留下小孔；这里把它们并入相邻地块。
     */
    private int fillCoverageGaps(
            List<List<Point2D.Double>> polygons,
            List<List<List<Point2D.Double>>> holes) {
        if (polygons == null || polygons.isEmpty()) return 0;
        List<Polygon> jtsPolygons = new ArrayList<>(polygons.size());
        List<Integer> sourceIndexes = new ArrayList<>(polygons.size());
        for (int i = 0; i < polygons.size(); i++) {
            Polygon polygon = buildPolygon(polygons.get(i), holes.get(i));
            if (polygon == null) continue;
            jtsPolygons.add(polygon);
            sourceIndexes.add(i);
        }
        if (jtsPolygons.isEmpty()) return 0;
        CoverageGapFiller.Result result = CoverageGapFiller.fill(
            jtsPolygons, CoverageGapFiller.DEFAULT_MAX_GAP_AREA);
        if (result.getFilledHoles() == 0) return 0;
        List<Polygon> filled = result.getPolygons();
        for (int i = 0; i < filled.size(); i++) {
            Polygon polygon = filled.get(i);
            if (polygon == jtsPolygons.get(i)) continue;
            int target = sourceIndexes.get(i);
            polygons.set(target, toPointList(polygon.getExteriorRing()));
            List<List<Point2D.Double>> newHoles = new ArrayList<>();
            for (int h = 0; h < polygon.getNumInteriorRing(); h++) {
                newHoles.add(toPointList(polygon.getInteriorRingN(h)));
            }
            holes.set(target, newHoles);
        }
        return result.getFilledHoles();
    }

    private Polygon buildPolygon(
            List<Point2D.Double> shell,
            List<List<Point2D.Double>> holes) {
        if (shell == null || shell.size() < 3) return null;
        try {
            LinearRing shellRing = toLinearRing(shell);
            List<LinearRing> holeRings = new ArrayList<>();
            if (holes != null) {
                for (List<Point2D.Double> hole : holes) {
                    if (hole != null && hole.size() >= 3) {
                        holeRings.add(toLinearRing(hole));
                    }
                }
            }
            Polygon polygon = GEOMETRY_FACTORY.createPolygon(
                shellRing, holeRings.toArray(new LinearRing[0]));
            if (polygon.isEmpty()) return null;
            if (!polygon.isValid()) {
                Geometry repaired = polygon.buffer(0);
                return repaired instanceof Polygon && !repaired.isEmpty()
                    ? (Polygon) repaired : null;
            }
            return polygon;
        } catch (IllegalArgumentException exception) {
            return null;
        }
    }

    private List<List<Point2D.Double>> decomposeHoles(
            List<Point2D.Double> shell,
            List<List<Point2D.Double>> holes) {
        List<List<Point2D.Double>> result = new ArrayList<>();
        if (holes.isEmpty()) {
            result.add(shell);
            return result;
        }

        LinearRing[] holeRings = new LinearRing[holes.size()];
        for (int i = 0; i < holes.size(); i++) {
            holeRings[i] = toLinearRing(holes.get(i));
        }
        Polygon source = GEOMETRY_FACTORY.createPolygon(toLinearRing(shell), holeRings);
        if (!source.isValid()) {
            throw new IllegalStateException("简化后的带洞区域无效，无法无损拆分");
        }

        double areaTolerance =
            Math.max(GEOMETRY_EPSILON, source.getArea() * 1.0e-9);

        List<Polygon> pieces = new ArrayList<>();
        ArrayDeque<Polygon> pending = new ArrayDeque<>();
        pending.add(source);
        while (!pending.isEmpty()) {
            Polygon polygon = pending.removeFirst();
            if (polygon.getNumInteriorRing() == 0) {
                pieces.add(polygon);
                continue;
            }

            LinearRing holeRing = GEOMETRY_FACTORY.createLinearRing(
                polygon.getInteriorRingN(0).getCoordinates());
            Coordinate cutPoint =
                GEOMETRY_FACTORY.createPolygon(holeRing).getInteriorPoint().getCoordinate();

            List<Polygon> split = splitPolygonHoles(polygon, cutPoint.x, true);
            if (split == null) {
                split = splitPolygonHoles(polygon, cutPoint.y, false);
            }
            if (split == null) {
                split = splitPolygonHolesAtSafeCoordinate(
                    polygon, holeRing, cutPoint);
            }
            if (split == null) {
                triangulateFallback(polygon, pieces);
            } else {
                pending.addAll(split);
            }
        }

        double pieceArea = 0.0;
        for (Polygon piece : pieces) {
            pieceArea += piece.getArea();
            List<Point2D.Double> points = toPointList(piece.getExteriorRing());
            if (points.size() >= 3) result.add(points);
        }
        if (Math.abs(pieceArea - source.getArea()) > areaTolerance) {
            throw new IllegalStateException(
                "洞拆分面积不守恒: source=" + source.getArea() + ", pieces=" + pieceArea);
        }
        Geometry pieceUnion = UnaryUnionOp.union(pieces);
        double overlapArea = pieceArea - pieceUnion.getArea();
        double mismatchArea = source.symDifference(pieceUnion).getArea();
        if (overlapArea > areaTolerance || mismatchArea > areaTolerance) {
            throw new IllegalStateException(
                "洞拆分拓扑不守恒: source=" + source.getArea()
                    + ", pieces=" + pieceArea
                    + ", union=" + pieceUnion.getArea()
                    + ", overlap=" + overlapArea
                    + ", mismatch=" + mismatchArea
                    + ", envelope=" + source.getEnvelopeInternal());
        }
        return result;
    }

    private List<Polygon> splitPolygonHoles(
            Polygon polygon, double cutCoordinate, boolean vertical) {
        try {
            Envelope envelope = polygon.getEnvelopeInternal();
            double span = Math.max(envelope.getWidth(), envelope.getHeight());
            double margin = Math.max(1.0, span + 1.0);
            double minX = envelope.getMinX() - margin;
            double maxX = envelope.getMaxX() + margin;
            double minY = envelope.getMinY() - margin;
            double maxY = envelope.getMaxY() + margin;

            Polygon firstClip;
            Polygon secondClip;
            if (vertical) {
                if (cutCoordinate <= envelope.getMinX()
                        || cutCoordinate >= envelope.getMaxX()) {
                    return null;
                }
                firstClip = createClipRectangle(minX, cutCoordinate, minY, maxY);
                secondClip = createClipRectangle(cutCoordinate, maxX, minY, maxY);
            } else {
                if (cutCoordinate <= envelope.getMinY()
                        || cutCoordinate >= envelope.getMaxY()) {
                    return null;
                }
                firstClip = createClipRectangle(minX, maxX, minY, cutCoordinate);
                secondClip = createClipRectangle(minX, maxX, cutCoordinate, maxY);
            }

            Geometry firstGeometry = polygon.intersection(firstClip);
            Geometry secondGeometry = polygon.intersection(secondClip);
            List<Polygon> pieces = new ArrayList<>();
            collectPolygons(firstGeometry, pieces);
            collectPolygons(secondGeometry, pieces);
            if (pieces.isEmpty()) return null;

            double area = 0.0;
            int holeCount = 0;
            for (Polygon piece : pieces) {
                if (!piece.isValid() || piece.getArea() <= GEOMETRY_EPSILON) return null;
                area += piece.getArea();
                holeCount += piece.getNumInteriorRing();
            }
            double areaTolerance =
                Math.max(GEOMETRY_EPSILON, polygon.getArea() * 1.0e-9);
            if (Math.abs(area - polygon.getArea()) > areaTolerance
                    || holeCount >= polygon.getNumInteriorRing()) {
                return null;
            }
            return pieces;
        } catch (RuntimeException ex) {
            return null;
        }
    }

    private List<Polygon> splitPolygonHolesAtSafeCoordinate(
            Polygon polygon, LinearRing targetHole, Coordinate preferredPoint) {
        Envelope holeEnvelope = targetHole.getEnvelopeInternal();
        List<Double> xCandidates = cutCoordinatesBetweenVertices(
            polygon, holeEnvelope.getMinX(), holeEnvelope.getMaxX(),
            preferredPoint.x, true);
        List<Double> yCandidates = cutCoordinatesBetweenVertices(
            polygon, holeEnvelope.getMinY(), holeEnvelope.getMaxY(),
            preferredPoint.y, false);

        int candidateCount = Math.max(xCandidates.size(), yCandidates.size());
        for (int i = 0; i < candidateCount; i++) {
            if (i < xCandidates.size()) {
                List<Polygon> split =
                    splitPolygonHoles(polygon, xCandidates.get(i), true);
                if (split != null) {
                    return split;
                }
            }
            if (i < yCandidates.size()) {
                List<Polygon> split =
                    splitPolygonHoles(polygon, yCandidates.get(i), false);
                if (split != null) {
                    return split;
                }
            }
        }
        return null;
    }

    private List<Double> cutCoordinatesBetweenVertices(
            Polygon polygon,
            double holeMinimum,
            double holeMaximum,
            double preferred,
            boolean xAxis) {
        List<Double> vertexCoordinates = new ArrayList<>();
        for (Coordinate coordinate : polygon.getCoordinates()) {
            double value = xAxis ? coordinate.x : coordinate.y;
            if (Double.isFinite(value)) {
                vertexCoordinates.add(value);
            }
        }
        vertexCoordinates.sort(Double::compare);

        List<Double> candidates = new ArrayList<>();
        Double previous = null;
        for (double coordinate : vertexCoordinates) {
            if (previous == null) {
                previous = coordinate;
                continue;
            }
            if (coordinate - previous <= GEOMETRY_EPSILON) {
                continue;
            }
            double intervalMinimum = Math.max(previous, holeMinimum);
            double intervalMaximum = Math.min(coordinate, holeMaximum);
            if (intervalMaximum - intervalMinimum > GEOMETRY_EPSILON) {
                candidates.add(
                    intervalMinimum + (intervalMaximum - intervalMinimum) * 0.5);
            }
            previous = coordinate;
        }
        candidates.sort(
            Comparator.comparingDouble(value -> Math.abs(value - preferred)));
        return candidates;
    }

    private Polygon createClipRectangle(
            double minX, double maxX, double minY, double maxY) {
        return (Polygon) GEOMETRY_FACTORY.toGeometry(
            new Envelope(minX, maxX, minY, maxY));
    }

    private void triangulateFallback(Polygon polygon, List<Polygon> output) {
        List<Polygon> triangles = new ArrayList<>();
        try {
            collectPolygons(PolygonTriangulator.triangulate(polygon), triangles);
        } catch (RuntimeException ex) {
            throw new IllegalStateException(
                "Unable to decompose polygon holes after axis-cut retries:"
                    + " holes=" + polygon.getNumInteriorRing()
                    + ", area=" + polygon.getArea()
                    + ", envelope=" + polygon.getEnvelopeInternal(),
                ex);
        }

        List<Polygon> usableTriangles = new ArrayList<>(triangles.size());
        double area = 0.0;
        for (int triangleIndex = 0; triangleIndex < triangles.size(); triangleIndex++) {
            Polygon triangle = triangles.get(triangleIndex);
            if (!triangle.isValid() || triangle.getNumInteriorRing() != 0) {
                throw new IllegalStateException(
                    "带洞区域三角剖分产生无效地块: index=" + triangleIndex
                        + "/" + triangles.size()
                        + ", valid=" + triangle.isValid()
                        + ", holes=" + triangle.getNumInteriorRing()
                        + ", area=" + triangle.getArea()
                        + ", triangle=" + triangle
                        + ", sourceArea=" + polygon.getArea()
                        + ", sourceHoles=" + polygon.getNumInteriorRing()
                        + ", sourceEnvelope=" + polygon.getEnvelopeInternal());
            }
            double triangleArea = triangle.getArea();
            if (triangleArea <= GEOMETRY_EPSILON) {
                continue;
            }
            usableTriangles.add(triangle);
            area += triangleArea;
        }
        double areaTolerance =
            Math.max(GEOMETRY_EPSILON, polygon.getArea() * 1.0e-9);
        if (usableTriangles.isEmpty()
                || Math.abs(area - polygon.getArea()) > areaTolerance) {
            throw new IllegalStateException(
                "带洞区域三角剖分面积不守恒: source="
                    + polygon.getArea() + ", triangles=" + area);
        }
        output.addAll(usableTriangles);
    }

    private void collectPolygons(Geometry geometry, List<Polygon> output) {
        if (geometry == null || geometry.isEmpty()) return;
        if (geometry instanceof Polygon) {
            output.add((Polygon) geometry);
            return;
        }
        if (!(geometry instanceof GeometryCollection)) return;
        for (int i = 0; i < geometry.getNumGeometries(); i++) {
            collectPolygons(geometry.getGeometryN(i), output);
        }
    }

    private LinearRing toLinearRing(List<Point2D.Double> points) {
        if (points.size() < 3) {
            throw new IllegalArgumentException("轮廓至少需要3个顶点");
        }
        Point2D.Double first = points.get(0);
        Point2D.Double last = points.get(points.size() - 1);
        boolean alreadyClosed =
            Math.abs(first.x - last.x) <= GEOMETRY_EPSILON
                && Math.abs(first.y - last.y) <= GEOMETRY_EPSILON;
        Coordinate[] coordinates =
            new Coordinate[points.size() + (alreadyClosed ? 0 : 1)];
        for (int i = 0; i < points.size(); i++) {
            Point2D.Double point = points.get(i);
            coordinates[i] = new Coordinate(point.x, point.y);
        }
        if (!alreadyClosed) {
            coordinates[coordinates.length - 1] = new Coordinate(first.x, first.y);
        }
        return GEOMETRY_FACTORY.createLinearRing(coordinates);
    }

    private List<Point2D.Double> toPointList(Geometry ring) {
        Coordinate[] coordinates = ring.getCoordinates();
        int pointCount = coordinates.length;
        if (pointCount > 1 && coordinates[0].equals2D(coordinates[pointCount - 1])) {
            pointCount--;
        }
        List<Point2D.Double> points = new ArrayList<>(pointCount);
        for (int i = 0; i < pointCount; i++) {
            points.add(new Point2D.Double(coordinates[i].x, coordinates[i].y));
        }
        return points;
    }

    private double signedArea(List<Point2D.Double> points) {
        double area = 0.0;
        for (int i = 0; i < points.size(); i++) {
            Point2D.Double first = points.get(i);
            Point2D.Double second = points.get((i + 1) % points.size());
            area += first.x * second.y - second.x * first.y;
        }
        return area / 2.0;
    }


    private int applyGeometricAdjacencies(
            Map<Integer, List<PlotObject>> plotsByRegion,
            LongPairSet regionPairs) {
        Map<Integer, List<PieceGeometry>> geometryByRegion = new HashMap<>();
        for (Map.Entry<Integer, List<PlotObject>> entry :
                plotsByRegion.entrySet()) {
            List<PieceGeometry> geometries =
                new ArrayList<>(entry.getValue().size());
            for (PlotObject plot : entry.getValue()) {
                List<List<Point2D.Double>> holes =
                    plot.getHoleBoundaryPoints();
                LinearRing[] holeRings = new LinearRing[holes.size()];
                for (int i = 0; i < holes.size(); i++) {
                    holeRings[i] = toLinearRing(holes.get(i));
                }
                Polygon polygon = GEOMETRY_FACTORY.createPolygon(
                    toLinearRing(plot.getBoundaryPoints()), holeRings);
                if (!polygon.isValid()) {
                    throw new IllegalStateException(
                        "Province geometry is invalid: plot=" + plot.getId());
                }
                geometries.add(new PieceGeometry(plot, polygon));
            }
            geometryByRegion.put(entry.getKey(), geometries);
        }

        int applied = 0;
        for (List<PieceGeometry> regionPieces : geometryByRegion.values()) {
            applied += connectSharedBoundaryPieces(
                regionPieces, regionPieces, true);
        }
        for (long pair : regionPairs.toArray()) {
            int firstRegion = (int) (pair >>> 32);
            int secondRegion = (int) pair;
            List<PieceGeometry> firstPieces = geometryByRegion.get(firstRegion);
            List<PieceGeometry> secondPieces = geometryByRegion.get(secondRegion);
            if (firstPieces == null || secondPieces == null) continue;
            applied += connectSharedBoundaryPieces(
                firstPieces, secondPieces, false);
        }
        return applied;
    }

    private int connectSharedBoundaryPieces(
            List<PieceGeometry> firstPieces,
            List<PieceGeometry> secondPieces,
            boolean sameRegion) {
        if (firstPieces.isEmpty() || secondPieces.isEmpty()) return 0;

        STRtree index = new STRtree();
        for (PieceGeometry piece : secondPieces) {
            index.insert(piece.envelope, piece);
        }
        index.build();

        int applied = 0;
        for (PieceGeometry first : firstPieces) {
            for (Object candidate : index.query(first.envelope)) {
                PieceGeometry second = (PieceGeometry) candidate;
                if (first.plot.getId() == second.plot.getId()
                        || (sameRegion
                            && first.plot.getId() > second.plot.getId())) {
                    continue;
                }
                if (first.boundary.intersection(second.boundary).getLength()
                        <= GEOMETRY_EPSILON) {
                    continue;
                }
                if (first.plot.getNeighbors().contains(second.plot.getId())) {
                    continue;
                }
                first.plot.addNeighbor(second.plot.getId());
                second.plot.addNeighbor(first.plot.getId());
                applied++;
            }
        }
        return applied;
    }

    private void applySpecialAdjacencies(List<PlotObject> plots) {
        definitions.resetAdjacencyCounters();
        List<EU5AdjacencyLoader.Adjacency> specialAdjacencies =
            definitions.getSpecialAdjacencies();
        if (specialAdjacencies.isEmpty()) return;
        String specialAdjacencyMode = definitions.getSpecialAdjacencyMode();

        Map<String, List<PlotObject>> plotsByKey = new HashMap<>();
        for (PlotObject plot : plots) {
            Object keyValue = plot.getProperty("definitionKey");
            if (keyValue == null) continue;
            String key = AbstractGameDefinitionStrategy.normalizeAdjacencyKey(
                String.valueOf(keyValue));
            plotsByKey.computeIfAbsent(key, ignored -> new ArrayList<>()).add(plot);
        }

        Set<Long> appliedPairs = new HashSet<>();
        for (EU5AdjacencyLoader.Adjacency adjacency : specialAdjacencies) {
            if (!adjacency.isTraversable()) {
                definitions.incrementSpecialSkippedAdjacencyCount();
                continue;
            }

            PlotObject from = resolveAdjacencyEndpoint(
                plotsByKey.get(AbstractGameDefinitionStrategy.normalizeAdjacencyKey(adjacency.getFrom())),
                adjacency.getStartX(),
                adjacency.getStartY());
            PlotObject to = resolveAdjacencyEndpoint(
                plotsByKey.get(AbstractGameDefinitionStrategy.normalizeAdjacencyKey(adjacency.getTo())),
                adjacency.getStopX(),
                adjacency.getStopY());
            if (from == null || to == null || from.getId() == to.getId()) {
                definitions.incrementSpecialSkippedAdjacencyCount();
                System.err.println(
                    "[" + specialAdjacencyMode
                        + "] 跳过无法定位的adjacencies.csv记录，第"
                        + adjacency.getLineNumber() + "行: "
                        + adjacency.getFrom() + " -> " + adjacency.getTo());
                continue;
            }

            int first = Math.min(from.getId(), to.getId());
            int second = Math.max(from.getId(), to.getId());
            long pair = ((long) first << 32) | (second & 0xFFFFFFFFL);
            if (!appliedPairs.add(pair)) {
                definitions.incrementSpecialSkippedAdjacencyCount();
                continue;
            }

            from.addNeighbor(to.getId());
            to.addNeighbor(from.getId());
            incrementIntegerProperty(from, "specialAdjacencyCount");
            incrementIntegerProperty(to, "specialAdjacencyCount");
            String propertyPrefix;
            if ("EU5".equalsIgnoreCase(specialAdjacencyMode)) {
                propertyPrefix = "eu5";
            } else if ("Victoria 3".equalsIgnoreCase(
                    specialAdjacencyMode)) {
                propertyPrefix = "victoria3";
            } else if ("CK3".equalsIgnoreCase(
                    specialAdjacencyMode)) {
                propertyPrefix = "ck3";
            } else {
                propertyPrefix = "imperator";
            }
            incrementIntegerProperty(
                from, propertyPrefix + "SpecialAdjacencyCount");
            incrementIntegerProperty(
                to, propertyPrefix + "SpecialAdjacencyCount");
            if (adjacency.isSea()) {
                incrementIntegerProperty(from, "specialSeaAdjacencyCount");
                incrementIntegerProperty(to, "specialSeaAdjacencyCount");
                incrementIntegerProperty(
                    from, propertyPrefix + "SeaAdjacencyCount");
                incrementIntegerProperty(
                    to, propertyPrefix + "SeaAdjacencyCount");
                definitions.incrementSpecialSeaAdjacencyCount();
            }
            definitions.incrementSpecialAdjacencyCount();
        }
    }

    private PlotObject resolveAdjacencyEndpoint(
            List<PlotObject> candidates,
            Double x,
            Double y) {
        if (candidates == null || candidates.isEmpty()) return null;
        if (candidates.size() == 1) return candidates.get(0);

        if (x != null && y != null) {
            Point2D.Double sourcePoint = new Point2D.Double(x, y);
            for (PlotObject candidate : candidates) {
                if (candidate.contains(sourcePoint)) return candidate;
            }

            PlotObject nearest = null;
            double bestDistance = Double.POSITIVE_INFINITY;
            for (PlotObject candidate : candidates) {
                Point2D.Double center = candidate.getCenter();
                if (center == null) continue;
                double distance = center.distanceSq(sourcePoint);
                if (distance < bestDistance) {
                    bestDistance = distance;
                    nearest = candidate;
                }
            }
            if (nearest != null) return nearest;
        }

        PlotObject largest = candidates.get(0);
        for (int i = 1; i < candidates.size(); i++) {
            if (candidates.get(i).getArea() > largest.getArea()) {
                largest = candidates.get(i);
            }
        }
        return largest;
    }

    private static void incrementIntegerProperty(PlotObject plot, String key) {
        Object current = plot.getProperty(key);
        int value = current instanceof Number ? ((Number) current).intValue() : 0;
        plot.setProperty(key, value + 1);
    }

    private boolean isIncludedRegion(int regionId, List<Integer> regionSize) {
        return regionId >= 0 && regionSize.get(regionId) >= minProvinceSize;
    }

    private static void addRegionEdge(
            LongEdgeList[] regionEdges,
            int regionId,
            int startX,
            int startY,
            int direction,
            int vertexStride) {
        LongEdgeList edges = regionEdges[regionId];
        if (edges == null) {
            edges = new LongEdgeList();
            regionEdges[regionId] = edges;
        }
        long startVertex = (long) startY * vertexStride + startX;
        edges.add((startVertex << 2) | direction);
    }

    private static long edgeEndVertex(long edge, int vertexStride) {
        long startVertex = edge >>> 2;
        switch ((int) (edge & 3L)) {
            case EDGE_RIGHT:
                return startVertex + 1;
            case EDGE_DOWN:
                return startVertex + vertexStride;
            case EDGE_LEFT:
                return startVertex - 1;
            case EDGE_UP:
                return startVertex - vertexStride;
            default:
                throw new IllegalArgumentException("未知边方向");
        }
    }

    /**
     * 转向评分（屏幕坐标系，y向下）。
     * 边方向leftRegion=rid（区域在左侧）= 逆时针追踪。
     * 逆时针追踪选最左转：左转(1) < 直行(2) < 右转(3) < 掉头(4)。
     */
    private double turnScore(double inDx, double inDy, double outDx, double outDy) {
        double cross = inDx * outDy - inDy * outDx; // >0=右转(顺时针), <0=左转(逆时针)
        double dot = inDx * outDx + inDy * outDy;
        if (cross < -0.5) return 1; // 左转90度（最优先，保持逆时针）
        if (dot > 0.5) return 2;    // 直行
        if (cross > 0.5) return 3;  // 右转90度
        return 4;                    // 掉头（最后选）
    }

    private static final class LongEdgeList {
        private long[] values = new long[16];
        private int size;

        private void add(long value) {
            if (size == values.length) {
                values = Arrays.copyOf(values, values.length << 1);
            }
            values[size++] = value;
        }

        private long get(int index) {
            return values[index];
        }

        private int size() {
            return size;
        }

        private boolean isEmpty() {
            return size == 0;
        }

        private void sort() {
            Arrays.sort(values, 0, size);
        }

        private int lowerBound(long value) {
            int low = 0;
            int high = size;
            while (low < high) {
                int middle = (low + high) >>> 1;
                if (values[middle] < value) {
                    low = middle + 1;
                } else {
                    high = middle;
                }
            }
            return low;
        }
    }

    private static final class LongPairSet {
        private long[] table = new long[1024];
        private int size;

        private void add(int first, int second) {
            if (first == second || first < 0 || second < 0) return;
            int min = Math.min(first, second);
            int max = Math.max(first, second);
            long value = ((long) min << 32) | (max & 0xFFFFFFFFL);
            if ((size + 1) * 10 >= table.length * 7) {
                resize();
            }
            insert(value, table);
        }

        private void insert(long value, long[] target) {
            int mask = target.length - 1;
            int index = mix(value) & mask;
            while (target[index] != 0L) {
                if (target[index] == value) return;
                index = (index + 1) & mask;
            }
            target[index] = value;
            size++;
        }

        private void resize() {
            long[] previous = table;
            table = new long[previous.length << 1];
            int previousSize = size;
            size = 0;
            for (long value : previous) {
                if (value != 0L) insert(value, table);
            }
            if (size != previousSize) {
                throw new IllegalStateException("邻接集合扩容失败");
            }
        }

        private long[] toArray() {
            long[] result = new long[size];
            int index = 0;
            for (long value : table) {
                if (value != 0L) result[index++] = value;
            }
            return result;
        }

        private static int mix(long value) {
            value ^= value >>> 33;
            value *= 0xff51afd7ed558ccdl;
            value ^= value >>> 33;
            value *= 0xc4ceb9fe1a85ec53l;
            value ^= value >>> 33;
            return (int) value;
        }
    }

    private Map<Integer, List<int[]>> buildColorCube(int[] knownColors) {
        Map<Integer, List<int[]>> cube = new HashMap<>();
        
        for (int i = 0; i < knownColors.length; i++) {
            int kc = knownColors[i];
            int kr = (kc >> 16) & 0xFF;
            int kg = (kc >> 8) & 0xFF;
            int kb = kc & 0xFF;
            
            int br = kr / BIN_SIZE;
            int bg = kg / BIN_SIZE;
            int bb = kb / BIN_SIZE;
            
            for (int dr = -1; dr <= 1; dr++) {
                for (int dg = -1; dg <= 1; dg++) {
                    for (int db = -1; db <= 1; db++) {
                        int nr = br + dr, ng = bg + dg, nb = bb + db;
                        if (nr < 0 || nr >= BINS || ng < 0 || ng >= BINS || nb < 0 || nb >= BINS) continue;
                        int key = nr * BINS * BINS + ng * BINS + nb;
                        cube.computeIfAbsent(key, k -> new ArrayList<>()).add(new int[]{i, kr, kg, kb});
                    }
                }
            }
        }
        
        return cube;
    }
    
    private int findNearestInCube(int rgb, Map<Integer, List<int[]>> colorCube, int thresholdSq) {
        int r = (rgb >> 16) & 0xFF;
        int g = (rgb >> 8) & 0xFF;
        int b = rgb & 0xFF;
        
        int br = r / BIN_SIZE;
        int bg = g / BIN_SIZE;
        int bb = b / BIN_SIZE;
        int key = br * BINS * BINS + bg * BINS + bb;
        
        List<int[]> candidates = colorCube.get(key);
        if (candidates == null) return -1;
        
        int bestIdx = -1;
        int bestDist = Integer.MAX_VALUE;
        
        for (int[] entry : candidates) {
            int dr = r - entry[1];
            int dg = g - entry[2];
            int db = b - entry[3];
            int distSq = dr * dr + dg * dg + db * db;
            
            if (distSq < bestDist) {
                bestDist = distSq;
                bestIdx = entry[0];
            }
        }
        
        return bestDist > thresholdSq ? -1 : bestIdx;
    }


    private int[] takeReusableProvinceImagePixels(
            int totalPixels) {
        boolean reuse = reuseProvinceImagePixelBuffer;
        reuseProvinceImagePixelBuffer = false;
        if (!reuse || provinceImage == null
                || provinceImage.getType()
                    != BufferedImage.TYPE_INT_RGB
                || provinceImage.getRaster().getMinX() != 0
                || provinceImage.getRaster().getMinY() != 0
                || !(provinceImage.getRaster().getDataBuffer()
                    instanceof DataBufferInt)
                || !(provinceImage.getSampleModel()
                    instanceof SinglePixelPackedSampleModel)) {
            return null;
        }

        DataBufferInt buffer = (DataBufferInt)
            provinceImage.getRaster().getDataBuffer();
        SinglePixelPackedSampleModel sampleModel =
            (SinglePixelPackedSampleModel)
                provinceImage.getSampleModel();
        int[] pixels = buffer.getData();
        if (buffer.getOffset() != 0
                || sampleModel.getScanlineStride()
                    != provinceImage.getWidth()
                || pixels.length != totalPixels) {
            return null;
        }
        return pixels;
    }

    private static boolean isResolvedColor(int encodedColor) {
        return encodedColor >= 0;
    }

    private static boolean isRegionId(int encodedValue) {
        return (encodedValue & REGION_ID_FLAG) == REGION_ID_FLAG;
    }

    private static int encodeRegionId(int regionId) {
        if (regionId < 0 || regionId > REGION_ID_MASK) {
            throw new IllegalStateException("Too many connected regions: " + regionId);
        }
        return REGION_ID_FLAG | regionId;
    }

    private static int decodeRegionId(int encodedValue) {
        return isRegionId(encodedValue) ? encodedValue & REGION_ID_MASK : -1;
    }

    private static int originalRgb(int encodedColor) {
        return encodedColor & RGB_MASK;
    }

    private static int originalExactColorIndex(
            int encodedColor, Map<Integer, Integer> exactLookup) {
        if (encodedColor < 0 || encodedColor > RGB_MASK) {
            return -1;
        }
        Integer mappedValue = exactLookup.get(encodedColor);
        return mappedValue == null ? -1 : mappedValue.intValue() - 1;
    }

    private static boolean isValidMappedColor(
            int encodedColor,
            Map<Integer, Integer> exactLookup,
            boolean[] validColorIndexes) {
        if (encodedColor < 0) return false;
        int rgb = encodedColor & RGB_MASK;
        Integer mappedValue = exactLookup.get(rgb);
        int index =
            mappedValue == null ? -1 : mappedValue.intValue() - 1;
        return index >= 0 && validColorIndexes[index];
    }

    private static String formatColorSample(BitSet colors, int limit) {
        StringBuilder result = new StringBuilder();
        int count = 0;
        for (int rgb = colors.nextSetBit(0);
                rgb >= 0 && count < limit;
                rgb = colors.nextSetBit(rgb + 1)) {
            if (count > 0) result.append(", ");
            result.append(String.format("#%06X", rgb));
            count++;
        }
        if (colors.cardinality() > limit) result.append(", ...");
        return result.toString();
    }

    private int findStrictNeighborMajority(int left, int right, int up, int down) {
        int knownCount = (left >= 0 ? 1 : 0)
            + (right >= 0 ? 1 : 0)
            + (up >= 0 ? 1 : 0)
            + (down >= 0 ? 1 : 0);
        if (knownCount == 0) return -1;

        if (isStrictNeighborMajority(left, knownCount, left, right, up, down)) {
            return left;
        }
        if (isStrictNeighborMajority(right, knownCount, left, right, up, down)) {
            return right;
        }
        if (isStrictNeighborMajority(up, knownCount, left, right, up, down)) {
            return up;
        }
        if (isStrictNeighborMajority(down, knownCount, left, right, up, down)) {
            return down;
        }
        return -1;
    }

    private boolean isStrictNeighborMajority(
            int candidate, int knownCount, int left, int right, int up, int down) {
        if (candidate < 0) return false;
        int matches = (left == candidate ? 1 : 0)
            + (right == candidate ? 1 : 0)
            + (up == candidate ? 1 : 0)
            + (down == candidate ? 1 : 0);
        return matches * 2 > knownCount;
    }

    private static final class PieceGeometry {
        private final PlotObject plot;
        private final Envelope envelope;
        private final Geometry boundary;

        private PieceGeometry(PlotObject plot, Polygon polygon) {
            this.plot = plot;
            this.envelope = polygon.getEnvelopeInternal();
            this.boundary = polygon.getBoundary();
        }
    }

    private PlotType inferPlotType(int rgb, ProvinceDefinition def) {
        if (def != null && def.isSea()) {
            return PlotType.WATER;
        }

        if (def != null
                && ((!def.getTerrainType().isEmpty())
                    || !def.getSourceTerrainType().isEmpty())) {
            return ParadoxTerrainMapper.toPlotType(
                def.getTerrainType(),
                def.getSourceTerrainType());
        }

        // Paradox province RGB values are identifiers, not terrain colors.
        // When a definition explicitly says this is land, do not reinterpret
        // an arbitrary blue/red identifier as water or mountain terrain.
        if (def != null
                && def.getProvinceType() != null
                && !def.getProvinceType().trim().isEmpty()) {
            return PlotType.LAND;
        }
        
        // Fallback: color-based inference
        return inferPlotTypeByColor(rgb);
    }
    
    private PlotType inferPlotTypeByColor(int rgb) {
        int r = (rgb >> 16) & 0xFF;
        int g = (rgb >> 8) & 0xFF;
        int b = rgb & 0xFF;
        
        if (b > 200 && r < 100 && g < 150) return PlotType.WATER;
        if (g > r && g > b && g > 150) return PlotType.LAND;
        if (g > r && g > b) return PlotType.FOREST;
        if (r > 200 && g > 200 && b > 200) return PlotType.GLACIER;
        if (r > 150 && g < 100 && b < 100) return PlotType.MOUNTAIN;
        
        return PlotType.LAND;
    }
    
    public int getImageWidth() {
        return imageWidth;
    }
    
    public int getImageHeight() {
        return imageHeight;
    }
    
    public Map<Integer, ProvinceDefinition> getColorToProvinceMap() {
        return new HashMap<>(definitions.getColorToProvince());
    }

    public int getEU5AdjacencyCount() {
        return definitions.getSpecialAdjacencyCount();
    }

    public int getEU5SeaAdjacencyCount() {
        return definitions.getSpecialSeaAdjacencyCount();
    }

    public int getEU5SkippedAdjacencyCount() {
        return definitions.getSpecialSkippedAdjacencyCount();
    }

    public int getImperatorAdjacencyCount() {
        return definitions.getSpecialAdjacencyCount();
    }

    public int getImperatorSeaAdjacencyCount() {
        return definitions.getSpecialSeaAdjacencyCount();
    }

    public int getImperatorSkippedAdjacencyCount() {
        return definitions.getSpecialSkippedAdjacencyCount();
    }

    public int getCrusaderKings3AdjacencyCount() {
        return definitions.getSpecialAdjacencyCount();
    }

    public int getCrusaderKings3SeaAdjacencyCount() {
        return definitions.getSpecialSeaAdjacencyCount();
    }

    public int getCrusaderKings3SkippedAdjacencyCount() {
        return definitions.getSpecialSkippedAdjacencyCount();
    }

    public int getVictoria3AdjacencyCount() {
        return definitions.getSpecialAdjacencyCount();
    }

    public int getVictoria3SeaAdjacencyCount() {
        return definitions.getSpecialSeaAdjacencyCount();
    }

    public int getVictoria3SkippedAdjacencyCount() {
        return definitions.getSpecialSkippedAdjacencyCount();
    }
    
    public void setSimplificationTolerance(double tolerance) {
        this.simplificationTolerance = tolerance;
    }

    public void setBoundarySmoothness(double smoothness) {
        this.boundarySmoothness = Math.max(0.0, smoothness);
    }

    /**
     * 是否让转换后的地块 ID 沿用源 definition.csv 的数字省份编号
     * （默认 {@code false}：从 0 连续编号）。
     */
    public void setPreserveProvinceIds(boolean preserveProvinceIds) {
        this.preserveProvinceIds = preserveProvinceIds;
    }

    public boolean isPreserveProvinceIds() {
        return preserveProvinceIds;
    }

    /** 上一次转换中直接沿用原编号的地块数（仅保持 ID 模式有统计）。 */
    public int getPreservedIdCount() {
        return preservedIdCount;
    }

    /** 上一次转换中被重新分配新编号的地块数（源编号缺失/重复或同省多块）。 */
    public int getReallocatedIdCount() {
        return reallocatedIdCount;
    }

    public void setHoleHandling(HoleHandling holeHandling) {
        if (holeHandling == null) {
            throw new IllegalArgumentException(
                "Hole handling mode must not be null");
        }
        this.holeHandling = holeHandling;
    }

    /**
     * Compatibility setter for callers compiled against earlier releases.
     */
    public void setPreserveHoleRings(boolean preserveHoleRings) {
        setHoleHandling(
            preserveHoleRings
                ? HoleHandling.PRESERVE_HOLE_RINGS
                : HoleHandling.DECOMPOSE_TO_SINGLE_RINGS);
    }
    
    public void setMinProvinceSize(int minSize) {
        this.minProvinceSize = minSize;
    }
    
    public void setColorMatchThreshold(int threshold) {
        definitions.setColorMatchThreshold(threshold);
    }

    public int getColorMatchThreshold() {
        return definitions.getColorMatchThreshold();
    }

    public void releaseResources() {
        if (provinceImage != null) {
            provinceImage.flush();
            provinceImage = null;
        }
        reuseProvinceImagePixelBuffer = false;
        progressCallback = null;
    }

}
