package com.production.monitoring;

import android.content.Context;
import android.graphics.Bitmap;
import android.graphics.BitmapFactory;
import android.graphics.Canvas;
import android.graphics.Color;
import android.graphics.ImageDecoder;
import android.graphics.pdf.PdfRenderer;
import android.os.Build;
import android.os.ParcelFileDescriptor;
import android.webkit.WebResourceResponse;

import org.json.JSONArray;
import org.json.JSONObject;

import java.io.ByteArrayInputStream;
import java.io.File;
import java.io.FileInputStream;
import java.io.FileOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.net.URLDecoder;
import java.net.URLEncoder;
import java.nio.charset.StandardCharsets;
import java.util.HashMap;
import java.util.HashSet;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.ConcurrentHashMap;

/**
 * Нативный кэш медиа оповещений (фото, видео с поддержкой HTTP Range 206, рендер PDF в JPEG).
 */
public class BannerMediaCacheManager {

    public static final String BANNER_CACHE_URL_PREFIX = "/__banner_cache__/";

    private final Context context;
    private final boolean isAndroidTvDevice;
    private final ConcurrentHashMap<String, Object> bannerFileLocks = new ConcurrentHashMap<>();

    public BannerMediaCacheManager(Context context, boolean isAndroidTvDevice) {
        this.context = context.getApplicationContext();
        this.isAndroidTvDevice = isAndroidTvDevice;
    }

    private File getBannerCacheDir() {
        File dir = new File(context.getCacheDir(), "banner_media_cache");
        if (!dir.exists()) {
            //noinspection ResultOfMethodCallIgnored
            dir.mkdirs();
        }
        return dir;
    }

    /** Возвращает локальный файл кэша по внутреннему URL /__banner_cache__/... для нативного ТВ-экрана. */
    public File resolveCacheFileFromUrl(String cacheUrl) {
        if (cacheUrl == null || !cacheUrl.startsWith(BANNER_CACHE_URL_PREFIX)) {
            return null;
        }
        try {
            String rawTail = cacheUrl.substring(BANNER_CACHE_URL_PREFIX.length());
            int qPos = rawTail.indexOf('?');
            if (qPos >= 0) rawTail = rawTail.substring(0, qPos);
            String decoded = URLDecoder.decode(rawTail, "UTF-8");
            String safeName = new File(decoded).getName();
            if (safeName.isEmpty() || safeName.contains("..")) return null;
            File f = new File(getBannerCacheDir(), safeName);
            return (f.isFile() && f.length() > 0) ? f : null;
        } catch (Exception ignored) {
            return null;
        }
    }

    private static String sanitizeBannerCacheName(String rawName) {
        String n = (rawName != null) ? rawName.trim() : "";
        int slash = Math.max(n.lastIndexOf('/'), n.lastIndexOf('\\'));
        if (slash >= 0) n = n.substring(slash + 1);
        int q = n.indexOf('?');
        if (q >= 0) n = n.substring(0, q);
        n = n.replaceAll("[^\\p{L}\\p{N}._-]+", "_").replaceAll("^[._]+", "");
        if (n.isEmpty()) n = "media_" + System.currentTimeMillis();
        if (n.length() > 110) {
            int dot = n.lastIndexOf('.');
            String ext = (dot > 0 && dot >= n.length() - 8) ? n.substring(dot) : "";
            n = n.substring(0, 100) + ext;
        }
        return n;
    }

