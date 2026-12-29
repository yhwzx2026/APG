package plotgenerator.util;

import java.awt.geom.Point2D;
import java.util.ArrayList;
import java.util.Collections;
import java.util.HashMap;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;

import org.locationtech.jts.geom.Envelope;
import org.locationtech.jts.index.strtree.STRtree;

/**
 * Simplifies a polygon coverage as a shared edge network.
 *
 * <p>Raster province borders are exact before simplification: adjacent polygons contain the same
 * unit edges in opposite directions. This class groups those edges by their owner set, joins them
 * into maximal chains between topology junctions, simplifies every chain once, and then writes the
 * same simplified chain back to every owner. Junction coordinates are never moved.
 */
public final class TopologyPreservingCoverageSimplifier {

    private static final double KEY_SCALE = 1_000_000.0;
    private static final double POINT_EPSILON = 1.0e-7;
    private static final double MIN_DETAIL_SPAN = 16.0;
    private static final double DETAIL_SPAN_PER_TOLERANCE = 16.0;
    private static final double SHAPE_DETAIL_TOLERANCE_FACTOR = 0.85;
    private TopologyPreservingCoverageSimplifier() {
    }

    public static Result simplify(List<List<Point2D.Double>> polygons, double tolerance) {
        if (polygons == null || polygons.isEmpty()) {
            return new Result(Collections.emptyList(), 0, 0, 0, 0, 0, 0);
        }

        double normalizedTolerance = Math.max(0.0, tolerance);
        Result rasterResult =
            RasterTopologyPreservingCoverageSimplifier.trySimplify(
                polygons, normalizedTolerance);
        if (rasterResult != null) {
            return rasterResult;
        }

        double maxDetailSpan = normalizedTolerance > 0.0
            ? Math.max(MIN_DETAIL_SPAN, normalizedTolerance * DETAIL_SPAN_PER_TOLERANCE)
            : Double.POSITIVE_INFINITY;
        List<List<VertexKey>> rings = new ArrayList<>(polygons.size());
        Map<EdgeKey, EdgeRecord> edgeIndex = new LinkedHashMap<>();
        int verticesBefore = 0;

        for (int polygonIndex = 0; polygonIndex < polygons.size(); polygonIndex++) {
            List<VertexKey> ring = normalizeRing(polygons.get(polygonIndex));
            rings.add(ring);
            verticesBefore += ring.size();

            if (ring.size() < 3) {
                continue;
            }
            for (int i = 0; i < ring.size(); i++) {
                VertexKey from = ring.get(i);
                VertexKey to = ring.get((i + 1) % ring.size());
                if (from.equals(to)) {
                    continue;
                }
                EdgeKey edgeKey = new EdgeKey(from, to);
                EdgeRecord edge = edgeIndex.computeIfAbsent(
                    edgeKey, key -> new EdgeRecord(key.first, key.second));
                edge.addOwner(polygonIndex);
            }
        }

        Map<Long, List<EdgeRecord>> edgesByOwners = new LinkedHashMap<>();
        for (EdgeRecord edge : edgeIndex.values()) {
            edgesByOwners.computeIfAbsent(edge.ownerKey(), key -> new ArrayList<>()).add(edge);
        }

        List<Chain> chains = new ArrayList<>();
        int junctionCount = 0;
        int sharedChainCount = 0;

        for (Map.Entry<Long, List<EdgeRecord>> entry : edgesByOwners.entrySet()) {
            ChainBuildResult built = buildChains(entry.getValue());
            chains.addAll(built.chains);
            junctionCount += built.junctionCount;
            if (!entry.getValue().isEmpty() && entry.getValue().get(0).isShared()) {
                sharedChainCount += built.chains.size();
            }
        }
        edgesByOwners.clear();

        long simplifyStarted = System.nanoTime();
        int simplifiedChainCount =
            simplifyNetwork(
                chains,
                normalizedTolerance * SHAPE_DETAIL_TOLERANCE_FACTOR,
                maxDetailSpan);
        double simplifySeconds = (System.nanoTime() - simplifyStarted) / 1_000_000_000.0;
        System.out.printf(
            "[覆盖拓扑简化] 独立共享链候选简化: 总链=%d, 有效简化=%d, 耗时=%.2fs%n",
            chains.size(), simplifiedChainCount, simplifySeconds);

        long protectionStarted = System.nanoTime();
        protectPlanarNetwork(chains);
        double protectionSeconds =
            (System.nanoTime() - protectionStarted) / 1_000_000_000.0;
        System.out.printf(
            "[覆盖拓扑简化] 全局平面碰撞保护完成: 耗时=%.2fs%n",
            protectionSeconds);
        List<List<Point2D.Double>> rebuilt = rebuildPolygons(rings, edgeIndex);
        int verticesAfter = 0;
        for (List<Point2D.Double> polygon : rebuilt) {
            verticesAfter += polygon.size();
        }

        return new Result(
            rebuilt,
            edgeIndex.size(),
            chains.size(),
            sharedChainCount,
            junctionCount,
            verticesBefore,
            verticesAfter);
    }

