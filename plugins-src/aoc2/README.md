# 插件：Age of History 2（AoH2 / AoH2 Definitive Edition）地块格式

本插件为「地块转换器」（APG）新增 **Age of History 2（AoH2 / AoC2）以及
Age of History 2: Definitive Edition（AoH2DE）** 的地图地块格式，实现新版
`MapFormat` 接口，**可读可写**，自动参与「任意格式互转」：既能把 AoH2/AoH2DE
地图导入为地块，也能把任意来源的地块导出成 **AoH2DE 可直接加载、开局游玩** 的
地图目录。

> **2026-12-25 修复**：旧版导出的是老 AoH2 格式（文本剧本、旧名称文件、
> 多档比例遮罩），在 AoH2DE 中会因剧本无法反序列化、缺少
> `DefinedScales.json` / `ProvinceNamePoints.json` / `overlays` 等文件而无法
> 加载或开局。本版已按 AoH2DE 自带 `Earth` 地图逐文件对齐（见第 2 节）。

## 1. 功能

本插件在同一个 jar 里声明了**两套 service**，覆盖两种数据形态：

### 1.1 `MapFormat`（新版，可读可写，参与任意格式互转）

入口 `工具(T) → 地块格式转换(F)...` 与 `文件(F) → 导出为其他格式...`，
处理**矢量**地块数据。

**读取**（导入：AoH2/AoH2DE 地图 → 地块）

从地图目录导入，**自动识别两种等价布局**：

- **游戏内地图**（AoH2 / AoH2DE 均适用，推荐）：
  - `data/provinces/<id>` —— Java 序列化的 `Province_GameData2`：
    顶点折线、陆/海邻居、港口等级（陆海与沿海类型）、地形与大陆；
  - `province_names/names` —— **两种格式都接受**：
    - AoH2DE：行号 = 省份 id，行内容 = 纯名称（如 Earth 地图）；
    - 旧版 AoH2：`PROV <id> <名称>` 每行一条；
  - AoH2DE 的陆地省份名称若在名称文件里为空，会自动回退到 `cities/cities*.json`
    中落在该省多边形内的城市名（Earth 的陆地省名就存放在城市表里）。
- **地图编辑器导出**（旧格式，仍支持）：
  - `MAP_POINTS.txt`（或 `editor_data/Provinces/mapAoC2_v2.txt`）——
    每省份两行（逗号分隔的 X 坐标行 / Y 坐标行）；
  - 可选的 `definition.csv`（`id;r;g;b;type;isCoastal;terrain;continent`）。

还原内容：矢量边界、孔洞与飞地（桥接环自动拆分）、陆海（含湖泊）、沿海标记、
地形、大陆编号、邻居与省份名称。用 Earth 全图（4269 个省份）实测，读取约 1.9s。

**写入**（导出：地块 → AoH2DE 游戏内地图目录）

输出结构与 AoH2DE 自带的 `Earth` 地图逐文件对齐，复制进 `game/maps/<地图名>/`
即可被游戏识别：

```
输出目录/
├── config.json                       地图注册信息（含 AoH2DE 新增字段）
├── config_Mobile.json                移动端配置（与 config.json 一致）
├── ico.png                           地图缩略图
├── backgrounds/<地图名>_L.png / _R.png 背景图（部署时复制到 map/backgrounds/）
├── army_boxes/                       军队框（空）
├── cities/
│   ├── cities.json                   城市（每个陆地省份一个，名称 = 省份名）
│   ├── cities_1..4.json              扩展城市集（空）
│   └── mountains.json                山脉（空）
├── civs_template/                    文明历史模板（空，原版部分文明也没有）
├── data/
│   ├── DefinedScales.json            AoH2DE 比例等级定义（与 Earth 相同）
│   ├── Lines_Sea.txt                 海上航线（空）
│   ├── ProvinceNamePoints.json       省份名称标注点（pid/fX/fY/fX2/fY2/cx/cy）
│   ├── provinces/<id>                序列化 Province_GameData2（省份矢量数据）
│   ├── scales/provinces/
│   │   ├── Age_of_Civilizations      只登记实际写出的 MapScale（如 "7;"）
│   │   └── <MapScale>/<id>           zlib 遮罩（0xFFFE=省份，0x0000=外部）
│   ├── regions                       省份按位置网格分组（同时回填 iRegionID）
│   ├── predefined_borders/           （空）
│   └── wasteland_maps/               荒地地图（默认空地图 + 非空清单）
├── formable_civs/
│   ├── Age_of_Civilizations          "ind;"（非空，避免空清单崩溃）
│   └── ind                           合法可成立文明条目（全部陆地 + 当前文明宣称）
├── overlays/low|high/*_mask.png      5 张地形叠加遮罩（全透明，尺寸与地图一致）
├── province_names/names              行号 = 省份 id，行内容 = 名称（CRLF）
├── provinces/                        省份照片（空）
├── scenarios/
│   ├── Age_of_Civilizations          "main;"
│   └── main/
│       ├── main                      Scenario_GameData（文明/首都/科技…）
│       ├── main_PD                   省份归属（0=无主，1..N=文明）
│       ├── main_C                    省份核心
│       ├── main_D                    外交（空）
│       ├── main_A                    开局军队（空）
│       ├── main_W                    荒地（空）
│       ├── main_O                    被占领省份（空）
│       ├── main_HRE                  神圣罗马帝国（空）
│       ├── main_INFO.json            剧本元信息（UTF-8 无 BOM）
│       ├── preview.png / previewSpecial.png 剧本预览图
│       └── events/main_E             事件（空）
├── suggested_owners/                 （空）
└── wonders/wonders.json + images/    奇观（空）
```

