package org.telegram.messenger.velora;

import android.content.Context;
import android.content.SharedPreferences;

import org.json.JSONObject;
import org.telegram.messenger.ApplicationLoader;
import org.telegram.messenger.FileLog;
import org.telegram.messenger.MessagesController;
import org.telegram.messenger.NotificationCenter;
import org.telegram.messenger.SharedConfig;
import org.telegram.messenger.VeloraProxy;
import org.telegram.messenger.VeloraRoute;
import org.telegram.messenger.VeloraVless;
import org.telegram.tgnet.ConnectionsManager;
import org.telegram.utils.proxy.ProxySettings;
import org.telegram.messenger.voip.Instance;
import org.telegram.messenger.voip.VoIPService;

import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;

/**
 * Optional SOCKS5 transport for private and group call media.
 *
 * Telegram signaling stays on the normal VELORA connection. When enabled, the
 * native call engine receives this loopback SOCKS5 proxy and uses its SOCKS5-aware
 * ICE/TURN path instead of forcing server endpoints to TCP relay.
 */
public final class VeloraCallProxy {
    private static final String PREFS = "mainconfig";
    private static final String PREF_ENABLED = "velora_calls_via_socks";
    private static final String PREF_WORKER_URL = "velora_calls_worker_url";
    private static final String PREF_WORKER_TOKEN = "velora_calls_worker_token";
    private static final String PREF_ENGINE_FINGERPRINT = "velora_engine_config_fingerprint";
    private static final String LOOPBACK = "127.0.0.1";
    private static final int PORT = 10889;

    private VeloraCallProxy() {
    }

    private static SharedPreferences preferences() {
        Context context = ApplicationLoader.applicationContext;
        if (context == null) {
            throw new IllegalStateException("VELORA application context is not ready");
        }
        return context.getSharedPreferences(PREFS, Context.MODE_PRIVATE);
    }

    public static boolean isEnabled() {
        try {
            return preferences().getBoolean(PREF_ENABLED, false);
        } catch (Throwable error) {
            FileLog.e(error);
            return false;
        }
    }

    /** True when either the dedicated call route or an active SOCKS5 message proxy should carry calls. */
    public static boolean isEnabledForCalls() {
        return isEnabled() || getActiveMessagesSocksProxy() != null;
    }

    public static void setEnabled(boolean enabled) {
        try {
            preferences().edit().putBoolean(PREF_ENABLED, enabled).apply();
        } catch (Throwable error) {
            FileLog.e(error);
        }
    }

    public static String workerUrl() {
        try {
            return preferences().getString(PREF_WORKER_URL, "");
        } catch (Throwable error) {
            FileLog.e(error);
            return "";
        }
    }

    public static String describeWorker() {
        String url = workerUrl();
        if (url == null || url.trim().isEmpty()) {
            return "не настроен · прямой TCP";
        }
        try {
            android.net.Uri uri = android.net.Uri.parse(url);
            String host = uri.getHost();
            return host == null ? "Cloudflare Worker WSS" : host;
        } catch (Throwable ignored) {
            return "Cloudflare Worker WSS";
        }
    }

    /** Stores a Worker endpoint and bearer token in private app preferences. */
    public static String setWorker(String url, String token) {
        String endpoint = url == null ? "" : url.trim();
        String credential = token == null ? "" : token.trim();

        if (endpoint.isEmpty() && credential.isEmpty()) {
            try {
                preferences().edit()
                        .remove(PREF_WORKER_URL)
                        .remove(PREF_WORKER_TOKEN)
                        .apply();
                return null;
            } catch (Throwable error) {
                FileLog.e(error);
                return "Не удалось сохранить настройки Worker";
            }
        }

        android.net.Uri uri = android.net.Uri.parse(endpoint);
        if (!"wss".equalsIgnoreCase(uri.getScheme()) || uri.getHost() == null) {
            return "Адрес Worker должен начинаться с wss://";
        }
        if (credential.isEmpty()) {
            return "Укажите токен Cloudflare Worker";
        }

        try {
            preferences().edit()
                    .putString(PREF_WORKER_URL, endpoint)
                    .putString(PREF_WORKER_TOKEN, credential)
                    .apply();
            return null;
        } catch (Throwable error) {
            FileLog.e(error);
            return "Не удалось сохранить настройки Worker";
        }
    }

