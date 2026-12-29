package plotgenerator.persistence;

import java.io.BufferedReader;
import java.io.File;
import java.io.FileReader;
import java.io.IOException;
import java.util.ArrayList;
import java.util.List;

import com.google.gson.Gson;
import com.google.gson.JsonArray;
import com.google.gson.JsonElement;
import com.google.gson.JsonObject;

import plotgenerator.core.PlotManager;
import plotgenerator.core.PlotObject;
import plotgenerator.core.PlotType;

public class ProjectImporter {
    
    private final Gson gson;
    
    public ProjectImporter() {
        this.gson = new Gson();
    }

    public void importFromJson(PlotManager plotManager, File inputFile) throws IOException {
        StringBuilder content = new StringBuilder();

        try (BufferedReader reader = new BufferedReader(new FileReader(inputFile))) {
            String line;
            while ((line = reader.readLine()) != null) {
                content.append(line);
            }
        }

        ProjectExporter.ProjectData projectData = gson.fromJson(content.toString(), ProjectExporter.ProjectData.class);

        plotManager.clear();
        plotManager.setProjectName(projectData.getName());
        plotManager.setBackgroundPath(projectData.getBackgroundPath());

        for (ProjectExporter.PlotData plotData : projectData.getPlots()) {
            PlotObject plot = convertToPlotObject(plotData);
            plotManager.updatePlot(plot);
        }
    }

    /**
     * 读取一个标准 GeoJSON 文件（FeatureCollection / Feature），把其中的
     * Polygon 与 MultiPolygon 几何重建为地块。
     *
     * <p>GeoJSON 是 {@link ProjectExporter#exportToGeoJson} 的输出格式，
     * 也是外部地理信息工具（QGIS 等）的通用交换格式：每个 Feature 的
     * {@code properties} 携带 id / name / type，{@code geometry.coordinates}
     * 的第一个环为外环、其余为孔洞。本方法兼容闭合与未闭合的环，
     * 缺失的属性用默认值补齐，几何不是多边形的 Feature 被跳过。</p>
     *
     * @return 读取到的地块（不触碰全局状态）
     */
    public List<PlotObject> readFromGeoJson(File inputFile) throws IOException {
        JsonObject root;
        try (BufferedReader reader = new BufferedReader(
                new FileReader(inputFile))) {
            root = gson.fromJson(reader, JsonObject.class);
        }
        if (root == null) {
            throw new IOException("GeoJSON 文件为空或不是合法 JSON: "
                + inputFile.getPath());
        }

        List<JsonObject> features = new ArrayList<>();
        String rootType = optString(root, "type");
        if ("FeatureCollection".equals(rootType)) {
            JsonArray featureArray = root.getAsJsonArray("features");
            if (featureArray != null) {
                for (JsonElement element : featureArray) {
                    if (element instanceof JsonObject) {
                        features.add(element.getAsJsonObject());
                    }
                }
            }
        } else if ("Feature".equals(rootType)) {
            features.add(root);
        } else {
            throw new IOException("GeoJSON 根节点应为 FeatureCollection 或 Feature，实际为: "
                + rootType);
        }

        List<PlotObject> plots = new ArrayList<>();
        int nextId = 0;
        for (JsonObject feature : features) {
            List<PlotObject> fromFeature =
                convertFeature(feature, nextId);
            if (!fromFeature.isEmpty()) {
                plots.addAll(fromFeature);
                nextId = plots.size();
            }
        }
        return plots;
    }

    private static List<PlotObject> convertFeature(JsonObject feature, int nextId) {
        List<PlotObject> plots = new ArrayList<>();
        JsonObject geometry = feature.getAsJsonObject("geometry");
        if (geometry == null) {
            return plots;
        }
        String geometryType = optString(geometry, "type");
        JsonArray coordinates = geometry.getAsJsonArray("coordinates");
        if (coordinates == null) {
            return plots;
        }

        JsonObject properties = feature.getAsJsonObject("properties");
        if (properties == null) {
            properties = new JsonObject();
        }
        // FeatureCollection 中允许省略 id，用属性中的 id 兜底
        int plotId = optInt(properties, "id",
            optInt(feature, "id", nextId));
        String name = optString(properties, "name");
        String typeName = optString(properties, "type");

        if ("Polygon".equals(geometryType)) {
            plots.add(buildPlot(plotId, name, typeName, coordinates));
        } else if ("MultiPolygon".equals(geometryType)) {
            for (JsonElement polygon : coordinates) {
                if (polygon instanceof JsonArray) {
                    plots.add(buildPlot(plotId, name, typeName,
                        polygon.getAsJsonArray()));
                    plotId++;
                }
            }
        }
        return plots;
    }

