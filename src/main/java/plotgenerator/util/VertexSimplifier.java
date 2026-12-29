package plotgenerator.util;

import java.awt.geom.Point2D;
import java.util.*;

/**
 * 顶点抽稀工具类 — 真正以边为单位实现共享边界同步简化与平滑。
 *
 * 核心原则：
 * 1. 使用"变化点切分法"正确处理闭环 — 共享段跨越index 0不会被切断
 * 2. 同一条共享边只简化+平滑一次（通过canonicalKey去重）
 * 3. Chaikin角切割平滑（3次）消除像素阶梯锯齿，使边缘曲线化
 * 4. 共享段端点固定不移动，保证相邻地块拓扑一致
 */
public class VertexSimplifier {

    private static final int CHAIKIN_ITERATIONS = 3;

    /**
     * 对多个多边形进行批量简化+平滑，确保共享边界完全一致。
     *
     * @param polygons    所有多边形的边界点列表
     * @param tolerance   简化容差（控制DP抽稀程度）
     * @return 简化+平滑后的多边形列表（与输入顺序一致）
     */
    public static List<List<Point2D.Double>> simplifyAll(
            List<List<Point2D.Double>> polygons, double tolerance) {

        int n = polygons.size();
        if (n == 0) return polygons;

        // === Phase 1: 构建全局点索引，标记共享点 ===
        Map<String, List<int[]>> pointIndex = new HashMap<>();
        for (int pi = 0; pi < n; pi++) {
            List<Point2D.Double> poly = polygons.get(pi);
            for (int pt = 0; pt < poly.size(); pt++) {
                String key = quantize(poly.get(pt));
                pointIndex.computeIfAbsent(key, k -> new ArrayList<>())
                          .add(new int[]{pi, pt});
            }
        }

        List<Set<Integer>> sharedFlags = new ArrayList<>();
        for (int pi = 0; pi < n; pi++) {
            sharedFlags.add(new HashSet<>());
        }
        for (List<int[]> locs : pointIndex.values()) {
            if (locs.size() >= 2) {
                for (int[] loc : locs) {
                    sharedFlags.get(loc[0]).add(loc[1]);
                }
            }
        }

        // === Phase 2: 用变化点切分法把每个多边形切分成段 ===
        // 正确处理闭环：跨越index 0的共享段不会被切断
        List<List<Segment>> allSegments = new ArrayList<>();
        for (int pi = 0; pi < n; pi++) {
            allSegments.add(splitIntoSegments(polygons.get(pi), sharedFlags.get(pi)));
        }

        // === Phase 3: 对共享段去重，只简化+平滑一次 ===
        Map<String, List<Point2D.Double>> processedChains = new HashMap<>();

        for (List<Segment> segs : allSegments) {
            for (Segment seg : segs) {
                if (!seg.shared) continue;
                String canKey = canonicalKey(seg.points);
                if (!processedChains.containsKey(canKey)) {
                    processedChains.put(canKey, simplifyAndSmooth(seg.points, tolerance));
                }
            }
        }

        System.out.println("[VertexSimplifier] 共享链数: " + processedChains.size() +
            ", 总多边形数: " + n);

        // === Phase 4: 重建每个多边形 ===
        // 共享段用预简化结果（检查方向），非共享段独立简化+平滑
        List<List<Point2D.Double>> result = new ArrayList<>();
        for (int pi = 0; pi < n; pi++) {
            List<Segment> segs = allSegments.get(pi);
            List<Point2D.Double> rebuilt = new ArrayList<>();

            for (Segment seg : segs) {
                List<Point2D.Double> segResult;

                if (seg.shared) {
                    String canKey = canonicalKey(seg.points);
                    segResult = processedChains.get(canKey);
                    if (segResult == null) {
                        segResult = simplifyAndSmooth(seg.points, tolerance);
                    } else {
                        // 检查方向：比较段第一个点与简化结果第一个点
                        if (!segResult.isEmpty() &&
                            !quantize(seg.points.get(0)).equals(quantize(segResult.get(0)))) {
                            // 反向 — 反转简化结果
                            List<Point2D.Double> reversed = new ArrayList<>();
                            for (int i = segResult.size() - 1; i >= 0; i--) {
                                reversed.add(segResult.get(i));
                            }
                            segResult = reversed;
                        }
                    }
                } else {
                    segResult = simplifyAndSmooth(seg.points, tolerance);
                }

                // 拼接到重建结果（跳过段间重复的端点）
                if (rebuilt.isEmpty()) {
                    rebuilt.addAll(segResult);
                } else {
                    for (int i = 1; i < segResult.size(); i++) {
                        rebuilt.add(segResult.get(i));
                    }
                }
            }

            result.add(rebuilt);
        }

        return result;
    }

