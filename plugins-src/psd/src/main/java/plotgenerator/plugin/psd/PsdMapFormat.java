package plotgenerator.plugin.psd;

import java.awt.GraphicsEnvironment;
import java.awt.GridBagConstraints;
import java.awt.GridBagLayout;
import java.awt.Insets;
import java.io.File;
import java.io.IOException;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.concurrent.atomic.AtomicReference;

import javax.swing.JCheckBox;
import javax.swing.JComboBox;
import javax.swing.JLabel;
import javax.swing.JOptionPane;
import javax.swing.JPanel;
import javax.swing.JScrollPane;
import javax.swing.SwingUtilities;

import plotgenerator.core.PlotManager;
import plotgenerator.core.PlotObject;
import plotgenerator.plugin.ConversionContext;
import plotgenerator.plugin.FileChooserSpec;
import plotgenerator.plugin.InputCollector;
import plotgenerator.plugin.MapFormat;
import plotgenerator.plugin.ProgressSink;

/**
 * Photoshop PSD 地图直接导入插件（只读）。
 *
 * <p>面向「手绘省界图层 + 可选海岸线底图图层」的 PSD 源文件：
 * 低内存流式解析 PSD 图层目录，只解码目标图层；有工作路径/形状矢量锚点时优先
 * 直接提取 JTS 坐标，否则对省界图层分块骨架化并与海岸线外轮廓矢量缝合，
 * 生成无重叠的 {@link PlotObject} 列表。</p>
 */
public final class PsdMapFormat implements MapFormat {

    public static final String ATTR_FILE = "psd.file";
    public static final String ATTR_BOUNDARY_LAYER = "psd.boundaryLayer";
    /** 手绘省界图层列表（可多个，String 值以逗号/分号分隔或直接传 List）。 */
    public static final String ATTR_BOUNDARY_LAYERS = "psd.boundaryLayers";
    public static final String ATTR_COASTLINE_LAYER = "psd.coastlineLayer";
    /** 手绘海岸线与卫星底图提取海岸线冲突时的优先级：manual / satellite / auto。 */
    public static final String ATTR_COASTLINE_PRIORITY = "psd.coastlinePriority";
    public static final String COAST_PRIORITY_MANUAL = "manual";
    public static final String COAST_PRIORITY_SATELLITE = "satellite";
    public static final String COAST_PRIORITY_AUTO = "auto";
    public static final String ATTR_SEA_LAND_LAYER = "psd.seaLandLayer";
    public static final String ATTR_SNAP_TOLERANCE = "psd.snapTolerance";
    public static final String ATTR_MIN_AREA = "psd.minArea";
    /** 是否把 PSD 底图（海陆参考底图/卫星图）作为导出地图的背景图。 */
    public static final String ATTR_USE_BASE_AS_BACKGROUND =
        "psd.useBaseAsBackground";
    /** 显式指定作为背景图的图层名（留空则使用海陆参考底图图层）。 */
    public static final String ATTR_BACKGROUND_LAYER = "psd.backgroundLayer";

    private static final String PROP_USE_BASE_AS_BACKGROUND =
        "plotgenerator.psd.useBaseAsBackground";
    private static final String PROP_BACKGROUND_LAYER =
        "plotgenerator.psd.backgroundLayer";
    private static final String PROP_BACKGROUND_MAX_DIM =
        "plotgenerator.psd.backgroundMaxDim";
    private static final String PROP_BACKGROUND_DIR =
        "plotgenerator.psd.backgroundDir";
    private static final String PROP_BOUNDARY_LAYERS =
        "plotgenerator.psd.boundaryLayer";
    private static final String PROP_COASTLINE_PRIORITY =
        "plotgenerator.psd.coastlinePriority";
    /** 背景 PNG 最长边默认值（与 AoH3 8192 导出相比放大 2 倍，仍足够清晰）。 */
    private static final int DEFAULT_BACKGROUND_MAX_DIM = 4096;

    private static final String NO_COASTLINE_LABEL = "（不使用海岸线底图）";
    private static final String NO_SEA_LAND_LABEL = "（不使用海陆判定）";
    private static final String NO_SEA_LAND_VALUE = "none";
    private static final String FOLLOW_SEA_LAND_BG_LABEL = "（同海陆参考底图）";
    private static final String[] COAST_PRIORITY_LABELS = {
        "手绘海岸线优先（默认）",
        "卫星底图海岸线优先（提取海岸线/湖岸线）",
        "自动（有手绘海岸线用手绘，否则用卫星）"
    };
    private static final String[] COAST_PRIORITY_VALUES = {
        COAST_PRIORITY_MANUAL,
        COAST_PRIORITY_SATELLITE,
        COAST_PRIORITY_AUTO
    };
    private static final String[] BOUNDARY_KEYWORDS = {
        "省界", "边界", "区界", "国界", "手绘", "区划", "省份",
        "线描", "线条", "线稿", "线划", "轮廓线",
        "xianmiao", "xiantiao", "lineart", "line_art", "sketch", "stroke",
        "province", "border", "boundary", "division", "admin", "linework"
    };
    private static final String[] COASTLINE_KEYWORDS = {
        "海岸", "海陆", "底图", "轮廓", "地形",
        "coast", "coastline", "land", "base", "outline", "background", "map"
    };
    private static final String[] SEA_LAND_KEYWORDS = {
        "卫星", "遥感", "影像", "照片", "底图", "地形", "地图", "世界",
        "satellite", "imagery", "image", "photo", "basemap", "base_map",
        "terrain", "world", "earth", "map", "google", "bluemarble", "blue_marble"
    };

