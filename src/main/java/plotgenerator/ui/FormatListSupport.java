package plotgenerator.ui;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

import plotgenerator.plugin.MapFormat;

/**
 * 地块格式下拉框的共享界面支持。
 *
 * <p>「地块格式转换」与「导出为其他格式」两个对话框都需要把一组
 * {@link MapFormat} 按分类分组展示：本类提供统一的排序与渲染器，
 * 保证两个入口里同一种格式（含插件提供的格式）的显示完全一致。</p>
 */
final class FormatListSupport {

    private FormatListSupport() {
    }

    /**
     * 按分类分组并保持每组内的原始顺序，方便在下拉框中成段查找。
     */
    static List<MapFormat> orderByCategory(List<MapFormat> formats) {
        Map<String, List<MapFormat>> grouped = new LinkedHashMap<>();
        for (MapFormat format : formats) {
            grouped.computeIfAbsent(format.getCategory(), k -> new ArrayList<>())
                .add(format);
        }
        List<MapFormat> ordered = new ArrayList<>();
        for (List<MapFormat> group : grouped.values()) {
            ordered.addAll(group);
        }
        return ordered;
    }

    /**
     * 下拉框渲染器：每个分类的第一项加「【分类】」前缀，其后项缩进对齐。
     */
    static final class FormatComboRenderer
            extends javax.swing.DefaultListCellRenderer {

        private static final long serialVersionUID = 1L;

        @Override
        public java.awt.Component getListCellRendererComponent(
                javax.swing.JList<?> list, Object value, int index,
                boolean isSelected, boolean cellHasFocus) {
            java.awt.Component component = super.getListCellRendererComponent(
                list, value, index, isSelected, cellHasFocus);
            if (value instanceof MapFormat) {
                MapFormat format = (MapFormat) value;
                boolean firstOfCategory = true;
                for (int i = 0; i < index && firstOfCategory; i++) {
                    Object earlier = list.getModel().getElementAt(i);
                    if (earlier instanceof MapFormat
                            && ((MapFormat) earlier).getCategory()
                                .equals(format.getCategory())) {
                        firstOfCategory = false;
                    }
                }
                setText((firstOfCategory ? "【" + format.getCategory() + "】" : "    ")
                    + format.getDisplayName());
            } else if (value != null) {
                setText(value.toString());
            }
            return component;
        }
    }
}
