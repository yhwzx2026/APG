# 自动化地块生成器应用程序规格说明

## 1. 项目概述

### 1.1 项目名称
自动化地块生成器 (Automated Plot Generator)

### 1.2 项目目标
基于现有 MapEditor 代码资源，开发一个功能完善的自动化地块生成器应用程序，支持矢量图导入、自动识别封闭图形、生成可编辑地块对象，并具备高效的内存管理机制。

### 1.3 技术栈
- **编程语言**: Java 11+
- **GUI框架**: Java Swing
- **图形处理**: Java 2D API (java.awt.geom)
- **数据格式**: JSON (Gson库)
- **构建工具**: Maven/Gradle

---

## 2. 功能模块规格

### 2.1 矢量图导入模块

#### 2.1.1 支持的矢量图格式
| 格式 | 优先级 | 说明 |
|------|--------|------|
| SVG | 高 | 可缩放矢量图形，XML格式 |
| DXF | 高 | AutoCAD交换格式 |
| AI | 中 | Adobe Illustrator格式（需转换） |
| EMF | 中 | Windows增强型图元文件 |
| PDF | 低 | 可导入矢量部分 |

#### 2.1.2 导入功能规格
```
功能ID: VI-001
功能名称: 文件选择与导入
描述: 提供多种文件导入方式

输入:
  - 文件路径 (String)
  - 文件格式 (Enum: SVG, DXF, AI, EMF, PDF)

输出:
  - 解析后的图形数据对象 (VectorGraphicsData)

处理流程:
  1. 检测文件格式
  2. 选择对应的解析器
  3. 解析矢量图形数据
  4. 提取路径信息
  5. 返回结构化数据

错误处理:
  - ERR-VI-001: 不支持的文件格式
  - ERR-VI-002: 文件损坏或格式错误
  - ERR-VI-003: 内存不足
```

#### 2.1.3 拖放操作规格
- 支持从文件管理器拖放文件到应用程序窗口
- 支持多文件同时拖放
- 拖放时显示视觉反馈（高亮边框）
- 文件类型过滤（仅接受支持的格式）

#### 2.1.4 进度显示规格
- 导入进度条显示
- 显示当前处理阶段
- 支持取消导入操作
- 显示已处理/总图形数量

---

### 2.2 地块识别与生成系统

#### 2.2.1 封闭图形识别算法
```
算法ID: PR-001
算法名称: 封闭路径检测算法

输入:
  - 路径点集合 List<Point>
  - 容差阈值 (double, 默认: 1.0)

输出:
  - 是否为封闭图形 (boolean)
  - 封闭区域面积 (double)
  - 边界框 (Rectangle2D)

算法步骤:
  1. 检查首尾点距离是否小于阈值
  2. 计算路径包围面积
  3. 检测自相交
  4. 验证路径完整性
```

#### 2.2.2 图形边界提取规格
```
功能ID: PR-002
功能名称: 边界提取

处理步骤:
  1. 遍历所有路径点
  2. 计算最小外接矩形
  3. 提取凸包
  4. 简化边界点（Douglas-Peucker算法）
  5. 输出优化后的边界路径

参数:
  - 简化容差: 0.5-5.0 像素
  - 最小点数: 3
```

#### 2.2.3 拓扑关系分析
```
功能ID: PR-003
功能名称: 拓扑关系分析

分析类型:
  - 包含关系: A contains B
  - 相邻关系: A adjacent B
  - 重叠关系: A overlaps B
  - 分离关系: A disjoint B

数据结构:
  - 邻接矩阵 (Adjacency Matrix)
  - 邻接表 (Adjacency List)
```

#### 2.2.4 地块对象数据结构
```java
public class PlotObject {
    private int id;                      // 地块唯一标识
    private String name;                 // 地块名称
    private PlotType type;               // 地块类型
    private List<Point2D> boundaryPoints; // 边界点集合
    private double area;                 // 面积
    private Point2D center;              // 中心点
    private Rectangle2D bounds;          // 边界框
    private List<Integer> neighbors;     // 邻接地块ID
    private Map<String, Object> properties; // 自定义属性
}

public enum PlotType {
    LAND,           // 陆地
    WATER,          // 水域
    FOREST,         // 森林
    MOUNTAIN,       // 山地
    URBAN,          // 城市区域
    AGRICULTURAL,   // 农业用地
    CUSTOM          // 自定义类型
}
```

