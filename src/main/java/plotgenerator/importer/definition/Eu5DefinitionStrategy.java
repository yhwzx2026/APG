package plotgenerator.importer.definition;

import java.io.File;
import java.io.IOException;
import java.util.HashMap;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;

import plotgenerator.importer.BomAwareTextReader;
import plotgenerator.importer.EU5LocationDefinitionLoader;
import plotgenerator.importer.ParadoxMapMetadataLoader;
import plotgenerator.importer.ProvinceDefinition;

/**
 * 十字军之王……不，欧陆风云5：{@code 0_default.txt/00_default.txt} 的 location
 * 定义 + {@code default.map} + 可选的 location 模板，以及 location 级本地化名称
 * 与邻接。定义严格匹配颜色（阈值强制为 0）。
 */
public final class Eu5DefinitionStrategy
        extends AbstractGameDefinitionStrategy {

    public static final Eu5DefinitionStrategy INSTANCE =
        new Eu5DefinitionStrategy();

    private Eu5DefinitionStrategy() {
    }

    @Override
    public String getGameId() {
        return "eu5";
    }

    public void load(
            DefinitionState state,
            File namedLocationsFile,
            File defaultMapFile,
            File locationTemplatesFile) throws IOException {
        Map<Integer, ProvinceDefinition> loaded = EU5LocationDefinitionLoader.load(
            namedLocationsFile, defaultMapFile, locationTemplatesFile);
        loaded = ParadoxMapMetadataLoader.apply(
            loaded,
            namedLocationsFile == null ? null : namedLocationsFile.getParentFile());
        Map<String, String> groups =
            ParadoxMapMetadataLoader.loadEU5ProvinceGroupByLocation(
                namedLocationsFile);
        state.finishLoading(
            loaded, groups, true, 0,
            "EU5 0_default.txt/00_default.txt");
    }

    /**
     * 图片兜底模式：没有 00_default.txt 时，按 locations.png 中的唯一 RGB
     * 自动生成稳定的内部 location 定义（实际生成发生在矢量化枚举完颜色之后，
     * 这里只把状态切到「用图片颜色生成」）。
     */
    public void useImageColorsAsDefinitions(DefinitionState state) {
        state.setColorToProvince(new LinkedHashMap<>());
        state.setProvinceGroupByLocation(new HashMap<>());
        state.setStrictColorDefinitions(false);
        state.setGenerateDefinitionsFromImage(true);
        state.setColorMatchThreshold(0);
        state.setStrictDefinitionDescription("EU5图片颜色");
        state.resetSpecialAdjacencies();
    }

    /**
     * EU5 location 名称。多数陆地块的 YML key 形如 {@code location_key_province}，
     * 而地图定义里用的是 {@code location_key}，因此这里按 key 前缀回退匹配。
     */
    public void loadLocationNamesFromYml(
            DefinitionState state, File ymlSource) throws IOException {
        if (ymlSource == null || !ymlSource.exists()) return;

        List<File> ymlFiles =
            YmlLocalizationSupport.collectSortedYmlFiles(ymlSource);

        Map<String, String> localizedNames = new LinkedHashMap<>();
        Set<String> sourceKeys = new HashSet<>();
        for (File ymlFile : ymlFiles) {
            for (String rawLine : BomAwareTextReader.readLines(ymlFile)) {
                String line = rawLine;
                if (!line.isEmpty() && line.charAt(0) == '\uFEFF') {
                    line = line.substring(1);
                }
                java.util.regex.Matcher matcher =
                    YmlLocalizationSupport.EU5_LOCATION_NAME_PATTERN.matcher(line);
                if (!matcher.matches()) continue;

                String ymlKey =
                    YmlLocalizationSupport.normalizeKey(matcher.group(1));
                if (ymlKey.contains("_province_")) {
                    continue;
                }

                String value =
                    YmlLocalizationSupport.parseYmlScalar(matcher.group(2));
                if (!value.isEmpty()) {
                    sourceKeys.add(ymlKey);
                    localizedNames.putIfAbsent(ymlKey, value);
                    if (ymlKey.endsWith("_province")) {
                        localizedNames.putIfAbsent(
                            ymlKey.substring(
                                0,
                                ymlKey.length()
                                    - "_province".length()),
                            value);
                    }
                }
            }
        }

        int applied =
            state.applyLocalizedProvinceNamesByDefinitionKey(localizedNames);
        System.out.println(
            "[EU5 YML] Loaded " + sourceKeys.size()
                + " location names from " + ymlFiles.size()
                + " file(s), applied=" + applied);
    }

    public void loadAdjacencies(
            DefinitionState state, File adjacenciesFile) throws IOException {
        if (state.getColorToProvince().isEmpty()) {
            throw new IOException(
                "请先加载0_default.txt/00_default.txt，再加载adjacencies.csv");
        }
        loadSpecialAdjacencies(
            state, adjacenciesFile,
            "EU5", "0_default.txt/00_default.txt");
    }
}
