package plotgenerator.test;

import java.awt.Color;
import java.awt.geom.Point2D;
import java.awt.image.BufferedImage;
import java.io.DataInputStream;
import java.io.File;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.zip.InflaterInputStream;

import javax.imageio.ImageIO;

import org.locationtech.jts.geom.Coordinate;
import org.locationtech.jts.geom.Geometry;
import org.locationtech.jts.geom.GeometryFactory;
import org.locationtech.jts.geom.LinearRing;
import org.locationtech.jts.geom.Polygon;
import org.locationtech.jts.operation.union.UnaryUnionOp;

import plotgenerator.core.PlotManager;
import plotgenerator.core.PlotObject;
import plotgenerator.importer.ParadoxMapImporter;
import plotgenerator.persistence.AoHMapExporter;

public final class AoHMapExporterDebug {

    private static final double GEOMETRY_EPSILON = 1.0e-7;
    private static final GeometryFactory GEOMETRY_FACTORY =
        new GeometryFactory();

    private AoHMapExporterDebug() {
    }

    public static void main(String[] args) throws Exception {
        Path tempDirectory = Files.createTempDirectory("plotgenerator-export-debug-");
        try {
            PlotManager plots = createHoleCoverage();
            List<Point2D.Double> originalOuter =
                plots.getPlot(8).getBoundaryPoints();
            List<Point2D.Double> originalHole =
                plots.getPlot(8).getHoleBoundaryPoints().get(0);

            Path whiteOutput = tempDirectory.resolve("white-map");
            AoHMapExporter whiteExporter = new AoHMapExporter();
            whiteExporter.exportToAoHFormat(
                plots,
                whiteOutput.toFile(),
                "WhiteDebug",
                AoHMapExporter.ExportSettings.white(10, 5, 2, 2));

            assertOriginalUnchanged(plots, originalOuter, originalHole);
            assertProvinceAndCutCoordinates(whiteOutput);
            assertWhiteTiles(whiteOutput);
            assertProvinceImage(whiteOutput);
            assertScaleHole(whiteOutput.resolve("data/scales/1/0"));

            testCoordinatedScaleCoverage(tempDirectory);
            testParadoxEnclavesAndNestedRenderOrder(tempDirectory);

            Path sourcePng = tempDirectory.resolve("background.png");
            BufferedImage source = createPatternImage(20, 10);
            assertTrue(ImageIO.write(source, "png", sourcePng.toFile()),
                "PNG writer is unavailable");

            Path pngOutput = tempDirectory.resolve("png-map");
            AoHMapExporter pngExporter = new AoHMapExporter();
            pngExporter.setExportScaleFiles(false);
            pngExporter.exportToAoHFormat(
                plots,
                pngOutput.toFile(),
                "PngDebug",
                AoHMapExporter.ExportSettings.png(
                    10, 5, 2, 2, sourcePng.toFile()));
            assertPngTilesMatch(source, pngOutput.resolve("background/main"));
            assertPngTilesMatch(source, pngOutput.resolve("background/mapEditor"));

            Path wrongPng = tempDirectory.resolve("wrong-size.png");
            assertTrue(
                ImageIO.write(createPatternImage(19, 10), "png", wrongPng.toFile()),
                "PNG writer is unavailable");
            // 底图尺寸与导出尺寸不同时不再报错，而是自动缩放到导出尺寸
            Path scaledOutput = tempDirectory.resolve("scaled-map");
            new AoHMapExporter().exportToAoHFormat(
                plots,
                scaledOutput.toFile(),
                "ScaledDebug",
                AoHMapExporter.ExportSettings.png(
                    10, 5, 2, 2, wrongPng.toFile()));
            File scaledTile =
                scaledOutput.resolve("background/main/0_0.png").toFile();
            assertTrue(scaledTile.isFile(),
                "scaled background tile was not written");
            BufferedImage scaledImage = ImageIO.read(scaledTile);
            assertTrue(scaledImage != null
                    && scaledImage.getWidth() == 10
                    && scaledImage.getHeight() == 5,
                "scaled background tile has wrong dimensions");

            System.out.println(
                "[PASS] AoH exporter scaling, coordinated masks, holes, "
                    + "Paradox enclaves, nested render order, Cut data and backgrounds");
        } finally {
            deleteRecursively(tempDirectory);
        }
    }

    private static PlotManager createHoleCoverage() {
        PlotManager manager = new PlotManager();

        PlotObject inner = new PlotObject(42);
        inner.setName("Inner");
        inner.setColorRGB(0x3366CC);
        inner.setBoundaryPoints(rectangle(13, 23, 17, 27));
        inner.addNeighbor(8);
        manager.addPlot(inner);

        PlotObject outer = new PlotObject(8);
        outer.setName("Outer");
        outer.setColorRGB(0xCC3333);
        outer.setBoundaryPoints(rectangle(10, 20, 20, 30));
        outer.setHoleBoundaryPoints(List.of(rectangle(13, 23, 17, 27)));
        outer.addNeighbor(42);
        manager.addPlot(outer);
        return manager;
    }

