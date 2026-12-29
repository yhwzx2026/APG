package plotgenerator.plugin;

import java.io.File;
import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collections;
import java.util.Deque;
import java.util.List;
import java.util.ServiceLoader;

/**
 * 扫描插件根目录并发现 {@link ConversionMode} 与 {@link MapFormat} 实现。
 *
 * <p><b>插件单元</b>（每个单元配一个独立的 {@link PluginClassLoader}）：</p>
 * <ul>
 *   <li>{@code plugins/xxx.jar} —— 单 jar 插件</li>
 *   <li>{@code plugins/xxx/} —— 目录插件，其下全部 {@code *.jar}（含 {@code lib/}）
 *       共享同一个类加载器</li>
 * </ul>
 *
 * <p><b>失败隔离</b>：任何单个插件单元的 jar 损坏、service 文件缺失、
 * 实现类无法加载/实例化，都只产生一条警告并跳过，不影响其余插件与内置模式。</p>
 *
 * <p><b>发现协议</b>：Java 标准 ServiceLoader —— 每个插件 jar 内放
 * {@code META-INF/services/plotgenerator.plugin.ConversionMode}（旧版，只读）或
 * {@code META-INF/services/plotgenerator.plugin.MapFormat}（新版，可读可写）或
 * {@code META-INF/services/plotgenerator.plugin.FeaturePlugin}（功能扩展），
 * 每行一个实现类全名。三种 service 可以共存于同一个插件。</p>
 *
 * <p><b>注意</b>：{@link #discover(File)}、{@link #discoverFormats(File)} 与
 * {@link #discoverFeatures(File)} 各自独立扫描插件目录，因此同一个插件单元
 * 会被三个 {@link PluginClassLoader} 分别加载。插件实现应当保持无状态，
 * 不要依赖 service 之间的类加载器共享。</p>
 */
public final class PluginDiscovery {

    /** 目录插件内嵌套扫描的最大深度，避免符号链接导致的无限递归。 */
    private static final int MAX_DEPTH = 8;

    private PluginDiscovery() {
    }

    /**
     * 扫描插件根目录，返回发现结果（含模式与逐插件的诊断信息）。
     *
     * @param pluginRoot 插件根目录；为 {@code null} 或不存在时返回空结果
     */
    public static DiscoveryResult discover(File pluginRoot) {
        List<ModeEntry> modes = new ArrayList<>();
        List<String> warnings = new ArrayList<>();

        if (pluginRoot == null) {
            return new DiscoveryResult(modes, warnings, 0);
        }
        if (!pluginRoot.isDirectory()) {
            warnings.add("插件目录不存在: " + pluginRoot.getAbsolutePath());
            return new DiscoveryResult(modes, warnings, 0);
        }

        File[] entries = pluginRoot.listFiles();
        if (entries == null || entries.length == 0) {
            return new DiscoveryResult(modes, warnings, 0);
        }
        Arrays.sort(entries, (a, b) -> a.getName().compareToIgnoreCase(b.getName()));

        int unitCount = 0;
        for (File entry : entries) {
            if (PluginDirectory.isJarFile(entry)) {
                unitCount++;
                discoverUnit(Collections.singletonList(entry), modes, warnings);
            } else if (entry.isDirectory()) {
                List<File> jars = collectJars(entry, MAX_DEPTH);
                if (jars.isEmpty()) {
                    continue;
                }
                unitCount++;
                discoverUnit(jars, modes, warnings);
            }
        }

        return new DiscoveryResult(modes, warnings, unitCount);
    }

