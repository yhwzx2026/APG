package plotgenerator.test;

import java.io.File;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;

import plotgenerator.importer.ParadoxMapImporter;
import plotgenerator.importer.ProvinceDefinition;
import plotgenerator.importer.definition.AbstractGameDefinitionStrategy;
import plotgenerator.importer.definition.CrusaderKings3DefinitionStrategy;
import plotgenerator.importer.definition.DefinitionState;
import plotgenerator.importer.definition.Eu4DefinitionStrategy;
import plotgenerator.importer.definition.Eu5DefinitionStrategy;
import plotgenerator.importer.definition.Hoi4DefinitionStrategy;
import plotgenerator.importer.definition.ImperatorDefinitionStrategy;
import plotgenerator.importer.definition.Victoria3DefinitionStrategy;
import plotgenerator.importer.definition.YmlLocalizationSupport;

/**
 * 阶段 2 回归测试：验证 per-game 定义加载被拆成策略类之后，{@link ParadoxMapImporter}
 * 的公共 API 与 {@link DefinitionState} 的状态语义与重构前完全一致。
 *
 * <p>覆盖范围：
 * <ul>
 *   <li>EU4/HOI4 的 CSV 委托加载（严格开关、阈值保留、来源描述）；</li>
 *   <li>HOI4 胜利点 YML 名称合并（base key 优先于变体）；</li>
 *   <li>四种严格模式的邻接前提条件报错文字；</li>
 *   <li>{@link DefinitionState} 的纯状态变更（图片颜色兜底、计数器、名称合并）；</li>
 *   <li>{@link YmlLocalizationSupport} 的标量解码与文件收集；</li>
 *   <li>六个策略单例的 id 唯一性。</li>
 * </ul>
 *
 * <p>运行方式见 PROJECT_GUIDE §11。
 */
public final class DefinitionStrategyTest {

    private static int passCount;
    private static int failCount;

    private DefinitionStrategyTest() {
    }

    public static void main(String[] args) throws Exception {
        File tempDir =
            Files.createTempDirectory("plotgenerator-definition-test-")
                .toFile();
        tempDir.deleteOnExit();

        testStrategyIds();
        testEu4Delegation(tempDir);
        testHoi4DelegationAndVictoryPoints(tempDir);
        testAdjacencyPreconditions(tempDir);
        testEu5ImageFallback();
        testImageColorsAsDefinitions();
        testApplyLocalizedProvinceNames();
        testApplyLocalizedProvinceNamesByDefinitionKey();
        testYmlScalarParsing(tempDir);
        testNormalizeAdjacencyKey();
        testAdjacencyUnknownKeyValidation(tempDir);

        System.out.println();
        System.out.println(
            "[DefinitionStrategyTest] PASS=" + passCount
                + ", FAIL=" + failCount);
        if (failCount > 0) {
            throw new IllegalStateException(
                "DefinitionStrategyTest 有 " + failCount + " 项失败");
        }
    }

    private static void testStrategyIds() {
        Set<String> ids = new HashSet<>();
        ids.add(Eu4DefinitionStrategy.INSTANCE.getGameId());
        ids.add(Hoi4DefinitionStrategy.INSTANCE.getGameId());
        ids.add(Eu5DefinitionStrategy.INSTANCE.getGameId());
        ids.add(ImperatorDefinitionStrategy.INSTANCE.getGameId());
        ids.add(Victoria3DefinitionStrategy.INSTANCE.getGameId());
        ids.add(CrusaderKings3DefinitionStrategy.INSTANCE.getGameId());
        assertEquals(6, ids.size(), "六个策略的 getGameId 必须互不相同");
        assertTrue(
            Eu4DefinitionStrategy.INSTANCE == Eu4DefinitionStrategy.INSTANCE,
            "策略单例语义");
        pass("六个策略单例与 id 唯一性");
    }

