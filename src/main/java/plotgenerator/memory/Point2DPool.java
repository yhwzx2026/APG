package plotgenerator.memory;

import java.awt.geom.Point2D;
import java.util.HashMap;
import java.util.Map;

public class Point2DPool {
    
    private static Point2DPool instance;
    private final ObjectPool<Point2D.Double> pool;

    private Point2DPool() {
        this.pool = new ObjectPool<>(
            () -> new Point2D.Double(0, 0),
            1000,
            10000
        );
    }

    public static synchronized Point2DPool getInstance() {
        if (instance == null) {
            instance = new Point2DPool();
        }
        return instance;
    }

    public Point2D.Double acquire(double x, double y) {
        Point2D.Double point = pool.acquire();
        if (point != null) {
            point.setLocation(x, y);
            return point;
        }
        return new Point2D.Double(x, y);
    }

    public void release(Point2D.Double point) {
        if (point != null) {
            pool.release(point);
        }
    }

    public void releaseAll(Iterable<Point2D.Double> points) {
        if (points != null) {
            for (Point2D.Double point : points) {
                release(point);
            }
        }
    }

    public int getAvailableCount() {
        return pool.getAvailableCount();
    }

    public int getCreatedCount() {
        return pool.getCreatedCount();
    }

    public void clear() {
        pool.clear();
    }
}