    private static void testCoordinatedScaleCoverage(Path tempDirectory)
            throws Exception {
        PlotManager plots = createCoordinatedCoverage();
        List<Point2D.Double> originalLeft =
            plots.getPlot(100).getBoundaryPoints();
        List<Point2D.Double> originalInner =
            plots.getPlot(300).getBoundaryPoints();
        List<Point2D.Double> originalTiny =
            plots.getPlot(400).getBoundaryPoints();

        Path output = tempDirectory.resolve("coordinated-scale-map");
        new AoHMapExporter().exportToAoHFormat(
            plots,
            output.toFile(),
            "CoordinatedScaleDebug",
            AoHMapExporter.ExportSettings.white(60, 30, 1, 1));

        assertRingEquals(
            originalLeft, plots.getPlot(100).getBoundaryPoints(),
            "coordinated scale export mutated the left province");
        assertRingEquals(
            originalInner, plots.getPlot(300).getBoundaryPoints(),
            "coordinated scale export mutated the enclosed province");
        assertRingEquals(
            originalTiny, plots.getPlot(400).getBoundaryPoints(),
            "coordinated scale export mutated the tiny province");

        List<int[][]> provinceRings = loadPointSeries(
            output.resolve("data/ProvincePoints"), "ProvincePoints");
        List<int[][]> cutRings = loadPointSeries(
            output.resolve("data/ProvincePoints_Cut"), "ProvincePoints_Cut");
        assertTrue(provinceRings.size() == 4,
            "coordinated coverage province count is incorrect");
        assertTrue(cutRings.isEmpty(),
            "coordinated coverage still emits global Cut rings");
        int[][] rightRing = provinceRings.get(0);
        int[][] leftRing = provinceRings.get(1);
        assertTrue(!contains(leftRing, 10.5, 10.5),
            "left province ring still covers its enclosed hole");
        assertTrue(contains(leftRing, 3.0, 1.0),
            "left province ring lost its own interior");
        assertTrue(contains(rightRing, 30.0, 15.0),
            "right province ring lost its own interior");
        assertTrue(containsValue(rightRing[0], 36)
                && containsValue(rightRing[1], 12),
            "right province tiny hole was not folded into its ring");
        assertTrue(contains(provinceRings.get(2), 10.5, 10.5),
            "enclosed province ring lost its interior");

        int[] hitCounts = new int[60 * 30];
        for (int provinceIndex = 0;
                provinceIndex < provinceRings.size();
                provinceIndex++) {
            ScaleMask mask = readScaleMask(
                output.resolve("data/scales/1/" + provinceIndex));
            assertTrue(mask.foregroundPixels > 0,
                "province " + provinceIndex + " has an empty scale mask");

            int[][] ring = provinceRings.get(provinceIndex);
            int offsetX = minimum(ring[0]);
            int offsetY = minimum(ring[1]);
            for (int y = 0; y < mask.height; y++) {
                for (int x = 0; x < mask.width; x++) {
                    if ((mask.pixels[y * mask.width + x] & 0xFF) == 0) {
                        continue;
                    }
                    int mapX = offsetX + x;
                    int mapY = offsetY + y;
                    assertTrue(
                        mapX >= 0 && mapX < 60 && mapY >= 0 && mapY < 30,
                        "scale mask extends outside the map canvas");
                    hitCounts[mapY * 60 + mapX]++;
                }
            }
        }

        for (int y = 0; y < 30; y++) {
            for (int x = 0; x < 60; x++) {
                int hits = hitCounts[y * 60 + x];
                assertTrue(hits == 1,
                    "coordinated scale masks do not have exactly one owner at "
                        + x + "," + y + ": " + hits);
            }
        }
    }

    private static PlotManager createCoordinatedCoverage() {
        PlotManager manager = new PlotManager();
        List<Point2D.Double> divider = List.of(
            new Point2D.Double(19, 0),
            new Point2D.Double(17, 3),
            new Point2D.Double(21, 6),
            new Point2D.Double(16, 9),
            new Point2D.Double(22, 12),
            new Point2D.Double(18, 16),
            new Point2D.Double(20, 20));
        List<Point2D.Double> innerRing = rectangle(4, 4, 10, 10);
        List<Point2D.Double> tinyRing = List.of(
            new Point2D.Double(24.00, 8.00),
            new Point2D.Double(24.18, 8.05),
            new Point2D.Double(24.05, 8.20));

        List<Point2D.Double> leftRing = new ArrayList<>();
        leftRing.add(new Point2D.Double(0, 0));
        leftRing.addAll(divider);
        leftRing.add(new Point2D.Double(0, 20));

        List<Point2D.Double> rightRing = new ArrayList<>();
        rightRing.add(divider.get(0));
        rightRing.add(new Point2D.Double(40, 0));
        rightRing.add(new Point2D.Double(40, 20));
        for (int i = divider.size() - 1; i >= 1; i--) {
            rightRing.add(divider.get(i));
        }

        PlotObject left = new PlotObject(100);
        left.setName("CurvedLeft");
        left.setColorRGB(0xA84040);
        left.setBoundaryPoints(leftRing);
        left.setHoleBoundaryPoints(List.of(innerRing));
        manager.addPlot(left);

        PlotObject right = new PlotObject(200);
        right.setName("CurvedRight");
        right.setColorRGB(0x4080A8);
        right.setBoundaryPoints(rightRing);
        right.setHoleBoundaryPoints(List.of(tinyRing));
        manager.addPlot(right);

        PlotObject inner = new PlotObject(300);
        inner.setName("Enclosed");
        inner.setColorRGB(0x40A860);
        inner.setBoundaryPoints(innerRing);
        manager.addPlot(inner);

        PlotObject tiny = new PlotObject(400);
        tiny.setName("Tiny");
        tiny.setColorRGB(0xD0B030);
        tiny.setBoundaryPoints(tinyRing);
        manager.addPlot(tiny);
        return manager;
    }

