package plotgenerator.test;

import java.io.File;
import java.io.FileInputStream;
import java.io.FileOutputStream;
import java.io.OutputStream;
import java.nio.charset.StandardCharsets;
import java.util.jar.JarOutputStream;
import java.util.zip.ZipEntry;

import javax.tools.JavaCompiler;
import javax.tools.ToolProvider;

import plotgenerator.plugin.MapFormat;
import plotgenerator.plugin.MapFormatRegistry;

/**
 * 验证 {@link MapFormatRegistry#installPlugin(File)} 热安装路径：
 * 现场编译一个极简的 {@link MapFormat} 插件 jar（含 service 文件），
 * 调用 {@code installPlugin} 后该格式应立即出现在注册表中，
 * 并能被 {@link MapFormatRegistry#getReadableFormats()} 查到。
 *
 * <p>插件根目录通过系统属性 {@code plotgenerator.plugins.dir} 指向一个临时目录，
 * 避免污染真实的插件目录。</p>
 *
 * <p>运行：{@code java -cp build-check;lib\* plotgenerator.test.MapFormatHotInstallDebug}</p>
 */
public class MapFormatHotInstallDebug {

    private static final String FEATURE_ID = "test.hot_install_format";
    private static final String CLASS_NAME = "com.example.hotinstall.HotInstallFormat";

    private static final String SOURCE = "package com.example.hotinstall;\n"
        + "import java.util.List;\n"
        + "import plotgenerator.core.PlotManager;\n"
        + "import plotgenerator.core.PlotObject;\n"
        + "import plotgenerator.plugin.ConversionContext;\n"
        + "import plotgenerator.plugin.FeatureContext;\n"
        + "import plotgenerator.plugin.InputCollector;\n"
        + "import plotgenerator.plugin.MapFormat;\n"
        + "import plotgenerator.plugin.ProgressSink;\n"
        + "public class HotInstallFormat implements MapFormat {\n"
        + "  public String getId() { return \"" + FEATURE_ID + "\"; }\n"
        + "  public String getDisplayName() { return \"热安装测试格式\"; }\n"
        + "  public String getCategory() { return \"测试\"; }\n"
        + "  public boolean canRead() { return true; }\n"
        + "  public boolean canWrite() { return false; }\n"
        + "  public boolean collectReadInputs(InputCollector c, ConversionContext ctx) { return false; }\n"
        + "  public List<PlotObject> readPlots(ConversionContext ctx, ProgressSink p) { return new java.util.ArrayList<>(); }\n"
        + "  public String describeReadInputs() { return \"\"; }\n"
        + "  public boolean collectWriteInputs(InputCollector c, ConversionContext ctx, List<PlotObject> plots) { return false; }\n"
        + "  public void writePlots(PlotManager m, ConversionContext ctx, ProgressSink p) { }\n"
        + "  public String describeWriteOutputs() { return \"\"; }\n"
        + "}\n";

    private static int failures = 0;

