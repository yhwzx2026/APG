# APG —— 自动化地块生成器（自包含发行包）

本文件夹包含**应用完整运行所需的一切**，可整体拷贝到任意位置独立运行，
不依赖系统已安装的 Java，也不依赖本文件夹之外的任何内容。

## 目录结构

```
APG/
├── automated-plot-generator-1.5.5.jar   # 应用主程序（含全部依赖的胖包）
├── jre/                                 # 定制的最小 JRE（jlink 生成，约 50MB）
├── run.bat / run.sh                     # 启动脚本（使用内置 JRE）
├── plugins/                             # 插件目录（自动扫描，三套插件 SPI 共用）
│   ├── aoc2.jar                         # AoC2/AoH2 地图格式插件
│   ├── psd.jar                          # Photoshop PSD 地图直接导入插件（手绘省界 + 海岸线底图）
│   └── rawcolormap.jar                  # 随附示例插件：通用色块图转换
├── plugins-src/                         # 插件源码（开发参考）
│   ├── aoc2/                            # AoC2 格式插件源码（含无头转换驱动）
│   ├── psd/                             # PSD 导入插件源码、说明与单独构建脚本
│   └── rawcolormap/                     # 示例插件源码
├── docs/
│   └── plugin-development.md            # 插件开发完整指南（含实战踩坑总结）
└── config/                              # 运行期自动生成：配置与插件启停状态
```

> 无关的构建产物、历史文件、源码均**不在**本文件夹内。

## 运行

Windows：双击 `run.bat`（或命令行执行）。Linux/macOS：`sh run.sh`。
若 `jre/` 与当前系统不匹配（例如在 Linux 构建、拿到 Windows 使用），
启动脚本会自动回退到系统 `java` / `javaw`（需 Java 11+）；也可以在 Windows 上
重新执行 `build.bat` 生成自带的 Windows JRE。

首次启动应用会用 `-XX:+UseSerialGC` 重启自身一次，属预期现象。
插件加载失败时会弹对话框提示（`javaw` 无控制台，这是唯一可见渠道）。

## 应用内的插件入口

主界面菜单 **工具(T)** 下有三个与插件相关的入口：

- **地块格式转换(F)...** —— 「任意格式互转」统一一对对话框：在任意两种地块
  格式之间转换（源格式可读、目标格式可写即可，方向可交换），也可只导入进
  编辑器不写出文件。内置格式中，P 社六种游戏、项目文件、SVG、
  *AoH3 地图*与 *GeoJSON* 都是双向的，既能作为输入源也能作为输出目标
  （例如可把一份 AoH3 地图直接转成 EU4 省份图，或把 GeoJSON 导入后再导出为
  CK3 格式）；插件提供的格式自动出现在两侧下拉框中。
- **功能插件(G)** —— 由插件提供的地块操作功能（统计、批量命名、数据清理等），
  按分类分组；当前项目不满足运行条件的条目会置灰。
- **插件管理(P)...** —— 见下节。

## 在应用内配置插件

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

## 开发插件

见 `docs/plugin-development.md`。应用有三套插件 SPI，`plugins/` 目录三套共用：

| SPI | 扩展什么 | service 文件 |
|---|---|---|
| `ConversionMode`（旧版） | 只读导入源格式 | `META-INF/services/plotgenerator.plugin.ConversionMode` |
| `MapFormat`（推荐） | 可读可写的地块格式，参与任意格式互转 | `META-INF/services/plotgenerator.plugin.MapFormat` |
| `FeaturePlugin` | 对当前项目执行的操作 | `META-INF/services/plotgenerator.plugin.FeaturePlugin` |

本文件夹的 JRE 不含编译器（jlink 定制），插件开发请用完整的 JDK 11+。
依赖：`automated-plot-generator-1.5.5.jar`（胖包已包含全部 API 与依赖类）。

插件开发文档末尾（第 12 节）有一份**实战踩坑总结**——
记录了导出 AoC2 地图后游戏「第一秒闪退」的四层真实根因
（JSON BOM、空剧本清单、配套文件缺失、OpenGL 会话环境），
对任何「目标格式是某游戏」的插件尤其有参考价值。
