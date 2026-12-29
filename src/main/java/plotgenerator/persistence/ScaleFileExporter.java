package plotgenerator.persistence;

import java.awt.Color;
import java.awt.Graphics2D;
import java.awt.RenderingHints;
import java.awt.geom.Path2D;
import java.awt.geom.Point2D;
import java.awt.geom.Rectangle2D;
import java.awt.image.BufferedImage;
import java.io.ByteArrayOutputStream;
import java.io.File;
import java.io.FileOutputStream;
import java.io.IOException;
import java.io.OutputStreamWriter;
import java.nio.charset.StandardCharsets;
import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.HashSet;
import java.util.List;
import java.util.Set;
import java.util.zip.Adler32;
import java.util.zip.Deflater;

import plotgenerator.core.PlotObject;

/**
 * Exports AoH3 province scale masks.
 *
 * <p>When a map canvas is configured, all provinces are rasterized into one ownership image.
 * Each pixel therefore has at most one owner, and every local province mask is cropped from that
 * shared image. This prevents cracks caused by independently rasterizing the two sides of a
 * shared border.
 */
public class ScaleFileExporter {

    public enum ScaleFormat {
        AOH3_BYTE
    }

    public static class ScaleLevel {
        public final int level;
        public final File outputDir;

        public ScaleLevel(int level, File outputDir) {
            this.level = level;
            this.outputDir = outputDir;
        }
    }

    public interface ProgressListener {
        void onProgress(int current, int total);
        boolean isCancelled();
    }

    private final List<ScaleLevel> scaleLevels = new ArrayList<>();
    private ProgressListener progressListener;
    private int logInterval = 100;
    private int canvasWidth;
    private int canvasHeight;
    private ScaleFormat scaleFormat = ScaleFormat.AOH3_BYTE;

    public ScaleFileExporter addScaleLevel(int level, File outputDir) {
        scaleLevels.add(new ScaleLevel(level, outputDir));
        return this;
    }

    public ScaleFileExporter setProgressListener(ProgressListener listener) {
        this.progressListener = listener;
        return this;
    }

    public ScaleFileExporter setLogInterval(int interval) {
        this.logInterval = Math.max(1, interval);
        return this;
    }

    public ScaleFileExporter setScaleFormat(ScaleFormat format) {
        this.scaleFormat =
            format == null ? ScaleFormat.AOH3_BYTE : format;
        return this;
    }

    /**
     * Enables coordinated full-map rasterization.
     *
     * @param width base map width in pixels
     * @param height base map height in pixels
     */
    public ScaleFileExporter setCanvasSize(int width, int height) {
        if (width <= 0 || height <= 0) {
            throw new IllegalArgumentException(
                "Scale export canvas dimensions must be positive");
        }
        canvasWidth = width;
        canvasHeight = height;
        return this;
    }

    public void exportAll(List<PlotObject> plots) throws IOException {
        if (plots == null || plots.isEmpty()) {
            System.out.println("[ScaleExport] No provinces to export");
            return;
        }

        for (ScaleLevel scaleLevel : scaleLevels) {
            scaleLevel.outputDir.mkdirs();
            if (!scaleLevel.outputDir.exists()) {
                throw new IOException(
                    "[ScaleExport] Cannot create directory: "
                        + scaleLevel.outputDir.getAbsolutePath());
            }
        }

        System.out.println(
            "[ScaleExport] Starting " + plots.size() + " provinces at "
                + scaleLevels.size() + " scale levels");
        for (int i = 0; i < Math.min(3, plots.size()); i++) {
            PlotObject plot = plots.get(i);
            Rectangle2D bounds = plot.getBounds();
            System.out.println(
                "[ScaleExport] Province[" + i + "] id=" + plot.getId()
                    + " bounds="
                    + (bounds == null
                        ? "NULL"
                        : String.format(
                            "[x=%.1f y=%.1f w=%.1f h=%.1f]",
                            bounds.getX(),
                            bounds.getY(),
                            bounds.getWidth(),
                            bounds.getHeight()))
                    + " points=" + plot.getPointCount());
        }

        if (canvasWidth > 0 && canvasHeight > 0) {
            exportAllCoordinated(plots);
        } else {
            exportAllIndependently(plots);
        }
    }

