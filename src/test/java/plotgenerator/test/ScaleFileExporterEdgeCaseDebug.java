package plotgenerator.test;

import java.awt.geom.Point2D;
import java.io.BufferedInputStream;
import java.io.DataInputStream;
import java.io.IOException;
import java.io.InputStream;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.Comparator;
import java.util.List;
import java.util.stream.Collectors;
import java.util.zip.InflaterInputStream;

import plotgenerator.core.PlotObject;
import plotgenerator.persistence.ScaleFileExporter;

public final class ScaleFileExporterEdgeCaseDebug {

    private ScaleFileExporterEdgeCaseDebug() {
    }

    public static void main(String[] args) throws Exception {
        Path tempDirectory =
            Files.createTempDirectory("plotgenerator-scale-edge-");
        try {
            testAugmentingUniqueAssignment(
                tempDirectory.resolve("augmenting"));
            testCompetingSubpixelProvinces(
                tempDirectory.resolve("coordinated"));
            testIndependentSubpixelProvince(
                tempDirectory.resolve("independent"));
            System.out.println(
                "[PASS] Scale exporter preserved every edge-case province");
        } finally {
            deleteRecursively(tempDirectory);
        }
    }

    private static void testAugmentingUniqueAssignment(Path output)
            throws Exception {
        List<Point2D.Double> flexibleTiny = List.of(
            new Point2D.Double(0.05, 0.05),
            new Point2D.Double(1.95, 0.05),
            new Point2D.Double(1.95, 0.20),
            new Point2D.Double(0.05, 0.20));
        List<Point2D.Double> constrainedTiny = List.of(
            new Point2D.Double(0.05, 0.30),
            new Point2D.Double(0.45, 0.30),
            new Point2D.Double(0.45, 0.45),
            new Point2D.Double(0.05, 0.45));

        PlotObject background = plot(
            0,
            rectangle(0.0, 0.0, 3.0, 1.0));
        background.setHoleBoundaryPoints(
            List.of(flexibleTiny, constrainedTiny));
        List<PlotObject> plots = List.of(
            background,
            plot(1, flexibleTiny),
            plot(2, constrainedTiny));

        new ScaleFileExporter()
            .setCanvasSize(3, 1)
            .setLogInterval(plots.size())
            .addScaleLevel(1, output.toFile())
            .exportAll(plots);

        int[] hits = new int[3];
        addGlobalHits(output.resolve("0"), 0, hits);
        addGlobalHits(output.resolve("1"), 0, hits);
        addGlobalHits(output.resolve("2"), 0, hits);
        for (int x = 0; x < hits.length; x++) {
            if (hits[x] != 1) {
                throw new AssertionError(
                    "Augmenting assignment did not preserve unique ownership"
                        + " at x=" + x + ": hits=" + hits[x]);
            }
        }
    }

    private static void testCompetingSubpixelProvinces(Path output)
            throws Exception {
        List<Point2D.Double> firstTiny = List.of(
            new Point2D.Double(0.05, 0.05),
            new Point2D.Double(0.42, 0.05),
            new Point2D.Double(0.05, 0.42));
        List<Point2D.Double> secondTiny = List.of(
            new Point2D.Double(0.58, 0.58),
            new Point2D.Double(0.95, 0.58),
            new Point2D.Double(0.95, 0.95));
        List<Point2D.Double> edgeTiny = List.of(
            new Point2D.Double(3.80, 0.05),
            new Point2D.Double(4.00, 0.05),
            new Point2D.Double(4.00, 0.35));

        PlotObject background = plot(
            0,
            rectangle(0.0, 0.0, 4.0, 2.0));
        background.setHoleBoundaryPoints(
            List.of(firstTiny, secondTiny, edgeTiny));

        List<PlotObject> plots = List.of(
            background,
            plot(1, firstTiny),
            plot(2, secondTiny),
            plot(3, edgeTiny));

        new ScaleFileExporter()
            .setCanvasSize(4, 2)
            .setLogInterval(plots.size())
            .addScaleLevel(1, output.toFile())
            .exportAll(plots);

        for (PlotObject plot : plots) {
            assertNonEmptyScale(output.resolve(
                String.valueOf(plot.getId())));
        }
    }

    private static void testIndependentSubpixelProvince(Path output)
            throws Exception {
        PlotObject tiny = plot(
            17,
            List.of(
                new Point2D.Double(12.05, 4.05),
                new Point2D.Double(12.20, 4.05),
                new Point2D.Double(12.05, 4.20)));

        new ScaleFileExporter()
            .addScaleLevel(1, output.toFile())
            .exportAll(List.of(tiny));

        assertNonEmptyScale(output.resolve("17"));
    }

    private static PlotObject plot(
            int id, List<Point2D.Double> points) {
        PlotObject plot = new PlotObject(id);
        plot.setBoundaryPoints(points);
        return plot;
    }

    private static List<Point2D.Double> rectangle(
            double minX, double minY, double maxX, double maxY) {
        return List.of(
            new Point2D.Double(minX, minY),
            new Point2D.Double(maxX, minY),
            new Point2D.Double(maxX, maxY),
            new Point2D.Double(minX, maxY));
    }

    private static void assertNonEmptyScale(Path file)
            throws IOException {
        if (!Files.isRegularFile(file)) {
            throw new AssertionError("Missing scale file: " + file);
        }
        try (InputStream input =
                new InflaterInputStream(
                    new BufferedInputStream(
                        Files.newInputStream(file)));
             DataInputStream data = new DataInputStream(input)) {
            int width = data.readInt();
            int height = data.readInt();
            int channels = data.readInt();
            if (width <= 0 || height <= 0 || channels != 1) {
                throw new AssertionError(
                    "Invalid scale header in " + file + ": "
                        + width + "x" + height
                        + ", channels=" + channels);
            }

            int foreground = 0;
            for (int i = 0; i < width * height; i++) {
                if (data.readUnsignedByte() != 0) {
                    foreground++;
                }
            }
            if (foreground == 0) {
                throw new AssertionError(
                    "Scale mask is empty: " + file);
            }
        }
    }

    private static void addGlobalHits(
            Path file, int offsetX, int[] hits) throws IOException {
        try (InputStream input =
                new InflaterInputStream(
                    new BufferedInputStream(
                        Files.newInputStream(file)));
             DataInputStream data = new DataInputStream(input)) {
            int width = data.readInt();
            int height = data.readInt();
            int channels = data.readInt();
            if (height != 1 || channels != 1) {
                throw new AssertionError(
                    "Unexpected augmenting scale header in " + file);
            }
            for (int x = 0; x < width; x++) {
                if (data.readUnsignedByte() == 0) {
                    continue;
                }
                int globalX = offsetX + x;
                if (globalX < 0 || globalX >= hits.length) {
                    throw new AssertionError(
                        "Augmenting mask extends outside canvas: "
                            + globalX);
                }
                hits[globalX]++;
            }
        }
    }

    private static void deleteRecursively(Path root)
            throws IOException {
        if (!Files.exists(root)) {
            return;
        }
        try (var paths = Files.walk(root)) {
            for (Path path :
                    paths.sorted(Comparator.reverseOrder())
                        .collect(Collectors.toList())) {
                Files.deleteIfExists(path);
            }
        }
    }
}
