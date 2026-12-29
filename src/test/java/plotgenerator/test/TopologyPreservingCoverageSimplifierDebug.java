package plotgenerator.test;

import java.awt.Color;
import java.awt.geom.Point2D;
import java.awt.image.BufferedImage;
import java.io.File;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;

import javax.imageio.ImageIO;

import org.locationtech.jts.geom.Coordinate;
import org.locationtech.jts.geom.Geometry;
import org.locationtech.jts.geom.GeometryFactory;
import org.locationtech.jts.geom.LinearRing;
import org.locationtech.jts.geom.Polygon;
import org.locationtech.jts.operation.union.UnaryUnionOp;

import plotgenerator.core.BoundaryQualityValidator;
import plotgenerator.core.PlotObject;
import plotgenerator.core.PlotType;
import plotgenerator.importer.ParadoxMapImporter;
import plotgenerator.util.TopologyPreservingCoverageSimplifier;

public final class TopologyPreservingCoverageSimplifierDebug {

    private static final double EPSILON = 1.0e-7;
    private static final GeometryFactory GEOMETRY_FACTORY = new GeometryFactory();

    private TopologyPreservingCoverageSimplifierDebug() {
    }

    public static void main(String[] args) throws Exception {
        testTwoProvinceStaircase();
        testCurvedBorderDetailRetention();
        testThreeProvinceJunction();
        testNarrowProvinceCorridor();
        testParadoxImporterEndToEnd();
        testMalformedPixelNeighborhoodRepair();
        testEnclosedProvinceHole();
        testMultipleEnclosedHoles();
        System.out.println("[PASS] All coverage topology debug tests passed.");
    }

    private static void testTwoProvinceStaircase() {
        int width = 40;
        int height = 24;
        int[][] labels = new int[height][width];
        for (int y = 0; y < height; y++) {
            int split = 18 + ((y / 2) % 2);
            for (int x = 0; x < width; x++) {
                labels[y][x] = x < split ? 0 : 1;
            }
        }

        List<List<Point2D.Double>> original = rasterCoverage(labels);
        TopologyPreservingCoverageSimplifier.Result result =
            TopologyPreservingCoverageSimplifier.simplify(original, 0.9);
        List<List<Point2D.Double>> simplified = result.getPolygons();

        assertCoverage(simplified, width * height, "two-province staircase");
        assertTrue(result.getVerticesAfter() < result.getVerticesBefore() / 2,
            "staircase vertex count was not reduced enough");
        assertTrue(hasSharedDiagonal(simplified.get(0), simplified.get(1)),
            "shared staircase was not converted to an exact shared diagonal");
        assertTrue(countSharedPixelSteps(simplified.get(0), simplified.get(1)) == 0,
            "shared staircase still contains one-pixel horizontal/vertical steps: "
                + describeSharedPixelSteps(simplified.get(0), simplified.get(1))
                + ", shared path="
                + describeSharedPath(simplified.get(0), simplified.get(1)));

        System.out.println("[PASS] two-province staircase: "
            + result.getVerticesBefore() + " -> " + result.getVerticesAfter() + " vertices");
    }

    private static void testCurvedBorderDetailRetention() {
        int width = 120;
        int height = 72;
        int[][] labels = new int[height][width];
        for (int y = 0; y < height; y++) {
            double broadCurve = 12.0 * Math.sin(y * Math.PI * 2.0 / 58.0);
            double localDetail = 3.0 * Math.sin(y * Math.PI * 2.0 / 19.0);
            int split = 58 + (int) Math.round(broadCurve + localDetail);
            for (int x = 0; x < width; x++) {
                labels[y][x] = x < split ? 0 : 1;
            }
        }

        List<List<Point2D.Double>> original = rasterCoverage(labels);
        TopologyPreservingCoverageSimplifier.Result result =
            TopologyPreservingCoverageSimplifier.simplify(original, 0.9);
        List<List<Point2D.Double>> simplified = result.getPolygons();
        int sharedSegments = countSharedSegments(simplified.get(0), simplified.get(1));
        double longestSharedSegment =
            longestSharedSegment(simplified.get(0), simplified.get(1));

        assertCoverage(simplified, width * height, "curved shared border");
        assertTrue(result.getVerticesAfter() < result.getVerticesBefore() / 2,
            "curved border still contains too much pixel stair-stepping");
        assertTrue(sharedSegments >= 20,
            "curved border lost too much shape detail: sharedSegments=" + sharedSegments);
        assertTrue(longestSharedSegment <= 14.0,
            "curved border contains an overlong simplified segment: "
                + longestSharedSegment);
        assertTrue(hasSharedDiagonal(simplified.get(0), simplified.get(1)),
            "curved border did not contain smoothed diagonal segments");
        int pixelSteps = countSharedPixelSteps(simplified.get(0), simplified.get(1));
        int longestPixelStepRun =
            longestSharedPixelStepRun(simplified.get(0), simplified.get(1));
        assertTrue(longestPixelStepRun <= 1,
            "curved border still contains a pixel staircase: longestRun="
                + longestPixelStepRun);

        System.out.println("[PASS] curved border detail: "
            + result.getVerticesBefore() + " -> " + result.getVerticesAfter()
            + " vertices, shared segments=" + sharedSegments
            + ", longest=" + String.format("%.2f", longestSharedSegment)
            + ", isolated pixel steps=" + pixelSteps);
    }

