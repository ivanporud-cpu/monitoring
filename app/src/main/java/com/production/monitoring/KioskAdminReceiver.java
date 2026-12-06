package com.production.monitoring;

import android.app.admin.DeviceAdminReceiver;

/**
 * Официальный DeviceAdminReceiver (используется для опционального режима Device Owner на киосках/Android TV,
 * позволяющего выполнять полностью бесшумную установку и откат обновлений без диалогов подтверждения).
 * Активация на ТВ-приставке (однократно):
 *   adb shell dpm set-device-owner com.production.monitoring/.KioskAdminReceiver
 */
public class KioskAdminReceiver extends DeviceAdminReceiver {
}
