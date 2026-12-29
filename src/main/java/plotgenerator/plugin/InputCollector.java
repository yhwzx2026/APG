package plotgenerator.plugin;

import java.io.File;

/**
 * 模式在收集输入阶段使用的工具集，由框架（Swing 实现）提供。
 *
 * <p>把「弹文件选择器」「校验文件存在」「目录探测」等常用操作抽象出来，
 * 一方面让模式实现不直接依赖 Swing 窗体，另一方面统一了错误提示样式。</p>
 */
public interface InputCollector {

    /**
     * 按 {@link FileChooserSpec} 弹出文件/目录选择器。
     *
     * @return 用户确认时返回选中的文件或目录；取消时返回 {@code null}
     */
    File chooseFile(FileChooserSpec spec);

    /**
     * 校验文件存在且是普通文件，否则弹出错误对话框。
     *
     * @return 校验通过返回 {@code true}
     */
    boolean requireFile(File file);

    /**
     * 校验目录存在，否则弹出错误对话框。
     *
     * @return 校验通过返回 {@code true}
     */
    boolean requireDirectory(File directory);

    /** 弹出提示对话框。 */
    void showInfoMessage(String message, String title);

    /** 返回候选列表中第一个已存在的文件，全部不存在返回 {@code null}。 */
    File firstExistingFile(File... candidates);

    /** 在给定目录（按顺序）中查找第一个 {@code .yml} 文件，找不到返回 {@code null}。 */
    File findFirstYmlFile(File... directories);

    /**
     * 弹出「是 / 否」确认对话框。用于破坏性或不可撤销操作前的确认
     * （例如删除地块、覆盖文件）。
     *
     * @return 用户选择「是」返回 {@code true}；选「否」或关闭对话框返回 {@code false}
     *
     * @since 1.5.5
     */
    boolean confirmYesNo(String title, String message);
}