    private static ChainBuildResult buildChains(List<EdgeRecord> edges) {
        Map<VertexKey, List<EdgeRecord>> adjacency = new HashMap<>();
        for (EdgeRecord edge : edges) {
            adjacency.computeIfAbsent(edge.first, key -> new ArrayList<>()).add(edge);
            adjacency.computeIfAbsent(edge.second, key -> new ArrayList<>()).add(edge);
        }

        List<Chain> chains = new ArrayList<>();
        int junctionCount = 0;

        for (Map.Entry<VertexKey, List<EdgeRecord>> entry : adjacency.entrySet()) {
            if (entry.getValue().size() == 2) {
                continue;
            }
            junctionCount++;
            for (EdgeRecord edge : entry.getValue()) {
                if (!edge.used) {
                    TracedChain traced =
                        traceChain(entry.getKey(), edge, adjacency);
                    chains.add(createChain(
                        traced.original, traced.edges, traced.closed));
                }
            }
        }

        for (EdgeRecord edge : edges) {
            if (!edge.used) {
                TracedChain traced =
                    traceChain(edge.first, edge, adjacency);
                chains.add(createChain(
                    traced.original, traced.edges, traced.closed));
            }
        }

        return new ChainBuildResult(chains, junctionCount);
    }

    private static TracedChain traceChain(
            VertexKey start,
            EdgeRecord firstEdge,
            Map<VertexKey, List<EdgeRecord>> adjacency) {

        List<VertexKey> original = new ArrayList<>();
        List<EdgeRecord> chainEdges = new ArrayList<>();
        original.add(start);

        VertexKey current = start;
        EdgeRecord edge = firstEdge;
        boolean closed = false;

        while (edge != null && !edge.used) {
            edge.used = true;
            chainEdges.add(edge);

            VertexKey next = edge.other(current);
            original.add(next);
            if (next.equals(start)) {
                closed = true;
                break;
            }

            List<EdgeRecord> incident = adjacency.getOrDefault(next, Collections.emptyList());
            if (incident.size() != 2) {
                break;
            }

            EdgeRecord nextEdge = null;
            for (EdgeRecord candidate : incident) {
                if (!candidate.used) {
                    nextEdge = candidate;
                    break;
                }
            }
            current = next;
            edge = nextEdge;
        }

        return new TracedChain(original, chainEdges, closed);
    }

    private static Chain createChain(
            List<VertexKey> points,
            List<EdgeRecord> edges,
            boolean closed) {
        Chain chain = new Chain(new ArrayList<>(points), closed);
        for (EdgeRecord edge : edges) {
            edge.chain = chain;
        }
        return chain;
    }

    private static boolean isCollinear(List<VertexKey> points) {
        if (points.size() <= 2) {
            return true;
        }
        Point2D.Double first = points.get(0).toPoint();
        Point2D.Double last = points.get(points.size() - 1).toPoint();
        double dx = last.x - first.x;
        double dy = last.y - first.y;
        double chordLength = Math.hypot(dx, dy);
        if (chordLength <= POINT_EPSILON) {
            return false;
        }

        for (int i = 1; i < points.size() - 1; i++) {
            Point2D.Double point = points.get(i).toPoint();
            double distance = Math.abs(
                dx * (first.y - point.y) - (first.x - point.x) * dy)
                / chordLength;
            if (distance > POINT_EPSILON) {
                return false;
            }
        }
        return true;
    }

    private static int simplifyNetwork(
            List<Chain> chains,
            double tolerance,
            double maxDetailSpan) {
        if (chains.isEmpty() || tolerance <= 0) {
            return 0;
        }

        int simplifiedChainCount = 0;
        for (Chain chain : chains) {
            if (simplifyChainFast(chain, tolerance, maxDetailSpan)) {
                simplifiedChainCount++;
            }
        }
        return simplifiedChainCount;
    }

    /**
     * Builds a cheap per-chain candidate. Cross-chain topology is validated later by the
     * spatially indexed collision pass, so the expensive global JTS simplifier is not needed.
     */
    private static boolean simplifyChainFast(
            Chain chain,
            double tolerance,
            double maxDetailSpan) {
        int originalSize = chain.original.size();
        int originalUniqueSize = chain.closed ? originalSize - 1 : originalSize;
        int minimumSize = chain.closed ? 3 : 2;
        if (originalUniqueSize <= minimumSize) {
            return false;
        }

        double effectiveTolerance = tolerance;
        if (effectiveTolerance > 0.0 && originalUniqueSize > 3) {
            double minX = Double.POSITIVE_INFINITY;
            double minY = Double.POSITIVE_INFINITY;
            double maxX = Double.NEGATIVE_INFINITY;
            double maxY = Double.NEGATIVE_INFINITY;
            for (int i = 0; i < originalUniqueSize; i++) {
                VertexKey vk = chain.original.get(i);
                Point2D.Double pt = vk.toPoint();
                minX = Math.min(minX, pt.x);
                minY = Math.min(minY, pt.y);
                maxX = Math.max(maxX, pt.x);
                maxY = Math.max(maxY, pt.y);
            }
            double chainSpan = Math.hypot(maxX - minX, maxY - minY);
            if (chainSpan < 64.0) {
                double scale = Math.max(0.25, chainSpan / 64.0);
                effectiveTolerance = effectiveTolerance * scale;
            }
        }

        List<Point2D.Double> candidate;
        if (!chain.closed && isCollinear(chain.original)) {
            candidate = new ArrayList<>(2);
            candidate.add(chain.original.get(0).toPoint());
            candidate.add(chain.original.get(originalSize - 1).toPoint());
        } else if (chain.closed) {
            candidate =
                simplifyClosedChain(chain.original, effectiveTolerance, maxDetailSpan);
        } else {
            candidate = douglasPeucker(
                toPointList(chain.original, originalUniqueSize),
                effectiveTolerance,
                maxDetailSpan);
        }

        if (candidate.size() < minimumSize
                || candidate.size() >= originalUniqueSize
                || hasSelfIntersection(candidate, chain.closed)) {
            return false;
        }
        chain.simplified = candidate;
        return true;
    }

