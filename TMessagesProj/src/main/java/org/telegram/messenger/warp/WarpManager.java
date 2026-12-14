package org.telegram.messenger.warp;

import android.content.Context;
import android.content.SharedPreferences;
import android.os.Build;
import android.text.TextUtils;

import com.wireguard.config.Config;
import com.wireguard.config.Interface;
import com.wireguard.config.Peer;
import com.wireguard.crypto.KeyPair;

import org.json.JSONObject;
import org.telegram.messenger.AndroidUtilities;
import org.telegram.messenger.ApplicationLoader;
import org.telegram.messenger.FileLog;
import org.telegram.messenger.MessagesController;
import org.telegram.messenger.NotificationCenter;
import org.telegram.messenger.UserConfig;
import org.telegram.messenger.Utilities;
import org.telegram.tgnet.ConnectionsManager;

import java.io.ByteArrayInputStream;
import java.io.BufferedReader;
import java.io.ByteArrayOutputStream;
import java.io.File;
import java.io.IOException;
import java.io.InputStream;
import java.io.InputStreamReader;
import java.io.OutputStream;
import java.net.HttpURLConnection;
import java.net.Inet4Address;
import java.net.InetAddress;
import java.net.URL;
import java.nio.charset.StandardCharsets;
import java.security.SecureRandom;
import java.text.SimpleDateFormat;
import java.util.Date;
import java.util.HashMap;
import java.util.LinkedHashSet;
import java.util.Locale;
import java.util.Map;
import java.util.TimeZone;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.function.Consumer;

/**
 * Cloudflare WARP inside the app only: a user space WireGuard client (libwarpproxy.so, built
 * from /warpproxy) offers a local SOCKS5 proxy that Telegram's connections go through.
 * No Android VPN, nothing outside this app is touched.
 */
public class WarpManager {

    private static final String PREFS = "chagram_warp";
    private static final String API = "https://api.cloudflareclient.com/v0a2158/reg";
    private static final String ENDPOINT_HOST = "engage.cloudflareclient.com";
    public static final int[] PORTS = {2408, 500, 1701, 4500};

    private static WarpManager instance;

    private final ExecutorService executor = Executors.newSingleThreadExecutor();
    private final String user = "chagram";
    private final String password = randomPassword();
    private Process process;
    private OutputStream commands;
    private Consumer<Map<String, String>> infoListener;
    private volatile int localPort;
    private volatile boolean busy;
    private volatile String error;
    private Runnable listener;

    public static synchronized WarpManager getInstance() {
        if (instance == null) {
            instance = new WarpManager();
        }
        return instance;
    }

    private static SharedPreferences prefs() {
        return ApplicationLoader.applicationContext.getSharedPreferences(PREFS, Context.MODE_PRIVATE);
    }

    private static String randomPassword() {
        byte[] bytes = new byte[16];
        new SecureRandom().nextBytes(bytes);
        StringBuilder builder = new StringBuilder();
        for (byte b : bytes) {
            builder.append(String.format(Locale.US, "%02x", b & 0xff));
        }
        return builder.toString();
    }

    public boolean isUp() {
        return localPort != 0;
    }

    public boolean isBusy() {
        return busy;
    }

    public String getError() {
        return error;
    }

    /** On unless the user turned it off. */
    public boolean isEnabled() {
        return prefs().getBoolean("enabled", true);
    }

    public boolean usesImportedConfig() {
        return prefs().contains("conf");
    }

    public int getPort() {
        return prefs().getInt("port", PORTS[0]);
    }

    public String getEndpoint() {
        return prefs().getString("endpoint", "");
    }

    public String getDns() {
        return prefs().getString("dns", "1.1.1.1, 1.0.0.1");
    }

    public int getMtu() {
        return prefs().getInt("mtu", 1280);
    }

    public void setEndpoint(String value) {
        prefs().edit().putString("endpoint", value.trim()).apply();
        restartIfEnabled();
    }

    public void setDns(String value) {
        if (value.trim().isEmpty()) {
            prefs().edit().remove("dns").apply();
        } else {
            prefs().edit().putString("dns", value.trim()).apply();
        }
        restartIfEnabled();
    }

