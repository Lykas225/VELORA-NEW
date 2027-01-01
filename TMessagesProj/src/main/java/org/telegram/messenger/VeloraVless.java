package org.telegram.messenger;

import android.app.Activity;
import android.content.Context;
import android.content.SharedPreferences;
import android.net.Uri;
import android.util.Base64;

import org.json.JSONArray;
import org.json.JSONObject;
import org.telegram.tgnet.ConnectionsManager;

import java.io.File;
import java.net.HttpURLConnection;
import java.net.URL;
import java.io.InputStream;
import java.net.Inet4Address;
import java.net.InetAddress;
import java.net.ServerSocket;
import java.security.SecureRandom;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

import libv2ray.CoreCallbackHandler;
import libv2ray.CoreController;
import libv2ray.Libv2ray;

/**
 * Embedded VLESS client (Xray core, libv2ray). It runs only inside this app and exposes a local
 * SOCKS5 endpoint (127.0.0.1:PORT, TCP + UDP) that Telegram uses as an ordinary proxy entry.
 * The user's server link is imported at runtime (paste or QR) and stored only on the device.
 */
public class VeloraVless {

    public static final String HOST = "127.0.0.1";
    private static final int DEFAULT_PORT = 14438;
    private static final String PREF_LINK = "velora_vless_link";
    private static final String PREF_PORT = "velora_vless_port";
    private static final String PREF_IP = "velora_vless_ip";
    private static final String PREF_XUDP_KEY = "velora_xudp_key";

    private static CoreController controller;
    private static int activePort;
    // Raw config currently owned by the live controller; prevents duplicate autoStart/watchdog restarts.
    private static String activeLink;
    private static boolean envReady;

    public interface Callback {
        void onFinished(boolean success, String message);
    }

    /** Parsed server description, enough for VLESS over tcp / ws / grpc with none / tls / reality. */
    static final class Server {
        String host;
        int port = 443;
        String uuid;
        String flow = "";
        String network = "tcp";
        String security = "none";
        String sni = "";
        String fingerprint = "chrome";
        String publicKey = "";
        String shortId = "";
        String spiderX = "";
        String path = "";
        String hostHeader = "";
        String serviceName = "";
        String label = "";
    }

    private static final CoreCallbackHandler HANDLER = new CoreCallbackHandler() {
        @Override
        public long startup() {
            VeloraProxy.log("vless: core startup");
            return 0;
        }

        @Override
        public long shutdown() {
            VeloraProxy.log("vless: core shutdown");
            return 0;
        }

        @Override
        public long onEmitStatus(long code, String message) {
            VeloraProxy.log("vless: status " + code + " " + message);
            return 0;
        }
    };

    private static SharedPreferences prefs() {
        return ApplicationLoader.applicationContext.getSharedPreferences("mainconfig", Activity.MODE_PRIVATE);
    }

    public static boolean isConfigured() {
        return prefs().getString(PREF_LINK, null) != null;
    }

    public static synchronized int port() {
        return activePort;
    }

    /** Short, non-secret description for the UI. */
    public static String describe() {
        try {
            final String raw = prefs().getString(PREF_LINK, null);
            if (raw == null) {
                return "не настроен";
            }
            final Server s = parse(raw);
            return s.security + " · " + s.network + (port() > 0 ? " · работает" : " · остановлен");
        } catch (Throwable e) {
            return "сохранён";
        }
    }

    // ------------------------------------------------------------------ parsing

    private static final Pattern VLESS = Pattern.compile("vless://\\S+");

    static Server parse(String raw) {
        if (raw == null) {
            throw new IllegalArgumentException("Пусто");
        }
        final String text = raw.trim();
        final Matcher m = VLESS.matcher(text);
        if (m.find()) {
            return parseLink(m.group());
        }
        if (text.startsWith("{")) {
            return parseSingBox(text);
        }
        throw new IllegalArgumentException("Нужна ссылка vless:// или JSON с VLESS-сервером");
    }

