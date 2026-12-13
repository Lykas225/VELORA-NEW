package org.telegram.messenger.warp;

import android.content.Context;
import android.content.Intent;
import android.content.SharedPreferences;
import android.os.Build;

import com.wireguard.android.backend.GoBackend;
import com.wireguard.android.backend.Tunnel;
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
import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStream;
import java.net.HttpURLConnection;
import java.net.URL;
import java.nio.charset.StandardCharsets;
import java.text.SimpleDateFormat;
import java.util.Date;
import java.util.Locale;
import java.util.TimeZone;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;

/**
 * Cloudflare WARP as a WireGuard tunnel that carries only this app's traffic.
 * The account is registered on the device; a WireGuard .conf can be imported instead
 * where the registration server is blocked.
 */
public class WarpManager implements Tunnel {

    private static final String PREFS = "chagram_warp";
    private static final String API = "https://api.cloudflareclient.com/v0a2158/reg";
    private static final String ENDPOINT_HOST = "engage.cloudflareclient.com";
    public static final int[] PORTS = {2408, 500, 1701, 4500};

    private static WarpManager instance;

    private final ExecutorService executor = Executors.newSingleThreadExecutor();
    private GoBackend backend;
    private volatile State state = State.DOWN;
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

    @Override
    public String getName() {
        return "chagram-warp";
    }

    @Override
    public void onStateChange(State newState) {
        state = newState;
        notifyListener();
    }

    public boolean isUp() {
        return state == State.UP;
    }

    public boolean isBusy() {
        return busy;
    }

    public String getError() {
        return error;
    }

    public boolean isEnabled() {
        return prefs().getBoolean("enabled", false);
    }

    public boolean usesImportedConfig() {
        return prefs().contains("conf");
    }

    public int getPort() {
        return prefs().getInt("port", PORTS[0]);
    }

    public void setListener(Runnable listener) {
        this.listener = listener;
    }

    private void notifyListener() {
        AndroidUtilities.runOnUIThread(() -> {
            if (listener != null) {
                listener.run();
            }
        });
    }

    /** The system VPN consent dialog to show first, or null if it was already given. */
    public Intent consentIntent() {
        return GoBackend.VpnService.prepare(ApplicationLoader.applicationContext);
    }

    public void connectOnStart() {
        if (isEnabled() && consentIntent() == null) {
            connect();
        }
    }

    public void connect() {
        run(() -> {
            Config config = buildConfig();
            backend().setState(this, State.UP, config);
            prefs().edit().putBoolean("enabled", true).apply();
            AndroidUtilities.runOnUIThread(() -> {
                disableProxy();
                reconnectTelegram();
            });
        });
    }

    public void disconnect() {
        run(() -> {
            prefs().edit().putBoolean("enabled", false).apply();
            backend().setState(this, State.DOWN, null);
            AndroidUtilities.runOnUIThread(this::reconnectTelegram);
        });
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
        if (isUp()) {
            connect();
        } else {
            notifyListener();
        }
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
        });
    }

    /** Forgets the imported config and the registered account. */
    public void reset() {
        run(() -> {
            prefs().edit().putBoolean("enabled", false).apply();
            backend().setState(this, State.DOWN, null);
            prefs().edit().clear().apply();
            AndroidUtilities.runOnUIThread(this::reconnectTelegram);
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
            }
            busy = false;
            notifyListener();
        });
    }

    private GoBackend backend() {
        if (backend == null) {
            backend = new GoBackend(ApplicationLoader.applicationContext);
        }
        return backend;
    }

    /** A manual proxy inside the tunnel would bypass the point of it. */
    private void disableProxy() {
        SharedPreferences preferences = MessagesController.getGlobalMainSettings();
        if (preferences.getBoolean("proxy_enabled", false)) {
            preferences.edit().putBoolean("proxy_enabled", false).apply();
            ConnectionsManager.setProxySettings(false, null);
            NotificationCenter.getGlobalInstance().postNotificationName(NotificationCenter.proxySettingsChanged);
        }
    }

    private void reconnectTelegram() {
        for (int a = 0; a < UserConfig.MAX_ACCOUNT_COUNT; a++) {
            if (UserConfig.getInstance(a).isClientActivated() || a == UserConfig.selectedAccount) {
                ConnectionsManager.getInstance(a).checkConnection();
            }
        }
    }

    private Config buildConfig() throws Exception {
        String appId = ApplicationLoader.applicationContext.getPackageName();
        String imported = prefs().getString("conf", null);
        if (imported != null) {
            Config config = Config.parse(new ByteArrayInputStream(imported.getBytes(StandardCharsets.UTF_8)));
            Interface source = config.getInterface();
            Interface.Builder builder = new Interface.Builder()
                    .setKeyPair(source.getKeyPair())
                    .addAddresses(source.getAddresses())
                    .addDnsServers(source.getDnsServers())
                    .includeApplication(appId);
            if (source.getMtu().isPresent()) {
                builder.setMtu(source.getMtu().get());
            }
            return new Config.Builder().setInterface(builder.build()).addPeers(config.getPeers()).build();
        }
        if (!prefs().contains("private_key")) {
            register();
        }
        Interface.Builder builder = new Interface.Builder()
                .parsePrivateKey(prefs().getString("private_key", ""))
                .parseAddresses(prefs().getString("addresses", ""))
                .parseDnsServers("1.1.1.1, 1.0.0.1")
                .parseMtu("1280")
                .includeApplication(appId);
        Peer.Builder peer = new Peer.Builder()
                .parsePublicKey(prefs().getString("peer_key", ""))
                .parseAllowedIPs("0.0.0.0/0, ::/0")
                .parseEndpoint(ENDPOINT_HOST + ":" + getPort())
                .parsePersistentKeepalive("25");
        return new Config.Builder().setInterface(builder.build()).addPeer(peer.build()).build();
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
