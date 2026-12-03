package com.production.monitoring;

import android.content.Context;
import android.webkit.WebResourceResponse;

import java.io.InputStream;
import java.net.URLDecoder;
import java.util.HashMap;
import java.util.Locale;
import java.util.Map;

/**
 * Перехватывает запросы WebView к локальным модулям (CSS, JS, визуализатор)
 * и отдаёт их напрямую из APK assets/ — работает мгновенно и без сети.
 */
public final class LocalAssetInterceptor {

    private LocalAssetInterceptor() {
    }

    public static WebResourceResponse intercept(Context context, String rawPath) {
        if (context == null || rawPath == null || rawPath.isEmpty()) {
            return null;
        }
        try {
            String path = rawPath;
            int qPos = path.indexOf('?');
            if (qPos >= 0) {
                path = path.substring(0, qPos);
            }
            int hPos = path.indexOf('#');
            if (hPos >= 0) {
                path = path.substring(0, hPos);
            }
            path = URLDecoder.decode(path, "UTF-8");
            while (path.startsWith("/")) {
                path = path.substring(1);
            }
            if (path.isEmpty() || path.contains("..") || path.contains("\\")) {
                return null;
            }
            if (!isAllowedAssetPath(path)) {
                return null;
            }

            InputStream is = context.getAssets().open(path);
            String mime = guessMimeType(path);
            String encoding = isTextMime(mime) ? "UTF-8" : null;

            Map<String, String> headers = new HashMap<>();
            headers.put("Access-Control-Allow-Origin", "*");
            headers.put("Cache-Control", "no-store, no-cache, must-revalidate, max-age=0");
            headers.put("Pragma", "no-cache");
            headers.put("Expires", "0");

            return new WebResourceResponse(mime, encoding, 200, "OK", headers, is);
        } catch (Exception ignored) {
            return null;
        }
    }

    private static boolean isAllowedAssetPath(String assetPath) {
        return assetPath.startsWith("css/")
                || assetPath.startsWith("js/")
                || assetPath.startsWith("visualizer/")
                || "frame_visualizer-v7.html".equals(assetPath);
    }

    private static boolean isTextMime(String mime) {
        return mime.startsWith("text/")
                || "application/javascript".equals(mime)
                || "application/json".equals(mime)
                || "image/svg+xml".equals(mime);
    }

    private static String guessMimeType(String path) {
        String low = path.toLowerCase(Locale.ROOT);
        if (low.endsWith(".css")) return "text/css";
        if (low.endsWith(".js")) return "application/javascript";
        if (low.endsWith(".html") || low.endsWith(".htm")) return "text/html";
        if (low.endsWith(".json")) return "application/json";
        if (low.endsWith(".svg")) return "image/svg+xml";
        if (low.endsWith(".png")) return "image/png";
        if (low.endsWith(".jpg") || low.endsWith(".jpeg")) return "image/jpeg";
        if (low.endsWith(".webp")) return "image/webp";
        return "application/octet-stream";
    }
}
