package plotgenerator.test;

import java.awt.BasicStroke;
import java.awt.Color;
import java.awt.Graphics2D;
import java.awt.RenderingHints;
import java.awt.geom.Point2D;
import java.awt.geom.Path2D;
import java.awt.image.BufferedImage;
import java.io.File;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.Set;

import javax.imageio.ImageIO;

import org.locationtech.jts.geom.Coordinate;
import org.locationtech.jts.geom.Geometry;
import org.locationtech.jts.geom.GeometryFactory;
import org.locationtech.jts.geom.LinearRing;
import org.locationtech.jts.geom.Polygon;
import org.locationtech.jts.operation.union.UnaryUnionOp;

import plotgenerator.core.PlotObject;
import plotgenerator.importer.LineDrawingMapImporter;

public final class LineDrawingMapImporterDebug {

    private static final GeometryFactory GEOMETRY_FACTORY =
        new GeometryFactory();

    private LineDrawingMapImporterDebug() {
    }

    public static void main(String[] args) throws Exception {
        BufferedImage image = createLineDrawing();

        LineDrawingMapImporter importer =
            new LineDrawingMapImporter();
        importer.setBlackThreshold(110);
        importer.setMinRegionSize(50);
        importer.setSimplificationTolerance(1.0);
        importer.setBoundarySmoothness(0.9);

        LineDrawingMapImporter.Result first =
            importer.importImage(image);
        LineDrawingMapImporter.Result second =
            importer.importImage(image);
        File pngFile =
            File.createTempFile("line-drawing-import-", ".png");
        LineDrawingMapImporter.Result fromFile;
        try {
            ImageIO.write(image, "png", pngFile);
            fromFile = importer.importFile(pngFile);
        } finally {
            pngFile.delete();
        }
        BufferedImage transparentImage =
            createTransparentLineDrawing(image);
        File rgbaPngFile =
            File.createTempFile("line-drawing-import-rgba-", ".png");
        LineDrawingMapImporter.Result fromRgbaFile;
        try {
            ImageIO.write(transparentImage, "png", rgbaPngFile);
            fromRgbaFile = importer.importFile(rgbaPngFile);
        } finally {
            rgbaPngFile.delete();
        }

        assertTrue(first.getDetectedRegions() == 5,
            "expected four map regions plus one tiny enclosed region");
        assertTrue(first.getOutputRegions() == 4,
            "tiny enclosed region was not merged");
        assertTrue(first.getMergedRegions() == 1,
            "unexpected tiny-region merge count");
        assertTrue(!first.getPlots().isEmpty(),
            "line drawing produced no vector plots");
        for (PlotObject plot : first.getPlots()) {
            assertTrue(plot.getArea() > 1000.0,
                "a thick or antialiased PNG line was emitted "
                    + "as a narrow plot: " + plot.getId());
        }
        assertTrue(first.getPlots().size() == second.getPlots().size(),
            "line drawing conversion is not deterministic");
        assertTrue(fromFile.getLinePixels() == first.getLinePixels(),
            "PNG file import did not preserve the detected black lines");
        assertTrue(
            fromFile.getDetectedRegions() == first.getDetectedRegions()
                && fromFile.getOutputRegions() == first.getOutputRegions(),
            "PNG file import differs from buffered-image import");
        assertTrue(
            fromRgbaFile.getLinePixels() == fromFile.getLinePixels(),
            "transparent black RGBA pixels were treated as boundary ink");
        assertTrue(
            fromRgbaFile.getDetectedRegions()
                    == fromFile.getDetectedRegions()
                && fromRgbaFile.getOutputRegions()
                    == fromFile.getOutputRegions(),
            "four-channel PNG import differs from equivalent RGB PNG");

        for (PlotObject plot : first.getPlots()) {
            assertTrue(plot.getBoundaryPoints().size() >= 3,
                "plot has too few boundary vertices");
        }

        assertCoverage(
            first.getPlots(), image.getWidth(), image.getHeight());
        verifyNestedRegionPreservation();
        verifyDenseNestedRegionPreservation();
        verifyDottedBoundaryClosure();
        verifyDottedJunctionClosure();
        verifyParallelDottedLinesDoNotCrossBridge();
        verifyCompactNarrowRegionPreserved();
        verifyCanvasCornerCoveragePreserved();
        verifyLongNarrowLineArtifactCleanup();
        verifyLegitimateNarrowRegionsPreserved();
        verifyAdaptiveGrayBoundaryRecognition();
        verifyDarkTerrainFillCleanup();
        verifyLightBoundaryInsideDarkTerrain();
        verifyCurvedLightBoundaryInsideDarkTerrain();
        verifyDominantSurfaceSeparation();
        verifySameColorWaterStrokeCleanup();
        verifySameColorWaterBoundaryPreservation();

        System.out.println(
            "[PASS] RGB/RGBA PNG line drawing flood fill, transparent "
                + "pixels, dominant-surface separation, tiny-region "
                + "merge, directional dotted-line closure, "
                + "line-artifact cleanup, same-color "
                + "water-boundary preservation, "
                + "determinism and gap-free shared topology with "
                + "preserved nested regions");
    }

