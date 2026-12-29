package plotgenerator.test;

import java.awt.Dimension;
import java.awt.EventQueue;
import java.awt.GraphicsEnvironment;
import java.awt.Point;
import java.awt.Rectangle;
import java.awt.Robot;
import java.awt.image.BufferedImage;
import java.nio.file.Files;
import java.nio.file.Path;

import javax.imageio.ImageIO;
import javax.swing.UIManager;

import com.formdev.flatlaf.FlatDarkLaf;

import plotgenerator.ui.MainFrame;

/**
 * Captures the production welcome page for visual regression inspection.
 */
public final class WelcomePanelScreenshotDebug {

    private WelcomePanelScreenshotDebug() {
    }

    public static void main(String[] args) throws Exception {
        if (GraphicsEnvironment.isHeadless()) {
            throw new AssertionError(
                "Welcome screenshot requires a graphical environment");
        }

        Path output = args.length == 0
            ? Path.of("build-debug", "welcome-vscode.png")
            : Path.of(args[0]);
        if (output.getParent() != null) {
            Files.createDirectories(output.getParent());
        }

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

        MainFrame[] frameHolder = new MainFrame[1];
        try {
            EventQueue.invokeAndWait(() -> {
                MainFrame frame = new MainFrame();
                frame.setSize(new Dimension(1366, 744));
                frame.setLocation(0, 0);
                frame.setVisible(true);
                frame.toFront();
                frameHolder[0] = frame;
            });

            Robot robot = new Robot();
            robot.waitForIdle();
            Thread.sleep(800);

            Rectangle[] boundsHolder = new Rectangle[1];
            EventQueue.invokeAndWait(() -> {
                Point location =
                    frameHolder[0].getLocationOnScreen();
                Dimension size = frameHolder[0].getSize();
                boundsHolder[0] = new Rectangle(
                    location.x, location.y, size.width, size.height);
            });

            BufferedImage image =
                robot.createScreenCapture(boundsHolder[0]);
            if (!ImageIO.write(image, "png", output.toFile())) {
                throw new AssertionError(
                    "No PNG ImageIO writer is available");
            }

            System.out.println(
                "[PASS] Welcome screenshot: "
                    + output.toAbsolutePath()
                    + " (" + image.getWidth()
                    + "x" + image.getHeight() + ")");
        } finally {
            EventQueue.invokeAndWait(() -> {
                if (frameHolder[0] != null) {
                    frameHolder[0].dispose();
                }
            });
        }
    }
}
