package plotgenerator.util;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.HashMap;
import java.util.List;
import java.util.Map;

import org.locationtech.jts.geom.Coordinate;
import org.locationtech.jts.geom.Geometry;
import org.locationtech.jts.geom.GeometryFactory;
import org.locationtech.jts.geom.LinearRing;
import org.locationtech.jts.geom.Polygon;
import org.locationtech.jts.index.strtree.STRtree;
import org.locationtech.jts.operation.union.UnaryUnionOp;

/**
 * 修复地块覆盖中的细小缝隙（三叉/多叉接头处的拓扑破裂孔洞）。
 *
 * <p>工作方式：把所有地块的外环与洞环按统一方向（外环正向、洞环反向）拆成有向边，
 * 相邻地块的共享边方向相反、成对抵消；剩下的有向边就是整张覆盖的边界。其中
 * 负向（顺时针）闭环是没有被任何地块覆盖的缝隙。面积不超过 {@code maxGapArea}
 * 的缝隙会被并入共享边界最长的相邻地块（直接做环的边拼接，保持原有顶点坐标不变），
 * 从而消除三叉接头处的空洞，同时不产生重叠。</p>
 *
 * <p>该实现只做线性扫描与哈希查找，不依赖 JTS 的并集运算；只有极少数无法直接
 * 拼接的退化情况才回退到 JTS 并集。</p>
 */
public final class CoverageGapFiller {

    /** 默认修复的最大缝隙面积（平方像素）。 */
    public static final double DEFAULT_MAX_GAP_AREA = 256.0;

    private static final double AREA_EPSILON = 1.0e-7;
    private static final double COORD_SCALE = 1000.0;
    private static final GeometryFactory GF = new GeometryFactory();

    private CoverageGapFiller() {
    }

    /** 修复结果。 */
    public static final class Result {
        private final List<Polygon> polygons;
        private final int filledHoles;
        private final double filledArea;

        Result(List<Polygon> polygons, int filledHoles, double filledArea) {
            this.polygons = polygons;
            this.filledHoles = filledHoles;
            this.filledArea = filledArea;
        }

        public List<Polygon> getPolygons() {
            return polygons;
        }

        public int getFilledHoles() {
            return filledHoles;
        }

        public double getFilledArea() {
            return filledArea;
        }
    }

    /**
     * 把面积不超过 {@code maxGapArea} 的覆盖缝隙并入相邻地块。
     *
     * @param polygons 地块多边形（可含洞环），不会被修改
     * @param maxGapArea 最大修复面积（平方像素）；<=0 时不做任何事
     */
    public static Result fill(List<Polygon> polygons, double maxGapArea) {
        if (polygons == null || polygons.isEmpty() || maxGapArea <= 0.0) {
            return new Result(polygons, 0, 0.0);
        }
        int n = polygons.size();
        VertexTable vertices = new VertexTable();
        LongIntMap edgeCount = new LongIntMap(1 << 16);
        LongIntMap edgeOwner = new LongIntMap(1 << 16);
        for (int i = 0; i < n; i++) {
            Polygon polygon = polygons.get(i);
            if (polygon == null || polygon.isEmpty()) {
                continue;
            }
            addRingEdges(polygon.getExteriorRing().getCoordinates(), true,
                i, vertices, edgeCount, edgeOwner);
            for (int h = 0; h < polygon.getNumInteriorRing(); h++) {
                addRingEdges(polygon.getInteriorRingN(h).getCoordinates(), false,
                    i, vertices, edgeCount, edgeOwner);
            }
        }

        List<Gap> gaps = findGaps(vertices, edgeCount, edgeOwner, maxGapArea);
        if (gaps.isEmpty()) {
            return new Result(polygons, 0, 0.0);
        }

        Map<Integer, List<Gap>> gapsByOwner = new HashMap<>();
        for (Gap gap : gaps) {
            gapsByOwner.computeIfAbsent(gap.owner, key -> new ArrayList<>()).add(gap);
        }
        List<Polygon> result = new ArrayList<>(polygons);
        int filled = 0;
        double filledArea = 0.0;
        for (Map.Entry<Integer, List<Gap>> entry : gapsByOwner.entrySet()) {
            int owner = entry.getKey();
            if (owner < 0 || owner >= n) {
                continue;
            }
            Polygon original = polygons.get(owner);
            if (original == null || original.isEmpty()) {
                continue;
            }
            List<Gap> ownerGaps = entry.getValue();
            Polygon merged = mergeGaps(original, ownerGaps, vertices);
            if (merged != null && merged.isValid()) {
                result.set(owner, merged);
                filled += ownerGaps.size();
                for (Gap gap : ownerGaps) {
                    filledArea += gap.area;
                }
            }
        }
        return new Result(result, filled, filledArea);
    }

