package plotgenerator.importer;

import java.awt.AlphaComposite;
import java.awt.BasicStroke;
import java.awt.Color;
import java.awt.Graphics2D;
import java.awt.RenderingHints;
import java.awt.Shape;
import java.awt.geom.AffineTransform;
import java.awt.geom.Ellipse2D;
import java.awt.geom.Line2D;
import java.awt.geom.Path2D;
import java.awt.geom.Rectangle2D;
import java.awt.geom.RoundRectangle2D;
import java.awt.image.BufferedImage;
import java.io.File;
import java.io.IOException;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

import javax.xml.XMLConstants;
import javax.xml.parsers.DocumentBuilder;
import javax.xml.parsers.DocumentBuilderFactory;
import javax.xml.parsers.ParserConfigurationException;

import org.w3c.dom.Document;
import org.w3c.dom.Element;
import org.w3c.dom.Node;
import org.w3c.dom.NodeList;
import org.xml.sax.SAXException;

/**
 * Rasterizes visible SVG artwork as boundary ink and then reuses the PNG
 * line-drawing topology pipeline. This deliberately stays separate from the
 * generic SVG importer, where closed paths are expected to be plots.
 */
public final class SvgLineDrawingImporter {

    private static final Pattern NUMBER_PATTERN = Pattern.compile(
        "[-+]?(?:\\d*\\.\\d+|\\d+\\.?)(?:[eE][-+]?\\d+)?");
    private static final Pattern PATH_TOKEN_PATTERN = Pattern.compile(
        "[AaCcHhLlMmQqSsTtVvZz]|"
            + "[-+]?(?:\\d*\\.\\d+|\\d+\\.?)(?:[eE][-+]?\\d+)?");
    private static final Pattern TRANSFORM_PATTERN = Pattern.compile(
        "([A-Za-z]+)\\s*\\(([^)]*)\\)");
    private static final int MAX_DIMENSION = 32768;

    private int blackThreshold = 96;
    private int minRegionSize = 8;
    private double simplificationTolerance = 1.0;
    private double boundarySmoothness = 0.9;
    private LineDrawingMapImporter.ProgressCallback progressCallback;

    public LineDrawingMapImporter.Result importFile(File svgFile)
            throws IOException {
        if (svgFile == null || !svgFile.isFile()) {
            throw new IOException("SVG line drawing does not exist");
        }
        String name = svgFile.getName().toLowerCase(Locale.ROOT);
        if (!name.endsWith(".svg")) {
            throw new IOException(
                "SVG line drawing must use the .svg extension");
        }

        report(0, 100, "Parsing and rasterizing SVG boundary artwork...");
        BufferedImage raster = rasterize(svgFile);
        report(10, 100, "SVG artwork rasterized; detecting regions...");

        LineDrawingMapImporter importer =
            new LineDrawingMapImporter();
        importer.setBlackThreshold(blackThreshold);
        importer.setMinRegionSize(minRegionSize);
        importer.setSimplificationTolerance(
            simplificationTolerance);
        importer.setBoundarySmoothness(boundarySmoothness);
        importer.setProgressCallback((current, total, message) -> {
            int scaled = total <= 0
                ? 10
                : 10 + (int) Math.round(
                    current * 90.0 / total);
            report(scaled, 100, message);
        });
        return importer.importImage(raster);
    }

    BufferedImage rasterize(File svgFile) throws IOException {
        Document document = parseDocument(svgFile);
        Element root = document.getDocumentElement();
        if (root == null
                || !"svg".equals(localName(root))) {
            throw new IOException(
                "The selected file does not contain an SVG root element");
        }

        Viewport viewport = createViewport(root);
        BufferedImage image = new BufferedImage(
            viewport.width,
            viewport.height,
            BufferedImage.TYPE_INT_RGB);
        Graphics2D graphics = image.createGraphics();
        try {
            graphics.setColor(Color.WHITE);
            graphics.fillRect(
                0, 0, viewport.width, viewport.height);
            graphics.setRenderingHint(
                RenderingHints.KEY_ANTIALIASING,
                RenderingHints.VALUE_ANTIALIAS_OFF);
            graphics.setRenderingHint(
                RenderingHints.KEY_STROKE_CONTROL,
                RenderingHints.VALUE_STROKE_NORMALIZE);
            graphics.transform(viewport.userToPixels);

            Map<String, Element> elementsById = new HashMap<>();
            collectIds(root, elementsById);
            RenderContext context = new RenderContext(
                elementsById,
                StyleSheet.parse(document));
            renderContainer(
                root,
                graphics,
                SvgStyle.defaults(),
                context,
                new HashSet<>());
        } finally {
            graphics.dispose();
        }
        return image;
    }

    private static Document parseDocument(File file)
            throws IOException {
        try {
            DocumentBuilderFactory factory =
                DocumentBuilderFactory.newInstance();
            factory.setNamespaceAware(true);
            factory.setXIncludeAware(false);
            factory.setExpandEntityReferences(false);
            setFeature(
                factory,
                "http://apache.org/xml/features/disallow-doctype-decl",
                true);
            setFeature(
                factory,
                "http://xml.org/sax/features/external-general-entities",
                false);
            setFeature(
                factory,
                "http://xml.org/sax/features/external-parameter-entities",
                false);
            setFeature(
                factory,
                "http://apache.org/xml/features/nonvalidating/"
                    + "load-external-dtd",
                false);
            factory.setAttribute(
                XMLConstants.ACCESS_EXTERNAL_DTD, "");
            factory.setAttribute(
                XMLConstants.ACCESS_EXTERNAL_SCHEMA, "");
            DocumentBuilder builder =
                factory.newDocumentBuilder();
            return builder.parse(file);
        } catch (ParserConfigurationException
                | SAXException exception) {
            throw new IOException(
                "Unable to parse SVG line drawing: "
                    + exception.getMessage(),
                exception);
        } catch (IllegalArgumentException exception) {
            throw new IOException(
                "The SVG parser rejected this document: "
                    + exception.getMessage(),
                exception);
        }
    }

