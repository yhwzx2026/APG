package plotgenerator.plugin.psd;

import java.awt.Color;
import java.awt.geom.Point2D;
import java.awt.geom.Rectangle2D;
import java.io.File;
import java.io.IOException;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.BitSet;
import java.util.Collection;
import java.util.Collections;
import java.util.Comparator;
import java.util.HashMap;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;

import org.locationtech.jts.algorithm.RobustLineIntersector;
import org.locationtech.jts.geom.Coordinate;
import org.locationtech.jts.geom.Envelope;
import org.locationtech.jts.geom.Geometry;
import org.locationtech.jts.geom.GeometryCollection;
import org.locationtech.jts.geom.GeometryFactory;
import org.locationtech.jts.geom.LineString;
import org.locationtech.jts.geom.LinearRing;
import org.locationtech.jts.geom.Point;
import org.locationtech.jts.geom.Polygon;
import org.locationtech.jts.geom.prep.PreparedGeometry;
import org.locationtech.jts.geom.prep.PreparedGeometryFactory;
import org.locationtech.jts.index.strtree.STRtree;
import org.locationtech.jts.noding.IntersectionAdder;
import org.locationtech.jts.noding.MCIndexNoder;
import org.locationtech.jts.noding.NodedSegmentString;
import org.locationtech.jts.noding.SegmentString;
import org.locationtech.jts.operation.distance.DistanceOp;
import org.locationtech.jts.operation.polygonize.Polygonizer;
import org.locationtech.jts.operation.union.UnaryUnionOp;

import plotgenerator.core.PlotObject;
import plotgenerator.core.PlotType;
import plotgenerator.plugin.ProgressSink;
import plotgenerator.util.CoverageGapFiller;

/**
 * 把 PSD 的手绘省界图层 + 可选海岸线底图图层转换为 APG 地块。
 *
 * <p>核心流程：</p>
 * <ol>
 *   <li>若 PSD 内存在工作路径/矢量锚点，优先直接提取 JTS 坐标；</li>
 *   <li>否则流式解码海岸线底图图层（只取最外层轮廓并填充内部孔洞），立即释放；</li>
 *   <li>流式解码手绘省界图层为二值掩码，按 1024x1024 分块扫描，只对非空块
 *       做 Guo-Hall 中心线骨架化（不做任何膨胀加粗）；</li>
 *   <li>骨架折线端点吸附到海岸线，裁剪掉伸入海中的部分，再与海岸线一起交给
 *       JTS Polygonizer 生成无重叠的多边形地块。</li>
 * </ol>
 */
final class PsdMapBuilder {

    private static final GeometryFactory GF = new GeometryFactory();
    private static final int TILE_SIZE = 1024;
    private static final int TILE_HALO = 10;
    private static final double DEFAULT_MIN_AREA = 1.0;
    /** 海陆判定参考底图的采样网格最长边（16384 画布约 8px 一格，约 16MB）。 */
    private static final int SEA_LAND_GRID_SIZE = 2048;

    private PsdMapBuilder() {
    }

    static List<PlotObject> build(
            File psdFile,
            String boundaryLayerName,
            String coastlineLayerName,
            double snapTolerance,
            double minArea,
            ProgressSink progress) throws IOException {
        return build(psdFile, boundaryLayerName, coastlineLayerName, null,
            snapTolerance, minArea, progress);
    }

    static List<PlotObject> build(
            File psdFile,
            String boundaryLayerName,
            String coastlineLayerName,
            String seaLandLayerName,
            double snapTolerance,
            double minArea,
            ProgressSink progress) throws IOException {
        return build(psdFile, boundaryLayerName, coastlineLayerName,
            seaLandLayerName, snapTolerance, minArea, null, null, 0, progress);
    }

    /**
     * @param backgroundLayerName 指定作为背景图的图层（null 时使用海陆参考底图图层）
     * @param backgroundOut       非空时把底图图层流式写成背景 PNG（供导出时作为
     *                            地图底图），null 表示不提取
     * @param backgroundMaxDim    背景 PNG 最长边（像素），≤0 时默认 4096
     */
    static List<PlotObject> build(
            File psdFile,
            String boundaryLayerName,
            String coastlineLayerName,
            String seaLandLayerName,
            double snapTolerance,
            double minArea,
            String backgroundLayerName,
            File backgroundOut,
            int backgroundMaxDim,
            ProgressSink progress) throws IOException {
        return build(psdFile,
            boundaryLayerName == null
                ? Collections.<String>emptyList()
                : Collections.singletonList(boundaryLayerName),
            coastlineLayerName, seaLandLayerName, null,
            snapTolerance, minArea, backgroundLayerName, backgroundOut,
            backgroundMaxDim, progress);
    }

    /**
     * @param boundaryLayerNames 手绘省界图层名列表（可多个，合并为同一份线稿）
     * @param coastlinePriority  海岸线冲突优先级：manual（手绘优先，默认）/
     *                           satellite（卫星底图海岸线优先）/ auto（自动）
     */
    static List<PlotObject> build(
            File psdFile,
            List<String> boundaryLayerNames,
            String coastlineLayerName,
            String seaLandLayerName,
            String coastlinePriority,
            double snapTolerance,
            double minArea,
            String backgroundLayerName,
            File backgroundOut,
            int backgroundMaxDim,
            ProgressSink progress) throws IOException {
        List<String> requestedNames = new ArrayList<>();
        if (boundaryLayerNames != null) {
            for (String name : boundaryLayerNames) {
                if (name != null && !name.trim().isEmpty()) {
                    requestedNames.add(name.trim());
                }
            }
        }
        if (requestedNames.isEmpty()) {
            throw new IOException("未指定手绘省界图层");
        }
        String coastPriority = normalizeCoastPriority(coastlinePriority);
        double snap = Math.max(0.0, snapTolerance);
        double areaThreshold = minArea > 0.0 ? minArea : DEFAULT_MIN_AREA;
        int bgMaxDim = backgroundMaxDim > 0 ? backgroundMaxDim : 4096;

        try (PsdReader reader = PsdReader.open(psdFile)) {
            List<PsdReader.Layer> boundaryLayers = new ArrayList<>();
            for (String name : requestedNames) {
                PsdReader.Layer layer = findLayer(reader, name);
                if (layer == null) {
                    throw new IOException("PSD 中找不到手绘省界图层: \""
                        + name + "\"，可用图层: " + layerNames(reader));
                }
                boolean duplicate = false;
                for (PsdReader.Layer existing : boundaryLayers) {
                    if (existing == layer) {
                        duplicate = true;
                        break;
                    }
                }
                if (!duplicate) {
                    boundaryLayers.add(layer);
                }
            }
            String boundaryLabel = joinLayerNames(boundaryLayers);
            PsdReader.Layer coastLayer = null;
            if (coastlineLayerName != null && !coastlineLayerName.trim().isEmpty()) {
                coastLayer = findLayer(reader, coastlineLayerName);
                if (coastLayer == null) {
                    throw new IOException("PSD 中找不到海岸线底图图层: \""
                        + coastlineLayerName + "\"，可用图层: " + layerNames(reader));
                }
            }
            status(progress, "图层：手绘省界=\"" + boundaryLabel
                + "\"，海岸线底图="
                + (coastLayer == null ? "（未指定，使用画布边界）"
                    : "\"" + coastLayer.name + "\"")
                + "，海岸线优先级=" + coastPriorityLabel(coastPriority)
                + "，海陆参考底图="
                + (seaLandLayerName == null || seaLandLayerName.trim().isEmpty()
                    ? "（自动/未指定）" : "\"" + seaLandLayerName + "\""));

            // 0) 海陆参考底图（卫星图/彩色地图）：按采样网格读取 RGB，用于把
            //    线稿围出的海洋分区标记为 WATER，而不是全部当成陆地省份。
            PsdReader.Layer seaLandLayer = null;
            if (seaLandLayerName != null && !seaLandLayerName.trim().isEmpty()) {
                seaLandLayer = findLayer(reader, seaLandLayerName);
                if (seaLandLayer == null) {
                    throw new IOException("PSD 中找不到海陆参考底图图层: \""
                        + seaLandLayerName + "\"，可用图层: " + layerNames(reader));
                }
                if (boundaryLayers.contains(seaLandLayer)) {
                    status(progress, "海陆参考底图与手绘省界图层相同，已忽略海陆判定。");
                    seaLandLayer = null;
                }
            }
            PsdReader.RgbGrid seaLandGrid = null;
            PsdReader.Layer backgroundLayer = null;
            if (backgroundLayerName != null && !backgroundLayerName.trim().isEmpty()) {
                PsdReader.Layer explicitBg = findLayer(reader, backgroundLayerName);
                if (explicitBg != null && !boundaryLayers.contains(explicitBg)
                        && explicitBg.width() > 0 && explicitBg.height() > 0) {
                    backgroundLayer = explicitBg;
                }
            }
            if (seaLandLayer != null) {
                status(progress, "采样海陆参考底图 \"" + seaLandLayer.name
                    + "\" 的颜色（最长边 " + SEA_LAND_GRID_SIZE + " 网格）...");
                seaLandGrid = checkSeaLandGrid(
                    reader.decodeLayerRgbGrid(seaLandLayer, SEA_LAND_GRID_SIZE),
                    seaLandLayer.name, progress);
                if (seaLandGrid != null && backgroundLayer == null) {
                    backgroundLayer = seaLandLayer;
                }
            }

            // 1) 优先使用 PSD 内的矢量路径 / 形状锚点。
            PsdReader.Mask inkMask = null;
            List<PsdReader.Subpath> resourcePaths = reader.readResourceVectorPaths();
            List<PsdReader.Subpath> vectorPaths = new ArrayList<>(resourcePaths);
            if (vectorPaths.isEmpty()) {
                for (PsdReader.Layer layer : boundaryLayers) {
                    vectorPaths.addAll(reader.readLayerVectorPaths(layer.name));
                }
            }
            if (!vectorPaths.isEmpty()) {
                status(progress, "发现 PSD 矢量路径（" + vectorPaths.size()
                    + " 条子路径），尝试直接提取 JTS 坐标...");
                List<PlotObject> vectorPlots = buildFromVectorPaths(
                    vectorPaths, reader.getHeader(), areaThreshold,
                    seaLandGrid, progress);
                if (!vectorPlots.isEmpty()
                        && !isSuspiciousVectorResult(vectorPlots, reader.getHeader())) {
                    status(progress, "已从 PSD 矢量路径提取 " + vectorPlots.size() + " 个地块");
                    exportBackgroundPng(reader, backgroundLayer, backgroundOut,
                        bgMaxDim, progress);
                    return vectorPlots;
                }
                if (!vectorPlots.isEmpty()) {
                    // 典型情况：PSD 里存了一个整张画布的矩形工作路径/边框路径，
                    // 不能把它当成唯一地块直接返回；先确认省界图层栅格是否还有内容。
                    inkMask = mergeBoundaryMasks(reader, boundaryLayers, progress);
                    if (inkMask.isEmpty()) {
                        status(progress, "矢量路径仅得到矩形边框，且省界图层没有栅格像素，按矢量结果输出");
                        exportBackgroundPng(reader, backgroundLayer, backgroundOut,
                            bgMaxDim, progress);
                        return vectorPlots;
                    }
                    status(progress, "矢量路径只得到矩形边框（疑似画布边框路径），忽略并回退到栅格提取...");
                } else {
                    status(progress, "PSD 矢量路径未能形成闭合区域，回退到栅格提取...");
                }
            }

            // 2) 海岸线底图：只提取最外层轮廓，随后立即释放底图掩码。
            int canvasWidth = reader.getHeader().width;
            int canvasHeight = reader.getHeader().height;
            double canvasArea = (double) canvasWidth * (double) canvasHeight;
            double minRingArea = Math.max(areaThreshold, canvasArea / 1000000.0);
            List<List<Point2D.Double>> coastRings = null;
            List<List<Point2D.Double>> lakeRings = Collections.emptyList();
            Geometry landGeometry = null;
            boolean hasCoast = false;

            // 先解码用户指定的海岸线底图图层：如果它其实是卫星图/照片，
            // 改用作海陆判定参考底图（卫星优先模式下也能从中提取海岸线）。
            PsdReader.Mask landMask = null;
            if (coastLayer != null) {
                status(progress, "解码海岸线底图图层 \"" + coastLayer.name + "\"...");
                landMask = reader.decodeLayerMask(coastLayer);
                if (landMask.isEmpty()) {
                    throw new IOException("海岸线底图图层为空，无法提取陆地轮廓");
                }
                if (landMask.photographic) {
                    if (seaLandGrid == null) {
                        // 把用户选成“海岸线底图”的卫星图/照片改用作海陆判定参考，
                        // 既不影响省界线稿的划分，又能把海洋分区识别为 WATER。
                        seaLandGrid = checkSeaLandGrid(
                            reader.decodeLayerRgbGrid(coastLayer, SEA_LAND_GRID_SIZE),
                            coastLayer.name, progress);
                        if (seaLandGrid != null) {
                            if (backgroundLayer == null) {
                                backgroundLayer = coastLayer;
                            }
                            status(progress, "图层 \"" + coastLayer.name + "\" 是彩色照片/卫星图，"
                                + "改用作海陆判定参考底图。");
                        } else {
                            status(progress, "图层 \"" + coastLayer.name + "\" 是彩色照片/卫星图，"
                                + "无法可靠区分海陆，已忽略该底图；改按省界线稿自身轮廓划分地块。");
                        }
                    } else {
                        status(progress, "图层 \"" + coastLayer.name + "\" 是彩色照片/卫星图，"
                            + "已忽略该底图（海陆参考底图已另行指定）。");
                    }
                    landMask = null;
                    coastLayer = null;
                }
            }

            // 卫星底图海岸线优先：从海陆参考底图按海水颜色提取海岸线 + 湖岸线。
            boolean wantSatelliteCoast =
                PsdMapFormat.COAST_PRIORITY_SATELLITE.equals(coastPriority)
                    || (PsdMapFormat.COAST_PRIORITY_AUTO.equals(coastPriority)
                        && coastLayer == null);
            if (wantSatelliteCoast) {
                if (seaLandGrid == null) {
                    status(progress, "已选择卫星底图海岸线优先，但没有可用的海陆参考底图，"
                        + "回退到" + (coastLayer != null ? "手绘海岸线" : "画布边界") + "。");
                } else {
                    SatelliteCoast satelliteCoast = extractSatelliteCoast(
                        seaLandGrid, minRingArea, progress);
                    if (satelliteCoast != null
                            && !satelliteCoast.landRings.isEmpty()) {
                        coastRings = satelliteCoast.landRings;
                        lakeRings = satelliteCoast.lakeRings;
                        landGeometry = buildLandGeometry(coastRings);
                        hasCoast = true;
                        coastLayer = null;
                        landMask = null;
                    } else {
                        status(progress, "卫星底图未能提取到有效海岸线，回退到"
                            + (coastLayer != null ? "手绘海岸线" : "画布边界") + "。");
                    }
                }
            }

            if (!hasCoast) {
                if (coastLayer != null) {
                    status(progress, "提取海岸线最外层轮廓（填充内部孔洞）...");
                    coastRings = extractOuterContours(landMask, minRingArea);
                    // 拿到轮廓后立即释放底图内存。
                    landMask = null;
                    if (coastRings.isEmpty()) {
                        throw new IOException("海岸线底图图层没有识别到有效陆地轮廓");
                    }
                    status(progress, "海岸线轮廓 " + coastRings.size() + " 条环，构建陆地多边形...");
                    landGeometry = buildLandGeometry(coastRings);
                    hasCoast = true;
                } else {
                    status(progress, "未指定海岸线底图图层，使用画布边界作为陆地范围");
                    coastRings = canvasFrameRings(canvasWidth, canvasHeight);
                    landGeometry = buildLandGeometry(coastRings);
                }
            }
            if (landGeometry == null || landGeometry.isEmpty()) {
                throw new IOException("无法构建有效陆地轮廓");
            }
            if (coastLayer != null && canvasArea > 0
                    && landGeometry.getArea() >= canvasArea * 0.995) {
                status(progress, "提示：海岸线底图轮廓几乎占满整张画布（"
                    + Math.round(landGeometry.getArea() / canvasArea * 100.0)
                    + "%），请确认它不是整块矩形底图/背景层。");
            }
            // 3) 手绘省界图层：流式解码为二值掩码，分块骨架化。
            if (inkMask == null) {
                status(progress, "解码手绘省界图层 \"" + boundaryLabel + "\"...");
                inkMask = mergeBoundaryMasks(reader, boundaryLayers, progress);
            }
            if (inkMask.isEmpty()) {
                throw new IOException("手绘省界图层 \"" + boundaryLabel
                    + "\" 解码后没有任何线条像素（全透明/全白，或选错了图层）。"
                    + "请确认图层选择是否正确。");
            }
            long inkPixels = inkMask.bits.cardinality();
            long layerPixels = (long) inkMask.width * (long) inkMask.height;
            if (layerPixels > 0 && inkPixels * 4 > layerPixels) {
                throw new IOException("手绘省界图层 \"" + boundaryLabel
                    + "\" 有 " + Math.round(inkPixels * 100.0 / layerPixels)
                    + "% 的像素都是线条/色块，看起来是底图或照片而不是线稿。\n"
                    + "请在导入设置里把「手绘省界图层」改成线条图层（如 xianmiao / 线稿），"
                    + "不要把地图底图/卫星图当作省界图层。");
            }

            status(progress, "按 1024x1024 分块扫描并提取省界中心线骨架...");
            List<LineString> skeletonLines = extractSkeletonLines(inkMask, progress);
            inkMask = null;
            if (skeletonLines.isEmpty()) {
                throw new IOException("手绘省界图层 \"" + boundaryLabel
                    + "\" 有 " + inkPixels + " 个线条像素，但未能提取到中心线骨架"
                    + "（可能是零星噪点或过细碎笔触）。");
            }
            double skeletonLength = 0.0;
            for (LineString line : skeletonLines) {
                skeletonLength += line.getLength();
            }
            double strokeWidth = skeletonLength > 1.0
                ? Math.min(64.0, Math.max(1.0, inkPixels / skeletonLength))
                : 1.0;
            status(progress, "省界线条像素 " + inkPixels + "，骨架总长 "
                + Math.round(skeletonLength) + "px，估算平均笔画宽度 "
                + formatNumber(strokeWidth) + "px");
            int beforePrune = skeletonLines.size();
            skeletonLines = pruneSkeletonSpurs(skeletonLines, strokeWidth);
            if (skeletonLines.size() < beforePrune) {
                status(progress, "剔除 " + (beforePrune - skeletonLines.size())
                    + " 条短毛刺/重复骨架线段，保留 " + skeletonLines.size() + " 条");
            }

            // 4) 矢量缝合：端点吸附海岸线/其他省界线 + 裁剪海中毛刺 + 多边形化。
            // 真实手绘稿常因笔画粗细、收笔或断笔，骨架端点离海岸线超过默认 8px 容差；
            // 这里按笔画宽度自适应放大吸附容差，并从最小容差开始逐级尝试，
            // 直到线网真正把陆地切分开，避免 Polygonizer 只返回整块陆地/画布。
            double baseTolerance = Math.max(1.0, snap);
            double adaptiveTolerance = Math.min(40.0, strokeWidth * 1.25 + 2.0);
            double startTolerance = Math.max(baseTolerance, adaptiveTolerance);
            double[] tolerances = {
                startTolerance,
                Math.min(64.0, startTolerance * 1.5),
                Math.min(64.0, startTolerance * 2.25)
            };
            // 海岸线来自照片/卫星图等噪点较多的底图时，轮廓会有成千上万条碎环：
            // 此时不再逐环吸附/裁剪（既慢又没意义），直接用省界线多边形化，
            // 再用底图陆地掩码筛掉海洋区域。
            List<List<Point2D.Double>> allCoastRings =
                new ArrayList<>(coastRings);
            if (!lakeRings.isEmpty()) {
                allCoastRings.addAll(lakeRings);
            }
            long coastPointCount = 0;
            for (List<Point2D.Double> ring : allCoastRings) {
                coastPointCount += ring.size();
            }
            boolean complexCoast = hasCoast
                && (allCoastRings.size() > 200 || coastPointCount > 120000);
            if (complexCoast) {
                status(progress, "海岸线底图较复杂（" + allCoastRings.size()
                    + " 条轮廓环），改为按陆地掩码筛选地块（跳过逐环吸附）"
                    + (lakeRings.isEmpty() ? "" : "，湖岸线仍参与多边形化") + "...");
            }
            List<Polygon> bestPolygons = null;
            int bestDangles = Integer.MAX_VALUE;
            double bestTolerance = startTolerance;
            int attempts = complexCoast ? 1 : tolerances.length;
            for (int attempt = 0; attempt < attempts; attempt++) {
                double tolerance = tolerances[attempt];
                List<LineString> coastLinework;
                List<LineString> clipped;
                if (complexCoast) {
                    // 复杂海岸线不参与吸附，但湖岸线是闭合环，仍加入线网切出湖泊。
                    coastLinework = lakeRings.isEmpty()
                        ? Collections.emptyList()
                        : buildCoastLines(lakeRings);
                    clipped = skeletonLines;
                } else {
                    status(progress, "矢量缝合：吸附海岸线并裁剪越界毛刺（吸附容差 "
                        + formatNumber(tolerance) + "px）...");
                    // 每次尝试都用干净的海岸线副本：吸附裁剪后会把落点作为顶点插入海岸线。
                    coastLinework = buildCoastLines(allCoastRings);
                    clipped = snapAndClipLines(
                        skeletonLines, landGeometry, coastLinework, tolerance);
                }
                status(progress, "节点化并生成多边形（第 " + (attempt + 1) + " 轮）...");
                List<LineString> linework = new ArrayList<>(coastLinework);
                linework.addAll(clipped);
                Partition partition = polygonize(linework, landGeometry, areaThreshold, progress);
                List<Polygon> candidate = partition.polygons;
                if (!hasCoast) {
                    // 未指定海岸线时画布矩形只是人为外框，去掉包含多个画布角点的
                    // “外部区域”多边形，避免整张画布被当成一个地块。
                    candidate = dropCanvasExterior(candidate, canvasWidth, canvasHeight);
                }
                if (!complexCoast && isDegeneratePartition(
                        candidate, partition.dangles, landGeometry, clipped)) {
                    status(progress, "该容差下省界线仍未闭合（悬空线段 "
                        + partition.dangles + " 条），尝试放大吸附容差...");
                    continue;
                }
                if (bestPolygons == null
                        || partition.dangles < bestDangles
                        || (partition.dangles == bestDangles
                            && candidate.size() > bestPolygons.size())) {
                    bestPolygons = candidate;
                    bestDangles = partition.dangles;
                    bestTolerance = tolerance;
                }
                // 只有“地块还很少且仍有悬空线”时才值得放大容差重试；
                // 已经得到成百上千个地块的复杂线稿（如 1GB 世界地图）总有零星
                // 悬空短线，逐轮重跑只会白白多花几倍时间、还会把碎线拼成噪点小环。
                if (partition.dangles <= 0 || candidate.size() >= 200) {
                    break;
                }
            }
            if (bestPolygons == null) {
                String extra = "";
                if (hasCoast && coastLayer == null) {
                    extra = "4) 当前海岸线优先级为「卫星底图优先」，省界线稿可能没有画到"
                        + "卫星底图提取的海岸线；\n"
                        + "   可在导入设置里把海岸线优先级改为「手绘海岸线优先」或「自动」。\n";
                }
                throw new IOException("手绘省界线条无法与海岸线/画布闭合成地块：在最大吸附容差 "
                    + formatNumber(tolerances[tolerances.length - 1])
                    + "px 下仍无法把陆地切分开。\n"
                    + "常见原因：\n"
                    + "1) 省界图层没有画到海岸线或画布边缘（收笔悬空）；\n"
                    + "2) 省界线之间有断笔、漏画或未接上的接头；\n"
                    + "3) 海岸线底图图层选成了整张矩形底图/背景层，或没有指定海岸线底图。\n"
                    + extra
                    + "请检查图层内容；也可通过 -Dplotgenerator.psd.snapTolerance=像素值 "
                    + "手动指定更大的吸附容差。");
            }
            if (bestDangles > 0) {
                status(progress, "注意：仍有 " + bestDangles
                    + " 条悬空线段无法闭合，已忽略；若结果缺少省界请检查手绘断笔。");
            }
            List<PlotObject> plots = polygonsToPlots(
                bestPolygons, boundaryLabel, areaThreshold,
                seaLandGrid, progress);
            int seaCount = 0;
            for (PlotObject plot : plots) {
                if (plot.getType() == PlotType.WATER) {
                    seaCount++;
                }
            }
            status(progress, "PSD 导入完成：" + plots.size() + " 个地块（海洋 "
                + seaCount + " 个，陆地 " + (plots.size() - seaCount)
                + " 个，吸附容差 " + formatNumber(bestTolerance) + "px）");
            exportBackgroundPng(reader, backgroundLayer, backgroundOut,
                bgMaxDim, progress);
            return plots;
        }
    }

