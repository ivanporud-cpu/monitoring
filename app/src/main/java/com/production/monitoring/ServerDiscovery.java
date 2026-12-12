package com.production.monitoring;

import android.content.Context;
import android.content.SharedPreferences;
import android.net.ConnectivityManager;
import android.net.Network;
import android.net.NetworkCapabilities;

import org.json.JSONObject;

import java.io.BufferedReader;
import java.io.InputStreamReader;
import java.net.HttpURLConnection;
import java.net.Inet4Address;
import java.net.InetAddress;
import java.net.InetSocketAddress;
import java.net.NetworkInterface;
import java.net.Socket;
import java.net.URL;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.Collections;
import java.util.Enumeration;
import java.util.List;
import java.util.Locale;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.TimeUnit;

/**
 * Автопоиск локального сервера МСК-Технологии по подсети (порт 5000) и проверка Wi-Fi/LAN.
 */
public final class ServerDiscovery {

    public static final String KEY_SERVER_URL = "server_url";
    public static final int SCAN_PORT = 5000;
    public static final int SOCKET_TIMEOUT_MS = 280;
    public static final int VERIFY_TIMEOUT_MS = 900;
    public static final String FALLBACK_SUBNET = "192.168.57.";

    private ServerDiscovery() {
    }

    public static boolean isWifiOrLanConnected(Context ctx) {
        if (ctx == null) {
            return getLocalSubnetPrefix() != null;
        }
        try {
            ConnectivityManager cm = (ConnectivityManager) ctx.getSystemService(Context.CONNECTIVITY_SERVICE);
            if (cm != null) {
                Network[] networks = cm.getAllNetworks();
                if (networks != null) {
                    for (Network net : networks) {
                        NetworkCapabilities caps = cm.getNetworkCapabilities(net);
                        if (caps != null && (caps.hasTransport(NetworkCapabilities.TRANSPORT_WIFI)
                                || caps.hasTransport(NetworkCapabilities.TRANSPORT_ETHERNET))) {
                            return true;
                        }
                    }
                    return false;
                }
            }
        } catch (Exception ignored) {
        }
        return getLocalSubnetPrefix() != null;
    }

    public static List<String> findWorkingServers(SharedPreferences prefs, boolean forceFullScan) {
        return findWorkingServers(null, prefs, forceFullScan);
    }

    public static List<String> findWorkingServers(Context ctx, SharedPreferences prefs, boolean forceFullScan) {
        if (ctx != null && !isWifiOrLanConnected(ctx)) {
            return Collections.emptyList();
        }
        String localPrefix = getLocalSubnetPrefix();
        if (localPrefix == null) {
            return Collections.emptyList();
        }

        String savedUrl = normalizeBaseUrl(prefs.getString(KEY_SERVER_URL, ""));
        if (!forceFullScan && !savedUrl.isEmpty()) {
            if (isMonitoringServer(savedUrl, VERIFY_TIMEOUT_MS)) {
                return Collections.singletonList(savedUrl);
            }
        }

        List<String> verified = scanAndVerifySubnet(localPrefix);
        if (verified.isEmpty() && !FALLBACK_SUBNET.equals(localPrefix)) {
            verified = scanAndVerifySubnet(FALLBACK_SUBNET);
        }

        if (verified.size() == 1) {
            String found = verified.get(0);
            if (!found.equals(savedUrl)) {
                prefs.edit().putString(KEY_SERVER_URL, found).apply();
            }
        }
        return verified;
    }

