# 示例插件：通用色块图转换（rawcolormap）

这是「地块转换器」插件机制的**参考实现**，演示如何在不改动主工程的前提下，
新增一种地块转换模式，并把它作为外部插件 jar 加载。

## 功能

只需要一张**色块图**（每个区域一种唯一颜色），不需要任何游戏定义文件。
地块定义由图片中的唯一颜色自动生成，然后走主引擎统一的矢量化流程。

## 目录结构

```
plugins-src/rawcolormap/
├── src/main/java/plotgenerator/plugin/sample/RawColorMapMode.java
└── src/main/resources/META-INF/services/plotgenerator.plugin.ConversionMode   ← ServiceLoader 注册文件
```

`META-INF/services/plotgenerator.plugin.ConversionMode` 只有一行：
插件实现类的全限定名 `plotgenerator.plugin.sample.RawColorMapMode`。

## 编译打包

在主 jar 已经构建完成后，执行：

```bat
build-plugins.bat
```

会把 `plugins-src/*` 下每个插件分别打成 `plugins/<插件目录名>.jar`。
本插件会生成 `plugins/rawcolormap.jar`。启动主程序时会自动发现它，
欢迎页「P社四萌地图转换」弹菜单里就会多出「通用色块图转换（插件示例）」一项。

也可以只单独构建这一个插件：

```bat
build-plugins.bat rawcolormap
```

## 自己写一个插件需要什么

1. 新建一个工程或目录，把主 jar（`automated-plot-generator-1.5.5.jar`）
   和 `lib/*.jar` 作为编译依赖；
2. 实现 `plotgenerator.plugin.ConversionMode`（8 个方法，见主工程
   `PROJECT_GUIDE.md` §12）；
3. 在 `META-INF/services/plotgenerator.plugin.ConversionMode` 里写实现类全名；
4. 打成 jar 放进主程序旁边的 `plugins/` 目录。

关键点：**矢量化（洪水填充 / 边界追踪 / 拓扑保持简化）与模式无关**，
由 `ParadoxMapImporter` 统一完成；一个新模式通常只是
「一份定义加载逻辑 + 一组输入文件规格」。本示例是最极端的一端——
连定义加载都省了，直接用图片颜色兜底。