    private static BufferedImage createLineDrawing() {
        int width = 120;
        int height = 80;
        BufferedImage image = new BufferedImage(
            width, height, BufferedImage.TYPE_INT_RGB);
        Graphics2D graphics = image.createGraphics();
        try {
            graphics.setColor(Color.WHITE);
            graphics.fillRect(0, 0, width, height);
            graphics.setColor(Color.BLACK);
            graphics.fillRect(58, 0, 4, height);
            graphics.fillRect(0, 38, width, 4);

            // A 4x4 white island enclosed by a thick black square.
            graphics.fillRect(16, 14, 12, 3);
            graphics.fillRect(16, 25, 12, 3);
            graphics.fillRect(16, 14, 3, 14);
            graphics.fillRect(25, 14, 3, 14);

            // A floating antialiased stroke is boundary ink, not a plot.
            graphics.setRenderingHint(
                RenderingHints.KEY_ANTIALIASING,
                RenderingHints.VALUE_ANTIALIAS_ON);
            graphics.setColor(new Color(32, 32, 32));
            graphics.setStroke(new BasicStroke(
                5.0f,
                BasicStroke.CAP_ROUND,
                BasicStroke.JOIN_ROUND));
            Path2D.Double stroke = new Path2D.Double();
            stroke.moveTo(74, 56);
            stroke.curveTo(84, 48, 98, 72, 110, 64);
            graphics.draw(stroke);
        } finally {
            graphics.dispose();
        }
        return image;
    }

    private static BufferedImage createTransparentLineDrawing(
            BufferedImage source) {
        BufferedImage image = new BufferedImage(
            source.getWidth(),
            source.getHeight(),
            BufferedImage.TYPE_INT_ARGB);
        Graphics2D graphics = image.createGraphics();
        try {
            graphics.drawImage(source, 0, 0, null);
        } finally {
            graphics.dispose();
        }

        // Transparent black must behave like background, not boundary ink.
        for (int y = 6; y < 12; y++) {
            for (int x = 36; x < 44; x++) {
                image.setRGB(x, y, 0x00000000);
            }
        }
        return image;
    }

    private static void verifyNestedRegionPreservation()
            throws Exception {
        BufferedImage image = createNestedLineDrawing();
        LineDrawingMapImporter importer =
            new LineDrawingMapImporter();
        importer.setBlackThreshold(110);
        importer.setMinRegionSize(1);
        importer.setSimplificationTolerance(1.0);
        importer.setBoundarySmoothness(0.9);

        LineDrawingMapImporter.Result result =
            importer.importImage(image);
        assertTrue(result.getDetectedRegions() == 2,
            "nested line drawing should contain two raster regions");
        assertTrue(result.getOutputRegions() == 2,
            "nested line drawing unexpectedly merged a region");
        assertTrue(
            result.getPlots().size() == result.getOutputRegions(),
            "a nested source region was split into artificial pieces");

        int holeCount = 0;
        for (PlotObject plot : result.getPlots()) {
            holeCount += plot.getHoleCount();
        }
        assertTrue(holeCount == 1,
            "outer nested region did not retain its single hole");
        assertCoverage(
            result.getPlots(), image.getWidth(), image.getHeight());
    }

    private static BufferedImage createNestedLineDrawing() {
        int width = 100;
        int height = 80;
        BufferedImage image = new BufferedImage(
            width, height, BufferedImage.TYPE_INT_RGB);
        Graphics2D graphics = image.createGraphics();
        try {
            graphics.setColor(Color.WHITE);
            graphics.fillRect(0, 0, width, height);
            graphics.setColor(Color.BLACK);
            graphics.fillRect(24, 18, 52, 4);
            graphics.fillRect(24, 58, 52, 4);
            graphics.fillRect(24, 18, 4, 44);
            graphics.fillRect(72, 18, 4, 44);
        } finally {
            graphics.dispose();
        }
        return image;
    }

