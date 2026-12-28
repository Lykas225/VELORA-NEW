package org.telegram.messenger;

import android.app.Activity;
import android.content.SharedPreferences;
import android.util.Base64;

import org.json.JSONArray;
import org.json.JSONObject;

import java.io.InputStream;
import java.net.HttpURLConnection;
import java.net.InetSocketAddress;
import java.net.Proxy;
import java.net.URL;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/** The user's list of VLESS servers (manual entries and a subscription), with ping and failover. */
public final class VeloraServers {

    public static final class Entry {
        public String link;
        public String name;
        public boolean fromSubscription;
    }

    private static final String PREF_LIST = "velora_servers";
    private static final String PREF_SUB = "velora_subscription_url";
    private static final String PREF_SUB_TIME = "velora_subscription_time";
    private static final Pattern LINK = Pattern.compile("vless://\\S+");
    private static final Map<String, Long> DELAYS = new HashMap<>();

    private VeloraServers() {
    }

    private static SharedPreferences prefs() {
        return ApplicationLoader.applicationContext.getSharedPreferences("mainconfig", Activity.MODE_PRIVATE);
    }

    // ------------------------------------------------------------------ storage

    public static synchronized List<Entry> list() {
        final List<Entry> out = new ArrayList<>();
        try {
            final String json = prefs().getString(PREF_LIST, null);
            if (json != null) {
                final JSONArray array = new JSONArray(json);
                for (int i = 0; i < array.length(); i++) {
                    final JSONObject o = array.getJSONObject(i);
                    final Entry e = new Entry();
                    e.link = o.getString("link");
                    e.name = o.optString("name");
                    e.fromSubscription = o.optBoolean("sub");
                    out.add(e);
                }
            }
            // a server stored by an older version (single link) becomes the first entry
            final String active = VeloraVless.activeRaw();
            if (active != null && !contains(out, active)) {
                final Entry e = new Entry();
                e.link = active;
                e.name = VeloraVless.nameOf(active);
                out.add(0, e);
            }
        } catch (Throwable e) {
            FileLog.e(e);
        }
        return out;
    }

    private static boolean contains(List<Entry> list, String link) {
        for (Entry e : list) {
            if (e.link.equals(link)) {
                return true;
            }
        }
        return false;
    }

    private static synchronized void save(List<Entry> list) {
        try {
            final JSONArray array = new JSONArray();
            for (Entry e : list) {
                array.put(new JSONObject().put("link", e.link).put("name", e.name).put("sub", e.fromSubscription));
            }
            prefs().edit().putString(PREF_LIST, array.toString()).apply();
        } catch (Throwable e) {
            FileLog.e(e);
        }
    }

    public static String subscriptionUrl() {
        return prefs().getString(PREF_SUB, "");
    }

    public static void setSubscriptionUrl(String url) {
        prefs().edit().putString(PREF_SUB, url == null ? "" : url.trim()).apply();
    }

    public static long subscriptionTime() {
        return prefs().getLong(PREF_SUB_TIME, 0);
    }

    /** Subscription address without its path or token, safe to show on screen. */
    public static String subscriptionHost() {
        try {
            final String url = subscriptionUrl();
            return url.isEmpty() ? "не задана" : new URL(url).getHost();
        } catch (Throwable e) {
            return "задана";
        }
    }

    public static synchronized long delayOf(String link) {
        final Long d = DELAYS.get(link);
        return d == null ? -2 : d;
    }

    // ------------------------------------------------------------------ parsing

    /** vless:// links, or one sing-box JSON per VLESS outbound found in the text. */
    static List<String> extractLinks(String text) {
        final List<String> out = new ArrayList<>();
        final Matcher m = LINK.matcher(text);
        while (m.find()) {
            out.add(m.group());
        }
        if (!out.isEmpty() || !text.trim().startsWith("{")) {
            return out;
        }
        try {
            final JSONObject root = new JSONObject(text);
            final JSONArray outbounds = root.optJSONArray("outbounds");
            if (outbounds != null) {
                for (int i = 0; i < outbounds.length(); i++) {
                    final JSONObject o = outbounds.getJSONObject(i);
                    if ("vless".equals(o.optString("type"))) {
                        out.add(new JSONObject().put("outbounds", new JSONArray().put(o)).toString());
                    }
                }
            } else if ("vless".equals(root.optString("type"))) {
                out.add(text.trim());
            }
        } catch (Throwable ignored) {
        }
        return out;
    }

