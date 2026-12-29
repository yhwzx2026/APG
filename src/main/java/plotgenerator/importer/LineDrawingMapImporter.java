package plotgenerator.importer;

import java.awt.geom.Point2D;
import java.awt.image.BufferedImage;
import java.awt.image.DataBufferInt;
import java.io.File;
import java.io.IOException;
import java.util.Arrays;
import java.util.BitSet;
import java.util.HashMap;
import java.util.Iterator;
import java.util.List;
import java.util.Map;

import javax.imageio.ImageIO;
import javax.imageio.ImageReadParam;
import javax.imageio.ImageReader;
import javax.imageio.stream.ImageInputStream;

import plotgenerator.core.PlotObject;

/**
 * Converts a black-line PNG into a gap-free color coverage, then delegates
 * vectorization and topology-preserving simplification to ParadoxMapImporter.
 */
public final class LineDrawingMapImporter {

    private static final int LINE = -1;
    private static final int UNVISITED = -2;
    private static final int DISTANCE_INFINITY = 1_000_000_000;
    private static final int SURFACE_BIN_SHIFT = 3;
    private static final int SURFACE_BIN_COUNT = 1 << 15;
    private static final int SURFACE_MIN_CLASS_DISTANCE_SQUARED = 70 * 70;
    private static final int SURFACE_CLUSTER_RADIUS_SQUARED = 24 * 24;
    private static final double SURFACE_MIN_CLASS_SHARE = 0.05;
    private static final int SURFACE_MIN_WATER_SCORE = 24;
    /*
     * Hand-drawn maps often use the sea color for rivers. A small binary
     * opening removes those raster-thin strokes while retaining normal sea
     * regions and lakes.
     */
    private static final int WATER_SURFACE_OPENING_RADIUS = 2;
    /*
     * Dark terrain shading is present in several hand-drawn map sources.
     * Only the interior of a genuinely thick dark patch is removed from
     * boundary ink; thin strokes and ordinary province outlines remain.
     */
    /*
     * Rasterized terrain strokes in real line-art maps are often only
     * 3-5 pixels wide. A radius of four misses those fills entirely;
     * radius two still removes a two-dimensional patch while leaving
     * ordinary one-pixel province outlines intact.
     */
    private static final int DARK_FILL_EROSION_RADIUS = 4;
    private static final int DARK_FILL_MIN_LOCAL_CONTRAST = 24;
    private static final int DARK_FILL_MAX_FLANK_LUMINANCE = 160;
    /*
     * Exported line drawings commonly use a neutral gray for province
     * outlines while terrain overlays reuse that exact gray as a fill.
     * The configured black threshold remains the lower bound; a dominant
     * neutral layer below a clearly brighter surface can extend it. The
     * thick-fill opening below then removes the two-dimensional terrain
     * areas while retaining the thin gray province network.
     */
    private static final int ADAPTIVE_LINE_MAX_LUMINANCE = 176;
    private static final int ADAPTIVE_LINE_MAX_CHROMA = 16;
    private static final int ADAPTIVE_LINE_CLUSTER_RADIUS = 2;
    private static final int ADAPTIVE_LINE_MIN_PIXEL_COUNT = 64;
    private static final double ADAPTIVE_LINE_MIN_PIXEL_SHARE = 0.0005;
    private static final int ADAPTIVE_LINE_BRIGHTER_GAP = 24;
    private static final double ADAPTIVE_LINE_MIN_BRIGHTER_SHARE = 0.02;
    /*
     * A neutral gray layer is not boundary ink merely because it is darker
     * than the paper. Keep it only when its local support looks like a
     * narrow stroke: one axis must carry the stroke and a perpendicular
     * axis must remain thin. This rejects terrain fills and their raster
     * edges without losing long horizontal, vertical, or diagonal lines.
     */
    private static final int ADAPTIVE_LINE_MAX_THICKNESS = 3;
    private static final int ADAPTIVE_LINE_MIN_SUPPORT_LENGTH = 8;
    private static final int ADAPTIVE_LINE_MAX_SUPPORT_LENGTH = 64;
    private static final int ADAPTIVE_LINE_MIN_COMPONENT_PIXELS = 8;
    private static final int[] ADAPTIVE_DIRECTION_X =
        {1, 0, 1, 1};
    private static final int[] ADAPTIVE_DIRECTION_Y =
        {0, 1, 1, -1};
    /*
     * Terrain overlays can replace black province ink with a narrow white
     * gap. Recover only bright, nearly neutral runs bounded by neutral dark
     * terrain on both sides. Broad white land corridors remain surfaces.
     */
    private static final int LIGHT_INK_MIN_LUMINANCE = 200;
    private static final int LIGHT_INK_MAX_CHROMA = 24;
    private static final int LIGHT_INK_DARK_SIDE_MAX_LUMINANCE = 160;
    private static final int LIGHT_INK_DARK_SIDE_MAX_CHROMA = 24;
    private static final int LIGHT_INK_MAX_RUN_WIDTH = 8;
    /*
     * Province borders hidden by a terrain fill are not always horizontal or
     * vertical. Recover a light stroke only when it has directional
     * continuity and dark fill on both sides; a broad light land surface does
     * not satisfy the two-sided support test.
     */
    private static final int LIGHT_INK_DIRECTIONAL_SUPPORT_LENGTH = 16;
    private static final int LIGHT_INK_DIRECTIONAL_MIN_LENGTH = 10;
    private static final int LIGHT_INK_DIRECTIONAL_MAX_GAPS = 2;
    private static final int LIGHT_INK_SIDE_SUPPORT_RADIUS = 7;
    private static final int LIGHT_INK_SIDE_SUPPORT_TANGENT_RADIUS = 1;
    private static final int[] LIGHT_INK_DIRECTION_X =
        {1, 0, 1, 1, 2, 1, 2, 1};
    private static final int[] LIGHT_INK_DIRECTION_Y =
        {0, 1, 1, -1, 1, 2, -1, -2};
    /*
     * Rasterized hand-drawn boundaries are often dotted or contain short
     * breaks. Close only gaps whose endpoints continue in the same local
     * direction. The completed pixels are flood barriers, not source ink.
     */
    /*
     * Keep this deliberately shorter than the old five-pixel bridge. On
     * hand-drawn maps a longer jump frequently connects two nearby texture
     * strokes instead of closing one dashed boundary, creating false cells.
     * Three pixels still closes the dotted/antialiased gaps covered by the
     * line-art regression suite.
     */
    private static final int LINE_GAP_MAX_EMPTY_PIXELS = 3;
    private static final int LINE_GAP_SUPPORT_RADIUS = 7;
    /*
     * A line drawing can contain long annotation strokes, hatching, or
     * parallel guide lines inside a real region. If those strokes enclose a
     * raster-thin strip, treating that strip as a province creates the
     * vertical/horizontal shards visible in the final map. These limits are
     * deliberately conservative: compact small provinces and nested islands
     * do not match this shape.
     */
    private static final int LINE_ARTIFACT_MIN_LENGTH = 24;
    private static final int LINE_ARTIFACT_MAX_BBOX_THICKNESS = 6;
    private static final int LINE_ARTIFACT_MAX_MEAN_THICKNESS = 6;
    private static final double LINE_ARTIFACT_MIN_ASPECT = 7.0;
    private static final double LINE_ARTIFACT_MIN_TARGET_CONTACT_SHARE =
        0.85;
    private static final double LINE_ARTIFACT_MIN_TARGET_AREA_RATIO = 4.0;
    private static final double LINE_ARTIFACT_CORRIDOR_MIN_SIDE_SHARE =
        0.35;
    private static final double LINE_ARTIFACT_CORRIDOR_MIN_TWO_SIDE_SHARE =
        0.90;
    private static final int[] DX4 = {1, 0, -1, 0};
    private static final int[] DY4 = {0, 1, 0, -1};
    private int blackThreshold = 96;
    private int minRegionSize = 8;
    private double simplificationTolerance = 1.0;
    private double boundarySmoothness = 0.9;
    private ProgressCallback progressCallback;

    public interface ProgressCallback {
        void onProgress(int current, int total, String message);
    }

    public Result importFile(File pngFile) throws IOException {
        if (pngFile == null || !pngFile.isFile()) {
            throw new IOException("PNG line drawing does not exist");
        }
        try (ImageInputStream input =
                ImageIO.createImageInputStream(pngFile)) {
            if (input == null) {
                throw new IOException(
                    "Unable to open PNG line drawing: "
                        + pngFile.getPath());
            }
            Iterator<ImageReader> readers =
                ImageIO.getImageReaders(input);
            if (!readers.hasNext()) {
                throw new IOException(
                    "Unable to read PNG line drawing: "
                        + pngFile.getPath());
            }

            ImageReader reader = readers.next();
            try {
                reader.setInput(input, true, true);
                int width = reader.getWidth(0);
                int height = reader.getHeight(0);
                validatePixelCount(width, height);
                BufferedImage decoded =
                    readIntoReusableImage(reader, width, height);
                return importImageInternal(decoded, true);
            } finally {
                reader.dispose();
            }
        }
    }

    private static BufferedImage readIntoReusableImage(
            ImageReader reader,
            int width,
            int height) throws IOException {
        int sourceBands = reader.getRawImageType(0) == null
            ? 0
            : reader.getRawImageType(0)
                .getSampleModel()
                .getNumBands();
        if (sourceBands == 3 || sourceBands == 4) {
            int imageType = sourceBands == 4
                ? BufferedImage.TYPE_INT_ARGB
                : BufferedImage.TYPE_INT_RGB;
            BufferedImage destination = new BufferedImage(
                width, height, imageType);
            ImageReadParam parameters =
                reader.getDefaultReadParam();
            parameters.setDestination(destination);
            return reader.read(0, parameters);
        }
        return reader.read(0);
    }

    public Result importImage(BufferedImage source) throws IOException {
        return importImageInternal(source, false);
    }

