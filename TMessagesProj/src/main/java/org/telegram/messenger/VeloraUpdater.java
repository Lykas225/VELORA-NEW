package org.telegram.messenger;

import android.app.Activity;
import android.content.Context;
import android.content.Intent;
import android.net.Uri;
import android.os.Build;
import android.provider.Settings;

import androidx.core.content.FileProvider;

import org.json.JSONArray;
import org.json.JSONObject;

import java.io.File;
import java.io.FileOutputStream;
import java.io.InputStream;
import java.net.HttpURLConnection;
import java.net.URL;
import java.security.MessageDigest;

/**
 * Looks for newer signed builds in the project's GitHub Releases and installs them. Android itself
 * refuses an update that is not signed with the same key as the installed app.
 */
public class VeloraUpdater {

    private static final String RELEASES_URL = "https://api.github.com/repos/Lykas225/VELORA-NEW/releases?per_page=30";

    public static final class Info {
        public int build;
        public String name;
        public String notes;
        public String apkUrl;
        public String sha256;
        public long size;
    }

    public interface CheckCallback {
        /** info == null and error == null means "already up to date". */
        void onResult(Info info, String error);
    }

    public interface DownloadCallback {
        void onProgress(int percent);

        void onDone(String error);
    }

    public static int currentBuild() {
        return BuildConfig.VELORA_BUILD;
    }

    private static HttpURLConnection open(String url) throws Exception {
        final HttpURLConnection connection = (HttpURLConnection) new URL(url).openConnection();
        connection.setConnectTimeout(15000);
        connection.setReadTimeout(30000);
        connection.setRequestProperty("User-Agent", "VELORA-updater");
        connection.setRequestProperty("Accept", "application/vnd.github+json");
        return connection;
    }

    public static void check(CheckCallback callback) {
        new Thread(() -> {
            Info best = null;
            String error = null;
            try {
                final HttpURLConnection connection = open(RELEASES_URL);
                if (connection.getResponseCode() != 200) {
                    throw new IllegalStateException("GitHub ответил " + connection.getResponseCode());
                }
                final StringBuilder sb = new StringBuilder();
                try (InputStream in = connection.getInputStream()) {
                    final byte[] buffer = new byte[8192];
                    int n;
                    while ((n = in.read(buffer)) > 0) {
                        sb.append(new String(buffer, 0, n, "UTF-8"));
                    }
                }
                final JSONArray releases = new JSONArray(sb.toString());
                for (int i = 0; i < releases.length(); i++) {
                    final JSONObject release = releases.getJSONObject(i);
                    if (release.optBoolean("draft")) {
                        continue;
                    }
                    final String name = release.optString("name");
                    final String tag = release.optString("tag_name");
                    // only builds from master are offered to users
                    if (!tag.startsWith("build-") || !name.endsWith("(master)")) {
                        continue;
                    }
                    final int build;
                    try {
                        build = Integer.parseInt(tag.substring("build-".length()));
                    } catch (NumberFormatException e) {
                        continue;
                    }
                    final JSONArray assets = release.optJSONArray("assets");
                    if (assets == null) {
                        continue;
                    }
                    for (int j = 0; j < assets.length(); j++) {
                        final JSONObject asset = assets.getJSONObject(j);
                        if (asset.optString("name").endsWith(".apk")) {
                            if (best == null || build > best.build) {
                                final Info info = new Info();
                                info.build = build;
                                info.name = name;
                                info.notes = release.optString("body");
                                info.apkUrl = asset.optString("browser_download_url");
                                info.size = asset.optLong("size");
                                final String digest = asset.optString("digest");
                                info.sha256 = digest.startsWith("sha256:") ? digest.substring(7) : null;
                                best = info;
                            }
                            break;
                        }
                    }
                }
                if (best != null && best.build <= currentBuild()) {
                    best = null;
                }
            } catch (Throwable e) {
                error = e.getMessage() != null ? e.getMessage() : e.toString();
                best = null;
            }
            final Info result = best;
            final String err = error;
            AndroidUtilities.runOnUIThread(() -> callback.onResult(result, err));
        }, "velora-update-check").start();
    }

    public static void downloadAndInstall(Activity activity, Info info, DownloadCallback callback) {
        new Thread(() -> {
            String error = null;
            File file = null;
            try {
                final File dir = new File(activity.getExternalFilesDir(null), "updates");
                dir.mkdirs();
                final File[] old = dir.listFiles();
                if (old != null) {
                    for (File f : old) {
                        f.delete();
                    }
                }
                file = new File(dir, "VELORA-" + info.build + ".apk");
                final HttpURLConnection connection = open(info.apkUrl);
                connection.setRequestProperty("Accept", "application/octet-stream");
                if (connection.getResponseCode() != 200) {
                    throw new IllegalStateException("Сервер ответил " + connection.getResponseCode());
                }
                final long total = connection.getContentLengthLong() > 0 ? connection.getContentLengthLong() : info.size;
                final MessageDigest digest = MessageDigest.getInstance("SHA-256");
                long done = 0;
                int lastPercent = -1;
                try (InputStream in = connection.getInputStream(); FileOutputStream out = new FileOutputStream(file)) {
                    final byte[] buffer = new byte[64 * 1024];
                    int n;
                    while ((n = in.read(buffer)) > 0) {
                        out.write(buffer, 0, n);
                        digest.update(buffer, 0, n);
                        done += n;
                        if (total > 0) {
                            final int percent = (int) (done * 100 / total);
                            if (percent != lastPercent) {
                                lastPercent = percent;
                                final int p = percent;
                                AndroidUtilities.runOnUIThread(() -> callback.onProgress(p));
                            }
                        }
                    }
                }
                if (info.sha256 != null) {
                    final StringBuilder hex = new StringBuilder();
                    for (byte b : digest.digest()) {
                        hex.append(String.format("%02x", b));
                    }
                    if (!hex.toString().equalsIgnoreCase(info.sha256)) {
                        file.delete();
                        throw new IllegalStateException("Контрольная сумма не совпала, файл удалён");
                    }
                }
            } catch (Throwable e) {
                error = e.getMessage() != null ? e.getMessage() : e.toString();
            }
            final String err = error;
            final File apk = file;
            AndroidUtilities.runOnUIThread(() -> {
                if (err == null && apk != null) {
                    install(activity, apk);
                }
                callback.onDone(err);
            });
        }, "velora-update-download").start();
    }

    private static void install(Activity activity, File apk) {
        try {
            if (Build.VERSION.SDK_INT >= 26 && !activity.getPackageManager().canRequestPackageInstalls()) {
                final Intent settings = new Intent(Settings.ACTION_MANAGE_UNKNOWN_APP_SOURCES, Uri.parse("package:" + activity.getPackageName()));
                activity.startActivity(settings);
                return;
            }
            final Uri uri = FileProvider.getUriForFile(activity, activity.getPackageName() + ".provider", apk);
            final Intent intent = new Intent(Intent.ACTION_VIEW);
            intent.setDataAndType(uri, "application/vnd.android.package-archive");
            intent.addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION | Intent.FLAG_ACTIVITY_NEW_TASK);
            activity.startActivity(intent);
        } catch (Throwable e) {
            FileLog.e(e);
        }
    }
}