    private static void verifyDenseNestedRegionPreservation()
            throws Exception {
        int width = 240;
        int height = 180;
        int columns = 5;
        int rows = 4;
        int enclosedRegionCount = columns * rows;
        BufferedImage image = new BufferedImage(
            width, height, BufferedImage.TYPE_INT_RGB);
        Graphics2D graphics = image.createGraphics();
        try {
            graphics.setColor(Color.WHITE);
            graphics.fillRect(0, 0, width, height);
            graphics.setColor(Color.BLACK);
            for (int row = 0; row < rows; row++) {
                for (int column = 0; column < columns; column++) {
                    int x = 18 + column * 43;
                    int y = 18 + row * 39;
                    graphics.fillRect(x, y, 18, 2);
                    graphics.fillRect(x, y + 16, 18, 2);
                    graphics.fillRect(x, y, 2, 18);
                    graphics.fillRect(x + 16, y, 2, 18);
                }
            }
        } finally {
            graphics.dispose();
        }

        LineDrawingMapImporter importer =
            new LineDrawingMapImporter();
        importer.setBlackThreshold(110);
        importer.setMinRegionSize(1);
        importer.setSimplificationTolerance(1.0);
        importer.setBoundarySmoothness(0.9);

        LineDrawingMapImporter.Result result =
            importer.importImage(image);
        int expectedRegions = enclosedRegionCount + 1;
        assertTrue(result.getDetectedRegions() == expectedRegions,
            "dense nested drawing changed the raster region count");
        assertTrue(result.getOutputRegions() == expectedRegions,
            "dense nested drawing unexpectedly merged a region");
        assertTrue(result.getPlots().size() == expectedRegions,
            "hole decomposition split a line-art region into strips");

        PlotObject outer = null;
        Set<Integer> sourceRegionIds = new HashSet<>();
        for (PlotObject plot : result.getPlots()) {
            Object sourceRegionId =
                plot.getProperty("sourceRegionId");
            assertTrue(sourceRegionId instanceof Integer,
                "line-art plot is missing its source region id");
            assertTrue(sourceRegionIds.add((Integer) sourceRegionId),
                "one line-art source region emitted multiple plots");
            if (outer == null || plot.getArea() > outer.getArea()) {
                outer = plot;
            }
        }
        assertTrue(outer != null
                && outer.getHoleCount() == enclosedRegionCount,
            "dense outer region did not preserve every hole");
        assertCoverage(result.getPlots(), width, height);
    }

    private static void verifyDottedBoundaryClosure()
            throws Exception {
        int width = 140;
        int height = 100;
        BufferedImage image = blankImage(width, height);
        drawDottedLine(image, 28, 20, 108, 20, 2, 3);
        drawDottedLine(image, 108, 20, 108, 78, 2, 3);
        drawDottedLine(image, 108, 78, 28, 78, 2, 3);
        drawDottedLine(image, 28, 78, 28, 20, 2, 3);
        setBlack(image, 28, 20);
        setBlack(image, 108, 20);
        setBlack(image, 108, 78);
        setBlack(image, 28, 78);

        LineDrawingMapImporter.Result result =
            newLineImporter().importImage(image);
        assertTrue(result.getDetectedRegions() == 2,
            "short gaps in a dotted closed boundary were not repaired: "
                + result.getDetectedRegions());
        assertTrue(result.getOutputRegions() == 2,
            "dotted closed boundary unexpectedly merged a region");
        assertCoverage(result.getPlots(), width, height);
    }

    private static void verifyDottedJunctionClosure()
            throws Exception {
        int width = 151;
        int height = 111;
        BufferedImage image = blankImage(width, height);
        int centerX = width / 2;
        int centerY = height / 2;
        drawDottedLine(image, centerX, 0, centerX, height - 1, 2, 3);
        drawDottedLine(image, 0, centerY, centerX - 4, centerY, 2, 3);
        setBlack(image, centerX, 0);
        setBlack(image, centerX, height - 1);
        setBlack(image, 0, centerY);

        LineDrawingMapImporter.Result result =
            newLineImporter().importImage(image);
        assertTrue(result.getDetectedRegions() == 3,
            "a dotted T junction leaked during flood fill: "
                + result.getDetectedRegions());
        assertTrue(result.getOutputRegions() == 3,
            "dotted T junction changed the expected region count");
        assertCoverage(result.getPlots(), width, height);
    }