    // ------------------------------------------------------------------
    // 缝隙检测
    // ------------------------------------------------------------------

    private static List<Gap> findGaps(
            VertexTable vertices,
            LongIntMap edgeCount,
            LongIntMap edgeOwner,
            double maxGapArea) {
        IntList froms = new IntList(1024);
        IntList tos = new IntList(1024);
        collectRemainingEdges(edgeCount, froms, tos);
        if (froms.size == 0) {
            return new ArrayList<>();
        }
        List<Loop> loops = stitchLoops(vertices, froms, tos);
        List<Loop> positive = new ArrayList<>();
        List<Loop> holes = new ArrayList<>();
        for (Loop loop : loops) {
            if (loop.area > AREA_EPSILON) {
                positive.add(loop);
            } else if (loop.area < -AREA_EPSILON) {
                if (-loop.area <= maxGapArea) {
                    holes.add(loop);
                }
            }
        }
        if (holes.isEmpty()) {
            return new ArrayList<>();
        }

        STRtree positiveIndex = null;
        if (!positive.isEmpty()) {
            positiveIndex = new STRtree();
            for (int i = 0; i < positive.size(); i++) {
                positiveIndex.insert(positive.get(i).envelope(), i);
            }
            positiveIndex.build();
        }

        List<Gap> gaps = new ArrayList<>(holes.size());
        Map<Integer, Double> sharedByOwner = new HashMap<>();
        for (Loop hole : holes) {
            int count = hole.verts.length;
            sharedByOwner.clear();
            for (int i = 0; i < count; i++) {
                int a = hole.verts[i];
                int b = hole.verts[(i + 1) % count];
                int owner = edgeOwner.get(edgeKey(a, b)) - 1;
                if (owner < 0) {
                    continue;
                }
                double length = Math.hypot(
                    vertices.xs[a] - vertices.xs[b],
                    vertices.ys[a] - vertices.ys[b]);
                Double previous = sharedByOwner.get(owner);
                sharedByOwner.put(owner, previous == null ? length : previous + length);
            }
            int bestOwner = -1;
            double bestLength = -1.0;
            for (Map.Entry<Integer, Double> entry : sharedByOwner.entrySet()) {
                if (entry.getValue() > bestLength) {
                    bestLength = entry.getValue();
                    bestOwner = entry.getKey();
                }
            }
            if (bestOwner < 0) {
                continue;
            }

            List<int[]> islandHoles = new ArrayList<>();
            double islandArea = 0.0;
            if (positiveIndex != null) {
                Polygon holePolygon = GF.createPolygon(
                    toCoordinateArray(vertices, hole.verts));
                @SuppressWarnings("unchecked")
                List<Integer> candidates =
                    positiveIndex.query(hole.envelope());
                for (Integer candidateIndex : candidates) {
                    Loop candidate = positive.get(candidateIndex);
                    if (candidate.area >= -hole.area) {
                        continue;
                    }
                    if (!hole.envelope().contains(candidate.envelope())) {
                        continue;
                    }
                    int first = candidate.verts[0];
                    if (holePolygon.contains(GF.createPoint(new Coordinate(
                            vertices.xs[first], vertices.ys[first])))) {
                        islandHoles.add(reverse(candidate.verts));
                        islandArea += candidate.area;
                    }
                }
            }
            Gap gap = new Gap();
            gap.owner = bestOwner;
            gap.shell = reverse(hole.verts);
            gap.holes = islandHoles;
            gap.area = -hole.area - islandArea;
            gaps.add(gap);
        }
        return gaps;
    }