    private static void testParadoxEnclavesAndNestedRenderOrder(
            Path tempDirectory) throws Exception {
        int width = 40;
        int height = 24;
        int outerRgb = 0xB04040;
        int enclaveRgb = 0x40A060;
        int nestedRgb = 0x4060B0;
        BufferedImage bitmap =
            new BufferedImage(width, height, BufferedImage.TYPE_INT_RGB);

        fillRectangle(bitmap, 0, 0, width, height, outerRgb);
        fillRectangle(bitmap, 4, 4, 13, 13, enclaveRgb);
        fillRectangle(bitmap, 18, 5, 24, 11, enclaveRgb);
        fillRectangle(bitmap, 28, 14, 35, 21, enclaveRgb);
        fillRectangle(bitmap, 7, 7, 10, 10, nestedRgb);

        Path bitmapPath = tempDirectory.resolve("nested-enclaves.bmp");
        Path definitionPath =
            tempDirectory.resolve("nested-enclaves-definition.csv");
        assertTrue(ImageIO.write(bitmap, "bmp", bitmapPath.toFile()),
            "BMP writer is unavailable");
        Files.writeString(
            definitionPath,
            hoi4DefinitionLine(10, outerRgb, "land", "plains")
                + hoi4DefinitionLine(20, enclaveRgb, "land", "forest")
                + hoi4DefinitionLine(30, nestedRgb, "land", "hills"),
            StandardCharsets.UTF_8);

        ParadoxMapImporter importer = new ParadoxMapImporter();
        importer.loadHOI4Definition(definitionPath.toFile());
        importer.loadProvinceImage(bitmapPath.toFile());
        importer.setBoundarySmoothness(0.45);
        importer.setMinProvinceSize(1);
        importer.setColorMatchThreshold(0);
        List<PlotObject> imported = importer.extractProvinces();

        List<PlotObject> outerPieces = plotsByProvinceId(imported, 10);
        List<PlotObject> enclavePieces = plotsByProvinceId(imported, 20);
        List<PlotObject> nestedPieces = plotsByProvinceId(imported, 30);
        assertTrue(outerPieces.size() > 1,
            "enclosing province was not decomposed around its holes");
        assertTrue(enclavePieces.size() > 3,
            "enclave containing the nested province was not decomposed");
        assertTrue(nestedPieces.size() == 1,
            "nested source province should remain one single-ring piece");
        for (PlotObject plot : imported) {
            assertTrue(plot.getHoleCount() == 0,
                "Paradox import left a hole on plot " + plot.getId());
            assertPieceMetadata(imported, plot);
        }

        Set<Integer> enclaveRegions = sourceRegionIds(enclavePieces);
        assertTrue(enclaveRegions.size() == 3,
            "same-color disconnected enclaves lost source component identity");
        for (PlotObject enclave : enclavePieces) {
            assertTrue(Integer.valueOf(3).equals(
                    enclave.getProperty("provinceComponentCount")),
                "same-color enclave component metadata is incomplete");
        }

        assertGeometricNeighborIntegrity(imported);
        for (Integer enclaveRegion : enclaveRegions) {
            assertTrue(regionsAreNeighbors(
                    imported,
                    sourceRegionIds(outerPieces).iterator().next(),
                    enclaveRegion),
                "outer province is not adjacent to enclave region "
                    + enclaveRegion);
        }
        int nestedRegion = sourceRegionIds(nestedPieces).iterator().next();
        boolean nestedTouchesEnclave = false;
        for (Integer enclaveRegion : enclaveRegions) {
            if (regionsAreNeighbors(imported, nestedRegion, enclaveRegion)) {
                nestedTouchesEnclave = true;
                break;
            }
        }
        assertTrue(nestedTouchesEnclave,
            "nested province lost adjacency to its enclosing enclave");

        PlotManager manager = new PlotManager();
        for (PlotObject plot : imported) {
            manager.addPlot(plot);
        }

        Path output = tempDirectory.resolve("nested-enclave-map");
        new AoHMapExporter().exportToAoHFormat(
            manager,
            output.toFile(),
            "NestedEnclaveDebug",
            AoHMapExporter.ExportSettings.white(width, height, 1, 1));

        List<int[][]> rings = loadPointSeries(
            output.resolve("data/ProvincePoints"), "ProvincePoints");
        List<int[][]> cutRings = loadPointSeries(
            output.resolve("data/ProvincePoints_Cut"),
            "ProvincePoints_Cut");
        assertTrue(rings.size() == imported.size(),
            "AoH ProvincePoints lost one or more decomposed pieces");
        assertTrue(cutRings.isEmpty(),
            "Paradox single-ring export still emitted ProvincePoints_Cut data");

        int[] geometryOwners = assertUniqueProvincePointOwnership(
            rings, imported, width, height,
            "full AoH export");
        List<PlotObject> exportedPlots = matchRingsToPlots(rings, imported);
        assertOwnerColor(
            geometryOwners, exportedPlots, width, 1, 1, outerRgb);
        assertOwnerColor(
            geometryOwners, exportedPlots, width, 5, 5, enclaveRgb);
        assertOwnerColor(
            geometryOwners, exportedPlots, width, 19, 6, enclaveRgb);
        assertOwnerColor(
            geometryOwners, exportedPlots, width, 29, 15, enclaveRgb);
        assertOwnerColor(
            geometryOwners, exportedPlots, width, 8, 8, nestedRgb);
        int[] scaleOwners = loadScaleOwners(output, rings, width, height);
        for (int pixelIndex = 0; pixelIndex < geometryOwners.length; pixelIndex++) {
            assertTrue(scaleOwners[pixelIndex] == geometryOwners[pixelIndex],
                "scale owner differs from ProvincePoints owner at pixel "
                    + pixelIndex);
        }

        Path plotDataOutput =
            tempDirectory.resolve("nested-enclave-plot-data");
        new AoHMapExporter().exportPlotDataFiles(
            manager, plotDataOutput.toFile());
        List<int[][]> plotDataRings = loadPointSeries(
            plotDataOutput.resolve("data/ProvincePoints"),
            "ProvincePoints");
        List<int[][]> plotDataCutRings = loadPointSeries(
            plotDataOutput.resolve("data/ProvincePoints_Cut"),
            "ProvincePoints_Cut");
        assertTrue(plotDataRings.size() == imported.size(),
            "plot-data-only export lost decomposed pieces");
        assertTrue(plotDataCutRings.isEmpty(),
            "plot-data-only export emitted obsolete Cut rings");
        int[] plotDataOwners = assertUniqueProvincePointOwnership(
            plotDataRings, imported, width, height,
            "plot-data-only export");
        List<PlotObject> plotDataOrder =
            matchRingsToPlots(plotDataRings, imported);
        assertOwnerColor(
            plotDataOwners, plotDataOrder, width, 8, 8, nestedRgb);
    }

