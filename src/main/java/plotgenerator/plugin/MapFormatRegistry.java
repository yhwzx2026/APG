package plotgenerator.plugin;

import java.io.File;
import java.util.ArrayList;
import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.ServiceLoader;

import plotgenerator.persistence.ParadoxMapWriter;
import plotgenerator.plugin.builtin.format.AoH3MapFormat;
import plotgenerator.plugin.builtin.format.DxfVectorFormat;
import plotgenerator.plugin.builtin.format.LineDrawingFormat;
import plotgenerator.plugin.builtin.format.ParadoxMapFormat;
import plotgenerator.plugin.builtin.format.ProjectFileFormat;
import plotgenerator.plugin.builtin.format.SvgVectorFormat;
import plotgenerator.plugin.builtin.format.TabularMapFormat;

/**
 * 地块格式的注册表（单例）—— 「任意格式互转」体系的查找中心。
 *
 * <p>注册来源有三条：</p>
 * <ol>
 *   <li><b>内置格式</b>：在 {@link #ensureInitialized()} 中编程式注册
 *       （P 社六种游戏、SVG/DXF 矢量、项目文件、AoH3、GeoJSON/CSV、线稿等）。
 *       其中 P 社六种直接沿用旧版 {@link ConversionMode} 的 id
 *       （{@code eu4}、{@code hoi4} 等），因此同一种游戏在注册表中只出现一次，
 *       既能读取也能写入。</li>
 *   <li><b>外部插件</b>：扫描 {@code plugins/} 目录中实现了
 *       {@link MapFormat} 的 jar（由 {@link PluginDiscovery} 发现，
 *       每个插件单元用独立 {@link PluginClassLoader} 隔离加载）。</li>
 *   <li><b>旧版 ConversionMode 插件</b>：由 {@link ConversionModeRegistry}
 *       发现的模式，通过 {@link ConversionModeFormat} 适配为只读格式。
 *       已被内置格式占用 id 的模式（即六种 P 社游戏）不会被重复适配；
 *       被用户在插件管理中禁用的模式也不参与。</li>
 * </ol>
 *
 * <p>注册表只负责「查找格式」；具体转换由 {@link ConversionEngine} 执行，
 * 界面由 {@code ui.FormatConversionDialog} 驱动。</p>
 *
 * <p>本类与 {@link ConversionModeRegistry} 并行存在：旧注册表继续管理
 * 旧版模式的启停与热安装；本注册表在旧注册表初始化之后建立，
 * 并把未被内置格式覆盖的旧模式逐个适配进来。两者的 id 命名空间对
 * P 社游戏是共享的（同一 id 优先由可读可写的内置 {@code MapFormat} 提供）。</p>
 */
public final class MapFormatRegistry {

    /** 内置格式的来源标签。 */
    public static final String SOURCE_BUILTIN = "内置";

    private static final MapFormatRegistry INSTANCE = new MapFormatRegistry();

    private final Map<String, MapFormat> formats = new LinkedHashMap<>();
    private final Map<String, String> sources = new LinkedHashMap<>();
    private boolean initialized = false;

    private MapFormatRegistry() {
    }

    public static MapFormatRegistry getInstance() {
        return INSTANCE;
    }

    /** 注册一个格式；id 为空或重复时后者覆盖前者。 */
    public synchronized void register(MapFormat format) {
        register(format, "外部");
    }

    /** 注册一个格式并指定来源标签（内置 / jar 文件名）。 */
    public synchronized void register(MapFormat format, String source) {
        if (format == null || format.getId() == null) {
            return;
        }
        formats.put(format.getId(), format);
        sources.put(format.getId(), source != null ? source : "外部");
    }

    /** 按 id 查找格式，不存在返回 {@code null}。 */
    public synchronized MapFormat getFormat(String id) {
        ensureInitialized();
        return formats.get(id);
    }

    /** 返回全部已注册格式（按注册顺序）。 */
    public synchronized List<MapFormat> getFormats() {
        ensureInitialized();
        return new ArrayList<>(formats.values());
    }

    /** 返回全部可作为转换源（canRead）的格式。 */
    public synchronized List<MapFormat> getReadableFormats() {
        ensureInitialized();
        List<MapFormat> result = new ArrayList<>();
        for (MapFormat format : formats.values()) {
            if (format.canRead()) {
                result.add(format);
            }
        }
        return result;
    }