#### 2.2.5 地块属性编辑界面
```
界面ID: UI-001
界面名称: 地块属性编辑器

可编辑属性:
  - 名称 (String, 最大长度: 100字符)
  - 类型 (Enum选择)
  - 颜色 (Color选择器)
  - 标签 (List<String>)
  - 自定义属性 (Key-Value对)

操作按钮:
  - 保存修改
  - 重置
  - 删除地块
  - 合并地块
```

---

### 2.3 内存优化策略

#### 2.3.1 资源池化设计
```
设计ID: MEM-001
设计名称: 对象池管理

池化对象:
  - Point2D对象池
  - GeneralPath对象池
  - BufferedImage对象池

池配置:
  - 初始大小: 1000
  - 最大大小: 10000
  - 增长因子: 1.5
  - 空闲超时: 60秒
```

#### 2.3.2 分层处理架构
```
层级ID: MEM-002
架构名称: 四层处理架构

Layer 1 (内存层):
  - 当前编辑的地块数据
  - 最大容量: 100个地块

Layer 2 (缓存层):
  - LRU缓存最近访问的地块
  - 最大容量: 500个地块

Layer 3 (临时文件层):
  - 序列化到临时文件
  - 按需加载

Layer 4 (持久化层):
  - 最终保存的文件
  - JSON格式存储
```

#### 2.3.3 内存监控模块
```java
public class MemoryMonitor {
    private static final double WARNING_THRESHOLD = 0.6;  // 60%警告阈值
    private static final double CRITICAL_THRESHOLD = 0.8; // 80%临界阈值
    
    public void checkMemoryUsage() {
        Runtime runtime = Runtime.getRuntime();
        long usedMemory = runtime.totalMemory() - runtime.freeMemory();
        long maxMemory = runtime.maxMemory();
        double usageRatio = (double) usedMemory / maxMemory;
        
        if (usageRatio > CRITICAL_THRESHOLD) {
            triggerEmergencyCleanup();
        } else if (usageRatio > WARNING_THRESHOLD) {
            triggerCacheClear();
        }
    }
}
```

#### 2.3.4 性能指标
| 指标 | 目标值 | 测试条件 |
|------|--------|----------|
| 最大内存占用 | <60%系统可用内存 | 1000+复杂地块 |
| 单地块加载时间 | <50ms | 1000点地块 |
| 批量导入速度 | >100地块/秒 | 简单多边形 |
| 内存泄漏 | 0 | 24小时连续运行 |

---

### 2.4 用户界面规格

#### 2.4.1 主界面布局
```
+--------------------------------------------------+
|  菜单栏  [文件] [编辑] [视图] [工具] [帮助]        |
+--------------------------------------------------+
|  工具栏  [导入] [导出] [选择] [编辑] [删除]        |
+------------------+-------------------------------+
|                  |                               |
|   项目树面板     |      主编辑区域               |
|   (图层列表)     |      (矢量图显示)             |
|                  |                               |
|   - 背景图层     |                               |
|   - 地块图层     |                               |
|   - 标注图层     |                               |
|                  |                               |
+------------------+-------------------------------+
|  属性面板  [名称] [类型] [面积] [属性...]         |
+--------------------------------------------------+
|  状态栏  [坐标] [缩放] [地块数] [内存使用]        |
+--------------------------------------------------+
```

#### 2.4.2 快捷键规格
| 快捷键 | 功能 |
|--------|------|
| Ctrl+O | 打开文件 |
| Ctrl+S | 保存 |
| Ctrl+Z | 撤销 |
| Ctrl+Y | 重做 |
| Delete | 删除选中 |
| Space | 平移模式 |
| +/- | 缩放 |
| Ctrl+A | 全选 |
| Escape | 取消选择 |

---

## 3. 数据格式规格

### 3.1 项目文件格式 (.apgproj)
```json
{
  "version": "1.0.0",
  "name": "项目名称",
  "created": "2026-05-02T00:00:00Z",
  "modified": "2026-05-02T00:00:00Z",
  "settings": {
    "backgroundPath": "path/to/background.png",
    "gridEnabled": true,
    "gridSize": 10
  },
  "plots": [
    {
      "id": 0,
      "name": "地块_0",
      "type": "LAND",
      "points": [[x1,y1], [x2,y2], ...],
      "properties": {}
    }
  ]
}
```