    private static PlotManager assignAdversarialIds(
            List<PlotObject> plots,
            PlotObject outer,
            List<PlotObject> enclaves,
            PlotObject nested) {
        PlotObject first = findPlotByBounds(enclaves, 4, 4, 13, 13);
        PlotObject second = findPlotByBounds(enclaves, 18, 5, 24, 11);
        PlotObject third = findPlotByBounds(enclaves, 28, 14, 35, 21);
        List<PlotObject> ordered = List.of(nested, second, third, first, outer);
        int[] ids = {0, 100, 200, 300, 900};

        java.util.Map<Integer, Integer> remappedIds = new java.util.HashMap<>();
        for (int i = 0; i < ordered.size(); i++) {
            remappedIds.put(ordered.get(i).getId(), ids[i]);
        }
        for (PlotObject plot : plots) {
            List<Integer> neighbors = new ArrayList<>();
            for (Integer oldNeighbor : plot.getNeighbors()) {
                Integer newNeighbor = remappedIds.get(oldNeighbor);
                if (newNeighbor != null) {
                    neighbors.add(newNeighbor);
                }
            }
            plot.setNeighbors(neighbors);
            plot.setId(remappedIds.get(plot.getId()));
        }

        PlotManager manager = new PlotManager();
        for (PlotObject plot : plots) {
            manager.addPlot(plot);
        }
        return manager;
    }

    private static String hoi4DefinitionLine(
            int provinceId, int rgb, String type, String terrain) {
        return provinceId + ";"
            + ((rgb >>> 16) & 0xFF) + ";"
            + ((rgb >>> 8) & 0xFF) + ";"
            + (rgb & 0xFF) + ";"
            + type + ";false;" + terrain + ";1\n";
    }

    private static void fillRectangle(
            BufferedImage image,
            int minX,
            int minY,
            int maxX,
            int maxY,
            int rgb) {
        for (int y = minY; y < maxY; y++) {
            for (int x = minX; x < maxX; x++) {
                image.setRGB(x, y, rgb);
            }
        }
    }

    private static List<PlotObject> plotsByProvinceId(
            List<PlotObject> plots, int provinceId) {
        List<PlotObject> matches = new ArrayList<>();
        for (PlotObject plot : plots) {
            if (Integer.valueOf(provinceId).equals(
                    plot.getProperty("provinceId"))) {
                matches.add(plot);
            }
        }
        return matches;
    }

    private static Set<Integer> sourceRegionIds(List<PlotObject> plots) {
        Set<Integer> regionIds = new HashSet<>();
        for (PlotObject plot : plots) {
            Object value = plot.getProperty("sourceRegionId");
            assertTrue(value instanceof Number,
                "plot is missing sourceRegionId metadata");
            regionIds.add(((Number) value).intValue());
        }
        return regionIds;
    }

    private static void assertPieceMetadata(
            List<PlotObject> plots, PlotObject target) {
        int sourceRegionId =
            ((Number) target.getProperty("sourceRegionId")).intValue();
        List<PlotObject> sameRegion = new ArrayList<>();
        for (PlotObject plot : plots) {
            Object value = plot.getProperty("sourceRegionId");
            if (value instanceof Number
                    && ((Number) value).intValue() == sourceRegionId) {
                sameRegion.add(plot);
            }
        }

        assertTrue(Integer.valueOf(sameRegion.size()).equals(
                target.getProperty("provincePieceCount")),
            "provincePieceCount is incorrect for source region "
                + sourceRegionId);
        Set<Integer> pieceIndexes = new HashSet<>();
        for (PlotObject piece : sameRegion) {
            Object value = piece.getProperty("provincePieceIndex");
            assertTrue(value instanceof Number,
                "piece is missing provincePieceIndex metadata");
            pieceIndexes.add(((Number) value).intValue());
        }
        assertTrue(pieceIndexes.size() == sameRegion.size(),
            "piece indexes are not unique for source region "
                + sourceRegionId);
    }

    private static void assertGeometricNeighborIntegrity(
            List<PlotObject> plots) {
        Map<Integer, PlotObject> byId = new HashMap<>();
        Map<Integer, Polygon> polygons = new HashMap<>();
        for (PlotObject plot : plots) {
            byId.put(plot.getId(), plot);
            Polygon polygon = toPolygon(plot);
            assertTrue(polygon.isValid(),
                "decomposed plot is invalid: " + plot.getId());
            polygons.put(plot.getId(), polygon);
        }

        for (PlotObject plot : plots) {
            int sourceRegionId =
                ((Number) plot.getProperty("sourceRegionId")).intValue();
            boolean hasSameRegionNeighbor = false;
            for (Integer neighborId : plot.getNeighbors()) {
                PlotObject neighbor = byId.get(neighborId);
                assertTrue(neighbor != null,
                    "plot references missing neighbor " + neighborId);
                assertTrue(neighbor.getNeighbors().contains(plot.getId()),
                    "neighbor relation is not symmetric: "
                        + plot.getId() + "/" + neighborId);
                double sharedLength = polygons.get(plot.getId())
                    .getBoundary()
                    .intersection(polygons.get(neighborId).getBoundary())
                    .getLength();
                assertTrue(sharedLength > GEOMETRY_EPSILON,
                    "geometric neighbor pair does not share an edge: "
                        + plot.getId() + "/" + neighborId);
                Object neighborRegion = neighbor.getProperty("sourceRegionId");
                if (neighborRegion instanceof Number
                        && ((Number) neighborRegion).intValue()
                            == sourceRegionId) {
                    hasSameRegionNeighbor = true;
                }
            }

            Object pieceCount = plot.getProperty("provincePieceCount");
            if (pieceCount instanceof Number
                    && ((Number) pieceCount).intValue() > 1) {
                assertTrue(hasSameRegionNeighbor,
                    "decomposed piece is disconnected from its source region: "
                        + plot.getId());
            }
        }
    }

    private static boolean regionsAreNeighbors(
            List<PlotObject> plots, int firstRegion, int secondRegion) {
        Map<Integer, PlotObject> byId = new HashMap<>();
        for (PlotObject plot : plots) {
            byId.put(plot.getId(), plot);
        }
        for (PlotObject plot : plots) {
            Object region = plot.getProperty("sourceRegionId");
            if (!(region instanceof Number)
                    || ((Number) region).intValue() != firstRegion) {
                continue;
            }
            for (Integer neighborId : plot.getNeighbors()) {
                PlotObject neighbor = byId.get(neighborId);
                Object neighborRegion = neighbor == null
                    ? null : neighbor.getProperty("sourceRegionId");
                if (neighborRegion instanceof Number
                        && ((Number) neighborRegion).intValue()
                            == secondRegion) {
                    return true;
                }
            }
        }
        return false;
    }

