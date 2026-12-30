# 代码变更记录

## 2026-12-30: HOI4 地块转换新增「保持原地块 ID（数字部分）一致」选项

**需求**：在 APG 的「HOI4地块转换」模式下，由用户决定转换后的地块 ID 是否与
转换前一致（只比较数字部分），而不是一律从 0 连续重排。

**实现**：
- `ConversionMode.supportsPreserveProvinceIds()`（默认 `false`）：模式声明是否
  支持该选项；`Hoi4Mode` 返回 `true`，并在转换完成摘要中报告保留/重分配数量。
- `MainFrame`：HOI4 模式转换设置对话框新增复选框「保持原地块ID（数字部分）与转换前一致」，
  默认不勾选（保持原有 0..N-1 连续编号），支持该选项时补充说明文字并将对话框高度从 430
  调整为 470；勾选后经 `ConversionContext.setPreserveProvinceIds(true)` 传给
  `ParadoxMapImporter`。
- `ParadoxMapImporter` 新增 `setPreserveProvinceIds`、`isPreserveProvinceIds`、
  `getPreservedIdCount`、`getReallocatedIdCount` 及 `assignPreservedIds` /
  `allocatePlotId`：开启时地块 ID 直接取 `ProvinceDefinition.getProvinceId()`
  （`definition.csv` 的数字省份编号）；同一省份被拆成多块（带洞拆分 / 同色不连通）时
  面积最大的一块保留原编号，其余从「所有保留编号的最大值 + 1」顺延分配（正整数耗尽时
  极端回退到 0）；定义缺失或编号为负同样顺延，保证 ID 唯一且不占用尚未处理省份的原编号，
  并输出保留/重分配统计日志。
- `FormatConversionDialog`：通用「工具 → 地块格式转换」对话框在源格式支持时启用同一复选框，
  切换到不支持的源格式时自动禁用并取消勾选：`MapFormat.supportsPreserveProvinceIds()`
  默认 `false`，`ConversionModeFormat` / `ParadoxMapFormat` 委托给模式；
  `ConversionModeFormat` 创建导入器时传递该标志。
- `PlotManager`：`addPlot` 通过 `advanceIdGenerator` 推进 ID 生成器（保护负值与
  `Integer.MAX_VALUE`）、`createPlot` 跳过已占用 ID，避免稀疏/保持原编号导入后新建地块覆盖已有地块。
- `BUILD.md`：移除 `src/` 目录说明中写死的「137 个类」计数。

**验证**：
- 合成 HoI4 地图（id 7/10/25，含同色不连通与带洞拆分）：未勾选时 ID 为 0..6；
  勾选后主块为 7/10/25、其余块为 26..29（保留 3、重分配 4），邻接与几何不变。
- `ConversionModeRegistryTest` 全部通过；`PluginDiscovery` 无警告；
  格式注册表 `hoi4` 支持标志为 true、`aoh3` 为 false。
- 重新构建 `automated-plot-generator-1.5.5.jar`，同步到发行目录与源码树。

## 2026-12-25: aoc2 插件修复 AoH2DE（Definitive Edition）地图/剧本格式

**需求**：APG + aoc2 插件导出的地图无法在 Age of History 2: Definitive Edition
中正常加载游玩；按用户提供的 AoH2DE 官方 Earth 地图（4269 省）逐文件对齐。

**根因**（旧版导出的是老 AoH2 格式）：
1. 剧本 `scenarios/<name>/<name>` 写成纯文本，AoH2DE 按 `ObjectInputStream`
   读取 `Scenario_GameData` 直接失败；且没有可选的文明/首都/归属；
2. `province_names/names` 用旧版 `PROV <id> <名称>`，AoH2DE 改为「行号=省份 id，
   行内容=纯名称」，陆地省名来自 `cities/*.json`；
3. 缺 `data/DefinedScales.json`、`ProvinceNamePoints.json`、`Lines_Sea.txt`、
   `data/wasteland_maps`、`overlays/{low,high}/*_mask.png`、`config_Mobile.json`；
   `config.json` 缺 `MapScaleExtra / ProvinceBorderNew / ProvinceNames / Scenario`；
4. 比例遮罩写了 1/3/4/5/6 五档并登记，而 AoH2DE Earth 只写 `MapScale` 一档；
5. 海洋省份 `sTerrainTAG` 写成 null，AoH2DE 原版为空串 `""`；
6. `formable_civs/Age_of_Civilizations` 为空清单（会被切成空文件名）。

**修改**：
- 新增 `AoC2ScenarioWriter.java`：按 AoH2DE 类结构序列化 `Scenario_GameData`
  （20 字段）、`Scenario_GameData_Province2`（归属 0=无主 / 1..N=文明）、
  `Province_Cores_GameData`、`Scenario_GameData_Diplomacy2`、`_Armies`、
  `Scenario_WastelandProvinces_GameData`、`Province_GameData_Occupied`、
  `HolyRomanEmpire_GameData`、`Events_GameData`；自动按横向位置把陆地省份分给
  最多 8 个原版文明（ger/fra/rus/ita/pol/tur/por/spa），生成首都、归属、核心、
  INFO 与预览图，开图即可选国游玩。
- 新增 `age.of.civilizations2.jakowski.lukasz` 下 16 个剧本/辅助数据类
  （SUID=0，字段名/类型/顺序与 Earth 官方文件逐字节一致）。
- `AoC2MapWriter.java`：`config.json` 补齐 AoH2DE 字段并写 `config_Mobile.json`；
  只写一档 `MapScale = clamp(round(max(w,h)/600), 1, 10)` 遮罩并登记
  `Age_of_Civilizations`；新增 `DefinedScales.json`、`ProvinceNamePoints.json`、
  `Lines_Sea.txt`、`wasteland_maps`（非空清单 + 合法空地图）、`overlays` 10 张
  全透明遮罩、`wonders`、`civs_template`/`provinces` 空目录、`formable_civs`
  合法条目（`ind`）；`province_names/names` 改为逐行纯名称；`iRegionID` 回填
  区域编号；水域地形写 `""`。
- 新增 `Aoc2PngWriter.java`：流式写全透明 RGBA PNG（不建 BufferedImage，
  大图只占几十 KB 堆；同尺寸 5 张只压缩一次 IDAT 复用）。
- `AoC2IngameReader.java`：名称文件同时兼容 AoH2DE 逐行格式与旧版 `PROV` 格式；
  陆地省名为空时用 `cities/*.json` 城市点做网格加速的点在多边形内匹配回填。
- `AoC2MapFormat.java` / `plugins-src/aoc2/README.md`：显示名与导出说明更新为
  AoH2/AoH2DE；`AoC2RoundTripTest.java` 增加 AoH2DE 结构、剧本归属、单档
  MapScale、遮罩/overlay 等断言。

**验证**：
- `AoC2RoundTripTest` 全部通过（`-Djava.awt.headless=true -Xmx1400m`）；
- 生成剧本各文件与 Earth 1440 官方文件比对：类描述符前缀逐字节一致，
  独立 stub 类可正常反序列化；
- 读取 Earth 官方地图 4269 省：1.9s，3955 个省名正确还原（含城市名回退）；
- Earth 读取→再导出：17.6s / 47MB / 8583 文件，8 个文明、3988 个陆地省份全部
  有归属，`MapScale=8`、单档遮罩目录存在；
- 插件发现 `PluginDiscovery.discoverFormats(APG/plugins)`：2 个格式、无警告。

## 2026-12-23: PSD 插件支持多线稿图层 + 卫星海岸线/湖岸线提取与冲突优先级

**需求**：
1. 手绘线稿可能分散在多个 PSD 图层里，希望选择线稿图层时支持多选；
2. 从卫星底图提取海岸线、湖岸线；手绘海岸线与卫星海岸线冲突时，由用户选择
   以哪一个图层为优先。

**修改**：
- `plugins-src/psd/.../PsdMapFormat.java`：图层选择弹框「手绘省界图层」改为
  可勾选的滚动列表（多选，至少一个），默认勾选自动匹配的图层；新增
  「海岸线冲突优先级」下拉框（手绘优先/卫星优先/自动）。新增属性
  `psd.boundaryLayers`（`List<String>`）、`psd.coastlinePriority`；系统属性
  `plotgenerator.psd.boundaryLayer` 支持逗号/分号分隔多个图层、
  `plotgenerator.psd.coastlinePriority=manual|satellite|auto`；
  `parseLayerNames` / `normalizeCoastPriority` / `containsIgnoreCase` 等辅助函数；
  `autoMatchSeaLand` 改为按图层列表排除线稿层。
- `plugins-src/psd/.../PsdMapBuilder.java`：
  - 新增 `build(..., List<String> boundaryLayerNames, ..., String coastlinePriority, ...)`
    重载；旧 String 签名保留并转调；
  - 新增 `mergeBoundaryMasks`：多个线稿图层的二值掩码对齐到联合包围盒后按位 OR
    合并（尺寸一致时直接 `BitSet.or`），逐个图层解码后释放；矢量路径也按图层合并；
  - 新增 `extractSatelliteCoast` / `collectGridRings` / `floodWater` /
    `pushWaterSeeds`：从海陆参考底图采样网格按 `isWaterColor` 提取海岸线与
    湖岸线（网格边界连通水域=海洋，其余=湖泊；陆地/湖泊连通块追踪外轮廓，
    乘步长对齐画布并简化）；
  - 海岸线优先级分支：`satellite` 用卫星海岸线 + 湖岸线，`auto` 无手绘海岸线
    时用卫星，`manual` 保持原行为；`complexCoast` 时湖岸线仍参与多边形化；
    引入 `hasCoast` 替代原来的 `coastLayer == null` 判断；闭合失败报错增加
    「卫星底图优先」提示。
- 文档：`PSD-导入插件与抽稀修复说明.md` 新增第 1.13 节；`plugins-src/psd/README.md`
  补充多选图层、优先级属性与建图流程说明。

**验证**（1GB 世界地图 PSD，`-Xms64m -Xmx1400m -XX:+UseSerialGC`）：
- 手绘优先（默认）：32,678 地块（海洋 2,992 / 陆地 29,686），21.4s，无回归；
- 卫星优先 / 自动（无手绘海岸线）：海岸线提取 0.2s（陆地轮廓 352 条、湖岸线
  101 条），30,754 地块（内陆水域 1,019 / 陆地 29,735），17.8s；预览图确认大陆
  轮廓完整、里海/黑海/五大湖等为蓝色水域；
- 合成双线稿样本 `multiline.psd`：单层各 2 块，合并 `lineA,lineB` 为 6 块；
- 冲突样本 `coastconflict.psd`：手绘优先输出手绘矩形内 2 块 WATER；卫星优先
  输出卫星陆地内 4 块 LAND；自动同手绘优先；
- 回归：`AoHMapExporterDebug`、`MapFormatConversionDebug`、
  `LineDrawingMapImporterDebug`、`MainFrameSmokeDebug`、
  `FormatConversionDialogSmokeDebug` 全部通过；xvfb 下多选对话框返回
  `[lineA, lineB]`。

## 2026-12-21: PSD 插件新增「卫星底图作为导出地图底图」开关

**需求**：导出 AoH3 时 `background/` 底图切片原先固定是纯白色；希望把 PSD 里的
卫星大陆底图图层直接用作导出地图的底图。

**修改**：
- `plugins-src/psd/.../PsdMapFormat.java`：图层选择弹框新增「导出底图图层」
  下拉框（默认同海陆参考底图，可单独指定任意图层）与勾选框
  「同时把该底图作为导出地图的背景图（不再用纯白底图）」，选了海陆参考底图
  或指定导出底图图层时自动勾选；新增属性 `psd.useBaseAsBackground` /
  `psd.backgroundLayer`，
  系统属性 `plotgenerator.psd.useBaseAsBackground`、`backgroundLayer`、
  `backgroundMaxDim`（默认 4096）、`backgroundDir`（默认
  `~/.plotgenerator/psd-background/`）；背景 PNG 按 PSD 大小/修改时间/图层/尺寸
  哈希缓存，PSD 未改动时复用；读取阶段把路径写入
  `ConversionContext.ATTR_BACKGROUND_IMAGE`。
- `plugins-src/psd/.../PsdReader.java` + 新增 `PngStreamWriter.java`：
  `exportLayerPng(Layer, File, maxDim)` 按行流式解码并采样写 PNG，不整图解码
  ARGB；Deflater 默认级别 1（`-Dplotgenerator.psd.pngLevel` 可调）。
- `plugins-src/psd/.../PsdMapBuilder.java`：`build` 新增
  `backgroundLayerName / backgroundOut / backgroundMaxDim` 重载，所有返回分支
  调用 `exportBackgroundPng`（失败只提示并回退纯白）。
- `src/main/java/plotgenerator/plugin/ConversionContext.java`：新增
  `ATTR_BACKGROUND_IMAGE`。
- `src/main/java/plotgenerator/plugin/ConversionEngine.java`：新增
  `applyBackgroundImage`，把背景路径写入 `PlotManager.setBackgroundPath`
  （无背景写 null）。
- `src/main/java/plotgenerator/plugin/builtin/format/AoH3MapFormat.java`：
  地块携带背景图时用 `ExportSettings.png(...)`，否则维持 `white(...)`；
  `-Dplotgenerator.aoh3.useBackground=false` 可强制纯白。
- `src/main/java/plotgenerator/persistence/AoHMapExporter.java`：PNG 底图尺寸
  与导出尺寸不同不再报错，整张底图只解码一次（>4096 先子采样到 ≤4096），
  每个切片双线性缩放绘制（新增 `renderScaledBackgroundTile`）。
- `src/main/java/plotgenerator/ui/MainFrame.java`：手动导出对话框打开时若
  `PlotManager` 有背景路径，自动选中「切分完整PNG底图」并填入；尺寸不一致改为
  橙色提示「导出时自动缩放」，不再阻止导出。
- 测试：`AoHMapExporterDebug` 尺寸不匹配断言改为校验自动缩放后的切片尺寸。

**验证**（1GB 世界地图 PSD，16384×16384）：背景 PNG 4096×4096 / 20.6MB，
提取 0.7s；全流程 32,678 地块，导出 8192×8192，read 20.6s + export 49.2s =
69.8s，`background/main` 与 `background/mapEditor` 各 16/16 张均为卫星图；
单图层 `real-sketch.psd`（无卫星层）保持纯白底图。

## 2026-12-20: 修复 AoH3 海洋省份覆盖岛屿（洞环折叠进省界单环、Cut 置空）+ 三叉接头缝隙修补

**现象 1（核心）**：用 1GB 世界地图导出的 AoH3 地图在游戏里，海中地的陆地
（不列颠群岛、日本列岛等）被海洋省份盖住，看起来海面上一片纯色。
**根因（反编译 `game.jar` 确认）**：`Province.buildProvinceBG` 逐像素栅格化省份时，
只有 `!getSeaProvince()` 才用 `Game.cutProvinces`（`ProvincePoints_Cut`）裁剪孔洞，
海洋/湖泊省份直接跳过；`Game.pathContains` 是纯奇偶射线判定、不认孔洞归属，
`ProvincePoints_Cut` 又是全局裁剪、不归属具体省份。旧版导出把岛屿等孔洞放在
`ProvincePoints_Cut` 里，海洋省份的外环（`ProvincePoints`）包住岛屿，于是海洋
盖住陆地。

**修改**（`src/main/java/plotgenerator/persistence/AoHMapExporter.java`）：
- 新增 `foldHolesIntoRing(PlotObject)`：用 `PolygonHoleJoiner.joinAsPolygon` 把
  外环 + 所有洞环折叠成一条「钥匙孔」单环（带零宽桥）；失败时回退
  `bridgeHolesManually`（零宽桥 + `insertBridgePointOnRing`）。
- `exportProvincePoints` 与 `exportProvincePointsChunked` 均输出折叠后的单环，
  使每个省份（含海洋/湖泊）自身就能用奇偶规则完整描述带洞形状。