    private void exportAllCoordinated(List<PlotObject> plots)
            throws IOException {
        if (plots.size() > 0xFFFFFF) {
            throw new IOException(
                "[ScaleExport] Too many provinces for the ownership raster: "
                    + plots.size());
        }

        int totalFiles = plots.size() * scaleLevels.size();
        int writtenFiles = 0;
        int skippedFiles = 0;
        int failedFiles = 0;

        for (int levelIndex = 0;
                levelIndex < scaleLevels.size();
                levelIndex++) {
            if (isCancelled()) {
                reportCancelled(writtenFiles, totalFiles);
                return;
            }

            ScaleLevel scaleLevel = scaleLevels.get(levelIndex);
            OwnershipRaster ownership =
                createOwnershipRaster(plots, scaleLevel.level);

            for (int plotIndex = 0;
                    plotIndex < plots.size();
                    plotIndex++) {
                if (isCancelled()) {
                    reportCancelled(writtenFiles, totalFiles);
                    return;
                }

                PlotObject plot = plots.get(plotIndex);
                LocalBounds bounds = ownership.bounds[plotIndex];
                if (bounds == null) {
                    skippedFiles++;
                    continue;
                }

                try {
                    byte[] pixels = cropOwnershipMask(
                        ownership, plotIndex + 1, bounds);
                    writeScaleFile(
                        scaleLevel.outputDir,
                        plot,
                        bounds.width,
                        bounds.height,
                        pixels);
                    writtenFiles++;
                } catch (Exception exception) {
                    failedFiles++;
                    System.err.println(
                        "[ScaleExport] Export failed: province ID="
                            + plot.getId() + ", scale=" + scaleLevel.level
                            + ", reason=" + exception.getMessage());
                }

                if (levelIndex == scaleLevels.size() - 1
                        && progressListener != null) {
                    progressListener.onProgress(
                        plotIndex + 1, plots.size());
                }
                if ((plotIndex + 1) % logInterval == 0) {
                    System.out.println(
                        "[ScaleExport] Processed " + (plotIndex + 1)
                            + "/" + plots.size() + " provinces at scale "
                            + scaleLevel.level);
                }
            }
            if (ownership.croppedFallbackMasks > 0) {
                System.out.println(
                    "[ScaleExport] Preserved "
                        + ownership.croppedFallbackMasks
                        + " empty-after-crop provinces with local mask"
                        + " fallbacks at scale " + scaleLevel.level);
            }
        }

        System.out.println(
            "[ScaleExport] Coordinated export complete: written="
                + writtenFiles + " skipped=" + skippedFiles
                + " failed=" + failedFiles + " / total=" + totalFiles);
    }

    private OwnershipRaster createOwnershipRaster(
            List<PlotObject> plots, int scale) throws IOException {
        if (scale <= 0) {
            throw new IOException(
                "[ScaleExport] Scale level must be positive: " + scale);
        }

        final int width;
        final int height;
        try {
            width = Math.multiplyExact(canvasWidth, scale);
            height = Math.multiplyExact(canvasHeight, scale);
        } catch (ArithmeticException exception) {
            throw new IOException(
                "[ScaleExport] Scaled ownership canvas is too large",
                exception);
        }
        if ((long) width * height > Integer.MAX_VALUE) {
            throw new IOException(
                "[ScaleExport] Scaled ownership canvas exceeds Java array limits: "
                    + width + "x" + height);
        }

        int[] owners;
        try {
            owners = new int[Math.multiplyExact(width, height)];
        } catch (ArithmeticException | OutOfMemoryError exception) {
            throw new IOException(
                "[ScaleExport] Cannot allocate ownership canvas "
                    + width + "x" + height,
                exception);
        }

        Path2D.Double[] paths = new Path2D.Double[plots.size()];
        LocalBounds[] bounds = new LocalBounds[plots.size()];
        for (int plotIndex = 0;
                plotIndex < plots.size();
                plotIndex++) {
            PlotObject plot = plots.get(plotIndex);
            LocalBounds localBounds = createLocalBounds(plot, scale);
            Path2D.Double path = createScaledPath(plot, scale);
            bounds[plotIndex] = localBounds;
            paths[plotIndex] = path;
            if (path == null) {
                continue;
            }

            rasterizeOwnership(
                plot,
                scale,
                localBounds,
                plotIndex + 1,
                owners,
                width,
                height);
        }

        int[] ownerPixelCounts = new int[plots.size()];
        for (int value : owners) {
            int owner = value & 0xFFFFFF;
            if (owner > 0 && owner <= plots.size()) {
                ownerPixelCounts[owner - 1]++;
            }
        }

        int claimedPixels = ensureMinimumOwnership(
            paths,
            bounds,
            owners,
            ownerPixelCounts,
            width,
            height);
        recountOwnerPixels(owners, ownerPixelCounts);

        int[] fallbackLocalPixels = new int[plots.size()];
        Arrays.fill(fallbackLocalPixels, -1);
        int fallbackMasks = 0;
        for (int plotIndex = 0;
                plotIndex < plots.size();
                plotIndex++) {
            if (ownerPixelCounts[plotIndex] > 0) {
                continue;
            }
            fallbackLocalPixels[plotIndex] =
                findFallbackLocalPixel(
                    paths[plotIndex],
                    bounds[plotIndex],
                    width,
                    height);
            fallbackMasks++;
        }
        if (claimedPixels > 0) {
            System.out.println(
                "[ScaleExport] Preserved " + claimedPixels
                    + " subpixel provinces at scale " + scale);
        }
        if (fallbackMasks > 0) {
            System.out.println(
                "[ScaleExport] Preserved " + fallbackMasks
                    + " resolution-conflicted provinces with local mask"
                    + " fallbacks at scale " + scale);
        }

        return new OwnershipRaster(
            width,
            height,
            owners,
            bounds,
            paths,
            fallbackLocalPixels);
    }

