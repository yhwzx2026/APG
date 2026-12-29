package plotgenerator.util;

import java.awt.geom.Point2D;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.BitSet;
import java.util.List;

import org.locationtech.jts.geom.Envelope;
import org.locationtech.jts.index.strtree.STRtree;

/**
 * Compact topology-preserving simplifier for raster-derived polygon rings.
 *
 * <p>The normal Paradox importer produces integer grid vertices and unit edges. Keeping those
 * vertices as Point2D/VertexKey/EdgeRecord objects is prohibitively expensive for large maps.
 * This implementation stores vertices in packed longs and the shared-edge network in primitive
 * open-addressed arrays. The old object implementation remains the fallback for non-grid input.
 */
final class RasterTopologyPreservingCoverageSimplifier {

    private static final double POINT_EPSILON = 1.0e-7;
    private static final double MIN_DETAIL_SPAN = 16.0;
    private static final double DETAIL_SPAN_PER_TOLERANCE = 16.0;
    private static final double SHAPE_DETAIL_TOLERANCE_FACTOR = 0.85;
    private static final double LOAD_FACTOR = 0.72;
    private static final int EMPTY_OWNER = 0;

    private RasterTopologyPreservingCoverageSimplifier() {
    }

    static TopologyPreservingCoverageSimplifier.Result trySimplify(
            List<List<Point2D.Double>> polygons,
            double tolerance) {
        GridRings rings = GridRings.from(polygons);
        if (rings == null) {
            return null;
        }

        releaseOriginalPolygons(polygons);
        System.gc();
        return new Network(rings, tolerance).simplify();
    }

    private static void releaseOriginalPolygons(List<List<Point2D.Double>> polygons) {
        polygons.clear();
    }

    private static final class Network {
        private final GridRings rings;
        private final double tolerance;
        private final double maxDetailSpan;
        private final EdgeTable edges;
        private final List<GridChain> chains = new ArrayList<>();
        private final JunctionSet junctions = new JunctionSet();
        private int sharedChainCount;

        private Network(GridRings rings, double tolerance) {
            this.rings = rings;
            double requestedTolerance = Math.max(0.0, tolerance);
            this.tolerance =
                requestedTolerance * SHAPE_DETAIL_TOLERANCE_FACTOR;
            this.maxDetailSpan = requestedTolerance > 0.0
                ? Math.max(
                    MIN_DETAIL_SPAN,
                    requestedTolerance * DETAIL_SPAN_PER_TOLERANCE)
                : Double.POSITIVE_INFINITY;
            this.edges = new EdgeTable(rings.directedEdgeCount);
        }

        private TopologyPreservingCoverageSimplifier.Result simplify() {
            buildEdgeTable();
            buildChains();

            long simplifyStarted = System.nanoTime();
            int simplifiedChainCount = simplifyNetwork();
            double simplifySeconds =
                (System.nanoTime() - simplifyStarted) / 1_000_000_000.0;
            System.out.printf(
                "[Coverage topology compact] chains=%d, simplified=%d, time=%.2fs%n",
                chains.size(), simplifiedChainCount, simplifySeconds);

            long protectionStarted = System.nanoTime();
            protectPlanarNetwork();
            double protectionSeconds =
                (System.nanoTime() - protectionStarted) / 1_000_000_000.0;
            System.out.printf(
                "[Coverage topology compact] planar protection complete: time=%.2fs%n",
                protectionSeconds);

            List<List<Point2D.Double>> rebuilt = rebuildPolygons();
            int verticesAfter = 0;
            for (List<Point2D.Double> polygon : rebuilt) {
                verticesAfter += polygon.size();
            }

            return new TopologyPreservingCoverageSimplifier.Result(
                rebuilt,
                edges.size,
                chains.size(),
                sharedChainCount,
                junctions.size,
                rings.verticesBefore,
                verticesAfter);
        }

        private void buildEdgeTable() {
            for (int ringIndex = 0; ringIndex < rings.values.length; ringIndex++) {
                long[] ring = rings.values[ringIndex];
                if (ring.length < 2) {
                    continue;
                }
                for (int i = 0; i < ring.length; i++) {
                    long from = ring[i];
                    long to = ring[(i + 1) % ring.length];
                    if (from == to) {
                        continue;
                    }
                    long edgeKey = edgeKey(from, to);
                    int slot = edges.getOrInsert(edgeKey);
                    edges.addOwner(slot, ringIndex + 1);
                }
            }
        }

