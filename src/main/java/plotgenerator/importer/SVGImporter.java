package plotgenerator.importer;

import java.awt.geom.AffineTransform;
import java.awt.geom.Point2D;
import java.io.BufferedReader;
import java.io.File;
import java.io.FileReader;
import java.io.IOException;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

public class SVGImporter implements IVectorImporter {
    
    private static final List<String> SUPPORTED_FORMATS = Arrays.asList("svg", "svgz");
    private static final String FORMAT_NAME = "SVG";
    
    private static final Pattern PATH_PATTERN = Pattern.compile("d\\s*=\\s*\"([^\"]+)\"");
    private static final Pattern POLYGON_PATTERN = Pattern.compile("points\\s*=\\s*\"([^\"]+)\"");
    private static final Pattern RECT_ELEMENT_PATTERN = Pattern.compile("<rect[^>]*>");
    private static final Pattern CIRCLE_ELEMENT_PATTERN = Pattern.compile("<circle[^>]*>");
    private static final Pattern ELLIPSE_ELEMENT_PATTERN = Pattern.compile("<ellipse[^>]*>");
    private static final Pattern PATH_ELEMENT_PATTERN = Pattern.compile("<path[^>]*>");
    private static final Pattern POLYGON_ELEMENT_PATTERN = Pattern.compile("<polygon[^>]*>");
    private static final Pattern IMAGE_ELEMENT_PATTERN = Pattern.compile("<image[^>]*>");
    private static final Pattern GROUP_ELEMENT_PATTERN = Pattern.compile("<g[^>]*>");
    private static final Pattern VIEWBOX_PATTERN = Pattern.compile("viewBox\\s*=\\s*\"([^\"]+)\"");
    private static final Pattern WIDTH_PATTERN = Pattern.compile("width\\s*=\\s*\"([^\"]+)\"");
    private static final Pattern HEIGHT_PATTERN = Pattern.compile("height\\s*=\\s*\"([^\"]+)\"");
    private static final Pattern TRANSFORM_PATTERN = Pattern.compile("transform\\s*=\\s*\"([^\"]+)\"");
    
    private static final Pattern X_PATTERN = Pattern.compile("x\\s*=\\s*\"([^\"]+)\"");
    private static final Pattern Y_PATTERN = Pattern.compile("y\\s*=\\s*\"([^\"]+)\"");
    private static final Pattern WIDTH_ATTR_PATTERN = Pattern.compile("width\\s*=\\s*\"([^\"]+)\"");
    private static final Pattern HEIGHT_ATTR_PATTERN = Pattern.compile("height\\s*=\\s*\"([^\"]+)\"");
    private static final Pattern CX_PATTERN = Pattern.compile("cx\\s*=\\s*\"([^\"]+)\"");
    private static final Pattern CY_PATTERN = Pattern.compile("cy\\s*=\\s*\"([^\"]+)\"");
    private static final Pattern R_PATTERN = Pattern.compile("r\\s*=\\s*\"([^\"]+)\"");
    private static final Pattern RX_PATTERN = Pattern.compile("rx\\s*=\\s*\"([^\"]+)\"");
    private static final Pattern RY_PATTERN = Pattern.compile("ry\\s*=\\s*\"([^\"]+)\"");
    
    private boolean hasImageElements = false;
    private int curveSamplingSegments = 20;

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
        
        hasImageElements = false;

        StringBuilder content = new StringBuilder();
        try (BufferedReader reader = new BufferedReader(new FileReader(file))) {
            String line;
            while ((line = reader.readLine()) != null) {
                content.append(line).append("\n");
            }
        } catch (IOException e) {
            throw ImportException.fileCorrupted(file.getPath(), e);
        }

        String svgContent = content.toString();
        
        parseViewBox(svgContent, data);
        checkImageElements(svgContent);
        parseRects(svgContent, data);
        parseCircles(svgContent, data);
        parseEllipses(svgContent, data);
        parsePolygons(svgContent, data);
        parsePaths(svgContent, data);