    private static void verifyParallelDottedLinesDoNotCrossBridge()
            throws Exception {
        int width = 120;
        int height = 100;
        BufferedImage image = blankImage(width, height);
        drawDottedLine(image, 54, 0, 54, height - 1, 2, 3);
        drawDottedLine(image, 60, 0, 60, height - 1, 2, 3);
        setBlack(image, 54, 0);
        setBlack(image, 54, height - 1);
        setBlack(image, 60, 0);
        setBlack(image, 60, height - 1);

        LineDrawingMapImporter.Result result =
            newLineImporter().importImage(image);
        assertTrue(result.getDetectedRegions() == 3,
            "nearby parallel dotted lines were welded across their gap: "
                + result.getDetectedRegions());
        assertTrue(result.getOutputRegions() == 2,
            "the long five-pixel guide-line corridor was not cleaned up");
        assertCoverage(result.getPlots(), width, height);
    }

    private static void verifyCompactNarrowRegionPreserved()
            throws Exception {
        int width = 100;
        int height = 80;
        BufferedImage image = blankImage(width, height);
        Graphics2D graphics = image.createGraphics();
        try {
            graphics.setColor(Color.BLACK);
            graphics.fillRect(44, 22, 2, 34);
            graphics.fillRect(52, 22, 2, 34);
            graphics.fillRect(44, 22, 10, 2);
            graphics.fillRect(44, 54, 10, 2);
        } finally {
            graphics.dispose();
        }

        LineDrawingMapImporter.Result result =
            newLineImporter().importImage(image);
        assertTrue(result.getDetectedRegions() == 2,
            "a compact six-pixel-wide region was not detected");
        assertTrue(result.getArtifactRegions() == 0,
            "a compact legitimate narrow region was treated as guide ink");
        assertTrue(result.getOutputRegions() == 2,
            "a compact legitimate narrow region was merged");
        assertCoverage(result.getPlots(), width, height);
    }

    private static LineDrawingMapImporter newLineImporter() {
        LineDrawingMapImporter importer =
            new LineDrawingMapImporter();
        importer.setBlackThreshold(110);
        importer.setMinRegionSize(1);
        importer.setSimplificationTolerance(1.0);
        importer.setBoundarySmoothness(0.9);
        return importer;
    }

    private static void verifyCanvasCornerCoveragePreserved()
            throws Exception {
        int width = 120;
        int height = 80;
        BufferedImage image = blankImage(width, height);
        Graphics2D graphics = image.createGraphics();
        try {
            graphics.setColor(Color.BLACK);
            graphics.drawLine(width - 30, 0, width - 1, 4);
        } finally {
            graphics.dispose();
        }

        LineDrawingMapImporter importer = newLineImporter();
        importer.setBoundarySmoothness(4.0);
        LineDrawingMapImporter.Result result =
            importer.importImage(image);
        assertTrue(result.getDetectedRegions() == 2,
            "the canvas-corner enclosure was not detected");
        assertTrue(result.getOutputRegions() == 2,
            "the canvas-corner enclosure was merged");
        assertCoverage(result.getPlots(), width, height);
    }

    private static BufferedImage blankImage(int width, int height) {
        BufferedImage image = new BufferedImage(
            width, height, BufferedImage.TYPE_INT_RGB);
        Graphics2D graphics = image.createGraphics();
        try {
            graphics.setColor(Color.WHITE);
            graphics.fillRect(0, 0, width, height);
        } finally {
            graphics.dispose();
        }
        return image;
    }

    private static void drawDottedLine(
            BufferedImage image,
            int startX,
            int startY,
            int endX,
            int endY,
            int inkLength,
            int gapLength) {
        int dx = endX - startX;
        int dy = endY - startY;
        int steps = Math.max(Math.abs(dx), Math.abs(dy));
        int period = inkLength + gapLength;
        for (int step = 0; step <= steps; step++) {
            if (step % period >= inkLength) continue;
            int x = startX + (int) Math.round(
                dx * (step / (double) steps));
            int y = startY + (int) Math.round(
                dy * (step / (double) steps));
            setBlack(image, x, y);
        }
    }

    private static void setBlack(
            BufferedImage image, int x, int y) {
        image.setRGB(x, y, Color.BLACK.getRGB());
    }