    @Override
    public String getId() {
        return "psd";
    }

    @Override
    public String getDisplayName() {
        return "Photoshop PSD 地图（手绘省界）";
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
        File psdFile = ctx.getAttribute(ATTR_FILE);
        if (psdFile == null) {
            psdFile = collector.chooseFile(FileChooserSpec.file(
                "选择 PSD 地图文件", "Photoshop 文档 (*.psd)", "psd"));
            if (psdFile == null) {
                return false;
            }
        }
        if (!collector.requireFile(psdFile)) {
            return false;
        }

        List<PsdReader.Layer> layers;
        int canvasWidth;
        int canvasHeight;
        try (PsdReader reader = PsdReader.open(psdFile)) {
            layers = reader.getLayers();
            canvasWidth = reader.getHeader().width;
            canvasHeight = reader.getHeader().height;
        } catch (IOException ex) {
            collector.showInfoMessage(
                "无法解析 PSD 图层目录：\n" + ex.getMessage()
                    + "\n\n请确认文件是未损坏的 8-bit PSD。",
                "PSD 解析失败");
            return false;
        }
        if (layers.isEmpty()) {
            collector.showInfoMessage(
                "PSD 文件中没有任何图层，无法读取手绘省界。",
                "PSD 没有图层");
            return false;
        }

        List<String> boundaryLayers = parseLayerNames(
            ctx.getAttribute(ATTR_BOUNDARY_LAYERS));
        if (boundaryLayers.isEmpty()) {
            boundaryLayers = parseLayerNames(
                ctx.getAttribute(ATTR_BOUNDARY_LAYER));
        }
        if (boundaryLayers.isEmpty()) {
            boundaryLayers = parseLayerNames(
                System.getProperty(PROP_BOUNDARY_LAYERS));
        }
        String coastlineLayer = ctx.getAttribute(ATTR_COASTLINE_LAYER);
        String seaLandLayer = ctx.getAttribute(ATTR_SEA_LAND_LAYER);
        if (coastlineLayer == null) {
            coastlineLayer = System.getProperty("plotgenerator.psd.coastlineLayer");
        }
        if (seaLandLayer == null) {
            seaLandLayer = System.getProperty("plotgenerator.psd.seaLandLayer");
        }
        String coastlinePriority = ctx.getAttribute(ATTR_COASTLINE_PRIORITY);
        if (coastlinePriority == null) {
            coastlinePriority = System.getProperty(PROP_COASTLINE_PRIORITY);
        }
        coastlinePriority = normalizeCoastPriority(coastlinePriority);
        boolean seaLandOff = isNoLayerValue(seaLandLayer);
        if (seaLandOff) {
            seaLandLayer = null;
        }
        boolean seaLandSpecified = seaLandLayer != null
            && !seaLandLayer.trim().isEmpty();

        String backgroundLayer = ctx.getAttribute(ATTR_BACKGROUND_LAYER);
        if (backgroundLayer == null) {
            backgroundLayer = System.getProperty(PROP_BACKGROUND_LAYER);
        }
        if (backgroundLayer != null) {
            backgroundLayer = backgroundLayer.trim();
            if (backgroundLayer.isEmpty() || isNoLayerValue(backgroundLayer)) {
                backgroundLayer = null;
            }
        }
        Boolean useBaseOverride = readOptionalBoolean(
            ctx.getAttribute(ATTR_USE_BASE_AS_BACKGROUND));
        if (useBaseOverride == null) {
            useBaseOverride = readOptionalBoolean(
                System.getProperty(PROP_USE_BASE_AS_BACKGROUND));
        }

        boolean needPrompt = boundaryLayers.isEmpty() || coastlineLayer == null;
        if (needPrompt) {
            String autoBoundary = autoMatchBoundary(layers);
            String autoCoast = autoMatchCoastline(layers, autoBoundary);
            if (boundaryLayers.isEmpty()) {
                if (autoBoundary != null && !autoBoundary.trim().isEmpty()) {
                    boundaryLayers = new ArrayList<>();
                    boundaryLayers.add(autoBoundary);
                }
            }
            if (coastlineLayer == null) {
                coastlineLayer = autoCoast;
            }
            if (!seaLandSpecified && !seaLandOff) {
                seaLandLayer = autoMatchSeaLand(layers, boundaryLayers,
                    coastlineLayer, canvasWidth, canvasHeight);
            }
            if (!GraphicsEnvironment.isHeadless()) {
                boolean defaultUseBase = useBaseOverride != null
                    ? useBaseOverride.booleanValue()
                    : (backgroundLayer != null || seaLandLayer != null);
                LayerSelection selection = showLayerSelectionDialog(
                    layers, boundaryLayers, coastlineLayer, seaLandLayer,
                    backgroundLayer, defaultUseBase, coastlinePriority);
                if (selection == null) {
                    return false;
                }
                boundaryLayers = selection.boundaryLayers;
                coastlineLayer = selection.coastlineLayer;
                seaLandLayer = selection.seaLandLayer;
                seaLandOff = seaLandLayer == null;
                backgroundLayer = selection.backgroundLayer;
                useBaseOverride = Boolean.valueOf(selection.useBaseAsBackground);
                coastlinePriority = selection.coastlinePriority;
            } else if (boundaryLayers.isEmpty()) {
                collector.showInfoMessage(
                    "无法自动匹配手绘省界图层。\n"
                        + "无界面模式下请通过 -Dplotgenerator.psd.boundaryLayer=图层名 "
                        + "（多个图层用逗号分隔）"
                        + "与 -Dplotgenerator.psd.coastlineLayer=图层名 指定。\n"
                        + "可用图层：" + joinLayerNames(layers),
                    "PSD 图层未指定");
                return false;
            }
        } else if (!seaLandSpecified && !seaLandOff) {
            seaLandLayer = autoMatchSeaLand(layers, boundaryLayers,
                coastlineLayer, canvasWidth, canvasHeight);
        }

        List<String> resolvedBoundaries = new ArrayList<>();
        for (String name : boundaryLayers) {
            PsdReader.Layer layer = findLayer(layers, name);
            if (layer == null) {
                collector.showInfoMessage(
                    "PSD 中找不到手绘省界图层：\"" + name + "\"\n"
                        + "可用图层：" + joinLayerNames(layers),
                    "找不到省界图层");
                return false;
            }
            if (!containsIgnoreCase(resolvedBoundaries, layer.name)) {
                resolvedBoundaries.add(layer.name);
            }
        }
        if (resolvedBoundaries.isEmpty()) {
            collector.showInfoMessage(
                "请至少选择一个手绘省界图层。\n"
                    + "可用图层：" + joinLayerNames(layers),
                "未选择省界图层");
            return false;
        }
        boundaryLayers = resolvedBoundaries;
        if (coastlineLayer != null && !coastlineLayer.trim().isEmpty()
                && findLayer(layers, coastlineLayer) == null) {
            collector.showInfoMessage(
                "PSD 中找不到海岸线底图图层：\"" + coastlineLayer + "\"\n"
                    + "可用图层：" + joinLayerNames(layers),
                "找不到海岸线图层");
            return false;
        }
        if (coastlineLayer != null
                && containsIgnoreCase(boundaryLayers, coastlineLayer)) {
            collector.showInfoMessage(
                "手绘省界图层与海岸线底图图层不能是同一个图层。",
                "图层选择无效");
            return false;
        }
        if (seaLandLayer != null && !seaLandLayer.trim().isEmpty()) {
            if (findLayer(layers, seaLandLayer) == null) {
                collector.showInfoMessage(
                    "PSD 中找不到海陆参考底图图层：\"" + seaLandLayer + "\"\n"
                        + "可用图层：" + joinLayerNames(layers),
                    "找不到海陆参考底图");
                return false;
            }
            if (containsIgnoreCase(boundaryLayers, seaLandLayer)) {
                collector.showInfoMessage(
                    "海陆参考底图图层不能与手绘省界图层相同。",
                    "图层选择无效");
                return false;
            }
        } else {
            seaLandLayer = null;
        }
        if (backgroundLayer != null) {
            if (findLayer(layers, backgroundLayer) == null) {
                collector.showInfoMessage(
                    "PSD 中找不到背景图图层：\"" + backgroundLayer + "\"\n"
                        + "可用图层：" + joinLayerNames(layers),
                    "找不到背景图图层");
                return false;
            }
            if (containsIgnoreCase(boundaryLayers, backgroundLayer)) {
                collector.showInfoMessage(
                    "背景图图层不能与手绘省界图层相同。",
                    "图层选择无效");
                return false;
            }
        }
        boolean useBaseAsBackground;
        if (useBaseOverride != null) {
            useBaseAsBackground = useBaseOverride.booleanValue();
        } else if (backgroundLayer != null) {
            useBaseAsBackground = true;
        } else {
            useBaseAsBackground = seaLandLayer != null;
        }
        if (seaLandLayer == null && backgroundLayer == null) {
            useBaseAsBackground = false;
        }

        ctx.setMapImage(psdFile);
        ctx.setAttribute(ATTR_FILE, psdFile);
        ctx.setAttribute(ATTR_BOUNDARY_LAYERS, boundaryLayers);
        ctx.setAttribute(ATTR_BOUNDARY_LAYER, String.join(",", boundaryLayers));
        ctx.setAttribute(ATTR_COASTLINE_PRIORITY, coastlinePriority);
        ctx.setAttribute(ATTR_COASTLINE_LAYER,
            coastlineLayer == null || coastlineLayer.trim().isEmpty()
                ? null : coastlineLayer);
        ctx.setAttribute(ATTR_SEA_LAND_LAYER,
            seaLandLayer == null ? NO_SEA_LAND_VALUE : seaLandLayer);
        ctx.setAttribute(ATTR_USE_BASE_AS_BACKGROUND,
            useBaseAsBackground ? "true" : "false");
        ctx.setAttribute(ATTR_BACKGROUND_LAYER, backgroundLayer);
        return true;
    }

