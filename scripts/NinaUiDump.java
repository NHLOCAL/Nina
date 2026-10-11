import android.app.UiAutomation;
import android.graphics.Point;
import android.view.Display;
import android.view.accessibility.AccessibilityNodeInfo;
import java.io.File;
import java.lang.reflect.Method;

/** QA-only counterpart to Android 30 DumpCommand, using physical display bounds.
 * The stock dumper/schema is retained; only getSize is replaced by getRealSize.
 * See platform/prebuilts/fullsdk/sources/android-30/com/android/commands/uiautomator/DumpCommand.java.
 */
public final class NinaUiDump {
    public static void main(String[] args) throws Exception {
        if (args.length != 1) throw new IllegalArgumentException("Expected one destination XML path");
        File destination = new File(args[0]);
        Class<?> wrapperType = Class.forName("com.android.uiautomator.core.UiAutomationShellWrapper");
        Object wrapper = wrapperType.getConstructor().newInstance();
        Method disconnect = wrapperType.getMethod("disconnect");
        wrapperType.getMethod("connect").invoke(wrapper);
        AccessibilityNodeInfo root = null;
        try {
            wrapperType.getMethod("setCompressedLayoutHierarchy", boolean.class).invoke(wrapper, false);
            UiAutomation automation = (UiAutomation) wrapperType.getMethod("getUiAutomation").invoke(wrapper);
            automation.waitForIdle(1000, 10000);
            root = automation.getRootInActiveWindow();
            if (root == null) {
                System.err.println("ERROR: null root node returned by UiTestAutomationBridge.");
                return;
            }
            Class<?> managerType = Class.forName("android.hardware.display.DisplayManagerGlobal");
            Object manager = managerType.getMethod("getInstance").invoke(null);
            Display display = (Display) managerType.getMethod("getRealDisplay", int.class)
                .invoke(manager, Display.DEFAULT_DISPLAY);
            if (display == null) throw new IllegalStateException("Default display unavailable");
            Point size = new Point();
            display.getRealSize(size);
            if (size.x <= 0 || size.y <= 0) throw new IllegalStateException("Invalid real display size");
            Class.forName("com.android.uiautomator.core.AccessibilityNodeInfoDumper")
                .getMethod("dumpWindowToFile", AccessibilityNodeInfo.class, File.class,
                    int.class, int.class, int.class)
                .invoke(null, root, destination, display.getRotation(), size.x, size.y);
            if (!destination.isFile() || destination.length() == 0) {
                throw new IllegalStateException("UI dump did not write a nonempty XML file");
            }
            System.out.println("UI hierchary dumped to: " + destination.getAbsolutePath());
        } finally {
            if (root != null) root.recycle();
            disconnect.invoke(wrapper);
        }
    }
}
