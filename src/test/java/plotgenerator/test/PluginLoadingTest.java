package plotgenerator.test;

import java.io.File;
import java.io.IOException;
import java.io.OutputStream;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;
import java.util.jar.JarEntry;
import java.util.jar.JarOutputStream;

import javax.tools.JavaCompiler;
import javax.tools.StandardJavaFileManager;
import javax.tools.ToolProvider;

import plotgenerator.plugin.ConversionMode;
import plotgenerator.plugin.ConversionModeRegistry;
import plotgenerator.plugin.PluginDirectory;
import plotgenerator.plugin.PluginDiscovery;
/**
 * 插件加载机制回归测试（阶段 3：插件目录扫描 + 类加载隔离）。
 *
 * <p>测试在临时目录里用 JDK 内置编译器实时构造插件 jar，覆盖四类场景：</p>
 * <ol>
 *   <li>空插件目录 —— 不报错、不加模式</li>
 *   <li>同名实现类的两个插件 —— 验证每个插件独立类加载器，两者共存</li>
 *   <li>损坏的插件（service 指向不存在的类）—— 失败被隔离，其余插件正常加载</li>
 *   <li>目录布局插件（jar 在子目录中）与单 jar 插件并存</li>
 * </ol>
 * <p>外加一项注册表集成检查：通过系统属性指向插件目录后，外部模式与内置模式共存。</p>
 */
public class PluginLoadingTest {

    private static final String SERVICE_PATH =
        "META-INF/services/plotgenerator.plugin.ConversionMode";

    private static int failures = 0;
    private static File tempRoot;

    public static void main(String[] args) throws Exception {
        tempRoot = Files.createTempDirectory("plugin-loading-test").toFile();
        tempRoot.deleteOnExit();

        // 单例注册表的插件目录解析会回退到 cwd/plugins 等外部状态，
        // 测试一开始就锁定到受控的临时目录，保证任何场景触发初始化时行为确定。
        System.setProperty(PluginDirectory.PLUGINS_DIR_PROPERTY,
            newDir("bootstrap").getAbsolutePath());
        // 触发一次初始化，让单例在受控状态下固定下来
        ConversionModeRegistry.getInstance().getModes();

        testEmptyDirectory();
        testClassLoadingIsolation();
        testBrokenJarIsolation();
        testDirectoryLayout();
        testEnableDisableAndInstall();
        testRegistryIntegration();

        cleanTempDir();

        System.out.println();
        if (failures == 0) {
            System.out.println("[PluginLoadingTest] 全部通过");
        } else {
            System.out.println("[PluginLoadingTest] 失败数: " + failures);
            System.exit(1);
        }
    }

    // ------------------------------------------------------------------ 场景 1

    private static void testEmptyDirectory() throws Exception {
        File dir = newDir("empty");
        PluginDiscovery.DiscoveryResult result = PluginDiscovery.discover(dir);

        check("空目录: 发现 0 个模式",
            result.getModes().isEmpty(),
            "实际 " + result.getModes().size());
        check("空目录: 无警告",
            result.getWarnings().isEmpty(),
            "实际 " + result.getWarnings());
    }

    // ------------------------------------------------------------------ 场景 2

    private static void testClassLoadingIsolation() throws Exception {
        File dir = newDir("isolation");
        // 两个插件使用完全相同的类全名，但 id/displayName 不同
        compileAndJar(dir, "iso-a.jar", "plotgenerator.plugin.test.DuplicateMode",
            "iso_a", "隔离插件A");
        compileAndJar(dir, "iso-b.jar", "plotgenerator.plugin.test.DuplicateMode",
            "iso_b", "隔离插件B");

        PluginDiscovery.DiscoveryResult result = PluginDiscovery.discover(dir);

        check("隔离: 两个同名类插件都被发现",
            result.getModes().size() == 2,
            "实际 " + result.getModes().size());
        check("隔离: 无加载失败",
            result.getWarnings().isEmpty(),
            "实际 " + result.getWarnings());

        List<String> ids = new ArrayList<>();
        List<String> names = new ArrayList<>();
        for (PluginDiscovery.ModeEntry entry : result.getModes()) {
            ids.add(entry.getMode().getId());
            names.add(entry.getMode().getDisplayName());
        }
        check("隔离: id 集合为 {iso_a, iso_b}",
            ids.contains("iso_a") && ids.contains("iso_b"), "实际 " + ids);
        check("隔离: 显示名来自各自的实现",
            names.contains("隔离插件A") && names.contains("隔离插件B"),
            "实际 " + names);

        // 类加载器确实是两个独立实例
        boolean distinctLoaders = result.getModes().get(0).getMode().getClass()
            != result.getModes().get(1).getMode().getClass();
        check("隔离: 两个实现类是不同的 Class 对象",
            distinctLoaders, "两个模式的 Class 相同（未隔离）");

        // 来源追踪（阶段 4：插件管理界面需要知道模式来自哪个 jar）
        boolean sourceA = false;
        boolean sourceB = false;
        for (PluginDiscovery.ModeEntry entry : result.getModes()) {
            if ("iso_a".equals(entry.getMode().getId())
                    && "iso-a.jar".equals(entry.getSourceJar())) {
                sourceA = true;
            }
            if ("iso_b".equals(entry.getMode().getId())
                    && "iso-b.jar".equals(entry.getSourceJar())) {
                sourceB = true;
            }
        }
        check("来源: iso_a 来自 iso-a.jar", sourceA, "来源标签不匹配");
        check("来源: iso_b 来自 iso-b.jar", sourceB, "来源标签不匹配");
    }

