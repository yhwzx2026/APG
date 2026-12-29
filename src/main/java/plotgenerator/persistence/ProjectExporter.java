package plotgenerator.persistence;

import java.io.BufferedWriter;
import java.io.File;
import java.io.FileWriter;
import java.io.IOException;
import java.text.SimpleDateFormat;
import java.util.Date;
import java.util.List;

import com.google.gson.Gson;
import com.google.gson.GsonBuilder;

import plotgenerator.core.PlotManager;
import plotgenerator.core.PlotObject;

public class ProjectExporter {
    
    private final Gson gson;
    
    public ProjectExporter() {
        this.gson = new GsonBuilder()
                .setPrettyPrinting()
                .create();
    }

    public void exportToJson(PlotManager plotManager, File outputFile) throws IOException {
        ProjectData projectData = new ProjectData();
        projectData.setVersion("1.0.0");
        projectData.setName(plotManager.getProjectName());
        projectData.setCreated(new SimpleDateFormat("yyyy-MM-dd'T'HH:mm:ss'Z'").format(new Date()));
        projectData.setBackgroundPath(plotManager.getBackgroundPath());
        
        for (PlotObject plot : plotManager.getAllPlots()) {
            PlotData plotData = convertToPlotData(plot);
            projectData.addPlot(plotData);
        }
        
        String json = gson.toJson(projectData);
        
        try (BufferedWriter writer = new BufferedWriter(new FileWriter(outputFile))) {
            writer.write(json);
        }
    }

    private PlotData convertToPlotData(PlotObject plot) {
        PlotData data = new PlotData();
        data.setId(plot.getId());
        data.setName(plot.getName());
        data.setType(plot.getType().name());
        data.setArea(plot.getArea());
        data.setColor(plot.getColorRGB());
        
        if (plot.getCenter() != null) {
            data.setCenterX(plot.getCenter().x);
            data.setCenterY(plot.getCenter().y);
        }
        
        double[] pointsX = new double[plot.getPointCount()];
        double[] pointsY = new double[plot.getPointCount()];
        List<java.awt.geom.Point2D.Double> points = plot.getBoundaryPoints();
        for (int i = 0; i < points.size(); i++) {
            pointsX[i] = points.get(i).x;
            pointsY[i] = points.get(i).y;
        }
        data.setPointsX(pointsX);
        data.setPointsY(pointsY);

        List<List<java.awt.geom.Point2D.Double>> holes = plot.getHoleBoundaryPoints();
        double[][] holesX = new double[holes.size()][];
        double[][] holesY = new double[holes.size()][];
        for (int i = 0; i < holes.size(); i++) {
            List<java.awt.geom.Point2D.Double> hole = holes.get(i);
            holesX[i] = new double[hole.size()];
            holesY[i] = new double[hole.size()];
            for (int j = 0; j < hole.size(); j++) {
                holesX[i][j] = hole.get(j).x;
                holesY[i][j] = hole.get(j).y;
            }
        }
        data.setHolesX(holesX);
        data.setHolesY(holesY);
        
        int[] neighbors = new int[plot.getNeighbors().size()];
        for (int i = 0; i < plot.getNeighbors().size(); i++) {
            neighbors[i] = plot.getNeighbors().get(i);
        }
        data.setNeighbors(neighbors);
        
        data.setProperties(plot.getProperties());
        
        return data;
    }

    public void exportToGeoJson(PlotManager plotManager, File outputFile) throws IOException {
        StringBuilder geoJson = new StringBuilder();
        geoJson.append("{\n");
        geoJson.append("  \"type\": \"FeatureCollection\",\n");
        geoJson.append("  \"features\": [\n");
        
        List<PlotObject> plots = plotManager.getAllPlots();
        for (int i = 0; i < plots.size(); i++) {
            PlotObject plot = plots.get(i);
            geoJson.append(convertToGeoJsonFeature(plot));
            if (i < plots.size() - 1) {
                geoJson.append(",");
            }
            geoJson.append("\n");
        }
        
        geoJson.append("  ]\n");
        geoJson.append("}\n");
        
        try (BufferedWriter writer = new BufferedWriter(new FileWriter(outputFile))) {
            writer.write(geoJson.toString());
        }
    }

    private String convertToGeoJsonFeature(PlotObject plot) {
        StringBuilder feature = new StringBuilder();
        feature.append("    {\n");
        feature.append("      \"type\": \"Feature\",\n");
        feature.append("      \"properties\": {\n");
        feature.append("        \"id\": ").append(plot.getId()).append(",\n");
        feature.append("        \"name\": \"").append(plot.getName()).append("\",\n");
        feature.append("        \"type\": \"").append(plot.getType().name()).append("\",\n");
        feature.append("        \"area\": ").append(plot.getArea()).append("\n");
        feature.append("      },\n");
        feature.append("      \"geometry\": {\n");
        feature.append("        \"type\": \"Polygon\",\n");
        feature.append("        \"coordinates\": [\n");
        appendGeoJsonRing(feature, plot.getBoundaryPoints(), "          ");
        List<List<java.awt.geom.Point2D.Double>> holes = plot.getHoleBoundaryPoints();
        for (List<java.awt.geom.Point2D.Double> hole : holes) {
            feature.append(",\n");
            appendGeoJsonRing(feature, hole, "          ");
        }
        feature.append("\n        ]\n");
        feature.append("      }\n");
        feature.append("    }");
        
        return feature.toString();
    }