    private static void testThreeProvinceJunction() {
        int width = 36;
        int height = 30;
        int junctionX = 18;
        int junctionY = 15;
        int[][] labels = new int[height][width];

        for (int y = 0; y < height; y++) {
            int split = junctionX + ((Math.abs(y - junctionY) / 3) % 2);
            if (y == junctionY || y == junctionY - 1) {
                split = junctionX;
            }
            for (int x = 0; x < width; x++) {
                if (x < split) {
                    labels[y][x] = 0;
                } else {
                    labels[y][x] = y < junctionY ? 1 : 2;
                }
            }
        }

        List<List<Point2D.Double>> original = rasterCoverage(labels);
        TopologyPreservingCoverageSimplifier.Result result =
            TopologyPreservingCoverageSimplifier.simplify(original, 2.0);
        List<List<Point2D.Double>> simplified = result.getPolygons();

        assertCoverage(simplified, width * height, "three-province junction");
        for (int i = 0; i < simplified.size(); i++) {
            assertTrue(containsPoint(simplified.get(i), junctionX, junctionY),
                "topology junction moved or disappeared from polygon " + i);
        }
        assertTrue(result.getSharedChainCount() >= 3,
            "expected at least three shared chains at the T junction");

        System.out.println("[PASS] three-province junction: fixed node ("
            + junctionX + "," + junctionY + "), shared chains=" + result.getSharedChainCount());
    }

    private static void testNarrowProvinceCorridor() {
        int width = 144;
        int height = 96;
        int[][] labels = new int[height][width];
        int leftBorder = 68;
        int previousWidth = 2;
        for (int y = 0; y < height; y++) {
            int targetBorder = 68
                + (int) Math.round(9.0 * Math.sin(y * Math.PI * 2.0 / 37.0))
                + (int) Math.round(2.0 * Math.sin(y * Math.PI * 2.0 / 11.0));
            int corridorWidth = 1 + ((y / 9) % 2);
            if (y > 0) {
                int step = Integer.compare(targetBorder, leftBorder);
                if ((step > 0 && previousWidth < 2)
                        || (step < 0 && corridorWidth < 2)) {
                    step = 0;
                }
                leftBorder += step;
            }
            for (int x = 0; x < width; x++) {
                labels[y][x] = x < leftBorder ? 0
                    : x < leftBorder + corridorWidth ? 1 : 2;
            }
            previousWidth = corridorWidth;
        }

        List<List<Point2D.Double>> original = rasterCoverage(labels);
        assertCoverage(original, width * height, "original narrow province corridor");
        TopologyPreservingCoverageSimplifier.Result result =
            TopologyPreservingCoverageSimplifier.simplify(original, 0.9);
        List<List<Point2D.Double>> simplified = result.getPolygons();

        assertCoverage(simplified, width * height, "narrow province corridor");
        BoundaryQualityValidator.ValidationResult quality =
            BoundaryQualityValidator.validateAll(simplified);
        assertTrue(quality.getMetric("gapCount", -1) == 0.0,
            "narrow province corridor contains gaps: " + quality);
        assertTrue(quality.getMetric("overlapCount", -1) == 0.0,
            "narrow province corridor contains overlaps: " + quality);
        assertTrue(quality.getMetric("selfIntersectCount", -1) == 0.0,
            "narrow province corridor contains self-intersections: " + quality);

        System.out.println("[PASS] narrow province corridor: "
            + result.getVerticesBefore() + " -> " + result.getVerticesAfter() + " vertices");
    }