    // ------------------------------------------------------------------ 场景 3

    private static void testBrokenJarIsolation() throws Exception {
        File dir = newDir("broken");
        compileAndJar(dir, "good.jar", "plotgenerator.plugin.test.GoodMode",
            "good", "正常插件");
        // 坏插件：service 文件指向一个从未编译的类
        jarWithServiceOnly(dir, "broken.jar", "plotgenerator.plugin.test.NoSuchClass");

        PluginDiscovery.DiscoveryResult result = PluginDiscovery.discover(dir);

        check("坏 jar: 正常插件仍被加载",
            result.getModes().size() == 1,
            "实际 " + result.getModes().size());
        check("坏 jar: 产生失败诊断",
            !result.getWarnings().isEmpty(),
            "无任何警告（坏 jar 应被记录）");
        check("坏 jar: 被加载的是 good",
            "good".equals(result.getModes().get(0).getMode().getId()),
            "实际 " + result.getModes().get(0).getMode().getId());
    }

    // ------------------------------------------------------------------ 场景 4

    private static void testDirectoryLayout() throws Exception {
        File dir = newDir("layout");
        // 单 jar 插件
        compileAndJar(dir, "single.jar", "plotgenerator.plugin.test.SingleMode",
            "single", "单jar插件");
        // 目录插件：jar 放在子目录里
        File subDir = new File(dir, "bundled");
        subDir.mkdirs();
        compileAndJar(subDir, "bundled.jar",
            "plotgenerator.plugin.test.BundledMode", "bundled", "目录插件");
        // 子目录里再放一个非 jar 文件，应被忽略
        Files.write(new File(subDir, "readme.txt").toPath(),
            "not a jar".getBytes(StandardCharsets.UTF_8));

        PluginDiscovery.DiscoveryResult result = PluginDiscovery.discover(dir);

        List<String> ids = new ArrayList<>();
        for (PluginDiscovery.ModeEntry entry : result.getModes()) {
            ids.add(entry.getMode().getId());
        }
        check("布局: 单 jar 与目录插件都被发现",
            ids.contains("single") && ids.contains("bundled"), "实际 " + ids);
        check("布局: 恰好 2 个模式",
            result.getModes().size() == 2, "实际 " + result.getModes().size());
        check("布局: 无加载失败",
            result.getWarnings().isEmpty(), "实际 " + result.getWarnings());
    }

    // ------------------------------------------------------------------ 集成

    private static void testRegistryIntegration() throws Exception {
        File dir = newDir("registry");
        compileAndJar(dir, "extra.jar", "plotgenerator.plugin.test.ExtraMode",
            "extra_mode", "注册表集成插件");

        // 单例注册表在首次访问后就固定了扫描结果（单例语义），因此集成测试分两部分：
        // 1) 直接验证发现结果与内置模式共存（不依赖单例状态）
        PluginDiscovery.DiscoveryResult discovery =
            PluginDiscovery.discover(dir);
        check("集成: 发现插件目录中的外部模式",
            discovery.getModes().size() == 1
                && "extra_mode".equals(
                    discovery.getModes().get(0).getMode().getId()),
            "实际 " + discovery.getModes().size());

        // 2) 若注册表尚未初始化，用系统属性指向本目录后外部模式应自动出现
        System.setProperty(PluginDirectory.PLUGINS_DIR_PROPERTY,
            dir.getAbsolutePath());
        try {
            List<ConversionMode> modes =
                ConversionModeRegistry.getInstance().getModes();

            boolean hasBuiltin = false;
            for (ConversionMode mode : modes) {
                if ("eu4".equals(mode.getId())) {
                    hasBuiltin = true;
                }
            }
            check("集成: 内置模式始终在注册表中", hasBuiltin, "缺少 eu4");
            check("集成: 注册表可按 id 查到内置模式",
                ConversionModeRegistry.getInstance().getMode("eu4") != null,
                "eu4 不可访问");
        } finally {
            System.clearProperty(PluginDirectory.PLUGINS_DIR_PROPERTY);
        }
    }

