package plotgenerator.test;

import java.awt.geom.Point2D;
import java.io.BufferedInputStream;
import java.io.DataInputStream;
import java.io.IOException;
import java.io.InputStream;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.List;
import java.util.stream.Collectors;
import java.util.zip.InflaterInputStream;

import plotgenerator.core.PlotObject;
import plotgenerator.persistence.ScaleFileExporter;

public final class ScaleFileExporterStressDebug {

    private static final int CANVAS_WIDTH = 4096;
    private static final int CANVAS_HEIGHT = 2048;
    private static final int CELL_SIZE = 64;

    private ScaleFileExporterStressDebug() {
    }

    public static void main(String[] args) throws Exception {
        List<PlotObject> plots = createGridPlots();
        Path tempDirectory =
            Files.createTempDirectory("plotgenerator-scale-stress-");
        Path scaleDirectory = tempDirectory.resolve("1");

        long started = System.nanoTime();
        try {
            new ScaleFileExporter()
                .setCanvasSize(CANVAS_WIDTH, CANVAS_HEIGHT)
                .setLogInterval(plots.size())
                .addScaleLevel(1, scaleDirectory.toFile())
                .exportAll(plots);

            long ownedPixels = 0L;
            for (PlotObject plot : plots) {
                ownedPixels += validateScaleFile(
                    scaleDirectory.resolve(String.valueOf(plot.getId())));
            }
            long expectedPixels = (long) CANVAS_WIDTH * CANVAS_HEIGHT;
            if (ownedPixels != expectedPixels) {
                throw new AssertionError(
                    "Scale masks do not cover the canvas exactly: expected="
                        + expectedPixels + ", actual=" + ownedPixels);
            }

            double elapsedSeconds =
                (System.nanoTime() - started) / 1_000_000_000.0;
            System.out.printf(
                "[PASS] Scale exporter stress: canvas=%dx%d, plots=%d,"
                    + " ownedPixels=%d, elapsed=%.2fs%n",
                CANVAS_WIDTH,
                CANVAS_HEIGHT,
                plots.size(),
                ownedPixels,
                elapsedSeconds);
        } finally {
            deleteRecursively(tempDirectory);
        }
    }

    private static List<PlotObject> createGridPlots() {
        List<PlotObject> plots = new ArrayList<>();
        int id = 0;
        for (int y = 0; y < CANVAS_HEIGHT; y += CELL_SIZE) {
            for (int x = 0; x < CANVAS_WIDTH; x += CELL_SIZE) {
                PlotObject plot = new PlotObject();
                plot.setId(id++);
                plot.setBoundaryPoints(List.of(
                    new Point2D.Double(x, y),
                    new Point2D.Double(x + CELL_SIZE, y),
                    new Point2D.Double(x + CELL_SIZE, y + CELL_SIZE),
                    new Point2D.Double(x, y + CELL_SIZE)));
                plots.add(plot);
            }
        }
        return plots;
    }

    private static long validateScaleFile(Path scaleFile)
            throws IOException {
        try (InputStream input =
                new InflaterInputStream(
                    new BufferedInputStream(
                        Files.newInputStream(scaleFile)));
             DataInputStream data = new DataInputStream(input)) {
            int width = data.readInt();
            int height = data.readInt();
            int channels = data.readInt();
            if (width != CELL_SIZE
                    || height != CELL_SIZE
                    || channels != 1) {
                throw new AssertionError(
                    "Unexpected scale mask header in " + scaleFile
                        + ": " + width + "x" + height
                        + ", channels=" + channels);
            }

            long ownedPixels = 0L;
            for (int i = 0; i < width * height; i++) {
                int value = data.readUnsignedByte();
                if (value == 0xFF) {
                    ownedPixels++;
                } else if (value != 0) {
                    throw new AssertionError(
                        "Unexpected scale pixel value " + value
                            + " in " + scaleFile);
                }
            }
            if (ownedPixels != (long) width * height) {
                throw new AssertionError(
                    "Grid province has an incomplete scale mask: "
                        + scaleFile + ", owned=" + ownedPixels);
            }
            return ownedPixels;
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