    private static List<Point2D.Double> simplifyClosedChain(
            List<VertexKey> original,
            double tolerance,
            double maxDetailSpan) {
        int pointCount = original.size() - 1;
        List<Point2D.Double> points = toPointList(original, pointCount);
        if (pointCount < 4) {
            return points;
        }

        int anchor = 0;
        int opposite = 1;
        double farthestDistance = -1.0;
        Point2D.Double first = points.get(anchor);
        for (int i = 1; i < pointCount; i++) {
            double distance = first.distanceSq(points.get(i));
            if (distance > farthestDistance) {
                farthestDistance = distance;
                opposite = i;
            }
        }

        List<Point2D.Double> firstPath =
            douglasPeucker(
                new ArrayList<>(points.subList(anchor, opposite + 1)),
                tolerance,
                maxDetailSpan);
        List<Point2D.Double> secondPath = new ArrayList<>();
        for (int i = opposite; i < pointCount; i++) {
            secondPath.add(points.get(i));
        }
        secondPath.add(points.get(anchor));
        secondPath = douglasPeucker(secondPath, tolerance, maxDetailSpan);

        List<Point2D.Double> result = new ArrayList<>(
            firstPath.size() + Math.max(0, secondPath.size() - 2));
        result.addAll(firstPath);
        for (int i = 1; i < secondPath.size() - 1; i++) {
            result.add(secondPath.get(i));
        }
        return result;
    }

    private static List<Point2D.Double> toPointList(
            List<VertexKey> points, int pointCount) {
        List<Point2D.Double> result = new ArrayList<>(pointCount);
        for (int i = 0; i < pointCount; i++) {
            result.add(points.get(i).toPoint());
        }
        return result;
    }

    private static List<Point2D.Double> douglasPeucker(
            List<Point2D.Double> points,
            double tolerance,
            double maxDetailSpan) {
        if (points.size() <= 2) {
            return copyPoints(points);
        }

        boolean[] keep = new boolean[points.size()];
        double[] cumulativeLengths = cumulativeLengths(points);
        keep[0] = true;
        keep[points.size() - 1] = true;
        markDouglasPeucker(
            points,
            0,
            points.size() - 1,
            tolerance * tolerance,
            maxDetailSpan,
            cumulativeLengths,
            keep);
        removeUnitGridSteps(
            points,
            Math.max(tolerance * tolerance, 1.0 + POINT_EPSILON),
            maxDetailSpan,
            cumulativeLengths,
            keep);

        List<Point2D.Double> result = new ArrayList<>();
        for (int i = 0; i < points.size(); i++) {
            if (keep[i]) {
                result.add(copyPoint(points.get(i)));
            }
        }
        return result;
    }

    private static void removeUnitGridSteps(
            List<Point2D.Double> points,
            double cleanupToleranceSquared,
            double maxDetailSpan,
            double[] cumulativeLengths,
            boolean[] keep) {
        boolean changed;
        do {
            changed = false;
            int before = -1;
            int first = -1;
            for (int second = 0; second < points.size(); second++) {
                if (!keep[second]) {
                    continue;
                }
                if (first >= 0
                        && isUnitOrthogonal(
                            points.get(first), points.get(second))) {
                    int after = nextKeptIndex(keep, second);
                    double removeFirstScore = removalScore(
                        points,
                        before,
                        second,
                        cleanupToleranceSquared,
                        maxDetailSpan,
                        cumulativeLengths);
                    double removeSecondScore = removalScore(
                        points,
                        first,
                        after,
                        cleanupToleranceSquared,
                        maxDetailSpan,
                        cumulativeLengths);
                    if (Double.isFinite(removeFirstScore)
                            || Double.isFinite(removeSecondScore)) {
                        if (removeFirstScore <= removeSecondScore) {
                            keep[first] = false;
                        } else {
                            keep[second] = false;
                        }
                        changed = true;
                        break;
                    }
                }
                before = first;
                first = second;
            }
        } while (changed);
    }

    private static int nextKeptIndex(boolean[] keep, int index) {
        for (int i = index + 1; i < keep.length; i++) {
            if (keep[i]) {
                return i;
            }
        }
        return -1;
    }