    // ------------------------------------------------------------------
    // 合并
    // ------------------------------------------------------------------

    private static Polygon mergeGaps(Polygon target, List<Gap> gaps, VertexTable vertices) {
        LongIntMap counts = new LongIntMap(1 << 10);
        addPolygonToCounts(target, vertices, counts);
        double expectedArea = target.getArea();
        for (Gap gap : gaps) {
            addRingIds(counts, gap.shell, true, vertices);
            for (int[] hole : gap.holes) {
                addRingIds(counts, hole, false, vertices);
            }
            expectedArea += gap.area;
        }

        IntList froms = new IntList(256);
        IntList tos = new IntList(256);
        collectRemainingEdges(counts, froms, tos);
        List<Loop> loops = stitchLoops(vertices, froms, tos);
        Loop shell = null;
        List<Loop> holes = new ArrayList<>();
        int shellCount = 0;
        for (Loop loop : loops) {
            if (loop.area > AREA_EPSILON) {
                shellCount++;
                shell = loop;
            } else if (loop.area < -AREA_EPSILON) {
                holes.add(loop);
            }
        }
        if (shellCount == 1 && shell != null) {
            LinearRing shellRing = GF.createLinearRing(
                toCoordinateArray(vertices, shell.verts));
            LinearRing[] holeRings = new LinearRing[holes.size()];
            for (int i = 0; i < holes.size(); i++) {
                holeRings[i] = GF.createLinearRing(
                    toCoordinateArray(vertices, holes.get(i).verts));
            }
            Polygon merged = GF.createPolygon(shellRing, holeRings);
            double tolerance = Math.max(1.0e-4, Math.abs(expectedArea) * 1.0e-3);
            if (merged.isValid()
                    && Math.abs(merged.getArea() - expectedArea) <= tolerance) {
                return merged;
            }
        }
        return unionFallback(target, gaps, vertices);
    }

    private static Polygon unionFallback(
            Polygon target, List<Gap> gaps, VertexTable vertices) {
        List<Geometry> parts = new ArrayList<>(gaps.size() + 1);
        parts.add(target);
        for (Gap gap : gaps) {
            LinearRing shellRing = GF.createLinearRing(
                toCoordinateArray(vertices, gap.shell));
            LinearRing[] holeRings = new LinearRing[gap.holes.size()];
            for (int i = 0; i < gap.holes.size(); i++) {
                holeRings[i] = GF.createLinearRing(
                    toCoordinateArray(vertices, gap.holes.get(i)));
            }
            Polygon gapPolygon = GF.createPolygon(shellRing, holeRings);
            if (gapPolygon.isValid()) {
                parts.add(gapPolygon);
            }
        }
        try {
            Geometry union = UnaryUnionOp.union(parts);
            if (union instanceof Polygon) {
                return (Polygon) union;
            }
            if (union != null && union.getNumGeometries() == 1
                    && union.getGeometryN(0) instanceof Polygon) {
                return (Polygon) union.getGeometryN(0);
            }
        } catch (RuntimeException ignored) {
            // 退化情况：保留原多边形
        }
        return null;
    }

    // ------------------------------------------------------------------
    // 边与环
    // ------------------------------------------------------------------

    private static void addPolygonToCounts(
            Polygon polygon, VertexTable vertices, LongIntMap counts) {
        addRingCoordinates(polygon.getExteriorRing().getCoordinates(), true,
            vertices, counts);
        for (int h = 0; h < polygon.getNumInteriorRing(); h++) {
            addRingCoordinates(polygon.getInteriorRingN(h).getCoordinates(), false,
                vertices, counts);
        }
    }