    private void recountOwnerPixels(
            int[] owners,
            int[] ownerPixelCounts) {
        Arrays.fill(ownerPixelCounts, 0);
        for (int value : owners) {
            int owner = value & 0xFFFFFF;
            if (owner > 0 && owner <= ownerPixelCounts.length) {
                ownerPixelCounts[owner - 1]++;
            }
        }
    }

    private void rasterizeOwnership(
            PlotObject plot,
            int scale,
            LocalBounds bounds,
            int owner,
            int[] owners,
            int canvasWidth,
            int canvasHeight) {
        List<ScaledRing> rings = createScaledRings(plot, scale);
        int edgeCount = 0;
        for (ScaledRing ring : rings) {
            edgeCount += ring.xs.length;
        }
        if (edgeCount < 3) {
            return;
        }

        double[] intersections = new double[edgeCount];
        int startY = Math.max(0, bounds.offsetY);
        int endY = Math.min(
            canvasHeight, bounds.offsetY + bounds.height);
        for (int y = startY; y < endY; y++) {
            double scanY = y + 0.5;
            int intersectionCount = 0;
            for (ScaledRing ring : rings) {
                intersectionCount = appendIntersections(
                    ring,
                    scanY,
                    intersections,
                    intersectionCount);
            }
            if (intersectionCount < 2) {
                continue;
            }

            Arrays.sort(intersections, 0, intersectionCount);
            for (int i = 0; i + 1 < intersectionCount; i += 2) {
                double left = intersections[i];
                double right = intersections[i + 1];
                if (right < left) {
                    double swap = left;
                    left = right;
                    right = swap;
                }
                int startX = Math.max(
                    0, (int) Math.ceil(left - 0.5));
                int endX = Math.min(
                    canvasWidth,
                    (int) Math.ceil(right - 0.5));
                for (int x = startX; x < endX; x++) {
                    owners[y * canvasWidth + x] = owner;
                }
            }
        }
    }

    private int appendIntersections(
            ScaledRing ring,
            double scanY,
            double[] intersections,
            int count) {
        int pointCount = ring.xs.length;
        for (int i = 0, previous = pointCount - 1;
                i < pointCount;
                previous = i++) {
            double firstY = ring.ys[i];
            double secondY = ring.ys[previous];
            if ((firstY > scanY) == (secondY > scanY)) {
                continue;
            }
            intersections[count++] =
                (ring.xs[previous] - ring.xs[i])
                    * (scanY - firstY)
                    / (secondY - firstY)
                    + ring.xs[i];
        }
        return count;
    }

    private List<ScaledRing> createScaledRings(
            PlotObject plot,
            int scale) {
        List<ScaledRing> rings = new ArrayList<>();
        addScaledRing(rings, plot.getBoundaryPoints(), scale);
        for (List<Point2D.Double> hole :
                plot.getHoleBoundaryPoints()) {
            addScaledRing(rings, hole, scale);
        }
        return rings;
    }

    private void addScaledRing(
            List<ScaledRing> rings,
            List<Point2D.Double> points,
            int scale) {
        if (!isFiniteRing(points)) {
            return;
        }
        boolean quantize = hasNonZeroRoundedArea(points);
        double[] xs = new double[points.size()];
        double[] ys = new double[points.size()];
        for (int i = 0; i < points.size(); i++) {
            Point2D.Double point = points.get(i);
            xs[i] = scaleCoordinate(
                point.x, scale, 0, quantize);
            ys[i] = scaleCoordinate(
                point.y, scale, 0, quantize);
        }
        rings.add(new ScaledRing(xs, ys));
    }

    private int ensureMinimumOwnership(
            Path2D.Double[] paths,
            LocalBounds[] bounds,
            int[] owners,
            int[] ownerPixelCounts,
            int width,
            int height) {
        int claimedPixels = 0;
        boolean[] rescued = new boolean[paths.length];
        for (int plotIndex = 0;
                plotIndex < paths.length;
                plotIndex++) {
            if (paths[plotIndex] == null
                    || ownerPixelCounts[plotIndex] > 0) {
                continue;
            }

            int pixelIndex = findClaimablePixel(
                paths[plotIndex],
                bounds[plotIndex],
                owners,
                ownerPixelCounts,
                width,
                height,
                true);
            if (pixelIndex < 0) {
                pixelIndex = findClaimablePixel(
                    paths[plotIndex],
                    bounds[plotIndex],
                    owners,
                    ownerPixelCounts,
                    width,
                    height,
                    false);
            }
            if (pixelIndex < 0) {
                pixelIndex = augmentOwnership(
                    plotIndex,
                    paths,
                    bounds,
                    owners,
                    ownerPixelCounts,
                    rescued,
                    width,
                    height);
            }
            if (pixelIndex >= 0) {
                if (ownerPixelCounts[plotIndex] == 0) {
                    assignPixel(
                        pixelIndex,
                        plotIndex,
                        owners,
                        ownerPixelCounts);
                }
                rescued[plotIndex] = true;
                claimedPixels++;
            }
        }
        return claimedPixels;
    }