        return data;
    }

    private void checkImageElements(String content) {
        Matcher matcher = IMAGE_ELEMENT_PATTERN.matcher(content);
        if (matcher.find()) {
            hasImageElements = true;
        }
    }

    private void parseViewBox(String content, VectorGraphicsData data) {
        Matcher viewBoxMatcher = VIEWBOX_PATTERN.matcher(content);
        if (viewBoxMatcher.find()) {
            String[] parts = viewBoxMatcher.group(1).trim().split("[\\s,]+");
            if (parts.length >= 4) {
                try {
                    data.setWidth(Double.parseDouble(parts[2]));
                    data.setHeight(Double.parseDouble(parts[3]));
                } catch (NumberFormatException e) {
                }
            }
        }

        if (data.getWidth() == 0) {
            Matcher widthMatcher = WIDTH_PATTERN.matcher(content);
            if (widthMatcher.find()) {
                data.setWidth(parseLength(widthMatcher.group(1)));
            }
        }

        if (data.getHeight() == 0) {
            Matcher heightMatcher = HEIGHT_PATTERN.matcher(content);
            if (heightMatcher.find()) {
                data.setHeight(parseLength(heightMatcher.group(1)));
            }
        }
    }

    private AffineTransform parseTransform(String transformStr) {
        if (transformStr == null || transformStr.isEmpty()) {
            return new AffineTransform();
        }
        
        AffineTransform result = new AffineTransform();
        
        Pattern matrixPattern = Pattern.compile("matrix\\s*\\(\\s*([^)]+)\\s*\\)");
        Pattern translatePattern = Pattern.compile("translate\\s*\\(\\s*([^)]+)\\s*\\)");
        Pattern scalePattern = Pattern.compile("scale\\s*\\(\\s*([^)]+)\\s*\\)");
        Pattern rotatePattern = Pattern.compile("rotate\\s*\\(\\s*([^)]+)\\s*\\)");
        
        Matcher m;
        
        m = translatePattern.matcher(transformStr);
        while (m.find()) {
            String[] parts = m.group(1).split("[\\s,]+");
            if (parts.length >= 2) {
                try {
                    double tx = Double.parseDouble(parts[0]);
                    double ty = Double.parseDouble(parts[1]);
                    result.translate(tx, ty);
                } catch (NumberFormatException e) {}
            } else if (parts.length == 1) {
                try {
                    result.translate(Double.parseDouble(parts[0]), 0);
                } catch (NumberFormatException e) {}
            }
        }
        
        m = scalePattern.matcher(transformStr);
        while (m.find()) {
            String[] parts = m.group(1).split("[\\s,]+");
            if (parts.length >= 2) {
                try {
                    result.scale(Double.parseDouble(parts[0]), Double.parseDouble(parts[1]));
                } catch (NumberFormatException e) {}
            } else if (parts.length == 1) {
                try {
                    double s = Double.parseDouble(parts[0]);
                    result.scale(s, s);
                } catch (NumberFormatException e) {}
            }
        }
        
        m = rotatePattern.matcher(transformStr);
        while (m.find()) {
            String[] parts = m.group(1).split("[\\s,]+");
            if (parts.length >= 1) {
                try {
                    double angle = Math.toRadians(Double.parseDouble(parts[0]));
                    if (parts.length >= 3) {
                        double cx = Double.parseDouble(parts[1]);
                        double cy = Double.parseDouble(parts[2]);
                        result.translate(cx, cy);
                        result.rotate(angle);
                        result.translate(-cx, -cy);
                    } else {
                        result.rotate(angle);
                    }
                } catch (NumberFormatException e) {}
            }
        }
        
        m = matrixPattern.matcher(transformStr);
        while (m.find()) {
            String[] parts = m.group(1).split("[\\s,]+");
            if (parts.length >= 6) {
                try {
                    double[] matrix = new double[6];
                    for (int i = 0; i < 6; i++) {
                        matrix[i] = Double.parseDouble(parts[i]);
                    }
                    result.concatenate(new AffineTransform(matrix));
                } catch (NumberFormatException e) {}
            }
        }
        
        return result;
    }

    private void parseRects(String content, VectorGraphicsData data) {
        Matcher elementMatcher = RECT_ELEMENT_PATTERN.matcher(content);
        while (elementMatcher.find()) {
            String element = elementMatcher.group(0);
            
            double x = extractDoubleAttribute(element, X_PATTERN, 0);
            double y = extractDoubleAttribute(element, Y_PATTERN, 0);
            double width = extractDoubleAttribute(element, WIDTH_ATTR_PATTERN, 0);
            double height = extractDoubleAttribute(element, HEIGHT_ATTR_PATTERN, 0);
            
            if (width > 0 && height > 0) {
                VectorGraphicsData.PathData path = new VectorGraphicsData.PathData();
                path.addPoint(x, y);
                path.addPoint(x + width, y);
                path.addPoint(x + width, y + height);
                path.addPoint(x, y + height);
                path.setClosed(true);
                data.addPath(path);
            }
        }
    }

    private void parseCircles(String content, VectorGraphicsData data) {
        Matcher elementMatcher = CIRCLE_ELEMENT_PATTERN.matcher(content);
        while (elementMatcher.find()) {
            String element = elementMatcher.group(0);
            
            double cx = extractDoubleAttribute(element, CX_PATTERN, 0);
            double cy = extractDoubleAttribute(element, CY_PATTERN, 0);
            double r = extractDoubleAttribute(element, R_PATTERN, 0);
            
            if (r > 0) {
                VectorGraphicsData.PathData path = new VectorGraphicsData.PathData();
                int segments = 36;
                for (int i = 0; i < segments; i++) {
                    double angle = 2 * Math.PI * i / segments;
                    double x = cx + r * Math.cos(angle);
                    double y = cy + r * Math.sin(angle);
                    path.addPoint(x, y);
                }
                path.setClosed(true);
                data.addPath(path);
            }
        }
    }

    private void parseEllipses(String content, VectorGraphicsData data) {
        Matcher elementMatcher = ELLIPSE_ELEMENT_PATTERN.matcher(content);
        while (elementMatcher.find()) {
            String element = elementMatcher.group(0);
            
            double cx = extractDoubleAttribute(element, CX_PATTERN, 0);
            double cy = extractDoubleAttribute(element, CY_PATTERN, 0);
            double rx = extractDoubleAttribute(element, RX_PATTERN, 0);
            double ry = extractDoubleAttribute(element, RY_PATTERN, 0);
            
            if (rx > 0 && ry > 0) {
                VectorGraphicsData.PathData path = new VectorGraphicsData.PathData();
                int segments = 36;
                for (int i = 0; i < segments; i++) {
                    double angle = 2 * Math.PI * i / segments;
                    double x = cx + rx * Math.cos(angle);
                    double y = cy + ry * Math.sin(angle);
                    path.addPoint(x, y);
                }
                path.setClosed(true);
                data.addPath(path);
            }
        }
    }
    
    private double extractDoubleAttribute(String element, Pattern pattern, double defaultValue) {
        Matcher matcher = pattern.matcher(element);
        if (matcher.find()) {
            try {
                return Double.parseDouble(matcher.group(1));
            } catch (NumberFormatException e) {
                return defaultValue;
            }
        }
        return defaultValue;
    }

    private void parsePolygons(String content, VectorGraphicsData data) {
        Matcher elementMatcher = POLYGON_ELEMENT_PATTERN.matcher(content);
        while (elementMatcher.find()) {
            String element = elementMatcher.group(0);
            Matcher pointsMatcher = POLYGON_PATTERN.matcher(element);
            if (pointsMatcher.find()) {
                String pointsStr = pointsMatcher.group(1);
                List<Point2D.Double> points = parsePointsString(pointsStr);
                
                if (!points.isEmpty()) {
                    VectorGraphicsData.PathData path = new VectorGraphicsData.PathData(points);
                    path.setClosed(true);
                    data.addPath(path);
                }
            }
        }
    }

    private void parsePaths(String content, VectorGraphicsData data) {
        Matcher elementMatcher = PATH_ELEMENT_PATTERN.matcher(content);
        while (elementMatcher.find()) {
            String element = elementMatcher.group(0);
            Matcher pathMatcher = PATH_PATTERN.matcher(element);
            if (pathMatcher.find()) {
                String d = pathMatcher.group(1);
                List<Point2D.Double> points = parsePathData(d);
                
                if (!points.isEmpty()) {
                    VectorGraphicsData.PathData path = new VectorGraphicsData.PathData(points);
                    path.setClosed(d.contains("Z") || d.contains("z"));
                    data.addPath(path);
                }
            }
        }
    }

    private List<Point2D.Double> parsePointsString(String pointsStr) {
        List<Point2D.Double> points = new ArrayList<>();
        String[] coords = pointsStr.trim().split("[\\s,]+");
        
        for (int i = 0; i < coords.length - 1; i += 2) {
            try {
                double x = Double.parseDouble(coords[i]);
                double y = Double.parseDouble(coords[i + 1]);
                points.add(new Point2D.Double(x, y));
            } catch (NumberFormatException e) {
            }
        }
        
        return points;
    }

    private List<Point2D.Double> parsePathData(String d) {
        List<Point2D.Double> points = new ArrayList<>();
        
        d = d.replaceAll("([MmZzLlHhVvCcSsQqTtAa])", " $1 ");
        d = d.replaceAll("([-+])", " $1 ");
        d = d.replaceAll("[,\\s]+", " ").trim();
        d = d.replaceAll("\\s*([-+])\\s*(\\d)", " $1$2");
        
        String[] tokens = d.split(" ");
        double currentX = 0;
        double currentY = 0;
        double startX = 0;
        double startY = 0;
        double lastControlX = 0;
        double lastControlY = 0;
        char currentCommand = 'M';
        boolean lastWasCurve = false;
        boolean lastWasQuadratic = false;
        
        for (int i = 0; i < tokens.length; i++) {
            String token = tokens[i];
            
            if (token.isEmpty()) continue;
            
            if (Character.isLetter(token.charAt(0))) {
                currentCommand = token.charAt(0);
                lastWasCurve = false;
                lastWasQuadratic = false;
                continue;
            }
            
            try {
                switch (currentCommand) {
                    case 'M':
                        currentX = Double.parseDouble(token);
                        currentY = Double.parseDouble(tokens[++i]);
                        startX = currentX;
                        startY = currentY;
                        points.add(new Point2D.Double(currentX, currentY));
                        currentCommand = 'L';
                        break;
                    case 'm':
                        currentX += Double.parseDouble(token);
                        currentY += Double.parseDouble(tokens[++i]);
                        startX = currentX;
                        startY = currentY;
                        points.add(new Point2D.Double(currentX, currentY));
                        currentCommand = 'l';
                        break;
                    case 'L':
                        currentX = Double.parseDouble(token);
                        currentY = Double.parseDouble(tokens[++i]);
                        points.add(new Point2D.Double(currentX, currentY));
                        break;
                    case 'l':
                        currentX += Double.parseDouble(token);
                        currentY += Double.parseDouble(tokens[++i]);
                        points.add(new Point2D.Double(currentX, currentY));
                        break;
                    case 'H':
                        currentX = Double.parseDouble(token);
                        points.add(new Point2D.Double(currentX, currentY));
                        break;
                    case 'h':
                        currentX += Double.parseDouble(token);
                        points.add(new Point2D.Double(currentX, currentY));
                        break;
                    case 'V':
                        currentY = Double.parseDouble(token);
                        points.add(new Point2D.Double(currentX, currentY));
                        break;
                    case 'v':
                        currentY += Double.parseDouble(token);
                        points.add(new Point2D.Double(currentX, currentY));
                        break;
                    case 'C': {
                        double x1 = Double.parseDouble(token);
                        double y1 = Double.parseDouble(tokens[++i]);
                        double x2 = Double.parseDouble(tokens[++i]);
                        double y2 = Double.parseDouble(tokens[++i]);
                        double x = Double.parseDouble(tokens[++i]);
                        double y = Double.parseDouble(tokens[++i]);
                        
                        List<Point2D.Double> curvePoints = sampleCubicBezier(
                            currentX, currentY, x1, y1, x2, y2, x, y);
                        points.addAll(curvePoints);
                        
                        lastControlX = x2;
                        lastControlY = y2;
                        currentX = x;
                        currentY = y;
                        lastWasCurve = true;
                        lastWasQuadratic = false;
                        break;
                    }
                    case 'c': {
                        double x1 = currentX + Double.parseDouble(token);
                        double y1 = currentY + Double.parseDouble(tokens[++i]);
                        double x2 = currentX + Double.parseDouble(tokens[++i]);
                        double y2 = currentY + Double.parseDouble(tokens[++i]);
                        double x = currentX + Double.parseDouble(tokens[++i]);
                        double y = currentY + Double.parseDouble(tokens[++i]);
                        
                        List<Point2D.Double> curvePoints = sampleCubicBezier(
                            currentX, currentY, x1, y1, x2, y2, x, y);
                        points.addAll(curvePoints);
                        
                        lastControlX = x2;
                        lastControlY = y2;
                        currentX = x;
                        currentY = y;
                        lastWasCurve = true;
                        lastWasQuadratic = false;
                        break;
                    }
                    case 'S': {
                        double x1, y1;
                        if (lastWasCurve) {
                            x1 = 2 * currentX - lastControlX;
                            y1 = 2 * currentY - lastControlY;
                        } else {
                            x1 = currentX;
                            y1 = currentY;
                        }
                        double x2 = Double.parseDouble(token);
                        double y2 = Double.parseDouble(tokens[++i]);
                        double x = Double.parseDouble(tokens[++i]);
                        double y = Double.parseDouble(tokens[++i]);
                        
                        List<Point2D.Double> curvePoints = sampleCubicBezier(
                            currentX, currentY, x1, y1, x2, y2, x, y);
                        points.addAll(curvePoints);
                        
                        lastControlX = x2;
                        lastControlY = y2;
                        currentX = x;
                        currentY = y;
                        lastWasCurve = true;
                        lastWasQuadratic = false;
                        break;
                    }
                    case 's': {
                        double x1, y1;
                        if (lastWasCurve) {
                            x1 = 2 * currentX - lastControlX;
                            y1 = 2 * currentY - lastControlY;
                        } else {
                            x1 = currentX;
                            y1 = currentY;
                        }
                        double x2 = currentX + Double.parseDouble(token);
                        double y2 = currentY + Double.parseDouble(tokens[++i]);
                        double x = currentX + Double.parseDouble(tokens[++i]);
                        double y = currentY + Double.parseDouble(tokens[++i]);
                        
                        List<Point2D.Double> curvePoints = sampleCubicBezier(
                            currentX, currentY, x1, y1, x2, y2, x, y);
                        points.addAll(curvePoints);
                        
                        lastControlX = x2;
                        lastControlY = y2;
                        currentX = x;
                        currentY = y;
                        lastWasCurve = true;
                        lastWasQuadratic = false;
                        break;
                    }
                    case 'Q': {
                        double x1 = Double.parseDouble(token);
                        double y1 = Double.parseDouble(tokens[++i]);
                        double x = Double.parseDouble(tokens[++i]);
                        double y = Double.parseDouble(tokens[++i]);
                        
                        List<Point2D.Double> curvePoints = sampleQuadraticBezier(
                            currentX, currentY, x1, y1, x, y);
                        points.addAll(curvePoints);
                        
                        lastControlX = x1;
                        lastControlY = y1;
                        currentX = x;
                        currentY = y;
                        lastWasCurve = false;
                        lastWasQuadratic = true;
                        break;
                    }
                    case 'q': {
                        double x1 = currentX + Double.parseDouble(token);
                        double y1 = currentY + Double.parseDouble(tokens[++i]);
                        double x = currentX + Double.parseDouble(tokens[++i]);
                        double y = currentY + Double.parseDouble(tokens[++i]);
                        
                        List<Point2D.Double> curvePoints = sampleQuadraticBezier(
                            currentX, currentY, x1, y1, x, y);
                        points.addAll(curvePoints);
                        
                        lastControlX = x1;
                        lastControlY = y1;
                        currentX = x;
                        currentY = y;
                        lastWasCurve = false;
                        lastWasQuadratic = true;
                        break;
                    }
                    case 'T': {
                        double x1, y1;
                        if (lastWasQuadratic) {
                            x1 = 2 * currentX - lastControlX;
                            y1 = 2 * currentY - lastControlY;
                        } else {
                            x1 = currentX;
                            y1 = currentY;
                        }
                        double x = Double.parseDouble(token);
                        double y = Double.parseDouble(tokens[++i]);
                        
                        List<Point2D.Double> curvePoints = sampleQuadraticBezier(
                            currentX, currentY, x1, y1, x, y);
                        points.addAll(curvePoints);
                        
                        lastControlX = x1;
                        lastControlY = y1;
                        currentX = x;
                        currentY = y;
                        lastWasCurve = false;
                        lastWasQuadratic = true;
                        break;
                    }
                    case 't': {
                        double x1, y1;
                        if (lastWasQuadratic) {
                            x1 = 2 * currentX - lastControlX;
                            y1 = 2 * currentY - lastControlY;
                        } else {
                            x1 = currentX;
                            y1 = currentY;
                        }
                        double x = currentX + Double.parseDouble(token);
                        double y = currentY + Double.parseDouble(tokens[++i]);
                        
                        List<Point2D.Double> curvePoints = sampleQuadraticBezier(
                            currentX, currentY, x1, y1, x, y);
                        points.addAll(curvePoints);
                        
                        lastControlX = x1;
                        lastControlY = y1;
                        currentX = x;
                        currentY = y;
                        lastWasCurve = false;
                        lastWasQuadratic = true;
                        break;
                    }
                    case 'A':
                    case 'a': {
                        double rx = Math.abs(Double.parseDouble(token));
                        double ry = Math.abs(Double.parseDouble(tokens[++i]));
                        double rotation = Double.parseDouble(tokens[++i]);
                        int largeArc = Integer.parseInt(tokens[++i]);
                        int sweep = Integer.parseInt(tokens[++i]);
                        double x, y;
                        if (currentCommand == 'A') {
                            x = Double.parseDouble(tokens[++i]);
                            y = Double.parseDouble(tokens[++i]);
                        } else {
                            x = currentX + Double.parseDouble(tokens[++i]);
                            y = currentY + Double.parseDouble(tokens[++i]);
                        }
                        
                        if (rx > 0 && ry > 0) {
                            List<Point2D.Double> arcPoints = sampleArc(
                                currentX, currentY, rx, ry, rotation, 
                                largeArc == 1, sweep == 1, x, y);
                            points.addAll(arcPoints);
                        } else {
                            points.add(new Point2D.Double(x, y));
                        }
                        
                        currentX = x;
                        currentY = y;
                        lastWasCurve = false;
                        lastWasQuadratic = false;
                        break;
                    }
                    case 'Z':
                    case 'z':
                        currentX = startX;
                        currentY = startY;
                        lastWasCurve = false;
                        lastWasQuadratic = false;
                        break;
                }
            } catch (NumberFormatException | ArrayIndexOutOfBoundsException e) {
            }
        }
        
        return points;
    }

    private List<Point2D.Double> sampleCubicBezier(double x0, double y0, 
            double x1, double y1, double x2, double y2, double x3, double y3) {
        List<Point2D.Double> points = new ArrayList<>();
        
        for (int i = 1; i <= curveSamplingSegments; i++) {
            double t = (double) i / curveSamplingSegments;
            double t2 = t * t;
            double t3 = t2 * t;
            double mt = 1 - t;
            double mt2 = mt * mt;
            double mt3 = mt2 * mt;
            
            double x = mt3 * x0 + 3 * mt2 * t * x1 + 3 * mt * t2 * x2 + t3 * x3;
            double y = mt3 * y0 + 3 * mt2 * t * y1 + 3 * mt * t2 * y2 + t3 * y3;
            
            points.add(new Point2D.Double(x, y));
        }
        
        return points;
    }

    private List<Point2D.Double> sampleQuadraticBezier(double x0, double y0, 
            double x1, double y1, double x2, double y2) {
        List<Point2D.Double> points = new ArrayList<>();
        
        for (int i = 1; i <= curveSamplingSegments; i++) {
            double t = (double) i / curveSamplingSegments;
            double mt = 1 - t;
            
            double x = mt * mt * x0 + 2 * mt * t * x1 + t * t * x2;
            double y = mt * mt * y0 + 2 * mt * t * y1 + t * t * y2;
            
            points.add(new Point2D.Double(x, y));
        }
        
        return points;
    }

    private List<Point2D.Double> sampleArc(double x0, double y0, double rx, double ry,
            double rotation, boolean largeArc, boolean sweep, double x, double y) {
        List<Point2D.Double> points = new ArrayList<>();
        
        double dx = x0 - x;
        double dy = y0 - y;
        
        if (dx == 0 && dy == 0) {
            return points;
        }
        
        double rotRad = Math.toRadians(rotation);
        double cosR = Math.cos(rotRad);
        double sinR = Math.sin(rotRad);
        
        double x1p = (cosR * dx / 2) + (sinR * dy / 2);
        double y1p = (-sinR * dx / 2) + (cosR * dy / 2);
        
        double rxsq = x1p * x1p / (rx * rx);
        double rysq = y1p * y1p / (ry * ry);
        double lambda = rxsq + rysq;
        
        if (lambda > 1) {
            lambda = Math.sqrt(lambda);
            rx *= lambda;
            ry *= lambda;
        }
        
        double rxsq2 = rx * rx;
        double rysq2 = ry * ry;
        double x1psq = x1p * x1p;
        double y1psq = y1p * y1p;
        
        double num = rxsq2 * rysq2 - rxsq2 * y1psq - rysq2 * x1psq;
        double den = rxsq2 * y1psq + rysq2 * x1psq;
        
        if (den == 0) {
            points.add(new Point2D.Double(x, y));
            return points;
        }
        
        double factor = num / den;
        if (factor < 0) factor = 0;
        factor = Math.sqrt(factor);
        
        if (largeArc == sweep) {
            factor = -factor;
        }
        
        double cxp = factor * rx * y1p / ry;
        double cyp = -factor * ry * x1p / rx;
        
        double cx = cosR * cxp - sinR * cyp + (x0 + x) / 2;
        double cy = sinR * cxp + cosR * cyp + (y0 + y) / 2;
        
        double theta1 = angle(1, 0, (x1p - cxp) / rx, (y1p - cyp) / ry);
        double dtheta = angle((x1p - cxp) / rx, (y1p - cyp) / ry,
                              (-x1p - cxp) / rx, (-y1p - cyp) / ry);
        
        if (!sweep && dtheta > 0) {
            dtheta -= 2 * Math.PI;
        } else if (sweep && dtheta < 0) {
            dtheta += 2 * Math.PI;
        }
        
        int segments = Math.max(10, (int) (Math.abs(dtheta) * 10));
        for (int i = 1; i <= segments; i++) {
            double t = (double) i / segments;
            double theta = theta1 + dtheta * t;
            
            double px = rx * Math.cos(theta);
            double py = ry * Math.sin(theta);
            
            double fx = cosR * px - sinR * py + cx;
            double fy = sinR * px + cosR * py + cy;
            
            points.add(new Point2D.Double(fx, fy));
        }
        
        return points;
    }

    private double angle(double ux, double uy, double vx, double vy) {
        double n = Math.sqrt(ux * ux + uy * uy) * Math.sqrt(vx * vx + vy * vy);
        double c = (ux * vx + uy * vy) / n;
        c = Math.max(-1, Math.min(1, c));
        double a = Math.acos(c);
        if ((ux * vy - uy * vx) < 0) {
            a = -a;
        }
        return a;
    }

    private double parseLength(String length) {
        if (length == null || length.isEmpty()) {
            return 0;
        }
        
        length = length.replaceAll("[^0-9.]", "");
        try {
            return Double.parseDouble(length);
        } catch (NumberFormatException e) {
            return 0;
        }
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
    
    public boolean hasImageElements() {
        return hasImageElements;
    }
    
    public void setCurveSamplingSegments(int segments) {
        this.curveSamplingSegments = Math.max(5, Math.min(50, segments));
    }
}
