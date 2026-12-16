// ==================== WINDOWS DESKTOP (WEBVIEW2) МОСТ, КЭШ И ЭКОНОМНЫЙ РЕЖИМ ====================
(function () {
    const LS_LOW_SPEC_KEY = 'monitoring_low_spec_mode_v1';

    const isLoopbackDesktopHost = (
        !window.AndroidApp &&
        (window.location.hostname === '127.0.0.1' || window.location.hostname === 'localhost') &&
        Number(window.location.port) >= 18457 && Number(window.location.port) <= 18487
    );
    const hasWebView2Host = !!(window.chrome && window.chrome.webview && typeof window.chrome.webview.postMessage === 'function');
    const IS_DESKTOP_APP = isLoopbackDesktopHost || hasWebView2Host;

    window.__desktopHiddenInTray = false;
    window.__desktopInfo = null;
    window.__desktopDiskKvMem = new Map();

    let lowSpecEnabled = false;
    try {
        lowSpecEnabled = localStorage.getItem(LS_LOW_SPEC_KEY) === 'true';
    } catch (e) {}

    window.isDesktopApp = function () {
        return IS_DESKTOP_APP;
    };

    window.isLowSpecMode = function () {
        return !!lowSpecEnabled;
    };

    window.isAppHiddenOrPaused = function () {
        return !!(document.hidden || window.__desktopHiddenInTray);
    };

    window.applyLowSpecMode = function (enabled, persistToDesktop) {
        lowSpecEnabled = !!enabled;
        try {
            localStorage.setItem(LS_LOW_SPEC_KEY, String(lowSpecEnabled));
        } catch (e) {}
        document.documentElement.classList.toggle('low-spec-mode', lowSpecEnabled);

        if (lowSpecEnabled) {
            const snow = document.getElementById('nySnowLayer');
            if (snow) { snow.innerHTML = ''; snow.dataset.built = ''; }
            const hol = document.getElementById('holidayParticlesLayer');
            if (hol) { hol.innerHTML = ''; hol.dataset.builtHoliday = ''; }
        }

        if (typeof window.__onLowSpecModeToggled === 'function') {
            try { window.__onLowSpecModeToggled(lowSpecEnabled); } catch (e) {}
        }

        const visFrame = document.getElementById('browserVisualizerFrame');
        if (visFrame && visFrame.contentWindow) {
            try {
                visFrame.contentWindow.postMessage({ type: 'LOW_SPEC_CHANGE', lowSpecMode: lowSpecEnabled }, '*');
            } catch (e) {}
        }

        if (persistToDesktop !== false && IS_DESKTOP_APP) {
            window.desktopSaveSettingsPatch({ lowSpecMode: lowSpecEnabled });
        }
    };

    document.documentElement.classList.toggle('low-spec-mode', lowSpecEnabled);

    window.desktopPostMessage = function (obj) {
        if (hasWebView2Host) {
            try {
                window.chrome.webview.postMessage(JSON.stringify(obj));
                return true;
            } catch (e) {}
        }
        return false;
    };

    window.desktopSaveSettingsPatch = function (patchObj) {
        if (!IS_DESKTOP_APP || !patchObj || typeof patchObj !== 'object') return Promise.resolve(false);
        if (window.__desktopInfo) {
            Object.assign(window.__desktopInfo, patchObj);
        }
        return fetch('/desktop/settings', {
            method: 'POST',
            headers: { 'Content-Type': 'application/json; charset=utf-8' },
            body: JSON.stringify(patchObj)
        }).then(r => r.ok).catch(() => false);
    };

    window.desktopYandexDownload = async function (remotePath, token, forceRefresh) {
        const q = '/desktop/yd/download?path=' + encodeURIComponent(remotePath) +
            (token ? ('&token=' + encodeURIComponent(token)) : '') +
            (forceRefresh ? '&refresh=1' : '');
        const resp = await fetchWithTimeout(q, {}, 35000);
        if (!resp.ok) throw new Error('Ошибка сервера HTTP ' + resp.status);
        return await resp.text();
    };

    window.desktopYandexUpload = async function (remotePath, content, token) {
        const q = '/desktop/yd/upload?path=' + encodeURIComponent(remotePath) +
            (token ? ('&token=' + encodeURIComponent(token)) : '');
        const resp = await fetchWithTimeout(q, {
            method: 'POST',
            headers: { 'Content-Type': 'application/json; charset=utf-8' },
            body: content
        }, 25000);
        if (!resp.ok) throw new Error('Ошибка отправки HTTP ' + resp.status);
        return true;
    };

    window.desktopBuildBannerMediaUrl = function (it, token) {
        const params = new URLSearchParams();
        if (it.name) params.set('name', it.name);
        if (it.path) params.set('path', it.path);
        if (it.url) params.set('url', it.url);
        if (token) params.set('token', token);
        return '/desktop/banner-media?' + params.toString();
    };

    window.desktopDiskCacheGet = async function (key) {
        if (!IS_DESKTOP_APP || !key) return null;
        if (window.__desktopDiskKvMem.has(key)) {
            return window.__desktopDiskKvMem.get(key);
        }
        try {
            const resp = await fetch('/desktop/kv?key=' + encodeURIComponent(key));
            if (!resp.ok) return null;
            const parsed = await resp.json();
            if (parsed !== null && parsed !== undefined) {
                window.__desktopDiskKvMem.set(key, parsed);
            }
            return parsed;
        } catch (e) {
            return null;
        }
    };

    window.desktopDiskCacheSet = function (key, value) {
        if (!IS_DESKTOP_APP || !key || value === undefined) return;
        window.__desktopDiskKvMem.set(key, value);
        try {
            fetch('/desktop/kv?key=' + encodeURIComponent(key), {
                method: 'POST',
                headers: { 'Content-Type': 'application/json; charset=utf-8' },
                body: JSON.stringify(value)
            }).catch(() => {});
        } catch (e) {}
    };

    window.desktopClearDiskCache = async function () {
        window.__desktopDiskKvMem.clear();
        if (!IS_DESKTOP_APP) return false;
        try {
            const resp = await fetch('/desktop/cache/clear', { method: 'POST' });
            return resp.ok;
        } catch (e) {
            return false;
        }
    };

    function formatBytesHuman(bytes) {
        const b = Number(bytes) || 0;
        if (b < 1024) return b + ' Б';
        if (b < 1024 * 1024) return (b / 1024).toFixed(1) + ' КБ';
        return (b / (1024 * 1024)).toFixed(1) + ' МБ';
    }

    window.refreshDesktopSettingsUi = async function () {
        if (!IS_DESKTOP_APP) return;
        try {
            const r = await fetch('/desktop/info');
            if (!r.ok) return;
            const info = await r.json();
            window.__desktopInfo = info;

            const grp = document.getElementById('desktopSettingsGroup');
            if (grp) grp.style.display = 'block';

            const srvInp = document.getElementById('desktopServerUrlInput');
            if (srvInp) srvInp.value = info.serverUrl || '';

            const trayCb = document.getElementById('desktopMinimizeToTrayCheckbox');
            if (trayCb) trayCb.checked = info.minimizeToTray !== false;

            const gpuCb = document.getElementById('desktopDisableGpuCheckbox');
            if (gpuCb) gpuCb.checked = !!info.disableGpuAcceleration;

            const lowCb = document.getElementById('lowSpecModeCheckbox');
            if (lowCb) lowCb.checked = window.isLowSpecMode();

            const cacheInfo = document.getElementById('desktopCacheInfoText');
            if (cacheInfo) {
                cacheInfo.textContent = 'Кэш на диске: ' + (info.cacheFiles || 0) +
                    ' файл. (' + formatBytesHuman(info.cacheBytes || 0) + ') • ' + (info.cacheDir || 'AppData\\Local');
            }

            const verEl = document.getElementById('appVersionText');
            if (verEl && info.version) {
                verEl.textContent = 'Версия приложения: ' + info.version;
            }
            const verHint = document.getElementById('appVersionHint');
            if (verHint) {
                verHint.textContent = 'Настройки и кэш: ' + (info.appDataDir || 'AppData\\Local\\MSK-Monitoring');
            }
            const updBtn = document.getElementById('checkAppUpdateBtn');
            if (updBtn) {
                updBtn.style.display = 'inline-block';
            }
        } catch (e) {}
    };

    if (IS_DESKTOP_APP) {
        document.documentElement.classList.add('desktop-app');
        try {
            const xhr = new XMLHttpRequest();
            xhr.open('GET', '/desktop/info', false);
            xhr.send(null);
            if (xhr.status === 200 && xhr.responseText) {
                const info = JSON.parse(xhr.responseText);
                window.__desktopInfo = info;
                if (typeof info.lowSpecMode === 'boolean') {
                    lowSpecEnabled = info.lowSpecMode;
                    try { localStorage.setItem(LS_LOW_SPEC_KEY, String(lowSpecEnabled)); } catch (e) {}
                    document.documentElement.classList.toggle('low-spec-mode', lowSpecEnabled);
                }
                if (info.clientId) {
                    try { localStorage.setItem('monitoring_client_uid_v1', info.clientId); } catch (e) {}
                }
                if (info.authStateJson && !localStorage.getItem('monitoring_emp_auth_v1')) {
                    try { localStorage.setItem('monitoring_emp_auth_v1', info.authStateJson); } catch (e) {}
                }
            }
        } catch (e) {}
    }

    window.__onDesktopVisibilityChanged = function (isVisible) {
        const hidden = !isVisible;
        const prevHidden = window.__desktopHiddenInTray;
        window.__desktopHiddenInTray = hidden;
        document.documentElement.classList.toggle('desktop-paused', hidden);

        if (hidden) {
            if (typeof broadcastActiveVideoEl !== 'undefined' && broadcastActiveVideoEl) {
                try { broadcastActiveVideoEl.pause(); } catch (e) {}
            }
            if (typeof window.__pauseLivingBrandLogo === 'function') {
                try { window.__pauseLivingBrandLogo(); } catch (e) {}
            }
        } else {
            if (typeof window.__resumeLivingBrandLogo === 'function') {
                try { window.__resumeLivingBrandLogo(); } catch (e) {}
            }
            if (prevHidden) {
                if (typeof fetchServerUiConfig === 'function') fetchServerUiConfig(false);
                if (typeof renderBroadcastBanner === 'function') renderBroadcastBanner();
                if (typeof resumeBroadcastVideoIfNeeded === 'function') {
                    setTimeout(resumeBroadcastVideoIfNeeded, 120);
                }
            }
        }
    };

    document.addEventListener('visibilitychange', function () {
        const paused = window.isAppHiddenOrPaused();
        document.documentElement.classList.toggle('desktop-paused', paused);
        if (paused) {
            if (typeof broadcastActiveVideoEl !== 'undefined' && broadcastActiveVideoEl) {
                try { broadcastActiveVideoEl.pause(); } catch (e) {}
            }
            if (typeof window.__pauseLivingBrandLogo === 'function') {
                try { window.__pauseLivingBrandLogo(); } catch (e) {}
            }
        } else {
            if (typeof window.__resumeLivingBrandLogo === 'function') {
                try { window.__resumeLivingBrandLogo(); } catch (e) {}
            }
        }
    });

    window.__onDesktopTrayAction = function (action) {
        if (action === 'refresh') {
            if (typeof refreshAllFolders === 'function') refreshAllFolders();
        } else if (action === 'settings') {
            if (typeof showSettingsModal === 'function') showSettingsModal();
        } else if (action === 'search') {
            if (typeof showGlobalSearchModal === 'function') showGlobalSearchModal();
        } else if (action === 'escape') {
            const visOv = document.getElementById('browserVisualizerOverlay');
            if (visOv && visOv.style.display === 'block') {
                visOv.style.display = 'none';
                if (typeof updateBodyScrollLock === 'function') updateBodyScrollLock();
                return;
            }
            if (typeof window.closeTopModalIfOpen === 'function') window.closeTopModalIfOpen();
        }
    };

    document.addEventListener('DOMContentLoaded', function () {
        if (!IS_DESKTOP_APP) return;

        window.refreshDesktopSettingsUi();

        const applySrvBtn = document.getElementById('desktopApplyServerBtn');
        const srvInp = document.getElementById('desktopServerUrlInput');
        if (applySrvBtn && srvInp) {
            applySrvBtn.addEventListener('click', async function () {
                const val = (srvInp.value || '').trim();
                await window.desktopSaveSettingsPatch({ serverUrl: val });
                if (typeof showSwipeToast === 'function') {
                    showSwipeToast(val ? ('Сервер сохранён: ' + val) : 'Локальный сервер очищен', 2000);
                }
                if (typeof refreshAllFolders === 'function') refreshAllFolders();
            });
        }

        const findSrvBtn = document.getElementById('desktopDiscoverServerBtn');
        if (findSrvBtn) {
            findSrvBtn.addEventListener('click', async function () {
                this.disabled = true;
                const prev = this.textContent;
                this.textContent = 'Поиск...';
                try {
                    const r = await fetch('/desktop/server/discover?force=1', { method: 'POST' });
                    const d = await r.json();
                    if (d && d.ok && d.activeUrl) {
                        if (srvInp) srvInp.value = d.activeUrl;
                        if (typeof showSwipeToast === 'function') showSwipeToast('Сервер найден: ' + d.activeUrl, 2400);
                        if (typeof refreshAllFolders === 'function') refreshAllFolders();
                    } else {
                        alert('Локальный сервер мониторинга на порту 5000 в сети не найден. Продолжается работа через облачный кэш.');
                    }
                } catch (e) {
                    alert('Ошибка поиска сервера');
                } finally {
                    this.disabled = false;
                    this.textContent = prev;
                }
            });
        }

        const openDirBtn = document.getElementById('desktopOpenDataDirBtn');
        if (openDirBtn) {
            openDirBtn.addEventListener('click', function () {
                if (!window.desktopPostMessage({ type: 'OPEN_DATA_DIR' })) {
                    alert('Папка настроек и кэша: ' + (window.__desktopInfo?.appDataDir || '%LOCALAPPDATA%\\MSK-Monitoring'));
                }
            });
        }

        const clearDiskBtn = document.getElementById('desktopClearDiskCacheBtn');
        if (clearDiskBtn) {
            clearDiskBtn.addEventListener('click', async function () {
                this.disabled = true;
                try {
                    await window.desktopClearDiskCache();
                    await window.refreshDesktopSettingsUi();
                    if (typeof showSwipeToast === 'function') showSwipeToast('Кэш диска очищен', 1800);
                } finally {
                    this.disabled = false;
                }
            });
        }

        const updBtn = document.getElementById('checkAppUpdateBtn');
        if (updBtn && !window.AndroidApp) {
            updBtn.style.display = 'inline-block';
            updBtn.addEventListener('click', async function () {
                if (window.desktopPostMessage({ type: 'CHECK_UPDATE_MANUAL' })) {
                    return;
                }
                this.disabled = true;
                const prev = this.textContent;
                this.textContent = 'Проверка...';
                try {
                    const r = await fetch('/desktop/update/check');
                    const info = await r.json();
                    if (info && info.hasUpdate) {
                        if (typeof window.__showAppUpdateBanner === 'function') {
                            window.__showAppUpdateBanner(info.latestTag, info.changelog, info.downloadUrl);
                        }
                        if (typeof hideSettingsModal === 'function') hideSettingsModal();
                    } else {
                        alert('Установлена актуальная версия: ' + (info.currentVersion || 'Windows'));
                    }
                } catch (e) {
                    alert('Не удалось проверить обновления на GitHub');
                } finally {
                    this.disabled = false;
                    this.textContent = prev;
                }
            });
        }

        setTimeout(async function () {
            if (window.isAppHiddenOrPaused()) return;
            try {
                const r = await fetch('/desktop/update/check');
                if (!r.ok) return;
                const info = await r.json();
                if (info && info.hasUpdate && typeof window.__showAppUpdateBanner === 'function') {
                    window.__showAppUpdateBanner(info.latestTag, info.changelog, info.downloadUrl);
                }
            } catch (e) {}
        }, 6000);
    });
})();