    public void setMtu(int value) {
        prefs().edit().putInt("mtu", Math.max(576, Math.min(1500, value))).apply();
        restartIfEnabled();
    }

    public void setListener(Runnable listener) {
        this.listener = listener;
    }

    /** Only the screen that registered may remove itself; the next one may already be listening. */
    public void clearListener(Runnable old) {
        if (listener == old) {
            listener = null;
        }
    }

    private void notifyListener() {
        AndroidUtilities.runOnUIThread(() -> {
            if (listener != null) {
                listener.run();
            }
        });
    }

    public String getTunnelAddresses() {
        return prefs().getString("conf", null) != null ? "" : prefs().getString("addresses", "");
    }

    /** Asks the running engine for its counters; the answer arrives on the UI thread. */
    public void requestInfo(Consumer<Map<String, String>> callback) {
        final OutputStream target;
        synchronized (this) {
            infoListener = callback;
            target = commands;
        }
        if (target == null) {
            return;
        }
        Utilities.globalQueue.postRunnable(() -> {
            try {
                target.write("info\n".getBytes(StandardCharsets.UTF_8));
                target.flush();
            } catch (IOException e) {
                FileLog.e(e);
            }
        });
    }

    private void deliverInfo(String text) {
        Map<String, String> values = new HashMap<>();
        for (String part : text.split(";")) {
            int equals = part.indexOf('=');
            if (equals > 0) {
                values.put(part.substring(0, equals), part.substring(equals + 1));
            }
        }
        AndroidUtilities.runOnUIThread(() -> {
            if (infoListener != null) {
                infoListener.accept(values);
            }
        });
    }

    /** Points a Telegram account at the tunnel; false if the tunnel is not up. */
    public boolean applyTo(int account) {
        int port = localPort;
        if (port == 0) {
            return false;
        }
        ConnectionsManager.native_setProxySettings(account, "127.0.0.1", port, user, password, "");
        return true;
    }

    public void connectOnStart() {
        if (isEnabled() && !MessagesController.getGlobalMainSettings().getBoolean("proxy_enabled", false)) {
            connect();
        }
    }

    public void connect() {
        prefs().edit().putBoolean("enabled", true).apply();
        run(() -> {
            stopProcess();
            start();
            AndroidUtilities.runOnUIThread(() -> {
                disableProxy();
                applyToAll();
            });
        });
    }

    public void disconnect() {
        prefs().edit().putBoolean("enabled", false).apply();
        run(() -> {
            stopProcess();
            AndroidUtilities.runOnUIThread(this::applyDirect);
        });
    }

    private void restartIfEnabled() {
        if (isEnabled()) {
            connect();
        } else {
            notifyListener();
        }
    }

    public void nextPort() {
        int current = getPort();
        int next = PORTS[0];
        for (int i = 0; i < PORTS.length; i++) {
            if (PORTS[i] == current) {
                next = PORTS[(i + 1) % PORTS.length];
            }
        }
        prefs().edit().putInt("port", next).apply();
        restartIfEnabled();
    }

    public void importConfig(InputStream stream) {
        run(() -> {
            ByteArrayOutputStream bytes = new ByteArrayOutputStream();
            try (InputStream in = stream) {
                copy(in, bytes, 64 * 1024);
            }
            String text = bytes.toString("UTF-8");
            // fails here on anything that is not a WireGuard config
            Config.parse(new ByteArrayInputStream(text.getBytes(StandardCharsets.UTF_8)));
            prefs().edit().putString("conf", text).apply();
            if (isEnabled()) {
                AndroidUtilities.runOnUIThread(this::connect);
            }
        });
    }

    /** Forgets the imported config, the settings and the registered account. */
    public void reset() {
        run(() -> {
            stopProcess();
            prefs().edit().clear().apply();
            AndroidUtilities.runOnUIThread(() -> {
                applyDirect();
                connect();
            });
        });
    }

    private interface Task {
        void run() throws Exception;
    }

    private void run(Task task) {
        busy = true;
        error = null;
        notifyListener();
        executor.execute(() -> {
            try {
                task.run();
            } catch (Throwable e) {
                FileLog.e(e);
                error = e.getMessage() != null ? e.getMessage() : e.getClass().getSimpleName();
                AndroidUtilities.runOnUIThread(this::applyDirect);
            }
            busy = false;
            notifyListener();
        });
    }

