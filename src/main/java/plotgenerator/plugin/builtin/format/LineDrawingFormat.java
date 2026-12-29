package plotgenerator.plugin.builtin.format;

import java.io.File;
import java.io.IOException;
import java.util.ArrayList;
import java.util.List;

import plotgenerator.core.PlotManager;
import plotgenerator.core.PlotObject;
import plotgenerator.importer.LineDrawingMapImporter;
import plotgenerator.plugin.ConversionContext;
import plotgenerator.plugin.FileChooserSpec;
import plotgenerator.plugin.InputCollector;
import plotgenerator.plugin.MapFormat;
import plotgenerator.plugin.ProgressSink;

/**
 * 手绘线稿（PNG/BMP 位图）—— 只读（转换源）。
 *
 * <p>把位图中的深色线条视为地块边界进行泛洪填充与边界追踪，
 * 参数沿用主界面线稿转换的推荐默认值（阈值 96、最小区域 8 像素、
 * 取样率 10、共享边界容差 0.9px）。线稿是位图格式，没有写入侧。</p>
 *
 * @see LineDrawingMapImporter
 */
public final class LineDrawingFormat implements MapFormat {

    private static final int BLACK_THRESHOLD = 96;
    private static final int MIN_REGION_SIZE = 8;
    private static final int SAMPLE_RATE = 10;
    private static final double BOUNDARY_SMOOTHNESS = 0.9;

    @Override
    public String getId() {
        return "lineart";
    }

    @Override
    public String getDisplayName() {
        return "手绘线稿图（仅导入）";
    }

    @Override
    public String getCategory() {
        return "线稿";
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
            "选择线稿图片",
            "线稿位图 (*.png, *.bmp)", "png", "bmp"));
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
            throw new IOException("未选择线稿图片");
        }
        LineDrawingMapImporter importer = new LineDrawingMapImporter();
        importer.setBlackThreshold(BLACK_THRESHOLD);
        importer.setMinRegionSize(MIN_REGION_SIZE);
        importer.setSimplificationTolerance(SAMPLE_RATE * 0.1);
        importer.setBoundarySmoothness(BOUNDARY_SMOOTHNESS);
        if (progress != null) {
            importer.setProgressCallback((current, total, message) ->
                progress.setStatus(message + " (" + current + "%)"));
        }
        LineDrawingMapImporter.Result result = importer.importFile(file);
        return new ArrayList<>(result.getPlots());
    }

    @Override
    public String describeReadInputs() {
        return "- .png / .bmp 线稿：深色线条围成的封闭区域成为地块；\n"
            + "  细小区域会被合并，默认阈值 96、最小区域 8 像素。";
    }

    @Override
    public boolean collectWriteInputs(InputCollector collector, ConversionContext ctx,
                                      List<PlotObject> plots) {
        throw new UnsupportedOperationException("线稿为位图格式，只支持导入");
    }

    @Override
    public void writePlots(PlotManager plots, ConversionContext ctx, ProgressSink progress) {
        throw new UnsupportedOperationException("线稿为位图格式，只支持导入");
    }

    @Override
    public String describeWriteOutputs() {
        return "线稿为只导入格式，不能作为转换目标。";
    }
}