        private void buildChains() {
            BitSet used = new BitSet(edges.capacity());
            int[] incident = new int[4];

            // Open chains must be traced from a topology endpoint. Starting from an arbitrary
            // degree-two edge would consume only half of the chain and leave a pixel-scale split.
            for (int slot = 0; slot < edges.capacity(); slot++) {
                if (!edges.isPresent(slot) || used.get(slot)) {
                    continue;
                }

                int ownerA = edges.ownerA[slot];
                int ownerB = edges.ownerB[slot];
                long firstVertex = edgeStartVertex(edges.keyAt(slot));
                long secondVertex = edgeEndVertex(edges.keyAt(slot));
                int firstDegree = countIncident(
                    firstVertex, ownerA, ownerB, incident);
                int secondDegree = countIncident(
                    secondVertex, ownerA, ownerB, incident);

                if (firstDegree == 2 && secondDegree == 2) {
                    continue;
                }
                if (firstDegree != 2) {
                    junctions.add(ownerA, ownerB, firstVertex);
                }
                if (secondDegree != 2) {
                    junctions.add(ownerA, ownerB, secondVertex);
                }

                long startVertex = firstDegree != 2 ? firstVertex : secondVertex;
                TracedChain traced = traceChain(
                    startVertex, slot, ownerA, ownerB, used, incident);
                addChain(traced.points, traced.closed);
            }

            // Components left after the endpoint pass are closed cycles whose vertices all have
            // degree two, so any remaining edge is a valid starting point.
            for (int slot = 0; slot < edges.capacity(); slot++) {
                if (!edges.isPresent(slot) || used.get(slot)) {
                    continue;
                }
                int ownerA = edges.ownerA[slot];
                int ownerB = edges.ownerB[slot];
                long startVertex = edgeStartVertex(edges.keyAt(slot));
                TracedChain traced = traceChain(
                    startVertex, slot, ownerA, ownerB, used, incident);
                addChain(traced.points, traced.closed);
            }
        }

        private TracedChain traceChain(
                long startVertex,
                int firstSlot,
                int ownerA,
                int ownerB,
                BitSet used,
                int[] incident) {
            LongBuilder points = new LongBuilder(32);
            long currentVertex = startVertex;
            int currentSlot = firstSlot;
            boolean closed = false;
            points.add(startVertex);

            while (currentSlot >= 0 && !used.get(currentSlot)) {
                used.set(currentSlot);
                long nextVertex = otherVertex(currentSlot, currentVertex);
                points.add(nextVertex);

                if (nextVertex == startVertex) {
                    closed = true;
                    break;
                }

                int degree = countIncident(nextVertex, ownerA, ownerB, incident);
                if (degree != 2) {
                    junctions.add(ownerA, ownerB, nextVertex);
                    break;
                }

                int nextSlot = findUnusedIncident(
                    nextVertex, ownerA, ownerB, used, incident);
                if (nextSlot < 0) {
                    break;
                }
                currentVertex = nextVertex;
                currentSlot = nextSlot;
            }

            return new TracedChain(points.toArray(), closed);
        }

        private void addChain(long[] points, boolean closed) {
            if (points.length < (closed ? 4 : 2)) {
                return;
            }

            int chainId = chains.size();
            GridChain chain = new GridChain(points, closed);
            chains.add(chain);
            boolean shared = false;

            for (int i = 0; i + 1 < points.length; i++) {
                int slot = edges.lookup(edgeKey(points[i], points[i + 1]));
                if (slot < 0) {
                    throw new IllegalStateException(
                        "Compact topology edge lookup failed at chain " + chainId);
                }
                boolean canonicalDirection =
                    edgeStartVertex(edges.keyAt(slot)) == points[i];
                edges.chainRef[slot] = canonicalDirection
                    ? chainId + 1
                    : -(chainId + 1);
                if (edges.ownerB[slot] != EMPTY_OWNER) {
                    shared = true;
                }
            }
            if (shared) {
                sharedChainCount++;
            }
        }

        private int simplifyNetwork() {
            if (chains.isEmpty() || tolerance <= 0.0) {
                return 0;
            }
            int simplifiedCount = 0;
            for (GridChain chain : chains) {
                if (simplifyChain(chain)) {
                    simplifiedCount++;
                }
            }
            return simplifiedCount;
        }

        private boolean simplifyChain(GridChain chain) {
            int originalSize = chain.points.length;
            int uniqueSize = chain.closed ? originalSize - 1 : originalSize;
            int minimumSize = chain.closed ? 3 : 2;
            if (uniqueSize <= minimumSize) {
                return false;
            }

            long[] candidate;
            if (!chain.closed && isCollinear(chain.points)) {
                candidate = new long[]{chain.points[0], chain.points[originalSize - 1]};
            } else if (chain.closed) {
                candidate =
                    simplifyClosedChain(chain.points, tolerance, maxDetailSpan);
            } else {
                candidate = douglasPeucker(
                    Arrays.copyOf(chain.points, uniqueSize),
                    tolerance,
                    maxDetailSpan);
            }

            if (candidate.length < minimumSize
                    || candidate.length >= uniqueSize
                    || hasSelfIntersection(candidate, chain.closed)) {
                return false;
            }
            chain.simplified = candidate;
            return true;
        }