    private static List<String> linksFromSubscriptionBody(String body) {
        List<String> links = extractLinks(body);
        if (!links.isEmpty()) {
            return links;
        }
        final String trimmed = body.trim();
        for (int flags : new int[]{Base64.DEFAULT, Base64.URL_SAFE}) {
            try {
                final String decoded = new String(Base64.decode(trimmed, flags), "UTF-8");
                links = extractLinks(decoded);
                if (!links.isEmpty()) {
                    return links;
                }
            } catch (Throwable ignored) {
            }
        }
        return links;
    }

    // ------------------------------------------------------------------ import

    /**
     * Adds what the user pasted or scanned: one or several links, sing-box JSON, or a subscription URL.
     * Returns an error text, or null when the work continues in the background.
     */
    public static String importText(String raw, VeloraVless.Callback callback) {
        if (raw == null || raw.trim().isEmpty()) {
            return "Пусто";
        }
        final String text = raw.trim();
        if (text.regionMatches(true, 0, "http", 0, 4)) {
            setSubscriptionUrl(text.split("\\s+")[0]);
            refreshSubscription(callback);
            return null;
        }
        final List<String> links = extractLinks(text);
        if (links.isEmpty()) {
            return "Нужна ссылка vless://, адрес подписки или JSON с VLESS-сервером";
        }
        final List<String> valid = new ArrayList<>();
        String firstError = null;
        for (String link : links) {
            try {
                VeloraVless.validateRaw(link);
                valid.add(link);
            } catch (IllegalArgumentException e) {
                if (firstError == null) {
                    firstError = e.getMessage();
                }
            } catch (Throwable e) {
                if (firstError == null) {
                    firstError = "Не удалось разобрать конфигурацию";
                }
            }
        }
        if (valid.isEmpty()) {
            return firstError;
        }
        final List<Entry> entries = list();
        for (String link : valid) {
            if (!contains(entries, link)) {
                final Entry e = new Entry();
                e.link = link;
                e.name = VeloraVless.nameOf(link);
                entries.add(e);
            }
        }
        save(entries);
        if (valid.size() == 1) {
            VeloraVless.activate(valid.get(0), true, callback);
        } else {
            new Thread(() -> activateBest(valid, callback), "velora-servers-best").start();
        }
        return null;
    }

    /** Adds valid links to the list without starting anything. Returns how many links were valid. */
    public static int addLinks(String text) {
        final List<String> links = extractLinks(text == null ? "" : text);
        final List<Entry> entries = list();
        int valid = 0;
        for (String link : links) {
            try {
                VeloraVless.validateRaw(link);
            } catch (Throwable e) {
                continue;
            }
            valid++;
            if (!contains(entries, link)) {
                final Entry e = new Entry();
                e.link = link;
                e.name = VeloraVless.nameOf(link);
                entries.add(e);
            }
        }
        save(entries);
        return valid;
    }

    private static void activateBest(List<String> candidates, VeloraVless.Callback callback) {
        String best = candidates.get(0);
        long bestDelay = Long.MAX_VALUE;
        for (String link : candidates) {
            final long d = VeloraVless.measureRaw(link);
            synchronized (VeloraServers.class) {
                DELAYS.put(link, d);
            }
            if (d >= 0 && d < bestDelay) {
                bestDelay = d;
                best = link;
            }
        }
        final String chosen = best;
        AndroidUtilities.runOnUIThread(() -> VeloraVless.activate(chosen, true, callback));
    }

    // ------------------------------------------------------------------ subscription

    private static String download(String url, Proxy proxy) throws Exception {
        final URL u = new URL(url);
        final HttpURLConnection connection = (HttpURLConnection) (proxy == null ? u.openConnection() : u.openConnection(proxy));
        connection.setConnectTimeout(10000);
        connection.setReadTimeout(15000);
        connection.setRequestProperty("User-Agent", "VELORA");
        if (connection.getResponseCode() != 200) {
            throw new IllegalStateException("сервер подписки ответил " + connection.getResponseCode());
        }
        final StringBuilder sb = new StringBuilder();
        try (InputStream in = connection.getInputStream()) {
            final byte[] buffer = new byte[8192];
            int n;
            while ((n = in.read(buffer)) > 0 && sb.length() < 2_000_000) {
                sb.append(new String(buffer, 0, n, "UTF-8"));
            }
        }
        return sb.toString();
    }