    private static double removalScore(
            List<Point2D.Double> points,
            int start,
            int end,
            double cleanupToleranceSquared,
            double maxDetailSpan,
            double[] cumulativeLengths) {
        if (start < 0 || end < 0 || end <= start + 1) {
            return Double.POSITIVE_INFINITY;
        }
        if (Double.isFinite(maxDetailSpan)
                && cumulativeLengths[end] - cumulativeLengths[start]
                    > maxDetailSpan + POINT_EPSILON) {
            return Double.POSITIVE_INFINITY;
        }

        Point2D.Double first = points.get(start);
        Point2D.Double last = points.get(end);
        double maximumDistanceSquared = 0.0;
        for (int i = start + 1; i < end; i++) {
            maximumDistanceSquared = Math.max(
                maximumDistanceSquared,
                pointToSegmentDistanceSquared(points.get(i), first, last));
        }
        return maximumDistanceSquared <= cleanupToleranceSquared
            ? maximumDistanceSquared
            : Double.POSITIVE_INFINITY;
    }

    private static boolean isUnitOrthogonal(
            Point2D.Double first, Point2D.Double second) {
        double dx = Math.abs(first.x - second.x);
        double dy = Math.abs(first.y - second.y);
        return Math.hypot(dx, dy) <= 1.0 + POINT_EPSILON
            && (dx <= POINT_EPSILON || dy <= POINT_EPSILON);
    }

    private static void markDouglasPeucker(
            List<Point2D.Double> points,
            int start,
            int end,
            double toleranceSquared,
            double maxDetailSpan,
            double[] cumulativeLengths,
            boolean[] keep) {
        if (end <= start + 1) {
            return;
        }

        Point2D.Double first = points.get(start);
        Point2D.Double last = points.get(end);
        int farthestIndex = -1;
        double farthestDistance = toleranceSquared;
        for (int i = start + 1; i < end; i++) {
            double distance = pointToSegmentDistanceSquared(points.get(i), first, last);
            if (distance > farthestDistance) {
                farthestDistance = distance;
                farthestIndex = i;
            }
        }
        if (farthestIndex < 0
                && Double.isFinite(maxDetailSpan)
                && cumulativeLengths[end] - cumulativeLengths[start] > maxDetailSpan) {
            farthestIndex =
                midpointByLength(cumulativeLengths, start, end);
        }
        if (farthestIndex < 0) {
            return;
        }

        keep[farthestIndex] = true;
        markDouglasPeucker(
            points,
            start,
            farthestIndex,
            toleranceSquared,
            maxDetailSpan,
            cumulativeLengths,
            keep);
        markDouglasPeucker(
            points,
            farthestIndex,
            end,
            toleranceSquared,
            maxDetailSpan,
            cumulativeLengths,
            keep);
    }

    private static double[] cumulativeLengths(List<Point2D.Double> points) {
        double[] lengths = new double[points.size()];
        for (int i = 1; i < points.size(); i++) {
            lengths[i] =
                lengths[i - 1] + points.get(i - 1).distance(points.get(i));
        }
        return lengths;
    }

    private static int midpointByLength(
            double[] cumulativeLengths, int start, int end) {
        double target =
            (cumulativeLengths[start] + cumulativeLengths[end]) * 0.5;
        int low = start + 1;
        int high = end - 1;
        while (low < high) {
            int middle = (low + high) >>> 1;
            if (cumulativeLengths[middle] < target) {
                low = middle + 1;
            } else {
                high = middle;
            }
        }
        if (low > start + 1
                && Math.abs(cumulativeLengths[low - 1] - target)
                    < Math.abs(cumulativeLengths[low] - target)) {
            return low - 1;
        }
        return low;
    }

    private static double pointToSegmentDistanceSquared(
            Point2D.Double point, Point2D.Double first, Point2D.Double last) {
        double dx = last.x - first.x;
        double dy = last.y - first.y;
        double lengthSquared = dx * dx + dy * dy;
        if (lengthSquared <= POINT_EPSILON * POINT_EPSILON) {
            return point.distanceSq(first);
        }

        double projection = ((point.x - first.x) * dx + (point.y - first.y) * dy)
            / lengthSquared;
        if (projection <= 0.0) {
            return point.distanceSq(first);
        }
        if (projection >= 1.0) {
            return point.distanceSq(last);
        }

        double projectedX = first.x + projection * dx;
        double projectedY = first.y + projection * dy;
        double offsetX = point.x - projectedX;
        double offsetY = point.y - projectedY;
        return offsetX * offsetX + offsetY * offsetY;
    }

    private static List<Point2D.Double> copyPoints(List<Point2D.Double> points) {
        List<Point2D.Double> result = new ArrayList<>(points.size());
        for (Point2D.Double point : points) {
            result.add(copyPoint(point));
        }
        return result;
    }