    private void applyToAll() {
        for (int a = 0; a < UserConfig.MAX_ACCOUNT_COUNT; a++) {
            applyTo(a);
            if (UserConfig.getInstance(a).isClientActivated() || a == UserConfig.selectedAccount) {
                ConnectionsManager.getInstance(a).checkConnection();
            }
        }
    }

    /** Back to no proxy, unless the user has a manual one. */
    private void applyDirect() {
        if (localPort != 0 || MessagesController.getGlobalMainSettings().getBoolean("proxy_enabled", false)) {
            return;
        }
        for (int a = 0; a < UserConfig.MAX_ACCOUNT_COUNT; a++) {
            ConnectionsManager.native_setProxySettings(a, "", 1080, "", "", "");
        }
    }

    /** A manual proxy and the tunnel cannot both carry the connection. */
    private void disableProxy() {
        SharedPreferences preferences = MessagesController.getGlobalMainSettings();
        if (preferences.getBoolean("proxy_enabled", false)) {
            preferences.edit().putBoolean("proxy_enabled", false).apply();
            NotificationCenter.getGlobalInstance().postNotificationName(NotificationCenter.proxySettingsChanged);
        }
    }

    private synchronized void stopProcess() {
        localPort = 0;
        commands = null;
        if (process != null) {
            process.destroy();
            process = null;
        }
    }

    /** Starts the proxy, trying the other usual WARP ports if the chosen one does not answer. */
    private void start() throws Exception {
        String privateKey, publicKey, presharedKey = "", addresses, dns = getDns(), host;
        int mtu = getMtu();
        int port;
        String imported = prefs().getString("conf", null);
        if (imported != null) {
            Config config = Config.parse(new ByteArrayInputStream(imported.getBytes(StandardCharsets.UTF_8)));
            Interface source = config.getInterface();
            Peer peer = config.getPeers().get(0);
            privateKey = source.getKeyPair().getPrivateKey().toBase64();
            publicKey = peer.getPublicKey().toBase64();
            if (peer.getPreSharedKey().isPresent()) {
                presharedKey = peer.getPreSharedKey().get().toBase64();
            }
            addresses = TextUtils.join(",", source.getAddresses());
            host = peer.getEndpoint().get().getHost();
            port = peer.getEndpoint().get().getPort();
        } else {
            if (!prefs().contains("private_key")) {
                register();
            }
            privateKey = prefs().getString("private_key", "");
            publicKey = prefs().getString("peer_key", "");
            addresses = prefs().getString("addresses", "");
            host = ENDPOINT_HOST;
            port = getPort();
        }
        String custom = getEndpoint();
        if (!custom.isEmpty()) {
            int colon = custom.lastIndexOf(':');
            if (colon > 0 && custom.indexOf(']', colon) < 0) {
                host = custom.substring(0, colon);
                port = Integer.parseInt(custom.substring(colon + 1));
            } else {
                host = custom;
            }
        }
        InetAddress[] resolved = InetAddress.getAllByName(host.replace("[", "").replace("]", ""));
        InetAddress address = resolved[0];
        for (InetAddress candidate : resolved) {
            if (candidate instanceof Inet4Address) {
                address = candidate;
                break;
            }
        }
        String ip = address instanceof Inet4Address ? address.getHostAddress() : "[" + address.getHostAddress() + "]";

        LinkedHashSet<Integer> ports = new LinkedHashSet<>();
        ports.add(port);
        if (imported == null && custom.isEmpty()) {
            for (int p : PORTS) {
                ports.add(p);
            }
        }
        Exception last = null;
        for (int candidate : ports) {
            try {
                launch("private_key=" + privateKey + "\npublic_key=" + publicKey + "\npreshared_key=" + presharedKey
                        + "\naddress=" + addresses + "\ndns=" + dns + "\nmtu=" + mtu + "\nendpoint=" + ip + ":" + candidate
                        + "\nuser=" + user + "\npassword=" + password + "\n\n");
                return;
            } catch (IOException e) {
                last = e;
            }
        }
        throw last;
    }

