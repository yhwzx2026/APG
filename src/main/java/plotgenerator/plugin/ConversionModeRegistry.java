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

import plotgenerator.plugin.builtin.CrusaderKings3Mode;
import plotgenerator.plugin.builtin.Eu4Mode;
import plotgenerator.plugin.builtin.Eu5Mode;
import plotgenerator.plugin.builtin.Hoi4Mode;
import plotgenerator.plugin.builtin.ImperatorMode;
import plotgenerator.plugin.builtin.Victoria3Mode;

/**
 * 地块转换模式的注册表（单例）。
 *
 * <p>内置模式在首次访问时按欢迎页的显示顺序编程式注册；随后通过两条途径发现外部插件：</p>
 * <ol>
 *   <li><b>插件目录</b>（推荐）：扫描程序旁边的 {@code plugins/} 文件夹，
 *       每个插件单元用独立的 {@link PluginClassLoader} 隔离加载（详见
 *       {@link PluginDiscovery}）。发布形态下 {@code java -jar} 也能自动发现。</li>
 *   <li><b>classpath ServiceLoader</b>：开发期把插件类直接放在 classpath 上时的便捷路径。</li>
 * </ol>
 *
 * <p>阶段 3 之后，注册表同时是应用内「插件管理」界面的后端：每个模式带来源标签
 * （内置 / jar 文件名），可被单独启停（持久化到配置文件），也支持把一个 jar
 * {@link #installPlugin 热安装}进插件目录并立即生效，或把外部插件
 * {@link #uninstallPlugin 卸载}掉。</p>
 */
public final class ConversionModeRegistry {

    /** 内置模式的来源标签。 */
    public static final String SOURCE_BUILTIN = "内置";

    private static final ConversionModeRegistry INSTANCE = new ConversionModeRegistry();

    private final Map<String, ConversionMode> modes = new LinkedHashMap<>();
    private final Map<String, String> sources = new LinkedHashMap<>();
    private final Set<String> disabledIds = new LinkedHashSet<>();
    private final List<String> pluginDiagnostics = new ArrayList<>();
    private final List<String> pluginFailures = new ArrayList<>();
    private boolean initialized = false;

    private ConversionModeRegistry() {
    }

    public static ConversionModeRegistry getInstance() {
        return INSTANCE;
    }

    /** 注册一个模式；id 为空或重复时后者覆盖前者。来源记为「外部」。 */
    public synchronized void register(ConversionMode mode) {
        register(mode, "外部");
    }

    /** 注册一个模式并指定来源标签（内置 / jar 文件名等）。 */
    public synchronized void register(ConversionMode mode, String source) {
        if (mode == null || mode.getId() == null) {
            return;
        }
        modes.put(mode.getId(), mode);
        sources.put(mode.getId(), source != null ? source : "外部");
    }

    /** 按 id 查找模式，不存在返回 {@code null}。 */
    public synchronized ConversionMode getMode(String id) {
        ensureInitialized();
        return modes.get(id);
    }

    /** 返回全部已注册模式（按注册顺序）。 */
    public synchronized List<ConversionMode> getModes() {
        ensureInitialized();
        return new ArrayList<>(modes.values());
    }

    /**
     * 返回已启用模式（按注册顺序），供欢迎页菜单等界面使用。
     * 被禁用的模式仍在注册表中，只是不显示。
     */
    public synchronized List<ConversionMode> getEnabledModes() {
        ensureInitialized();
        List<ConversionMode> enabled = new ArrayList<>();
        for (Map.Entry<String, ConversionMode> entry : modes.entrySet()) {
            if (!disabledIds.contains(entry.getKey())) {
                enabled.add(entry.getValue());
            }
        }
        return enabled;
    }

    /** 模式是否被禁用（插件管理界面的复选框状态）。 */
    public synchronized boolean isDisabled(String id) {
        ensureInitialized();
        return disabledIds.contains(id);
    }

    /**
     * 启用或禁用一个模式，并立即持久化。
     * 内置模式也可以禁用（只是从菜单隐藏，卸载才不允许）。
     */
    public synchronized void setDisabled(String id, boolean disabled) {
        ensureInitialized();
        if (id == null || !modes.containsKey(id)) {
            return;
        }
        if (disabled) {
            disabledIds.add(id);
        } else {
            disabledIds.remove(id);
        }
        persistDisabledIds();
    }