    private static String q(Uri uri, String name) {
        final String v = uri.getQueryParameter(name);
        return v == null ? "" : v;
    }

    private static Server parseLink(String link) {
        final Uri uri = Uri.parse(link);
        final Server s = new Server();
        s.uuid = uri.getUserInfo();
        s.host = uri.getHost();
        s.port = uri.getPort() > 0 ? uri.getPort() : 443;
        s.label = uri.getFragment() == null ? "" : Uri.decode(uri.getFragment());
        if (s.uuid == null || s.uuid.isEmpty() || s.host == null || s.host.isEmpty()) {
            throw new IllegalArgumentException("В ссылке нет адреса сервера или идентификатора");
        }
        final String type = q(uri, "type");
        s.network = type.isEmpty() ? "tcp" : type;
        final String security = q(uri, "security");
        s.security = security.isEmpty() ? "none" : security;
        s.flow = q(uri, "flow");
        s.sni = q(uri, "sni");
        final String fp = q(uri, "fp");
        s.fingerprint = fp.isEmpty() ? "chrome" : fp;
        s.publicKey = q(uri, "pbk");
        s.shortId = q(uri, "sid");
        s.spiderX = q(uri, "spx");
        s.path = q(uri, "path");
        s.hostHeader = q(uri, "host");
        s.serviceName = q(uri, "serviceName");
        validate(s);
        return s;
    }

    private static Server parseSingBox(String json) {
        try {
            final JSONObject root = new JSONObject(json);
            JSONObject outbound = null;
            final JSONArray outbounds = root.optJSONArray("outbounds");
            if (outbounds != null) {
                for (int i = 0; i < outbounds.length(); i++) {
                    final JSONObject o = outbounds.getJSONObject(i);
                    if ("vless".equals(o.optString("type"))) {
                        outbound = o;
                        break;
                    }
                }
            } else if ("vless".equals(root.optString("type"))) {
                outbound = root;
            }
            if (outbound == null) {
                throw new IllegalArgumentException("В JSON не найден VLESS-сервер");
            }
            final Server s = new Server();
            s.host = outbound.optString("server");
            s.port = outbound.optInt("server_port", 443);
            s.uuid = outbound.optString("uuid");
            s.flow = outbound.optString("flow");
            s.label = outbound.optString("tag");
            final JSONObject tls = outbound.optJSONObject("tls");
            if (tls != null && tls.optBoolean("enabled", false)) {
                s.security = "tls";
                s.sni = tls.optString("server_name");
                final JSONObject utls = tls.optJSONObject("utls");
                if (utls != null && utls.optBoolean("enabled", true)) {
                    final String fp = utls.optString("fingerprint");
                    if (!fp.isEmpty()) {
                        s.fingerprint = fp;
                    }
                }
                final JSONObject reality = tls.optJSONObject("reality");
                if (reality != null && reality.optBoolean("enabled", false)) {
                    s.security = "reality";
                    s.publicKey = reality.optString("public_key");
                    s.shortId = reality.optString("short_id");
                }
            }
            final JSONObject transport = outbound.optJSONObject("transport");
            if (transport != null) {
                final String type = transport.optString("type");
                if ("ws".equals(type)) {
                    s.network = "ws";
                    s.path = transport.optString("path");
                    final JSONObject headers = transport.optJSONObject("headers");
                    if (headers != null) {
                        s.hostHeader = headers.optString("Host");
                    }
                } else if ("grpc".equals(type)) {
                    s.network = "grpc";
                    s.serviceName = transport.optString("service_name");
                }
            }
            validate(s);
            return s;
        } catch (IllegalArgumentException e) {
            throw e;
        } catch (Throwable e) {
            throw new IllegalArgumentException("Не удалось разобрать JSON");
        }
    }