    private static void testParadoxImporterEndToEnd() throws Exception {
        int width = 64;
        int height = 40;
        int leftRgb = 0xD04040;
        int rightRgb = 0x4080D0;
        BufferedImage image = new BufferedImage(width, height, BufferedImage.TYPE_INT_RGB);

        for (int y = 0; y < height; y++) {
            int split = 29 + ((y / 3) % 2);
            for (int x = 0; x < width; x++) {
                image.setRGB(x, y, x < split ? leftRgb : rightRgb);
            }
        }

        Path tempDirectory = Files.createTempDirectory("plotgenerator-coverage-debug-");
        File bitmap = tempDirectory.resolve("provinces.bmp").toFile();
        File eu4Definition = tempDirectory.resolve("definition-eu4.csv").toFile();
        File hoi4Definition = tempDirectory.resolve("definition-hoi4.csv").toFile();
        try {
            assertTrue(ImageIO.write(image, "bmp", bitmap), "BMP writer is unavailable");
            String eu4Csv = "province;red;green;blue;name;x\n"
                + "0;" + red(leftRgb) + ";" + green(leftRgb) + ";" + blue(leftRgb)
                + ";Left;plains\n"
                + "1;" + red(rightRgb) + ";" + green(rightRgb) + ";" + blue(rightRgb)
                + ";Right;ocean\n";
            Files.writeString(eu4Definition.toPath(), eu4Csv, StandardCharsets.UTF_8);

            // Real HOI4 definition files commonly have no header. Province 0 must not be dropped.
            String hoi4Csv =
                "0;" + red(leftRgb) + ";" + green(leftRgb) + ";" + blue(leftRgb)
                + ";land;false;plains;1\n"
                + "1;" + red(rightRgb) + ";" + green(rightRgb) + ";" + blue(rightRgb)
                + ";sea;false;ocean;0\n";
            Files.writeString(hoi4Definition.toPath(), hoi4Csv, StandardCharsets.UTF_8);

            List<PlotObject> eu4Plots =
                extractParadox(bitmap, eu4Definition, false);
            List<PlotObject> hoi4Plots =
                extractParadox(bitmap, hoi4Definition, true);
            assertTrue(eu4Plots.size() == 2,
                "EU4 importer returned " + eu4Plots.size() + " plots instead of 2");
            assertTrue(hoi4Plots.size() == 2,
                "HOI4 importer returned " + hoi4Plots.size() + " plots instead of 2");
            assertSameProvinceGeometry(eu4Plots, hoi4Plots);

            List<List<Point2D.Double>> polygons = new ArrayList<>();
            for (PlotObject plot : hoi4Plots) {
                polygons.add(plot.getBoundaryPoints());
            }
            assertCoverage(polygons, width * height, "HOI4 Paradox importer");
            assertTrue(hasSharedDiagonal(polygons.get(0), polygons.get(1)),
                "HOI4 importer did not retain an exact smoothed shared border");

            Map<Integer, List<PlotObject>> hoi4ByProvince =
                plotsGroupedByProvinceId(hoi4Plots);
            assertTrue(hoi4ByProvince.containsKey(0),
                "HOI4 headerless definition dropped province 0");
            PlotObject hoi4Land = onlyPlot(
                hoi4ByProvince.get(0), "HOI4 province 0");
            PlotObject hoi4Sea = onlyPlot(
                hoi4ByProvince.get(1), "HOI4 province 1");
            assertTrue(hoi4Land.getType() == PlotType.LAND,
                "HOI4 land province type was not retained");
            assertTrue("plains".equals(
                    hoi4Land.getProperty("terrainType")),
                "HOI4 plains terrain was not retained");
            assertTrue(hoi4Sea.getType() == PlotType.WATER,
                "HOI4 sea province type was not mapped to WATER");
            assertTrue("ocean".equals(
                    hoi4Sea.getProperty("terrainType")),
                "HOI4 ocean terrain was not retained");

            System.out.println("[PASS] EU4/HOI4 shared importer topology: plots="
                + hoi4Plots.size() + ", points=" + hoi4Plots.get(0).getPointCount() + "+"
                + hoi4Plots.get(1).getPointCount());
        } finally {
            Files.deleteIfExists(bitmap.toPath());
            Files.deleteIfExists(eu4Definition.toPath());
            Files.deleteIfExists(hoi4Definition.toPath());
            Files.deleteIfExists(tempDirectory);
        }
    }

    private static void testMalformedPixelNeighborhoodRepair() throws Exception {
        int width = 19;
        int height = 13;
        int provinceRgb = 0xCF427F;
        int malformedRgb = 0xCD425F;
        BufferedImage image = new BufferedImage(width, height, BufferedImage.TYPE_INT_RGB);
        for (int y = 0; y < height; y++) {
            for (int x = 0; x < width; x++) {
                image.setRGB(x, y, provinceRgb);
            }
        }
        image.setRGB(width / 2, height / 2, malformedRgb);

        Path tempDirectory = Files.createTempDirectory("plotgenerator-color-repair-debug-");
        File bitmap = tempDirectory.resolve("provinces.bmp").toFile();
        File definition = tempDirectory.resolve("definition.csv").toFile();
        try {
            assertTrue(ImageIO.write(image, "bmp", bitmap), "BMP writer is unavailable");
            String csv = "province;red;green;blue;name;x\n"
                + "1104;" + red(provinceRgb) + ";" + green(provinceRgb) + ";"
                + blue(provinceRgb) + ";Surrounding Province;plains\n";
            Files.writeString(definition.toPath(), csv, StandardCharsets.UTF_8);

            List<PlotObject> plots = extractParadox(bitmap, definition, false);
            assertTrue(plots.size() == 1,
                "neighborhood color repair returned " + plots.size() + " plots instead of 1");
            assertTrue(plots.get(0).getHoleCount() == 0,
                "repaired malformed pixel left an artificial hole");
            assertCoveragePlots(
                plots, width * height, "malformed pixel neighborhood repair");

            System.out.println("[PASS] malformed pixel repaired from exact four-neighborhood");
        } finally {
            Files.deleteIfExists(bitmap.toPath());
            Files.deleteIfExists(definition.toPath());
            Files.deleteIfExists(tempDirectory);
        }
    }