    @Override
    public List<PlotObject> readPlots(ConversionContext ctx, ProgressSink progress)
            throws IOException {
        File psdFile = ctx.getAttribute(ATTR_FILE);
        if (psdFile == null) {
            psdFile = ctx.getMapImage();
        }
        if (psdFile == null) {
            throw new IOException("未选择 PSD 文件");
        }
        List<String> boundaryLayers = parseLayerNames(
            ctx.getAttribute(ATTR_BOUNDARY_LAYERS));
        if (boundaryLayers.isEmpty()) {
            boundaryLayers = parseLayerNames(
                ctx.getAttribute(ATTR_BOUNDARY_LAYER));
        }
        if (boundaryLayers.isEmpty()) {
            boundaryLayers = parseLayerNames(
                System.getProperty(PROP_BOUNDARY_LAYERS));
        }
        String coastlineLayer = ctx.getAttribute(ATTR_COASTLINE_LAYER);
        String coastlinePriority = ctx.getAttribute(ATTR_COASTLINE_PRIORITY);
        if (coastlinePriority == null) {
            coastlinePriority = System.getProperty(PROP_COASTLINE_PRIORITY);
        }
        coastlinePriority = normalizeCoastPriority(coastlinePriority);
        Object seaLandAttr = ctx.getAttribute(ATTR_SEA_LAND_LAYER);
        String seaLandLayer = null;
        if (seaLandAttr == null) {
            seaLandAttr = System.getProperty("plotgenerator.psd.seaLandLayer");
        }
        if (seaLandAttr != null) {
            String value = seaLandAttr.toString().trim();
            if (!isNoLayerValue(value)) {
                seaLandLayer = value;
            }
        } else {
            // 直接调用 readPlots（未经 collectReadInputs）时也自动匹配海陆参考底图。
            try (PsdReader reader = PsdReader.open(psdFile)) {
                seaLandLayer = autoMatchSeaLand(reader.getLayers(),
                    boundaryLayers, coastlineLayer,
                    reader.getHeader().width, reader.getHeader().height);
            } catch (IOException ignored) {
                seaLandLayer = null;
            }
        }
        double snapTolerance = readDoubleAttribute(
            ctx, ATTR_SNAP_TOLERANCE, 8.0);
        double minArea = readDoubleAttribute(ctx, ATTR_MIN_AREA, 1.0);

        String backgroundLayer = ctx.getAttribute(ATTR_BACKGROUND_LAYER);
        if (backgroundLayer == null) {
            backgroundLayer = System.getProperty(PROP_BACKGROUND_LAYER);
        }
        if (backgroundLayer != null) {
            backgroundLayer = backgroundLayer.trim();
            if (backgroundLayer.isEmpty() || isNoLayerValue(backgroundLayer)) {
                backgroundLayer = null;
            }
        }
        Boolean useBase = readOptionalBoolean(
            ctx.getAttribute(ATTR_USE_BASE_AS_BACKGROUND));
        if (useBase == null) {
            useBase = readOptionalBoolean(
                System.getProperty(PROP_USE_BASE_AS_BACKGROUND));
        }
        boolean useBaseAsBackground = useBase != null
            ? useBase.booleanValue()
            : (backgroundLayer != null || seaLandLayer != null);
        if (seaLandLayer == null && backgroundLayer == null) {
            useBaseAsBackground = false;
        }
        int backgroundMaxDim = readIntProperty(
            PROP_BACKGROUND_MAX_DIM, DEFAULT_BACKGROUND_MAX_DIM);
        File backgroundOut = null;
        if (useBaseAsBackground) {
            String layerKey = backgroundLayer != null
                ? backgroundLayer
                : (seaLandLayer != null ? seaLandLayer : "auto");
            backgroundOut = backgroundCacheFile(
                psdFile, layerKey, backgroundMaxDim);
        }
        boolean reuseBackground = backgroundOut != null
            && backgroundOut.isFile()
            && backgroundOut.length() > 0
            && backgroundOut.lastModified() >= psdFile.lastModified();
        List<PlotObject> plots = PsdMapBuilder.build(
            psdFile, boundaryLayers, coastlineLayer, seaLandLayer,
            coastlinePriority, snapTolerance, minArea, backgroundLayer,
            reuseBackground ? null : backgroundOut, backgroundMaxDim, progress);
        if (plots == null || plots.isEmpty()) {
            throw new IOException("PSD 中没有识别到任何有效地块");
        }
        if (backgroundOut != null && backgroundOut.isFile()
                && backgroundOut.length() > 0) {
            ctx.setAttribute(ConversionContext.ATTR_BACKGROUND_IMAGE,
                backgroundOut.getAbsolutePath());
        } else {
            ctx.setAttribute(ConversionContext.ATTR_BACKGROUND_IMAGE, null);
        }
        return plots;
    }

