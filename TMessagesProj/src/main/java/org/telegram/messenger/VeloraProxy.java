package org.telegram.messenger;

import android.app.Activity;
import android.app.ActivityManager;
import android.app.ApplicationExitInfo;
import android.content.ContentResolver;
import android.content.ContentValues;
import android.content.Context;
import android.net.Uri;
import android.os.Build;
import android.os.Environment;
import android.provider.MediaStore;
import android.util.Log;
import android.content.SharedPreferences;
import android.os.Handler;
import android.os.Looper;

import java.io.File;
import java.io.FileOutputStream;
import java.io.IOException;
import java.io.OutputStream;
import java.nio.charset.StandardCharsets;
import java.text.SimpleDateFormat;
import java.util.Date;
import java.util.List;
import java.util.Locale;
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
    private static final String FAKETLS_HOSTNAME = "www.cloudflare.com";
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

    /** Secret in the format expected by Telegram's MTProto FakeTLS client. */
    public static String clientSecret() {
        return "ee" + secret() + toHex(FAKETLS_HOSTNAME.getBytes(StandardCharsets.US_ASCII));
    }

    /** Previous built-in format, accepted only to migrate existing saved entries. */
    public static String legacyClientSecret() {
        return "dd" + secret();
    }

    private static String toHex(byte[] bytes) {
        final StringBuilder result = new StringBuilder(bytes.length * 2);
        for (byte value : bytes) {
            result.append(String.format(Locale.US, "%02x", value & 0xff));
        }
        return result.toString();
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
            log("starting listener at " + HOST + ":" + listenPort);
            final String error = NativeProxy.nativeStart(
                    "--default-domains --cf-balance --verbose --host " + HOST + " --link-ip " + HOST
                            + " --port " + listenPort + " --secret " + secret()
                            + " --listen-faketls-domain " + FAKETLS_HOSTNAME + " --faketls-mask");
            if (error != null) {
                log("start FAILED: " + error);
                return false;
            }
            log("native start request accepted");
            return true;
        } catch (Throwable e) {
            FileLog.e(e);
            return false;
        }
    }

    // ---------------------------------------------------------------------------------------
    // Diagnostics: a persistent log of the embedded proxy plus crash / process-exit reports.
    // ---------------------------------------------------------------------------------------

    private static final String LOG_FILE = "velora-proxy.log";
    private static final String CRASH_FILE = "velora-crash.txt";
    private static final int MAX_LOG_BYTES = 200 * 1024;
    private static final Object LOG_LOCK = new Object();
    private static boolean diagnosticsInstalled;

    private static String stamp() {
        return new SimpleDateFormat("MM-dd HH:mm:ss.SSS", Locale.US).format(new Date());
    }

    private static File filesDir() {
        final Context context = ApplicationLoader.applicationContext;
        return context != null ? context.getFilesDir() : null;
    }

    private static String redact(String line) {
        String out = line.replaceAll("(?i)secret=[0-9a-f]+", "secret=***");
        out = out.replaceAll("[0-9a-fA-F]{8}-[0-9a-fA-F]{4}-[0-9a-fA-F]{4}-[0-9a-fA-F]{4}-[0-9a-fA-F]{12}", "***uuid***");
        out = out.replaceAll("[A-Za-z0-9_-]{43}", "***key***");
        try {
            final String secret = prefsOrNull() == null ? null : prefsOrNull().getString(PREF_SECRET, null);
            if (secret != null && secret.length() == 32) {
                out = out.replace(secret, "***");
            }
        } catch (Throwable ignored) {
        }
        return out;
    }

    private static SharedPreferences prefsOrNull() {
        final Context context = ApplicationLoader.applicationContext;
        return context == null ? null : context.getSharedPreferences("mainconfig", Activity.MODE_PRIVATE);
    }

    /** Appends a line to the persistent embedded-proxy log. Safe to call from any thread. */
    public static void log(String line) {
        if (line == null) {
            return;
        }
        try {
            String text = redact(line);
            if (text.length() > 900) {
                text = text.substring(0, 900);
            }
            FileLog.d("VELORA: " + text);
            final File dir = filesDir();
            if (dir == null) {
                return;
            }
            synchronized (LOG_LOCK) {
                final File file = new File(dir, LOG_FILE);
                if (file.length() > MAX_LOG_BYTES) {
                    file.delete();
                }
                try (FileOutputStream out = new FileOutputStream(file, true)) {
                    out.write((stamp() + " " + text + "\n").getBytes(StandardCharsets.UTF_8));
                }
            }
        } catch (Throwable ignored) {
        }
    }

    private static String readTail(File file, int maxChars) {
        try {
            if (file == null || !file.exists()) {
                return "";
            }
            final byte[] data = new byte[(int) Math.min(file.length(), 200 * 1024)];
            try (java.io.FileInputStream in = new java.io.FileInputStream(file)) {
                if (file.length() > data.length) {
                    in.skip(file.length() - data.length);
                }
                int read = 0;
                while (read < data.length) {
                    final int n = in.read(data, read, data.length - read);
                    if (n < 0) {
                        break;
                    }
                    read += n;
                }
            }
            final String all = new String(data, StandardCharsets.UTF_8);
            return all.length() > maxChars ? all.substring(all.length() - maxChars) : all;
        } catch (Throwable e) {
            return "(cannot read " + file + ": " + e + ")";
        }
    }

    private static void writeFile(File file, String text) {
        try (FileOutputStream out = new FileOutputStream(file, false)) {
            out.write(text.getBytes(StandardCharsets.UTF_8));
        } catch (Throwable ignored) {
        }
    }

    /** Saves a text file into the public Downloads folder (no permission needed on Android 10+). */
    public static boolean saveToDownloads(Context context, String name, String text) {
        try {
            if (Build.VERSION.SDK_INT < 29 || context == null) {
                return false;
            }
            final ContentResolver resolver = context.getContentResolver();
            final ContentValues values = new ContentValues();
            values.put(MediaStore.MediaColumns.DISPLAY_NAME, name);
            values.put(MediaStore.MediaColumns.MIME_TYPE, "text/plain");
            values.put(MediaStore.MediaColumns.RELATIVE_PATH, Environment.DIRECTORY_DOWNLOADS);
            final Uri uri = resolver.insert(MediaStore.Downloads.EXTERNAL_CONTENT_URI, values);
            if (uri == null) {
                return false;
            }
            try (OutputStream out = resolver.openOutputStream(uri)) {
                if (out == null) {
                    return false;
                }
                out.write(text.getBytes(StandardCharsets.UTF_8));
            }
            return true;
        } catch (Throwable e) {
            return false;
        }
    }

    private static String exitReasonName(int reason) {
        switch (reason) {
            case 1: return "EXIT_SELF";
            case 2: return "SIGNALED";
            case 3: return "LOW_MEMORY";
            case 4: return "CRASH";
            case 5: return "CRASH_NATIVE";
            case 6: return "ANR";
            case 7: return "INITIALIZATION_FAILURE";
            case 8: return "PERMISSION_CHANGE";
            case 9: return "EXCESSIVE_RESOURCE_USAGE";
            case 10: return "USER_REQUESTED";
            case 11: return "USER_STOPPED";
            case 12: return "DEPENDENCY_DIED";
            case 13: return "OTHER";
            case 14: return "FREEZER";
            case 15: return "PERMISSION_CHANGE";
            default: return "UNKNOWN";
        }
    }

    /**
     * Call once from Application.onCreate: records a process-start marker, remembers why the
     * previous processes ended (including native crashes) and writes Java crash traces to disk
     * and to Downloads.
     */
    public static synchronized void installDiagnostics(Context context) {
        if (context == null || diagnosticsInstalled) {
            return;
        }
        diagnosticsInstalled = true;
        try {
            log("=== process start | android " + Build.VERSION.SDK_INT + " | " + Build.MANUFACTURER + " " + Build.MODEL
                    + " | abi " + Build.SUPPORTED_ABIS[0] + " ===");
            final Thread.UncaughtExceptionHandler previous = Thread.getDefaultUncaughtExceptionHandler();
            Thread.setDefaultUncaughtExceptionHandler((thread, throwable) -> {
                try {
                    final String report = "crash " + stamp() + " thread=" + thread.getName() + "\n" + Log.getStackTraceString(throwable);
                    writeFile(new File(context.getFilesDir(), CRASH_FILE), report);
                    log("JAVA CRASH on " + thread.getName() + ": " + throwable);
                    saveToDownloads(context, "VELORA-crash-" + new SimpleDateFormat("yyyyMMdd-HHmmss", Locale.US).format(new Date()) + ".txt", report);
                } catch (Throwable ignored) {
                }
                if (previous != null) {
                    previous.uncaughtException(thread, throwable);
                }
            });
            if (Build.VERSION.SDK_INT >= 30) {
                final ActivityManager manager = (ActivityManager) context.getSystemService(Context.ACTIVITY_SERVICE);
                final List<ApplicationExitInfo> exits = manager.getHistoricalProcessExitReasons(context.getPackageName(), 0, 4);
                for (ApplicationExitInfo info : exits) {
                    log("previous process ended: " + exitReasonName(info.getReason()) + " status=" + info.getStatus()
                            + " importance=" + info.getImportance() + " desc=" + info.getDescription()
                            + " at " + new SimpleDateFormat("MM-dd HH:mm:ss", Locale.US).format(new Date(info.getTimestamp())));
                }
            }
        } catch (Throwable e) {
            log("installDiagnostics failed: " + e);
        }
    }

    /** Text shown in the proxy screen: state, last Java crash and the tail of the log. */
    public static String dumpDiagnostics() {
        final StringBuilder sb = new StringBuilder();
        try {
            sb.append("native lib loaded: ").append(NativeProxy.load()).append('\n');
            sb.append("native running: ").append(NativeProxy.nativeIsRunning()).append('\n');
            sb.append("port: ").append(localPort).append(" (saved ").append(prefsOrNull() == null ? "?" : prefsOrNull().getInt(PREF_PORT, 0)).append(")\n");
            final File dir = filesDir();
            final String crash = readTail(dir == null ? null : new File(dir, CRASH_FILE), 2500);
            if (!crash.isEmpty()) {
                sb.append("\n--- last Java crash ---\n").append(crash).append('\n');
            }
            final String xray = readTail(dir == null ? null : new File(dir, "xray/error.log"), 3000);
            if (!xray.isEmpty()) {
                sb.append("\n--- xray ---\n").append(redact(xray)).append('\n');
            }
            sb.append("\n--- log (newest at the bottom) ---\n");
            sb.append(readTail(dir == null ? null : new File(dir, LOG_FILE), 6000));
            try {
                final File callDir = org.telegram.ui.Components.voip.VoIPHelper.getLogsDir();
                final File[] logs = callDir == null ? null : callDir.listFiles((d, name) -> name.endsWith(".log"));
                File newest = null;
                if (logs != null) {
                    for (File f : logs) {
                        if (newest == null || f.lastModified() > newest.lastModified()) {
                            newest = f;
                        }
                    }
                }
                if (newest != null) {
                    sb.append("\n--- last call log: ").append(newest.getName()).append(" ---\n");
                    sb.append(redact(readTail(newest, 5000)));
                }
            } catch (Throwable e) {
                sb.append("\n(call log unavailable: ").append(e).append(")");
            }
        } catch (Throwable e) {
            sb.append("diagnostics failed: ").append(e);
        }
        return sb.toString();
    }

    /** Called by JNI only after the local listener is bound and ready for Telegram traffic. */
    public static void onNativeListening() {
        new Handler(Looper.getMainLooper()).post(() -> {
            try {
                log("listener ready at " + HOST + ":" + port());
                if (!SharedConfig.isProxyEnabled() || SharedConfig.currentProxy == null) {
                    log("listening, but no active proxy entry is selected");
                    return;
                }
                final ProxySettings settings = SharedConfig.currentProxy.settings;
                if (HOST.equals(settings.getAddress()) && settings.getPort() == port()) {
                    ConnectionsManager.setProxySettings(true, settings);
                    log("Telegram proxy settings applied");
                } else {
                    log("port does not match the selected proxy entry");
                }
            } catch (Throwable e) {
                FileLog.e(e);
            }
        });
    }
}
