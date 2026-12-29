# 自动化地块生成器 (Automated Plot Generator / APG)

一个 **Java Swing 桌面应用**：把位图/矢量地图自动矢量化为可编辑地块（`PlotObject`），
并导出为 **AoH3 / P 社游戏 / AoC2(AoH2) / 项目文件 / SVG / GeoJSON / CSV** 等地图数据包。

内置「**任意地块格式互转**」：任意两种格式之间，只要源可读、目标可写即可双向转换，
插件提供的格式自动参与。

## 快速事实

| 项 | 值 |
|---|---|
| 版本 | v1.5.5 |
| 主类 | `plotgenerator.Main`（`src/main/java/plotgenerator/Main.java`） |
| 编译目标 | Java `--release 11`（用 JDK 11+ 编译） |
| GUI | Swing + FlatLaf 3.5.2（暗色主题） |
| 几何核心 | JTS 1.19.0 |
| JSON | Gson 2.10.1 |
| 源码规模 | `src/main/java` 96 个类 + 33 个调试/测试类；`plugins-src/` 3 个插件 |
| 运行参数 | `-XX:+UseSerialGC -Xms64m -Xmx1400m` |
| 发行包 | `APG/` 自包含文件夹：主 jar + jlink 定制 JRE + `plugins/` + `docs/` |

## 支持的格式

**内置**：P 社六种（EU4 / HOI4 / EU5 / Imperator / Victoria3 / CK3，读+写）、
AoH3（读+写）、项目文件（读+写）、SVG（读+写）、GeoJSON（读+写）、DXF（只读）、
黑线手绘线稿（只读）、CSV（只写）。

**插件**：`AoC2/AoH2/AoH2DE` 地图（读+写，见 `plugins-src/aoc2/`）、
`Photoshop PSD` 地图（只读导入：手绘省界 + 可选海岸线底图，见 `plugins-src/psd/`）、
通用色块图（读，见 `plugins-src/rawcolormap/`）。

## 目录结构

```
apg-source/
├── src/                     # 主程序源码
│   ├── main/java/plotgenerator/
│   │   ├── core/            # 核心数据模型（PlotObject / PlotManager / PlotType）
│   │   ├── importer/        # 矢量/位图导入与 P 社定义加载
│   │   ├── recognizer/      # 地块识别与拓扑分析
│   │   ├── memory/          # 对象池 / LRU 缓存 / 内存监控
│   │   ├── persistence/     # 项目保存与 AoH3 导入导出
│   │   ├── plugin/          # 三套插件 SPI + 内置格式与功能
│   │   ├── ui/              # Swing 界面
│   │   └── util/            # 几何工具与配置
│   └── test/                # 调试与单元测试
├── plugins-src/             # 外部插件源码（开发参考）
│   ├── aoc2/                # AoC2/AoH2/AoH2DE 地图格式插件
│   ├── psd/                 # Photoshop PSD 地图导入插件（低内存流式解析）
│   └── rawcolormap/         # 通用色块图插件（示例）
├── lib/                     # 依赖 jar（gson / flatlaf / jts）
├── docs/                    # 文档
│   ├── plugin-development.md  # ★ 插件开发完整指南（含 AoC2 格式踩坑总结）
│   ├── spec.md
│   ├── tasks.md
│   └── checklist.md
├── build.bat / build.sh     # 构建脚本（编译 + 打包 + jlink 定制 JRE）
├── build-plugins.bat        # 插件构建脚本
├── pom.xml                  # Maven 配置
└── changed.md               # 变更记录
```

## 构建

### 方式一：脚本构建（推荐，产出完整发行包）

```bash
# Windows
build.bat

# Linux / macOS
sh build.sh
```

脚本会：编译 `src/main/java` → 解包 `lib/` 依赖 → 打包主 jar →
构建插件 jar → `jlink` 定制 JRE → 组装 `APG/` 发行文件夹。

**插件单独构建**：

```bash
build-plugins.bat           # 全部插件
build-plugins.bat aoc2      # 仅 aoc2
```

### 方式二：Maven

```bash
mvn clean compile    # 编译
mvn test             # 测试
mvn package          # 打包
```

### 插件单独编译（不用构建脚本）

```bash
javac -encoding UTF-8 --release 11 ^
  -d APG/plugins/aoc2_build ^
  -cp "APG/automated-plot-generator-1.5.5.jar;lib/*" ^
  @sources.txt
jar cf APG/plugins/aoc2.jar -C APG/plugins/aoc2_build .
```

> 类路径的关键是 **APG 主 jar**（`automated-plot-generator-1.5.5.jar`）——
> 它包含了全部插件 API 与依赖类。不要用 `PlotGenerator.jar` 之类的旧名字。

## 运行

```bash
# Windows
APG/run.bat

# Linux / macOS
sh APG/run.sh
```

发行包自带 jlink 定制的最小 JRE，无需系统已安装 Java。
首次启动会用 `-XX:+UseSerialGC` 重启自身一次，属预期。

## 插件开发

**见 [docs/plugin-development.md](docs/plugin-development.md)**——包含三套 SPI 的完整说明、
从零开发一个格式插件的步骤，以及 **AoC2 格式导出的实战踩坑总结**
（JSON BOM、空剧本清单、游戏加载链等，对写"目标为某游戏"的插件尤其有参考价值）。

三套 SPI：

| SPI | 扩展什么 | service 文件 |
|---|---|---|
| `MapFormat`（推荐） | 可读可写的地块格式，参与任意格式互转 | `META-INF/services/plotgenerator.plugin.MapFormat` |
| `ConversionMode`（旧版） | 只读的导入源格式 | `META-INF/services/plotgenerator.plugin.ConversionMode` |
| `FeaturePlugin` | 对当前地块执行的操作（统计/重命名/清理…） | `META-INF/services/plotgenerator.plugin.FeaturePlugin` |

插件 jar 放进主程序旁边的 `plugins/` 目录即自动发现，无需重启。

## 无头（headless）批量转换

GUI 之外，可用插件 API 直接驱动转换。示例驱动见
`plugins-src/headless/`（随 aoc2 插件一起提供）：

```bash
java -Xmx2g -cp "headless/build;APG/automated-plot-generator-1.5.5.jar;APG/plugins/aoc2.jar;lib/*" \
  plotgenerator.driver.HeadlessConvert <源地图目录> <输出目录> <地图名>
```

## 许可证

本项目仅供学习和研究使用。依赖（Gson / FlatLaf / JTS）均为各自的开源协议。
