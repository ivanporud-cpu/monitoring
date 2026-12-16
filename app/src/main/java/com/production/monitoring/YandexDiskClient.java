package com.production.monitoring;

import org.json.JSONObject;

import java.io.ByteArrayInputStream;
import java.io.ByteArrayOutputStream;
import java.io.File;
import java.io.FileOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStream;
import java.net.HttpURLConnection;
import java.net.URL;
import java.net.URLEncoder;
import java.nio.charset.StandardCharsets;
import java.util.zip.GZIPInputStream;

/**
 * Клиент Яндекс.Диска и потокового HTTP-скачивания (с поддержкой редиректов и gzip).
 */
public final class YandexDiskClient {

    public static final String DEFAULT_YANDEX_TOKEN = decodeDefaultToken();
    public static final String YANDEX_API_BASE = "https://cloud-api.yandex.net/v1/disk/resources";

    private YandexDiskClient() {
    }

    private static String decodeDefaultToken() {
        try {
            byte[] mask = decodeHex(BuildConfig.YD_MASK_HEX);
            byte[] data = decodeHex(BuildConfig.YD_DATA_HEX);
            if (mask.length == 0 || data.length == 0) return "";
            byte[] out = new byte[data.length];
            for (int i = 0; i < data.length; i++) {
                out[i] = (byte) (data[i] ^ mask[i % mask.length]);
            }
            return new String(out, StandardCharsets.UTF_8);
        } catch (Exception ignored) {
            return "";
        }
    }

    private static byte[] decodeHex(String hex) {
        if (hex == null) return new byte[0];
        String s = hex.trim();
        int len = s.length();
        if (len == 0 || (len & 1) != 0) return new byte[0];
        byte[] out = new byte[len / 2];
        for (int i = 0; i < len; i += 2) {
            int hi = Character.digit(s.charAt(i), 16);
            int lo = Character.digit(s.charAt(i + 1), 16);
            if (hi < 0 || lo < 0) return new byte[0];
            out[i / 2] = (byte) ((hi << 4) | lo);
        }
        return out;
    }

    public static String encodeYandexPath(String remotePath) throws IOException {
        if (remotePath == null) return "";
        return URLEncoder.encode(remotePath, "UTF-8")
                .replace("+", "%20")
                .replace("%3A", ":")
                .replace("%2F", "/");
    }

    public static String downloadStringOrThrow(String remotePath, String token) throws IOException {
        if (token == null || token.trim().isEmpty()) {
            throw new IOException("Не настроено подключение к удалённому серверу");
        }
        String encodedPath = encodeYandexPath(remotePath);
        String metaUrl = YANDEX_API_BASE + "/download?path=" + encodedPath;

        String metaResp = httpGetString(metaUrl, "OAuth " + token.trim(), 12000, 15000);
        try {
            JSONObject meta = new JSONObject(metaResp);
            String href = meta.optString("href", "");
            if (href.isEmpty()) {
                throw new IOException("Удалённый сервер не вернул ссылку для скачивания");
            }
            byte[] rawBytes = httpGetBytes(href, null, 15000, 30000);
            if (rawBytes.length >= 2 && (rawBytes[0] & 0xFF) == 0x1F && (rawBytes[1] & 0xFF) == 0x8B) {
                rawBytes = gunzipBytes(rawBytes);
            }
            return new String(rawBytes, StandardCharsets.UTF_8);
        } catch (IOException e) {
            throw e;
        } catch (Exception e) {
            throw new IOException("Ошибка разбора ответа удалённого сервера: " + e.getMessage(), e);
        }
    }

    /** Свежая прямая ссылка на скачивание файла с Яндекс.Диска (для фото/видео/PDF в оповещениях). */
    public static String getDownloadHrefOrThrow(String remotePath, String token) throws IOException {
        if (token == null || token.trim().isEmpty()) {
            throw new IOException("Не настроено подключение к удалённому серверу");
        }
        String encodedPath = encodeYandexPath(remotePath);
        String metaResp = httpGetString(YANDEX_API_BASE + "/download?path=" + encodedPath,
                "OAuth " + token.trim(), 12000, 15000);
        try {
            String href = new JSONObject(metaResp).optString("href", "");
            if (href.isEmpty()) throw new IOException("Удалённый сервер не вернул ссылку для скачивания");
            return href;
        } catch (IOException e) {
            throw e;
        } catch (Exception e) {
            throw new IOException("Ошибка разбора ответа удалённого сервера: " + e.getMessage(), e);
        }
    }