    private Result importImageInternal(
            BufferedImage source,
            boolean consumeSourceBuffer) throws IOException {
        if (source == null) {
            throw new IOException("PNG line drawing is empty");
        }
        int width = source.getWidth();
        int height = source.getHeight();
        int pixelCount = validatePixelCount(width, height);
        report(0, 100, "Detecting black boundary lines...");

        boolean reusableSource = consumeSourceBuffer
            && source.getRaster().getDataBuffer()
                instanceof DataBufferInt
            && (source.getType() == BufferedImage.TYPE_INT_RGB
                || source.getType()
                    == BufferedImage.TYPE_INT_ARGB);
        BufferedImage coverage = reusableSource
            ? source
            : new BufferedImage(
                width, height, BufferedImage.TYPE_INT_RGB);
        int[] owners = ((DataBufferInt) coverage.getRaster()
            .getDataBuffer()).getData();
        int[] sourcePixels = owners;
        boolean sourceHasAlpha;
        if (reusableSource) {
            sourceHasAlpha =
                source.getType() == BufferedImage.TYPE_INT_ARGB;
        } else {
            source.getRGB(
                0, 0, width, height,
                sourcePixels, 0, width);
            sourceHasAlpha = true;
        }
        BitSet lineMask = new BitSet(pixelCount);
        int[] surfaceHistogram = new int[SURFACE_BIN_COUNT];
        int effectiveBlackThreshold =
            detectEffectiveBlackThreshold(
                sourcePixels,
                sourceHasAlpha,
                pixelCount,
                blackThreshold);
        BitSet adaptiveLineMask =
            effectiveBlackThreshold > blackThreshold
                ? new BitSet(pixelCount)
                : null;
        int linePixels = 0;
        int adaptiveLinePixels = 0;
        for (int y = 0; y < height; y++) {
            int offset = y * width;
            for (int x = 0; x < width; x++) {
                int argb = sourcePixels[offset + x];
                if (!sourceHasAlpha) {
                    argb |= 0xFF000000;
                }
                if (isBlackLine(argb, blackThreshold)) {
                    lineMask.set(offset + x);
                    linePixels++;
                } else if (adaptiveLineMask != null
                        && isAdaptiveGrayLine(
                            argb,
                            blackThreshold,
                            effectiveBlackThreshold)) {
                    adaptiveLineMask.set(offset + x);
                    adaptiveLinePixels++;
                }
            }
        }
        int rawLinePixels = linePixels + adaptiveLinePixels;
        removeThickDarkFillPixels(
            lineMask,
            sourcePixels,
            sourceHasAlpha,
            width,
            height);
        if (adaptiveLineMask != null) {
            retainThinAdaptiveGrayInk(
                adaptiveLineMask,
                lineMask,
                width,
                height);
            removeThickDarkFillPixels(
                adaptiveLineMask,
                sourcePixels,
                sourceHasAlpha,
                width,
                height);
            lineMask.or(adaptiveLineMask);
            adaptiveLineMask = null;
        }
        int retainedDarkLinePixels = lineMask.cardinality();
        restoreLightInkInsideDarkFill(
            lineMask,
            sourcePixels,
            sourceHasAlpha,
            width,
            height);
        int darkAndLightLinePixels = lineMask.cardinality();
        linePixels = lineMask.cardinality();
        /*
         * Rebuild the surface histogram after all line-drawing-specific
         * cleanup. Pixels rejected as terrain or texture must participate
         * in surface classification; otherwise the palette detector sees a
         * distorted image and can split a large drawing surface.
         */
        surfaceHistogram = new int[SURFACE_BIN_COUNT];
        for (int index = 0; index < pixelCount; index++) {
            if (!lineMask.get(index)) {
                int argb = sourcePixels[index];
                if (!sourceHasAlpha) {
                    argb |= 0xFF000000;
                }
                surfaceHistogram[
                    surfaceBin(effectiveRgb(argb))]++;
            }
        }
        int surfacePixelDenominator = pixelCount - linePixels;
        SurfacePalette surfacePalette = detectSurfacePalette(
            surfaceHistogram, surfacePixelDenominator);
        surfaceHistogram = null;
        /*
         * Do not remove disconnected dark components here. In real
         * hand-drawn maps, province borders are frequently broken into
         * disconnected raster components, and component size/contact with
         * the water surface is not enough evidence to call them terrain
         * texture. The preceding two-dimensional dark-fill filter remains
         * active and is the only safe texture suppression step.
         */
        int terrainTexturePixels = 0;
        linePixels = lineMask.cardinality();
        if (Boolean.getBoolean(
                "plotgenerator.lineDrawing.debugArtifacts")) {
            System.out.printf(
                "[Line ink profile] configuredThreshold=%d"
                    + " effectiveThreshold=%d raw=%d"
                    + " darkRetained=%d removed=%d"
                    + " terrainRemoved=%d"
                    + " lightRestored=%d final=%d"
                    + " adaptiveRaw=%d%n",
                blackThreshold,
                effectiveBlackThreshold,
                rawLinePixels,
                retainedDarkLinePixels,
                rawLinePixels - retainedDarkLinePixels,
                terrainTexturePixels,
                darkAndLightLinePixels - retainedDarkLinePixels,
                linePixels,
                adaptiveLinePixels);
        }
        BitSet secondarySurfaceMask = null;
        if (surfacePalette != null) {
            report(
                8, 100,
                "Separating dominant drawing surfaces before flood fill...");
            secondarySurfaceMask = new BitSet(pixelCount);
            for (int y = 0; y < height; y++) {
                int offset = y * width;
                for (int x = 0; x < width; x++) {
                    int index = offset + x;
                    int argb = sourcePixels[index];
                    if (!sourceHasAlpha) {
                        argb |= 0xFF000000;
                    }
                    if (!lineMask.get(index)
                            && surfacePalette.isSecondary(
                                effectiveRgb(argb))) {
                        secondarySurfaceMask.set(index);
                    }
                }
            }
            removeNarrowWaterSurfaceStrokes(
                secondarySurfaceMask,
                lineMask,
                surfacePalette,
                pixelCount,
                width,
                height);
            linePixels = lineMask.cardinality();
        }
        writeLineDrawingDebugMasks(
            sourcePixels,
            lineMask,
            secondarySurfaceMask,
            sourceHasAlpha,
            width,
            height);
        BitSet floodBarrierMask = buildFloodBarrierMask(
            lineMask, width, height);
        writeLineDrawingBarrierDebug(
            sourcePixels,
            lineMask,
            floodBarrierMask,
            secondarySurfaceMask,
            sourceHasAlpha,
            width,
            height);
        if (secondarySurfaceMask != null) {
            secondarySurfaceMask.andNot(floodBarrierMask);
        }
        Arrays.fill(owners, UNVISITED);
        for (int index = floodBarrierMask.nextSetBit(0);
                index >= 0;
                index = floodBarrierMask.nextSetBit(index + 1)) {
            owners[index] = LINE;
        }
        if (source != coverage) {
            source.flush();
        }
        source = null;
        sourcePixels = null;
        if (linePixels == pixelCount) {
            throw new IOException(
                "The PNG contains only black lines and no enclosed regions");
        }

        report(12, 100, "Flood-filling enclosed regions...");
        IntQueue queue = new IntQueue(
            Math.min(pixelCount, 1 << 20), pixelCount);
        int[] regionSizes = new int[1024];
        boolean[] secondarySurfaceByRegion =
            secondarySurfaceMask == null
                ? null
                : new boolean[regionSizes.length];
        int regionCount = 0;
        for (int index = 0; index < pixelCount; index++) {
            if (owners[index] != UNVISITED) continue;
            if (regionCount == regionSizes.length) {
                regionSizes = Arrays.copyOf(
                    regionSizes, regionSizes.length * 2);
                if (secondarySurfaceByRegion != null) {
                    secondarySurfaceByRegion = Arrays.copyOf(
                        secondarySurfaceByRegion,
                        regionSizes.length);
                }
            }

            int size = 0;
            boolean secondarySurface =
                secondarySurfaceMask != null
                    && secondarySurfaceMask.get(index);
            if (secondarySurfaceByRegion != null) {
                secondarySurfaceByRegion[regionCount] =
                    secondarySurface;
            }
            owners[index] = regionCount;
            queue.clear();
            queue.add(index);
            while (!queue.isEmpty()) {
                int current = queue.remove();
                size++;
                int x = current % width;
                int y = current / width;
                for (int direction = 0; direction < DX4.length;
                        direction++) {
                    int nx = x + DX4[direction];
                    int ny = y + DY4[direction];
                    if (nx < 0 || nx >= width
                            || ny < 0 || ny >= height) {
                        continue;
                    }
                    int neighbor = ny * width + nx;
                    if (owners[neighbor] == UNVISITED
                            && (secondarySurfaceMask == null
                                || secondarySurfaceMask.get(neighbor)
                                    == secondarySurface)) {
                        owners[neighbor] = regionCount;
                        queue.add(neighbor);
                    }
                }
            }
            regionSizes[regionCount++] = size;
        }
        if (Boolean.getBoolean(
                "plotgenerator.lineDrawing.debugArtifacts")) {
            System.out.printf(
                "[Line flood profile] regions=%d surfacePalette=%s%n",
                regionCount,
                surfacePalette == null ? "none" : "detected");
            printLineRegionSizeProfile(
                regionSizes,
                regionCount,
                secondarySurfaceByRegion);
        }
        writeLineDrawingRegionDebug(
            owners,
            floodBarrierMask,
            secondarySurfaceByRegion,
            regionCount,
            width,
            height);

        report(30, 100, "Assigning boundary pixels by Euclidean distance...");
        assignBoundaryPixelsByEuclideanDistance(
            owners, floodBarrierMask, width, height);

        report(42, 100, "Merging tiny raster regions...");
        int mergedRegions = mergeSmallRegions(
            owners, width, height,
            Arrays.copyOf(regionSizes, regionCount),
            secondarySurfaceByRegion == null
                ? null
                : Arrays.copyOf(
                    secondarySurfaceByRegion, regionCount));

        report(47, 100, "Removing line-artifact regions...");
        LineArtifactMergeResult artifactMerge =
            mergeLineArtifactRegions(
                owners,
                lineMask,
                width,
                height,
                regionCount,
                secondarySurfaceByRegion);
        mergedRegions += artifactMerge.mergedRegions;

        report(50, 100, "Relabeling connected line-drawing regions...");
        int detectedRegions = regionCount;
        regionCount = relabelConnectedOwners(
            owners, width, height, queue);

        report(52, 100, "Building a deterministic color coverage...");
        int[] colorByRegion = buildRegionColors(owners, regionCount);
        int outputRegions = regionCount;
        int[] knownColors = new int[outputRegions];
        int knownColorCount = 0;
        for (int color : colorByRegion) {
            if (color != 0) {
                knownColors[knownColorCount++] = color;
            }
        }
        if (knownColorCount != knownColors.length) {
            knownColors = Arrays.copyOf(
                knownColors, knownColorCount);
        }
        for (int index = 0; index < pixelCount; index++) {
            owners[index] = colorByRegion[owners[index]];
        }

        report(58, 100, "Vectorizing with the shared Paradox topology core...");
        ParadoxMapImporter importer = new ParadoxMapImporter();
        importer.useImageColorsAsDefinitions(knownColors);
        importer.loadProvinceImageForInPlaceConversion(coverage);
        importer.setMinProvinceSize(1);
        importer.setColorMatchThreshold(0);
        importer.setSimplificationTolerance(simplificationTolerance);
        importer.setBoundarySmoothness(boundarySmoothness);
        importer.setHoleHandling(
            ParadoxMapImporter.HoleHandling.PRESERVE_HOLE_RINGS);
        importer.setProgressCallback((current, total, message) ->
            report(
                58 + (int) Math.round(current * 0.42),
                100,
                message));
        owners = null;
        lineMask = null;
        floodBarrierMask = null;
        secondarySurfaceMask = null;
        secondarySurfaceByRegion = null;
        queue = null;
        colorByRegion = null;
        knownColors = null;
        coverage = null;

        try {
            List<PlotObject> plots = importer.extractProvinces();
            restoreCanvasCorners(plots, width, height);
            for (PlotObject plot : plots) {
                plot.setProperty("lineDrawingImport", true);
            }
            return new Result(
                plots, width, height, detectedRegions,
                outputRegions, mergedRegions, linePixels,
                artifactMerge.artifactRegions);
        } finally {
            importer.releaseResources();
        }
    }

    private static void restoreCanvasCorners(
            List<PlotObject> plots,
            int width,
            int height) {
        Point2D.Double[] corners = {
            new Point2D.Double(0.0, 0.0),
            new Point2D.Double(width, 0.0),
            new Point2D.Double(width, height),
            new Point2D.Double(0.0, height)
        };
        List<List<Point2D.Double>> boundaries =
            new java.util.ArrayList<>(plots.size());
        boolean[] cornerPresent = new boolean[corners.length];
        for (PlotObject plot : plots) {
            List<Point2D.Double> boundary =
                plot.getBoundaryPoints();
            boundaries.add(boundary);
            for (Point2D.Double point : boundary) {
                for (int cornerIndex = 0;
                        cornerIndex < corners.length;
                        cornerIndex++) {
                    if (samePoint(point, corners[cornerIndex])) {
                        cornerPresent[cornerIndex] = true;
                    }
                }
            }
        }

        CanvasCornerCandidate[] candidates =
            new CanvasCornerCandidate[corners.length];
        for (int plotIndex = 0;
                plotIndex < boundaries.size();
                plotIndex++) {
            List<Point2D.Double> boundary =
                boundaries.get(plotIndex);
            for (int segmentIndex = 0;
                    segmentIndex < boundary.size();
                    segmentIndex++) {
                Point2D.Double current =
                    boundary.get(segmentIndex);
                Point2D.Double next = boundary.get(
                    (segmentIndex + 1) % boundary.size());
                Point2D.Double corner =
                    canvasCornerBetween(
                        current, next, width, height);
                int cornerIndex =
                    indexOfCorner(corners, corner);
                if (cornerIndex < 0
                        || cornerPresent[cornerIndex]
                        || samePoint(current, corner)
                        || samePoint(next, corner)) {
                    continue;
                }
                double score =
                    squaredDistance(current, corner)
                    + squaredDistance(next, corner);
                CanvasCornerCandidate candidate =
                    candidates[cornerIndex];
                if (candidate == null
                        || score < candidate.score) {
                    candidates[cornerIndex] =
                        new CanvasCornerCandidate(
                            plotIndex,
                            segmentIndex,
                            corner,
                            score);
                }
            }
        }

        for (int plotIndex = 0;
                plotIndex < boundaries.size();
                plotIndex++) {
            int additions = 0;
            for (CanvasCornerCandidate candidate : candidates) {
                if (candidate != null
                        && candidate.plotIndex == plotIndex) {
                    additions++;
                }
            }
            if (additions == 0) continue;

            List<Point2D.Double> boundary =
                boundaries.get(plotIndex);
            List<Point2D.Double> restored =
                new java.util.ArrayList<>(
                    boundary.size() + additions);
            for (int segmentIndex = 0;
                    segmentIndex < boundary.size();
                    segmentIndex++) {
                restored.add(boundary.get(segmentIndex));
                for (CanvasCornerCandidate candidate : candidates) {
                    if (candidate != null
                            && candidate.plotIndex == plotIndex
                            && candidate.segmentIndex
                                == segmentIndex) {
                        restored.add(candidate.corner);
                    }
                }
            }
            plots.get(plotIndex).setBoundaryPoints(restored);
        }
    }

    private static int indexOfCorner(
            Point2D.Double[] corners,
            Point2D.Double corner) {
        if (corner == null) return -1;
        for (int index = 0; index < corners.length; index++) {
            if (samePoint(corners[index], corner)) {
                return index;
            }
        }
        return -1;
    }

    private static double squaredDistance(
            Point2D.Double first,
            Point2D.Double second) {
        double dx = first.x - second.x;
        double dy = first.y - second.y;
        return dx * dx + dy * dy;
    }

    private static Point2D.Double canvasCornerBetween(
            Point2D.Double first,
            Point2D.Double second,
            int width,
            int height) {
        boolean firstLeft = onCoordinate(first.x, 0.0);
        boolean firstRight = onCoordinate(first.x, width);
        boolean firstTop = onCoordinate(first.y, 0.0);
        boolean firstBottom = onCoordinate(first.y, height);
        boolean secondLeft = onCoordinate(second.x, 0.0);
        boolean secondRight = onCoordinate(second.x, width);
        boolean secondTop = onCoordinate(second.y, 0.0);
        boolean secondBottom = onCoordinate(second.y, height);
        if ((firstTop && secondRight)
                || (firstRight && secondTop)) {
            return new Point2D.Double(width, 0.0);
        }
        if ((firstRight && secondBottom)
                || (firstBottom && secondRight)) {
            return new Point2D.Double(width, height);
        }
        if ((firstBottom && secondLeft)
                || (firstLeft && secondBottom)) {
            return new Point2D.Double(0.0, height);
        }
        if ((firstLeft && secondTop)
                || (firstTop && secondLeft)) {
            return new Point2D.Double(0.0, 0.0);
        }
        return null;
    }

    private static void writeLineDrawingDebugMasks(
            int[] sourcePixels,
            BitSet lineMask,
            BitSet secondarySurfaceMask,
            boolean sourceHasAlpha,
            int width,
            int height) {
        if (!Boolean.getBoolean(
                "plotgenerator.lineDrawing.debugMasks")) {
            return;
        }
        BufferedImage image = new BufferedImage(
            width, height, BufferedImage.TYPE_INT_RGB);
        int[] pixels = ((DataBufferInt) image.getRaster()
            .getDataBuffer()).getData();
        for (int index = 0; index < pixels.length; index++) {
            if (lineMask.get(index)) {
                pixels[index] = 0x000000;
            } else if (secondarySurfaceMask != null
                    && secondarySurfaceMask.get(index)) {
                pixels[index] = 0x306FC0;
            } else {
                int argb = sourcePixels[index];
                if (!sourceHasAlpha) argb |= 0xFF000000;
                int rgb = effectiveRgb(argb);
                int luminance = luminance(argb, true);
                pixels[index] = luminance >= 220
                    ? 0xFFFFFF
                    : rgb;
            }
        }
        try {
            ImageIO.write(
                image,
                "png",
                new File("lineDrawing-debug-mask.png"));
        } catch (IOException exception) {
            System.err.println(
                "[Line mask debug] unable to write mask: "
                    + exception.getMessage());
        }
    }

    private static void writeLineDrawingBarrierDebug(
            int[] sourcePixels,
            BitSet lineMask,
            BitSet floodBarrierMask,
            BitSet secondarySurfaceMask,
            boolean sourceHasAlpha,
            int width,
            int height) {
        if (!Boolean.getBoolean(
                "plotgenerator.lineDrawing.debugStages")) {
            return;
        }
        BufferedImage image = new BufferedImage(
            width, height, BufferedImage.TYPE_INT_RGB);
        int[] pixels = ((DataBufferInt) image.getRaster()
            .getDataBuffer()).getData();
        for (int index = 0; index < pixels.length; index++) {
            boolean sourceInk = lineMask.get(index);
            boolean barrierInk = floodBarrierMask.get(index);
            if (barrierInk && !sourceInk) {
                pixels[index] = 0xE53935;
            } else if (sourceInk) {
                pixels[index] = 0x101010;
            } else if (secondarySurfaceMask != null
                    && secondarySurfaceMask.get(index)) {
                pixels[index] = 0x3474C4;
            } else {
                int argb = sourcePixels[index];
                if (!sourceHasAlpha) argb |= 0xFF000000;
                pixels[index] = effectiveRgb(argb);
            }
        }
        writeDebugImage(image, "lineDrawing-debug-barrier.png");
    }

    private static void writeLineDrawingRegionDebug(
            int[] owners,
            BitSet floodBarrierMask,
            boolean[] secondarySurfaceByRegion,
            int regionCount,
            int width,
            int height) {
        if (!Boolean.getBoolean(
                "plotgenerator.lineDrawing.debugStages")) {
            return;
        }
        BufferedImage image = new BufferedImage(
            width, height, BufferedImage.TYPE_INT_RGB);
        int[] pixels = ((DataBufferInt) image.getRaster()
            .getDataBuffer()).getData();
        int[] sizes = new int[regionCount];
        for (int owner : owners) {
            if (owner >= 0 && owner < regionCount) {
                sizes[owner]++;
            }
        }
        int[] order = new int[Math.min(regionCount, 16)];
        Arrays.fill(order, -1);
        for (int region = 0; region < regionCount; region++) {
            for (int slot = 0; slot < order.length; slot++) {
                int current = order[slot];
                if (current >= 0 && sizes[current] >= sizes[region]) {
                    continue;
                }
                for (int move = order.length - 1;
                        move > slot;
                        move--) {
                    order[move] = order[move - 1];
                }
                order[slot] = region;
                break;
            }
        }
        System.out.print("[Line stage regions] largest=");
        for (int region : order) {
            if (region < 0) continue;
            System.out.print(" " + region + ":" + sizes[region]);
        }
        System.out.println();
        for (int index = 0; index < pixels.length; index++) {
            int owner = owners[index];
            if (floodBarrierMask.get(index)) {
                pixels[index] = 0x101010;
            } else if (owner >= 0 && owner < regionCount) {
                int color = generatedColor(owner);
                if (secondarySurfaceByRegion != null
                        && secondarySurfaceByRegion[owner]) {
                    color = blendDebugColors(color, 0x3474C4);
                }
                pixels[index] = color;
            } else {
                pixels[index] = 0xFFFFFF;
            }
        }
        writeDebugImage(image, "lineDrawing-debug-regions.png");
    }