    private static void verifyLongNarrowLineArtifactCleanup()
            throws Exception {
        int width = 140;
        int height = 90;
        BufferedImage image = new BufferedImage(
            width, height, BufferedImage.TYPE_INT_RGB);
        Graphics2D graphics = image.createGraphics();
        try {
            graphics.setColor(Color.WHITE);
            graphics.fillRect(0, 0, width, height);
            graphics.setColor(Color.BLACK);

            // A long narrow closed pen stroke is annotation/hatching, not a
            // province. A compact nested region is covered by the preceding
            // preservation test and must continue to survive.
            graphics.fillRect(66, 10, 1, 70);
            graphics.fillRect(70, 10, 1, 70);
            graphics.fillRect(66, 10, 5, 1);
            graphics.fillRect(66, 79, 5, 1);
        } finally {
            graphics.dispose();
        }

        LineDrawingMapImporter importer =
            new LineDrawingMapImporter();
        importer.setBlackThreshold(110);
        importer.setMinRegionSize(1);
        importer.setSimplificationTolerance(1.0);
        importer.setBoundarySmoothness(0.9);

        LineDrawingMapImporter.Result result =
            importer.importImage(image);
        assertTrue(result.getDetectedRegions() == 2,
            "long narrow enclosure was not detected before cleanup");
        assertTrue(result.getArtifactRegions() == 1,
            "long narrow enclosure was not classified as line artifact");
        assertTrue(result.getOutputRegions() == 1,
            "long narrow line artifact was not merged");
        assertTrue(result.getPlots().size() == 1,
            "line artifact cleanup emitted a disconnected plot");
        assertCoverage(result.getPlots(), width, height);
    }

    private static void verifyLegitimateNarrowRegionsPreserved()
            throws Exception {
        int width = 180;
        int height = 430;
        BufferedImage image = new BufferedImage(
            width, height, BufferedImage.TYPE_INT_RGB);
        Graphics2D graphics = image.createGraphics();
        try {
            graphics.setColor(Color.WHITE);
            graphics.fillRect(0, 0, width, height);
            graphics.setColor(Color.BLACK);

            // A genuinely narrow inland province has a broad non-ink core.
            graphics.fillRect(70, 16, 2, 398);
            graphics.fillRect(119, 16, 2, 398);
            graphics.fillRect(70, 16, 51, 2);
            graphics.fillRect(70, 412, 51, 2);

            // A narrow region clipped by the canvas edge is also legitimate.
            graphics.fillRect(24, 0, 2, height);
        } finally {
            graphics.dispose();
        }

        LineDrawingMapImporter importer =
            new LineDrawingMapImporter();
        importer.setBlackThreshold(110);
        importer.setMinRegionSize(1);
        importer.setSimplificationTolerance(1.0);
        importer.setBoundarySmoothness(0.9);

        LineDrawingMapImporter.Result result =
            importer.importImage(image);
        assertTrue(result.getDetectedRegions() == 3,
            "legitimate narrow regions were not detected");
        assertTrue(result.getArtifactRegions() == 0,
            "a legitimate narrow or edge-clipped region was classified "
                + "as line artifact");
        assertTrue(result.getOutputRegions() == 3,
            "a legitimate narrow region was merged");
        assertCoverage(result.getPlots(), width, height);
    }

    private static void verifyDarkTerrainFillCleanup()
            throws Exception {
        int width = 240;
        int height = 150;
        BufferedImage image = new BufferedImage(
            width, height, BufferedImage.TYPE_INT_RGB);
        Graphics2D graphics = image.createGraphics();
        try {
            graphics.setColor(Color.WHITE);
            graphics.fillRect(0, 0, 160, height);
            graphics.setColor(new Color(48, 113, 192));
            graphics.fillRect(160, 0, width - 160, height);

            // Both shades are terrain artwork, not boundary ink or water.
            graphics.setColor(new Color(112, 112, 112));
            graphics.fillOval(12, 20, 72, 108);
            graphics.setColor(new Color(65, 65, 65));
            graphics.fillOval(78, 16, 72, 116);

            // This real province boundary crosses both dark terrain fills.
            graphics.setColor(Color.BLACK);
            graphics.fillRect(74, 0, 2, height);
            graphics.fillRect(158, 0, 2, height);
        } finally {
            graphics.dispose();
        }

        LineDrawingMapImporter importer =
            new LineDrawingMapImporter();
        importer.setBlackThreshold(96);
        importer.setMinRegionSize(1);
        importer.setSimplificationTolerance(1.0);
        importer.setBoundarySmoothness(0.9);

        LineDrawingMapImporter.Result result =
            importer.importImage(image);
        assertTrue(result.getDetectedRegions() == 3,
            "dark terrain fill created false raster regions: "
                + result.getDetectedRegions());
        assertTrue(result.getOutputRegions() == 3,
            "dark terrain cleanup removed a real land or sea region");
        assertTrue(result.getPlots().size() == 3,
            "dark terrain cleanup did not vectorize one-to-one");
        assertCoverage(result.getPlots(), width, height);
    }

