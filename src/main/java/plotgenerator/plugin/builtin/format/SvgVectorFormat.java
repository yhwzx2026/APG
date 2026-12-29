package plotgenerator.plugin.builtin.format;

import java.awt.geom.Point2D;
import java.awt.geom.Rectangle2D;
import java.io.BufferedWriter;
import java.io.File;
import java.io.FileOutputStream;
import java.io.IOException;
import java.io.OutputStreamWriter;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;

import plotgenerator.core.PlotManager;
import plotgenerator.core.PlotObject;
import plotgenerator.importer.ImportException;
import plotgenerator.importer.SVGImporter;
import plotgenerator.importer.VectorGraphicsData;
import plotgenerator.plugin.ConversionContext;
import plotgenerator.plugin.FileChooserSpec;
import plotgenerator.plugin.InputCollector;
import plotgenerator.plugin.MapFormat;
import plotgenerator.plugin.ProgressSink;
import plotgenerator.recognizer.PlotRecognizer;

/**
 * SVG 矢量图格式 —— 双向。
 *
 * <p><b>读取</b>：用 {@link SVGImporter} 解析路径，再由
 * {@link PlotRecognizer} 把闭合路径识别为地块（与主界面「导入矢量图」一致）。</p>
 *
 * <p><b>写入</b>：把每个地块写成一条 {@code fill-rule="evenodd"} 的
 * {@code <path>}（外环 + 孔洞），颜色取自地块自身的颜色。SVG 是通用的矢量交换格式，
 * 适合作为 P 社地图与线稿之间的中间产物。</p>
 */
public final class SvgVectorFormat implements MapFormat {

    private static final String EXTENSION = "svg";

    @Override
    public String getId() {
        return "svg";
    }

    @Override
    public String getDisplayName() {
        return "SVG 矢量图（读+写）";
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
        return true;
    }

    @Override
    public boolean collectReadInputs(InputCollector collector, ConversionContext ctx) {
        File file = collector.chooseFile(FileChooserSpec.file(
            "选择 SVG 矢量图",
            "SVG 文件 (*." + EXTENSION + ")", EXTENSION));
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
            throw new IOException("未选择 SVG 文件");
        }
        try {
            if (progress != null) {
                progress.setStatus("正在解析 SVG...");
            }
            VectorGraphicsData data = new SVGImporter().importFile(file);
            if (progress != null) {
                progress.setStatus("正在识别闭合地块...");
            }
            PlotRecognizer.RecognitionResult result =
                new PlotRecognizer().recognizeWithConfidence(data);
            if (result == null || !result.isSuccess()) {
                throw new IOException(
                    "未能从 SVG 中识别出封闭地块（路径数: "
                        + (result == null ? 0 : result.getTotalPaths()) + "）");
            }
            return new ArrayList<>(result.getPlots());
        } catch (ImportException ex) {
            throw new IOException("SVG 解析失败: " + ex.getMessage(), ex);
        }
    }

    @Override
    public String describeReadInputs() {
        return "- .svg 文件：其中的闭合路径会被识别为地块；\n"
            + "  未闭合或自相交的路径会被跳过。";
    }

    @Override
    public boolean collectWriteInputs(InputCollector collector, ConversionContext ctx,
                                      List<PlotObject> plots) {
        File file = collector.chooseFile(FileChooserSpec.saveFile(
            "保存为 SVG 矢量图",
            "SVG 文件 (*." + EXTENSION + ")", EXTENSION));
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
            progress.setStatus("正在写出 SVG...");
        }
        writeSvg(new File(outputDirectory, outputName), plots.getAllPlots());
    }

    @Override
    public String describeWriteOutputs() {
        return "- .svg：每个地块一条 fill-rule=\"evenodd\" 的路径（外环 + 孔洞），\n"
            + "  可被 Inkscape/Illustrator 或本工具重新读回。";
    }

    private static void writeSvg(File file, List<PlotObject> plots) throws IOException {
        double minX = 0;
        double minY = 0;
        double maxX = 1;
        double maxY = 1;
        boolean boundsKnown = false;
        for (PlotObject plot : plots) {
            Rectangle2D bounds = plot.getBounds();
            if (bounds == null || bounds.isEmpty()) {
                continue;
            }
            if (!boundsKnown) {
                minX = bounds.getMinX();
                minY = bounds.getMinY();
                maxX = bounds.getMaxX();
                maxY = bounds.getMaxY();
                boundsKnown = true;
            } else {
                minX = Math.min(minX, bounds.getMinX());
                minY = Math.min(minY, bounds.getMinY());
                maxX = Math.max(maxX, bounds.getMaxX());
                maxY = Math.max(maxY, bounds.getMaxY());
            }
        }
        if (!boundsKnown) {
            throw new IOException("地块没有有效几何形状，无法写出 SVG");
        }

        try (BufferedWriter writer = new BufferedWriter(new OutputStreamWriter(
                new FileOutputStream(file), StandardCharsets.UTF_8))) {
            writer.write(String.format(Locale.ROOT,
                "<?xml version=\"1.0\" encoding=\"UTF-8\" standalone=\"no\"?>%n"));
            writer.write(String.format(Locale.ROOT,
                "<svg xmlns=\"http://www.w3.org/2000/svg\" version=\"1.1\"%n"));
            writer.write(String.format(Locale.ROOT,
                "     viewBox=\"%d %d %d %d\" width=\"%d\" height=\"%d\">%n",
                (int) Math.floor(minX), (int) Math.floor(minY),
                (int) Math.ceil(maxX - minX), (int) Math.ceil(maxY - minY),
                (int) Math.ceil(maxX - minX), (int) Math.ceil(maxY - minY)));
            for (PlotObject plot : plots) {
                String path = buildPathData(plot);
                if (path.isEmpty()) {
                    continue;
                }
                int rgb = plot.getColorRGB() & 0x00FFFFFF;
                writer.write(String.format(Locale.ROOT,
                    "  <path d=\"%s\" fill=\"#%06X\" fill-rule=\"evenodd\" "
                        + "stroke=\"#%06X\" stroke-width=\"0.5\"/>%n",
                    path, rgb, rgb));
            }
            writer.write("</svg>\n");
        }
    }

    private static String buildPathData(PlotObject plot) {
        List<Point2D.Double> outer = plot.getBoundaryPoints();
        if (outer == null || outer.size() < 3) {
            return "";
        }
        StringBuilder builder = new StringBuilder();
        appendRing(builder, outer);
        for (List<Point2D.Double> hole : plot.getHoleBoundaryPoints()) {
            if (hole != null && hole.size() >= 3) {
                appendRing(builder, hole);
            }
        }
        return builder.toString();
    }

    private static void appendRing(StringBuilder builder, List<Point2D.Double> ring) {
        Point2D.Double first = ring.get(0);
        builder.append('M').append(trim(first.x)).append(' ').append(trim(first.y));
        for (int i = 1; i < ring.size(); i++) {
            Point2D.Double point = ring.get(i);
            builder.append('L').append(trim(point.x)).append(' ').append(trim(point.y));
        }
        builder.append('Z');
    }

    private static String trim(double value) {
        String text = String.format(Locale.ROOT, "%.3f", value);
        if (text.contains(".")) {
            int end = text.length();
            while (end > 1 && text.charAt(end - 1) == '0') {
                end--;
            }
            if (text.charAt(end - 1) == '.') {
                end--;
            }
            text = text.substring(0, end);
        }
        return text;
    }

    private static String extensionOf(String name) {
        int dot = name.lastIndexOf('.');
        return dot < 0 ? "" : name.substring(dot + 1);
    }
}
