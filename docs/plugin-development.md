# 插件开发指南

地块转换器支持通过**外部插件**扩展能力。插件可以提供三种东西：

- **地块转换模式**（旧版接口 `ConversionMode`）：只描述「读取」——
  把一种新的地图源数据转换成地块的全部知识：需要哪些输入文件、
  如何选择/探测它们、如何把定义数据灌入矢量化引擎。
- **地块格式**（新版接口 `MapFormat`，推荐）：一个格式既可以**读取**
  （导入：源数据 → 地块），也可以**写入**（导出：地块 → 目标数据）。
  实现了 `MapFormat` 的插件格式自动参与「任意格式互转」：
  在统一转换对话框里，它既能作为转换源，也能作为转换目标，方向可交换。
- **功能插件**（接口 `FeaturePlugin`）：**不扩展格式，只扩展功能**——
  一个对当前项目中地块执行的任意操作（统计、批量重命名、数据清理、
  质量检查、导出辅助清单……）。实现后自动出现在主界面
  **工具(T) → 功能插件(G)** 子菜单中，按分类分组。

> 矢量化本身（洪水填充 → 边界追踪 → 拓扑保持简化）与模式无关，
> 由 `ParadoxMapImporter` 统一完成。**一个旧模式通常只是「一份定义加载逻辑 +
> 一组输入文件规格」。** 极端情况下（见随附的 `rawcolormap` 示例）连定义加载
> 都可以省掉，直接用图片颜色兜底。
>
> 新插件建议直接实现 `MapFormat`（可读可写，参与全部互转）；
> 旧的 `ConversionMode` 插件无需修改，会被框架自动适配为只读的 `MapFormat`
> 继续作为转换源使用。
>
> 如果你要扩展的不是「格式」而是「操作」，请实现 `FeaturePlugin`（见第 6 节）。

---

## 1. 接入方式

| 方式 | 场景 | 做法 |
|---|---|---|
| **A. 插件目录（推荐）** | 独立分发、热插拔 | 打成 jar 放进主程序旁边的 `plugins/` 目录，启动时自动发现 |
| **B. 内置式** | 随主工程一起编译发布 | 在对应注册表的 `ensureInitialized()` 里 `register()`：`ConversionModeRegistry`（旧模式）、`MapFormatRegistry`（格式）、`FeaturePluginRegistry`（功能） |
| **C. classpath / 启动期注册** | 开发期调试 | 把插件类放到 classpath 上（ServiceLoader 会发现），或在 UI 初始化前调用对应注册表的 `register(...)` |

方式 A 是阶段 3 之后的主推路径：不需要改动主工程任何代码，
`build-plugins.bat` / `build.sh` 已经把打包流程做好了。

---

## 2. 插件目录怎么被找到

启动时按以下顺序解析 `plugins/` 目录（先找到者胜出）：

1. 系统属性 `plotgenerator.plugins.dir`
2. 环境变量 `PLOTGENERATOR_PLUGINS_DIR`
3. **正在运行的 jar 所在目录下的 `plugins/`**（发布包形态）
4. 当前工作目录下的 `plugins/`（开发形态）

因此发布包只需保证 `plugins/` 与主 jar 在同一层。标准的发行布局是自包含的
`APG/` 文件夹（见 `APG/README.md`）：

```
APG/
├── automated-plot-generator-1.5.5.jar
├── jre/                            # 内置 JRE，无需系统安装 Java
├── run.bat / run.sh                # 用内置 JRE 启动
├── plugins/                        # ← 插件目录（自动扫描）
│   ├── my-mode.jar
│   └── another-mode/
│       ├── another-mode.jar
│       └── lib/                    # 该插件私有的依赖 jar
│           └── some-library.jar
├── plugins-src/                    # 插件源码（开发参考）
├── docs/                           # 插件开发文档（本文件）
└── config/                         # 运行期生成：配置与插件启停状态
```

**插件单元**（每个单元配一个独立的 `PluginClassLoader`）：