    private int augmentOwnership(
            int targetPlot,
            Path2D.Double[] paths,
            LocalBounds[] bounds,
            int[] owners,
            int[] ownerPixelCounts,
            boolean[] rescued,
            int canvasWidth,
            int canvasHeight) {
        int plotCount = paths.length;
        int[] parentPlot = new int[plotCount];
        int[] parentPixel = new int[plotCount];
        Arrays.fill(parentPlot, -1);
        Arrays.fill(parentPixel, -1);

        boolean[] visitedPlots = new boolean[plotCount];
        Set<Integer> visitedPixels = new HashSet<>();
        ArrayDeque<Integer> queue = new ArrayDeque<>();
        visitedPlots[targetPlot] = true;
        queue.add(targetPlot);

        while (!queue.isEmpty()) {
            int plotIndex = queue.removeFirst();
            int resourcePixel = findAugmentingResource(
                plotIndex,
                paths,
                bounds,
                owners,
                ownerPixelCounts,
                rescued,
                canvasWidth,
                canvasHeight,
                true,
                visitedPlots,
                visitedPixels,
                parentPlot,
                parentPixel,
                queue);
            if (resourcePixel < 0) {
                resourcePixel = findAugmentingResource(
                    plotIndex,
                    paths,
                    bounds,
                    owners,
                    ownerPixelCounts,
                    rescued,
                    canvasWidth,
                    canvasHeight,
                    false,
                    visitedPlots,
                    visitedPixels,
                    parentPlot,
                    parentPixel,
                    queue);
            }
            if (resourcePixel < 0) {
                continue;
            }

            assignPixel(
                resourcePixel,
                plotIndex,
                owners,
                ownerPixelCounts);
            int currentPlot = plotIndex;
            while (parentPlot[currentPlot] >= 0) {
                int predecessor = parentPlot[currentPlot];
                assignPixel(
                    parentPixel[currentPlot],
                    predecessor,
                    owners,
                    ownerPixelCounts);
                rescued[predecessor] = true;
                currentPlot = predecessor;
            }
            return resourcePixel;
        }
        return -1;
    }

    private int findAugmentingResource(
            int plotIndex,
            Path2D.Double[] paths,
            LocalBounds[] bounds,
            int[] owners,
            int[] ownerPixelCounts,
            boolean[] rescued,
            int canvasWidth,
            int canvasHeight,
            boolean requireCenterInside,
            boolean[] visitedPlots,
            Set<Integer> visitedPixels,
            int[] parentPlot,
            int[] parentPixel,
            ArrayDeque<Integer> queue) {
        Path2D.Double path = paths[plotIndex];
        LocalBounds localBounds = bounds[plotIndex];
        if (path == null || localBounds == null) {
            return -1;
        }

        int startX = Math.max(0, localBounds.offsetX);
        int startY = Math.max(0, localBounds.offsetY);
        int endX = Math.min(
            canvasWidth, localBounds.offsetX + localBounds.width);
        int endY = Math.min(
            canvasHeight, localBounds.offsetY + localBounds.height);
        for (int y = startY; y < endY; y++) {
            for (int x = startX; x < endX; x++) {
                boolean intersects = requireCenterInside
                    ? path.contains(x + 0.5, y + 0.5)
                    : path.intersects(x, y, 1.0, 1.0);
                if (!intersects) {
                    continue;
                }

                int pixelIndex = y * canvasWidth + x;
                if (!visitedPixels.add(pixelIndex)) {
                    continue;
                }
                int owner = owners[pixelIndex] & 0xFFFFFF;
                if (owner == 0
                        || (owner <= ownerPixelCounts.length
                            && ownerPixelCounts[owner - 1] > 1)) {
                    return pixelIndex;
                }
                if (owner <= 0
                        || owner > ownerPixelCounts.length) {
                    continue;
                }

                int ownerPlot = owner - 1;
                if (rescued[ownerPlot]
                        && !visitedPlots[ownerPlot]) {
                    visitedPlots[ownerPlot] = true;
                    parentPlot[ownerPlot] = plotIndex;
                    parentPixel[ownerPlot] = pixelIndex;
                    queue.addLast(ownerPlot);
                }
            }
        }
        return -1;
    }

    private void assignPixel(
            int pixelIndex,
            int plotIndex,
            int[] owners,
            int[] ownerPixelCounts) {
        int previousOwner = owners[pixelIndex] & 0xFFFFFF;
        if (previousOwner == plotIndex + 1) {
            return;
        }
        if (previousOwner > 0
                && previousOwner <= ownerPixelCounts.length) {
            ownerPixelCounts[previousOwner - 1]--;
        }
        owners[pixelIndex] =
            0xFF000000 | (plotIndex + 1);
        ownerPixelCounts[plotIndex]++;
    }

