package org.telegram.messenger.velora;

/**
 * JNI lifecycle bridge for VELORA's independently built Rust networking engine.
 * The current engine exposes a loopback SOCKS5 endpoint; it does not replace the
 * production Telegram proxy until the MTProto transport has passed its own tests.
 */
public final class NativeEngine {
    private static boolean loaded;

    private NativeEngine() {
    }

    public static synchronized boolean load() {
        if (loaded) {
            return true;
        }
        try {
            System.loadLibrary("velora_engine");
            loaded = true;
        } catch (Throwable ignored) {
            loaded = false;
        }
        return loaded;
    }

    /** Returns an empty string on success, otherwise a diagnostic message. */
    public static synchronized String start(String configJson) {
        if (!load()) {
            return "libvelora_engine is not available for this device ABI";
        }
        return nativeStart(configJson == null ? "{}" : configJson);
    }

    public static synchronized void stop() {
        if (loaded) {
            nativeStop();
        }
    }

    public static synchronized boolean isRunning() {
        return loaded && nativeIsRunning();
    }

    private static native String nativeStart(String configJson);
    private static native void nativeStop();
    private static native boolean nativeIsRunning();
}