    private static int blendDebugColors(int first, int second) {
        int red = (((first >>> 16) & 0xFF)
            + ((second >>> 16) & 0xFF)) >>> 1;
        int green = (((first >>> 8) & 0xFF)
            + ((second >>> 8) & 0xFF)) >>> 1;
        int blue = ((first & 0xFF) + (second & 0xFF)) >>> 1;
        return (red << 16) | (green << 8) | blue;
    }

    private static void writeDebugImage(
            BufferedImage image,
            String fileName) {
        try {
            ImageIO.write(image, "png", new File(fileName));
        } catch (IOException exception) {
            System.err.println(
                "[Line stage debug] unable to write "
                    + fileName + ": " + exception.getMessage());
        }
    }

    private static boolean onCoordinate(
            double actual, double expected) {
        return Math.abs(actual - expected) <= 1.0e-7;
    }

    private static boolean samePoint(
            Point2D.Double first,
            Point2D.Double second) {
        return onCoordinate(first.x, second.x)
            && onCoordinate(first.y, second.y);
    }

    private static final class CanvasCornerCandidate {
        private final int plotIndex;
        private final int segmentIndex;
        private final Point2D.Double corner;
        private final double score;

        private CanvasCornerCandidate(
                int plotIndex,
                int segmentIndex,
                Point2D.Double corner,
                double score) {
            this.plotIndex = plotIndex;
            this.segmentIndex = segmentIndex;
            this.corner = corner;
            this.score = score;
        }
    }

    private static void assignBoundaryPixelsByEuclideanDistance(
            int[] owners,
            BitSet lineMask,
            int width,
            int height) {
        int maximumDimension = Math.max(width, height);
        int[] input = new int[maximumDimension];
        int[] output = new int[maximumDimension];
        int[] nearest = new int[maximumDimension];
        int[] envelope = new int[maximumDimension];
        double[] intersections =
            new double[maximumDimension + 1];

        for (int x = 0; x < width; x++) {
            for (int y = 0; y < height; y++) {
                int index = y * width + x;
                input[y] = lineMask.get(index)
                    ? DISTANCE_INFINITY
                    : 0;
            }
            squaredDistanceTransform(
                input, height, output, nearest,
                envelope, intersections);
            for (int y = 0; y < height; y++) {
                int index = y * width + x;
                if (lineMask.get(index)) {
                    int sourceY = nearest[y];
                    owners[index] =
                        sourceY < 0
                            ? -1
                            : encodeVerticalSource(sourceY);
                }
            }
        }

        for (int y = 0; y < height; y++) {
            int offset = y * width;
            for (int x = 0; x < width; x++) {
                int index = offset + x;
                if (!lineMask.get(index)) {
                    input[x] = 0;
                    continue;
                }
                int sourceY =
                    decodeVerticalSource(owners[index]);
                if (sourceY < 0) {
                    input[x] = DISTANCE_INFINITY;
                    continue;
                }
                long delta = (long) y - sourceY;
                long distance = delta * delta;
                input[x] =
                    distance >= DISTANCE_INFINITY
                        ? DISTANCE_INFINITY
                        : (int) distance;
            }
            squaredDistanceTransform(
                input, width, output, nearest,
                envelope, intersections);
            /*
             * Resolve every source owner before overwriting this row. A
             * horizontal nearest source may itself be a line pixel whose
             * encoded vertical source is still needed by a later pixel.
             */
            for (int x = 0; x < width; x++) {
                int sourceX = nearest[x];
                if (sourceX < 0) {
                    output[x] = 0;
                    continue;
                }
                int sourceIndex = offset + sourceX;
                int owner;
                if (lineMask.get(sourceIndex)) {
                    int sourceY =
                        decodeVerticalSource(owners[sourceIndex]);
                    owner = sourceY < 0
                        ? -1
                        : owners[sourceY * width + sourceX];
                } else {
                    owner = owners[sourceIndex];
                }
                output[x] = owner >= 0 ? owner : 0;
            }
            for (int x = 0; x < width; x++) {
                int index = offset + x;
                if (lineMask.get(index)) {
                    owners[index] = output[x];
                }
            }
        }
    }

    private static BitSet buildFloodBarrierMask(
            BitSet lineMask,
            int width,
            int height) {
        BitSet floodBarrier = (BitSet) lineMask.clone();
        if (LINE_GAP_MAX_EMPTY_PIXELS <= 0 || lineMask.isEmpty()) {
            return floodBarrier;
        }

        int maximumEndpointDelta = LINE_GAP_MAX_EMPTY_PIXELS + 1;
        BitSet additions = new BitSet(width * height);
        for (int first = lineMask.nextSetBit(0);
                first >= 0;
                first = lineMask.nextSetBit(first + 1)) {
            int firstX = first % width;
            int firstY = first / width;
            if (countImmediateInkNeighbors(
                    lineMask, firstX, firstY, width, height) > 4) {
                continue;
            }
            int bestSecond = -1;
            int bestScore = Integer.MIN_VALUE;
            for (int dy = -maximumEndpointDelta;
                    dy <= maximumEndpointDelta;
                    dy++) {
                for (int dx = -maximumEndpointDelta;
                        dx <= maximumEndpointDelta;
                        dx++) {
                    int distance =
                        Math.max(Math.abs(dx), Math.abs(dy));
                    if (distance < 2
                            || distance > maximumEndpointDelta) {
                        continue;
                    }
                    int secondX = firstX + dx;
                    int secondY = firstY + dy;
                    if (secondX < 0 || secondX >= width
                            || secondY < 0 || secondY >= height) {
                        continue;
                    }
                    int second = secondY * width + secondX;
                    if (!lineMask.get(second)
                            || countImmediateInkNeighbors(
                                lineMask,
                                secondX,
                                secondY,
                                width,
                                height) > 4
                            || !segmentInteriorIsClear(
                                lineMask,
                                firstX,
                                firstY,
                                secondX,
                                secondY,
                                width)) {
                        continue;
                    }

                    boolean firstContinues =
                        hasDirectionalInkSupport(
                            lineMask,
                            firstX,
                            firstY,
                            -dx,
                            -dy,
                            width,
                            height);
                    boolean secondContinues =
                        hasDirectionalInkSupport(
                            lineMask,
                            secondX,
                            secondY,
                            dx,
                            dy,
                            width,
                            height);
                    boolean firstAnchoredAtEdge =
                        directionLeavesCanvas(
                            firstX,
                            firstY,
                            -dx,
                            -dy,
                            width,
                            height);
                    boolean secondAnchoredAtEdge =
                        directionLeavesCanvas(
                            secondX,
                            secondY,
                            dx,
                            dy,
                            width,
                            height);
                    boolean transverseAtFirst =
                        hasTransverseInkSupport(
                            lineMask,
                            firstX,
                            firstY,
                            dx,
                            dy,
                            width,
                            height);
                    boolean transverseAtSecond =
                        hasTransverseInkSupport(
                            lineMask,
                            secondX,
                            secondY,
                            dx,
                            dy,
                            width,
                            height);
                    boolean firstImmediateContinuation =
                        firstContinues
                            && hasImmediateDirectionalInkSupport(
                                lineMask,
                                firstX,
                                firstY,
                                -dx,
                                -dy,
                                width,
                                height);
                    boolean secondImmediateContinuation =
                        secondContinues
                            && hasImmediateDirectionalInkSupport(
                                lineMask,
                                secondX,
                                secondY,
                                dx,
                                dy,
                                width,
                                height);
                    boolean firstImmediateTransverse =
                        transverseAtFirst
                            && hasImmediateTransverseInkSupport(
                                lineMask,
                                firstX,
                                firstY,
                                dx,
                                dy,
                                width,
                                height);
                    boolean secondImmediateTransverse =
                        transverseAtSecond
                            && hasImmediateTransverseInkSupport(
                                lineMask,
                                secondX,
                                secondY,
                                dx,
                                dy,
                                width,
                                height);
                    boolean validContinuation =
                        firstImmediateContinuation
                            && secondImmediateContinuation;
                    boolean validFirstEdgeContinuation =
                        firstAnchoredAtEdge
                            && secondImmediateContinuation;
                    boolean validSecondEdgeContinuation =
                        secondAnchoredAtEdge
                            && firstImmediateContinuation;
                    boolean validFirstToSecondJunction =
                        firstImmediateContinuation
                            && secondImmediateTransverse;
                    boolean validSecondToFirstJunction =
                        secondImmediateContinuation
                            && firstImmediateTransverse;
                    if (!validContinuation
                            && !validFirstEdgeContinuation
                            && !validSecondEdgeContinuation
                            && !validFirstToSecondJunction
                            && !validSecondToFirstJunction) {
                        continue;
                    }

                    /*
                     * A source pixel can be close to several unrelated
                     * strokes in a dense hand-drawn texture. Prefer the
                     * candidate that has two-sided continuation; T-junction
                     * candidates remain valid but rank below a straight
                     * continuation. Restricting each pixel to one best
                     * candidate prevents the old all-pairs loop from
                     * welding every nearby stroke into a false enclosure.
                     */
                    int score = 0;
                    if (validContinuation) {
                        score += 100;
                    } else {
                        score += 40;
                    }
                    if (firstImmediateTransverse
                            || secondImmediateTransverse) {
                        score -= 8;
                    }
                    if (firstAnchoredAtEdge || secondAnchoredAtEdge) {
                        score -= 4;
                    }
                    score -= dx * dx + dy * dy;
                    if (score > bestScore) {
                        bestScore = score;
                        bestSecond = second;
                    }
                }
            }
            if (bestSecond >= 0) {
                if (Boolean.getBoolean(
                        "plotgenerator.lineDrawing.debugArtifacts")
                        && width * height <= 50_000
                        && bestScore < 80) {
                    System.out.printf(
                        "[Line gap candidate] first=(%d,%d)"
                            + " second=(%d,%d) score=%d%n",
                        firstX,
                        firstY,
                        bestSecond % width,
                        bestSecond / width,
                        bestScore);
                }
                addSegmentGapPixels(
                    additions,
                    lineMask,
                    firstX,
                    firstY,
                    bestSecond % width,
                    bestSecond / width,
                    width);
            }
        }
        floodBarrier.or(additions);
        extendSupportedInkToCanvasEdges(
            floodBarrier, lineMask, width, height);
        if (Boolean.getBoolean(
                "plotgenerator.lineDrawing.debugArtifacts")) {
            System.out.printf(
                "[Line gap profile] bridged=%d maxGap=%d%n",
                additions.cardinality(),
                LINE_GAP_MAX_EMPTY_PIXELS);
            if (width * height <= 50_000
                    && additions.cardinality() <= 64) {
                for (int index = additions.nextSetBit(0);
                        index >= 0;
                        index = additions.nextSetBit(index + 1)) {
                    System.out.printf(
                        "[Line gap pixel] x=%d y=%d%n",
                        index % width,
                        index / width);
                }
            }
        }
        return floodBarrier;
    }

    private static int countImmediateInkNeighbors(
            BitSet lineMask,
            int x,
            int y,
            int width,
            int height) {
        int count = 0;
        for (int dy = -1; dy <= 1; dy++) {
            for (int dx = -1; dx <= 1; dx++) {
                if (dx == 0 && dy == 0) continue;
                int nx = x + dx;
                int ny = y + dy;
                if (nx >= 0 && nx < width
                        && ny >= 0 && ny < height
                        && lineMask.get(ny * width + nx)) {
                    count++;
                }
            }
        }
        return count;
    }

    /*
     * The broad directional search above is useful for antialiased and
     * slightly irregular strokes, but it can also see an unrelated texture
     * line several pixels away. Require ink in the first two raster steps
     * along the candidate continuation, allowing one pixel of stroke width.
     */
    private static boolean hasImmediateDirectionalInkSupport(
            BitSet lineMask,
            int x,
            int y,
            int directionX,
            int directionY,
            int width,
            int height) {
        int stepX = Integer.signum(directionX);
        int stepY = Integer.signum(directionY);
        if (stepX == 0 && stepY == 0) {
            return false;
        }
        int lateralX = -stepY;
        int lateralY = stepX;
        for (int distance = 1; distance <= 2; distance++) {
            int centerX = x + stepX * distance;
            int centerY = y + stepY * distance;
            if (isInkPixel(
                    lineMask, centerX, centerY, width, height)) {
                return true;
            }
            int lateralHits = 0;
            for (int lateral = -1; lateral <= 1; lateral++) {
                if (lateral == 0) {
                    continue;
                }
                int supportX = centerX + lateralX * lateral;
                int supportY = centerY + lateralY * lateral;
                if (isInkPixel(
                        lineMask, supportX, supportY, width, height)) {
                    lateralHits++;
                }
            }
            if (lateralHits >= 2) {
                return true;
            }
        }
        return false;
    }

    private static boolean hasImmediateTransverseInkSupport(
            BitSet lineMask,
            int x,
            int y,
            int directionX,
            int directionY,
            int width,
            int height) {
        int stepX = Integer.signum(directionX);
        int stepY = Integer.signum(directionY);
        if (stepX == 0 && stepY == 0) {
            return false;
        }
        int transverseX = -stepY;
        int transverseY = stepX;
        int alongX = stepX;
        int alongY = stepY;
        for (int distance = 1; distance <= 2; distance++) {
            int centerX = x + transverseX * distance;
            int centerY = y + transverseY * distance;
            if (isInkPixel(
                    lineMask, centerX, centerY, width, height)) {
                return true;
            }
            int alongHits = 0;
            for (int along = -1; along <= 1; along++) {
                if (along == 0) {
                    continue;
                }
                int supportX = centerX + alongX * along;
                int supportY = centerY + alongY * along;
                if (isInkPixel(
                        lineMask, supportX, supportY, width, height)) {
                    alongHits++;
                }
            }
            if (alongHits >= 2) {
                return true;
            }
        }
        return false;
    }

    private static boolean isInkPixel(
            BitSet lineMask,
            int x,
            int y,
            int width,
            int height) {
        return x >= 0
            && x < width
            && y >= 0
            && y < height
            && lineMask.get(y * width + x);
    }

    private static void extendSupportedInkToCanvasEdges(
            BitSet floodBarrier,
            BitSet lineMask,
            int width,
            int height) {
        int maximumDistance = LINE_GAP_MAX_EMPTY_PIXELS;
        for (int x = 0; x < width; x++) {
            extendInkToEdge(
                floodBarrier, lineMask,
                x, 0, 0, 1, width, height, maximumDistance);
            extendInkToEdge(
                floodBarrier, lineMask,
                x, height - 1, 0, -1,
                width, height, maximumDistance);
        }
        for (int y = 0; y < height; y++) {
            extendInkToEdge(
                floodBarrier, lineMask,
                0, y, 1, 0, width, height, maximumDistance);
            extendInkToEdge(
                floodBarrier, lineMask,
                width - 1, y, -1, 0,
                width, height, maximumDistance);
        }
    }