    /** 按开关把海陆参考底图图层写成背景 PNG（失败只提示，不影响导入）。 */
    private static void exportBackgroundPng(PsdReader reader, PsdReader.Layer layer,
            File outFile, int maxDim, ProgressSink progress) {
        if (outFile == null || layer == null) {
            return;
        }
        try {
            status(progress, "提取 PSD 底图图层 \"" + layer.name
                + "\" 作为导出地图的背景图（最长边 " + maxDim + "）...");
            long start = System.currentTimeMillis();
            reader.exportLayerPng(layer, outFile, maxDim);
            status(progress, "底图已导出: " + outFile.getName() + "（"
                + Math.round((System.currentTimeMillis() - start) / 100.0) / 10.0
                + "s，导出地图时作为背景图使用）");
        } catch (IOException | RuntimeException ex) {
            status(progress, "提取底图失败（导出将使用纯白背景）: " + ex.getMessage());
            if (outFile.isFile()) {
                outFile.delete();
            }
        }
    }

    // ------------------------------------------------------------------
    // Vector paths
    // ------------------------------------------------------------------

    private static List<PlotObject> buildFromVectorPaths(
            List<PsdReader.Subpath> subpaths,
            PsdReader.Header header,
            double minArea,
            PsdReader.RgbGrid seaLandGrid,
            ProgressSink progress) {
        List<LineString> lines = new ArrayList<>();
        for (PsdReader.Subpath subpath : subpaths) {
            List<Point2D.Double> points =
                flattenSubpath(subpath, header.width, header.height);
            if (points.size() < 2) {
                continue;
            }
            if (subpath.closed) {
                if (points.size() < 3) {
                    continue;
                }
                if (!samePoint(points.get(0), points.get(points.size() - 1))) {
                    points.add(new Point2D.Double(
                        points.get(0).x, points.get(0).y));
                }
                if (points.size() < 4) {
                    continue;
                }
                try {
                    lines.add(GF.createLineString(toCoordinates(points)));
                } catch (RuntimeException ignored) {
                    // 跳过退化路径
                }
            } else {
                try {
                    lines.add(GF.createLineString(toCoordinates(points)));
                } catch (RuntimeException ignored) {
                    // 跳过退化路径
                }
            }
        }
        if (lines.isEmpty()) {
            return Collections.emptyList();
        }
        List<Polygon> polygons = polygonize(lines, null, minArea, null).polygons;
        if (polygons.isEmpty()) {
            return Collections.emptyList();
        }
        return polygonsToPlots(polygons, "vector-path", minArea,
            seaLandGrid, progress);
    }

    private static List<Point2D.Double> flattenSubpath(
            PsdReader.Subpath subpath, int docWidth, int docHeight) {
        List<Point2D.Double> result = new ArrayList<>();
        List<PsdReader.Knot> knots = subpath.knots;
        if (knots.isEmpty()) {
            return result;
        }
        int count = knots.size();
        int segmentCount = subpath.closed ? count : count - 1;
        addPoint(result, knotPoint(knots.get(0), docWidth, docHeight));
        for (int i = 0; i < segmentCount; i++) {
            PsdReader.Knot a = knots.get(i);
            PsdReader.Knot b = knots.get((i + 1) % count);
            Point2D.Double start = knotPoint(a, docWidth, docHeight);
            Point2D.Double end = knotPoint(b, docWidth, docHeight);
            Point2D.Double control1 = new Point2D.Double(
                a.leavingX * docWidth, a.leavingY * docHeight);
            Point2D.Double control2 = new Point2D.Double(
                b.precedingX * docWidth, b.precedingY * docHeight);
            boolean straight = samePoint(control1, start)
                && samePoint(control2, end);
            if (straight) {
                addPoint(result, end);
            } else {
                double roughLength = start.distance(control1)
                    + control1.distance(control2)
                    + control2.distance(end);
                int steps = (int) Math.max(2, Math.min(24,
                    Math.ceil(roughLength / 8.0)));
                for (int step = 1; step <= steps; step++) {
                    double t = (double) step / (double) steps;
                    addPoint(result, cubicBezier(start, control1, control2, end, t));
                }
            }
        }
        if (!subpath.closed && count > 0) {
            addPoint(result, knotPoint(knots.get(count - 1),
                docWidth, docHeight));
        }
        return result;
    }

    private static Point2D.Double knotPoint(PsdReader.Knot knot,
                                            int width, int height) {
        return new Point2D.Double(
            knot.anchorX * width, knot.anchorY * height);
    }

    private static Point2D.Double cubicBezier(
            Point2D.Double p0, Point2D.Double p1,
            Point2D.Double p2, Point2D.Double p3, double t) {
        double u = 1.0 - t;
        double tt = t * t;
        double uu = u * u;
        double x = uu * u * p0.x
            + 3 * uu * t * p1.x
            + 3 * u * tt * p2.x
            + tt * t * p3.x;
        double y = uu * u * p0.y
            + 3 * uu * t * p1.y
            + 3 * u * tt * p2.y
            + tt * t * p3.y;
        return new Point2D.Double(x, y);
    }

    // ------------------------------------------------------------------
    // Coastline outer contour extraction
    // ------------------------------------------------------------------

    private static List<List<Point2D.Double>> extractOuterContours(
            PsdReader.Mask mask, double minRingArea) {
        int width = mask.width;
        int height = mask.height;
        BitSet visited = new BitSet(width * height);
        List<List<Point2D.Double>> rings = new ArrayList<>();

        for (int y = 0; y < height; y++) {
            for (int x = 0; x < width; x++) {
                int index = y * width + x;
                if (!mask.get(x, y) || visited.get(index)) {
                    continue;
                }
                // 当前扫描到的第一个未访问像素一定是该连通块的左上角，
                // 用扫描线洪水填充标记整个连通块。
                floodFillComponent(mask, visited, x, y);
                List<Point2D.Double> ring =
                    traceComponentOuterBoundary(mask, x, y);
                if (ring.size() >= 3) {
                    List<Point2D.Double> simplified =
                        simplifyClosedRing(ring, 0.75);
                    if (minRingArea > 0.0
                            && ringArea(simplified) < minRingArea) {
                        continue;
                    }
                    for (Point2D.Double point : simplified) {
                        point.x += mask.left;
                        point.y += mask.top;
                    }
                    rings.add(simplified);
                }
            }
        }
        return rings;
    }

    // ------------------------------------------------------------------
    // Satellite coastline / lake shoreline extraction
    // ------------------------------------------------------------------

    private static final class SatelliteCoast {
        final List<List<Point2D.Double>> landRings;
        final List<List<Point2D.Double>> lakeRings;

        SatelliteCoast(List<List<Point2D.Double>> landRings,
                       List<List<Point2D.Double>> lakeRings) {
            this.landRings = landRings;
            this.lakeRings = lakeRings;
        }
    }