- `plugins/xxx.jar` —— 单 jar 插件
- `plugins/xxx/` —— 目录插件，其下全部 `*.jar`（含子目录）共享同一个类加载器

---

## 3. 类加载与隔离

- 每个插件单元有自己的 `PluginClassLoader`，**parent-first** 委托：
  插件先向应用类加载器要类，只有应用 classpath 上找不到的类才从插件 jar 解析。
- **关键作用**：插件 API（`ConversionMode`、`ConversionContext`、`InputCollector`、
  `ParadoxMapImporter`、JTS / Gson / FlatLaf）与应用内的**同一份**类对齐，
  注册表拿到的实例能被框架正常转型与调用；插件私有工具类互不可见。
- 即使插件意外把 API 类也打进包里，应用的版本胜出，不会出现
  「同一个接口有两份 Class 对象」导致的 `ClassCastException`。
- **失败隔离**：任何单个插件的 jar 损坏、service 文件缺失、实现类无法
  加载/实例化，只产生一条诊断并跳过，不影响其余插件与 6 个内置模式。

---

## 4. ServiceLoader 注册文件

每个插件 jar 内放一个到三个 service 文件：

```
META-INF/services/plotgenerator.plugin.ConversionMode   # 旧版格式，只读
META-INF/services/plotgenerator.plugin.MapFormat        # 新版格式，可读可写（推荐）
META-INF/services/plotgenerator.plugin.FeaturePlugin    # 功能插件，扩展操作
```

内容是多行实现类全限定名（`#` 开头为注释，每行一个）：

```
com.example.mymode.MyGameMode
com.example.mymode.AnotherMode
```

一个 jar 可以注册多个实现，三种 service 也可以共存于同一个插件
（它们会被三个独立的 `PluginClassLoader` 分别加载，因此插件实现应当保持无状态）。

---

## 5. 实现 `MapFormat` 接口（推荐：可读可写）

`MapFormat` 是「任意格式互转」的枢纽。核心思想是把一切转换归约为：

```
源格式.readPlots()  →  List<PlotObject>  →  目标格式.writePlots()
```

只要源格式 `canRead()`、目标格式 `canWrite()`，就能转换，方向反之亦然。
注册表中已内置：P 社六种游戏（读+写）、项目文件（读+写）、SVG（读+写）、
**AoH3 与 GeoJSON（读+写）**、DXF 与线稿（只读）、CSV（只写），
以及所有旧版模式（自动适配为只读）。

| 方法 | 说明 |
|---|---|
| `getId()` | 稳定唯一标识，如 `"my_game"`；不含空格/中文。**注意：与旧模式同名时会覆盖旧模式**（内置 P 社格式正是这样做的） |
| `getDisplayName()` / `getCategory()` | 转换对话框里的显示名与分类（如「P社游戏省份图」「矢量图形」），用于分组显示 |
| `canRead()` / `canWrite()` | 本格式能否作为转换源 / 转换目标。两者可以都为 `true`（双向格式） |
| `collectReadInputs(collector, ctx)` | 界面线程调用：用 `collector.chooseFile(...)` 收集源文件，写入 `ctx`；返回 `false` 表示用户取消 |
| `readPlots(ctx, progress)` | 工作线程调用：读取全部地块。**禁止操作 Swing 组件**，只能通过 `ProgressSink.setStatus(...)` 报告进度 |
| `describeReadInputs()` | 读取失败时展示给用户的输入格式说明（多行纯文本） |
| `collectWriteInputs(collector, ctx, plots)` | 界面线程调用：收集输出目录 / 文件名 / 选项。`plots` 是只读预览，可用于统计。用 `FileChooserSpec.saveDirectory(...)` / `saveFile(...)` 弹「保存」语义的选择器；返回 `false` 表示用户取消（已读取的地块仍会保留在编辑器中） |
| `writePlots(plots, ctx, progress)` | 工作线程调用：把地块写出 |
| `describeWriteOutputs()` | 写入完成后的产物说明（多行纯文本） |