    private static int[] assertUniqueProvincePointOwnership(
            List<int[][]> rings,
            List<PlotObject> plots,
            int width,
            int height,
            String label) {
        List<PlotObject> exportOrder = matchRingsToPlots(rings, plots);
        assertTrue(exportOrder.size() == rings.size(),
            label + " plot/ring count differs");

        List<Polygon> polygons = new ArrayList<>(rings.size());
        double summedArea = 0.0;
        for (int ringIndex = 0; ringIndex < rings.size(); ringIndex++) {
            Polygon polygon = toPolygon(rings.get(ringIndex));
            assertTrue(polygon.isValid(),
                label + " contains invalid exported ring " + ringIndex);
            polygons.add(polygon);
            summedArea += polygon.getArea();
        }
        for (int first = 0; first < polygons.size(); first++) {
            for (int second = first + 1;
                    second < polygons.size();
                    second++) {
                double overlap =
                    polygons.get(first).intersection(polygons.get(second))
                        .getArea();
                assertTrue(overlap <= GEOMETRY_EPSILON,
                    label + " has geometry overlap "
                        + first + "/" + second + ": " + overlap);
            }
        }
        Geometry union = UnaryUnionOp.union(polygons);
        assertTrue(Math.abs(summedArea - union.getArea())
                <= GEOMETRY_EPSILON,
            label + " has hidden positive-area overlap");
        assertTrue(Math.abs(union.getArea() - (double) width * height)
                <= GEOMETRY_EPSILON,
            label + " no longer covers the complete map");

        int[] owners = new int[width * height];
        for (int y = 0; y < height; y++) {
            for (int x = 0; x < width; x++) {
                int firstHit = -1;
                int lastHit = -1;
                int hitCount = 0;
                for (int ringIndex = 0; ringIndex < rings.size(); ringIndex++) {
                    if (!contains(
                            rings.get(ringIndex), x + 0.5, y + 0.5)) {
                        continue;
                    }
                    if (firstHit < 0) firstHit = ringIndex;
                    lastHit = ringIndex;
                    hitCount++;
                }
                assertTrue(hitCount == 1,
                    label + " pixel does not have exactly one geometry owner at "
                        + x + "," + y + ": " + hitCount);
                assertTrue(firstHit == lastHit,
                    label + " depends on first-hit/last-hit order at "
                        + x + "," + y);
                owners[y * width + x] = firstHit;
            }
        }
        return owners;
    }

    private static void assertOwnerColor(
            int[] owners,
            List<PlotObject> exportOrder,
            int width,
            int x,
            int y,
            int expectedRgb) {
        int owner = owners[y * width + x];
        int actualRgb =
            exportOrder.get(owner).getColorRGB() & 0xFFFFFF;
        assertTrue(actualRgb == expectedRgb,
            "representative point has wrong owner at "
                + x + "," + y
                + ": expected=#" + String.format("%06X", expectedRgb)
                + ", actual=#" + String.format("%06X", actualRgb));
    }

    private static List<PlotObject> matchRingsToPlots(
            List<int[][]> rings, List<PlotObject> plots) {
        List<PlotObject> matches = new ArrayList<>(rings.size());
        Set<Integer> usedPlotIds = new HashSet<>();
        for (int[][] ring : rings) {
            PlotObject matched = null;
            for (PlotObject plot : plots) {
                if (usedPlotIds.contains(plot.getId())) continue;
                if (sameRoundedRing(ring, plot.getBoundaryPoints())) {
                    assertTrue(matched == null,
                        "exported ring matches more than one source plot");
                    matched = plot;
                }
            }
            assertTrue(matched != null,
                "exported ring does not match any source plot");
            matches.add(matched);
            usedPlotIds.add(matched.getId());
        }
        return matches;
    }

    private static boolean sameRoundedRing(
            int[][] exported, List<Point2D.Double> source) {
        int[] xs = exported[0];
        int[] ys = exported[1];
        if (xs.length != source.size() || ys.length != source.size()) {
            return false;
        }
        for (int start = 0; start < source.size(); start++) {
            if (Math.round(source.get(start).x) != xs[0]
                    || Math.round(source.get(start).y) != ys[0]) {
                continue;
            }
            boolean forward = true;
            boolean reverse = true;
            for (int offset = 0; offset < source.size(); offset++) {
                Point2D.Double forwardPoint =
                    source.get((start + offset) % source.size());
                int reverseIndex =
                    (start - offset + source.size()) % source.size();
                Point2D.Double reversePoint = source.get(reverseIndex);
                if (Math.round(forwardPoint.x) != xs[offset]
                        || Math.round(forwardPoint.y) != ys[offset]) {
                    forward = false;
                }
                if (Math.round(reversePoint.x) != xs[offset]
                        || Math.round(reversePoint.y) != ys[offset]) {
                    reverse = false;
                }
            }
            if (forward || reverse) return true;
        }
        return false;
    }

    private static boolean contains(int[][] ring, double x, double y) {
        int[] xs = ring[0];
        int[] ys = ring[1];
        boolean inside = false;
        for (int i = 0, j = xs.length - 1; i < xs.length; j = i++) {
            if (((ys[i] > y) != (ys[j] > y))
                    && x < (double) (xs[j] - xs[i]) * (y - ys[i])
                        / (ys[j] - ys[i]) + xs[i]) {
                inside = !inside;
            }
        }
        return inside;
    }