    private static PlotObject buildPlot(int id, String name, String typeName,
                                        JsonArray rings) {
        PlotObject plot = new PlotObject(id);
        plot.setName(name != null ? name : "Plot_" + id);
        plot.setType(PlotType.fromString(typeName));

        List<java.awt.geom.Point2D.Double> boundary = new ArrayList<>();
        List<List<java.awt.geom.Point2D.Double>> holes = new ArrayList<>();
        for (int ringIndex = 0; ringIndex < rings.size(); ringIndex++) {
            JsonArray ring = rings.get(ringIndex).getAsJsonArray();
            List<java.awt.geom.Point2D.Double> points = new ArrayList<>();
            for (JsonElement coordinate : ring) {
                JsonArray pair = coordinate.getAsJsonArray();
                if (pair.size() < 2) {
                    continue;
                }
                points.add(new java.awt.geom.Point2D.Double(
                    pair.get(0).getAsDouble(), pair.get(1).getAsDouble()));
            }
            // 去掉与首点重复的闭合点，统一为未闭合环
            if (points.size() > 1) {
                java.awt.geom.Point2D.Double first = points.get(0);
                java.awt.geom.Point2D.Double last = points.get(points.size() - 1);
                if (first.x == last.x && first.y == last.y) {
                    points.remove(points.size() - 1);
                }
            }
            if (ringIndex == 0) {
                boundary = points;
            } else if (points.size() >= 3) {
                holes.add(points);
            }
        }
        plot.setBoundaryPoints(boundary);
        plot.setHoleBoundaryPoints(holes);
        plot.setColorRGB(PlotType.fromString(typeName).getDefaultColor());
        return plot;
    }

    private static String optString(JsonObject object, String key) {
        JsonElement element = object.get(key);
        return element != null && element.isJsonPrimitive()
            ? element.getAsString()
            : null;
    }

    private static int optInt(JsonObject object, String key, int fallback) {
        JsonElement element = object.get(key);
        if (element == null || !element.isJsonPrimitive()) {
            return fallback;
        }
        try {
            return element.getAsNumber().intValue();
        } catch (NumberFormatException ex) {
            // id 也可能是字符串形式的数字
            try {
                return Integer.parseInt(element.getAsString().trim());
            } catch (NumberFormatException ignored) {
                return fallback;
            }
        }
    }

    private PlotObject convertToPlotObject(ProjectExporter.PlotData data) {
        PlotObject plot = new PlotObject(data.getId());
        plot.setName(data.getName());
        plot.setType(PlotType.fromString(data.getType()));
        plot.setColorRGB(data.getColor());
        
        List<java.awt.geom.Point2D.Double> points = new ArrayList<>();
        double[] pointsX = data.getPointsX();
        double[] pointsY = data.getPointsY();
        
        if (pointsX != null && pointsY != null) {
            for (int i = 0; i < pointsX.length && i < pointsY.length; i++) {
                points.add(new java.awt.geom.Point2D.Double(pointsX[i], pointsY[i]));
            }
        }
        
        plot.setBoundaryPoints(points);

        List<List<java.awt.geom.Point2D.Double>> holes = new ArrayList<>();
        double[][] holesX = data.getHolesX();
        double[][] holesY = data.getHolesY();
        if (holesX != null && holesY != null) {
            for (int i = 0; i < holesX.length && i < holesY.length; i++) {
                List<java.awt.geom.Point2D.Double> hole = new ArrayList<>();
                for (int j = 0; j < holesX[i].length && j < holesY[i].length; j++) {
                    hole.add(new java.awt.geom.Point2D.Double(holesX[i][j], holesY[i][j]));
                }
                if (hole.size() >= 3) {
                    holes.add(hole);
                }
            }
        }
        plot.setHoleBoundaryPoints(holes);
        
        if (data.getNeighbors() != null) {
            for (int neighborId : data.getNeighbors()) {
                plot.addNeighbor(neighborId);
            }
        }
        
        if (data.getProperties() != null) {
            plot.setProperties(data.getProperties());
        }
        
        return plot;
    }
}