    /**
     * 从海陆参考底图的采样网格按海水颜色提取海岸线与湖岸线。
     * 与网格边界连通的水域算外部海洋，不连通的水域算湖泊并单独输出湖岸环。
     */
    private static SatelliteCoast extractSatelliteCoast(
            PsdReader.RgbGrid grid, double minRingArea,
            ProgressSink progress) {
        int gw = grid.gridWidth;
        int gh = grid.gridHeight;
        if (gw <= 0 || gh <= 0 || grid.pixels.length < gw * gh) {
            return null;
        }
        long start = System.currentTimeMillis();
        int total = gw * gh;
        BitSet water = new BitSet(total);
        for (int i = 0; i < total; i++) {
            int rgb = grid.pixels[i];
            if (rgb >= 0 && isWaterColor(rgb)) {
                water.set(i);
            }
        }
        if (water.isEmpty()) {
            return null;
        }
        BitSet ocean = new BitSet(total);
        IntStack stack = new IntStack();
        for (int x = 0; x < gw; x++) {
            floodWater(water, ocean, stack, gw, gh, x, 0);
            floodWater(water, ocean, stack, gw, gh, x, gh - 1);
        }
        for (int y = 0; y < gh; y++) {
            floodWater(water, ocean, stack, gw, gh, 0, y);
            floodWater(water, ocean, stack, gw, gh, gw - 1, y);
        }
        BitSet lakes = (BitSet) water.clone();
        lakes.andNot(ocean);
        BitSet land = new BitSet(total);
        land.set(0, total);
        land.andNot(water);

        double step = grid.step;
        double left = grid.left;
        double top = grid.top;
        double minLakeArea = Math.max(minRingArea, step * step * 8.0);
        List<List<Point2D.Double>> landRings = new ArrayList<>();
        PsdReader.Mask landMask = new PsdReader.Mask(0, 0, gw, gh, land, false);
        collectGridRings(landMask, landRings, left, top, step, minRingArea);
        List<List<Point2D.Double>> lakeRings = new ArrayList<>();
        if (!lakes.isEmpty()) {
            PsdReader.Mask lakeMask = new PsdReader.Mask(0, 0, gw, gh, lakes, false);
            collectGridRings(lakeMask, lakeRings, left, top, step, minLakeArea);
        }
        status(progress, "卫星底图海岸线提取完成：陆地轮廓 " + landRings.size()
            + " 条、湖岸线 " + lakeRings.size() + " 条（"
            + (System.currentTimeMillis() - start) + "ms）");
        return new SatelliteCoast(landRings, lakeRings);
    }

    private static void collectGridRings(
            PsdReader.Mask mask, List<List<Point2D.Double>> rings,
            double left, double top, double step, double minArea) {
        int width = mask.width;
        int height = mask.height;
        BitSet visited = new BitSet(width * height);
        double simplifyTolerance = Math.max(0.75, step * 0.6);
        for (int y = 0; y < height; y++) {
            for (int x = 0; x < width; x++) {
                int index = y * width + x;
                if (!mask.get(x, y) || visited.get(index)) {
                    continue;
                }
                floodFillComponent(mask, visited, x, y);
                List<Point2D.Double> ring =
                    traceComponentOuterBoundary(mask, x, y);
                if (ring.size() < 3) {
                    continue;
                }
                for (Point2D.Double point : ring) {
                    point.x = left + point.x * step;
                    point.y = top + point.y * step;
                }
                List<Point2D.Double> simplified =
                    simplifyClosedRing(ring, simplifyTolerance);
                if (minArea > 0.0 && ringArea(simplified) < minArea) {
                    continue;
                }
                rings.add(simplified);
            }
        }
    }

    /** 在网格 BitSet 上按扫描线洪水填充：只填充 water 中未标记的格。 */
    private static void floodWater(
            BitSet water, BitSet marked, IntStack stack,
            int gw, int gh, int startX, int startY) {
        if (startX < 0 || startY < 0 || startX >= gw || startY >= gh) {
            return;
        }
        int index = startY * gw + startX;
        if (!water.get(index) || marked.get(index)) {
            return;
        }
        stack.push(startX);
        stack.push(startY);
        while (!stack.isEmpty()) {
            int y = stack.pop();
            int x = stack.pop();
            if (y < 0 || y >= gh || x < 0 || x >= gw) {
                continue;
            }
            int rowBase = y * gw;
            if (!water.get(rowBase + x) || marked.get(rowBase + x)) {
                continue;
            }
            int left = x;
            while (left > 0 && water.get(rowBase + left - 1)
                    && !marked.get(rowBase + left - 1)) {
                left--;
            }
            int right = x;
            while (right + 1 < gw && water.get(rowBase + right + 1)
                    && !marked.get(rowBase + right + 1)) {
                right++;
            }
            marked.set(rowBase + left, rowBase + right + 1);
            pushWaterSeeds(water, marked, stack, y - 1, left, right, gw, gh);
            pushWaterSeeds(water, marked, stack, y + 1, left, right, gw, gh);
        }
    }

    private static void pushWaterSeeds(
            BitSet water, BitSet marked, IntStack stack,
            int row, int left, int right, int gw, int gh) {
        if (row < 0 || row >= gh) {
            return;
        }
        int rowBase = row * gw;
        int x = left;
        while (x <= right) {
            if (water.get(rowBase + x) && !marked.get(rowBase + x)) {
                stack.push(x);
                stack.push(row);
                while (x <= right && water.get(rowBase + x)
                        && !marked.get(rowBase + x)) {
                    x++;
                }
            } else {
                x++;
            }
        }
    }

    /** 多边形环的有向面积绝对值（鞋带公式）。 */
    private static double ringArea(List<Point2D.Double> ring) {
        int n = ring.size();
        if (n < 3) {
            return 0.0;
        }
        double sum = 0.0;
        for (int i = 0; i < n; i++) {
            Point2D.Double p = ring.get(i);
            Point2D.Double q = ring.get((i + 1) % n);
            sum += p.x * q.y - q.x * p.y;
        }
        return Math.abs(sum) * 0.5;
    }

    private static void floodFillComponent(
            PsdReader.Mask mask, BitSet visited, int startX, int startY) {
        int width = mask.width;
        int height = mask.height;
        IntStack stack = new IntStack();
        stack.push(startX);
        stack.push(startY);
        while (!stack.isEmpty()) {
            int y = stack.pop();
            int x = stack.pop();
            if (x < 0 || y < 0 || x >= width || y >= height) {
                continue;
            }
            if (!mask.get(x, y) || visited.get(y * width + x)) {
                continue;
            }
            int left = x;
            while (left > 0 && mask.get(left - 1, y)
                    && !visited.get(y * width + left - 1)) {
                left--;
            }
            int right = x;
            while (right + 1 < width && mask.get(right + 1, y)
                    && !visited.get(y * width + right + 1)) {
                right++;
            }
            int rowBase = y * width;
            for (int i = left; i <= right; i++) {
                visited.set(rowBase + i);
            }
            pushRowSeeds(mask, visited, stack, y - 1, left, right, width);
            pushRowSeeds(mask, visited, stack, y + 1, left, right, width);
        }
    }

    private static void pushRowSeeds(
            PsdReader.Mask mask, BitSet visited, IntStack stack,
            int row, int left, int right, int width) {
        if (row < 0 || row >= mask.height) {
            return;
        }
        int x = left;
        while (x <= right) {
            if (mask.get(x, row) && !visited.get(row * width + x)) {
                stack.push(x);
                stack.push(row);
                // 跳过同一连续段，避免重复压栈。
                while (x <= right && mask.get(x, row)) {
                    x++;
                }
            } else {
                x++;
            }
        }
    }

    /**
     * 沿像素网格边行走追踪单个连通块的最外层边界：陆地始终在行进方向右侧，
     * 遇到分叉顶点时优先右转，因此内部孔洞不会混入外轮廓。
     */
    private static List<Point2D.Double> traceComponentOuterBoundary(
            PsdReader.Mask mask, int startX, int startY) {
        int[] dx = {1, 0, -1, 0};
        int[] dy = {0, 1, 0, -1};
        int x = startX;
        int y = startY;
        int dir = 0; // E
        List<Point2D.Double> points = new ArrayList<>();
        points.add(new Point2D.Double(x, y));
        long maxSteps = Math.max(1000L, 8L * mask.width + 8L * mask.height + 1000L);
        long steps = 0;
        while (steps++ < maxSteps) {
            x += dx[dir];
            y += dy[dir];
            points.add(new Point2D.Double(x, y));
            int nextDir = -1;
            int[] candidates = {(dir + 1) & 3, dir, (dir + 3) & 3};
            for (int candidate : candidates) {
                if (hasBoundaryEdge(mask, x, y, candidate)) {
                    nextDir = candidate;
                    break;
                }
            }
            if (nextDir < 0) {
                break;
            }
            dir = nextDir;
            if (x == startX && y == startY && dir == 0) {
                // 回到起点且方向一致，去掉重复闭合点。
                if (points.size() > 1) {
                    points.remove(points.size() - 1);
                }
                break;
            }
        }
        return removeDuplicatePoints(points);
    }

    private static boolean hasBoundaryEdge(
            PsdReader.Mask mask, int vx, int vy, int dir) {
        switch (dir) {
            case 0: // E: top edge of cell (vx, vy)
                return mask.get(vx, vy) && !mask.get(vx, vy - 1);
            case 1: // S: right edge of cell (vx-1, vy)
                return mask.get(vx - 1, vy) && !mask.get(vx, vy);
            case 2: // W: bottom edge of cell (vx-1, vy-1)
                return mask.get(vx - 1, vy - 1) && !mask.get(vx - 1, vy);
            case 3: // N: left edge of cell (vx, vy-1)
                return mask.get(vx, vy - 1) && !mask.get(vx - 1, vy - 1);
            default:
                return false;
        }
    }

    private static List<List<Point2D.Double>> canvasFrameRings(int width, int height) {
        List<Point2D.Double> frame = new ArrayList<>();
        frame.add(new Point2D.Double(0, 0));
        frame.add(new Point2D.Double(width, 0));
        frame.add(new Point2D.Double(width, height));
        frame.add(new Point2D.Double(0, height));
        List<List<Point2D.Double>> rings = new ArrayList<>();
        rings.add(frame);
        return rings;
    }

    private static Geometry buildLandGeometry(List<List<Point2D.Double>> rings) {
        List<Polygon> polygons = new ArrayList<>();
        for (List<Point2D.Double> ring : rings) {
            if (ring.size() < 3) {
                continue;
            }
            try {
                LinearRing linearRing = GF.createLinearRing(toClosedCoordinates(ring));
                Polygon polygon = GF.createPolygon(linearRing);
                if (!polygon.isValid()) {
                    Geometry fixed = polygon.buffer(0);
                    List<Polygon> fixedPolygons = extractPolygons(fixed);
                    for (Polygon fixedPolygon : fixedPolygons) {
                        if (fixedPolygon.isValid() && fixedPolygon.getArea() > 0) {
                            polygons.add(fixedPolygon);
                        }
                    }
                } else if (polygon.getArea() > 0) {
                    polygons.add(polygon);
                }
            } catch (RuntimeException ignored) {
                // 跳过退化轮廓
            }
        }
        if (polygons.isEmpty()) {
            return null;
        }
        // 外轮廓来自不同连通块，绝大多数情况下互不重叠：
        // 直接组成 MultiPolygon，只有确实存在嵌套/重叠时才做并集。
        try {
            Geometry multi = GF.createMultiPolygon(
                polygons.toArray(new Polygon[0]));
            if (multi.isValid()) {
                return multi;
            }
        } catch (RuntimeException ignored) {
            // 回退到并集
        }
        Geometry union = UnaryUnionOp.union(polygons);
        if (!union.isValid()) {
            union = union.buffer(0);
        }
        return union;
    }

    private static List<LineString> buildCoastLines(
            List<List<Point2D.Double>> rings) {
        List<LineString> lines = new ArrayList<>();
        for (List<Point2D.Double> ring : rings) {
            if (ring.size() < 3) {
                continue;
            }
            try {
                Coordinate[] coords = toClosedCoordinates(ring);
                if (coords.length >= 4) {
                    lines.add(GF.createLineString(coords));
                }
            } catch (RuntimeException ignored) {
                // 跳过退化轮廓
            }
        }
        return lines;
    }

    // ------------------------------------------------------------------
    // Boundary layer skeletonization (tiled)
    // ------------------------------------------------------------------

    /**
     * 剔除骨架里的短毛刺与重复线段：骨架化在粗笔画交叉处会产生 1–2px 的
     * 悬空小刺，若不清理，后续按笔画宽度放大吸附容差时会被吸到附近线段上，
     * 形成微小的三角环（表现为地块里的针孔或几像素的碎地块）。
     */
    private static List<LineString> pruneSkeletonSpurs(
            List<LineString> lines, double strokeWidth) {
        if (lines.size() < 2) {
            return lines;
        }
        double spurLimit = Math.max(3.0, strokeWidth * 1.1);
        List<LineString> unique = new ArrayList<>(lines.size());
        Set<String> seen = new HashSet<>();
        for (LineString line : lines) {
            Coordinate[] cs = line.getCoordinates();
            if (cs.length < 2) {
                continue;
            }
            String ka = endpointKey(cs[0]);
            String kb = endpointKey(cs[cs.length - 1]);
            String geomKey = (ka.compareTo(kb) <= 0 ? ka + "|" + kb : kb + "|" + ka)
                + "|" + cs.length + "|" + Math.round(line.getLength() * 10.0);
            if (seen.add(geomKey)) {
                unique.add(line);
            }
        }
        Map<String, Integer> endpointCounts = new HashMap<>();
        for (LineString line : unique) {
            Coordinate[] cs = line.getCoordinates();
            endpointCounts.merge(endpointKey(cs[0]), 1, Integer::sum);
            endpointCounts.merge(endpointKey(cs[cs.length - 1]), 1, Integer::sum);
        }
        List<LineString> result = new ArrayList<>(unique.size());
        for (LineString line : unique) {
            Coordinate[] cs = line.getCoordinates();
            String ka = endpointKey(cs[0]);
            String kb = endpointKey(cs[cs.length - 1]);
            if (!ka.equals(kb) && line.getLength() <= spurLimit) {
                int ca = endpointCounts.getOrDefault(ka, 0);
                int cb = endpointCounts.getOrDefault(kb, 0);
                if (ca <= 1 || cb <= 1) {
                    continue;
                }
            }
            result.add(line);
        }
        return result;
    }

    private static String endpointKey(Coordinate coordinate) {
        return Math.round(coordinate.x * 100.0) + ","
            + Math.round(coordinate.y * 100.0);
    }

    private static List<LineString> extractSkeletonLines(
            PsdReader.Mask inkMask, ProgressSink progress) {
        int width = inkMask.width;
        int height = inkMask.height;
        BitSet skeleton = new BitSet(width * height);
        int tileIndex = 0;
        int totalTiles = ((width + TILE_SIZE - 1) / TILE_SIZE)
            * ((height + TILE_SIZE - 1) / TILE_SIZE);

        for (int ty = 0; ty < height; ty += TILE_SIZE) {
            for (int tx = 0; tx < width; tx += TILE_SIZE) {
                tileIndex++;
                int coreRight = Math.min(width, tx + TILE_SIZE);
                int coreBottom = Math.min(height, ty + TILE_SIZE);
                if (!hasAnyInk(inkMask.bits, width, tx, ty, coreRight, coreBottom)) {
                    continue;
                }
                status(progress, "骨架化省界图层分块 " + tileIndex + "/" + totalTiles
                    + " (" + tx + "," + ty + ")");
                int haloLeft = Math.max(0, tx - TILE_HALO);
                int haloTop = Math.max(0, ty - TILE_HALO);
                int haloRight = Math.min(width, coreRight + TILE_HALO);
                int haloBottom = Math.min(height, coreBottom + TILE_HALO);
                int[] bounds = findInkBounds(inkMask.bits, width,
                    haloLeft, haloTop, haloRight, haloBottom);
                if (bounds == null) {
                    continue;
                }
                int minX = Math.max(haloLeft, bounds[0]);
                int minY = Math.max(haloTop, bounds[1]);
                int maxX = Math.min(haloRight - 1, bounds[2]);
                int maxY = Math.min(haloBottom - 1, bounds[3]);

                int gridWidth = maxX - minX + 3;
                int gridHeight = maxY - minY + 3;
                byte[] grid = new byte[gridWidth * gridHeight];
                for (int y = minY; y <= maxY; y++) {
                    int rowBase = y * width;
                    int gy = y - minY + 1;
                    for (int x = minX; x <= maxX; x++) {
                        if (inkMask.bits.get(rowBase + x)) {
                            grid[gy * gridWidth + (x - minX + 1)] = 1;
                        }
                    }
                }
                closeThinGaps(grid, gridWidth, gridHeight);
                thinSkeleton(grid, gridWidth, gridHeight);
                for (int y = Math.max(ty, minY); y <= Math.min(coreBottom - 1, maxY); y++) {
                    int gy = y - minY + 1;
                    for (int x = Math.max(tx, minX); x <= Math.min(coreRight - 1, maxX); x++) {
                        int gx = x - minX + 1;
                        if (grid[gy * gridWidth + gx] != 0) {
                            skeleton.set(y * width + x);
                        }
                    }
                }
            }
        }
        removeStaircasePixels(skeleton, width, height);
        List<LineString> lines = traceSkeleton(skeleton, width, height);
        List<LineString> result = new ArrayList<>(lines.size());
        for (LineString line : lines) {
            Coordinate[] coords = line.getCoordinates();
            for (Coordinate c : coords) {
                c.x += inkMask.left + 0.5;
                c.y += inkMask.top + 0.5;
            }
            if (coords.length >= 2) {
                LineString shifted = GF.createLineString(coords);
                List<Point2D.Double> pts = toPointList(shifted);
                List<Point2D.Double> simplified = douglasPeucker(pts, 1.0);
                if (simplified.size() >= 2) {
                    LineString simplifiedLine = GF.createLineString(
                        toCoordinates(simplified));
                    // 1px 的短线（两个相邻交叉点之间的边）也是真实地块边界，
                    // 不能按长度丢弃，否则小地块之间的墙会消失、相邻地块被合并。
                    if (simplifiedLine.getLength() > 0.5) {
                        result.add(simplifiedLine);
                    }
                }
            }
        }
        return result;
    }

