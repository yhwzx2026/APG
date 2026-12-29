package plotgenerator.plugin.aoc2;

import java.awt.Color;
import java.awt.Graphics2D;
import java.awt.RenderingHints;
import java.awt.geom.Point2D;
import java.awt.image.BufferedImage;
import java.io.BufferedOutputStream;
import java.io.BufferedWriter;
import java.io.File;
import java.io.FileOutputStream;
import java.io.IOException;
import java.io.ObjectOutputStream;
import java.io.OutputStreamWriter;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.List;

import javax.imageio.ImageIO;

import age.of.civilizations2.jakowski.lukasz.Events_GameData;
import age.of.civilizations2.jakowski.lukasz.HolyRomanEmpire_GameData;
import age.of.civilizations2.jakowski.lukasz.Province_Cores_Civs_GameData;
import age.of.civilizations2.jakowski.lukasz.Province_Cores_GameData;
import age.of.civilizations2.jakowski.lukasz.Province_Cores_Provinces_GameData;
import age.of.civilizations2.jakowski.lukasz.Province_GameData_Occupied;
import age.of.civilizations2.jakowski.lukasz.Scenario_GameData;
import age.of.civilizations2.jakowski.lukasz.Scenario_GameData_Armies;
import age.of.civilizations2.jakowski.lukasz.Scenario_GameData_Diplomacy2;
import age.of.civilizations2.jakowski.lukasz.Scenario_GameData_Province2;
import age.of.civilizations2.jakowski.lukasz.Scenario_GameData_Technology;
import age.of.civilizations2.jakowski.lukasz.Scenario_WastelandProvinces_GameData;
import plotgenerator.plugin.ProgressSink;

/**
 * 写出 AoH2 Definitive Edition 可加载、可游玩的剧本（{@code scenarios/main/}）。
 *
 * <p>AoH2DE 的剧本不再是旧版 AoH2 的纯文本，而是一组 Java 序列化对象：
 * <ul>
 *   <li>{@code main} —— {@link Scenario_GameData}：文明标签 / 首都 / 幸福度 /
 *       初始资金 / 科技 / 科技分布；</li>
 *   <li>{@code main_PD} —— {@link Scenario_GameData_Province2}：每个省份的归属
 *       （<b>0 = 无主/海洋/荒地，1..N = 文明序号</b>，与游戏原版一致）；</li>
 *   <li>{@code main_C} —— {@link Province_Cores_GameData}：省份核心；</li>
 *   <li>{@code main_D} —— {@link Scenario_GameData_Diplomacy2}：外交（全空）；</li>
 *   <li>{@code main_A} —— {@link Scenario_GameData_Armies}：开局军队（空）；</li>
 *   <li>{@code main_W} —— {@link Scenario_WastelandProvinces_GameData}：荒地（空）；</li>
 *   <li>{@code main_O} —— {@link Province_GameData_Occupied}：被占领省份（空）；</li>
 *   <li>{@code main_HRE} —— {@link HolyRomanEmpire_GameData}：神圣罗马帝国（空）；</li>
 *   <li>{@code events/main_E} —— {@link Events_GameData}：事件（空）；</li>
 *   <li>{@code main_INFO.json} —— 剧本元信息（UTF-8 无 BOM，LibGDX Json 可读）。</li>
 * </ul>
 *
 * <p><b>为什么必须生成可用剧本</b>：旧版插件只写了一个文本占位剧本，AoH2DE
 * 按 {@code ObjectInputStream} 读取 {@code scenarios/<name>/<name>} 时会直接
 * 抛异常闪退；即便读进主菜单，没有文明/首都/归属也无法选择国家开始游戏。</p>
 *
 * <p>这里把全部陆地省份按横向位置尽量均匀地分给最多 8 个文明（标签取自
 * 游戏原版就存在的文明：ger / fra / rus / ita / pol / tur / por / spa），
 * 每个文明选面积最大的省份作首都并写入归属与核心。这样地图导出后无需再进
 * 编辑器就能直接开局。</p>
 */
final class AoC2ScenarioWriter {

    static final String SCENARIO_NAME = "main";

    /** 原版 AoH2 / AoH2DE 内置文明标签（均存在于游戏自带剧本中）。 */
    private static final String[] CIV_TAGS = {
            "ger", "fra", "rus", "ita", "pol", "tur", "por", "spa"
    };

    static final int MAX_CIVS = 8;

    /** 返回前 count 个文明标签（与剧本实际写入的标签一致）。 */
    static List<String> civTags(int count) {
        List<String> tags = new ArrayList<>();
        for (int i = 0; i < count; i++) {
            tags.add(CIV_TAGS[i % CIV_TAGS.length]);
        }
        return tags;
    }