    private static void validate(Server s) {
        if (s.host == null || s.host.isEmpty() || s.uuid == null || s.uuid.isEmpty()) {
            throw new IllegalArgumentException("В конфигурации нет адреса сервера или идентификатора");
        }
        if (!(s.network.equals("tcp") || s.network.equals("ws") || s.network.equals("grpc"))) {
            throw new IllegalArgumentException("Транспорт " + s.network + " пока не поддерживается (нужен tcp, ws или grpc)");
        }
        if (!(s.security.equals("none") || s.security.equals("tls") || s.security.equals("reality"))) {
            throw new IllegalArgumentException("Защита " + s.security + " не поддерживается");
        }
        if (s.security.equals("reality") && (s.publicKey.isEmpty() || s.sni.isEmpty())) {
            throw new IllegalArgumentException("Для Reality нужны sni и публичный ключ (pbk)");
        }
    }

    // ------------------------------------------------------------------ xray config

    static String buildConfig(Server s, String address, int localPort) throws Exception {
        // Xray 26.x: VLESS outbound uses a flat "settings" object (the nested "vnext" form was removed).
        final JSONObject vlessSettings = new JSONObject()
                .put("address", address)
                .put("port", s.port)
                .put("id", s.uuid)
                .put("encryption", "none")
                .put("level", 0);
        if (!s.flow.isEmpty()) {
            vlessSettings.put("flow", s.flow);
        }

        final JSONObject stream = new JSONObject().put("network", s.network).put("security", s.security);
        final String serverName = s.sni.isEmpty() ? s.host : s.sni;
        if (s.security.equals("reality")) {
            stream.put("realitySettings", new JSONObject()
                    .put("serverName", serverName)
                    .put("fingerprint", s.fingerprint)
                    .put("publicKey", s.publicKey)
                    .put("shortId", s.shortId)
                    .put("spiderX", s.spiderX));
        } else if (s.security.equals("tls")) {
            stream.put("tlsSettings", new JSONObject()
                    .put("serverName", serverName)
                    .put("fingerprint", s.fingerprint));
        }
        if (s.network.equals("ws")) {
            final JSONObject ws = new JSONObject().put("path", s.path.isEmpty() ? "/" : s.path);
            if (!s.hostHeader.isEmpty()) {
                ws.put("headers", new JSONObject().put("Host", s.hostHeader));
            }
            stream.put("wsSettings", ws);
        } else if (s.network.equals("grpc")) {
            stream.put("grpcSettings", new JSONObject().put("serviceName", s.serviceName));
        }

        final JSONObject inbound = new JSONObject()
                .put("tag", "socks-in")
                .put("listen", HOST)
                .put("port", localPort)
                .put("protocol", "socks")
                .put("settings", new JSONObject().put("auth", "noauth").put("udp", true).put("ip", HOST));

        final JSONObject proxy = new JSONObject()
                .put("tag", "proxy")
                .put("protocol", "vless")
                .put("settings", vlessSettings)
                .put("streamSettings", stream);
        final JSONObject direct = new JSONObject().put("tag", "direct").put("protocol", "freedom");

        return new JSONObject()
                .put("log", new JSONObject().put("loglevel", "warning").put("access", "none").put("error", xrayLogPath()))
                .put("inbounds", new JSONArray().put(inbound))
                .put("outbounds", new JSONArray().put(proxy).put(direct))
                .toString();
    }

    public static synchronized boolean isRunning() {
        try {
            return controller != null && controller.getIsRunning();
        } catch (Throwable e) {
            return false;
        }
    }

    /** Round-trip time through the tunnel in ms, or -1. Blocking (up to ~12 s): call off the UI thread. */
    public static long measureDelay() {
        final CoreController c;
        synchronized (VeloraVless.class) {
            c = controller;
        }
        try {
            if (c == null || !c.getIsRunning()) {
                return -1;
            }
            return c.measureDelay("https://www.gstatic.com/generate_204");
        } catch (Throwable e) {
            VeloraProxy.log("vless: measureDelay failed: " + e);
            return -1;
        }
    }