        private long[] simplifyClosedChain(
                long[] original,
                double tolerance,
                double maxDetailSpan) {
            int pointCount = original.length - 1;
            if (pointCount < 4) {
                return Arrays.copyOf(original, pointCount);
            }

            int opposite = 1;
            double farthestDistance = -1.0;
            long first = original[0];
            for (int i = 1; i < pointCount; i++) {
                double distance = distanceSquared(first, original[i]);
                if (distance > farthestDistance) {
                    farthestDistance = distance;
                    opposite = i;
                }
            }

            long[] firstPath = douglasPeucker(
                Arrays.copyOfRange(original, 0, opposite + 1),
                tolerance,
                maxDetailSpan);
            long[] secondInput = new long[pointCount - opposite + 1];
            for (int i = opposite; i < pointCount; i++) {
                secondInput[i - opposite] = original[i];
            }
            secondInput[secondInput.length - 1] = original[0];
            long[] secondPath =
                douglasPeucker(secondInput, tolerance, maxDetailSpan);

            LongBuilder result = new LongBuilder(
                firstPath.length + Math.max(0, secondPath.length - 2));
            for (long point : firstPath) {
                result.add(point);
            }
            for (int i = 1; i < secondPath.length - 1; i++) {
                result.add(secondPath[i]);
            }
            return result.toArray();
        }

        private void protectPlanarNetwork() {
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

                int rollbackCount = 0;
                boolean[] rollback = new boolean[chains.size()];
                for (int i = 0; i < chains.size(); i++) {
                    GridChain first = chains.get(i);
                    ChainPath firstPath = paths.get(i);
                    @SuppressWarnings("unchecked")
                    List<Integer> candidates = index.query(firstPath.envelope);
                    for (int j : candidates) {
                        if (j <= i) {
                            continue;
                        }
                        GridChain second = chains.get(j);
                        if ((first.simplified == null && second.simplified == null)
                                || rollback[i] || rollback[j]) {
                            continue;
                        }
                        if (!hasUnexpectedIntersection(
                                first, firstPath, second, paths.get(j))) {
                            continue;
                        }
                        if (first.simplified != null && !rollback[i]) {
                            rollback[i] = true;
                            rollbackCount++;
                        }
                        if (second.simplified != null && !rollback[j]) {
                            rollback[j] = true;
                            rollbackCount++;
                        }
                    }
                }

                if (rollbackCount == 0) {
                    break;
                }
                for (int i = 0; i < chains.size(); i++) {
                    if (rollback[i]) {
                        chains.get(i).simplified = null;
                    }
                }
                totalRolledBack += rollbackCount;
            }

            if (totalRolledBack > 0) {
                System.out.println(
                    "[Coverage topology compact] rolled back="
                        + totalRolledBack + ", iterations=" + iterationCount);
            }
        }

        private boolean hasUnexpectedIntersection(
                GridChain first,
                ChainPath firstPath,
                GridChain second,
                ChainPath secondPath) {
            int firstSegmentCount = firstPath.segmentCount();
            int secondSegmentCount = secondPath.segmentCount();
            for (int firstIndex = 0; firstIndex < firstSegmentCount; firstIndex++) {
                long firstStart = firstPath.points[firstIndex];
                long firstEnd = firstPath.points[
                    (firstIndex + 1) % firstPath.points.length];
                for (int secondIndex = 0;
                        secondIndex < secondSegmentCount;
                        secondIndex++) {
                    long secondStart = secondPath.points[secondIndex];
                    long secondEnd = secondPath.points[
                        (secondIndex + 1) % secondPath.points.length];
                    if (!segmentEnvelopesOverlap(
                            firstStart, firstEnd, secondStart, secondEnd)) {
                        continue;
                    }
                    if (hasUnexpectedSegmentIntersection(
                            first, firstStart, firstEnd,
                            second, secondStart, secondEnd)) {
                        return true;
                    }
                }
            }
            return false;
        }

        private boolean hasUnexpectedSegmentIntersection(
                GridChain first,
                long firstStart,
                long firstEnd,
                GridChain second,
                long secondStart,
                long secondEnd) {
            double firstOrientation =
                orientation(firstStart, firstEnd, secondStart);
            double secondOrientation =
                orientation(firstStart, firstEnd, secondEnd);
            double thirdOrientation =
                orientation(secondStart, secondEnd, firstStart);
            double fourthOrientation =
                orientation(secondStart, secondEnd, firstEnd);

            boolean collinear = Math.abs(firstOrientation) <= POINT_EPSILON
                && Math.abs(secondOrientation) <= POINT_EPSILON
                && Math.abs(thirdOrientation) <= POINT_EPSILON
                && Math.abs(fourthOrientation) <= POINT_EPSILON;
            if (collinear) {
                double overlap = intervalOverlap(
                    x(firstStart), x(firstEnd), x(secondStart), x(secondEnd));
                if (Math.abs(x(firstEnd) - x(firstStart))
                        < Math.abs(y(firstEnd) - y(firstStart))) {
                    overlap = intervalOverlap(
                        y(firstStart), y(firstEnd), y(secondStart), y(secondEnd));
                }
                if (overlap > POINT_EPSILON) {
                    return true;
                }
                if (overlap < -POINT_EPSILON) {
                    return false;
                }
                long touch = sharedEndpoint(
                    firstStart, firstEnd, secondStart, secondEnd);
                return touch == Long.MIN_VALUE
                    || !allowedSharedEndpoint(first, touch, second);
            }

            if (oppositeSigns(firstOrientation, secondOrientation)
                    && oppositeSigns(thirdOrientation, fourthOrientation)) {
                return true;
            }

            long touch = sharedEndpoint(
                firstStart, firstEnd, secondStart, secondEnd);
            return touch != Long.MIN_VALUE
                && !allowedSharedEndpoint(first, touch, second);
        }