    private static void verifyAdaptiveGrayBoundaryRecognition()
            throws Exception {
        int width = 240;
        int height = 160;
        BufferedImage image = new BufferedImage(
            width, height, BufferedImage.TYPE_INT_RGB);
        Graphics2D graphics = image.createGraphics();
        try {
            graphics.setColor(Color.WHITE);
            graphics.fillRect(0, 0, width, height);

            /*
             * The fill and the province outline deliberately use the same
             * gray. The fill is terrain artwork; the thin full-height stroke
             * is a real province boundary.
             */
            graphics.setColor(new Color(112, 112, 112));
            graphics.fillOval(18, 20, 76, 120);
            graphics.fillRect(126, 0, 2, height);
        } finally {
            graphics.dispose();
        }

        LineDrawingMapImporter importer =
            new LineDrawingMapImporter();
        importer.setBlackThreshold(96);
        importer.setMinRegionSize(1);
        importer.setSimplificationTolerance(1.0);
        importer.setBoundarySmoothness(0.9);

        LineDrawingMapImporter.Result result =
            importer.importImage(image);
        assertTrue(result.getDetectedRegions() == 2,
            "adaptive gray-line recognition lost the province boundary"
                + " or treated the terrain fill as a region: "
                + result.getDetectedRegions());
        assertTrue(result.getOutputRegions() == 2,
            "adaptive gray-line recognition changed the expected"
                + " output region count");
        assertTrue(result.getPlots().size() == 2,
            "adaptive gray-line recognition did not vectorize one-to-one");
        assertCoverage(result.getPlots(), width, height);
    }

    private static void verifyLightBoundaryInsideDarkTerrain()
            throws Exception {
        int width = 240;
        int height = 150;
        BufferedImage image = new BufferedImage(
            width, height, BufferedImage.TYPE_INT_RGB);
        Graphics2D graphics = image.createGraphics();
        try {
            graphics.setColor(new Color(112, 112, 112));
            graphics.fillRect(0, 0, 160, height);
            graphics.setColor(new Color(48, 113, 192));
            graphics.fillRect(160, 0, width - 160, height);

            // Terrain shading can leave a narrow white province boundary.
            graphics.setColor(Color.WHITE);
            graphics.fillRect(58, 0, 3, height);

            // A broad white land corridor is a surface, not boundary ink.
            graphics.fillRect(100, 0, 20, height);
        } finally {
            graphics.dispose();
        }

        LineDrawingMapImporter importer =
            new LineDrawingMapImporter();
        importer.setBlackThreshold(96);
        importer.setMinRegionSize(1);
        importer.setSimplificationTolerance(1.0);
        importer.setBoundarySmoothness(0.9);

        LineDrawingMapImporter.Result result =
            importer.importImage(image);
        assertTrue(result.getDetectedRegions() == 3,
            "narrow white terrain boundary was lost or broad white "
                + "surface was treated as ink: "
                + result.getDetectedRegions());
        assertTrue(result.getOutputRegions() == 3,
            "light terrain boundary changed the expected region count");
        assertTrue(result.getPlots().size() == 3,
            "light terrain boundary did not vectorize one-to-one");
        assertCoverage(result.getPlots(), width, height);
    }

