package org.telegram.messenger;

import android.os.Build;
import android.util.Base64;

import org.json.JSONArray;
import org.json.JSONObject;

import java.nio.charset.StandardCharsets;
import java.security.SecureRandom;
import java.util.List;

import javax.crypto.Cipher;
import javax.crypto.SecretKey;
import javax.crypto.SecretKeyFactory;
import javax.crypto.spec.GCMParameterSpec;
import javax.crypto.spec.PBEKeySpec;
import javax.crypto.spec.SecretKeySpec;

/** Password-encrypted copy of the server list: AES-256-GCM, key from PBKDF2. Safe to keep in a chat or a file. */
public final class VeloraBackup {

    private static final String PREFIX = "VELORA1:";

    private VeloraBackup() {
    }

    private static SecretKey key(String password, byte[] salt) throws Exception {
        final boolean sha256 = Build.VERSION.SDK_INT >= 26;
        final SecretKeyFactory factory = SecretKeyFactory.getInstance(sha256 ? "PBKDF2WithHmacSHA256" : "PBKDF2WithHmacSHA1");
        final byte[] raw = factory.generateSecret(new PBEKeySpec(password.toCharArray(), salt, sha256 ? 150000 : 100000, 256)).getEncoded();
        return new SecretKeySpec(raw, "AES");
    }

    public static String export(String password) throws Exception {
        final JSONArray servers = new JSONArray();
        final List<VeloraServers.Entry> entries = VeloraServers.list();
        for (VeloraServers.Entry e : entries) {
            servers.put(new JSONObject().put("link", e.link).put("name", e.name).put("sub", e.fromSubscription));
        }
        final JSONObject payload = new JSONObject()
                .put("v", 1)
                .put("servers", servers)
                .put("active", VeloraVless.activeRaw() == null ? "" : VeloraVless.activeRaw())
                .put("subscription", VeloraServers.subscriptionUrl());
        final SecureRandom random = new SecureRandom();
        final byte[] salt = new byte[16];
        final byte[] iv = new byte[12];
        random.nextBytes(salt);
        random.nextBytes(iv);
        final Cipher cipher = Cipher.getInstance("AES/GCM/NoPadding");
        cipher.init(Cipher.ENCRYPT_MODE, key(password, salt), new GCMParameterSpec(128, iv));
        final byte[] data = cipher.doFinal(payload.toString().getBytes(StandardCharsets.UTF_8));
        final byte[] all = new byte[salt.length + iv.length + data.length];
        System.arraycopy(salt, 0, all, 0, salt.length);
        System.arraycopy(iv, 0, all, salt.length, iv.length);
        System.arraycopy(data, 0, all, salt.length + iv.length, data.length);
        return PREFIX + Base64.encodeToString(all, Base64.URL_SAFE | Base64.NO_WRAP | Base64.NO_PADDING);
    }

    /** Restores the list; returns an error text or null on success. The tunnel is started in the background. */
    public static String restore(String text, String password, VeloraVless.Callback callback) {
        try {
            final String t = text == null ? "" : text.trim();
            final int start = t.indexOf(PREFIX);
            if (start < 0) {
                return "Это не копия VELORA";
            }
            final String body = t.substring(start + PREFIX.length()).split("\\s+")[0];
            final byte[] all = Base64.decode(body, Base64.URL_SAFE);
            final byte[] salt = new byte[16];
            final byte[] iv = new byte[12];
            System.arraycopy(all, 0, salt, 0, 16);
            System.arraycopy(all, 16, iv, 0, 12);
            final Cipher cipher = Cipher.getInstance("AES/GCM/NoPadding");
            cipher.init(Cipher.DECRYPT_MODE, key(password, salt), new GCMParameterSpec(128, iv));
            final byte[] data;
            try {
                data = cipher.doFinal(all, 28, all.length - 28);
            } catch (Exception wrong) {
                return "Неверный пароль или повреждённая копия";
            }
            final JSONObject payload = new JSONObject(new String(data, StandardCharsets.UTF_8));
            final JSONArray servers = payload.getJSONArray("servers");
            final StringBuilder links = new StringBuilder();
            for (int i = 0; i < servers.length(); i++) {
                links.append(servers.getJSONObject(i).getString("link")).append('\n');
            }
            final String subscription = payload.optString("subscription");
            if (!subscription.isEmpty()) {
                VeloraServers.setSubscriptionUrl(subscription);
            }
            final String active = payload.optString("active");
            if (VeloraServers.addLinks(links.toString()) == 0) {
                return "В копии нет подходящих серверов";
            }
            final java.util.List<VeloraServers.Entry> restored = VeloraServers.list();
            final String toUse = !active.isEmpty() ? active : restored.get(0).link;
            VeloraVless.activate(toUse, true, callback);
            return null;
        } catch (Throwable e) {
            return "Не удалось прочитать копию";
        }
    }
}