    private static void testEnclosedProvinceHole() throws Exception {
        int width = 104;
        int height = 76;
        int outerRgb = 0x4A9A62;
        int innerRgb = 0x507AC8;
        BufferedImage image = new BufferedImage(width, height, BufferedImage.TYPE_INT_RGB);

        for (int y = 0; y < height; y++) {
            int center = 52 + (int) Math.round(4.0 * Math.sin(y * Math.PI * 2.0 / 31.0));
            int halfWidth = 15 + (int) Math.round(3.0 * Math.sin(y * Math.PI * 2.0 / 17.0));
            boolean innerRow = y >= 17 && y <= 58;
            for (int x = 0; x < width; x++) {
                boolean inner = innerRow && x >= center - halfWidth && x <= center + halfWidth;
                image.setRGB(x, y, inner ? innerRgb : outerRgb);
            }
        }

        Path tempDirectory = Files.createTempDirectory("plotgenerator-hole-debug-");
        File bitmap = tempDirectory.resolve("provinces.bmp").toFile();
        File definition = tempDirectory.resolve("definition-hoi4.csv").toFile();
        try {
            assertTrue(ImageIO.write(image, "bmp", bitmap), "BMP writer is unavailable");
            String csv =
                "0;" + red(outerRgb) + ";" + green(outerRgb) + ";" + blue(outerRgb)
                    + ";land;false;plains;1\n"
                + "1;" + red(innerRgb) + ";" + green(innerRgb) + ";" + blue(innerRgb)
                    + ";lake;false;lake;0\n";
            Files.writeString(definition.toPath(), csv, StandardCharsets.UTF_8);

            List<PlotObject> plots = extractParadox(bitmap, definition, true);
            Map<Integer, List<PlotObject>> byProvince = plotsGroupedByProvinceId(plots);
            List<PlotObject> outerPieces =
                byProvince.getOrDefault(0, List.of());
            List<PlotObject> innerPieces =
                byProvince.getOrDefault(1, List.of());
            assertTrue(outerPieces.size() > 1,
                "enclosing province was not decomposed around its hole");
            assertTrue(byProvince.getOrDefault(1, List.of()).size() == 1,
                "enclosed province should remain one polygon");

            assertSingleRingPieces(plots, "enclosed province");
            assertPieceMetadata(outerPieces, 1);
            assertPieceMetadata(innerPieces, 1);
            assertCoveragePlots(plots, width * height, "enclosed province hole");
            assertTrue(hasSharedDiagonalBetweenPlots(
                    outerPieces,
                    innerPieces),
                "enclosed curved border lost its exact shared diagonal detail");

            System.out.println("[PASS] enclosed province decomposition: outer pieces="
                + outerPieces.size() + ", holes=0, total plots=" + plots.size());
        } finally {
            Files.deleteIfExists(bitmap.toPath());
            Files.deleteIfExists(definition.toPath());
            Files.deleteIfExists(tempDirectory);
        }
    }

    private static void testMultipleEnclosedHoles() throws Exception {
        int width = 128;
        int height = 92;
        int outerRgb = 0x6A9B54;
        int innerRgb = 0x4B75C0;
        int[][] centers = {{31, 29}, {91, 30}, {61, 66}};
        BufferedImage image = new BufferedImage(width, height, BufferedImage.TYPE_INT_RGB);

        for (int y = 0; y < height; y++) {
            for (int x = 0; x < width; x++) {
                boolean inner = false;
                for (int[] center : centers) {
                    double dx = (x + 0.5 - center[0]) / 12.0;
                    double dy = (y + 0.5 - center[1]) / 9.0;
                    if (dx * dx + dy * dy <= 1.0) {
                        inner = true;
                        break;
                    }
                }
                image.setRGB(x, y, inner ? innerRgb : outerRgb);
            }
        }

        Path tempDirectory = Files.createTempDirectory("plotgenerator-multihole-debug-");
        File bitmap = tempDirectory.resolve("provinces.bmp").toFile();
        File definition = tempDirectory.resolve("definition-hoi4.csv").toFile();
        try {
            assertTrue(ImageIO.write(image, "bmp", bitmap), "BMP writer is unavailable");
            String csv =
                "0;" + red(outerRgb) + ";" + green(outerRgb) + ";" + blue(outerRgb)
                    + ";land;false;plains;1\n"
                + "1;" + red(innerRgb) + ";" + green(innerRgb) + ";" + blue(innerRgb)
                    + ";lake;false;lake;0\n";
            Files.writeString(definition.toPath(), csv, StandardCharsets.UTF_8);

            List<PlotObject> plots = extractParadox(bitmap, definition, true);
            Map<Integer, List<PlotObject>> byProvince = plotsGroupedByProvinceId(plots);
            List<PlotObject> outerPieces =
                byProvince.getOrDefault(0, List.of());
            List<PlotObject> innerPieces =
                byProvince.getOrDefault(1, List.of());
            assertTrue(outerPieces.size() > 1,
                "multi-hole enclosing province was not decomposed");
            assertTrue(innerPieces.size() == centers.length,
                "disconnected enclosed province components were lost");

            assertSingleRingPieces(plots, "multiple enclosed holes");
            assertPieceMetadata(outerPieces, 1);
            assertPieceMetadata(innerPieces, centers.length);
            assertCoveragePlots(plots, width * height, "multiple enclosed holes");

            System.out.println("[PASS] multiple enclosed holes decomposed: outer pieces="
                + outerPieces.size() + ", holes=0, inner plots="
                + innerPieces.size());
        } finally {
            Files.deleteIfExists(bitmap.toPath());
            Files.deleteIfExists(definition.toPath());
            Files.deleteIfExists(tempDirectory);
        }
    }