- `exportProvincePointsCut` / `exportProvincePointsCutChunked` 改为写空
  `Data: []`，新增 `writeEmptyProvincePointsCut` 并清理旧分片
  `ProvincePoints_Cut_*.json`，不再依赖全局 Cut。
- 新增 `orientRingCW` 等辅助方法。

**修改（三叉接头缝隙）**：
- 新增 `src/main/java/plotgenerator/util/CoverageGapFiller.java`：把多边形集
  栅格化后检测并集里的极小孔洞（三叉接头处的亚像素缝隙），按最近边界顶点
  修补并回写到相邻多边形，保持拓扑（不触碰非缝隙区域）。
- `ParadoxMapImporter.fillCoverageGaps` 在 `PRESERVE_HOLE_RINGS` 模式（线稿
  PNG 导入链路）接入；PSD 插件 `PsdMapBuilder` 同步接入。1GB 样本自动修复
  **49,042** 个缝隙（合计 76,491 px²），并集残余孔洞 49,665 → 46。

**验证**（内置 JRE，`-Xms64m -Xmx1400m -XX:+UseSerialGC`）：

| 检查 | 结果 |
|---|---|
| 1GB PSD 导入 | 32,678 地块（海洋 2,993 / 陆地 29,685），约 22s，峰值内存约 1.35GB |
| AoH3 导出 | read 22.4s + export 44s，共 66.5s，常驻约 1.0GB；`ProvincePoints_Cut.json` 为 `Data: []`，66 个 ProvincePoints 分片 |
| 按游戏奇偶规则栅格化核对 | 不列颠：海洋不再覆盖群岛、gap=0；欧洲 gap=0；日本 gap≈5px，列岛完整为陆地 |
| 中心点归属校验 | Britain 315 个陆地中心 2 个 bad、Japan 5,215 个 49 个 bad，均为中心点本身落在自身凹形环之外（`own ring contains center = False`），非海洋覆盖 |
| 单元测试 | `AoHMapExporterDebug`、`MapFormatConversionDebug`、`LineDrawingMapImporterDebug` 全部通过 |

## 2026-12-18: PSD 导入新增卫星底图海陆判定（海洋分区不再当成陆地省份）

**现象**：1GB 世界地图 PSD（`xianmiao` 线稿 + `Image_...` 卫星底图）导入后，
线稿围出的海洋分区全部被当成陆地地块（`PlotType.LAND` / `provinceType=land`），
导出 AoH3 后海洋变成一片超大的「陆地省份」。

**修改**（`plugins-src/psd/src/main/java/plotgenerator/plugin/psd/`）：

- `PsdReader`：
  - 新增 `decodeLayerRgbGrid(layer, maxDimension)`：按最长边约 2048 的采样网格
    读取图层 RGB（透明像素 -1，单通道按 R=G=B），不展开整张照片。
  - `RowDecoder` 预计算 RLE 行偏移并新增随机行读取 `readRow(y, out)`，
    `PsdInput.readFullyAt` 直接定位读取被采样的行：1GB 样本采样 18.5s → 0.07–0.3s；
    原有顺序解码（`readNextRow`）行为不变。
- `PsdMapFormat`：
  - 新增 `psd.seaLandLayer` 属性（系统属性 `-Dplotgenerator.psd.seaLandLayer=`，
    `none`/`off` 关闭）与弹框第三项「海陆参考底图（卫星图，可选）」。
  - 新增 `autoMatchSeaLand`：排除省界/海岸线图层后，从覆盖 ≥50% 画布的可见 RGB
    图层按关键字（`卫星`/`影像`/`image`/`satellite`/`map` 等）+ 压缩密度自动挑选；
    合成样本与单图层 `real-sketch.psd` 不误选（seaLand=none）。
  - 海岸线图层若被识别为彩色照片/卫星图，不再简单忽略，而是改用作海陆参考底图。
  - 直接调用 `readPlots`（未经 `collectReadInputs`）时同样自动匹配。
- `PsdMapBuilder`：
  - `isWaterColor`：低亮度深蓝黑（蓝 > 红）或明显蓝色调判为海水；陆地植被/
    荒漠/冰雪不误判。
  - `classifyWaterPolygons`：扫描线逐行统计多边形内采样格点的海水比例，
    ≥50% 记为海洋（32,678 地块 170ms）；小于采样格的地块用几何内点判定；
    底图没有海水颜色时跳过、全部按陆地。
  - 海洋地块输出 `PlotType.WATER`、`provinceType=sea`、`terrainType=sea`
    与蓝色系 `colorRGB`；陆地不变。AoH3 导出据此写 `lp:-2`，Paradox/AoC2 写 `sea`。

**验证**（内置 JRE，`-Xms64m -Xmx1400m -XX:+UseSerialGC`）：

| 样本 | 结果 |
|---|---|
| 1GB 世界地图 PSD | 自动选层 `boundary=xianmiao, coast=null, seaLand=Image_1790669210740_604`；32,678 地块中海洋 3,001 个（面积 67.4%）、陆地 29,677 个；导入 22.1s；海陆渲染海洋/大陆/日本/地中海/黑海/里海/五大湖正确，格陵兰与南极保持陆地 |
| 导出 AoH3（8192×8192） | `data/ProvinceDetails.json` 3,001 个 `lp:-2`、29,677 个 `lp:-1`；`provinces/0.png` 海洋蓝色系、陆地彩色，日本列岛为陆地 |
| 13 个合成样本 + `real-sketch.psd` | 与修改前完全一致（seaLand=none，地块数 6/6/2/6/1/6/5/5/5/20/20/6/6/5/5/15） |
| 回归测试 | `MapFormatConversionDebug`、`AoHMapExporterDebug` 全部通过 |

## 2026-12-18: 修复 AoH3 导出把整张地图固定压成 512×512（游戏内只剩虚线网格）

**现象**：用「地块格式转换 → Age of History 3 地图」导出 1GB 世界地图
（16384×16384、32,678 个地块）后，导入游戏只看到白底上一片规则的灰色虚线网格，
几乎认不出大陆和日本列岛；把导出的 AoH3 目录读回 APG 也看到地块被压成带缝隙的
角状碎片、小地块消失。

**根因**：`AoH3MapFormat` 把导出切片写死为 `256×256 × 2×2 = 512×512` 像素，
16384 的世界地图被整体缩小 32 倍，32,678 个地块平均只剩约 8px²：
`provinces/0.png` 里只有 589 种颜色能落进像素，`ProvincePoints` 坐标被压到
0–512 并取整成 1–3px 碎片，`data/scales/1/<id>` 归属掩码也只剩 1–2 像素，
游戏按归属掩码画省界时几乎每个像素都是边界，只剩规则虚线网格。

**修复**（`src/main/java/plotgenerator/plugin/builtin/format/AoH3MapFormat.java`）：
- 删除固定的 256/2/2 常量，新增 `resolveExportGrid(plots)` 按源范围与地块密度
  自动选择导出分辨率与切片网格：
  - 长边等比缩放到最多 8192 像素（16384 → 8192×8192）；
  - 源范围长边 < 2048（经纬度/归一化坐标/小图）放大到 2048 级别；
  - 平均每地块不足 64px²（约 8×8）时自动提高分辨率（上限 8192）；
  - 按 2048 目标切片切分，切片数受 AoH3 MapEditor 10×10 上限约束。
- 导出状态栏显示选定的像素尺寸与切片数，`describeWriteOutputs()` 同步说明。
- 测试 `MapFormatConversionDebug` 增加「导出分辨率不得压成 512×512」断言，
  坐标边界改用实际省份图尺寸校验。

**验证**（1GB 世界地图 PSD，`-Xms64m -Xmx1400m -XX:+UseSerialGC`）：
导出 8192×8192（4×4 片），32,678 个地块完整落图，耗时约 44s、峰值内存约 1.29GB；
读回渲染与 PSD 直接导入一致（日本列岛与密集小地块完整）；`MapFormatConversionDebug`、
`AoHMapExporterDebug` 全部通过。

## 2026-12-17: 超小省份转换崩坏修复（共用顶点扇形碎片 / 飞地孔洞 / 最小地块下调）

**现象**：用户实测 1GB 世界地图 PSD 时，许多小省份聚集的地方直接变成一堆共用同一个
顶点的三角形；沿部分边界还出现一串 3–4px² 的小格子；同时要求把地块最小识别面积
再往下推。

**根因**：
1. `snapEndpointsTogether` 用并查集做传递聚类：链上相距 ≤ 容差的端点全部并到同一个
   坐标，链长可达上百像素，密集小地块被挤成共用同一个顶点的扇形碎块。
2. `snapAndClipLines` 对所有端点（包括骨架交叉点处已被多条线共用的端点）都做吸附，
   交叉点被拖走，拓扑被破坏。
3. `extractSkeletonLines` 丢弃长度 ≤ 1.0px 的骨架线：相邻交叉点之间 1px 的小地块
   边界被删掉，小地块被合并；`minArea` 默认 4.0，1–4px² 的超小地块全部被过滤。
4. `addPolygonIfNew` 把内部孔洞一律填掉（`stripTinyHoles`），外围地块把飞地整个盖住。
5. 手绘 2–3px 宽笔画被 Otsu 二值化成两条平行 1px 细线（中间夹 1–2px 空隙），细化后
   在两条线之间留下一串梯子状小格子（3–4px² 三角/菱形碎地块）。

**修改**（`plugins-src/psd/src/main/java/plotgenerator/plugin/psd/PsdMapBuilder.java`、
`PsdMapFormat.java`）：
- 端点吸附只处理**自由端点**（`findFreeEndpoints`：坐标未被其他线顶点占用的悬空端）；
  新增 `nearestOtherLineDistance` 判断吸附目标是否明确（附近有差不多近的另一条线时
  放弃吸附，避免把密集小地块挤扁）。
- `snapEndpointsToLines`：T 形接头吸附后把落点作为顶点插入目标线；同一位置（0.5px 内）
  的多个落点合并成一个顶点。
- `snapEndpointsTogether` 重写为**互最近配对**（贪心，每个端点最多移动一次），
  不再做传递聚类。
- 骨架追踪只丢弃 ≤ 0.5px 的退化线段，保留 1px 短边。
- 细化前新增 `closeThinGaps`：闭合被墨迹从两侧夹住的 1–2px 缝隙（水平/垂直/45°），
  让空心笔画变成实心粗线、骨架只得到一条中心线。
- `polygonizeRaw` 新增 `fixHoles`：孔洞里套着保留地块（飞地）时保留孔洞；没套地块且
  面积 < max(16, minArea) 的针孔伪影填掉；较大的孔洞（湖泊等）保留。删除旧的
  `stripTinyHoles`。
- `DEFAULT_MIN_AREA` 与 `PsdMapFormat` 的 `psd.minArea` 默认值 4.0 → 1.0。
- `polygonize` 的线网节点化从 `UnaryUnionOp.union(lines)` 改为
  `MCIndexNoder` + `IntersectionAdder`，并按无向端点去重（手绘重描的重复笔画会产生
  重复边，让 `Polygonizer` 的环遍历方向二义、丢地块）。结果与并集完全一致，
  1GB 样本峰值内存 1.55GB → 1.05GB，耗时 24s → 21s。

**验证**（内置 JRE，`-Xms64m -Xmx1400m -XX:+UseSerialGC`）：

| 样本 | 结果 |
|---|---|
| 1GB 世界地图 PSD（`xianmiao`） | 32,678 个地块 / 面积 176,531,343 / 178,204 条邻接，约 21s，峰值内存约 1.05GB；`area<4` 的地块 115 → 5，三角形地块 31 → 11；小地块密集区（12696,7085）、（5750,9450）渲染为正常不规则多边形网格，无共用顶点扇形碎片 |
| 13 个合成样本 + `real-sketch.psd` | 全部通过；`real-sketch.psd` 15 地块 / 300363 / 60 邻接（邻接 48 → 60 是因为 T 形接头落点插入后更多相邻地块真正共享边界） |

## 2026-12-16: 1GB 真实 PSD（16384×16384 世界地图）性能优化 + 界面进度条修复

**现象**：用户用 ~1GB、16384×16384 的真实 PSD（图层 `Image_...` 为卫星底图、
`xianmiao` 为 1–2px 线稿）导入时界面一直“卡 0%、没反应”。

**根因**：
1. `FormatConversionDialog` 的进度条从不更新（永远显示 0%），只有状态文字在变。
2. 无界面自动匹配省界图层时，`xianmiao`/`Image_...` 都不命中关键字，直接取第一个
   可见图层 → 把 26% 像素为前景的卫星底图当省界，对 7000 万色块像素做细化。
3. 分块 Guo-Hall 细化内循环每像素 `new boolean[8]`、`idx % width`/`idx / width`，
   272 个分块要 20 分钟以上。
4. `applyAdjacency` 对每对候选多边形做 `boundary.intersection(...)`，
   25,869 个地块耗时 92s；`normalizePolygon` 对每个多边形与陆地求交。
5. 卫星底图作为海岸线时，Otsu 掩码产生 77 万个噪点轮廓环，
   `buildLandGeometry` 对 7 万+ 多边形做并集、逐环吸附，直接卡死。

**修改**：
- `src/main/java/plotgenerator/ui/FormatConversionDialog.java`：进度条改为
  indeterminate 动画（`ProgressSink` 只有文字状态，不再假装 0%）。
- `PsdMapBuilder`：
  - `thinSkeleton` 重写为活跃像素列表 + 下标邻域访问，零分配；骨架阶段
    20min → 2.2s。
  - `applyAdjacency` 改为「端点量化 0.5px 的无向边」long 哈希表统计共享边，
    92s → 0.3s；`EdgeMap` 开放寻址实现。
  - `normalizePolygon` / `snapAndClipLines`：陆地是画布矩形时用包围盒判断跳过
    逐多边形/逐线求交；陆地复杂时用 `PreparedGeometry.covers(interiorPoint)`
    筛选多边形，不再逐个与陆地叠置。
  - 容差重试只在「仍有悬空线且地块数 < 200」时进行，复杂线稿不再重跑 3 轮。
  - `extractOuterContours` 增加相对面积过滤（`canvasArea / 1e6`），
    碎环 77 万 → 3 千；`buildLandGeometry` 优先直接构造 `MultiPolygon`，
    仅在无效时才 `UnaryUnion`。
  - 海岸线轮廓环数 > 200 或点数 > 12 万时走“复杂底图”路径：不逐环吸附、
    不把底图轮廓混入线网，直接用陆地掩码筛选多边形。
  - 省界图层前景占比 > 25% 时直接报错，提示选错底图图层。
  - `polygonize` 增加“正在节点化/正在提取闭合多边形”状态文字。
- `PsdReader`：`Mask` 增加 `photographic` 标记（RGB 彩度像素 > 20% 视为彩色
  照片/卫星图），作为海岸线底图时自动忽略并提示。
- `PsdMapFormat`：省界关键字补充 `线描/线条/线稿/xianmiao/lineart/sketch` 等；
  关键字未命中时按「通道字节数/像素数」选最稀疏的可见图层作为线稿层。
- 插件 README 增补大图性能表与诊断项。

**验证**（应用实际参数 `-Xms64m -Xmx1400m -XX:+UseSerialGC`，内置 JRE）：
- 1GB 样本自动选层 `boundary=xianmiao, coast=null` → 25,869 地块、
  面积 192,224,703、101,430 邻接，约 22s，常驻内存约 1.0–1.3GB。
- 手动把卫星底图选为海岸线 → 识别为彩色照片并忽略，结果同上（约 24s）。
- 手动把卫星底图选为省界 → 立即报错提示改选线稿层。
- 原有合成样本与 `real-sketch.psd`（15 地块）回归全部通过。

## 2026-12-16: 适配真实手绘 PSD（单图层浅灰细线）——自适应阈值 + Guo-Hall 细化 + 碎面过滤

**现象**：真实用户 PSD（2560×1440、仅一个 `Background` 合并图层、alpha 全不透明、
1px 抗锯齿浅灰手绘线，最暗 RGB 156）导入结果异常：早期版本识别不到线条，
改硬阈值 128 后能提取但输出 181 个碎地块。