    /**
     * Starts the loopback SOCKS5 relay. Direct TCP is retained as a fallback if
     * an optional Worker is unavailable, so a failed Worker does not disable calls.
     */
    private static String buildEngineConfig() throws Exception {
        JSONObject config = new JSONObject();
        config.put("listen_host", LOOPBACK);
        config.put("listen_port", PORT);

        String url = workerUrl();
        String token = preferences().getString(PREF_WORKER_TOKEN, "");
        boolean workerConfigured = url != null && !url.trim().isEmpty()
                && token != null && !token.trim().isEmpty();
        // When the user configures a Worker, never silently send call media
        // directly if the Worker rejects a destination or becomes unavailable.
        config.put("allow_direct", !workerConfigured);
        config.put("direct_fallback", false);
        if (workerConfigured) {
            config.put("worker_url", url.trim());
            config.put("worker_token", token.trim());
        }
        return config.toString();
    }

    private static String fingerprint(String value) throws Exception {
        byte[] digest = MessageDigest.getInstance("SHA-256").digest(value.getBytes(StandardCharsets.UTF_8));
        StringBuilder result = new StringBuilder(digest.length * 2);
        for (byte item : digest) {
            result.append(String.format(java.util.Locale.US, "%02x", item & 0xff));
        }
        return result.toString();
    }

    public static String ensureStarted() {
        try {
            String config = buildEngineConfig();
            String expectedFingerprint = fingerprint(config);
            SharedPreferences prefs = preferences();

            if (NativeEngine.isRunning()) {
                String currentFingerprint = prefs.getString(PREF_ENGINE_FINGERPRINT, "");
                if (expectedFingerprint.equals(currentFingerprint)) {
                    return null;
                }
                // Do not restart the relay beneath an active VoIP call. It will be
                // refreshed from onDestroy after the current native call has stopped.
                if (VoIPService.getSharedInstance() != null) {
                    return null;
                }
                NativeEngine.stop();
            }

            String error = NativeEngine.start(config);
            if (error != null && !error.isEmpty()) {
                return error;
            }
            if (!NativeEngine.isRunning()) {
                return "Rust SOCKS5 listener did not enter the running state";
            }
            prefs.edit().putString(PREF_ENGINE_FINGERPRINT, expectedFingerprint).apply();
            return null;
        } catch (Throwable error) {
            FileLog.e(error);
            return error.getMessage() == null ? "Не удалось запустить Rust-прокси" : error.getMessage();
        }
    }

    /**
     * Returns the currently selected Telegram SOCKS5 proxy, including an external
     * local relay such as tg-ws-proxy-rs. The native call engine must use the same
     * endpoint as the message transport rather than assuming our own port 10889.
     */
    private static ProxySettings getActiveMessagesSocksProxy() {
        try {
            SharedConfig.loadProxyList();
            if (!SharedConfig.isProxyEnabled() || SharedConfig.currentProxy == null) {
                return null;
            }
            ProxySettings settings = SharedConfig.currentProxy.settings;
            return settings != null
                    && settings.getType() == ProxySettings.Type.SOCKS5
                    && settings.isValid()
                    ? settings
                    : null;
        } catch (Throwable error) {
            FileLog.e(error);
            return null;
        }
    }

    /** True when an active Telegram SOCKS5 proxy can carry call media. */
    public static boolean isMessagesProxyActive() {
        return getActiveMessagesSocksProxy() != null;
    }