    private static final Runnable WATCHDOG = new Runnable() {
        @Override
        public void run() {
            try {
                if (!isConfigured()) {
                    return;
                }
                if (!isRunning()) {
                    VeloraProxy.log("vless: watchdog sees a stopped tunnel, restarting");
                    final int oldPort = prefs().getInt(PREF_PORT, 0);
                    new Thread(() -> {
                        if (start()) {
                            final int port = port();
                            AndroidUtilities.runOnUIThread(() -> SharedConfig.syncVlessProxy(oldPort, port, false));
                        }
                    }, "velora-vless-restart").start();
                }
            } catch (Throwable e) {
                VeloraProxy.log("vless: watchdog error: " + e);
            } finally {
                AndroidUtilities.runOnUIThread(this, 30000);
            }
        }
    };

    private static void armWatchdog() {
        AndroidUtilities.cancelRunOnUIThread(WATCHDOG);
        AndroidUtilities.runOnUIThread(WATCHDOG, 30000);
    }

    // ------------------------------------------------------------------ lifecycle

    private static boolean isPortFree(int port) {
        try (ServerSocket socket = new ServerSocket(port, 1, InetAddress.getByName(HOST))) {
            return true;
        } catch (Throwable e) {
            return false;
        }
    }

    private static int choosePort() throws Exception {
        final int saved = prefs().getInt(PREF_PORT, 0);
        if (saved > 0 && isPortFree(saved)) {
            return saved;
        }
        if (isPortFree(DEFAULT_PORT)) {
            return DEFAULT_PORT;
        }
        try (ServerSocket socket = new ServerSocket(0, 1, InetAddress.getByName(HOST))) {
            return socket.getLocalPort();
        }
    }

    private static final Pattern IPV4 = Pattern.compile("^\\d{1,3}(\\.\\d{1,3}){3}$");

    private static String maskIp(String ip) {
        if (ip == null) {
            return "нет";
        }
        final String[] parts = ip.split("\\.");
        return parts.length == 4 ? parts[0] + "." + parts[1] + ".*.*" : ip;
    }

    /** DNS-over-HTTPS by IP address: immune to the provider rewriting plain DNS answers. */
    private static String dohLookup(String host) {
        final String[] endpoints = {
                "https://1.1.1.1/dns-query?name=" + host + "&type=A",
                "https://8.8.8.8/resolve?name=" + host + "&type=A"
        };
        for (String url : endpoints) {
            try {
                final HttpURLConnection connection = (HttpURLConnection) new URL(url).openConnection();
                connection.setConnectTimeout(4000);
                connection.setReadTimeout(4000);
                connection.setRequestProperty("Accept", "application/dns-json");
                if (connection.getResponseCode() != 200) {
                    continue;
                }
                final StringBuilder sb = new StringBuilder();
                try (InputStream in = connection.getInputStream()) {
                    final byte[] buffer = new byte[4096];
                    int n;
                    while ((n = in.read(buffer)) > 0 && sb.length() < 100_000) {
                        sb.append(new String(buffer, 0, n, "UTF-8"));
                    }
                }
                final JSONArray answers = new JSONObject(sb.toString()).optJSONArray("Answer");
                if (answers != null) {
                    for (int k = 0; k < answers.length(); k++) {
                        final JSONObject answer = answers.getJSONObject(k);
                        if (answer.optInt("type") == 1 && IPV4.matcher(answer.optString("data")).matches()) {
                            return answer.getString("data");
                        }
                    }
                }
            } catch (Throwable ignored) {
            }
        }
        return null;
    }

    private static String systemLookup(String host) {
        try {
            for (InetAddress a : InetAddress.getAllByName(host)) {
                if (a instanceof Inet4Address) {
                    return a.getHostAddress();
                }
            }
        } catch (Throwable ignored) {
        }
        return null;
    }