    private static boolean hasAnyInk(
            BitSet bits, int width, int x0, int y0, int x1, int y1) {
        for (int y = y0; y < y1; y++) {
            int rowBase = y * width;
            int next = bits.nextSetBit(rowBase + x0);
            if (next >= 0 && next < rowBase + x1) {
                return true;
            }
        }
        return false;
    }

    private static int[] findInkBounds(
            BitSet bits, int width, int x0, int y0, int x1, int y1) {
        int minX = Integer.MAX_VALUE;
        int minY = Integer.MAX_VALUE;
        int maxX = -1;
        int maxY = -1;
        for (int y = y0; y < y1; y++) {
            int rowBase = y * width;
            int from = rowBase + x0;
            int limit = rowBase + x1;
            int next = bits.nextSetBit(from);
            while (next >= 0 && next < limit) {
                int x = next - rowBase;
                minX = Math.min(minX, x);
                maxX = Math.max(maxX, x);
                minY = Math.min(minY, y);
                maxY = Math.max(maxY, y);
                next = bits.nextSetBit(next + 1);
            }
        }
        if (maxX < 0) {
            return null;
        }
        return new int[]{minX, minY, maxX, maxY};
    }

    /**
     * 闭合 1–2px 缝隙：手绘稿的 2–3px 宽笔画经常被二值化成 “#.#” 两条平行
     * 1px 细线（中间夹 1–2px 空隙），细化后会在两条线之间留下梯子状的
     * 小格子（表现为沿边界排列的 3–4px² 三角/菱形碎地块）。细化前把被墨迹
     * 从两侧夹住的缝隙补上，使这种笔画变成实心粗线，骨架化后只得到一条
     * 中心线。只补“沿水平/垂直/45° 方向被墨迹夹住”的缝，不会吞掉
     * 真正有宽度的窄地块。
     */
    private static void closeThinGaps(byte[] grid, int width, int height) {
        byte[] copy = grid.clone();
        for (int y = 2; y + 2 < height; y++) {
            int row = y * width;
            for (int x = 2; x + 2 < width; x++) {
                int i = row + x;
                if (copy[i] != 0) {
                    continue;
                }
                boolean fill =
                    (copy[i - 1] != 0 && copy[i + 1] != 0)
                    || (copy[i - width] != 0 && copy[i + width] != 0)
                    || (copy[i - width - 1] != 0 && copy[i + width + 1] != 0)
                    || (copy[i - width + 1] != 0 && copy[i + width - 1] != 0)
                    || (copy[i - 1] != 0 && copy[i + 2] != 0)
                    || (copy[i - 2] != 0 && copy[i + 1] != 0)
                    || (copy[i - width] != 0 && copy[i + 2 * width] != 0)
                    || (copy[i - 2 * width] != 0 && copy[i + width] != 0)
                    || (copy[i - width - 1] != 0 && copy[i + 2 * width + 2] != 0)
                    || (copy[i - 2 * width - 2] != 0 && copy[i + width + 1] != 0)
                    || (copy[i - width + 1] != 0 && copy[i + 2 * width - 2] != 0)
                    || (copy[i - 2 * width + 2] != 0 && copy[i + width - 1] != 0);
                if (fill) {
                    grid[i] = 1;
                }
            }
        }
    }

    /**
     * Guo-Hall 细化（只做骨架化，不做任何膨胀/加粗）。
     *
     * <p>相比 Zhang-Suen，Guo-Hall 对 1–2px 宽的抗锯齿细线不会残留大量
     * “双像素/小三角”骨架分叉：真实 PSD 里 1px 浅灰细线经 Zhang-Suen 细化后
     * 会有 40% 的像素是度数 3–4 的伪分叉，追踪出几千条 1–3px 碎段；换成
     * Guo-Hall 后 98% 以上像素都是干净的中心线，能正确追踪成长折线。</p>
     */
    private static void thinSkeleton(byte[] grid, int width, int height) {
        int total = width * height;
        int[] active = new int[total];
        int activeCount = 0;
        for (int i = 0; i < total; i++) {
            if (grid[i] != 0) {
                active[activeCount++] = i;
            }
        }
        if (activeCount == 0) {
            return;
        }
        int[] toDelete = new int[activeCount];
        for (int iteration = 0; iteration < 512; iteration++) {
            boolean removedAny = false;
            for (int sub = 0; sub < 2; sub++) {
                int deleteCount = 0;
                for (int i = 0; i < activeCount; i++) {
                    int idx = active[i];
                    if (grid[idx] == 0) {
                        continue;
                    }
                    // grid 自带 1px 零边框，活跃像素不会落在边框上，
                    // 邻域直接按下标加减，避免每像素的除法取模与数组分配。
                    boolean b0 = grid[idx + 1] != 0;
                    boolean b1 = grid[idx - width + 1] != 0;
                    boolean b2 = grid[idx - width] != 0;
                    boolean b3 = grid[idx - width - 1] != 0;
                    boolean b4 = grid[idx - 1] != 0;
                    boolean b5 = grid[idx + width - 1] != 0;
                    boolean b6 = grid[idx + width] != 0;
                    boolean b7 = grid[idx + width + 1] != 0;

                    // G1：四个方向上的 0→1 转折数必须恰好为 1。
                    int g1 = (!b0 && (b1 || b2) ? 1 : 0)
                        + (!b2 && (b3 || b4) ? 1 : 0)
                        + (!b4 && (b5 || b6) ? 1 : 0)
                        + (!b6 && (b7 || b0) ? 1 : 0);
                    if (g1 != 1) {
                        continue;
                    }
                    // G2：相邻前景对数的最小值必须在 {2,3}。
                    int n1 = (b1 || b0 ? 1 : 0) + (b3 || b2 ? 1 : 0)
                        + (b5 || b4 ? 1 : 0) + (b7 || b6 ? 1 : 0);
                    int n2 = (b1 || b2 ? 1 : 0) + (b3 || b4 ? 1 : 0)
                        + (b5 || b6 ? 1 : 0) + (b7 || b0 ? 1 : 0);
                    int min = Math.min(n1, n2);
                    if (min != 2 && min != 3) {
                        continue;
                    }
                    // G3 / G3'：两个子迭代各自的方向约束。
                    if (sub == 0) {
                        if ((b1 || b2 || !b7) && b0) {
                            continue;
                        }
                    } else {
                        if ((b5 || b6 || !b3) && b4) {
                            continue;
                        }
                    }
                    grid[idx] = 2; // 标记待删除，保留本轮同时性
                    toDelete[deleteCount++] = idx;
                }
                if (deleteCount > 0) {
                    removedAny = true;
                    for (int i = 0; i < deleteCount; i++) {
                        grid[toDelete[i]] = 0;
                    }
                    int write = 0;
                    for (int i = 0; i < activeCount; i++) {
                        int idx = active[i];
                        if (grid[idx] != 0) {
                            active[write++] = idx;
                        }
                    }
                    activeCount = write;
                }
            }
            if (!removedAny || activeCount == 0) {
                break;
            }
        }
    }

    /**
     * 清理骨架中的“阶梯像素”：细线（1–2px）经细化后，斜线边缘会
     * 残留大量 L 形拐角。8 邻域下拐角像素的左右邻居彼此也相邻，会让骨架追踪
     * 把一条连续斜线拆成大量 1–3px 的碎段，进而在端点吸附时拼出成片小三角形。
     * 这里反复删除“度数为 2 且两个邻居彼此相邻”的冗余像素，只保留干净的
     * 8 连通单像素中心线。
     */
    private static void removeStaircasePixels(
            BitSet skeleton, int width, int height) {
        for (int pass = 0; pass < 8; pass++) {
            boolean changed = false;
            for (int idx = skeleton.nextSetBit(0); idx >= 0;
                    idx = skeleton.nextSetBit(idx + 1)) {
                int x = idx % width;
                int y = idx / width;
                int n1x = 0, n1y = 0, n2x = 0, n2y = 0;
                int count = 0;
                for (int dy = -1; dy <= 1 && count <= 2; dy++) {
                    for (int dx = -1; dx <= 1; dx++) {
                        if (dx == 0 && dy == 0) {
                            continue;
                        }
                        int nx = x + dx;
                        int ny = y + dy;
                        if (!isSkeleton(skeleton, width, height, nx, ny)) {
                            continue;
                        }
                        count++;
                        if (count == 1) {
                            n1x = nx;
                            n1y = ny;
                        } else if (count == 2) {
                            n2x = nx;
                            n2y = ny;
                        }
                    }
                }
                if (count != 2) {
                    continue;
                }
                if (Math.abs(n1x - n2x) <= 1 && Math.abs(n1y - n2y) <= 1) {
                    skeleton.clear(idx);
                    changed = true;
                }
            }
            if (!changed) {
                break;
            }
        }
    }

    private static List<LineString> traceSkeleton(
            BitSet skeleton, int width, int height) {
        List<LineString> result = new ArrayList<>();
        if (skeleton.isEmpty()) {
            return result;
        }
        BitSet visited = new BitSet(width * height);
        int[] dx8 = {1, 1, 0, -1, -1, -1, 0, 1};
        int[] dy8 = {0, 1, 1, 1, 0, -1, -1, -1};

        for (int idx = skeleton.nextSetBit(0); idx >= 0;
                idx = skeleton.nextSetBit(idx + 1)) {
            if (visited.get(idx)) {
                continue;
            }
            int x = idx % width;
            int y = idx / width;
            int degree = skeletonDegree(skeleton, width, height, x, y);
            if (degree == 2) {
                continue;
            }
            visited.set(idx);
            if (degree == 0) {
                continue;
            }
            for (int k = 0; k < 8; k++) {
                int nx = x + dx8[k];
                int ny = y + dy8[k];
                if (!isSkeleton(skeleton, width, height, nx, ny)) {
                    continue;
                }
                int nidx = ny * width + nx;
                int ndegree = skeletonDegree(skeleton, width, height, nx, ny);
                if (ndegree != 2) {
                    if (idx < nidx) {
                        addChainLine(result, skeleton, width,
                            new int[]{idx, nidx});
                    }
                } else if (!visited.get(nidx)) {
                    List<Integer> chain = new ArrayList<>();
                    chain.add(idx);
                    int prev = idx;
                    int current = nidx;
                    while (true) {
                        int currentDegree = skeletonDegree(
                            skeleton, width, height,
                            current % width, current / width);
                        if (currentDegree != 2) {
                            chain.add(current);
                            break;
                        }
                        if (visited.get(current)) {
                            break;
                        }
                        visited.set(current);
                        chain.add(current);
                        int cx = current % width;
                        int cy = current / width;
                        int next = -1;
                        for (int d = 0; d < 8; d++) {
                            int tx = cx + dx8[d];
                            int ty = cy + dy8[d];
                            if (!isSkeleton(skeleton, width, height, tx, ty)) {
                                continue;
                            }
                            int tidx = ty * width + tx;
                            if (tidx != prev) {
                                next = tidx;
                                break;
                            }
                        }
                        if (next < 0) {
                            break;
                        }
                        prev = current;
                        current = next;
                    }
                    addChainLine(result, skeleton, width, toIntArray(chain));
                }
            }
        }

        // 剩余全部是 degree==2 的闭合环。
        for (int idx = skeleton.nextSetBit(0); idx >= 0;
                idx = skeleton.nextSetBit(idx + 1)) {
            if (visited.get(idx)) {
                continue;
            }
            List<Integer> chain = new ArrayList<>();
            int start = idx;
            int prev = -1;
            int current = start;
            while (true) {
                if (visited.get(current)) {
                    break;
                }
                visited.set(current);
                chain.add(current);
                int cx = current % width;
                int cy = current / width;
                int next = -1;
                for (int d = 0; d < 8; d++) {
                    int tx = cx + dx8[d];
                    int ty = cy + dy8[d];
                    if (!isSkeleton(skeleton, width, height, tx, ty)) {
                        continue;
                    }
                    int tidx = ty * width + tx;
                    if (tidx != prev) {
                        next = tidx;
                        break;
                    }
                }
                if (next < 0 || next == start) {
                    if (next == start) {
                        chain.add(start);
                    }
                    break;
                }
                prev = current;
                current = next;
            }
            if (chain.size() >= 3) {
                addChainLine(result, skeleton, width, toIntArray(chain));
            }
        }
        return result;
    }

    private static int skeletonDegree(
            BitSet skeleton, int width, int height, int x, int y) {
        int degree = 0;
        for (int dy = -1; dy <= 1; dy++) {
            for (int dx = -1; dx <= 1; dx++) {
                if (dx == 0 && dy == 0) {
                    continue;
                }
                if (isSkeleton(skeleton, width, height, x + dx, y + dy)) {
                    degree++;
                }
            }
        }
        return degree;
    }

    private static boolean isSkeleton(
            BitSet skeleton, int width, int height, int x, int y) {
        if (x < 0 || y < 0 || x >= width || y >= height) {
            return false;
        }
        return skeleton.get(y * width + x);
    }

    private static void addChainLine(
            List<LineString> result, BitSet skeleton, int width, int[] chain) {
        if (chain == null || chain.length < 2) {
            return;
        }
        List<Point2D.Double> points = new ArrayList<>(chain.length);
        for (int idx : chain) {
            int x = idx % width;
            int y = idx / width;
            Point2D.Double p = new Point2D.Double(x + 0.5, y + 0.5);
            if (points.isEmpty()
                    || !samePoint(points.get(points.size() - 1), p)) {
                points.add(p);
            }
        }
        if (points.size() < 2) {
            return;
        }
        try {
            result.add(GF.createLineString(toCoordinates(points)));
        } catch (RuntimeException ignored) {
            // 忽略退化链
        }
    }

    private static int[] toIntArray(List<Integer> list) {
        int[] array = new int[list.size()];
        for (int i = 0; i < array.length; i++) {
            array[i] = list.get(i);
        }
        return array;
    }

    // ------------------------------------------------------------------
    // Snapping / clipping / polygonization
    // ------------------------------------------------------------------