    private int findClaimablePixel(
            Path2D.Double path,
            LocalBounds bounds,
            int[] owners,
            int[] ownerPixelCounts,
            int canvasWidth,
            int canvasHeight,
            boolean requireCenterInside) {
        int startX = Math.max(0, bounds.offsetX);
        int startY = Math.max(0, bounds.offsetY);
        int endX = Math.min(
            canvasWidth, bounds.offsetX + bounds.width);
        int endY = Math.min(
            canvasHeight, bounds.offsetY + bounds.height);
        double centerX = path.getBounds2D().getCenterX();
        double centerY = path.getBounds2D().getCenterY();
        int bestPixel = -1;
        int bestPriority = Integer.MAX_VALUE;
        double bestDistance = Double.POSITIVE_INFINITY;

        for (int y = startY; y < endY; y++) {
            for (int x = startX; x < endX; x++) {
                boolean intersects = requireCenterInside
                    ? path.contains(x + 0.5, y + 0.5)
                    : path.intersects(x, y, 1.0, 1.0);
                if (!intersects) {
                    continue;
                }

                int owner =
                    owners[y * canvasWidth + x] & 0xFFFFFF;
                int priority;
                if (owner == 0) {
                    priority = 0;
                } else if (owner <= ownerPixelCounts.length
                        && ownerPixelCounts[owner - 1] > 1) {
                    priority = 1;
                } else {
                    continue;
                }

                double offsetX = x + 0.5 - centerX;
                double offsetY = y + 0.5 - centerY;
                double distance =
                    offsetX * offsetX + offsetY * offsetY;
                if (priority < bestPriority
                        || (priority == bestPriority
                            && distance < bestDistance)) {
                    bestPixel = y * canvasWidth + x;
                    bestPriority = priority;
                    bestDistance = distance;
                }
            }
        }
        return bestPixel;
    }

    private int findFallbackLocalPixel(
            Path2D.Double path,
            LocalBounds bounds,
            int canvasWidth,
            int canvasHeight) {
        if (bounds == null || bounds.width <= 0 || bounds.height <= 0) {
            return -1;
        }

        if (path != null) {
            int globalPixel = findIntersectingPixel(
                path,
                bounds,
                canvasWidth,
                canvasHeight,
                true);
            if (globalPixel < 0) {
                globalPixel = findIntersectingPixel(
                    path,
                    bounds,
                    canvasWidth,
                    canvasHeight,
                    false);
            }
            if (globalPixel >= 0) {
                int globalX = globalPixel % canvasWidth;
                int globalY = globalPixel / canvasWidth;
                int localX = globalX - bounds.offsetX;
                int localY = globalY - bounds.offsetY;
                return localY * bounds.width + localX;
            }
        }

        double centerX = path == null
            ? bounds.width * 0.5
            : path.getBounds2D().getCenterX() - bounds.offsetX;
        double centerY = path == null
            ? bounds.height * 0.5
            : path.getBounds2D().getCenterY() - bounds.offsetY;
        int localX = clamp(
            (int) Math.floor(centerX), 0, bounds.width - 1);
        int localY = clamp(
            (int) Math.floor(centerY), 0, bounds.height - 1);
        return localY * bounds.width + localX;
    }

    private int findIntersectingPixel(
            Path2D.Double path,
            LocalBounds bounds,
            int canvasWidth,
            int canvasHeight,
            boolean requireCenterInside) {
        int startX = Math.max(0, bounds.offsetX);
        int startY = Math.max(0, bounds.offsetY);
        int endX = Math.min(
            canvasWidth, bounds.offsetX + bounds.width);
        int endY = Math.min(
            canvasHeight, bounds.offsetY + bounds.height);
        double centerX = path.getBounds2D().getCenterX();
        double centerY = path.getBounds2D().getCenterY();
        int bestPixel = -1;
        double bestDistance = Double.POSITIVE_INFINITY;
        for (int y = startY; y < endY; y++) {
            for (int x = startX; x < endX; x++) {
                boolean intersects = requireCenterInside
                    ? path.contains(x + 0.5, y + 0.5)
                    : path.intersects(x, y, 1.0, 1.0);
                if (!intersects) {
                    continue;
                }
                double offsetX = x + 0.5 - centerX;
                double offsetY = y + 0.5 - centerY;
                double distance =
                    offsetX * offsetX + offsetY * offsetY;
                if (distance < bestDistance) {
                    bestPixel = y * canvasWidth + x;
                    bestDistance = distance;
                }
            }
        }
        return bestPixel;
    }

    private int clamp(int value, int minimum, int maximum) {
        return Math.max(minimum, Math.min(maximum, value));
    }