    private static String resolve(String host) {
        // The Go resolver inside the core has no system DNS on Android, so give it an IP.
        if (IPV4.matcher(host).matches()) {
            return host;
        }
        final String doh = dohLookup(host);
        final String system = systemLookup(host);
        if (doh != null && system != null && !doh.equals(system)) {
            VeloraProxy.log("vless: system DNS answered " + maskIp(system) + " but DoH answered " + maskIp(doh) + ", using DoH");
        }
        final String ip = doh != null ? doh : system;
        if (ip != null) {
            prefs().edit().putString(PREF_IP, ip).apply();
            return ip;
        }
        VeloraProxy.log("vless: no DNS answer for the server, using the cached address");
        final String cached = prefs().getString(PREF_IP, null);
        return cached != null && !cached.isEmpty() ? cached : host;
    }

    /** One line for the self test: do the system DNS and DoH agree about the server address? */
    public static String dnsReport() {
        try {
            final String raw = prefs().getString(PREF_LINK, null);
            if (raw == null) {
                return "нет сервера";
            }
            final String host = parse(raw).host;
            if (IPV4.matcher(host).matches()) {
                return "адрес сервера задан числом";
            }
            final String doh = dohLookup(host);
            final String system = systemLookup(host);
            final String verdict = doh == null || system == null ? "" : doh.equals(system) ? " — совпадают" : " — РАЗНЫЕ: провайдер подменяет DNS";
            return "система " + maskIp(system) + ", DoH " + maskIp(doh) + verdict;
        } catch (Throwable e) {
            return "не удалось проверить";
        }
    }

    private static void initEnv() {
        if (envReady) {
            return;
        }
        final SharedPreferences preferences = prefs();
        String key = preferences.getString(PREF_XUDP_KEY, null);
        if (key == null) {
            final byte[] bytes = new byte[32];
            new SecureRandom().nextBytes(bytes);
            key = Base64.encodeToString(bytes, Base64.URL_SAFE | Base64.NO_PADDING | Base64.NO_WRAP);
            preferences.edit().putString(PREF_XUDP_KEY, key).apply();
        }
        final Context context = ApplicationLoader.applicationContext;
        final File dir = new File(context.getFilesDir(), "xray");
        dir.mkdirs();
        Libv2ray.initCoreEnv(dir.getAbsolutePath(), key);
        envReady = true;
    }

    /** Starts (or restarts) the tunnel from the stored link. Blocking: call from a background thread. */
    public static synchronized boolean start() {
        try {
            final String raw = prefs().getString(PREF_LINK, null);
            if (raw == null) {
                return false;
            }
            // autoStart(), watchdog and manual import can overlap. Keep a healthy controller
            // when it already owns this exact config instead of tearing down active traffic.
            if (controller != null && activePort > 0 && raw.equals(activeLink)) {
                try {
                    if (controller.getIsRunning()) {
                        VeloraProxy.log("vless: start skipped, same config is already running on " + HOST + ":" + activePort);
                        return true;
                    }
                } catch (Throwable ignored) {
                    // A controller that cannot report its state is treated as unhealthy below.
                }
            }
            stopInternal();
            final Server server = parse(raw);
            final int port = choosePort();
            final String address = resolve(server.host);
            final String config = buildConfig(server, address, port);
            initEnv();
            controller = Libv2ray.newCoreController(HANDLER);
            controller.startLoop(config, 0); // 0: no TUN, we expose a local SOCKS5 only
            activePort = port;
            activeLink = raw;
            prefs().edit().putInt(PREF_PORT, port).apply();
            VeloraProxy.log("vless: tunnel up on " + HOST + ":" + port + " (" + server.security + "/" + server.network + ")");
            AndroidUtilities.runOnUIThread(VeloraVless::armWatchdog);
            return true;
        } catch (Throwable e) {
            VeloraProxy.log("vless: start FAILED: " + e);
            controller = null;
            activePort = 0;
            activeLink = null;
            return false;
        }
    }

    private static void stopInternal() {
        try {
            if (controller != null) {
                controller.stopLoop();
            }
        } catch (Throwable e) {
            VeloraProxy.log("vless: stop failed: " + e);
        }
        controller = null;
        activePort = 0;
        activeLink = null;
    }