    private static boolean hasSelfIntersection(
            List<Point2D.Double> points, boolean closed) {
        int segmentCount = closed ? points.size() : points.size() - 1;
        for (int firstIndex = 0; firstIndex < segmentCount; firstIndex++) {
            Point2D.Double firstStart = points.get(firstIndex);
            Point2D.Double firstEnd = points.get((firstIndex + 1) % points.size());
            for (int secondIndex = firstIndex + 1;
                    secondIndex < segmentCount;
                    secondIndex++) {
                boolean adjacent = secondIndex == firstIndex + 1
                    || (closed && firstIndex == 0 && secondIndex == segmentCount - 1);
                if (adjacent) {
                    continue;
                }
                Point2D.Double secondStart = points.get(secondIndex);
                Point2D.Double secondEnd = points.get((secondIndex + 1) % points.size());
                if (segmentsIntersect(firstStart, firstEnd, secondStart, secondEnd)) {
                    return true;
                }
            }
        }
        return false;
    }

    private static boolean segmentsIntersect(
            Point2D.Double firstStart,
            Point2D.Double firstEnd,
            Point2D.Double secondStart,
            Point2D.Double secondEnd) {
        double firstOrientation = orientation(firstStart, firstEnd, secondStart);
        double secondOrientation = orientation(firstStart, firstEnd, secondEnd);
        double thirdOrientation = orientation(secondStart, secondEnd, firstStart);
        double fourthOrientation = orientation(secondStart, secondEnd, firstEnd);

        if (oppositeSigns(firstOrientation, secondOrientation)
                && oppositeSigns(thirdOrientation, fourthOrientation)) {
            return true;
        }
        return isOnSegment(firstStart, firstEnd, secondStart)
            || isOnSegment(firstStart, firstEnd, secondEnd)
            || isOnSegment(secondStart, secondEnd, firstStart)
            || isOnSegment(secondStart, secondEnd, firstEnd);
    }

    private static double orientation(
            Point2D.Double first, Point2D.Double second, Point2D.Double third) {
        return (second.x - first.x) * (third.y - first.y)
            - (second.y - first.y) * (third.x - first.x);
    }

    private static boolean oppositeSigns(double first, double second) {
        return (first > POINT_EPSILON && second < -POINT_EPSILON)
            || (first < -POINT_EPSILON && second > POINT_EPSILON);
    }

    private static boolean isOnSegment(
            Point2D.Double first, Point2D.Double second, Point2D.Double point) {
        if (Math.abs(orientation(first, second, point)) > POINT_EPSILON) {
            return false;
        }
        return point.x >= Math.min(first.x, second.x) - POINT_EPSILON
            && point.x <= Math.max(first.x, second.x) + POINT_EPSILON
            && point.y >= Math.min(first.y, second.y) - POINT_EPSILON
            && point.y <= Math.max(first.y, second.y) + POINT_EPSILON;
    }

    private static void protectPlanarNetwork(List<Chain> chains) {
        int totalRolledBack = 0;
        int iterationCount = 0;

        while (true) {
            iterationCount++;
            List<ChainPath> paths = new ArrayList<>(chains.size());
            STRtree index = new STRtree();
            for (int i = 0; i < chains.size(); i++) {
                ChainPath path = new ChainPath(chains.get(i));
                paths.add(path);
                index.insert(path.envelope, i);
            }

            boolean[] rollBack = new boolean[chains.size()];
            int rollBackCount = 0;
            for (int i = 0; i < chains.size(); i++) {
                ChainPath firstPath = paths.get(i);
                @SuppressWarnings("unchecked")
                List<Integer> candidates = index.query(firstPath.envelope);
                for (int j : candidates) {
                    if (j <= i) {
                        continue;
                    }
                    Chain first = chains.get(i);
                    Chain second = chains.get(j);
                    if (first.simplified == null && second.simplified == null) {
                        continue;
                    }
                    if (rollBack[i] || rollBack[j]) {
                        continue;
                    }
                    if (!hasUnexpectedIntersection(
                            first, firstPath, second, paths.get(j))) {
                        continue;
                    }
                    if (first.simplified != null && !rollBack[i]) {
                        rollBack[i] = true;
                        rollBackCount++;
                    }
                    if (second.simplified != null && !rollBack[j]) {
                        rollBack[j] = true;
                        rollBackCount++;
                    }
                }
            }

            if (rollBackCount == 0) {
                break;
            }
            for (int i = 0; i < chains.size(); i++) {
                if (rollBack[i]) {
                    chains.get(i).simplified = null;
                }
            }
            totalRolledBack += rollBackCount;
        }

        if (totalRolledBack > 0) {
            System.out.println("[覆盖拓扑简化] 邻链碰撞保护: 回退链="
                + totalRolledBack + ", 迭代=" + iterationCount);
        }
    }

    private static boolean hasUnexpectedIntersection(
            Chain first,
            ChainPath firstPath,
            Chain second,
            ChainPath secondPath) {
        int firstSegmentCount = firstPath.segmentCount();
        int secondSegmentCount = secondPath.segmentCount();
        for (int firstIndex = 0; firstIndex < firstSegmentCount; firstIndex++) {
            Point2D.Double firstStart = firstPath.points.get(firstIndex);
            Point2D.Double firstEnd =
                firstPath.points.get((firstIndex + 1) % firstPath.points.size());
            for (int secondIndex = 0; secondIndex < secondSegmentCount; secondIndex++) {
                Point2D.Double secondStart = secondPath.points.get(secondIndex);
                Point2D.Double secondEnd =
                    secondPath.points.get((secondIndex + 1) % secondPath.points.size());
                if (!segmentEnvelopesOverlap(
                        firstStart, firstEnd, secondStart, secondEnd)) {
                    continue;
                }
                if (hasUnexpectedSegmentIntersection(
                        first, firstStart, firstEnd, second, secondStart, secondEnd)) {
                    return true;
                }
            }
        }
        return false;
    }

