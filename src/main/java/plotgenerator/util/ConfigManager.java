package plotgenerator.util;

import java.io.BufferedReader;
import java.io.BufferedWriter;
import java.io.File;
import java.io.FileReader;
import java.io.FileWriter;
import java.io.IOException;
import java.util.HashMap;
import java.util.Map;
import java.util.Properties;

public class ConfigManager {
    private static ConfigManager instance;
    private final Map<String, Object> config;
    private final String configPath;
    
    private static final String DEFAULT_CONFIG_FILE = "plotgenerator_config.properties";
    private static final String CONFIG_DIR_PROPERTY = "plotgenerator.config.dir";
    private static final String CONFIG_DIR_NAME = "config";

    public static final String KEY_MEMORY_THRESHOLD_WARNING = "memory.threshold.warning";
    public static final String KEY_MEMORY_THRESHOLD_CRITICAL = "memory.threshold.critical";
    public static final String KEY_MEMORY_POOL_INITIAL_SIZE = "memory.pool.initial.size";
    public static final String KEY_MEMORY_POOL_MAX_SIZE = "memory.pool.max.size";
    public static final String KEY_RECOGNITION_TOLERANCE = "recognition.tolerance";
    public static final String KEY_SIMPLIFICATION_TOLERANCE = "simplification.tolerance";
    public static final String KEY_AUTO_SAVE_INTERVAL = "autosave.interval";
    public static final String KEY_RECENT_FILES = "recent.files";
    public static final String KEY_WINDOW_WIDTH = "window.width";
    public static final String KEY_WINDOW_HEIGHT = "window.height";
    public static final String KEY_WINDOW_X = "window.x";
    public static final String KEY_WINDOW_Y = "window.y";
    public static final String KEY_GRID_ENABLED = "grid.enabled";
    public static final String KEY_GRID_SIZE = "grid.size";
    public static final String KEY_LANGUAGE = "language";
    /** 被禁用的转换模式 id 列表（逗号分隔），由插件管理界面写入。 */
    public static final String KEY_PLUGIN_DISABLED = "plugins.disabled";
    /** 待删除的插件 jar 名列表（逗号分隔），Windows 锁定时由下次启动清理。 */
    public static final String KEY_PLUGIN_PENDING_REMOVAL = "plugins.pendingRemoval";
    /** 被禁用的功能插件 id 列表（逗号分隔），由插件管理界面写入。 */
    public static final String KEY_FEATURE_DISABLED = "features.disabled";

    private ConfigManager() {
        this.config = new HashMap<>();
        this.configPath = resolveConfigPath();
        loadDefaultConfig();
        // 构造时即加载：插件注册表在 MainFrame 之前就会读取插件启停/待删除状态
        loadConfig();
    }

    /**
     * 解析配置文件路径，优先与应用放在一起（APG 自包含布局）：
     * 系统属性 {@code plotgenerator.config.dir} > 应用 jar 同级 {@code config/}
     * > 工作目录 {@code config/} > 用户主目录 {@code ~/.plotgenerator/}（回退）。
     */
    private static String resolveConfigPath() {
        String override = System.getProperty(CONFIG_DIR_PROPERTY);
        if (override != null && !override.trim().isEmpty()) {
            return new File(override.trim(), DEFAULT_CONFIG_FILE).getAbsolutePath();
        }

        File appHome = applicationHomeDirectory();
        if (appHome != null) {
            return new File(appHome, CONFIG_DIR_NAME + File.separator
                + DEFAULT_CONFIG_FILE).getAbsolutePath();
        }

        File cwdConfig = new File(CONFIG_DIR_NAME);
        if (cwdConfig.isDirectory()) {
            return new File(cwdConfig, DEFAULT_CONFIG_FILE).getAbsolutePath();
        }

        return System.getProperty("user.home") + File.separator
            + ".plotgenerator" + File.separator + DEFAULT_CONFIG_FILE;
    }

    /** 应用 jar（或类输出目录）所在目录；定位失败返回 {@code null}。 */
    private static File applicationHomeDirectory() {
        try {
            java.security.CodeSource source = ConfigManager.class
                .getProtectionDomain().getCodeSource();
            if (source == null || source.getLocation() == null) {
                return null;
            }
            File codeSourceFile = new File(source.getLocation().toURI());
            File parent = codeSourceFile.getParentFile();
            return parent;
        } catch (Exception ex) {
            return null;
        }
    }