    private static List<LineString> snapAndClipLines(
            List<LineString> lines,
            Geometry land,
            List<LineString> coastLines,
            double snapTolerance) throws IOException {
        if (lines.isEmpty()) {
            return Collections.emptyList();
        }
        Geometry coastGeometry = coastLines.size() == 1
            ? coastLines.get(0)
            : GF.createMultiLineString(coastLines.toArray(new LineString[0]));

        List<Coordinate[]> lineCoords = new ArrayList<>(lines.size());
        for (LineString line : lines) {
            lineCoords.add(line.getCoordinates());
        }
        // 只有“自由端点”（坐标没有被其他线段顶点占用的悬空端）才参与吸附：
        // 骨架在交叉点处会让多条线共用同一个坐标，这些共享端点已经连在一起，
        // 绝不能再被拖到别处，否则密集小地块会被挤成共用同一个顶点的扇形碎块。
        boolean[][] freeEnd = findFreeEndpoints(lineCoords);
        boolean[][] snapped = new boolean[lineCoords.size()][2];
        double cellSize = Math.max(4.0, snapTolerance);
        Map<Long, List<int[]>> segmentGrid = buildSegmentGrid(lineCoords, cellSize);

        // 1) 悬空端点吸附到海岸线（容差内，且附近没有更近的省界线时）。
        for (int li = 0; li < lineCoords.size(); li++) {
            Coordinate[] coords = lineCoords.get(li);
            if (coords.length < 2) {
                continue;
            }
            for (int end = 0; end < 2; end++) {
                if (!freeEnd[li][end]) {
                    continue;
                }
                int ei = end == 0 ? 0 : coords.length - 1;
                if (snapEndpointToCoast(coords, ei, li, coastGeometry,
                        snapTolerance, segmentGrid, lineCoords, cellSize)) {
                    snapped[li][end] = true;
                }
            }
        }

        // 2) 悬空端点吸附到其他省界线（处理 T 形接头断笔，并把吸附点插入目标线）。
        snapEndpointsToLines(lineCoords, freeEnd, snapped, coastGeometry,
            snapTolerance, segmentGrid, cellSize);

        // 目标线插入吸附点后线段下标变了，重建一次网格供第 3 步判断用。
        segmentGrid = buildSegmentGrid(lineCoords, cellSize);

        // 3) 端点之间的小间隙吸附（处理手绘断线/分块接缝）。
        snapEndpointsTogether(lineCoords, freeEnd, snapped, coastGeometry,
            snapTolerance, segmentGrid, cellSize);

        // 4) 裁剪到陆地范围：去掉伸入海中的毛刺，并在海岸线处打断。
        List<LineString> clipped = new ArrayList<>();
        boolean simpleRectLand = isSimpleRectangleLand(land);
        Envelope landEnv = land == null ? null : land.getEnvelopeInternal();
        for (Coordinate[] coords : lineCoords) {
            if (coords.length < 2) {
                continue;
            }
            try {
                LineString line = GF.createLineString(coords);
                if (line.getLength() <= 1.0e-6) {
                    continue;
                }
                if (simpleRectLand && landEnv != null
                        && landEnv.contains(line.getEnvelopeInternal())) {
                    clipped.add(line);
                    continue;
                }
                Geometry intersection = line.intersection(land);
                collectLineStrings(intersection, clipped);
            } catch (RuntimeException ignored) {
                // 跳过无法裁剪的异常线段
            }
        }
        List<LineString> result = new ArrayList<>();
        for (LineString line : clipped) {
            if (line.getLength() > 0.25) {
                result.add(line);
            }
        }
        // 5) 裁剪后落在海岸线上的端点：精确贴合，并把落点作为顶点插入海岸线，
        //    避免 JTS 并集因浮点误差没把交点打断，导致整条省界线被判为悬空线。
        return attachEndpointsToCoast(result, coastLines);
    }

    /**
     * 标记每条线的两个端点是否为“自由端点”：该端点坐标没有被任何其他线的
     * 顶点占用（骨架交叉处多条线共用同一个坐标，这类端点已经连好，不能再动）。
     */
    private static boolean[][] findFreeEndpoints(List<Coordinate[]> lineCoords) {
        Map<String, Integer> counts = new HashMap<>();
        for (Coordinate[] cs : lineCoords) {
            for (Coordinate c : cs) {
                counts.merge(endpointKey(c), 1, Integer::sum);
            }
        }
        boolean[][] free = new boolean[lineCoords.size()][2];
        for (int li = 0; li < lineCoords.size(); li++) {
            Coordinate[] cs = lineCoords.get(li);
            if (cs.length < 2) {
                continue;
            }
            free[li][0] = counts.getOrDefault(endpointKey(cs[0]), 0) <= 1;
            free[li][1] = counts.getOrDefault(endpointKey(cs[cs.length - 1]), 0) <= 1;
        }
        return free;
    }

    private static Map<Long, List<int[]>> buildSegmentGrid(
            List<Coordinate[]> lineCoords, double cellSize) {
        Map<Long, List<int[]>> grid = new HashMap<>();
        for (int li = 0; li < lineCoords.size(); li++) {
            Coordinate[] cs = lineCoords.get(li);
            for (int si = 0; si + 1 < cs.length; si++) {
                Coordinate a = cs[si];
                Coordinate b = cs[si + 1];
                double length = a.distance(b);
                int steps = (int) Math.max(1.0, Math.ceil(length / (cellSize * 0.5)));
                int lastCx = Integer.MIN_VALUE;
                int lastCy = Integer.MIN_VALUE;
                for (int step = 0; step <= steps; step++) {
                    double t = (double) step / (double) steps;
                    int cx = (int) Math.floor((a.x + t * (b.x - a.x)) / cellSize);
                    int cy = (int) Math.floor((a.y + t * (b.y - a.y)) / cellSize);
                    if (cx == lastCx && cy == lastCy) {
                        continue;
                    }
                    lastCx = cx;
                    lastCy = cy;
                    grid.computeIfAbsent(packCell(cx, cy), k -> new ArrayList<>())
                        .add(new int[]{li, si});
                }
            }
        }
        return grid;
    }

    private static double distancePointToSegment(
            double px, double py, Coordinate a, Coordinate b) {
        double dx = b.x - a.x;
        double dy = b.y - a.y;
        double len2 = dx * dx + dy * dy;
        double t = len2 <= 1.0e-12 ? 0.0
            : ((px - a.x) * dx + (py - a.y) * dy) / len2;
        if (t < 0.0) {
            t = 0.0;
        } else if (t > 1.0) {
            t = 1.0;
        }
        double qx = a.x + t * dx;
        double qy = a.y + t * dy;
        return Math.hypot(px - qx, py - qy);
    }

    /**
     * 到“其他省界线”的最近距离（排除当前线自身与吸附目标线）。
     * 用来判断吸附目标是否明确：附近若还有差不多近的另一条线，说明这里
     * 挤着超小地块，强行吸附会把小地块挤扁，应放弃。
     */
    private static double nearestOtherLineDistance(
            double px, double py, int excludeA, int excludeB,
            Map<Long, List<int[]>> segmentGrid, List<Coordinate[]> lineCoords,
            double cellSize, double limit) {
        double best = limit;
        int cx = (int) Math.floor(px / cellSize);
        int cy = (int) Math.floor(py / cellSize);
        int reach = (int) Math.ceil(limit / cellSize) + 1;
        for (int gy = cy - reach; gy <= cy + reach; gy++) {
            for (int gx = cx - reach; gx <= cx + reach; gx++) {
                List<int[]> bucket = segmentGrid.get(packCell(gx, gy));
                if (bucket == null) {
                    continue;
                }
                for (int[] ref : bucket) {
                    if (ref[0] == excludeA || ref[0] == excludeB) {
                        continue;
                    }
                    Coordinate[] tcs = lineCoords.get(ref[0]);
                    int si = ref[1];
                    if (si + 1 >= tcs.length) {
                        continue;
                    }
                    double dist = distancePointToSegment(px, py, tcs[si], tcs[si + 1]);
                    if (dist < best) {
                        best = dist;
                    }
                }
            }
        }
        return best;
    }

    private static List<LineString> attachEndpointsToCoast(
            List<LineString> clipped, List<LineString> coastLines) {
        if (clipped.isEmpty() || coastLines.isEmpty()) {
            return clipped;
        }
        double epsilon = 1.0;
        List<Coordinate[]> lineCoords = new ArrayList<>(clipped.size());
        for (LineString line : clipped) {
            lineCoords.add(line.getCoordinates());
        }
        Map<Integer, List<double[]>> inserts = new LinkedHashMap<>();
        for (Coordinate[] coords : lineCoords) {
            if (coords.length < 2) {
                continue;
            }
            for (int end = 0; end < 2; end++) {
                int ei = end == 0 ? 0 : coords.length - 1;
                Coordinate point = coords[ei];
                int bestRing = -1;
                double bestDist = epsilon + 1.0e-9;
                double bestX = 0.0;
                double bestY = 0.0;
                for (int ci = 0; ci < coastLines.size(); ci++) {
                    LineString ring = coastLines.get(ci);
                    Envelope env = ring.getEnvelopeInternal();
                    if (point.x < env.getMinX() - epsilon
                            || point.x > env.getMaxX() + epsilon
                            || point.y < env.getMinY() - epsilon
                            || point.y > env.getMaxY() + epsilon) {
                        continue;
                    }
                    try {
                        Coordinate[] nearest = DistanceOp.nearestPoints(
                            GF.createPoint(point), ring);
                        if (nearest != null && nearest.length >= 2) {
                            double dist = point.distance(nearest[1]);
                            if (dist < bestDist) {
                                bestDist = dist;
                                bestRing = ci;
                                bestX = nearest[1].x;
                                bestY = nearest[1].y;
                            }
                        }
                    } catch (RuntimeException ignored) {
                        // 忽略距离计算异常
                    }
                }
                if (bestRing >= 0) {
                    coords[ei] = new Coordinate(bestX, bestY);
                    inserts.computeIfAbsent(bestRing, k -> new ArrayList<>())
                        .add(new double[]{bestX, bestY});
                }
            }
        }
        for (Map.Entry<Integer, List<double[]>> entry : inserts.entrySet()) {
            int ci = entry.getKey();
            Coordinate[] cs = coastLines.get(ci).getCoordinates();
            List<double[]> order = new ArrayList<>(entry.getValue().size());
            for (double[] pt : entry.getValue()) {
                int bestSeg = 0;
                double bestT = 0.0;
                double bestDist = Double.MAX_VALUE;
                for (int si = 0; si + 1 < cs.length; si++) {
                    double dx = cs[si + 1].x - cs[si].x;
                    double dy = cs[si + 1].y - cs[si].y;
                    double len2 = dx * dx + dy * dy;
                    double t = len2 <= 1.0e-12 ? 0.0
                        : ((pt[0] - cs[si].x) * dx + (pt[1] - cs[si].y) * dy) / len2;
                    if (t < 0.0) {
                        t = 0.0;
                    } else if (t > 1.0) {
                        t = 1.0;
                    }
                    double qx = cs[si].x + t * dx;
                    double qy = cs[si].y + t * dy;
                    double dist = Math.hypot(pt[0] - qx, pt[1] - qy);
                    if (dist < bestDist) {
                        bestDist = dist;
                        bestSeg = si;
                        bestT = t;
                    }
                }
                order.add(new double[]{bestSeg, bestT, pt[0], pt[1]});
            }
            order.sort((a, b) -> {
                int compared = Double.compare(a[0], b[0]);
                return compared != 0 ? compared : Double.compare(a[1], b[1]);
            });
            List<Coordinate> rebuilt = new ArrayList<>(cs.length + order.size());
            rebuilt.add(cs[0]);
            int cursor = 0;
            for (int si = 0; si + 1 < cs.length; si++) {
                while (cursor < order.size() && (int) order.get(cursor)[0] == si) {
                    double[] snap = order.get(cursor++);
                    Coordinate last = rebuilt.get(rebuilt.size() - 1);
                    if (!sameCoordinate(last, snap[2], snap[3])
                            && !sameCoordinate(cs[si + 1], snap[2], snap[3])) {
                        rebuilt.add(new Coordinate(snap[2], snap[3]));
                    }
                }
                rebuilt.add(cs[si + 1]);
            }
            try {
                coastLines.set(ci, GF.createLineString(
                    rebuilt.toArray(new Coordinate[0])));
            } catch (RuntimeException ignored) {
                // 忽略退化海岸线
            }
        }
        List<LineString> result = new ArrayList<>(lineCoords.size());
        for (Coordinate[] coords : lineCoords) {
            try {
                result.add(GF.createLineString(coords));
            } catch (RuntimeException ignored) {
                // 忽略退化线段
            }
        }
        return result;
    }

    private static boolean snapEndpointToCoast(
            Coordinate[] coords, int index, int lineIndex,
            Geometry coastGeometry, double tolerance,
            Map<Long, List<int[]>> segmentGrid, List<Coordinate[]> lineCoords,
            double cellSize) {
        if (tolerance <= 0.0) {
            return false;
        }
        Coordinate point = coords[index];
        Geometry pointGeometry = GF.createPoint(point);
        try {
            double dist = pointGeometry.distance(coastGeometry);
            if (dist > tolerance) {
                return false;
            }
            if (dist > 1.0) {
                double other = nearestOtherLineDistance(point.x, point.y,
                    lineIndex, -1, segmentGrid, lineCoords, cellSize,
                    2.0 * dist + 1.0e-6);
                if (dist > 0.5 * other) {
                    return false;
                }
            }
            Coordinate[] nearest = DistanceOp.nearestPoints(pointGeometry, coastGeometry);
            if (nearest != null && nearest.length >= 2) {
                coords[index] = new Coordinate(nearest[1].x, nearest[1].y);
                return true;
            }
        } catch (RuntimeException ignored) {
            // 忽略距离计算异常
        }
        return false;
    }

    private static final class EndpointSnap {
        int lineIndex;
        int endIndex;
        int targetLine;
        int targetSeg;
        double t;
        double x;
        double y;
    }

    /**
     * 把悬空端点吸附到容差内最近的其他省界线段上（T 形接头），
     * 并把吸附点作为顶点插入目标线，保证后续节点化能真正连上。
     *
     * <p>只处理自由端点；且吸附目标必须“明确”（附近没有差不多近的其他线），
     * 否则在超小地块密集区会把地块挤扁。</p>
     */
    private static void snapEndpointsToLines(
            List<Coordinate[]> lineCoords,
            boolean[][] freeEnd,
            boolean[][] snapped,
            Geometry coastGeometry,
            double tolerance,
            Map<Long, List<int[]>> segmentGrid,
            double cellSize) {
        if (tolerance <= 0.0 || lineCoords.size() < 2) {
            return;
        }
        List<EndpointSnap> snaps = new ArrayList<>();
        for (int li = 0; li < lineCoords.size(); li++) {
            Coordinate[] cs = lineCoords.get(li);
            if (cs.length < 2) {
                continue;
            }
            for (int end = 0; end < 2; end++) {
                if (!freeEnd[li][end] || snapped[li][end]) {
                    continue;
                }
                int ei = end == 0 ? 0 : cs.length - 1;
                Coordinate p = cs[ei];
                if (coordinateDistance(coastGeometry, p) <= 1.0e-6) {
                    continue;
                }
                int cx = (int) Math.floor(p.x / cellSize);
                int cy = (int) Math.floor(p.y / cellSize);
                double bestDist = tolerance + 1.0e-9;
                EndpointSnap best = null;
                for (int gy = cy - 1; gy <= cy + 1; gy++) {
                    for (int gx = cx - 1; gx <= cx + 1; gx++) {
                        List<int[]> bucket = segmentGrid.get(packCell(gx, gy));
                        if (bucket == null) {
                            continue;
                        }
                        for (int[] ref : bucket) {
                            if (ref[0] == li) {
                                continue;
                            }
                            Coordinate[] tcs = lineCoords.get(ref[0]);
                            int si = ref[1];
                            if (si + 1 >= tcs.length) {
                                continue;
                            }
                            Coordinate a = tcs[si];
                            Coordinate b = tcs[si + 1];
                            double dx = b.x - a.x;
                            double dy = b.y - a.y;
                            double len2 = dx * dx + dy * dy;
                            double t = len2 <= 1.0e-12 ? 0.0
                                : ((p.x - a.x) * dx + (p.y - a.y) * dy) / len2;
                            if (t < 0.0) {
                                t = 0.0;
                            } else if (t > 1.0) {
                                t = 1.0;
                            }
                            double qx = a.x + t * dx;
                            double qy = a.y + t * dy;
                            double dist = Math.hypot(p.x - qx, p.y - qy);
                            if (dist < bestDist) {
                                bestDist = dist;
                                if (best == null) {
                                    best = new EndpointSnap();
                                }
                                best.lineIndex = li;
                                best.endIndex = ei;
                                best.targetLine = ref[0];
                                best.targetSeg = si;
                                best.t = t;
                                best.x = qx;
                                best.y = qy;
                            }
                        }
                    }
                }
                if (best != null && bestDist > 1.0e-9) {
                    boolean allowed = bestDist <= 1.0;
                    if (!allowed) {
                        double other = nearestOtherLineDistance(p.x, p.y, li,
                            best.targetLine, segmentGrid, lineCoords, cellSize,
                            2.0 * bestDist + 1.0e-6);
                        allowed = bestDist <= 0.5 * other;
                    }
                    if (allowed) {
                        snaps.add(best);
                        snapped[li][end] = true;
                    }
                }
            }
        }
        if (snaps.isEmpty()) {
            return;
        }
        Map<Integer, List<EndpointSnap>> byTarget = new LinkedHashMap<>();
        for (EndpointSnap snap : snaps) {
            byTarget.computeIfAbsent(snap.targetLine, k -> new ArrayList<>()).add(snap);
        }
        for (Map.Entry<Integer, List<EndpointSnap>> entry : byTarget.entrySet()) {
            int targetLine = entry.getKey();
            Coordinate[] cs = lineCoords.get(targetLine);
            List<EndpointSnap> list = entry.getValue();
            list.sort((a, b) -> {
                int compared = Integer.compare(a.targetSeg, b.targetSeg);
                if (compared != 0) {
                    return compared;
                }
                return Double.compare(a.t, b.t);
            });
            // 落在同一位置（0.5px 内）的多个吸附点合并成一个顶点，
            // 避免目标线上多出一串几乎重合的顶点、在它们之间留下针状小面。
            for (int i = 1; i < list.size(); i++) {
                EndpointSnap prev = list.get(i - 1);
                EndpointSnap cur = list.get(i);
                if (Math.hypot(cur.x - prev.x, cur.y - prev.y) <= 0.5) {
                    cur.x = prev.x;
                    cur.y = prev.y;
                    cur.targetSeg = prev.targetSeg;
                    cur.t = prev.t;
                }
            }
            List<Coordinate> rebuilt = new ArrayList<>(cs.length + list.size());
            rebuilt.add(cs[0]);
            int cursor = 0;
            for (int si = 0; si + 1 < cs.length; si++) {
                while (cursor < list.size() && list.get(cursor).targetSeg == si) {
                    EndpointSnap snap = list.get(cursor++);
                    Coordinate last = rebuilt.get(rebuilt.size() - 1);
                    if (!sameCoordinate(last, snap.x, snap.y)
                            && !sameCoordinate(cs[si + 1], snap.x, snap.y)) {
                        rebuilt.add(new Coordinate(snap.x, snap.y));
                    }
                }
                rebuilt.add(cs[si + 1]);
            }
            lineCoords.set(targetLine, rebuilt.toArray(new Coordinate[0]));
        }
        for (EndpointSnap snap : snaps) {
            Coordinate[] cs = lineCoords.get(snap.lineIndex);
            if (snap.endIndex < cs.length) {
                cs[snap.endIndex] = new Coordinate(snap.x, snap.y);
            }
        }
    }