    private static boolean hasUnexpectedSegmentIntersection(
            Chain first,
            Point2D.Double firstStart,
            Point2D.Double firstEnd,
            Chain second,
            Point2D.Double secondStart,
            Point2D.Double secondEnd) {
        double firstOrientation = orientation(firstStart, firstEnd, secondStart);
        double secondOrientation = orientation(firstStart, firstEnd, secondEnd);
        double thirdOrientation = orientation(secondStart, secondEnd, firstStart);
        double fourthOrientation = orientation(secondStart, secondEnd, firstEnd);

        boolean collinear = Math.abs(firstOrientation) <= POINT_EPSILON
            && Math.abs(secondOrientation) <= POINT_EPSILON
            && Math.abs(thirdOrientation) <= POINT_EPSILON
            && Math.abs(fourthOrientation) <= POINT_EPSILON;
        if (collinear) {
            double overlap = intervalOverlap(
                firstStart.x, firstEnd.x, secondStart.x, secondEnd.x);
            if (Math.abs(firstEnd.x - firstStart.x) < Math.abs(firstEnd.y - firstStart.y)) {
                overlap = intervalOverlap(
                    firstStart.y, firstEnd.y, secondStart.y, secondEnd.y);
            }
            if (overlap > POINT_EPSILON) {
                return true;
            }
            if (overlap < -POINT_EPSILON) {
                return false;
            }
            Point2D.Double touch = sharedEndpoint(
                firstStart, firstEnd, secondStart, secondEnd);
            return touch == null || !allowedSharedEndpoint(first, touch, second);
        }

        if (oppositeSigns(firstOrientation, secondOrientation)
                && oppositeSigns(thirdOrientation, fourthOrientation)) {
            return true;
        }

        Point2D.Double touch = sharedEndpoint(
            firstStart, firstEnd, secondStart, secondEnd);
        return touch != null && !allowedSharedEndpoint(first, touch, second);
    }

    private static double intervalOverlap(
            double firstStart, double firstEnd, double secondStart, double secondEnd) {
        double firstMinimum = Math.min(firstStart, firstEnd);
        double firstMaximum = Math.max(firstStart, firstEnd);
        double secondMinimum = Math.min(secondStart, secondEnd);
        double secondMaximum = Math.max(secondStart, secondEnd);
        return Math.min(firstMaximum, secondMaximum)
            - Math.max(firstMinimum, secondMinimum);
    }

    private static Point2D.Double sharedEndpoint(
            Point2D.Double firstStart,
            Point2D.Double firstEnd,
            Point2D.Double secondStart,
            Point2D.Double secondEnd) {
        if (isOnSegment(firstStart, firstEnd, secondStart)
                && isOnSegment(secondStart, secondEnd, secondStart)) {
            return secondStart;
        }
        if (isOnSegment(firstStart, firstEnd, secondEnd)
                && isOnSegment(secondStart, secondEnd, secondEnd)) {
            return secondEnd;
        }
        if (isOnSegment(firstStart, firstEnd, firstStart)
                && isOnSegment(secondStart, secondEnd, firstStart)) {
            return firstStart;
        }
        if (isOnSegment(firstStart, firstEnd, firstEnd)
                && isOnSegment(secondStart, secondEnd, firstEnd)) {
            return firstEnd;
        }
        return null;
    }

    private static boolean allowedSharedEndpoint(
            Chain first, Point2D.Double point, Chain second) {
        return first.isEndpoint(point) && second.isEndpoint(point);
    }

    private static boolean segmentEnvelopesOverlap(
            Point2D.Double firstStart,
            Point2D.Double firstEnd,
            Point2D.Double secondStart,
            Point2D.Double secondEnd) {
        return Math.max(Math.min(firstStart.x, firstEnd.x), Math.min(secondStart.x, secondEnd.x))
                <= Math.min(Math.max(firstStart.x, firstEnd.x), Math.max(secondStart.x, secondEnd.x))
                    + POINT_EPSILON
            && Math.max(Math.min(firstStart.y, firstEnd.y), Math.min(secondStart.y, secondEnd.y))
                <= Math.min(Math.max(firstStart.y, firstEnd.y), Math.max(secondStart.y, secondEnd.y))
                    + POINT_EPSILON;
    }