    public static void main(String[] args) throws Exception {
        // 插件根目录（安装前必须为空，否则初始化扫描会抢先注册）
        File pluginRoot = new File(System.getProperty("java.io.tmpdir"),
            "apg-hot-install-plugins-" + System.nanoTime());
        if (!pluginRoot.mkdirs()) {
            throw new IllegalStateException("cannot create temp plugin root");
        }
        // 编译与打包目录：与插件根目录分开，确保安装前 jar 不在扫描范围内
        File buildDir = new File(System.getProperty("java.io.tmpdir"),
            "apg-hot-install-build-" + System.nanoTime());
        if (!buildDir.mkdirs()) {
            throw new IllegalStateException("cannot create temp build dir");
        }
        // 临时重定向插件根目录，避免污染真实插件目录
        System.setProperty("plotgenerator.plugins.dir",
            pluginRoot.getAbsolutePath());

        // 1. 现场编译插件源码（输出到 buildDir，不在插件根目录内）
        File src = new File(buildDir, "HotInstallFormat.java");
        try (OutputStream out = new FileOutputStream(src)) {
            out.write(SOURCE.getBytes(StandardCharsets.UTF_8));
        }
        JavaCompiler compiler = ToolProvider.getSystemJavaCompiler();
        if (compiler == null) {
            System.out.println("[SKIP] 无可用 JDK 编译器（需要完整 JDK 而非 JRE）");
            return;
        }
        String classpath = System.getProperty("java.class.path");
        int runResult = compiler.run(null, null, null,
            "-encoding", "UTF-8", "--release", "11",
            "-cp", classpath,
            "-d", buildDir.getAbsolutePath(),
            src.getAbsolutePath());
        if (runResult != 0) {
            throw new IllegalStateException("现场编译插件失败，退出码 " + runResult);
        }

        // 2. 打成 jar（含 META-INF/services 注册文件）；jar 放在 buildDir
        File jar = new File(buildDir, "hot-install-format.jar");
        try (JarOutputStream jos = new JarOutputStream(new FileOutputStream(jar))) {
            addClassEntries(jos, new File(buildDir,
                "com/example/hotinstall"), "com/example/hotinstall");
            addEntry(jos,
                "META-INF/services/plotgenerator.plugin.MapFormat",
                CLASS_NAME.getBytes(StandardCharsets.UTF_8));
        }

        // 3. 安装前注册表中没有该格式
        MapFormatRegistry registry = MapFormatRegistry.getInstance();
        check("安装前注册表不含测试格式", registry.getFormat(FEATURE_ID) == null);

        // 4. 热安装
        String message = registry.installPlugin(jar);
        System.out.println("[install] " + message);
        check("安装结果为成功", message.startsWith("安装成功"));

        // 5. 安装后立即可查到，且出现在可读格式列表中
        MapFormat installed = registry.getFormat(FEATURE_ID);
        check("安装后可按 id 查到格式", installed != null);
        if (installed != null) {
            check("显示名正确", "热安装测试格式".equals(installed.getDisplayName()));
            check("来源标签为 jar 名",
                jar.getName().equals(registry.getSource(FEATURE_ID)));
        }
        boolean inReadable = false;
        for (MapFormat format : registry.getReadableFormats()) {
            if (FEATURE_ID.equals(format.getId())) {
                inReadable = true;
            }
        }
        check("出现在 getReadableFormats() 中", inReadable);

        check("出现在 getReadableFormats() 中", inReadable);

        // 6. 清理临时目录（注册表是每 JVM 单例，进程退出即重置）
        deleteRecursively(pluginRoot);
        deleteRecursively(buildDir);

        System.out.println();
        if (failures == 0) {
            System.out.println("[PASS] MapFormat 热安装路径验证通过");
        } else {
            System.out.println("[FAIL] 热安装验证失败：失败 " + failures + " 项");
            System.exit(1);
        }
    }

    private static void addClassEntries(JarOutputStream jos, File dir,
                                        String prefix) throws Exception {
        File[] children = dir.listFiles();
        if (children == null) {
            return;
        }
        for (File child : children) {
            if (child.isFile() && child.getName().endsWith(".class")) {
                addEntry(jos, prefix + "/" + child.getName(),
                    readBytes(child));
            }
        }
    }

    private static byte[] readBytes(File file) throws Exception {
        byte[] data = new byte[(int) file.length()];
        try (FileInputStream in = new FileInputStream(file)) {
            int offset = 0;
            while (offset < data.length) {
                int read = in.read(data, offset, data.length - offset);
                if (read < 0) {
                    break;
                }
                offset += read;
            }
        }
        return data;
    }

    private static void addEntry(JarOutputStream jos, String name, byte[] data)
            throws Exception {
        jos.putNextEntry(new ZipEntry(name));
        jos.write(data);
        jos.closeEntry();
    }

    private static void deleteRecursively(File file) {
        File[] children = file.listFiles();
        if (children != null) {
            for (File child : children) {
                deleteRecursively(child);
            }
        }
        file.delete();
    }

    private static void check(String what, boolean condition) {
        if (condition) {
            System.out.println("  [ok] " + what);
        } else {
            failures++;
            System.out.println("  [FAIL] " + what);
        }
    }
}