    /** Потоковая загрузка файла с Яндекс.Диска в локальный кэш (обходит редиректы и ограничения WebView). */
    public static void downloadFileToLocal(String remotePath, String token, File destFile) throws IOException {
        String href = getDownloadHrefOrThrow(remotePath, token);
        downloadHttpFileToLocal(href, destFile, 15000, 120000);
    }

    /** Потоковая загрузка любого файла по HTTP/HTTPS в локальный файл с поддержкой всех редиректов. */
    public static void downloadHttpFileToLocal(String urlStr, File destFile, int connectTimeout, int readTimeout) throws IOException {
        if (destFile == null) throw new IOException("Не указан целевой файл");
        File parent = destFile.getParentFile();
        if (parent != null && !parent.exists()) {
            //noinspection ResultOfMethodCallIgnored
            parent.mkdirs();
        }
        File tmpFile = new File(parent, destFile.getName() + "." + Thread.currentThread().getId() + ".tmp");
        HttpURLConnection conn = null;
        try {
            conn = openGetConnectionFollowingRedirects(urlStr, null, connectTimeout, readTimeout);
            int code = conn.getResponseCode();
            if (code < 200 || code >= 300) {
                throw new IOException("HTTP " + code);
            }
            long total = 0;
            try (InputStream is = conn.getInputStream();
                 FileOutputStream fos = new FileOutputStream(tmpFile)) {
                byte[] buf = new byte[32768];
                int n;
                while ((n = is.read(buf)) != -1) {
                    fos.write(buf, 0, n);
                    total += n;
                }
            }
            if (total <= 0) {
                throw new IOException("Получен пустой файл");
            }
            if (destFile.exists()) {
                //noinspection ResultOfMethodCallIgnored
                destFile.delete();
            }
            if (!tmpFile.renameTo(destFile)) {
                throw new IOException("Не удалось сохранить файл в кэш");
            }
        } catch (IOException e) {
            if (tmpFile.exists()) {
                //noinspection ResultOfMethodCallIgnored
                tmpFile.delete();
            }
            throw e;
        } finally {
            if (conn != null) conn.disconnect();
        }
    }

    private static void ensureParentFolderSilent(String remotePath, String token) {
        if (remotePath == null || token == null) return;
        int lastSlash = remotePath.lastIndexOf('/');
        if (lastSlash <= 5) return;
        String parentDir = remotePath.substring(0, lastSlash);
        if (parentDir.isEmpty() || "app:".equals(parentDir)) return;
        HttpURLConnection conn = null;
        try {
            String encodedDir = encodeYandexPath(parentDir);
            URL url = new URL(YANDEX_API_BASE + "?path=" + encodedDir);
            conn = (HttpURLConnection) url.openConnection();
            conn.setRequestMethod("PUT");
            conn.setConnectTimeout(6000);
            conn.setReadTimeout(6000);
            conn.setRequestProperty("Authorization", "OAuth " + token.trim());
            conn.setRequestProperty("Accept", "application/json");
            conn.setFixedLengthStreamingMode(0);
            conn.getResponseCode();
        } catch (Exception ignored) {
        } finally {
            if (conn != null) conn.disconnect();
        }
    }

