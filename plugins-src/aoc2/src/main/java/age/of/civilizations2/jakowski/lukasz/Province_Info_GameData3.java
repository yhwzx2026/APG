package age.of.civilizations2.jakowski.lukasz;

import java.io.Serializable;

/**
 * 省份附加信息（{@code Province_GameData2.provinceInfo}）。
 *
 * <p>海洋/湖泊省份的 {@code sTerrainTAG} 为 {@code null}。</p>
 */
public class Province_Info_GameData3 implements Serializable {

    private static final long serialVersionUID = 0L;

    /** 人口增长率。 */
    public float fGrowthRate;

    public int iContinentID;
    public int iRegionID;
    public int iShiftX;
    public int iShiftY;

    /** 地形标签：plains / forest / hills / mountains / desert / marsh / steppe / drylandst；水域为 null。 */
    public String sTerrainTAG;

    public Province_Info_GameData3() {
    }

    public Province_Info_GameData3(float growthRate, int continentID, int regionID,
                                   int shiftX, int shiftY, String terrainTag) {
        this.fGrowthRate = growthRate;
        this.iContinentID = continentID;
        this.iRegionID = regionID;
        this.iShiftX = shiftX;
        this.iShiftY = shiftY;
        this.sTerrainTAG = terrainTag;
    }
}
