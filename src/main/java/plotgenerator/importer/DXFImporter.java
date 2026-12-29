package plotgenerator.importer;

import java.awt.geom.Point2D;
import java.io.BufferedReader;
import java.io.File;
import java.io.FileReader;
import java.io.IOException;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;

public class DXFImporter implements IVectorImporter {
    
    private static final List<String> SUPPORTED_FORMATS = Arrays.asList("dxf");
    private static final String FORMAT_NAME = "DXF";

    @Override
    public VectorGraphicsData importFile(File file) throws ImportException {
        if (file == null || !file.exists()) {
            throw ImportException.fileNotFound(file != null ? file.getPath() : "null");
        }

        if (!isFormatSupported(getFileExtension(file))) {
            throw ImportException.unsupportedFormat(getFileExtension(file));
        }

        VectorGraphicsData data = new VectorGraphicsData();
        data.setSourceFile(file.getPath());
        data.setFormat(FORMAT_NAME);

        List<String> lines = new ArrayList<>();
        try (BufferedReader reader = new BufferedReader(new FileReader(file))) {
            String line;
            while ((line = reader.readLine()) != null) {
                lines.add(line.trim());
            }
        } catch (IOException e) {
            throw ImportException.fileCorrupted(file.getPath(), e);
        }

        parseDXF(lines, data);

        return data;
    }

    private void parseDXF(List<String> lines, VectorGraphicsData data) {
        int i = 0;
        while (i < lines.size() - 1) {
            String code = lines.get(i);
            String value = lines.get(i + 1);

            if (code.equals("0")) {
                String entityType = value;
                if (entityType.equals("LINE")) {
                    i = parseLine(lines, i + 2, data);
                } else if (entityType.equals("LWPOLYLINE")) {
                    i = parseLWPolyline(lines, i + 2, data);
                } else if (entityType.equals("POLYLINE")) {
                    i = parsePolyline(lines, i + 2, data);
                } else if (entityType.equals("CIRCLE")) {
                    i = parseCircle(lines, i + 2, data);
                } else if (entityType.equals("ARC")) {
                    i = parseArc(lines, i + 2, data);
                } else if (entityType.equals("SPLINE")) {
                    i = parseSpline(lines, i + 2, data);
                } else {
                    i += 2;
                }
            } else {
                i += 2;
            }
        }
    }

    private int parseLine(List<String> lines, int startIdx, VectorGraphicsData data) {
        double x1 = 0, y1 = 0, x2 = 0, y2 = 0;
        int i = startIdx;

        while (i < lines.size() - 1) {
            String code = lines.get(i);
            String value = lines.get(i + 1);

            if (code.equals("0")) {
                break;
            }

            switch (code) {
                case "10": x1 = Double.parseDouble(value); break;
                case "20": y1 = Double.parseDouble(value); break;
                case "11": x2 = Double.parseDouble(value); break;
                case "21": y2 = Double.parseDouble(value); break;
            }
            i += 2;
        }

        VectorGraphicsData.PathData path = new VectorGraphicsData.PathData();
        path.addPoint(x1, y1);
        path.addPoint(x2, y2);
        path.setClosed(false);
        data.addPath(path);

        return i;
    }

    private int parseLWPolyline(List<String> lines, int startIdx, VectorGraphicsData data) {
        List<Point2D.Double> points = new ArrayList<>();
        int vertexCount = 0;
        int currentVertex = 0;
        double currentX = 0;
        boolean closed = false;
        int i = startIdx;

        while (i < lines.size() - 1) {
            String code = lines.get(i);
            String value = lines.get(i + 1);

            if (code.equals("0")) {
                break;
            }

            switch (code) {
                case "90":
                    vertexCount = Integer.parseInt(value);
                    break;
                case "70":
                    int flags = Integer.parseInt(value);
                    closed = (flags & 1) != 0;
                    break;
                case "10":
                    currentX = Double.parseDouble(value);
                    break;
                case "20":
                    double y = Double.parseDouble(value);
                    points.add(new Point2D.Double(currentX, y));
                    currentVertex++;
                    break;
            }
            i += 2;
        }

        if (!points.isEmpty()) {
            VectorGraphicsData.PathData path = new VectorGraphicsData.PathData(points);
            path.setClosed(closed);
            data.addPath(path);
        }

        return i;
    }