    private final ProgressSink progress;

    AoC2ScenarioWriter(ProgressSink progress) {
        this.progress = progress;
    }

    void write(File outputDir, List<AoC2MapWriter.ExportProvince> provinces,
               String mapName, int imageWidth, int imageHeight) throws IOException {
        setStatus("[AoC2] 正在生成可玩剧本 …");
        File scenarioDir = new File(outputDir, "scenarios/" + SCENARIO_NAME);
        if (!scenarioDir.exists() && !scenarioDir.mkdirs()) {
            throw new IOException("无法创建剧本目录: " + scenarioDir.getAbsolutePath());
        }
        File eventsDir = new File(scenarioDir, "events");
        if (!eventsDir.exists() && !eventsDir.mkdirs()) {
            throw new IOException("无法创建事件目录: " + eventsDir.getAbsolutePath());
        }

        int maxId = 0;
        for (AoC2MapWriter.ExportProvince province : provinces) {
            maxId = Math.max(maxId, province.id);
        }
        int slots = maxId + 1;

        // 陆地省份按中心 X 排序后切成若干块，每块一个文明
        List<AoC2MapWriter.ExportProvince> land = new ArrayList<>();
        for (AoC2MapWriter.ExportProvince province : provinces) {
            if (!province.isWater()) {
                land.add(province);
            }
        }
        land.sort(Comparator.comparingDouble((AoC2MapWriter.ExportProvince p) -> {
            Point2D.Double center = p.plot.getCenter();
            return center == null ? p.id : center.x;
        }).thenComparingInt(p -> p.id));

        int civCount = Math.min(MAX_CIVS, land.size());
        int[] owners = new int[slots]; // 0 = 无主 / 海洋
        List<String> tags = new ArrayList<>();
        List<Integer> capitals = new ArrayList<>();
        List<List<Scenario_GameData_Technology>> techByContinent = new ArrayList<>();
        List<Float> techLevels = new ArrayList<>();
        List<Integer> happiness = new ArrayList<>();
        List<Integer> startingMoney = new ArrayList<>();

        for (int civ = 0; civ < civCount; civ++) {
            int from = (int) ((long) land.size() * civ / civCount);
            int to = (int) ((long) land.size() * (civ + 1) / civCount);
            if (to <= from) {
                to = Math.min(land.size(), from + 1);
            }
            AoC2MapWriter.ExportProvince capital = null;
            for (int i = from; i < to; i++) {
                AoC2MapWriter.ExportProvince province = land.get(i);
                owners[province.id] = civ + 1;
                if (capital == null || province.plot.getArea() > capital.plot.getArea()) {
                    capital = province;
                }
            }
            if (capital == null) {
                capital = land.get(Math.min(from, land.size() - 1));
            }
            tags.add(CIV_TAGS[civ % CIV_TAGS.length]);
            capitals.add(Integer.valueOf(capital.id));
            happiness.add(Integer.valueOf(75));
            startingMoney.add(Integer.valueOf(-999999));
            techLevels.add(Float.valueOf(0.42f));
            List<Scenario_GameData_Technology> list = new ArrayList<>();
            Scenario_GameData_Technology tech = new Scenario_GameData_Technology();
            tech.iContinentID = capital.continentId;
            tech.iPercentage = 100;
            list.add(tech);
            techByContinent.add(list);
        }

        // ---- main：剧本主数据 ----
        Scenario_GameData data = new Scenario_GameData();
        data.COLONIZATION = false;
        data.COLONIZATION_TECH_LEVEL = 1.0f;
        data.ENABLE_COLONIZATION_NEUTRAL_PROVINCES = true;
        data.iDiseasesDeathRate_Modifier = 0.0f;
        data.iEconomyGrowthRate_Modifier = 0.0f;
        data.iNeutralArmy = 1000;
        data.iPopulationGrowthRate_Modifier = 0.0f;
        data.iStartingArmyInCapitals = 225;
        data.iStartingEconomy = 12000;
        data.iStartingMoney = 3250;
        data.iStartingPopulation = 40000;
        data.isPartOfCampaign = false;
        data.ACTIVE_PALLET_OF_COLORS_TAG = null;
        data.lCampaingCivsIDs = new ArrayList<Integer>();
        data.lCivsCapitals = new ArrayList<Integer>(capitals);
        data.lCivsTags = new ArrayList<String>(tags);
        data.lHappiness = new ArrayList<Integer>(happiness);
        data.lStartingMoney = new ArrayList<Integer>(startingMoney);
        data.lTechnologyByContinents = new ArrayList<List<Scenario_GameData_Technology>>(
                techByContinent);
        data.lTechnologyLevels = new ArrayList<Float>(techLevels);
        writeObject(new File(scenarioDir, SCENARIO_NAME), data);

        // ---- main_PD：省份归属（0 = 无主，1..N = 文明）----
        Scenario_GameData_Province2 provinceOwners = new Scenario_GameData_Province2();
        List<Integer> ownerList = new ArrayList<>(slots);
        for (int i = 0; i < slots; i++) {
            ownerList.add(Integer.valueOf(owners[i]));
        }
        provinceOwners.lProvinceOwners = ownerList;
        writeObject(new File(scenarioDir, SCENARIO_NAME + "_PD"), provinceOwners);

        // ---- main_C：核心 ----
        Province_Cores_GameData cores = new Province_Cores_GameData();
        List<Province_Cores_Provinces_GameData> coreList = new ArrayList<>();
        for (AoC2MapWriter.ExportProvince province : provinces) {
            int owner = province.id < owners.length ? owners[province.id] : 0;
            if (owner <= 0) {
                continue;
            }
            Province_Cores_Provinces_GameData core = new Province_Cores_Provinces_GameData();
            core.iProvinceID = province.id;
            List<Province_Cores_Civs_GameData> civs = new ArrayList<>();
            Province_Cores_Civs_GameData civCore = new Province_Cores_Civs_GameData();
            civCore.fPercPop = 1.0f;
            civCore.iCivID = owner;
            civs.add(civCore);
            core.lCores = civs;
            coreList.add(core);
        }
        cores.lProvinces = coreList;
        writeObject(new File(scenarioDir, SCENARIO_NAME + "_C"), cores);

        // ---- main_D：外交（空）----
        Scenario_GameData_Diplomacy2 diplomacy = new Scenario_GameData_Diplomacy2();
        diplomacy.lAlliances = new ArrayList<Object>();
        diplomacy.lDefensivePacts = new ArrayList<Object>();
        diplomacy.lGuarantee = new ArrayList<Object>();
        diplomacy.lMilitaryAccess = new ArrayList<Object>();
        diplomacy.lPacts = new ArrayList<Object>();
        diplomacy.lRelations = new ArrayList<Object>();
        diplomacy.lTruces = new ArrayList<Object>();
        diplomacy.lVassals = new ArrayList<Object>();
        writeObject(new File(scenarioDir, SCENARIO_NAME + "_D"), diplomacy);

        // ---- main_A：开局军队（空）----
        Scenario_GameData_Armies armies = new Scenario_GameData_Armies();
        armies.lArmies = new ArrayList<Object>();
        writeObject(new File(scenarioDir, SCENARIO_NAME + "_A"), armies);

        // ---- main_W：荒地（空：全部陆地都已分给文明）----
        Scenario_WastelandProvinces_GameData wasteland =
                new Scenario_WastelandProvinces_GameData();
        wasteland.lWastelandProvincesIDs = new ArrayList<Integer>();
        writeObject(new File(scenarioDir, SCENARIO_NAME + "_W"), wasteland);

        // ---- main_O：被占领省份（空）----
        Province_GameData_Occupied occupied = new Province_GameData_Occupied();
        occupied.civID = new ArrayList<Object>();
        occupied.provinceID = new ArrayList<Object>();
        writeObject(new File(scenarioDir, SCENARIO_NAME + "_O"), occupied);

        // ---- main_HRE：神圣罗马帝国（空）----
        HolyRomanEmpire_GameData hre = new HolyRomanEmpire_GameData();
        hre.iElectorsSize = 0;
        hre.iEmperorAuthority = 0;
        hre.iEmperorID = -1;
        hre.iNextElectionsIn = 0;
        hre.iPrincesSize = 0;
        hre.iProvincesSize = 0;
        hre.lElectors = new ArrayList<Object>();
        hre.lPrinces = new ArrayList<Object>();
        hre.lProvinces = new ArrayList<Object>();
        hre.lVotesFor = new ArrayList<Object>();
        writeObject(new File(scenarioDir, SCENARIO_NAME + "_HRE"), hre);

        // ---- events/main_E：事件（空）----
        Events_GameData events = new Events_GameData();
        events.iEventsSize = 0;
        events.lEvents = new ArrayList<Object>();
        writeObject(new File(eventsDir, SCENARIO_NAME + "_E"), events);

        // ---- 元信息 / 列表 / 预览图 ----
        writeText(new File(scenarioDir, SCENARIO_NAME + "_INFO.json"),
                buildScenarioInfo(mapName, civCount));
        writeText(new File(outputDir, "scenarios/Age_of_Civilizations"),
                SCENARIO_NAME + ";");
        writePreview(new File(scenarioDir, "preview.png"), provinces,
                imageWidth, imageHeight, true);
        writePreview(new File(scenarioDir, "previewSpecial.png"), provinces,
                imageWidth, imageHeight, false);

        setStatus("[AoC2] 剧本已生成：" + civCount + " 个文明，"
                + land.size() + " 个陆地省份有归属");
    }