    private static boolean sameCoordinate(Coordinate coordinate, double x, double y) {
        return Math.abs(coordinate.x - x) <= 1.0e-9
            && Math.abs(coordinate.y - y) <= 1.0e-9;
    }

    private static double coordinateDistance(Geometry geometry, Coordinate point) {
        try {
            return GF.createPoint(point).distance(geometry);
        } catch (RuntimeException ex) {
            return Double.POSITIVE_INFINITY;
        }
    }

    /**
     * 剩余悬空端点两两吸附（手绘断线 / 分块接缝）。
     *
     * <p>只做“互最近端点”配对（贪心，每个端点最多移动一次），不再用并查集
     * 传递聚类：传递聚类会把一条链上相距很近的端点全部并到同一个点，链可以
     * 跨越上百像素，密集小地块会被挤成共用同一个顶点的扇形碎块。</p>
     */
    private static void snapEndpointsTogether(
            List<Coordinate[]> lineCoords,
            boolean[][] freeEnd,
            boolean[][] snapped,
            Geometry coastGeometry,
            double tolerance,
            Map<Long, List<int[]>> segmentGrid,
            double cellSize) {
        List<int[]> endpoints = new ArrayList<>();
        for (int li = 0; li < lineCoords.size(); li++) {
            Coordinate[] cs = lineCoords.get(li);
            if (cs.length < 2) {
                continue;
            }
            for (int end = 0; end < 2; end++) {
                if (freeEnd[li][end] && !snapped[li][end]) {
                    endpoints.add(new int[]{li, end == 0 ? 0 : cs.length - 1});
                }
            }
        }
        int n = endpoints.size();
        if (n < 2) {
            return;
        }
        double gridSize = Math.max(0.5, tolerance);
        Map<Long, List<Integer>> grid = new HashMap<>();
        for (int i = 0; i < n; i++) {
            int[] e = endpoints.get(i);
            Coordinate p = lineCoords.get(e[0])[e[1]];
            grid.computeIfAbsent(cellKey(p.x, p.y, gridSize), k -> new ArrayList<>())
                .add(i);
        }
        int[] nearest = new int[n];
        double[] nearestDist = new double[n];
        Arrays.fill(nearest, -1);
        Arrays.fill(nearestDist, Double.POSITIVE_INFINITY);
        for (int i = 0; i < n; i++) {
            int[] ei = endpoints.get(i);
            Coordinate p = lineCoords.get(ei[0])[ei[1]];
            int cx = (int) Math.floor(p.x / gridSize);
            int cy = (int) Math.floor(p.y / gridSize);
            for (int gy = cy - 1; gy <= cy + 1; gy++) {
                for (int gx = cx - 1; gx <= cx + 1; gx++) {
                    List<Integer> bucket = grid.get(packCell(gx, gy));
                    if (bucket == null) {
                        continue;
                    }
                    for (int j : bucket) {
                        if (j == i) {
                            continue;
                        }
                        int[] ej = endpoints.get(j);
                        if (ej[0] == ei[0]) {
                            continue;
                        }
                        Coordinate q = lineCoords.get(ej[0])[ej[1]];
                        double d = p.distance(q);
                        if (d > 1.0e-9 && d <= tolerance && d < nearestDist[i]) {
                            nearestDist[i] = d;
                            nearest[i] = j;
                        }
                    }
                }
            }
        }
        List<int[]> pairs = new ArrayList<>();
        for (int i = 0; i < n; i++) {
            int j = nearest[i];
            if (j > i && nearest[j] == i) {
                pairs.add(new int[]{i, j});
            }
        }
        pairs.sort((a, b) -> Double.compare(nearestDist[a[0]], nearestDist[b[0]]));
        boolean[] used = new boolean[n];
        for (int[] pair : pairs) {
            int i = pair[0];
            int j = pair[1];
            if (used[i] || used[j]) {
                continue;
            }
            int[] ei = endpoints.get(i);
            int[] ej = endpoints.get(j);
            Coordinate p = lineCoords.get(ei[0])[ei[1]];
            Coordinate q = lineCoords.get(ej[0])[ej[1]];
            double d = p.distance(q);
            if (d > 1.0) {
                double other = nearestOtherLineDistance(p.x, p.y, ei[0], ej[0],
                    segmentGrid, lineCoords, cellSize, 2.0 * d + 1.0e-6);
                if (d > 0.5 * other) {
                    continue;
                }
            }
            double mx = (p.x + q.x) * 0.5;
            double my = (p.y + q.y) * 0.5;
            // 有一端贴在海陆边界上时保持不动，让另一端靠过去。
            if (coordinateDistance(coastGeometry, p) <= 0.5) {
                mx = p.x;
                my = p.y;
            } else if (coordinateDistance(coastGeometry, q) <= 0.5) {
                mx = q.x;
                my = q.y;
            }
            lineCoords.get(ei[0])[ei[1]] = new Coordinate(mx, my);
            lineCoords.get(ej[0])[ej[1]] = new Coordinate(mx, my);
            used[i] = true;
            used[j] = true;
        }
    }

    private static String segmentVertexKey(Coordinate c) {
        return Math.round(c.x * 1000.0) + "," + Math.round(c.y * 1000.0);
    }

    private static long cellKey(double x, double y, double cellSize) {
        int cx = (int) Math.floor(x / cellSize);
        int cy = (int) Math.floor(y / cellSize);
        return packCell(cx, cy);
    }

    private static long packCell(int cx, int cy) {
        return ((long) cx << 32) ^ (cy & 0xFFFFFFFFL);
    }

    private static int find(int[] parent, int value) {
        int root = value;
        while (parent[root] != root) {
            root = parent[root];
        }
        int current = value;
        while (parent[current] != current) {
            int next = parent[current];
            parent[current] = root;
            current = next;
        }
        return root;
    }

    private static void union(int[] parent, int a, int b) {
        int ra = find(parent, a);
        int rb = find(parent, b);
        if (ra != rb) {
            parent[rb] = ra;
        }
    }

    private static Partition polygonize(
            List<LineString> lines,
            Geometry land,
            double minArea,
            ProgressSink progress) {
        if (lines.isEmpty()) {
            return new Partition(Collections.emptyList(), 0);
        }
        status(progress, "正在节点化线网（" + lines.size() + " 条线）...");
        List<LineString> noded = new ArrayList<>();
        try {
            // 只做“节点化”（把所有线段在交点处打断），再按无向端点去重：
            // 手绘稿里常有沿原路描回去的重复笔画，节点化后同一段会出现两次，
            // 重复边会让 Polygonizer 的环遍历方向二义、丢地块；去重后结果与
            // UnaryUnionOp 的并集一致，但不用构造并集几何，内存小得多。
            List<SegmentString> segStrings = new ArrayList<>(lines.size());
            for (LineString line : lines) {
                segStrings.add(new NodedSegmentString(line.getCoordinates(), line));
            }
            MCIndexNoder noder = new MCIndexNoder();
            noder.setSegmentIntersector(
                new IntersectionAdder(new RobustLineIntersector()));
            noder.computeNodes(segStrings);
            Set<String> seenSegments = new HashSet<>();
            for (Object o : noder.getNodedSubstrings()) {
                Coordinate[] cs = ((SegmentString) o).getCoordinates();
                for (int i = 0; i + 1 < cs.length; i++) {
                    Coordinate a = cs[i];
                    Coordinate b = cs[i + 1];
                    if (a.x == b.x && a.y == b.y) {
                        continue;
                    }
                    String ka = segmentVertexKey(a);
                    String kb = segmentVertexKey(b);
                    String key = ka.compareTo(kb) <= 0 ? ka + "|" + kb : kb + "|" + ka;
                    if (seenSegments.add(key)) {
                        noded.add(GF.createLineString(new Coordinate[]{
                            new Coordinate(a.x, a.y), new Coordinate(b.x, b.y)}));
                    }
                }
            }
        } catch (RuntimeException ex) {
            noded.clear();
            noded.addAll(lines);
        }
        if (noded.isEmpty()) {
            return new Partition(Collections.emptyList(), 0);
        }
        status(progress, "正在提取闭合多边形（节点化后 " + noded.size() + " 条线段）...");
        Partition partition = polygonizeRaw(noded, land, minArea);
        if (partition.gapHolesFilled > 0) {
            status(progress, "已自动修复 " + partition.gapHolesFilled
                + " 个地块交界处缝隙（合计 "
                + formatNumber(partition.gapAreaFilled) + " px²）");
        }
        return partition;
    }

    private static Partition polygonizeRaw(
            List<LineString> lines,
            Geometry land,
            double minArea) {
        Polygonizer polygonizer = new Polygonizer();
        for (LineString line : lines) {
            try {
                polygonizer.add(line);
            } catch (RuntimeException ignored) {
                // 跳过异常线段
            }
        }
        Collection<Polygon> raw = polygonizer.getPolygons();
        Collection<?> dangleCollection = polygonizer.getDangles();
        int dangles = dangleCollection == null ? 0 : dangleCollection.size();
        List<Polygon> result = new ArrayList<>();
        Set<String> seen = new HashSet<>();
        boolean simpleRectLand = isSimpleRectangleLand(land);
        Envelope landEnv = land == null ? null : land.getEnvelopeInternal();
        PreparedGeometry preparedLand = null;
        if (land != null && !simpleRectLand) {
            preparedLand = PreparedGeometryFactory.prepare(land);
        }
        double[] maxRejectedArea = {0.0};
        for (Polygon polygon : raw) {
            normalizePolygon(polygon, land, simpleRectLand, landEnv,
                preparedLand, minArea, result, seen, maxRejectedArea);
        }
        if (!result.isEmpty()) {
            result = fixHoles(result, Math.max(16.0, minArea));
        }
        raw = null;
        polygonizer = null;
        seen.clear();
        if (!result.isEmpty()) {
            // 被面积/细长过滤掉的小面本身就是平面剖分的一部分，丢掉就会在
            // 三叉接头处留下空洞；这里按“共享边最长的相邻地块”把它们补回去。
            double gapLimit = Math.max(
                CoverageGapFiller.DEFAULT_MAX_GAP_AREA,
                maxRejectedArea[0] * 2.0);
            CoverageGapFiller.Result gapResult =
                CoverageGapFiller.fill(result, gapLimit);
            if (gapResult.getFilledHoles() > 0) {
                result = gapResult.getPolygons();
                return new Partition(result, dangles,
                    gapResult.getFilledHoles(), gapResult.getFilledArea());
            }
        }
        return new Partition(result, dangles, 0, 0.0);
    }

    /**
     * 处理地块内部孔洞（飞地 / 湖泊 / 针孔伪影）：
     * <ul>
     *   <li>孔洞里若还套着一个保留下来的地块（飞地），必须保留孔洞，
     *       否则外围地块会把飞地整个盖住（面积重叠、飞地看不见）；</li>
     *   <li>没套地块、且面积很小的孔洞是骨架交叉处的针孔伪影，填掉；</li>
     *   <li>其余较大的孔洞（湖泊等）保留。</li>
     * </ul>
     */
    private static List<Polygon> fixHoles(List<Polygon> polygons, double minHoleArea) {
        int n = polygons.size();
        double cell = 64.0;
        Map<Long, List<Integer>> grid = new HashMap<>();
        Point[] interior = new Point[n];
        boolean anyHole = false;
        for (int i = 0; i < n; i++) {
            Polygon p = polygons.get(i);
            if (p.getNumInteriorRing() > 0) {
                anyHole = true;
            }
            Point pt = p.getInteriorPoint();
            interior[i] = pt;
            int cx = (int) Math.floor(pt.getX() / cell);
            int cy = (int) Math.floor(pt.getY() / cell);
            grid.computeIfAbsent(packCell(cx, cy), k -> new ArrayList<>()).add(i);
        }
        if (!anyHole) {
            return polygons;
        }
        List<Polygon> result = new ArrayList<>(n);
        for (int i = 0; i < n; i++) {
            Polygon polygon = polygons.get(i);
            int holeCount = polygon.getNumInteriorRing();
            if (holeCount == 0) {
                result.add(polygon);
                continue;
            }
            List<LinearRing> keep = new ArrayList<>(holeCount);
            for (int h = 0; h < holeCount; h++) {
                LinearRing ring = polygon.getInteriorRingN(h);
                Polygon hole = GF.createPolygon(ring);
                if (hole.getArea() >= minHoleArea
                        || holeContainsPlot(hole, i, interior, grid, cell)) {
                    keep.add(ring);
                }
            }
            if (keep.size() == holeCount) {
                result.add(polygon);
                continue;
            }
            Polygon rebuilt = GF.createPolygon(polygon.getExteriorRing(),
                keep.toArray(new LinearRing[0]));
            result.add(rebuilt.isValid() ? rebuilt : polygon);
        }
        return result;
    }

    private static boolean holeContainsPlot(
            Polygon hole, int selfIndex, Point[] interior,
            Map<Long, List<Integer>> grid, double cell) {
        Envelope env = hole.getEnvelopeInternal();
        int x0 = (int) Math.floor(env.getMinX() / cell);
        int x1 = (int) Math.floor(env.getMaxX() / cell);
        int y0 = (int) Math.floor(env.getMinY() / cell);
        int y1 = (int) Math.floor(env.getMaxY() / cell);
        for (int gx = x0; gx <= x1; gx++) {
            for (int gy = y0; gy <= y1; gy++) {
                List<Integer> bucket = grid.get(packCell(gx, gy));
                if (bucket == null) {
                    continue;
                }
                for (int idx : bucket) {
                    if (idx == selfIndex) {
                        continue;
                    }
                    Point pt = interior[idx];
                    if (pt.getX() < env.getMinX() || pt.getX() > env.getMaxX()
                            || pt.getY() < env.getMinY() || pt.getY() > env.getMaxY()) {
                        continue;
                    }
                    if (hole.covers(pt)) {
                        return true;
                    }
                }
            }
        }
        return false;
    }

    /** 陆地范围是否就是一个轴对齐矩形（未指定海岸线时的画布边框）。 */
    private static boolean isSimpleRectangleLand(Geometry land) {
        if (!(land instanceof Polygon)) {
            return false;
        }
        Polygon polygon = (Polygon) land;
        if (polygon.getNumInteriorRing() != 0) {
            return false;
        }
        if (polygon.getExteriorRing().getNumPoints() > 6) {
            return false;
        }
        Envelope env = polygon.getEnvelopeInternal();
        double bboxArea = env.getWidth() * env.getHeight();
        return bboxArea > 0.0
            && Math.abs(polygon.getArea() - bboxArea) <= bboxArea * 1.0e-6;
    }

