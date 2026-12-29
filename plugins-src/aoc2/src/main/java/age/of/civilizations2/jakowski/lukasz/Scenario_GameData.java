package age.of.civilizations2.jakowski.lukasz;

import java.io.Serializable;
import java.util.List;

/**
 * AoH2 Definitive Edition 剧本主数据（{@code scenarios/<name>/<name>}）。
 *
 * <p>字段名、类型与声明顺序与游戏原版完全一致（SUID = 0），由
 * {@code ObjectOutputStream} 序列化后即可被游戏直接读取。</p>
 */
public class Scenario_GameData implements Serializable {
    private static final long serialVersionUID = 0L;
    public boolean COLONIZATION;
    public float COLONIZATION_TECH_LEVEL;
    public boolean ENABLE_COLONIZATION_NEUTRAL_PROVINCES;
    public float iDiseasesDeathRate_Modifier;
    public float iEconomyGrowthRate_Modifier;
    public int iNeutralArmy;
    public float iPopulationGrowthRate_Modifier;
    public int iStartingArmyInCapitals;
    public int iStartingEconomy;
    public int iStartingMoney;
    public int iStartingPopulation;
    public boolean isPartOfCampaign;
    public String ACTIVE_PALLET_OF_COLORS_TAG;
    public List lCampaingCivsIDs;
    public List lCivsCapitals;
    public List lCivsTags;
    public List lHappiness;
    public List lStartingMoney;
    public List lTechnologyByContinents;
    public List lTechnologyLevels;
}