    public static String getLocalSubnetPrefix() {
        String fallbackPrefix = null;
        try {
            Enumeration<NetworkInterface> interfaces = NetworkInterface.getNetworkInterfaces();
            while (interfaces != null && interfaces.hasMoreElements()) {
                NetworkInterface nif = interfaces.nextElement();
                if (!nif.isUp() || nif.isLoopback()) continue;
                String name = nif.getName() == null ? "" : nif.getName().toLowerCase(Locale.US);
                if (name.startsWith("tun") || name.startsWith("ppp") || name.startsWith("rmnet")
                        || name.startsWith("ccmni") || name.startsWith("dummy")) {
                    continue;
                }
                Enumeration<InetAddress> addrs = nif.getInetAddresses();
                while (addrs.hasMoreElements()) {
                    InetAddress addr = addrs.nextElement();
                    if (addr instanceof Inet4Address && addr.isSiteLocalAddress()) {
                        String host = addr.getHostAddress();
                        if (host != null) {
                            int lastDot = host.lastIndexOf('.');
                            if (lastDot > 0) {
                                String prefix = host.substring(0, lastDot + 1);
                                if (name.startsWith("wlan") || name.startsWith("wifi")) {
                                    return prefix;
                                }
                                if (fallbackPrefix == null) {
                                    fallbackPrefix = prefix;
                                }
                            }
                        }
                    }
                }
            }
        } catch (Exception ignored) {
        }
        return fallbackPrefix;
    }

    public static List<String> scanAndVerifySubnet(String prefix) {
        final List<String> openUrls = Collections.synchronizedList(new ArrayList<>());
        ExecutorService pool = Executors.newFixedThreadPool(64);
        try {
            for (int i = 1; i <= 254; i++) {
                final String ip = prefix + i;
                pool.submit(() -> {
                    try (Socket socket = new Socket()) {
                        socket.connect(new InetSocketAddress(ip, SCAN_PORT), SOCKET_TIMEOUT_MS);
                        openUrls.add("http://" + ip + ":" + SCAN_PORT + "/");
                    } catch (Exception ignored) {
                    }
                });
            }
            pool.shutdown();
            try {
                if (!pool.awaitTermination(5, TimeUnit.SECONDS)) {
                    pool.shutdownNow();
                }
            } catch (InterruptedException ignored) {
                pool.shutdownNow();
            }
        } finally {
            pool.shutdownNow();
        }

        List<String> candidates;
        synchronized (openUrls) {
            candidates = new ArrayList<>(openUrls);
        }
        Collections.sort(candidates);
        List<String> verified = new ArrayList<>();
        for (String candidate : candidates) {
            if (isMonitoringServer(candidate, VERIFY_TIMEOUT_MS)) {
                verified.add(candidate);
            }
        }
        return verified;
    }

    public static boolean isMonitoringServer(String baseUrl, int timeoutMs) {
        HttpURLConnection conn = null;
        try {
            String normalized = normalizeBaseUrl(baseUrl);
            if (normalized.isEmpty()) return false;
            URL url = new URL(normalized + "api/files");
            conn = (HttpURLConnection) url.openConnection();
            conn.setRequestMethod("GET");
            conn.setConnectTimeout(timeoutMs);
            conn.setReadTimeout(timeoutMs);

            if (conn.getResponseCode() != 200) return false;

            StringBuilder sb = new StringBuilder();
            try (BufferedReader br = new BufferedReader(
                    new InputStreamReader(conn.getInputStream(), StandardCharsets.UTF_8))) {
                String line;
                while ((line = br.readLine()) != null) sb.append(line);
            }
            JSONObject json = new JSONObject(sb.toString());
            return json.has("items") || json.has("current_path");
        } catch (Exception e) {
            return false;
        } finally {
            if (conn != null) conn.disconnect();
        }
    }

    public static String normalizeBaseUrl(String raw) {
        if (raw == null) return "";
        String u = raw.trim();
        if (u.isEmpty()) return "";
        if (!u.startsWith("http://") && !u.startsWith("https://")) {
            u = "http://" + u;
        }
        if (!u.endsWith("/")) {
            u = u + "/";
        }
        return u;
    }

    public static String displayUrl(String raw) {
        String u = normalizeBaseUrl(raw);
        if (u.endsWith("/")) {
            return u.substring(0, u.length() - 1);
        }
        return u;
    }
}