    private int parsePolyline(List<String> lines, int startIdx, VectorGraphicsData data) {
        List<Point2D.Double> points = new ArrayList<>();
        boolean closed = false;
        boolean inVertex = false;
        double currentX = 0;
        int i = startIdx;

        while (i < lines.size() - 1) {
            String code = lines.get(i);
            String value = lines.get(i + 1);

            if (code.equals("0")) {
                if (value.equals("VERTEX")) {
                    inVertex = true;
                    i += 2;
                    continue;
                } else if (value.equals("SEQEND")) {
                    break;
                } else if (!inVertex) {
                    break;
                }
            }

            if (inVertex) {
                switch (code) {
                    case "10":
                        currentX = Double.parseDouble(value);
                        break;
                    case "20":
                        double y = Double.parseDouble(value);
                        points.add(new Point2D.Double(currentX, y));
                        break;
                    case "70":
                        int flags = Integer.parseInt(value);
                        closed = (flags & 1) != 0;
                        break;
                }
            } else {
                if (code.equals("70")) {
                    int flags = Integer.parseInt(value);
                    closed = (flags & 1) != 0;
                }
            }
            i += 2;
        }

        if (!points.isEmpty()) {
            VectorGraphicsData.PathData path = new VectorGraphicsData.PathData(points);
            path.setClosed(closed);
            data.addPath(path);
        }

        return i;
    }

    private int parseCircle(List<String> lines, int startIdx, VectorGraphicsData data) {
        double cx = 0, cy = 0, r = 0;
        int i = startIdx;

        while (i < lines.size() - 1) {
            String code = lines.get(i);
            String value = lines.get(i + 1);

            if (code.equals("0")) {
                break;
            }

            switch (code) {
                case "10": cx = Double.parseDouble(value); break;
                case "20": cy = Double.parseDouble(value); break;
                case "40": r = Double.parseDouble(value); break;
            }
            i += 2;
        }

        VectorGraphicsData.PathData path = new VectorGraphicsData.PathData();
        int segments = 36;
        for (int j = 0; j < segments; j++) {
            double angle = 2 * Math.PI * j / segments;
            double x = cx + r * Math.cos(angle);
            double y = cy + r * Math.sin(angle);
            path.addPoint(x, y);
        }
        path.setClosed(true);
        data.addPath(path);

        return i;
    }

    private int parseArc(List<String> lines, int startIdx, VectorGraphicsData data) {
        double cx = 0, cy = 0, r = 0, startAngle = 0, endAngle = 0;
        int i = startIdx;

        while (i < lines.size() - 1) {
            String code = lines.get(i);
            String value = lines.get(i + 1);

            if (code.equals("0")) {
                break;
            }

            switch (code) {
                case "10": cx = Double.parseDouble(value); break;
                case "20": cy = Double.parseDouble(value); break;
                case "40": r = Double.parseDouble(value); break;
                case "50": startAngle = Math.toRadians(Double.parseDouble(value)); break;
                case "51": endAngle = Math.toRadians(Double.parseDouble(value)); break;
            }
            i += 2;
        }

        VectorGraphicsData.PathData path = new VectorGraphicsData.PathData();
        int segments = 18;
        double angleDiff = endAngle - startAngle;
        if (angleDiff < 0) angleDiff += 2 * Math.PI;
        
        for (int j = 0; j <= segments; j++) {
            double angle = startAngle + angleDiff * j / segments;
            double x = cx + r * Math.cos(angle);
            double y = cy + r * Math.sin(angle);
            path.addPoint(x, y);
        }
        path.setClosed(false);
        data.addPath(path);

        return i;
    }

    private int parseSpline(List<String> lines, int startIdx, VectorGraphicsData data) {
        List<Point2D.Double> controlPoints = new ArrayList<>();
        double currentX = 0;
        int i = startIdx;

        while (i < lines.size() - 1) {
            String code = lines.get(i);
            String value = lines.get(i + 1);

            if (code.equals("0")) {
                break;
            }

            switch (code) {
                case "10":
                    currentX = Double.parseDouble(value);
                    break;
                case "20":
                    double y = Double.parseDouble(value);
                    controlPoints.add(new Point2D.Double(currentX, y));
                    break;
            }
            i += 2;
        }

        if (controlPoints.size() >= 2) {
            VectorGraphicsData.PathData path = new VectorGraphicsData.PathData(controlPoints);
            path.setClosed(false);
            data.addPath(path);
        }

        return i;
    }

    private String getFileExtension(File file) {
        String name = file.getName();
        int lastDot = name.lastIndexOf('.');
        return lastDot > 0 ? name.substring(lastDot + 1).toLowerCase() : "";
    }

    @Override
    public boolean isFormatSupported(String format) {
        return format != null && SUPPORTED_FORMATS.contains(format.toLowerCase());
    }

    @Override
    public List<String> getSupportedFormats() {
        return new ArrayList<>(SUPPORTED_FORMATS);
    }

    @Override
    public String getFormatName() {
        return FORMAT_NAME;
    }
}