    private static String buildScenarioInfo(String mapName, int civCount) {
        StringBuilder sb = new StringBuilder();
        sb.append("{").append("\r\n")
                .append("\"Age_of_Civilizations\": \"Data\",").append("\r\n")
                .append("\"Data_Scenario_Info\": [").append("\r\n")
                .append("\t{").append("\r\n")
                .append("\t\t\"Name\": \"").append(escapeJson(SCENARIO_NAME)).append("\",")
                .append("\r\n")
                .append("\t\t\"Author\": \"PlotGenerator\",").append("\r\n")
                .append("\t\t\"Wiki\": \"Age of History 2: Definitive Edition\",")
                .append("\r\n")
                .append("\t\t\"Civs\": ").append(civCount).append(',').append("\r\n")
                .append("\t\t\"Age\": 1,").append("\r\n")
                .append("\t\t\"Year\": 1440,").append("\r\n")
                .append("\t\t\"Month\": 1,").append("\r\n")
                .append("\t\t\"Day\": 1").append("\r\n")
                .append("\t}").append("\r\n")
                .append("]").append("\r\n")
                .append("}");
        return sb.toString();
    }

    private void writePreview(File file, List<AoC2MapWriter.ExportProvince> provinces,
                              int imageWidth, int imageHeight, boolean transparent)
            throws IOException {
        int width = 327;
        int height = 194;
        BufferedImage image = new BufferedImage(width, height,
                transparent ? BufferedImage.TYPE_INT_ARGB : BufferedImage.TYPE_INT_RGB);
        Graphics2D graphics = image.createGraphics();
        try {
            if (!transparent) {
                graphics.setColor(new Color(18, 42, 66));
                graphics.fillRect(0, 0, width, height);
            }
            graphics.setRenderingHint(RenderingHints.KEY_ANTIALIASING,
                    RenderingHints.VALUE_ANTIALIAS_ON);
            double scaleX = (double) width / Math.max(1, imageWidth);
            double scaleY = (double) height / Math.max(1, imageHeight);
            for (AoC2MapWriter.ExportProvince province : provinces) {
                graphics.setColor(province.isWater()
                        ? new Color(38, 82, 124)
                        : new Color(province.plot.getColorRGB() & 0x00FFFFFF));
                java.awt.Polygon polygon = new java.awt.Polygon();
                for (int i = 0; i < province.xs.length; i++) {
                    polygon.addPoint((int) Math.round(province.xs[i] * scaleX),
                            (int) Math.round(province.ys[i] * scaleY));
                }
                graphics.fill(polygon);
            }
        } finally {
            graphics.dispose();
        }
        if (!ImageIO.write(image, "png", file)) {
            throw new IOException("无法写出 " + file.getAbsolutePath());
        }
        image.flush();
    }

