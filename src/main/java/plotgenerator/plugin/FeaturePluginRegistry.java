package plotgenerator.plugin;

import java.io.File;
import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.StandardCopyOption;
import java.util.ArrayList;
import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.ServiceLoader;
import java.util.Set;
import java.util.TreeMap;

import plotgenerator.plugin.builtin.feature.AutoNameFeature;
import plotgenerator.plugin.builtin.feature.ExportIdNameCsvFeature;
import plotgenerator.plugin.builtin.feature.PlotStatisticsFeature;
import plotgenerator.plugin.builtin.feature.RemoveDegeneratePlotsFeature;

/**
 * 功能插件（{@link FeaturePlugin}）的注册表（单例）—— 「功能插件」体系的查找中心。
 *
 * <p>它与 {@link ConversionModeRegistry}（旧版转换模式）、{@link MapFormatRegistry}
 *（地块格式）三者并列，共同构成应用的三套插件 SPI。本注册表负责：</p>
 * <ul>
 *   <li><b>内置功能</b>：在 {@link #ensureInitialized()} 中编程式注册
 *       （地块统计、按 ID 批量命名、删除零面积退化地块、导出 ID/名称清单 CSV），
 *       它们同时是第三方插件的实现样板。</li>
 *   <li><b>外部插件</b>：扫描 {@code plugins/} 目录中实现了
 *       {@link FeaturePlugin} 的 jar（由 {@link PluginDiscovery} 发现，
 *       每个插件单元用独立 {@link PluginClassLoader} 隔离加载）。</li>
 *   <li><b>classpath ServiceLoader</b>：开发期把插件类直接放在 classpath
 *       上时的便捷路径。</li>
 *   <li><b>启停与热插拔</b>：每个功能可被单独禁用（持久化到配置文件，
 *       「工具 → 功能插件」子菜单即时隐藏）；外部插件可热安装/卸载。</li>
 * </ul>
 *
 * <p>id 命名空间与另外两个注册表<b>独立</b>：一个功能插件与一个地块格式
 * 允许使用同一个 id（例如插件 "mykit" 既可以提供一个格式，也可以提供一个功能）。
 * 内置功能的 id 统一保留 "builtin." 前缀。</p>
 *
 * @see FeaturePlugin
 * @see FeatureContext
 * @since 1.5.5
 */
public final class FeaturePluginRegistry {

    /** 内置功能的来源标签。 */
    public static final String SOURCE_BUILTIN = "内置";

    private static final FeaturePluginRegistry INSTANCE = new FeaturePluginRegistry();

    private final Map<String, FeaturePlugin> features = new LinkedHashMap<>();
    private final Map<String, String> sources = new LinkedHashMap<>();
    private final Set<String> disabledIds = new LinkedHashSet<>();
    private final List<String> diagnostics = new ArrayList<>();
    private boolean initialized = false;

    private FeaturePluginRegistry() {
    }

    public static FeaturePluginRegistry getInstance() {
        return INSTANCE;
    }

    /** 注册一个功能插件；id 为空时忽略，来源记为「外部」。 */
    public synchronized void register(FeaturePlugin feature) {
        register(feature, "外部");
    }

    /** 注册一个功能插件并指定来源标签（内置 / jar 文件名 / classpath）。 */
    public synchronized void register(FeaturePlugin feature, String source) {
        if (feature == null || feature.getId() == null) {
            return;
        }
        features.put(feature.getId(), feature);
        sources.put(feature.getId(), source != null ? source : "外部");
    }

    /** 按 id 查找功能插件，不存在返回 {@code null}。 */
    public synchronized FeaturePlugin getFeature(String id) {
        ensureInitialized();
        return features.get(id);
    }

    /** 返回全部已注册功能插件（按注册顺序）。 */
    public synchronized List<FeaturePlugin> getFeatures() {
        ensureInitialized();
        return new ArrayList<>(features.values());
    }

    /**
     * 返回已启用的功能插件（按注册顺序），供「功能插件」子菜单使用。
     * 被禁用的功能仍在注册表中，只是不显示。
     */
    public synchronized List<FeaturePlugin> getEnabledFeatures() {
        ensureInitialized();
        List<FeaturePlugin> enabled = new ArrayList<>();
        for (Map.Entry<String, FeaturePlugin> entry : features.entrySet()) {
            if (!disabledIds.contains(entry.getKey())) {
                enabled.add(entry.getValue());
            }
        }
        return enabled;
    }