    private static String guessBannerMimeType(String fileName) {
        String low = (fileName != null) ? fileName.toLowerCase(Locale.ROOT) : "";
        if (low.endsWith(".jpg") || low.endsWith(".jpeg") || low.endsWith(".jfif")) return "image/jpeg";
        if (low.endsWith(".png")) return "image/png";
        if (low.endsWith(".gif")) return "image/gif";
        if (low.endsWith(".webp")) return "image/webp";
        if (low.endsWith(".bmp")) return "image/bmp";
        if (low.endsWith(".svg")) return "image/svg+xml";
        if (low.endsWith(".heic")) return "image/heic";
        if (low.endsWith(".heif")) return "image/heif";
        if (low.endsWith(".avif")) return "image/avif";
        if (low.endsWith(".tif") || low.endsWith(".tiff")) return "image/tiff";
        if (low.endsWith(".ico")) return "image/x-icon";
        if (low.endsWith(".mp4") || low.endsWith(".m4v")) return "video/mp4";
        if (low.endsWith(".webm")) return "video/webm";
        if (low.endsWith(".mov")) return "video/quicktime";
        if (low.endsWith(".mkv")) return "video/x-matroska";
        if (low.endsWith(".avi")) return "video/x-msvideo";
        if (low.endsWith(".3gp")) return "video/3gpp";
        if (low.endsWith(".3g2")) return "video/3gpp2";
        if (low.endsWith(".ogv") || low.endsWith(".ogg")) return "video/ogg";
        if (low.endsWith(".ts") || low.endsWith(".mts")) return "video/mp2t";
        if (low.endsWith(".wmv")) return "video/x-ms-wmv";
        if (low.endsWith(".flv")) return "video/x-flv";
        if (low.endsWith(".mpg") || low.endsWith(".mpeg")) return "video/mpeg";
        if (low.endsWith(".pdf")) return "application/pdf";
        return "application/octet-stream";
    }

    private static String makeBannerCacheUrl(String fileName) {
        try {
            return BANNER_CACHE_URL_PREFIX + URLEncoder.encode(fileName, "UTF-8").replace("+", "%20");
        } catch (Exception e) {
            return BANNER_CACHE_URL_PREFIX + fileName;
        }
    }

    private static final class BoundedInputStream extends InputStream {
        private final InputStream delegate;
        private long remaining;

        BoundedInputStream(InputStream delegate, long maxBytes) {
            this.delegate = delegate;
            this.remaining = Math.max(0L, maxBytes);
        }

        @Override
        public int read() throws IOException {
            if (remaining <= 0) return -1;
            int b = delegate.read();
            if (b != -1) remaining--;
            return b;
        }

        @Override
        public int read(byte[] b, int off, int len) throws IOException {
            if (remaining <= 0) return -1;
            int toRead = (int) Math.min(len, remaining);
            int n = delegate.read(b, off, toRead);
            if (n > 0) remaining -= n;
            return n;
        }

        @Override
        public void close() throws IOException {
            delegate.close();
        }
    }

    public WebResourceResponse interceptRequest(String path, String method, Map<String, String> reqHeaders) {
        if (path == null || !path.startsWith(BANNER_CACHE_URL_PREFIX)) {
            return null;
        }
        try {
            String rawTail = path.substring(BANNER_CACHE_URL_PREFIX.length());
            int qPos = rawTail.indexOf('?');
            if (qPos >= 0) rawTail = rawTail.substring(0, qPos);
            String decoded = URLDecoder.decode(rawTail, "UTF-8");
            String safeName = new File(decoded).getName();
            if (safeName.isEmpty() || safeName.contains("..")) return null;

            File target = new File(getBannerCacheDir(), safeName);
            if (!target.isFile() || target.length() <= 0) return null;

            String mime = guessBannerMimeType(safeName);
            boolean isVideo = mime.startsWith("video/");
            boolean isHead = "HEAD".equalsIgnoreCase(method);
            long fileLen = target.length();

            String rangeHeader = null;
            if (reqHeaders != null) {
                for (Map.Entry<String, String> e : reqHeaders.entrySet()) {
                    if (e.getKey() != null && "range".equalsIgnoreCase(e.getKey())) {
                        rangeHeader = e.getValue();
                        break;
                    }
                }
            }

            Map<String, String> respHeaders = new HashMap<>();
            respHeaders.put("Accept-Ranges", "bytes");
            respHeaders.put("Access-Control-Allow-Origin", "*");
            if (isVideo) {
                respHeaders.put("Cache-Control", "no-store, no-cache, must-revalidate");
                respHeaders.put("Pragma", "no-cache");
            } else {
                respHeaders.put("Cache-Control", "public, max-age=86400");
            }

            if (isHead) {
                respHeaders.put("Content-Length", String.valueOf(fileLen));
                return new WebResourceResponse(
                        mime, null, 200, "OK", respHeaders,
                        new ByteArrayInputStream(new byte[0])
                );
            }

            if (rangeHeader != null && rangeHeader.toLowerCase(Locale.ROOT).startsWith("bytes=")) {
                String spec = rangeHeader.substring(6).trim();
                int comma = spec.indexOf(',');
                if (comma >= 0) spec = spec.substring(0, comma).trim();
                int dash = spec.indexOf('-');
                if (dash >= 0) {
                    String sStart = spec.substring(0, dash).trim();
                    String sEnd = spec.substring(dash + 1).trim();
                    long start = 0;
                    long end = fileLen - 1;
                    if (sStart.isEmpty() && !sEnd.isEmpty()) {
                        long suffix = Long.parseLong(sEnd);
                        start = Math.max(0L, fileLen - suffix);
                    } else {
                        if (!sStart.isEmpty()) start = Long.parseLong(sStart);
                        if (!sEnd.isEmpty()) end = Math.min(fileLen - 1, Long.parseLong(sEnd));
                    }
                    if (start < 0) start = 0;
                    if (start >= fileLen) {
                        respHeaders.put("Content-Range", "bytes */" + fileLen);
                        respHeaders.put("Content-Length", "0");
                        return new WebResourceResponse(
                                mime, null, 416, "Range Not Satisfiable", respHeaders,
                                new ByteArrayInputStream(new byte[0])
                        );
                    }
                    if (end < start) end = fileLen - 1;
                    long contentLen = end - start + 1;

                    FileInputStream fis = new FileInputStream(target);
                    try {
                        fis.getChannel().position(start);
                    } catch (IOException seekErr) {
                        try { fis.close(); } catch (Exception ignored) {}
                        throw seekErr;
                    }
                    respHeaders.put("Content-Range", "bytes " + start + "-" + end + "/" + fileLen);
                    respHeaders.put("Content-Length", String.valueOf(contentLen));
                    return new WebResourceResponse(
                            mime, null, 206, "Partial Content", respHeaders,
                            new BoundedInputStream(fis, contentLen)
                    );
                }
            }

            respHeaders.put("Content-Length", String.valueOf(fileLen));
            return new WebResourceResponse(
                    mime, null, 200, "OK", respHeaders,
                    new FileInputStream(target)
            );
        } catch (Exception ignored) {
            return null;
        }
    }