    /** Adds and activates the local SOCKS5 route for Telegram messages and media transfers. */
    public static String enableForMessages() {
        String error = ensureStarted();
        if (error != null) {
            return error;
        }
        try {
            SharedConfig.loadProxyList();
            ProxySettings settings = ProxySettings.builder()
                    .setType(ProxySettings.Type.SOCKS5)
                    .setAddress(LOOPBACK)
                    .setPort(PORT)
                    .setUser("")
                    .setPassword("")
                    .setSecret("")
                    .build();
            if (!settings.isValid()) {
                return "Параметры локального SOCKS5-прокси некорректны";
            }
            SharedConfig.ProxyInfo entry = SharedConfig.addProxy(new SharedConfig.ProxyInfo(settings));
            SharedConfig.currentProxy = entry;
            SharedPreferences.Editor editor = MessagesController.getGlobalMainSettings().edit();
            settings.toSharedPreferences(editor);
            editor.putBoolean("proxy_enabled", true);
            editor.apply();
            ConnectionsManager.setProxySettings(true, settings);
            NotificationCenter.getGlobalInstance().postNotificationName(NotificationCenter.proxySettingsChanged);
            return null;
        } catch (Throwable error2) {
            FileLog.e(error2);
            return error2.getMessage() == null ? "Не удалось активировать Rust SOCKS5 для сообщений" : error2.getMessage();
        }
    }

    public static String messageProxyStatus() {
        return isMessagesProxyActive() ? "активен" : "нажмите, чтобы включить";
    }

    /** Returns null unless the option is enabled and the native SOCKS5 listener is healthy. */
    public static Instance.Proxy createNativeProxy() {
        // Prefer the exact SOCKS5 endpoint currently selected for Telegram messages.
        // This supports both the built-in 10889 listener and external local relays
        // (for example 127.0.0.1:14437) without silently bypassing the selected route.
        ProxySettings activeProxy = getActiveMessagesSocksProxy();
        if (activeProxy != null) {
            FileLog.d("VELORA call proxy: using active Telegram SOCKS5 "
                    + activeProxy.getAddress() + ":" + activeProxy.getPort());
            org.telegram.messenger.VeloraProxy.log("calls: media uses the active SOCKS5 route "
                    + activeProxy.getAddress() + ":" + activeProxy.getPort());
            return new Instance.Proxy(activeProxy.getAddress(), activeProxy.getPort(),
                    activeProxy.getUser(), activeProxy.getPassword());
        }

        // If no message SOCKS5 proxy is active, use the dedicated call relay only
        // when the user explicitly enabled it.
        if (!isEnabled()) {
            return null;
        }
        String error = ensureStarted();
        if (error != null || !NativeEngine.isRunning()) {
            // Do not hand a dead localhost endpoint to tgcalls: that leaves the
            // call stuck in Connecting. The caller fails the call explicitly.
            FileLog.e("VELORA call proxy unavailable: " + (error == null ? "SOCKS5 listener is not running" : error));
            return null;
        }
        return new Instance.Proxy(LOOPBACK, PORT, "", "");
    }

    /**
     * Builds the private-call transport parameters. The SOCKS5 route is a TCP
     * tunnel and cannot be combined with tgcalls' MTProto datagram transport.
     */
    public static String buildVoipCustomParametersJson(String serverCustomParameters, boolean socksProxyAttached) {
        JSONObject parameters = null;
        if (serverCustomParameters != null && !serverCustomParameters.trim().isEmpty()) {
            try {
                parameters = new JSONObject(serverCustomParameters);
            } catch (Throwable error) {
                FileLog.e("VELORA: invalid server VoIP custom parameters", error);
            }
        }
        if (parameters == null) {
            parameters = new JSONObject();
        }
        if (socksProxyAttached) {
            try {
                parameters.put("network_use_mtproto", false);
            } catch (Throwable error) {
                FileLog.e(error);
            }
        }
        return parameters.toString();
    }

    /**
     * Applies updated Worker settings only while no VoIP service is active.
     * An active call is never interrupted by editing its route.
     */
    public static String refreshEngineIfIdle() {
        if (VoIPService.getSharedInstance() != null) {
            return "Настройки сохранены. Новый маршрут включится после завершения звонка и следующего подключения.";
        }
        try {
            if (isEnabled() || isMessagesProxyActive()) {
                return ensureStarted();
            }
            if (NativeEngine.isRunning()) {
                NativeEngine.stop();
            }
            preferences().edit().remove(PREF_ENGINE_FINGERPRINT).apply();
            return null;
        } catch (Throwable error) {
            FileLog.e(error);
            return error.getMessage() == null ? "Не удалось перезапустить Rust-прокси" : error.getMessage();
        }
    }
}