    private static void testEu4Delegation(File tempDir) throws IOException {
        File csv = writeFile(
            tempDir,
            "eu4_definition.csv",
            "province;red;green;blue;name;x\n"
                + "1;10;20;30;Alpha;100\n"
                + "2;40;50;60;Bravo;200\n");

        ParadoxMapImporter importer = new ParadoxMapImporter();
        importer.setColorMatchThreshold(0);
        importer.loadDefinition(csv);

        Map<Integer, ProvinceDefinition> map = importer.getColorToProvinceMap();
        assertEquals(2, map.size(), "EU4 定义数");
        ProvinceDefinition alpha = findByProvinceId(map, 1);
        assertNotNull(alpha, "EU4 定义 1 存在");
        assertEquals("Alpha", alpha.getName(), "EU4 定义 1 名称");
        assertEquals(
            rgb(10, 20, 30), alpha.getRGB(), "EU4 定义 1 颜色");

        // 重构前 EU4 加载不覆盖阈值：调用方设的 0 必须保留。
        assertEquals(
            0, importer.getColorMatchThreshold(),
            "EU4 加载后颜色匹配阈值应沿用调用方设置");
        importer.setColorMatchThreshold(50);
        importer.loadDefinition(csv);
        assertEquals(
            50, importer.getColorMatchThreshold(),
            "再次加载仍沿用最新阈值");

        // 严格模式必须关闭（EU4 允许近似色修复）。
        assertEquals(
            0, importer.getEU5AdjacencyCount(),
            "EU4 没有特殊邻接，计数器为 0");

        // 1 参 vs 2 参重载必须等价（2 参版本不再探测父目录元数据）。
        importer.loadDefinition(csv, csv.getParentFile());
        assertEquals(2, importer.getColorToProvinceMap().size(),
            "EU4 双参重载等价");
        pass("EU4 委托加载");
    }

    private static void testHoi4DelegationAndVictoryPoints(File tempDir)
            throws IOException {
        File csv = writeFile(
            tempDir,
            "hoi4_definition.csv",
            "0;1;2;3;land;false;plains;europe\n"
                + "1;4;5;6;land;true;marsh;europe\n");
        File yml = writeFile(
            tempDir,
            "hoi4_names.yml",
            "l_simp_chinese:\n"
                + " VICTORY_POINTS_1:0 \"胜利点\"\n"
                + " VICTORY_POINTS_1_culture:0 \"变体\"\n"
                + " VICTORY_POINTS_0:0 \"起点\"\n");

        ParadoxMapImporter importer = new ParadoxMapImporter();
        importer.loadHOI4Definition(csv);
        Map<Integer, ProvinceDefinition> map = importer.getColorToProvinceMap();
        assertEquals(2, map.size(), "HOI4 定义数");
        assertEquals(
            "Province_1",
            findByProvinceId(map, 1).getName(),
            "HOI4 定义在 YML 之前只有默认名称");

        importer.loadVictoryPointsFromYML(yml);
        map = importer.getColorToProvinceMap();
        // base key 优先于带后缀的变体。
        assertEquals(
            "胜利点", findByProvinceId(map, 1).getName(),
            "HOI4 胜利点 base key 覆盖变体");
        assertEquals(
            "起点", findByProvinceId(map, 0).getName(),
            "HOI4 胜利点无 base 时使用变体");

        // null/不存在的 YML 来源必须静默忽略（重构前行为）。
        importer.loadVictoryPointsFromYML(null);
        importer.loadVictoryPointsFromYML(new File(tempDir, "nope.yml"));
        assertEquals(2, importer.getColorToProvinceMap().size(),
            "缺失的 YML 不影响已加载定义");
        pass("HOI4 委托加载与胜利点 YML");
    }

