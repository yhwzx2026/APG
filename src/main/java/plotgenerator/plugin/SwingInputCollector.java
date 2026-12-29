package plotgenerator.plugin;

import java.awt.Component;
import java.io.File;

import javax.swing.JFileChooser;
import javax.swing.JOptionPane;
import javax.swing.filechooser.FileNameExtensionFilter;

/**
 * {@link InputCollector} 的 Swing 实现：用 {@link JFileChooser} 弹出选择器，
 * 用 {@link JOptionPane} 弹出校验错误。
 *
 * <p>本类是插件包里唯一直接接触 Swing 的基础设施类，模式实现本身保持 UI 无关。</p>
 */
public class SwingInputCollector implements InputCollector {

    private final Component parent;

    public SwingInputCollector(Component parent) {
        this.parent = parent;
    }

    @Override
    public File chooseFile(FileChooserSpec spec) {
        JFileChooser chooser = new JFileChooser();
        chooser.setDialogTitle(spec.getTitle());
        if (spec.getExtensions() != null && spec.getExtensions().length > 0) {
            chooser.setFileFilter(new FileNameExtensionFilter(
                spec.getFilterDescription(), spec.getExtensions()));
            chooser.setAcceptAllFileFilterUsed(false);
        } else {
            chooser.setAcceptAllFileFilterUsed(true);
        }
        if (spec.getSelectionMode() == FileChooserSpec.SelectionMode.FILE) {
            chooser.setFileSelectionMode(JFileChooser.FILES_ONLY);
        } else if (spec.getSelectionMode() == FileChooserSpec.SelectionMode.FILE_OR_DIRECTORY) {
            chooser.setFileSelectionMode(JFileChooser.FILES_AND_DIRECTORIES);
        } else {
            chooser.setFileSelectionMode(JFileChooser.DIRECTORIES_ONLY);
        }
        if (spec.getCurrentDirectory() != null) {
            chooser.setCurrentDirectory(spec.getCurrentDirectory());
        }
        if (spec.getSelectedFile() != null) {
            chooser.setSelectedFile(spec.getSelectedFile());
        }
        boolean approved = spec.isSaveDialog()
            ? chooser.showSaveDialog(parent) == JFileChooser.APPROVE_OPTION
            : chooser.showOpenDialog(parent) == JFileChooser.APPROVE_OPTION;
        return approved ? chooser.getSelectedFile() : null;
    }

    @Override
    public boolean requireFile(File file) {
        if (file != null && file.isFile()) {
            return true;
        }
        JOptionPane.showMessageDialog(
            parent,
            "文件不存在: " + (file == null ? "" : file.getPath()),
            "错误", JOptionPane.ERROR_MESSAGE);
        return false;
    }

    @Override
    public boolean requireDirectory(File directory) {
        if (directory != null && directory.isDirectory()) {
            return true;
        }
        JOptionPane.showMessageDialog(
            parent,
            "目录不存在: " + (directory == null ? "" : directory.getPath()),
            "错误", JOptionPane.ERROR_MESSAGE);
        return false;
    }

    @Override
    public void showInfoMessage(String message, String title) {
        JOptionPane.showMessageDialog(parent, message, title, JOptionPane.INFORMATION_MESSAGE);
    }

    @Override
    public File firstExistingFile(File... candidates) {
        return PluginFiles.firstExistingFile(candidates);
    }

    @Override
    public File findFirstYmlFile(File... directories) {
        return PluginFiles.findFirstYmlFile(directories);
    }

    @Override
    public boolean confirmYesNo(String title, String message) {
        return JOptionPane.showConfirmDialog(
            parent, message, title, JOptionPane.YES_NO_OPTION,
            JOptionPane.QUESTION_MESSAGE) == JOptionPane.YES_OPTION;
    }
}
