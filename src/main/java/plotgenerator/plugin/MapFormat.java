package plotgenerator.plugin;

import java.util.List;

import plotgenerator.core.PlotManager;
import plotgenerator.core.PlotObject;

/**
 * 统一的地块格式（map format）—— 一个格式既可以被<b>读取</b>（导入：源数据 →
 * {@link PlotObject}），也可以被<b>写入</b>（导出：{@link PlotObject} → 目标数据）。
 *
 * <p>这是「任意格式 ↔ 任意格式」转换的枢纽：</p>
 * <pre>
 *   源格式.readPlots()  →  List&lt;PlotObject&gt;  →  目标格式.writePlots()
 * </pre>
 *
 * <p>只要源格式 {@link #canRead}、目标格式 {@link #canWrite}，就能转换，方向反之亦然。
 * 插件只需实现本接口并注册（ServiceLoader 或插件目录），其格式即自动参与全部互转，
 * 无需修改主工程任何代码。</p>
 *
 * <h3>两种角色</h3>
 * <ul>
 *   <li><b>可读格式</b>（导入源）：实现 {@link #collectReadInputs} 与
 *       {@link #readPlots}。例如 P 社游戏省份图、SVG/DXF 矢量图、项目文件。</li>
 *   <li><b>可写格式</b>（导出目标）：实现 {@link #collectWriteInputs} 与
 *       {@link #writePlots}。例如 AoH3、P 社游戏省份图、GeoJSON/CSV、项目文件。</li>
 * </ul>
 * 一个格式可以同时是两者（如 P 社省份图、项目文件），从而真正双向互转。
 *
 * <h3>实现约束</h3>
 * <ul>
 *   <li>实现类应当无状态（一次转换的中间状态放在 {@link ConversionContext} 中）。</li>
 *   <li>{@code collectXxxInputs} 在界面线程调用（可弹文件选择器）；
 *       {@code readPlots}/{@code writePlots} 在工作线程调用（禁止直接操作 Swing 组件，
 *       只能通过 {@link ProgressSink} 报告进度）。</li>
 *   <li>任何用户取消应安静返回：收集阶段返回 {@code false}，读写阶段可抛出
 *       {@code IOException} 或返回空结果。</li>
 * </ul>
 *
 * <h3>与旧 {@link ConversionMode} 的关系</h3>
 * 旧的 {@code ConversionMode} 只描述「读取」一侧。框架提供
 * {@link ConversionModeFormat} 适配器把旧模式包装成只读的 {@code MapFormat}，
 * 因此既有插件无需修改即可继续作为导入源使用；新插件建议直接实现本接口。
 *
 * @see MapFormatRegistry
 * @see ConversionModeFormat
 */
public interface MapFormat {

    /**
     * 格式的稳定唯一标识（例如 "eu4"、"svg"、"aoh3"）。用于注册表查找与配置持久化，
     * 不应包含空格或中文。
     */
    String getId();

    /** 面向用户的显示名（例如「欧陆风云省份图」）。 */
    String getDisplayName();

    /**
     * 分类标签（例如「P社游戏」「矢量图形」「项目文件」），用于在转换对话框中分组显示。
     */
    String getCategory();

    /** 本格式能否作为转换源被读取（导入）。 */
    boolean canRead();

    /** 本格式能否作为转换目标被写入（导出）。 */
    boolean canWrite();

    // ------------------------------------------------------------------
    // 读取（导入）侧
    // ------------------------------------------------------------------

    /**
     * 收集读取所需的全部输入文件。把结果写入 {@code ctx} 的槽位。
     *
     * @return {@code true} 收集完整；{@code false} 用户取消或输入非法（框架静默中止）
     */
    boolean collectReadInputs(InputCollector collector, ConversionContext ctx);

    /**
     * 从已收集的输入读取全部地块。在工作线程执行。
     *
     * @return 读取到的地块（空或 {@code null} 表示没有结果）
     */
    List<PlotObject> readPlots(ConversionContext ctx, ProgressSink progress)
            throws java.io.IOException;

    /** 读取失败时展示给用户的输入格式说明（多行纯文本）。 */
    String describeReadInputs();

    /**
     * 读取侧是否支持「保持原地块 ID（数字部分）与转换前一致」选项。
     * 返回 {@code true} 时，转换对话框会启用对应复选框，并把
     * {@link ConversionContext#setPreserveProvinceIds(boolean)} 传给读取实现。
     */
    default boolean supportsPreserveProvinceIds() {
        return false;
    }

    // ------------------------------------------------------------------
    // 写入（导出）侧
    // ------------------------------------------------------------------

    /**
     * 收集写入所需的全部目标设定（输出目录、文件名、导出选项等）。把结果写入 {@code ctx}。
     *
     * @param plots 即将被写入的地块（只读视图，用于预览/统计，不应修改）
     * @return {@code true} 收集完整；{@code false} 用户取消（框架静默中止）
     */
    boolean collectWriteInputs(InputCollector collector, ConversionContext ctx,
                               List<PlotObject> plots);

    /**
     * 把地块写入目标格式。在工作线程执行。
     */
    void writePlots(PlotManager plots, ConversionContext ctx, ProgressSink progress)
            throws java.io.IOException;

    /** 写入完成后展示给用户的产物说明（多行纯文本）。 */
    String describeWriteOutputs();
}