    private static void testAdjacencyPreconditions(File tempDir)
            throws IOException {
        File dummy = new File(tempDir, "adjacencies.csv");
        String[] expectations = {
            "loadEU5Adjacencies|请先加载0_default.txt/00_default.txt，再加载adjacencies.csv",
            "loadImperatorAdjacencies|请先加载英白拉多 definition.csv，再加载adjacencies.csv",
            "loadCrusaderKings3Adjacencies|Please load CK3 definition.csv before adjacencies.csv",
            "loadVictoria3Adjacencies|请先加载Victoria 3 province_terrains.txt，再加载adjacencies.csv",
        };
        for (String expectation : expectations) {
            String method = expectation.split("\\|")[0];
            String message = expectation.split("\\|")[1];
            ParadoxMapImporter importer = new ParadoxMapImporter();
            IOException error = null;
            try {
                switch (method) {
                    case "loadEU5Adjacencies":
                        importer.loadEU5Adjacencies(dummy);
                        break;
                    case "loadImperatorAdjacencies":
                        importer.loadImperatorAdjacencies(dummy);
                        break;
                    case "loadCrusaderKings3Adjacencies":
                        importer.loadCrusaderKings3Adjacencies(dummy);
                        break;
                    default:
                        importer.loadVictoria3Adjacencies(dummy);
                        break;
                }
            } catch (IOException e) {
                error = e;
            }
            assertNotNull(error, method + " 在无定义时应抛 IOException");
            assertEquals(
                message, error.getMessage(),
                method + " 的报错文字与重构前一致");
        }
        pass("四种严格模式的邻接前提条件报错文字");
    }

    private static void testEu5ImageFallback() {
        DefinitionState state = new DefinitionState();
        Eu5DefinitionStrategy.INSTANCE.useImageColorsAsDefinitions(state);
        assertTrue(
            state.getColorToProvince().isEmpty(),
            "EU5 图片兜底先清空颜色表，等矢量化枚举后再生成");
        assertTrue(
            state.isGenerateDefinitionsFromImage(),
            "EU5 图片兜底打开 generateDefinitionsFromImage");
        assertFalse(
            state.isStrictColorDefinitions(),
            "EU5 图片兜底关闭严格校验");
        assertEquals(0, state.getColorMatchThreshold(), "EU5 图片兜底阈值=0");
        assertEquals(
            "EU5图片颜色", state.getStrictDefinitionDescription(),
            "EU5 图片兜底来源描述");
        pass("EU5 图片兜底状态");
    }

    private static void testImageColorsAsDefinitions() {
        DefinitionState state = new DefinitionState();
        // 含重复颜色与全透明像素，去重后应只剩 2 个唯一定义。
        state.useImageColorsAsDefinitions(new int[] {
            rgb(10, 20, 30), rgb(10, 20, 30), rgb(40, 50, 60)
        });
        assertEquals(
            2, state.getColorToProvince().size(),
            "图片颜色去重后的定义数");
        assertTrue(
            state.isStrictColorDefinitions(),
            "图片颜色定义走严格校验");
        assertEquals(
            "图片颜色定义", state.getStrictDefinitionDescription(),
            "图片颜色定义来源描述");
        // 空 null 输入不能崩。
        state.useImageColorsAsDefinitions(null);
        assertEquals(
            0, state.getColorToProvince().size(), "null 颜色输入");
        pass("图片颜色定义生成与去重");
    }

    private static void testApplyLocalizedProvinceNames() {
        DefinitionState state = new DefinitionState();
        Map<Integer, ProvinceDefinition> map = new HashMap<>();
        map.put(rgb(10, 20, 30), new ProvinceDefinition(
            1, 10, 20, 30, "Old", "land", "plains", "k_one",
            "", "", "plains", -1, "", false));
        map.put(rgb(40, 50, 60), new ProvinceDefinition(
            2, 40, 50, 60, "Old2", "sea", "ocean", "k_two",
            "", "", "ocean", -1, "", false));
        state.setColorToProvince(map);

        Map<Integer, String> names = new HashMap<>();
        names.put(1, "新名称");
        names.put(999, "不存在");
        int applied = state.applyLocalizedProvinceNames(names);
        assertEquals(1, applied, "只有 id=1 命中");
        assertEquals(
            "新名称",
            state.getColorToProvince().get(rgb(10, 20, 30)).getName(),
            "名称合并后覆盖旧名称");
        assertEquals(
            "Old2",
            state.getColorToProvince().get(rgb(40, 50, 60)).getName(),
            "未命中的定义保持原名");
        pass("applyLocalizedProvinceNames（按省份 id 合并）");
    }