    @Override
    public String describeReadInputs() {
        return "- Photoshop PSD 地图文件（.psd，8-bit 通道）；\n"
            + "- 手绘省界图层名（可多选，多个图层用逗号分隔或分别勾选）：只读取\n"
            + "  这些图层的 8-bit 通道（优先透明通道）并合并为一份线稿，\n"
            + "  按 1024x1024 分块提取中心线骨架，不做膨胀加粗；\n"
            + "- 海岸线底图图层名（可选）：只取最外层海陆分界轮廓并填充内部孔洞，\n"
            + "  自动抹平底图内部国界/文字/杂线，拿到轮廓后立即释放底图内存；\n"
            + "- 海岸线优先级：手绘海岸线优先（默认）/ 卫星底图海岸线优先 / 自动。\n"
            + "  卫星优先时会从海陆参考底图按海水颜色提取海岸线与湖岸线，\n"
            + "  与手绘海岸线冲突时以卫星底图为准（-Dplotgenerator.psd.coastlinePriority\n"
            + "  =manual|satellite|auto）；\n"
            + "- 海陆参考底图图层名（可选，卫星图/彩色地图）：按采样网格读取颜色，\n"
            + "  把线稿围出的海洋分区标记为海洋地块（WATER / provinceType=sea），\n"
            + "  不再把大片海域当成陆地省份导出；\n"
            + "- 「导出底图图层」与「把底图作为导出地图的背景图」开关（默认开启）：\n"
            + "  勾选后把所选图层（默认同海陆参考底图，也可单独指定任意图层）流式提取\n"
            + "  为 PNG 并挂到地块上，导出 AoH3 时用作 background/ 底图（不再生成纯白\n"
            + "  底图）；取消勾选或 -Dplotgenerator.psd.useBaseAsBackground=false\n"
            + "  则保持纯白底图；\n"
            + "- 若 PSD 图像资源（ID 2000–2997）中存在工作路径或形状矢量锚点，\n"
            + "  会优先直接提取为 JTS 坐标；\n"
            + "- 支持 Raw 与 PackBits RLE 压缩，不把整张 PSD 或无关图层解码成 ARGB。";
    }