    // === 段切分：变化点切分法 ===

    private static class Segment {
        final boolean shared;
        final List<Point2D.Double> points;

        Segment(boolean shared, List<Point2D.Double> points) {
            this.shared = shared;
            this.points = points;
        }
    }

    /**
     * 用变化点切分法把多边形切分成共享段和非共享段交替的列表。
     *
     * 变化点 = 点i和点(i+1)%n类型不同的位置。
     * 从第一个变化点开始绕一圈切分，确保：
     * - 跨越index 0的同类型段不会被切断
     * - 第一段和最后一段类型不同（不会需要合并）
     */
    private static List<Segment> splitIntoSegments(List<Point2D.Double> poly, Set<Integer> shared) {
        int n = poly.size();
        List<Segment> segments = new ArrayList<>();
        if (n == 0) return segments;

        // 找所有类型变化点：点i和点(i+1)%n类型不同的位置，变化点=(i+1)%n
        List<Integer> changePoints = new ArrayList<>();
        for (int i = 0; i < n; i++) {
            boolean cur = shared.contains(i);
            boolean next = shared.contains((i + 1) % n);
            if (cur != next) {
                changePoints.add((i + 1) % n);
            }
        }

        if (changePoints.isEmpty()) {
            // 所有点同类型 — 整个多边形是一个段
            segments.add(new Segment(shared.contains(0), new ArrayList<>(poly)));
            return segments;
        }

        // 从第一个变化点开始，绕一圈切分
        // 段i: changePoints[i] → changePoints[(i+1) % size]
        int cpSize = changePoints.size();
        for (int i = 0; i < cpSize; i++) {
            int segStart = changePoints.get(i);
            int segEnd = changePoints.get((i + 1) % cpSize);

            List<Point2D.Double> segPoints = new ArrayList<>();
            int j = segStart;
            int safetyCount = 0;
            while (safetyCount <= n) {
                segPoints.add(poly.get(j));
                if (j == segEnd) break;
                j = (j + 1) % n;
                safetyCount++;
            }

            boolean segType = shared.contains(segStart);
            segments.add(new Segment(segType, segPoints));
        }

        return segments;
    }

    // === 简化+平滑 ===

    /**
     * 对一条段进行简化+平滑：
     * 1. Chaikin角切割（3次）— 消除像素阶梯锯齿，使边缘曲线化
     * 2. DP简化 — 去除Chaikin产生的多余点
     *
     * 顺序：先Chaikin再DP，符合项目规范。
     * Chaikin保留首尾点，共享段端点固定不移动。
     */
    private static List<Point2D.Double> simplifyAndSmooth(List<Point2D.Double> points, double tolerance) {
        if (points == null || points.size() < 3) return points;
        // 1. Chaikin平滑（消除锯齿，曲线化）
        List<Point2D.Double> smoothed = chaikinSmooth(points, CHAIKIN_ITERATIONS);
        // 2. DP简化（去除多余点）
        return simplifyOpenPolyline(smoothed, tolerance);
    }

    // === Chaikin角切割平滑 ===