    /**
     * 返回按 {@link FeaturePlugin#getCategory()} 分组的已启用功能，
     * 用于在子菜单中分组展示。分组按类别名排序（中文按 Unicode 序）。
     */
    public synchronized Map<String, List<FeaturePlugin>> getEnabledFeaturesByCategory() {
        ensureInitialized();
        Map<String, List<FeaturePlugin>> grouped = new TreeMap<>();
        for (FeaturePlugin feature : getEnabledFeatures()) {
            grouped.computeIfAbsent(feature.getCategory(), k -> new ArrayList<>())
                .add(feature);
        }
        return grouped;
    }

    /** 功能是否被禁用（插件管理界面的复选框状态）。 */
    public synchronized boolean isDisabled(String id) {
        ensureInitialized();
        return disabledIds.contains(id);
    }

    /**
     * 启用或禁用一个功能，并立即持久化。内置功能也可以禁用
     * （只是从「功能插件」子菜单隐藏，卸载才不允许）。
     */
    public synchronized void setDisabled(String id, boolean disabled) {
        ensureInitialized();
        if (id == null || !features.containsKey(id)) {
            return;
        }
        if (disabled) {
            disabledIds.add(id);
        } else {
            disabledIds.remove(id);
        }
        persistDisabledIds();
    }

    /** 返回功能的来源标签（内置 / jar 文件名 / classpath）；未知返回 {@code null}。 */
    public synchronized String getSource(String id) {
        ensureInitialized();
        return sources.get(id);
    }

    /** 返回功能插件发现/加载过程中的诊断信息（供插件管理界面展示）。 */
    public synchronized List<String> getDiagnostics() {
        ensureInitialized();
        return new ArrayList<>(diagnostics);
    }

    private synchronized void ensureInitialized() {
        if (initialized) {
            return;
        }
        initialized = true;

        registerBuiltinFeatures();
        loadDisabledIds();
        discoverExternalFeatures();
        discoverClasspathFeatures();
    }

    private void registerBuiltinFeatures() {
        register(new PlotStatisticsFeature(), SOURCE_BUILTIN);
        register(new AutoNameFeature(), SOURCE_BUILTIN);
        register(new RemoveDegeneratePlotsFeature(), SOURCE_BUILTIN);
        register(new ExportIdNameCsvFeature(), SOURCE_BUILTIN);
    }

    private void discoverExternalFeatures() {
        try {
            File pluginRoot = PluginDirectory.resolvePluginRoot();
            PluginDiscovery.FeatureDiscoveryResult result =
                PluginDiscovery.discoverFeatures(pluginRoot);
            for (PluginDiscovery.FeatureEntry entry : result.getFeatures()) {
                register(entry.getFeature(), entry.getSourceJar());
            }
            for (String warning : result.getWarnings()) {
                diagnostics.add("[feature] " + warning);
                System.err.println("[feature] " + warning);
            }
            if (result.getUnitCount() > 0) {
                String summary = "插件目录发现 " + result.getFeatures().size()
                    + " 个功能插件（扫描 " + result.getUnitCount() + " 个插件单元）";
                diagnostics.add("[feature] " + summary);
                System.out.println("[feature] " + summary);
            }
        } catch (Throwable t) {
            String message = "插件目录功能插件发现失败: " + t;
            diagnostics.add("[feature] " + message);
            System.err.println("[feature] " + message);
        }
    }

    private void discoverClasspathFeatures() {
        try {
            for (FeaturePlugin discovered : ServiceLoader.load(FeaturePlugin.class)) {
                register(discovered, "classpath");
            }
        } catch (Throwable t) {
            String message = "classpath 功能插件发现失败: " + t;
            diagnostics.add("[feature] " + message);
            System.err.println("[feature] " + message);
        }
    }