    private void appendGeoJsonRing(
            StringBuilder output,
            List<java.awt.geom.Point2D.Double> points,
            String indent) {
        output.append(indent).append("[\n");
        for (int i = 0; i < points.size(); i++) {
            java.awt.geom.Point2D.Double point = points.get(i);
            output.append(indent).append("  [")
                .append(point.x).append(", ").append(point.y).append("],\n");
        }
        if (!points.isEmpty()) {
            java.awt.geom.Point2D.Double first = points.get(0);
            output.append(indent).append("  [")
                .append(first.x).append(", ").append(first.y).append("]\n");
        }
        output.append(indent).append("]");
    }

    public void exportToCsv(PlotManager plotManager, File outputFile) throws IOException {
        try (BufferedWriter writer = new BufferedWriter(new FileWriter(outputFile))) {
            writer.write("ID,Name,Type,Area,CenterX,CenterY,PointCount,NeighborCount\n");
            
            for (PlotObject plot : plotManager.getAllPlots()) {
                writer.write(String.valueOf(plot.getId()));
                writer.write(",");
                writer.write(escapeCsv(plot.getName()));
                writer.write(",");
                writer.write(plot.getType().name());
                writer.write(",");
                writer.write(String.format("%.2f", plot.getArea()));
                writer.write(",");
                
                if (plot.getCenter() != null) {
                    writer.write(String.format("%.2f", plot.getCenter().x));
                    writer.write(",");
                    writer.write(String.format("%.2f", plot.getCenter().y));
                } else {
                    writer.write(",");
                }
                
                writer.write(",");
                writer.write(String.valueOf(plot.getPointCount()));
                writer.write(",");
                writer.write(String.valueOf(plot.getNeighbors().size()));
                writer.write("\n");
            }
        }
    }

    private String escapeCsv(String value) {
        if (value == null) {
            return "";
        }
        if (value.contains(",") || value.contains("\"") || value.contains("\n")) {
            return "\"" + value.replace("\"", "\"\"") + "\"";
        }
        return value;
    }

    public static class ProjectData {
        private String version;
        private String name;
        private String created;
        private String backgroundPath;
        private java.util.List<PlotData> plots;

        public ProjectData() {
            this.plots = new java.util.ArrayList<>();
        }

        public String getVersion() {
            return version;
        }

        public void setVersion(String version) {
            this.version = version;
        }

        public String getName() {
            return name;
        }

        public void setName(String name) {
            this.name = name;
        }

        public String getCreated() {
            return created;
        }

        public void setCreated(String created) {
            this.created = created;
        }

        public String getBackgroundPath() {
            return backgroundPath;
        }

        public void setBackgroundPath(String backgroundPath) {
            this.backgroundPath = backgroundPath;
        }

        public java.util.List<PlotData> getPlots() {
            return plots;
        }

        public void addPlot(PlotData plot) {
            plots.add(plot);
        }
    }

    public static class PlotData {
        private int id;
        private String name;
        private String type;
        private double area;
        private double centerX;
        private double centerY;
        private double[] pointsX;
        private double[] pointsY;
        private double[][] holesX;
        private double[][] holesY;
        private int[] neighbors;
        private int color;
        private java.util.Map<String, Object> properties;

        public PlotData() {
            this.properties = new java.util.HashMap<>();
        }

        public int getId() {
            return id;
        }

        public void setId(int id) {
            this.id = id;
        }

        public String getName() {
            return name;
        }

        public void setName(String name) {
            this.name = name;
        }

        public String getType() {
            return type;
        }

        public void setType(String type) {
            this.type = type;
        }

        public double getArea() {
            return area;
        }

        public void setArea(double area) {
            this.area = area;
        }

        public double getCenterX() {
            return centerX;
        }

        public void setCenterX(double centerX) {
            this.centerX = centerX;
        }

        public double getCenterY() {
            return centerY;
        }

        public void setCenterY(double centerY) {
            this.centerY = centerY;
        }

        public double[] getPointsX() {
            return pointsX;
        }

        public void setPointsX(double[] pointsX) {
            this.pointsX = pointsX;
        }

        public double[] getPointsY() {
            return pointsY;
        }

        public void setPointsY(double[] pointsY) {
            this.pointsY = pointsY;
        }

        public double[][] getHolesX() {
            return holesX;
        }

        public void setHolesX(double[][] holesX) {
            this.holesX = holesX;
        }

        public double[][] getHolesY() {
            return holesY;
        }

        public void setHolesY(double[][] holesY) {
            this.holesY = holesY;
        }

        public int[] getNeighbors() {
            return neighbors;
        }

        public void setNeighbors(int[] neighbors) {
            this.neighbors = neighbors;
        }

        public int getColor() {
            return color;
        }

        public void setColor(int color) {
            this.color = color;
        }

        public java.util.Map<String, Object> getProperties() {
            return properties;
        }

        public void setProperties(java.util.Map<String, Object> properties) {
            this.properties = properties;
        }
    }
}
