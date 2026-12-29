package plotgenerator.plugin.builtin.format;

import java.io.File;
import java.io.IOException;
import java.util.ArrayList;
import java.util.List;

import plotgenerator.core.PlotManager;
import plotgenerator.core.PlotObject;
import plotgenerator.importer.DXFImporter;
import plotgenerator.importer.ImportException;
import plotgenerator.importer.VectorGraphicsData;
import plotgenerator.plugin.ConversionContext;
import plotgenerator.plugin.FileChooserSpec;
import plotgenerator.plugin.InputCollector;
import plotgenerator.plugin.MapFormat;
import plotgenerator.plugin.ProgressSink;
import plotgenerator.recognizer.PlotRecognizer;

/**
 * DXF 矢量图格式 —— 只读（转换源）。
 *
 * <p>用 {@link DXFImporter} 解析 LINE/POLYLINE/LWPOLYLINE 实体，再由
 * {@link PlotRecognizer} 识别封闭地块。DXF 没有简易的写入实现，因此不作为
 * 转换目标；需要矢量中间格式时请使用 {@link SvgVectorFormat}。</p>
 */
public final class DxfVectorFormat implements MapFormat {

    private static final String EXTENSION = "dxf";

    @Override
    public String getId() {
        return "dxf";
    }

    @Override
    public String getDisplayName() {
        return "DXF 矢量图（仅导入）";
    }

    @Override
    public String getCategory() {
        return "矢量图形";
    }

    @Override
    public boolean canRead() {
        return true;
    }

    @Override
    public boolean canWrite() {
        return false;
    }

    @Override
    public boolean collectReadInputs(InputCollector collector, ConversionContext ctx) {
        File file = collector.chooseFile(FileChooserSpec.file(
            "选择 DXF 矢量图",
            "DXF 文件 (*." + EXTENSION + ")", EXTENSION));
        if (file == null) {
            return false;
        }
        if (!collector.requireFile(file)) {
            return false;
        }
        ctx.setMapImage(file);
        return true;
    }

    @Override
    public List<PlotObject> readPlots(ConversionContext ctx, ProgressSink progress)
            throws IOException {
        File file = ctx.getMapImage();
        if (file == null) {
            throw new IOException("未选择 DXF 文件");
        }
        try {
            if (progress != null) {
                progress.setStatus("正在解析 DXF...");
            }
            VectorGraphicsData data = new DXFImporter().importFile(file);
            if (progress != null) {
                progress.setStatus("正在识别闭合地块...");
            }
            PlotRecognizer.RecognitionResult result =
                new PlotRecognizer().recognizeWithConfidence(data);
            if (result == null || !result.isSuccess()) {
                throw new IOException(
                    "未能从 DXF 中识别出封闭地块（路径数: "
                        + (result == null ? 0 : result.getTotalPaths()) + "）");
            }
            return new ArrayList<>(result.getPlots());
        } catch (ImportException ex) {
            throw new IOException("DXF 解析失败: " + ex.getMessage(), ex);
        }
    }

    @Override
    public String describeReadInputs() {
        return "- .dxf 文件：LINE / POLYLINE / LWPOLYLINE 实体中的封闭图形成为地块。";
    }

    @Override
    public boolean collectWriteInputs(InputCollector collector, ConversionContext ctx,
                                      List<PlotObject> plots) {
        throw new UnsupportedOperationException("DXF 格式只支持导入");
    }

    @Override
    public void writePlots(PlotManager plots, ConversionContext ctx, ProgressSink progress) {
        throw new UnsupportedOperationException("DXF 格式只支持导入");
    }

    @Override
    public String describeWriteOutputs() {
        return "DXF 为只导入格式，不能作为转换目标。";
    }
}
