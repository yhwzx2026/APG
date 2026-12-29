package plotgenerator.plugin;

/**
 * 模式在加载定义阶段用来更新界面阶段文字的回调。
 *
 * <p>注意：该回调在工作线程中被调用，实现负责处理线程安全（默认实现直接
 * 更新 Swing 标签，与历史行为一致）。</p>
 */
public interface ProgressSink {

    void setStatus(String message);
}
