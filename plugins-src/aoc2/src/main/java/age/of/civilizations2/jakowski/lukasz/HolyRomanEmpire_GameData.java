package age.of.civilizations2.jakowski.lukasz;

import java.io.Serializable;
import java.util.List;

public class HolyRomanEmpire_GameData implements Serializable {
    private static final long serialVersionUID = 0L;
    public int iElectorsSize;
    public int iEmperorAuthority;
    public int iEmperorID;
    public int iNextElectionsIn;
    public int iPrincesSize;
    public int iProvincesSize;
    public List lElectors;
    public List lPrinces;
    public List lProvinces;
    public List lVotesFor;
}
