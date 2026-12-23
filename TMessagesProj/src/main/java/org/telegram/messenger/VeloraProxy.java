package org.telegram.messenger;

import android.app.Activity;
import android.content.SharedPreferences;

import java.security.SecureRandom;

import io.github.valnesfjord.tgwsproxyrs.NativeProxy;

/**
 * Runs the bundled tg-ws-proxy-rs core inside the app and exposes it as a local MTProto proxy
 * (127.0.0.1:PORT). The secret is generated once per install; nothing leaves the device except
 * the WebSocket/Cloudflare traffic the core itself opens to Telegram.
 */
public class VeloraProxy {

    public static final String HOST = "127.0.0.1";
    public static final int PORT = 14437; // not 1443, so it never clashes with a standalone tg-ws-proxy
    private static final String PREF_SECRET = "velora_local_proxy_secret";

    private static boolean started;

    private static SharedPreferences prefs() {
        return ApplicationLoader.applicationContext.getSharedPreferences("mainconfig", Activity.MODE_PRIVATE);
    }

    /** 32 hex chars, created on first use. */
    public static String secret() {
        final SharedPreferences preferences = prefs();
        String secret = preferences.getString(PREF_SECRET, null);
        if (secret == null || secret.length() != 32) {
            final byte[] bytes = new byte[16];
            new SecureRandom().nextBytes(bytes);
            final StringBuilder sb = new StringBuilder();
            for (byte b : bytes) {
                sb.append(String.format("%02x", b));
            }
            secret = sb.toString();
            preferences.edit().putString(PREF_SECRET, secret).apply();
        }
        return secret;
    }

    /** Secret as it must appear in the client-side proxy settings. */
    public static String clientSecret() {
        return "dd" + secret();
    }

    /** Starts the native proxy once per process. Returns true when it is listening or already running. */
    public static synchronized boolean start() {
        if (started) {
            return true;
        }
        try {
            if (!NativeProxy.load()) {
                return false;
            }
            if (NativeProxy.nativeIsRunning()) {
                started = true;
                return true;
            }
            final String error = NativeProxy.nativeStart(
                    "--default-domains --cf-balance --quiet --host " + HOST + " --link-ip " + HOST
                            + " --port " + PORT + " --secret " + secret());
            if (error != null) {
                FileLog.e("VeloraProxy start failed: " + error);
                return false;
            }
            started = true;
            return true;
        } catch (Throwable e) {
            FileLog.e(e);
            return false;
        }
    }
}