    private static List<List<Point2D.Double>> rebuildPolygons(
            List<List<VertexKey>> rings,
            Map<EdgeKey, EdgeRecord> edgeIndex) {
        List<List<Point2D.Double>> result = new ArrayList<>(rings.size());

        for (List<VertexKey> ring : rings) {
            if (ring.size() < 3) {
                result.add(toPoints(ring, false));
                continue;
            }

            List<Point2D.Double> rebuilt = new ArrayList<>();
            Set<Chain> appendedClosedChains = new HashSet<>();

            for (int i = 0; i < ring.size(); i++) {
                VertexKey from = ring.get(i);
                VertexKey to = ring.get((i + 1) % ring.size());
                EdgeRecord edge = edgeIndex.get(new EdgeKey(from, to));
                if (edge == null || edge.chain == null) {
                    continue;
                }

                Chain chain = edge.chain;
                if (chain.closed) {
                    if (appendedClosedChains.add(chain)) {
                        boolean forward = chain.hasDirectedOriginalEdge(from, to);
                        appendChain(rebuilt, chain, forward);
                    }
                    continue;
                }

                if (chain.startsWith(from, to)) {
                    appendChain(rebuilt, chain, true);
                } else if (chain.endsWith(from, to)) {
                    appendChain(rebuilt, chain, false);
                }
            }

            removeClosingDuplicate(rebuilt);
            result.add(rebuilt.size() >= 3 ? rebuilt : toPoints(ring, false));
        }

        return result;
    }

    private static void appendChain(
            List<Point2D.Double> target,
            Chain chain,
            boolean forward) {
        if (chain.simplified != null) {
            appendPath(target, chain.simplified, forward);
            return;
        }

        if (forward) {
            for (VertexKey point : chain.original) {
                addIfDifferent(target, point.toPoint());
            }
        } else {
            for (int i = chain.original.size() - 1; i >= 0; i--) {
                addIfDifferent(target, chain.original.get(i).toPoint());
            }
        }
    }

    private static void appendPath(
            List<Point2D.Double> target,
            List<Point2D.Double> path,
            boolean forward) {
        if (forward) {
            for (Point2D.Double point : path) {
                addIfDifferent(target, point);
            }
        } else {
            for (int i = path.size() - 1; i >= 0; i--) {
                addIfDifferent(target, path.get(i));
            }
        }
    }

    private static void addIfDifferent(List<Point2D.Double> points, Point2D.Double point) {
        if (points.isEmpty() || !samePoint(points.get(points.size() - 1), point)) {
            points.add(copyPoint(point));
        }
    }

    private static void removeClosingDuplicate(List<Point2D.Double> points) {
        if (points.size() > 1 && samePoint(points.get(0), points.get(points.size() - 1))) {
            points.remove(points.size() - 1);
        }
    }

    private static boolean samePoint(Point2D.Double first, Point2D.Double second) {
        return Math.abs(first.x - second.x) <= POINT_EPSILON
            && Math.abs(first.y - second.y) <= POINT_EPSILON;
    }

    private static List<VertexKey> normalizeRing(List<Point2D.Double> points) {
        List<VertexKey> ring = new ArrayList<>();
        if (points == null) {
            return ring;
        }
        for (Point2D.Double point : points) {
            if (point == null) {
                continue;
            }
            VertexKey key = new VertexKey(point);
            if (ring.isEmpty() || !ring.get(ring.size() - 1).equals(key)) {
                ring.add(key);
            }
        }
        if (ring.size() > 1 && ring.get(0).equals(ring.get(ring.size() - 1))) {
            ring.remove(ring.size() - 1);
        }
        return ring;
    }

    private static List<Point2D.Double> toPoints(List<VertexKey> keys, boolean closedInput) {
        int size = keys.size();
        if (closedInput && size > 1 && keys.get(0).equals(keys.get(size - 1))) {
            size--;
        }
        List<Point2D.Double> points = new ArrayList<>(size);
        for (int i = 0; i < size; i++) {
            points.add(keys.get(i).toPoint());
        }
        return points;
    }

    private static Point2D.Double copyPoint(Point2D.Double point) {
        return new Point2D.Double(point.x, point.y);
    }

    public static final class Result {
        private final List<List<Point2D.Double>> polygons;
        private final int edgeCount;
        private final int chainCount;
        private final int sharedChainCount;
        private final int junctionCount;
        private final int verticesBefore;
        private final int verticesAfter;

        Result(
                List<List<Point2D.Double>> polygons,
                int edgeCount,
                int chainCount,
                int sharedChainCount,
                int junctionCount,
                int verticesBefore,
                int verticesAfter) {
            this.polygons = polygons;
            this.edgeCount = edgeCount;
            this.chainCount = chainCount;
            this.sharedChainCount = sharedChainCount;
            this.junctionCount = junctionCount;
            this.verticesBefore = verticesBefore;
            this.verticesAfter = verticesAfter;
        }

        public List<List<Point2D.Double>> getPolygons() {
            return polygons;
        }

        public int getEdgeCount() {
            return edgeCount;
        }

        public int getChainCount() {
            return chainCount;
        }

        public int getSharedChainCount() {
            return sharedChainCount;
        }

        public int getJunctionCount() {
            return junctionCount;
        }

        public int getVerticesBefore() {
            return verticesBefore;
        }

        public int getVerticesAfter() {
            return verticesAfter;
        }

        public double getRetentionRatio() {
            return verticesBefore == 0 ? 1.0 : (double) verticesAfter / verticesBefore;
        }
    }

    private static final class ChainBuildResult {
        private final List<Chain> chains;
        private final int junctionCount;

        private ChainBuildResult(List<Chain> chains, int junctionCount) {
            this.chains = chains;
            this.junctionCount = junctionCount;
        }
    }

