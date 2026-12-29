package plotgenerator.importer;

import java.io.BufferedReader;
import java.io.File;
import java.io.FileInputStream;
import java.io.InputStreamReader;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;

public class ProvinceDefinition {
    
    private final int provinceId;
    private final int red;
    private final int green;
    private final int blue;
    private final String name;
    private final String provinceType;
    private final String terrainType;
    private final String definitionKey;
    private final String continentName;
    private final String regionName;
    private final String sourceTerrainType;
    private final int sourceStateId;
    private final String sourceStateKey;
    private final boolean impassable;
    private final int rgb;
    
    public ProvinceDefinition(int provinceId, int red, int green, int blue, String name, String terrainType) {
        this(provinceId, red, green, blue, name, "", terrainType, null);
    }

    public ProvinceDefinition(
            int provinceId,
            int red,
            int green,
            int blue,
            String name,
            String terrainType,
            String definitionKey) {
        this(
            provinceId, red, green, blue, name, "",
            terrainType, definitionKey);
    }

    public ProvinceDefinition(
            int provinceId,
            int red,
            int green,
            int blue,
            String name,
            String provinceType,
            String terrainType,
            String definitionKey) {
        this(
            provinceId, red, green, blue, name, provinceType, terrainType,
            definitionKey, "", "", terrainType);
    }

    public ProvinceDefinition(
            int provinceId,
            int red,
            int green,
            int blue,
            String name,
            String provinceType,
            String terrainType,
            String definitionKey,
            String continentName,
            String regionName,
            String sourceTerrainType) {
        this(
            provinceId,
            red,
            green,
            blue,
            name,
            provinceType,
            terrainType,
            definitionKey,
            continentName,
            regionName,
            sourceTerrainType,
            -1,
            "",
            false);
    }

    public ProvinceDefinition(
            int provinceId,
            int red,
            int green,
            int blue,
            String name,
            String provinceType,
            String terrainType,
            String definitionKey,
            String continentName,
            String regionName,
            String sourceTerrainType,
            int sourceStateId,
            String sourceStateKey,
            boolean impassable) {
        this.provinceId = provinceId;
        this.red = red;
        this.green = green;
        this.blue = blue;
        this.name = name != null ? name : "Province_" + provinceId;
        this.provinceType = provinceType != null ? provinceType : "";
        this.terrainType = terrainType != null ? terrainType : "";
        this.definitionKey = definitionKey != null ? definitionKey : this.name;
        this.continentName = continentName != null ? continentName : "";
        this.regionName = regionName != null ? regionName : "";
        this.sourceTerrainType =
            sourceTerrainType != null ? sourceTerrainType : this.terrainType;
        this.sourceStateId = sourceStateId;
        this.sourceStateKey =
            sourceStateKey != null ? sourceStateKey : "";
        this.impassable = impassable;
        this.rgb = (red << 16) | (green << 8) | blue;
    }
    
    public int getProvinceId() { return provinceId; }
    public int getRed() { return red; }
    public int getGreen() { return green; }
    public int getBlue() { return blue; }
    public String getName() { return name; }
    public String getProvinceType() { return provinceType; }
    public String getTerrainType() { return terrainType; }
    public String getDefinitionKey() { return definitionKey; }
    public String getContinentName() { return continentName; }
    public String getRegionName() { return regionName; }
    public String getSourceTerrainType() { return sourceTerrainType; }
    public int getSourceStateId() { return sourceStateId; }
    public String getSourceStateKey() { return sourceStateKey; }
    public boolean isImpassable() { return impassable; }
    public int getRGB() { return rgb; }
    
    /** Determine if this province is a sea/lake province. */
    public boolean isSea() {
        String type = provinceType.trim().toLowerCase(Locale.ROOT);
        if (!type.isEmpty()) {
            return type.equals("sea")
                || type.equals("lake")
                || type.equals("river");
        }
        return hasTerrainToken(
            "sea",
            "lake",
            "ocean",
            "coastal_ocean",
            "deep_ocean",
            "inland_sea",
            "narrows",
            "ocean_wasteland",
            "lakes",
            "high_lakes");
    }

    public boolean isLake() {
        String type = provinceType.trim().toLowerCase(Locale.ROOT);
        if (!type.isEmpty()) {
            return type.equals("lake");
        }
        return hasTerrainToken("lake", "lakes", "high_lakes");
    }

    private boolean hasTerrainToken(String... expectedTokens) {
        String terrain = terrainType.trim().toLowerCase(Locale.ROOT);
        if (terrain.isEmpty()) return false;
        for (String token : terrain.split("[\\s,;|/]+")) {
            for (String expected : expectedTokens) {
                if (expected.equals(token)) return true;
            }
        }
        return false;
    }
    
    /**
     * Determine if this province is wasteland (impassable).
     */
    public boolean isWasteland() {
        if (impassable) return true;
        String terrain = (terrainType + " " + sourceTerrainType)
            .toLowerCase(Locale.ROOT);
        return terrain.contains("waste")
            || terrain.contains("impassable")
            || terrain.contains("desert")
            || terrain.contains("mountain");
    }
    
