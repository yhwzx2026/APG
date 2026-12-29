package age.of.civilizations2.jakowski.lukasz;

import java.io.Serializable;
import java.util.List;

/**
 * 游戏内 {@code data/provinces/&lt;id&gt;} 文件的反序列化结构。
 *
 * <p>字段名、类型与顺序与游戏原版完全一致（{@code ObjectStreamClass} 写出时
 * 按「基本类型在前、引用类型在后，各自按名字排序」的顺序，与游戏文件逐字节一致）。
 * 显式声明 {@code serialVersionUID = 0L} 以匹配游戏类的默认 SUID。</p>
 *
 * <p>本类只用于「游戏内格式」的导出（写侧）。插件 classloader 是 parent-first，
 * 主 jar 里不存在这些类，因此由插件 jar 提供，不会与主程序冲突。</p>
 */
public class Province_GameData2 implements Serializable {

    private static final long serialVersionUID = 0L;

    /** 港口等级：-1=内陆陆地，0=沿海陆地（有港），-2=海洋，-3=湖泊。 */
    public int iLevelOfPort;

    public int iPort_ShiftX;
    public int iPort_ShiftY;

    /** 陆地邻居（海洋省份时这里放全部邻居）。元素类型必须是 Short。 */
    public List<Short> lNeighboringProvinces;

    /** 海洋邻居（仅陆地省份使用）。元素类型必须是 Short。 */
    public List<Short> lNeighboringSeaProvinces;

    /** 外环顶点（开放折线，首尾不重复）。元素类型必须是 Short。 */
    public List<Short> lPointsX;
    public List<Short> lPointsY;

    /** 与各邻居的共享边界折线。 */
    public List<Province_Border_GameData> lProvinceBorder;

    public Province_Info_GameData3 provinceInfo;

    public Province_GameData2() {
    }

    public Province_GameData2(int levelOfPort, int portShiftX, int portShiftY,
                              List<Short> neighbors, List<Short> seaNeighbors,
                              List<Short> pointsX, List<Short> pointsY,
                              List<Province_Border_GameData> borders,
                              Province_Info_GameData3 info) {
        this.iLevelOfPort = levelOfPort;
        this.iPort_ShiftX = portShiftX;
        this.iPort_ShiftY = portShiftY;
        this.lNeighboringProvinces = neighbors;
        this.lNeighboringSeaProvinces = seaNeighbors;
        this.lPointsX = pointsX;
        this.lPointsY = pointsY;
        this.lProvinceBorder = borders;
        this.provinceInfo = info;
    }
}