    /** 返回全部可作为转换目标（canWrite）的格式。 */
    public synchronized List<MapFormat> getWritableFormats() {
        ensureInitialized();
        List<MapFormat> result = new ArrayList<>();
        for (MapFormat format : formats.values()) {
            if (format.canWrite()) {
                result.add(format);
            }
        }
        return result;
    }

    /** 返回格式的来源标签；未知返回 {@code null}。 */
    public synchronized String getSource(String id) {
        ensureInitialized();
        return sources.get(id);
    }

    /**
     * 把一个插件 jar 热安装进插件目录并立即注册其中的地块格式，
     * 使其立刻出现在「地块格式转换」对话框的源 / 目标下拉框中。
     *
     * @param jarFile 用户选中的插件 jar
     * @return 安装结果描述（用于界面提示）
     *
     * @since 1.5.5
     */
    public synchronized String installPlugin(File jarFile) {
        ensureInitialized();
        if (jarFile == null || !jarFile.isFile()) {
            return "文件不存在: " + (jarFile == null ? "" : jarFile.getPath());
        }
        String name = jarFile.getName().toLowerCase(java.util.Locale.ROOT);
        if (!name.endsWith(".jar")) {
            return "不是 jar 文件: " + jarFile.getName();
        }

        File pluginRoot = PluginDirectory.ensurePluginRoot();
        if (pluginRoot == null) {
            return "无法确定或创建插件目录";
        }

        File target = new File(pluginRoot, jarFile.getName());
        try {
            if (!target.getCanonicalFile().equals(jarFile.getCanonicalFile())) {
                java.nio.file.Files.copy(jarFile.toPath(), target.toPath(),
                    java.nio.file.StandardCopyOption.REPLACE_EXISTING);
            }
        } catch (java.io.IOException ex) {
            return "复制插件 jar 失败: " + ex.getMessage();
        }

        PluginDiscovery.FormatDiscoveryResult result =
            PluginDiscovery.discoverFormats(pluginRoot);
        List<PluginDiscovery.FormatEntry> installed = new ArrayList<>();
        for (PluginDiscovery.FormatEntry entry : result.getFormats()) {
            if (jarFile.getName().equals(entry.getSourceJar())) {
                register(entry.getFormat(), entry.getSourceJar());
                installed.add(entry);
            }
        }
        if (installed.isEmpty()) {
            return "已放入插件目录，但未发现可用的 MapFormat 实现";
        }
        StringBuilder sb = new StringBuilder("安装成功，新增 ");
        sb.append(installed.size()).append(" 个格式：");
        for (int i = 0; i < installed.size(); i++) {
            if (i > 0) {
                sb.append("、");
            }
            sb.append(installed.get(i).getFormat().getDisplayName());
        }
        return sb.toString();
    }

    private synchronized void ensureInitialized() {
        if (initialized) {
            return;
        }
        initialized = true;

        // 1. 内置格式
        registerBuiltinFormats();

        // 2. 外部 MapFormat 插件（插件目录）
        discoverExternalFormats();

        // 3. 旧版 ConversionMode（内置 + 外部插件）适配为只读格式
        adaptConversionModes();

        // 4. classpath 上的 ServiceLoader（开发期便捷路径）
        discoverClasspathFormats();
    }

    private void registerBuiltinFormats() {
        // 项目文件：无损双向的中间格式
        register(ProjectFileFormat.bidirectional(), SOURCE_BUILTIN);

        // P 社六种：读取沿用同名旧版模式，写入由 ParadoxMapWriter 完成。
        // 若用户在插件管理中禁用了某模式，则该游戏不参与互转。
        registerParadoxFormat("eu4", ParadoxMapWriter.Game.EU4);
        registerParadoxFormat("hoi4", ParadoxMapWriter.Game.HOI4);
        registerParadoxFormat("eu5", ParadoxMapWriter.Game.EU5);
        registerParadoxFormat("imperator", ParadoxMapWriter.Game.IMPERATOR);
        registerParadoxFormat("victoria3", ParadoxMapWriter.Game.VICTORIA3);
        registerParadoxFormat("crusader_kings_3",
            ParadoxMapWriter.Game.CRUSADER_KINGS3);

        // 矢量与线稿（导入源）
        register(new SvgVectorFormat(), SOURCE_BUILTIN);
        register(new DxfVectorFormat(), SOURCE_BUILTIN);
        register(new LineDrawingFormat(), SOURCE_BUILTIN);

        // 只导出目标
        register(new AoH3MapFormat(), SOURCE_BUILTIN);
        register(new TabularMapFormat(TabularMapFormat.Kind.GEOJSON),
            SOURCE_BUILTIN);
        register(new TabularMapFormat(TabularMapFormat.Kind.CSV),
            SOURCE_BUILTIN);
    }

