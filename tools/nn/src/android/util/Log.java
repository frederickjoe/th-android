package android.util;

/**
 * 纯 JVM 训练/评测工具用的最小 android.util.Log 桩：
 * 端上引擎类（GameEngine）只调用 Log.d 打调试日志，训练工具无需 Android 运行时。
 */
public final class Log {
    private Log() {}
    public static int d(String tag, String msg) { return 0; }
    public static int d(String tag, String msg, Throwable tr) { return 0; }
    public static int i(String tag, String msg) { return 0; }
    public static int i(String tag, String msg, Throwable tr) { return 0; }
    public static int w(String tag, String msg) { return 0; }
    public static int w(String tag, String msg, Throwable tr) { return 0; }
    public static int e(String tag, String msg) { return 0; }
    public static int e(String tag, String msg, Throwable tr) { return 0; }
    public static int v(String tag, String msg) { return 0; }
    public static int v(String tag, String msg, Throwable tr) { return 0; }
}