    private static void addRingEdges(
            Coordinate[] coordinates,
            boolean shell,
            int ownerIndex,
            VertexTable vertices,
            LongIntMap edgeCount,
            LongIntMap edgeOwner) {
        int count = coordinates.length - 1;
        if (count < 3) {
            return;
        }
        boolean reverse = shouldReverse(coordinates, count, shell);
        for (int i = 0; i < count; i++) {
            Coordinate a = coordinates[i];
            Coordinate b = coordinates[(i + 1) % count];
            if (reverse) {
                Coordinate swap = a;
                a = b;
                b = swap;
            }
            int from = vertices.id(a.x, a.y);
            int to = vertices.id(b.x, b.y);
            if (from == to) {
                continue;
            }
            long key = edgeKey(from, to);
            edgeCount.add(key, 1);
            edgeOwner.putIfAbsent(key, ownerIndex + 1);
        }
    }

    private static void addRingCoordinates(
            Coordinate[] coordinates,
            boolean shell,
            VertexTable vertices,
            LongIntMap counts) {
        int count = coordinates.length - 1;
        if (count < 3) {
            return;
        }
        boolean reverse = shouldReverse(coordinates, count, shell);
        for (int i = 0; i < count; i++) {
            Coordinate a = coordinates[i];
            Coordinate b = coordinates[(i + 1) % count];
            if (reverse) {
                Coordinate swap = a;
                a = b;
                b = swap;
            }
            int from = vertices.id(a.x, a.y);
            int to = vertices.id(b.x, b.y);
            if (from == to) {
                continue;
            }
            counts.add(edgeKey(from, to), 1);
        }
    }

    private static void addRingIds(
            LongIntMap counts,
            int[] ring,
            boolean shell,
            VertexTable vertices) {
        int count = ring.length;
        if (count < 3) {
            return;
        }
        double area = signedArea(vertices, ring);
        boolean reverse = shell ? (area < 0.0) : (area > 0.0);
        for (int i = 0; i < count; i++) {
            int a = ring[i];
            int b = ring[(i + 1) % count];
            if (reverse) {
                int swap = a;
                a = b;
                b = swap;
            }
            if (a == b) {
                continue;
            }
            counts.add(edgeKey(a, b), 1);
        }
    }

    private static boolean shouldReverse(Coordinate[] coordinates, int count, boolean shell) {
        double area2 = 0.0;
        for (int i = 0; i < count; i++) {
            Coordinate a = coordinates[i];
            Coordinate b = coordinates[(i + 1) % count];
            area2 += a.x * b.y - b.x * a.y;
        }
        return shell ? area2 < 0.0 : area2 > 0.0;
    }

    private static void collectRemainingEdges(
            LongIntMap counts, IntList froms, IntList tos) {
        int capacity = counts.capacity();
        for (int slot = 0; slot < capacity; slot++) {
            int count = counts.valueAt(slot);
            if (count == 0) {
                continue;
            }
            long key = counts.keyAt(slot);
            int from = (int) (key >>> 32);
            int to = (int) key;
            int reverseCount = counts.get(edgeKey(to, from));
            int remaining = count - reverseCount;
            for (int i = 0; i < remaining; i++) {
                froms.add(from);
                tos.add(to);
            }
        }
    }

    private static List<Loop> stitchLoops(
            VertexTable vertices, IntList froms, IntList tos) {
        int edgeCount = froms.size;
        List<Loop> loops = new ArrayList<>();
        if (edgeCount == 0) {
            return loops;
        }
        int maxVertex = vertices.size;
        int[] head = new int[maxVertex + 1];
        Arrays.fill(head, -1);
        int[] next = new int[edgeCount];
        for (int i = 0; i < edgeCount; i++) {
            int from = froms.data[i];
            next[i] = head[from];
            head[from] = i;
        }
        boolean[] used = new boolean[edgeCount];
        for (int start = 0; start < edgeCount; start++) {
            if (used[start]) {
                continue;
            }
            int startVertex = froms.data[start];
            IntList ring = new IntList(16);
            ring.add(startVertex);
            int currentEdge = start;
            int currentFrom = startVertex;
            boolean closed = false;
            for (int guard = 0; guard <= edgeCount; guard++) {
                used[currentEdge] = true;
                int v = tos.data[currentEdge];
                if (v == startVertex) {
                    closed = true;
                    break;
                }
                ring.add(v);
                int nextEdge = chooseNextEdge(
                    vertices, head, next, tos.data, used, currentFrom, v);
                if (nextEdge < 0) {
                    break;
                }
                currentFrom = v;
                currentEdge = nextEdge;
            }
            if (!closed || ring.size < 3) {
                continue;
            }
            int[] verts = ring.toArray();
            double area = signedArea(vertices, verts);
            if (Math.abs(area) <= AREA_EPSILON) {
                continue;
            }
            Loop loop = new Loop();
            loop.verts = verts;
            loop.area = area;
            loop.minX = Double.POSITIVE_INFINITY;
            loop.minY = Double.POSITIVE_INFINITY;
            loop.maxX = Double.NEGATIVE_INFINITY;
            loop.maxY = Double.NEGATIVE_INFINITY;
            for (int vertex : verts) {
                double x = vertices.xs[vertex];
                double y = vertices.ys[vertex];
                if (x < loop.minX) loop.minX = x;
                if (y < loop.minY) loop.minY = y;
                if (x > loop.maxX) loop.maxX = x;
                if (y > loop.maxY) loop.maxY = y;
            }
            loops.add(loop);
        }
        return loops;
    }