    /** 返回模式的来源标签（内置 / jar 文件名）；未知返回 {@code null}。 */
    public synchronized String getSource(String id) {
        ensureInitialized();
        return sources.get(id);
    }

    /**
     * 把一个插件 jar 热安装进插件目录并立即注册其模式。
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

        PluginDiscovery.DiscoveryResult result =
            PluginDiscovery.discover(pluginRoot);
        List<PluginDiscovery.ModeEntry> installed = new ArrayList<>();
        for (PluginDiscovery.ModeEntry entry : result.getModes()) {
            if (jarFile.getName().equals(entry.getSourceJar())) {
                register(entry.getMode(), entry.getSourceJar());
                installed.add(entry);
            }
        }
        if (installed.isEmpty()) {
            return "已放入插件目录，但未发现可用的 ConversionMode 实现";
        }
        StringBuilder sb = new StringBuilder("安装成功，新增 ");
        sb.append(installed.size()).append(" 个模式：");
        for (int i = 0; i < installed.size(); i++) {
            if (i > 0) {
                sb.append("、");
            }
            sb.append(installed.get(i).getMode().getDisplayName());
        }
        return sb.toString();
    }

    /**
     * 卸载一个外部插件：从注册表移除并删除 jar 文件。
     * 内置模式不可卸载。已加载的类无法从 JVM 移除，但本会话内该模式不再可用。
     *
     * <p>Windows 上插件 jar 可能被类加载器锁定无法立即删除，此时把待删除 jar
     * 记录到配置文件，下次启动时在插件加载之前先清理（见
     * {@link #cleanupPendingRemovals}）。</p>
     *
     * @return 卸载结果描述（用于界面提示）
     */
    public synchronized String uninstallPlugin(String id) {
        ensureInitialized();
        if (id == null || !modes.containsKey(id)) {
            return "无此模式: " + id;
        }
        String source = sources.get(id);
        if (SOURCE_BUILTIN.equals(source)) {
            return "内置模式不能卸载";
        }

        boolean removedFromRegistry = modes.remove(id) != null;
        sources.remove(id);
        disabledIds.remove(id);
        persistDisabledIds();

        if (source == null || "外部".equals(source)) {
            return removedFromRegistry ? "已从注册表移除（来源未知，未删除文件）" : "移除失败";
        }

        File pluginRoot = PluginDirectory.resolvePluginRoot();
        if (pluginRoot == null) {
            return removedFromRegistry ? "已从注册表移除（找不到插件目录，未删除文件）"
                : "移除失败";
        }
        File jar = new File(pluginRoot, source);
        if (!jar.isFile()) {
            return removedFromRegistry ? "已从注册表移除（jar 已不存在）" : "移除失败";
        }
        if (jar.delete()) {
            return "已卸载插件 " + source;
        }
        // 删除失败（Windows 上 jar 被类加载器锁定是常见原因）：记录待删除，下次启动清理
        addPendingRemoval(source);
        return "已从注册表移除，jar 将在下次启动时删除（当前被锁定）: "
            + jar.getName();
    }

