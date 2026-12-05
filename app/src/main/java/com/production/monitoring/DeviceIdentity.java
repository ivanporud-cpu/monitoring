package com.production.monitoring;

import android.annotation.SuppressLint;
import android.content.Context;
import android.content.SharedPreferences;
import android.media.MediaDrm;
import android.os.Build;
import android.provider.Settings;

import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.util.Locale;
import java.util.UUID;

/**
 * Постоянный идентификатор устройства (client_id) и резервное хранилище статуса авторизации.
 *
 * Логика:
 * 1. Если в SharedPreferences уже есть валидный client_id (у уже работающих сотрудников),
 *    сохраняем его без изменений — повторная регистрация не требуется.
 * 2. Для новых установок / после переустановки APK формируем детерминированный ID
 *    на основе Settings.Secure.ANDROID_ID (переживает смену IP, Wi-Fi/4G и переустановку APK).
 * 3. Резерв 1 — Widevine MediaDrm ID; резерв 2 — случайный UUID.
 */
public final class DeviceIdentity {

    public static final String KEY_AUTH_STATE_JSON = "emp_auth_state_json_v1";

    private static final String BAD_ANDROID_ID = "9774d56d682e549c";
    private static final UUID WIDEVINE_UUID = new UUID(-0x121074568629b532L, -0x5c37d8232ae2de13L);
    private static final Object ID_LOCK = new Object();

    private DeviceIdentity() {
    }

    public static boolean isValidClientId(String id) {
        if (id == null) return false;
        String clean = id.trim();
        return clean.matches("^[a-zA-Z0-9_-]{8,64}$");
    }

    public static String getOrCreateStableClientId(Context context, SharedPreferences prefs) {
        synchronized (ID_LOCK) {
            if (prefs != null) {
                String existing = prefs.getString(NewDayWorker.KEY_CLIENT_ID, "");
                if (isValidClientId(existing)) {
                    return existing.trim();
                }
            }

            String generated = deriveFromAndroidId(context);
            if (!isValidClientId(generated)) {
                generated = deriveFromWidevineDrm();
            }
            if (!isValidClientId(generated)) {
                String rnd = UUID.randomUUID().toString().replace("-", "");
                generated = "dev_" + rnd.substring(0, Math.min(20, rnd.length()));
            }

            if (prefs != null) {
                prefs.edit().putString(NewDayWorker.KEY_CLIENT_ID, generated).apply();
            }
            return generated;
        }
    }

    /**
     * Сохраняет client_id из JS ТОЛЬКО если в SharedPreferences ещё нет валидного ID.
     * Не позволяет WebView затереть существующий ID при смене baseUrl (IP сервера).
     */
    public static String syncClientIdIfMissing(Context context, SharedPreferences prefs, String candidateId) {
        synchronized (ID_LOCK) {
            if (prefs != null) {
                String existing = prefs.getString(NewDayWorker.KEY_CLIENT_ID, "");
                if (isValidClientId(existing)) {
                    return existing.trim();
                }
                if (isValidClientId(candidateId)) {
                    String clean = candidateId.trim();
                    prefs.edit().putString(NewDayWorker.KEY_CLIENT_ID, clean).apply();
                    return clean;
                }
            }
            return getOrCreateStableClientId(context, prefs);
        }
    }

    public static String loadAuthStateJson(SharedPreferences prefs) {
        if (prefs == null) return "";
        String raw = prefs.getString(KEY_AUTH_STATE_JSON, "");
        return raw != null ? raw : "";
    }

    public static void saveAuthStateJson(SharedPreferences prefs, String json) {
        if (prefs == null) return;
        if (json == null || json.trim().isEmpty()) {
            prefs.edit().remove(KEY_AUTH_STATE_JSON).apply();
        } else {
            prefs.edit().putString(KEY_AUTH_STATE_JSON, json.trim()).apply();
        }
    }

    @SuppressLint("HardwareIds")
    private static String deriveFromAndroidId(Context context) {
        if (context == null) return null;
        try {
            String raw = Settings.Secure.getString(context.getContentResolver(), Settings.Secure.ANDROID_ID);
            if (raw == null) return null;
            String clean = raw.trim().toLowerCase(Locale.US);
            if (clean.length() < 8) return null;
            if (BAD_ANDROID_ID.equals(clean)) return null;
            if (clean.matches("^0+$")) return null;
            return "dev_" + sha256Hex(("msk_tech_android_id_v1:" + clean).getBytes(StandardCharsets.UTF_8), 20);
        } catch (Exception ignored) {
            return null;
        }
    }

    @SuppressWarnings("deprecation")
    private static String deriveFromWidevineDrm() {
        MediaDrm drm = null;
        try {
            drm = new MediaDrm(WIDEVINE_UUID);
            byte[] widevineId = drm.getPropertyByteArray(MediaDrm.PROPERTY_DEVICE_UNIQUE_ID);
            if (widevineId == null || widevineId.length == 0) return null;
            byte[] prefix = "msk_tech_widevine_v1:".getBytes(StandardCharsets.UTF_8);
            byte[] combined = new byte[prefix.length + widevineId.length];
            System.arraycopy(prefix, 0, combined, 0, prefix.length);
            System.arraycopy(widevineId, 0, combined, prefix.length, widevineId.length);
            return "dev_" + sha256Hex(combined, 20);
        } catch (Exception ignored) {
            return null;
        } finally {
            if (drm != null) {
                try {
                    if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.P) {
                        drm.close();
                    } else {
                        drm.release();
                    }
                } catch (Exception ignored) {
                }
            }
        }
    }

    private static String sha256Hex(byte[] input, int hexLen) throws Exception {
        MessageDigest md = MessageDigest.getInstance("SHA-256");
        byte[] digest = md.digest(input);
        StringBuilder sb = new StringBuilder(digest.length * 2);
        for (byte b : digest) {
            int v = b & 0xFF;
            if (v < 16) sb.append('0');
            sb.append(Integer.toHexString(v));
        }
        String full = sb.toString();
        return full.length() > hexLen ? full.substring(0, hexLen) : full;
    }
}