        private boolean allowedSharedEndpoint(
                GridChain first,
                long point,
                GridChain second) {
            return first.isEndpoint(point) && second.isEndpoint(point);
        }

        private List<List<Point2D.Double>> rebuildPolygons() {
            List<List<Point2D.Double>> result =
                new ArrayList<>(rings.values.length);
            for (long[] ring : rings.values) {
                if (ring.length < 3) {
                    result.add(toPoints(ring, false));
                    continue;
                }

                List<Point2D.Double> rebuilt = new ArrayList<>();
                int closedChainId = -1;
                for (int i = 0; i < ring.length; i++) {
                    long from = ring[i];
                    long to = ring[(i + 1) % ring.length];
                    int slot = edges.lookup(edgeKey(from, to));
                    if (slot < 0 || edges.chainRef[slot] == 0) {
                        addPoint(rebuilt, from);
                        continue;
                    }

                    int ref = edges.chainRef[slot];
                    int chainId = Math.abs(ref) - 1;
                    GridChain chain = chains.get(chainId);
                    boolean ringForward = edgeStartVertex(edges.keyAt(slot)) == from;
                    boolean chainForward = ref > 0
                        ? ringForward
                        : !ringForward;

                    if (chain.closed) {
                        if (closedChainId != chainId) {
                            appendChain(rebuilt, chain, chainForward);
                            closedChainId = chainId;
                        }
                    } else if (chain.startsWith(from, to)) {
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

        private void appendChain(
                List<Point2D.Double> target,
                GridChain chain,
                boolean forward) {
            long[] path = chain.simplified != null
                ? chain.simplified
                : chain.points;
            int count = chain.closed && chain.simplified == null
                ? path.length - 1
                : path.length;
            if (forward) {
                for (int i = 0; i < count; i++) {
                    addPoint(target, path[i]);
                }
            } else {
                for (int i = count - 1; i >= 0; i--) {
                    addPoint(target, path[i]);
                }
            }
        }

        private int countIncident(
                long vertex,
                int ownerA,
                int ownerB,
                int[] incident) {
            return collectIncident(vertex, ownerA, ownerB, false, incident);
        }

        private int findUnusedIncident(
                long vertex,
                int ownerA,
                int ownerB,
                BitSet used,
                int[] incident) {
            int count = collectIncident(vertex, ownerA, ownerB, true, incident);
            for (int i = 0; i < count; i++) {
                if (!used.get(incident[i])) {
                    return incident[i];
                }
            }
            return -1;
        }

        private int collectIncident(
                long vertex,
                int ownerA,
                int ownerB,
                boolean store,
                int[] incident) {
            int count = 0;
            int vertexX = x(vertex);
            int vertexY = y(vertex);
            if (vertexX > 0) {
                count = collectIncidentEdge(
                    horizontalEdgeKey(vertexX - 1, vertexY),
                    ownerA, ownerB, store, incident, count);
            }
            count = collectIncidentEdge(
                horizontalEdgeKey(vertexX, vertexY),
                ownerA, ownerB, store, incident, count);
            if (vertexY > 0) {
                count = collectIncidentEdge(
                    verticalEdgeKey(vertexX, vertexY - 1),
                    ownerA, ownerB, store, incident, count);
            }
            count = collectIncidentEdge(
                verticalEdgeKey(vertexX, vertexY),
                ownerA, ownerB, store, incident, count);
            return count;
        }

        private int collectIncidentEdge(
                long key,
                int ownerA,
                int ownerB,
                boolean store,
                int[] incident,
                int count) {
            int slot = edges.lookup(key);
            if (slot < 0
                    || edges.ownerA[slot] != ownerA
                    || edges.ownerB[slot] != ownerB) {
                return count;
            }
            if (store) {
                incident[count] = slot;
            }
            return count + 1;
        }

        private long otherVertex(int slot, long vertex) {
            long key = edges.keyAt(slot);
            long first = edgeStartVertex(key);
            return first == vertex ? edgeEndVertex(key) : first;
        }
    }

    private static final class GridRings {
        private final long[][] values;
        private final int verticesBefore;
        private final int directedEdgeCount;

        private GridRings(long[][] values, int verticesBefore, int directedEdgeCount) {
            this.values = values;
            this.verticesBefore = verticesBefore;
            this.directedEdgeCount = directedEdgeCount;
        }

        private static GridRings from(List<List<Point2D.Double>> polygons) {
            long[][] values = new long[polygons.size()][];
            long vertexCount = 0;
            long edgeCount = 0;

            for (int i = 0; i < polygons.size(); i++) {
                List<Point2D.Double> polygon = polygons.get(i);
                LongBuilder ring = new LongBuilder(
                    polygon == null ? 0 : polygon.size());
                if (polygon != null) {
                    for (Point2D.Double point : polygon) {
                        if (point == null || !isGridPoint(point)) {
                            return null;
                        }
                        long packed = vertex(point.x, point.y);
                        if (ring.size == 0 || ring.last() != packed) {
                            ring.add(packed);
                        }
                    }
                }
                if (ring.size > 1 && ring.first() == ring.last()) {
                    ring.removeLast();
                }
                long[] normalized = ring.toArray();
                for (int p = 0; p < normalized.length; p++) {
                    long from = normalized[p];
                    long to = normalized[(p + 1) % normalized.length];
                    if (from != to && !isUnitOrthogonal(from, to)) {
                        return null;
                    }
                }
                values[i] = normalized;
                vertexCount += normalized.length;
                if (normalized.length >= 2) {
                    edgeCount += normalized.length;
                }
                if (vertexCount > Integer.MAX_VALUE
                        || edgeCount > Integer.MAX_VALUE) {
                    return null;
                }
            }
            return new GridRings(
                values, (int) vertexCount, (int) edgeCount);
        }
    }

    private static final class EdgeTable {
        private long[] keys;
        private int[] ownerA;
        private int[] ownerB;
        private int[] chainRef;
        private int size;
        private int threshold;

        private EdgeTable(int directedEdgeCount) {
            int expected = Math.max(16, (int) Math.min(
                Integer.MAX_VALUE / 2L,
                Math.max(1L, (long) directedEdgeCount * 3L / 5L)));
            int capacity = 16;
            while ((long) capacity * LOAD_FACTOR < expected) {
                capacity <<= 1;
            }
            allocate(capacity);
        }

        private void allocate(int capacity) {
            keys = new long[capacity];
            ownerA = new int[capacity];
            ownerB = new int[capacity];
            chainRef = new int[capacity];
            threshold = (int) (capacity * LOAD_FACTOR);
        }

        private int capacity() {
            return keys.length;
        }

        private boolean isPresent(int slot) {
            return keys[slot] != 0L;
        }

        private long keyAt(int slot) {
            return keys[slot] - 1L;
        }

        private int lookup(long key) {
            long stored = key + 1L;
            int mask = keys.length - 1;
            int slot = mix64(stored) & mask;
            while (true) {
                long current = keys[slot];
                if (current == 0L) {
                    return -1;
                }
                if (current == stored) {
                    return slot;
                }
                slot = (slot + 1) & mask;
            }
        }

        private int getOrInsert(long key) {
            if (size + 1 > threshold) {
                rehash(keys.length << 1);
            }
            long stored = key + 1L;
            int mask = keys.length - 1;
            int slot = mix64(stored) & mask;
            while (true) {
                long current = keys[slot];
                if (current == 0L) {
                    keys[slot] = stored;
                    size++;
                    return slot;
                }
                if (current == stored) {
                    return slot;
                }
                slot = (slot + 1) & mask;
            }
        }

        private void addOwner(int slot, int owner) {
            if (ownerA[slot] == owner || ownerB[slot] == owner) {
                return;
            }
            if (ownerA[slot] == EMPTY_OWNER) {
                ownerA[slot] = owner;
            } else if (ownerB[slot] == EMPTY_OWNER) {
                ownerB[slot] = owner;
            } else {
                throw new IllegalStateException(
                    "A raster edge belongs to more than two rings");
            }
        }

        private void rehash(int newCapacity) {
            long[] oldKeys = keys;
            int[] oldOwnerA = ownerA;
            int[] oldOwnerB = ownerB;
            int[] oldChainRef = chainRef;
            allocate(newCapacity);
            for (int oldSlot = 0; oldSlot < oldKeys.length; oldSlot++) {
                long stored = oldKeys[oldSlot];
                if (stored == 0L) {
                    continue;
                }
                int mask = keys.length - 1;
                int slot = mix64(stored) & mask;
                while (keys[slot] != 0L) {
                    slot = (slot + 1) & mask;
                }
                keys[slot] = stored;
                ownerA[slot] = oldOwnerA[oldSlot];
                ownerB[slot] = oldOwnerB[oldSlot];
                chainRef[slot] = oldChainRef[oldSlot];
            }
        }
    }

    private static final class GridChain {
        private final long[] points;
        private final boolean closed;
        private long[] simplified;

        private GridChain(long[] points, boolean closed) {
            this.points = points;
            this.closed = closed;
        }

        private boolean startsWith(long from, long to) {
            return points.length >= 2
                && points[0] == from
                && points[1] == to;
        }

        private boolean endsWith(long from, long to) {
            int last = points.length - 1;
            return last >= 1
                && points[last] == from
                && points[last - 1] == to;
        }

        private boolean isEndpoint(long point) {
            return !closed
                && (points[0] == point || points[points.length - 1] == point);
        }
    }

    private static final class ChainPath {
        private final long[] points;
        private final boolean closed;
        private final Envelope envelope;

        private ChainPath(GridChain chain) {
            this.closed = chain.closed;
            if (chain.simplified != null) {
                this.points = chain.simplified;
            } else if (chain.closed) {
                this.points = Arrays.copyOf(
                    chain.points, chain.points.length - 1);
            } else {
                this.points = chain.points;
            }
            this.envelope = new Envelope();
            for (long point : points) {
                envelope.expandToInclude(x(point), y(point));
            }
        }

        private int segmentCount() {
            return closed ? points.length : Math.max(0, points.length - 1);
        }
    }

    private static final class TracedChain {
        private final long[] points;
        private final boolean closed;

        private TracedChain(long[] points, boolean closed) {
            this.points = points;
            this.closed = closed;
        }
    }

    private static final class JunctionSet {
        private long[] ownerKeys = new long[1024];
        private long[] vertices = new long[1024];
        private int size;

        private boolean add(int ownerA, int ownerB, long vertex) {
            if (size * 2 >= ownerKeys.length) {
                rehash(ownerKeys.length << 1);
            }
            long ownerKey = ((long) ownerA << 32) | (ownerB & 0xFFFFFFFFL);
            int mask = ownerKeys.length - 1;
            int slot = mix64(ownerKey ^ vertex) & mask;
            while (ownerKeys[slot] != 0L || vertices[slot] != 0L) {
                if (ownerKeys[slot] == ownerKey && vertices[slot] == vertex) {
                    return false;
                }
                slot = (slot + 1) & mask;
            }
            ownerKeys[slot] = ownerKey;
            vertices[slot] = vertex;
            size++;
            return true;
        }

        private void rehash(int capacity) {
            long[] oldOwners = ownerKeys;
            long[] oldVertices = vertices;
            ownerKeys = new long[capacity];
            vertices = new long[capacity];
            for (int i = 0; i < oldOwners.length; i++) {
                if (oldOwners[i] == 0L && oldVertices[i] == 0L) {
                    continue;
                }
                int mask = capacity - 1;
                int slot = mix64(oldOwners[i] ^ oldVertices[i]) & mask;
                while (ownerKeys[slot] != 0L || vertices[slot] != 0L) {
                    slot = (slot + 1) & mask;
                }
                ownerKeys[slot] = oldOwners[i];
                vertices[slot] = oldVertices[i];
            }
        }
    }

    private static final class LongBuilder {
        private long[] values;
        private int size;

        private LongBuilder(int initialCapacity) {
            values = new long[Math.max(4, initialCapacity)];
        }

        private void add(long value) {
            if (size == values.length) {
                values = Arrays.copyOf(values, values.length << 1);
            }
            values[size++] = value;
        }

        private long first() {
            return values[0];
        }

        private long last() {
            return values[size - 1];
        }

        private void removeLast() {
            if (size > 0) {
                size--;
            }
        }

        private long[] toArray() {
            return Arrays.copyOf(values, size);
        }
    }

    private static long[] douglasPeucker(
            long[] points,
            double tolerance,
            double maxDetailSpan) {
        if (points.length <= 2) {
            return Arrays.copyOf(points, points.length);
        }
        boolean[] keep = new boolean[points.length];
        keep[0] = true;
        keep[points.length - 1] = true;
        markDouglasPeucker(
            points,
            0,
            points.length - 1,
            tolerance * tolerance,
            maxDetailSpan,
            keep);
        removeUnitGridSteps(
            points,
            Math.max(tolerance * tolerance, 1.0 + POINT_EPSILON),
            maxDetailSpan,
            keep);
        LongBuilder result = new LongBuilder(points.length);
        for (int i = 0; i < points.length; i++) {
            if (keep[i]) {
                result.add(points[i]);
            }
        }
        return result.toArray();
    }

    private static void removeUnitGridSteps(
            long[] points,
            double cleanupToleranceSquared,
            double maxDetailSpan,
            boolean[] keep) {
        boolean changed;
        do {
            changed = false;
            int before = -1;
            int first = -1;
            for (int second = 0; second < points.length; second++) {
                if (!keep[second]) {
                    continue;
                }
                if (first >= 0 && isUnitOrthogonal(points[first], points[second])) {
                    int after = nextKeptIndex(keep, second);
                    double removeFirstScore = removalScore(
                        points,
                        before,
                        second,
                        cleanupToleranceSquared,
                        maxDetailSpan);
                    double removeSecondScore = removalScore(
                        points,
                        first,
                        after,
                        cleanupToleranceSquared,
                        maxDetailSpan);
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
            long[] points,
            int start,
            int end,
            double cleanupToleranceSquared,
            double maxDetailSpan) {
        if (start < 0 || end < 0 || end <= start + 1) {
            return Double.POSITIVE_INFINITY;
        }
        if (Double.isFinite(maxDetailSpan)
                && end - start > maxDetailSpan + POINT_EPSILON) {
            return Double.POSITIVE_INFINITY;
        }

        double maximumDistanceSquared = 0.0;
        for (int i = start + 1; i < end; i++) {
            maximumDistanceSquared = Math.max(
                maximumDistanceSquared,
                pointToSegmentDistanceSquared(
                    points[i], points[start], points[end]));
        }
        return maximumDistanceSquared <= cleanupToleranceSquared
            ? maximumDistanceSquared
            : Double.POSITIVE_INFINITY;
    }

    private static boolean isCollinear(long[] points) {
        if (points.length <= 2) {
            return true;
        }
        long first = points[0];
        long last = points[points.length - 1];
        if (first == last) {
            return false;
        }
        for (int i = 1; i < points.length - 1; i++) {
            if (Math.abs(orientation(first, last, points[i])) > POINT_EPSILON) {
                return false;
            }
        }
        return true;
    }

    private static void markDouglasPeucker(
            long[] points,
            int start,
            int end,
            double toleranceSquared,
            double maxDetailSpan,
            boolean[] keep) {
        if (end <= start + 1) {
            return;
        }
        long first = points[start];
        long last = points[end];
        int farthestIndex = -1;
        double farthestDistance = toleranceSquared;
        for (int i = start + 1; i < end; i++) {
            double distance = pointToSegmentDistanceSquared(
                points[i], first, last);
            if (distance > farthestDistance) {
                farthestDistance = distance;
                farthestIndex = i;
            }
        }
        if (farthestIndex < 0
                && Double.isFinite(maxDetailSpan)
                && end - start > maxDetailSpan) {
            farthestIndex = (start + end) >>> 1;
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
            keep);
        markDouglasPeucker(
            points,
            farthestIndex,
            end,
            toleranceSquared,
            maxDetailSpan,
            keep);
    }

    private static double pointToSegmentDistanceSquared(
            long point,
            long first,
            long last) {
        double firstX = x(first);
        double firstY = y(first);
        double dx = x(last) - firstX;
        double dy = y(last) - firstY;
        double lengthSquared = dx * dx + dy * dy;
        if (lengthSquared <= POINT_EPSILON * POINT_EPSILON) {
            return distanceSquared(point, first);
        }
        double projection =
            ((x(point) - firstX) * dx + (y(point) - firstY) * dy)
                / lengthSquared;
        if (projection <= 0.0) {
            return distanceSquared(point, first);
        }
        if (projection >= 1.0) {
            return distanceSquared(point, last);
        }
        double projectedX = firstX + projection * dx;
        double projectedY = firstY + projection * dy;
        double offsetX = x(point) - projectedX;
        double offsetY = y(point) - projectedY;
        return offsetX * offsetX + offsetY * offsetY;
    }

    private static boolean hasSelfIntersection(long[] points, boolean closed) {
        int segmentCount = closed ? points.length : points.length - 1;
        for (int firstIndex = 0; firstIndex < segmentCount; firstIndex++) {
            long firstStart = points[firstIndex];
            long firstEnd = points[(firstIndex + 1) % points.length];
            for (int secondIndex = firstIndex + 1;
                    secondIndex < segmentCount;
                    secondIndex++) {
                boolean adjacent = secondIndex == firstIndex + 1
                    || (closed
                        && firstIndex == 0
                        && secondIndex == segmentCount - 1);
                if (adjacent) {
                    continue;
                }
                long secondStart = points[secondIndex];
                long secondEnd = points[(secondIndex + 1) % points.length];
                if (segmentsIntersect(
                        firstStart, firstEnd, secondStart, secondEnd)) {
                    return true;
                }
            }
        }
        return false;
    }

    private static boolean segmentsIntersect(
            long firstStart,
            long firstEnd,
            long secondStart,
            long secondEnd) {
        double firstOrientation =
            orientation(firstStart, firstEnd, secondStart);
        double secondOrientation =
            orientation(firstStart, firstEnd, secondEnd);
        double thirdOrientation =
            orientation(secondStart, secondEnd, firstStart);
        double fourthOrientation =
            orientation(secondStart, secondEnd, firstEnd);
        if (oppositeSigns(firstOrientation, secondOrientation)
                && oppositeSigns(thirdOrientation, fourthOrientation)) {
            return true;
        }
        return isOnSegment(firstStart, firstEnd, secondStart)
            || isOnSegment(firstStart, firstEnd, secondEnd)
            || isOnSegment(secondStart, secondEnd, firstStart)
            || isOnSegment(secondStart, secondEnd, firstEnd);
    }

    private static double orientation(long first, long second, long third) {
        return (x(second) - x(first)) * (double) (y(third) - y(first))
            - (y(second) - y(first)) * (double) (x(third) - x(first));
    }

    private static boolean oppositeSigns(double first, double second) {
        return (first > POINT_EPSILON && second < -POINT_EPSILON)
            || (first < -POINT_EPSILON && second > POINT_EPSILON);
    }

    private static boolean isOnSegment(long first, long second, long point) {
        if (Math.abs(orientation(first, second, point)) > POINT_EPSILON) {
            return false;
        }
        return x(point) >= Math.min(x(first), x(second)) - POINT_EPSILON
            && x(point) <= Math.max(x(first), x(second)) + POINT_EPSILON
            && y(point) >= Math.min(y(first), y(second)) - POINT_EPSILON
            && y(point) <= Math.max(y(first), y(second)) + POINT_EPSILON;
    }

    private static long sharedEndpoint(
            long firstStart,
            long firstEnd,
            long secondStart,
            long secondEnd) {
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
        return Long.MIN_VALUE;
    }

    private static boolean segmentEnvelopesOverlap(
            long firstStart,
            long firstEnd,
            long secondStart,
            long secondEnd) {
        return Math.max(
                Math.min(x(firstStart), x(firstEnd)),
                Math.min(x(secondStart), x(secondEnd)))
                <= Math.min(
                    Math.max(x(firstStart), x(firstEnd)),
                    Math.max(x(secondStart), x(secondEnd)))
                    + POINT_EPSILON
            && Math.max(
                Math.min(y(firstStart), y(firstEnd)),
                Math.min(y(secondStart), y(secondEnd)))
                <= Math.min(
                    Math.max(y(firstStart), y(firstEnd)),
                    Math.max(y(secondStart), y(secondEnd)))
                    + POINT_EPSILON;
    }

    private static double intervalOverlap(
            double firstStart,
            double firstEnd,
            double secondStart,
            double secondEnd) {
        return Math.min(
                Math.max(firstStart, firstEnd),
                Math.max(secondStart, secondEnd))
            - Math.max(
                Math.min(firstStart, firstEnd),
                Math.min(secondStart, secondEnd));
    }

    private static List<Point2D.Double> toPoints(long[] points, boolean closedInput) {
        int size = closedInput && points.length > 1
            && points[0] == points[points.length - 1]
            ? points.length - 1
            : points.length;
        List<Point2D.Double> result = new ArrayList<>(size);
        for (int i = 0; i < size; i++) {
            addPoint(result, points[i]);
        }
        return result;
    }

    private static void addPoint(List<Point2D.Double> points, long packed) {
        double pointX = x(packed);
        double pointY = y(packed);
        if (points.isEmpty()
                || Math.abs(points.get(points.size() - 1).x - pointX) > POINT_EPSILON
                || Math.abs(points.get(points.size() - 1).y - pointY) > POINT_EPSILON) {
            points.add(new Point2D.Double(pointX, pointY));
        }
    }

    private static void removeClosingDuplicate(List<Point2D.Double> points) {
        if (points.size() > 1) {
            Point2D.Double first = points.get(0);
            Point2D.Double last = points.get(points.size() - 1);
            if (Math.abs(first.x - last.x) <= POINT_EPSILON
                    && Math.abs(first.y - last.y) <= POINT_EPSILON) {
                points.remove(points.size() - 1);
            }
        }
    }

    private static boolean isGridPoint(Point2D.Double point) {
        return Double.isFinite(point.x)
            && Double.isFinite(point.y)
            && point.x >= 0.0
            && point.y >= 0.0
            && point.x <= Integer.MAX_VALUE - 2.0
            && point.y <= Integer.MAX_VALUE - 2.0
            && Math.abs(point.x - Math.rint(point.x)) <= POINT_EPSILON
            && Math.abs(point.y - Math.rint(point.y)) <= POINT_EPSILON;
    }

    private static boolean isUnitOrthogonal(long first, long second) {
        return Math.abs(x(first) - x(second))
                + Math.abs(y(first) - y(second)) == 1;
    }

    private static long vertex(double pointX, double pointY) {
        return ((long) (int) Math.rint(pointY) << 32)
            | ((long) (int) Math.rint(pointX) & 0xFFFFFFFFL);
    }

    private static int x(long vertex) {
        return (int) vertex;
    }

    private static int y(long vertex) {
        return (int) (vertex >>> 32);
    }

    private static long edgeKey(long first, long second) {
        int firstX = x(first);
        int firstY = y(first);
        int secondX = x(second);
        int secondY = y(second);
        if (firstY == secondY) {
            return horizontalEdgeKey(Math.min(firstX, secondX), firstY);
        }
        return verticalEdgeKey(firstX, Math.min(firstY, secondY));
    }

    private static long horizontalEdgeKey(int startX, int lineY) {
        return ((long) lineY << 32)
            | (((long) startX & 0xFFFFFFFFL) << 1);
    }

    private static long verticalEdgeKey(int lineX, int startY) {
        return ((long) startY << 32)
            | (((long) lineX & 0xFFFFFFFFL) << 1)
            | 1L;
    }

    private static long edgeStartVertex(long edgeKey) {
        int startX = (int) ((edgeKey & 0xFFFFFFFFL) >>> 1);
        int startY = (int) (edgeKey >>> 32);
        return vertex(startX, startY);
    }

    private static long edgeEndVertex(long edgeKey) {
        long start = edgeStartVertex(edgeKey);
        if ((edgeKey & 1L) == 0L) {
            return vertex(x(start) + 1, y(start));
        }
        return vertex(x(start), y(start) + 1);
    }

    private static double distanceSquared(long first, long second) {
        double dx = x(first) - (double) x(second);
        double dy = y(first) - (double) y(second);
        return dx * dx + dy * dy;
    }

    private static int mix64(long value) {
        value ^= value >>> 33;
        value *= 0xff51afd7ed558ccdL;
        value ^= value >>> 33;
        value *= 0xc4ceb9fe1a85ec53L;
        value ^= value >>> 33;
        return (int) (value ^ (value >>> 32));
    }
}