**剧本可直接开局**：导出会自动把全部陆地省份按横向位置切成最多 8 份，生成
8 个原版文明（标签 `ger / fra / rus / ita / pol / tur / por / spa`），每个文明
选面积最大的省份作首都，并写入 `main_PD` 归属（1..N）与 `main_C` 核心。
海洋/湖泊省份归属为 0（无主），不会出现「没有可选文明」的情况。

### 1.2 `ConversionMode`（旧版，只读导入）

入口欢迎页「地图转换」菜单，处理**位图**色块图（H2AMap 的输入形态）：

- 一张「每个省份一种纯色」的省份色块图（`provinces.png` / `provinces.bmp` / `.jpg`）；
- `definition.csv`（列序与 HOI4 完全相同，放在色块图同目录会自动识别）。

> **为什么必须同时声明 `ConversionMode`**：插件扫描器对任何未声明
> `ConversionMode` 的 jar 都会产生诊断并计入启动期「插件加载警告」弹窗。

## 2. AoH2DE 格式要点（已与 Earth 原版逐字节核对）

| 文件 | 要点 |
|---|---|
| `data/provinces/<id>` | `ObjectOutputStream` 直接序列化 `Province_GameData2`（SUID=0，字段顺序与 Earth 完全一致）；**海洋/湖泊的 `sTerrainTAG` 是空串 `""` 而非 null** |
| `data/scales/provinces/<L>/<id>` | 载荷 = 大端 int 宽、高、int 2（`AOH2DE_SHORT`）+ 每像素大端 short（0xFFFE 省份 / 0x0000 外部），整段 zlib；**只写 `MapScale` 一档**（Earth 只有 7/） |
| `config.json` | 必含 `MapScaleExtra: 1.0`、`ProvinceBorderNew: true`、`ProvinceNames: true`、`Scenario: "main"`；同时写 `config_Mobile.json` |
| `data/DefinedScales.json` | 原样复制 Earth 的 `definedScales` 列表与 `definedScale_Default: 15`；`MapScale` 取 `round(max(宽,高)/600)` 并限制在 1..10（Earth 4435×2601 → 7） |
| `scenarios/<name>/<name>` | **Java 序列化** `Scenario_GameData`（20 个字段，字段类型/顺序与 Earth 一致），不再是旧版纯文本 |
| `scenarios/<name>/<name>_PD` | `Scenario_GameData_Province2.lProvinceOwners`，长度 = 省份槽位数，**0=无主/海洋/荒地，1..N=文明序号**（1 基） |
| 其他剧本文件 | `_C`（核心）、`_D`（外交）、`_A`（军队）、`_W`（荒地）、`_O`（占领）、`_HRE`（神罗）、`events/<name>_E`，全部按原版类结构序列化 |
| `province_names/names` | **行号 = 省份 id，行内容 = 名称**（不再是 `PROV id name`）；陆地省名也可由 `cities` 表提供 |
| `cities/cities*.json` | 每个陆地省份一个城市，名称=省份名，坐标=省份中心 |
| `data/ProvinceNamePoints.json` | `[{pid,fX,fY,fX2,fY2,cx,cy},…]`，供省份名/标签定位 |
| `overlays/low\|high/*_mask.png` | `desert_mask / farm_mask / forest_mask / mountains_mask / plains_mask` 共 10 张，high = 世界尺寸，low = 半尺寸；本插件写全透明 RGBA 流式 PNG（不占内存） |
| `data/wasteland_maps` | 非空清单 + 一个合法 `WastelandMap_GameData`（避免空清单被切成空文件名） |
| 文本/JSON | 全部 **UTF-8 无 BOM**（LibGDX `JsonReader` 不认 BOM） |

## 3. 编译打包

在主 jar 已构建后执行：

```bat
build-plugins.bat aoc2
```

生成 `APG/plugins/aoc2.jar`。启动主程序会自动发现；也可用「插件管理」安装。

## 4. 测试

自测不依赖 JUnit，可直接运行（完整 JDK 11+ 与主 jar）：

```bat
javac -encoding UTF-8 --release 11 ^
  -cp "APG\automated-plot-generator-1.5.5.jar" ^
  -d build src\main\java\plotgenerator\plugin\aoc2\*.java ^
      src\main\java\age\of\civilizations2\jakowski\lukasz\*.java ^
      src\test\java\plotgenerator\plugin\aoc2\*.java

java -Djava.awt.headless=true -Xmx1400m ^
  -cp "build;APG\automated-plot-generator-1.5.5.jar" ^
  plotgenerator.plugin.aoc2.AoC2RoundTripTest
```