    private static Polygon toPolygon(PlotObject plot) {
        List<Point2D.Double> points = plot.getBoundaryPoints();
        Coordinate[] coordinates = new Coordinate[points.size() + 1];
        for (int i = 0; i < points.size(); i++) {
            coordinates[i] =
                new Coordinate(points.get(i).x, points.get(i).y);
        }
        coordinates[coordinates.length - 1] =
            new Coordinate(coordinates[0]);
        LinearRing shell =
            GEOMETRY_FACTORY.createLinearRing(coordinates);
        return GEOMETRY_FACTORY.createPolygon(shell);
    }

    private static Polygon toPolygon(int[][] ring) {
        int[] xs = ring[0];
        int[] ys = ring[1];
        Coordinate[] coordinates = new Coordinate[xs.length + 1];
        for (int i = 0; i < xs.length; i++) {
            coordinates[i] = new Coordinate(xs[i], ys[i]);
        }
        coordinates[coordinates.length - 1] =
            new Coordinate(coordinates[0]);
        return GEOMETRY_FACTORY.createPolygon(
            GEOMETRY_FACTORY.createLinearRing(coordinates));
    }

    private static PlotObject onlyPlotByProvinceId(
            List<PlotObject> plots, int provinceId) {
        List<PlotObject> matches = plotsByProvinceId(plots, provinceId);
        assertTrue(matches.size() == 1,
            "expected exactly one component for source province " + provinceId);
        return matches.get(0);
    }

    private static PlotObject findPlotByBounds(
            List<PlotObject> plots,
            int minX,
            int minY,
            int maxX,
            int maxY) {
        for (PlotObject plot : plots) {
            java.awt.geom.Rectangle2D bounds = plot.getBounds();
            if (bounds != null
                    && Math.round(bounds.getMinX()) == minX
                    && Math.round(bounds.getMinY()) == minY
                    && Math.round(bounds.getMaxX()) == maxX
                    && Math.round(bounds.getMaxY()) == maxY) {
                return plot;
            }
        }
        throw new AssertionError(
            "plot bounds not found: "
                + minX + "," + minY + "-" + maxX + "," + maxY);
    }

    private static int findRingByBounds(
            List<int[][]> rings,
            int minX,
            int minY,
            int maxX,
            int maxY) {
        for (int i = 0; i < rings.size(); i++) {
            int[][] ring = rings.get(i);
            if (minimum(ring[0]) == minX
                    && minimum(ring[1]) == minY
                    && maximum(ring[0]) == maxX
                    && maximum(ring[1]) == maxY) {
                return i;
            }
        }
        throw new AssertionError(
            "ProvincePoints ring bounds not found: "
                + minX + "," + minY + "-" + maxX + "," + maxY);
    }

    private static int[] loadScaleOwners(
            Path output,
            List<int[][]> rings,
            int width,
            int height) throws IOException {
        int[] owners = new int[width * height];
        java.util.Arrays.fill(owners, -1);
        for (int provinceIndex = 0;
                provinceIndex < rings.size();
                provinceIndex++) {
            ScaleMask mask = readScaleMask(
                output.resolve("data/scales/1/" + provinceIndex));
            int offsetX = minimum(rings.get(provinceIndex)[0]);
            int offsetY = minimum(rings.get(provinceIndex)[1]);
            for (int y = 0; y < mask.height; y++) {
                for (int x = 0; x < mask.width; x++) {
                    if ((mask.pixels[y * mask.width + x] & 0xFF) == 0) {
                        continue;
                    }
                    int mapX = offsetX + x;
                    int mapY = offsetY + y;
                    assertTrue(
                        mapX >= 0 && mapX < width
                            && mapY >= 0 && mapY < height,
                        "scale mask extends outside nested enclave canvas");
                    int pixelIndex = mapY * width + mapX;
                    assertTrue(owners[pixelIndex] < 0,
                        "nested enclave scale masks overlap at "
                            + mapX + "," + mapY);
                    owners[pixelIndex] = provinceIndex;
                }
            }
        }
        return owners;
    }

    private static List<Point2D.Double> rectangle(
            double minX, double minY, double maxX, double maxY) {
        return List.of(
            new Point2D.Double(minX, minY),
            new Point2D.Double(maxX, minY),
            new Point2D.Double(maxX, maxY),
            new Point2D.Double(minX, maxY));
    }

    private static void assertOriginalUnchanged(
            PlotManager plots,
            List<Point2D.Double> originalOuter,
            List<Point2D.Double> originalHole) {
        assertRingEquals(
            originalOuter, plots.getPlot(8).getBoundaryPoints(),
            "export mutated the original outer ring");
        assertRingEquals(
            originalHole, plots.getPlot(8).getHoleBoundaryPoints().get(0),
            "export mutated the original hole ring");
        assertTrue(plots.getPlot(42) != null,
            "export mutated the original sparse plot IDs");
    }

    private static void assertProvinceAndCutCoordinates(Path output)
            throws IOException {
        String provincePoints = Files.readString(
            output.resolve("data/ProvincePoints/ProvincePoints.json"),
            StandardCharsets.UTF_8);
        String cutPoints = Files.readString(
            output.resolve("data/ProvincePoints_Cut/ProvincePoints_Cut.json"),
            StandardCharsets.UTF_8);
        String provinceDetails = Files.readString(
            output.resolve("data/ProvinceDetails.json"),
            StandardCharsets.UTF_8);
        String neighbors = Files.readString(
            output.resolve(
                "data/ProvinceNeighboringProvinces/"
                    + "ProvinceNeighboringProvinces.json"),
            StandardCharsets.UTF_8);

        List<int[][]> provinceRings = loadPointSeries(
            output.resolve("data/ProvincePoints"), "ProvincePoints");
        List<int[][]> cutRings = loadPointSeries(
            output.resolve("data/ProvincePoints_Cut"), "ProvincePoints_Cut");
        assertTrue(countOccurrences(provincePoints, "pX:[") == 2,
            "ProvincePoints entry count is not equal to the plot count");
        assertTrue(countOccurrences(cutPoints, "pX:[") == 0 && cutRings.isEmpty(),
            "ProvincePoints_Cut should be empty after folding holes into rings");
        int[][] outer = provinceRings.get(0);
        assertTrue(minimum(outer[0]) == 0 && maximum(outer[0]) == 20,
            "outer X coordinates were not scaled to the target width");
        assertTrue(minimum(outer[1]) == 0 && maximum(outer[1]) == 10,
            "outer Y coordinates were not scaled to the target height");
        assertTrue(containsValue(outer[0], 6)
                && containsValue(outer[0], 14)
                && containsValue(outer[1], 3)
                && containsValue(outer[1], 7),
            "hole ring vertices were not folded into the outer ring");
        assertTrue(!contains(outer, 10.0, 5.0),
            "folded outer ring still covers the hole interior");
        assertTrue(contains(outer, 2.0, 2.0),
            "folded outer ring lost its own interior");
        assertTrue(
            provinceDetails.contains("{pid:0,")
                && provinceDetails.contains("{pid:1,")
                && !provinceDetails.contains("pid:8")
                && !provinceDetails.contains("pid:42"),
            "sparse source IDs were not normalized for AoH3");
        assertTrue(
            countOccurrences(neighbors, "{pid:") == 1
                && neighbors.contains("{pid:0,wp:1,"),
            "shared-border connection was not exported with normalized IDs");
        assertClosedIntegerRingEquivalent(
            new int[][]{
                {6, 14, 14, 6, 6},
                {3, 3, 7, 7, 3}},
            parseConnectionRing(neighbors),
            "closed shared-border geometry was not exported as one ring");
    }