    private static void setFeature(
            DocumentBuilderFactory factory,
            String feature,
            boolean value) {
        try {
            factory.setFeature(feature, value);
        } catch (ParserConfigurationException ignored) {
            // The remaining external-access restrictions still apply.
        }
    }

    private static Viewport createViewport(Element root)
            throws IOException {
        double[] viewBox = parseNumberList(
            root.getAttribute("viewBox"));
        double width = parseLength(
            root.getAttribute("width"));
        double height = parseLength(
            root.getAttribute("height"));
        if (!(width > 0.0) && viewBox.length >= 4) {
            width = viewBox[2];
        }
        if (!(height > 0.0) && viewBox.length >= 4) {
            height = viewBox[3];
        }
        if (!(width > 0.0) || !(height > 0.0)) {
            throw new IOException(
                "SVG line drawing requires positive width/height "
                    + "or a valid viewBox");
        }

        int pixelWidth = (int) Math.ceil(width);
        int pixelHeight = (int) Math.ceil(height);
        long pixelCount = (long) pixelWidth * pixelHeight;
        if (pixelWidth <= 0 || pixelHeight <= 0
                || pixelWidth > MAX_DIMENSION
                || pixelHeight > MAX_DIMENSION
                || pixelCount > Integer.MAX_VALUE) {
            throw new IOException(
                "SVG raster dimensions exceed the importer limit: "
                    + pixelWidth + "x" + pixelHeight);
        }

        AffineTransform transform = new AffineTransform();
        if (viewBox.length >= 4
                && viewBox[2] > 0.0
                && viewBox[3] > 0.0) {
            transform.scale(
                pixelWidth / viewBox[2],
                pixelHeight / viewBox[3]);
            transform.translate(-viewBox[0], -viewBox[1]);
        }
        return new Viewport(
            pixelWidth, pixelHeight, transform);
    }

    private static double parseLength(String value) {
        if (value == null || value.trim().isEmpty()
                || value.trim().endsWith("%")) {
            return Double.NaN;
        }
        Matcher matcher = NUMBER_PATTERN.matcher(value.trim());
        if (!matcher.find() || matcher.start() != 0) {
            return Double.NaN;
        }
        double number;
        try {
            number = Double.parseDouble(matcher.group());
        } catch (NumberFormatException exception) {
            return Double.NaN;
        }
        String unit =
            value.substring(matcher.end()).trim()
                .toLowerCase(Locale.ROOT);
        switch (unit) {
            case "":
            case "px":
                return number;
            case "pt":
                return number * 96.0 / 72.0;
            case "pc":
                return number * 16.0;
            case "in":
                return number * 96.0;
            case "cm":
                return number * 96.0 / 2.54;
            case "mm":
                return number * 96.0 / 25.4;
            case "q":
                return number * 96.0 / 101.6;
            default:
                return Double.NaN;
        }
    }

    private static void collectIds(
            Element element,
            Map<String, Element> elementsById) {
        String id = element.getAttribute("id");
        if (!id.isEmpty()) {
            elementsById.put(id, element);
        }
        NodeList children = element.getChildNodes();
        for (int i = 0; i < children.getLength(); i++) {
            Node child = children.item(i);
            if (child instanceof Element) {
                collectIds((Element) child, elementsById);
            }
        }
    }

    private static void renderContainer(
            Element container,
            Graphics2D graphics,
            SvgStyle inherited,
            RenderContext context,
            Set<Element> activeUses) throws IOException {
        SvgStyle style = inherited.derive(
            container, context.styleSheet);
        if (!style.visible) return;

        Graphics2D childGraphics =
            (Graphics2D) graphics.create();
        try {
            childGraphics.transform(
                parseTransform(
                    container.getAttribute("transform")));
            NodeList children = container.getChildNodes();
            for (int i = 0; i < children.getLength(); i++) {
                Node child = children.item(i);
                if (child instanceof Element) {
                    renderElement(
                        (Element) child,
                        childGraphics,
                        style,
                        context,
                        activeUses);
                }
            }
        } finally {
            childGraphics.dispose();
        }
    }

    private static void renderElement(
            Element element,
            Graphics2D graphics,
            SvgStyle inherited,
            RenderContext context,
            Set<Element> activeUses) throws IOException {
        String name = localName(element);
        if ("defs".equals(name)
                || "clipPath".equals(name)
                || "mask".equals(name)
                || "pattern".equals(name)
                || "metadata".equals(name)
                || "title".equals(name)
                || "desc".equals(name)) {
            return;
        }

        SvgStyle style = inherited.derive(
            element, context.styleSheet);
        if (!style.visible) return;

        Graphics2D elementGraphics =
            (Graphics2D) graphics.create();
        try {
            elementGraphics.transform(
                parseTransform(
                    element.getAttribute("transform")));
            if ("g".equals(name)
                    || "svg".equals(name)
                    || "symbol".equals(name)) {
                NodeList children = element.getChildNodes();
                for (int i = 0; i < children.getLength(); i++) {
                    Node child = children.item(i);
                    if (child instanceof Element) {
                        renderElement(
                            (Element) child,
                            elementGraphics,
                            style,
                            context,
                            activeUses);
                    }
                }
                return;
            }
            if ("use".equals(name)) {
                renderUse(
                    element,
                    elementGraphics,
                    style,
                    context,
                    activeUses);
                return;
            }

            Shape shape = createShape(element, name);
            if (shape != null) {
                paintShape(
                    elementGraphics,
                    shape,
                    style,
                    "line".equals(name));
            }
        } catch (IllegalArgumentException exception) {
            throw new IOException(
                "Unable to rasterize SVG <" + name + ">: "
                    + exception.getMessage(),
                exception);
        } finally {
            elementGraphics.dispose();
        }
    }