**根因**：
1. 二值化阈值写死 128，浅灰线（156–233）全部丢失；`Background` 被无界面自动匹配
   当成海岸线图层。
2. 1px 抗锯齿斜线经 Zhang-Suen 细化后残留大量双像素/L 形阶梯像素，按 8 邻域
   统计度数时被拆成 3000+ 条 1–3px 碎段，端点吸附后拼成大量小三角形。
3. 粗线 X/T 接头处骨架偏移会留下细缝，形成内切圆半径极小的针状碎面/针孔伪孔洞。

**修改**（`plugins-src/psd/`）：
- `PsdReader.decodeLayerMask`：透明通道无有效变化（整层不透明）时回退 RGB/灰度；
  两遍流式解码，第一遍统计直方图，用 **Otsu 最大类间方差**求阈值，第二遍写掩码；
  前景极性按图层边框主色（众数）判断，白底浅灰线/黑底白线/透明底半透明笔触通用。
- `PsdMapFormat.bestMatch`：PSD 只有一个合并图层（如 `Background`）时自动作为
  省界图层、海岸线留空；关键字未命中不再乱抓图层当底图。
- `PsdMapBuilder`：Zhang-Suen 细化替换为 **Guo-Hall** 细化；细化后新增
  `removeStaircasePixels` 清理可删的 L 形阶梯像素（仅删度为 2 且两邻域相邻的点）；
  多边形后处理新增针状碎面过滤（`2*面积/周长 < 0.75px`）与 `stripTinyHoles`。
- 新增回归样本 `plugins-src/psd/testdata/real-sketch.psd`，README 增补预期结果与
  无界面回归命令。

**验证**：`real-sketch.psd` 无界面自动选层 → `boundary=Background, coast=null`，
15 个地块、总面积 300464、48 条邻接，约 0.4s；其余合成样本（alpha_raw 5 块、
tiled_rle 6 块、real4 6 块、big 20 块、nocoast 6 块、vector 2 块、framepath 6 块）
全部回归通过。

## 2026-12-16: 修复 PSD 导入在真实手绘大地图上退化为“单个方形地块”

**现象**：真实手绘省界 PSD（粗笔画、收笔/断笔、T 形接头）导入后只输出 1 个地块，
未指定海岸线时甚至是 4 个顶点、覆盖整张画布的方形地块。

**根因**：
1. `Polygonizer` 会忽略悬空线；当省界线没有真正把陆地切开时，闭合的陆地环 /
   画布矩形本身就会被当作一个多边形返回，而旧代码只在 `polygons.isEmpty()`
   时才兜底，于是“整块陆地/整张画布 = 1 个地块”被当成成功结果静默输出。
2. 骨架端点吸附容差固定 8px 且只做“端点到海岸线”“端点对端点（2px）”，
   真实手绘粗笔画的骨架端点常离海岸 9px 以上，断笔间隙、T 形接头也接不上。
3. 裁剪后端点虽落在海岸线上，但浮点误差使 `UnaryUnion` 未在海岸线上打断，
   整条省界线被 `Polygonizer` 判为悬空线（在大图上尤其明显）。
4. 矢量路径分支只要存在任意 `2000–2997` 路径（如整张画布的矩形工作路径/边框）
   就直接返回，得到 1 个矩形地块。
5. 无界面自动匹配海岸线图层时，关键字未命中也会抓一个可见图层当底图。

**修改**（`plugins-src/psd/`）：
- `PsdMapBuilder.build`：按 `inkPixels / skeletonLength` 估算笔画宽度，自适应
  放大吸附容差并逐级尝试（`max(snap, 宽×1.25+2)` → ×1.5 → ×2.25，上限 64px）；
  每轮记录 `Polygonizer.getDangles()`，加入退化判定（整块陆地 + 悬空线）与
  重试；全部失败时抛出带悬空线数量与原因说明的 `IOException`，不再静默输出
  单地块；未指定海岸线时剔除包含多个画布角点的外部区域多边形。
- `PsdMapBuilder`：新增 `pruneSkeletonSpurs`（清理 1–2px 短毛刺/重复线段）、
  `snapEndpointsToLines`（悬空端点吸附到其他省界线并把落点插入目标线）、
  `attachEndpointsToCoast`（裁剪后端点精确贴合并把落点插入海岸线）、
  `stripTinyHoles`（清除针孔状伪孔洞）、`dropCanvasExterior`、
  `isSuspiciousVectorResult`（识别画布边框路径并回退栅格）。
- `PsdMapFormat.bestMatch`：关键字未命中时不再随便选图层当海岸线底图。
- 空省界图层 / 空骨架 / 无法闭合等不再静默“按海岸线整体输出”，改为明确报错。
- 插件 README 增补建图流程与诊断表。

**验证**：3600×2600 手绘网格（粗笔画 + 4 处断笔）得到 20 个干净地块；
1800×1300 粗笔画样本 6 个地块（修复前为 1 个整块）；白底黑线稿、无海岸线但
自带闭合外轮廓、整张画布矩形路径回退等场景均通过；`TopologyPreservingCoverageSimplifierDebug`
全部通过。

## 2026-12-16: 新增 PSD 地图直接导入插件 + 修复小省份抽稀变形

### 任务一：PSD 地图直接导入插件（`plugins-src/psd/`）
新增独立只读 `MapFormat` 插件（id=`psd`，`canRead=true` / `canWrite=false`），
service 注册于 `META-INF/services/plotgenerator.plugin.MapFormat`：

1. **`PsdMapFormat.java`**
   - `collectReadInputs` 收集 `.psd` 路径，按名称关键字自动匹配或弹框让用户选择
     「手绘省界图层」与「海岸线底图图层（可选）」；无界面模式支持
     `-Dplotgenerator.psd.boundaryLayer` / `-Dplotgenerator.psd.coastlineLayer`。
   - `readPlots` 调用 `PsdMapBuilder.build(...)`，返回 `List<PlotObject>`。
2. **`PsdReader.java`**（低内存流式解析）
   - 使用 `FileChannel` + 64KB 缓冲顺序解析 Header → Color Mode → Image Resources
     → Layer and Mask Information；**完全不读取 Composite Image，不解码无关图层，
     不使用 `BufferedImage.TYPE_INT_ARGB`**。
   - 图层目录只保留名称（`luni` 优先）、可见性、BoundingBox 与通道偏移；
     支持 Image Resources `2000–2997` 工作路径与图层 `vmsk`/`vsms` 矢量蒙版记录。
   - 目标图层通道按需 `seek`，逐行流式解压 Raw(0) / PackBits RLE(1)，8-bit，
     解码为 `BitSet` 二值掩码；透明通道全不透明（白底图层）时自动回退到
     RGB 亮度/单通道灰度二值化，并按边框明暗多数自动翻转极性。
3. **`PsdMapBuilder.java`**（建图）
   - 矢量路径优先直接提取 JTS 坐标；失败则回退栅格流程。
   - 海岸线底图只追踪各连通块最外层像素边界（内部孔洞自动填充、抹平内部国界/文字），
     拿到轮廓后立即释放底图掩码。
   - 省界图层按 `1024×1024` 分块扫描，空白块用 `BitSet.nextSetBit` 跳过；
     非空块做 Zhang-Suen 中心线细化（**不做膨胀加粗**），带 10px halo 消除接缝。
   - 悬空端点吸附到海岸线（默认容差 8px）、端点间小间隙聚类吸附，
     与陆地多边形求交裁剪海中毛刺；海岸线 + 省界线 `UnaryUnion` 打断后
     交给 JTS `Polygonizer` 生成无重叠多边形，并计算共享边邻接关系。
4. 新增 `plugins-src/psd/README.md`、`build-psd.bat`、`build-psd.sh`。

### 任务二：`TopologyPreservingCoverageSimplifier.simplifyChainFast`
- 遍历 `chain.original` 时通过 `VertexKey.toPoint()` 还原真实像素坐标（避免直接使用
  乘过 `KEY_SCALE` 的整型字段），计算链包围盒对角线跨度 `chainSpan`；
- 当 `chainSpan < 64.0` 时按 `Math.max(0.25, chainSpan / 64.0)` 缩小
  `effectiveTolerance`，小省份/小岛屿保留细节，大省份抽稀压缩率不受影响。

### 验证
- `build.sh` / `build.bat` 全量构建通过，产出 `APG/plugins/psd.jar`（仅含插件类与
  service 文件，不夹带主工程类）。
- 合成 PSD 样本验证（`-Xmx512m`）：
  - 透明通道 + Raw：4 个地块，孔洞被填充、海湾凹口保留、6px 缺口被吸附、越界毛刺被裁剪；
  - RGB 白底黑线 + PackBits RLE：结果与上者一致（面积 127968，8 条邻接）；
  - 全不透明 alpha + RGB 白底黑线：回退 RGB 亮度后同样得到 4 个地块；
  - `1600×1200` 跨 4 个 1024 分块 + RLE：6 个地块、14 条邻接；
  - Image Resources 2000 矢量路径：直接提取 2 个相邻多边形（共享边邻接）；
  - 插件发现：`PluginDiscovery.discoverFormats` 识别 `psd.jar`（只读），无警告；
  - `TopologyPreservingCoverageSimplifierDebug` 全部通过。

---

## 2026-09-30: 补齐通用导出出口——除 AoH3 外的全部格式（含插件格式）恢复导出入口

### 背景
用户反馈：「任何一个格式的地块，除了历史时代3有导出出口，其他格式包括插件的格式
都没有导出选项出口」。经核查确认：编辑器内所有「导出」入口原本都硬编码到 AoH3
（`文件 → 导出AoH数据` 子菜单、更多操作弹出菜单的「导出AoH3地图...」、
欢迎页「运行导出 / 导出 AoH3」），全部走 `AoHMapExporter`。其余可写格式
（P 社六种、AoC2 插件、GeoJSON、CSV、项目文件）在编辑器里**没有任何导出入口**——
虽然引擎侧 `ConversionEngine.writeOnly()` 早已具备把当前地块写给任意
`MapFormat` 的能力，但它只能通过「地块格式转换」对话框到达，而那条路径
**必须重新读取源文件**，并不是「导出当前地块」。

此外 `FormatConversionDialog` 还误导用户：「可随后用「文件 → 导出」另存为任意格式」
——而该菜单实际只能导出 AoH3。

### 修复
1. **新增 `ui/ExportFormatDialog.java`**：「导出为其他格式」对话框。
   - 目标下拉框 = `MapFormatRegistry.getWritableFormats()` 全部可写格式
     （按分类分组，**插件格式自动出现**）+ 格式说明区（含当前地块数）；
   - 流程：`collectWriteInputs`（界面线程）→ `dispose()` →
     `ConversionEngine.writeOnly()`（工作线程 + 模态进度对话框可取消）；
   - 没有地块时给出提示而非置灰按钮，写入失败时展示原因与目标格式要求。
2. **`ui/FormatListSupport.java`（新增）**：抽出两个对话框共用的「按分类排序」
   与「分组渲染器」，保证转换对话框与导出对话框里同一种格式显示一致。
   `FormatConversionDialog` 改为复用之（删除其内部重复的排序方法与渲染器）。
3. **`MainFrame.java`**：新增 `exportToOtherFormat()` 与 `setStatusMessage()`；
   `文件` 菜单在「导出AoH数据」后新增「导出为其他格式...」；
   更多操作弹出菜单同样新增该项。
4. **`WelcomePanel.java`**：演练区新增「导出为其他格式」流程链接。
5. **`FormatConversionDialog.java`**：两处提示文案改为指向
   「文件 → 导出为其他格式...」，不再指向只支持 AoH3 的旧菜单。
6. 文档同步：`PROJECT_GUIDE.md`（文件清单 + MainFrame/WelcomePanel 说明 +
   新增 ExportFormatDialog 行）、`APG/docs/plugin-development.md`
   （`canWrite()` 的插件格式会同时出现在导出出口）、
   `plugins-src/aoc2/README.md`（AoC2 的导出入口说明）。
7. **测试**：新增 `ExportFormatDialogSmokeDebug`（下拉框与注册表可写集合一致、
   aoc2 插件格式出现且可写、说明区更新）与 `ExportFormatDialogEndToEndDebug`
   （载入地块 → 选 CSV → 自动确认选择器 → 校验产物行数与结果框文案的完整闭环）。

### 验证
- 主 jar（`APG/automated-plot-generator-1.5.5.jar`）已重新编译打包；
  对打包后的 jar 运行上述两个测试均通过（插件目录发现 1 个 MapFormat——
  即 aoc2，导出目标下拉框共 12 个可写格式）。
- JUnit 5 套件 47/47 通过；`MapFormatConversionDebug`、`PluginLoadingTest`、
  `FormatConversionDialogSmokeDebug`、`MainFrameSmokeDebug`、
  `WelcomePanelScreenshotDebug` 全部通过。

---

## 2026-07-15: 添加拓扑破裂检测模块（v1.5.5）

### 背景
用户要求添加几何拓扑破裂检测与原始轮廓保留检查模块，便于debug和改进。

### 新增功能
1. **拓扑破裂检测模块**（Phase 2b之后）：
   - 自相交检测：使用JTS `LineString.isSimple()`
   - 缝隙检测：检测相邻多边形边界距离（0.5-10px范围内）
   - 重叠检测：检测线段相交（非端点）
   - 顶点保留率：简化后顶点数/原始顶点数
   - 地块数量变化：简化后地块数/原始地块数

2. **原始多边形备份**：
   - Phase 2b之前深拷贝原始多边形列表
   - 用于检测顶点保留率和地块数量变化

3. **辅助方法**：
   - `isSelfIntersecting(List<Point2D.Double>)`：检测多边形自相交
   - `calculateArea(List<Point2D.Double>)`：Shoelace公式计算面积
   - `detectOverlapGap(List<Point2D.Double>, List<Point2D.Double>)`：检测缝隙/重叠
   - `OverlapGapResult`：检测结果类

4. **debug.bat**：
   - 预设-Xmx2g内存限制
   - 用于快速debug测试

### 日志输出示例
```
[拓扑检测] 开始检测...
[拓扑检测] 自相交 #1: 多边形索引 123
[拓扑检测] 采样 100 个多边形:
[拓扑检测]   自相交: 5/8198
[拓扑检测]   缝隙(采样): 12
[拓扑检测]   重叠(采样): 3
[拓扑检测]   顶点保留率: 7.2% (92734/1285624)
[拓扑检测]   地块数量: 8198 (原始: 8198)
[拓扑检测] 结果: 拓扑健康/拓扑破裂
```

### 文件变更
- `ParadoxMapImporter.java`：Phase 2b之后添加拓扑检测（L535-587），备份原始多边形（L459-465），辅助方法（L911-987）
- `debug.bat`：新建debug脚本

---

## 2026-07-15: 节点拆分法共享边网络抽稀（v1.5.5）

### 背景
per-polygon DP简化导致共享边不一致（相邻多边形DP结果不同）→ 拓扑破裂（7460缝隙/12097重叠）。混合策略（部分简化+部分原始）更加剧拓扑冲突。

### 方案
```
LineMerger合并共享边 → 节点拆分 → per-line DP抽稀 → Polygonizer重建 → 匹配
```

| 步骤 | 算法 | 作用 |
|------|------|------|
| 1. 合并 | LineMerger | 共享边去重（相邻多边形正向边+反向边合并为单条线） |
| 2. 节点收集 | 统计所有LineString端点 | 网络节点（degree≥2的连接点） |
| 3. 节点拆分 | 在节点处把LineString拆为独立线段 | 保证DP不会移除网络端点 → 拓扑不变 |
| 4. per-line DP | DouglasPeuckerSimplifier(tolerance) | 每条线段独立简化，端点保留 |
| 5. 重建 | Polygonizer | 从简化线段重建多边形 |
| 6. 匹配 | getInteriorPoint反向匹配 | 匹配率>95%才使用简化结果 |

### 关键改进
- **共享边一致**：LineMerger合并后共享边只处理一次
- **拓扑安全**：节点拆分保证端点不被DP移除，网络拓扑不变
- **不混合**：匹配率>95%才用简化几何，否则全用原始
- **快速**：per-line DP是O(n)，不卡80%
- **版本号**：1.5.5