**实现约束**：实现类应当无状态（一次转换的中间状态放在 `ConversionContext` 中）；
`collectXxxInputs` 在界面线程调用（可弹文件选择器），
`readPlots` / `writePlots` 在工作线程调用（禁止直接操作 Swing 组件）。

若你的格式 `canWrite()`，它同时出现在 **文件(F) → 导出为其他格式...**
（编辑器中当前地块的通用导出口，欢迎页「导出为其他格式」也可进入）——
这是「把任意来源的地块导出为你的格式」的直达入口，无需重新读取源文件；

参考实现：主工程 `plugin/builtin/format/` 下的全部格式
（`SvgVectorFormat` 是最简单的双向格式范例，`ParadoxMapFormat` 展示了
「读取复用旧模式 + 写入新实现」的组合，`AoH3MapFormat` /
`TabularMapFormat` 展示了「目录型格式」与「表格型格式」的读取侧
——前者从一组分片数据文件中重建地块，后者解析标准交换格式）。

---

## 6. 实现 `FeaturePlugin` 接口（功能扩展）

前两种接口扩展的都是「地块**格式**」。如果你要扩展的是「**操作**」——
对当前项目中的地块执行一件事——就实现 `FeaturePlugin`。
插件提供的每个功能会自动出现在主界面 **工具(T) → 功能插件(G)** 子菜单中，
按 `getCategory()` 分组；用户点击后由框架负责界面线程/工作线程的调度。

```java
package com.example.myplugin;

import plotgenerator.plugin.FeatureContext;
import plotgenerator.plugin.FeaturePlugin;

public class PlotCountFeature implements FeaturePlugin {
    @Override public String getId() { return "my.plot_count"; }
    @Override public String getDisplayName() { return "统计地块数量"; }
    @Override public String getCategory() { return "我的工具"; }
    @Override public String getDescription() {
        return "弹框显示当前项目的地块总数。\n前提：项目中至少有一个地块。";
    }

    @Override
    public boolean isAvailable(FeatureContext ctx) {
        // 界面线程调用：必须快、不抛异常。通常只看地块数量
        return ctx.getPlotManager().getPlotCount() > 0;
    }

    @Override
    public void execute(FeatureContext ctx) {
        // 工作线程调用：禁止直接操作 Swing 组件
        int count = ctx.getPlotManager().getPlotCount();
        ctx.reportInfo(getDisplayName(), "当前项目共 " + count + " 个地块。");
    }
}
```

别忘了 service 文件（第 4 节）：`META-INF/services/plotgenerator.plugin.FeaturePlugin`
里写一行 `com.example.myplugin.PlotCountFeature`。

### 方法说明

| 方法 | 说明 |
|---|---|
| `getId()` | 稳定唯一标识，如 `"my.plot_count"`；不含空格/中文。内置功能保留 `builtin.` 前缀 |
| `getDisplayName()` | 菜单项文本，如「统计地块数量」 |
| `getCategory()` | 分类（如「我的工具」「地块分析」），用于子菜单分组；同名分类自动相邻 |
| `getDescription()` | 多行说明，显示在菜单项工具提示中；功能不可用时也会展示给用户 |
| `isAvailable(ctx)` | **界面线程**调用：当前项目是否满足运行条件。必须快速返回、不抛异常（框架兜底捕获） |
| `execute(ctx)` | **工作线程**调用：执行功能。用户取消应安静返回；真正出错直接抛异常，由框架统一弹错误框 |

### `FeatureContext` 提供什么