    private static volatile boolean autoStarting;

    /** After the tunnel is up, make Telegram drop its failed attempts and connect through it right away. */
    static void reconnectAll() {
        AndroidUtilities.runOnUIThread(() -> {
            try {
                final SharedConfig.ProxyInfo current = SharedConfig.currentProxy;
                if (current != null && SharedConfig.isProxyEnabled() && "VLESS".equals(VeloraRoute.routeKind())) {
                    ConnectionsManager.setProxySettings(true, current.settings);
                }
                for (int a = 0; a < UserConfig.MAX_ACCOUNT_COUNT; a++) {
                    if (UserConfig.getInstance(a).isClientActivated()) {
                        ConnectionsManager.getInstance(a).checkConnection();
                    }
                }
            } catch (Throwable e) {
                VeloraProxy.log("vless: reconnect failed: " + e);
            }
        }, 400);
    }

    private static String xrayLogPath() {
        try {
            final File dir = new File(ApplicationLoader.applicationContext.getFilesDir(), "xray");
            dir.mkdirs();
            final File log = new File(dir, "error.log");
            if (log.length() > 100 * 1024) {
                log.delete();
            }
            return log.getAbsolutePath();
        } catch (Throwable e) {
            return "none";
        }
    }

    /** Called early at app start: brings the tunnel up in the background if a link is stored. */
    public static void autoStart() {
        try {
            if (!isConfigured()) {
                return;
            }
            synchronized (VeloraVless.class) {
                // ConnectionsManager.init runs once per account: start the tunnel only once
                if (autoStarting || controller != null) {
                    return;
                }
                autoStarting = true;
            }
            final int savedPort = prefs().getInt(PREF_PORT, 0);
            if (savedPort > 0) {
                // Keep the proxy entry pointing at the last known port right away.
                SharedConfig.syncVlessProxy(savedPort, savedPort, false);
            }
            new Thread(() -> {
                try {
                    final boolean ok = start();
                    if (ok) {
                        final int port = port();
                        AndroidUtilities.runOnUIThread(() -> SharedConfig.syncVlessProxy(savedPort, port, false));
                        reconnectAll();
                    }
                } finally {
                    autoStarting = false;
                }
            }, "velora-vless-start").start();
        } catch (Throwable e) {
            VeloraProxy.log("vless: autoStart failed: " + e);
        }
    }

    /** Validates and stores a link/JSON, starts the tunnel and selects its proxy entry. */
    public static String importConfig(String raw, Callback callback) {
        final Server server;
        try {
            server = parse(raw);
        } catch (IllegalArgumentException e) {
            return e.getMessage();
        } catch (Throwable e) {
            return "Не удалось разобрать конфигурацию";
        }
        final int oldPort = prefs().getInt(PREF_PORT, 0);
        prefs().edit().putString(PREF_LINK, raw.trim()).putString(PREF_IP, "").apply();
        new Thread(() -> {
            final boolean ok = start();
            AndroidUtilities.runOnUIThread(() -> {
                if (ok) {
                    final SharedConfig.ProxyInfo info = SharedConfig.syncVlessProxy(oldPort, port(), true);
                    if (info != null) {
                        ConnectionsManager.setProxySettings(true, info.settings);
                    }
                }
                if (callback != null) {
                    callback.onFinished(ok, ok ? "Туннель запущен: " + describe() : "Не удалось запустить туннель, подробности в журнале");
                }
            });
        }, "velora-vless-import").start();
        return null;
    }

    /** Stops the tunnel and forgets the stored link. */
    public static void remove() {
        final int port = prefs().getInt(PREF_PORT, 0);
        synchronized (VeloraVless.class) {
            stopInternal();
        }
        prefs().edit().remove(PREF_LINK).remove(PREF_PORT).remove(PREF_IP).apply();
        SharedConfig.removeVlessProxy(port);
    }
}