    /** 把待删除的 jar 名加入配置，下次启动时由 {@link #cleanupPendingRemovals} 处理。 */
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
            System.err.println("[plugin] 无法记录待删除插件: " + t.getMessage());
        }
    }

    /**
     * 启动时（插件加载之前）删除上次会话标记为待删除的 jar，并清理该记录。
     * 只在插件目录可解析时尝试；失败不阻塞启动。
     */
    public synchronized void cleanupPendingRemovals() {
        plotgenerator.util.ConfigManager config;
        try {
            config = plotgenerator.util.ConfigManager.getInstance();
        } catch (Throwable t) {
            return;
        }
        String value = config.getString(
            plotgenerator.util.ConfigManager.KEY_PLUGIN_PENDING_REMOVAL);
        if (value == null || value.trim().isEmpty()) {
            return;
        }

        File pluginRoot = PluginDirectory.resolvePluginRoot();
        List<String> remaining = new ArrayList<>();
        for (String name : value.split(",")) {
            String trimmed = name.trim();
            if (trimmed.isEmpty()) {
                continue;
            }
            boolean deleted = false;
            if (pluginRoot != null) {
                File jar = new File(pluginRoot, trimmed);
                deleted = !jar.isFile() || jar.delete();
            }
            if (!deleted) {
                remaining.add(trimmed);
            }
        }

        try {
            config.set(
                plotgenerator.util.ConfigManager.KEY_PLUGIN_PENDING_REMOVAL,
                String.join(",", remaining));
            config.saveConfig();
        } catch (Throwable t) {
            System.err.println("[plugin] 无法更新待删除插件记录: " + t.getMessage());
        }
    }

    /**
     * 返回插件加载过程的诊断信息（成功提示与逐插件的失败警告）。
     * 供启动界面展示——{@code javaw} 启动时没有控制台，否则用户看不到失败原因。
     */
    public synchronized List<String> getPluginDiagnostics() {
        ensureInitialized();
        return new ArrayList<>(pluginDiagnostics);
    }

    /**
     * 只返回插件加载过程中的<b>失败</b>项（损坏的 jar、无法实例化的实现等）。
     * 没有失败时返回空列表，启动界面据此决定是否弹提示。
     */
    public synchronized List<String> getPluginFailures() {
        ensureInitialized();
        return new ArrayList<>(pluginFailures);
    }

    private synchronized void ensureInitialized() {
        if (initialized) {
            return;
        }
        initialized = true;

        // 内置模式：顺序即欢迎页「P社四萌地图转换」弹菜单的显示顺序
        register(new Hoi4Mode(), SOURCE_BUILTIN);
        register(new Eu4Mode(), SOURCE_BUILTIN);
        register(new Eu5Mode(), SOURCE_BUILTIN);
        register(new ImperatorMode(), SOURCE_BUILTIN);
        register(new Victoria3Mode(), SOURCE_BUILTIN);
        register(new CrusaderKings3Mode(), SOURCE_BUILTIN);

        // 先清理上次会话遗留的待删除插件 jar，再加载插件目录
        cleanupPendingRemovals();

        loadDisabledIds();
        discoverExternalPlugins();
    }

    private void discoverExternalPlugins() {
        // 途径 1：插件目录（发布形态与开发形态都能用）
        File pluginRoot = PluginDirectory.resolvePluginRoot();
        PluginDiscovery.DiscoveryResult result = PluginDiscovery.discover(pluginRoot);

        for (PluginDiscovery.ModeEntry entry : result.getModes()) {
            register(entry.getMode(), entry.getSourceJar());
        }
        for (String warning : result.getWarnings()) {
            pluginDiagnostics.add("[plugin] " + warning);
            pluginFailures.add(warning);
            System.err.println("[plugin] " + warning);
        }
        if (result.getUnitCount() > 0) {
            String summary = "插件目录 " + (pluginRoot != null
                ? pluginRoot.getAbsolutePath() : "?")
                + "：发现 " + result.getModes().size() + " 个外部模式（扫描 "
                + result.getUnitCount() + " 个插件单元）";
            pluginDiagnostics.add("[plugin] " + summary);
            System.out.println("[plugin] " + summary);
        }

        // 途径 2：classpath 上的 ServiceLoader（开发期便捷路径）
        try {
            for (ConversionMode discovered : ServiceLoader.load(ConversionMode.class)) {
                register(discovered, "classpath");
            }
        } catch (Throwable t) {
            // 插件加载失败不应影响内置模式
            String message = "classpath 插件发现失败: " + t;
            pluginDiagnostics.add("[plugin] " + message);
            pluginFailures.add(message);
            System.err.println("[plugin] " + message);
        }
    }

    private void persistDisabledIds() {
        try {
            plotgenerator.util.ConfigManager config =
                plotgenerator.util.ConfigManager.getInstance();
            config.set(plotgenerator.util.ConfigManager.KEY_PLUGIN_DISABLED,
                String.join(",", disabledIds));
            config.saveConfig();
        } catch (Throwable t) {
            System.err.println("[plugin] 无法持久化插件启停状态: " + t.getMessage());
        }
    }

    private void loadDisabledIds() {
        try {
            String value = plotgenerator.util.ConfigManager.getInstance()
                .getString(plotgenerator.util.ConfigManager.KEY_PLUGIN_DISABLED);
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
                System.out.println("[plugin] 已禁用模式: " + disabledIds);
            }
        } catch (Throwable t) {
            System.err.println("[plugin] 无法读取插件启停状态: " + t.getMessage());
        }
    }
}