### 3.2 导出格式
- JSON格式 (默认)
- GeoJSON格式
- CSV格式 (属性表)
- Shapefile格式 (可选)

---

## 4. 接口规格

### 4.1 核心API
```java
public interface IVectorImporter {
    VectorGraphicsData importFile(File file) throws ImportException;
    boolean isFormatSupported(String format);
    List<String> getSupportedFormats();
}

public interface IPlotRecognizer {
    List<PlotObject> recognizePlots(VectorGraphicsData data);
    RecognitionResult recognizeWithConfidence(VectorGraphicsData data);
}

public interface IMemoryManager {
    void allocate(Object obj);
    void release(Object obj);
    MemoryStatus getStatus();
    void setThreshold(double threshold);
}

public interface IPlotEditor {
    void createPlot(List<Point2D> points);
    void updatePlot(int plotId, PlotObject newData);
    void deletePlot(int plotId);
    void mergePlots(List<Integer> plotIds);
    void splitPlot(int plotId, Line2D splitLine);
}
```

---

## 5. 质量保证规格

### 5.1 测试覆盖率
- 单元测试覆盖率: >80%
- 集成测试覆盖率: >60%
- 关键模块覆盖率: >95%

### 5.2 性能基准
| 测试场景 | 输入规模 | 预期响应时间 | 内存限制 |
|----------|----------|--------------|----------|
| 简单SVG导入 | 100个图形 | <1秒 | <100MB |
| 复杂DXF导入 | 1000个图形 | <10秒 | <500MB |
| 实时编辑 | 10000个点 | <100ms | <200MB |
| 批量导出 | 5000个地块 | <30秒 | <1GB |

### 5.3 稳定性要求
- 连续运行24小时无崩溃
- 异常处理后可继续运行
- 自动保存机制（每5分钟）
- 崩溃恢复功能

---

## 6. 交付物清单

### 6.1 代码交付物
- [ ] 完整源代码
- [ ] 构建脚本 (Maven/Gradle)
- [ ] 依赖配置文件
- [ ] 单元测试代码
- [ ] 集成测试代码

### 6.2 文档交付物
- [ ] 用户手册
- [ ] API文档
- [ ] 架构设计文档
- [ ] 测试报告

### 6.3 可执行文件
- [ ] JAR可执行文件
- [ ] Windows安装包 (可选)
- [ ] 跨平台启动脚本

---

## 7. 项目结构

```
f:\Download\sources\
├── mapeditor/                    # 现有代码
│   ├── Button.java
│   ├── GamePanel.java
│   └── main.java
│
├── plotgenerator/                # 新增模块
│   ├── core/                     # 核心模块
│   │   ├── PlotObject.java
│   │   ├── PlotType.java
│   │   └── PlotManager.java
│   │
│   ├── importer/                 # 导入模块
│   │   ├── VectorImporter.java
│   │   ├── SVGImporter.java
│   │   ├── DXFImporter.java
│   │   └── ImportException.java
│   │
│   ├── recognizer/               # 识别模块
│   │   ├── PlotRecognizer.java
│   │   ├── ClosedPathDetector.java
│   │   └── TopologyAnalyzer.java
│   │
│   ├── memory/                   # 内存管理模块
│   │   ├── MemoryManager.java
│   │   ├── ObjectPool.java
│   │   └── LayeredCache.java
│   │
│   ├── ui/                       # 用户界面模块
│   │   ├── MainFrame.java
│   │   ├── PlotEditorPanel.java
│   │   ├── PropertyPanel.java
│   │   └── LayerTreePanel.java
│   │
│   └── util/                     # 工具模块
│       ├── GeometryUtils.java
│       ├── FileUtils.java
│       └── ConfigManager.java
│
├── resources/                    # 资源文件
│   ├── icons/
│   └── config/
│
├── test/                         # 测试代码
│   ├── unit/
│   └── integration/
│
├── docs/                         # 文档
│   ├── user_manual.md
│   └── api/
│
├── pom.xml                       # Maven配置
└── README.md                     # 项目说明
```

---

## 8. 版本规划

### v1.0.0 (基础版本)
- SVG/DXF基础导入
- 简单封闭图形识别
- 基本地块编辑功能
- JSON导出

### v1.1.0 (增强版本)
- 更多矢量格式支持
- 高级识别算法
- 内存优化
- 性能提升

### v1.2.0 (完善版本)
- 拓扑分析
- 批量操作
- 插件系统
- 高级导出格式