| 能力 | 用法 |
|---|---|
| 地块数据 | `ctx.getPlotManager()` —— 当前项目的全部地块，可直接增删改 |
| 输入工具 | `ctx.getInputCollector()` —— `chooseFile(FileChooserSpec.saveFile(...))` 弹保存对话框、`confirmYesNo(...)` 做删除前确认 |
| 进度报告 | `ctx.getProgressSink().setStatus(...)` —— 更新进度对话框状态文字（线程安全） |
| 展示结果 | `ctx.reportInfo(title, message)` / `ctx.reportError(title, message)` —— 由框架切回界面线程弹框 |
| 刷新视图 | `ctx.refreshEditor()` —— 修改地块后刷新编辑器/图层树/属性面板 |
| 标记修改 | `ctx.markUnsavedChanges()` —— 任何改动了地块数据的操作都应调用 |
| 项目信息 | `ctx.getCurrentProjectFile()`（`.apgproj` 路径，可能为 `null`）、`ctx.getProjectName()` |

> 框架在 `execute` 成功结束后会**自动**刷新一次编辑器视图；修改了数据时
> 仍应显式调用 `markUnsavedChanges()`，「文件 → 保存」提示才会出现。

### 实现约束

- 实现类**无状态**：同一个实例会被反复调用，跨调用的状态请放进
  `FeatureContext` 或项目数据本身。
- `execute` 在工作线程运行，**禁止直接创建或操作 Swing 组件**
  （`JOptionPane`、`JFrame` 都不行）。一切用户交互走 `FeatureContext` 的回调。
- 用户取消（确认框选「否」、文件选择器点「取消」）应当安静返回，
  不抛异常、不弹错误框。

### 参考实现

主工程自带四个内置功能插件，全部位于 `plugin/builtin/feature/`，
覆盖了典型用法，是第三方插件的最好模板：

| 功能 | id | 演示的用法 |
|---|---|---|
| 地块统计报告 | `builtin.plot_statistics` | 只读分析 + `reportInfo` 多行结果输出 |
| 按 ID 批量命名空名地块 | `builtin.auto_name` | 修改数据 + `markUnsavedChanges` + `refreshEditor` |
| 删除零面积退化地块 | `builtin.remove_degenerate` | 破坏性操作 + `confirmYesNo` 确认 + `deletePlots` |
| 导出 ID/名称清单 CSV | `builtin.export_id_name_csv` | `FileChooserSpec.saveFile(...)` 收集输出路径 + 写文件 |

---

## 7. 实现 `ConversionMode` 接口（只读导入）

| 方法 | 说明 |
|---|---|
| `getId()` | 稳定唯一标识，如 `"my_game"`；不含空格/中文，用于注册表查找与持久化 |
| `getDisplayName()` | 菜单项与对话框标题，如「我的游戏地块转换」 |
| `collectInputs(collector, ctx)` | 用 `collector.chooseFile(FileChooserSpec.file(...))` 收集输入，写入 `ctx` 的槽位；返回 `false` 表示用户取消 |
| `loadDefinitions(importer, ctx, progress)` | 把定义灌入 `ParadoxMapImporter`；随后框架统一执行 `loadProvinceImage` + `extractProvinces` |
| `describeResultStats(importer)` | 成功摘要里的模式统计行（无则 `""`） |
| `describeExpectedInput()` | 失败时的输入格式提示（多行纯文本） |
| `usesYmlTranslationToggle()` | 是否在设置对话框显示「使用YML翻译地名」复选框 |
| `resolveYmlSource(ctx, checked)` | 默认实现已覆盖开关语义，一般不用覆盖 |

`ConversionContext` 提供通用槽位：`mapImage` / `definitionFile` / `ymlDir` /
`defaultMapFile` / `locationTemplatesFile` / `adjacenciesFile` /
`stateRegionsDirectory`，外加一个泛型属性表 `setAttribute/getAttribute`。

`InputCollector` 提供：`chooseFile` / `requireFile` / `requireDirectory` /
`showInfoMessage` / `firstExistingFile` / `findFirstYmlFile`。

最简参考：主工程 `plugin/builtin/Eu4Mode.java`（53 行）；
零定义参考：随附示例 `plugins-src/rawcolormap`。

---

## 8. 编译与打包

### 8.1 用随附脚本（推荐）

前提：主 jar 已构建（`build.bat` / `build.sh`）。然后：