### 文件变更
- `ParadoxMapImporter.java` Phase 2b（L460-611）：六阶段流水线
- `run.bat`：jar版本→1.5.5

---

## 2026-07-14: 三阶段共享边网络抽稀与拓扑修复

### 背景
用户要求：
1. 先单独以边为处理单位进行临时初步抽稀
2. 随后迅速用上一步的临时数据集重新提取边并建立新的共享边网络
3. 基于集群容差（容差应略大于原图像素分辨率和小于全图的地块最小宽度）的边界吸附对齐来修复拓扑
4. 如果还有一些特殊的边出现拓扑冲突再以边为单位进行极小阈值的JTS抽稀与节点平滑处理

### 方案：四阶段流水线

```
阶段1: per-edge DP临时抽稀 → 阶段2: LineMerger共享边网络 → 阶段3: SnapRounding吸附对齐 → 阶段4: 极小阈值TPS抽稀
```

| 阶段 | 算法 | 作用 |
|------|------|------|
| 1. 临时抽稀 | Douglas-Peucker (per-polygon, tol=滑条×0.5) | 快速减少顶点，降低后续网络级处理负载 |
| 2. 共享边网络 | LineMerger合并去重 | 相邻多边形正向边+反向边合并为单条线 |
| 3. 吸附对齐 | SnapRoundingNoder (GeometryNoder, clusterTol=1-2px) | 拓扑安全吸附：容差范围内顶点对齐到网格，修复共享端点漂移 |
| 4. 极小阈值抽稀 | TopologyPreservingSimplifier (tol=0.25px) | 处理剩余拓扑冲突，节点平滑 |

### 关键算法

#### SnapRoundingNoder (JTS成熟GIS算法)
- 将所有顶点和交点对齐到容差网格（PrecisionModel）
- 容差范围内的顶点自动吸附到同一个网格点
- 保证拓扑一致性：相邻多边形的共享端点被强制对齐
- 集群容差：`max(1.0, min(2.0, tolerance * 0.15))`
  - 略大于像素分辨率(1px)：能消除浮点漂移
  - 小于地块最小宽度：不会误合并相邻地块

### 文件变更：`ParadoxMapImporter.java`

#### 新增import
- `org.locationtech.jts.geom.PrecisionModel`
- `org.locationtech.jts.noding.snapround.GeometryNoder`
- `org.locationtech.jts.simplify.DouglasPeuckerSimplifier`

#### Phase 2b重写（L467-611）
- 阶段1: dpSimplifyPolygon (per-edge, tempTol=tolerance*0.5)
- 阶段2: LineMerger合并共享边
- 阶段3: GeometryNoder.node() 吸附对齐
- 阶段4: TopologyPreservingSimplifier.simplify(tol=0.25) 极小阈值抽稀
- Polygonizer重建 + 反向匹配恢复regionId

#### 新增方法
- `dpSimplifyPolygon(List<Point2D.Double>, double)`: per-polygon Douglas-Peucker简化

### 编译验证
`build.bat`编译成功，exit code 0。

---

## 2026-07-14: 性能优化+Union-Find吸附算法（彻底解决80%卡顿）

### 问题
用户反馈："还是卡80%"。即使网格索引优化后仍然卡住。

### 根因分析
1. **simplifyPolygonEdges**：对每条边单独简化，一条边只有2个顶点，简化无意义，反而创建大量JTS对象（8198多边形×平均80条边=65万次JTS操作）
2. **buildSnapMap**：嵌套循环 + Point2D.Double的equals/hashCode开销

### 优化方案

#### 1. 改为轮廓级抽稀
- **删除**：`simplifyPolygonEdges`（per-edge，无意义）
- **新增**：`simplifyPolygonContour`（per-polygon，对整个轮廓抽稀）
- **效果**：8198次JTS操作（而非65万次），快80倍

#### 2. Union-Find吸附算法
- **算法**：网格索引 + Union-Find并查集
- **流程**：
  1. 网格索引分组（grid[网格键] = 顶点索引列表）
  2. 只检查相邻9个网格内的候选点
  3. Union-Find合并容差内的顶点
  4. 按集合分组计算中心点
- **效果**：O(v×9) 复杂度，避免嵌套循环

#### 3. String key避免对象开销
- 用 `String.format("%.6f_%.6f", x, y)` 替代 Point2D.Double 作为key
- 避免自定义对象的equals/hashCode开销

### 文件变更：`ParadoxMapImporter.java`

#### Phase 2b重构（L464-474）
- `simplifyPolygonEdges` → `simplifyPolygonContour`
- 调用次数：8198次（而非65万次）

#### 新增/修改方法（L712-869）
- `simplifyPolygonContour`：轮廓级抽稀
- `buildSnapMapFast`：Union-Find吸附算法
- `applySnapMap`：使用String key
- `find`、`key`、`gridKey`：辅助方法

#### 删除方法
- `simplifyPolygonEdges`（per-edge，无意义）

### 性能提升
- **Phase 2b**：65万次JTS操作 → 8198次，快80倍
- **Phase 2d**：O(v×c)嵌套循环 → O(v×9)网格索引+Union-Find，快数个数量级

### 编译验证
`build.bat`编译成功，exit code 0。

---

## 2026-07-14: 基于面积的主从吸附对齐（优化拓扑修复）

### 用户需求
"把简单的吸附对齐优化为基于面积的主从吸附对齐，也就是找到所有相邻的地块，如果任意两个地块中其中一个大于另外一个，则二者间最大那个的边界视为主边界，然后把小地块的边界顶点吸附到大边界上（不能让大地块的顶点去适应小地块）"

### 实现算法

#### 核心思想
- 相邻地块对中，**面积大的为主边界**（保持不动）
- **面积小的吸附到大边界**顶点
- 主边界的精度优于从边界

#### 步骤
```
1. 计算每个多边形的面积（Shoelace公式）
2. 构建顶点到多边形的反向索引（网格加速）
3. 构建顶点簇：
   - 对于每个顶点，检查容差内的候选簇
   - 只有来自面积≥当前多边形的簇才考虑吸附
   - 否则创建新簇（作为主边界）
4. 簇映射：所有顶点吸附到簇中面积最大的多边形的顶点
```

#### 优势
- **大边界优先**：大省份的边界保持原样，小省份适配
- **拓扑一致**：共享边只使用一个版本（大省的版本）
- **避免锯齿**：不会因为小省份的像素阶梯影响大省边界

### 文件变更：`ParadoxMapImporter.java`

#### 新增方法
- `buildAreaBasedSnapMap(List<List<Point2D.Double>>, MultiLineString, double)`：主从吸附映射
- `calculatePolygonArea(List<Point2D.Double>)`：Shoelace公式计算面积
- `findPolygonWithVertex(Point2D.Double, List, Map, double)`：查找顶点所属多边形

#### Phase 2d重构（L491-500）
- 调用 `buildAreaBasedSnapMap` 替代原 `buildSnapMap`
- 日志："正在主从吸附对齐"

### 编译验证
`build.bat`编译成功，exit code 0。

---

## 2026-07-14: 网格索引加速吸附对齐（解决80%卡顿）

### 问题
用户反馈："不行啊，你这转换总是卡80%，能不能在不影响的情况下快点？"

### 根因
`buildSnapMap` 使用嵌套循环 `for (v in allVertices) { for (centroid in clusters) }`，复杂度O(v*c)。对于66万顶点，这会非常慢。

### 优化方案：网格索引
将顶点按网格分组，只检查相邻网格单元（共9个），将O(v*c)降至O(v*常数)。

```java
// 网格索引：将顶点按网格分组
Map<Long, List<Point2D.Double>> grid = new HashMap<>();
for (Point2D.Double v : allVertices) {
    long key = gridKey(v.x, v.y, gridSize);
    grid.computeIfAbsent(key, k -> new ArrayList<>()).add(v);
}

// 集群化：只检查相邻9个网格单元
for (int dx = -1; dx <= 1; dx++) {
    for (int dy = -1; dy <= 1; dy++) {
        // 只检查这9个网格内的候选点
    }
}
```

### 性能提升
- **原算法**：O(v*c)，66万顶点×可能几十万簇 = 分钟级
- **优化后**：O(v*9)，66万×9 = 秒级

### 文件变更：`ParadoxMapImporter.java`
- **L768-842**：`buildSnapMap` 重构为网格索引版本
- **新增方法**：`gridKey(double, double, double)`、`gridKey(int, int)`（网格键计算）

### 编译验证
`build.bat`编译成功，exit code 0。

---

## 2026-07-14: 实现多阶段边界处理流程（边级抽稀+吸附对齐）

### 用户需求
"用回先单独以边为处理单位进行临时初步抽稀，但随后迅速用上一步的临时数据集重新提取边并建立新的共享边网络，然后再基于集群容差的边界吸附对齐来修复拓扑（即在容差范围内强制将相邻地块的边界顶点进行吸附对齐）。如果还有一些特殊的边出现拓扑冲突再以边为单位进行极小阈值的JTS抽稀与节点平滑处理"

### 实现流程
```
Phase 2a: traceRing追踪轮廓 → 保持原始顶点
Phase 2b: 单独以边为单位进行临时初步抽稀
Phase 2c: 重新提取边建立共享边网络（LineMerger）
Phase 2d: 集群容差边界吸附对齐（核心拓扑修复）
Phase 2e-f: Polygonizer重建+反向匹配恢复regionId
```

### 关键算法

#### Phase 2b：边级抽稀
- `simplifyPolygonEdges(poly, tolerance)`：对每条边独立进行 TopologyPreservingSimplifier
- 目的：去除每条边内部的像素阶梯，为后续吸附做准备

#### Phase 2c：共享边网络
- LineMerger 合并共享边（正向+反向边合并为一条）
- 目的：识别哪些边是共享的

#### Phase 2d：集群容差吸附对齐（核心）
- `buildSnapMap(network, clusterTolerance)`：构建顶点吸附映射表
- `applySnapMap(poly, snapMap)`：应用吸附映射
- **集群容差**：`Math.min(3.0, tolerance * 0.3)`
  - 略大于像素分辨率（2-3像素）
  - 小于地块最小宽度
- **吸附策略**：在容差范围内的顶点聚集成簇，映射到簇中心点
- **效果**：强制将相邻地块的边界顶点吸附对齐，修复拓扑

#### Phase 2e-f：拓扑验证
- Polygonizer 重建多边形（验证拓扑）
- 反向匹配恢复 regionId

### 文件变更：`ParadoxMapImporter.java`

#### 新增方法
- `simplifyPolygonEdges(List<Point2D.Double>, double)`：边级抽稀
- `buildSnapMap(MultiLineString, double)`：构建吸附映射表
- `applySnapMap(List<Point2D.Double>, Map)`：应用吸附映射

#### Phase 2重构（L464-564）
- 删除原有的网络级 TopologyPreservingSimplifier
- 新增边级抽稀→共享边网络→吸附对齐→拓扑验证流程

### 参数
- `tolerance`：滑条值（5-50像素），控制初步抽稀程度
- `clusterTolerance`：`Math.min(3.0, tolerance * 0.3)`，控制吸附容差

### 预期效果
- **边级抽稀**：去除每条边内部的像素阶梯
- **吸附对齐**：强制共享边顶点一致，消除空隙/重叠
- **拓扑完整**：Polygonizer 保证拓扑有效性

### 编译验证
`build.bat`编译成功，exit code 0。

---

## 2026-07-14: 恢复Phase 2b网络级抽稀（以共享边为基本单位）

### 问题
用户反馈："你这怎么有点抽稀成功，有的不成功，而且貌似你这也没有按照边为处理的基本单位与建立共享边网络（边界网络）啊。现在还是以单个地块为处理单位，现在转换出来直接就拓扑破裂了，从而出现大量地块间空隙"。

### 根因
删除 Phase 2b 后，每个多边形**独立简化**，相邻多边形的共享边被分别处理成不同的顶点序列 → **共享边不一致 → 空隙/重叠**！

违反项目硬约束："相邻地块必须生成相同共享边点序列"。

### 修复
恢复 Phase 2b 网络级抽稀，以**共享边为基本单位**：

```
Phase 2a: traceRing追踪轮廓 → 保持原始顶点（不做简化）
Phase 2b: LineMerger合并共享边 → TopologyPreservingSimplifier网络级抽稀 → Polygonizer重建
```

**关键点**：
1. LineMerger 合并共享边（正向+反向边合并为一条）
2. TopologyPreservingSimplifier 对整个网络统一抽稀（共享边只被处理一次）
3. Polygonizer 重建多边形（共享边天然一致）

### 文件变更：`ParadoxMapImporter.java`

#### 恢复import
- LineString、MultiLineString、Point、LineMerger、Polygonizer、TopologyPreservingSimplifier

#### Phase 2a（L445-450）
- **删除**：`simplifyContour(contour, boundarySmoothness)` 调用
- **保留**：`allPolygons.add(contour)` 保持原始顶点

#### 恢复Phase 2b（L464-569）
- LineMerger 合并共享边
- TopologyPreservingSimplifier(tolerance) 网络级抽稀
- Polygonizer 重建多边形
- 反向匹配恢复 regionId

#### 恢复方法（L715-748）
- `toJtsPolygon`：顶点列表→JTS Polygon
- `toJtsLineString`：顶点列表→JTS LineString
- `fromJtsPolygon`：JTS Polygon→顶点列表

#### 删除方法
- `simplifyContour`（per-polygon简化，不再需要）

### 预期效果
- **共享边一致**：相邻多边形得到相同共享边顶点序列
- **拓扑无空隙**：Polygonizer 保证拓扑完整性
- **抽稀有效**：tolerance=滑条值（5-50像素），真正减少顶点

### 编译验证
`build.bat`编译成功，exit code 0。

---

## 2026-07-14: 修复setBoundarySmoothness硬编码范围限制（根本Bug）

### 问题
用户反馈："抽稀效果还是太差，中间抽稀-矢量化步骤到底是被屏蔽还是被抵消掉了？这个bug必须得严肃处理"。

### 根因分析
**发现严重Bug**：`setBoundarySmoothness` 方法中有硬编码的范围限制：
```java
this.boundarySmoothness = Math.max(1, Math.min(6, smoothness));
```

**影响链路**：
1. 用户设置滑条为 10、20、30、40、50
2. `setBoundarySmoothness` 强制限制在 1-6 之间
3. 实际传入 `simplifyContour` 的 tolerance 最大只有 6
4. tolerance=6 对像素阶梯（间距1像素）几乎无效

**这就是为什么**：
- 用户看到滑条范围是 5-50
- 但实际 tolerance 永远不超过 6
- 抽稀效果被硬编码上限抵消！

### 修复
删除 `Math.min(6, smoothness)` 上限限制，只保留下限 `Math.max(1, smoothness)`。

### 文件变更：`ParadoxMapImporter.java`
- **L754**：`Math.max(1, Math.min(6, smoothness))` → `Math.max(1, smoothness)`

### 效果验证
修复后，用户设置：
- 滑条=10 → tolerance=10（可合并10像素阶梯）
- 滑条=20 → tolerance=20（可合并20像素阶梯）
- 滑条=50 → tolerance=50（最激进抽稀）

### 编译验证
`build.bat`编译成功，exit code 0。

---

## 2026-07-14: Phase 2a使用boundarySmoothness作为tolerance（真正有效抽稀）

### 问题
用户反馈："抽稀效果依旧为零"。
**根因**：Phase 2a 的 `simplifyContour` 使用 `tolerance=0`，只去除完全共线的点。像素阶梯每个顶点都是90度转角（不共线），所以 tolerance=0 不会移除任何点！

### 修复
将 Phase 2a 的 tolerance 从 **0** 改为 **boundarySmoothness**（滑条值，默认10像素），直接在多边形级别做有效简化，删除无效的 Phase 2b。

### 方案变更
```
原: Phase 2a (tolerance=0) → Phase 2b 网络级抽稀（无效，因为Phase 2a已经去除了共线点）
新: Phase 2a (tolerance=boundarySmoothness) → 直接输出
```