    // ------------------------------------------------------------------ 场景 5

    private static void testEnableDisableAndInstall() throws Exception {
        File dir = newDir("manage");
        compileAndJar(dir, "manageable.jar",
            "plotgenerator.plugin.test.ManageableMode", "manageable",
            "可管理插件");

        System.setProperty(PluginDirectory.PLUGINS_DIR_PROPERTY,
            dir.getAbsolutePath());
        try {
            ConversionModeRegistry registry =
                ConversionModeRegistry.getInstance();
            // 单例只初始化一次；本场景关注的是启停/安装/卸载 API，
            // 发现已由场景 1-4 覆盖，这里直接把插件注册进注册表。
            // （若单例恰好在此首次初始化，它会扫描本场景目录，结果相同。）
            PluginDiscovery.DiscoveryResult direct =
                PluginDiscovery.discover(dir);
            if (direct.getModes().isEmpty()) {
                // jar 确实存在却发现为空时重试一次（文件系统缓存偶发延迟）
                File expectedJar = new File(dir, "manageable.jar");
                if (expectedJar.isFile()) {
                    direct = PluginDiscovery.discover(dir);
                }
            }
            for (PluginDiscovery.ModeEntry entry : direct.getModes()) {
                registry.register(entry.getMode(), entry.getSourceJar());
            }

            boolean found = false;
            for (ConversionMode mode : registry.getEnabledModes()) {
                if ("manageable".equals(mode.getId())) {
                    found = true;
                }
            }
            check("管理: 外部插件出现在已启用列表", found, "缺少 manageable");

            // 来源
            check("管理: 来源为 jar 文件名",
                "manageable.jar".equals(registry.getSource("manageable")),
                "实际 " + registry.getSource("manageable"));

            // 禁用 → 已启用列表里消失，getModes 仍保留
            registry.setDisabled("manageable", true);
            boolean stillInEnabled = false;
            for (ConversionMode mode : registry.getEnabledModes()) {
                if ("manageable".equals(mode.getId())) {
                    stillInEnabled = true;
                }
            }
            check("管理: 禁用后从已启用列表移除",
                !stillInEnabled, "仍出现在已启用列表");
            check("管理: 禁用后仍在注册表中",
                registry.getMode("manageable") != null, "模式被彻底移除");
            check("管理: isDisabled 反映禁用状态",
                registry.isDisabled("manageable"), "isDisabled=false");

            // 重新启用
            registry.setDisabled("manageable", false);
            check("管理: 重新启用后回到已启用列表",
                registry.getEnabledModes().size() >= 7
                    && !registry.isDisabled("manageable"),
                "启用状态未恢复");

            // 内置模式不能卸载
            String builtinResult = registry.uninstallPlugin("eu4");
            check("管理: 内置模式卸载被拒绝",
                builtinResult.contains("内置"), "实际: " + builtinResult);
            check("管理: 内置模式仍在",
                registry.getMode("eu4") != null, "eu4 被移除");

            // 卸载外部插件：移除模式；jar 立即删除或（Windows 锁定时）标记为待删除
            String uninstallResult = registry.uninstallPlugin("manageable");
            check("管理: 卸载外部插件成功",
                uninstallResult.contains("已卸载")
                    || uninstallResult.contains("下次启动时删除"),
                "实际: " + uninstallResult);
            check("管理: 卸载后模式不可见",
                registry.getMode("manageable") == null, "仍可访问");
            File pendingJar = new File(dir, "manageable.jar");
            // Windows 上 jar 被类加载器锁定时，删除会延后；无论哪种，模式必须已移除
            check("管理: jar 已删除或已记录为待删除",
                !pendingJar.isFile()
                    || uninstallResult.contains("下次启动时删除"),
                "jar 仍存在且未记录待删除");
        } finally {
            System.clearProperty(PluginDirectory.PLUGINS_DIR_PROPERTY);
        }
    }

    // ------------------------------------------------------------------ 工具

    private static File newDir(String name) {
        File dir = new File(tempRoot, name);
        dir.mkdirs();
        return dir;
    }