```bat
:: 构建 plugins-src/ 下全部插件
build-plugins.bat

:: 或只构建一个
build-plugins.bat rawcolormap
```

脚本对 `plugins-src/<名字>/` 下每个插件做：编译 `src/main/java` →
拷贝 `src/main/resources`（含 service 文件）→ 打成 `APG/plugins/<名字>.jar`。
`build.bat` / `build.sh` 末尾会自动调用插件构建阶段。

插件目录约定：

```
plugins-src/my-mode/
├── src/main/java/com/example/MyGameMode.java
├── src/main/resources/META-INF/services/plotgenerator.plugin.ConversionMode
└── README.md（可选）
```

### 8.2 独立工程手动打包

APG 内置的 JRE 是 jlink 定制的运行时，**不含编译器**；插件开发请用完整 JDK 11+：

```bat
javac -encoding UTF-8 --release 11 ^
  -cp "APG\automated-plot-generator-1.5.5.jar;lib\*" ^
  -d build MyGameMode.java

jar cf my-mode.jar -C build .
```

把主 jar 与 `lib/*.jar` 当作编译依赖即可，**不要**把它们的类打进插件 jar
（parent-first 会用应用的版本，打进去只是浪费空间）。
开发完成后既可以用上面的插件管理对话框「安装插件...」直接装入，
也可以把 jar 拷进 `APG/plugins/`。

### 8.3 Maven

`pom.xml` 已修复（1.5.5 + flatlaf/jts/gson 依赖，shade 插件带
`ServicesResourceTransformer` 合并 service 文件）。插件工程把主工程
`com.plotgenerator:automated-plot-generator:1.5.5` 作为 provided 依赖即可。

---

## 9. 测试你的插件

最省事的方式：把插件 jar 放到主程序旁边的 `plugins/`，启动主程序，
然后：

- 旧版 `ConversionMode`：看欢迎页「P社四萌地图转换」弹菜单里有没有多出你的模式；
- 新版 `MapFormat`：打开 **工具(T) → 地块格式转换(F)...**（或欢迎页「地块格式转换」），
  你的格式会出现在源 / 目标下拉框中；
- 功能插件 `FeaturePlugin`：打开 **工具(T) → 功能插件(G)**，
  你的功能会按分类出现在子菜单中（当前项目不满足 `isAvailable` 时条目置灰）。

加载失败时（javaw 启动没有控制台）会弹一个警告对话框列出原因。

调试技巧：用 `java -jar`（而非 `javaw`）启动可以看到 `[plugin]` 开头的
全部诊断；或设置系统属性 `plotgenerator.plugins.dir` 指向开发目录，
免得每次拷 jar：

```bat
java -Dplotgenerator.plugins.dir=G:\my-plugin\target -jar automated-plot-generator-1.5.5.jar
```

---

## 10. 在应用界面内配置插件

主界面菜单 **工具(T) → 插件管理(P)...** 打开插件管理对话框，无需编辑任何文件。
对话框分两个页签：

**「转换模式」页**（旧版 `ConversionMode`）：

- **列表**：全部已注册模式（显示名 / 模式 id / 来源，来源为「内置」或 jar 文件名）
- **启用复选框**：控制欢迎页「P社四萌地图转换」弹菜单中出现的模式，
  以及该模式是否参与「地块格式转换」；状态即时生效并持久化到
  `config/plotgenerator_config.properties`

**「功能插件」页**（`FeaturePlugin`）：

- **列表**：全部已注册功能（显示名 / 功能 id / 分类 / 来源）
- **启用复选框**：控制 **工具(T) → 功能插件(G)** 子菜单中出现的条目；
  状态即时生效并持久化（`features.disabled` 配置项）

两页共用：

- **安装插件...**：选择本地 jar，热拷入 `plugins/` 目录并立即注册（无需重启）。
  一个 jar 同时提供的几种 service 会被两个注册表各自尝试注册。