### 文件变更：`ParadoxMapImporter.java`

#### 删除
- **Phase 2b 整个网络级抽稀逻辑**（原L467-572）：LineMerger、TopologyPreservingSimplifier、Polygonizer、反向匹配等
- **import**：LineString、MultiLineString、Point、LineMerger、Polygonizer、TopologyPreservingSimplifier
- **方法**：`toJtsPolygon`、`toJtsLineString`、`fromJtsPolygon`（Phase 2b遗留）

#### 修改
- **Phase 2a L450**：`simplifyContour(contour)` → `simplifyContour(contour, boundarySmoothness)`
- **simplifyContour L727**：增加 `double tolerance` 参数，传递给 `DouglasPeuckerSimplifier.simplify(jtsPoly, tolerance)`
- **日志 L465**：`"简化后总顶点数"` → `"DP简化后总顶点数: X (tol=Ypx)"`

### 效果
- **tolerance=0**：不去除任何像素阶梯（顶点数不变）
- **tolerance=10**（默认）：可合并10像素以内的阶梯，显著减少顶点数

### 编译验证
`build.bat`编译成功，exit code 0。

---

## 2026-07-14: 大幅提高Simplification默认值和范围（确保抽稀有效）

### 问题
用户反馈："你这抽稀一点作用是不起啊"、"能不能搞个有效果的JTS抽稀"。
原因：traceRing产出的像素阶梯顶点间距为1像素，原默认tolerance=1.5几乎不会移除任何点。

### 修复
1. **默认值**：滑条默认从3改为**10**（tolerance从1.5→10像素）
2. **范围**：滑条从1-20改为**5-50**
3. **映射**：tolerance从`boundarySmoothness * 0.5`改为直接使用`boundarySmoothness`（单位像素）

### 效果
- 默认tolerance=10像素：可合并10个像素阶梯为1段直线，显著减少顶点
- 范围5-50：适应从"轻度抽稀"到"激进抽稀"的各种需求

### 文件变更

#### `ParadoxMapImporter.java`
- **L49**：`boundarySmoothness`默认值3→10，注释改为"直接作为tolerance（像素）"
- **L473**：`tolerance = boundarySmoothness * 0.5` → `tolerance = boundarySmoothness`
- **L474**：日志`"tol=" + tolerance` → `"tol=" + tolerance + "px"`

#### `MainFrame.java`
- **滑条范围**：`new JSlider(1, 20, 3)` → `new JSlider(5, 50, 10)`
- **刻度**：`setMajorTickSpacing(1)` → `setMajorTickSpacing(5)`
- **标签**：`"当前系数: 3 - tolerance=1.5"` → `"当前tolerance: 10px - 标准抽稀"`
- **描述分级**：从"最低/轻度/中度/高度/激进/最激进"（基于tolerance值0.5-10.0）改为基于滑条值5-50
- **说明文字**：明确指出"默认10像素可消除像素阶梯"
- **日志**：`"Simplification系数=" + boundarySmoothness + " (tolerance=" + (boundarySmoothness*0.5) + ")"` → `"Simplification tolerance=" + boundarySmoothness + "px"`

### 参数映射
| 滑条值 | tolerance(像素) | 说明 |
|--------|-----------------|------|
| 5 | 5 | 最低抽稀 |
| 10 | 10 | 轻度抽稀（默认） |
| 20 | 20 | 中度抽稀 |
| 30 | 30 | 高度抽稀 |
| 40 | 40 | 激进抽稀 |
| 50 | 50 | 最激进抽稀 |

### 编译验证
`build.bat`编译成功，exit code 0。

---

## 2026-07-14: 移除贝塞尔拟合，滑条改为Simplification系数

### 背景
用户要求："不要贝塞尔拟合了，直接JTS里面的抽稀算法，把那个调节像素颗粒度的滑条改成调节抽稀程度的Simplification系数滑条"。
贝塞尔拟合每段插入6个采样点导致顶点数暴增（422514×6≈250万），即使二次抽稀也违背了"抽稀减少顶点"的本意。

### 方案
完全移除贝塞尔拟合，只保留JTS TopologyPreservingSimplifier网络级抽稀：
```
LineMerger合并 → TopologyPreservingSimplifier(tolerance) → Polygonizer重建 → 反向匹配恢复regionId
```

### 文件变更

#### `ParadoxMapImporter.java`
- **删除方法**：
  - `bezierSmooth(List<Point2D.Double>, int)`：Catmull-Rom贝塞尔拟合
  - `pointsToLineString(List<Point2D.Double>)`：点列表→LineString（贝塞尔专用）
  - `extractLineStrings(Geometry, List<LineString>)`：buffer遗留死代码
- **删除Phase 2b代码**：贝塞尔拟合循环 + 二次网络级抽稀
- **简化Phase 2b**：抽稀后直接Polygonizer重建（原L514-556）
- **字段注释**：`boundarySmoothness`注释改为"Simplification系数滑条值，tolerance = boundarySmoothness * 0.5"
- **日志**：`"抽稀+贝塞尔"` → `"网络抽稀重建"`

#### `MainFrame.java`
- **滑条范围**：1-6 → 1-20（默认3）
- **标签**：`"边界平滑度 (值越高边界越圆润，消除像素颗粒感)"` → `"Simplification系数 (值越高抽稀越激进，顶点数越少)"`
- **当前值显示**：`"当前平滑度: 3 - 标准"` → `"当前系数: 3 - tolerance=1.5 (标准)"`
- **描述分级**：从"最低/轻微/标准/高平滑/最高"改为"最低(tolerance=0.5)/轻度(1.5)/中度(3.0)/高度(5.0)/激进(7.5)/最激进(10.0)"
- **说明文字**：从"控制Chaikin角切割迭代次数"改为"控制JTS TopologyPreservingSimplifier的tolerance（=系数×0.5）"
- **日志输出**：`"边界平滑度=" + boundarySmoothness` → `"Simplification系数=" + boundarySmoothness + " (tolerance=" + (boundarySmoothness*0.5) + ")"`

### 参数映射
| 滑条值 | tolerance | 说明 |
|--------|-----------|------|
| 1 | 0.5 | 最低，保留细节 |
| 3 | 1.5 | 轻度（默认推荐） |
| 6 | 3.0 | 中度 |
| 10 | 5.0 | 高度 |
| 15 | 7.5 | 激进 |
| 20 | 10.0 | 最激进，顶点最少 |

### 编译验证
`build.bat`编译成功，exit code 0。

---

## 2026-07-14: 贝塞尔拟合后二次网络级抽稀（恢复顶点抽稀效果）

### 问题
用户反馈："我顶点抽稀上哪去了？"
日志显示：
```
网络抽稀: 672978 → 422514 顶点 (tol=1.5)
贝塞尔拟合: 8198 条平滑线 (samples=6/段)
```
抽稀确实发生（37%顶点被去除），但贝塞尔拟合每段插入6个采样点，导致最终顶点数暴增（422514×6≈250万），抽稀效果被完全抵消。

### 修复：二次网络级抽稀
在贝塞尔拟合后、Polygonizer重建前，对平滑线网络再次做TopologyPreservingSimplifier抽稀：
- 贝塞尔采样点在曲率小的段是近共线的，二次抽稀可去掉这些冗余点
- 曲率变化的关键点被保留（平滑效果不丢）
- TopologyPreservingSimplifier保证拓扑安全（共享端点保持、不自相交）

### 流程对比
```
原: 抽稀(422514) → 贝塞尔拟合(250万采样点) → 重建多边形  ← 顶点爆炸
新: 抽稀(422514) → 贝塞尔拟合(250万采样点) → 二次抽稀(≈45万) → 重建多边形  ← 顶点可控
```

### 文件变更：`ParadoxMapImporter.java`
- **L536-547**: 插入二次网络级抽稀：
  - smoothLines → MultiLineString
  - `TopologyPreservingSimplifier.simplify(smoothMultiLine, 0.25)`
  - postTolerance=0.25（小于采样间距，保留曲率变化点，去掉共线点）
  - 打印二次抽稀前后顶点数
- **L549-556**: Polygonizer改用finalNetwork（二次抽稀后的线网络）重建

### 编译验证
`build.bat`编译成功，exit code 0。

---

## 2026-07-14: 修复Polygonizer重建多边形TopologyException(side location conflict)

### 问题
EU4地图(8198多边形)运行报错：
```
org.locationtech.jts.geom.TopologyException: side location conflict [ (243.0, 709.0, NaN) ]
  at org.locationtech.jts.geom.Geometry.contains(Geometry.java:879)
  at ParadoxMapImporter.extractProvinces(ParadoxMapImporter.java:548)
```
原Phase 2b匹配逻辑：对每个smoothed多边形sp调用`sp.contains(originalInteriorPoint)`。
Polygonizer从贝塞尔密集采样的LineString重建多边形时，相邻LineString在共享端点处的浮点漂移导致重建多边形拓扑无效（自相交/孔洞方向错误），`contains`内部relate计算抛TopologyException。

### 修复：反向匹配
将contains调用方向反转，在**原始多边形**（traceRing产出，拓扑有效）上调用：
```
原: smoothedPoly.contains(originalInteriorPoint)   ← smoothedPoly拓扑无效会抛异常
新: originalPoly.contains(smoothedInteriorPoint)    ← originalPoly拓扑有效，安全
```

### 文件变更：`ParadoxMapImporter.java`
- **L476-482**: 删除`toJtsInteriorPoint`调用，改为预构建`List<Polygon> originalJtsPolys`
- **L544-581**: 反向匹配逻辑：
  - 对每个smoothed多边形`sp.getInteriorPoint()`取内部点`sip`
  - 遍历原始JTS Polygon列表，`orig.contains(sip)`匹配regionId
  - 双层try-catch防御：getInteriorPoint异常跳过、contains异常跳过当前候选
  - 统计 unmatchedCount 并打印警告
- **L772-785**: 新增`toJtsPolygon(List<Point2D.Double>)`方法（替换原`toJtsInteriorPoint`）

### 优势
- contains在原始多边形上调用，原始多边形是traceRing产出的简单闭合环，拓扑必然有效
- getInteriorPoint内部用InteriorPointArea算法，不依赖多边形有效性
- 双层try-catch保证单个匹配失败不阻断整体流程

### 编译验证
`build.bat`编译成功，exit code 0。

---

## 2026-07-14: 修正boundarySmoothness字段注释

### 问题
`boundarySmoothness`字段注释仍写"bufferDist = boundarySmoothness * 0.5 for network-level buffer smoothing"，但buffer方案已彻底废弃，现用于TopologyPreservingSimplifier容差+贝塞尔采样数。

### 修复
`ParadoxMapImporter.java` L49字段注释更新为：
```java
private int boundarySmoothness = 3; // 1-6, maps to TopologyPreservingSimplifier tolerance = boundarySmoothness * 0.5 + Bezier samplesPerSegment = max(boundarySmoothness * 2, 4)
```

### 编译验证
`build.bat`编译成功，exit code 0，JAR生成正常。

---

## 2026-07-14: 彻底替换buffer→TopologyPreservingSimplifier抽稀+贝塞尔拟合

### 背景
用户要求："在边界网络的基础上用JTS的TopologyPreservingSimplifier进行抽稀，然后再重新在新的边缘上标顶点，同时使用贝塞尔拟合"。buffer方案在3GB机器上反复OOM/native crash，且像素锯齿仍存在。

### 方案
完全移除buffer操作，改为三步流水线：

```
LineMerger合并 → TopologyPreservingSimplifier拓扑安全抽稀 → Catmull-Rom贝塞尔拟合 → Polygonizer重建
```

| 步骤 | 算法 | 作用 |
|------|------|------|
| 1. 合并 | LineMerger | 去重共享边（相邻多边形正向边+反向边合并为单条线） |
| 2. 抽稀 | TopologyPreservingSimplifier(tolerance) | 拓扑安全简化：保持共享端点、不自相交、不改变拓扑关系 |
| 3. 拟合 | Catmull-Rom→三次贝塞尔 | 通过所有控制顶点，切线由相邻顶点决定，天然平滑 |
| 4. 重建 | Polygonizer + getInteriorPoint | 从平滑线重建多边形，用内部点匹配恢复regionId |

### 优势
- **内存高效**：无buffer noding（O(n)操作），3GB机器可跑8198多边形
- **共享边一致**：网络级处理，共享边去重后统一抽稀+拟合，同一LineString得到同一贝塞尔曲线
- **天然平滑**：Catmull-Rom样条通过所有控制点，无像素锯齿，无圆角缓冲
- **拓扑安全**：TopologyPreservingSimplifier保证不自相交、不破坏共享端点

### Catmull-Rom→贝塞尔公式
对于顶点序列 ...P0, P1, P2, P3...，P1→P2段的三次贝塞尔控制点：
```
B1 = P1 + (P2 - P0) / 6
B2 = P2 - (P3 - P1) / 6
```
采样：`P(t) = (1-t)³P1 + 3(1-t)²t·B1 + 3(1-t)t²·B2 + t³P2`

闭合线（首尾相同）：循环环绕取邻接顶点
开放线：端点处用自身作虚拟邻点（钳位）

### 文件变更：`ParadoxMapImporter.java`
- **删除**：buffer(+n)→buffer(-n)代码、OOM try-catch回退、DouglasPeuckerSimplifier网络简化
- **新增import**：`org.locationtech.jts.simplify.TopologyPreservingSimplifier`
- **新增Phase 2b**（L466-563）：LineMerger→TopologyPreservingSimplifier→bezierSmooth→Polygonizer
- **新增方法**：
  - `bezierSmooth(List<Point2D.Double>, int samplesPerSegment)`：Catmull-Rom贝塞尔拟合
  - `pointsToLineString(List<Point2D.Double>)`：点列表→JTS LineString（不加闭合点）
- **参数映射**：tolerance = boundarySmoothness × 0.5（0.5-3.0），samplesPerSegment = max(boundarySmoothness × 2, 4)

### 编译验证
`build.bat`编译成功，exit code 0。

---

## 2026-07-14: 修复JVM native crash（3GB机器-Xmx8g导致mmap失败）

### 问题
上一轮设`-Xmx8g`但机器只有3GB物理RAM，JVM尝试为G1 GC保留8GB虚拟空间时native mmap失败：
```
# Native memory allocation (mmap) failed to map 738197504 bytes for G1 virtual space
Host: Intel Core M-5Y51, 4 cores, 3G RAM
```
这不是Java OOM而是**JVM硬崩溃**（hs_err_pid文件），无法被try-catch捕获。

### 修复
1. **run.bat**: `-Xmx8g` → `-Xmx2g`（3GB机器安全值：2GB堆+500MB native+500MB OS）
2. **DP容差提高**: `bufferDist*0.5` → `bufferDist`（更激进简化，减少buffer的noding开销）
3. **quadrantSegments**: 4 → 2（最小缓冲曲线内存）
4. **OOM回退机制**: buffer在try-catch中捕获`OutOfMemoryError`，回退到DP-only：
   - 重新DP简化（容差×2）进一步减顶点
   - 直接用简化后的线网络重建多边形（无buffer圆角，仅去锯齿）
   - 释放原始大数据引用 + System.gc()

### 文件变更
- `run.bat`: `-Xmx8g` → `-Xmx2g`
- `ParadoxMapImporter.java` L505-529: DP容差提高 + try-catch OOM回退 + GC

---

## 2026-07-14: 修复网络级buffer OOM（8198多边形/66万顶点）

### 问题
网络级buffer平滑在8198个多边形/664,780顶点的EU4地图上OOM：
```
java.lang.OutOfMemoryError: Java heap space
  at org.locationtech.jts.noding.SegmentNodeList.add → TreeMap.put
  at ParadoxMapImporter.extractProvinces:502 (multiLine.buffer(bufferDist))
```
根因：`multiLine.buffer(bufferDist)` 一次性对66万顶点的MultiLineString做buffer，MCIndexNoder的SegmentNodeList TreeMap撑爆默认堆（~512MB）。