    private static void renderUse(
            Element use,
            Graphics2D graphics,
            SvgStyle style,
            RenderContext context,
            Set<Element> activeUses) throws IOException {
        String href = use.getAttribute("href");
        if (href.isEmpty()) {
            href = use.getAttributeNS(
                "http://www.w3.org/1999/xlink", "href");
        }
        if (!href.startsWith("#")) return;
        Element referenced =
            context.elementsById.get(href.substring(1));
        if (referenced == null
                || !activeUses.add(referenced)) {
            return;
        }
        Graphics2D useGraphics =
            (Graphics2D) graphics.create();
        try {
            useGraphics.translate(
                numberAttribute(use, "x", 0.0),
                numberAttribute(use, "y", 0.0));
            String name = localName(referenced);
            if ("symbol".equals(name)
                    || "g".equals(name)
                    || "svg".equals(name)) {
                renderContainer(
                    referenced,
                    useGraphics,
                    style,
                    context,
                    activeUses);
            } else {
                renderElement(
                    referenced,
                    useGraphics,
                    style,
                    context,
                    activeUses);
            }
        } finally {
            activeUses.remove(referenced);
            useGraphics.dispose();
        }
    }

    private static Shape createShape(
            Element element, String name) {
        switch (name) {
            case "path":
                return parsePath(element.getAttribute("d"));
            case "line":
                return new Line2D.Double(
                    numberAttribute(element, "x1", 0.0),
                    numberAttribute(element, "y1", 0.0),
                    numberAttribute(element, "x2", 0.0),
                    numberAttribute(element, "y2", 0.0));
            case "polyline":
                return parsePoints(
                    element.getAttribute("points"), false);
            case "polygon":
                return parsePoints(
                    element.getAttribute("points"), true);
            case "rect":
                return createRect(element);
            case "circle": {
                double cx =
                    numberAttribute(element, "cx", 0.0);
                double cy =
                    numberAttribute(element, "cy", 0.0);
                double radius =
                    numberAttribute(element, "r", 0.0);
                return radius > 0.0
                    ? new Ellipse2D.Double(
                        cx - radius,
                        cy - radius,
                        radius * 2.0,
                        radius * 2.0)
                    : null;
            }
            case "ellipse": {
                double cx =
                    numberAttribute(element, "cx", 0.0);
                double cy =
                    numberAttribute(element, "cy", 0.0);
                double rx =
                    numberAttribute(element, "rx", 0.0);
                double ry =
                    numberAttribute(element, "ry", 0.0);
                return rx > 0.0 && ry > 0.0
                    ? new Ellipse2D.Double(
                        cx - rx, cy - ry,
                        rx * 2.0, ry * 2.0)
                    : null;
            }
            default:
                return null;
        }
    }

    private static Shape createRect(Element element) {
        double x = numberAttribute(element, "x", 0.0);
        double y = numberAttribute(element, "y", 0.0);
        double width =
            numberAttribute(element, "width", 0.0);
        double height =
            numberAttribute(element, "height", 0.0);
        if (!(width > 0.0) || !(height > 0.0)) {
            return null;
        }
        double rx = numberAttribute(element, "rx", 0.0);
        double ry = numberAttribute(element, "ry", 0.0);
        if (rx > 0.0 || ry > 0.0) {
            if (!(rx > 0.0)) rx = ry;
            if (!(ry > 0.0)) ry = rx;
            rx = Math.min(rx, width / 2.0);
            ry = Math.min(ry, height / 2.0);
            return new RoundRectangle2D.Double(
                x, y, width, height, rx * 2.0, ry * 2.0);
        }
        return new Rectangle2D.Double(
            x, y, width, height);
    }

    private static Path2D.Double parsePoints(
            String points, boolean close) {
        double[] values = parseNumberList(points);
        Path2D.Double path = new Path2D.Double();
        if (values.length < 2) return path;
        path.moveTo(values[0], values[1]);
        for (int i = 2; i + 1 < values.length; i += 2) {
            path.lineTo(values[i], values[i + 1]);
        }
        if (close) path.closePath();
        return path;
    }