    public static void refreshSubscription(VeloraVless.Callback callback) {
        final String url = subscriptionUrl();
        if (url.isEmpty()) {
            if (callback != null) {
                callback.onFinished(false, "Адрес подписки не задан");
            }
            return;
        }
        new Thread(() -> {
            String body = null;
            String error = null;
            try {
                body = download(url, null);
            } catch (Throwable direct) {
                error = direct.getMessage();
                if (VeloraVless.isRunning()) {
                    try {
                        body = download(url, new Proxy(Proxy.Type.SOCKS, new InetSocketAddress(VeloraVless.HOST, VeloraVless.port())));
                        error = null;
                    } catch (Throwable viaTunnel) {
                        error = viaTunnel.getMessage();
                    }
                }
            }
            if (body == null) {
                final String message = "Не удалось обновить подписку: " + error;
                VeloraProxy.log("servers: " + message);
                AndroidUtilities.runOnUIThread(() -> {
                    if (callback != null) {
                        callback.onFinished(false, message);
                    }
                });
                return;
            }
            final List<String> valid = new ArrayList<>();
            for (String link : linksFromSubscriptionBody(body)) {
                try {
                    VeloraVless.validateRaw(link);
                    valid.add(link);
                } catch (Throwable ignored) {
                }
            }
            if (valid.isEmpty()) {
                AndroidUtilities.runOnUIThread(() -> {
                    if (callback != null) {
                        callback.onFinished(false, "В подписке нет подходящих VLESS-серверов");
                    }
                });
                return;
            }
            final List<Entry> entries = new ArrayList<>();
            for (Entry e : list()) {
                if (!e.fromSubscription) {
                    entries.add(e);
                }
            }
            for (String link : valid) {
                if (!contains(entries, link)) {
                    final Entry e = new Entry();
                    e.link = link;
                    e.name = VeloraVless.nameOf(link);
                    e.fromSubscription = true;
                    entries.add(e);
                }
            }
            save(entries);
            prefs().edit().putLong(PREF_SUB_TIME, System.currentTimeMillis()).apply();
            final String active = VeloraVless.activeRaw();
            if (active == null || !contains(entries, active)) {
                activateBest(valid, callback);
            } else {
                AndroidUtilities.runOnUIThread(() -> {
                    if (callback != null) {
                        callback.onFinished(true, "Подписка обновлена: серверов " + valid.size());
                    }
                });
            }
        }, "velora-subscription").start();
    }

    /** Silent refresh at start-up when the subscription is older than 12 hours. */
    public static void autoRefreshIfStale() {
        try {
            if (!subscriptionUrl().isEmpty() && System.currentTimeMillis() - subscriptionTime() > 12L * 3600 * 1000) {
                refreshSubscription(null);
            }
        } catch (Throwable e) {
            FileLog.e(e);
        }
    }

    // ------------------------------------------------------------------ ping, selection, failover

    /** Pings every server (4 at a time). onUpdate runs on the UI thread after each result. */
    public static void measureAll(Runnable onUpdate, Runnable onDone) {
        new Thread(() -> {
            final List<Entry> entries = list();
            final ExecutorService pool = Executors.newFixedThreadPool(4);
            final CountDownLatch latch = new CountDownLatch(entries.size());
            for (Entry e : entries) {
                pool.execute(() -> {
                    final long d = VeloraVless.measureRaw(e.link);
                    synchronized (VeloraServers.class) {
                        DELAYS.put(e.link, d);
                    }
                    AndroidUtilities.runOnUIThread(onUpdate);
                    latch.countDown();
                });
            }
            try {
                latch.await();
            } catch (InterruptedException ignored) {
            }
            pool.shutdown();
            AndroidUtilities.runOnUIThread(onDone);
        }, "velora-servers-ping").start();
    }

    public static void use(int index, VeloraVless.Callback callback) {
        final List<Entry> entries = list();
        if (index >= 0 && index < entries.size()) {
            VeloraVless.activate(entries.get(index).link, true, callback);
        }
    }

    public static void remove(int index, VeloraVless.Callback callback) {
        final List<Entry> entries = list();
        if (index < 0 || index >= entries.size()) {
            return;
        }
        final Entry removed = entries.remove(index);
        save(entries);
        if (removed.link.equals(VeloraVless.activeRaw())) {
            if (entries.isEmpty()) {
                VeloraVless.remove();
            } else {
                VeloraVless.activate(entries.get(0).link, true, callback);
            }
        }
    }

    /** Switches to the best other server. Blocking; called by the tunnel's health check. */
    public static boolean failover() {
        final List<Entry> entries = list();
        if (entries.size() < 2) {
            return false;
        }
        final String current = VeloraVless.activeRaw();
        int currentIndex = -1;
        Entry best = null;
        long bestDelay = Long.MAX_VALUE;
        for (int i = 0; i < entries.size(); i++) {
            final Entry e = entries.get(i);
            if (e.link.equals(current)) {
                currentIndex = i;
                continue;
            }
            final long d = delayOf(e.link);
            if (d >= 0 && d < bestDelay) {
                bestDelay = d;
                best = e;
            }
        }
        if (best == null) {
            best = entries.get((currentIndex + 1) % entries.size());
        }
        VeloraProxy.log("servers: failing over to " + best.name);
        return VeloraVless.activateBlocking(best.link);
    }
}