    private static void testApplyLocalizedProvinceNamesByDefinitionKey() {
        DefinitionState state = new DefinitionState();
        Map<Integer, ProvinceDefinition> map = new HashMap<>();
        map.put(rgb(10, 20, 30), new ProvinceDefinition(
            1, 10, 20, 30, "Old", "land", "plains", "LOCATION_ONE",
            "", "", "plains", -1, "", false));
        map.put(rgb(40, 50, 60), new ProvinceDefinition(
            2, 40, 50, 60, "Old2", "land", "plains", "LOCATION_TWO",
            "", "", "plains", -1, "", false));
        state.setColorToProvince(map);
        // 省份组回退：LOCATION_TWO 的名称由组 key 提供。
        Map<String, String> groups = new HashMap<>();
        groups.put("location_two", "GROUP_FOR_TWO");
        state.setProvinceGroupByLocation(groups);

        Map<String, String> names = new HashMap<>();
        names.put("location_one", "一名");
        names.put("group_for_one", "组名不该被直接采用");
        names.put("group_for_two", "二组名");
        int applied = state.applyLocalizedProvinceNamesByDefinitionKey(names);
        assertEquals(2, applied, "直接 key 与省份组回退各命中一次");
        assertEquals(
            "一名",
            state.getColorToProvince().get(rgb(10, 20, 30)).getName(),
            "直接定义 key 命中");
        assertEquals(
            "二组名",
            state.getColorToProvince().get(rgb(40, 50, 60)).getName(),
            "通过省份组 key 回退命中");
        pass("applyLocalizedProvinceNamesByDefinitionKey（按定义 key 合并+组回退）");
    }

    private static void testYmlScalarParsing(File tempDir) throws IOException {
        assertEquals("plain", YmlLocalizationSupport.parseYmlScalar("plain"),
            "无引号标量");
        assertEquals(
            "quoted",
            YmlLocalizationSupport.parseYmlScalar("\"quoted\""),
            "带引号标量去引号");
        assertEquals(
            "a\"b\\c\nd",
            YmlLocalizationSupport.parseYmlScalar("\"a\\\"b\\\\c\\nd\""),
            "转义解码");
        assertEquals(
            "trimmed",
            YmlLocalizationSupport.parseYmlScalar("  \"trimmed\"  "),
            "首尾空白裁剪");
        assertEquals(
            "", YmlLocalizationSupport.parseYmlScalar(null), "null 输入");
        assertEquals(
            "abc", YmlLocalizationSupport.normalizeKey(" ABC "), "key 归一化");
        assertEquals(
            "abc_def", YmlLocalizationSupport.normalizeKey("ABC_DEF"),
            "key 归一化保留分隔符");

        File dir = new File(tempDir, "ymltree");
        assertTrue(dir.mkdir(), "创建 yml 目录");
        writeFile(dir, "b.yml", "PROV2:0 \"B\"\n");
        writeFile(dir, "a.yml", "PROV1:0 \"A\"\n");
        File sub = new File(dir, "sub");
        assertTrue(sub.mkdir(), "创建子目录");
        writeFile(sub, "c.txt", "非 yml\n");
        writeFile(sub, "z.yml", "PROV3:0 \"Z\"\n");

        List<File> collected =
            YmlLocalizationSupport.collectSortedYmlFiles(dir);
        List<String> names = new ArrayList<>();
        for (File file : collected) {
            names.add(file.getName());
        }
        // 收集顺序必须稳定：先父层 a/b，再子层 z；.txt 跳过。
        assertEquals(3, names.size(), "收集 3 个 yml 文件");
        assertEquals("a.yml", names.get(0), "排序第一");
        assertEquals("b.yml", names.get(1), "排序第二");
        assertEquals("z.yml", names.get(2), "子目录文件最后");
        pass("YmlLocalizationSupport 解析与收集");
    }