    private static Path2D.Double parsePath(String data) {
        Path2D.Double path =
            new Path2D.Double(Path2D.WIND_NON_ZERO);
        List<String> tokens = tokenizePath(data);
        int index = 0;
        char command = 0;
        double x = 0.0;
        double y = 0.0;
        double startX = 0.0;
        double startY = 0.0;
        double cubicControlX = 0.0;
        double cubicControlY = 0.0;
        double quadraticControlX = 0.0;
        double quadraticControlY = 0.0;
        boolean hasCubicControl = false;
        boolean hasQuadraticControl = false;

        while (index < tokens.size()) {
            String token = tokens.get(index);
            if (isCommand(token)) {
                command = token.charAt(0);
                index++;
                if (command == 'Z' || command == 'z') {
                    path.closePath();
                    x = startX;
                    y = startY;
                    hasCubicControl = false;
                    hasQuadraticControl = false;
                    command = 0;
                }
                continue;
            }
            if (command == 0) {
                throw new IllegalArgumentException(
                    "path data is missing a command");
            }

            boolean relative = Character.isLowerCase(command);
            switch (Character.toUpperCase(command)) {
                case 'M': {
                    require(tokens, index, 2);
                    double nextX =
                        number(tokens.get(index++));
                    double nextY =
                        number(tokens.get(index++));
                    if (relative) {
                        nextX += x;
                        nextY += y;
                    }
                    path.moveTo(nextX, nextY);
                    x = startX = nextX;
                    y = startY = nextY;
                    command = relative ? 'l' : 'L';
                    hasCubicControl = false;
                    hasQuadraticControl = false;
                    break;
                }
                case 'L': {
                    require(tokens, index, 2);
                    double nextX =
                        number(tokens.get(index++));
                    double nextY =
                        number(tokens.get(index++));
                    if (relative) {
                        nextX += x;
                        nextY += y;
                    }
                    path.lineTo(nextX, nextY);
                    x = nextX;
                    y = nextY;
                    hasCubicControl = false;
                    hasQuadraticControl = false;
                    break;
                }
                case 'H': {
                    require(tokens, index, 1);
                    double nextX =
                        number(tokens.get(index++));
                    if (relative) nextX += x;
                    path.lineTo(nextX, y);
                    x = nextX;
                    hasCubicControl = false;
                    hasQuadraticControl = false;
                    break;
                }
                case 'V': {
                    require(tokens, index, 1);
                    double nextY =
                        number(tokens.get(index++));
                    if (relative) nextY += y;
                    path.lineTo(x, nextY);
                    y = nextY;
                    hasCubicControl = false;
                    hasQuadraticControl = false;
                    break;
                }
                case 'C': {
                    require(tokens, index, 6);
                    double x1 = number(tokens.get(index++));
                    double y1 = number(tokens.get(index++));
                    double x2 = number(tokens.get(index++));
                    double y2 = number(tokens.get(index++));
                    double nextX =
                        number(tokens.get(index++));
                    double nextY =
                        number(tokens.get(index++));
                    if (relative) {
                        x1 += x;
                        y1 += y;
                        x2 += x;
                        y2 += y;
                        nextX += x;
                        nextY += y;
                    }
                    path.curveTo(
                        x1, y1, x2, y2, nextX, nextY);
                    x = nextX;
                    y = nextY;
                    cubicControlX = x2;
                    cubicControlY = y2;
                    hasCubicControl = true;
                    hasQuadraticControl = false;
                    break;
                }
                case 'S': {
                    require(tokens, index, 4);
                    double x1 = hasCubicControl
                        ? x * 2.0 - cubicControlX : x;
                    double y1 = hasCubicControl
                        ? y * 2.0 - cubicControlY : y;
                    double x2 = number(tokens.get(index++));
                    double y2 = number(tokens.get(index++));
                    double nextX =
                        number(tokens.get(index++));
                    double nextY =
                        number(tokens.get(index++));
                    if (relative) {
                        x2 += x;
                        y2 += y;
                        nextX += x;
                        nextY += y;
                    }
                    path.curveTo(
                        x1, y1, x2, y2, nextX, nextY);
                    x = nextX;
                    y = nextY;
                    cubicControlX = x2;
                    cubicControlY = y2;
                    hasCubicControl = true;
                    hasQuadraticControl = false;
                    break;
                }
                case 'Q': {
                    require(tokens, index, 4);
                    double controlX =
                        number(tokens.get(index++));
                    double controlY =
                        number(tokens.get(index++));
                    double nextX =
                        number(tokens.get(index++));
                    double nextY =
                        number(tokens.get(index++));
                    if (relative) {
                        controlX += x;
                        controlY += y;
                        nextX += x;
                        nextY += y;
                    }
                    path.quadTo(
                        controlX, controlY, nextX, nextY);
                    x = nextX;
                    y = nextY;
                    quadraticControlX = controlX;
                    quadraticControlY = controlY;
                    hasQuadraticControl = true;
                    hasCubicControl = false;
                    break;
                }
                case 'T': {
                    require(tokens, index, 2);
                    double controlX = hasQuadraticControl
                        ? x * 2.0 - quadraticControlX : x;
                    double controlY = hasQuadraticControl
                        ? y * 2.0 - quadraticControlY : y;
                    double nextX =
                        number(tokens.get(index++));
                    double nextY =
                        number(tokens.get(index++));
                    if (relative) {
                        nextX += x;
                        nextY += y;
                    }
                    path.quadTo(
                        controlX, controlY, nextX, nextY);
                    x = nextX;
                    y = nextY;
                    quadraticControlX = controlX;
                    quadraticControlY = controlY;
                    hasQuadraticControl = true;
                    hasCubicControl = false;
                    break;
                }
                case 'A': {
                    require(tokens, index, 7);
                    double rx = number(tokens.get(index++));
                    double ry = number(tokens.get(index++));
                    double rotation =
                        number(tokens.get(index++));
                    boolean largeArc =
                        number(tokens.get(index++)) != 0.0;
                    boolean sweep =
                        number(tokens.get(index++)) != 0.0;
                    double nextX =
                        number(tokens.get(index++));
                    double nextY =
                        number(tokens.get(index++));
                    if (relative) {
                        nextX += x;
                        nextY += y;
                    }
                    appendArc(
                        path,
                        x, y,
                        rx, ry,
                        rotation,
                        largeArc,
                        sweep,
                        nextX, nextY);
                    x = nextX;
                    y = nextY;
                    hasCubicControl = false;
                    hasQuadraticControl = false;
                    break;
                }
                default:
                    throw new IllegalArgumentException(
                        "unsupported path command " + command);
            }
        }
        return path;
    }

    private static void appendArc(
            Path2D.Double path,
            double x1,
            double y1,
            double radiusX,
            double radiusY,
            double rotationDegrees,
            boolean largeArc,
            boolean sweep,
            double x2,
            double y2) {
        double rx = Math.abs(radiusX);
        double ry = Math.abs(radiusY);
        if (!(rx > 0.0) || !(ry > 0.0)
                || (x1 == x2 && y1 == y2)) {
            path.lineTo(x2, y2);
            return;
        }

        double phi = Math.toRadians(
            rotationDegrees % 360.0);
        double cosPhi = Math.cos(phi);
        double sinPhi = Math.sin(phi);
        double dx = (x1 - x2) / 2.0;
        double dy = (y1 - y2) / 2.0;
        double transformedX =
            cosPhi * dx + sinPhi * dy;
        double transformedY =
            -sinPhi * dx + cosPhi * dy;
        double scale =
            transformedX * transformedX / (rx * rx)
                + transformedY * transformedY / (ry * ry);
        if (scale > 1.0) {
            double factor = Math.sqrt(scale);
            rx *= factor;
            ry *= factor;
        }

        double rx2 = rx * rx;
        double ry2 = ry * ry;
        double xPrime2 = transformedX * transformedX;
        double yPrime2 = transformedY * transformedY;
        double denominator =
            rx2 * yPrime2 + ry2 * xPrime2;
        double numerator =
            Math.max(
                0.0,
                rx2 * ry2 - denominator);
        double centerFactor = denominator == 0.0
            ? 0.0
            : Math.sqrt(numerator / denominator);
        if (largeArc == sweep) centerFactor = -centerFactor;
        double centerPrimeX =
            centerFactor * rx * transformedY / ry;
        double centerPrimeY =
            -centerFactor * ry * transformedX / rx;
        double centerX =
            cosPhi * centerPrimeX
                - sinPhi * centerPrimeY
                + (x1 + x2) / 2.0;
        double centerY =
            sinPhi * centerPrimeX
                + cosPhi * centerPrimeY
                + (y1 + y2) / 2.0;

        double ux =
            (transformedX - centerPrimeX) / rx;
        double uy =
            (transformedY - centerPrimeY) / ry;
        double vx =
            (-transformedX - centerPrimeX) / rx;
        double vy =
            (-transformedY - centerPrimeY) / ry;
        double startAngle = Math.atan2(uy, ux);
        double deltaAngle =
            Math.atan2(ux * vy - uy * vx, ux * vx + uy * vy);
        if (!sweep && deltaAngle > 0.0) {
            deltaAngle -= Math.PI * 2.0;
        } else if (sweep && deltaAngle < 0.0) {
            deltaAngle += Math.PI * 2.0;
        }

        int segments = Math.max(
            1,
            (int) Math.ceil(
                Math.abs(deltaAngle) / (Math.PI / 16.0)));
        for (int i = 1; i <= segments; i++) {
            double angle =
                startAngle + deltaAngle * i / segments;
            double ellipseX = rx * Math.cos(angle);
            double ellipseY = ry * Math.sin(angle);
            path.lineTo(
                centerX + cosPhi * ellipseX
                    - sinPhi * ellipseY,
                centerY + sinPhi * ellipseX
                    + cosPhi * ellipseY);
        }
    }