    private LocalBounds createLocalBounds(
            PlotObject plot, int scale) {
        List<Point2D.Double> points = plot.getBoundaryPoints();
        if (points.isEmpty()) {
            return new LocalBounds(0, 0, 1, 1);
        }

        long minX = Long.MAX_VALUE;
        long minY = Long.MAX_VALUE;
        long maxX = Long.MIN_VALUE;
        long maxY = Long.MIN_VALUE;
        for (Point2D.Double point : points) {
            if (point == null
                    || !Double.isFinite(point.x)
                    || !Double.isFinite(point.y)) {
                continue;
            }
            long x = Math.round(point.x);
            long y = Math.round(point.y);
            minX = Math.min(minX, x);
            minY = Math.min(minY, y);
            maxX = Math.max(maxX, x);
            maxY = Math.max(maxY, y);
        }
        if (minX == Long.MAX_VALUE) {
            return new LocalBounds(0, 0, 1, 1);
        }

        final long scaledMinX;
        final long scaledMinY;
        final long scaledMaxX;
        final long scaledMaxY;
        final long scaledWidth;
        final long scaledHeight;
        try {
            scaledMinX = Math.multiplyExact(minX, scale);
            scaledMinY = Math.multiplyExact(minY, scale);
            scaledMaxX = Math.multiplyExact(maxX, scale);
            scaledMaxY = Math.multiplyExact(maxY, scale);
            scaledWidth = Math.max(
                1L, Math.subtractExact(scaledMaxX, scaledMinX));
            scaledHeight = Math.max(
                1L, Math.subtractExact(scaledMaxY, scaledMinY));
        } catch (ArithmeticException exception) {
            return new LocalBounds(0, 0, 1, 1);
        }
        if (scaledMinX < Integer.MIN_VALUE
                || scaledMinX > Integer.MAX_VALUE
                || scaledMinY < Integer.MIN_VALUE
                || scaledMinY > Integer.MAX_VALUE
                || scaledWidth > Integer.MAX_VALUE
                || scaledHeight > Integer.MAX_VALUE) {
            return new LocalBounds(0, 0, 1, 1);
        }

        int offsetX = (int) scaledMinX;
        int offsetY = (int) scaledMinY;
        int width = (int) scaledWidth;
        int height = (int) scaledHeight;
        if (width <= 0 || height <= 0) {
            return new LocalBounds(0, 0, 1, 1);
        }
        return new LocalBounds(offsetX, offsetY, width, height);
    }

    private Path2D.Double createScaledPath(
            PlotObject plot, int scale) {
        List<Point2D.Double> points = plot.getBoundaryPoints();
        if (!isFiniteRing(points)) {
            return null;
        }

        Path2D.Double path =
            new Path2D.Double(Path2D.WIND_EVEN_ODD);
        appendScaledRing(
            path,
            points,
            scale,
            0,
            0,
            hasNonZeroRoundedArea(points));
        for (List<Point2D.Double> hole :
                plot.getHoleBoundaryPoints()) {
            if (!isFiniteRing(hole)) {
                continue;
            }
            appendScaledRing(
                path,
                hole,
                scale,
                0,
                0,
                hasNonZeroRoundedArea(hole));
        }
        return path;
    }

    private boolean isFiniteRing(List<Point2D.Double> ring) {
        if (ring == null || ring.size() < 3) {
            return false;
        }
        for (Point2D.Double point : ring) {
            if (point == null
                    || !Double.isFinite(point.x)
                    || !Double.isFinite(point.y)) {
                return false;
            }
        }
        return true;
    }

    private byte[] cropOwnershipMask(
            OwnershipRaster ownership,
            int owner,
            LocalBounds bounds) throws IOException {
        long pixelCount = (long) bounds.width * bounds.height;
        if (pixelCount > Integer.MAX_VALUE) {
            throw new IOException(
                "[ScaleExport] Province mask exceeds Java array limits: "
                    + bounds.width + "x" + bounds.height);
        }

        byte[] pixels = new byte[(int) pixelCount];
        int foregroundPixels = 0;
        for (int y = 0; y < bounds.height; y++) {
            int mapY = bounds.offsetY + y;
            if (mapY < 0 || mapY >= ownership.height) {
                continue;
            }
            for (int x = 0; x < bounds.width; x++) {
                int mapX = bounds.offsetX + x;
                if (mapX < 0 || mapX >= ownership.width) {
                    continue;
                }
                int mapOwner =
                    ownership.owners[
                        mapY * ownership.width + mapX]
                        & 0xFFFFFF;
                if (mapOwner == owner) {
                    pixels[y * bounds.width + x] =
                        foregroundMaskByte();
                    foregroundPixels++;
                }
            }
        }
        int fallbackLocalPixel =
            ownership.fallbackLocalPixels[owner - 1];
        if (foregroundPixels == 0) {
            boolean unexpectedEmptyCrop =
                fallbackLocalPixel < 0;
            if (fallbackLocalPixel < 0) {
                fallbackLocalPixel = findFallbackLocalPixel(
                    ownership.paths[owner - 1],
                    bounds,
                    ownership.width,
                    ownership.height);
            }
            if (fallbackLocalPixel >= 0
                    && fallbackLocalPixel < pixels.length) {
                pixels[fallbackLocalPixel] =
                    foregroundMaskByte();
                if (unexpectedEmptyCrop) {
                    ownership.croppedFallbackMasks++;
                }
            }
        }
        return pixels;
    }

    private void exportAllIndependently(List<PlotObject> plots)
            throws IOException {
        int totalFiles = plots.size() * scaleLevels.size();
        int writtenFiles = 0;
        int skippedFiles = 0;
        int failedFiles = 0;

        for (int i = 0; i < plots.size(); i++) {
            if (isCancelled()) {
                reportCancelled(writtenFiles, totalFiles);
                return;
            }

            PlotObject plot = plots.get(i);
            for (ScaleLevel scaleLevel : scaleLevels) {
                try {
                    if (exportSingleScaleFile(
                            scaleLevel.outputDir,
                            plot,
                            scaleLevel.level)) {
                        writtenFiles++;
                    } else {
                        skippedFiles++;
                    }
                } catch (Exception exception) {
                    failedFiles++;
                    System.err.println(
                        "[ScaleExport] Export failed: province ID="
                            + plot.getId() + ", scale="
                            + scaleLevel.level + ", reason="
                            + exception.getMessage());
                }
            }

            if (progressListener != null) {
                progressListener.onProgress(i + 1, plots.size());
            }
            if ((i + 1) % logInterval == 0) {
                System.out.println(
                    "[ScaleExport] Processed " + (i + 1)
                        + "/" + plots.size() + " provinces");
            }
        }

        System.out.println(
            "[ScaleExport] Independent export complete: written="
                + writtenFiles + " skipped=" + skippedFiles
                + " failed=" + failedFiles + " / total=" + totalFiles);
    }

