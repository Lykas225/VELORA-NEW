package org.telegram.messenger.velora;

import android.content.Context;
import android.content.SharedPreferences;
import android.security.keystore.KeyGenParameterSpec;
import android.security.keystore.KeyProperties;
import android.util.Base64;

import org.json.JSONObject;
import org.telegram.messenger.ApplicationLoader;
import org.telegram.messenger.FileLog;
import org.telegram.messenger.voip.Instance;

import java.nio.charset.StandardCharsets;
import java.security.KeyStore;

import javax.crypto.Cipher;
import javax.crypto.KeyGenerator;
import javax.crypto.SecretKey;
import javax.crypto.spec.GCMParameterSpec;

/** Encrypted, device-local TURN credentials for private-call ICE. */
public final class VeloraTurnConfig {
    private static final String PREFS = "velora_turn_secure";
    private static final String VALUE = "turn_config_v1";
    private static final String KEY_ALIAS = "velora_turn_aes_v1";
    private static final int GCM_TAG_BITS = 128;

    private VeloraTurnConfig() { }

    private static SharedPreferences prefs() {
        Context context = ApplicationLoader.applicationContext;
        if (context == null) throw new IllegalStateException("Application context unavailable");
        return context.getSharedPreferences(PREFS, Context.MODE_PRIVATE);
    }

    private static SecretKey getKey() throws Exception {
        KeyStore store = KeyStore.getInstance("AndroidKeyStore");
        store.load(null);
        java.security.Key existing = store.getKey(KEY_ALIAS, null);
        if (existing instanceof SecretKey) return (SecretKey) existing;
        KeyGenerator generator = KeyGenerator.getInstance(KeyProperties.KEY_ALGORITHM_AES, "AndroidKeyStore");
        generator.init(new KeyGenParameterSpec.Builder(KEY_ALIAS,
                KeyProperties.PURPOSE_ENCRYPT | KeyProperties.PURPOSE_DECRYPT)
                .setBlockModes(KeyProperties.BLOCK_MODE_GCM)
                .setEncryptionPaddings(KeyProperties.ENCRYPTION_PADDING_NONE)
                .setRandomizedEncryptionRequired(true)
                .build());
        return generator.generateKey();
    }

    private static String encrypt(String value) throws Exception {
        Cipher cipher = Cipher.getInstance("AES/GCM/NoPadding");
        cipher.init(Cipher.ENCRYPT_MODE, getKey());
        byte[] encrypted = cipher.doFinal(value.getBytes(StandardCharsets.UTF_8));
        return Base64.encodeToString(cipher.getIV(), Base64.NO_WRAP) + ":"
                + Base64.encodeToString(encrypted, Base64.NO_WRAP);
    }

    private static JSONObject read() {
        try {
            String stored = prefs().getString(VALUE, "");
            if (stored == null || stored.isEmpty()) return null;
            int separator = stored.indexOf(':');
            if (separator <= 0) return null;
            byte[] iv = Base64.decode(stored.substring(0, separator), Base64.NO_WRAP);
            byte[] ciphertext = Base64.decode(stored.substring(separator + 1), Base64.NO_WRAP);
            Cipher cipher = Cipher.getInstance("AES/GCM/NoPadding");
            cipher.init(Cipher.DECRYPT_MODE, getKey(), new GCMParameterSpec(GCM_TAG_BITS, iv));
            return new JSONObject(new String(cipher.doFinal(ciphertext), StandardCharsets.UTF_8));
        } catch (Throwable error) {
            FileLog.e("VELORA TURN: unable to decrypt local settings", error);
            return null;
        }
    }

    public static String save(String hostValue, String portValue, String usernameValue, String passwordValue) {
        String host = hostValue == null ? "" : hostValue.trim();
        String username = usernameValue == null ? "" : usernameValue.trim();
        String password = passwordValue == null ? "" : passwordValue;
        if (password.isEmpty()) {
            JSONObject previous = read();
            if (previous != null) password = previous.optString("password", "");
        }
        int port;
        try {
            port = Integer.parseInt(portValue == null ? "" : portValue.trim());
        } catch (Exception error) {
            return "Укажите корректный порт TURN.";
        }
        if (host.isEmpty() || host.contains("://") || host.contains("/") || host.contains(" ")) {
            return "Укажите имя хоста без turn:// или других путей.";
        }
        if (port < 1 || port > 65535) return "Порт должен быть от 1 до 65535.";
        if (username.isEmpty() || password.isEmpty()) return "Укажите TURN username и password.";
        try {
            JSONObject json = new JSONObject();
            json.put("host", host);
            json.put("port", port);
            json.put("username", username);
            json.put("password", password);
            prefs().edit().putString(VALUE, encrypt(json.toString())).apply();
            return null;
        } catch (Throwable error) {
            FileLog.e("VELORA TURN: unable to save settings", error);
            return "Не удалось безопасно сохранить TURN-настройки.";
        }
    }

    public static void clear() {
        try {
            prefs().edit().remove(VALUE).apply();
        } catch (Throwable error) {
            FileLog.e(error);
        }
    }

    public static boolean isConfigured() {
        JSONObject json = read();
        return json != null && !json.optString("host", "").isEmpty()
                && json.optInt("port", 0) > 0
                && !json.optString("username", "").isEmpty()
                && !json.optString("password", "").isEmpty();
    }

    public static String getHost() {
        JSONObject json = read();
        return json == null ? "free.expressturn.com" : json.optString("host", "free.expressturn.com");
    }

    public static int getPort() {
        JSONObject json = read();
        return json == null ? 3478 : json.optInt("port", 3478);
    }

    public static String getUsername() {
        JSONObject json = read();
        return json == null ? "" : json.optString("username", "");
    }

    public static String describe() {
        JSONObject json = read();
        return json == null ? "не настроен" : json.optString("host", "") + ":" + json.optInt("port", 3478);
    }

    public static Instance.Endpoint createEndpoint() {
        JSONObject json = read();
        if (json == null) return null;
        String host = json.optString("host", "");
        String username = json.optString("username", "");
        String password = json.optString("password", "");
        int port = json.optInt("port", 0);
        if (host.isEmpty() || username.isEmpty() || password.isEmpty() || port < 1 || port > 65535) {
            return null;
        }
        return new Instance.Endpoint(true, Long.MIN_VALUE, host, "", port,
                Instance.ENDPOINT_TYPE_UDP_RELAY, null, true, false, username, password, false);
    }
}
