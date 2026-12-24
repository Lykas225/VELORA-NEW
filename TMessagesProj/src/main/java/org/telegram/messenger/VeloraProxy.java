package org.telegram.messenger;

import android.app.Activity;
import android.content.SharedPreferences;
import android.os.Handler;
import android.os.Looper;

import java.io.IOException;
import java.net.InetAddress;
import java.net.ServerSocket;
import java.security.SecureRandom;

import io.github.valnesfjord.tgwsproxyrs.NativeProxy;
import org.telegram.tgnet.ConnectionsManager;
import org.telegram.utils.proxy.ProxySettings;

/**
 * Runs the bundled tg-ws-proxy-rs core inside VELORA and exposes it as a loopback-only
 * MTProto proxy. The listening port and secret are private to this installation.
 */
public final class VeloraProxy {

    public static final String HOST = "127.0.0.1";
    private static final String PREF_SECRET = "velora_local_proxy_secret";
    private static final String PREF_PORT = "velora_local_proxy_port";

    private static int localPort;

    private VeloraProxy() {
    }

    private static SharedPreferences prefs() {
        return ApplicationLoader.applicationContext.getSharedPreferences("mainconfig", Activity.MODE_PRIVATE);
    }

    /** Returns the persisted secret, creating a random 128-bit value on first use. */
    public static String secret() {
        final SharedPreferences preferences = prefs();
        String value = preferences.getString(PREF_SECRET, null);
        if (value == null || value.length() != 32) {
            final byte[] bytes = new byte[16];
            new SecureRandom().nextBytes(bytes);
            final StringBuilder builder = new StringBuilder(32);
            for (byte b : bytes) {
                builder.append(String.format(java.util.Locale.US, "%02x", b & 0xff));
            }
            value = builder.toString();
            preferences.edit().putString(PREF_SECRET, value).apply();
        }
        return value;
    }

    /** Returns the current local listener port, choosing and persisting a free one when needed. */
    public static synchronized int port() {
        if (localPort > 0) {
            return localPort;
        }
        final SharedPreferences preferences = prefs();
        final int savedPort = preferences.getInt(PREF_PORT, 0);
        if (savedPort >= 1024 && savedPort <= 65535 && isPortAvailable(savedPort)) {
            localPort = savedPort;
        } else {
            localPort = allocatePort();
            preferences.edit().putInt(PREF_PORT, localPort).apply();
        }
        return localPort;
    }

    private static boolean isPortAvailable(int candidate) {
        try (ServerSocket socket = new ServerSocket(candidate, 1, InetAddress.getByName(HOST))) {
            return true;
        } catch (IOException ignored) {
            return false;
        }
    }

    private static int allocatePort() {
        try (ServerSocket socket = new ServerSocket(0, 1, InetAddress.getByName(HOST))) {
            return socket.getLocalPort();
        } catch (IOException e) {
            throw new IllegalStateException("Unable to allocate a local proxy port", e);
        }
    }

    /** Secret in the format expected by Telegram's MTProto client. */
    public static String clientSecret() {
        return "dd" + secret();
    }

    /** Starts the embedded native listener once per process. */
    public static synchronized boolean start() {
        try {
            if (!NativeProxy.load()) {
                return false;
            }
            if (NativeProxy.nativeIsRunning()) {
                if (localPort == 0) {
                    localPort = prefs().getInt(PREF_PORT, 0);
                }
                return localPort > 0;
            }
            // Revalidate the persisted port before every restart; another local app may have taken it.
            localPort = 0;
            final int listenPort = port();
            FileLog.d("VELORA local proxy: starting listener at " + HOST + ":" + listenPort);
            final String error = NativeProxy.nativeStart(
                    "--default-domains --cf-balance --host " + HOST + " --link-ip " + HOST
                            + " --port " + listenPort + " --secret " + secret());
            if (error != null) {
                FileLog.e("VeloraProxy start failed: " + error);
                return false;
            }
            FileLog.d("VELORA local proxy: native start request accepted");
            return true;
        } catch (Throwable e) {
            FileLog.e(e);
            return false;
        }
    }

    /** Called by JNI only after the local listener is bound and ready for Telegram traffic. */
    public static void onNativeListening() {
        new Handler(Looper.getMainLooper()).post(() -> {
            try {
                FileLog.d("VELORA local proxy: listener ready at " + HOST + ":" + port());
                if (!SharedConfig.isProxyEnabled() || SharedConfig.currentProxy == null) {
                    FileLog.e("VELORA local proxy is listening, but no active proxy entry is selected");
                    return;
                }
                final ProxySettings settings = SharedConfig.currentProxy.settings;
                if (HOST.equals(settings.getAddress()) && settings.getPort() == port()) {
                    ConnectionsManager.setProxySettings(true, settings);
                    FileLog.d("VELORA local proxy: Telegram proxy settings applied");
                } else {
                    FileLog.e("VELORA local proxy port does not match the selected proxy entry");
                }
            } catch (Throwable e) {
                FileLog.e(e);
            }
        });
    }
}