    private static void assertWhiteTiles(Path output) throws IOException {
        for (String directory : List.of("main", "mapEditor")) {
            for (int y = 0; y < 2; y++) {
                for (int x = 0; x < 2; x++) {
                    BufferedImage tile = ImageIO.read(
                        output.resolve(
                            "background/" + directory + "/" + y + "_" + x + ".png")
                            .toFile());
                    assertTrue(tile != null, "white background tile is unreadable");
                    assertTrue(tile.getWidth() == 10 && tile.getHeight() == 5,
                        "white background tile has the wrong size");
                    for (int py = 0; py < tile.getHeight(); py++) {
                        for (int px = 0; px < tile.getWidth(); px++) {
                            assertTrue(
                                (tile.getRGB(px, py) & 0xFFFFFF) == 0xFFFFFF,
                                "white background tile contains a non-white pixel");
                        }
                    }
                }
            }
        }
    }

    private static void assertProvinceImage(Path output) throws IOException {
        BufferedImage provinces =
            ImageIO.read(output.resolve("provinces/0.png").toFile());
        assertTrue(provinces != null, "province image is unreadable");
        assertTrue(provinces.getWidth() == 20 && provinces.getHeight() == 10,
            "province image does not use the target resolution");
        assertTrue(
            (provinces.getRGB(2, 2) & 0xFFFFFF) == 0xCC3333,
            "outer province color is missing");
        assertTrue(
            (provinces.getRGB(10, 5) & 0xFFFFFF) == 0x3366CC,
            "inner province was not rendered through the outer hole");
    }

    private static void assertScaleHole(Path scaleFile) throws IOException {
        ScaleMask mask = readScaleMask(scaleFile);
        assertTrue(mask.width == 20 && mask.height == 10,
            "scale file dimensions are incorrect");
        assertTrue((mask.pixels[2 * mask.width + 2] & 0xFF) == 0xFF,
                "scale file lost the outer province body");
        assertTrue((mask.pixels[5 * mask.width + 10] & 0xFF) == 0x00,
                "scale file filled the province hole");
    }

    private static ScaleMask readScaleMask(Path scaleFile) throws IOException {
        try (DataInputStream input = new DataInputStream(
                new InflaterInputStream(Files.newInputStream(scaleFile)))) {
            int width = input.readInt();
            int height = input.readInt();
            int channels = input.readInt();
            assertTrue(channels == 1, "scale mask channel count is incorrect");
            byte[] pixels = input.readNBytes(width * height);
            assertTrue(pixels.length == width * height,
                "scale mask pixel payload is truncated");
            int foregroundPixels = 0;
            for (byte pixel : pixels) {
                if ((pixel & 0xFF) != 0) {
                    foregroundPixels++;
                }
            }
            return new ScaleMask(width, height, pixels, foregroundPixels);
        }
    }

    private static List<int[][]> loadPointSeries(Path directory, String baseName)
            throws IOException {
        List<int[][]> rings = new ArrayList<>();
        for (int index = 0; ; index++) {
            String fileName = index == 0
                ? baseName + ".json"
                : baseName + "_" + index + ".json";
            Path file = directory.resolve(fileName);
            if (!Files.isRegularFile(file)) {
                break;
            }
            parsePointFile(file, rings);
        }
        return rings;
    }

    private static void parsePointFile(Path file, List<int[][]> rings)
            throws IOException {
        String text = Files.readString(file, StandardCharsets.UTF_8);
        int cursor = 0;
        while (true) {
            int xStart = text.indexOf("pX:[", cursor);
            if (xStart < 0) {
                return;
            }
            int xEnd = text.indexOf(']', xStart);
            int yStart = text.indexOf("pY:[", xEnd);
            int yEnd = text.indexOf(']', yStart);
            rings.add(new int[][]{
                parseIntegers(text.substring(xStart + 4, xEnd)),
                parseIntegers(text.substring(yStart + 4, yEnd))});
            cursor = yEnd + 1;
        }
    }

    private static int[] parseIntegers(String body) {
        if (body.trim().isEmpty()) {
            return new int[0];
        }
        String[] values = body.split(",");
        int[] result = new int[values.length];
        for (int i = 0; i < values.length; i++) {
            result[i] = Integer.parseInt(values[i].trim());
        }
        return result;
    }

    private static int[][] parseConnectionRing(String text) {
        int xStart = text.indexOf("px:[");
        int xEnd = text.indexOf(']', xStart);
        int yStart = text.indexOf("py:[", xEnd);
        int yEnd = text.indexOf(']', yStart);
        assertTrue(
            xStart >= 0 && xEnd > xStart && yStart > xEnd && yEnd > yStart,
            "province connection coordinates are missing");
        return new int[][]{
            parseIntegers(text.substring(xStart + 4, xEnd)),
            parseIntegers(text.substring(yStart + 4, yEnd))};
    }

