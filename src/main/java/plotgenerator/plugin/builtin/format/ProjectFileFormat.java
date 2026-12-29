package plotgenerator.plugin.builtin.format;

import java.io.File;
import java.io.IOException;
import java.util.ArrayList;
import java.util.List;

import plotgenerator.core.PlotManager;
import plotgenerator.core.PlotObject;
import plotgenerator.persistence.ProjectExporter;
import plotgenerator.persistence.ProjectImporter;
import plotgenerator.plugin.ConversionContext;
import plotgenerator.plugin.FileChooserSpec;
import plotgenerator.plugin.InputCollector;
import plotgenerator.plugin.MapFormat;
import plotgenerator.plugin.ProgressSink;

/**
 * 本工具的项目文件（.apgproj）—— 完全双向的格式。
 *
 * <p>项目文件保存地块的全部几何（含孔洞）、id、名称、类型、颜色、邻接与自定义属性，
 * 是唯一一种无损往返的格式：项目 → 任意格式 → 项目不会丢失编辑信息。
 * 读取时把 JSON 反序列化进一个临时仓库再返回地块列表，不触碰全局状态。</p>
 */
public final class ProjectFileFormat implements MapFormat {

    private static final String EXTENSION = "apgproj";

    private final String id;
    private final String displayName;
    private final boolean save;

    private ProjectFileFormat(String id, String displayName, boolean save) {
        this.id = id;
        this.displayName = displayName;
        this.save = save;
    }

    /** 读取+写入：完整的双向项目格式。 */
    public static ProjectFileFormat bidirectional() {
        return new ProjectFileFormat("apgproj", "项目文件（.apgproj）", true);
    }

    @Override
    public String getId() {
        return id;
    }

    @Override
    public String getDisplayName() {
        return displayName;
    }

    @Override
    public String getCategory() {
        return "项目文件";
    }

    @Override
    public boolean canRead() {
        return true;
    }

    @Override
    public boolean canWrite() {
        return save;
    }

    @Override
    public boolean collectReadInputs(InputCollector collector, ConversionContext ctx) {
        File file = collector.chooseFile(FileChooserSpec.file(
            "选择要导入的项目文件",
            "项目文件 (*." + EXTENSION + ")", EXTENSION));
        if (file == null) {
            return false;
        }
        if (!collector.requireFile(file)) {
            return false;
        }
        ctx.setDefinitionFile(file);
        return true;
    }

    @Override
    public List<PlotObject> readPlots(ConversionContext ctx, ProgressSink progress)
            throws IOException {
        File file = ctx.getDefinitionFile();
        if (file == null) {
            throw new IOException("未选择项目文件");
        }
        if (progress != null) {
            progress.setStatus("正在读取项目文件 " + file.getName() + "...");
        }
        PlotManager temporary = new PlotManager();
        new ProjectImporter().importFromJson(temporary, file);
        return new ArrayList<>(temporary.getAllPlots());
    }

    @Override
    public String describeReadInputs() {
        return "- .apgproj 文件：本工具保存的项目（含地块几何、孔洞、邻接与属性）";
    }

    @Override
    public boolean collectWriteInputs(InputCollector collector, ConversionContext ctx,
                                      List<PlotObject> plots) {
        File file = collector.chooseFile(FileChooserSpec.saveFile(
            "保存为项目文件",
            "项目文件 (*." + EXTENSION + ")", EXTENSION));
        if (file == null) {
            return false;
        }
        if (!EXTENSION.equalsIgnoreCase(extensionOf(file.getName()))) {
            file = new File(file.getParent(), file.getName() + "." + EXTENSION);
        }
        ctx.setOutputDirectory(file.getParentFile());
        ctx.setOutputName(file.getName());
        return true;
    }

    @Override
    public void writePlots(PlotManager plots, ConversionContext ctx, ProgressSink progress)
            throws IOException {
        File outputDirectory = ctx.getOutputDirectory();
        String outputName = ctx.getOutputName();
        if (outputDirectory == null || outputName == null) {
            throw new IOException("未选择输出文件");
        }
        if (progress != null) {
            progress.setStatus("正在保存项目文件...");
        }
        File file = new File(outputDirectory, outputName);
        new ProjectExporter().exportToJson(plots, file);
    }

    @Override
    public String describeWriteOutputs() {
        return "- *.apgproj：完整项目文件（几何、孔洞、邻接、类型、颜色、属性），\n"
            + "  可随时重新打开继续编辑，是无损的中间格式。";
    }

    private static String extensionOf(String name) {
        int dot = name.lastIndexOf('.');
        return dot < 0 ? "" : name.substring(dot + 1);
    }
}