    @Override
    public boolean collectWriteInputs(InputCollector collector, ConversionContext ctx,
                                      List<PlotObject> plots) {
        return false;
    }

    @Override
    public void writePlots(PlotManager plots, ConversionContext ctx,
                           ProgressSink progress) throws IOException {
        throw new IOException("PSD 导入插件为只读格式，不支持写出");
    }

    @Override
    public String describeWriteOutputs() {
        return "PSD 插件为只读导入格式，不支持写出。";
    }

    // ------------------------------------------------------------------
    // Layer selection
    // ------------------------------------------------------------------

    private static final class LayerSelection {
        final List<String> boundaryLayers;
        final String coastlineLayer;
        final String seaLandLayer;
        final String backgroundLayer;
        final boolean useBaseAsBackground;
        final String coastlinePriority;

        LayerSelection(List<String> boundaryLayers, String coastlineLayer,
                       String seaLandLayer, String backgroundLayer,
                       boolean useBaseAsBackground, String coastlinePriority) {
            this.boundaryLayers = boundaryLayers;
            this.coastlineLayer = coastlineLayer;
            this.seaLandLayer = seaLandLayer;
            this.backgroundLayer = backgroundLayer;
            this.useBaseAsBackground = useBaseAsBackground;
            this.coastlinePriority = coastlinePriority;
        }
    }

