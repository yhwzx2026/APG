package plotgenerator.plugin.builtin;

import java.io.File;
import java.io.IOException;

import plotgenerator.importer.ParadoxMapImporter;
import plotgenerator.plugin.ConversionContext;
import plotgenerator.plugin.ConversionMode;
import plotgenerator.plugin.FileChooserSpec;
import plotgenerator.plugin.InputCollector;
import plotgenerator.plugin.ProgressSink;

/**
 * 欧陆风云5（EU5）地块转换模式：locations.png + named_locations 定义。
 */
public class Eu5Mode implements ConversionMode {

    @Override
    public String getId() {
        return "eu5";
    }

    @Override
    public String getDisplayName() {
        return "欧陆风云5地块转换";
    }

    @Override
    public boolean collectInputs(InputCollector collector, ConversionContext ctx) {
        String modeName = getDisplayName();

        File mapImage = collector.chooseFile(FileChooserSpec.file(
            "[" + modeName + "] 选择locations.png文件",
            "PNG图片 (*.png)", "png"));
        if (mapImage == null) {
            return false;
        }
        ctx.setMapImage(mapImage);
        File mapDataDir = mapImage.getParentFile();
        File projectDir = mapDataDir == null ? null : mapDataDir.getParentFile();

        // 地块定义（0_default.txt / 00_default.txt）
        File detectedDefinition = collector.firstExistingFile(
            new File(mapDataDir, "named_locations/00_default.txt"),
            new File(mapDataDir, "named_locations/0_default.txt"),
            new File(mapDataDir, "00_default.txt"),
            new File(mapDataDir, "0_default.txt"));
        File namedLocationsDir = mapDataDir == null ? null
            : new File(mapDataDir, "named_locations");
        File definitionFile = collector.chooseFile(FileChooserSpec.file(
            "[" + modeName + "] 选择0_default.txt或00_default.txt",
            "EU5地块定义 (*.txt)", "txt")
            .currentDirectory(namedLocationsDir != null && namedLocationsDir.isDirectory()
                ? namedLocationsDir : mapDataDir)
            .selectedFile(detectedDefinition));
        if (definitionFile == null) {
            return false;
        }
        ctx.setDefinitionFile(definitionFile);

        // 邻接（可选）
        File detectedAdjacencies = mapDataDir == null ? null
            : collector.firstExistingFile(new File(mapDataDir, "adjacencies.csv"));
        File adjacenciesFile = collector.chooseFile(FileChooserSpec.file(
            "[" + modeName + "] 选择adjacencies.csv（取消则跳过）",
            "EU5邻接数据 (*.csv)", "csv")
            .currentDirectory(mapDataDir)
            .selectedFile(detectedAdjacencies));
        if (adjacenciesFile != null) {
            ctx.setAdjacenciesFile(adjacenciesFile);
        }

        // 省名翻译 YML 或目录（可选）
        File detectedYml = collector.findFirstYmlFile(projectDir, mapDataDir);
        FileChooserSpec ymlSpec = FileChooserSpec.fileOrDirectory(
            "[" + modeName + "] 选择省名翻译YML或目录（可取消）",
            "EU5本地化文件 (*.yml)", "yml");
        if (projectDir != null && projectDir.isDirectory()) {
            ymlSpec.currentDirectory(projectDir);
        } else if (mapDataDir != null) {
            ymlSpec.currentDirectory(mapDataDir);
        }
        if (detectedYml != null) {
            ymlSpec.selectedFile(detectedYml);
        }
        File ymlDir = collector.chooseFile(ymlSpec);
        if (ymlDir != null) {
            ctx.setYmlDir(ymlDir);
        }

        // 无对话框的附属文件：自动探测
        if (mapDataDir != null) {
            ctx.setDefaultMapFile(
                collector.firstExistingFile(new File(mapDataDir, "default.map")));
            ctx.setLocationTemplatesFile(
                collector.firstExistingFile(new File(mapDataDir, "location_templates.txt")));
        }

        // 校验
        if (!collector.requireFile(mapImage)) {
            return false;
        }
        if (!collector.requireFile(definitionFile)) {
            return false;
        }
        if (adjacenciesFile != null && !collector.requireFile(adjacenciesFile)) {
            return false;
        }
        return true;
    }

    @Override
    public void loadDefinitions(ParadoxMapImporter importer, ConversionContext ctx, ProgressSink progress)
            throws IOException {
        progress.setStatus("正在读取EU5 0_default.txt/00_default.txt...");
        importer.loadEU5Definitions(
            ctx.getDefinitionFile(), ctx.getDefaultMapFile(), ctx.getLocationTemplatesFile());

        if (ctx.getYmlDir() != null) {
            progress.setStatus("正在读取EU5 YML地名...");
            importer.loadEU5ProvinceNamesFromYML(ctx.getYmlDir());
        }
        if (ctx.getAdjacenciesFile() != null) {
            progress.setStatus("正在读取EU5 adjacencies.csv...");
            importer.loadEU5Adjacencies(ctx.getAdjacenciesFile());
        }
    }

    @Override
    public String describeResultStats(ParadoxMapImporter importer) {
        return "EU5特殊邻接: " + importer.getEU5AdjacencyCount()
            + "（海路: " + importer.getEU5SeaAdjacencyCount()
            + "，跳过: " + importer.getEU5SkippedAdjacencyCount() + "）\n";
    }

    @Override
    public String describeExpectedInput() {
        return "- locations.png：24位RGB PNG色块图\n"
            + "- named_locations/0_default.txt或00_default.txt：地块定义\n"
            + "- adjacencies.csv：可选的跨海邻接";
    }

    @Override
    public boolean usesYmlTranslationToggle() {
        return true;
    }
}