    private static void extendInkToEdge(
            BitSet floodBarrier,
            BitSet lineMask,
            int edgeX,
            int edgeY,
            int inwardX,
            int inwardY,
            int width,
            int height,
            int maximumDistance) {
        int endpointX = edgeX;
        int endpointY = edgeY;
        int endpointDistance = -1;
        for (int distance = 0;
                distance <= maximumDistance;
                distance++) {
            int x = edgeX + inwardX * distance;
            int y = edgeY + inwardY * distance;
            if (lineMask.get(y * width + x)) {
                endpointX = x;
                endpointY = y;
                endpointDistance = distance;
                break;
            }
        }
        if (endpointDistance <= 0
                || countImmediateInkNeighbors(
                    lineMask,
                    endpointX,
                    endpointY,
                    width,
                    height) > 4
                || !hasDirectionalInkSupport(
                    lineMask,
                    endpointX,
                    endpointY,
                    inwardX,
                    inwardY,
                    width,
                    height)
                || !hasConsecutiveDirectionalInkSupport(
                    lineMask,
                    endpointX,
                    endpointY,
                    inwardX,
                    inwardY,
                    width,
                    height)) {
            return;
        }
        for (int distance = 0;
                distance < endpointDistance;
                distance++) {
            int x = edgeX + inwardX * distance;
            int y = edgeY + inwardY * distance;
            floodBarrier.set(y * width + x);
        }
    }

    private static boolean hasConsecutiveDirectionalInkSupport(
            BitSet lineMask,
            int x,
            int y,
            int directionX,
            int directionY,
            int width,
            int height) {
        int supportedPixels = 0;
        int toleratedGaps = 0;
        for (int distance = 1;
                distance <= LINE_GAP_SUPPORT_RADIUS;
                distance++) {
            int nx = x + directionX * distance;
            int ny = y + directionY * distance;
            if (nx < 0 || nx >= width || ny < 0 || ny >= height) {
                break;
            }
            if (lineMask.get(ny * width + nx)) {
                supportedPixels++;
                toleratedGaps = 0;
            } else if (++toleratedGaps > 1) {
                break;
            }
        }
        return supportedPixels >= 2;
    }

    private static boolean segmentInteriorIsClear(
            BitSet lineMask,
            int firstX,
            int firstY,
            int secondX,
            int secondY,
            int width) {
        int dx = secondX - firstX;
        int dy = secondY - firstY;
        int steps = Math.max(Math.abs(dx), Math.abs(dy));
        for (int step = 1; step < steps; step++) {
            int x = firstX + (int) Math.round(
                dx * (step / (double) steps));
            int y = firstY + (int) Math.round(
                dy * (step / (double) steps));
            if (lineMask.get(y * width + x)) {
                return false;
            }
        }
        return true;
    }

    private static void addSegmentGapPixels(
            BitSet additions,
            BitSet lineMask,
            int firstX,
            int firstY,
            int secondX,
            int secondY,
            int width) {
        int dx = secondX - firstX;
        int dy = secondY - firstY;
        int steps = Math.max(Math.abs(dx), Math.abs(dy));
        for (int step = 1; step < steps; step++) {
            int x = firstX + (int) Math.round(
                dx * (step / (double) steps));
            int y = firstY + (int) Math.round(
                dy * (step / (double) steps));
            int index = y * width + x;
            if (!lineMask.get(index)) {
                additions.set(index);
            }
        }
    }

    private static boolean hasDirectionalInkSupport(
            BitSet lineMask,
            int x,
            int y,
            int directionX,
            int directionY,
            int width,
            int height) {
        long directionLengthSquared =
            (long) directionX * directionX
                + (long) directionY * directionY;
        int minX = Math.max(0, x - LINE_GAP_SUPPORT_RADIUS);
        int maxX = Math.min(width - 1, x + LINE_GAP_SUPPORT_RADIUS);
        int minY = Math.max(0, y - LINE_GAP_SUPPORT_RADIUS);
        int maxY = Math.min(height - 1, y + LINE_GAP_SUPPORT_RADIUS);
        long maximumProjectionSquared =
            (long) LINE_GAP_SUPPORT_RADIUS
                * LINE_GAP_SUPPORT_RADIUS
                * directionLengthSquared;
        for (int supportY = minY; supportY <= maxY; supportY++) {
            int offset = supportY * width;
            int localY = supportY - y;
            for (int supportX = minX;
                    supportX <= maxX;
                    supportX++) {
                if (!lineMask.get(offset + supportX)) continue;
                int localX = supportX - x;
                long projection =
                    (long) localX * directionX
                        + (long) localY * directionY;
                if (projection <= 0
                        || projection * projection
                            < directionLengthSquared
                        || projection * projection
                            > maximumProjectionSquared) {
                    continue;
                }
                long cross =
                    (long) localX * directionY
                        - (long) localY * directionX;
                if (cross * cross <= directionLengthSquared
                        && 4L * cross * cross
                            <= projection * projection) {
                    return true;
                }
            }
        }
        return false;
    }

    private static boolean directionLeavesCanvas(
            int x,
            int y,
            int directionX,
            int directionY,
            int width,
            int height) {
        return x + Integer.signum(directionX) < 0
            || x + Integer.signum(directionX) >= width
            || y + Integer.signum(directionY) < 0
            || y + Integer.signum(directionY) >= height;
    }

    private static boolean hasTransverseInkSupport(
            BitSet lineMask,
            int x,
            int y,
            int directionX,
            int directionY,
            int width,
            int height) {
        long directionLengthSquared =
            (long) directionX * directionX
                + (long) directionY * directionY;
        int minX = Math.max(0, x - LINE_GAP_SUPPORT_RADIUS);
        int maxX = Math.min(width - 1, x + LINE_GAP_SUPPORT_RADIUS);
        int minY = Math.max(0, y - LINE_GAP_SUPPORT_RADIUS);
        int maxY = Math.min(height - 1, y + LINE_GAP_SUPPORT_RADIUS);
        for (int supportY = minY; supportY <= maxY; supportY++) {
            int offset = supportY * width;
            int localY = supportY - y;
            for (int supportX = minX;
                    supportX <= maxX;
                    supportX++) {
                if (!lineMask.get(offset + supportX)) continue;
                int localX = supportX - x;
                int distanceSquared =
                    localX * localX + localY * localY;
                if (distanceSquared < 9
                        || distanceSquared
                            > LINE_GAP_SUPPORT_RADIUS
                                * LINE_GAP_SUPPORT_RADIUS) {
                    continue;
                }
                long projection =
                    (long) localX * directionX
                        + (long) localY * directionY;
                long cross =
                    (long) localX * directionY
                        - (long) localY * directionX;
                if (cross * cross
                            >= 9L * directionLengthSquared
                        && Math.abs(cross)
                            > Math.abs(projection)) {
                    return true;
                }
            }
        }
        return false;
    }

    private static int encodeVerticalSource(int sourceY) {
        return -sourceY - 3;
    }

    private static int decodeVerticalSource(int encoded) {
        return encoded <= -3
            ? -encoded - 3
            : -1;
    }

    private static void removeThickDarkFillPixels(
            BitSet lineMask,
            int[] sourcePixels,
            boolean sourceHasAlpha,
            int width,
            int height) {
        if (DARK_FILL_EROSION_RADIUS <= 0
                || lineMask.isEmpty()) {
            return;
        }
        int pixelCount = width * height;
        BitSet horizontalEroded = new BitSet(pixelCount);
        BitSet eroded = new BitSet(pixelCount);
        filterRows(
            lineMask,
            horizontalEroded,
            width,
            height,
            DARK_FILL_EROSION_RADIUS,
            true);
        filterColumns(
            horizontalEroded,
            eroded,
            width,
            height,
            DARK_FILL_EROSION_RADIUS,
            true);
        horizontalEroded.clear();
        filterRows(
            eroded,
            horizontalEroded,
            width,
            height,
            DARK_FILL_EROSION_RADIUS,
            false);
        eroded.clear();
        filterColumns(
            horizontalEroded,
            eroded,
            width,
            height,
            DARK_FILL_EROSION_RADIUS,
            false);
        retainLocallyContrastingInk(
            eroded,
            sourcePixels,
            sourceHasAlpha,
            width,
            height);
        lineMask.andNot(eroded);
    }

    private static void restoreLightInkInsideDarkFill(
            BitSet lineMask,
            int[] sourcePixels,
            boolean sourceHasAlpha,
            int width,
            int height) {
        int pixelCount = width * height;
        BitSet darkFill = new BitSet(pixelCount);
        for (int index = 0; index < pixelCount; index++) {
            if (!lineMask.get(index)
                    && isNeutralDarkFill(
                        sourcePixels[index], sourceHasAlpha)) {
                darkFill.set(index);
            }
        }
        if (darkFill.isEmpty()) return;

        BitSet originalDarkFill = (BitSet) darkFill.clone();

        BitSet scratch = new BitSet(pixelCount);
        BitSet restored = new BitSet(pixelCount);

        /*
         * Opening removes thin black/gray strokes, leaving only surfaces
         * with a real two-dimensional interior.
         */
        filterRows(
            darkFill,
            scratch,
            width,
            height,
            DARK_FILL_EROSION_RADIUS,
            true);
        filterColumns(
            scratch,
            restored,
            width,
            height,
            DARK_FILL_EROSION_RADIUS,
            true);
        scratch.clear();
        filterRows(
            restored,
            scratch,
            width,
            height,
            DARK_FILL_EROSION_RADIUS,
            false);
        restored.clear();
        filterColumns(
            scratch,
            restored,
            width,
            height,
            DARK_FILL_EROSION_RADIUS,
            false);

        /*
         * Closing the confirmed fill spans narrow white cuts in every
         * orientation. Intersecting with the original bright pixels keeps
         * only the hidden light boundary ink, never the dark fill itself.
         */
        scratch.clear();
        filterRows(
            restored,
            scratch,
            width,
            height,
            DARK_FILL_EROSION_RADIUS,
            false);
        darkFill.clear();
        filterColumns(
            scratch,
            darkFill,
            width,
            height,
            DARK_FILL_EROSION_RADIUS,
            false);
        scratch.clear();
        filterRows(
            darkFill,
            scratch,
            width,
            height,
            DARK_FILL_EROSION_RADIUS,
            true);
        restored.clear();
        filterColumns(
            scratch,
            restored,
            width,
            height,
            DARK_FILL_EROSION_RADIUS,
            true);
        scratch.clear();
        markThinLightInkRuns(
            scratch,
            sourcePixels,
            sourceHasAlpha,
            width,
            height);
        markDirectionalLightInkRuns(
            scratch,
            sourcePixels,
            sourceHasAlpha,
            restored,
            originalDarkFill,
            width,
            height);
        restored.and(scratch);
        removeCompactLightInkCandidates(restored, width, height);
        lineMask.or(restored);
    }

    private static void markDirectionalLightInkRuns(
            BitSet thinLightInk,
            int[] sourcePixels,
            boolean sourceHasAlpha,
            BitSet confirmedDarkFill,
            BitSet originalDarkFill,
            int width,
            int height) {
        int pixelCount = width * height;
        BitSet lightCandidates = new BitSet(pixelCount);
        for (int index = 0; index < pixelCount; index++) {
            if (isLightInkCandidate(
                    sourcePixels[index], sourceHasAlpha)) {
                lightCandidates.set(index);
            }
        }

        for (int index = lightCandidates.nextSetBit(0);
                index >= 0;
                index = lightCandidates.nextSetBit(index + 1)) {
            int x = index % width;
            int y = index / width;
            for (int direction = 0;
                    direction < LIGHT_INK_DIRECTION_X.length;
                    direction++) {
                int tangentX = LIGHT_INK_DIRECTION_X[direction];
                int tangentY = LIGHT_INK_DIRECTION_Y[direction];
                int normalX = -tangentY;
                int normalY = tangentX;
                if (directionalLightSupportLength(
                        lightCandidates,
                        x,
                        y,
                        tangentX,
                        tangentY,
                        width,
                        height)
                        < LIGHT_INK_DIRECTIONAL_MIN_LENGTH) {
                    continue;
                }
                if (!hasDarkFillOnBothSides(
                        confirmedDarkFill,
                        originalDarkFill,
                        x,
                        y,
                        normalX,
                        normalY,
                        tangentX,
                        tangentY,
                        width,
                        height)) {
                    continue;
                }
                thinLightInk.set(index);
                break;
            }
        }
    }

    private static int directionalLightSupportLength(
            BitSet lightCandidates,
            int x,
            int y,
            int directionX,
            int directionY,
            int width,
            int height) {
        int length = 1;
        for (int sign = -1; sign <= 1; sign += 2) {
            int gaps = 0;
            for (int distance = 1;
                    distance <= LIGHT_INK_DIRECTIONAL_SUPPORT_LENGTH;
                    distance++) {
                int nx = x + sign * directionX * distance;
                int ny = y + sign * directionY * distance;
                if (nx < 0 || nx >= width
                        || ny < 0 || ny >= height) {
                    break;
                }
                if (lightCandidates.get(ny * width + nx)) {
                    length++;
                    gaps = 0;
                } else if (++gaps > LIGHT_INK_DIRECTIONAL_MAX_GAPS) {
                    break;
                }
            }
        }
        return length;
    }

    private static boolean hasDarkFillOnBothSides(
            BitSet confirmedDarkFill,
            BitSet originalDarkFill,
            int x,
            int y,
            int normalX,
            int normalY,
            int tangentX,
            int tangentY,
            int width,
            int height) {
        boolean firstSide = false;
        boolean secondSide = false;
        for (int distance = 1;
                distance <= LIGHT_INK_SIDE_SUPPORT_RADIUS;
                distance++) {
            for (int tangentOffset =
                    -LIGHT_INK_SIDE_SUPPORT_TANGENT_RADIUS;
                    tangentOffset <= LIGHT_INK_SIDE_SUPPORT_TANGENT_RADIUS;
                    tangentOffset++) {
                int firstX = x - normalX * distance
                    + tangentX * tangentOffset;
                int firstY = y - normalY * distance
                    + tangentY * tangentOffset;
                int secondX = x + normalX * distance
                    + tangentX * tangentOffset;
                int secondY = y + normalY * distance
                    + tangentY * tangentOffset;
                if (!firstSide
                        && isDarkFillSupport(
                            confirmedDarkFill,
                            originalDarkFill,
                            firstX,
                            firstY,
                            width,
                            height)) {
                    firstSide = true;
                }
                if (!secondSide
                        && isDarkFillSupport(
                            confirmedDarkFill,
                            originalDarkFill,
                            secondX,
                            secondY,
                            width,
                            height)) {
                    secondSide = true;
                }
                if (firstSide && secondSide) return true;
            }
        }
        return false;
    }

    private static boolean isDarkFillSupport(
            BitSet confirmedDarkFill,
            BitSet originalDarkFill,
            int x,
            int y,
            int width,
            int height) {
        if (x < 0 || x >= width || y < 0 || y >= height) {
            return false;
        }
        int index = y * width + x;
        return originalDarkFill.get(index)
            || confirmedDarkFill.get(index);
    }

    private static void markThinLightInkRuns(
            BitSet thinLightInk,
            int[] sourcePixels,
            boolean sourceHasAlpha,
            int width,
            int height) {
        for (int y = 0; y < height; y++) {
            int offset = y * width;
            int x = 0;
            while (x < width) {
                if (!isLightInkCandidate(
                        sourcePixels[offset + x],
                        sourceHasAlpha)) {
                    x++;
                    continue;
                }
                int start = x;
                do {
                    x++;
                } while (x < width
                    && isLightInkCandidate(
                        sourcePixels[offset + x],
                        sourceHasAlpha));
                if (x - start <= LIGHT_INK_MAX_RUN_WIDTH) {
                    thinLightInk.set(offset + start, offset + x);
                }
            }
        }
        for (int x = 0; x < width; x++) {
            int y = 0;
            while (y < height) {
                if (!isLightInkCandidate(
                        sourcePixels[y * width + x],
                        sourceHasAlpha)) {
                    y++;
                    continue;
                }
                int start = y;
                do {
                    y++;
                } while (y < height
                    && isLightInkCandidate(
                        sourcePixels[y * width + x],
                        sourceHasAlpha));
                if (y - start <= LIGHT_INK_MAX_RUN_WIDTH) {
                    for (int row = start; row < y; row++) {
                        thinLightInk.set(row * width + x);
                    }
                }
            }
        }
    }