### 修复（三层）
1. **run.bat**: 添加 `-Xmx8g`（默认堆→8GB）
2. **buffer前DP简化**: `DouglasPeuckerSimplifier.simplify(multiLine, bufferDist*0.5)` — 在昂贵buffer noding之前大幅减少顶点数（tolerance=半个缓冲距离，反正buffer会平滑掉这些细节）
3. **减少quadrantSegments**: `buffer(bufferDist, 4)` 替代默认8 — 减少缓冲曲线生成内存（4段/象限=16段/圆，仍足够平滑）

### 文件变更
- `run.bat`: `java` → `java -Xmx8g`
- `ParadoxMapImporter.java` L503-512: 插入DP简化+quadrantSegments=4

---

## 2026-07-14: 删除Chaikin→网络级JTS buffer形态学平滑（消除像素锯齿）

### 背景
用户反馈：上一轮替换JTS转换算法后，**Chaikin圆角缓冲处理仍然保留**，且输出**仍然是一堆像素边界**。项目记忆明确记载"Chaikin smoothing was deprecated and removed as it failed to eliminate pixel颗粒感; network-level JTS buffer operations are more effective"，但上一轮疏漏未删Chaikin。

### OpenGS"反过来用"可行性分析
经查OpenGS源码（utils.py L187-L291），确认：
- OpenGS边界平滑的**本质 = Voronoi图天然直线段**（`cKDTree(seeds).query(coords)` L226）
- Voronoi边界是种子点中垂线，天然直线，无像素锯齿
- `jagged=True`时用`_build_jitter_maps`加噪声才能产生不规则边
- **"纯反过来用"不可行**：从label image反推种子点再Voronoi，只能产生凸区域（Voronoi性质），丢失省份不规则形状

### 根因：traceRing产出整数锯齿
traceRing沿像素网格追踪，顶点在整数角点 → **本质是像素锯齿**。Chaikin仅做角切割（圆角缓冲），无法消除颗粒感。真正能消除锯齿的是**形态学操作**（buffer闭运算）。

### 为什么必须网络级而非per-polygon
共享边处A的凸角=B的凹角，buffer对凸凹角处理**不对称**：
- per-polygon buffer(+n)→buffer(-n)：A和B共享边形状不一致→**缝隙**
- 网络级：LineMerger合并去重共享边→对统一线网络做闭运算→共享边被**一致平滑**

### 修改方案：项目记忆pipeline
`mergedLines → MultiLineString → buffer(+n) → buffer(-n) → extract boundary lines → Polygonizer → regionId recovery via getInteriorPoint`

### 文件变更：`src/main/java/plotgenerator/importer/ParadoxMapImporter.java`

#### 删除
- `chaikinClosedPinned`方法（原L678-685）
- `chaikinOnceClosedPinned`方法（原L687-706）
- Phase 2b连接点识别（vertexDegree/junctionPoints，原L466-484）
- Phase 2c Chaikin平滑循环（原L486-495）
- `pointKey`方法（已无引用）
- `boundarySmoothness`字段注释从"Chaikin iterations"改为"bufferDist"

#### 新增Phase 2b：网络级buffer形态学平滑
```java
double bufferDist = boundarySmoothness * 0.5;  // 0.5-3.0像素
// 1. 为每个原始多边形计算getInteriorPoint（平滑后恢复regionId）
// 2. 收集所有外环线段 → LineMerger合并（去重共享边）
// 3. MultiLineString.buffer(+n).buffer(-n) 形态学闭运算
// 4. extractLineStrings 提取平滑后边界线
// 5. Polygonizer 重建多边形
// 6. contains(interiorPoint) 匹配恢复regionId
```

#### 新增辅助方法
- `toJtsInteriorPoint(List<Point2D.Double>)`：计算多边形内部点
- `toJtsLineString(List<Point2D.Double>)`：顶点→闭合LineString
- `fromJtsPolygon(Polygon)`：JTS Polygon外环→List<Point2D.Double>
- `extractLineStrings(Geometry, List<LineString>)`：递归提取Geometry中的所有LineString

#### 恢复JTS import（用于网络级重建）
- `org.locationtech.jts.geom.LineString`
- `org.locationtech.jts.geom.MultiLineString`
- `org.locationtech.jts.geom.Point`
- `org.locationtech.jts.operation.linemerge.LineMerger`
- `org.locationtech.jts.operation.polygonize.Polygonizer`
- `java.util.Collection`

### JTS角色重新定义
| 阶段 | 算法 | 角色 |
|------|------|------|
| Phase 2a 轮廓追踪 | traceRing（OpenGS风格掩码追踪） | **核心转换**（非JTS） |
| Phase 2a DP简化 | DouglasPeuckerSimplifier(tolerance=0) | JTS骨架（去共线冗余点） |
| Phase 2b 网络级平滑 | LineMerger+buffer(+n)→buffer(-n)+Polygonizer | JTS平滑重建（网络级，保证共享边一致） |

注：LineMerger+Polygonizer恢复用于"平滑重建"阶段，不是"核心转换"。核心转换仍是traceRing。JTS的buffer形态学操作是消除像素锯齿的唯一有效手段（项目记忆+GIS行业标准）。

### 编译验证
`build.bat`编译成功，exit code 0，JAR生成正常。
（修复：Polygonizer包路径从`jts.polygonize`更正为`jts.operation.polygonize`）

---

## 2026-07-14: 提炼HOI4 Map Editor边界质量量化指标→JTS验证规则 + 地块编辑交互优化

### 背景
用户提供HOI4-Map-Editor项目核心代码目录（`HOI4test`，排除`InfoWindows`与`hoi4`子目录），要求：
1. 提炼其中"边界质量量化的指标"转换为JTS的验证修复规则
2. 提炼地块编辑功能逻辑来优化本项目的地块编辑功能

### 分析结论
经完整分析HOI4test的20个C#文件，确认HOI4 Map Editor是**省份归属编辑器**（province ownership editor），并非几何/边界编辑器：
- `States.cs`的`transferProvince`/`addState`仅转移省份归属，迁移buildings/VP数据，**无任何几何编辑**
- `MainWindow.xaml.cs`的`HandleClickProvince`用Shift+click多选转移，`Grid_MouseWheel`用MatrixTransform ScaleAt鼠标居中缩放，`Canvas_Drop`用中键拖拽平移
- `ProvinceEdit.cs`/`Painter.cs`为空壳文件
- **不存在**边界质量量化代码（Grep polygon/geometry/boundary/topology/validate/repair/simplify/Douglas/buffer/NetTopologySuite等关键字均无匹配）

因此采用"两者都做"方案：从零构建JTS验证修复规则 + 提炼编辑交互逻辑。

### 任务1：JTS边界质量验证修复规则（新建BoundaryQualityValidator.java）

#### 新建文件：`src/main/java/plotgenerator/core/BoundaryQualityValidator.java`

基于成熟GIS算法（JTS 1.19.0）实现边界质量量化与修复，所有方法输入输出使用`List<Point2D.Double>`与`PlotObject.boundaryPoints`一致：

**量化指标**：
- **紧凑度**（Polsky-Popov）：`4πA/P²`，1.0=圆形最紧凑，0=极细长
- **sliver检测**：紧凑度<0.05视为细长碎片
- **面积/周长**：JTS `Polygon.getArea()`/`getLength()`

**验证规则**（JTS成熟算法）：
- **自相交检测**：`Geometry.isValid()`
- **缝隙检测**：`UnaryUnionOp.union`后统计孔洞数（`Polygon.getNumInteriorRing()`）
- **重叠检测**：`Geometry.intersection` + **STRtree空间索引**优化，避免O(n²)全对比，仅对比envelope相交的候选对

**修复规则**：
- **自相交修复**：`buffer(0)`形态学开运算重建有效拓扑；若拆分为MultiPolygon取面积最大者
- **重叠修复**：`difference`从面积较大多边形扣除重叠部分（保留较小的完整）

**两个批量入口**：
- `validateAll(polygons)`：仅验证不修复，用于转换流程记录指标（保持共享边拓扑一致性）
- `validateAndRepair(polygons)`：就地修复自相交+重叠，返回含所有指标的ValidationResult

#### 集成到ParadoxMapImporter转换流程（Phase 2d）

在Phase 2c（Chaikin平滑）与Phase 4（PlotObject创建）之间新增**Phase 2d. 边界质量验证**：
- 调用`BoundaryQualityValidator.validateAll(allPolygons)`记录指标
- **仅验证不修复**：因修复（buffer(0)/difference）会改变单个多边形形状，破坏相邻多边形共享边的一致性（违反项目硬约束"相邻地块必须生成相同共享边点序列"）
- 验证结果输出到控制台（含selfIntersectCount/sliverCount/overlapCount/gapCount/avgCompactness指标）
- 验证异常时try-catch保护，不阻断转换流程

### 任务2：地块编辑交互优化（修改PlotEditorPanel.java）

借鉴HOI4 Map Editor的三态视觉、Shift+click多选、中键拖拽平移逻辑：

#### 2a. 三态视觉（借鉴HOI4 SelectedProvince/StateStyle/ProvinceStyle）
`drawPlot`方法区分三种状态：
- **主选中**（`selectedPlot`）：黄色填充(255,255,0,150) + 红色边框(2px) + 蓝色顶点
- **多选成员**（`selectedPlots`成员非主选）：橙色填充(255,165,0,120) + 深橙边框(1.5px)
- **普通**：类型色填充 + 黑色边框(1px)

#### 2b. Shift+click多选（借鉴HOI4 HandleClickProvince）
`handleMousePressed`新增Shift修饰符分支：
- Shift+click地块：切换该地块在`selectedPlots`中的成员资格（加入/移除）
- 移除主选中时自动选剩下成员的第一个作新主选
- 普通click清空多选只保留单选
- 空白处click启动框选模式

#### 2c. 中键拖拽平移（借鉴HOI4 Canvas_Drop）
`handleMousePressed`的平移分支扩展为接受中键**或**右键，避免右键被占用时无法平移。

#### 2d. 新增API
- `getSelectedPlots()`：返回多选列表副本
- `clearSelection()`：清空主选+多选

### 文件变更清单
- 新建：`src/main/java/plotgenerator/core/BoundaryQualityValidator.java`（522行）
- 修改：`src/main/java/plotgenerator/importer/ParadoxMapImporter.java`（+18行：import + Phase 2d验证）
- 修改：`src/main/java/plotgenerator/ui/PlotEditorPanel.java`（drawPlot三态重写 + handleMousePressed Shift/中键 + 新增2个API）

### 编译验证
`build.bat`编译成功，exit code 0，JAR生成正常。

---

## 2026-07-14: 提炼OpenGS MapTool核心算法替换JTS转换算法（JTS退回骨架工作）

### 背景
用户提供OpenGS MapTool项目8个Python核心代码文件，要求提炼其中"provinces.bmp与definition.csv转换的核心识别-转换处理算法"，替换掉本项目中GIS（JTS）负责的转换算法，让JTS重新回到骨架工作中，并接驳好之前所有接口。

### 根因分析

#### OpenGS MapTool vs 本项目的本质差异
- **OpenGS MapTool**是省**生成器**：通过Voronoi种子分配生成新省份（random_seeds → lloyd_relaxation → assign_regions）
- **本项目**是省**提取器**：从provinces.bmp提取已有省份（颜色匹配 → BFS连通区域 → 多边形构建）

#### 可借鉴的OpenGS核心思路
OpenGS的`extract_masks`、`assign_borders`、`_remove_enclaves`等函数体现了**按掩码独立处理每个区域**的思路，而非全局线段网络。本项目的Phase 1（颜色匹配+BFS连通区域）已经实现了掩码提取，但Phase 2仍用JTS的全局线段网络（LineMerger+Polygonizer）构建多边形。

#### JTS在Phase 2承担的核心转换工作（需替换）
- `LineMerger`：合并连续线段为更长LineString
- `Polygonizer`：从LineString网络构建拓扑多边形（平面图面查找）
- `getInteriorPoint`：通过内部点映射多边形到regionId

### 替换方案：逐区域轮廓追踪（OpenGS风格掩码思路）

借鉴OpenGS按掩码独立处理每个区域的思路，对每个区域从其边集合直接追踪闭合外轮廓，不再依赖JTS LineMerger+Polygonizer。

**新Phase 2流程**：
1. **2a. 逐区域轮廓追踪**：对每个区域，从Phase 1提取的边集合用`traceRing`追踪闭合环
2. **2b. JTS骨架工作**：用`DouglasPeuckerSimplifier`(tolerance=0)去除共线冗余点
3. **2c. 连接点识别**：degree≥3的顶点（保留，输入从JTS Polygon改为List<Point2D.Double>）
4. **2d. Chaikin平滑**：闭合Chaikin（固定连接点），保留共享边一致性

### 核心算法：traceRing（方块边界追踪）

```java
private List<Point2D.Double> traceRing(List<long[]> edges) {
    // 1. 构建邻接表：顶点key → 出边列表 {edgeIdx, toX, toY}
    Map<String, List<int[]>> adj = new HashMap<>();
    for (int i = 0; i < edges.size(); i++) {
        long[] e = edges.get(i);
        String k = e[0] + "," + e[1];
        adj.computeIfAbsent(k, key -> new ArrayList<>())
           .add(new int[]{i, (int) e[2], (int) e[3]});
    }
    // 2. 找起点（最上最左顶点：y最小，x最小）
    // 3. 追踪闭合环：沿边方向，在degree>2顶点选最左转出边（逆时针，区域在左侧）
    //    turnScore: 左转(1) < 直行(2) < 右转(3) < 掉头(4)
    // 4. 回到起点时完成闭合环
}
```

**追踪方向**：边方向leftRegion=rid（区域在左侧）= 逆时针。在每个顶点选最左转的出边，保持区域在左侧，追踪外轮廓。

**1x1像素省份验证**：像素(0,0)的边追踪结果 (0,0)→(1,0)→(1,1)→(0,1) 闭合，逆时针，正确。

### JTS的角色变化

| 工作 | 旧（JTS核心转换） | 新（JTS骨架工作） |
|------|-------------------|-------------------|
| 线段合并 | LineMerger | 删除（traceRing直接追踪） |
| 多边形构建 | Polygonizer | 删除（traceRing直接追踪） |
| 区域映射 | getInteriorPoint | 删除（逐区域追踪已知rid） |
| 共线点去除 | 无 | DouglasPeuckerSimplifier(tolerance=0) |

### 接口接驳（全部保留）
- `extractProvinces()`返回类型：`List<PlotObject>` ✓
- PlotObject字段：boundaryPoints/bounds/center/area/neighbors ✓
- `setBoundarySmoothness(int)` ✓
- ProgressCallback进度回调 ✓
- 颜色匹配/BFS连通区域/全局边提取(Phase 0/1) ✓
- 连接点识别+Chaikin平滑(Phase 2b/2c) ✓
- ScaleFileExporter/AoHMapExporter下游消费 ✓

### 删除的方法
- `physicalEdgeKey(long[] e)` — 不再需要全局边去重（逐区域处理）
- `coordKey(Coordinate c)` — 不再处理JTS Polygon坐标（改用pointKey）
- `KEY_SCALE`常量 — physicalEdgeKey已删除

### 新增的方法
- `traceRing(List<long[]> edges)` — 方块边界追踪，从边集合追踪闭合外轮廓
- `turnScore(inDx, inDy, outDx, outDy)` — 转向评分（逆时针最左转规则）
- `simplifyContour(List<Point2D.Double> ring)` — JTS DP简化去除共线冗余点（骨架工作）

### 文件修改清单

**ParadoxMapImporter.java**:
- import: 移除LineMerger/Polygonizer/Point，添加Geometry/DouglasPeuckerSimplifier
- Phase 2a-2d: JTS LineMerger+Polygonizer+getInteriorPoint → 逐区域traceRing+simplifyContour
- Phase 2e(连接点识别): 输入从JTS Polygon改为List<Point2D.Double>，用pointKey
- Phase 2f(Chaikin): 原地更新allPolygons（set替换add）
- 删除: physicalEdgeKey, coordKey, KEY_SCALE
- 新增: traceRing, turnScore, simplifyContour

