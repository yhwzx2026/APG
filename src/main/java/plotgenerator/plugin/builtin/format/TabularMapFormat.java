package plotgenerator.plugin.builtin.format;

import java.io.File;
import java.io.IOException;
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
 * 表格类格式（GeoJSON / CSV）。
 *
 * <p><b>GeoJSON</b> 是双向格式：写入侧复用 {@link ProjectExporter} 的表格导出
 * （适合在 QGIS、kepler.gl 等地理信息工具中查看），读取侧由
 * {@link ProjectImporter#readFromGeoJson} 把 Polygon / MultiPolygon
 * 几何与属性重建为地块，因此 GeoJSON 可以作为任意格式互转的输入源。</p>
 *
 * <p><b>CSV</b> 只导出属性快照、不含几何，因此只能作为导出目标——
 * 需要无损往返请使用项目文件或 GeoJSON。</p>
 */
public final class TabularMapFormat implements MapFormat {

    /** 表格子格式。 */
    public enum Kind {
        GEOJSON("geojson", "GeoJSON 地理数据", "geojson", true),
        CSV("csv", "CSV 属性表（仅导出）", "csv", false);

        private final String id;
        private final String displayName;
        private final String extension;
        private final boolean readable;

        Kind(String id, String displayName, String extension, boolean readable) {
            this.id = id;
            this.displayName = displayName;
            this.extension = extension;
            this.readable = readable;
        }
    }

    private final Kind kind;

    public TabularMapFormat(Kind kind) {
        if (kind == null) {
            throw new IllegalArgumentException("kind must not be null");
        }
        this.kind = kind;
    }

    @Override
    public String getId() {
        return kind.id;
    }

    @Override
    public String getDisplayName() {
        return kind.displayName;
    }

    @Override
    public String getCategory() {
        return "表格数据";
    }

    @Override
    public boolean canRead() {
        return kind.readable;
    }

    @Override
    public boolean canWrite() {
        return true;
    }

    @Override
    public boolean collectReadInputs(InputCollector collector, ConversionContext ctx) {
        if (!kind.readable) {
            throw new UnsupportedOperationException(kind.displayName + " 为只导出格式");
        }
        File file = collector.chooseFile(FileChooserSpec.file(
            "选择要导入的 " + kind.displayName,
            kind.extension.toUpperCase() + " 文件 (*." + kind.extension + ")",
            kind.extension));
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
        if (!kind.readable) {
            throw new UnsupportedOperationException(kind.displayName + " 为只导出格式");
        }
        File file = ctx.getDefinitionFile();
        if (file == null) {
            throw new IOException("未选择输入文件");
        }
        if (progress != null) {
            progress.setStatus("正在读取 " + file.getName() + "...");
        }
        return new ProjectImporter().readFromGeoJson(file);
    }

    @Override
    public String describeReadInputs() {
        if (!kind.readable) {
            return kind.displayName + " 为只导出格式，不能作为转换源。";
        }
        return "- .geojson 文件：标准 GeoJSON FeatureCollection 或 Feature，\n"
            + "  每个多边形 Feature 转为一个地块（含孔洞），\n"
            + "  属性读取 id、名称与类型。";
    }

    @Override
    public boolean collectWriteInputs(InputCollector collector, ConversionContext ctx,
                                      List<PlotObject> plots) {
        File file = collector.chooseFile(FileChooserSpec.saveFile(
            "保存为 " + kind.displayName,
            kind.extension.toUpperCase() + " 文件 (*." + kind.extension + ")",
            kind.extension));
        if (file == null) {
            return false;
        }
        if (!kind.extension.equalsIgnoreCase(extensionOf(file.getName()))) {
            file = new File(file.getParent(),
                file.getName() + "." + kind.extension);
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
        File file = new File(outputDirectory, outputName);
        if (progress != null) {
            progress.setStatus("正在写出 " + file.getName() + "...");
        }
        ProjectExporter exporter = new ProjectExporter();
        if (kind == Kind.GEOJSON) {
            exporter.exportToGeoJson(plots, file);
        } else {
            exporter.exportToCsv(plots, file);
        }
    }

    @Override
    public String describeWriteOutputs() {
        if (kind == Kind.GEOJSON) {
            return "- .geojson：每个地块一个 Feature（多边形含孔洞），\n"
                + "  属性包含 id、名称、类型、面积与邻接。";
        }
        return "- .csv：每个地块一行，列出 id、名称、类型、面积、中心点与邻接。";
    }

    private static String extensionOf(String name) {
        int dot = name.lastIndexOf('.');
        return dot < 0 ? "" : name.substring(dot + 1);
    }
}