    private static void writeObject(File file, Object value) throws IOException {
        File parent = file.getParentFile();
        if (parent != null && !parent.exists() && !parent.mkdirs()) {
            throw new IOException("无法创建目录: " + parent.getAbsolutePath());
        }
        try (ObjectOutputStream out = new ObjectOutputStream(
                new BufferedOutputStream(new FileOutputStream(file)))) {
            out.writeObject(value);
        }
    }

    private static void writeText(File file, String text) throws IOException {
        File parent = file.getParentFile();
        if (parent != null && !parent.exists() && !parent.mkdirs()) {
            throw new IOException("无法创建目录: " + parent.getAbsolutePath());
        }
        try (BufferedWriter writer = new BufferedWriter(new OutputStreamWriter(
                new FileOutputStream(file), StandardCharsets.UTF_8))) {
            writer.write(text);
        }
    }

    private static String escapeJson(String value) {
        if (value == null) {
            return "";
        }
        StringBuilder sb = new StringBuilder(value.length());
        for (int i = 0; i < value.length(); i++) {
            char c = value.charAt(i);
            switch (c) {
                case '"':
                    sb.append("\\\"");
                    break;
                case '\\':
                    sb.append("\\\\");
                    break;
                case '\n':
                    sb.append("\\n");
                    break;
                case '\r':
                    sb.append("\\r");
                    break;
                case '\t':
                    sb.append("\\t");
                    break;
                default:
                    if (c < 0x20) {
                        sb.append(String.format("\\u%04x", Integer.valueOf(c)));
                    } else {
                        sb.append(c);
                    }
            }
        }
        return sb.toString();
    }

    private void setStatus(String message) {
        if (progress != null) {
            progress.setStatus(message);
        }
    }
}