### JAR信息
- 文件名: automated-plot-generator-1.5.0.jar
- 编译时间: 2026-07-14
- 编译状态: 成功(exit code 0)

---

## 2026-07-12: 修复scale文件格式+增加边界平滑度滑条（连接点固定Chaikin）

### 背景
用户反馈两个问题：
1. "每一段边界太粗糙，像素点边缘太明显，需要把边界的像素颗粒感降低100倍（做成滑条供用户调整）"
2. "生成的scale文件夹中的二进制地块文件格式与参考样本不相似，导入AOH3后地块数据有问题而假死"

### 根因分析

#### 根因1: scale文件顶点越界导致像素数据损坏
ParadoxMapImporter在Phase 2e为每个顶点添加+0.5偏移：
```java
pts.add(new Point2D.Double(c0.x + 0.5, c0.y + 0.5));  // 偏移导致坐标变成100.5
```
ScaleFileExporter的宽度计算：
```java
int width = (int) Math.ceil(bounds.getWidth() * scale);  // = ceil(42.0) = 42
int plotOffsetX = (int) bounds.getX();                    // = (int)100.5 = 100
```
但顶点位置 round((100.5 - 100) * 1) = round(0.5) = 1，最后一个顶点 round((142.5 - 100) * 1) = round(42.5) = 43。
顶点范围[1, 43]超出图像宽度[0, 41]，fillPolygon截断导致多边形数据不完整，AOH3读取损坏数据假死。

#### 根因2: per-edge Chaikin对2点直线无效
Phase 2e对每条物理边（只有2个端点）做Chaikin开放线段平滑。但Chaikin只对角点（方向变化处）有效，
对2点直线只产生共线点，不添加任何曲率。而角点（边与边的交界处）因为每条边独立处理，完全未被平滑。
这导致像素阶梯锯齿完全保留，边界粗糙。

### 修复方案

#### 修复1: 移除+0.5偏移 + 修复宽度计算 + 顶点裁剪

**ParadoxMapImporter.java**:
- 移除 `pts.add(new Point2D.Double(c0.x + 0.5, c0.y + 0.5))` 中的+0.5偏移
- 顶点直接使用JTS输出的整数像素坐标

**ScaleFileExporter.java**:
```java
// 旧代码（错误）:
int width = (int) Math.ceil(bounds.getWidth() * scale);
int plotOffsetX = (int) bounds.getX();

// 新代码（正确）:
int width = (int) Math.ceil(bounds.getMaxX() * scale) - (int) Math.floor(bounds.getMinX() * scale);
int plotOffsetX = (int) Math.floor(bounds.getMinX() * scale);
```
- 宽度 = ceil(maxX) - floor(minX)，确保所有顶点都在图像范围内
- 顶点裁剪: `Math.max(0, Math.min(width-1, px))`，防止fillPolygon越界

#### 修复2: 连接点固定的闭合Chaikin平滑（替换per-edge）

**核心算法**: 对每个多边形独立做闭合Chaikin平滑，但固定连接点（degree≥3的顶点）。

**连接点识别**:
```java
Map<String, Integer> vertexDegree = new HashMap<>();
for (Polygon poly : validPolygons) {
    Coordinate[] coords = poly.getExteriorRing().getCoordinates();
    Set<String> seenInPoly = new HashSet<>();
    for (int j = 0; j < coords.length - 1; j++) {
        String k1 = coordKey(coords[j]);
        String k2 = coordKey(coords[j + 1]);
        if (seenInPoly.add(k1)) vertexDegree.merge(k1, 1, Integer::sum);
        if (seenInPoly.add(k2)) vertexDegree.merge(k2, 1, Integer::sum);
    }
}
Set<String> junctionPoints = new HashSet<>();
for (Map.Entry<String, Integer> e : vertexDegree.entrySet()) {
    if (e.getValue() >= 3) junctionPoints.add(e.getKey());
}
```

**闭合Chaikin（固定连接点）**:
```java
private List<Point2D.Double> chaikinOnceClosedPinned(List<Point2D.Double> ring, Set<String> pinned) {
    int n = ring.size();
    List<Point2D.Double> result = new ArrayList<>();
    for (int i = 0; i < n; i++) {
        Point2D.Double prev = ring.get((i - 1 + n) % n);
        Point2D.Double curr = ring.get(i);
        Point2D.Double next = ring.get((i + 1) % n);
        if (pinned.contains(pointKey(curr))) {
            result.add(curr);  // 连接点保持原位
        } else {
            result.add(new Point2D.Double(0.25 * prev.x + 0.75 * curr.x, 0.25 * prev.y + 0.75 * curr.y));
            result.add(new Point2D.Double(0.75 * curr.x + 0.25 * next.x, 0.75 * curr.y + 0.25 * next.y));
        }
    }
    return result;
}
```

**共享边一致性证明**:
两个相邻多边形A和B共享一条边(P0→Q1→Q2→P1)，P0、P1是连接点(degree≥3)，Q1、Q2是自由顶点(degree=2)。
- A对Q1: (1/4*P0+3/4*Q1, 3/4*Q1+1/4*Q2)
- B对Q1: (1/4*Q2+3/4*Q1, 3/4*Q1+1/4*P0) — 反转后与A相同
- 因此两个多边形对共享边产生完全相同的点序列（方向可能相反），无缝隙。

**UI滑条** (MainFrame.java):
- 新增"边界平滑度"滑条 (1-6, 默认3)
- 1=最低(保留原始像素阶梯), 3=标准(推荐), 6=最高(最大程度消除颗粒感)
- 滑条值通过`importer.setBoundarySmoothness()`传递给ParadoxMapImporter
- `boundarySmoothness`控制Chaikin迭代次数

### 删除的方法
- `physicalEdgeKeyCoord(Coordinate c0, Coordinate c1)` — 不再需要per-edge去重
- `chaikinSmoothOpen(List<Point2D.Double> points, int iterations)` — 替换为闭合版本
- `chaikinOnceOpen(List<Point2D.Double> points)` — 替换为闭合版本

### 新增的方法
- `coordKey(Coordinate c)` — 顶点坐标key（用于连接点识别）
- `pointKey(Point2D.Double p)` — Point2D版本顶点key
- `chaikinClosedPinned(ring, iterations, pinned)` — 闭合Chaikin（固定连接点）
- `chaikinOnceClosedPinned(ring, pinned)` — 单次闭合Chaikin（固定连接点）

### 文件修改清单

**ParadoxMapImporter.java**:
- 新增字段: `boundarySmoothness` (int, 默认3)
- 新增方法: `setBoundarySmoothness(int)`
- Phase 2e: per-edge Chaikin → 连接点识别(degree≥3)
- Phase 2f: per-edge组装 → per-polygon闭合Chaikin(固定连接点)
- 移除+0.5偏移
- 移除旧方法: physicalEdgeKeyCoord, chaikinSmoothOpen, chaikinOnceOpen
- 新增方法: coordKey, pointKey, chaikinClosedPinned, chaikinOnceClosedPinned

**ScaleFileExporter.java**:
- 宽度/高度计算: `ceil(maxX)-floor(minX)` 替换 `ceil(width)`
- 偏移计算: `floor(minX)` 替换 `(int)minX`
- 顶点裁剪: `Math.max(0, Math.min(width-1, px))`

**MainFrame.java**:
- 设置对话框新增"边界平滑度"滑条 (1-6, 默认3)
- `startParadoxConversion`签名新增`boundarySmoothness`参数
- 调用`importer.setBoundarySmoothness(boundarySmoothness)`

### JAR信息
- 文件名: automated-plot-generator-1.5.0.jar
- 编译时间: 2026-07-12

---

## 2026-07-12: 修复导出卡57%（背景图渲染性能优化）

### 背景
用户反馈"导出时卡在57%"。57% = 8/14步 = "生成背景图片..."步骤。

### 根因（三个性能瓶颈）

#### 瓶颈1: drawOptimizedBorders对每个tile重复计算getDrawnEdgeSet
```java
// 旧代码：每个mapEditor tile都重新计算所有边的索引
private void drawOptimizedBorders(Graphics2D g2d, List<PlotObject> plots) {
    Set<BoundaryOptimizer.Edge> drawnEdges = BoundaryOptimizer.getDrawnEdgeSet(plots, 0, 0);
    // 每次调用都遍历5000个地块的所有顶点建Edge索引
}
```
5000地块 × 40顶点 × 8 tiles = 160万Edge对象创建，极其缓慢。

#### 瓶颈2: renderFullMapImage被调用两次
- `exportBackgroundZoomOut` 调用一次
- `exportMinimapImages` 又调用一次
- 每次都渲染5000个地块的fillPolygon

#### 瓶颈3: getScaledInstance(SCALE_SMOOTH)极慢
`Image.getScaledInstance()` 是Java中已知的最慢缩放方法，对大图尤为明显。
被调用4次（zoomOut 1次 + minimap 3次）。

### 修复方案

#### 1. 预计算drawnEdges（只算一次）
```java
// 主导出方法中预计算一次，所有tile共用
Set<BoundaryOptimizer.Edge> drawnEdges = BoundaryOptimizer.getDrawnEdgeSet(plotManager.getAllPlots(), 0, 0);
exportBackgroundImages(mainBgDir, mapEditorBgDir, plotManager, drawnEdges);
```
- `exportBackgroundImages` 签名增加 `Set<Edge> drawnEdges` 参数
- `drawProvincesOnImage` 签名增加 `Set<Edge> drawnEdges` 参数
- 删除 `drawOptimizedBorders` 方法，逻辑内联到 `drawProvincesOnImage`
- `exportOtherFiles` 中的调用也同步更新

#### 2. 预渲染fullMap（只渲染一次）
```java
// 主导出方法中预渲染一次，zoomOut和minimap共用
BufferedImage fullMap = renderFullMapImage(plotManager);
exportBackgroundZoomOut(zoomOutDir, fullMap);
exportMinimapImages(minimapHDir, minimapXHDir, minimapXXHDir, fullMap);
```
- `exportBackgroundZoomOut` 签名从 `(File, PlotManager)` 改为 `(File, BufferedImage)`
- `exportMinimapImages` 签名从 `(File, File, File, PlotManager)` 改为 `(File, File, File, BufferedImage)`

#### 3. getScaledInstance → drawImage + BILINEAR
```java
// 旧代码（极慢）
g.drawImage(fullMap.getScaledInstance(w, h, Image.SCALE_SMOOTH), 0, 0, null);

// 新代码（快10倍以上）
g.setRenderingHint(RenderingHints.KEY_INTERPOLATION, RenderingHints.VALUE_INTERPOLATION_BILINEAR);
g.drawImage(fullMap, 0, 0, w, h, null);
```
- `exportBackgroundZoomOut` 中的缩放替换
- `exportMinimapSet` 中的缩放替换

### 文件: AoHMapExporter.java
- L155-165: 主导出方法预计算drawnEdges + 预渲染fullMap
- L228-229: exportOtherFiles预计算drawnEdges
- L546: exportBackgroundImages签名增加drawnEdges参数
- L586: drawProvincesOnImage签名增加drawnEdges参数
- L605-611: 边界绘制逻辑内联（删除drawOptimizedBorders方法）
- L621: exportProvinceImage调用更新
- L890: exportBackgroundZoomOut签名改为接受BufferedImage
- L905-906: zoomOut缩放替换为drawImage+BILINEAR
- L928: exportMinimapImages签名改为接受BufferedImage
- L943-944: minimap缩放替换为drawImage+BILINEAR

### JAR信息
- 大小: 2,458,265 字节 (2.35MB)
- 构建时间: 2026-07-12 03:13:30

---

## 2026-07-12: per-edge统一Chaikin平滑（修复共享边缝隙+端点一致性）

### 背景
用户反馈"有的地方太圆润导致地块间缝隙，大部分地块间还是有小缝隙，无法与原bmp轮廓重合，共享边的端点也应该在共享边体系中"。

### 根因
Phase 2e/2f 对每个多边形**独立**简化+平滑：
- Phase 2e: `DouglasPeuckerSimplifier.simplify(poly, tolerance)` — 每个多边形独立DP简化
- Phase 2f: `chaikinSmoothClosed(points, 3)` — 每个多边形独立Chaikin 3次闭合平滑

两个相邻多边形的共享边被各自独立处理 → 简化/平滑结果不同 → 缝隙。
Chaikin 3次闭合平滑过度圆润，偏离原始BMP边界。

### 修复方案：per-edge统一处理

#### Phase 2e（L492-L519）：提取所有物理边，统一Chaikin开放线段平滑
```java
Map<String, List<Point2D.Double>> edgeProcessed = new HashMap<>();
Map<String, Coordinate> edgeFirstStart = new HashMap<>();
for (Polygon poly : validPolygons) {
    Coordinate[] coords = poly.getExteriorRing().getCoordinates();
    for (int j = 0; j < coords.length - 1; j++) {
        String key = physicalEdgeKeyCoord(c0, c1);
        if (edgeProcessed.containsKey(key)) continue;  // 共享边只处理一次
        // Chaikin开放线段平滑（保留端点）
        List<Point2D.Double> smoothed = chaikinSmoothOpen(pts, 2);
        edgeProcessed.put(key, smoothed);
    }
}
```

#### Phase 2f（L521-L581）：重新组装多边形（共享边用统一结果）
```java
for (int j = 0; j < coords.length - 1; j++) {
    String key = physicalEdgeKeyCoord(c0, c1);
    List<Point2D.Double> edgePts = edgeProcessed.get(key);
    boolean forward = (firstStart.x == c0.x && firstStart.y == c0.y);
    // 第一条边：添加起点到倒数第二个点
    // 后续边：跳过首点（与前一条边末点重复）
    if (forward) { ... } else { /* 反向遍历 */ }
}
```

#### 新增方法
- `physicalEdgeKeyCoord(Coordinate c0, Coordinate c1)` — Coordinate版本无向物理边key
- `chaikinSmoothOpen(points, iterations)` — 开放线段Chaikin平滑（保留首尾端点）
- `chaikinOnceOpen(points)` — 单次Chaikin切割（开放线段版，保留端点）

#### 删除的方法
- `chaikinSmoothClosed()` — 闭合多边形Chaikin平滑（不再使用）
- `chaikinOnceClosed()` — 闭合多边形单次Chaikin切割（不再使用）

#### 移除的import
- `org.locationtech.jts.geom.Geometry`（不再使用）
- `org.locationtech.jts.simplify.DouglasPeuckerSimplifier`（不再使用per-polygon DP简化）

### 关键设计决策
1. **共享边只处理一次**：同一条物理边（无向key去重）只做一次Chaikin平滑，两个相邻多边形使用完全相同的点列表
2. **端点保留不变**：`chaikinSmoothOpen`保留首尾端点 → 端点也在共享边体系中，保证拓扑一致
3. **Chaikin 2次（非3次）**：减少过度圆润，更贴近原始BMP边界
4. **不做DP简化**：Polygonizer输出的多边形已经是LineMerger合并后的简洁线段，不需要额外DP简化
5. **方向处理**：记录每条边首次遇到时的方向，重新组装时根据方向正向/反向遍历

### 文件: ParadoxMapImporter.java
- Phase 2e: per-polygon DP简化 → per-edge统一Chaikin开放线段平滑
- Phase 2f: per-polygon Chaikin闭合平滑 → 重新组装多边形（共享边用统一结果）
- 新增 `physicalEdgeKeyCoord` 方法
- 新增 `chaikinSmoothOpen` / `chaikinOnceOpen` 方法
- 删除 `chaikinSmoothClosed` / `chaikinOnceClosed` 方法
- 移除 `Geometry` / `DouglasPeuckerSimplifier` import

### JAR信息
- 大小: 2,458,027 字节 (2.35MB)
- 构建时间: 2026-07-12 02:42:48

---

## 2026-07-12: 修复JTS流程多边形数量bug（buffer(0)合并+rid丢失）