    private static List<PlotObject> extractParadox(
            File bitmap, File definition, boolean hoi4) throws Exception {
        ParadoxMapImporter importer = new ParadoxMapImporter();
        if (hoi4) {
            importer.loadHOI4Definition(definition);
        } else {
            importer.loadDefinition(definition);
        }
        importer.loadProvinceImage(bitmap);
        importer.setBoundarySmoothness(0.9);
        importer.setMinProvinceSize(1);
        importer.setColorMatchThreshold(0);
        return importer.extractProvinces();
    }

    private static void assertSameProvinceGeometry(
            List<PlotObject> eu4Plots, List<PlotObject> hoi4Plots) {
        Map<Integer, List<PlotObject>> eu4ByProvince =
            plotsGroupedByProvinceId(eu4Plots);
        Map<Integer, List<PlotObject>> hoi4ByProvince =
            plotsGroupedByProvinceId(hoi4Plots);
        assertTrue(eu4ByProvince.keySet().equals(hoi4ByProvince.keySet()),
            "EU4 and HOI4 produced different province IDs");
        for (int provinceId : eu4ByProvince.keySet()) {
            List<PlotObject> eu4Pieces = eu4ByProvince.get(provinceId);
            List<PlotObject> hoi4Pieces = hoi4ByProvince.get(provinceId);
            assertTrue(eu4Pieces.size() == hoi4Pieces.size(),
                "EU4 and HOI4 produced different piece counts for province "
                    + provinceId);
            Set<String> eu4Segments = segmentKeys(eu4Pieces);
            Set<String> hoi4Segments = segmentKeys(hoi4Pieces);
            assertTrue(eu4Segments.equals(hoi4Segments),
                "EU4 and HOI4 used different topology for province " + provinceId);
            Geometry difference =
                unionPlots(eu4Pieces).symDifference(
                    unionPlots(hoi4Pieces));
            assertNear(0.0, difference.getArea(),
                "EU4 and HOI4 produced different union geometry for province "
                    + provinceId);
        }
    }

    private static Map<Integer, List<PlotObject>> plotsGroupedByProvinceId(
            List<PlotObject> plots) {
        Map<Integer, List<PlotObject>> byProvince = new HashMap<>();
        for (PlotObject plot : plots) {
            Object value = plot.getProperty("provinceId");
            assertTrue(value instanceof Integer,
                "plot is missing integer provinceId metadata");
            byProvince.computeIfAbsent((Integer) value, key -> new ArrayList<>()).add(plot);
        }
        return byProvince;
    }

    private static PlotObject onlyPlot(
            List<PlotObject> plots, String label) {
        assertTrue(plots != null && plots.size() == 1,
            label + " should contain exactly one plot");
        return plots.get(0);
    }

    private static void assertSingleRingPieces(
            List<PlotObject> plots, String label) {
        for (PlotObject plot : plots) {
            assertTrue(plot.getHoleCount() == 0,
                label + " retained a hole on plot " + plot.getId());
        }
    }

    private static void assertPieceMetadata(
            List<PlotObject> pieces,
            int expectedComponentCount) {
        Map<Integer, List<PlotObject>> byRegion = new HashMap<>();
        for (PlotObject piece : pieces) {
            Object regionValue =
                piece.getProperty("sourceRegionId");
            Object componentCount =
                piece.getProperty("provinceComponentCount");
            assertTrue(regionValue instanceof Integer,
                "piece is missing sourceRegionId metadata");
            assertTrue(Integer.valueOf(expectedComponentCount).equals(
                    componentCount),
                "piece has incorrect provinceComponentCount metadata");
            byRegion.computeIfAbsent(
                (Integer) regionValue,
                key -> new ArrayList<>()).add(piece);
        }
        assertTrue(byRegion.size() == expectedComponentCount,
            "source connected-component count changed");

        for (List<PlotObject> regionPieces : byRegion.values()) {
            Set<Integer> pieceIndexes = new HashSet<>();
            for (PlotObject piece : regionPieces) {
                Object pieceIndex =
                    piece.getProperty("provincePieceIndex");
                Object pieceCount =
                    piece.getProperty("provincePieceCount");
                assertTrue(pieceIndex instanceof Integer,
                    "piece is missing provincePieceIndex metadata");
                assertTrue(Integer.valueOf(regionPieces.size()).equals(
                        pieceCount),
                    "piece has incorrect provincePieceCount metadata");
                pieceIndexes.add((Integer) pieceIndex);
            }
            assertTrue(pieceIndexes.size() == regionPieces.size(),
                "piece indexes are not unique within a source region");
        }
    }