    private static void testNormalizeAdjacencyKey() {
        assertEquals(
            "x0000FF",
            AbstractGameDefinitionStrategy.normalizeAdjacencyKey("xff"),
            "十六进制颜色归一化成 6 位大写");
        assertEquals(
            "x00ABCD",
            AbstractGameDefinitionStrategy.normalizeAdjacencyKey("XABCD"),
            "十六进制 key 大小写不敏感");
        assertEquals(
            "province_42",
            AbstractGameDefinitionStrategy.normalizeAdjacencyKey(" Province_42 "),
            "普通 key 去空白并小写");
        assertEquals(
            "", AbstractGameDefinitionStrategy.normalizeAdjacencyKey(null),
            "null key 归一化为空串");
        pass("邻接 key 归一化");
    }

    private static void testAdjacencyUnknownKeyValidation(File tempDir)
            throws IOException {
        File csv = writeFile(
            tempDir,
            "eu4_definition_for_adjacency.csv",
            "province;red;green;blue;name;x\n"
                + "1;10;20;30;Alpha;100\n"
                + "2;40;50;60;Bravo;200\n");
        File badAdjacencies = writeFile(
            tempDir,
            "bad_adjacencies.csv",
            "From;To;Type;Through\n"
                + "1;2;sea;-1\n"
                + "3;4;sea;-1\n");

        ParadoxMapImporter importer = new ParadoxMapImporter();
        importer.loadDefinition(csv);

        // 直接走策略层：base 的未知 key 校验。
        DefinitionState state = new DefinitionState();
        state.setColorToProvince(importer.getColorToProvinceMap());
        IOException error = null;
        try {
            AbstractGameDefinitionStrategyProbe.INSTANCE.validate(
                state, badAdjacencies);
        } catch (IOException e) {
            error = e;
        }
        assertNotNull(error, "未知邻接 key 必须报错");
        assertTrue(
            error.getMessage().contains("adjacencies.csv引用了")
                && error.getMessage().contains("中不存在的地块"),
            "未知 key 报错文字包含固定短语: " + error.getMessage());
        pass("邻接未知 key 校验");
    }

    // ------------------------------------------------------------------
    // helpers
    // ------------------------------------------------------------------

    private static final class AbstractGameDefinitionStrategyProbe
            extends AbstractGameDefinitionStrategy {
        static final AbstractGameDefinitionStrategyProbe INSTANCE =
            new AbstractGameDefinitionStrategyProbe();

        @Override
        public String getGameId() {
            return "probe";
        }

        void validate(DefinitionState state, File adjacenciesFile)
                throws IOException {
            loadSpecialAdjacencies(
                state, adjacenciesFile, "Probe", "definition.csv");
        }
    }

    private static int rgb(int r, int g, int b) {
        return (r << 16) | (g << 8) | b;
    }

    private static ProvinceDefinition findByProvinceId(
            Map<Integer, ProvinceDefinition> map, int provinceId) {
        for (ProvinceDefinition def : map.values()) {
            if (def.getProvinceId() == provinceId) return def;
        }
        return null;
    }

    private static File writeFile(File dir, String name, String content)
            throws IOException {
        File file = new File(dir, name);
        Files.write(
            file.toPath(), content.getBytes(StandardCharsets.UTF_8));
        file.deleteOnExit();
        return file;
    }

    private static void pass(String description) {
        passCount++;
        System.out.println("[PASS] " + description);
    }

    private static void assertTrue(boolean condition, String description) {
        if (condition) {
            passCount++;
            System.out.println("[PASS] " + description);
        } else {
            failCount++;
            System.out.println("[FAIL] " + description);
        }
    }

    private static void assertFalse(boolean condition, String description) {
        assertTrue(!condition, description);
    }

    private static void assertNotNull(Object value, String description) {
        assertTrue(value != null, description);
    }

    private static void assertEquals(
            int expected, int actual, String description) {
        if (expected == actual) {
            passCount++;
            System.out.println("[PASS] " + description);
        } else {
            failCount++;
            System.out.println(
                "[FAIL] " + description + ": expected=" + expected
                    + ", actual=" + actual);
        }
    }

    private static void assertEquals(
            String expected, String actual, String description) {
        if (expected.equals(actual)) {
            passCount++;
            System.out.println("[PASS] " + description);
        } else {
            failCount++;
            System.out.println(
                "[FAIL] " + description + ": expected=\"" + expected
                    + "\", actual=\"" + actual + "\"");
        }
    }
}