    /**
     * 判断多边形化结果是否只是“整块陆地/画布被原样返回”的退化结果：
     * 当线网中仍有悬空线、且结果只有一个与陆地等面积的多边形时，说明省界线
     * 根本没有参与分割，JTS Polygonizer 只是把闭合的外轮廓当成了一个地块。
     */
    private static boolean isDegeneratePartition(
            List<Polygon> polygons,
            int dangles,
            Geometry land,
            List<LineString> clipped) {
        if (polygons == null || polygons.isEmpty() || clipped.isEmpty()) {
            return true;
        }
        double landArea = land == null ? 0.0 : land.getArea();
        if (polygons.size() == 1 && landArea > 0.0) {
            Polygon only = polygons.get(0);
            boolean coversLand = Math.abs(only.getArea() - landArea)
                <= Math.max(1.0, landArea * 0.005);
            if (coversLand && dangles > 0) {
                return true;
            }
        }
        return false;
    }

    /**
     * 未指定海岸线底图时，画布矩形是人为外框；把包含两个及以上画布角点的
     * “外部区域”多边形剔除，避免整张画布被输出成一个方形地块。
     */
    private static List<Polygon> dropCanvasExterior(
            List<Polygon> polygons, int width, int height) {
        List<Polygon> result = new ArrayList<>();
        Coordinate[] corners = {
            new Coordinate(0, 0),
            new Coordinate(width, 0),
            new Coordinate(width, height),
            new Coordinate(0, height)
        };
        for (Polygon polygon : polygons) {
            int covered = 0;
            for (Coordinate corner : corners) {
                try {
                    if (polygon.covers(GF.createPoint(corner))) {
                        covered++;
                    }
                } catch (RuntimeException ignored) {
                    // 忽略拓扑异常
                }
            }
            if (covered >= 2) {
                continue;
            }
            result.add(polygon);
        }
        return result;
    }

    /**
     * 矢量路径只得到一个大矩形（典型的画布边框/裁剪框工作路径）时视为可疑结果，
     * 不应直接当成唯一地块返回。
     */
    private static boolean isSuspiciousVectorResult(
            List<PlotObject> plots, PsdReader.Header header) {
        if (plots.size() != 1) {
            return false;
        }
        PlotObject plot = plots.get(0);
        Rectangle2D bounds = plot.getBounds();
        if (bounds == null || plot.getPointCount() > 5) {
            return false;
        }
        double bboxArea = bounds.getWidth() * bounds.getHeight();
        if (bboxArea <= 0.0) {
            return false;
        }
        double area = plot.getArea();
        boolean axisAligned = Math.abs(area - bboxArea) <= bboxArea * 0.02;
        double canvasArea = (double) header.width * (double) header.height;
        return axisAligned && bboxArea >= canvasArea * 0.25;
    }

    private static String formatNumber(double value) {
        return String.format(java.util.Locale.ROOT, "%.1f", value);
    }

    private static void normalizePolygon(
            Polygon polygon,
            Geometry land,
            boolean simpleRectLand,
            Envelope landEnv,
            PreparedGeometry preparedLand,
            double minArea,
            List<Polygon> output,
            Set<String> seen,
            double[] maxRejectedArea) {
        if (polygon == null || polygon.isEmpty()) {
            return;
        }
        List<Polygon> candidates = new ArrayList<>();
        if (polygon.isValid()) {
            candidates.add(polygon);
        } else {
            try {
                candidates.addAll(extractPolygons(polygon.buffer(0)));
            } catch (RuntimeException ignored) {
                return;
            }
        }
        for (Polygon candidate : candidates) {
            if (!candidate.isValid()) {
                continue;
            }
            if (candidate.getArea() < minArea) {
                maxRejectedArea[0] = Math.max(maxRejectedArea[0], candidate.getArea());
                continue;
            }
            if (land != null) {
                if (simpleRectLand && landEnv != null) {
                    Envelope ce = candidate.getEnvelopeInternal();
                    if (ce.getMinX() >= landEnv.getMinX() - 1.0e-7
                            && ce.getMinY() >= landEnv.getMinY() - 1.0e-7
                            && ce.getMaxX() <= landEnv.getMaxX() + 1.0e-7
                            && ce.getMaxY() <= landEnv.getMaxY() + 1.0e-7) {
                        addPolygonIfNew(candidate, minArea, output, seen, maxRejectedArea);
                        continue;
                    }
                } else if (preparedLand != null) {
                    // 海岸线底图轮廓已参与多边形化（或线稿自带海岸线），
                    // 这里只需判断多边形内部点是否落在陆地内：海洋区域整体丢弃，
                    // 不再对每个多边形做与陆地多边形的叠置裁剪。
                    Point interior = candidate.getInteriorPoint();
                    if (!preparedLand.covers(interior)) {
                        continue;
                    }
                    addPolygonIfNew(candidate, minArea, output, seen, maxRejectedArea);
                    continue;
                }
                try {
                    Geometry intersection = candidate.intersection(land);
                    List<Polygon> inside = extractPolygons(intersection);
                    if (inside.isEmpty()) {
                        continue;
                    }
                    for (Polygon piece : inside) {
                        addPolygonIfNew(piece, minArea, output, seen, maxRejectedArea);
                    }
                    continue;
                } catch (RuntimeException ex) {
                    continue;
                }
            }
            addPolygonIfNew(candidate, minArea, output, seen, maxRejectedArea);
        }
    }

    private static void addPolygonIfNew(
            Polygon polygon, double minArea,
            List<Polygon> output, Set<String> seen,
            double[] maxRejectedArea) {
        if (polygon == null || !polygon.isValid()) {
            return;
        }
        if (polygon.getArea() < minArea) {
            maxRejectedArea[0] = Math.max(maxRejectedArea[0], polygon.getArea());
            return;
        }
        // 过滤交叉点处的针状碎面：内切圆半径（2*面积/周长）不足 0.75px 的多边形
        // 是粗线骨架在 X/T 接头处偏移产生的细缝，不是真实地块。
        double perimeter = polygon.getLength();
        if (perimeter > 0.0
                && (2.0 * polygon.getArea() / perimeter) < 0.75) {
            maxRejectedArea[0] = Math.max(maxRejectedArea[0], polygon.getArea());
            return;
        }
        Envelope env = polygon.getEnvelopeInternal();
        String key = String.format(java.util.Locale.ROOT,
            "%.2f,%.2f,%.2f,%.2f,%.2f",
            env.getMinX(), env.getMinY(), env.getMaxX(), env.getMaxY(),
            polygon.getArea());
        if (seen.add(key)) {
            output.add(polygon);
        }
    }

    private static List<Polygon> extractPolygons(Geometry geometry) {
        List<Polygon> result = new ArrayList<>();
        collectPolygons(geometry, result);
        return result;
    }

    private static void collectPolygons(Geometry geometry, List<Polygon> output) {
        if (geometry == null || geometry.isEmpty()) {
            return;
        }
        if (geometry instanceof Polygon) {
            output.add((Polygon) geometry);
            return;
        }
        if (geometry instanceof GeometryCollection) {
            for (int i = 0; i < geometry.getNumGeometries(); i++) {
                collectPolygons(geometry.getGeometryN(i), output);
            }
        }
    }

    private static void collectLineStrings(Geometry geometry, List<LineString> output) {
        if (geometry == null || geometry.isEmpty()) {
            return;
        }
        if (geometry instanceof LineString) {
            output.add((LineString) geometry);
            return;
        }
        if (geometry instanceof GeometryCollection) {
            for (int i = 0; i < geometry.getNumGeometries(); i++) {
                collectLineStrings(geometry.getGeometryN(i), output);
            }
        }
    }

    // ------------------------------------------------------------------
    // Plot creation + adjacency
    // ------------------------------------------------------------------

    private static List<PlotObject> polygonsToPlots(
            List<Polygon> polygons, String sourceLayer, double minArea,
            PsdReader.RgbGrid seaLandGrid, ProgressSink progress) {
        List<Polygon> filtered = new ArrayList<>();
        for (Polygon polygon : polygons) {
            if (polygon != null && polygon.isValid()
                    && polygon.getArea() >= minArea) {
                filtered.add(polygon);
            }
        }
        filtered.sort((a, b) -> {
            int compared = Double.compare(
                a.getEnvelopeInternal().getMinY(),
                b.getEnvelopeInternal().getMinY());
            if (compared != 0) {
                return compared;
            }
            compared = Double.compare(
                a.getEnvelopeInternal().getMinX(),
                b.getEnvelopeInternal().getMinX());
            if (compared != 0) {
                return compared;
            }
            return Double.compare(b.getArea(), a.getArea());
        });
        if (filtered.isEmpty()) {
            return Collections.emptyList();
        }
        boolean[] waterFlags = classifyWaterPolygons(
            filtered, seaLandGrid, progress);
        List<PlotObject> plots = new ArrayList<>(filtered.size());
        for (int i = 0; i < filtered.size(); i++) {
            Polygon polygon = filtered.get(i);
            boolean water = waterFlags[i];
            PlotObject plot = new PlotObject(i);
            plot.setName("Province_" + (i + 1));
            plot.setType(water ? PlotType.WATER : PlotType.LAND);
            int rgb;
            if (water) {
                // 海洋地块统一用深浅不一的蓝色系，方便在编辑器与导出的省份图里区分海陆。
                float hue = 0.54f + (float) (((i * 0.618033988749895) % 1.0) * 0.12);
                float sat = 0.45f + (float) ((i % 5) * 0.06);
                float bri = 0.55f + (float) ((i % 4) * 0.09);
                rgb = Color.HSBtoRGB(hue, sat, bri) & 0xFFFFFF;
            } else {
                float hue = (float) ((i * 0.618033988749895) % 1.0);
                rgb = Color.HSBtoRGB(hue, 0.45f, 0.86f) & 0xFFFFFF;
            }
            plot.setColorRGB(rgb);
            plot.setBoundaryPoints(ringToPoints(polygon.getExteriorRing()));
            List<List<Point2D.Double>> holes = new ArrayList<>();
            for (int h = 0; h < polygon.getNumInteriorRing(); h++) {
                List<Point2D.Double> hole =
                    ringToPoints(polygon.getInteriorRingN(h));
                if (hole.size() >= 3) {
                    holes.add(hole);
                }
            }
            plot.setHoleBoundaryPoints(holes);
            plot.setProperty("provinceId", i + 1);
            plot.setProperty("provinceType", water ? "sea" : "land");
            plot.setProperty("terrainType", water ? "sea" : "");
            plot.setProperty("source", "psd");
            plot.setProperty("sourceLayer", sourceLayer);
            plots.add(plot);
        }
        applyAdjacency(plots, filtered);
        return plots;
    }

    // ------------------------------------------------------------------
    // Sea / land classification
    // ------------------------------------------------------------------

    /**
     * 检查海陆参考底图的采样网格：没有任何海水颜色（例如纯白/灰度底图）时
     * 返回 null，调用方按“全部陆地”处理，不改变原有行为。
     */
    private static PsdReader.RgbGrid checkSeaLandGrid(
            PsdReader.RgbGrid grid, String layerName, ProgressSink progress) {
        if (grid == null || grid.pixels.length == 0) {
            status(progress, "海陆参考底图 \"" + layerName + "\" 无法采样 RGB，已跳过海陆判定。");
            return null;
        }
        int total = 0;
        int water = 0;
        for (int rgb : grid.pixels) {
            if (rgb < 0) {
                continue;
            }
            total++;
            if (isWaterColor(rgb)) {
                water++;
            }
        }
        if (total == 0 || water == 0) {
            status(progress, "海陆参考底图 \"" + layerName
                + "\" 没有识别到海水颜色，跳过海陆判定（全部按陆地处理）。");
            return null;
        }
        double ratio = water * 100.0 / total;
        if (ratio < 1.0) {
            status(progress, "提示：海陆参考底图 \"" + layerName + "\" 只有 "
                + formatNumber(ratio) + "% 的像素像海水，请确认底图是否为卫星/彩色地图。");
        }
        status(progress, "海陆参考底图 \"" + layerName + "\" 采样完成：海水约占 "
            + formatNumber(ratio) + "%（网格 " + grid.gridWidth + "x"
            + grid.gridHeight + "，步长 " + grid.step + "px）");
        return grid;
    }

    /**
     * 判定每个多边形是海洋还是陆地：用扫描线把采样网格中落在多边形内部的格点
     * 逐行统计，海水格点占多数（≥50%）即为海洋。比逐点调用 JTS contains 快得多，
     * 32,000+ 地块的世界地图只需百毫秒级。
     */
    private static boolean[] classifyWaterPolygons(
            List<Polygon> polygons, PsdReader.RgbGrid grid, ProgressSink progress) {
        boolean[] water = new boolean[polygons.size()];
        if (grid == null || polygons.isEmpty()) {
            return water;
        }
        long start = System.currentTimeMillis();
        int waterCount = 0;
        for (int i = 0; i < polygons.size(); i++) {
            if (polygonIsMostlyWater(polygons.get(i), grid)) {
                water[i] = true;
                waterCount++;
            }
        }
        status(progress, "海陆判定完成：海洋地块 " + waterCount + " / "
            + polygons.size() + "（" + (System.currentTimeMillis() - start) + "ms）");
        return water;
    }

    private static boolean polygonIsMostlyWater(
            Polygon polygon, PsdReader.RgbGrid grid) {
        int step = grid.step;
        int gw = grid.gridWidth;
        int gh = grid.gridHeight;
        Envelope env = polygon.getEnvelopeInternal();
        double half = step * 0.5;
        int gyStart = (int) Math.ceil((env.getMinY() - grid.top - half) / step);
        int gyEnd = (int) Math.ceil((env.getMaxY() - grid.top - half) / step) - 1;
        gyStart = Math.max(0, gyStart);
        gyEnd = Math.min(gh - 1, gyEnd);
        int samples = 0;
        int waterSamples = 0;
        if (gyStart <= gyEnd) {
            double[] crossings = new double[64];
            int ringCount = 1 + polygon.getNumInteriorRing();
            for (int gy = gyStart; gy <= gyEnd; gy++) {
                double y = grid.top + gy * step + half;
                int crossCount = 0;
                for (int r = 0; r < ringCount; r++) {
                    Coordinate[] coords = r == 0
                        ? polygon.getExteriorRing().getCoordinates()
                        : polygon.getInteriorRingN(r - 1).getCoordinates();
                    for (int k = 0; k + 1 < coords.length; k++) {
                        double y1 = coords[k].y;
                        double y2 = coords[k + 1].y;
                        // 半开区间规则：避免顶点处重复计交
                        if ((y1 <= y && y2 > y) || (y2 <= y && y1 > y)) {
                            double x1 = coords[k].x;
                            double x2 = coords[k + 1].x;
                            double x = x1 + (y - y1) * (x2 - x1) / (y2 - y1);
                            if (crossCount == crossings.length) {
                                crossings = Arrays.copyOf(
                                    crossings, crossings.length * 2);
                            }
                            crossings[crossCount++] = x;
                        }
                    }
                }
                if (crossCount < 2) {
                    continue;
                }
                Arrays.sort(crossings, 0, crossCount);
                int rowBase = gy * gw;
                for (int k = 0; k + 1 < crossCount; k += 2) {
                    double xa = crossings[k];
                    double xb = crossings[k + 1];
                    if (xb <= xa) {
                        continue;
                    }
                    int gxStart = (int) Math.ceil((xa - grid.left - half) / step);
                    int gxEnd = (int) Math.ceil((xb - grid.left - half) / step) - 1;
                    gxStart = Math.max(0, gxStart);
                    gxEnd = Math.min(gw - 1, gxEnd);
                    for (int gx = gxStart; gx <= gxEnd; gx++) {
                        int rgb = grid.pixels[rowBase + gx];
                        if (rgb < 0) {
                            continue;
                        }
                        samples++;
                        if (isWaterColor(rgb)) {
                            waterSamples++;
                        }
                    }
                }
            }
        }
        if (samples == 0) {
            // 地块比采样格还小：用几何内点所在格的颜色判定。
            Point inside = polygon.getInteriorPoint();
            int rgb = grid.rgbAt(inside.getX(), inside.getY());
            if (rgb < 0) {
                return false;
            }
            samples = 1;
            if (isWaterColor(rgb)) {
                waterSamples = 1;
            }
        }
        return waterSamples > 0 && waterSamples * 2 >= samples;
    }