    private static Set<String> segmentKeys(
            List<PlotObject> plots) {
        Set<String> segments = new HashSet<>();
        for (PlotObject plot : plots) {
            segments.addAll(
                segmentMap(plot.getBoundaryPoints()).keySet());
        }
        return segments;
    }

    private static Geometry unionPlots(
            List<PlotObject> plots) {
        List<Polygon> polygons = new ArrayList<>();
        for (PlotObject plot : plots) {
            polygons.add(toPolygon(plot));
        }
        return UnaryUnionOp.union(polygons);
    }

    private static boolean hasSharedDiagonalBetweenPlots(
            List<PlotObject> first,
            List<PlotObject> second) {
        Set<String> firstSegments = segmentKeys(first);
        for (PlotObject plot : second) {
            Map<String, double[]> secondSegments =
                segmentMap(plot.getBoundaryPoints());
            for (Map.Entry<String, double[]> entry :
                    secondSegments.entrySet()) {
                if (!firstSegments.contains(entry.getKey())) {
                    continue;
                }
                double[] segment = entry.getValue();
                if (Math.abs(segment[0] - segment[2]) > EPSILON
                        && Math.abs(segment[1] - segment[3])
                            > EPSILON) {
                    return true;
                }
            }
        }
        return false;
    }

    private static List<List<Point2D.Double>> rasterCoverage(int[][] labels) {
        int height = labels.length;
        int width = labels[0].length;
        Map<Integer, List<DirectedEdge>> edgesByRegion = new LinkedHashMap<>();

        for (int y = 0; y < height; y++) {
            for (int x = 0; x < width; x++) {
                int region = labels[y][x];
                List<DirectedEdge> edges =
                    edgesByRegion.computeIfAbsent(region, key -> new ArrayList<>());
                if (y == 0 || labels[y - 1][x] != region) {
                    edges.add(new DirectedEdge(x, y, x + 1, y));
                }
                if (x == width - 1 || labels[y][x + 1] != region) {
                    edges.add(new DirectedEdge(x + 1, y, x + 1, y + 1));
                }
                if (y == height - 1 || labels[y + 1][x] != region) {
                    edges.add(new DirectedEdge(x + 1, y + 1, x, y + 1));
                }
                if (x == 0 || labels[y][x - 1] != region) {
                    edges.add(new DirectedEdge(x, y + 1, x, y));
                }
            }
        }

        List<List<Point2D.Double>> polygons = new ArrayList<>();
        for (List<DirectedEdge> edges : edgesByRegion.values()) {
            polygons.add(traceLargestRing(edges));
        }
        return polygons;
    }

    private static List<Point2D.Double> traceLargestRing(List<DirectedEdge> edges) {
        Map<Long, List<DirectedEdge>> outgoing = new HashMap<>();
        for (DirectedEdge edge : edges) {
            outgoing.computeIfAbsent(pointKey(edge.x1, edge.y1), key -> new ArrayList<>())
                .add(edge);
        }

        Set<DirectedEdge> used = new HashSet<>();
        List<Point2D.Double> largest = new ArrayList<>();
        for (DirectedEdge first : edges) {
            if (used.contains(first)) {
                continue;
            }

            List<Point2D.Double> ring = new ArrayList<>();
            DirectedEdge current = first;
            long start = pointKey(first.x1, first.y1);
            while (current != null && used.add(current)) {
                ring.add(new Point2D.Double(current.x1, current.y1));
                long nextPoint = pointKey(current.x2, current.y2);
                if (nextPoint == start) {
                    break;
                }
                current = null;
                for (DirectedEdge candidate :
                        outgoing.getOrDefault(nextPoint, List.of())) {
                    if (!used.contains(candidate)) {
                        current = candidate;
                        break;
                    }
                }
            }

            if (Math.abs(signedArea(ring)) > Math.abs(signedArea(largest))) {
                largest = ring;
            }
        }
        assertTrue(largest.size() >= 3, "failed to trace raster region");
        return largest;
    }

    private static void assertCoverage(
            List<List<Point2D.Double>> polygons, double expectedArea, String label) {
        List<Polygon> jtsPolygons = new ArrayList<>();
        double areaSum = 0;
        for (int i = 0; i < polygons.size(); i++) {
            Polygon polygon = toPolygon(polygons.get(i));
            assertTrue(polygon.isValid(), label + " polygon " + i + " is invalid");
            assertTrue(polygon.getArea() > EPSILON, label + " polygon " + i + " has zero area");
            areaSum += polygon.getArea();
            jtsPolygons.add(polygon);
        }

        for (int i = 0; i < jtsPolygons.size(); i++) {
            for (int j = i + 1; j < jtsPolygons.size(); j++) {
                double overlap = jtsPolygons.get(i).intersection(jtsPolygons.get(j)).getArea();
                assertNear(0, overlap, label + " has overlapping polygons " + i + "/" + j);
            }
        }

        Geometry union = UnaryUnionOp.union(jtsPolygons);
        assertNear(expectedArea, union.getArea(), label + " union area changed");
        assertNear(expectedArea, areaSum, label + " summed polygon area changed");
    }