- **卸载选中**：从注册表移除外部插件并删除 jar；内置条目不可卸载但可禁用
- **打开插件目录 / 插件开发文档**：一键定位
- 加载失败的原因（损坏的 jar 等）也会在启动时以对话框提示

> Windows 上插件 jar 被类加载器锁定时无法立即删除，卸载会把 jar 名记入
> 配置的 `plugins.pendingRemoval`，**下次启动时在插件加载之前自动清理**。

---

## 11. 随附示例：`rawcolormap`

**通用色块图转换**——只需要一张「每个区域一种纯色」的色块图，
不需要任何游戏定义文件。地块定义由图片中的唯一颜色自动生成
（复用引擎的「图片颜色兜底」路径，与 EU5 无 `00_default.txt` 时相同）。

源码在 `plugins-src/rawcolormap/`，构建后是 `plugins/rawcolormap.jar`。
它同时是「目录结构怎么摆、service 文件怎么写、脚本怎么用」的参考模板。

---

## 12. 实战踩坑总结：让游戏真正加载你导出的地图

> 本节来自一次真实的排查经历：导出 AoC2 地图后游戏「第一秒闪退」。
> 排查过程中出现的每一个错误结论（OpenGL 不支持、省份 ID 超限、背景图缺失……）
> **都是因为在修好上一层之前看不到下一层**。这里把最终确认的四层问题记下来，
> 供任何「目标格式是某游戏」的插件参考。核心方法论见 12.5。

### 12.1 不要给游戏的 JSON 文件加 UTF-8 BOM

**症状**：游戏启动时抛
`com.badlogic.gdx.utils.SerializationException: Error parsing JSON on line 2 near: ?{`。

**根因**：LibGDX 的 `JsonReader` 不识别 UTF-8 BOM（`EF BB BF`），
会把 BOM 三个字节当成正文内容，于是"第 1 行"其实是 BOM，
报错的"第 2 行"指向真正的第一行 `{`，`?` 就是 BOM 被解码失败的占位符。

**验证方法**：对比游戏自带、确认能跑的地图文件字节。
原版六个地图的 `config.json` **全部无 BOM**；曾经能跑、后来坏掉的三个文件
**全部有 BOM**——BOM 是某次"修复"时被加进去的。

**结论**：写任何给游戏读的 JSON / 文本文件时，**默认不带 BOM**，
除非已确认该游戏需要它（用原版文件的字节验证，而不是猜）。
插件里所有 `writeText()` 写出的文件都应是纯 UTF-8 无 BOM。

### 12.2 清单类文件绝不能写成空文件

**症状**：游戏加载到
`age.of.civilizations2.jakowski.lukasz.Game_Scenarios.loadGame_Scenarios` 时抛
`java.lang.IndexOutOfBoundsException: Index: 0, Size: 0`。

**根因**：`scenarios/Age_of_Civilizations` 是剧本清单，游戏读取后按 `;` 切分
再遍历。插件原本把它写成 **0 字节空文件**；`"".split(";")` 返回 `[""]`
（长度 1，唯一元素是空串），随后 `list.get(0)` 拿到空名，
去读 `scenarios//_INFO` 这类不存在的路径 → 越界或文件未找到 → 闪退。

**正确做法**：清单要么完全不写（让游戏回退），要么写出**真实存在**的条目。
aoc2 插件现在会生成一个最小可用剧本 `empty`：
清单写 `empty;`，并配套写出 `scenarios/empty/empty_INFO.json`
与省份数据，游戏就能正常加载进主界面。

**通用规律**：凡是「`名字;名字;名字;` 格式的清单文件」，写空 = 写一个
指向空字符串的引用。游戏不会把空串跳过，它会把空串当成一个真实条目去访问。

### 12.3 剧本/存档需要一整套配套文件，不是一个文件

**症状**：修好清单后，游戏抛
`GdxRuntimeException: File not found: map\EarthM\scenarios\empty\empty_W`。

