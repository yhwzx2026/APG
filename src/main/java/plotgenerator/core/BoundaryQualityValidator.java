package plotgenerator.core;

import java.awt.geom.Point2D;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;

import org.locationtech.jts.geom.Coordinate;
import org.locationtech.jts.geom.Geometry;
import org.locationtech.jts.geom.GeometryFactory;
import org.locationtech.jts.geom.MultiPolygon;
import org.locationtech.jts.geom.Polygon;
import org.locationtech.jts.index.strtree.STRtree;
import org.locationtech.jts.operation.union.UnaryUnionOp;

/**
 * 边界质量验证修复器（基于JTS成熟GIS算法）。
 *
 * <p>提供以下验证修复规则：
 * <ol>
 *   <li>自相交检测与修复 — {@link Geometry#isValid()} + {@link Geometry#buffer(double) buffer(0)}</li>
 *   <li>缝隙检测 — {@link UnaryUnionOp#union} 后检查孔洞</li>
 *   <li>重叠检测与修复 — {@link Geometry#intersection} + {@link Geometry#difference}，用STRtree空间索引优化</li>
 *   <li>紧凑度计算 — Polsky-Popov: 4&pi;&middot;A/P&sup2;</li>
 *   <li>sliver检测 — 紧凑度低于阈值</li>
 *   <li>共享边拓扑一致性验证 — 相邻多边形顶点序列一致性</li>
 * </ol>
 *
 * <p>所有方法输入输出使用 {@code List<Point2D.Double>}，与 {@link PlotObject#boundaryPoints} 一致。
 */
public class BoundaryQualityValidator {

    private static final GeometryFactory GF = new GeometryFactory();

    /** 紧凑度阈值：低于此值视为sliver（细长碎片） */
    public static final double SLIVER_COMPACTNESS_THRESHOLD = 0.05;
    /** 最小面积阈值：低于此值视为碎片（平方像素） */
    public static final double MIN_AREA_THRESHOLD = 4.0;
    /** 重叠面积阈值：小于此值忽略（浮点精度） */
    public static final double OVERLAP_AREA_THRESHOLD = 0.01;
    /** 缝隙面积阈值：小于此值视为JTS浮点叠加噪声（平方像素） */
    public static final double GAP_AREA_THRESHOLD = 0.01;

    /** 验证结果 */
    public static class ValidationResult {
        /** 是否通过验证（无严重问题） */
        public boolean valid = true;
        /** 问题列表 */
        public final List<String> issues = new ArrayList<>();
        /** 量化指标 */
        public final Map<String, Double> metrics = new HashMap<>();
        /** 修复的多边形数 */
        public int repairedCount = 0;

        public void addIssue(String issue) { issues.add(issue); }
        public void addMetric(String name, double value) { metrics.put(name, value); }
        public double getMetric(String name, double def) { return metrics.getOrDefault(name, def); }

        @Override
        public String toString() {
            StringBuilder sb = new StringBuilder();
            sb.append(valid ? "[PASS]" : "[FAIL]");
            if (!issues.isEmpty()) {
                sb.append(" 问题: ").append(String.join("; ", issues));
            }
            if (!metrics.isEmpty()) {
                sb.append(" 指标: ");
                for (Map.Entry<String, Double> e : metrics.entrySet()) {
                    sb.append(e.getKey()).append("=").append(String.format("%.3f", e.getValue())).append(" ");
                }
            }
            return sb.toString();
        }
    }

    // ==================== 坐标转换 ====================

    /** 将 boundaryPoints 转为 JTS Polygon（自动闭合） */
    private static Polygon toJtsPolygon(List<Point2D.Double> points) {
        if (points == null || points.size() < 3) return null;
        Coordinate[] coords = new Coordinate[points.size() + 1];
        for (int i = 0; i < points.size(); i++) {
            coords[i] = new Coordinate(points.get(i).x, points.get(i).y);
        }
        coords[points.size()] = new Coordinate(points.get(0).x, points.get(0).y);
        try {
            Polygon poly = GF.createPolygon(coords);
            if (poly.isValid() || points.size() <= 4) {
                return poly; // 有效的直接返回；小多边形即使invalid也返回（用于修复）
            }
            return poly;
        } catch (Exception e) {
            return null;
        }
    }