    private void launch(String config) throws IOException {
        File binary = new File(ApplicationLoader.applicationContext.getApplicationInfo().nativeLibraryDir, "libwarpproxy.so");
        if (!binary.exists()) {
            throw new IOException("WARP engine is not available on this processor");
        }
        Process started = new ProcessBuilder(binary.getAbsolutePath()).redirectErrorStream(true).start();
        OutputStream input = started.getOutputStream();
        input.write(config.getBytes(StandardCharsets.UTF_8));
        input.flush(); // stays open: the engine exits when the app does
        BufferedReader output = new BufferedReader(new InputStreamReader(started.getInputStream(), StandardCharsets.UTF_8));
        String line = output.readLine();
        if (line == null || !line.startsWith("PORT ")) {
            started.destroy();
            throw new IOException(line == null ? "WARP engine stopped" : line);
        }
        synchronized (this) {
            process = started;
            commands = input;
            localPort = Integer.parseInt(line.substring(5).trim());
        }
        new Thread(() -> {
            try {
                String next;
                while ((next = output.readLine()) != null) {
                    if (next.startsWith("INFO ")) {
                        deliverInfo(next.substring(5));
                    }
                }
            } catch (IOException ignore) {
            }
            boolean died;
            synchronized (this) {
                died = process == started;
            }
            if (died) {
                stopProcess();
                AndroidUtilities.runOnUIThread(() -> {
                    if (isEnabled()) {
                        connect();
                    }
                });
            }
        }, "warp-engine").start();
    }

    private void register() throws Exception {
        KeyPair keys = new KeyPair();
        SimpleDateFormat format = new SimpleDateFormat("yyyy-MM-dd'T'HH:mm:ss.SSS'Z'", Locale.US);
        format.setTimeZone(TimeZone.getTimeZone("UTC"));

        JSONObject body = new JSONObject();
        body.put("key", keys.getPublicKey().toBase64());
        body.put("install_id", "");
        body.put("fcm_token", "");
        body.put("tos", format.format(new Date()));
        body.put("model", Build.MODEL);
        body.put("serial_number", Utilities.MD5(keys.getPublicKey().toBase64()));
        body.put("locale", "en_US");

        HttpURLConnection connection = (HttpURLConnection) new URL(API).openConnection();
        connection.setConnectTimeout(15000);
        connection.setReadTimeout(15000);
        connection.setRequestMethod("POST");
        connection.setRequestProperty("Content-Type", "application/json; charset=UTF-8");
        connection.setRequestProperty("User-Agent", "okhttp/3.12.1");
        connection.setRequestProperty("CF-Client-Version", "a-6.10-2158");
        connection.setDoOutput(true);
        try (OutputStream out = connection.getOutputStream()) {
            out.write(body.toString().getBytes(StandardCharsets.UTF_8));
        }
        try {
            int code = connection.getResponseCode();
            if (code / 100 != 2) {
                throw new IOException("WARP registration failed: HTTP " + code);
            }
            ByteArrayOutputStream bytes = new ByteArrayOutputStream();
            try (InputStream in = connection.getInputStream()) {
                copy(in, bytes, 256 * 1024);
            }
            JSONObject json = new JSONObject(bytes.toString("UTF-8"));
            if (json.has("result")) {
                json = json.getJSONObject("result");
            }
            JSONObject config = json.getJSONObject("config");
            JSONObject addresses = config.getJSONObject("interface").getJSONObject("addresses");
            String peerKey = config.getJSONArray("peers").getJSONObject(0).getString("public_key");
            prefs().edit()
                    .putString("private_key", keys.getPrivateKey().toBase64())
                    .putString("addresses", addresses.getString("v4") + "/32, " + addresses.getString("v6") + "/128")
                    .putString("peer_key", peerKey)
                    .apply();
        } finally {
            connection.disconnect();
        }
    }

    private static void copy(InputStream in, OutputStream out, int limit) throws IOException {
        byte[] buffer = new byte[4096];
        int total = 0;
        int read;
        while ((read = in.read(buffer)) != -1) {
            total += read;
            if (total > limit) {
                throw new IOException("file is too large");
            }
            out.write(buffer, 0, read);
        }
    }
}