**根因**：游戏加载一个剧本时，会读 `<剧本名>_W`、`_A`、`_C`、`_D`、
`_HRE`、`_PD`、`_INFO.json` 等一堆 Java 序列化文件（`ObjectOutputStream` 格式），
少任何一个都 `File not found`。这些文件是游戏自己的类（如
`Scenario_WastelandProvinces_GameData`）序列化出来的。

**启示**：**导出"游戏内格式"时，去参考一份游戏自带的真实存档/剧本目录**，
把它需要的文件列成清单逐一核对，而不是只写清单文件本身。
不确定的字段宁可复制原版模板（如从游戏的 `scenarios/5/` 复制一套再改名），
也不要留空。

### 12.4 "游戏进不去"可能根本不是地图的问题

**症状**：所有地图数据修好后，游戏仍然启动即退出，且 stderr 无任何异常——
完整跑完了语言→文明→领袖→剧本的加载链，然后 `dispose` 退出。

**根因**：测试环境是**远程/虚拟显示会话**，Win32 直测
`SetPixelFormat()` 返回 `false`、`wglCreateContext()` 返回 `0`——
该会话的桌面 DC 无法创建 OpenGL 渲染上下文。LWJGL 窗口自始至终没有出现，
游戏完成数据加载后因无窗口而退出。这与地图数据完全无关：
**原版自带地图在同一会话里同样进不去**。

**排查手段**（按顺序）：

1. 先确认**原版地图**能不能进。如果原版也进不去，问题 100% 在环境，
   不要再改地图数据。
2. 反编译/exe 提取看游戏怎么读配置——`AoC2.exe` 的 `DesktopLauncher`
   读 `config.ini`（`WIDTH`/`HEIGHT`/`FULLSCREEN`/`VSYNC`），
   写一个 `FULLSCREEN=0` 的 config.ini 能绕过「切换显示模式失败」这一层。
3. 用 Win32 直测 OpenGL 上下文能否创建（`SetPixelFormat` + `wglCreateContext`），
   区分"显示模式问题"与"OpenGL 上下文问题"。
4. 确认会话类型：`SESSIONNAME` 环境变量、WTS connect state、
   虚拟显示器数量（`Win32_VideoController` 里出现 IddDesk / 虚拟显示适配器
   通常意味着远程或虚拟会话）。

**给自动化测试的建议**：把"游戏能进"拆成两段独立断言——
（a）**数据加载链**完整跑完无异常（可在无显示环境用 stdout/stderr 断言），
（b）**渲染窗口**出现且持续（需要真实显示器或可用的 GL 上下文）。
两者混在一起测，会把环境问题误判成数据问题。

### 12.5 方法论：闪退是分层的，每层只暴露下一层

这一节的价值不在四个具体 bug，而在排查方式：

- **"第一秒闪退"不是一个问题，是 N 个独立 bug 的叠加表现**。
  每修好一个，才能看到下一个；每个都长得像"整个游戏坏了"。
- **在看到下一层错误之前，不要下结论**。这次出现过的错误结论包括
  "OpenGL 不支持是主因"、"省份 ID 超出 short 上限"、"背景图缺失"、
  "编译环境缺依赖类"——事后全部被推翻或不相关。
- **用原版/已知良好的文件做对照**。BOM 问题就是靠"逐个对比原版地图的
  config.json 字节"定位的：能跑的全无 BOM，坏掉的全有 BOM。
  这个对照法比读代码猜有效得多。
- **编译失败先怀疑类路径，再怀疑环境**。曾经"缺 plotgenerator.core 类"
  被当成"构建环境不完整"，实际上类全在主 jar 里，只是类路径指错了 jar。
  先把类路径对上再谈缺不缺依赖。
- **GUI 打不通时绕过 GUI**。Swing 应用的 UI Automation / 截图 OCR 经常不可用
  （本例中 UI Automation 对 Swing 窗口返回 0 个子控件），
  此时直接用插件 API 写个无头驱动（见 `plugins-src/headless/`），
  把转换变成可脚本化、可用 stdout 断言的命令行操作。
