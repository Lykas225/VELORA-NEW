package org.telegram.messenger;

/** Связка с libpikmi_tagall.so (Rust). Вход и выход — JSON. */
public class PikmiTagNative {

    private static boolean loaded;

    public static synchronized boolean load() {
        if (!loaded) {
            try {
                System.loadLibrary("pikmi_tagall");
                loaded = true;
            } catch (Throwable e) {
                FileLog.e(e);
            }
        }
        return loaded;
    }

    public static native String parse(String body);

    public static native String plan(String request);
}
