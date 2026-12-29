package plotgenerator.plugin;

import java.io.File;
import java.security.CodeSource;
import java.util.Locale;

/**
 * 解析外部插件的根目录（约定为程序旁边的 {@code plugins/} 文件夹）。
 *
 * <p>查找顺序（先找到者胜出）：</p>
 * <ol>
 *   <li>系统属性 {@code plotgenerator.plugins.dir}</li>
 *   <li>环境变量 {@code PLOTGENERATOR_PLUGINS_DIR}</li>
 *   <li>正在运行的 jar 所在目录下的 {@code plugins/}（发布包形态）</li>
 *   <li>当前工作目录下的 {@code plugins/}（开发形态）</li>
 * </ol>
 *
 * <p>前两级是显式覆盖，即使目录不存在也会原样返回（便于诊断「配了但没有」）；
 * 后两级仅在目录真实存在时返回。全部未命中返回 {@code null}，表示没有插件机制参与。</p>
 *
 * <p>程序以 {@code java -jar} 启动时，jar 同级目录就是 {@link
 * plotgenerator.Main} 重启自身时的工作目录，因此发布包只需把
 * {@code plugins/} 与主 jar 放在同一层即可被自动扫描。</p>
 */
public final class PluginDirectory {

    /** 覆盖插件目录的系统属性名。 */
    public static final String PLUGINS_DIR_PROPERTY = "plotgenerator.plugins.dir";

    /** 覆盖插件目录的环境变量名。 */
    public static final String PLUGINS_DIR_ENV = "PLOTGENERATOR_PLUGINS_DIR";

    /** 约定的插件目录名。 */
    public static final String PLUGINS_DIR_NAME = "plugins";

    private PluginDirectory() {
    }

    /**
     * 解析插件根目录；返回的目录可能不存在（显式配置时），或 {@code null}（未配置且不存在）。
     */
    public static File resolvePluginRoot() {
        String override = System.getProperty(PLUGINS_DIR_PROPERTY);
        if (override != null && !override.trim().isEmpty()) {
            return new File(override.trim());
        }

        String env = System.getenv(PLUGINS_DIR_ENV);
        if (env != null && !env.trim().isEmpty()) {
            return new File(env.trim());
        }

        File nextToJar = directoryNextToApplicationJar();
        if (nextToJar != null) {
            return nextToJar;
        }

        File cwd = new File(PLUGINS_DIR_NAME);
        return cwd.isDirectory() ? cwd : null;
    }

    /**
     * 确保插件目录存在（按需创建）。返回最终目录，失败时返回 {@code null}。
     * 用于启动期把 {@code plugins/} 建出来，让用户知道往哪里放 jar。
     */
    public static File ensurePluginRoot() {
        File root = resolvePluginRoot();
        if (root == null) {
            File nextToJar = directoryNextToApplicationJar();
            root = nextToJar != null ? nextToJar : new File(PLUGINS_DIR_NAME);
        }
        if (!root.exists() && !root.mkdirs()) {
            return null;
        }
        return root;
    }

    /**
     * 应用 jar（或类输出目录）同级的 {@code plugins/}；不来自 jar 或目录不存在时返回 {@code null}。
     */
    private static File directoryNextToApplicationJar() {
        try {
            CodeSource source = PluginDirectory.class
                .getProtectionDomain().getCodeSource();
            if (source == null || source.getLocation() == null) {
                return null;
            }
            File codeSourceFile = new File(source.getLocation().toURI());
            File parent = codeSourceFile.getParentFile();
            if (parent == null) {
                return null;
            }
            // 无论应用是 jar 还是展开的类目录，都在其同级查找 plugins/
            File plugins = new File(parent, PLUGINS_DIR_NAME);
            return plugins.isDirectory() ? plugins : null;
        } catch (Exception ex) {
            // 定位失败不应影响应用启动
            return null;
        }
    }

    /** 判断给定文件名是否为 jar 包（大小写不敏感）。 */
    static boolean isJarFile(File file) {
        return file != null && file.isFile()
            && file.getName().toLowerCase(Locale.ROOT).endsWith(".jar");
    }
}