    private static List<String> tokenizePath(String data) {
        List<String> tokens = new ArrayList<>();
        Matcher matcher =
            PATH_TOKEN_PATTERN.matcher(data == null ? "" : data);
        while (matcher.find()) {
            tokens.add(matcher.group());
        }
        return tokens;
    }

    private static boolean isCommand(String token) {
        return token.length() == 1
            && Character.isLetter(token.charAt(0));
    }

    private static void require(
            List<String> tokens, int index, int count) {
        if (index + count > tokens.size()) {
            throw new IllegalArgumentException(
                "path command has too few parameters");
        }
        for (int i = 0; i < count; i++) {
            if (isCommand(tokens.get(index + i))) {
                throw new IllegalArgumentException(
                    "path command has too few parameters");
            }
        }
    }

    private static double number(String value) {
        return Double.parseDouble(value);
    }

    private static void paintShape(
            Graphics2D graphics,
            Shape shape,
            SvgStyle style,
            boolean lineElement) {
        if (!lineElement && style.fill != null
                && style.fillOpacity > 0.0f) {
            graphics.setComposite(
                AlphaComposite.getInstance(
                    AlphaComposite.SRC_OVER,
                    clampOpacity(
                        style.opacity * style.fillOpacity)));
            graphics.setColor(style.fill);
            graphics.fill(shape);
        }
        if (style.stroke != null
                && style.strokeWidth > 0.0f
                && style.strokeOpacity > 0.0f) {
            graphics.setComposite(
                AlphaComposite.getInstance(
                    AlphaComposite.SRC_OVER,
                    clampOpacity(
                        style.opacity * style.strokeOpacity)));
            graphics.setColor(style.stroke);
            graphics.setStroke(
                new BasicStroke(
                    style.strokeWidth,
                    style.lineCap,
                    style.lineJoin,
                    style.miterLimit));
            graphics.draw(shape);
        }
    }

    private static float clampOpacity(float value) {
        return Math.max(0.0f, Math.min(1.0f, value));
    }

    private static AffineTransform parseTransform(String value) {
        AffineTransform result = new AffineTransform();
        if (value == null || value.trim().isEmpty()) {
            return result;
        }
        Matcher matcher = TRANSFORM_PATTERN.matcher(value);
        while (matcher.find()) {
            String operation =
                matcher.group(1).toLowerCase(Locale.ROOT);
            double[] arguments =
                parseNumberList(matcher.group(2));
            AffineTransform next = new AffineTransform();
            switch (operation) {
                case "matrix":
                    if (arguments.length >= 6) {
                        next.setTransform(
                            arguments[0], arguments[1],
                            arguments[2], arguments[3],
                            arguments[4], arguments[5]);
                    }
                    break;
                case "translate":
                    if (arguments.length >= 1) {
                        next.translate(
                            arguments[0],
                            arguments.length >= 2
                                ? arguments[1] : 0.0);
                    }
                    break;
                case "scale":
                    if (arguments.length >= 1) {
                        next.scale(
                            arguments[0],
                            arguments.length >= 2
                                ? arguments[1] : arguments[0]);
                    }
                    break;
                case "rotate":
                    if (arguments.length >= 3) {
                        next.rotate(
                            Math.toRadians(arguments[0]),
                            arguments[1],
                            arguments[2]);
                    } else if (arguments.length >= 1) {
                        next.rotate(
                            Math.toRadians(arguments[0]));
                    }
                    break;
                case "skewx":
                    if (arguments.length >= 1) {
                        next.shear(
                            Math.tan(
                                Math.toRadians(arguments[0])),
                            0.0);
                    }
                    break;
                case "skewy":
                    if (arguments.length >= 1) {
                        next.shear(
                            0.0,
                            Math.tan(
                                Math.toRadians(arguments[0])));
                    }
                    break;
                default:
                    break;
            }
            result.concatenate(next);
        }
        return result;
    }

    private static double numberAttribute(
            Element element,
            String name,
            double defaultValue) {
        String value = element.getAttribute(name);
        if (value == null || value.trim().isEmpty()) {
            return defaultValue;
        }
        Matcher matcher = NUMBER_PATTERN.matcher(value.trim());
        if (!matcher.find() || matcher.start() != 0) {
            return defaultValue;
        }
        try {
            return Double.parseDouble(matcher.group());
        } catch (NumberFormatException exception) {
            return defaultValue;
        }
    }

