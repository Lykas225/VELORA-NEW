package io.github.valnesfjord.tgwsproxyrs;

import org.telegram.messenger.FileLog;
import org.telegram.messenger.VeloraProxy;

/**
 * JNI boundary for tg-ws-proxy-rs (MIT, https://github.com/valnesfjord/tg-ws-proxy-rs).
 *
 * The package, class name and method names are fixed by the native library
 * (crates/android-jni/src/android.rs): it exports Java_io_github_valnesfjord_tgwsproxyrs_NativeProxy_*
 * and calls the static on* callbacks below from its own Tokio threads.
 */
public final class NativeProxy {

    private static boolean loaded;

    private NativeProxy() {
    }

    public static synchronized boolean load() {
        if (loaded) {
            return true;
        }
        try {
            System.loadLibrary("tg_ws_proxy_jni");
            loaded = true;
        } catch (Throwable e) {
            FileLog.e("tg_ws_proxy_jni is not available: " + e);
        }
        return loaded;
    }

    /** Returns null on success, or an error message. */
    public static native String nativeStart(String args);

    public static native void nativeStop();

    public static native boolean nativeIsRunning();

    public static void onNativeLog(String line) {
        FileLog.d("tgws: " + line);
    }

    public static void onNativeListening(String link) {
        FileLog.d("tgws listening");
        VeloraProxy.onNativeListening();
    }

    public static void onNativeError(String message) {
        FileLog.e("tgws error: " + message);
    }

    public static void onNativeStopped() {
        FileLog.d("tgws stopped");
    }
}
