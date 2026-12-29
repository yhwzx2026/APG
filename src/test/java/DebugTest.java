import java.io.File;
import java.util.List;

import plotgenerator.core.PlotObject;
import plotgenerator.importer.ParadoxMapImporter;

/**
 * Manual Paradox importer probe for a user-supplied EU4 or HOI4 map.
 */
public final class DebugTest {

    private DebugTest() {
    }

    public static void main(String[] args) throws Exception {
        if (args.length < 2 || args.length > 4) {
            System.out.println(
                "Usage: DebugTest <definition.csv> <provinces.bmp>"
                    + " [eu4|hoi4] [tolerance]");
            return;
        }

        File definition = new File(args[0]);
        File bitmap = new File(args[1]);
        String format = args.length >= 3 ? args[2] : "eu4";
        double tolerance =
            args.length >= 4 ? Double.parseDouble(args[3]) : 0.9;
        if (!definition.isFile() || !bitmap.isFile()) {
            throw new IllegalArgumentException(
                "Definition or provinces bitmap does not exist");
        }
        if (!Double.isFinite(tolerance) || tolerance < 0.0) {
            throw new IllegalArgumentException(
                "Tolerance must be a finite value >= 0");
        }

        ParadoxMapImporter importer = new ParadoxMapImporter();
        importer.setSimplificationTolerance(tolerance);
        importer.setProgressCallback((current, total, message) -> {
            if (current % 10 == 0 || current >= 95) {
                System.out.println(
                    "[progress] " + current + "/" + total + " - " + message);
            }
        });

        if ("hoi4".equalsIgnoreCase(format)) {
            importer.loadHOI4Definition(definition);
        } else if ("eu4".equalsIgnoreCase(format)) {
            importer.loadDefinition(definition);
        } else {
            throw new IllegalArgumentException(
                "Format must be either eu4 or hoi4");
        }
        System.out.println(
            "definitions=" + importer.getColorToProvinceMap().size());

        long started = System.nanoTime();
        importer.loadProvinceImage(bitmap);
        List<PlotObject> plots = importer.extractProvinces();

        long totalPoints = 0;
        int maximumPoints = 0;
        int minimumPoints = Integer.MAX_VALUE;
        for (PlotObject plot : plots) {
            int count = plot.getBoundaryPoints() == null
                ? 0 : plot.getBoundaryPoints().size();
            totalPoints += count;
            maximumPoints = Math.max(maximumPoints, count);
            minimumPoints = Math.min(minimumPoints, count);
        }
        if (plots.isEmpty()) {
            minimumPoints = 0;
        }

        System.out.printf(
            "plots=%d points=%d average=%.2f min=%d max=%d elapsed=%.2fs%n",
            plots.size(),
            totalPoints,
            plots.isEmpty() ? 0.0 : (double) totalPoints / plots.size(),
            minimumPoints,
            maximumPoints,
            (System.nanoTime() - started) / 1_000_000_000.0);
    }
}
