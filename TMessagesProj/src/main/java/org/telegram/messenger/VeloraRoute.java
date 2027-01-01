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

    private static String networkDescription() {
        try {
            final android.net.ConnectivityManager cm = (android.net.ConnectivityManager) ApplicationLoader.applicationContext.getSystemService(android.content.Context.CONNECTIVITY_SERVICE);
            boolean vpn = false;
            String transport = "нет сети";
            for (android.net.Network network : cm.getAllNetworks()) {
                final android.net.NetworkCapabilities caps = cm.getNetworkCapabilities(network);
                if (caps == null) {
                    continue;
                }
                if (caps.hasTransport(android.net.NetworkCapabilities.TRANSPORT_VPN)) {
                    vpn = true;
                } else if (caps.hasTransport(android.net.NetworkCapabilities.TRANSPORT_WIFI)) {
                    transport = "Wi-Fi";
                } else if (caps.hasTransport(android.net.NetworkCapabilities.TRANSPORT_CELLULAR)) {
                    transport = "мобильная сеть";
                }
            }
            return transport + (vpn ? ", СИСТЕМНЫЙ VPN ВКЛЮЧЁН (проверка «без VPN» невозможна)" : ", системный VPN выключен");
        } catch (Throwable e) {
            return "неизвестно";
        }
    }

    /** Opens a TCP connection through the tunnel, sends a request and waits for any reply byte. */
    private static String socksReadProbe(String host, int port, int timeoutMs) {
        final long start = System.currentTimeMillis();
        try (Socket socket = new Socket(new java.net.Proxy(java.net.Proxy.Type.SOCKS, new InetSocketAddress(VeloraVless.HOST, VeloraVless.port())))) {
            socket.connect(new InetSocketAddress(host, port), timeoutMs);
            socket.setSoTimeout(timeoutMs);
            socket.getOutputStream().write(("GET / HTTP/1.0\r\nHost: " + host + "\r\n\r\n").getBytes("UTF-8"));
            socket.getOutputStream().flush();
            final int b = socket.getInputStream().read();
            return b >= 0 ? "есть (" + (System.currentTimeMillis() - start) + " мс)" : "соединение закрыто сервером";
        } catch (java.net.SocketTimeoutException e) {
            return "нет ответа за " + timeoutMs / 1000 + " с";
        } catch (Throwable e) {
            return "ошибка (" + e.getClass().getSimpleName() + ")";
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
            sb.append("Сеть: ").append(networkDescription()).append('\n');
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
                    final long serverMs = VeloraVless.probeServerTcp();
                    sb.append("Связь до сервера VLESS (TCP): ").append(serverMs >= 0 ? serverMs + " мс" : "нет").append('\n');
                    sb.append("Сервер Telegram через туннель, ответ: ").append(socksReadProbe("149.154.167.51", 80, 8000)).append('\n');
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
