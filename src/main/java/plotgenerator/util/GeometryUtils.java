package plotgenerator.util;

import java.awt.geom.Point2D;
import java.awt.geom.Rectangle2D;
import java.util.ArrayList;
import java.util.List;

public class GeometryUtils {

    private GeometryUtils() {
    }

    public static double calculateArea(List<Point2D.Double> points) {
        if (points == null || points.size() < 3) {
            return 0.0;
        }

        double area = 0.0;
        int n = points.size();

        for (int i = 0; i < n; i++) {
            Point2D.Double p1 = points.get(i);
            Point2D.Double p2 = points.get((i + 1) % n);
            area += (p1.x * p2.y) - (p2.x * p1.y);
        }

        return Math.abs(area) / 2.0;
    }

    public static Point2D.Double calculateCentroid(List<Point2D.Double> points) {
        if (points == null || points.isEmpty()) {
            return null;
        }

        double sumX = 0.0;
        double sumY = 0.0;

        for (Point2D.Double p : points) {
            sumX += p.x;
            sumY += p.y;
        }

        return new Point2D.Double(sumX / points.size(), sumY / points.size());
    }

    public static Rectangle2D.Double calculateBounds(List<Point2D.Double> points) {
        if (points == null || points.isEmpty()) {
            return null;
        }

        double minX = Double.MAX_VALUE;
        double minY = Double.MAX_VALUE;
        double maxX = Double.MIN_VALUE;
        double maxY = Double.MIN_VALUE;

        for (Point2D.Double p : points) {
            minX = Math.min(minX, p.x);
            minY = Math.min(minY, p.y);
            maxX = Math.max(maxX, p.x);
            maxY = Math.max(maxY, p.y);
        }

        return new Rectangle2D.Double(minX, minY, maxX - minX, maxY - minY);
    }

    public static boolean isClosedPath(List<Point2D.Double> points, double tolerance) {
        if (points == null || points.size() < 3) {
            return false;
        }

        Point2D.Double first = points.get(0);
        Point2D.Double last = points.get(points.size() - 1);

        return first.distance(last) <= tolerance;
    }

    public static boolean pointInPolygon(Point2D.Double point, List<Point2D.Double> polygon) {
        if (point == null || polygon == null || polygon.size() < 3) {
            return false;
        }

        int n = polygon.size();
        boolean inside = false;

        for (int i = 0, j = n - 1; i < n; j = i++) {
            Point2D.Double pi = polygon.get(i);
            Point2D.Double pj = polygon.get(j);

            if (((pi.y > point.y) != (pj.y > point.y)) &&
                (point.x < (pj.x - pi.x) * (point.y - pi.y) / (pj.y - pi.y) + pi.x)) {
                inside = !inside;
            }
        }

        return inside;
    }

    public static double distance(Point2D.Double p1, Point2D.Double p2) {
        if (p1 == null || p2 == null) {
            return Double.MAX_VALUE;
        }
        return p1.distance(p2);
    }

    public static double distanceToLine(Point2D.Double point, Point2D.Double lineStart, Point2D.Double lineEnd) {
        if (point == null || lineStart == null || lineEnd == null) {
            return Double.MAX_VALUE;
        }

        double dx = lineEnd.x - lineStart.x;
        double dy = lineEnd.y - lineStart.y;

        if (dx == 0 && dy == 0) {
            return point.distance(lineStart);
        }

        double t = ((point.x - lineStart.x) * dx + (point.y - lineStart.y) * dy) / (dx * dx + dy * dy);
        t = Math.max(0, Math.min(1, t));

        Point2D.Double projection = new Point2D.Double(
            lineStart.x + t * dx,
            lineStart.y + t * dy
        );

        return point.distance(projection);
    }