    private static int chooseNextEdge(
            VertexTable vertices,
            int[] head,
            int[] next,
            int[] edgeTos,
            boolean[] used,
            int fromVertex,
            int atVertex) {
        int bestEdge = -1;
        double bestDelta = Double.POSITIVE_INFINITY;
        double reverseX = vertices.xs[fromVertex] - vertices.xs[atVertex];
        double reverseY = vertices.ys[fromVertex] - vertices.ys[atVertex];
        double reverseAngle = Math.atan2(reverseY, reverseX);
        double twoPi = Math.PI * 2.0;
        for (int edge = head[atVertex]; edge >= 0; edge = next[edge]) {
            if (used[edge]) {
                continue;
            }
            int toVertex = edgeTos[edge];
            double outX = vertices.xs[toVertex] - vertices.xs[atVertex];
            double outY = vertices.ys[toVertex] - vertices.ys[atVertex];
            double outAngle = Math.atan2(outY, outX);
            double delta = reverseAngle - outAngle;
            while (delta <= 1.0e-12) {
                delta += twoPi;
            }
            while (delta > twoPi) {
                delta -= twoPi;
            }
            if (delta < bestDelta) {
                bestDelta = delta;
                bestEdge = edge;
            }
        }
        return bestEdge;
    }

    private static double signedArea(VertexTable vertices, int[] ring) {
        double sum = 0.0;
        int count = ring.length;
        for (int i = 0; i < count; i++) {
            int a = ring[i];
            int b = ring[(i + 1) % count];
            sum += vertices.xs[a] * vertices.ys[b]
                - vertices.xs[b] * vertices.ys[a];
        }
        return sum * 0.5;
    }

    private static Coordinate[] toCoordinateArray(VertexTable vertices, int[] ring) {
        Coordinate[] coordinates = new Coordinate[ring.length + 1];
        for (int i = 0; i < ring.length; i++) {
            int vertex = ring[i];
            coordinates[i] = new Coordinate(
                vertices.xs[vertex], vertices.ys[vertex]);
        }
        coordinates[ring.length] = coordinates[0].copy();
        return coordinates;
    }

    private static int[] reverse(int[] ring) {
        int[] result = new int[ring.length];
        for (int i = 0; i < ring.length; i++) {
            result[i] = ring[ring.length - 1 - i];
        }
        return result;
    }

    private static long edgeKey(int from, int to) {
        return ((long) from << 32) | (to & 0xFFFFFFFFL);
    }

    // ------------------------------------------------------------------
    // 数据结构
    // ------------------------------------------------------------------

    private static final class Gap {
        int owner;
        int[] shell;
        List<int[]> holes;
        double area;
    }

    private static final class Loop {
        int[] verts;
        double area;
        double minX;
        double minY;
        double maxX;
        double maxY;

        org.locationtech.jts.geom.Envelope envelope() {
            return new org.locationtech.jts.geom.Envelope(minX, maxX, minY, maxY);
        }
    }

    private static final class VertexTable {
        private final LongIntMap ids = new LongIntMap(1 << 12);
        double[] xs = new double[1024];
        double[] ys = new double[1024];
        int size;

