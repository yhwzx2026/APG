package plotgenerator.plugin;

import java.io.File;
import java.util.Arrays;
import java.util.Comparator;
import java.util.Locale;

/**
 * 插件包内共用的文件探测工具。
 */
final class PluginFiles {

    private PluginFiles() {
    }

    /** 返回候选列表中第一个已存在的普通文件；全部不存在或入参为空返回 {@code null}。 */
    static File firstExistingFile(File... candidates) {
        if (candidates == null) {
            return null;
        }
        for (File candidate : candidates) {
            if (candidate != null && candidate.isFile()) {
                return candidate;
            }
        }
        return null;
    }

    /** 在给定目录（按顺序）中查找第一个 {@code .yml} 文件；找不到返回 {@code null}。 */
    static File findFirstYmlFile(File... directories) {
        if (directories == null) {
            return null;
        }
        for (File directory : directories) {
            if (directory == null || !directory.isDirectory()) {
                continue;
            }
            File[] files = directory.listFiles(file ->
                file.isFile()
                    && file.getName().toLowerCase(Locale.ROOT).endsWith(".yml"));
            if (files == null || files.length == 0) {
                continue;
            }
            Arrays.sort(files,
                Comparator.comparing(File::getName, String.CASE_INSENSITIVE_ORDER)
                    .thenComparing(File::getName));
            return files[0];
        }
        return null;
    }
}
