package plotgenerator.plugin;

import java.io.File;

/**
 * 描述一次文件选择对话框的规格：标题、文件过滤器、选择模式、预选目录与预选文件。
 *
 * <p>通过 {@link #file}、{@link #fileOrDirectory}、{@link #directory} 工厂创建
 * （打开语义，按钮为「打开 / 选择」），或通过 {@link #saveFile}、{@link #saveDirectory}
 * 创建（保存语义，按钮为「保存」，允许选中尚不存在的路径），
 * 再用 {@link #currentDirectory(File)} 与 {@link #selectedFile(File)} 链式微调。</p>
 */
public final class FileChooserSpec {

    public enum SelectionMode {
        FILE,
        FILE_OR_DIRECTORY,
        DIRECTORY
    }

    private final String title;
    private final String filterDescription;
    private final String[] extensions;
    private final SelectionMode selectionMode;
    private final boolean saveDialog;

    private File currentDirectory;
    private File selectedFile;

    private FileChooserSpec(String title, String filterDescription,
                            String[] extensions, SelectionMode selectionMode,
                            boolean saveDialog) {
        this.title = title;
        this.filterDescription = filterDescription;
        this.extensions = extensions;
        this.selectionMode = selectionMode;
        this.saveDialog = saveDialog;
    }

    /** 普通文件选择器（FILES_ONLY，「打开」语义）。 */
    public static FileChooserSpec file(String title, String filterDescription, String... extensions) {
        return new FileChooserSpec(title, filterDescription, extensions,
            SelectionMode.FILE, false);
    }

    /** 可选文件或目录的选择器（FILES_AND_DIRECTORIES，「打开」语义）。 */
    public static FileChooserSpec fileOrDirectory(String title, String filterDescription, String... extensions) {
        return new FileChooserSpec(title, filterDescription, extensions,
            SelectionMode.FILE_OR_DIRECTORY, false);
    }

    /** 仅目录选择器（DIRECTORIES_ONLY，「打开」语义）。 */
    public static FileChooserSpec directory(String title) {
        return new FileChooserSpec(title, null, null, SelectionMode.DIRECTORY, false);
    }

    /** 保存文件选择器（FILES_ONLY，「保存」语义，允许尚不存在的路径）。 */
    public static FileChooserSpec saveFile(String title, String filterDescription, String... extensions) {
        return new FileChooserSpec(title, filterDescription, extensions,
            SelectionMode.FILE, true);
    }

    /** 保存目录选择器（DIRECTORIES_ONLY，「保存」语义，用于选择输出目录）。 */
    public static FileChooserSpec saveDirectory(String title) {
        return new FileChooserSpec(title, null, null, SelectionMode.DIRECTORY, true);
    }

    public FileChooserSpec currentDirectory(File directory) {
        this.currentDirectory = directory;
        return this;
    }

    public FileChooserSpec selectedFile(File file) {
        this.selectedFile = file;
        return this;
    }

    public String getTitle() {
        return title;
    }

    public String getFilterDescription() {
        return filterDescription;
    }

    public String[] getExtensions() {
        return extensions;
    }

    public SelectionMode getSelectionMode() {
        return selectionMode;
    }

    /** 是否为「保存」语义（允许选中尚不存在的路径）。 */
    public boolean isSaveDialog() {
        return saveDialog;
    }

    public File getCurrentDirectory() {
        return currentDirectory;
    }

    public File getSelectedFile() {
        return selectedFile;
    }
}