    private static void assertCoveragePlots(
            List<PlotObject> plots, double expectedArea, String label) {
        List<Polygon> polygons = new ArrayList<>();
        double areaSum = 0.0;
        for (int i = 0; i < plots.size(); i++) {
            Polygon polygon = toPolygon(plots.get(i));
            assertTrue(polygon.isValid(), label + " polygon " + i + " is invalid");
            assertTrue(
                polygon.getArea() > EPSILON,
                label + " polygon " + i + " has zero area");
            polygons.add(polygon);
            areaSum += polygon.getArea();
        }

        for (int i = 0; i < polygons.size(); i++) {
            for (int j = i + 1; j < polygons.size(); j++) {
                double overlap = polygons.get(i).intersection(polygons.get(j)).getArea();
                assertNear(
                    0, overlap,
                    label + " has overlapping polygons " + i + "/" + j);
            }
        }

        Geometry union = UnaryUnionOp.union(polygons);
        assertNear(expectedArea, union.getArea(), label + " union area changed");
        assertNear(expectedArea, areaSum, label + " summed polygon area changed");
    }

    private static Polygon toPolygon(List<Point2D.Double> points) {
        return GEOMETRY_FACTORY.createPolygon(toLinearRing(points));
    }

    private static Polygon toPolygon(PlotObject plot) {
        LinearRing shell = toLinearRing(plot.getBoundaryPoints());
        List<List<Point2D.Double>> holes = plot.getHoleBoundaryPoints();
        LinearRing[] holeRings = new LinearRing[holes.size()];
        for (int i = 0; i < holes.size(); i++) {
            holeRings[i] = toLinearRing(holes.get(i));
        }
        return GEOMETRY_FACTORY.createPolygon(shell, holeRings);
    }

    private static LinearRing toLinearRing(List<Point2D.Double> points) {
        Coordinate[] coordinates = new Coordinate[points.size() + 1];
        for (int i = 0; i < points.size(); i++) {
            coordinates[i] = new Coordinate(points.get(i).x, points.get(i).y);
        }
        coordinates[points.size()] = new Coordinate(points.get(0).x, points.get(0).y);
        return GEOMETRY_FACTORY.createLinearRing(coordinates);
    }

    private static boolean hasSharedDiagonal(
            List<Point2D.Double> first, List<Point2D.Double> second) {
        Map<String, double[]> firstSegments = segmentMap(first);
        Map<String, double[]> secondSegments = segmentMap(second);
        for (Map.Entry<String, double[]> entry : firstSegments.entrySet()) {
            if (!secondSegments.containsKey(entry.getKey())) {
                continue;
            }
            double[] segment = entry.getValue();
            if (Math.abs(segment[0] - segment[2]) > EPSILON
                    && Math.abs(segment[1] - segment[3]) > EPSILON) {
                return true;
            }
        }
        return false;
    }

    private static int countSharedSegments(
            List<Point2D.Double> first, List<Point2D.Double> second) {
        Map<String, double[]> firstSegments = segmentMap(first);
        Map<String, double[]> secondSegments = segmentMap(second);
        int count = 0;
        for (String key : firstSegments.keySet()) {
            if (secondSegments.containsKey(key)) {
                count++;
            }
        }
        return count;
    }

    private static double longestSharedSegment(
            List<Point2D.Double> first, List<Point2D.Double> second) {
        Map<String, double[]> firstSegments = segmentMap(first);
        Map<String, double[]> secondSegments = segmentMap(second);
        double longest = 0.0;
        for (Map.Entry<String, double[]> entry : firstSegments.entrySet()) {
            if (!secondSegments.containsKey(entry.getKey())) {
                continue;
            }
            double[] segment = entry.getValue();
            longest = Math.max(longest, Point2D.distance(
                segment[0], segment[1], segment[2], segment[3]));
        }
        return longest;
    }

    private static int countSharedPixelSteps(
            List<Point2D.Double> first, List<Point2D.Double> second) {
        Map<String, double[]> firstSegments = segmentMap(first);
        Map<String, double[]> secondSegments = segmentMap(second);
        int count = 0;
        for (Map.Entry<String, double[]> entry : firstSegments.entrySet()) {
            if (!secondSegments.containsKey(entry.getKey())) {
                continue;
            }
            double[] segment = entry.getValue();
            double dx = Math.abs(segment[0] - segment[2]);
            double dy = Math.abs(segment[1] - segment[3]);
            double length = Math.hypot(dx, dy);
            if (length <= 1.01 && (dx <= EPSILON || dy <= EPSILON)) {
                count++;
            }
        }
        return count;
    }

