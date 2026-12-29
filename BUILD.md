# APG 源码包说明

本包为 Automated Plot Generator（APG 1.5.5）全部源码，不含预编译 jar 与 JRE。

## 目录

- `src/`：主程序源码（Java，137 个类）
- `plugins-src/`：插件源码
  - `psd/`：PSD 图层导入插件
  - `aoc2/`：AoH2 / AoH2DE 地图格式插件（含 `README.md` 格式说明与 `src/test` 往返测试）
  - `rawcolormap/`：原始颜色图导入插件
  - `headless/`：无头批量转换驱动
- `docs/`：设计与格式文档
- `changed.md`：历次代码变更记录
- `pom.xml`、`build.sh` / `build.bat` / `build-plugins.bat`：构建脚本

## 构建

需要 JDK 11+（推荐 17）。

```bash
# 主程序
./build.sh            # Windows 用 build.bat

# 插件（在各自目录下，或参考 build-plugins.bat）
javac -encoding UTF-8 --release 11 -cp automated-plot-generator-1.5.5.jar -d out $(find src/main/java -name '*.java')
```

主程序 jar 为 `automated-plot-generator-1.5.5.jar`，插件运行时放入 `plugins/` 目录即可。

## aoc2 插件测试

```bash
javac -encoding UTF-8 --release 11 -cp automated-plot-generator-1.5.5.jar -d out $(find src/main/java src/test/java -name '*.java')
java -Djava.awt.headless=true -Xmx1400m -cp out:automated-plot-generator-1.5.5.jar plotgenerator.plugin.aoc2.AoC2RoundTripTest
```