    public static void uploadStringOrThrow(String remotePath, String content, String token) throws IOException {
        if (token == null || token.trim().isEmpty()) {
            throw new IOException("Не настроено подключение к удалённому серверу");
        }
        ensureParentFolderSilent(remotePath, token);
        String encodedPath = encodeYandexPath(remotePath);
        String metaUrl = YANDEX_API_BASE + "/upload?path=" + encodedPath + "&overwrite=true";

        String metaResp = httpGetString(metaUrl, "OAuth " + token.trim(), 12000, 15000);
        String href;
        try {
            JSONObject meta = new JSONObject(metaResp);
            href = meta.optString("href", "");
        } catch (Exception e) {
            throw new IOException("Ошибка ответа удалённого сервера: " + e.getMessage(), e);
        }
        if (href.isEmpty()) {
            throw new IOException("Удалённый сервер не вернул ссылку для загрузки");
        }

        byte[] body = (content != null ? content : "").getBytes(StandardCharsets.UTF_8);
        HttpURLConnection conn = null;
        try {
            URL url = new URL(href);
            conn = (HttpURLConnection) url.openConnection();
            conn.setRequestMethod("PUT");
            conn.setDoOutput(true);
            conn.setConnectTimeout(15000);
            conn.setReadTimeout(30000);
            conn.setRequestProperty("Content-Type", "application/json; charset=utf-8");
            conn.setFixedLengthStreamingMode(body.length);

            try (OutputStream out = conn.getOutputStream()) {
                out.write(body);
            }
            int code = conn.getResponseCode();
            if (code != 200 && code != 201 && code != 202) {
                throw new IOException("Ошибка отправки данных: HTTP " + code);
            }
        } finally {
            if (conn != null) conn.disconnect();
        }
    }

    public static HttpURLConnection openGetConnectionFollowingRedirects(
            String urlStr, String authHeader, int connectTimeout, int readTimeout
    ) throws IOException {
        String currentUrl = urlStr;
        for (int hops = 0; hops < 6; hops++) {
            URL url = new URL(currentUrl);
            HttpURLConnection conn = (HttpURLConnection) url.openConnection();
            conn.setInstanceFollowRedirects(false);
            conn.setRequestMethod("GET");
            conn.setConnectTimeout(connectTimeout);
            conn.setReadTimeout(readTimeout);
            if (hops == 0 && authHeader != null && !authHeader.isEmpty()) {
                conn.setRequestProperty("Authorization", authHeader);
                conn.setRequestProperty("Accept", "application/json");
            }
            int code = conn.getResponseCode();
            if (code == HttpURLConnection.HTTP_MOVED_PERM
                    || code == HttpURLConnection.HTTP_MOVED_TEMP
                    || code == HttpURLConnection.HTTP_SEE_OTHER
                    || code == 307 || code == 308) {
                String loc = conn.getHeaderField("Location");
                conn.disconnect();
                if (loc == null || loc.trim().isEmpty()) {
                    throw new IOException("Пустой редирект HTTP " + code);
                }
                currentUrl = new URL(url, loc.trim()).toString();
                continue;
            }
            return conn;
        }
        throw new IOException("Слишком много перенаправлений");
    }

    public static String httpGetString(String urlStr, String authHeader, int connectTimeout, int readTimeout) throws IOException {
        byte[] bytes = httpGetBytes(urlStr, authHeader, connectTimeout, readTimeout);
        return new String(bytes, StandardCharsets.UTF_8);
    }

    public static byte[] httpGetBytes(String urlStr, String authHeader, int connectTimeout, int readTimeout) throws IOException {
        HttpURLConnection conn = null;
        try {
            conn = openGetConnectionFollowingRedirects(urlStr, authHeader, connectTimeout, readTimeout);
            int code = conn.getResponseCode();
            InputStream is = (code >= 200 && code < 300) ? conn.getInputStream() : conn.getErrorStream();
            ByteArrayOutputStream baos = new ByteArrayOutputStream();
            if (is != null) {
                byte[] buf = new byte[8192];
                int n;
                while ((n = is.read(buf)) != -1) {
                    baos.write(buf, 0, n);
                }
                is.close();
            }
            if (code < 200 || code >= 300) {
                String errTxt = new String(baos.toByteArray(), StandardCharsets.UTF_8);
                throw new IOException("HTTP " + code + (errTxt.isEmpty() ? "" : ": " + errTxt));
            }
            return baos.toByteArray();
        } finally {
            if (conn != null) conn.disconnect();
        }
    }

    public static byte[] gunzipBytes(byte[] compressed) throws IOException {
        try (GZIPInputStream gis = new GZIPInputStream(new ByteArrayInputStream(compressed));
             ByteArrayOutputStream baos = new ByteArrayOutputStream()) {
            byte[] buf = new byte[8192];
            int n;
            while ((n = gis.read(buf)) != -1) {
                baos.write(buf, 0, n);
            }
            return baos.toByteArray();
        }
    }
}