    private static void removeCompactLightInkCandidates(
            BitSet restored,
            int width,
            int height) {
        BitSet visited = new BitSet(width * height);
        IntQueue queue = new IntQueue(
            Math.min(restored.cardinality(), 4096),
            width * height);
        int[] compactComponent =
            new int[LIGHT_INK_MAX_RUN_WIDTH
                * LIGHT_INK_MAX_RUN_WIDTH];
        for (int seed = restored.nextSetBit(0);
                seed >= 0;
                seed = restored.nextSetBit(seed + 1)) {
            if (visited.get(seed)) continue;
            int minX = seed % width;
            int maxX = minX;
            int minY = seed / width;
            int maxY = minY;
            int componentSize = 0;
            visited.set(seed);
            queue.clear();
            queue.add(seed);
            while (!queue.isEmpty()) {
                int current = queue.remove();
                if (componentSize < compactComponent.length) {
                    compactComponent[componentSize] = current;
                }
                componentSize++;
                int x = current % width;
                int y = current / width;
                minX = Math.min(minX, x);
                maxX = Math.max(maxX, x);
                minY = Math.min(minY, y);
                maxY = Math.max(maxY, y);
                for (int direction = 0; direction < 4; direction++) {
                    int nx = x + DX4[direction];
                    int ny = y + DY4[direction];
                    if (nx < 0 || nx >= width
                            || ny < 0 || ny >= height) {
                        continue;
                    }
                    int neighbor = ny * width + nx;
                    if (restored.get(neighbor)
                            && !visited.get(neighbor)) {
                        visited.set(neighbor);
                        queue.add(neighbor);
                    }
                }
            }
            if (componentSize <= compactComponent.length
                    && maxX - minX + 1
                        <= LIGHT_INK_MAX_RUN_WIDTH
                    && maxY - minY + 1
                        <= LIGHT_INK_MAX_RUN_WIDTH) {
                for (int i = 0; i < componentSize; i++) {
                    restored.clear(compactComponent[i]);
                }
            }
        }
    }

    private static boolean isLightInkCandidate(
            int argb,
            boolean sourceHasAlpha) {
        if (sourceHasAlpha
                && ((argb >>> 24) & 0xFF) < 32) {
            return false;
        }
        int rgb = argb & 0x00FFFFFF;
        return luminance(argb, sourceHasAlpha)
                >= LIGHT_INK_MIN_LUMINANCE
            && chroma(rgb) <= LIGHT_INK_MAX_CHROMA;
    }

    private static boolean isNeutralDarkFill(
            int argb,
            boolean sourceHasAlpha) {
        if (sourceHasAlpha
                && ((argb >>> 24) & 0xFF) < 32) {
            return false;
        }
        int rgb = argb & 0x00FFFFFF;
        return luminance(argb, sourceHasAlpha)
                <= LIGHT_INK_DARK_SIDE_MAX_LUMINANCE
            && chroma(rgb) <= LIGHT_INK_DARK_SIDE_MAX_CHROMA;
    }

    private static int chroma(int rgb) {
        int red = (rgb >>> 16) & 0xFF;
        int green = (rgb >>> 8) & 0xFF;
        int blue = rgb & 0xFF;
        return Math.max(red, Math.max(green, blue))
            - Math.min(red, Math.min(green, blue));
    }

    private static void retainLocallyContrastingInk(
            BitSet removableCore,
            int[] sourcePixels,
            boolean sourceHasAlpha,
            int width,
            int height) {
        for (int index = removableCore.nextSetBit(0);
                index >= 0;
                index = removableCore.nextSetBit(index + 1)) {
            int x = index % width;
            int y = index / width;
            int luminance = luminance(
                sourcePixels[index], sourceHasAlpha);
            if (isContrastingInkAcrossFill(
                    sourcePixels,
                    sourceHasAlpha,
                    width,
                    height,
                    x,
                    y,
                    luminance,
                    -1,
                    0,
                    1,
                    0)
                    || isContrastingInkAcrossFill(
                        sourcePixels,
                        sourceHasAlpha,
                        width,
                        height,
                        x,
                        y,
                        luminance,
                    0,
                    -1,
                    0,
                    1)
                    || isContrastingInkAcrossFill(
                        sourcePixels,
                        sourceHasAlpha,
                        width,
                        height,
                        x,
                        y,
                        luminance,
                        -1,
                        -1,
                        1,
                        1)
                    || isContrastingInkAcrossFill(
                        sourcePixels,
                        sourceHasAlpha,
                        width,
                        height,
                        x,
                        y,
                        luminance,
                        -1,
                        1,
                        1,
                        -1)) {
                removableCore.clear(index);
            }
        }
    }

    private static boolean isContrastingInkAcrossFill(
            int[] sourcePixels,
            boolean sourceHasAlpha,
            int width,
            int height,
            int x,
            int y,
            int centerLuminance,
            int firstDx,
            int firstDy,
            int secondDx,
            int secondDy) {
        int firstLuminance = maximumLuminanceAlongRay(
            sourcePixels,
            sourceHasAlpha,
            width,
            height,
            x,
            y,
            firstDx,
            firstDy);
        int secondLuminance = maximumLuminanceAlongRay(
            sourcePixels,
            sourceHasAlpha,
            width,
            height,
            x,
            y,
            secondDx,
            secondDy);
        return firstLuminance <= DARK_FILL_MAX_FLANK_LUMINANCE
            && secondLuminance <= DARK_FILL_MAX_FLANK_LUMINANCE
            && firstLuminance - centerLuminance
                >= DARK_FILL_MIN_LOCAL_CONTRAST
            && secondLuminance - centerLuminance
                >= DARK_FILL_MIN_LOCAL_CONTRAST;
    }

    private static int maximumLuminanceAlongRay(
            int[] sourcePixels,
            boolean sourceHasAlpha,
            int width,
            int height,
            int x,
            int y,
            int dx,
            int dy) {
        int maximum = -1;
        for (int distance = 1;
                distance <= DARK_FILL_EROSION_RADIUS + 1;
                distance++) {
            int nx = x + dx * distance;
            int ny = y + dy * distance;
            if (nx < 0 || nx >= width
                    || ny < 0 || ny >= height) {
                break;
            }
            maximum = Math.max(
                maximum,
                luminance(
                    sourcePixels[ny * width + nx],
                    sourceHasAlpha));
        }
        return maximum;
    }

    private static void squaredDistanceTransform(
            int[] input,
            int length,
            int[] output,
            int[] nearest,
            int[] envelope,
            double[] intersections) {
        int envelopeSize = 0;
        for (int position = 0;
                position < length;
                position++) {
            if (input[position] >= DISTANCE_INFINITY) {
                continue;
            }
            if (envelopeSize == 0) {
                envelope[0] = position;
                intersections[0] =
                    Double.NEGATIVE_INFINITY;
                intersections[1] =
                    Double.POSITIVE_INFINITY;
                envelopeSize = 1;
                continue;
            }

            double intersection;
            while (true) {
                int previous =
                    envelope[envelopeSize - 1];
                intersection =
                    ((double) input[position]
                        + (double) position * position
                        - input[previous]
                        - (double) previous * previous)
                    / (2.0 * (position - previous));
                if (envelopeSize == 1
                        || intersection
                            > intersections[
                                envelopeSize - 1]) {
                    break;
                }
                envelopeSize--;
            }
            envelope[envelopeSize] = position;
            intersections[envelopeSize] =
                intersection;
            intersections[envelopeSize + 1] =
                Double.POSITIVE_INFINITY;
            envelopeSize++;
        }

        if (envelopeSize == 0) {
            Arrays.fill(
                output, 0, length,
                DISTANCE_INFINITY);
            Arrays.fill(nearest, 0, length, -1);
            return;
        }

        int selected = 0;
        for (int position = 0;
                position < length;
                position++) {
            while (selected + 1 < envelopeSize
                    && intersections[selected + 1]
                        < position) {
                selected++;
            }
            int source = envelope[selected];
            long delta = position - source;
            long distance =
                delta * delta + input[source];
            output[position] =
                distance >= DISTANCE_INFINITY
                    ? DISTANCE_INFINITY
                    : (int) distance;
            nearest[position] = source;
        }
    }

    private static void removeNarrowWaterSurfaceStrokes(
            BitSet secondarySurfaceMask,
            BitSet lineMask,
            SurfacePalette surfacePalette,
            int pixelCount,
            int width,
            int height) {
        if (!surfacePalette.hasBlueWaterSurface()
                || WATER_SURFACE_OPENING_RADIUS <= 0) {
            return;
        }

        BitSet waterMask = (BitSet) secondarySurfaceMask.clone();
        if (!surfacePalette.secondaryIsWater()) {
            waterMask.flip(0, pixelCount);
            waterMask.andNot(lineMask);
        }

        BitSet openedWaterMask = binaryOpening(
            waterMask,
            width,
            height,
            WATER_SURFACE_OPENING_RADIUS);
        BitSet removed = (BitSet) waterMask.clone();
        removed.andNot(openedWaterMask);
        removed.and(
            waterPixelsAdjacentToOtherSurface(
                waterMask,
                lineMask,
                pixelCount,
                width,
                height));

        /*
         * Narrow blue strokes in a line drawing are commonly rivers that
         * also serve as province boundaries. Do not make every such stroke
         * a flood barrier: interior rivers are usually annotations or
         * hydrography, and splitting both banks would manufacture many tiny
         * regions. Keep only strokes that are anchored to the canvas or to
         * an already detected dark boundary.
         */
        BitSet boundaryLikeWater =
            retainBoundaryLikeWaterStrokes(
                removed, lineMask, width, height);
        lineMask.or(boundaryLikeWater);
        secondarySurfaceMask.andNot(lineMask);
        /*
         * Every removed narrow stroke must leave the secondary surface
         * classification, including strokes that were deliberately ignored
         * as rivers. Otherwise an ignored river would remain a separate
         * flood-fill domain and still become a narrow province.
         */
        BitSet ignoredWater = (BitSet) removed.clone();
        ignoredWater.andNot(boundaryLikeWater);
        if (surfacePalette.secondaryIsWater()) {
            ignoredWater.andNot(lineMask);
            secondarySurfaceMask.andNot(ignoredWater);
        } else {
            secondarySurfaceMask.or(ignoredWater);
            secondarySurfaceMask.andNot(lineMask);
        }
    }

    private static BitSet retainBoundaryLikeWaterStrokes(
            BitSet candidates,
            BitSet darkLineMask,
            int width,
            int height) {
        BitSet retained = new BitSet(width * height);
        if (candidates.isEmpty()) {
            return retained;
        }

        BitSet visited = new BitSet(width * height);
        IntQueue queue = new IntQueue(
            Math.min(width * height, 1 << 20),
            width * height);
        BitSet component = new BitSet(width * height);
        for (int seed = candidates.nextSetBit(0);
                seed >= 0;
                seed = candidates.nextSetBit(seed + 1)) {
            if (visited.get(seed)) continue;

            boolean touchesCanvas = false;
            int lineContacts = 0;
            visited.set(seed);
            component.clear();
            queue.clear();
            queue.add(seed);
            while (!queue.isEmpty()) {
                int current = queue.remove();
                component.set(current);
                int x = current % width;
                int y = current / width;
                if (x == 0 || x == width - 1
                        || y == 0 || y == height - 1) {
                    touchesCanvas = true;
                }

                for (int dy = -1; dy <= 1; dy++) {
                    int ny = y + dy;
                    if (ny < 0 || ny >= height) continue;
                    for (int dx = -1; dx <= 1; dx++) {
                        int nx = x + dx;
                        if (nx < 0 || nx >= width) continue;
                        if (dx == 0 && dy == 0) continue;
                        int neighbor = ny * width + nx;
                        if (darkLineMask.get(neighbor)) {
                            lineContacts++;
                        } else if (candidates.get(neighbor)
                                && !visited.get(neighbor)) {
                            visited.set(neighbor);
                            queue.add(neighbor);
                        }
                    }
                }
            }

            /*
             * A full-span same-color divider is a legitimate boundary in
             * the line-art format. For internal strokes, require repeated
             * contact with an independently detected dark line; a lone
             * river crossing a blank surface is intentionally ignored.
             */
            if (touchesCanvas || lineContacts >= 2) {
                retained.or(component);
            }
        }
        return retained;
    }

    private static BitSet waterPixelsAdjacentToOtherSurface(
            BitSet waterMask,
            BitSet lineMask,
            int pixelCount,
            int width,
            int height) {
        BitSet otherSurface = (BitSet) waterMask.clone();
        otherSurface.flip(0, pixelCount);
        otherSurface.andNot(lineMask);

        BitSet adjacent = new BitSet(pixelCount);
        for (int index = otherSurface.nextSetBit(0);
                index >= 0;
                index = otherSurface.nextSetBit(index + 1)) {
            int x = index % width;
            int y = index / width;
            for (int dy = -1; dy <= 1; dy++) {
                int ny = y + dy;
                if (ny < 0 || ny >= height) continue;
                for (int dx = -1; dx <= 1; dx++) {
                    if (dx == 0 && dy == 0) continue;
                    int nx = x + dx;
                    if (nx < 0 || nx >= width) continue;
                    int neighbor = ny * width + nx;
                    if (waterMask.get(neighbor)) {
                        adjacent.set(neighbor);
                    }
                }
            }
        }
        return adjacent;
    }

    private static BitSet binaryOpening(
            BitSet input,
            int width,
            int height,
            int radius) {
        BitSet horizontalEroded = new BitSet(width * height);
        BitSet eroded = new BitSet(width * height);
        filterRows(
            input,
            horizontalEroded,
            width,
            height,
            radius,
            true);
        filterColumns(
            horizontalEroded,
            eroded,
            width,
            height,
            radius,
            true);

        BitSet horizontalDilated = new BitSet(width * height);
        BitSet opened = new BitSet(width * height);
        filterRows(
            eroded,
            horizontalDilated,
            width,
            height,
            radius,
            false);
        filterColumns(
            horizontalDilated,
            opened,
            width,
            height,
            radius,
            false);
        return opened;
    }

    private static void filterRows(
            BitSet input,
            BitSet output,
            int width,
            int height,
            int radius,
            boolean erosion) {
        output.clear();
        for (int y = 0; y < height; y++) {
            int offset = y * width;
            int left = 0;
            int right = Math.min(width - 1, radius);
            int count = 0;
            for (int x = left; x <= right; x++) {
                if (input.get(offset + x)) count++;
            }
            for (int x = 0; x < width; x++) {
                int windowLength = right - left + 1;
                if ((erosion && count == windowLength)
                        || (!erosion && count > 0)) {
                    output.set(offset + x);
                }

                int nextCenter = x + 1;
                int nextLeft = Math.max(
                    0, nextCenter - radius);
                int nextRight = Math.min(
                    width - 1, nextCenter + radius);
                while (left < nextLeft) {
                    if (input.get(offset + left)) count--;
                    left++;
                }
                while (right < nextRight) {
                    right++;
                    if (input.get(offset + right)) count++;
                }
            }
        }
    }

