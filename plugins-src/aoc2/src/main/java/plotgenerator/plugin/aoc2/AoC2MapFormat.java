package plotgenerator.plugin.aoc2;

import java.io.File;
import java.io.IOException;
import java.util.List;

import plotgenerator.core.PlotManager;
import plotgenerator.core.PlotObject;
import plotgenerator.plugin.ConversionContext;
import plotgenerator.plugin.FileChooserSpec;
import plotgenerator.plugin.InputCollector;
import plotgenerator.plugin.MapFormat;
import plotgenerator.plugin.ProgressSink;

/**
 * Age of Civilization 2（又名 Age of History 2 / AoC2 / AoH2）地块格式
 * —— 双向（可读可写）外部插件。
 *
 * <p><b>读取</b>：从 AoC2 地图目录导入，自动识别两种等价布局：</p>
 * <ul>
 *   <li><b>游戏内地图</b>（与导出产物同构，推荐）：{@code data/provinces/<id>}
 *       省份矢量数据 + {@code province_names/names} 省份名称；</li>
 *   <li><b>地图编辑器导出</b>：{@code MAP_POINTS.txt}
 *       （或 {@code editor_data/Provinces/mapAoC2_v2.txt}）与可选的
 *       {@code definition.csv}。</li>
 * </ul>
 * <p>两种布局都重建为地块：桥接复合省份被自动拆分，飞地与孔洞分别恢复，
 * 陆海（含湖泊）类型、沿海标记、地形、大陆、邻居与省份名称一并还原，
 * 因此「导出 → 再导入」是一个闭环。</p>
 *
 * <p><b>写入</b>：把地块写成一个游戏内的 AoC2/AoH2 地图目录
 * （{@code config.json}、{@code ico.png}、{@code backgrounds/} 背景图、
 * {@code data/provinces/}、{@code data/scales/}、{@code cities/}、
 * {@code province_names/} 等），结构与游戏自带地图完全一致，
 * 复制进 {@code game/maps/<地图名>/} 即可使用。</p>
 *
 * <p>实现 {@link MapFormat} 后自动参与「任意格式互转」：
 * 既能作为转换源（从 AoC2 地图导入），也能作为转换目标（导出到 AoC2），
 * 方向可交换。</p>
 */
public final class AoC2MapFormat implements MapFormat {

    private static final String ATTR_MAP_DIR = "aoc2.mapDir";
    /** 读取布局标记（Boolean）：true = 游戏内格式，false = 地图编辑器格式。 */
    private static final String ATTR_INGAME = "aoc2.ingame";

    private static final String POINTS_FILE = "MAP_POINTS.txt";
    private static final String EDITOR_POINTS =
            "editor_data/Provinces/mapAoC2_v2.txt";
    private static final String PROVINCES_DIR = "data/provinces";

    @Override
    public String getId() {
        return "aoc2";
    }

    @Override
    public String getDisplayName() {
        return "Age of History 2（AoH2 / AoH2DE）地图";
    }

    @Override
    public String getCategory() {
        return "AoC2";
    }

    @Override
    public boolean canRead() {
        return true;
    }

    @Override
    public boolean canWrite() {
        return true;
    }

    // ------------------------------------------------------------------
    // 读取（导入）侧
    // ------------------------------------------------------------------

    @Override
    public boolean collectReadInputs(InputCollector collector, ConversionContext ctx) {
        File mapDir = collector.chooseFile(FileChooserSpec.directory(
            "[AoC2] 选择 AoC2/AoH2 地图目录（含 data/provinces 或 MAP_POINTS.txt 的文件夹）"));
        if (mapDir == null) {
            return false;
        }
        if (!collector.requireDirectory(mapDir)) {
            return false;
        }

        // 优先识别游戏内地图格式（与导出产物同构）
        if (isIngameMapDir(mapDir)) {
            ctx.setAttribute(ATTR_MAP_DIR, mapDir);
            ctx.setAttribute(ATTR_INGAME, Boolean.TRUE);
            // 游戏内格式的省份元数据在 data/provinces/<id> 里，
            // 不需要色块图与定义文件槽位
            ctx.setMapImage(null);
            ctx.setDefinitionFile(null);
            return true;
        }

        // 回退到地图编辑器格式
        File points = collector.firstExistingFile(
            new File(mapDir, POINTS_FILE),
            new File(mapDir, EDITOR_POINTS),
            new File(mapDir, "mapAoC2_v2.txt"));
        if (points == null) {
            collector.showInfoMessage(
                "所选目录不像 AoC2/AoH2 地图目录：\n"
                    + "既没有游戏内地图格式（data/provinces/<id> 省份数据），\n"
                    + "也没有 MAP_POINTS.txt 或\n"
                    + "editor_data/Provinces/mapAoC2_v2.txt。\n\n"
                    + "请选择包含这些内容的地图根目录。",
                "无法识别的 AoC2 地图目录");
            return false;
        }
        File definition = collector.firstExistingFile(
            new File(mapDir, "definition.csv"),
            new File(mapDir, "definitions.csv"));
        ctx.setAttribute(ATTR_MAP_DIR, mapDir);
        ctx.setAttribute(ATTR_INGAME, Boolean.FALSE);
        ctx.setMapImage(points);
        ctx.setDefinitionFile(definition);
        return true;
    }