    private static final class TracedChain {
        private final List<VertexKey> original;
        private final List<EdgeRecord> edges;
        private final boolean closed;

        private TracedChain(
                List<VertexKey> original,
                List<EdgeRecord> edges,
                boolean closed) {
            this.original = original;
            this.edges = edges;
            this.closed = closed;
        }
    }

    private static final class ChainPath {
        private final List<Point2D.Double> points;
        private final boolean closed;
        private final Envelope envelope;

        private ChainPath(Chain chain) {
            this.closed = chain.closed;
            if (chain.simplified != null) {
                this.points = chain.simplified;
            } else {
                int pointCount = chain.closed
                    ? chain.original.size() - 1
                    : chain.original.size();
                this.points = toPointList(chain.original, pointCount);
            }
            this.envelope = new Envelope();
            for (Point2D.Double point : points) {
                envelope.expandToInclude(point.x, point.y);
            }
        }

        private int segmentCount() {
            return closed ? points.size() : Math.max(0, points.size() - 1);
        }
    }

    private static final class Chain {
        private final List<VertexKey> original;
        private List<Point2D.Double> simplified;
        private final boolean closed;

        private Chain(List<VertexKey> original, boolean closed) {
            this.original = original;
            this.closed = closed;
        }

        private boolean startsWith(VertexKey from, VertexKey to) {
            return original.size() >= 2
                && original.get(0).equals(from)
                && original.get(1).equals(to);
        }

        private boolean endsWith(VertexKey from, VertexKey to) {
            int last = original.size() - 1;
            return last >= 1
                && original.get(last).equals(from)
                && original.get(last - 1).equals(to);
        }

        private boolean hasDirectedOriginalEdge(VertexKey from, VertexKey to) {
            int edgeCount = original.size() - 1;
            for (int i = 0; i < edgeCount; i++) {
                if (original.get(i).equals(from) && original.get(i + 1).equals(to)) {
                    return true;
                }
            }
            return false;
        }

        private boolean isEndpoint(Point2D.Double point) {
            if (closed || original.isEmpty()) {
                return false;
            }
            return samePoint(original.get(0).toPoint(), point)
                || samePoint(original.get(original.size() - 1).toPoint(), point);
        }
    }

    private static final class EdgeRecord {
        private final VertexKey first;
        private final VertexKey second;
        private int ownerA = -1;
        private int ownerB = -1;
        private Chain chain;
        private boolean used;

        private EdgeRecord(VertexKey first, VertexKey second) {
            this.first = first;
            this.second = second;
        }

        private void addOwner(int owner) {
            if (ownerA == owner || ownerB == owner) {
                return;
            }
            if (ownerA < 0) {
                ownerA = owner;
            } else if (ownerB < 0) {
                ownerB = owner;
            } else {
                throw new IllegalStateException(
                    "覆盖边同时属于三个以上多边形，输入不是有效地块覆盖");
            }
        }

        private long ownerKey() {
            int firstOwner = ownerB < 0 ? ownerA : Math.min(ownerA, ownerB);
            int secondOwner = ownerB < 0 ? -1 : Math.max(ownerA, ownerB);
            return ((long) (firstOwner + 1) << 32)
                | ((secondOwner + 1) & 0xFFFFFFFFL);
        }

        private boolean isShared() {
            return ownerB >= 0;
        }

        private VertexKey other(VertexKey vertex) {
            return first.equals(vertex) ? second : first;
        }
    }

    private static final class EdgeKey {
        private final VertexKey first;
        private final VertexKey second;
        private final int hash;

        private EdgeKey(VertexKey first, VertexKey second) {
            if (first.compareTo(second) <= 0) {
                this.first = first;
                this.second = second;
            } else {
                this.first = second;
                this.second = first;
            }
            this.hash = 31 * this.first.hashCode() + this.second.hashCode();
        }

        @Override
        public boolean equals(Object other) {
            if (!(other instanceof EdgeKey)) {
                return false;
            }
            EdgeKey edge = (EdgeKey) other;
            return first.equals(edge.first) && second.equals(edge.second);
        }

        @Override
        public int hashCode() {
            return hash;
        }
    }

    private static final class VertexKey implements Comparable<VertexKey> {
        private final long x;
        private final long y;
        private final int hash;

        private VertexKey(Point2D.Double point) {
            this.x = Math.round(point.x * KEY_SCALE);
            this.y = Math.round(point.y * KEY_SCALE);
            this.hash = 31 * Long.hashCode(x) + Long.hashCode(y);
        }

        private Point2D.Double toPoint() {
            return new Point2D.Double(x / KEY_SCALE, y / KEY_SCALE);
        }

        @Override
        public int compareTo(VertexKey other) {
            int xCompare = Long.compare(x, other.x);
            return xCompare != 0 ? xCompare : Long.compare(y, other.y);
        }

        @Override
        public boolean equals(Object other) {
            if (!(other instanceof VertexKey)) {
                return false;
            }
            VertexKey vertex = (VertexKey) other;
            return x == vertex.x && y == vertex.y;
        }

        @Override
        public int hashCode() {
            return hash;
        }
    }
}