    private static void filterColumns(
            BitSet input,
            BitSet output,
            int width,
            int height,
            int radius,
            boolean erosion) {
        output.clear();
        for (int x = 0; x < width; x++) {
            int top = 0;
            int bottom = Math.min(height - 1, radius);
            int count = 0;
            for (int y = top; y <= bottom; y++) {
                if (input.get(y * width + x)) count++;
            }
            for (int y = 0; y < height; y++) {
                int windowLength = bottom - top + 1;
                if ((erosion && count == windowLength)
                        || (!erosion && count > 0)) {
                    output.set(y * width + x);
                }

                int nextCenter = y + 1;
                int nextTop = Math.max(
                    0, nextCenter - radius);
                int nextBottom = Math.min(
                    height - 1, nextCenter + radius);
                while (top < nextTop) {
                    if (input.get(top * width + x)) count--;
                    top++;
                }
                while (bottom < nextBottom) {
                    bottom++;
                    if (input.get(bottom * width + x)) count++;
                }
            }
        }
    }

    private int mergeSmallRegions(
            int[] owners,
            int width,
            int height,
            int[] sizes,
            boolean[] secondarySurfaceByRegion) {
        if (minRegionSize <= 1 || sizes.length < 2) return 0;

        boolean[] small = new boolean[sizes.length];
        boolean hasSmall = false;
        for (int i = 0; i < sizes.length; i++) {
            small[i] = sizes[i] < minRegionSize;
            hasSmall |= small[i];
        }
        if (!hasSmall) return 0;

        Map<Long, Integer> contacts = new HashMap<>();
        for (int y = 0; y < height; y++) {
            int offset = y * width;
            for (int x = 0; x < width; x++) {
                int owner = owners[offset + x];
                if (x + 1 < width) {
                    addContact(
                        contacts, owner, owners[offset + x + 1], small,
                        secondarySurfaceByRegion);
                }
                if (y + 1 < height) {
                    addContact(
                        contacts, owner, owners[offset + width + x], small,
                        secondarySurfaceByRegion);
                }
            }
        }

        int[] best = new int[sizes.length];
        int[] bestContacts = new int[sizes.length];
        Arrays.fill(best, -1);
        for (Map.Entry<Long, Integer> entry : contacts.entrySet()) {
            long key = entry.getKey();
            int first = (int) (key >>> 32);
            int second = (int) key;
            int contact = entry.getValue();
            if (small[first]) {
                chooseMergeTarget(
                    first, second, contact, small, sizes,
                    best, bestContacts);
            }
            if (small[second]) {
                chooseMergeTarget(
                    second, first, contact, small, sizes,
                    best, bestContacts);
            }
        }

        int[] parent = new int[sizes.length];
        for (int i = 0; i < parent.length; i++) parent[i] = i;
        int merged = 0;
        for (int source = 0; source < best.length; source++) {
            if (!small[source] || best[source] < 0) continue;
            int sourceRoot = find(parent, source);
            int targetRoot = find(parent, best[source]);
            if (sourceRoot != targetRoot) {
                parent[sourceRoot] = targetRoot;
                merged++;
            }
        }
        for (int i = 0; i < owners.length; i++) {
            owners[i] = find(parent, owners[i]);
        }
        return merged;
    }

    private static LineArtifactMergeResult mergeLineArtifactRegions(
            int[] owners,
            BitSet lineMask,
            int width,
            int height,
            int regionCount,
            boolean[] secondarySurfaceByRegion) {
        if (regionCount < 2) {
            return new LineArtifactMergeResult(0, 0);
        }

        RegionShape[] shapes =
            analyzeRegionShapes(
                owners, lineMask, width, height, regionCount);
        if (Boolean.getBoolean(
                "plotgenerator.lineDrawing.debugArtifacts")) {
            printArtifactShapeProfile(
                shapes, width, height, secondarySurfaceByRegion);
        }
        boolean[] artifact = new boolean[regionCount];
        int artifactCandidateCount = 0;
        for (int region = 0; region < regionCount; region++) {
            if (isLineArtifactShape(
                    shapes[region], width, height)) {
                artifact[region] = true;
                artifactCandidateCount++;
            }
        }
        if (artifactCandidateCount == 0) {
            return new LineArtifactMergeResult(0, 0);
        }

        Map<Long, Integer> contacts = new HashMap<>();
        for (int y = 0; y < height; y++) {
            int offset = y * width;
            for (int x = 0; x < width; x++) {
                int owner = owners[offset + x];
                if (x + 1 < width) {
                    addArtifactContact(
                        contacts,
                        owner,
                        owners[offset + x + 1],
                        artifact,
                        secondarySurfaceByRegion);
                }
                if (y + 1 < height) {
                    addArtifactContact(
                        contacts,
                        owner,
                        owners[offset + width + x],
                        artifact,
                        secondarySurfaceByRegion);
                }
            }
        }

        int[] best = new int[regionCount];
        int[] bestContacts = new int[regionCount];
        int[] secondBest = new int[regionCount];
        int[] secondBestContacts = new int[regionCount];
        int[] totalContacts = new int[regionCount];
        int[] nonArtifactNeighborCounts = new int[regionCount];
        Arrays.fill(best, -1);
        Arrays.fill(secondBest, -1);
        for (Map.Entry<Long, Integer> entry : contacts.entrySet()) {
            long key = entry.getKey();
            int first = (int) (key >>> 32);
            int second = (int) key;
            int contact = entry.getValue();
            if (artifact[first]) {
                totalContacts[first] += contact;
                if (!artifact[second]) {
                    nonArtifactNeighborCounts[first]++;
                    recordArtifactMergeTarget(
                        first, second, contact, shapes,
                        best, bestContacts,
                        secondBest, secondBestContacts);
                }
            }
            if (artifact[second]) {
                totalContacts[second] += contact;
                if (!artifact[first]) {
                    nonArtifactNeighborCounts[second]++;
                    recordArtifactMergeTarget(
                        second, first, contact, shapes,
                        best, bestContacts,
                        secondBest, secondBestContacts);
                }
            }
        }
        int artifactCount = 0;
        for (int region = 0; region < artifact.length; region++) {
            if (!artifact[region]) continue;
            int target = best[region];
            double targetContactShare =
                totalContacts[region] <= 0
                    ? 0.0
                    : bestContacts[region]
                        / (double) totalContacts[region];
            double targetAreaRatio =
                target < 0 || shapes[region].pixelCount <= 0
                    ? 0.0
                    : shapes[target].pixelCount
                        / (double) shapes[region].pixelCount;
            boolean balancedCanvasCorridor =
                isBalancedCanvasCorridor(
                    region,
                    shapes,
                    width,
                    height,
                    totalContacts,
                    nonArtifactNeighborCounts,
                    best,
                    bestContacts,
                    secondBest,
                    secondBestContacts);
            if (target < 0
                    || (!balancedCanvasCorridor
                        && targetContactShare
                            < LINE_ARTIFACT_MIN_TARGET_CONTACT_SHARE)
                    || targetAreaRatio
                        < LINE_ARTIFACT_MIN_TARGET_AREA_RATIO) {
                artifact[region] = false;
                best[region] = -1;
                bestContacts[region] = 0;
                continue;
            }
            artifactCount++;
        }
        if (artifactCount == 0) {
            return new LineArtifactMergeResult(0, 0);
        }
        if (Boolean.getBoolean(
                "plotgenerator.lineDrawing.debugArtifacts")) {
            printArtifactContactProfile(
                artifact, shapes, contacts, best, bestContacts);
        }

        int[] parent = new int[regionCount];
        for (int region = 0; region < regionCount; region++) {
            parent[region] = region;
        }
        int merged = 0;
        for (int source = 0; source < best.length; source++) {
            int target = best[source];
            if (!artifact[source] || target < 0) continue;
            int sourceRoot = find(parent, source);
            int targetRoot = find(parent, target);
            if (sourceRoot != targetRoot) {
                parent[sourceRoot] = targetRoot;
                merged++;
            }
        }
        for (int index = 0; index < owners.length; index++) {
            owners[index] = find(parent, owners[index]);
        }
        return new LineArtifactMergeResult(merged, artifactCount);
    }

    private static void printArtifactShapeProfile(
            RegionShape[] shapes,
            int width,
            int height,
            boolean[] secondarySurfaceByRegion) {
        int[] order = new int[shapes.length];
        for (int region = 0; region < order.length; region++) {
            order[region] = region;
        }
        for (int i = 1; i < order.length; i++) {
            int value = order[i];
            int j = i - 1;
            while (j >= 0
                    && compareArtifactShape(
                        shapes[value], value,
                        shapes[order[j]], order[j]) < 0) {
                order[j + 1] = order[j];
                j--;
            }
            order[j + 1] = value;
        }
        System.out.printf(
            "[Line artifact profile] image=%dx%d regions=%d%n",
            width, height, shapes.length);
        int printed = 0;
        for (int region : order) {
            RegionShape shape = shapes[region];
            double aspect = shape.longDimension()
                / (double) Math.max(1, shape.shortDimension());
            if (aspect < 4.0) break;
            System.out.printf(
                "[Line artifact profile] region=%d pixels=%d "
                    + "bbox=%dx%d aspect=%.2f surface=%s%n",
                region,
                shape.pixelCount,
                shape.width,
                shape.height,
                aspect,
                secondarySurfaceByRegion == null
                    ? "unknown"
                    : secondarySurfaceByRegion[region]
                        ? "secondary" : "primary");
            if (++printed >= 80) break;
        }
    }

    private static int compareArtifactShape(
            RegionShape first,
            int firstRegion,
            RegionShape second,
            int secondRegion) {
        double firstAspect = first.longDimension()
            / (double) Math.max(1, first.shortDimension());
        double secondAspect = second.longDimension()
            / (double) Math.max(1, second.shortDimension());
        int aspectComparison =
            Double.compare(secondAspect, firstAspect);
        if (aspectComparison != 0) return aspectComparison;
        int pixelComparison =
            Integer.compare(first.pixelCount, second.pixelCount);
        return pixelComparison != 0
            ? pixelComparison
            : Integer.compare(firstRegion, secondRegion);
    }

    private static void printArtifactContactProfile(
            boolean[] artifact,
            RegionShape[] shapes,
            Map<Long, Integer> contacts,
            int[] best,
            int[] bestContacts) {
        int[] neighborCounts = new int[artifact.length];
        int[] totalContacts = new int[artifact.length];
        for (Map.Entry<Long, Integer> entry : contacts.entrySet()) {
            long key = entry.getKey();
            int first = (int) (key >>> 32);
            int second = (int) key;
            int contact = entry.getValue();
            if (artifact[first]) {
                neighborCounts[first]++;
                totalContacts[first] += contact;
            }
            if (artifact[second]) {
                neighborCounts[second]++;
                totalContacts[second] += contact;
            }
        }

        for (int region = 0; region < artifact.length; region++) {
            if (!artifact[region]) continue;
            RegionShape shape = shapes[region];
            int target = best[region];
            double aspect = shape.longDimension()
                / (double) Math.max(1, shape.shortDimension());
            double bestShare = totalContacts[region] <= 0
                ? 0.0
                : bestContacts[region]
                    / (double) totalContacts[region];
            double targetAreaRatio = target < 0
                    || shape.pixelCount <= 0
                ? 0.0
                : shapes[target].pixelCount
                    / (double) shape.pixelCount;
            System.out.printf(
                "[Line artifact contact] region=%d pixels=%d "
                    + "bbox=(%d,%d)-(%d,%d) aspect=%.2f "
                    + "fill=%.3f neighbors=%d totalContact=%d "
                    + "best=%d bestContact=%d bestShare=%.3f "
                    + "targetAreaRatio=%.2f%n",
                region,
                shape.pixelCount,
                shape.minX,
                shape.minY,
                shape.maxX,
                shape.maxY,
                aspect,
                shape.fillRatio(),
                neighborCounts[region],
                totalContacts[region],
                target,
                bestContacts[region],
                bestShare,
                targetAreaRatio);
        }
    }

    private static int relabelConnectedOwners(
            int[] owners,
            int width,
            int height,
            IntQueue queue) {
        BitSet visited = new BitSet(owners.length);
        int componentCount = 0;
        for (int index = 0; index < owners.length; index++) {
            if (visited.get(index)) continue;
            int originalOwner = owners[index];
            visited.set(index);
            owners[index] = componentCount;
            queue.clear();
            queue.add(index);

            while (!queue.isEmpty()) {
                int current = queue.remove();
                int x = current % width;
                int y = current / width;
                for (int direction = 0; direction < 4; direction++) {
                    int nx = x + DX4[direction];
                    int ny = y + DY4[direction];
                    if (nx < 0 || nx >= width
                            || ny < 0 || ny >= height) {
                        continue;
                    }
                    int neighbor = ny * width + nx;
                    if (!visited.get(neighbor)
                            && owners[neighbor] == originalOwner) {
                        visited.set(neighbor);
                        owners[neighbor] = componentCount;
                        queue.add(neighbor);
                    }
                }
            }
            componentCount++;
        }
        return componentCount;
    }

    private static void printLineRegionSizeProfile(
            int[] regionSizes,
            int regionCount,
            boolean[] secondarySurfaceByRegion) {
        int[] bins = new int[10];
        long[] pixels = new long[bins.length];
        for (int region = 0; region < regionCount; region++) {
            int size = regionSizes[region];
            int bin;
            if (size <= 4) {
                bin = 0;
            } else if (size <= 8) {
                bin = 1;
            } else if (size <= 16) {
                bin = 2;
            } else if (size <= 32) {
                bin = 3;
            } else if (size <= 64) {
                bin = 4;
            } else if (size <= 128) {
                bin = 5;
            } else if (size <= 256) {
                bin = 6;
            } else if (size <= 512) {
                bin = 7;
            } else if (size <= 1024) {
                bin = 8;
            } else {
                bin = 9;
            }
            bins[bin]++;
            pixels[bin] += size;
        }
        String[] labels = {
            "<=4", "<=8", "<=16", "<=32", "<=64",
            "<=128", "<=256", "<=512", "<=1024", ">1024"
        };
        System.out.print("[Line region sizes]");
        for (int i = 0; i < bins.length; i++) {
            System.out.printf(
                " %s=%d/%d",
                labels[i], bins[i], pixels[i]);
        }
        if (secondarySurfaceByRegion != null) {
            int primarySmall = 0;
            int secondarySmall = 0;
            for (int region = 0; region < regionCount; region++) {
                if (regionSizes[region] > 256) continue;
                if (secondarySurfaceByRegion[region]) {
                    secondarySmall++;
                } else {
                    primarySmall++;
                }
            }
            System.out.printf(
                " smallPrimary=%d smallSecondary=%d%n",
                primarySmall, secondarySmall);
        } else {
            System.out.println();
        }
    }

