package org.telegram.messenger;

import org.telegram.tgnet.ConnectionsManager;
import org.telegram.utils.proxy.ProxySettings;

import java.net.InetSocketAddress;
import java.net.Socket;

import io.github.valnesfjord.tgwsproxyrs.NativeProxy;

/** Human-readable description of how the app currently reaches Telegram, plus a one-tap self test. */
public class VeloraRoute {

    public interface Result {
        void done(String report);
    }

    public static String routeKind() {
        final SharedConfig.ProxyInfo proxy = SharedConfig.currentProxy;
        if (!SharedConfig.isProxyEnabled() || proxy == null) {
            return "напрямую";
        }
        final ProxySettings s = proxy.settings;
        if (s.getType() == ProxySettings.Type.SOCKS5 && VeloraVless.HOST.equals(s.getAddress()) && s.getPort() == VeloraVless.port()) {
            return "VLESS";
        }
        if (s.getType() == ProxySettings.Type.MTPROTO && VeloraVless.HOST.equals(s.getAddress())) {
            return "встроенный прокси";
        }
        return "прокси " + s.getAddress() + ":" + s.getPort();
    }

    public static String connectionState(int account) {
        switch (ConnectionsManager.getInstance(account).getConnectionState()) {
            case ConnectionsManager.ConnectionStateConnected:
                return "подключено";
            case ConnectionsManager.ConnectionStateConnectingToProxy:
                return "подключение к прокси…";
            case ConnectionsManager.ConnectionStateWaitingForNetwork:
                return "нет сети";
            case ConnectionsManager.ConnectionStateUpdating:
                return "обновление…";
            default:
                return "подключение…";
        }
    }

    public static String describe(int account) {
        return routeKind() + " · " + connectionState(account);
    }

    private static String tcpProbe(String host, int port, int timeoutMs) {
        final long start = System.currentTimeMillis();
        try (Socket socket = new Socket()) {
            socket.connect(new InetSocketAddress(host, port), timeoutMs);
            return "доступен (" + (System.currentTimeMillis() - start) + " мс)";
        } catch (Throwable e) {
            return "недоступен";
        }
    }

    /** Real end-to-end check: an HTTPS request to a Telegram host through the tunnel's SOCKS5. */
    private static String socksProbe(String url, int timeoutMs) {
        final long start = System.currentTimeMillis();
        try {
            final java.net.Proxy proxy = new java.net.Proxy(java.net.Proxy.Type.SOCKS, new InetSocketAddress(VeloraVless.HOST, VeloraVless.port()));
            final java.net.HttpURLConnection connection = (java.net.HttpURLConnection) new java.net.URL(url).openConnection(proxy);
            connection.setConnectTimeout(timeoutMs);
            connection.setReadTimeout(timeoutMs);
            connection.setRequestMethod("HEAD");
            connection.setInstanceFollowRedirects(false);
            final int code = connection.getResponseCode();
            return "ответил " + code + " (" + (System.currentTimeMillis() - start) + " мс)";
        } catch (Throwable e) {
            return "нет ответа (" + e.getClass().getSimpleName() + ")";
        }
    }

    /** Runs the checks on a background thread and reports on the UI thread. No secrets are included. */
    public static void runDiagnostics(int account, Result result) {
        new Thread(() -> {
            final StringBuilder sb = new StringBuilder();
            sb.append("Маршрут: ").append(describe(account)).append('\n');
            try {
                if (VeloraVless.isConfigured()) {
                    sb.append("VLESS-туннель: ").append(VeloraVless.isRunning() ? "запущен" : "не запущен").append('\n');
                    if (VeloraVless.isRunning()) {
                        final long ms = VeloraVless.measureDelay();
                        sb.append("Задержка через туннель: ").append(ms >= 0 ? ms + " мс" : "нет ответа").append('\n');
                    }
                } else {
                    sb.append("VLESS-туннель: не настроен\n");
                }
                boolean builtin = false;
                try {
                    builtin = NativeProxy.load() && NativeProxy.nativeIsRunning();
                } catch (Throwable ignored) {
                }
                if (VeloraVless.isConfigured() && VeloraVless.isRunning()) {
                    sb.append("Звонки и видеозвонки: ").append("VLESS".equals(routeKind()) ? "через туннель VLESS (TCP)" : "туннель не выбран как маршрут").append('\n');
                    sb.append("Сайт Telegram через туннель: ").append(socksProbe("https://core.telegram.org/", 9000)).append('\n');
                }
                sb.append("Встроенный прокси: ").append(builtin ? "запущен" : "не запущен").append('\n');
                sb.append("Прямой доступ к серверу Telegram: ").append(tcpProbe("149.154.167.51", 443, 3000)).append('\n');
                sb.append("Интернет (1.1.1.1:443): ").append(tcpProbe("1.1.1.1", 443, 3000)).append('\n');
            } catch (Throwable e) {
                sb.append("Ошибка проверки: ").append(e).append('\n');
            }
            AndroidUtilities.runOnUIThread(() -> result.done(sb.toString().trim()));
        }, "velora-diagnostics").start();
    }
}