    private static LayerSelection showLayerSelectionDialog(
            List<PsdReader.Layer> layers,
            List<String> preferredBoundaries,
            String preferredCoastline,
            String preferredSeaLand,
            String preferredBackgroundLayer,
            boolean preferredUseBaseAsBackground,
            String preferredCoastPriority) {
        final AtomicReference<LayerSelection> result = new AtomicReference<>();
        Runnable task = () -> {
            List<String> names = new ArrayList<>();
            for (PsdReader.Layer layer : layers) {
                names.add(layer.name);
            }
            JPanel boundaryListPanel = new JPanel();
            boundaryListPanel.setLayout(new javax.swing.BoxLayout(
                boundaryListPanel, javax.swing.BoxLayout.Y_AXIS));
            List<JCheckBox> boundaryChecks = new ArrayList<>();
            for (String name : names) {
                boolean selected = preferredBoundaries != null
                    && containsIgnoreCase(preferredBoundaries, name);
                JCheckBox check = new JCheckBox(name, selected);
                boundaryChecks.add(check);
                boundaryListPanel.add(check);
            }
            if (!hasSelected(boundaryChecks) && !boundaryChecks.isEmpty()) {
                boundaryChecks.get(0).setSelected(true);
            }
            JScrollPane boundaryScroll = new JScrollPane(boundaryListPanel);
            boundaryScroll.setPreferredSize(new java.awt.Dimension(300, 130));

            List<String> coastOptions = new ArrayList<>();
            coastOptions.add(NO_COASTLINE_LABEL);
            coastOptions.addAll(names);
            JComboBox<String> coastCombo =
                new JComboBox<>(coastOptions.toArray(new String[0]));
            if (preferredCoastline != null && !preferredCoastline.isEmpty()
                    && names.contains(preferredCoastline)) {
                coastCombo.setSelectedItem(preferredCoastline);
            }
            JComboBox<String> coastPriorityCombo =
                new JComboBox<>(COAST_PRIORITY_LABELS);
            String normalizedPriority =
                normalizeCoastPriority(preferredCoastPriority);
            for (int i = 0; i < COAST_PRIORITY_VALUES.length; i++) {
                if (COAST_PRIORITY_VALUES[i].equals(normalizedPriority)) {
                    coastPriorityCombo.setSelectedIndex(i);
                    break;
                }
            }
            List<String> seaLandOptions = new ArrayList<>();
            seaLandOptions.add(NO_SEA_LAND_LABEL);
            seaLandOptions.addAll(names);
            JComboBox<String> seaLandCombo =
                new JComboBox<>(seaLandOptions.toArray(new String[0]));
            if (preferredSeaLand != null && !preferredSeaLand.isEmpty()
                    && names.contains(preferredSeaLand)) {
                seaLandCombo.setSelectedItem(preferredSeaLand);
            }
            List<String> bgOptions = new ArrayList<>();
            bgOptions.add(FOLLOW_SEA_LAND_BG_LABEL);
            bgOptions.addAll(names);
            JComboBox<String> bgCombo =
                new JComboBox<>(bgOptions.toArray(new String[0]));
            if (preferredBackgroundLayer != null
                    && !preferredBackgroundLayer.isEmpty()
                    && names.contains(preferredBackgroundLayer)) {
                bgCombo.setSelectedItem(preferredBackgroundLayer);
            }

            JPanel panel = new JPanel(new GridBagLayout());
            GridBagConstraints gbc = new GridBagConstraints();
            gbc.insets = new Insets(4, 4, 4, 4);
            gbc.anchor = GridBagConstraints.WEST;
            gbc.gridx = 0;
            gbc.gridy = 0;
            gbc.anchor = GridBagConstraints.NORTHWEST;
            panel.add(new JLabel("手绘省界图层（可多选）："), gbc);
            gbc.gridx = 1;
            gbc.fill = GridBagConstraints.BOTH;
            gbc.weightx = 1.0;
            gbc.weighty = 1.0;
            panel.add(boundaryScroll, gbc);
            gbc.weighty = 0.0;
            gbc.anchor = GridBagConstraints.WEST;
            gbc.gridx = 0;
            gbc.gridy = 1;
            gbc.fill = GridBagConstraints.NONE;
            gbc.weightx = 0.0;
            panel.add(new JLabel("海岸线底图图层（可选）："), gbc);
            gbc.gridx = 1;
            gbc.fill = GridBagConstraints.HORIZONTAL;
            gbc.weightx = 1.0;
            panel.add(coastCombo, gbc);
            gbc.gridx = 0;
            gbc.gridy = 2;
            gbc.fill = GridBagConstraints.NONE;
            gbc.weightx = 0.0;
            panel.add(new JLabel("海岸线冲突优先级："), gbc);
            gbc.gridx = 1;
            gbc.fill = GridBagConstraints.HORIZONTAL;
            gbc.weightx = 1.0;
            panel.add(coastPriorityCombo, gbc);
            gbc.gridx = 0;
            gbc.gridy = 3;
            gbc.fill = GridBagConstraints.NONE;
            gbc.weightx = 0.0;
            panel.add(new JLabel("海陆参考底图（卫星图，可选）："), gbc);
            gbc.gridx = 1;
            gbc.fill = GridBagConstraints.HORIZONTAL;
            gbc.weightx = 1.0;
            panel.add(seaLandCombo, gbc);
            gbc.gridx = 0;
            gbc.gridy = 4;
            gbc.fill = GridBagConstraints.NONE;
            gbc.weightx = 0.0;
            panel.add(new JLabel("导出底图图层（可选）："), gbc);
            gbc.gridx = 1;
            gbc.fill = GridBagConstraints.HORIZONTAL;
            gbc.weightx = 1.0;
            panel.add(bgCombo, gbc);
            gbc.gridx = 0;
            gbc.gridy = 5;
            gbc.gridwidth = 2;
            gbc.fill = GridBagConstraints.HORIZONTAL;
            gbc.weightx = 1.0;
            JCheckBox chkUseBase = new JCheckBox(
                "同时把该底图作为导出地图的背景图（不再用纯白底图）",
                preferredUseBaseAsBackground);
            panel.add(chkUseBase, gbc);
            // 用户主动选了海陆参考底图或单独的导出底图图层时自动勾选开关，
            // 避免忘记勾选而仍然输出纯白底图。
            seaLandCombo.addActionListener(e -> {
                Object selected = seaLandCombo.getSelectedItem();
                if (selected != null && !NO_SEA_LAND_LABEL.equals(selected)) {
                    chkUseBase.setSelected(true);
                }
            });
            bgCombo.addActionListener(e -> {
                Object selected = bgCombo.getSelectedItem();
                if (selected != null
                        && !FOLLOW_SEA_LAND_BG_LABEL.equals(selected)) {
                    chkUseBase.setSelected(true);
                }
            });
            gbc.gridy = 6;
            panel.add(new JLabel(
                "<html><font color='gray'><i>勾选后，导出 AoH3 时用所选图层生成 "
                    + "background/ 底图切片；取消勾选则保持纯白底图。</i></font></html>"),
                gbc);
            gbc.gridy = 7;
            panel.add(new JLabel(
                "<html><font color='gray'><i>省界线稿分在多个图层时可同时勾选；"
                    + "海岸线优先级决定手绘海岸线与卫星底图提取的海岸线/湖岸线冲突时以谁为准。</i></font></html>"),
                gbc);

            int option = JOptionPane.showConfirmDialog(
                null, panel, "PSD 地图导入设置",
                JOptionPane.OK_CANCEL_OPTION, JOptionPane.PLAIN_MESSAGE);
            if (option != JOptionPane.OK_OPTION) {
                result.set(null);
                return;
            }
            List<String> boundaryNames = new ArrayList<>();
            for (JCheckBox check : boundaryChecks) {
                if (check.isSelected()) {
                    boundaryNames.add(check.getText());
                }
            }
            if (boundaryNames.isEmpty()) {
                JOptionPane.showMessageDialog(null,
                    "请至少勾选一个手绘省界图层。", "未选择省界图层",
                    JOptionPane.WARNING_MESSAGE);
                result.set(null);
                return;
            }
            Object coast = coastCombo.getSelectedItem();
            Object seaLand = seaLandCombo.getSelectedItem();
            String coastName = coast == null || NO_COASTLINE_LABEL.equals(coast)
                ? null : coast.toString();
            String seaLandName = seaLand == null || NO_SEA_LAND_LABEL.equals(seaLand)
                ? null : seaLand.toString();
            Object bg = bgCombo.getSelectedItem();
            String backgroundName = bg == null
                || FOLLOW_SEA_LAND_BG_LABEL.equals(bg) ? null : bg.toString();
            boolean useBase = chkUseBase.isSelected()
                && (seaLandName != null || backgroundName != null);
            int priorityIndex = coastPriorityCombo.getSelectedIndex();
            String priority = priorityIndex >= 0
                && priorityIndex < COAST_PRIORITY_VALUES.length
                ? COAST_PRIORITY_VALUES[priorityIndex]
                : COAST_PRIORITY_MANUAL;
            result.set(new LayerSelection(boundaryNames, coastName,
                seaLandName, backgroundName, useBase, priority));
        };
        try {
            if (SwingUtilities.isEventDispatchThread()) {
                task.run();
            } else {
                SwingUtilities.invokeAndWait(task);
            }
        } catch (Exception ex) {
            return null;
        }
        return result.get();
    }

