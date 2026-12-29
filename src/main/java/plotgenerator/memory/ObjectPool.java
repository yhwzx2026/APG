package plotgenerator.memory;

import java.util.concurrent.ConcurrentLinkedQueue;
import java.util.function.Supplier;

public class ObjectPool<T> {
    
    private final ConcurrentLinkedQueue<T> pool;
    private final Supplier<T> factory;
    private final int maxSize;
    private final int initialSize;
    private int createdCount;

    public ObjectPool(Supplier<T> factory, int initialSize, int maxSize) {
        this.factory = factory;
        this.initialSize = initialSize;
        this.maxSize = maxSize;
        this.pool = new ConcurrentLinkedQueue<>();
        this.createdCount = 0;

        initialize();
    }

    private void initialize() {
        for (int i = 0; i < initialSize; i++) {
            T obj = factory.get();
            if (obj != null) {
                pool.offer(obj);
                createdCount++;
            }
        }
    }

    public T acquire() {
        T obj = pool.poll();
        if (obj == null && createdCount < maxSize) {
            obj = factory.get();
            if (obj != null) {
                createdCount++;
            }
        }
        return obj;
    }

    public void release(T obj) {
        if (obj != null && pool.size() < maxSize) {
            pool.offer(obj);
        }
    }

    public int getAvailableCount() {
        return pool.size();
    }

    public int getCreatedCount() {
        return createdCount;
    }

    public int getMaxSize() {
        return maxSize;
    }

    public void clear() {
        pool.clear();
    }

    public void shrinkTo(int targetSize) {
        while (pool.size() > targetSize) {
            pool.poll();
        }
    }
}