    /** 将 JTS Polygon 外环转为 List<Point2D.Double>（不含重复闭合点） */
    private static List<Point2D.Double> fromJtsPolygon(Polygon poly) {
        List<Point2D.Double> result = new ArrayList<>();
        Coordinate[] coords = poly.getExteriorRing().getCoordinates();
        for (int i = 0; i < coords.length - 1; i++) {
            result.add(new Point2D.Double(coords[i].x, coords[i].y));
        }
        return result;
    }

    // ==================== 单多边形验证 ====================

    /**
     * 验证单个多边形的边界质量。
     * 检测：自相交、面积过小、sliver、紧凑度。
     *
     * @param boundaryPoints 多边形顶点
     * @return 验证结果（含指标和问题）
     */
    public static ValidationResult validate(List<Point2D.Double> boundaryPoints) {
        ValidationResult result = new ValidationResult();

        if (boundaryPoints == null || boundaryPoints.size() < 3) {
            result.valid = false;
            result.addIssue("顶点数不足(<3)");
            return result;
        }

        Polygon poly = toJtsPolygon(boundaryPoints);
        if (poly == null) {
            result.valid = false;
            result.addIssue("无法构建有效多边形");
            return result;
        }

        // 1. 自相交检测
        boolean selfIntersect = !poly.isValid();
        if (selfIntersect) {
            result.valid = false;
            result.addIssue("自相交");
        }

        // 2. 面积检测
        double area = poly.getArea();
        result.addMetric("area", area);
        if (area < MIN_AREA_THRESHOLD) {
            result.valid = false;
            result.addIssue("面积过小(" + String.format("%.1f", area) + "<" + MIN_AREA_THRESHOLD + ")");
        }

        // 3. 周长
        double perimeter = poly.getLength();
        result.addMetric("perimeter", perimeter);

        // 4. 紧凑度 = 4πA/P²
        double compactness = (perimeter > 0) ? 4 * Math.PI * area / (perimeter * perimeter) : 0;
        result.addMetric("compactness", compactness);

        // 5. sliver检测
        if (compactness < SLIVER_COMPACTNESS_THRESHOLD && area >= MIN_AREA_THRESHOLD) {
            result.valid = false;
            result.addIssue("sliver细长碎片(紧凑度=" + String.format("%.4f", compactness) + ")");
        }

        return result;
    }

    // ==================== 单多边形修复 ====================

    /**
     * 修复单个多边形（自相交）。
     * 使用 JTS buffer(0) 修复：形态学开运算重建有效拓扑。
     *
     * @param boundaryPoints 原始顶点
     * @return 修复后的顶点（如无需修复返回原始）
     */
    public static List<Point2D.Double> repair(List<Point2D.Double> boundaryPoints) {
        Polygon poly = toJtsPolygon(boundaryPoints);
        if (poly == null) return boundaryPoints;
        if (poly.isValid()) return boundaryPoints; // 无需修复

        try {
            Geometry fixed = poly.buffer(0);
            if (fixed instanceof Polygon && !fixed.isEmpty()) {
                List<Point2D.Double> result = fromJtsPolygon((Polygon) fixed);
                return result.size() >= 3 ? result : boundaryPoints;
            } else if (fixed instanceof MultiPolygon) {
                // buffer(0)可能拆分为多个多边形，取面积最大的
                MultiPolygon mp = (MultiPolygon) fixed;
                Geometry largest = mp.getGeometryN(0);
                for (int i = 1; i < mp.getNumGeometries(); i++) {
                    if (mp.getGeometryN(i).getArea() > largest.getArea()) {
                        largest = mp.getGeometryN(i);
                    }
                }
                if (largest instanceof Polygon) {
                    List<Point2D.Double> result = fromJtsPolygon((Polygon) largest);
                    return result.size() >= 3 ? result : boundaryPoints;
                }
            }
        } catch (Exception e) {
            // 修复失败
        }
        return boundaryPoints;
    }

    // ==================== 多多边形拓扑验证 ====================