    private static boolean hasSelected(List<JCheckBox> checks) {
        for (JCheckBox check : checks) {
            if (check.isSelected()) {
                return true;
            }
        }
        return false;
    }

    private static String autoMatchBoundary(List<PsdReader.Layer> layers) {
        return bestMatch(layers, BOUNDARY_KEYWORDS, null, true);
    }

    private static String autoMatchCoastline(
            List<PsdReader.Layer> layers, String boundaryLayer) {
        return bestMatch(layers, COASTLINE_KEYWORDS, boundaryLayer, false);
    }

    /**
     * 自动匹配海陆判定参考底图：排除省界/海岸线图层后，从覆盖至少半张画布的
     * 可见彩色（RGB 三通道）图层里挑关键字最匹配、压缩密度最大的一个。
     * 没有符合条件的图层时返回 null（不做海陆判定）。
     */
    private static String autoMatchSeaLand(
            List<PsdReader.Layer> layers,
            List<String> boundaryLayers,
            String coastlineLayer,
            int canvasWidth,
            int canvasHeight) {
        double canvasArea = (double) canvasWidth * (double) canvasHeight;
        PsdReader.Layer best = null;
        double bestScore = -1.0;
        for (PsdReader.Layer layer : layers) {
            if (!layer.visible) {
                continue;
            }
            if (containsIgnoreCase(boundaryLayers, layer.name)) {
                continue;
            }
            if (coastlineLayer != null && coastlineLayer.equalsIgnoreCase(layer.name)) {
                continue;
            }
            if (layer.width() <= 0 || layer.height() <= 0) {
                continue;
            }
            PsdReader.ChannelInfo red = layer.findChannel(0);
            PsdReader.ChannelInfo green = layer.findChannel(1);
            PsdReader.ChannelInfo blue = layer.findChannel(2);
            if (red == null || green == null || blue == null
                    || red.length <= 2 || green.length <= 2 || blue.length <= 2) {
                continue;
            }
            double area = (double) layer.width() * (double) layer.height();
            if (canvasArea > 0 && area < canvasArea * 0.5) {
                continue;
            }
            String lower = layer.name.toLowerCase(Locale.ROOT);
            double keywordScore = 0.0;
            for (String keyword : SEA_LAND_KEYWORDS) {
                if (lower.contains(keyword)) {
                    keywordScore += keyword.length();
                }
            }
            double density = (red.length + green.length + blue.length)
                / Math.max(1.0, area * 3.0);
            double score = keywordScore * 100.0
                + Math.min(2.0, density) * 10.0
                + (canvasArea > 0 ? area / canvasArea : 0.0);
            if (best == null || score > bestScore) {
                best = layer;
                bestScore = score;
            }
        }
        return best == null ? null : best.name;
    }

    /**
     * 把属性值解析为图层名列表：支持 List/Collection、数组、以及用逗号、分号、
     * 竖线或换行分隔的字符串（例如 "线稿1,线稿2"）。
     */
    private static List<String> parseLayerNames(Object value) {
        List<String> names = new ArrayList<>();
        if (value == null) {
            return names;
        }
        if (value instanceof Iterable) {
            for (Object item : (Iterable<?>) value) {
                if (item != null) {
                    addLayerName(names, item.toString());
                }
            }
            return names;
        }
        if (value instanceof String[]) {
            for (String item : (String[]) value) {
                addLayerName(names, item);
            }
            return names;
        }
        String text = value.toString();
        for (String part : text.split("[,;|\r\n\uFF0C\uFF1B]+")) {
            addLayerName(names, part);
        }
        return names;
    }

    private static void addLayerName(List<String> names, String raw) {
        if (raw == null) {
            return;
        }
        String name = raw.trim();
        if (name.isEmpty() || isNoLayerValue(name)) {
            return;
        }
        if (!containsIgnoreCase(names, name)) {
            names.add(name);
        }
    }

    private static boolean containsIgnoreCase(List<String> values, String name) {
        if (values == null || name == null) {
            return false;
        }
        for (String value : values) {
            if (value != null && value.equalsIgnoreCase(name)) {
                return true;
            }
        }
        return false;
    }

    private static String normalizeCoastPriority(String value) {
        if (value == null) {
            return COAST_PRIORITY_MANUAL;
        }
        String text = value.trim().toLowerCase(Locale.ROOT);
        if (text.isEmpty()) {
            return COAST_PRIORITY_MANUAL;
        }
        if (text.contains("sat") || text.contains("卫星")
                || text.contains("底图")) {
            return COAST_PRIORITY_SATELLITE;
        }
        if (text.contains("auto") || text.contains("自动")) {
            return COAST_PRIORITY_AUTO;
        }
        return COAST_PRIORITY_MANUAL;
    }

    private static Boolean readOptionalBoolean(Object value) {
        if (value == null) {
            return null;
        }
        if (value instanceof Boolean) {
            return (Boolean) value;
        }
        String text = value.toString().trim().toLowerCase(Locale.ROOT);
        if (text.isEmpty()) {
            return null;
        }
        if (text.equals("false") || text.equals("0") || text.equals("no")
                || text.equals("off") || text.equals("否") || text.equals("关闭")) {
            return Boolean.FALSE;
        }
        if (text.equals("true") || text.equals("1") || text.equals("yes")
                || text.equals("on") || text.equals("是") || text.equals("开启")) {
            return Boolean.TRUE;
        }
        return null;
    }