    /**
     * Chaikin角切割平滑。
     * 每次迭代：每条边用两个1/4-3/4分割点替代，保留首尾点。
     * 数学上保证不会过冲（凸组合）。
     */
    private static List<Point2D.Double> chaikinSmooth(List<Point2D.Double> points, int iterations) {
        List<Point2D.Double> result = points;
        for (int i = 0; i < iterations; i++) {
            result = chaikinOnce(result);
        }
        return result;
    }

    private static List<Point2D.Double> chaikinOnce(List<Point2D.Double> points) {
        if (points == null || points.size() < 3) return points;
        List<Point2D.Double> result = new ArrayList<>();
        result.add(points.get(0)); // 保留起点（共享点固定）
        for (int i = 0; i < points.size() - 1; i++) {
            Point2D.Double p0 = points.get(i);
            Point2D.Double p1 = points.get(i + 1);
            result.add(new Point2D.Double(0.75 * p0.x + 0.25 * p1.x, 0.75 * p0.y + 0.25 * p1.y));
            result.add(new Point2D.Double(0.25 * p0.x + 0.75 * p1.x, 0.25 * p0.y + 0.75 * p1.y));
        }
        result.add(points.get(points.size() - 1)); // 保留终点（共享点固定）
        return result;
    }

    // === DP简化（开放折线）===

    /**
     * 开放折线DP简化（不处理闭合环绕）。
     * 用于共享链和非共享段的简化。
     * 使用显式栈避免StackOverflow。
     */
    public static List<Point2D.Double> simplifyOpenPolyline(
            List<Point2D.Double> points, double tolerance) {
        if (points == null || points.size() < 3) return points;

        int n = points.size();
        boolean[] keep = new boolean[n];
        keep[0] = true;
        keep[n - 1] = true;

        Deque<int[]> stack = new ArrayDeque<>();
        stack.push(new int[]{0, n - 1});

        while (!stack.isEmpty()) {
            int[] range = stack.pop();
            int start = range[0], end = range[1];
            if (end <= start + 1) continue;

            double maxDist = 0;
            int maxIdx = -1;
            Point2D.Double ps = points.get(start);
            Point2D.Double pe = points.get(end);
            double dx = pe.x - ps.x, dy = pe.y - ps.y;
            double segLen = Math.sqrt(dx * dx + dy * dy);

            for (int i = start + 1; i < end; i++) {
                double dist = perpDistance(points.get(i), ps, pe, dx, dy, segLen);
                if (dist > maxDist) { maxDist = dist; maxIdx = i; }
            }

            if (maxDist > tolerance && maxIdx >= 0) {
                keep[maxIdx] = true;
                stack.push(new int[]{start, maxIdx});
                stack.push(new int[]{maxIdx, end});
            }
        }

        List<Point2D.Double> result = new ArrayList<>();
        for (int i = 0; i < n; i++) if (keep[i]) result.add(points.get(i));
        return result;
    }

    // === 辅助方法 ===

    /**
     * 生成共享链的规范化key。
     * 将所有点的quantize值排序后拼接，不依赖点的顺序。
     * 这样同一条共享边的正向和反向会生成相同的key。
     */
    private static String canonicalKey(List<Point2D.Double> points) {
        List<String> keys = new ArrayList<>();
        for (Point2D.Double p : points) {
            keys.add(quantize(p));
        }
        Collections.sort(keys);
        return String.join("|", keys);
    }

    private static String quantize(Point2D.Double p) {
        return (int)(p.x * 10) + "," + (int)(p.y * 10);
    }

    private static double perpDistance(Point2D.Double pt, Point2D.Double a, Point2D.Double b,
                                        double dx, double dy, double segLen) {
        if (segLen < 0.001) return pt.distance(a);
        double t = ((pt.x - a.x) * dx + (pt.y - a.y) * dy) / (segLen * segLen);
        double projX = a.x + t * dx, projY = a.y + t * dy;
        return Math.sqrt((pt.x - projX) * (pt.x - projX) + (pt.y - projY) * (pt.y - projY));
    }
}