    /**
     * 把一个插件 jar 热安装进插件目录并立即注册其中的功能插件。
     *
     * @param jarFile 用户选中的插件 jar
     * @return 安装结果描述（用于界面提示）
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
                Files.copy(jarFile.toPath(), target.toPath(),
                    StandardCopyOption.REPLACE_EXISTING);
            }
        } catch (IOException ex) {
            return "复制插件 jar 失败: " + ex.getMessage();
        }

        PluginDiscovery.FeatureDiscoveryResult result =
            PluginDiscovery.discoverFeatures(pluginRoot);
        List<PluginDiscovery.FeatureEntry> installed = new ArrayList<>();
        for (PluginDiscovery.FeatureEntry entry : result.getFeatures()) {
            if (jarFile.getName().equals(entry.getSourceJar())) {
                register(entry.getFeature(), entry.getSourceJar());
                installed.add(entry);
            }
        }
        if (installed.isEmpty()) {
            return "已放入插件目录，但未发现可用的 FeaturePlugin 实现";
        }
        StringBuilder sb = new StringBuilder("安装成功，新增 ");
        sb.append(installed.size()).append(" 个功能：");
        for (int i = 0; i < installed.size(); i++) {
            if (i > 0) {
                sb.append("、");
            }
            sb.append(installed.get(i).getFeature().getDisplayName());
        }
        return sb.toString();
    }

    /**
     * 卸载一个外部功能插件：从注册表移除并删除 jar 文件。
     * 内置功能不可卸载。已加载的类无法从 JVM 移除，但本会话内该功能不再可用。
     *
     * <p>Windows 上插件 jar 可能被类加载器锁定无法立即删除，此时把待删除 jar
     * 记录到配置文件（与转换模式共用 {@code plugins.pendingRemoval}），
     * 下次启动时在插件加载之前先清理。</p>
     *
     * @return 卸载结果描述（用于界面提示）
     */
    public synchronized String uninstallPlugin(String id) {
        ensureInitialized();
        if (id == null || !features.containsKey(id)) {
            return "无此功能: " + id;
        }
        String source = sources.get(id);
        if (SOURCE_BUILTIN.equals(source)) {
            return "内置功能不能卸载";
        }

        boolean removedFromRegistry = features.remove(id) != null;
        sources.remove(id);
        disabledIds.remove(id);
        persistDisabledIds();

        if (source == null || "外部".equals(source) || "classpath".equals(source)) {
            return removedFromRegistry
                ? "已从注册表移除（开发期来源，未删除文件）" : "移除失败";
        }

        File pluginRoot = PluginDirectory.resolvePluginRoot();
        if (pluginRoot == null) {
            return removedFromRegistry
                ? "已从注册表移除（找不到插件目录，未删除文件）" : "移除失败";
        }
        File jar = new File(pluginRoot, source);
        if (!jar.isFile()) {
            return removedFromRegistry ? "已从注册表移除（jar 已不存在）" : "移除失败";
        }
        if (jar.delete()) {
            return "已卸载插件 " + source;
        }
        addPendingRemoval(source);
        return "已从注册表移除，jar 将在下次启动时删除（当前被锁定）: "
            + jar.getName();
    }

    /** 把待删除的 jar 名加入配置，下次启动时由转换模式注册表统一清理。 */
    private void addPendingRemoval(String jarName) {
        try {
            plotgenerator.util.ConfigManager config =
                plotgenerator.util.ConfigManager.getInstance();
            String existing = config.getString(
                plotgenerator.util.ConfigManager.KEY_PLUGIN_PENDING_REMOVAL);
            StringBuilder builder = new StringBuilder(existing == null ? "" : existing);
            if (builder.length() > 0) {
                builder.append(",");
            }
            builder.append(jarName);
            config.set(
                plotgenerator.util.ConfigManager.KEY_PLUGIN_PENDING_REMOVAL,
                builder.toString());
            config.saveConfig();
        } catch (Throwable t) {
            System.err.println("[feature] 无法记录待删除插件: " + t.getMessage());
        }
    }

    private void persistDisabledIds() {
        try {
            plotgenerator.util.ConfigManager config =
                plotgenerator.util.ConfigManager.getInstance();
            config.set(plotgenerator.util.ConfigManager.KEY_FEATURE_DISABLED,
                String.join(",", disabledIds));
            config.saveConfig();
        } catch (Throwable t) {
            System.err.println("[feature] 无法持久化功能插件启停状态: "
                + t.getMessage());
        }
    }

    private void loadDisabledIds() {
        try {
            String value = plotgenerator.util.ConfigManager.getInstance()
                .getString(plotgenerator.util.ConfigManager.KEY_FEATURE_DISABLED);
            if (value == null || value.trim().isEmpty()) {
                return;
            }
            for (String id : value.split(",")) {
                String trimmed = id.trim();
                if (!trimmed.isEmpty()) {
                    disabledIds.add(trimmed);
                }
            }
            if (!disabledIds.isEmpty()) {
                System.out.println("[feature] 已禁用功能: " + disabledIds);
            }
        } catch (Throwable t) {
            System.err.println("[feature] 无法读取功能插件启停状态: "
                + t.getMessage());
        }
    }

    synchronized void clearForTesting() {
        features.clear();
        sources.clear();
        disabledIds.clear();
        diagnostics.clear();
        initialized = false;
    }

    /** 供测试与诊断使用：当前已注册功能的不可变快照（不触发初始化）。 */
    synchronized Map<String, FeaturePlugin> snapshotForTesting() {
        return Collections.unmodifiableMap(new LinkedHashMap<>(features));
    }
}
