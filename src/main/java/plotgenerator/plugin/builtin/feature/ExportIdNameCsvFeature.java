package plotgenerator.plugin.builtin.feature;

import java.io.BufferedWriter;
import java.io.File;
import java.io.IOException;
import java.io.OutputStreamWriter;
import java.io.Writer;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.util.List;

import plotgenerator.core.PlotObject;
import plotgenerator.plugin.FeatureContext;
import plotgenerator.plugin.FeaturePlugin;
import plotgenerator.plugin.FileChooserSpec;

/**
 * 内置功能插件样板之四：导出 ID/名称清单 CSV（数据交换）。
 *
 * <p>把当前项目全部地块的 ID、名称、类型、面积与顶点数导出为 CSV 文件。
 * 演示了 {@link FeaturePlugin} 的<b>收集输出路径</b>用法：通过
 * {@link plotgenerator.plugin.InputCollector#chooseFile} 的「保存」语义对话框
 * （{@link FileChooserSpec#saveFile}）让用户选择输出文件；用户取消时安静返回。</p>
 *
 * <p>文件使用 UTF-8 编码并写入 BOM，可直接被 Excel 正确打开。</p>
 *
 * @since 1.5.5
 */
public class ExportIdNameCsvFeature implements FeaturePlugin {

    private static final byte[] UTF8_BOM = new byte[] {
        (byte) 0xEF, (byte) 0xBB, (byte) 0xBF
    };

    @Override
    public String getId() {
        return "builtin.export_id_name_csv";
    }

    @Override
    public String getDisplayName() {
        return "导出 ID/名称清单 CSV";
    }

    @Override
    public String getCategory() {
        return "数据交换";
    }

    @Override
    public String getDescription() {
        return "把全部地块的 ID、名称、类型、面积与顶点数导出为 CSV 清单文件\n"
            + "（UTF-8 编码，可直接用 Excel 打开），便于二次处理或对照核查。\n"
            + "前提：项目中至少有一个地块。只读取地块数据，不修改项目。";
    }

    @Override
    public boolean isAvailable(FeatureContext context) {
        return context != null
            && context.getPlotManager() != null
            && context.getPlotManager().getPlotCount() > 0;
    }

    @Override
    public void execute(FeatureContext context) throws IOException {
        List<PlotObject> plots = context.getPlotManager().getAllPlots();
        if (plots.isEmpty()) {
            context.reportInfo(getDisplayName(), "当前项目没有地块。");
            return;
        }

        File suggested = suggestOutputFile(context);
        File output = context.getInputCollector().chooseFile(
            FileChooserSpec.saveFile("导出 ID/名称清单", "CSV 文件 (*.csv)", "csv")
                .selectedFile(suggested));
        if (output == null) {
            return; // 用户取消
        }
        // 保存对话框允许选中已存在文件；覆盖前提示
        if (output.isFile()
                && !context.getInputCollector().confirmYesNo("覆盖已有文件",
                    "文件已存在：\n" + output.getName() + "\n\n确定覆盖吗？")) {
            return;
        }

        context.getProgressSink().setStatus(
            "正在导出 " + plots.size() + " 行清单到 " + output.getName() + "...");

        try (java.io.OutputStream stream = Files.newOutputStream(output.toPath());
                Writer raw = new OutputStreamWriter(stream, StandardCharsets.UTF_8)) {
            // UTF-8 BOM，让 Excel 正确识别编码（必须按原始字节写入，不能再被编码）
            stream.write(UTF8_BOM);
            BufferedWriter writer = new BufferedWriter(raw);
            writer.write("id,name,type,area,vertices");
            writer.newLine();
            for (PlotObject plot : plots) {
                writer.write(Integer.toString(plot.getId()));
                writer.write(',');
                writer.write(csvEscape(plot.getName()));
                writer.write(',');
                writer.write(csvEscape(plot.getType().getDisplayName()));
                writer.write(',');
                writer.write(String.format(java.util.Locale.ROOT, "%.2f",
                    Math.abs(plot.getArea())));
                writer.write(',');
                writer.write(Integer.toString(plot.getPointCount()));
                writer.newLine();
            }
            writer.flush();
        }

        context.reportInfo(getDisplayName(),
            "已导出 " + plots.size() + " 行到\n" + output.getAbsolutePath());
    }

    private static File suggestOutputFile(FeatureContext context) {
        String base = context.getProjectName();
        if (base == null || base.trim().isEmpty()) {
            base = "plots";
        }
        base = base.trim().replaceAll("[\\\\/:*?\"<>|]", "_");
        File dir = null;
        File projectFile = context.getCurrentProjectFile();
        if (projectFile != null) {
            File parent = projectFile.getParentFile();
            if (parent != null && parent.isDirectory()) {
                dir = parent;
            }
        }
        File candidate = new File(dir != null ? dir : new File("."),
            base + ".csv");
        return candidate;
    }

    /** 最小 CSV 转义：含逗号、引号或换行时整体加引号并把内部引号翻倍。 */
    private static String csvEscape(String value) {
        if (value == null) {
            return "";
        }
        boolean needQuote = value.indexOf(',') >= 0
            || value.indexOf('"') >= 0
            || value.indexOf('\n') >= 0
            || value.indexOf('\r') >= 0;
        if (!needQuote) {
            return value;
        }
        return '"' + value.replace("\"", "\"\"") + '"';
    }
}