    private static RegionShape[] analyzeRegionShapes(
            int[] owners,
            BitSet lineMask,
            int width,
            int height,
            int regionCount) {
        int[] pixelCounts = new int[regionCount];
        int[] corePixelCounts = new int[regionCount];
        int[] minX = new int[regionCount];
        int[] minY = new int[regionCount];
        int[] maxX = new int[regionCount];
        int[] maxY = new int[regionCount];
        int[] coreMinX = new int[regionCount];
        int[] coreMinY = new int[regionCount];
        int[] coreMaxX = new int[regionCount];
        int[] coreMaxY = new int[regionCount];
        Arrays.fill(minX, width);
        Arrays.fill(minY, height);
        Arrays.fill(maxX, -1);
        Arrays.fill(maxY, -1);
        Arrays.fill(coreMinX, width);
        Arrays.fill(coreMinY, height);
        Arrays.fill(coreMaxX, -1);
        Arrays.fill(coreMaxY, -1);

        for (int y = 0; y < height; y++) {
            int offset = y * width;
            for (int x = 0; x < width; x++) {
                int region = owners[offset + x];
                if (region < 0 || region >= regionCount) continue;
                pixelCounts[region]++;
                if (x < minX[region]) minX[region] = x;
                if (x > maxX[region]) maxX[region] = x;
                if (y < minY[region]) minY[region] = y;
                if (y > maxY[region]) maxY[region] = y;
                if (!lineMask.get(offset + x)) {
                    corePixelCounts[region]++;
                    if (x < coreMinX[region]) coreMinX[region] = x;
                    if (x > coreMaxX[region]) coreMaxX[region] = x;
                    if (y < coreMinY[region]) coreMinY[region] = y;
                    if (y > coreMaxY[region]) coreMaxY[region] = y;
                }
            }
        }

        RegionShape[] shapes = new RegionShape[regionCount];
        for (int region = 0; region < regionCount; region++) {
            shapes[region] = new RegionShape(
                pixelCounts[region],
                maxX[region] < 0 ? 0 : minX[region],
                maxY[region] < 0 ? 0 : minY[region],
                maxX[region],
                maxY[region],
                maxX[region] < 0 ? 0 : maxX[region] - minX[region] + 1,
                maxY[region] < 0 ? 0 : maxY[region] - minY[region] + 1,
                corePixelCounts[region],
                coreMaxX[region] < 0
                    ? 0
                    : coreMaxX[region] - coreMinX[region] + 1,
                coreMaxY[region] < 0
                    ? 0
                    : coreMaxY[region] - coreMinY[region] + 1);
        }
        return shapes;
    }

    private static boolean isLineArtifactShape(
            RegionShape shape,
            int canvasWidth,
            int canvasHeight) {
        if (shape.touchesCanvasEdge(canvasWidth, canvasHeight)
                && !shape.spansCanvasAlongLongAxis(
                    canvasWidth, canvasHeight)) {
            return false;
        }
        int coreLength =
            Math.max(shape.coreWidth, shape.coreHeight);
        int coreThickness =
            Math.min(shape.coreWidth, shape.coreHeight);
        if (coreLength < LINE_ARTIFACT_MIN_LENGTH
                || coreThickness <= 0) {
            return false;
        }
        double coreAspect =
            coreLength / (double) coreThickness;
        double coreMeanThickness =
            shape.corePixelCount / (double) coreLength;
        return coreThickness <= LINE_ARTIFACT_MAX_BBOX_THICKNESS
            && coreAspect >= LINE_ARTIFACT_MIN_ASPECT
            && coreMeanThickness <= LINE_ARTIFACT_MAX_MEAN_THICKNESS;
    }

    private static boolean isBalancedCanvasCorridor(
            int region,
            RegionShape[] shapes,
            int canvasWidth,
            int canvasHeight,
            int[] totalContacts,
            int[] nonArtifactNeighborCounts,
            int[] best,
            int[] bestContacts,
            int[] secondBest,
            int[] secondBestContacts) {
        RegionShape shape = shapes[region];
        int target = best[region];
        int otherTarget = secondBest[region];
        if (!shape.spansCanvasAlongLongAxis(canvasWidth, canvasHeight)
                || nonArtifactNeighborCounts[region] != 2
                || target < 0
                || otherTarget < 0
                || totalContacts[region] <= 0
                || shape.pixelCount <= 0) {
            return false;
        }
        double firstShare =
            bestContacts[region] / (double) totalContacts[region];
        double secondShare =
            secondBestContacts[region] / (double) totalContacts[region];
        double otherTargetAreaRatio =
            shapes[otherTarget].pixelCount
                / (double) shape.pixelCount;
        return firstShare >= LINE_ARTIFACT_CORRIDOR_MIN_SIDE_SHARE
            && secondShare >= LINE_ARTIFACT_CORRIDOR_MIN_SIDE_SHARE
            && firstShare + secondShare
                >= LINE_ARTIFACT_CORRIDOR_MIN_TWO_SIDE_SHARE
            && otherTargetAreaRatio
                >= LINE_ARTIFACT_MIN_TARGET_AREA_RATIO;
    }

    private static void addArtifactContact(
            Map<Long, Integer> contacts,
            int first,
            int second,
            boolean[] artifact,
            boolean[] secondarySurfaceByRegion) {
        if (first == second || first < 0 || second < 0
                || (!artifact[first] && !artifact[second])) {
            return;
        }
        if (secondarySurfaceByRegion != null
                && secondarySurfaceByRegion[first]
                    != secondarySurfaceByRegion[second]) {
            return;
        }
        int low = Math.min(first, second);
        int high = Math.max(first, second);
        long key = ((long) low << 32) | (high & 0xFFFFFFFFL);
        contacts.put(key, contacts.getOrDefault(key, 0) + 1);
    }

    private static void recordArtifactMergeTarget(
            int source,
            int candidate,
            int contact,
            RegionShape[] shapes,
            int[] best,
            int[] bestContacts,
            int[] secondBest,
            int[] secondBestContacts) {
        if (source == candidate) return;
        if (isBetterArtifactMergeTarget(
                candidate,
                contact,
                best[source],
                bestContacts[source],
                shapes)) {
            secondBest[source] = best[source];
            secondBestContacts[source] = bestContacts[source];
            best[source] = candidate;
            bestContacts[source] = contact;
        } else if (isBetterArtifactMergeTarget(
                candidate,
                contact,
                secondBest[source],
                secondBestContacts[source],
                shapes)) {
            secondBest[source] = candidate;
            secondBestContacts[source] = contact;
        }
    }

    private static boolean isBetterArtifactMergeTarget(
            int candidate,
            int contact,
            int current,
            int currentContact,
            RegionShape[] shapes) {
        return current < 0
            || contact > currentContact
            || (contact == currentContact
                && (shapes[candidate].pixelCount
                    > shapes[current].pixelCount
                    || (shapes[candidate].pixelCount
                        == shapes[current].pixelCount
                        && candidate < current)));
    }

    private static int validatePixelCount(
            int width, int height) throws IOException {
        long pixelCount = (long) width * height;
        if (pixelCount <= 0
                || pixelCount > Integer.MAX_VALUE) {
            throw new IOException(
                "PNG dimensions exceed the importer limit: "
                    + width + "x" + height);
        }
        return (int) pixelCount;
    }

    private static void addContact(
            Map<Long, Integer> contacts,
            int first,
            int second,
            boolean[] small,
            boolean[] secondarySurfaceByRegion) {
        if (first == second
                || (secondarySurfaceByRegion != null
                    && secondarySurfaceByRegion[first]
                        != secondarySurfaceByRegion[second])
                || (!small[first] && !small[second])) {
            return;
        }
        int low = Math.min(first, second);
        int high = Math.max(first, second);
        long key = ((long) low << 32) | (high & 0xFFFFFFFFL);
        contacts.put(key, contacts.getOrDefault(key, 0) + 1);
    }

    private static void chooseMergeTarget(
            int source,
            int candidate,
            int contact,
            boolean[] small,
            int[] sizes,
            int[] best,
            int[] bestContacts) {
        int current = best[source];
        boolean candidateIsLarge = !small[candidate];
        boolean currentIsLarge =
            current >= 0 && !small[current];
        if (current < 0
                || (candidateIsLarge && !currentIsLarge)
                || (candidateIsLarge == currentIsLarge
                    && (contact > bestContacts[source]
                        || (contact == bestContacts[source]
                            && (sizes[candidate] > sizes[current]
                                || (sizes[candidate] == sizes[current]
                                    && candidate < current)))))) {
            best[source] = candidate;
            bestContacts[source] = contact;
        }
    }

    private static int find(int[] parent, int value) {
        int root = value;
        while (parent[root] != root) root = parent[root];
        while (parent[value] != value) {
            int next = parent[value];
            parent[value] = root;
            value = next;
        }
        return root;
    }

    private static int[] buildRegionColors(
            int[] owners, int regionCount) {
        int[] colorByRegion = new int[regionCount];
        Map<Integer, Integer> colorsByRoot = new HashMap<>();
        int colorIndex = 0;
        for (int owner : owners) {
            if (!colorsByRoot.containsKey(owner)) {
                colorsByRoot.put(
                    owner, generatedColor(colorIndex++));
            }
        }
        for (int region = 0; region < regionCount; region++) {
            Integer color = colorsByRoot.get(region);
            if (color != null) colorByRegion[region] = color;
        }
        return colorByRegion;
    }

    private static int generatedColor(int index) {
        return (int) (((long) index + 1L) * 0x9E3779L)
            & 0x00FFFFFF;
    }

    private static int countDistinctOwners(int[] owners) {
        BitSet seen = new BitSet();
        for (int owner : owners) seen.set(owner);
        return seen.cardinality();
    }

    private static SurfacePalette detectSurfacePalette(
            int[] histogram,
            int nonLinePixels) {
        if (nonLinePixels <= 0) return null;

        /*
         * Line drawings use gray terrain fills as a third, often very large,
         * color class. Selecting only the two largest histogram bins can
         * therefore discard the actual blue water surface. Find the water
         * cluster independently, then pair it with the largest non-water
         * surface. This classification is local to line-art import and does
         * not affect the Paradox color-block importer.
         */
        int waterBin = mostFrequentWaterBin(histogram);
        int landBin = mostFrequentNonWaterBin(histogram);
        if (Boolean.getBoolean(
                "plotgenerator.lineDrawing.debugArtifacts")) {
            System.out.printf(
                "[Line surface candidates] waterBin=%d waterRgb=%06X"
                    + " waterCount=%d landBin=%d landRgb=%06X"
                    + " landCount=%d nonLine=%d%n",
                waterBin,
                waterBin < 0 ? 0 : surfaceBinRgb(waterBin),
                waterBin < 0 ? 0 : histogram[waterBin],
                landBin,
                landBin < 0 ? 0 : surfaceBinRgb(landBin),
                landBin < 0 ? 0 : histogram[landBin],
                nonLinePixels);
        }
        if (waterBin < 0 || landBin < 0
                || histogram[waterBin] <= 0
                || histogram[landBin] <= 0) {
            return null;
        }

        SurfaceCluster land = collectSurfaceCluster(
            histogram, surfaceBinRgb(landBin));
        SurfaceCluster water = collectSurfaceCluster(
            histogram, surfaceBinRgb(waterBin));
        double landShare =
            land.pixelCount / (double) nonLinePixels;
        double waterShare =
            water.pixelCount / (double) nonLinePixels;
        if (landShare < SURFACE_MIN_CLASS_SHARE
                || waterShare < SURFACE_MIN_CLASS_SHARE
                || colorDistanceSquared(land.rgb, water.rgb)
                    < SURFACE_MIN_CLASS_DISTANCE_SQUARED) {
            return null;
        }
        return new SurfacePalette(land.rgb, water.rgb);
    }

    private static int mostFrequentWaterBin(int[] histogram) {
        int bestBin = -1;
        int bestCount = 0;
        for (int bin = 0; bin < histogram.length; bin++) {
            int count = histogram[bin];
            if (count <= bestCount
                    || blueWaterScore(surfaceBinRgb(bin))
                        < SURFACE_MIN_WATER_SCORE) {
                continue;
            }
            bestBin = bin;
            bestCount = count;
        }
        return bestBin;
    }

    private static int mostFrequentNonWaterBin(int[] histogram) {
        int bestBin = -1;
        int bestCount = 0;
        for (int bin = 0; bin < histogram.length; bin++) {
            int count = histogram[bin];
            if (count <= bestCount
                    || blueWaterScore(surfaceBinRgb(bin))
                        >= SURFACE_MIN_WATER_SCORE) {
                continue;
            }
            bestBin = bin;
            bestCount = count;
        }
        return bestBin;
    }

    private static int mostFrequentBin(
            int[] histogram,
            int distantFromRgb,
            int minimumDistanceSquared) {
        int bestBin = -1;
        int bestCount = 0;
        for (int bin = 0; bin < histogram.length; bin++) {
            int count = histogram[bin];
            if (count <= bestCount) continue;
            if (distantFromRgb >= 0
                    && colorDistanceSquared(
                        surfaceBinRgb(bin), distantFromRgb)
                        < minimumDistanceSquared) {
                continue;
            }
            bestBin = bin;
            bestCount = count;
        }
        return bestBin;
    }

    private static SurfaceCluster collectSurfaceCluster(
            int[] histogram,
            int centerRgb) {
        long redSum = 0;
        long greenSum = 0;
        long blueSum = 0;
        int pixelCount = 0;
        for (int bin = 0; bin < histogram.length; bin++) {
            int count = histogram[bin];
            if (count <= 0) continue;
            int rgb = surfaceBinRgb(bin);
            if (colorDistanceSquared(rgb, centerRgb)
                    > SURFACE_CLUSTER_RADIUS_SQUARED) {
                continue;
            }
            pixelCount += count;
            redSum += (long) ((rgb >>> 16) & 0xFF) * count;
            greenSum += (long) ((rgb >>> 8) & 0xFF) * count;
            blueSum += (long) (rgb & 0xFF) * count;
        }
        if (pixelCount <= 0) {
            return new SurfaceCluster(centerRgb, 0);
        }
        int rgb =
            ((int) (redSum / pixelCount) << 16)
                | ((int) (greenSum / pixelCount) << 8)
                | (int) (blueSum / pixelCount);
        return new SurfaceCluster(rgb, pixelCount);
    }

    private static int surfaceBin(int rgb) {
        return (((rgb >>> 16) & 0xFF) >>> SURFACE_BIN_SHIFT) << 10
            | (((rgb >>> 8) & 0xFF) >>> SURFACE_BIN_SHIFT) << 5
            | ((rgb & 0xFF) >>> SURFACE_BIN_SHIFT);
    }

    private static int surfaceBinRgb(int bin) {
        int halfBin = 1 << (SURFACE_BIN_SHIFT - 1);
        int red =
            ((bin >>> 10) & 0x1F) << SURFACE_BIN_SHIFT;
        int green =
            ((bin >>> 5) & 0x1F) << SURFACE_BIN_SHIFT;
        int blue =
            (bin & 0x1F) << SURFACE_BIN_SHIFT;
        return ((red + halfBin) << 16)
            | ((green + halfBin) << 8)
            | (blue + halfBin);
    }

    private static int effectiveRgb(int argb) {
        int alpha = (argb >>> 24) & 0xFF;
        if (alpha < 32) return 0x00FFFFFF;
        return argb & 0x00FFFFFF;
    }

    private static int colorDistanceSquared(
            int firstRgb, int secondRgb) {
        int red =
            ((firstRgb >>> 16) & 0xFF)
                - ((secondRgb >>> 16) & 0xFF);
        int green =
            ((firstRgb >>> 8) & 0xFF)
                - ((secondRgb >>> 8) & 0xFF);
        int blue =
            (firstRgb & 0xFF) - (secondRgb & 0xFF);
        return red * red + green * green + blue * blue;
    }

    private static int blueWaterScore(int rgb) {
        int red = (rgb >>> 16) & 0xFF;
        int green = (rgb >>> 8) & 0xFF;
        int blue = rgb & 0xFF;
        return Math.max(0, blue - red)
            + Math.max(0, blue - green);
    }

    private static final class SurfacePalette {
        private final int primaryRgb;
        private final int secondaryRgb;
        private final boolean secondaryIsWater;
        private final boolean hasBlueWaterSurface;

        private SurfacePalette(
                int primaryRgb, int secondaryRgb) {
            this.primaryRgb = primaryRgb;
            this.secondaryRgb = secondaryRgb;
            this.secondaryIsWater = true;
            this.hasBlueWaterSurface = true;
        }

