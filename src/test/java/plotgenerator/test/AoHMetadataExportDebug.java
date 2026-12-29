package plotgenerator.test;

import java.awt.geom.Point2D;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.Comparator;
import java.util.List;

import plotgenerator.core.PlotManager;
import plotgenerator.core.PlotObject;
import plotgenerator.core.PlotType;
import plotgenerator.persistence.AoHMapExporter;

public final class AoHMetadataExportDebug {

    private AoHMetadataExportDebug() {
    }

    public static void main(String[] args) throws Exception {
        Path tempDirectory =
            Files.createTempDirectory("plotgenerator-metadata-debug-");
        try {
            PlotManager plots = createCoverage();
            Path automatic = tempDirectory.resolve("automatic");
            AoHMapExporter exporter = new AoHMapExporter();
            exporter.setExportScaleFiles(false);
            exporter.exportToAoHFormat(
                plots,
                automatic.toFile(),
                "MetadataDebug",
                AoHMapExporter.ExportSettings.white(
                    120, 40, 1, 1,
                    true, true, true, true, true));

            String details = Files.readString(
                automatic.resolve("data/ProvinceDetails.json"),
                StandardCharsets.UTF_8);
            assertContains(
                details,
                "{pid:0,co:2,re:2,tr:13,lp:-1",
                "Europe/mountain metadata was not exported");
            assertContains(
                details,
                "{pid:1,co:1,re:1,tr:5,lp:-1",
                "Asia/forest metadata was not exported");
            assertContains(
                details,
                "{pid:2,co:0,re:0,tr:0,lp:-2",
                "water metadata must remain Ocean terrain");

            String continents = Files.readString(
                automatic.resolve("Continents.json"),
                StandardCharsets.UTF_8);
            assertOrdered(
                continents, "\"Ocean\"", "\"Asia\"",
                "\"Europe\"", "\"Land\"");

            String regions = Files.readString(
                automatic.resolve("GeographicalRegions.json"),
                StandardCharsets.UTF_8);
            assertOrdered(
                regions, "\"Default\"", "\"east_region\"",
                "\"west_region\"");

            Path legacy = tempDirectory.resolve("legacy");
            AoHMapExporter legacyExporter = new AoHMapExporter();
            legacyExporter.setExportScaleFiles(false);
            legacyExporter.exportToAoHFormat(
                plots,
                legacy.toFile(),
                "LegacyDebug",
                AoHMapExporter.ExportSettings.white(
                    120, 40, 1, 1));
            String legacyDetails = Files.readString(
                legacy.resolve("data/ProvinceDetails.json"),
                StandardCharsets.UTF_8);
            assertContains(
                legacyDetails,
                "{pid:0,co:0,re:0,tr:0,lp:-1",
                "legacy ExportSettings changed behavior");

            System.out.println(
                "[PASS] AoH terrain, continent and region conversion "
                    + "with deterministic indexes and legacy compatibility");
        } finally {
            deleteRecursively(tempDirectory);
        }
    }

    private static PlotManager createCoverage() {
        PlotManager manager = new PlotManager();

        PlotObject europe = rectanglePlot(
            0, 0, 0, 40, 40, 0xCC5555);
        europe.setProperty("provinceType", "land");
        europe.setProperty("terrainType", "mountains");
        europe.setProperty("sourceTerrainType", "alpine mountains");
        europe.setProperty("continentName", "Europe");
        europe.setProperty("regionName", "west_region");
        manager.addPlot(europe);

        PlotObject asia = rectanglePlot(
            1, 40, 0, 80, 40, 0x55AA55);
        asia.setProperty("provinceType", "land");
        asia.setProperty("terrainType", "forest");
        asia.setProperty("sourceTerrainType", "temperate forest");
        asia.setProperty("continentName", "Asia");
        asia.setProperty("regionName", "east_region");
        manager.addPlot(asia);

        PlotObject ocean = rectanglePlot(
            2, 80, 0, 120, 40, 0x5555CC);
        ocean.setType(PlotType.WATER);
        ocean.setProperty("provinceType", "sea");
        ocean.setProperty("terrainType", "ocean");
        ocean.setProperty("continentName", "Europe");
        ocean.setProperty("regionName", "west_region");
        manager.addPlot(ocean);
        return manager;
    }

    private static PlotObject rectanglePlot(
            int id,
            double minX,
            double minY,
            double maxX,
            double maxY,
            int rgb) {
        PlotObject plot = new PlotObject(id);
        plot.setColorRGB(rgb);
        plot.setBoundaryPoints(List.of(
            new Point2D.Double(minX, minY),
            new Point2D.Double(maxX, minY),
            new Point2D.Double(maxX, maxY),
            new Point2D.Double(minX, maxY)));
        return plot;
    }

    private static void assertOrdered(
            String content, String... values) {
        int previous = -1;
        for (String value : values) {
            int index = content.indexOf(value);
            if (index <= previous) {
                throw new AssertionError(
                    "value is missing or out of order: " + value);
            }
            previous = index;
        }
    }

    private static void assertContains(
            String content,
            String expected,
            String message) {
        if (!content.contains(expected)) {
            throw new AssertionError(
                message + "\nExpected: " + expected
                    + "\nActual: " + content);
        }
    }

    private static void deleteRecursively(Path root)
            throws Exception {
        if (!Files.exists(root)) return;
        try (var paths = Files.walk(root)) {
            paths.sorted(Comparator.reverseOrder())
                .forEach(path -> {
                    try {
                        Files.deleteIfExists(path);
                    } catch (Exception exception) {
                        throw new RuntimeException(exception);
                    }
                });
        }
    }
}