覆盖：旧版编辑器格式读入（孔洞/桥接/definition/色块图）、游戏内目录导出→
再导入闭环、AoH2DE 名称格式（行号=id）与城市名回退、湖泊、退化省份、目录布局
识别；写侧核对 AoH2DE 目录结构、`config.json` 新字段、单档比例遮罩、
`DefinedScales.json`、`ProvinceNamePoints.json`、`overlays` 10 张 PNG、
`wasteland_maps`、`formable_civs`、序列化剧本（`Scenario_GameData` + 1..8 个
文明 + 首都 + 归属 0/1..N）、`MapScale` 公式与超限拦截。

回归结果（2026-12-25）：

- `AoC2RoundTripTest`：ALL TESTS PASSED（`-Djava.awt.headless=true -Xmx1400m`）；
- Earth 全图（4269 省）读取 1.9s，读取→再导出 17.6s / 47MB / 8583 文件，
  8 个文明 3988 个陆地省份全部有归属。

## 5. 目录结构

```
plugins-src/aoc2/
├── src/main/java/plotgenerator/plugin/aoc2/
│   ├── AoC2MapFormat.java          MapFormat 入口（矢量格式，读+写）
│   ├── AoC2MapMode.java            ConversionMode 入口（位图色块图导入）
│   ├── AoC2MapWriter.java          AoH2DE 游戏内地图目录写出
│   ├── AoC2ScenarioWriter.java     AoH2DE 序列化剧本写出（Scenario_GameData 等）
│   ├── AoC2IngameReader.java       游戏内地图目录读取（兼容 AoH2DE 名称/城市表）
│   ├── AoC2MapReader.java          编辑器格式解析（MAP_POINTS.txt / definition.csv）
│   ├── Aoc2ScaleMaskWriter.java    比例遮罩写出（zlib + 0xFFFE）
│   ├── Aoc2PngWriter.java          全透明 PNG 流式写出（overlays）
│   └── AoC2Geometry.java           环几何工具（有向面积、朝向归一化、桥接拆分）
├── src/main/java/age/of/civilizations2/jakowski/lukasz/
│   ├── Province_GameData2.java            data/provinces/<id>
│   ├── Province_Border_GameData.java      省份共享边界
│   ├── Province_Info_GameData3.java       省份附加信息
│   ├── Scenario_GameData.java             剧本主数据（+ Technology）
│   ├── Scenario_GameData_Province2.java   省份归属（main_PD）
│   ├── Scenario_GameData_Diplomacy2.java  外交（main_D）
│   ├── Scenario_GameData_Armies.java      军队（main_A）
│   ├── Scenario_WastelandProvinces_GameData.java 荒地（main_W）
│   ├── Province_GameData_Occupied.java    占领（main_O）
│   ├── Province_Cores_*.java              核心（main_C）
│   ├── HolyRomanEmpire_GameData.java      神罗（main_HRE）
│   ├── Events_GameData.java               事件（events/<name>_E）
│   ├── WastelandMap_GameData.java         荒地地图（data/wasteland_maps）
│   └── FormableCivs_GameData.java         可成立文明（formable_civs）
├── src/main/resources/META-INF/services/
│   ├── plotgenerator.plugin.MapFormat
│   └── plotgenerator.plugin.ConversionMode
├── src/test/java/plotgenerator/plugin/aoc2/AoC2RoundTripTest.java
└── README.md
```

> 游戏数据类放在 `age.of.civilizations2.jakowski.lukasz` 包里是刻意的：
> 主 jar 里不存在同名类，插件 classloader（parent-first）会从插件 jar 加载，
> 序列化/反序列化都使用插件 classloader，不会与主程序冲突。

## 6. 约定与说明

- **坐标系**：与游戏一致，图像像素，左上角原点，X 向右 / Y 向下；
  外环顺时针、孔洞逆时针。导出时负坐标整体平移为非负。
- **省份顶点是 `short`**：单张地图最大边长 ≤ 32767 像素，否则明确拒绝。
- **省份 ID**：导出保留地块原始 ID，需 0 基连续；引用不存在省份的邻接会被丢弃。
- **MapScale**：`round(max(宽,高)/600)` 限制在 1..10，且只写该档遮罩并登记在
  `data/scales/provinces/Age_of_Civilizations`，避免游戏按 config 的 MapScale
  找不到遮罩目录闪退。
- **大陆编号**：限制在 `Earth6` 的 0..6。
- **城市包名**固定 `Earth`；`BackgroundName` 取地图名，背景图写到导出目录的
  `backgrounds/`，部署时需复制到游戏全局 `map/backgrounds/`。
- **孔洞 / 飞地**：按游戏约定桥接进一条折线，读取侧对称拆分。
- **剧本文明**：自动生成 1..8 个原版文明；如地图没有陆地省份，则生成 0 文明
  的空剧本（无法开局，属无效地图）。
