package plotgenerator;

import java.io.File;
import java.lang.management.ManagementFactory;
import java.util.ArrayList;
import java.util.List;

import javax.swing.SwingUtilities;
import javax.swing.UIManager;

import com.formdev.flatlaf.FlatDarkLaf;

import plotgenerator.plugin.ConversionModeRegistry;
import plotgenerator.plugin.PluginDirectory;
import plotgenerator.ui.MainFrame;

public class Main {

    private static final String SAFE_JVM_PROPERTY =
        "plotgenerator.safeJvm";
    private static final String JVM_LAUNCH_PROBE =
        "--jvm-launch-probe";

    public static void main(String[] args) {
        if (relaunchWithSafeJvmIfNeeded(args)) {
            return;
        }
        if (containsArgument(args, JVM_LAUNCH_PROBE)) {
            printJvmLaunchProbe();
            return;
        }

        try {
            FlatDarkLaf.setup();
            
            UIManager.put("TextComponent.arc", 5);
            UIManager.put("Button.arc", 5);
            UIManager.put("Component.arc", 5);
            UIManager.put("ProgressBar.arc", 5);
            UIManager.put("CheckBox.arc", 5);
            
            UIManager.put("SplitPane.dividerSize", 6);
            UIManager.put("SplitPaneDivider.gripDotCount", 3);
            
            UIManager.put("TitlePane.showIcon", true);
            UIManager.put("TitlePane.unifiedBackground", true);
            
            UIManager.put("MenuItem.selectionType", "underline");
            
            UIManager.put("Tree.showCellFocusIndicator", true);
            
            UIManager.put("ScrollPane.smoothScrolling", true);
            
            UIManager.put("Table.showHorizontalLines", true);
            UIManager.put("Table.showVerticalLines", true);
            UIManager.put("Table.intercellSpacing", new java.awt.Dimension(1, 1));
            
        } catch (Exception e) {
            try {
                UIManager.setLookAndFeel(UIManager.getSystemLookAndFeelClassName());
            } catch (Exception ex) {
                ex.printStackTrace();
            }
        }

        // 启动期完成插件发现：建出 plugins/ 目录、把外部模式注册进注册表。
        // 提前在这里做（而非首次打开菜单时）是为了让失败诊断尽早可见。
        initializePlugins();

        SwingUtilities.invokeLater(() -> {
            MainFrame frame = new MainFrame();
            frame.setVisible(true);

            // javaw 启动没有控制台，插件加载失败只能通过对话框告知用户
            showPluginFailuresIfNeeded(frame);
        });
    }

    private static void initializePlugins() {
        try {
            File pluginRoot = PluginDirectory.ensurePluginRoot();
            if (pluginRoot != null) {
                System.out.println("[plugin] 插件目录: "
                    + pluginRoot.getAbsolutePath());
            }
        } catch (Throwable t) {
            System.err.println("[plugin] 无法创建插件目录: " + t.getMessage());
        }
        try {
            ConversionModeRegistry.getInstance().getModes();
        } catch (Throwable t) {
            System.err.println("[plugin] 插件注册失败: " + t);
        }
    }

    private static void showPluginFailuresIfNeeded(MainFrame frame) {
        try {
            java.util.List<String> failures =
                ConversionModeRegistry.getInstance().getPluginFailures();
            if (failures.isEmpty()) {
                return;
            }
            StringBuilder message = new StringBuilder(
                "以下外部插件加载失败（已跳过，不影响内置功能）：\n\n");
            for (String failure : failures) {
                message.append("• ").append(failure).append('\n');
            }
            javax.swing.JOptionPane.showMessageDialog(
                frame,
                message.toString(),
                "插件加载警告",
                javax.swing.JOptionPane.WARNING_MESSAGE);
        } catch (Throwable t) {
            System.err.println("[plugin] 无法显示插件失败提示: " + t.getMessage());
        }
    }

    private static boolean relaunchWithSafeJvmIfNeeded(String[] args) {
        if (Boolean.getBoolean(SAFE_JVM_PROPERTY)
                || hasSerialGcArgument()) {
            return false;
        }

        try {
            File jarFile = new File(
                Main.class.getProtectionDomain()
                    .getCodeSource().getLocation().toURI());
            if (!jarFile.isFile()
                    || !jarFile.getName().toLowerCase().endsWith(".jar")) {
                return false;
            }

            String javaCommand = ProcessHandle.current().info()
                .command()
                .orElseGet(Main::defaultJavaCommand);
            List<String> command = new ArrayList<>();
            command.add(javaCommand);
            command.add("-Xms64m");
            command.add("-Xmx1400m");
            command.add("-XX:+UseSerialGC");
            command.add("-D" + SAFE_JVM_PROPERTY + "=true");
            command.add("-jar");
            command.add(jarFile.getAbsolutePath());
            for (String argument : args) {
                command.add(argument);
            }

            ProcessBuilder builder = new ProcessBuilder(command);
            File workingDirectory = jarFile.getParentFile();
            if (workingDirectory != null) {
                builder.directory(workingDirectory);
            }
            builder.inheritIO();
            builder.start();
            return true;
        } catch (Exception ex) {
            System.err.println(
                "[JVM] Unable to relaunch with bounded SerialGC; "
                    + "continuing in the current JVM: "
                    + ex.getMessage());
            return false;
        }
    }

    private static boolean hasSerialGcArgument() {
        for (String argument : ManagementFactory
                .getRuntimeMXBean().getInputArguments()) {
            if ("-XX:+UseSerialGC".equalsIgnoreCase(argument)) {
                return true;
            }
        }
        return false;
    }

    private static String defaultJavaCommand() {
        String executable =
            System.getProperty("os.name", "").toLowerCase()
                .contains("win")
                    ? "javaw.exe"
                    : "java";
        return new File(
            new File(System.getProperty("java.home"), "bin"),
            executable).getAbsolutePath();
    }

    private static boolean containsArgument(
            String[] args, String expected) {
        for (String argument : args) {
            if (expected.equals(argument)) {
                return true;
            }
        }
        return false;
    }

    private static void printJvmLaunchProbe() {
        long maxMemoryMiB =
            Runtime.getRuntime().maxMemory() / (1024L * 1024L);
        System.out.println(
            "[PASS] JAR JVM launcher: safeProperty="
                + Boolean.getBoolean(SAFE_JVM_PROPERTY)
                + ", serialGC=" + hasSerialGcArgument()
                + ", maxMemoryMiB=" + maxMemoryMiB);
    }
}