    private boolean exportSingleScaleFile(
            File scaleDir,
            PlotObject plot,
            int scale) throws IOException {
        LocalBounds bounds = createLocalBounds(plot, scale);
        if (bounds == null) {
            return false;
        }

        Path2D.Double path = createScaledPath(plot, scale);
        if (path == null) {
            return false;
        }
        path.transform(
            java.awt.geom.AffineTransform.getTranslateInstance(
                -bounds.offsetX, -bounds.offsetY));

        BufferedImage image = new BufferedImage(
            bounds.width,
            bounds.height,
            BufferedImage.TYPE_BYTE_BINARY);
        Graphics2D graphics = image.createGraphics();
        try {
            graphics.setRenderingHint(
                RenderingHints.KEY_ANTIALIASING,
                RenderingHints.VALUE_ANTIALIAS_OFF);
            graphics.setColor(Color.WHITE);
            graphics.fill(path);
        } finally {
            graphics.dispose();
        }

        long pixelCount = (long) bounds.width * bounds.height;
        if (pixelCount > Integer.MAX_VALUE) {
            throw new IOException(
                "[ScaleExport] Province mask exceeds Java array limits: "
                    + bounds.width + "x" + bounds.height);
        }
        byte[] pixels = new byte[(int) pixelCount];
        int foregroundPixels = 0;
        for (int y = 0; y < bounds.height; y++) {
            for (int x = 0; x < bounds.width; x++) {
                if ((image.getRGB(x, y) & 0xFFFFFF) != 0) {
                    pixels[y * bounds.width + x] =
                        foregroundMaskByte();
                    foregroundPixels++;
                }
            }
        }
        if (foregroundPixels == 0) {
            int fallbackPixel = findFallbackLocalPixel(
                path,
                new LocalBounds(
                    0, 0, bounds.width, bounds.height),
                bounds.width,
                bounds.height);
            if (fallbackPixel >= 0
                    && fallbackPixel < pixels.length) {
                pixels[fallbackPixel] =
                    foregroundMaskByte();
            }
        }
        writeScaleFile(
            scaleDir,
            plot,
            bounds.width,
            bounds.height,
            pixels);
        return true;
    }

    private void appendScaledRing(
            Path2D.Double path,
            List<Point2D.Double> ring,
            int scale,
            int offsetX,
            int offsetY,
            boolean quantize) {
        if (ring == null || ring.size() < 3) {
            return;
        }

        Point2D.Double first = ring.get(0);
        path.moveTo(
            scaleCoordinate(first.x, scale, offsetX, quantize),
            scaleCoordinate(first.y, scale, offsetY, quantize));
        for (int i = 1; i < ring.size(); i++) {
            Point2D.Double point = ring.get(i);
            path.lineTo(
                scaleCoordinate(point.x, scale, offsetX, quantize),
                scaleCoordinate(point.y, scale, offsetY, quantize));
        }
        path.closePath();
    }

    private double scaleCoordinate(
            double coordinate,
            int scale,
            int offset,
            boolean quantize) {
        double exportedCoordinate =
            quantize ? Math.round(coordinate) : coordinate;
        return exportedCoordinate * scale - offset;
    }

    private boolean hasNonZeroRoundedArea(
            List<Point2D.Double> ring) {
        if (ring == null || ring.size() < 3) {
            return false;
        }
        double doubledArea = 0.0;
        for (int i = 0; i < ring.size(); i++) {
            Point2D.Double first = ring.get(i);
            Point2D.Double second =
                ring.get((i + 1) % ring.size());
            doubledArea +=
                Math.round(first.x) * (double) Math.round(second.y)
                    - Math.round(second.x)
                        * (double) Math.round(first.y);
        }
        return doubledArea != 0.0;
    }