    private static double[] parseNumberList(String value) {
        if (value == null || value.trim().isEmpty()) {
            return new double[0];
        }
        List<Double> values = new ArrayList<>();
        Matcher matcher = NUMBER_PATTERN.matcher(value);
        while (matcher.find()) {
            try {
                values.add(Double.parseDouble(matcher.group()));
            } catch (NumberFormatException ignored) {
            }
        }
        double[] result = new double[values.size()];
        for (int i = 0; i < values.size(); i++) {
            result[i] = values.get(i);
        }
        return result;
    }

    private static String localName(Element element) {
        String local = element.getLocalName();
        if (local != null) return local;
        String name = element.getTagName();
        int colon = name.indexOf(':');
        return colon >= 0 ? name.substring(colon + 1) : name;
    }

    private void report(int current, int total, String message) {
        if (progressCallback != null) {
            progressCallback.onProgress(
                Math.max(0, Math.min(current, total)),
                total,
                message);
        }
    }

    public void setBlackThreshold(int blackThreshold) {
        this.blackThreshold =
            Math.max(0, Math.min(255, blackThreshold));
    }

    public void setMinRegionSize(int minRegionSize) {
        this.minRegionSize = Math.max(1, minRegionSize);
    }

    public void setSimplificationTolerance(double tolerance) {
        this.simplificationTolerance =
            Math.max(0.0, tolerance);
    }

    public void setBoundarySmoothness(double smoothness) {
        this.boundarySmoothness =
            Math.max(0.0, smoothness);
    }

    public void setProgressCallback(
            LineDrawingMapImporter.ProgressCallback callback) {
        this.progressCallback = callback;
    }

    private static final class Viewport {
        private final int width;
        private final int height;
        private final AffineTransform userToPixels;

        private Viewport(
                int width,
                int height,
                AffineTransform userToPixels) {
            this.width = width;
            this.height = height;
            this.userToPixels = userToPixels;
        }
    }

    private static final class RenderContext {
        private final Map<String, Element> elementsById;
        private final StyleSheet styleSheet;

        private RenderContext(
                Map<String, Element> elementsById,
                StyleSheet styleSheet) {
            this.elementsById = elementsById;
            this.styleSheet = styleSheet;
        }
    }

    private static final class StyleSheet {
        private static final Pattern RULE_PATTERN =
            Pattern.compile("([^{}]+)\\{([^{}]*)\\}");
        private static final Pattern COMMENT_PATTERN =
            Pattern.compile("/\\*.*?\\*/", Pattern.DOTALL);
        private static final Pattern ID_PATTERN =
            Pattern.compile("#([A-Za-z_][\\w-]*)");
        private static final Pattern CLASS_PATTERN =
            Pattern.compile("\\.([A-Za-z_][\\w-]*)");

        private final List<CssRule> rules;

        private StyleSheet(List<CssRule> rules) {
            this.rules = rules;
        }

        private static StyleSheet parse(Document document) {
            List<CssRule> rules = new ArrayList<>();
            NodeList styleElements =
                document.getElementsByTagNameNS("*", "style");
            for (int i = 0; i < styleElements.getLength(); i++) {
                String css = styleElements.item(i).getTextContent();
                css = COMMENT_PATTERN.matcher(css)
                    .replaceAll("");
                Matcher ruleMatcher =
                    RULE_PATTERN.matcher(css);
                while (ruleMatcher.find()) {
                    Map<String, String> declarations =
                        SvgStyle.parseInlineStyle(
                            ruleMatcher.group(2));
                    if (declarations.isEmpty()) continue;
                    String[] selectors =
                        ruleMatcher.group(1).split(",");
                    for (String selector : selectors) {
                        CssRule rule = CssRule.create(
                            selector.trim(), declarations);
                        if (rule != null) rules.add(rule);
                    }
                }
            }
            return new StyleSheet(rules);
        }

        private Map<String, String> declarationsFor(
                Element element) {
            Map<String, String> result = new HashMap<>();
            Map<String, Integer> specificityByProperty =
                new HashMap<>();
            for (CssRule rule : rules) {
                if (!rule.matches(element)) continue;
                for (Map.Entry<String, String> declaration
                        : rule.declarations.entrySet()) {
                    int previous = specificityByProperty
                        .getOrDefault(
                            declaration.getKey(), -1);
                    if (rule.specificity >= previous) {
                        result.put(
                            declaration.getKey(),
                            declaration.getValue());
                        specificityByProperty.put(
                            declaration.getKey(),
                            rule.specificity);
                    }
                }
            }
            return result;
        }

        private static final class CssRule {
            private final String elementName;
            private final String id;
            private final List<String> classes;
            private final Map<String, String> declarations;
            private final int specificity;

            private CssRule(
                    String elementName,
                    String id,
                    List<String> classes,
                    Map<String, String> declarations,
                    int specificity) {
                this.elementName = elementName;
                this.id = id;
                this.classes = classes;
                this.declarations =
                    new HashMap<>(declarations);
                this.specificity = specificity;
            }

            private static CssRule create(
                    String selector,
                    Map<String, String> declarations) {
                if (selector.isEmpty()
                        || selector.indexOf(' ') >= 0
                        || selector.indexOf('>') >= 0
                        || selector.indexOf('+') >= 0
                        || selector.indexOf('~') >= 0
                        || selector.indexOf('[') >= 0
                        || selector.indexOf(':') >= 0) {
                    return null;
                }
                Matcher idMatcher =
                    ID_PATTERN.matcher(selector);
                String id = idMatcher.find()
                    ? idMatcher.group(1) : null;
                List<String> classes = new ArrayList<>();
                Matcher classMatcher =
                    CLASS_PATTERN.matcher(selector);
                while (classMatcher.find()) {
                    classes.add(classMatcher.group(1));
                }

                int marker = selector.length();
                int hash = selector.indexOf('#');
                int dot = selector.indexOf('.');
                if (hash >= 0) marker = Math.min(marker, hash);
                if (dot >= 0) marker = Math.min(marker, dot);
                String elementName =
                    selector.substring(0, marker).trim();
                if ("*".equals(elementName)) {
                    elementName = "";
                }
                if (elementName.isEmpty()
                        && id == null
                        && classes.isEmpty()) {
                    return null;
                }
                int specificity =
                    (id == null ? 0 : 100)
                        + classes.size() * 10
                        + (elementName.isEmpty() ? 0 : 1);
                return new CssRule(
                    elementName,
                    id,
                    classes,
                    declarations,
                    specificity);
            }