    private static void verifyCurvedLightBoundaryInsideDarkTerrain()
            throws Exception {
        int width = 260;
        int height = 180;
        BufferedImage image = new BufferedImage(
            width, height, BufferedImage.TYPE_INT_RGB);
        Graphics2D graphics = image.createGraphics();
        try {
            graphics.setColor(new Color(112, 112, 112));
            graphics.fillRect(0, 0, width, height);

            /*
             * This is a light province border hidden in a dark terrain
             * surface. Its sides deliberately change slope so a horizontal,
             * vertical, or single 45-degree probe is insufficient.
             */
            graphics.setColor(Color.WHITE);
            graphics.setStroke(new BasicStroke(
                3.0f,
                BasicStroke.CAP_ROUND,
                BasicStroke.JOIN_ROUND));
            Path2D.Double border = new Path2D.Double();
            border.moveTo(28, 32);
            border.curveTo(58, 10, 108, 18, 132, 52);
            border.curveTo(158, 88, 152, 128, 116, 148);
            border.curveTo(78, 168, 38, 144, 30, 106);
            border.curveTo(22, 76, 18, 52, 28, 32);
            graphics.draw(border);

        } finally {
            graphics.dispose();
        }

        LineDrawingMapImporter importer = newLineImporter();
        importer.setBlackThreshold(96);
        LineDrawingMapImporter.Result result =
            importer.importImage(image);
        assertTrue(result.getDetectedRegions() == 2,
            "curved light terrain boundary was not recovered: "
                + result.getDetectedRegions());
        assertTrue(result.getOutputRegions() == 2,
            "curved light terrain boundary changed the expected "
                + "output region count");
        assertTrue(result.getPlots().size() == 2,
            "curved light terrain boundary did not vectorize one-to-one");
        assertCoverage(result.getPlots(), width, height);
    }

    private static void verifyDominantSurfaceSeparation()
            throws Exception {
        int width = 96;
        int height = 64;
        BufferedImage image = new BufferedImage(
            width, height, BufferedImage.TYPE_INT_RGB);
        Graphics2D graphics = image.createGraphics();
        try {
            graphics.setColor(Color.WHITE);
            graphics.fillRect(0, 0, width / 2, height);
            graphics.setColor(new Color(114, 161, 189));
            graphics.fillRect(width / 2, 0, width / 2, height);

            graphics.setColor(Color.BLACK);
            graphics.fillRect(width / 2 - 1, 0, 2, height);

            // Deliberate coastline gap: color domains must still not leak.
            graphics.setColor(Color.WHITE);
            graphics.fillRect(width / 2 - 1, height / 2, 1, 1);
            graphics.setColor(new Color(114, 161, 189));
            graphics.fillRect(width / 2, height / 2, 1, 1);

            // A pale river belongs to the white drawing surface and must
            // not be emitted as an extra water-shaped region.
            graphics.setColor(new Color(212, 231, 242));
            graphics.drawLine(8, 20, 38, 20);
        } finally {
            graphics.dispose();
        }

        LineDrawingMapImporter importer =
            new LineDrawingMapImporter();
        importer.setBlackThreshold(110);
        importer.setMinRegionSize(1);
        importer.setSimplificationTolerance(1.0);
        importer.setBoundarySmoothness(0.9);

        LineDrawingMapImporter.Result result =
            importer.importImage(image);
        assertTrue(result.getDetectedRegions() == 2,
            "a coastline gap joined the dominant land and water surfaces");
        assertTrue(result.getOutputRegions() == 2,
            "dominant surface separation emitted an unexpected region");
        assertTrue(result.getPlots().size() == 2,
            "surface-separated raster regions did not vectorize one-to-one");
        assertCoverage(result.getPlots(), width, height);
    }

    private static void verifySameColorWaterStrokeCleanup()
            throws Exception {
        int width = 160;
        int height = 100;
        BufferedImage image = new BufferedImage(
            width, height, BufferedImage.TYPE_INT_RGB);
        Graphics2D graphics = image.createGraphics();
        try {
            graphics.setColor(Color.WHITE);
            graphics.fillRect(0, 0, width, height);
            graphics.setColor(new Color(114, 161, 189));
            graphics.fillRect(84, 0, width - 84, height);

            graphics.setColor(Color.BLACK);
            graphics.fillRect(80, 0, 4, height);

            // The river uses exactly the sea color and is only two pixels
            // wide. It may act as boundary ink, but must not become a
            // separate narrow water region.
            graphics.setColor(new Color(114, 161, 189));
            graphics.fillRect(18, 30, 58, 2);
            graphics.fillRect(48, 20, 2, 30);

            // A broad inland lake with the same color must survive.
            graphics.fillRect(42, 66, 16, 16);
        } finally {
            graphics.dispose();
        }

        LineDrawingMapImporter importer =
            new LineDrawingMapImporter();
        importer.setBlackThreshold(110);
        importer.setMinRegionSize(1);
        importer.setSimplificationTolerance(1.0);
        importer.setBoundarySmoothness(0.9);

        LineDrawingMapImporter.Result result =
            importer.importImage(image);
        assertTrue(result.getDetectedRegions() == 3,
            "same-color river was emitted as an extra water region: "
                + result.getDetectedRegions());
        assertTrue(result.getOutputRegions() == 3,
            "same-color water cleanup changed the expected region count");
        assertTrue(result.getPlots().size() == 3,
            "same-color water cleanup split the source surfaces");

        int holeCount = 0;
        for (PlotObject plot : result.getPlots()) {
            holeCount += plot.getHoleCount();
        }
        assertTrue(holeCount == 1,
            "the broad inland lake was not retained as the only hole");
        assertCoverage(result.getPlots(), width, height);
    }