    public static Map<Integer, ProvinceDefinition> loadFromCSV(File csvFile) throws IOException {
        return loadFromCSV(csvFile, false);
    }

    /**
     * 从CSV加载省份定义
     * @param csvFile CSV文件
     * @param hoi4Format true=HOI4格式(8列: id;r;g;b;type;coastal;terrain;continent)
     *                   false=EU4格式(6列: province;r;g;b;name;x)
     */
    public static Map<Integer, ProvinceDefinition> loadFromCSV(File csvFile, boolean hoi4Format) throws IOException {
        // Use provinceId as key instead of RGB to avoid collisions
        Map<Integer, ProvinceDefinition> definitionsById = new HashMap<>();
        // Also maintain RGB -> provinceId mapping for color matching
        Map<Integer, Integer> rgbToId = new HashMap<>();
        
        try (BufferedReader reader = new BufferedReader(
                new InputStreamReader(new FileInputStream(csvFile), StandardCharsets.UTF_8))) {
            String line;
            int lineNumber = 0;
            int skippedCount = 0;
            int rgbCollisionCount = 0;
            
            while ((line = reader.readLine()) != null) {
                lineNumber++;
                line = line.trim();
                if (line.isEmpty()) continue;
                // Remove BOM from any line (some editors add it)
                if (line.startsWith("\uFEFF")) {
                    line = line.substring(1).trim();
                }
                if (line.startsWith("#")) {
                    continue;
                }
                
                String[] parts = line.split(";");
                if (parts.length < 4) {
                    skippedCount++;
                    System.err.println("[CSV] 行" + lineNumber + " 字段不足(需>=4): " + line);
                    continue;
                }

                // EU4 definitions usually have a header, while HOI4 definitions commonly start
                // directly with province 0. Only skip the first row when it is actually a header.
                if (lineNumber == 1 && !isInteger(parts[0].trim())) {
                    continue;
                }
                
                try {
                    int provinceId = Integer.parseInt(parts[0].trim());
                    int red = Integer.parseInt(parts[1].trim());
                    int green = Integer.parseInt(parts[2].trim());
                    int blue = Integer.parseInt(parts[3].trim());

                    String name;
                    String provinceType;
                    String terrainType;
                    String continentName = "";

                    if (hoi4Format) {
                        // HOI4: id;r;g;b;type;coastal;terrain;continent
                        name = "Province_" + provinceId; // 名称从YML文件获取
                        provinceType = parts.length >= 5 ? parts[4].trim() : "land";
                        terrainType = parts.length >= 7 ? parts[6].trim() : "";
                        continentName = parts.length >= 8 ? parts[7].trim() : "";
                    } else {
                        // EU4: province;r;g;b;name;x
                        name = parts.length >= 5 ? parts[4].trim() : "Province_" + provinceId;
                        provinceType = "";
                        terrainType = parts.length >= 6 ? parts[5].trim() : "";
                    }
                    
                    ProvinceDefinition def = new ProvinceDefinition(
                        provinceId, red, green, blue, name,
                        provinceType, terrainType, null,
                        continentName, "", terrainType);
                    
                    int rgb = def.getRGB();
                    if (rgbToId.containsKey(rgb)) {
                        rgbCollisionCount++;
                        // Keep the later definition (overwrites earlier)
                    }
                    rgbToId.put(rgb, provinceId);
                    definitionsById.put(provinceId, def);
                } catch (NumberFormatException e) {
                    skippedCount++;
                    System.err.println("[CSV] 行" + lineNumber + " 解析失败: " + line);
                }
            }
            
            System.out.println("[CSV] 加载完成: " + definitionsById.size() + " 省份, " + 
                rgbToId.size() + " 唯一RGB, " + skippedCount + " 跳过, " + 
                rgbCollisionCount + " RGB碰撞");
        }
        
        // Convert to RGB-keyed map for color matching
        Map<Integer, ProvinceDefinition> definitions = new HashMap<>();
        for (ProvinceDefinition def : definitionsById.values()) {
            definitions.put(def.getRGB(), def);
        }
        
        return definitions;
    }

    private static boolean isInteger(String value) {
        if (value == null || value.isEmpty()) return false;
        int start = value.charAt(0) == '-' ? 1 : 0;
        if (start == value.length()) return false;
        for (int i = start; i < value.length(); i++) {
            if (!Character.isDigit(value.charAt(i))) return false;
        }
        return true;
    }
    
    public static Map<Integer, ProvinceDefinition> loadFromCSV(String csvPath) throws IOException {
        return loadFromCSV(new File(csvPath));
    }
    
    @Override
    public String toString() {
        return String.format(
            "ProvinceDefinition{id=%d, name='%s', rgb=#%06X, type='%s', terrain='%s'}",
            provinceId, name, rgb, provinceType, terrainType);
    }
}