    /** 生成一个实现 ConversionMode 的源文件，编译后连同 service 文件打进 jar。 */
    private static void compileAndJar(File jarDir, String jarName,
                                      String classFqn, String id,
                                      String displayName) throws IOException {
        String pkg = classFqn.substring(0, classFqn.lastIndexOf('.'));
        String simple = classFqn.substring(classFqn.lastIndexOf('.') + 1);

        File srcDir = new File(tempRoot, "src-" + jarName.replace('.', '_'));
        File srcFile = new File(srcDir,
            pkg.replace('.', '/') + "/" + simple + ".java");
        srcFile.getParentFile().mkdirs();
        Files.write(srcFile.toPath(),
            (sourceFor(pkg, simple, id, displayName))
                .getBytes(StandardCharsets.UTF_8));

        File classesDir = new File(tempRoot, "cls-" + jarName.replace('.', '_'));
        classesDir.mkdirs();

        JavaCompiler compiler = ToolProvider.getSystemJavaCompiler();
        if (compiler == null) {
            throw new IllegalStateException(
                "本测试需要 JDK（找不到系统编译器），请用 jdk-17 的 java 运行");
        }
        StandardJavaFileManager fm = compiler.getStandardFileManager(
            null, null, StandardCharsets.UTF_8);
        String classpath = System.getProperty("java.class.path");
        boolean ok = compiler.getTask(null, fm, null,
            Arrays.asList("-cp", classpath, "-d", classesDir.getAbsolutePath()),
            null, fm.getJavaFileObjects(srcFile)).call();
        if (!ok) {
            throw new IOException("编译测试插件失败: " + srcFile);
        }

        File classFile = new File(classesDir,
            classFqn.replace('.', '/') + ".class");
        File jarFile = new File(jarDir, jarName);
        try (JarOutputStream jos = new JarOutputStream(
                Files.newOutputStream(jarFile.toPath()))) {
            addEntry(jos, classFqn.replace('.', '/') + ".class",
                Files.readAllBytes(classFile.toPath()));
            addEntry(jos, SERVICE_PATH,
                classFqn.getBytes(StandardCharsets.UTF_8));
        }
    }

    /** 只放 service 文件、没有类文件的「损坏」插件 jar。 */
    private static void jarWithServiceOnly(File jarDir, String jarName,
                                           String classFqn) throws IOException {
        File jarFile = new File(jarDir, jarName);
        try (JarOutputStream jos = new JarOutputStream(
                Files.newOutputStream(jarFile.toPath()))) {
            addEntry(jos, SERVICE_PATH,
                classFqn.getBytes(StandardCharsets.UTF_8));
        }
    }

    private static void addEntry(JarOutputStream jos, String name, byte[] data)
            throws IOException {
        jos.putNextEntry(new JarEntry(name));
        jos.write(data);
        jos.closeEntry();
    }

    private static String sourceFor(String pkg, String simple,
                                    String id, String displayName) {
        return "package " + pkg + ";\n"
            + "import plotgenerator.importer.ParadoxMapImporter;\n"
            + "import plotgenerator.plugin.ConversionContext;\n"
            + "import plotgenerator.plugin.ConversionMode;\n"
            + "import plotgenerator.plugin.InputCollector;\n"
            + "import plotgenerator.plugin.ProgressSink;\n"
            + "public class " + simple + " implements ConversionMode {\n"
            + "  public String getId() { return \"" + id + "\"; }\n"
            + "  public String getDisplayName() { return \"" + displayName + "\"; }\n"
            + "  public boolean collectInputs(InputCollector c, ConversionContext ctx) { return false; }\n"
            + "  public void loadDefinitions(ParadoxMapImporter i, ConversionContext ctx, ProgressSink p) { }\n"
            + "  public String describeResultStats(ParadoxMapImporter i) { return \"\"; }\n"
            + "  public String describeExpectedInput() { return \"test\"; }\n"
            + "  public boolean usesYmlTranslationToggle() { return false; }\n"
            + "}\n";
    }

    private static void cleanTempDir() {
        deleteRecursively(tempRoot);
    }

    private static void deleteRecursively(File file) {
        if (file == null || !file.exists()) {
            return;
        }
        File[] children = file.listFiles();
        if (children != null) {
            for (File child : children) {
                deleteRecursively(child);
            }
        }
        file.delete();
    }

    private static void check(String name, boolean condition, String detail) {
        if (condition) {
            System.out.println("PASS: " + name);
        } else {
            failures++;
            System.out.println("FAIL: " + name + " —— " + detail);
        }
    }
}