        private boolean isSecondary(int rgb) {
            if (hasBlueWaterSurface) {
                if (blueWaterScore(rgb) < SURFACE_MIN_WATER_SCORE) {
                    return false;
                }
                int waterDistance =
                    colorDistanceSquared(rgb, secondaryRgb);
                int landDistance =
                    colorDistanceSquared(rgb, primaryRgb);
                return waterDistance <= landDistance;
            }
            return colorDistanceSquared(rgb, secondaryRgb)
                < colorDistanceSquared(rgb, primaryRgb);
        }

        private boolean secondaryIsWater() {
            return secondaryIsWater;
        }

        private boolean hasBlueWaterSurface() {
            return hasBlueWaterSurface;
        }
    }

    private static final class SurfaceCluster {
        private final int rgb;
        private final int pixelCount;

        private SurfaceCluster(int rgb, int pixelCount) {
            this.rgb = rgb;
            this.pixelCount = pixelCount;
        }
    }

    private static final class RegionShape {
        private final int pixelCount;
        private final int minX;
        private final int minY;
        private final int maxX;
        private final int maxY;
        private final int width;
        private final int height;
        private final int corePixelCount;
        private final int coreWidth;
        private final int coreHeight;

        private RegionShape(
                int pixelCount,
                int minX,
                int minY,
                int maxX,
                int maxY,
                int width,
                int height,
                int corePixelCount,
                int coreWidth,
                int coreHeight) {
            this.pixelCount = pixelCount;
            this.minX = minX;
            this.minY = minY;
            this.maxX = maxX;
            this.maxY = maxY;
            this.width = width;
            this.height = height;
            this.corePixelCount = corePixelCount;
            this.coreWidth = coreWidth;
            this.coreHeight = coreHeight;
        }

        private int longDimension() {
            return Math.max(width, height);
        }

        private int shortDimension() {
            return Math.min(width, height);
        }

        private double fillRatio() {
            long boxArea = (long) width * height;
            return boxArea <= 0
                ? 0.0
                : pixelCount / (double) boxArea;
        }

        private boolean touchesCanvasEdge(
                int canvasWidth,
                int canvasHeight) {
            return minX <= 0
                || minY <= 0
                || maxX >= canvasWidth - 1
                || maxY >= canvasHeight - 1;
        }

        private boolean spansCanvasAlongLongAxis(
                int canvasWidth,
                int canvasHeight) {
            if (height >= width) {
                return minY <= 0 && maxY >= canvasHeight - 1;
            }
            return minX <= 0 && maxX >= canvasWidth - 1;
        }
    }

    private static final class LineArtifactMergeResult {
        private final int mergedRegions;
        private final int artifactRegions;

        private LineArtifactMergeResult(
                int mergedRegions,
                int artifactRegions) {
            this.mergedRegions = mergedRegions;
            this.artifactRegions = artifactRegions;
        }
    }

    private static final class IntQueue {
        private int[] values;
        private final int maximumCapacity;
        private int head;
        private int size;

        private IntQueue(int initialCapacity, int maximumCapacity) {
            this.values = new int[Math.max(1, initialCapacity)];
            this.maximumCapacity = Math.max(1, maximumCapacity);
        }

        private void clear() {
            head = 0;
            size = 0;
        }

        private boolean isEmpty() {
            return size == 0;
        }

        private void add(int value) {
            if (size == values.length) {
                grow();
            }
            values[(head + size) % values.length] = value;
            size++;
        }

        private int remove() {
            int value = values[head];
            head = (head + 1) % values.length;
            size--;
            return value;
        }

        private void grow() {
            int newCapacity = Math.min(
                maximumCapacity,
                Math.max(values.length + 1, values.length << 1));
            if (newCapacity <= values.length) {
                throw new IllegalStateException(
                    "Line drawing flood-fill queue exceeded the image size");
            }
            int[] expanded = new int[newCapacity];
            for (int i = 0; i < size; i++) {
                expanded[i] = values[(head + i) % values.length];
            }
            values = expanded;
            head = 0;
        }
    }

    private static int detectEffectiveBlackThreshold(
            int[] sourcePixels,
            boolean sourceHasAlpha,
            int pixelCount,
            int configuredThreshold) {
        if (configuredThreshold >= ADAPTIVE_LINE_MAX_LUMINANCE
                || pixelCount <= 0) {
            return configuredThreshold;
        }

        int[] neutralHistogram = new int[256];
        int opaquePixels = 0;
        int[] luminanceHistogram = new int[256];
        for (int argb : sourcePixels) {
            if (sourceHasAlpha
                    && ((argb >>> 24) & 0xFF) < 32) {
                continue;
            }
            int luminance = luminance(argb, sourceHasAlpha);
            luminanceHistogram[luminance]++;
            opaquePixels++;
            if (chroma(argb & 0x00FFFFFF)
                    <= ADAPTIVE_LINE_MAX_CHROMA) {
                neutralHistogram[luminance]++;
            }
        }
        if (opaquePixels <= 0) return configuredThreshold;

        int[] brighterPixels = new int[257];
        for (int luminance = 255; luminance >= 0; luminance--) {
            brighterPixels[luminance] =
                brighterPixels[luminance + 1]
                    + luminanceHistogram[luminance];
        }
        int minimumCandidatePixels = Math.max(
            ADAPTIVE_LINE_MIN_PIXEL_COUNT,
            (int) Math.ceil(
                opaquePixels * ADAPTIVE_LINE_MIN_PIXEL_SHARE));
        int minimumBrighterPixels = Math.max(
            ADAPTIVE_LINE_MIN_PIXEL_COUNT,
            (int) Math.ceil(
                opaquePixels
                    * ADAPTIVE_LINE_MIN_BRIGHTER_SHARE));

        int selectedThreshold = configuredThreshold;
        int selectedCount = 0;
        int maximumCandidate = Math.min(
            ADAPTIVE_LINE_MAX_LUMINANCE,
            255 - ADAPTIVE_LINE_BRIGHTER_GAP);
        for (int center = configuredThreshold + 1;
                center <= maximumCandidate;
                center++) {
            int clusterCount = 0;
            int first = Math.max(
                configuredThreshold + 1,
                center - ADAPTIVE_LINE_CLUSTER_RADIUS);
            int last = Math.min(
                ADAPTIVE_LINE_MAX_LUMINANCE,
                center + ADAPTIVE_LINE_CLUSTER_RADIUS);
            for (int luminance = first;
                    luminance <= last;
                    luminance++) {
                clusterCount += neutralHistogram[luminance];
            }
            int brighterStart = Math.min(
                256,
                center + ADAPTIVE_LINE_BRIGHTER_GAP);
            if (clusterCount < minimumCandidatePixels
                    || brighterPixels[brighterStart]
                        < minimumBrighterPixels) {
                continue;
            }
            int candidateThreshold = last;
            if (clusterCount > selectedCount
                    || (clusterCount == selectedCount
                        && candidateThreshold
                            > selectedThreshold)) {
                selectedCount = clusterCount;
                selectedThreshold = candidateThreshold;
            }
        }
        return selectedThreshold;
    }

    private static boolean isBlackLine(
            int argb, int effectiveThreshold) {
        int alpha = (argb >>> 24) & 0xFF;
        if (alpha < 32) return false;
        return luminance(argb, true) <= effectiveThreshold;
    }

    private static boolean isAdaptiveGrayLine(
            int argb,
            int configuredThreshold,
            int effectiveThreshold) {
        int alpha = (argb >>> 24) & 0xFF;
        if (alpha < 32) return false;
        int luminance = luminance(argb, true);
        return luminance > configuredThreshold
            && luminance <= effectiveThreshold
            && chroma(argb & 0x00FFFFFF)
                <= ADAPTIVE_LINE_MAX_CHROMA;
    }

    private static void retainThinAdaptiveGrayInk(
            BitSet adaptiveLineMask,
            BitSet darkLineMask,
            int width,
            int height) {
        if (adaptiveLineMask.isEmpty()) return;

        /*
         * Use the dark mask as continuity support as well. A gray segment
         * that continues into a black segment is still one hand-drawn
         * boundary, while a filled terrain patch remains broad in every
         * local direction.
         */
        BitSet support = (BitSet) adaptiveLineMask.clone();
        support.or(darkLineMask);
        BitSet retained = new BitSet(width * height);
        for (int index = adaptiveLineMask.nextSetBit(0);
                index >= 0;
                index = adaptiveLineMask.nextSetBit(index + 1)) {
            int x = index % width;
            int y = index / width;
            boolean strokeLike = false;
            for (int direction = 0;
                    direction < ADAPTIVE_DIRECTION_X.length;
                    direction++) {
                int alongX = ADAPTIVE_DIRECTION_X[direction];
                int alongY = ADAPTIVE_DIRECTION_Y[direction];
                int acrossX = -alongY;
                int acrossY = alongX;
                int alongLength = localRunLength(
                    support,
                    x,
                    y,
                    alongX,
                    alongY,
                    width,
                    height);
                int acrossLength = localRunLength(
                    support,
                    x,
                    y,
                    acrossX,
                    acrossY,
                    width,
                    height);
                if (alongLength >= ADAPTIVE_LINE_MIN_SUPPORT_LENGTH
                        && acrossLength
                            <= ADAPTIVE_LINE_MAX_THICKNESS
                        && hasNonInkOnBothSides(
                            support,
                            x,
                            y,
                            acrossX,
                            acrossY,
                            width,
                            height)) {
                    strokeLike = true;
                    break;
                }
            }
            if (strokeLike) retained.set(index);
        }
        removeSmallAdaptiveInkComponents(
            retained, width, height);
        if (Boolean.getBoolean(
                "plotgenerator.lineDrawing.debugArtifacts")) {
            System.out.printf(
                "[Adaptive gray profile] retained=%d%n",
                retained.cardinality());
        }
        adaptiveLineMask.clear();
        adaptiveLineMask.or(retained);
    }

    private static int localRunLength(
            BitSet mask,
            int x,
            int y,
            int directionX,
            int directionY,
            int width,
            int height) {
        int length = 1;
        for (int sign = -1; sign <= 1; sign += 2) {
            for (int distance = 1;
                    distance <= ADAPTIVE_LINE_MAX_SUPPORT_LENGTH;
                    distance++) {
                int nx = x + sign * directionX * distance;
                int ny = y + sign * directionY * distance;
                if (nx < 0 || nx >= width
                        || ny < 0 || ny >= height
                        || !mask.get(ny * width + nx)) {
                    break;
                }
                length++;
            }
        }
        return length;
    }

    private static boolean hasNonInkOnBothSides(
            BitSet mask,
            int x,
            int y,
            int directionX,
            int directionY,
            int width,
            int height) {
        boolean firstSide = false;
        boolean secondSide = false;
        for (int distance = 1;
                distance <= ADAPTIVE_LINE_MAX_THICKNESS + 1;
                distance++) {
            int firstX = x - directionX * distance;
            int firstY = y - directionY * distance;
            int secondX = x + directionX * distance;
            int secondY = y + directionY * distance;
            if (!firstSide
                    && (firstX < 0 || firstX >= width
                        || firstY < 0 || firstY >= height
                        || !mask.get(firstY * width + firstX))) {
                firstSide = true;
            }
            if (!secondSide
                    && (secondX < 0 || secondX >= width
                        || secondY < 0 || secondY >= height
                        || !mask.get(secondY * width + secondX))) {
                secondSide = true;
            }
            if (firstSide && secondSide) return true;
        }
        return false;
    }

    private static void removeSmallAdaptiveInkComponents(
            BitSet retained,
            int width,
            int height) {
        int minimumSize = ADAPTIVE_LINE_MIN_COMPONENT_PIXELS;
        if (retained.isEmpty() || minimumSize <= 1) return;
        BitSet visited = new BitSet(width * height);
        IntQueue queue = new IntQueue(
            Math.min(retained.cardinality(), 4096),
            width * height);
        int[] component = new int[minimumSize];
        for (int seed = retained.nextSetBit(0);
                seed >= 0;
                seed = retained.nextSetBit(seed + 1)) {
            if (visited.get(seed)) continue;
            int componentSize = 0;
            visited.set(seed);
            queue.clear();
            queue.add(seed);
            while (!queue.isEmpty()) {
                int current = queue.remove();
                if (componentSize < component.length) {
                    component[componentSize] = current;
                }
                componentSize++;
                int x = current % width;
                int y = current / width;
                for (int dy = -1; dy <= 1; dy++) {
                    for (int dx = -1; dx <= 1; dx++) {
                        if (dx == 0 && dy == 0) continue;
                        int nx = x + dx;
                        int ny = y + dy;
                        if (nx < 0 || nx >= width
                                || ny < 0 || ny >= height) {
                            continue;
                        }
                        int neighbor = ny * width + nx;
                        if (retained.get(neighbor)
                                && !visited.get(neighbor)) {
                            visited.set(neighbor);
                            queue.add(neighbor);
                        }
                    }
                }
            }
            if (componentSize < minimumSize) {
                for (int index = 0;
                        index < componentSize;
                        index++) {
                    retained.clear(component[index]);
                }
            }
        }
    }

    private static int luminance(
            int argb,
            boolean sourceHasAlpha) {
        int alpha = sourceHasAlpha
            ? (argb >>> 24) & 0xFF
            : 0xFF;
        if (alpha < 32) return 255;
        int red = (argb >>> 16) & 0xFF;
        int green = (argb >>> 8) & 0xFF;
        int blue = argb & 0xFF;
        return (red * 299 + green * 587 + blue * 114) / 1000;
    }

    private void report(int current, int total, String message) {
        if (progressCallback != null) {
            progressCallback.onProgress(
                Math.max(0, Math.min(current, total)),
                total,
                message);
        }
    }

    public void setBlackThreshold(int blackThreshold) {
        this.blackThreshold =
            Math.max(0, Math.min(255, blackThreshold));
    }

    public void setMinRegionSize(int minRegionSize) {
        this.minRegionSize = Math.max(1, minRegionSize);
    }

    public void setSimplificationTolerance(double tolerance) {
        this.simplificationTolerance = Math.max(0.0, tolerance);
    }

    public void setBoundarySmoothness(double boundarySmoothness) {
        this.boundarySmoothness = Math.max(0.0, boundarySmoothness);
    }

    public void setProgressCallback(
            ProgressCallback progressCallback) {
        this.progressCallback = progressCallback;
    }

    public static final class Result {
        private final List<PlotObject> plots;
        private final int width;
        private final int height;
        private final int detectedRegions;
        private final int outputRegions;
        private final int mergedRegions;
        private final int linePixels;
        private final int artifactRegions;

        private Result(
                List<PlotObject> plots,
                int width,
                int height,
                int detectedRegions,
                int outputRegions,
                int mergedRegions,
                int linePixels,
                int artifactRegions) {
            this.plots = plots;
            this.width = width;
            this.height = height;
            this.detectedRegions = detectedRegions;
            this.outputRegions = outputRegions;
            this.mergedRegions = mergedRegions;
            this.linePixels = linePixels;
            this.artifactRegions = artifactRegions;
        }

        public List<PlotObject> getPlots() {
            return plots;
        }

        public int getWidth() {
            return width;
        }

        public int getHeight() {
            return height;
        }

        public int getDetectedRegions() {
            return detectedRegions;
        }

        public int getOutputRegions() {
            return outputRegions;
        }

        public int getMergedRegions() {
            return mergedRegions;
        }

        public int getLinePixels() {
            return linePixels;
        }

        public int getArtifactRegions() {
            return artifactRegions;
        }
    }
}