        int id(double x, double y) {
            long key = vertexKey(x, y);
            int existing = ids.get(key);
            if (existing != 0) {
                return existing;
            }
            int id = ++size;
            if (id == xs.length) {
                int capacity = xs.length * 2;
                xs = Arrays.copyOf(xs, capacity);
                ys = Arrays.copyOf(ys, capacity);
            }
            xs[id] = x;
            ys[id] = y;
            ids.put(key, id);
            return id;
        }

        private static long vertexKey(double x, double y) {
            long qx = Math.round(x * COORD_SCALE);
            long qy = Math.round(y * COORD_SCALE);
            return (qx << 32) ^ (qy & 0xFFFFFFFFL);
        }
    }

    private static final class LongIntMap {
        private long[] keys;
        private int[] values;
        private int mask;
        private int size;
        private int threshold;

        LongIntMap(int expected) {
            int capacity = 16;
            while (capacity < expected * 2) {
                capacity <<= 1;
            }
            keys = new long[capacity];
            values = new int[capacity];
            mask = capacity - 1;
            threshold = (int) (capacity * 0.7);
        }

        int get(long key) {
            int slot = hash(key) & mask;
            while (true) {
                int value = values[slot];
                if (value == 0) {
                    return 0;
                }
                if (keys[slot] == key) {
                    return value;
                }
                slot = (slot + 1) & mask;
            }
        }

        void put(long key, int value) {
            if (value == 0) {
                return;
            }
            if (size + 1 > threshold) {
                rehash();
            }
            int slot = hash(key) & mask;
            while (true) {
                int existing = values[slot];
                if (existing == 0) {
                    keys[slot] = key;
                    values[slot] = value;
                    size++;
                    return;
                }
                if (keys[slot] == key) {
                    values[slot] = value;
                    return;
                }
                slot = (slot + 1) & mask;
            }
        }

        void putIfAbsent(long key, int value) {
            if (value == 0) {
                return;
            }
            if (size + 1 > threshold) {
                rehash();
            }
            int slot = hash(key) & mask;
            while (true) {
                int existing = values[slot];
                if (existing == 0) {
                    keys[slot] = key;
                    values[slot] = value;
                    size++;
                    return;
                }
                if (keys[slot] == key) {
                    return;
                }
                slot = (slot + 1) & mask;
            }
        }

        void add(long key, int delta) {
            if (size + 1 > threshold) {
                rehash();
            }
            int slot = hash(key) & mask;
            while (true) {
                int existing = values[slot];
                if (existing == 0) {
                    keys[slot] = key;
                    values[slot] = delta;
                    size++;
                    return;
                }
                if (keys[slot] == key) {
                    values[slot] = existing + delta;
                    return;
                }
                slot = (slot + 1) & mask;
            }
        }

        int capacity() {
            return values.length;
        }

        long keyAt(int slot) {
            return keys[slot];
        }

        int valueAt(int slot) {
            return values[slot];
        }

        private void rehash() {
            long[] oldKeys = keys;
            int[] oldValues = values;
            int capacity = oldKeys.length * 2;
            keys = new long[capacity];
            values = new int[capacity];
            mask = capacity - 1;
            threshold = (int) (capacity * 0.7);
            size = 0;
            for (int i = 0; i < oldKeys.length; i++) {
                int value = oldValues[i];
                if (value == 0) {
                    continue;
                }
                put(oldKeys[i], value);
            }
        }

        private static int hash(long key) {
            key ^= key >>> 33;
            key *= 0xff51afd7ed558ccdL;
            key ^= key >>> 33;
            key *= 0xc4ceb9fe1a85ec53L;
            key ^= key >>> 33;
            return (int) key;
        }
    }

    private static final class IntList {
        int[] data;
        int size;

        IntList(int capacity) {
            data = new int[Math.max(4, capacity)];
        }

        void add(int value) {
            if (size == data.length) {
                data = Arrays.copyOf(data, data.length * 2);
            }
            data[size++] = value;
        }

        int[] toArray() {
            return Arrays.copyOf(data, size);
        }
    }
}