    private static boolean containsValue(int[] values, int target) {
        for (int value : values) {
            if (value == target) {
                return true;
            }
        }
        return false;
    }

    private static int minimum(int[] values) {
        int result = Integer.MAX_VALUE;
        for (int value : values) {
            result = Math.min(result, value);
        }
        return result;
    }

    private static int maximum(int[] values) {
        int result = Integer.MIN_VALUE;
        for (int value : values) {
            result = Math.max(result, value);
        }
        return result;
    }

    private static void assertIntegerRingEquals(
            int[][] expected, int[][] actual, String message) {
        assertTrue(expected.length == 2 && actual.length == 2, message);
        assertTrue(
            expected[0].length == actual[0].length
                && expected[1].length == actual[1].length,
            message);
        for (int axis = 0; axis < 2; axis++) {
            for (int i = 0; i < expected[axis].length; i++) {
                assertTrue(expected[axis][i] == actual[axis][i], message);
            }
        }
    }

    private static void assertIntegerRingPresent(
            List<int[][]> candidates, int[][] expected, String message) {
        for (int[][] candidate : candidates) {
            if (integerRingsEqual(expected, candidate)) {
                return;
            }
        }
        throw new AssertionError(message);
    }

    private static boolean integerRingsEqual(
            int[][] first, int[][] second) {
        if (first.length != 2 || second.length != 2
                || first[0].length != second[0].length
                || first[1].length != second[1].length) {
            return false;
        }
        for (int axis = 0; axis < 2; axis++) {
            for (int i = 0; i < first[axis].length; i++) {
                if (first[axis][i] != second[axis][i]) {
                    return false;
                }
            }
        }
        return true;
    }

    private static void assertClosedIntegerRingEquivalent(
            int[][] expected, int[][] actual, String message) {
        assertTrue(
            expected.length == 2 && actual.length == 2
                && expected[0].length == expected[1].length
                && actual[0].length == actual[1].length
                && expected[0].length == actual[0].length
                && expected[0].length >= 4,
            message);
        int last = expected[0].length - 1;
        assertTrue(
            expected[0][0] == expected[0][last]
                && expected[1][0] == expected[1][last]
                && actual[0][0] == actual[0][last]
                && actual[1][0] == actual[1][last],
            message);

        int ringSize = last;
        for (int start = 0; start < ringSize; start++) {
            for (int direction : new int[]{1, -1}) {
                boolean matches = true;
                for (int offset = 0; offset < ringSize; offset++) {
                    int actualIndex =
                        Math.floorMod(start + direction * offset, ringSize);
                    if (expected[0][offset] != actual[0][actualIndex]
                            || expected[1][offset] != actual[1][actualIndex]) {
                        matches = false;
                        break;
                    }
                }
                if (matches) return;
            }
        }
        throw new AssertionError(message);
    }

    private static BufferedImage createPatternImage(int width, int height) {
        BufferedImage image =
            new BufferedImage(width, height, BufferedImage.TYPE_INT_RGB);
        for (int y = 0; y < height; y++) {
            for (int x = 0; x < width; x++) {
                image.setRGB(
                    x, y,
                    new Color(
                        (x * 17 + y * 3) & 0xFF,
                        (x * 5 + y * 23) & 0xFF,
                        (x * 11 + y * 7) & 0xFF).getRGB());
            }
        }
        return image;
    }

    private static void assertPngTilesMatch(
            BufferedImage source, Path tileDirectory) throws IOException {
        for (int y = 0; y < 2; y++) {
            for (int x = 0; x < 2; x++) {
                BufferedImage tile =
                    ImageIO.read(tileDirectory.resolve(y + "_" + x + ".png").toFile());
                assertTrue(tile != null, "PNG background tile is unreadable");
                assertTrue(tile.getWidth() == 10 && tile.getHeight() == 5,
                    "PNG background tile has the wrong size");
                for (int py = 0; py < 5; py++) {
                    for (int px = 0; px < 10; px++) {
                        int expected = source.getRGB(x * 10 + px, y * 5 + py);
                        assertTrue(tile.getRGB(px, py) == expected,
                            "PNG tile pixel differs from the source image");
                    }
                }
            }
        }
    }

    private static int countOccurrences(String text, String needle) {
        int count = 0;
        int offset = 0;
        while ((offset = text.indexOf(needle, offset)) >= 0) {
            count++;
            offset += needle.length();
        }
        return count;
    }

    private static void assertRingEquals(
            List<Point2D.Double> expected,
            List<Point2D.Double> actual,
            String message) {
        assertTrue(expected.size() == actual.size(), message);
        for (int i = 0; i < expected.size(); i++) {
            Point2D.Double first = expected.get(i);
            Point2D.Double second = actual.get(i);
            assertTrue(
                Double.compare(first.x, second.x) == 0
                    && Double.compare(first.y, second.y) == 0,
                message);
        }
    }

    private static void deleteRecursively(Path root) throws IOException {
        if (!Files.exists(root)) {
            return;
        }
        try (var paths = Files.walk(root)) {
            paths.sorted((first, second) -> second.compareTo(first))
                .forEach(path -> {
                    try {
                        Files.deleteIfExists(path);
                    } catch (IOException exception) {
                        throw new RuntimeException(exception);
                    }
                });
        } catch (RuntimeException exception) {
            if (exception.getCause() instanceof IOException) {
                throw (IOException) exception.getCause();
            }
            throw exception;
        }
    }

    private static void assertTrue(boolean condition, String message) {
        if (!condition) {
            throw new AssertionError(message);
        }
    }

    private static final class ScaleMask {
        private final int width;
        private final int height;
        private final byte[] pixels;
        private final int foregroundPixels;

        private ScaleMask(
                int width,
                int height,
                byte[] pixels,
                int foregroundPixels) {
            this.width = width;
            this.height = height;
            this.pixels = pixels;
            this.foregroundPixels = foregroundPixels;
        }
    }
}