    private static int readIntProperty(String key, int defaultValue) {
        String raw = System.getProperty(key);
        if (raw == null || raw.trim().isEmpty()) {
            return defaultValue;
        }
        try {
            int value = Integer.parseInt(raw.trim());
            return value > 0 ? value : defaultValue;
        } catch (NumberFormatException ex) {
            return defaultValue;
        }
    }

    /**
     * 背景 PNG 的缓存文件：存放在 ~/.plotgenerator/psd-background/ 下，
     * 以 PSD 路径、底图图层、尺寸与 PSD 修改时间做哈希，便于重复导入时复用。
     */
    private static File backgroundCacheFile(File psdFile, String layerKey,
                                            int maxDim) {
        String override = System.getProperty(PROP_BACKGROUND_DIR);
        File dir;
        if (override != null && !override.trim().isEmpty()) {
            dir = new File(override.trim());
        } else {
            dir = new File(System.getProperty("user.home", "."),
                ".plotgenerator" + File.separator + "psd-background");
        }
        String key = psdFile.getAbsolutePath() + "|" + layerKey + "|" + maxDim
            + "|" + psdFile.length() + "|" + psdFile.lastModified();
        String hash = Integer.toHexString(key.hashCode());
        String base = psdFile.getName();
        int dot = base.lastIndexOf('.');
        if (dot > 0) {
            base = base.substring(0, dot);
        }
        return new File(dir, base + "-" + hash + ".png");
    }

    private static boolean isNoLayerValue(String value) {
        if (value == null) {
            return false;
        }
        String normalized = value.trim().toLowerCase(Locale.ROOT);
        return normalized.isEmpty()
            || normalized.equals(NO_SEA_LAND_VALUE)
            || normalized.equals("off")
            || normalized.equals("false")
            || normalized.equals("disabled")
            || normalized.equals("不使用")
            || normalized.equals("无");
    }

    private static String bestMatch(
            List<PsdReader.Layer> layers,
            String[] keywords,
            String excludeName,
            boolean requireMatch) {
        PsdReader.Layer best = null;
        double bestScore = -1.0;
        for (PsdReader.Layer layer : layers) {
            if (excludeName != null && excludeName.equalsIgnoreCase(layer.name)) {
                continue;
            }
            String lower = layer.name.toLowerCase(Locale.ROOT);
            double score = 0.0;
            for (String keyword : keywords) {
                if (lower.contains(keyword)) {
                    score += keyword.length();
                }
            }
            if (score <= 0.0) {
                // 没有命中任何关键字时不要随便抓一个图层当海岸线底图，
                // 否则容易选中整块不透明背景层，导致“整张画布一个方形地块”。
                continue;
            }
            if (layer.visible) {
                score += 0.5;
            }
            if (best == null || score > bestScore) {
                best = layer;
                bestScore = score;
            }
        }
        if (best == null && !requireMatch) {
            return null;
        }
        if (best == null) {
            // 名称没有命中关键字时（例如图层叫 "xianmiao" 或 "Image_..."），
            // 按压缩通道体积/像素数挑最“稀疏”的可见图层当线稿层：
            // 线稿图层的通道数据远小于照片/底图图层，不会把整张底图误当省界。
            PsdReader.Layer sparsest = null;
            double sparsestDensity = Double.MAX_VALUE;
            for (PsdReader.Layer layer : layers) {
                if (!layer.visible) {
                    continue;
                }
                long pixels = (long) Math.max(1, layer.width())
                    * (long) Math.max(1, layer.height());
                long bytes = 0;
                for (PsdReader.ChannelInfo channel : layer.channels) {
                    bytes += Math.max(0L, channel.length);
                }
                double density = (double) bytes / (double) pixels;
                if (sparsest == null || density < sparsestDensity) {
                    sparsest = layer;
                    sparsestDensity = density;
                }
            }
            if (sparsest != null) {
                return sparsest.name;
            }
            return layers.isEmpty() ? null : layers.get(0).name;
        }
        return best.name;
    }

    private static PsdReader.Layer findLayer(
            List<PsdReader.Layer> layers, String name) {
        if (name == null) {
            return null;
        }
        for (PsdReader.Layer layer : layers) {
            if (name.equals(layer.name)) {
                return layer;
            }
        }
        for (PsdReader.Layer layer : layers) {
            if (name.equalsIgnoreCase(layer.name)) {
                return layer;
            }
        }
        return null;
    }

    private static String joinLayerNames(List<PsdReader.Layer> layers) {
        StringBuilder sb = new StringBuilder();
        for (PsdReader.Layer layer : layers) {
            if (sb.length() > 0) {
                sb.append("、");
            }
            sb.append(layer.name);
            if (!layer.visible) {
                sb.append("(隐藏)");
            }
        }
        return sb.toString();
    }

    private static double readDoubleAttribute(
            ConversionContext ctx, String key, double defaultValue) {
        Object value = ctx.getAttribute(key);
        if (value instanceof Number) {
            return ((Number) value).doubleValue();
        }
        if (value instanceof String) {
            try {
                return Double.parseDouble(((String) value).trim());
            } catch (NumberFormatException ignored) {
                return defaultValue;
            }
        }
        return defaultValue;
    }
}