            private boolean matches(Element element) {
                if (!elementName.isEmpty()
                        && !elementName.equalsIgnoreCase(
                            localName(element))) {
                    return false;
                }
                if (id != null
                        && !id.equals(
                            element.getAttribute("id"))) {
                    return false;
                }
                if (classes.isEmpty()) return true;
                Set<String> elementClasses = new HashSet<>();
                String classAttribute =
                    element.getAttribute("class").trim();
                if (!classAttribute.isEmpty()) {
                    for (String value
                            : classAttribute.split("\\s+")) {
                        elementClasses.add(value);
                    }
                }
                return elementClasses.containsAll(classes);
            }
        }
    }

    private static final class SvgStyle {
        private final Color fill;
        private final Color stroke;
        private final Color currentColor;
        private final float strokeWidth;
        private final float opacity;
        private final float fillOpacity;
        private final float strokeOpacity;
        private final int lineCap;
        private final int lineJoin;
        private final float miterLimit;
        private final boolean visible;

        private SvgStyle(
                Color fill,
                Color stroke,
                Color currentColor,
                float strokeWidth,
                float opacity,
                float fillOpacity,
                float strokeOpacity,
                int lineCap,
                int lineJoin,
                float miterLimit,
                boolean visible) {
            this.fill = fill;
            this.stroke = stroke;
            this.currentColor = currentColor;
            this.strokeWidth = strokeWidth;
            this.opacity = opacity;
            this.fillOpacity = fillOpacity;
            this.strokeOpacity = strokeOpacity;
            this.lineCap = lineCap;
            this.lineJoin = lineJoin;
            this.miterLimit = miterLimit;
            this.visible = visible;
        }

        private static SvgStyle defaults() {
            return new SvgStyle(
                Color.BLACK,
                null,
                Color.BLACK,
                1.0f,
                1.0f,
                1.0f,
                1.0f,
                BasicStroke.CAP_BUTT,
                BasicStroke.JOIN_MITER,
                4.0f,
                true);
        }

        private SvgStyle derive(
                Element element,
                StyleSheet styleSheet) {
            Map<String, String> inline =
                parseInlineStyle(
                    element.getAttribute("style"));
            Map<String, String> stylesheet =
                styleSheet.declarationsFor(element);
            String display =
                property(
                    element, inline, stylesheet, "display");
            String visibility =
                property(
                    element, inline, stylesheet, "visibility");
            boolean nextVisible = visible
                && !"none".equalsIgnoreCase(display)
                && !"hidden".equalsIgnoreCase(visibility)
                && !"collapse".equalsIgnoreCase(visibility);

            Color nextCurrentColor = parseColor(
                property(
                    element, inline, stylesheet, "color"),
                currentColor,
                currentColor);
            Color nextFill = fill;
            String fillValue =
                property(
                    element, inline, stylesheet, "fill");
            if (fillValue != null) {
                nextFill = parsePaint(
                    fillValue, nextCurrentColor);
            }
            Color nextStroke = stroke;
            String strokeValue =
                property(
                    element, inline, stylesheet, "stroke");
            if (strokeValue != null) {
                nextStroke = parsePaint(
                    strokeValue, nextCurrentColor);
            }

            float nextStrokeWidth = floatProperty(
                property(
                    element, inline, stylesheet, "stroke-width"),
                strokeWidth);
            float nextOpacity = opacity * floatProperty(
                property(
                    element, inline, stylesheet, "opacity"),
                1.0f);
            float nextFillOpacity = floatProperty(
                property(
                    element, inline, stylesheet, "fill-opacity"),
                fillOpacity);
            float nextStrokeOpacity = floatProperty(
                property(
                    element, inline, stylesheet, "stroke-opacity"),
                strokeOpacity);
            int nextLineCap = parseLineCap(
                property(
                    element, inline, stylesheet, "stroke-linecap"),
                lineCap);
            int nextLineJoin = parseLineJoin(
                property(
                    element, inline, stylesheet, "stroke-linejoin"),
                lineJoin);
            float nextMiterLimit = Math.max(
                1.0f,
                floatProperty(
                    property(
                        element,
                        inline,
                        stylesheet,
                        "stroke-miterlimit"),
                    miterLimit));
            return new SvgStyle(
                nextFill,
                nextStroke,
                nextCurrentColor,
                Math.max(0.0f, nextStrokeWidth),
                clampOpacity(nextOpacity),
                clampOpacity(nextFillOpacity),
                clampOpacity(nextStrokeOpacity),
                nextLineCap,
                nextLineJoin,
                nextMiterLimit,
                nextVisible);
        }

        private static Map<String, String> parseInlineStyle(
                String style) {
            Map<String, String> result = new HashMap<>();
            if (style == null || style.trim().isEmpty()) {
                return result;
            }
            String[] declarations = style.split(";");
            for (String declaration : declarations) {
                int colon = declaration.indexOf(':');
                if (colon <= 0) continue;
                result.put(
                    declaration.substring(0, colon)
                        .trim()
                        .toLowerCase(Locale.ROOT),
                    declaration.substring(colon + 1).trim());
            }
            return result;
        }

        private static String property(
                Element element,
                Map<String, String> inline,
                Map<String, String> stylesheet,
                String name) {
            String inlineValue = inline.get(name);
            if (inlineValue != null) return inlineValue;
            String stylesheetValue = stylesheet.get(name);
            if (stylesheetValue != null) {
                return stylesheetValue;
            }
            return element.hasAttribute(name)
                ? element.getAttribute(name).trim()
                : null;
        }