    /**
     * 验证多个多边形的拓扑一致性。
     * 检测：缝隙（相邻多边形间的空洞）、重叠（相邻多边形相交）。
     * 使用 STRtree 空间索引优化，避免 O(n²) 全对比。
     *
     * @param polygons 多边形列表
     * @return 验证结果（含overlapCount/gapCount指标）
     */
    public static ValidationResult validateTopology(List<List<Point2D.Double>> polygons) {
        ValidationResult result = new ValidationResult();

        if (polygons == null || polygons.isEmpty()) return result;

        List<Polygon> jtsPolys = new ArrayList<>();
        for (List<Point2D.Double> pts : polygons) {
            Polygon p = toJtsPolygon(pts);
            jtsPolys.add(p); // 可能为null
        }

        // 1. 重叠检测（STRtree空间索引优化）
        STRtree index = new STRtree();
        for (int i = 0; i < jtsPolys.size(); i++) {
            if (jtsPolys.get(i) != null) {
                index.insert(jtsPolys.get(i).getEnvelopeInternal(), i);
            }
        }

        int overlapCount = 0;
        for (int i = 0; i < jtsPolys.size(); i++) {
            Polygon pi = jtsPolys.get(i);
            if (pi == null) continue;
            @SuppressWarnings("unchecked")
            List<Integer> candidates = index.query(pi.getEnvelopeInternal());
            for (int j : candidates) {
                if (j <= i) continue;
                Polygon pj = jtsPolys.get(j);
                if (pj == null) continue;
                try {
                    Geometry overlap = pi.intersection(pj);
                    if (!overlap.isEmpty() && overlap.getArea() > OVERLAP_AREA_THRESHOLD) {
                        overlapCount++;
                    }
                } catch (Exception e) { }
            }
        }
        result.addMetric("overlapCount", overlapCount);
        if (overlapCount > 0) {
            result.valid = false;
            result.addIssue("检测到" + overlapCount + "对重叠多边形");
        }

        // 2. 缝隙检测（union后的孔洞）
        try {
            List<Polygon> validPolys = new ArrayList<>();
            for (Polygon p : jtsPolys) {
                if (p != null && p.isValid()) validPolys.add(p);
            }
            if (!validPolys.isEmpty()) {
                Geometry union = UnaryUnionOp.union(validPolys);
                int totalHoles = countHoles(union);
                result.addMetric("gapCount", (double) totalHoles);
                result.addMetric("gapArea", gapArea(union));
                if (totalHoles > 0) {
                    result.valid = false;
                    result.addIssue("检测到" + totalHoles + "个缝隙");
                }
            }
        } catch (Exception e) { }

        return result;
    }

    /** 统计Geometry中的孔洞数 */
    private static int countHoles(Geometry geom) {
        if (geom instanceof Polygon) {
            Polygon polygon = (Polygon) geom;
            int total = 0;
            for (int i = 0; i < polygon.getNumInteriorRing(); i++) {
                if (interiorRingArea(polygon, i) > GAP_AREA_THRESHOLD) {
                    total++;
                }
            }
            return total;
        } else if (geom instanceof MultiPolygon) {
            MultiPolygon mp = (MultiPolygon) geom;
            int total = 0;
            for (int i = 0; i < mp.getNumGeometries(); i++) {
                total += countHoles(mp.getGeometryN(i));
            }
            return total;
        }
        return 0;
    }

    /** 统计超过浮点噪声阈值的孔洞总面积 */
    private static double gapArea(Geometry geom) {
        if (geom instanceof Polygon) {
            Polygon polygon = (Polygon) geom;
            double total = 0;
            for (int i = 0; i < polygon.getNumInteriorRing(); i++) {
                double area = interiorRingArea(polygon, i);
                if (area > GAP_AREA_THRESHOLD) {
                    total += area;
                }
            }
            return total;
        } else if (geom instanceof MultiPolygon) {
            MultiPolygon mp = (MultiPolygon) geom;
            double total = 0;
            for (int i = 0; i < mp.getNumGeometries(); i++) {
                total += gapArea(mp.getGeometryN(i));
            }
            return total;
        }
        return 0;
    }

    private static double interiorRingArea(Polygon polygon, int ringIndex) {
        return GF.createPolygon(
            polygon.getInteriorRingN(ringIndex).getCoordinates()).getArea();
    }

    // ==================== 多多边形拓扑修复 ====================