    private static void verifySameColorWaterBoundaryPreservation()
            throws Exception {
        int width = 160;
        int height = 100;
        BufferedImage image = new BufferedImage(
            width, height, BufferedImage.TYPE_INT_RGB);
        Graphics2D graphics = image.createGraphics();
        try {
            graphics.setColor(Color.WHITE);
            graphics.fillRect(0, 0, 84, height);
            graphics.setColor(new Color(114, 161, 189));
            graphics.fillRect(84, 0, width - 84, height);

            graphics.setColor(Color.BLACK);
            graphics.fillRect(80, 0, 4, height);

            // A same-color river crossing the full land surface is a
            // province boundary. Removing it would merge both banks.
            graphics.setColor(new Color(114, 161, 189));
            graphics.fillRect(39, 0, 2, height);
        } finally {
            graphics.dispose();
        }

        LineDrawingMapImporter importer =
            new LineDrawingMapImporter();
        importer.setBlackThreshold(110);
        importer.setMinRegionSize(1);
        importer.setSimplificationTolerance(1.0);
        importer.setBoundarySmoothness(0.9);

        LineDrawingMapImporter.Result result =
            importer.importImage(image);
        assertTrue(result.getDetectedRegions() == 3,
            "same-color river boundary merged its two land banks: "
                + result.getDetectedRegions());
        assertTrue(result.getOutputRegions() == 3,
            "same-color river boundary changed the expected region count");
        assertTrue(result.getPlots().size() == 3,
            "same-color river became a separate narrow plot");
        assertCoverage(result.getPlots(), width, height);
    }

    private static void assertCoverage(
            List<PlotObject> plots, int width, int height) {
        List<Polygon> polygons = toPolygons(plots);
        Geometry coverage = UnaryUnionOp.union(polygons);
        double expectedArea = (double) width * height;
        double summedArea = 0.0;
        for (Polygon polygon : polygons) {
            assertTrue(polygon.isValid(),
                "line drawing produced an invalid polygon");
            summedArea += polygon.getArea();
        }
        assertTrue(
            Math.abs(coverage.getArea() - expectedArea) < 1.0e-6,
            "vector coverage contains a gap: area="
                + coverage.getArea() + ", expected=" + expectedArea);
        assertTrue(
            Math.abs(summedArea - expectedArea) < 1.0e-6,
            "vector coverage contains an overlap: summed area="
                + summedArea + ", expected=" + expectedArea);
    }

    private static List<Polygon> toPolygons(
            List<PlotObject> plots) {
        List<Polygon> result = new ArrayList<>();
        for (PlotObject plot : plots) {
            LinearRing shell =
                toLinearRing(plot.getBoundaryPoints());
            List<List<Point2D.Double>> holes =
                plot.getHoleBoundaryPoints();
            LinearRing[] holeRings =
                new LinearRing[holes.size()];
            for (int i = 0; i < holes.size(); i++) {
                holeRings[i] = toLinearRing(holes.get(i));
            }
            result.add(
                GEOMETRY_FACTORY.createPolygon(shell, holeRings));
        }
        return result;
    }

    private static LinearRing toLinearRing(
            List<Point2D.Double> points) {
        Coordinate[] coordinates =
            new Coordinate[points.size() + 1];
        for (int i = 0; i < points.size(); i++) {
            Point2D.Double point = points.get(i);
            coordinates[i] =
                new Coordinate(point.x, point.y);
        }
        coordinates[points.size()] =
            new Coordinate(coordinates[0]);
        return GEOMETRY_FACTORY.createLinearRing(coordinates);
    }

    private static void assertTrue(
            boolean condition, String message) {
        if (!condition) {
            throw new AssertionError(message);
        }
    }
}
