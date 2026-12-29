package plotgenerator.test;

import java.awt.EventQueue;
import java.awt.GraphicsEnvironment;
import java.util.ArrayList;
import java.util.List;

import javax.swing.JComboBox;
import javax.swing.UIManager;
import javax.swing.text.JTextComponent;

import com.formdev.flatlaf.FlatDarkLaf;

import plotgenerator.plugin.MapFormat;
import plotgenerator.plugin.MapFormatRegistry;
import plotgenerator.ui.FormatConversionDialog;
import plotgenerator.ui.MainFrame;

/**
 * 「地块格式转换」对话框的界面冒烟验证：
 * <ul>
 *   <li>源下拉框只包含 canRead 格式，目标下拉框只包含 canWrite 格式
 *       与「仅载入编辑器」条目；</li>
 *   <li>切换选择时格式说明会更新；</li>
 *   <li>「交换方向」在双向格式之间可用、在「仅载入编辑器」上禁用；</li>
 *   <li>注册表里每个内置 P 社格式都能被两个下拉框找到。</li>
 * </ul>
 *
 * <p>用法：{@code java -cp ... plotgenerator.test.FormatConversionDialogSmokeDebug}</p>
 */
public final class FormatConversionDialogSmokeDebug {

    private FormatConversionDialogSmokeDebug() {
    }

    public static void main(String[] args) throws Exception {
        if (GraphicsEnvironment.isHeadless()) {
            throw new AssertionError("GUI smoke test requires a graphical environment");
        }

        FlatDarkLaf.setup();
        UIManager.put("TextComponent.arc", 5);
        UIManager.put("Button.arc", 5);
        UIManager.put("Component.arc", 5);
        UIManager.put("ProgressBar.arc", 5);

        final MainFrame[] frameHolder = new MainFrame[1];
        final FormatConversionDialog[] dialogHolder = new FormatConversionDialog[1];
        EventQueue.invokeAndWait(() -> {
            MainFrame frame = new MainFrame();
            frame.setVisible(true);
            frameHolder[0] = frame;
            dialogHolder[0] = new FormatConversionDialog(frame);
        });

        EventQueue.invokeAndWait(() -> {
            FormatConversionDialog dialog = dialogHolder[0];
            JComboBox<MapFormat> sourceCombo = findComponent(dialog,
                JComboBox.class, 0);
            JComboBox<Object> targetCombo = findComponent(dialog,
                JComboBox.class, 1);
            require("源下拉框非空", sourceCombo.getItemCount() > 0);
            require("目标下拉框非空", targetCombo.getItemCount() > 0);

            for (int i = 0; i < sourceCombo.getItemCount(); i++) {
                MapFormat format = sourceCombo.getItemAt(i);
                require("源格式必须 canRead: " + format.getId(), format.canRead());
            }
            boolean editorOnlyFound = false;
            for (int i = 0; i < targetCombo.getItemCount(); i++) {
                Object item = targetCombo.getItemAt(i);
                if (item instanceof MapFormat) {
                    require("目标格式必须 canWrite: "
                        + ((MapFormat) item).getId(),
                        ((MapFormat) item).canWrite());
                } else {
                    editorOnlyFound = true;
                }
            }
            require("目标下拉框包含「仅载入编辑器」条目", editorOnlyFound);

            // 选择 svg（双向）→ eu4（双向）后交换方向应可用
            selectById(sourceCombo, "svg");
            selectById(targetCombo, "eu4");
            String description = descriptionText(dialog);
            require("选择 svg 后格式说明包含源信息",
                description.contains("【源】") && description.contains("【目标】"));
            require("svg → eu4 时交换方向应可用",
                findButton(dialog, "交换方向").isEnabled());

            // 目标为「仅载入编辑器」时交换方向应禁用
            targetCombo.setSelectedIndex(0);
            require("目标为仅载入编辑器时交换方向应禁用",
                !findButton(dialog, "交换方向").isEnabled());

            // 每个内置 P 社格式都应在两侧出现
            for (String paradoxId : new String[] {
                    "eu4", "hoi4", "eu5", "imperator",
                    "victoria3", "crusader_kings_3" }) {
                MapFormat format = MapFormatRegistry.getInstance()
                    .getFormat(paradoxId);
                require("注册表含 " + paradoxId, format != null);
                require(paradoxId + " 应在源下拉框中",
                    indexOf(sourceCombo, paradoxId) >= 0);
                require(paradoxId + " 应在目标下拉框中",
                    indexOf(targetCombo, paradoxId) >= 0);
            }

            System.out.println("[dialog] 源格式数=" + sourceCombo.getItemCount()
                + "，目标条目数=" + targetCombo.getItemCount());
            System.out.println("[PASS] 地块格式转换对话框验证通过");
        });

        EventQueue.invokeAndWait(() -> {
            frameHolder[0].dispose();
        });
    }

    private static void selectById(JComboBox<?> combo, String id) {
        for (int i = 0; i < combo.getItemCount(); i++) {
            Object item = combo.getItemAt(i);
            if (item instanceof MapFormat
                    && id.equals(((MapFormat) item).getId())) {
                combo.setSelectedIndex(i);
                return;
            }
        }
        throw new AssertionError("下拉框中找不到格式: " + id);
    }

    private static int indexOf(JComboBox<?> combo, String id) {
        for (int i = 0; i < combo.getItemCount(); i++) {
            Object item = combo.getItemAt(i);
            if (item instanceof MapFormat
                    && id.equals(((MapFormat) item).getId())) {
                return i;
            }
        }
        return -1;
    }

    private static String descriptionText(FormatConversionDialog dialog) {
        List<JTextComponent> found = new ArrayList<>();
        collectComponents(dialog, JTextComponent.class, found);
        for (JTextComponent component : found) {
            if (component.getText().contains("【源】")) {
                return component.getText();
            }
        }
        return "";
    }

    private static javax.swing.JButton findButton(
            java.awt.Container container, String text) {
        List<javax.swing.JButton> found = new ArrayList<>();
        collectComponents(container, javax.swing.JButton.class, found);
        for (javax.swing.JButton button : found) {
            if (button.getText() != null && button.getText().contains(text)) {
                return button;
            }
        }
        return null;
    }

    private static <T> T findComponent(java.awt.Container container,
                                       Class<T> type, int occurrence) {
        List<T> found = new ArrayList<>();
        collectComponents(container, type, found);
        return occurrence < found.size() ? found.get(occurrence) : null;
    }

    private static <T> void collectComponents(java.awt.Container container,
                                              Class<T> type, List<T> destination) {
        if (container == null) {
            return;
        }
        for (java.awt.Component component : container.getComponents()) {
            if (type.isInstance(component)) {
                destination.add(type.cast(component));
            }
            if (component instanceof java.awt.Container) {
                collectComponents((java.awt.Container) component, type,
                    destination);
            }
        }
    }

    private static void require(String message, boolean condition) {
        if (!condition) {
            throw new AssertionError(message);
        }
    }
}