    private File transcodeExoticImageIfNeeded(File rawFile) {
        String low = rawFile.getName().toLowerCase(Locale.ROOT);
        boolean needsConvert = low.endsWith(".heic") || low.endsWith(".heif")
                || low.endsWith(".tif") || low.endsWith(".tiff")
                || low.endsWith(".bmp") || low.endsWith(".avif")
                || low.endsWith(".ico");
        if (!needsConvert) return rawFile;

        File converted = new File(getBannerCacheDir(), "img_" + rawFile.getName() + ".jpg");
        if (converted.isFile() && converted.length() > 0 && converted.lastModified() >= rawFile.lastModified()) {
            return converted;
        }
        Bitmap bmp = null;
        try {
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.P) {
                ImageDecoder.Source src = ImageDecoder.createSource(rawFile);
                bmp = ImageDecoder.decodeBitmap(src, (decoder, info, s) -> {
                    int w = info.getSize().getWidth();
                    int h = info.getSize().getHeight();
                    int maxDim = Math.max(w, h);
                    if (maxDim > 2048) {
                        float scale = 2048f / maxDim;
                        decoder.setTargetSize(Math.max(1, Math.round(w * scale)), Math.max(1, Math.round(h * scale)));
                    }
                    decoder.setAllocator(ImageDecoder.ALLOCATOR_SOFTWARE);
                });
            } else {
                BitmapFactory.Options opts = new BitmapFactory.Options();
                opts.inJustDecodeBounds = true;
                BitmapFactory.decodeFile(rawFile.getAbsolutePath(), opts);
                int maxDim = Math.max(opts.outWidth, opts.outHeight);
                int sample = 1;
                while (maxDim / sample > 2048) sample *= 2;
                opts.inJustDecodeBounds = false;
                opts.inSampleSize = sample;
                bmp = BitmapFactory.decodeFile(rawFile.getAbsolutePath(), opts);
            }
            if (bmp == null) return rawFile;

            File tmp = new File(getBannerCacheDir(), converted.getName() + ".tmp");
            try (FileOutputStream fos = new FileOutputStream(tmp)) {
                bmp.compress(Bitmap.CompressFormat.JPEG, 88, fos);
            }
            if (converted.exists()) {
                //noinspection ResultOfMethodCallIgnored
                converted.delete();
            }
            if (tmp.renameTo(converted)) {
                return converted;
            }
        } catch (Exception ignored) {
        } finally {
            if (bmp != null) {
                try { bmp.recycle(); } catch (Exception ignored) {}
            }
        }
        return rawFile;
    }

    private JSONArray renderPdfToCachedJpegs(File pdfFile) throws Exception {
        File cacheDir = getBannerCacheDir();
        String prefix = "pdf_" + Integer.toHexString(pdfFile.getName().hashCode()) + "_" + pdfFile.length() + "_";
        File manifest = new File(cacheDir, prefix + "manifest.json");

        if (manifest.isFile() && manifest.length() > 2) {
            try (FileInputStream fis = new FileInputStream(manifest)) {
                byte[] b = new byte[(int) manifest.length()];
                int r = fis.read(b);
                if (r > 0) {
                    JSONArray cachedArr = new JSONArray(new String(b, 0, r, StandardCharsets.UTF_8));
                    boolean allOk = cachedArr.length() > 0;
                    for (int i = 0; i < cachedArr.length(); i++) {
                        String u = cachedArr.optString(i, "");
                        String fn = URLDecoder.decode(u.replace(BANNER_CACHE_URL_PREFIX, ""), "UTF-8");
                        if (!new File(cacheDir, fn).isFile()) {
                            allOk = false;
                            break;
                        }
                    }
                    if (allOk) return cachedArr;
                }
            } catch (Exception ignored) {
            }
        }

        JSONArray pages = new JSONArray();
        try (ParcelFileDescriptor pfd = ParcelFileDescriptor.open(pdfFile, ParcelFileDescriptor.MODE_READ_ONLY);
             PdfRenderer renderer = new PdfRenderer(pfd)) {
            int totalPages = Math.min(renderer.getPageCount(), 40);
            int targetMaxWidth = isAndroidTvDevice ? 1920 : 1440;
            for (int i = 0; i < totalPages; i++) {
                PdfRenderer.Page page = renderer.openPage(i);
                Bitmap bmp = null;
                try {
                    int pw = Math.max(1, page.getWidth());
                    int ph = Math.max(1, page.getHeight());
                    float scale = Math.min(2.5f, (float) targetMaxWidth / (float) pw);
                    if (scale < 1.0f) scale = 1.0f;
                    int bw = Math.max(1, Math.round(pw * scale));
                    int bh = Math.max(1, Math.round(ph * scale));
                    if (bh > 2400) {
                        float s2 = 2400f / bh;
                        bw = Math.max(1, Math.round(bw * s2));
                        bh = 2400;
                    }
                    bmp = Bitmap.createBitmap(bw, bh, Bitmap.Config.ARGB_8888);
                    Canvas canvas = new Canvas(bmp);
                    canvas.drawColor(Color.WHITE);
                    page.render(bmp, null, null, PdfRenderer.Page.RENDER_MODE_FOR_DISPLAY);

                    String pageFileName = prefix + "p" + i + ".jpg";
                    File outPage = new File(cacheDir, pageFileName);
                    File tmpPage = new File(cacheDir, pageFileName + ".tmp");
                    try (FileOutputStream fos = new FileOutputStream(tmpPage)) {
                        bmp.compress(Bitmap.CompressFormat.JPEG, 86, fos);
                    }
                    if (outPage.exists()) {
                        //noinspection ResultOfMethodCallIgnored
                        outPage.delete();
                    }
                    if (tmpPage.renameTo(outPage)) {
                        pages.put(makeBannerCacheUrl(pageFileName));
                    }
                } finally {
                    if (bmp != null) {
                        try { bmp.recycle(); } catch (Exception ignored) {}
                    }
                    page.close();
                }
            }
        }
        if (pages.length() == 0) {
            throw new IOException("PDF не содержит страниц для отображения");
        }
        try (FileOutputStream fos = new FileOutputStream(manifest)) {
            fos.write(pages.toString().getBytes(StandardCharsets.UTF_8));
        } catch (Exception ignored) {
        }
        return pages;
    }

    public String prepareMedia(
            String name, String remotePath, String localUrl, String mediaType, String token, String activeBaseUrl
    ) throws Exception {
        String safeName = sanitizeBannerCacheName(
                (name != null && !name.trim().isEmpty())
                        ? name
                        : ((remotePath != null && !remotePath.trim().isEmpty()) ? remotePath : localUrl)
        );
        Object lock = bannerFileLocks.computeIfAbsent(safeName, k -> new Object());
        synchronized (lock) {
            File cacheDir = getBannerCacheDir();
            File rawFile = new File(cacheDir, safeName);

            if (!rawFile.isFile() || rawFile.length() <= 0) {
                Exception lastErr = null;
                boolean downloaded = false;

                if (localUrl != null && !localUrl.trim().isEmpty()) {
                    String resolved = localUrl.trim();
                    if (resolved.startsWith("/")) {
                        if (activeBaseUrl != null && !activeBaseUrl.isEmpty() && !activeBaseUrl.startsWith("http://localhost")) {
                            resolved = activeBaseUrl.replaceAll("/+$", "") + resolved;
                        } else {
                            resolved = "";
                        }
                    }
                    if (resolved.startsWith("http://") || resolved.startsWith("https://")) {
                        try {
                            YandexDiskClient.downloadHttpFileToLocal(resolved, rawFile, 4500, 45000);
                            downloaded = rawFile.isFile() && rawFile.length() > 0;
                        } catch (Exception e) {
                            lastErr = e;
                        }
                    }
                }

                if (!downloaded && remotePath != null && !remotePath.trim().isEmpty()) {
                    try {
                        YandexDiskClient.downloadFileToLocal(remotePath.trim(), token, rawFile);
                        downloaded = rawFile.isFile() && rawFile.length() > 0;
                    } catch (Exception e) {
                        lastErr = e;
                    }
                }

                if (!downloaded) {
                    throw new IOException(
                            "Не удалось загрузить файл: " + (lastErr != null ? lastErr.getMessage() : safeName)
                    );
                }
            }

            String low = safeName.toLowerCase(Locale.ROOT);
            String normType = (mediaType != null) ? mediaType.trim().toLowerCase(Locale.ROOT) : "";
            if (normType.isEmpty()) {
                if (low.endsWith(".pdf")) normType = "pdf";
                else if (guessBannerMimeType(safeName).startsWith("video/")) normType = "video";
                else normType = "image";
            }

            JSONObject result = new JSONObject();
            if ("pdf".equals(normType) || low.endsWith(".pdf")) {
                JSONArray pages = renderPdfToCachedJpegs(rawFile);
                result.put("type", "pdf_pages");
                result.put("pages", pages);
                result.put("pageCount", pages.length());
                result.put("url", pages.optString(0, ""));
            } else if ("video".equals(normType)) {
                result.put("type", "video");
                result.put("url", makeBannerCacheUrl(rawFile.getName()));
            } else {
                File readyImg = transcodeExoticImageIfNeeded(rawFile);
                result.put("type", "image");
                result.put("url", makeBannerCacheUrl(readyImg.getName()));
            }
            result.put("name", safeName);
            return result.toString();
        }
    }

    public void cleanupCache(String activeNamesJson) {
        try {
            Set<String> keepSafe = new HashSet<>();
            if (activeNamesJson != null && !activeNamesJson.trim().isEmpty()) {
                JSONArray arr = new JSONArray(activeNamesJson);
                for (int i = 0; i < arr.length(); i++) {
                    String s = sanitizeBannerCacheName(arr.optString(i, ""));
                    if (!s.isEmpty()) {
                        keepSafe.add(s);
                        keepSafe.add("img_" + s + ".jpg");
                    }
                }
            }
            File cacheDir = getBannerCacheDir();
            File[] files = cacheDir.listFiles();
            if (files == null) return;
            long now = System.currentTimeMillis();
            for (File f : files) {
                if (f == null || !f.isFile()) continue;
                String fn = f.getName();
                if (keepSafe.contains(fn)) continue;
                if (fn.startsWith("pdf_")) {
                    boolean matchedPdf = false;
                    for (String k : keepSafe) {
                        if (k.toLowerCase(Locale.ROOT).endsWith(".pdf")) {
                            String pref = "pdf_" + Integer.toHexString(k.hashCode()) + "_";
                            if (fn.startsWith(pref)) {
                                matchedPdf = true;
                                break;
                            }
                        }
                    }
                    if (matchedPdf) continue;
                }
                if (now - f.lastModified() > 5 * 60 * 1000L) {
                    //noinspection ResultOfMethodCallIgnored
                    f.delete();
                }
            }
        } catch (Exception ignored) {
        }
    }
}