    /**
     * 卫星/彩色底图的海水颜色判定：深海是低亮度深蓝黑（蓝色分量高于红色），
     * 近岸浅海或手绘蓝色海洋呈明显蓝色调；陆地植被/荒漠/冰雪的蓝色分量不占优。
     */
    static boolean isWaterColor(int rgb) {
        if (rgb < 0) {
            return false;
        }
        int r = (rgb >> 16) & 0xFF;
        int g = (rgb >> 8) & 0xFF;
        int b = rgb & 0xFF;
        int lum = (r * 299 + g * 587 + b * 114) / 1000;
        if (lum < 50 && b > r + 4 && b + 6 >= g) {
            return true;
        }
        if (lum < 205 && b > r + 30 && b > g + 5) {
            return true;
        }
        return false;
    }

    /**
     * 计算地块邻接关系。多边形来自同一个 Polygonizer，相邻地块共享完全相同的
     * 边界线段；按“端点量化后的无向边”做哈希即可 O(总顶点数) 得到邻接，
     * 避免对每对候选多边形做几何求交（上万个地块时会慢到无法接受）。
     */
    private static void applyAdjacency(
            List<PlotObject> plots, List<Polygon> polygons) {
        int count = polygons.size();
        if (count < 2) {
            return;
        }
        long edgeCount = 0;
        for (Polygon polygon : polygons) {
            edgeCount += polygon.getExteriorRing().getNumPoints();
            for (int h = 0; h < polygon.getNumInteriorRing(); h++) {
                edgeCount += polygon.getInteriorRingN(h).getNumPoints();
            }
        }
        EdgeMap edges = new EdgeMap((int) Math.min(Integer.MAX_VALUE / 4, edgeCount));
        for (int i = 0; i < count; i++) {
            Polygon polygon = polygons.get(i);
            addRingEdges(edges, polygon.getExteriorRing().getCoordinates(), i, plots);
            for (int h = 0; h < polygon.getNumInteriorRing(); h++) {
                addRingEdges(edges,
                    polygon.getInteriorRingN(h).getCoordinates(), i, plots);
            }
        }
    }

    private static void addRingEdges(
            EdgeMap edges, Coordinate[] coords, int plotIndex, List<PlotObject> plots) {
        int n = coords.length;
        if (n < 2) {
            return;
        }
        for (int i = 0; i + 1 < n; i++) {
            Coordinate a = coords[i];
            Coordinate b = coords[i + 1];
            if (a.x == b.x && a.y == b.y) {
                continue;
            }
            long key = edgeKey(a.x, a.y, b.x, b.y);
            int owner = edges.put(key, plotIndex);
            if (owner >= 0 && owner != plotIndex) {
                plots.get(plotIndex).addNeighbor(plots.get(owner).getId());
                plots.get(owner).addNeighbor(plots.get(plotIndex).getId());
            }
        }
    }

    /** 坐标量化到 0.5px（16 位），一条无向边打包进一个 long。 */
    private static long edgeKey(double x1, double y1, double x2, double y2) {
        int qx1 = quantize(x1);
        int qy1 = quantize(y1);
        int qx2 = quantize(x2);
        int qy2 = quantize(y2);
        long p1 = ((long) qx1 << 16) | (long) qy1;
        long p2 = ((long) qx2 << 16) | (long) qy2;
        if (p1 > p2) {
            long tmp = p1;
            p1 = p2;
            p2 = tmp;
        }
        return (p1 << 32) | (p2 & 0xFFFFFFFFL);
    }

    private static int quantize(double value) {
        long q = Math.round(value * 2.0) + 64L;
        if (q < 0L) {
            return 0;
        }
        if (q > 65535L) {
            return 65535;
        }
        return (int) q;
    }

    /** 无向边 -> 首个所属地块下标 的原始 long 哈希表（开放寻址）。 */
    private static final class EdgeMap {
        private final long[] keys;
        private final int[] owners;
        private final int mask;

        EdgeMap(int expected) {
            int capacity = 16;
            long needed = Math.max(16L, (long) expected * 2L);
            while (capacity < needed && capacity < (1 << 29)) {
                capacity <<= 1;
            }
            keys = new long[capacity];
            owners = new int[capacity];
            Arrays.fill(owners, -1);
            mask = capacity - 1;
        }

        int put(long key, int owner) {
            int slot = mix(key) & mask;
            while (true) {
                int existing = owners[slot];
                if (existing == -1) {
                    keys[slot] = key;
                    owners[slot] = owner;
                    return -1;
                }
                if (keys[slot] == key) {
                    return existing;
                }
                slot = (slot + 1) & mask;
            }
        }

        private static int mix(long z) {
            z = (z ^ (z >>> 33)) * 0xff51afd7ed558ccdL;
            z = (z ^ (z >>> 33)) * 0xc4ceb9fe1a85ec53L;
            return (int) (z ^ (z >>> 33));
        }
    }

    private static List<Point2D.Double> ringToPoints(LineString ring) {
        Coordinate[] coords = ring.getCoordinates();
        int count = coords.length;
        if (count > 1 && coords[0].equals2D(coords[count - 1])) {
            count--;
        }
        List<Point2D.Double> points = new ArrayList<>(count);
        for (int i = 0; i < count; i++) {
            points.add(new Point2D.Double(coords[i].x, coords[i].y));
        }
        return points;
    }

    // ------------------------------------------------------------------
    // Geometry / point helpers
    // ------------------------------------------------------------------

    /**
     * 把多个手绘省界图层的二值掩码合并为一份（坐标对齐到联合包围盒）。
     * 各图层覆盖范围不同也能正确合并；尺寸完全一致时直接按位 OR。
     */
    private static PsdReader.Mask mergeBoundaryMasks(
            PsdReader reader, List<PsdReader.Layer> layers,
            ProgressSink progress) throws IOException {
        int left = Integer.MAX_VALUE;
        int top = Integer.MAX_VALUE;
        int right = Integer.MIN_VALUE;
        int bottom = Integer.MIN_VALUE;
        List<PsdReader.Layer> validLayers = new ArrayList<>();
        for (PsdReader.Layer layer : layers) {
            if (layer.width() <= 0 || layer.height() <= 0) {
                continue;
            }
            validLayers.add(layer);
            left = Math.min(left, layer.left);
            top = Math.min(top, layer.top);
            right = Math.max(right, layer.right);
            bottom = Math.max(bottom, layer.bottom);
        }
        if (validLayers.isEmpty()) {
            return new PsdReader.Mask(0, 0, 0, 0, new BitSet(0), false);
        }
        int width = right - left;
        int height = bottom - top;
        long pixelCount = (long) width * (long) height;
        if (pixelCount > Integer.MAX_VALUE - 8L) {
            throw new IOException("多个手绘省界图层合并后的尺寸过大: "
                + width + "x" + height);
        }
        if (validLayers.size() > 1) {
            status(progress, "合并 " + validLayers.size() + " 个手绘省界图层："
                + joinLayerNames(validLayers));
        }
        BitSet merged = new BitSet((int) pixelCount);
        boolean photographic = false;
        for (PsdReader.Layer layer : validLayers) {
            PsdReader.Mask mask = reader.decodeLayerMask(layer);
            if (mask.isEmpty()) {
                continue;
            }
            photographic |= mask.photographic;
            int dx = mask.left - left;
            int dy = mask.top - top;
            if (dx == 0 && dy == 0 && mask.width == width
                    && mask.height == height) {
                merged.or(mask.bits);
                continue;
            }
            for (int i = mask.bits.nextSetBit(0); i >= 0;
                    i = mask.bits.nextSetBit(i + 1)) {
                int x = i % mask.width + dx;
                int y = i / mask.width + dy;
                if (x >= 0 && y >= 0 && x < width && y < height) {
                    merged.set(y * width + x);
                }
            }
        }
        return new PsdReader.Mask(left, top, width, height, merged,
            photographic);
    }

    private static String joinLayerNames(List<PsdReader.Layer> layers) {
        StringBuilder sb = new StringBuilder();
        for (PsdReader.Layer layer : layers) {
            if (sb.length() > 0) {
                sb.append("、");
            }
            sb.append(layer.name);
        }
        return sb.toString();
    }

    private static String normalizeCoastPriority(String value) {
        if (value == null) {
            return PsdMapFormat.COAST_PRIORITY_MANUAL;
        }
        String text = value.trim().toLowerCase(Locale.ROOT);
        if (text.isEmpty()) {
            return PsdMapFormat.COAST_PRIORITY_MANUAL;
        }
        if (text.contains("sat") || text.contains("卫星")
                || text.contains("底图")) {
            return PsdMapFormat.COAST_PRIORITY_SATELLITE;
        }
        if (text.contains("auto") || text.contains("自动")) {
            return PsdMapFormat.COAST_PRIORITY_AUTO;
        }
        return PsdMapFormat.COAST_PRIORITY_MANUAL;
    }

    private static String coastPriorityLabel(String priority) {
        if (PsdMapFormat.COAST_PRIORITY_SATELLITE.equals(priority)) {
            return "卫星底图优先";
        }
        if (PsdMapFormat.COAST_PRIORITY_AUTO.equals(priority)) {
            return "自动";
        }
        return "手绘优先";
    }

    private static PsdReader.Layer findLayer(PsdReader reader, String name) {
        for (PsdReader.Layer layer : reader.getLayers()) {
            if (name.equals(layer.name)) {
                return layer;
            }
        }
        for (PsdReader.Layer layer : reader.getLayers()) {
            if (name.equalsIgnoreCase(layer.name)) {
                return layer;
            }
        }
        return null;
    }

    private static String layerNames(PsdReader reader) {
        StringBuilder sb = new StringBuilder();
        for (PsdReader.Layer layer : reader.getLayers()) {
            if (sb.length() > 0) {
                sb.append("、");
            }
            sb.append(layer.name);
            if (!layer.visible) {
                sb.append("(隐藏)");
            }
        }
        return sb.length() == 0 ? "(无图层)" : sb.toString();
    }

    private static Coordinate[] toCoordinates(List<Point2D.Double> points) {
        Coordinate[] coords = new Coordinate[points.size()];
        for (int i = 0; i < points.size(); i++) {
            Point2D.Double p = points.get(i);
            coords[i] = new Coordinate(p.x, p.y);
        }
        return coords;
    }

    private static Coordinate[] toClosedCoordinates(List<Point2D.Double> points) {
        if (points.isEmpty()) {
            return new Coordinate[0];
        }
        boolean closed = samePoint(points.get(0), points.get(points.size() - 1));
        Coordinate[] coords = new Coordinate[points.size() + (closed ? 0 : 1)];
        for (int i = 0; i < points.size(); i++) {
            Point2D.Double p = points.get(i);
            coords[i] = new Coordinate(p.x, p.y);
        }
        if (!closed) {
            coords[coords.length - 1] = new Coordinate(
                points.get(0).x, points.get(0).y);
        }
        return coords;
    }

    private static List<Point2D.Double> toPointList(LineString line) {
        Coordinate[] coords = line.getCoordinates();
        List<Point2D.Double> points = new ArrayList<>(coords.length);
        for (Coordinate c : coords) {
            points.add(new Point2D.Double(c.x, c.y));
        }
        return points;
    }

    private static boolean samePoint(Point2D.Double a, Point2D.Double b) {
        return a != null && b != null
            && Math.abs(a.x - b.x) <= 1.0e-9
            && Math.abs(a.y - b.y) <= 1.0e-9;
    }

    private static void addPoint(List<Point2D.Double> points, Point2D.Double point) {
        if (points.isEmpty()
                || !samePoint(points.get(points.size() - 1), point)) {
            points.add(point);
        }
    }

    private static List<Point2D.Double> removeDuplicatePoints(
            List<Point2D.Double> points) {
        List<Point2D.Double> result = new ArrayList<>(points.size());
        for (Point2D.Double point : points) {
            if (result.isEmpty()
                    || !samePoint(result.get(result.size() - 1), point)) {
                result.add(point);
            }
        }
        if (result.size() > 1
                && samePoint(result.get(0), result.get(result.size() - 1))) {
            result.remove(result.size() - 1);
        }
        return result;
    }

    private static List<Point2D.Double> douglasPeucker(
            List<Point2D.Double> points, double tolerance) {
        if (points.size() <= 2) {
            return new ArrayList<>(points);
        }
        boolean[] keep = new boolean[points.size()];
        keep[0] = true;
        keep[points.size() - 1] = true;
        markDouglasPeucker(points, 0, points.size() - 1, tolerance * tolerance, keep);
        List<Point2D.Double> result = new ArrayList<>();
        for (int i = 0; i < points.size(); i++) {
            if (keep[i]) {
                result.add(points.get(i));
            }
        }
        return result;
    }

    private static void markDouglasPeucker(
            List<Point2D.Double> points, int start, int end,
            double toleranceSquared, boolean[] keep) {
        if (end <= start + 1) {
            return;
        }
        Point2D.Double first = points.get(start);
        Point2D.Double last = points.get(end);
        double dx = last.x - first.x;
        double dy = last.y - first.y;
        double lengthSquared = dx * dx + dy * dy;
        int farthest = -1;
        double farthestDistance = toleranceSquared;
        for (int i = start + 1; i < end; i++) {
            Point2D.Double p = points.get(i);
            double distance;
            if (lengthSquared <= 1.0e-18) {
                distance = p.distanceSq(first);
            } else {
                double t = ((p.x - first.x) * dx + (p.y - first.y) * dy)
                    / lengthSquared;
                t = Math.max(0.0, Math.min(1.0, t));
                double px = first.x + t * dx;
                double py = first.y + t * dy;
                distance = (p.x - px) * (p.x - px) + (p.y - py) * (p.y - py);
            }
            if (distance > farthestDistance) {
                farthestDistance = distance;
                farthest = i;
            }
        }
        if (farthest < 0) {
            return;
        }
        keep[farthest] = true;
        markDouglasPeucker(points, start, farthest, toleranceSquared, keep);
        markDouglasPeucker(points, farthest, end, toleranceSquared, keep);
    }

    private static List<Point2D.Double> simplifyClosedRing(
            List<Point2D.Double> ring, double tolerance) {
        if (ring.size() <= 4) {
            return new ArrayList<>(ring);
        }
        int farthest = 1;
        double farthestDistance = -1.0;
        Point2D.Double first = ring.get(0);
        for (int i = 1; i < ring.size(); i++) {
            double d = first.distanceSq(ring.get(i));
            if (d > farthestDistance) {
                farthestDistance = d;
                farthest = i;
            }
        }
        List<Point2D.Double> pathA = new ArrayList<>(
            ring.subList(0, farthest + 1));
        List<Point2D.Double> pathB = new ArrayList<>(
            ring.subList(farthest, ring.size()));
        pathB.add(new Point2D.Double(first.x, first.y));
        List<Point2D.Double> simplifiedA = douglasPeucker(pathA, tolerance);
        List<Point2D.Double> simplifiedB = douglasPeucker(pathB, tolerance);
        List<Point2D.Double> result = new ArrayList<>(
            simplifiedA.size() + simplifiedB.size());
        result.addAll(simplifiedA);
        for (int i = 1; i < simplifiedB.size() - 1; i++) {
            result.add(simplifiedB.get(i));
        }
        return removeDuplicatePoints(result);
    }

    private static void status(ProgressSink progress, String message) {
        if (progress != null) {
            try {
                progress.setStatus(message);
            } catch (RuntimeException ignored) {
                // 进度回调失败不应中断导入
            }
        }
    }

    private static final class Partition {
        final List<Polygon> polygons;
        final int dangles;
        final int gapHolesFilled;
        final double gapAreaFilled;

        Partition(List<Polygon> polygons, int dangles) {
            this(polygons, dangles, 0, 0.0);
        }

        Partition(List<Polygon> polygons, int dangles,
                  int gapHolesFilled, double gapAreaFilled) {
            this.polygons = polygons;
            this.dangles = dangles;
            this.gapHolesFilled = gapHolesFilled;
            this.gapAreaFilled = gapAreaFilled;
        }
    }

    private static final class IntStack {
        private int[] data = new int[256];
        private int size;

        boolean isEmpty() {
            return size == 0;
        }

        void push(int value) {
            if (size == data.length) {
                data = java.util.Arrays.copyOf(data, data.length * 2);
            }
            data[size++] = value;
        }

        int pop() {
            return data[--size];
        }
    }
}