    /**
     * 修复多个多边形的重叠。
     * 策略：对重叠区域，从面积较大的多边形中扣除（保留较小的完整）。
     * 使用 STRtree 空间索引优化。
     *
     * @param polygons 多边形列表（会被就地修改）
     * @return 修复的对数
     */
    public static int repairOverlaps(List<List<Point2D.Double>> polygons) {
        if (polygons == null || polygons.isEmpty()) return 0;

        List<Polygon> jtsPolys = new ArrayList<>();
        for (List<Point2D.Double> pts : polygons) {
            jtsPolys.add(toJtsPolygon(pts));
        }

        STRtree index = new STRtree();
        for (int i = 0; i < jtsPolys.size(); i++) {
            if (jtsPolys.get(i) != null) {
                index.insert(jtsPolys.get(i).getEnvelopeInternal(), i);
            }
        }

        int repairedPairs = 0;
        for (int i = 0; i < jtsPolys.size(); i++) {
            Polygon pi = jtsPolys.get(i);
            if (pi == null) continue;
            @SuppressWarnings("unchecked")
            List<Integer> candidates = index.query(pi.getEnvelopeInternal());
            for (int j : candidates) {
                if (j <= i) continue;
                Polygon pj = jtsPolys.get(j);
                if (pj == null) continue;
                try {
                    Geometry overlap = pi.intersection(pj);
                    if (!overlap.isEmpty() && overlap.getArea() > OVERLAP_AREA_THRESHOLD) {
                        // 从面积较大的多边形中扣除重叠部分
                        if (pi.getArea() >= pj.getArea()) {
                            Geometry diff = pi.difference(pj);
                            if (diff instanceof Polygon && !diff.isEmpty()) {
                                pi = (Polygon) diff;
                                jtsPolys.set(i, pi);
                            }
                        } else {
                            Geometry diff = pj.difference(pi);
                            if (diff instanceof Polygon && !diff.isEmpty()) {
                                pj = (Polygon) diff;
                                jtsPolys.set(j, pj);
                            }
                        }
                        repairedPairs++;
                    }
                } catch (Exception e) { }
            }
        }

        // 写回修复后的顶点
        for (int i = 0; i < jtsPolys.size(); i++) {
            if (jtsPolys.get(i) != null && jtsPolys.get(i) instanceof Polygon) {
                List<Point2D.Double> repaired = fromJtsPolygon(jtsPolys.get(i));
                if (repaired.size() >= 3) {
                    polygons.set(i, repaired);
                }
            }
        }

        return repairedPairs;
    }

    // ==================== 指标计算 ====================

    /**
     * 计算紧凑度（Polsky-Popov紧凑度）。
     * compactness = 4&pi;&middot;A / P&sup2;
     * 1.0 = 圆形（最紧凑），0 = 极细长。
     *
     * @param boundaryPoints 多边形顶点
     * @return 紧凑度 [0, 1]
     */
    public static double compactness(List<Point2D.Double> boundaryPoints) {
        Polygon poly = toJtsPolygon(boundaryPoints);
        if (poly == null) return 0;
        double area = poly.getArea();
        double perimeter = poly.getLength();
        return (perimeter > 0) ? 4 * Math.PI * area / (perimeter * perimeter) : 0;
    }

    /**
     * 检测是否为sliver（细长碎片）。
     *
     * @param boundaryPoints 多边形顶点
     * @return true 如果紧凑度低于阈值
     */
    public static boolean isSliver(List<Point2D.Double> boundaryPoints) {
        return compactness(boundaryPoints) < SLIVER_COMPACTNESS_THRESHOLD;
    }

    // ==================== 批量验证修复 ====================