### 背景
用户反馈"5000多个地块只转出来9个，GIS算法没有承接住之前算法的接口"。

### 根因（两个核心bug）

#### Bug 1: Phase 2d没有保存regionId
```java
// 错误代码：只保存了Polygon，丢了rid
List<Polygon> validPolygons = new ArrayList<>();
validPolygons.add(poly);  // 没有保存rid！
```

#### Bug 2: buffer(0)合并了5000个多边形为9个
```java
// 错误代码：buffer(0)把相邻多边形合并为几个大多边形
MultiPolygon multi = GF.createMultiPolygon(polyArray);
Geometry simplified = DouglasPeuckerSimplifier.simplify(multi, tolerance);
Geometry fixed = simplified.buffer(0);  // ← 这一步合并了大多数多边形！
```
然后`usedRegionIds`去重导致每个大多边形只保留1个regionId，5000个区域变成9个。

### 修复方案

#### Phase 2d: 保存validRegionIds
```java
List<Polygon> validPolygons = new ArrayList<>();
List<Integer> validRegionIds = new ArrayList<>();  // 新增
Set<Integer> seenRids = new HashSet<>();           // 防止同一区域多个多边形
for (Polygon poly : polygons) {
    // ...
    validPolygons.add(poly);
    validRegionIds.add(rid);  // 保存rid
}
```

#### Phase 2e: 移除MultiPolygon+buffer(0)，改为逐个简化
```java
// 不再用MultiPolygon+buffer(0)
for (int i = 0; i < validPolygons.size(); i++) {
    Polygon poly = validPolygons.get(i);
    int rid = validRegionIds.get(i);
    Geometry simplified = DouglasPeuckerSimplifier.simplify(poly, tolerance);
    // 简化失败时用原始多边形
    if (simplified instanceof Polygon && !simplified.isEmpty()) {
        simplifiedPolygons.add((Polygon) simplified);
    } else {
        simplifiedPolygons.add(poly);  // 兜底
    }
    simplifiedRegionIds.add(rid);
}
```

#### Phase 2f: 直接使用简化后的多边形和对应的regionId
不再通过`getInteriorPoint`重新映射regionId，直接使用Phase 2e保存的`rid`。

### 文件: ParadoxMapImporter.java
- 修复Phase 2d（保存rid）
- 重写Phase 2e（移除buffer(0)，逐个简化）
- 重写Phase 2f（直接使用rid）
- 移除MultiPolygon import

### JAR信息
- 大小: 2,457,889 字节 (2.34MB)
- 构建时间: 2026-07-12

---

## 2026-07-12: 完全使用JTS成熟GIS算法重构（推翻所有手写边追踪）

### 背景
用户反馈"拓扑又破裂了，边界还是锯齿化。要用业内成熟GIS逻辑，原来中间识别地块的算法全部推翻"。

### 根因
手写的边追踪/环追踪逻辑（traceRingWithChains、extractAllBoundaryChains等）存在根本性缺陷：
1. 像素级边追踪容易丢失边或重复处理
2. 手写的环追踪无法保证拓扑一致性
3. 共享边段聚合逻辑复杂且易出错

### 新架构：JTS标准GIS流程

完全使用JTS（Java Topology Suite）成熟算法，推翻所有手写边追踪代码：

#### Phase 1: 全局边提取（保留）
- 扫描像素，提取所有边界线段
- 每条边记录两个相邻区域

#### Phase 2: JTS标准GIS流程（全新）

**2a. 边 → LineString集合**（去重：physicalEdgeKey无向key）
- 同一条物理边只保留一次

**2b. LineMerger合并连续线段**（JTS标准算法）
- `org.locationtech.jts.operation.linemerge.LineMerger`
- 自动合并端点相同的连续线段为更长的LineString

**2c. Polygonizer构建拓扑多边形**（JTS标准算法）
- `org.locationtech.jts.operation.polygonize.Polygonizer`
- 从LineString网络自动构建拓扑一致的多边形
- 自动处理共享边、构建平面图
- 输出拓扑一致的多边形集合

**2d. 多边形 → 区域映射**
- 通过`poly.getInteriorPoint()`获取内部点
- 查找内部点对应的regionId

**2e. MultiPolygon + DouglasPeuckerSimplifier**（JTS标准算法）
- `org.locationtech.jts.simplify.DouglasPeuckerSimplifier`
- 合并为MultiPolygon后整体简化
- 共享边一致简化（因为简化基于整个Geometry的坐标）
- `buffer(0)`修复可能的拓扑问题

**2f. 提取多边形 + Chaikin平滑**
- 通过内部点重新映射regionId
- 提取外环坐标
- Chaikin闭合多边形角切割平滑（3次）

### 删除的废弃代码（完全推翻手写逻辑）
- `BoundaryChain`内部类
- `extractAllBoundaryChains()`方法
- `traceRingWithChains()`方法
- `simplifyAndSmoothChain()`方法
- `chaikinSmooth()` / `chaikinOnce()`方法
- `simplifyOpenPolylineDP()`方法
- `calculateRingArea()`方法
- `chooseRightmostTurn()` / `screenDirection()` / `turnPriority()`方法
- `edgeKey()`方法

### 新增方法
- `chaikinSmoothClosed()` — 闭合多边形Chaikin角切割平滑
- `chaikinOnceClosed()` — 单次Chaikin切割（闭合多边形版）

### JTS import
- `Coordinate`, `Geometry`, `GeometryFactory`, `MultiPolygon`, `Point`, `Polygon`
- `LineMerger` (org.locationtech.jts.operation.linemerge)
- `Polygonizer` (org.locationtech.jts.operation.polygonize)
- `DouglasPeuckerSimplifier` (org.locationtech.jts.simplify)

### JAR信息
- 大小: 2,457,889 字节 (2.34MB)
- 构建时间: 2026-07-12

---

## 2026-07-12: 修复共享边体系+完全以段为单位（第二轮重构）

### 背景
用户反馈"拓扑大致没有破裂，但共享边体系还是没有完全建立起来，还是以单独地块为单位。要以一段一段共用边界为基本单位，完全祛除禁止原来以单个地块为单位的代码"。

### 根因（核心bug）
`traceRingWithChains`中使用了`usedChains`集合跟踪已处理的chain：
- 区域A首次处理chain时，添加预简化结果并标记为已处理
- 区域B遇到同一条chain时，**不添加点**（因为已标记为已处理）

这导致区域B的环缺失共享边界！这是"共享边体系没有完全建立"的根因。

### 修复内容

#### 1. 修复traceRingWithChains核心bug（第629-772行）
- **移除`usedChains`集合** — 每个区域都使用`chain.simplified`预简化结果（检查方向）
- 两个相邻区域共享同一条chain时，使用完全相同的坐标（方向可能相反）
- `usedEdges`已防止同一区域内重复处理同一条chain，`usedChains`完全多余
- 保留兜底分支（边没有对应chain时逐边收集），但正常情况下不会进入

#### 2. extractSharedBoundaryChains → extractAllBoundaryChains（第547-625行）
- **不再跳过非共享边**（`e[5] < 0`的边）
- 提取所有边界段（共享+非共享），非共享段也聚合+预简化+平滑
- 非共享边段（地图边缘）现在也经过Chaikin平滑+DP简化，不再是像素阶梯锯齿
- 共享段：两个区域共享同一个简化结果
- 非共享段：独立简化+平滑

#### 3. Phase 2调用更新（第423-452行）
- `extractSharedBoundaryChains` → `extractAllBoundaryChains`
- `sharedChains` → `allChains`
- 添加共享/非共享段数统计输出

#### 4. 删除废弃方法（完全移除以地块为单位的代码）
删除以下不再调用的方法：
- `traceRingsForRegion()` — 旧的环追踪方法
- `boundaryPixelsToPolygon()` — JTS-based方法
- `geometryToPoints()` — Geometry转点列表
- `simplifyCollinear()` — 共线点移除
- `douglasPeuckerIterative()` — 闭环DP简化
- `pointLineDistance()` — 点到线距离
- `smoothBoundary()` — 闭环Chaikin平滑
- `gentleSmoothWithShared()` — 保护式平滑
- `gentleSmooth()` — 温和平滑
- `enterMethod()` / `exitMethod()` / `CALL_DEPTH` / `maxDepthSeen` — debug代码
- JTS import（`Coordinate`, `Geometry`, `GeometryFactory`, `LinearRing`, `Polygon`, `DouglasPeuckerSimplifier`）
- `GF` GeometryFactory实例变量

### JAR信息
- 大小: 2,460,836 字节 (2.35MB)
- 构建时间: 2026-07-12 01:33:43
- 文件名: automated-plot-generator-1.5.0.jar

---

## 2026-07-12: 完全以共用边界段为基本单位重构（移除以地块为单位的代码）

### 背景
用户反馈"共享边体系还是没有被完全建立起来，还是以单独地块为单位。要以一段一段共用边界为基本单位，完全祛除禁止原来以单个地块为单位的代码"。

### 根因
旧流程虽然用了canonicalKey去重，但本质仍是"先追踪每个地块的环→再从环切分段"：
1. Phase 1b为每个区域独立追踪环（以地块为单位）
2. VertexSimplifier从地块多边形切分段（以地块为单位）

这导致共享边段是从地块环中切分出来的，不是直接从全局边提取的。

### 新流程：完全以共用边界段为基本单位

#### Phase 1: 全局边提取（修改）
- 边格式从 `{x1,y1,x2,y2}` 改为 `{x1,y1,x2,y2,leftRegion,rightRegion}`
- 每条边记录左侧区域和右侧区域（-1=地图边缘）

#### Phase 2: 共享边界段提取+简化+平滑（新核心）
- **2a. extractSharedBoundaryChains()**：从全局边直接提取共享边界段
  - 筛选共享边（rightRegion >= 0）
  - 去重：同一条物理边只保留一次（physicalEdgeKey无向key）
  - 按连续性聚合：两条边共享端点 + 相同的{regionA,regionB}对
  - 不经过地块环追踪，直接从全局边提取
- **2b. simplifyAndSmoothChain()**：对每条共享边界段简化+平滑（只做一次）
  - Chaikin 3次角切割 → DP简化
  - 两个区域共享同一结果
- **2c. 建立edgeToChain映射**：物理边 → 共享边界段

#### Phase 3: 追踪边界环（新 traceRingWithChains）
- 追踪环时，遇到共享边使用预简化结果（检查方向）
- 遇到非共享边逐边收集点
- 共享段首次处理时添加预简化结果，已处理时跳过（避免重复）
- 完全移除了"先追踪地块环再切分"的逻辑

### 文件: ParadoxMapImporter.java

#### 新增内部类
- `BoundaryChain` — 共享边界段数据结构（edges, points, simplified, regionA, regionB, canonicalKey）

#### 新增方法
- `extractSharedBoundaryChains()` — 从全局边提取共享边界段
- `traceRingWithChains()` — 追踪环时使用预简化的共享边界段
- `simplifyAndSmoothChain()` — Chaikin 3次 + DP简化
- `chaikinSmooth()` / `chaikinOnce()` — Chaikin角切割平滑
- `simplifyOpenPolylineDP()` — 开放折线DP简化
- `physicalEdgeKey()` — 物理边无向key

#### 移除调用
- `traceRingsForRegion()` — 不再调用（保留供参考）
- `simplifyCollinear()` — 不再调用（保留供参考）
- `VertexSimplifier.simplifyAll()` — 不再调用

### JAR信息
- 大小: 2,465,869 字节 (2.35MB)
- 构建时间: 2026-07-12 01:13:40

---

## 2026-07-12: 修复闭环共享段被切断+添加Chaikin平滑

### 背景
用户第二次反馈"依旧拓扑破裂，依旧直来直去的地块边缘，依旧没有以边为单位"。

### 根因分析
1. **闭环共享段被切断（拓扑破裂根因）**：VertexSimplifier的Phase 3循环在pt==polySize时强制结束段，导致跨越index 0的共享段被切断。
2. **无曲线平滑（直来直去根因）**：只有DP简化，像素阶梯锯齿和直线段连接未被平滑成曲线。
3. **rebuildPolygon逻辑混乱**：非共享段处理修改pt变量与外层for循环冲突，可能丢失点。

### 修复方案：变化点切分法 + Chaikin平滑
- 变化点切分法正确处理闭环
- Chaikin 3次角切割消除像素阶梯锯齿

---

## 2026-07-12: 全局边提取重构 — 在第一步建立共享边机制

### 背景
用户反馈TC89+共享边界同步转换结果"一地碎片，拓扑结构全面破裂"。
根因：Phase 1每个地块独立调用JTS，导致坐标重组。

### 核心改动
- 全局边提取：一次性扫描所有像素，每条边添加到leftRegion和rightRegion
- 直接环追踪：跳过JTS，直接输出Point2D.Double

---

## 2026-07-11: TC89算法替换DP + 共享边界同步简化

### 背景
用户反馈过度抽稀导致地块间边界被错误提取，地块形状不自然。

### 核心架构
- Phase 1：构建所有多边形（仅共线点移除）
- Phase 2：调用VertexSimplifier.simplifyAll统一简化（DP+TC89+共享边界同步）

---

## 2026-07-11: 修复JAR打包遗漏org目录导致导入无反应

### 问题
JAR打包命令遗漏了org目录(JTS库)，导致运行时ClassNotFoundException。
- JAR大小: 1.31MB(缺少JTS) → 2.36MB(完整)

### 修复
build.bat第29行添加 `-C . org` 参数

---

## 2026-07-10: 修复缝隙+新增DP顶点稀疏度调节

### 文件: ParadoxMapImporter.java
- edgeKey量化网格从0.5px改为2px（核心缝隙修复）
- 全局对齐阈值从1.8px增大到3.0px
- 新增vertexSparsity字段与setVertexSparsity方法

### 文件: MainFrame.java
- 新增顶点稀疏度滑条控件(0-100, 默认0)

---

## 2026-07-10: 超采样方案实现 (DP→超采样→Chaikin→DP→Cardinal Spline)

### 文件: ParadoxMapImporter.java
- 新增supersampleRate字段与setSupersampleRate方法
- 新增supersampleBoundary方法
- 5步管线: 第一次DP → 超采样 → Chaikin → 第二次DP → Cardinal Spline

### 文件: MainFrame.java
- 新增超采样倍率UI控件(1x/2x/3x/5x/10x + 手动1-10000)

---

## 2026-07-10: 修复卡97%性能问题

### 文件: ParadoxMapImporter.java
- alignSharedVerticesGlobally性能优化: 2轮→1轮, 网格8px→16px, 超时8秒→30秒
- 进度报告顺序调整: 95%开始对齐→98%计算簇→100%完成

---

## 2026-07-09: 全局顶点对齐+Chaikin替代Cardinal Spline

### 文件: ParadoxMapImporter.java
- 新增alignSharedVerticesGlobally方法(并查集+空间网格索引)
- Cardinal Spline → Chaikin角切割
- 移除法线外扩(normalExpandDistance默认0.3→0.0)
- DP容差降低(sampleRate * 0.2 → sampleRate * 0.1)

---

## 2026-07-07: 可视化调试工具+强制点密度

### 文件: PlotEditorPanel.java
- 新增调试模式(Ctrl+D): 控制点显示、边界高亮、调试网格

### 文件: ParadoxMapImporter.java
- 新增enforcePointDensity: 强制点密度增加(线性插值插入中间点)

---

## 2026-07-07: Cardinal Spline+共享边字典+法线外扩

### 文件: ParadoxMapImporter.java
- 新增cardinalSplineFit: Cardinal Spline曲线拟合
- 新增processBoundaryWithSharedEdgeCache: 共享边字典(半边数据结构)
- 新增expandNormals: 法线外扩防缝隙

---

## 2026-07-06: 初始平滑管线重写

### 文件: ParadoxMapImporter.java
- 新增smoothBoundaryAdaptive: 自适应保护式Chaikin角切割
- 新增simplifyBoundaryProtected: 分段DP简化(共享点保护)

### 文件: BoundaryOptimizer.java
- 使用迭代Douglas-Peucker(非递归,避免StackOverflowError)
