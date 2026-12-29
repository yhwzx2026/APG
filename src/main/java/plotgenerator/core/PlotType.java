package plotgenerator.core;

import java.awt.Color;
import java.util.ArrayList;
import java.util.List;

public enum PlotType {
    LAND("陆地", 0x90EE90),
    WATER("海洋", 0x4169E1),
    FOREST("森林", 0x228B22),
    GLACIER("冰川", 0xF0F8FF),
    MOUNTAIN("山地", 0x808080),
    DESERT("荒漠", 0xEDC9AF),
    URBAN("城市区域", 0xA9A9A9),
    AGRICULTURAL("农业用地", 0x9ACD32),
    CUSTOM("自定义", 0x808080);

    private final String displayName;
    private final int defaultColor;

    PlotType(String displayName, int defaultColor) {
        this.displayName = displayName;
        this.defaultColor = defaultColor;
    }

    public String getDisplayName() {
        return displayName;
    }

    public int getDefaultColor() {
        return defaultColor;
    }
    
    public Color getDefaultColorObject() {
        return new Color(defaultColor);
    }

    public static PlotType fromString(String text) {
        if (text == null) {
            return LAND;
        }
        
        for (PlotType type : PlotType.values()) {
            if (type.name().equalsIgnoreCase(text) || 
                type.displayName.equals(text)) {
                return type;
            }
        }
        return LAND;
    }
    
    private static final List<CustomTerrain> customTerrains = new ArrayList<>();
    
    public static List<CustomTerrain> getCustomTerrains() {
        return new ArrayList<>(customTerrains);
    }
    
    public static void addCustomTerrain(String name, int color) {
        customTerrains.add(new CustomTerrain(name, color));
    }
    
    public static void removeCustomTerrain(String name) {
        customTerrains.removeIf(t -> t.getName().equals(name));
    }
    
    public static void clearCustomTerrains() {
        customTerrains.clear();
    }
    
    public static class CustomTerrain {
        private final String name;
        private final int color;
        
        public CustomTerrain(String name, int color) {
            this.name = name;
            this.color = color;
        }
        
        public String getName() { return name; }
        public int getColor() { return color; }
        public Color getColorObject() { return new Color(color); }
    }
}