    public static List<Point2D.Double> simplifyDouglasPeucker(List<Point2D.Double> points, double tolerance) {
        if (points == null || points.size() <= 2) {
            return points != null ? new ArrayList<>(points) : new ArrayList<>();
        }

        double maxDistance = 0.0;
        int maxIndex = 0;

        Point2D.Double start = points.get(0);
        Point2D.Double end = points.get(points.size() - 1);

        for (int i = 1; i < points.size() - 1; i++) {
            double distance = distanceToLine(points.get(i), start, end);
            if (distance > maxDistance) {
                maxDistance = distance;
                maxIndex = i;
            }
        }

        List<Point2D.Double> result = new ArrayList<>();

        if (maxDistance > tolerance) {
            List<Point2D.Double> left = simplifyDouglasPeucker(points.subList(0, maxIndex + 1), tolerance);
            List<Point2D.Double> right = simplifyDouglasPeucker(points.subList(maxIndex, points.size()), tolerance);

            result.addAll(left.subList(0, left.size() - 1));
            result.addAll(right);
        } else {
            result.add(start);
            result.add(end);
        }

        return result;
    }

    public static List<Point2D.Double> closePath(List<Point2D.Double> points) {
        if (points == null || points.isEmpty()) {
            return new ArrayList<>();
        }

        List<Point2D.Double> result = new ArrayList<>(points);
        Point2D.Double first = points.get(0);
        Point2D.Double last = points.get(points.size() - 1);

        if (!first.equals(last)) {
            result.add(new Point2D.Double(first.x, first.y));
        }

        return result;
    }

    public static boolean isSelfIntersecting(List<Point2D.Double> points) {
        if (points == null || points.size() < 4) {
            return false;
        }

        int n = points.size();
        for (int i = 0; i < n; i++) {
            int nextI = (i + 1) % n;
            for (int j = i + 2; j < n; j++) {
                int nextJ = (j + 1) % n;
                if (i == nextJ || j == nextI) {
                    continue;
                }
                if (segmentsIntersect(points.get(i), points.get(nextI), points.get(j), points.get(nextJ))) {
                    return true;
                }
            }
        }

        return false;
    }

    private static boolean segmentsIntersect(Point2D.Double p1, Point2D.Double p2, 
                                              Point2D.Double p3, Point2D.Double p4) {
        double d1 = crossProduct(p3, p4, p1);
        double d2 = crossProduct(p3, p4, p2);
        double d3 = crossProduct(p1, p2, p3);
        double d4 = crossProduct(p1, p2, p4);

        if (((d1 > 0 && d2 < 0) || (d1 < 0 && d2 > 0)) &&
            ((d3 > 0 && d4 < 0) || (d3 < 0 && d4 > 0))) {
            return true;
        }

        return false;
    }

    private static double crossProduct(Point2D.Double o, Point2D.Double a, Point2D.Double b) {
        return (a.x - o.x) * (b.y - o.y) - (a.y - o.y) * (b.x - o.x);
    }

    public static List<Point2D.Double> convexHull(List<Point2D.Double> points) {
        if (points == null || points.size() <= 3) {
            return points != null ? new ArrayList<>(points) : new ArrayList<>();
        }

        List<Point2D.Double> sorted = new ArrayList<>(points);
        sorted.sort((a, b) -> {
            if (a.x != b.x) return Double.compare(a.x, b.x);
            return Double.compare(a.y, b.y);
        });

        List<Point2D.Double> lower = new ArrayList<>();
        for (Point2D.Double p : sorted) {
            while (lower.size() >= 2 && crossProduct(lower.get(lower.size() - 2), 
                   lower.get(lower.size() - 1), p) <= 0) {
                lower.remove(lower.size() - 1);
            }
            lower.add(p);
        }

        List<Point2D.Double> upper = new ArrayList<>();
        for (int i = sorted.size() - 1; i >= 0; i--) {
            Point2D.Double p = sorted.get(i);
            while (upper.size() >= 2 && crossProduct(upper.get(upper.size() - 2), 
                   upper.get(upper.size() - 1), p) <= 0) {
                upper.remove(upper.size() - 1);
            }
            upper.add(p);
        }

        lower.remove(lower.size() - 1);
        upper.remove(upper.size() - 1);
        lower.addAll(upper);

        return lower;
    }
}
