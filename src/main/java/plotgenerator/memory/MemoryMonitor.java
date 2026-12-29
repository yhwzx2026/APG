package plotgenerator.memory;

import java.util.Map;
import java.util.function.Consumer;

import plotgenerator.core.PlotObject;
import plotgenerator.util.ConfigManager;

public class MemoryMonitor {
    
    private static MemoryMonitor instance;
    
    private double warningThreshold;
    private double criticalThreshold;
    private Consumer<MemoryStatus> warningCallback;
    private Consumer<MemoryStatus> criticalCallback;
    private boolean monitoringEnabled;

    private MemoryMonitor() {
        ConfigManager config = ConfigManager.getInstance();
        this.warningThreshold = config.getDouble(ConfigManager.KEY_MEMORY_THRESHOLD_WARNING, 0.6);
        this.criticalThreshold = config.getDouble(ConfigManager.KEY_MEMORY_THRESHOLD_CRITICAL, 0.8);
        this.monitoringEnabled = true;
    }

    public static synchronized MemoryMonitor getInstance() {
        if (instance == null) {
            instance = new MemoryMonitor();
        }
        return instance;
    }

    public void reloadFromConfig() {
        ConfigManager config = ConfigManager.getInstance();
        setWarningThreshold(
            config.getDouble(
                ConfigManager.KEY_MEMORY_THRESHOLD_WARNING, 0.6));
        setCriticalThreshold(
            config.getDouble(
                ConfigManager.KEY_MEMORY_THRESHOLD_CRITICAL, 0.8));
    }

    public MemoryStatus checkMemoryUsage() {
        Runtime runtime = Runtime.getRuntime();
        
        long maxMemory = runtime.maxMemory();
        long totalMemory = runtime.totalMemory();
        long freeMemory = runtime.freeMemory();
        long usedMemory = totalMemory - freeMemory;
        
        double usageRatio = (double) usedMemory / maxMemory;
        
        MemoryStatus status = new MemoryStatus(
            usedMemory,
            freeMemory,
            totalMemory,
            maxMemory,
            usageRatio
        );

        if (monitoringEnabled) {
            if (usageRatio > criticalThreshold && criticalCallback != null) {
                criticalCallback.accept(status);
            } else if (usageRatio > warningThreshold && warningCallback != null) {
                warningCallback.accept(status);
            }
        }

        return status;
    }

    public void triggerGarbageCollection() {
        System.gc();
    }

    public void triggerCacheClear() {
        Point2DPool.getInstance().clear();
    }

    public void triggerEmergencyCleanup() {
        triggerCacheClear();
        triggerGarbageCollection();
    }

    public void setWarningThreshold(double threshold) {
        this.warningThreshold = Math.max(0, Math.min(1, threshold));
    }

    public void setCriticalThreshold(double threshold) {
        this.criticalThreshold = Math.max(0, Math.min(1, threshold));
    }

    public void setWarningCallback(Consumer<MemoryStatus> callback) {
        this.warningCallback = callback;
    }

    public void setCriticalCallback(Consumer<MemoryStatus> callback) {
        this.criticalCallback = callback;
    }

    public void setMonitoringEnabled(boolean enabled) {
        this.monitoringEnabled = enabled;
    }

    public double getWarningThreshold() {
        return warningThreshold;
    }

    public double getCriticalThreshold() {
        return criticalThreshold;
    }

    public boolean isMemoryLow() {
        MemoryStatus status = checkMemoryUsage();
        return status.getUsageRatio() > warningThreshold;
    }

    public boolean isMemoryCritical() {
        MemoryStatus status = checkMemoryUsage();
        return status.getUsageRatio() > criticalThreshold;
    }

    public String getMemoryReport() {
        MemoryStatus status = checkMemoryUsage();
        StringBuilder report = new StringBuilder();
        
        report.append("=== 内存状态报告 ===\n");
        report.append(String.format("已使用: %.2f MB\n", status.getUsedMemoryMB()));
        report.append(String.format("空闲: %.2f MB\n", status.getFreeMemoryMB()));
        report.append(String.format("已分配: %.2f MB\n", status.getTotalMemoryMB()));
        report.append(String.format("最大可用: %.2f MB\n", status.getMaxMemoryMB()));
        report.append(String.format("使用率: %.2f%%\n", status.getUsageRatio() * 100));
        report.append(String.format("状态: %s\n", 
            status.getUsageRatio() > criticalThreshold ? "危险" :
            status.getUsageRatio() > warningThreshold ? "警告" : "正常"));
        
        return report.toString();
    }

    public static class MemoryStatus {
        private final long usedMemory;
        private final long freeMemory;
        private final long totalMemory;
        private final long maxMemory;
        private final double usageRatio;

        public MemoryStatus(long usedMemory, long freeMemory, long totalMemory, 
                           long maxMemory, double usageRatio) {
            this.usedMemory = usedMemory;
            this.freeMemory = freeMemory;
            this.totalMemory = totalMemory;
            this.maxMemory = maxMemory;
            this.usageRatio = usageRatio;
        }

        public long getUsedMemory() {
            return usedMemory;
        }

        public long getFreeMemory() {
            return freeMemory;
        }

        public long getTotalMemory() {
            return totalMemory;
        }

        public long getMaxMemory() {
            return maxMemory;
        }

        public double getUsageRatio() {
            return usageRatio;
        }

        public double getUsedMemoryMB() {
            return usedMemory / (1024.0 * 1024.0);
        }

        public double getFreeMemoryMB() {
            return freeMemory / (1024.0 * 1024.0);
        }

        public double getTotalMemoryMB() {
            return totalMemory / (1024.0 * 1024.0);
        }

        public double getMaxMemoryMB() {
            return maxMemory / (1024.0 * 1024.0);
        }

        @Override
        public String toString() {
            return String.format("MemoryStatus{used=%.2fMB, free=%.2fMB, ratio=%.2f%%}",
                    getUsedMemoryMB(), getFreeMemoryMB(), usageRatio * 100);
        }
    }
}
