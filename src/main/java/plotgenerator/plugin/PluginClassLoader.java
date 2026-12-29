package plotgenerator.plugin;

import java.io.File;
import java.io.IOException;
import java.net.URL;
import java.net.URLClassLoader;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collections;
import java.util.List;

/**
 * 加载单个外部插件 jar（或一个插件目录下全部 jar）的类加载器。
 *
 * <p><b>委托策略：parent-first。</b>所有类先委托给应用类加载器（构造时传入的 parent），
 * 只有应用 classpath 上找不到的类才从插件 jar 解析。这样做的关键目的是让
 * 插件 API（{@code plotgenerator.plugin.*}、{@code ParadoxMapImporter}、
 * JTS / Gson / FlatLaf 等共享库）与应用内的<b>同一份</b>类对齐——
 * 注册表拿到的 {@link ConversionMode} 实例才能被框架正常转型与调用。</p>
 *
 * <p><b>隔离性</b>：每个插件单元（一个 jar，或一个含 {@code lib/*.jar} 的目录）
 * 拥有独立的加载器实例，因此两个插件各自捆绑的私有工具类互不可见，
 * 一个插件的类加载失败也不会传播到其他插件（见 {@link PluginDiscovery}）。</p>
 *
 * <p>如果插件意外把 API 类也打进包里，parent-first 保证应用的版本胜出，
 * 不会出现「同一个接口有两份 Class 对象」导致的 {@link ClassCastException}。</p>
 *
 * @see PluginDiscovery
 * @see PluginDirectory
 */
public final class PluginClassLoader extends URLClassLoader {

    private final List<File> jarFiles;

    /**
     * @param jars   本插件单元的全部 jar（至少一个）
     * @param parent 应用类加载器；通常传 {@code getClass().getClassLoader()}
     */
    public PluginClassLoader(File[] jars, ClassLoader parent) {
        super(toUrls(jars), parent);
        this.jarFiles = Collections.unmodifiableList(
            new ArrayList<>(Arrays.asList(jars)));
    }

    /** 本插件单元包含的 jar 文件（诊断用）。 */
    public List<File> getJarFiles() {
        return jarFiles;
    }

    @Override
    public String toString() {
        StringBuilder sb = new StringBuilder("PluginClassLoader[");
        for (int i = 0; i < jarFiles.size(); i++) {
            if (i > 0) {
                sb.append(", ");
            }
            sb.append(jarFiles.get(i).getName());
        }
        return sb.append("]").toString();
    }

    private static URL[] toUrls(File[] jars) {
        if (jars == null) {
            throw new IllegalArgumentException("plugin jars must not be null");
        }
        if (jars.length == 0) {
            throw new IllegalArgumentException("plugin jars must not be empty");
        }
        URL[] urls = new URL[jars.length];
        try {
            for (int i = 0; i < jars.length; i++) {
                if (jars[i] == null) {
                    throw new IllegalArgumentException(
                        "plugin jar must not be null");
                }
                urls[i] = jars[i].toURI().toURL();
            }
        } catch (IOException ex) {
            throw new IllegalArgumentException(
                "cannot build plugin classpath URLs", ex);
        }
        return urls;
    }
}