    /**
     * 扫描插件根目录，只发现 {@link MapFormat} 实现（新版可读可写的地块格式）。
     *
     * <p>扫描规则与 {@link #discover(File)} 完全一致（同样的插件单元划分与
     * 失败隔离），只是加载的 service 是 {@code FeaturePlugin}。
     * 一个插件单元可以同时提供三种 service。</p>
     *
     * @param pluginRoot 插件根目录；为 {@code null} 或不存在时返回空结果
     */
    public static FeatureDiscoveryResult discoverFeatures(File pluginRoot) {
        List<FeatureEntry> features = new ArrayList<>();
        List<String> warnings = new ArrayList<>();

        if (pluginRoot == null) {
            return new FeatureDiscoveryResult(features, warnings, 0);
        }
        if (!pluginRoot.isDirectory()) {
            return new FeatureDiscoveryResult(features, warnings, 0);
        }

        File[] entries = pluginRoot.listFiles();
        if (entries == null || entries.length == 0) {
            return new FeatureDiscoveryResult(features, warnings, 0);
        }
        Arrays.sort(entries, (a, b) -> a.getName().compareToIgnoreCase(b.getName()));

        int unitCount = 0;
        for (File entry : entries) {
            if (PluginDirectory.isJarFile(entry)) {
                unitCount++;
                discoverFeatureUnit(Collections.singletonList(entry), features, warnings);
            } else if (entry.isDirectory()) {
                List<File> jars = collectJars(entry, MAX_DEPTH);
                if (jars.isEmpty()) {
                    continue;
                }
                unitCount++;
                discoverFeatureUnit(jars, features, warnings);
            }
        }

        return new FeatureDiscoveryResult(features, warnings, unitCount);
    }

    /**
     * 扫描插件根目录，只发现 {@link MapFormat} 实现（新版可读可写的地块格式）。
     *
     * <p>扫描规则与 {@link #discover(File)} 完全一致（同样的插件单元划分与
     * 失败隔离），只是加载的 service 是 {@code MapFormat}。
     * 一个插件单元可以同时提供三种 service。</p>
     *
     * @param pluginRoot 插件根目录；为 {@code null} 或不存在时返回空结果
     */
    public static FormatDiscoveryResult discoverFormats(File pluginRoot) {
        List<FormatEntry> formats = new ArrayList<>();
        List<String> warnings = new ArrayList<>();

        if (pluginRoot == null) {
            return new FormatDiscoveryResult(formats, warnings, 0);
        }
        if (!pluginRoot.isDirectory()) {
            return new FormatDiscoveryResult(formats, warnings, 0);
        }

        File[] entries = pluginRoot.listFiles();
        if (entries == null || entries.length == 0) {
            return new FormatDiscoveryResult(formats, warnings, 0);
        }
        Arrays.sort(entries, (a, b) -> a.getName().compareToIgnoreCase(b.getName()));

        int unitCount = 0;
        for (File entry : entries) {
            if (PluginDirectory.isJarFile(entry)) {
                unitCount++;
                discoverFormatUnit(Collections.singletonList(entry), formats, warnings);
            } else if (entry.isDirectory()) {
                List<File> jars = collectJars(entry, MAX_DEPTH);
                if (jars.isEmpty()) {
                    continue;
                }
                unitCount++;
                discoverFormatUnit(jars, formats, warnings);
            }
        }

        return new FormatDiscoveryResult(formats, warnings, unitCount);
    }

    private static void discoverUnit(List<File> jars,
                                     List<ModeEntry> modes,
                                     List<String> warnings) {
        String unitName = jars.get(0).getParentFile() != null
            && jars.size() > 1
                ? jars.get(0).getParentFile().getName()
                : jars.get(0).getName();

        try {
            PluginClassLoader loader = new PluginClassLoader(
                jars.toArray(new File[0]),
                // parent 必须是加载插件 API 的应用类加载器，保证类型对齐
                ConversionMode.class.getClassLoader());

            ServiceLoader<ConversionMode> serviceLoader =
                ServiceLoader.load(ConversionMode.class, loader);

            int found = 0;
            for (ServiceLoader.Provider<ConversionMode> provider
                    : serviceLoader.stream().toArray(ServiceLoader.Provider[]::new)) {
                try {
                    Class<?> type = provider.type();
                    if (!ConversionMode.class.isAssignableFrom(type)) {
                        warnings.add(unitName + ": service 列出的类型 "
                            + type.getName() + " 不是 ConversionMode，已跳过");
                        continue;
                    }
                    ConversionMode mode = provider.get();
                    if (mode == null || mode.getId() == null) {
                        warnings.add(unitName + ": 实现返回 null id，已跳过");
                        continue;
                    }
                    modes.add(new ModeEntry(mode, jars.get(0).getName()));
                    found++;
                } catch (Throwable t) {
                    warnings.add(unitName + ": 实现类加载失败 ("
                        + t.getClass().getSimpleName() + ": "
                        + t.getMessage() + ")，已跳过");
                }
            }
            if (found == 0) {
                warnings.add(unitName + ": 未声明任何 ConversionMode 实现");
            }
        } catch (Throwable t) {
            warnings.add(unitName + ": 插件加载失败 ("
                + t.getClass().getSimpleName() + ": " + t.getMessage()
                + ")，已跳过");
        }
    }

