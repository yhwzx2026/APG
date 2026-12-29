package plotgenerator.plugin.builtin;

import java.io.File;

import plotgenerator.plugin.ConversionContext;
import plotgenerator.plugin.ConversionMode;
import plotgenerator.plugin.FileChooserSpec;
import plotgenerator.plugin.InputCollector;

/**
 * 「provinces.png/bmp + definition.csv + default.map」类模式
 * （Imperator: Rome / Crusader Kings III）的公共输入收集逻辑。
 *
 * <p>两者的输入序列完全一致，唯一的差异在 YML 选择器的预选行为：
 * CK3 优先把整个项目目录作为预选项（因为其本地化文件按 b_*、sea_* 等前缀
 * 分散在项目目录下），由 {@link #selectProjectDirAsYmlSelection()} 表达。</p>
 */
abstract class AbstractDefinitionMapMode implements ConversionMode {

    /** YML 选择器是否把项目目录（而非自动探测到的单个 yml 文件）作为预选项。 */
    protected abstract boolean selectProjectDirAsYmlSelection();

    protected boolean collectDefinitionMapInputs(InputCollector collector, ConversionContext ctx) {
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

        // definition.csv
        File detectedDefinition = mapDataDir == null ? null
            : collector.firstExistingFile(new File(mapDataDir, "definition.csv"));
        File definitionFile = collector.chooseFile(FileChooserSpec.file(
            "[" + modeName + "] 选择definition.csv",
            modeName + "地块定义 (*.csv)", "csv")
            .currentDirectory(mapDataDir)
            .selectedFile(detectedDefinition));
        if (definitionFile == null) {
            return false;
        }
        ctx.setDefinitionFile(definitionFile);

        // default.map
        File detectedDefaultMap = mapDataDir == null ? null
            : collector.firstExistingFile(new File(mapDataDir, "default.map"));
        File defaultMapFile = collector.chooseFile(FileChooserSpec.file(
            "[" + modeName + "] 选择default.map（用于自动海陆）",
            modeName + "地图分类 (*.map)", "map")
            .currentDirectory(mapDataDir)
            .selectedFile(detectedDefaultMap));
        if (defaultMapFile == null) {
            return false;
        }
        ctx.setDefaultMapFile(defaultMapFile);

        // adjacencies.csv（可选）
        File detectedAdjacencies = mapDataDir == null ? null
            : collector.firstExistingFile(new File(mapDataDir, "adjacencies.csv"));
        File adjacenciesFile = collector.chooseFile(FileChooserSpec.file(
            "[" + modeName + "] 选择adjacencies.csv（可取消）",
            modeName + "特殊邻接 (*.csv)", "csv")
            .currentDirectory(mapDataDir)
            .selectedFile(detectedAdjacencies));
        if (adjacenciesFile != null) {
            ctx.setAdjacenciesFile(adjacenciesFile);
        }

        // YML 或目录（可选）
        File detectedYml = collector.findFirstYmlFile(projectDir, mapDataDir);
        FileChooserSpec ymlSpec = FileChooserSpec.fileOrDirectory(
            "[" + modeName + "] 选择省名翻译YML或目录（可取消）",
            modeName + "本地化文件 (*.yml)", "yml");
        if (projectDir != null && projectDir.isDirectory()) {
            ymlSpec.currentDirectory(projectDir);
            if (selectProjectDirAsYmlSelection()) {
                ymlSpec.selectedFile(projectDir);
            }
        } else if (mapDataDir != null) {
            ymlSpec.currentDirectory(mapDataDir);
        }
        if (!selectProjectDirAsYmlSelection() && detectedYml != null) {
            ymlSpec.selectedFile(detectedYml);
        }
        File ymlDir = collector.chooseFile(ymlSpec);
        if (ymlDir != null) {
            ctx.setYmlDir(ymlDir);
        }

        // 校验
        if (!collector.requireFile(mapImage)) {
            return false;
        }
        if (!collector.requireFile(definitionFile)) {
            return false;
        }
        if (!collector.requireFile(defaultMapFile)) {
            return false;
        }
        if (adjacenciesFile != null && !collector.requireFile(adjacenciesFile)) {
            return false;
        }
        return true;
    }
}
