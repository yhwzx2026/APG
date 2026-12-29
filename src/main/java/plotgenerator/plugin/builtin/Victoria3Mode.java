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
 * 维多利亚3（Victoria 3）地块转换模式：provinces.png + 地形/default.map/state_regions。
 */
public class Victoria3Mode implements ConversionMode {

    @Override
    public String getId() {
        return "victoria3";
    }

    @Override
    public String getDisplayName() {
        return "维多利亚3地块转换";
    }

    @Override
    public boolean collectInputs(InputCollector collector, ConversionContext ctx) {
        String modeName = getDisplayName();

        File mapImage = collector.chooseFile(FileChooserSpec.file(
            "[" + modeName + "] 选择provinces.png文件",
            "省份色块图 (*.png, *.bmp)", "png", "bmp"));
        if (mapImage == null) {
            return false;
        }
        ctx.setMapImage(mapImage);
        File mapDataDir = mapImage.getParentFile();
        File projectDir = mapDataDir == null ? null : mapDataDir.getParentFile();

        // 省份地形定义
        File detectedTerrains = mapDataDir == null ? null
            : collector.firstExistingFile(new File(mapDataDir, "province_terrains.txt"));
        File terrainFile = collector.chooseFile(FileChooserSpec.file(
            "[" + modeName + "] 选择province_terrains.txt",
            "维多利亚3省份地形定义 (*.txt)", "txt")
            .currentDirectory(mapDataDir)
            .selectedFile(detectedTerrains));
        if (terrainFile == null) {
            return false;
        }
        ctx.setDefinitionFile(terrainFile);

        // default.map（用于自动海陆）
        File detectedDefaultMap = mapDataDir == null ? null
            : collector.firstExistingFile(new File(mapDataDir, "default.map"));
        File defaultMapFile = collector.chooseFile(FileChooserSpec.file(
            "[" + modeName + "] 选择default.map（用于自动海陆）",
            "维多利亚3地图分类 (*.map)", "map")
            .currentDirectory(mapDataDir)
            .selectedFile(detectedDefaultMap));
        if (defaultMapFile == null) {
            return false;
        }
        ctx.setDefaultMapFile(defaultMapFile);

        // state_regions 目录
        File detectedStateRegions = mapDataDir == null ? null
            : new File(mapDataDir, "state_regions");
        File stateRegionsDirectory = collector.chooseFile(FileChooserSpec.directory(
            "[" + modeName + "] 选择state_regions目录")
            .currentDirectory(mapDataDir)
            .selectedFile(detectedStateRegions != null && detectedStateRegions.isDirectory()
                ? detectedStateRegions : null));
        if (stateRegionsDirectory == null) {
            return false;
        }
        ctx.setStateRegionsDirectory(stateRegionsDirectory);

        // 特殊邻接（可选）
        File detectedAdjacencies = mapDataDir == null ? null
            : collector.firstExistingFile(new File(mapDataDir, "adjacencies.csv"));
        File adjacenciesFile = collector.chooseFile(FileChooserSpec.file(
            "[" + modeName + "] 选择adjacencies.csv（可取消）",
            "维多利亚3特殊邻接 (*.csv)", "csv")
            .currentDirectory(mapDataDir)
            .selectedFile(detectedAdjacencies));
        if (adjacenciesFile != null) {
            ctx.setAdjacenciesFile(adjacenciesFile);
        }

        // 州名翻译 YML 或目录（可选）
        File mapLocalizationDir = projectDir == null ? null : new File(projectDir, "map");
        File detectedYml = collector.findFirstYmlFile(projectDir, mapDataDir);
        FileChooserSpec ymlSpec = FileChooserSpec.fileOrDirectory(
            "[" + modeName + "] 选择州名翻译YML或目录（可取消）",
            "维多利亚3本地化文件 (*.yml)", "yml");
        if (mapLocalizationDir != null && mapLocalizationDir.isDirectory()) {
            ymlSpec.currentDirectory(mapLocalizationDir);
            ymlSpec.selectedFile(mapLocalizationDir);
        } else if (projectDir != null && projectDir.isDirectory()) {
            ymlSpec.currentDirectory(projectDir);
            if (detectedYml != null) {
                ymlSpec.selectedFile(detectedYml);
            }
        } else if (mapDataDir != null) {
            ymlSpec.currentDirectory(mapDataDir);
        }
        File ymlDir = collector.chooseFile(ymlSpec);
        if (ymlDir != null) {
            ctx.setYmlDir(ymlDir);
        }

        // 校验
        if (!collector.requireFile(mapImage)) {
            return false;
        }
        if (!collector.requireFile(terrainFile)) {
            return false;
        }
        if (!collector.requireFile(defaultMapFile)) {
            return false;
        }
        if (!collector.requireDirectory(stateRegionsDirectory)) {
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
        progress.setStatus("正在读取维多利亚3地形、海陆与州区域定义...");
        importer.loadVictoria3Definitions(
            ctx.getDefinitionFile(),
            ctx.getDefaultMapFile(),
            ctx.getStateRegionsDirectory());

        if (ctx.getYmlDir() != null) {
            progress.setStatus("正在读取维多利亚3州名YML...");
            importer.loadVictoria3StateNamesFromYML(ctx.getYmlDir());
        }
        if (ctx.getAdjacenciesFile() != null) {
            progress.setStatus("正在读取维多利亚3 adjacencies.csv...");
            importer.loadVictoria3Adjacencies(ctx.getAdjacenciesFile());
        }
    }

    @Override
    public String describeResultStats(ParadoxMapImporter importer) {
        return "维多利亚3特殊邻接: " + importer.getVictoria3AdjacencyCount()
            + "（海路: " + importer.getVictoria3SeaAdjacencyCount()
            + "，跳过: " + importer.getVictoria3SkippedAdjacencyCount() + "）\n";
    }

    @Override
    public String describeExpectedInput() {
        return "- provinces.png：24位RGB PNG色块图\n"
            + "- province_terrains.txt：颜色与地形定义\n"
            + "- default.map：sea_starts与lakes自动海陆分类\n"
            + "- state_regions目录：州、省份与不可通行定义\n"
            + "- adjacencies.csv：可选的特殊邻接\n"
            + "- *.yml或目录：可选的STATE_*州名翻译";
    }

    @Override
    public boolean usesYmlTranslationToggle() {
        return true;
    }
}