    private void writeScaleFile(
            File scaleDir,
            PlotObject plot,
            int width,
            int height,
            byte[] pixelData) throws IOException {
        ByteArrayOutputStream uncompressedOutput =
            new ByteArrayOutputStream(12 + pixelData.length);
        writeBigEndianInt(uncompressedOutput, width);
        writeBigEndianInt(uncompressedOutput, height);
        writeBigEndianInt(uncompressedOutput, 1);
        uncompressedOutput.write(pixelData);
        byte[] uncompressed = uncompressedOutput.toByteArray();

        Adler32 adler32 = new Adler32();
        adler32.update(uncompressed);
        long checksum = adler32.getValue();

        Deflater deflater =
            new Deflater(Deflater.DEFAULT_COMPRESSION, true);
        byte[] compressed;
        try {
            deflater.setInput(uncompressed);
            deflater.finish();
            ByteArrayOutputStream compressedOutput =
                new ByteArrayOutputStream(
                    Math.max(64, uncompressed.length / 4));
            byte[] buffer = new byte[8192];
            while (!deflater.finished()) {
                int count = deflater.deflate(buffer);
                if (count <= 0 && !deflater.finished()) {
                    throw new IOException(
                        "[ScaleExport] Compression stalled for province ID="
                            + plot.getId());
                }
                compressedOutput.write(buffer, 0, count);
            }
            compressed = compressedOutput.toByteArray();
        } finally {
            deflater.end();
        }

        File outputFile =
            new File(scaleDir, String.valueOf(plot.getId()));
        ensureParentExists(outputFile);
        try (FileOutputStream output =
                new FileOutputStream(outputFile)) {
            output.write(0x78);
            output.write(0x9C);
            output.write(compressed);
            output.write((int) ((checksum >> 24) & 0xFF));
            output.write((int) ((checksum >> 16) & 0xFF));
            output.write((int) ((checksum >> 8) & 0xFF));
            output.write((int) (checksum & 0xFF));
        }
    }

    private byte foregroundMaskByte() {
        return (byte) 0xFF;
    }

    public static void exportScaleMetadata(
            File scalesDir, int[] scaleLevels) throws IOException {
        StringBuilder scalesList = new StringBuilder();
        for (int level : scaleLevels) {
            scalesList.append(level).append(";");
        }
        scalesList.append("\n");
        writeTextFile(
            new File(scalesDir, "AvailableScales.txt"),
            scalesList.toString());

        StringBuilder definedScales = new StringBuilder();
        definedScales.append("{\n");
        definedScales.append(
            "\tdefinedScales: [10,9,8,7,6,5,4,3.52,3,2.52,2,1.76,"
                + "1.52,1.24,1,0.92,0.8,0.68,0.6,0.52,0.44,0.4,0.32,"
                + "0.24,0.16,0.08,0.08],\n");
        definedScales.append("\tdefinedScale_Default: 15,\n");
        definedScales.append("}\n");
        writeTextFile(
            new File(scalesDir, "DefinedScales.json"),
            definedScales.toString());

        StringBuilder definedScalesLow = new StringBuilder();
        definedScalesLow.append("{\n");
        definedScalesLow.append(
            "\tdefinedScales: [10,9,8,7,6,5,4,3.5,3,2.5,2,1.75,1.5,"
                + "1.25,1,0.95,0.9,0.8,0.7,0.6,0.5,0.45,0.4,0.3,0.25,"
                + "0.15,0.1,0.1],\n");
        definedScalesLow.append(
            "\tdefinedScale_Default: 15,\n");
        definedScalesLow.append("}\n");
        writeTextFile(
            new File(scalesDir, "DefinedScales_Low.json"),
            definedScalesLow.toString());
    }

    private void reportCancelled(int writtenFiles, int totalFiles) {
        System.out.println(
            "[ScaleExport] Export cancelled after "
                + writtenFiles + "/" + totalFiles + " files");
    }

    private boolean isCancelled() {
        return progressListener != null
            && progressListener.isCancelled();
    }

    private static void ensureParentExists(File file) {
        File parent = file.getParentFile();
        if (parent != null && !parent.exists()) {
            parent.mkdirs();
        }
    }

    private static void writeTextFile(
            File file, String content) throws IOException {
        ensureParentExists(file);
        try (OutputStreamWriter writer =
                new OutputStreamWriter(
                    new FileOutputStream(file),
                    StandardCharsets.UTF_8)) {
            writer.write(content);
        }
    }

    private static void writeBigEndianInt(
            ByteArrayOutputStream output, int value) {
        output.write((value >> 24) & 0xFF);
        output.write((value >> 16) & 0xFF);
        output.write((value >> 8) & 0xFF);
        output.write(value & 0xFF);
    }

    private static final class LocalBounds {
        private final int offsetX;
        private final int offsetY;
        private final int width;
        private final int height;

        private LocalBounds(
                int offsetX,
                int offsetY,
                int width,
                int height) {
            this.offsetX = offsetX;
            this.offsetY = offsetY;
            this.width = width;
            this.height = height;
        }
    }

    private static final class ScaledRing {
        private final double[] xs;
        private final double[] ys;

        private ScaledRing(double[] xs, double[] ys) {
            this.xs = xs;
            this.ys = ys;
        }
    }

    private static final class OwnershipRaster {
        private final int width;
        private final int height;
        private final int[] owners;
        private final LocalBounds[] bounds;
        private final Path2D.Double[] paths;
        private final int[] fallbackLocalPixels;
        private int croppedFallbackMasks;

        private OwnershipRaster(
                int width,
                int height,
                int[] owners,
                LocalBounds[] bounds,
                Path2D.Double[] paths,
                int[] fallbackLocalPixels) {
            this.width = width;
            this.height = height;
            this.owners = owners;
            this.bounds = bounds;
            this.paths = paths;
            this.fallbackLocalPixels = fallbackLocalPixels;
        }
    }
}
