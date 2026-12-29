package age.of.civilizations2.jakowski.lukasz;

import java.io.Serializable;
import java.util.List;

/** AoH2DE 可成立文明定义（{@code formable_civs/<tag>}）。 */
public class FormableCivs_GameData implements Serializable {
    private static final long serialVersionUID = 0L;
    public int iCapitalProvinceID;
    public List lProvinces;
    public List sClaimants;
    public String sFormableCivTag;
}
