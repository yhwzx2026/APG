package age.of.civilizations2.jakowski.lukasz;

import java.io.Serializable;
import java.util.List;

/**
 * 与某个邻居省份的共享边界折线（{@code Province_GameData2.lProvinceBorder} 的元素）。
 */
public class Province_Border_GameData implements Serializable {

    private static final long serialVersionUID = 0L;

    /** 对面省份的 ID。 */
    public int withProvinceID;

    /** 共享边界顶点（与所属省份外环同序）。元素类型必须是 Short。 */
    public List<Short> lPointsX;
    public List<Short> lPointsY;

    public Province_Border_GameData() {
    }

    public Province_Border_GameData(int withProvinceID, List<Short> pointsX, List<Short> pointsY) {
        this.withProvinceID = withProvinceID;
        this.lPointsX = pointsX;
        this.lPointsY = pointsY;
    }
}
