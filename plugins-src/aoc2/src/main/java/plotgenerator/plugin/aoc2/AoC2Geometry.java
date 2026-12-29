package plotgenerator.plugin.aoc2;

import java.awt.geom.Point2D;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/**
 * AoC2 多边形环的共享几何工具：坐标键、有向面积、朝向归一化、
 * 环清理与「桥接环」的拆分。
 *
 * <p><b>坐标系约定</b>：与 AoC2 地图一致，以图像像素为单位，原点在左上角，
 * X 向右、Y 向下。在此坐标系下，<b>顺时针</b>环的有向面积（鞋带公式）为正，
 * 这一约定用于区分外环（顺时针）与孔洞（逆时针）。</p>
 *
 * <p>所有环在内部统一以「开放列表」表示：首尾点不重复，闭合边（最后一点
 * 回到第一点）是隐含的。</p>
 */
final class AoC2Geometry {

    private AoC2Geometry() {
    }

    // ------------------------------------------------------------------
    // 基本工具
    // ------------------------------------------------------------------

    /** AoC2 坐标都是整数；四舍五入到最近整数。 */
    static int round(double value) {
        return (int) Math.floor(value + 0.5);
    }

    /** 把整数坐标打包成 long 键，用于哈希去重（精确匹配）。 */
    static long key(double x, double y) {
        return ((long) round(x) << 32) | (round(y) & 0xFFFFFFFFL);
    }

    static long key(Point2D.Double point) {
        return key(point.x, point.y);
    }

    /**
     * 有向面积（鞋带公式）。在 Y 向下的图像坐标系中：
     * 返回值 &gt; 0 表示顺时针（外环约定），&lt; 0 表示逆时针（孔洞约定），
     * 0 表示退化（零面积）环。
     */
    static double signedArea(List<Point2D.Double> ring) {
        double sum = 0.0;
        int n = ring.size();
        for (int i = 0; i < n; i++) {
            Point2D.Double a = ring.get(i);
            Point2D.Double b = ring.get((i + 1) % n);
            sum += a.x * b.y - b.x * a.y;
        }
        return sum / 2.0;
    }

    /** 环的绝对面积（与朝向无关）。 */
    static double area(List<Point2D.Double> ring) {
        return Math.abs(signedArea(ring));
    }

    /**
     * 把环旋转到指定朝向（返回新列表）：
     * {@code clockwise=true} 归一化为顺时针（正面积，外环），
     * {@code false} 归一化为逆时针（负面积，孔洞）。零面积环原样返回。
     */
    static List<Point2D.Double> orient(List<Point2D.Double> ring, boolean clockwise) {
        double area = signedArea(ring);
        if (area == 0.0) {
            return new ArrayList<>(ring);
        }
        boolean isClockwise = area > 0.0;
        if (isClockwise != clockwise) {
            List<Point2D.Double> reversed = new ArrayList<>(ring);
            java.util.Collections.reverse(reversed);
            return reversed;
        }
        return new ArrayList<>(ring);
    }

    /** 环的质心（点坐标算术平均，仅用于分类判定）。 */
    static Point2D.Double centroid(List<Point2D.Double> ring) {
        double sx = 0.0;
        double sy = 0.0;
        for (Point2D.Double point : ring) {
            sx += point.x;
            sy += point.y;
        }
        int n = ring.size();
        return new Point2D.Double(sx / n, sy / n);
    }

    /** 射线法判断点是否在环内（与 PlotObject 的判定一致）。 */
    static boolean contains(List<Point2D.Double> ring, double x, double y) {
        int n = ring.size();
        if (n < 3) {
            return false;
        }
        boolean inside = false;
        for (int i = 0, j = n - 1; i < n; j = i++) {
            Point2D.Double pi = ring.get(i);
            Point2D.Double pj = ring.get(j);
            if (((pi.y > y) != (pj.y > y))
                    && (x < (pj.x - pi.x) * (y - pi.y) / (pj.y - pi.y) + pi.x)) {
                inside = !inside;
            }
        }
        return inside;
    }

    // ------------------------------------------------------------------
    // 环清理
    // ------------------------------------------------------------------

    /**
     * 清理一个环（返回新列表）：循环地移除相邻重复点，以及「尖点」
     * （前后邻居同坐标、且自身只出现一次的顶点 —— 桥接拆分后常见的伪影）。
     * 保留开放表示（首尾不重复）。
     */
    static List<Point2D.Double> cleanRing(List<Point2D.Double> ring) {
        List<Point2D.Double> current = new ArrayList<>(ring);
        boolean changed = true;
        while (changed && current.size() > 2) {
            changed = false;
            int n = current.size();
            Map<Long, Integer> counts = new LinkedHashMap<>();
            for (Point2D.Double point : current) {
                counts.merge(key(point), 1, Integer::sum);
            }
            for (int i = 0; i < n; i++) {
                Point2D.Double prev = current.get((i + n - 1) % n);
                Point2D.Double cur = current.get(i);
                Point2D.Double next = current.get((i + 1) % n);
                long kPrev = key(prev);
                long kCur = key(cur);
                long kNext = key(next);
                if (kCur == kPrev || kCur == kNext) {
                    current.remove(i);
                    changed = true;
                    break;
                }
                if (kPrev == kNext && counts.get(kCur).intValue() == 1) {
                    current.remove(i);
                    changed = true;
                    break;
                }
            }
        }
        return current;
    }