    private static String describeSharedPixelSteps(
            List<Point2D.Double> first, List<Point2D.Double> second) {
        Map<String, double[]> firstSegments = segmentMap(first);
        Map<String, double[]> secondSegments = segmentMap(second);
        List<String> descriptions = new ArrayList<>();
        for (Map.Entry<String, double[]> entry : firstSegments.entrySet()) {
            if (!secondSegments.containsKey(entry.getKey())) {
                continue;
            }
            double[] segment = entry.getValue();
            double dx = Math.abs(segment[0] - segment[2]);
            double dy = Math.abs(segment[1] - segment[3]);
            if (Math.hypot(dx, dy) <= 1.01
                    && (dx <= EPSILON || dy <= EPSILON)) {
                descriptions.add(String.format(
                    "(%.0f,%.0f)-(%.0f,%.0f)",
                    segment[0], segment[1], segment[2], segment[3]));
            }
        }
        return descriptions.toString();
    }

    private static String describeSharedPath(
            List<Point2D.Double> first, List<Point2D.Double> second) {
        Map<String, double[]> secondSegments = segmentMap(second);
        List<String> descriptions = new ArrayList<>();
        for (int i = 0; i < first.size(); i++) {
            Point2D.Double start = first.get(i);
            Point2D.Double end = first.get((i + 1) % first.size());
            String startKey = coordinateKey(start);
            String endKey = coordinateKey(end);
            String key = startKey.compareTo(endKey) <= 0
                ? startKey + "|" + endKey
                : endKey + "|" + startKey;
            if (secondSegments.containsKey(key)) {
                descriptions.add(String.format(
                    "(%.0f,%.0f)->(%.0f,%.0f)",
                    start.x, start.y, end.x, end.y));
            }
        }
        return descriptions.toString();
    }

    private static int longestSharedPixelStepRun(
            List<Point2D.Double> first, List<Point2D.Double> second) {
        Map<String, double[]> secondSegments = segmentMap(second);
        int longest = 0;
        int current = 0;
        for (int i = 0; i < first.size(); i++) {
            Point2D.Double start = first.get(i);
            Point2D.Double end = first.get((i + 1) % first.size());
            String startKey = coordinateKey(start);
            String endKey = coordinateKey(end);
            String key = startKey.compareTo(endKey) <= 0
                ? startKey + "|" + endKey
                : endKey + "|" + startKey;
            double dx = Math.abs(start.x - end.x);
            double dy = Math.abs(start.y - end.y);
            double length = Math.hypot(dx, dy);
            boolean pixelStep = secondSegments.containsKey(key)
                && length <= 1.01
                && (dx <= EPSILON || dy <= EPSILON);
            if (pixelStep) {
                current++;
                longest = Math.max(longest, current);
            } else {
                current = 0;
            }
        }
        return longest;
    }

    private static Map<String, double[]> segmentMap(List<Point2D.Double> points) {
        Map<String, double[]> segments = new HashMap<>();
        for (int i = 0; i < points.size(); i++) {
            Point2D.Double first = points.get(i);
            Point2D.Double second = points.get((i + 1) % points.size());
            String firstKey = coordinateKey(first);
            String secondKey = coordinateKey(second);
            String key = firstKey.compareTo(secondKey) <= 0
                ? firstKey + "|" + secondKey
                : secondKey + "|" + firstKey;
            segments.put(key, new double[]{first.x, first.y, second.x, second.y});
        }
        return segments;
    }

    private static String coordinateKey(Point2D.Double point) {
        return Math.round(point.x * 1_000_000.0) + ","
            + Math.round(point.y * 1_000_000.0);
    }

    private static boolean containsPoint(List<Point2D.Double> points, double x, double y) {
        for (Point2D.Double point : points) {
            if (Math.abs(point.x - x) <= EPSILON && Math.abs(point.y - y) <= EPSILON) {
                return true;
            }
        }
        return false;
    }

    private static double signedArea(List<Point2D.Double> points) {
        double area = 0;
        for (int i = 0; i < points.size(); i++) {
            Point2D.Double first = points.get(i);
            Point2D.Double second = points.get((i + 1) % points.size());
            area += first.x * second.y - second.x * first.y;
        }
        return area / 2.0;
    }

    private static long pointKey(int x, int y) {
        return ((long) x << 32) ^ (y & 0xffffffffL);
    }

    private static int red(int rgb) {
        return new Color(rgb).getRed();
    }

    private static int green(int rgb) {
        return new Color(rgb).getGreen();
    }

    private static int blue(int rgb) {
        return new Color(rgb).getBlue();
    }

    private static void assertNear(double expected, double actual, String message) {
        if (Math.abs(expected - actual) > EPSILON) {
            throw new AssertionError(message + ": expected=" + expected + ", actual=" + actual);
        }
    }

    private static void assertTrue(boolean condition, String message) {
        if (!condition) {
            throw new AssertionError(message);
        }
    }

    private static final class DirectedEdge {
        private final int x1;
        private final int y1;
        private final int x2;
        private final int y2;

        private DirectedEdge(int x1, int y1, int x2, int y2) {
            this.x1 = x1;
            this.y1 = y1;
            this.x2 = x2;
            this.y2 = y2;
        }
    }
}