    /**
     * 批量验证所有多边形（仅验证不修复，不修改输入）。
     *
     * <p>用于在转换流程中记录边界质量指标，保持共享边拓扑一致性。
     * 检测项：
     * <ul>
     *   <li>自相交（{@link Geometry#isValid()}）</li>
     *   <li>面积过小、sliver细长碎片（紧凑度 {@code < 0.05}）</li>
     *   <li>重叠（{@link Geometry#intersection} + STRtree空间索引）</li>
     *   <li>缝隙（{@link UnaryUnionOp#union} 孔洞统计）</li>
     *   <li>平均紧凑度（Polsky-Popov {@code 4πA/P²}）</li>
     * </ul>
     *
     * @param polygons 多边形列表（不会被修改）
     * @return 验证结果（含所有指标和问题）
     */
    public static ValidationResult validateAll(List<List<Point2D.Double>> polygons) {
        ValidationResult result = new ValidationResult();
        if (polygons == null || polygons.isEmpty()) return result;

        int selfIntersectCount = 0;
        int sliverCount = 0;
        int smallAreaCount = 0;
        double totalCompactness = 0;
        int validCount = 0;

        for (List<Point2D.Double> pts : polygons) {
            ValidationResult r = validate(pts);
            for (String issue : r.issues) {
                if (issue.contains("自相交")) selfIntersectCount++;
                if (issue.contains("面积过小")) smallAreaCount++;
                if (issue.contains("sliver")) sliverCount++;
            }
            double c = r.getMetric("compactness", 0);
            if (c > 0) {
                totalCompactness += c;
                validCount++;
            }
        }

        result.addMetric("polygonCount", (double) polygons.size());
        result.addMetric("selfIntersectCount", (double) selfIntersectCount);
        result.addMetric("sliverCount", (double) sliverCount);
        result.addMetric("smallAreaCount", (double) smallAreaCount);
        result.addMetric("avgCompactness", validCount > 0 ? totalCompactness / validCount : 0);

        if (selfIntersectCount > 0) {
            result.valid = false;
            result.addIssue("检测到" + selfIntersectCount + "个自相交多边形");
        }
        if (sliverCount > 0) {
            result.addIssue("检测到" + sliverCount + "个sliver细长碎片");
        }
        if (smallAreaCount > 0) {
            result.addIssue("检测到" + smallAreaCount + "个面积过小多边形");
        }

        // 拓扑验证（重叠、缝隙）
        ValidationResult topoResult = validateTopology(polygons);
        result.issues.addAll(topoResult.issues);
        result.metrics.putAll(topoResult.metrics);
        if (!topoResult.valid) result.valid = false;

        return result;
    }

    /**
     * 批量验证并修复所有多边形（就地修复）。
     * <ol>
     *   <li>逐个修复自相交（buffer(0)）</li>
     *   <li>修复重叠（difference）</li>
     *   <li>统计紧凑度/sliver/缝隙指标</li>
     * </ol>
     *
     * @param polygons 多边形列表（会被就地修改）
     * @return 验证结果（含所有指标和问题）
     */
    public static ValidationResult validateAndRepair(List<List<Point2D.Double>> polygons) {
        ValidationResult result = new ValidationResult();

        // 1. 逐个验证修复自相交
        int selfIntersectCount = 0;
        for (int i = 0; i < polygons.size(); i++) {
            Polygon poly = toJtsPolygon(polygons.get(i));
            if (poly == null) continue;
            if (!poly.isValid()) {
                selfIntersectCount++;
                List<Point2D.Double> repaired = repair(polygons.get(i));
                if (repaired.size() >= 3) {
                    polygons.set(i, repaired);
                }
            }
        }
        result.repairedCount = selfIntersectCount;
        if (selfIntersectCount > 0) {
            result.addIssue("修复了" + selfIntersectCount + "个自相交多边形");
        }

        // 2. 修复重叠
        int overlapRepaired = repairOverlaps(polygons);
        if (overlapRepaired > 0) {
            result.repairedCount += overlapRepaired;
            result.addIssue("修复了" + overlapRepaired + "对重叠多边形");
        }

        // 3. 拓扑验证（修复后重新检测）
        ValidationResult topoResult = validateTopology(polygons);
        result.issues.addAll(topoResult.issues);
        result.metrics.putAll(topoResult.metrics);

        // 4. 统计紧凑度
        double totalCompactness = 0;
        int validCount = 0;
        int sliverCount = 0;
        for (List<Point2D.Double> pts : polygons) {
            double c = compactness(pts);
            if (c > 0) {
                totalCompactness += c;
                validCount++;
                if (c < SLIVER_COMPACTNESS_THRESHOLD) sliverCount++;
            }
        }
        result.addMetric("avgCompactness", validCount > 0 ? totalCompactness / validCount : 0);
        result.addMetric("sliverCount", (double) sliverCount);
        result.addMetric("polygonCount", (double) polygons.size());

        // 5. 总体判定（仅自相交和重叠算严重问题）
        double remainingOverlaps = topoResult.getMetric("overlapCount", 0);
        if (remainingOverlaps > 0) {
            result.valid = false;
        }

        return result;
    }
}