    // ------------------------------------------------------------------
    // 桥接环的拆分（读取侧核心）
    // ------------------------------------------------------------------

    /** 桥接环拆分的结果：脊柱（去掉全部子环后剩余的主环）与被摘出的子环。 */
    static final class SplitResult {

        /** 脊柱（通常是外环；可能含拆分留下的伪影，使用前需 cleanRing）。 */
        final List<Point2D.Double> spine;

        /** 被摘出的子环（每个子环以共享顶点开头，隐含闭合）。 */
        final List<List<Point2D.Double>> loops;

        SplitResult(List<Point2D.Double> spine, List<List<Point2D.Double>> loops) {
            this.spine = spine;
            this.loops = loops;
        }
    }

    /**
     * 把一个可能「桥接」的环拆成脊柱 + 子环。
     *
     * <p>桥接是 AoC2 表示复合省份的唯一方式：外环、飞地、孔洞被首尾相连
     * 拼成一条折线，连接处（桥）是同一段折线正反各走一次，因此填充时
     * 面积相消。拆分依据是「出现超过一次的顶点即桥的锚点」：
     * 同一个顶点相邻两次出现之间（沿环前行）夹着一段闭合子环。</p>
     */
    static SplitResult splitBridgedRing(List<Point2D.Double> ring) {
        List<List<Point2D.Double>> loops = new ArrayList<>();
        List<Point2D.Double> current = new ArrayList<>(ring);

        boolean found = true;
        while (found && current.size() >= 4) {
            found = false;
            // 按首次出现顺序建立「坐标 -> 出现下标列表」
            Map<Long, List<Integer>> occurrences = new LinkedHashMap<>();
            for (int i = 0; i < current.size(); i++) {
                occurrences.computeIfAbsent(key(current.get(i)), k -> new ArrayList<>()).add(i);
            }
            for (List<Integer> indices : occurrences.values()) {
                if (indices.size() < 2) {
                    continue;
                }
                int count = indices.size();
                for (int t = 0; t < count; t++) {
                    int i = indices.get(t);
                    int j = indices.get((t + 1) % count);
                    int size = current.size();
                    // 从 i 前行到 j 的边数（循环距离）
                    int distance = (j > i) ? (j - i) : (size - i + j);
                    if (distance < 3) {
                        continue;
                    }
                    // 子环 = current[i] + (i, j) 之间的内部点
                    List<Point2D.Double> loop = new ArrayList<>(distance);
                    loop.add(current.get(i));
                    for (int s = 1; s < distance; s++) {
                        loop.add(current.get((i + s) % size));
                    }
                    loops.add(loop);
                    // 移除 i+1..j（内部点 + 第二个锚点），保留 i
                    current = removeRangeCyclic(current, i, distance);
                    found = true;
                    break;
                }
                if (found) {
                    break;
                }
            }
        }
        return new SplitResult(current, loops);
    }

    /** 移除从 (start+1) 到 (start+distance) 的元素（循环索引），保留 start。 */
    private static List<Point2D.Double> removeRangeCyclic(List<Point2D.Double> list,
                                                          int start, int distance) {
        int size = list.size();
        List<Point2D.Double> result = new ArrayList<>(size - distance);
        for (int i = 0; i <= start; i++) {
            result.add(list.get(i));
        }
        for (int i = start + distance + 1; i < size; i++) {
            result.add(list.get(i));
        }
        return result;
    }

    // ------------------------------------------------------------------
    // 桥接（写入侧核心，读取侧用于飞地）
    // ------------------------------------------------------------------

    /**
     * 把一条子环（飞地或孔洞）桥接到基环的末尾锚点上。
     *
     * <p>结构：基环……, 锚点, 子环起点, 子环剩余点, 子环起点, 锚点。
     * 子环隐含闭合（末点回到子环起点），桥的正反两次行走使填充面积相消，
     * 与 AoC2 的复合省份表示完全一致。</p>
     */
    static void attachRing(List<Point2D.Double> base, List<Point2D.Double> ring) {
        if (ring == null || ring.size() < 3) {
            return;
        }
        Point2D.Double anchor = base.get(base.size() - 1);
        Point2D.Double start = ring.get(0);
        base.add(start);
        for (int i = 1; i < ring.size(); i++) {
            base.add(ring.get(i));
        }
        base.add(start);
        base.add(anchor);
    }
}
