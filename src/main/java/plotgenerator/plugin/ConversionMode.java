package plotgenerator.plugin;

import java.io.File;

import plotgenerator.importer.ParadoxMapImporter;

/**
 * 地块转换模式（conversion mode）的插件接口。
 *
 * <p>一个模式封装了「把某种游戏的地块源数据转换成 {@link plotgenerator.core.PlotObject}」
 * 所需的全部模式特有知识：需要哪些输入文件、如何选择/探测它们、如何把定义数据
 * 灌入矢量化引擎、以及面向用户的说明文字。</p>
 *
 * <p>矢量化本身（洪水填充 → 边界追踪 → 拓扑保持简化）由
 * {@link ParadoxMapImporter} 统一完成，与具体模式无关。因此新增一种地块转换模式
 * 通常只需要实现本接口并注册到 {@link ConversionModeRegistry}，不需要重写矢量化算法。</p>
 *
 * <p>实现类应当是无状态单例：一次转换的中间状态存放在
 * {@link ConversionContext} 中，由框架在收集输入与加载定义之间传递。</p>
 */
public interface ConversionMode {

    /**
     * 模式的稳定唯一标识（例如 "eu4"、"hoi4"）。用于注册表查找与配置持久化，
     * 不应包含空格或中文，且在一次会话内不可变。
     */
    String getId();

    /**
     * 面向用户的显示名（例如「欧陆风云地块转换」），用于菜单项与对话框标题。
     */
    String getDisplayName();

    /**
     * 收集本模式所需的全部输入文件（含地块色块图）。
     *
     * <p>实现应当把选中的文件写入 {@code ctx} 的对应槽位。返回 {@code true} 表示
     * 收集完整可以继续；返回 {@code false} 表示用户取消或输入非法，框架将静默中止，
     * 实现自身负责在此情况下已经给出必要的提示。</p>
     *
     * @param collector 框架提供的文件选择/校验工具，避免实现类直接依赖 Swing 窗体
     * @param ctx       本次转换的上下文，用于保存收集结果
     */
    boolean collectInputs(InputCollector collector, ConversionContext ctx);

    /**
     * 把本模式的定义数据（颜色→省份映射、地形、邻接等）加载进矢量化引擎。
     * 由框架在工作线程中调用，随后会统一执行 {@link ParadoxMapImporter#loadProvinceImage}
     * 与 {@link ParadoxMapImporter#extractProvinces}。
     *
     * @param importer 矢量化引擎
     * @param ctx      收集阶段的上下文
     * @param progress 用于更新界面阶段文字（在工作线程中被调用）
     */
    void loadDefinitions(ParadoxMapImporter importer, ConversionContext ctx, ProgressSink progress)
            throws java.io.IOException;

    /**
     * 转换成功摘要中属于本模式的统计行（例如特殊邻接数量）。
     * 不需要额外统计的模式返回空字符串。
     */
    String describeResultStats(ParadoxMapImporter importer);

    /**
     * 输入文件格式说明，用于导入失败时的排错提示（多行纯文本）。
     */
    String describeExpectedInput();

    /**
     * 是否在转换设置对话框中显示「使用YML翻译地名」复选框。
     */
    boolean usesYmlTranslationToggle();

    /**
     * 是否支持「保持原地块 ID（数字部分）与转换前一致」选项。
     *
     * <p>返回 {@code true} 时，转换设置对话框会显示对应复选框；用户勾选后，
     * 框架会把 {@link ConversionContext#setPreserveProvinceIds(boolean)} 置为
     * {@code true}，模式在加载定义/矢量化时应让 {@code PlotObject} 的 ID
     * 沿用源定义里的数字省份编号（例如 HoI4 {@code definition.csv} 的 id），
     * 而不是从 0 连续重排。默认不支持。</p>
     */
    default boolean supportsPreserveProvinceIds() {
        return false;
    }

    /**
     * 计算最终生效的 YML 来源。
     *
     * <p>默认规则：需要翻译开关的模式，若用户未勾选则忽略收集到的 YML；
     * 不需要开关的模式直接使用收集结果。模式可覆盖此方法实现更复杂的策略。</p>
     *
     * @param ctx                 收集阶段的上下文
     * @param useYmlTranslation   用户在设置对话框中的勾选状态（无复选框时忽略）
     */
    default File resolveYmlSource(ConversionContext ctx, boolean useYmlTranslation) {
        if (!usesYmlTranslationToggle()) {
            return ctx.getYmlDir();
        }
        return useYmlTranslation ? ctx.getYmlDir() : null;
    }
}