        private static float floatProperty(
                String value, float defaultValue) {
            if (value == null || value.isEmpty()) {
                return defaultValue;
            }
            String normalized = value.trim();
            boolean percent = normalized.endsWith("%");
            if (percent) {
                normalized = normalized.substring(
                    0, normalized.length() - 1);
            }
            Matcher matcher =
                NUMBER_PATTERN.matcher(normalized);
            if (!matcher.find() || matcher.start() != 0) {
                return defaultValue;
            }
            try {
                float parsed =
                    Float.parseFloat(matcher.group());
                return percent ? parsed / 100.0f : parsed;
            } catch (NumberFormatException exception) {
                return defaultValue;
            }
        }

        private static int parseLineCap(
                String value, int defaultValue) {
            if ("round".equalsIgnoreCase(value)) {
                return BasicStroke.CAP_ROUND;
            }
            if ("square".equalsIgnoreCase(value)) {
                return BasicStroke.CAP_SQUARE;
            }
            if ("butt".equalsIgnoreCase(value)) {
                return BasicStroke.CAP_BUTT;
            }
            return defaultValue;
        }

        private static int parseLineJoin(
                String value, int defaultValue) {
            if ("round".equalsIgnoreCase(value)) {
                return BasicStroke.JOIN_ROUND;
            }
            if ("bevel".equalsIgnoreCase(value)) {
                return BasicStroke.JOIN_BEVEL;
            }
            if ("miter".equalsIgnoreCase(value)) {
                return BasicStroke.JOIN_MITER;
            }
            return defaultValue;
        }

        private static Color parsePaint(
                String value, Color currentColor) {
            if (value == null
                    || value.trim().isEmpty()
                    || "none".equalsIgnoreCase(value.trim())
                    || value.trim().startsWith("url(")) {
                return null;
            }
            return parseColor(
                value, currentColor, null);
        }

        private static Color parseColor(
                String value,
                Color currentColor,
                Color defaultValue) {
            if (value == null || value.trim().isEmpty()) {
                return defaultValue;
            }
            String normalized =
                value.trim().toLowerCase(Locale.ROOT);
            if ("currentcolor".equals(normalized)) {
                return currentColor;
            }
            if (normalized.startsWith("#")) {
                return parseHexColor(
                    normalized.substring(1), defaultValue);
            }
            if (normalized.startsWith("rgb(")
                    || normalized.startsWith("rgba(")) {
                return parseRgbColor(
                    normalized, defaultValue);
            }
            switch (normalized) {
                case "black":
                    return Color.BLACK;
                case "white":
                    return Color.WHITE;
                case "red":
                    return Color.RED;
                case "green":
                    return new Color(0, 128, 0);
                case "blue":
                    return Color.BLUE;
                case "gray":
                case "grey":
                    return Color.GRAY;
                case "silver":
                    return new Color(192, 192, 192);
                case "navy":
                    return new Color(0, 0, 128);
                case "maroon":
                    return new Color(128, 0, 0);
                case "purple":
                    return new Color(128, 0, 128);
                case "teal":
                    return new Color(0, 128, 128);
                case "yellow":
                    return Color.YELLOW;
                case "lime":
                    return Color.GREEN;
                case "aqua":
                case "cyan":
                    return Color.CYAN;
                case "fuchsia":
                case "magenta":
                    return Color.MAGENTA;
                case "transparent":
                    return new Color(0, 0, 0, 0);
                default:
                    return defaultValue;
            }
        }

        private static Color parseHexColor(
                String value, Color defaultValue) {
            try {
                if (value.length() == 3
                        || value.length() == 4) {
                    int red =
                        Integer.parseInt(
                            value.substring(0, 1), 16) * 17;
                    int green =
                        Integer.parseInt(
                            value.substring(1, 2), 16) * 17;
                    int blue =
                        Integer.parseInt(
                            value.substring(2, 3), 16) * 17;
                    int alpha = value.length() == 4
                        ? Integer.parseInt(
                            value.substring(3, 4), 16) * 17
                        : 255;
                    return new Color(red, green, blue, alpha);
                }
                if (value.length() == 6
                        || value.length() == 8) {
                    int red =
                        Integer.parseInt(
                            value.substring(0, 2), 16);
                    int green =
                        Integer.parseInt(
                            value.substring(2, 4), 16);
                    int blue =
                        Integer.parseInt(
                            value.substring(4, 6), 16);
                    int alpha = value.length() == 8
                        ? Integer.parseInt(
                            value.substring(6, 8), 16)
                        : 255;
                    return new Color(red, green, blue, alpha);
                }
            } catch (NumberFormatException ignored) {
            }
            return defaultValue;
        }

        private static Color parseRgbColor(
                String value, Color defaultValue) {
            int open = value.indexOf('(');
            int close = value.lastIndexOf(')');
            if (open < 0 || close <= open) {
                return defaultValue;
            }
            String[] parts =
                value.substring(open + 1, close)
                    .split("[\\s,]+");
            if (parts.length < 3) return defaultValue;
            try {
                int red = colorChannel(parts[0]);
                int green = colorChannel(parts[1]);
                int blue = colorChannel(parts[2]);
                int alpha = 255;
                if (parts.length >= 4) {
                    String alphaValue = parts[3];
                    if (alphaValue.endsWith("%")) {
                        alpha = (int) Math.round(
                            Double.parseDouble(
                                alphaValue.substring(
                                    0, alphaValue.length() - 1))
                                * 2.55);
                    } else {
                        alpha = (int) Math.round(
                            Double.parseDouble(alphaValue)
                                * 255.0);
                    }
                }
                return new Color(
                    clampChannel(red),
                    clampChannel(green),
                    clampChannel(blue),
                    clampChannel(alpha));
            } catch (NumberFormatException exception) {
                return defaultValue;
            }
        }

        private static int colorChannel(String value) {
            if (value.endsWith("%")) {
                return (int) Math.round(
                    Double.parseDouble(
                        value.substring(0, value.length() - 1))
                        * 2.55);
            }
            return (int) Math.round(
                Double.parseDouble(value));
        }

        private static int clampChannel(int value) {
            return Math.max(0, Math.min(255, value));
        }
    }
}