    private static void discoverFeatureUnit(List<File> jars,
                                            List<FeatureEntry> features,
                                            List<String> warnings) {
        String unitName = jars.get(0).getParentFile() != null
            && jars.size() > 1
                ? jars.get(0).getParentFile().getName()
                : jars.get(0).getName();

        try {
            PluginClassLoader loader = new PluginClassLoader(
                jars.toArray(new File[0]),
                FeaturePlugin.class.getClassLoader());

            ServiceLoader<FeaturePlugin> serviceLoader =
                ServiceLoader.load(FeaturePlugin.class, loader);

            for (ServiceLoader.Provider<FeaturePlugin> provider
                    : serviceLoader.stream().toArray(ServiceLoader.Provider[]::new)) {
                try {
                    Class<?> type = provider.type();
                    if (!FeaturePlugin.class.isAssignableFrom(type)) {
                        warnings.add(unitName + ": service 列出的类型 "
                            + type.getName() + " 不是 FeaturePlugin，已跳过");
                        continue;
                    }
                    FeaturePlugin feature = provider.get();
                    if (feature == null || feature.getId() == null) {
                        warnings.add(unitName + ": 实现返回 null id，已跳过");
                        continue;
                    }
                    features.add(new FeatureEntry(feature, jars.get(0).getName()));
                } catch (Throwable t) {
                    warnings.add(unitName + ": 功能插件实现类加载失败 ("
                        + t.getClass().getSimpleName() + ": "
                        + t.getMessage() + ")，已跳过");
                }
            }
        } catch (Throwable t) {
            warnings.add(unitName + ": FeaturePlugin 插件加载失败 ("
                + t.getClass().getSimpleName() + ": " + t.getMessage()
                + ")，已跳过");
        }
    }

    private static void discoverFormatUnit(List<File> jars,
                                           List<FormatEntry> formats,
                                           List<String> warnings) {
        String unitName = jars.get(0).getParentFile() != null
            && jars.size() > 1
                ? jars.get(0).getParentFile().getName()
                : jars.get(0).getName();

        try {
            PluginClassLoader loader = new PluginClassLoader(
                jars.toArray(new File[0]),
                MapFormat.class.getClassLoader());

            ServiceLoader<MapFormat> serviceLoader =
                ServiceLoader.load(MapFormat.class, loader);

            int found = 0;
            for (ServiceLoader.Provider<MapFormat> provider
                    : serviceLoader.stream().toArray(ServiceLoader.Provider[]::new)) {
                try {
                    Class<?> type = provider.type();
                    if (!MapFormat.class.isAssignableFrom(type)) {
                        warnings.add(unitName + ": service 列出的类型 "
                            + type.getName() + " 不是 MapFormat，已跳过");
                        continue;
                    }
                    MapFormat format = provider.get();
                    if (format == null || format.getId() == null) {
                        warnings.add(unitName + ": 实现返回 null id，已跳过");
                        continue;
                    }
                    formats.add(new FormatEntry(format, jars.get(0).getName()));
                    found++;
                } catch (Throwable t) {
                    warnings.add(unitName + ": 实现类加载失败 ("
                        + t.getClass().getSimpleName() + ": "
                        + t.getMessage() + ")，已跳过");
                }
            }
        } catch (Throwable t) {
            warnings.add(unitName + ": MapFormat 插件加载失败 ("
                + t.getClass().getSimpleName() + ": " + t.getMessage()
                + ")，已跳过");
        }
    }

    /** 递归收集目录下全部 jar（按名称排序，广度优先）。 */
    private static List<File> collectJars(File directory, int maxDepth) {
        List<File> jars = new ArrayList<>();
        Deque<File> stack = new ArrayDeque<>();
        stack.push(directory);
        int depth = 0;
        while (!stack.isEmpty()) {
            File current = stack.pop();
            File[] children = current.listFiles();
            if (children == null) {
                continue;
            }
            Arrays.sort(children, (a, b) -> a.getName().compareToIgnoreCase(b.getName()));
            for (File child : children) {
                if (PluginDirectory.isJarFile(child)) {
                    jars.add(child);
                } else if (child.isDirectory() && depth < maxDepth) {
                    stack.push(child);
                }
            }
            depth++;
        }
        return jars;
    }

