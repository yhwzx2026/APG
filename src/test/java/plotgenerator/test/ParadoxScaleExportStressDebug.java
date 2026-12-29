package plotgenerator.test;

import java.io.BufferedInputStream;
import java.io.DataInputStream;
import java.io.File;
import java.io.IOException;
import java.io.InputStream;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.Comparator;
import java.util.HashSet;
import java.util.List;
import java.util.Locale;
import java.util.Set;
import java.util.stream.Collectors;
import java.util.zip.InflaterInputStream;

import plotgenerator.core.PlotObject;
import plotgenerator.importer.ParadoxMapImporter;
import plotgenerator.persistence.ScaleFileExporter;

/**
 * Imports a real EU4 or HOI4 province bitmap, exports every scale mask through
 * the shared Paradox/AoH path, and verifies that no province is omitted or empty.
 */
public final class ParadoxScaleExportStressDebug {

    private ParadoxScaleExportStressDebug() {
    }

    public static void main(String[] args) throws Exception {
        if (args.length < 2 || args.length > 3) {
            throw new IllegalArgumentException(
                "Usage: ParadoxScaleExportStressDebug"
                    + " <definition.csv> <provinces.bmp> [tolerance]");
        }

        File definition = new File(args[0]);
        File provinces = new File(args[1]);
        double tolerance =
            args.length == 3 ? Double.parseDouble(args[2]) : 0.9;
        if (!definition.isFile() || !provinces.isFile()) {
            throw new IllegalArgumentException(
                "Definition or provinces bitmap does not exist");
        }
        if (!Double.isFinite(tolerance) || tolerance < 0.0) {
            throw new IllegalArgumentException(
                "Tolerance must be a finite value >= 0");
        }

        long started = System.nanoTime();
        ImportResult imported =
            importMap(definition, provinces, tolerance);
        long importedAt = System.nanoTime();

        Path output =
            Files.createTempDirectory("plotgenerator-paradox-scales-");
        Path scaleDirectory = output.resolve("1");
        try {
            System.gc();
            new ScaleFileExporter()
                .setCanvasSize(imported.width, imported.height)
                .setLogInterval(imported.plots.size())
                .addScaleLevel(1, scaleDirectory.toFile())
                .exportAll(imported.plots);

            validateScaleFiles(scaleDirectory, imported.plots);

            long finished = System.nanoTime();
            System.out.printf(
                "[PASS] Real %s scale export: %dx%d, plots=%d,"
                    + " import=%.2fs, scales=%.2fs, total=%.2fs%n",
                imported.game,
                imported.width,
                imported.height,
                imported.plots.size(),
                seconds(importedAt - started),
                seconds(finished - importedAt),
                seconds(finished - started));
        } finally {
            deleteRecursively(output);
        }
    }

    private static ImportResult importMap(
            File definition,
            File provinces,
            double tolerance) throws Exception {
        boolean eu4 = isEu4Definition(definition);
        ParadoxMapImporter importer = new ParadoxMapImporter();
        if (eu4) {
            importer.loadDefinition(definition);
        } else {
            importer.loadHOI4Definition(definition);
        }
        importer.loadProvinceImage(provinces);
        importer.setBoundarySmoothness(tolerance);
        importer.setMinProvinceSize(1);
        importer.setColorMatchThreshold(0);
        List<PlotObject> plots = importer.extractProvinces();
        if (plots.isEmpty()) {
            throw new AssertionError(
                "Real " + (eu4 ? "EU4" : "HOI4")
                    + " import produced no provinces");
        }
        return new ImportResult(
            eu4 ? "EU4" : "HOI4",
            importer.getImageWidth(),
            importer.getImageHeight(),
            plots);
    }

    private static boolean isEu4Definition(File definition)
            throws IOException {
        try (var reader = Files.newBufferedReader(
                definition.toPath(), StandardCharsets.UTF_8)) {
            String firstLine = reader.readLine();
            return firstLine != null
                && firstLine.toLowerCase(Locale.ROOT)
                    .startsWith("province;");
        }
    }

    private static void validateScaleFiles(
            Path scaleDirectory,
            List<PlotObject> plots) throws IOException {
        Set<Integer> ids = new HashSet<>();
        for (PlotObject plot : plots) {
            if (!ids.add(plot.getId())) {
                throw new AssertionError(
                    "Duplicate exported plot ID: " + plot.getId());
            }
        }

        long fileCount;
        try (var files = Files.list(scaleDirectory)) {
            fileCount = files.filter(Files::isRegularFile).count();
        }
        if (fileCount != plots.size()) {
            throw new AssertionError(
                "Scale file count mismatch: expected=" + plots.size()
                    + ", actual=" + fileCount);
        }

        for (PlotObject plot : plots) {
            Path scaleFile =
                scaleDirectory.resolve(String.valueOf(plot.getId()));
            if (!Files.isRegularFile(scaleFile)) {
                throw new AssertionError(
                    "Missing scale file for plot " + plot.getId());
            }
            validateScaleFile(scaleFile);
        }
    }

    private static void validateScaleFile(Path scaleFile)
            throws IOException {
        try (InputStream input =
                new InflaterInputStream(
                    new BufferedInputStream(
                        Files.newInputStream(scaleFile)));
             DataInputStream data = new DataInputStream(input)) {
            int width = data.readInt();
            int height = data.readInt();
            int channels = data.readInt();
            if (width <= 0 || height <= 0 || channels != 1) {
                throw new AssertionError(
                    "Invalid scale mask header in " + scaleFile
                        + ": " + width + "x" + height
                        + ", channels=" + channels);
            }

            long pixelCount = (long) width * height;
            if (pixelCount > Integer.MAX_VALUE) {
                throw new AssertionError(
                    "Scale mask exceeds Java array limits: "
                        + scaleFile);
            }
            boolean foreground = false;
            for (long i = 0; i < pixelCount; i++) {
                int value = data.readUnsignedByte();
                if (value == 0xFF) {
                    foreground = true;
                } else if (value != 0) {
                    throw new AssertionError(
                        "Unexpected scale pixel " + value
                            + " in " + scaleFile);
                }
            }
            if (!foreground) {
                throw new AssertionError(
                    "Scale mask has no foreground pixel: "
                        + scaleFile);
            }
        }
    }

    private static double seconds(long nanoseconds) {
        return nanoseconds / 1_000_000_000.0;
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

    private static final class ImportResult {
        private final String game;
        private final int width;
        private final int height;
        private final List<PlotObject> plots;

        private ImportResult(
                String game,
                int width,
                int height,
                List<PlotObject> plots) {
            this.game = game;
            this.width = width;
            this.height = height;
            this.plots = plots;
        }
    }
}