    private void registerParadoxFormat(String modeId,
                                       ParadoxMapWriter.Game game) {
        try {
            ConversionModeRegistry modeRegistry =
                ConversionModeRegistry.getInstance();
            ConversionMode mode = modeRegistry.getMode(modeId);
            if (mode == null || modeRegistry.isDisabled(modeId)) {
                return;
            }
            register(new ParadoxMapFormat(mode, game), SOURCE_BUILTIN);
        } catch (Throwable t) {
            System.err.println(
                "[format] 无法注册内置 P 社格式 " + modeId + ": " + t);
        }
    }

    private void discoverExternalFormats() {
        try {
            File pluginRoot = PluginDirectory.resolvePluginRoot();
            PluginDiscovery.FormatDiscoveryResult result =
                PluginDiscovery.discoverFormats(pluginRoot);
            for (PluginDiscovery.FormatEntry entry : result.getFormats()) {
                register(entry.getFormat(), entry.getSourceJar());
            }
            for (String warning : result.getWarnings()) {
                System.err.println("[format] " + warning);
            }
            if (result.getUnitCount() > 0) {
                System.out.println(
                    "[format] 插件目录发现 " + result.getFormats().size()
                        + " 个 MapFormat（扫描 " + result.getUnitCount()
                        + " 个插件单元）");
            }
        } catch (Throwable t) {
            System.err.println("[format] 插件目录格式发现失败: " + t);
        }
    }

    private void adaptConversionModes() {
        try {
            ConversionModeRegistry modeRegistry =
                ConversionModeRegistry.getInstance();
            for (ConversionMode mode : modeRegistry.getModes()) {
                String id = mode.getId();
                // 已被同名内置 MapFormat 覆盖（六种 P 社游戏），不再重复适配
                if (formats.containsKey(id)) {
                    continue;
                }
                // 被用户禁用的模式不参与互转
                if (modeRegistry.isDisabled(id)) {
                    continue;
                }
                register(new ConversionModeFormat(mode),
                    ConversionModeRegistry.SOURCE_BUILTIN.equals(
                        modeRegistry.getSource(id))
                        ? "内置（旧模式）"
                        : modeRegistry.getSource(id));
            }
        } catch (Throwable t) {
            System.err.println("[format] 适配旧版 ConversionMode 失败: " + t);
        }
    }

    private void discoverClasspathFormats() {
        try {
            for (MapFormat discovered : ServiceLoader.load(MapFormat.class)) {
                register(discovered, "classpath");
            }
        } catch (Throwable t) {
            System.err.println("[format] classpath 格式发现失败: " + t);
        }
    }

    /** 返回按分类分组的可读格式，用于界面分组显示。 */
    public synchronized java.util.Map<String, List<MapFormat>> getReadableFormatsByCategory() {
        ensureInitialized();
        java.util.Map<String, List<MapFormat>> grouped = new LinkedHashMap<>();
        for (MapFormat format : getReadableFormats()) {
            grouped.computeIfAbsent(format.getCategory(), k -> new ArrayList<>())
                .add(format);
        }
        return grouped;
    }

    /** 返回按分类分组的可写格式。 */
    public synchronized java.util.Map<String, List<MapFormat>> getWritableFormatsByCategory() {
        ensureInitialized();
        java.util.Map<String, List<MapFormat>> grouped = new LinkedHashMap<>();
        for (MapFormat format : getWritableFormats()) {
            grouped.computeIfAbsent(format.getCategory(), k -> new ArrayList<>())
                .add(format);
        }
        return grouped;
    }

    synchronized void clearForTesting() {
        formats.clear();
        sources.clear();
        initialized = false;
    }
}