    /**
     * 一次扫描的结果：发现的模式（含各自来源 jar）、逐插件的诊断信息、扫描到的插件单元数。
     */
    public static final class DiscoveryResult {

        private final List<ModeEntry> modes;
        private final List<String> warnings;
        private final int unitCount;

        private DiscoveryResult(List<ModeEntry> modes,
                                List<String> warnings,
                                int unitCount) {
            this.modes = Collections.unmodifiableList(new ArrayList<>(modes));
            this.warnings = Collections.unmodifiableList(new ArrayList<>(warnings));
            this.unitCount = unitCount;
        }

        public List<ModeEntry> getModes() {
            return modes;
        }

        public List<String> getWarnings() {
            return warnings;
        }

        public int getUnitCount() {
            return unitCount;
        }
    }

    /**
     * 一个被发现的外部模式及其来源（jar 文件名，用于界面展示与卸载）。
     */
    public static final class ModeEntry {

        private final ConversionMode mode;
        private final String sourceJar;

        private ModeEntry(ConversionMode mode, String sourceJar) {
            this.mode = mode;
            this.sourceJar = sourceJar;
        }

        public ConversionMode getMode() {
            return mode;
        }

        public String getSourceJar() {
            return sourceJar;
        }
    }

    /**
     * 一次 {@link #discoverFormats(File)} 扫描的结果：发现的地块格式
     * （含各自来源 jar）、逐插件的诊断信息、扫描到的插件单元数。
     */
    public static final class FormatDiscoveryResult {

        private final List<FormatEntry> formats;
        private final List<String> warnings;
        private final int unitCount;

        private FormatDiscoveryResult(List<FormatEntry> formats,
                                      List<String> warnings,
                                      int unitCount) {
            this.formats = Collections.unmodifiableList(new ArrayList<>(formats));
            this.warnings = Collections.unmodifiableList(new ArrayList<>(warnings));
            this.unitCount = unitCount;
        }

        public List<FormatEntry> getFormats() {
            return formats;
        }

        public List<String> getWarnings() {
            return warnings;
        }

        public int getUnitCount() {
            return unitCount;
        }
    }

    /**
     * 一个被发现的外部地块格式及其来源（jar 文件名，用于界面展示）。
     */
    public static final class FormatEntry {

        private final MapFormat format;
        private final String sourceJar;

        private FormatEntry(MapFormat format, String sourceJar) {
            this.format = format;
            this.sourceJar = sourceJar;
        }

        public MapFormat getFormat() {
            return format;
        }

        public String getSourceJar() {
            return sourceJar;
        }
    }

    /**
     * 一次 {@link #discoverFeatures(File)} 扫描的结果：发现的功能插件
     * （含各自来源 jar）、逐插件的诊断信息、扫描到的插件单元数。
     */
    public static final class FeatureDiscoveryResult {

        private final List<FeatureEntry> features;
        private final List<String> warnings;
        private final int unitCount;

        private FeatureDiscoveryResult(List<FeatureEntry> features,
                                       List<String> warnings,
                                       int unitCount) {
            this.features = Collections.unmodifiableList(new ArrayList<>(features));
            this.warnings = Collections.unmodifiableList(new ArrayList<>(warnings));
            this.unitCount = unitCount;
        }

        public List<FeatureEntry> getFeatures() {
            return features;
        }

        public List<String> getWarnings() {
            return warnings;
        }

        public int getUnitCount() {
            return unitCount;
        }
    }

    /**
     * 一个被发现的外部功能插件及其来源（jar 文件名，用于界面展示与卸载）。
     */
    public static final class FeatureEntry {

        private final FeaturePlugin feature;
        private final String sourceJar;

        private FeatureEntry(FeaturePlugin feature, String sourceJar) {
            this.feature = feature;
            this.sourceJar = sourceJar;
        }

        public FeaturePlugin getFeature() {
            return feature;
        }

        public String getSourceJar() {
            return sourceJar;
        }
    }
}
