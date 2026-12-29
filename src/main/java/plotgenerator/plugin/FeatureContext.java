package plotgenerator.plugin;

import java.io.File;
import java.util.function.BiConsumer;

import plotgenerator.core.PlotManager;

/**
 * 功能插件（{@link FeaturePlugin}）执行时由框架提供的上下文。
 *
 * <p>它把「当前项目的数据」与「和用户交互的能力」打包在一起，让功能插件的实现
 * 完全不依赖 Swing：</p>
 * <ul>
 *   <li>{@link #getPlotManager()} —— 当前项目的全部地块（可读可写）</li>
 *   <li>{@link #getInputCollector()} —— 弹文件选择器、确认框等输入工具</li>
 *   <li>{@link #getProgressSink()} —— 报告执行进度（工作线程安全）</li>
 *   <li>{@link #reportInfo} / {@link #reportError} —— 向用户展示结果或错误</li>
 *   <li>{@link #refreshEditor()} / {@link #markUnsavedChanges()} —— 通知框架刷新视图、标记项目已修改</li>
 * </ul>
 *
 * <p>上下文是一次性的：每次用户触发一个功能，框架新建一个实例。
 * 不要缓存跨调用的状态——功能插件应当无状态。</p>
 *
 * <h3>线程模型</h3>
 * <ul>
 *   <li>构造 {@code FeatureContext} 与调用 {@link FeaturePlugin#isAvailable} 在界面线程。</li>
 *   <li>{@link FeaturePlugin#execute} 在工作线程调用；期间使用的全部回调
 *       （{@link ProgressSink}、{@link #reportInfo} 等）都由框架负责切回界面线程，
 *       功能插件可以放心在工作线程直接调用它们。</li>
 * </ul>
 *
 * @see FeaturePlugin
 * @since 1.5.5
 */
public final class FeatureContext {

    private final PlotManager plotManager;
    private final java.awt.Window ownerWindow;
    private final InputCollector inputCollector;
    private final ProgressSink progressSink;
    private final File currentProjectFile;
    private final String projectName;

    private final Runnable editorRefresher;
    private final Runnable unsavedMarker;
    private final BiConsumer<String, String> infoReporter;
    private final BiConsumer<String, String> errorReporter;

    private FeatureContext(Builder builder) {
        this.plotManager = builder.plotManager;
        this.ownerWindow = builder.ownerWindow;
        this.inputCollector = builder.inputCollector;
        this.progressSink = builder.progressSink;
        this.currentProjectFile = builder.currentProjectFile;
        this.projectName = builder.projectName;
        this.editorRefresher = builder.editorRefresher;
        this.unsavedMarker = builder.unsavedMarker;
        this.infoReporter = builder.infoReporter;
        this.errorReporter = builder.errorReporter;
    }

    /** 当前项目的地块仓库；功能插件直接对其增删改。 */
    public PlotManager getPlotManager() {
        return plotManager;
    }

    /**
     * 功能插件所属的主窗口（用于需要父窗口的场景，例如自行创建对话框）。
     * 工作线程中不应直接操作此窗口；优先使用 {@link #reportInfo} 等回调。
     */
    public java.awt.Window getOwnerWindow() {
        return ownerWindow;
    }

    /** 弹文件选择器、确认框、校验文件存在等输入工具（由框架提供 Swing 实现）。 */
    public InputCollector getInputCollector() {
        return inputCollector;
    }

    /** 报告执行进度的回调；可在工作线程直接调用。 */
    public ProgressSink getProgressSink() {
        return progressSink;
    }

    /** 当前项目文件（{@code .apgproj}）路径；新建未保存项目为 {@code null}。 */
    public File getCurrentProjectFile() {
        return currentProjectFile;
    }

    /** 当前项目名称（可能为默认名）。 */
    public String getProjectName() {
        return projectName;
    }

    /**
     * 请求框架刷新编辑器视图、图层树与属性面板。
     * 修改了地块的形状/数量后调用；仅改属性（如名称）时也建议调用。
     * 由框架负责切回界面线程，可在工作线程直接调用。
     */
    public void refreshEditor() {
        if (editorRefresher != null) {
            editorRefresher.run();
        }
    }

    /**
     * 把当前项目标记为「有未保存的修改」。任何修改了地块数据的操作都应调用。
     * 由框架负责切回界面线程，可在工作线程直接调用。
     */
    public void markUnsavedChanges() {
        if (unsavedMarker != null) {
            unsavedMarker.run();
        }
    }

    /**
     * 向用户展示一条普通信息（例如统计结果、完成数量）。框架负责切回界面线程。
     *
     * @param title   对话框标题
     * @param message 多行纯文本，{@code \n} 会正确换行
     */
    public void reportInfo(String title, String message) {
        if (infoReporter != null) {
            infoReporter.accept(title, message);
        }
    }

    /**
     * 向用户展示一条错误信息。框架负责切回界面线程。
     * 用于 {@link FeaturePlugin#execute} 内部已知的、可读性好的错误；
     * 未知异常请直接抛出，由框架统一处理。
     */
    public void reportError(String title, String message) {
        if (errorReporter != null) {
            errorReporter.accept(title, message);
        }
    }

    /**
     * 构造 {@link FeatureContext}。框架（{@code ui.MainFrame}）在触发功能时使用；
     * 测试中也可用它构造无 Swing 的上下文（提供自己的 {@link InputCollector} 与回调）。
     */
    public static final class Builder {

        private PlotManager plotManager;
        private java.awt.Window ownerWindow;
        private InputCollector inputCollector;
        private ProgressSink progressSink;
        private File currentProjectFile;
        private String projectName;
        private Runnable editorRefresher;
        private Runnable unsavedMarker;
        private BiConsumer<String, String> infoReporter;
        private BiConsumer<String, String> errorReporter;

        public Builder plotManager(PlotManager plotManager) {
            this.plotManager = plotManager;
            return this;
        }

        public Builder ownerWindow(java.awt.Window ownerWindow) {
            this.ownerWindow = ownerWindow;
            return this;
        }

        public Builder inputCollector(InputCollector inputCollector) {
            this.inputCollector = inputCollector;
            return this;
        }

        public Builder progressSink(ProgressSink progressSink) {
            this.progressSink = progressSink;
            return this;
        }

        public Builder currentProjectFile(File currentProjectFile) {
            this.currentProjectFile = currentProjectFile;
            return this;
        }

        public Builder projectName(String projectName) {
            this.projectName = projectName;
            return this;
        }

        public Builder editorRefresher(Runnable editorRefresher) {
            this.editorRefresher = editorRefresher;
            return this;
        }

        public Builder unsavedMarker(Runnable unsavedMarker) {
            this.unsavedMarker = unsavedMarker;
            return this;
        }

        public Builder infoReporter(BiConsumer<String, String> infoReporter) {
            this.infoReporter = infoReporter;
            return this;
        }

        public Builder errorReporter(BiConsumer<String, String> errorReporter) {
            this.errorReporter = errorReporter;
            return this;
        }

        public FeatureContext build() {
            if (plotManager == null) {
                throw new IllegalArgumentException("plotManager must not be null");
            }
            return new FeatureContext(this);
        }
    }
}
