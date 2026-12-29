package plotgenerator.plugin;

/**
 * 功能插件（feature plugin）—— 第三套插件 SPI，与
 * {@link ConversionMode}（只读导入）、{@link MapFormat}（可读可写格式）并列。
 *
 * <p>前两套插件体系扩展的是「地块<b>格式</b>」：如何把一种新格式读进来、写出去。
 * 本接口扩展的是「<b>功能</b>」：一个对当前项目中地块执行的任意操作——统计、
 * 批量重命名、质量检查、数据清理、导出辅助清单、调用外部工具链等等。
 * 插件提供的每个功能会自动出现在主界面「工具 → 功能插件」子菜单中，
 * 按 {@link #getCategory()} 分组展示；第三方插件无需修改主工程任何代码。</p>
 *
 * <h3>三种 SPI 各管什么</h3>
 * <ul>
 *   <li>{@link ConversionMode}：新的<b>读取源</b>格式（只读，旧版接口）</li>
 *   <li>{@link MapFormat}：新的地块<b>格式</b>（可读可写，参与任意格式互转）</li>
 *   <li>{@link FeaturePlugin}：新的<b>操作/工具</b>（本接口，只作用于当前项目）</li>
 * </ul>
 * 一个插件 jar 可以同时提供三者（各自有独立的 service 文件）。
 *
 * <h3>实现约束</h3>
 * <ul>
 *   <li>实现类应当无状态：同一个插件实例会被反复调用，跨调用的状态请存放在
 *       {@link FeatureContext} 或项目数据本身里。</li>
 *   <li>{@link #isAvailable} 在<b>界面线程</b>调用，必须快速返回、绝不抛异常；
 *       通常只是检查 {@link FeatureContext#getPlotManager()} 中地块的数量或形状。</li>
 *   <li>{@link #execute} 在<b>工作线程</b>调用，禁止直接创建或操作 Swing 组件。
 *       需要弹文件选择器/确认框时用 {@link FeatureContext#getInputCollector()}，
 *       需要报告进度时用 {@link FeatureContext#getProgressSink()}，
 *       需要向用户展示结果时用 {@link FeatureContext#reportInfo} /
 *       {@link FeatureContext#reportError}。</li>
 *   <li>用户在 {@code execute} 中取消（确认框选「否」、文件选择器点「取消」）
 *       应当安静返回，不抛异常、不弹错误框。</li>
 *   <li>修改了地块数据后，调用 {@link FeatureContext#markUnsavedChanges()} 标记
 *       项目为已修改；若希望编辑器立即反映变化，调用
 *       {@link FeatureContext#refreshEditor()}。</li>
 * </ul>
 *
 * <h3>示例</h3>
 * 工程自带四个内置功能插件作为样板，位于
 * {@code plotgenerator.plugin.builtin.feature}：
 * 地块统计、按 ID 批量命名、删除零面积退化地块、导出 ID/名称清单 CSV。
 *
 * @see FeatureContext
 * @see FeaturePluginRegistry
 * @since 1.5.5
 */
public interface FeaturePlugin {

    /**
     * 功能的稳定唯一标识（例如 "plot.statistics"）。用于注册表查找、菜单事件绑定
     * 与启停状态持久化，不应包含空格或中文。内置功能统一以 "builtin." 前缀保留。
     */
    String getId();

    /** 面向用户的显示名（例如「地块统计」），用作菜单项文本。 */
    String getDisplayName();

    /**
     * 分类标签（例如「地块分析」「地块编辑」「数据交换」），用于在「功能插件」
     * 子菜单中分组显示。同一分类的条目会相邻排列。
     */
    String getCategory();

    /**
     * 面向用户的多行说明：这个功能做什么、需要什么前提。
     * 显示在菜单项的工具提示中，也在功能不可用时向用户解释原因。
     */
    String getDescription();

    /**
     * 当前项目是否满足该功能的运行条件（通常要求项目里有地块）。
     * 在界面线程调用，必须快速返回且不抛异常；框架会兜底捕获异常并视为不可用。
     *
     * @return {@code true} 时菜单项可用并被允许执行
     */
    boolean isAvailable(FeatureContext context);

    /**
     * 执行功能。在<b>工作线程</b>调用，禁止直接操作 Swing 组件。
     *
     * <p>约定：用户主动取消时安静返回；遇到真正的错误时抛出任意异常，
     * 框架会捕获并把信息以错误对话框形式展示给用户（同时写入插件诊断日志）。</p>
     *
     * @throws Exception 执行过程中的任何错误，由框架统一处理
     */
    void execute(FeatureContext context) throws Exception;
}