    public static synchronized ConfigManager getInstance() {
        if (instance == null) {
            instance = new ConfigManager();
        }
        return instance;
    }

    private void loadDefaultConfig() {
        config.put(KEY_MEMORY_THRESHOLD_WARNING, 0.6);
        config.put(KEY_MEMORY_THRESHOLD_CRITICAL, 0.8);
        config.put(KEY_MEMORY_POOL_INITIAL_SIZE, 1000);
        config.put(KEY_MEMORY_POOL_MAX_SIZE, 10000);
        config.put(KEY_RECOGNITION_TOLERANCE, 1.0);
        config.put(KEY_SIMPLIFICATION_TOLERANCE, 0.5);
        config.put(KEY_AUTO_SAVE_INTERVAL, 300000);
        config.put(KEY_WINDOW_WIDTH, 1280);
        config.put(KEY_WINDOW_HEIGHT, 720);
        config.put(KEY_WINDOW_X, -1);
        config.put(KEY_WINDOW_Y, -1);
        config.put(KEY_GRID_ENABLED, true);
        config.put(KEY_GRID_SIZE, 10);
        config.put(KEY_LANGUAGE, "zh_CN");
    }

    public void loadConfig() {
        File configFile = new File(configPath);
        if (!configFile.exists()) {
            return;
        }

        Properties props = new Properties();
        try (BufferedReader reader = new BufferedReader(new FileReader(configFile))) {
            props.load(reader);
            
            for (String key : props.stringPropertyNames()) {
                String value = props.getProperty(key);
                parseAndSet(key, value);
            }
        } catch (IOException e) {
            System.err.println("Failed to load config: " + e.getMessage());
        }
    }

    private void parseAndSet(String key, String value) {
        if (value == null || value.isEmpty()) {
            return;
        }

        try {
            if (key.startsWith("memory.threshold") || key.equals("recognition.tolerance") || 
                key.equals("simplification.tolerance")) {
                config.put(key, Double.parseDouble(value));
            } else if (key.startsWith("memory.pool") || key.equals("autosave.interval") ||
                       key.startsWith("window.") || key.equals("grid.size")) {
                config.put(key, Integer.parseInt(value));
            } else if (key.equals("grid.enabled")) {
                config.put(key, Boolean.parseBoolean(value));
            } else {
                config.put(key, value);
            }
        } catch (NumberFormatException e) {
            config.put(key, value);
        }
    }

    public void saveConfig() {
        File configFile = new File(configPath);
        File parentDir = configFile.getParentFile();
        
        if (!parentDir.exists()) {
            parentDir.mkdirs();
        }

        Properties props = new Properties();
        for (Map.Entry<String, Object> entry : config.entrySet()) {
            props.setProperty(entry.getKey(), String.valueOf(entry.getValue()));
        }

        try (BufferedWriter writer = new BufferedWriter(new FileWriter(configFile))) {
            props.store(writer, "PlotGenerator Configuration");
        } catch (IOException e) {
            System.err.println("Failed to save config: " + e.getMessage());
        }
    }

    public Object get(String key) {
        return config.get(key);
    }

    public String getString(String key) {
        Object value = config.get(key);
        return value != null ? value.toString() : null;
    }

    public int getInt(String key, int defaultValue) {
        Object value = config.get(key);
        if (value instanceof Number) {
            return ((Number) value).intValue();
        }
        return defaultValue;
    }

    public double getDouble(String key, double defaultValue) {
        Object value = config.get(key);
        if (value instanceof Number) {
            return ((Number) value).doubleValue();
        }
        return defaultValue;
    }

    public boolean getBoolean(String key, boolean defaultValue) {
        Object value = config.get(key);
        if (value instanceof Boolean) {
            return (Boolean) value;
        }
        return defaultValue;
    }

    public void set(String key, Object value) {
        if (key != null && value != null) {
            config.put(key, value);
        }
    }

    public void resetToDefaults() {
        config.clear();
        loadDefaultConfig();
    }

    public Map<String, Object> getAllConfig() {
        return new HashMap<>(config);
    }

    public String getConfigPath() {
        return configPath;
    }
}