    @Override
    public List<PlotObject> readPlots(ConversionContext ctx, ProgressSink progress)
            throws IOException {
        Boolean ingame = ctx.getAttribute(ATTR_INGAME);
        if (ingame != null && ingame.booleanValue()) {
            File mapDir = ctx.getAttribute(ATTR_MAP_DIR);
            if (mapDir == null) {
                throw new IOException("未选择 AoC2 地图目录");
            }
            return new AoC2IngameReader().read(mapDir, progress);
        }
        File points = ctx.getMapImage();
        if (points == null) {
            throw new IOException("未选择 AoC2 地块文件");
        }
        File definition = ctx.getDefinitionFile();
        AoC2MapReader reader = new AoC2MapReader();
        return reader.read(points, definition, progress);
    }

    @Override
    public String describeReadInputs() {
        return "- AoC2/AoH2 地图目录，两种布局均可（自动识别）：\n"
            + "  · 游戏内地图（推荐，与导出产物同构）：data/provinces/<id>\n"
            + "    省份矢量数据 + province_names/names 省份名称；\n"
            + "  · 地图编辑器导出：MAP_POINTS.txt\n"
            + "    （或 editor_data/Provinces/mapAoC2_v2.txt）+ 可选的\n"
            + "    definition.csv（省份 ID / 颜色 / 陆海类型 / 地形）；\n"
            + "- 恢复内容：矢量边界、孔洞与飞地（桥接环自动拆分）、\n"
            + "  陆海类型（含湖泊）、沿海标记、地形、大陆编号、邻居与省份名称。";
    }

    /** 游戏内地图格式的判定：存在 data/provinces/ 且里面至少一个省份文件。 */
    private static boolean isIngameMapDir(File mapDir) {
        File provincesDir = new File(mapDir, PROVINCES_DIR);
        if (!provincesDir.isDirectory()) {
            return false;
        }
        File[] files = provincesDir.listFiles();
        if (files == null) {
            return false;
        }
        for (File file : files) {
            if (file.isFile()) {
                return true;
            }
        }
        return false;
    }

    // ------------------------------------------------------------------
    // 写入（导出）侧
    // ------------------------------------------------------------------

    @Override
    public boolean collectWriteInputs(InputCollector collector, ConversionContext ctx,
                                      List<PlotObject> plots) {
        File outputDir = collector.chooseFile(FileChooserSpec.saveDirectory(
            "[AoC2] 选择地图输出目录（地图名取目录名，将作为游戏内的地图文件夹）"));
        if (outputDir == null) {
            return false;
        }
        ctx.setOutputDirectory(outputDir);
        String name = outputDir.getName();
        ctx.setOutputName((name == null || name.isEmpty()) ? "NewMap" : name);
        if (!collector.requireDirectory(outputDir)) {
            return false;
        }
        return true;
    }

    @Override
    public void writePlots(PlotManager plots, ConversionContext ctx, ProgressSink progress)
            throws IOException {
        File outputDir = ctx.getOutputDirectory();
        if (outputDir == null) {
            throw new IOException("未选择输出目录");
        }
        String mapName = ctx.getOutputName();
        if (mapName == null || mapName.isEmpty()) {
            mapName = outputDir.getName();
            if (mapName == null || mapName.isEmpty()) {
                mapName = "NewMap";
            }
        }
        new AoC2MapWriter(progress).write(plots.getAllPlots(), outputDir, mapName);
    }

    @Override
    public String describeWriteOutputs() {
        return "- AoH2 Definitive Edition 游戏内地图目录（与自带 Earth 地图同构，\n"
            + "  可直接放进 game/maps/<地图名>/）：\n"
            + "- config.json / config_Mobile.json：地图注册信息（含 AoH2DE 的\n"
            + "  MapScaleExtra / ProvinceBorderNew / ProvinceNames / Scenario 字段）\n"
            + "- ico.png：地图缩略图\n"
            + "- backgrounds/<地图名>_L.png、_R.png：进入地图时加载的背景图\n"
            + "    （世界宽 = ×2 左半宽，高 = 背景高）。**这两张必须复制到游戏全局的\n"
            + "    map/backgrounds/ 目录**，否则游戏加载地图时会因缺图直接闪退\n"
            + "- data/provinces/<id>：省份矢量数据（序列化 Province_GameData2：\n"
            + "    顶点、陆/海邻居、与邻居的共享边界、地形与大陆）\n"
            + "- data/scales/provinces/<MapScale>/<id>：省份遮罩（zlib，0xFFFE=省份），\n"
            + "  以及 data/DefinedScales.json、data/ProvinceNamePoints.json、\n"
            + "  data/Lines_Sea.txt、data/wasteland_maps、data/regions\n"
            + "- province_names/names：AoH2DE 逐行格式（行号 = 省份 id，行内容 = 名称）\n"
            + "- cities/：城市（每个陆地省份一个，名称=省份名）与山脉（空）\n"
            + "- overlays/low|high/*_mask.png：5 张地形叠加遮罩（全透明）\n"
            + "- scenarios/main/：AoH2DE 序列化剧本（Scenario_GameData 等 8 个文件 +\n"
            + "  元信息与预览图），自动生成 1..8 个文明、首都、省份归属与核心，\n"
            + "  导出后开图即可选国游玩\n"
            + "- formable_civs、army_boxes、suggested_owners、wonders：空清单/空目录\n\n"
            + "导出后把目录复制到 mod 的 game/maps/<地图名>/，把目录里的\n"
            + "backgrounds/*.png 复制到游戏根目录的 map/backgrounds/，并在游戏根目录的\n"
            + "Age_of_Civilizations.json 里登记 { Folder: \"<地图名>\" } 即可使用。";
    }
}
