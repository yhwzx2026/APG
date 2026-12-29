package plotgenerator.test;

import java.io.File;
import java.util.ArrayList;
import java.util.List;

import plotgenerator.importer.ParadoxMapImporter;
import plotgenerator.plugin.ConversionContext;
import plotgenerator.plugin.ConversionMode;
import plotgenerator.plugin.ConversionModeRegistry;

/**
 * 转换模式注册表的回归冒烟测试（阶段 1：插件化重构）。
 *
 * <p>验证：6 个内置模式按欢迎页顺序注册、id/显示名/说明文字齐全、
 * YML 开关解析逻辑与重构前一致、统计接口在空 importer 上不抛异常。</p>
 */
public class ConversionModeRegistryTest {

    private static int failures = 0;

    public static void main(String[] args) {
        List<ConversionMode> modes = ConversionModeRegistry.getInstance().getModes();

        check("内置模式数量为 6", modes.size() == 6,
            "期望 6，实际 " + modes.size());

        List<String> expectedOrder = new ArrayList<>();
        expectedOrder.add("hoi4");
        expectedOrder.add("eu4");
        expectedOrder.add("eu5");
        expectedOrder.add("imperator");
        expectedOrder.add("victoria3");
        expectedOrder.add("crusader_kings_3");

        for (int i = 0; i < expectedOrder.size(); i++) {
            String expected = expectedOrder.get(i);
            String actual = i < modes.size() ? modes.get(i).getId() : "<缺失>";
            check("注册顺序[" + i + "] == " + expected, actual.equals(expected),
                "期望 " + expected + "，实际 " + actual);
        }

        for (ConversionMode mode : modes) {
            checkNonNull(mode.getId() != null && !mode.getId().isEmpty(),
                mode.getId() + ": id 非空");
            checkNonNull(mode.getDisplayName() != null && !mode.getDisplayName().isEmpty(),
                mode.getId() + ": displayName 非空");
            checkNonNull(mode.describeExpectedInput() != null && !mode.describeExpectedInput().isEmpty(),
                mode.getId() + ": describeExpectedInput 非空");

            try {
                String stats = mode.describeResultStats(new ParadoxMapImporter());
                checkNonNull(stats != null, mode.getId() + ": describeResultStats 不抛异常");
            } catch (RuntimeException ex) {
                fail(mode.getId() + ": describeResultStats 抛异常: " + ex);
            }

            try {
                ConversionMode found = ConversionModeRegistry.getInstance().getMode(mode.getId());
                check(mode.getId() + ": getMode(id) 返回同一实例", mode == found,
                    "期望同一实例");
            } catch (RuntimeException ex) {
                fail(mode.getId() + ": getMode 抛异常: " + ex);
            }
        }

        // YML 开关解析（与重构前的硬编码分支等价）
        File yml = new File("dummy.yml");

        ConversionContext toggleCtx = new ConversionContext();
        toggleCtx.setYmlDir(yml);
        ConversionMode toggleMode = ConversionModeRegistry.getInstance().getMode("eu5");
        check("eu5 未勾选翻译 → 忽略 YML",
            toggleMode.resolveYmlSource(toggleCtx, false) == null, "期望 null");
        check("eu5 勾选翻译 → 使用 YML",
            yml.equals(toggleMode.resolveYmlSource(toggleCtx, true)), "期望 " + yml);

        ConversionContext emptyToggleCtx = new ConversionContext();
        check("eu5 未选 YML 时勾选 → 仍为 null",
            toggleMode.resolveYmlSource(emptyToggleCtx, true) == null, "期望 null");

        ConversionContext plainCtx = new ConversionContext();
        plainCtx.setYmlDir(yml);
        ConversionMode plainMode = ConversionModeRegistry.getInstance().getMode("eu4");
        check("eu4 无开关 → 直接使用 YML",
            yml.equals(plainMode.resolveYmlSource(plainCtx, false)), "期望 " + yml);
        check("eu4 无开关且未选 YML → null",
            plainMode.resolveYmlSource(new ConversionContext(), false) == null, "期望 null");

        // 非法 id 查找应返回 null 而非抛异常
        check("未知 id 返回 null",
            ConversionModeRegistry.getInstance().getMode("does-not-exist") == null, "期望 null");

        System.out.println();
        if (failures == 0) {
            System.out.println("[ConversionModeRegistryTest] 全部通过");
        } else {
            System.out.println("[ConversionModeRegistryTest] 失败数: " + failures);
            System.exit(1);
        }
    }

    private static void check(String name, boolean condition, String detail) {
        if (condition) {
            System.out.println("PASS: " + name);
        } else {
            fail(name + " —— " + detail);
        }
    }

    private static void checkNonNull(boolean condition, String name) {
        check(name, condition, "返回 null 或空");
    }

    private static void fail(String message) {
        failures++;
        System.out.println("FAIL: " + message);
    }
}
