// ==================== КОНСТАНТЫ ====================
const DEFAULT_LINE_WEIGHTS = [
    { izd: 0.67, stv: 0.92, imp: 0.44, zap: 0 }, // Основная линия
    { izd: 0.40, stv: 1.85, imp: 0.50, zap: 0 }, // Не стандарт
    { izd: 0.95, stv: 1.17, imp: 0.52, zap: 0 }  // Ламинация
];
let LINE_WINDOW_COEFFS = DEFAULT_LINE_WEIGHTS.map(w => Object.assign({}, w));
let WINDOW_COEFFS = LINE_WINDOW_COEFFS[0];
let serverWeightsUpdatedTs = 0;

function normServerTsMs(raw) {
    const n = Number(raw || 0);
    if (!isFinite(n) || n <= 0) return 0;
    return n < 10000000000 ? Math.round(n * 1000) : Math.round(n);
}

function normalizeClientCalculatorWeights(arr) {
    const out = [];
    for (let i = 0; i < DEFAULT_LINE_WEIGHTS.length; i++) {
        const src = (Array.isArray(arr) && arr[i] && typeof arr[i] === 'object') ? arr[i] : {};
        const defW = DEFAULT_LINE_WEIGHTS[i];
        out.push({
            izd: Math.max(0, Math.min(100, parseWeightVal(src.izd, defW.izd))),
            stv: Math.max(0, Math.min(100, parseWeightVal(src.stv, defW.stv))),
            imp: Math.max(0, Math.min(100, parseWeightVal(src.imp, defW.imp))),
            zap: Math.max(0, Math.min(100, parseWeightVal(src.zap, defW.zap)))
        });
    }
    return out;
}

function applyServerCalculatorWeights(weightsArr, updatedTsRaw) {
    if (!Array.isArray(weightsArr) || weightsArr.length === 0) return false;
    const remTs = normServerTsMs(updatedTsRaw);
    if (serverWeightsUpdatedTs > 0 && remTs < serverWeightsUpdatedTs) {
        return false;
    }
    const next = normalizeClientCalculatorWeights(weightsArr);
    let changed = false;
    for (let i = 0; i < DEFAULT_LINE_WEIGHTS.length; i++) {
        const cur = LINE_WINDOW_COEFFS[i] || DEFAULT_LINE_WEIGHTS[i];
        const nw = next[i];
        if (Math.abs((cur.izd || 0) - nw.izd) > 1e-6 ||
            Math.abs((cur.stv || 0) - nw.stv) > 1e-6 ||
            Math.abs((cur.imp || 0) - nw.imp) > 1e-6 ||
            Math.abs((cur.zap || 0) - nw.zap) > 1e-6) {
            changed = true;
            break;
        }
    }
    if (remTs > serverWeightsUpdatedTs) {
        serverWeightsUpdatedTs = remTs;
        try { localStorage.setItem(STORAGE_KEYS.WEIGHTS_SERVER_TS, String(serverWeightsUpdatedTs)); } catch (e) {}
    }
    if (!changed) return false;

    LINE_WINDOW_COEFFS = next;
    WINDOW_COEFFS = LINE_WINDOW_COEFFS[0];
    try {
        localStorage.setItem(STORAGE_KEYS.WEIGHTS_BY_LINE, JSON.stringify(LINE_WINDOW_COEFFS));
        localStorage.setItem(STORAGE_KEYS.WEIGHTS, JSON.stringify(LINE_WINDOW_COEFFS[0]));
    } catch (e) {}

    // Обновляем отображение весов в настройках, если окно настроек открыто
    for (let i = 0; i < FOLDER_COUNT; i++) {
        const w = LINE_WINDOW_COEFFS[i];
        const iEl = document.getElementById('weightIzd' + i);
        const sEl = document.getElementById('weightStv' + i);
        const mEl = document.getElementById('weightImp' + i);
        const zEl = document.getElementById('weightZap' + i);
        if (iEl) iEl.value = w.izd;
        if (sEl) sEl.value = w.stv;
        if (mEl) mEl.value = w.imp;
        if (zEl) zEl.value = w.zap;
    }

    // Мгновенно пересчитываем условные окна на плитках и на графике
    if (typeof currentBlocks !== 'undefined' && Array.isArray(currentBlocks) && currentBlocks.length > 0) {
        if (typeof displayBlocks === 'function') displayBlocks(currentBlocks);
        if (typeof prepareChartDataFromBlocks === 'function') prepareChartDataFromBlocks(currentBlocks);
    }
    return true;
}
const RECOVERY_COEFFS = {
    stv_to_izd: 0.81,
    zap_to_izd: 1.90,
    imp_to_izd: 0.93
};

function parseWeightVal(val, fallback) {
    const n = parseFloat(String(val === undefined || val === null ? '' : val).replace(',', '.'));
    return isNaN(n) ? fallback : n;
}

function resolveLineIndexForBlock(block) {
    if (block && block.lineName) {
        const target = String(block.lineName).trim().toLowerCase();
        for (let i = 0; i < FOLDER_COUNT; i++) {
            if (getLineName(i).toLowerCase() === target) return i;
        }
    }
    return (activeIndex >= 0 && activeIndex < FOLDER_COUNT) ? activeIndex : 0;
}

function getWeightsForLine(lineIdx) {
    if (typeof lineIdx === 'number' && lineIdx >= 0 && lineIdx < FOLDER_COUNT && LINE_WINDOW_COEFFS[lineIdx]) {
        return LINE_WINDOW_COEFFS[lineIdx];
    }
    return LINE_WINDOW_COEFFS[activeIndex] || DEFAULT_LINE_WEIGHTS[0];
}

// ==================== ПЕРЕМЕННЫЕ ПРИЛОЖЕНИЯ ====================
const FOLDER_COUNT = 3;
const DEFAULT_LINES = [
    { name: 'Основная линия', folderSuffix: 'Мурат Стандарт' },
    { name: 'Не стандарт',    folderSuffix: 'Мурат Нестандарт' },
    { name: 'Ламинация',      folderSuffix: 'Ламинация' }
];
let folderPaths = ['', '', ''];
let folderPatterns = ['', '', ''];
let folderNames = DEFAULT_LINES.map(l => l.name);
let activeIndex = 0;
let currentDirectory = '';
let currentBlocks = [];
let productionChart = null;
let chartData = [];
let chartWidth = 100;
let chartZoom = 0.5;
const ZOOM_STEP = 0.3;
const MIN_ZOOM = 0.5;
const MAX_ZOOM = 3.0;

let blockLimit = 20;              // сколько самых свежих блоков показывать
const MONTHS_BACK = 3;            // на сколько месяцев назад заглядывать по шаблону
const MONTH_CACHE_MS = 60 * 60 * 1000; // кэш старых месяцев (1 час)
const monthCache = new Map();     // путь месяца -> {time, blocks}
let switchInterval = 30;          // интервал переключения линий (сек)
let refreshInterval = 600;        // интервал обновления данных с сервера (сек) = 10 мин
let switchCountdown = 0;
let switchTimerId = null;
let refreshCountdown = 0;
let refreshTimerId = null;
let isScanning = false;
let pendingFolderIndex = 0;

// Сохранённые блоки по каждой линии (чтобы показывать без обращения к серверу)
let blocksByFolder = [null, null, null];
let lastScanTime = [null, null, null];
// Постоянный кэш по дням: ключ "normPath(monthPath)|folder_name_lower" -> { block, savedAt }
let dayCache = {};

let fontSizes = {
    dateTitle: 20,
    weekday: 18,
    lineName: 14,
    countValue: 18
};

let showChart = false;
let autoScrollTiles = false;
let autoScrollTimerId = null;
let autoSwitchEnabled = false;
let notifyNewDays = true;
let scalePercent = 100;

const DEFAULT_YANDEX_TOKEN = '';
let yandexDiskEnabled = true;
let yandexToken = DEFAULT_YANDEX_TOKEN;
let lastDataSource = 'local'; // 'local' | 'yandex'
let lastYandexCache = null;

let currentModalBlock = null;
let isIndexingModalOrders = false;
const REINFORCEMENT_BAR_LENGTH_MM = 6000;
let currentFilesModalMode = 'files'; // 'files' | 'reinforcement'
let isCalculatingReinforcement = false;
const shiftReinforcementCache = new Map();
const csvContentCache = new Map();       // fileKeyOrPath -> csvText
const yandexPackCache = new Map();       // pack_id -> { files: { file_key: csvText } }
const androidAsyncCallbacks = new Map();
let androidAsyncSeq = 0;

const STORAGE_KEYS = {
    PATHS: 'monitoring_folder_paths',
    PATTERNS: 'monitoring_folder_patterns',
    NAMES: 'monitoring_folder_names',
    SWITCH_INTERVAL: 'monitoring_switch_interval',
    AUTO_SWITCH_ENABLED: 'monitoring_auto_switch_enabled',
    REFRESH_INTERVAL: 'monitoring_refresh_interval',
    BLOCK_LIMIT: 'monitoring_block_limit',
    WEIGHTS: 'monitoring_weights',
    WEIGHTS_BY_LINE: 'monitoring_weights_by_line_v2',
    WEIGHTS_SERVER_TS: 'monitoring_weights_server_ts_v1',
    FONTS: 'monitoring_font_sizes',
    SHOW_CHART: 'monitoring_show_chart',
    AUTO_SCROLL_TILES: 'monitoring_auto_scroll_tiles',
    SCALE: 'monitoring_scale_percent',
    CACHED_BLOCKS: 'monitoring_cached_blocks',
    CACHED_SCAN_TIME: 'monitoring_cached_scan_time',
    DAY_CACHE: 'monitoring_day_cache_v1',
    NOTIFY_NEW_DAYS: 'monitoring_notify_new_days',
    YANDEX_ENABLED: 'monitoring_yandex_enabled',
    YANDEX_TOKEN: 'monitoring_yandex_token',
    CLIENT_ID: 'monitoring_client_uid_v1',
    CLIENT_META: 'monitoring_client_meta_v1',
    FEEDBACK_AUTHOR: 'monitoring_feedback_author',
    AUTH_STATE: 'monitoring_emp_auth_v1'
};

window.__onAndroidAsyncResult = function(callbackId, success) {
    const entry = androidAsyncCallbacks.get(callbackId);
    if (!entry) return;
    androidAsyncCallbacks.delete(callbackId);
    let payload = '';
    try {
        if (window.AndroidApp && typeof window.AndroidApp.consumeAsyncResult === 'function') {
            payload = window.AndroidApp.consumeAsyncResult(callbackId);
        }
    } catch (e) {}
    if (success) entry.resolve(payload);
    else entry.reject(new Error(payload || 'Ошибка запроса'));
};

const IS_WEB_YD_PROXY = !window.AndroidApp && location.protocol === 'https:';

function getEffectiveYandexToken() {
    if (IS_WEB_YD_PROXY) return 'proxy';
    const t = String(yandexToken || '').trim();
    if (t && t !== 'proxy' && t !== 'desktop') return t;
    if (window.AndroidApp && typeof window.AndroidApp.getYandexToken === 'function') {
        try {
            const nt = String(window.AndroidApp.getYandexToken() || '').trim();
            if (nt) return nt;
        } catch (e) {}
    }
    if (window.isDesktopApp && window.isDesktopApp()) {
        const dt = String((window.__desktopInfo && window.__desktopInfo.yandexToken) || '').trim();
        return dt || 'desktop';
    }
    return DEFAULT_YANDEX_TOKEN;
}

async function yandexDownloadText(remotePath) {
    const token = getEffectiveYandexToken();
    if (!token) throw new Error('Не настроено подключение к удалённому серверу');

    if (window.AndroidApp && typeof window.AndroidApp.yandexDownloadAsync === 'function') {
        return new Promise((resolve, reject) => {
            const cbId = 'yd_dl_' + (++androidAsyncSeq) + '_' + Date.now();
            const timer = setTimeout(() => {
                if (androidAsyncCallbacks.has(cbId)) {
                    androidAsyncCallbacks.delete(cbId);
                    reject(new Error('Таймаут загрузки данных'));
                }
            }, 35000);
            androidAsyncCallbacks.set(cbId, {
                resolve: (val) => { clearTimeout(timer); resolve(val); },
                reject: (err) => { clearTimeout(timer); reject(err); }
            });
            window.AndroidApp.yandexDownloadAsync(remotePath, token, cbId);
        });
    }

    if (window.isDesktopApp && window.isDesktopApp() && typeof window.desktopYandexDownload === 'function') {
        return await window.desktopYandexDownload(remotePath, token, false);
    }

    if (IS_WEB_YD_PROXY) {
        const resp = await fetchWithTimeout(
            '/yd/download?path=' + encodeURIComponent(remotePath),
            {},
            30000
        );
        if (!resp.ok) throw new Error('Ошибка сервера HTTP ' + resp.status);
        return await resp.text();
    }

    // Резервный вариант для обычного браузера
    const encPath = encodeURIComponent(remotePath).replace(/%3A/g, ':').replace(/%2F/g, '/');
    const metaResp = await fetchWithTimeout(
        'https://cloud-api.yandex.net/v1/disk/resources/download?path=' + encPath,
        { headers: { 'Authorization': 'OAuth ' + token, 'Accept': 'application/json' } },
        15000
    );
    if (!metaResp.ok) throw new Error('Ошибка сервера HTTP ' + metaResp.status);
    const meta = await metaResp.json();
    if (!meta.href) throw new Error('Не получена ссылка на скачивание');

    const fileResp = await fetchWithTimeout(meta.href, {}, 30000);
    if (!fileResp.ok) throw new Error('Ошибка скачивания HTTP ' + fileResp.status);
    const buf = await fileResp.arrayBuffer();
    const bytes = new Uint8Array(buf);
    if (bytes.length >= 2 && bytes[0] === 0x1F && bytes[1] === 0x8B && typeof DecompressionStream !== 'undefined') {
        const ds = new DecompressionStream('gzip');
        const decompressed = await new Response(new Blob([bytes]).stream().pipeThrough(ds)).text();
        return decompressed;
    }
    return new TextDecoder('utf-8').decode(bytes);
}

async function yandexEnsureFolderBrowser(folderPath) {
    if (IS_WEB_YD_PROXY) return;
    const token = getEffectiveYandexToken();
    if (!token) return;
    const encPath = encodeURIComponent(folderPath).replace(/%3A/g, ':').replace(/%2F/g, '/');
    try {
        await fetchWithTimeout(
            'https://cloud-api.yandex.net/v1/disk/resources?path=' + encPath,
            {
                method: 'PUT',
                headers: { 'Authorization': 'OAuth ' + token, 'Accept': 'application/json' }
            },
            10000
        );
    } catch (e) {}
}

async function yandexUploadText(remotePath, content) {
    const token = getEffectiveYandexToken();
    if (!token) throw new Error('Не настроено подключение к удалённому серверу');

    if (window.AndroidApp && typeof window.AndroidApp.yandexUploadAsync === 'function') {
        return new Promise((resolve, reject) => {
            const cbId = 'yd_ul_' + (++androidAsyncSeq) + '_' + Date.now();
            const timer = setTimeout(() => {
                if (androidAsyncCallbacks.has(cbId)) {
                    androidAsyncCallbacks.delete(cbId);
                    reject(new Error('Таймаут отправки данных'));
                }
            }, 25000);
            androidAsyncCallbacks.set(cbId, {
                resolve: (val) => { clearTimeout(timer); resolve(val); },
                reject: (err) => { clearTimeout(timer); reject(err); }
            });
            window.AndroidApp.yandexUploadAsync(remotePath, content, token, cbId);
        });
    }

    if (window.isDesktopApp && window.isDesktopApp() && typeof window.desktopYandexUpload === 'function') {
        return await window.desktopYandexUpload(remotePath, content, token);
    }

    if (IS_WEB_YD_PROXY) {
        const resp = await fetchWithTimeout(
            '/yd/upload?path=' + encodeURIComponent(remotePath),
            {
                method: 'POST',
                headers: { 'Content-Type': 'application/json; charset=utf-8' },
                body: content
            },
            25000
        );
        if (!resp.ok) throw new Error('Ошибка отправки HTTP ' + resp.status);
        return true;
    }

    const encPath = encodeURIComponent(remotePath).replace(/%3A/g, ':').replace(/%2F/g, '/');
    const metaResp = await fetchWithTimeout(
        'https://cloud-api.yandex.net/v1/disk/resources/upload?path=' + encPath + '&overwrite=true',
        { headers: { 'Authorization': 'OAuth ' + token, 'Accept': 'application/json' } },
        15000
    );
    if (!metaResp.ok) throw new Error('Ошибка сервера HTTP ' + metaResp.status);
    const meta = await metaResp.json();
    if (!meta.href) throw new Error('Не получена ссылка для загрузки');
    const putResp = await fetchWithTimeout(meta.href, {
        method: 'PUT',
        headers: { 'Content-Type': 'application/json; charset=utf-8' },
        body: content
    }, 25000);
    if (!putResp.ok) throw new Error('Ошибка отправки данных HTTP ' + putResp.status);
    return true;
}

async function yandexUploadToSubfolder(folderName, fileName, content) {
    const subFolder = 'app:/' + folderName;
    const subPath = subFolder + '/' + fileName;
    const flatFallbackPath = 'app:/' + folderName + '__' + fileName;
    const hasAndroidUpload = !!(window.AndroidApp && typeof window.AndroidApp.yandexUploadAsync === 'function');

    if (!hasAndroidUpload) {
        await yandexEnsureFolderBrowser(subFolder);
    }
    try {
        await yandexUploadText(subPath, content);
        return subPath;
    } catch (firstErr) {
        // Если подпапка на Яндекс Диске ещё не создана (409 на Android-мосте), пробуем сохранить в корень app:/ с префиксом
        await yandexUploadText(flatFallbackPath, content);
        return flatFallbackPath;
    }
}

// ==================== УНИКАЛЬНЫЙ ID ПОЛЬЗОВАТЕЛЯ И ОБРАТНАЯ СВЯЗЬ (ЯНДЕКС ДИСК) ====================
const USER_PING_MIN_INTERVAL_MS = 6 * 3600 * 1000; // не чаще раза в 6 часов
const recentAppErrors = [];
let feedbackTypeSelected = 'idea';
let isSendingFeedback = false;

function initErrorCaptureBuffer() {
    window.addEventListener('error', function(ev) {
        try {
            const msg = (ev && ev.message ? ev.message : 'JS error') +
                (ev && ev.lineno ? (' @' + ev.lineno) : '');
            recentAppErrors.push({ t: new Date().toISOString(), m: String(msg).slice(0, 240) });
            if (recentAppErrors.length > 10) recentAppErrors.shift();
        } catch (e) {}
    });
    window.addEventListener('unhandledrejection', function(ev) {
        try {
            const reason = ev && ev.reason ? (ev.reason.message || String(ev.reason)) : 'Promise rejection';
            recentAppErrors.push({ t: new Date().toISOString(), m: String(reason).slice(0, 240) });
            if (recentAppErrors.length > 10) recentAppErrors.shift();
        } catch (e) {}
    });
}

function getOrCreateClientId() {
    const idRe = /^[a-zA-Z0-9_-]{8,64}$/;

    // 1. В Android APK главный постоянный источник ID — нативный DeviceIdentity (ANDROID_ID / SharedPreferences),
    // который не сбрасывается при смене IP-адреса сервера (baseUrl WebView) и после переустановки APK.
    if (window.AndroidApp && typeof window.AndroidApp.getClientId === 'function') {
        try {
            const nativeUid = String(window.AndroidApp.getClientId() || '').trim();
            if (nativeUid && idRe.test(nativeUid)) {
                try {
                    if (localStorage.getItem(STORAGE_KEYS.CLIENT_ID) !== nativeUid) {
                        localStorage.setItem(STORAGE_KEYS.CLIENT_ID, nativeUid);
                    }
                } catch (e) {}
                return nativeUid;
            }
        } catch (e) {}
    }

    // 1.5. В Windows Desktop постоянный ID хранится в AppData\Local\MSK-Monitoring\settings.json
    if (window.__desktopInfo && window.__desktopInfo.clientId && idRe.test(String(window.__desktopInfo.clientId).trim())) {
        const deskUid = String(window.__desktopInfo.clientId).trim();
        try {
            if (localStorage.getItem(STORAGE_KEYS.CLIENT_ID) !== deskUid) {
                localStorage.setItem(STORAGE_KEYS.CLIENT_ID, deskUid);
            }
        } catch (e) {}
        return deskUid;
    }

    // 2. Обычный веб-браузер (без APK): берём или создаём ID в localStorage
    let uid = '';
    try { uid = localStorage.getItem(STORAGE_KEYS.CLIENT_ID) || ''; } catch (e) {}
    uid = String(uid).trim();
    if (uid && idRe.test(uid)) {
        return uid;
    }
    if (window.crypto && typeof window.crypto.randomUUID === 'function') {
        uid = 'u_' + window.crypto.randomUUID().replace(/-/g, '').slice(0, 20);
    } else {
        const r1 = Math.random().toString(36).slice(2, 10);
        const r2 = Math.random().toString(36).slice(2, 10);
        uid = 'u_' + Date.now().toString(36) + '_' + r1 + r2;
    }
    try { localStorage.setItem(STORAGE_KEYS.CLIENT_ID, uid); } catch (e) {}
    return uid;
}

function getClientMeta(incrementVisit = false) {
    const nowIso = new Date().toISOString();
    let meta = { first_seen: nowIso, visits: 0, last_ping_ms: 0 };
    try {
        const raw = localStorage.getItem(STORAGE_KEYS.CLIENT_META);
        if (raw) {
            const p = JSON.parse(raw);
            if (p && typeof p === 'object') {
                if (p.first_seen) meta.first_seen = p.first_seen;
                if (typeof p.visits === 'number' && !isNaN(p.visits)) meta.visits = p.visits;
                if (typeof p.last_ping_ms === 'number' && !isNaN(p.last_ping_ms)) meta.last_ping_ms = p.last_ping_ms;
            }
        }
    } catch (e) {}
    if (incrementVisit) {
        meta.visits = (meta.visits || 0) + 1;
        try { localStorage.setItem(STORAGE_KEYS.CLIENT_META, JSON.stringify(meta)); } catch (e) {}
    }
    return meta;
}

function isIosPwaStandalone() {
    if (window.AndroidApp) return false;
    const ua = navigator.userAgent || '';
    const isIphone = /\biPhone\b/i.test(ua);
    if (!isIphone) return false;
    return window.navigator.standalone === true ||
        (window.matchMedia && window.matchMedia('(display-mode: standalone)').matches);
}

function getAppVersionString() {
    if (window.AndroidApp && typeof window.AndroidApp.getAppVersion === 'function') {
        try { return String(window.AndroidApp.getAppVersion() || 'Android APK'); } catch (e) {}
    }
    if (window.isDesktopApp && window.isDesktopApp()) {
        return (window.__desktopInfo && window.__desktopInfo.version) ? window.__desktopInfo.version : 'Windows Desktop';
    }
    if (isIosPwaStandalone()) return 'iOS PWA';
    return 'web';
}

function getClientPlatformString() {
    if (window.AndroidApp) return 'android_apk';
    if (window.isDesktopApp && window.isDesktopApp()) return 'windows_desktop';
    if (isIosPwaStandalone()) return 'ios_pwa';
    if (/\biPhone\b/i.test(navigator.userAgent || '')) return 'ios_web';
    return isMobileVersion() ? 'mobile_web' : 'desktop_web';
}

function collectClientContext() {
    return {
        client_id: getOrCreateClientId(),
        app_version: getAppVersionString(),
        platform: getClientPlatformString(),
        screen: (window.innerWidth || 0) + 'x' + (window.innerHeight || 0),
        theme: document.documentElement.getAttribute('data-theme') || 'light',
        active_line: getLineName(activeIndex) || ('Линия ' + (activeIndex + 1)),
        data_source: lastDataSource || 'local',
        user_agent: String(navigator.userAgent || '').slice(0, 240),
        recent_errors: recentAppErrors.slice(-5)
    };
}

async function registerUserPresenceOnYandex(force = false) {
    if (!getEffectiveYandexToken()) return false;
    const uid = getOrCreateClientId();
    const meta = getClientMeta(false);
    const nowMs = Date.now();
    if (!force && meta.last_ping_ms && (nowMs - meta.last_ping_ms < USER_PING_MIN_INTERVAL_MS)) {
        return false;
    }
    const payload = {
        client_id: uid,
        first_seen: meta.first_seen,
        last_seen: new Date(nowMs).toISOString(),
        visits: meta.visits || 1,
        app_version: getAppVersionString(),
        platform: getClientPlatformString(),
        screen: (window.innerWidth || 0) + 'x' + (window.innerHeight || 0),
        active_line: getLineName(activeIndex) || '',
        user_agent: String(navigator.userAgent || '').slice(0, 240)
    };
    try {
        await yandexUploadToSubfolder('users', uid + '.json', JSON.stringify(payload, null, 2));
        meta.last_ping_ms = nowMs;
        try { localStorage.setItem(STORAGE_KEYS.CLIENT_META, JSON.stringify(meta)); } catch (e) {}
        return true;
    } catch (e) {
        console.warn('Не удалось отправить метку пользователя на Яндекс Диск:', e);
        return false;
    }
}

function setFeedbackStatus(text, mode = '') {
    const el = document.getElementById('feedbackStatusText');
    if (!el) return;
    el.textContent = text;
    el.classList.remove('is-success', 'is-error');
    if (mode === 'success') el.classList.add('is-success');
    else if (mode === 'error') el.classList.add('is-error');
}

function showFeedbackModal() {
    const modal = document.getElementById('feedbackModal');
    if (!modal) return;
    modal.style.display = 'block';
    updateBodyScrollLock();
    const authorInp = document.getElementById('feedbackAuthorInput');
    if (authorInp && !authorInp.value.trim()) {
        try {
            const savedAuthor = localStorage.getItem(STORAGE_KEYS.FEEDBACK_AUTHOR) || '';
            if (savedAuthor) authorInp.value = savedAuthor;
        } catch (e) {}
    }
    setFeedbackStatus('Сообщение будет отправлено разработчику', '');
    const msgInp = document.getElementById('feedbackMessageInput');
    if (msgInp && !(typeof isTvMode === 'function' && isTvMode())) setTimeout(() => msgInp.focus(), 60);
}

function hideFeedbackModal() {
    const modal = document.getElementById('feedbackModal');
    if (modal) modal.style.display = 'none';
    updateBodyScrollLock();
}

async function sendFeedbackToYandex() {
    if (isSendingFeedback) return;
    const msgInp = document.getElementById('feedbackMessageInput');
    const authorInp = document.getElementById('feedbackAuthorInput');
    const sendBtn = document.getElementById('sendFeedbackBtn');
    const text = String(msgInp ? msgInp.value : '').trim();
    if (!text) {
        setFeedbackStatus('Напишите текст сообщения перед отправкой', 'error');
        if (msgInp) msgInp.focus();
        return;
    }
    if (!getEffectiveYandexToken()) {
        setFeedbackStatus('Отправка временно недоступна', 'error');
        return;
    }

    const author = String(authorInp ? authorInp.value : '').trim();
    try { localStorage.setItem(STORAGE_KEYS.FEEDBACK_AUTHOR, author); } catch (e) {}

    isSendingFeedback = true;
    if (sendBtn) {
        sendBtn.disabled = true;
        sendBtn.textContent = 'Отправка...';
    }
    setFeedbackStatus('Отправка сообщения...', '');

    const now = new Date();
    const pad2 = (n) => String(n).padStart(2, '0');
    const stamp = now.getFullYear() + pad2(now.getMonth() + 1) + pad2(now.getDate()) + '_' +
                  pad2(now.getHours()) + pad2(now.getMinutes()) + pad2(now.getSeconds());
    const uid = getOrCreateClientId();
    const uidShort = uid.replace(/[^a-zA-Z0-9]/g, '').slice(-8) || 'user';
    const rnd = Math.random().toString(36).slice(2, 6);
    const fbId = 'fb_' + stamp + '_' + uidShort + '_' + rnd;

    const payload = {
        id: fbId,
        created_at: now.toISOString(),
        type: feedbackTypeSelected || 'idea',
        author: author || 'Аноним',
        message: text,
        client_id: uid,
        context: collectClientContext()
    };

    try {
        await yandexUploadToSubfolder('feedback', fbId + '.json', JSON.stringify(payload, null, 2));
        if (msgInp) msgInp.value = '';
        setFeedbackStatus('Спасибо! Сообщение успешно отправлено.', 'success');
        setTimeout(() => {
            hideFeedbackModal();
        }, 1300);
    } catch (e) {
        const errText = (e && e.message) ? e.message : 'нет связи с сервером';
        setFeedbackStatus('Не удалось отправить: ' + errText, 'error');
    } finally {
        isSendingFeedback = false;
        if (sendBtn) {
            sendBtn.disabled = false;
            sendBtn.textContent = 'Отправить';
        }
    }
}

function uploadConfigToYandexDisk() {
    if (!yandexDiskEnabled || !getEffectiveYandexToken()) return;
    const lines = [];
    for (let i = 0; i < FOLDER_COUNT; i++) {
        if (!isFolderConfigured(i)) continue;
        const resolved = folderPatterns[i] ? resolvePath(folderPatterns[i]) : folderPaths[i];
        if (resolved) {
            lines.push({
                name: getLineName(i),
                directory: resolved.replace(/\\/g, '/')
            });
        }
    }
    if (lines.length === 0) return;
    const payload = {
        version: 1,
        updated_at: new Date().toISOString(),
        lines: lines
    };
    yandexUploadText('app:/config.json', JSON.stringify(payload)).catch(e => {
        console.warn('Не удалось выгрузить config.json на Яндекс Диск:', e);
    });
}

function extractLineFolderHintJs(pathStr) {
    const norm = String(pathStr || '').trim().replace(/\\/g, '/').replace(/\/+$/, '').toLowerCase();
    if (!norm) return '';
    const parts = norm.split('/').filter(Boolean);
    for (let i = parts.length - 1; i >= 0; i--) {
        const seg = parts[i];
        if (getMonthIndexFromName(seg) >= 0) continue;
        if (/^20\d{2}$/.test(seg)) continue;
        return seg;
    }
    return '';
}

function normSlashPath(p) {
    return String(p || '').trim().replace(/\\/g, '/').replace(/\/+$/, '').toLowerCase();
}

function normalizeFolderToken(str) {
    return String(str || '').trim().toLowerCase().replace(/\s+/g, ' ');
}

function folderMatchesTarget(dirName, targetSuffix) {
    const f = normalizeFolderToken(dirName);
    const t = normalizeFolderToken(targetSuffix);
    if (!f || !t) return false;
    const fTight = f.replace(/[\s_-]+/g, '');
    const tTight = t.replace(/[\s_-]+/g, '');
    return f === t || fTight === tTight || f.endsWith(' ' + t) || f.endsWith('_' + t) || f.endsWith('-' + t);
}

function getMeaningfulEndFolder(pathStr) {
    const norm = String(pathStr || '').trim().replace(/\\/g, '/').replace(/\/+$/, '');
    if (!norm) return '';
    const parts = norm.split('/').filter(Boolean);
    for (let i = parts.length - 1; i >= 0; i--) {
        const seg = parts[i].trim();
        if (!seg) continue;
        if (getMonthIndexFromName(seg) >= 0) continue;
        if (/^20\d{2}$/.test(seg)) continue;
        return seg;
    }
    return parts.length ? parts[parts.length - 1] : '';
}

function pathMatchesTargetSuffix(pathStr, targetSuffix) {
    if (!pathStr || !targetSuffix) return false;
    const norm = String(pathStr || '').trim().replace(/\\/g, '/').replace(/\/+$/, '');
    const parts = norm.split('/').filter(Boolean);
    if (parts.length === 0) return false;
    const last = parts[parts.length - 1];
    if (folderMatchesTarget(last, targetSuffix)) return true;
    // Если конечная папка — месяц (например .../Мурат Стандарт/Ноябрь), проверяем родителя
    if (getMonthIndexFromName(last) >= 0 && parts.length >= 2) {
        if (folderMatchesTarget(parts[parts.length - 2], targetSuffix)) return true;
    }
    return false;
}

function buildAutoPatternFromPath(pathStr) {
    const sep = String(pathStr || '').includes('\\') ? '\\' : '/';
    const parts = String(pathStr || '').split(/[\\/]/);
    const curYear = String(new Date().getFullYear());
    let changed = false;
    const mapped = parts.map(seg => {
        const low = String(seg || '').trim().toLowerCase();
        if (seg === curYear) {
            changed = true;
            return '{YEAR}';
        }
        if (MONTHS_RU.includes(low)) {
            changed = true;
            return '{MONTH}';
        }
        if (/^(0[1-9]|1[0-2])$/.test(low)) {
            changed = true;
            return '{MONTH_NUM}';
        }
        return seg;
    });
    return changed ? mapped.join(sep) : '';
}

function scoreDiscoveredCandidate(pathStr, hasDatesDirect) {
    let score = 0;
    const curYear = new Date().getFullYear();
    const yr = yearFromPath(pathStr);
    if (yr === curYear) score += 10000;
    else if (yr) score += yr;
    if (hasDatesDirect) score += 200;

    const parts = String(pathStr || '').split(/[\\/]/).filter(Boolean);
    for (let i = parts.length - 1; i >= 0; i--) {
        const mIdx = getMonthIndexFromName(parts[i]);
        if (mIdx >= 0) {
            score += (mIdx + 1) * 10;
            break;
        }
    }
    return score;
}

// Автопоиск папок по умолчанию на локальном сервере (Мурат Стандарт / Мурат Нестандарт / Ламинация)
async function autoDiscoverFoldersFromLocalServer(forceRediscover = false) {
    const needed = [];
    for (let i = 0; i < FOLDER_COUNT; i++) {
        if (forceRediscover || !folderPaths[i] || !String(folderPaths[i]).trim()) {
            needed.push(i);
        }
    }
    if (needed.length === 0) return false;

    if (!isLocalNetworkAvailable()) return false;
    let rootInfo;
    try {
        const r = await fetchWithTimeout('/api/files', {}, 2200);
        if (!r.ok) return false;
        rootInfo = await r.json();
        if (!rootInfo || rootInfo.error) return false;
    } catch (e) {
        return false;
    }

    updateStatus('Автопоиск папок линий на сервере...');
    const candidatesByIdx = [[], [], []];
    const visited = new Set();
    const curYear = new Date().getFullYear();
    const queue = [{ info: rootInfo, path: rootInfo.current_path || '', depth: 0 }];
    if (rootInfo.current_path) visited.add(normPath(rootInfo.current_path));

    const MAX_DEPTH = 4;
    const MAX_VISITS = 80;
    let visits = 0;

    while (queue.length > 0 && visits < MAX_VISITS) {
        const cur = queue.shift();
        visits++;
        const dirs = (cur.info.items || []).filter(it => it && it.is_directory);

        // Сортируем подпапки: сначала текущий год и более свежие месяцы
        dirs.sort((a, b) => {
            const na = String(a.name || '').trim();
            const nb = String(b.name || '').trim();
            const ya = /^20\d{2}$/.test(na) ? parseInt(na, 10) : 0;
            const yb = /^20\d{2}$/.test(nb) ? parseInt(nb, 10) : 0;
            if (ya !== yb) return yb - ya;
            const ma = getMonthIndexFromName(na);
            const mb = getMonthIndexFromName(nb);
            if (ma !== mb) return mb - ma;
            return na.localeCompare(nb, 'ru');
        });

        for (const d of dirs) {
            const dName = String(d.name || '').trim();
            const dPath = d.path || '';
            if (!dName || !dPath) continue;
            // Не проваливаемся в папки с датами и день/ночь
            if (extractDateFromFolderName(dName)) continue;
            if (dName.toLowerCase() === 'день' || dName.toLowerCase() === 'ночь') continue;

            // Если видим старый год (< текущего года - 1), пропускаем
            if (/^20\d{2}$/.test(dName) && parseInt(dName, 10) < curYear - 1) continue;

            let matchedAny = false;
            for (const idx of needed) {
                if (folderMatchesTarget(dName, DEFAULT_LINES[idx].folderSuffix)) {
                    matchedAny = true;
                    let hasDates = false;
                    try {
                        const subInfo = await listDir(dPath);
                        if (subInfo && Array.isArray(subInfo.items)) {
                            hasDates = subInfo.items.some(x => x.is_directory && extractDateFromFolderName(x.name));
                        }
                    } catch (e) {}
                    candidatesByIdx[idx].push({
                        path: dPath,
                        score: scoreDiscoveredCandidate(dPath, hasDates)
                    });
                }
            }

            if (!matchedAny && cur.depth < MAX_DEPTH) {
                const k = normPath(dPath);
                if (!visited.has(k)) {
                    visited.add(k);
                    try {
                        const subInfo = await listDir(dPath);
                        if (subInfo) {
                            queue.push({ info: subInfo, path: dPath, depth: cur.depth + 1 });
                        }
                    } catch (e) {
                        // при обрыве связи прекращаем обход
                        return false;
                    }
                }
            }
        }
    }

    let foundAny = false;
    for (const idx of needed) {
        const list = candidatesByIdx[idx];
        if (list.length > 0) {
            list.sort((a, b) => b.score - a.score);
            const bestPath = list[0].path;
            folderPaths[idx] = bestPath;
            if (!getLineName(idx)) {
                folderNames[idx] = DEFAULT_LINES[idx].name;
            }
            const autoPat = buildAutoPatternFromPath(bestPath);
            if (autoPat) {
                folderPatterns[idx] = autoPat;
            }
            foundAny = true;
        }
    }

    if (foundAny) {
        ensureActiveIndexValid();
        saveAllSettings();
        uploadConfigToYandexDisk();
        updateActiveDisplay();
    }
    return foundAny;
}

// Автоподстановка путей линий из app:/cache.json на Яндекс Диске при первом запуске вне цехового Wi-Fi
function autoDiscoverFoldersFromYandexCache(cacheObj, forceRediscover = false) {
    if (!cacheObj || !Array.isArray(cacheObj.lines) || cacheObj.lines.length === 0) return false;
    const remoteLines = cacheObj.lines;
    let changed = false;

    for (let i = 0; i < FOLDER_COUNT; i++) {
        if (!forceRediscover && folderPaths[i] && String(folderPaths[i]).trim()) continue;
        const def = DEFAULT_LINES[i];
        const matches = remoteLines.filter(rl =>
            pathMatchesTargetSuffix(rl.directory, def.folderSuffix) ||
            folderMatchesTarget(rl.name, def.folderSuffix)
        );
        if (matches.length > 0) {
            matches.sort((a, b) =>
                scoreDiscoveredCandidate(b.directory, true) - scoreDiscoveredCandidate(a.directory, true)
            );
            const bestDir = matches[0].directory || '';
            if (bestDir) {
                if (!getLineName(i)) folderNames[i] = def.name;
                folderPaths[i] = bestDir;
                const autoPat = buildAutoPatternFromPath(bestDir);
                if (autoPat) folderPatterns[i] = autoPat;
                changed = true;
            }
        }
    }

    if (changed) {
        ensureActiveIndexValid();
        saveAllSettings();
        updateActiveDisplay();
    }
    return changed;
}

// Загрузка данных смен из app:/cache.json на Яндекс Диске
async function loadFromYandexDisk(showErrors) {
    if (!yandexDiskEnabled || !getEffectiveYandexToken()) return false;
    if (!isEmployeeAccessAllowed()) return false;
    try {
        setHeaderBrandLoading(true);
        if (!currentBlocks || currentBlocks.length === 0) updateStatus('Загрузка данных...', true);
        const rawText = await yandexDownloadText('app:/cache.json');
        if (!rawText) throw new Error('Пустой ответ cache.json');
        const cacheObj = JSON.parse(rawText);
        lastYandexCache = cacheObj;
        applyServerUiConfigPayload(cacheObj);
        if (cacheObj.weather && typeof cacheObj.weather === 'object') {
            applyExternalWeatherPayload(cacheObj.weather);
        }
        const remoteLines = Array.isArray(cacheObj.lines) ? cacheObj.lines : [];
        if (remoteLines.length === 0) {
            throw new Error('На сервере нет данных линий');
        }

        // Автоматически дозаполняем пустые пути для линий по умолчанию из cache.json
        autoDiscoverFoldersFromYandexCache(cacheObj, false);

        let configured = getConfiguredIndexes();
        if (configured.length === 0) {
            const groupedByLine = [];
            const seenGroup = new Set();
            for (const rl of remoteLines) {
                const hint = extractLineFolderHintJs(rl.directory) || rl.name || 'Линия';
                const key = hint.toLowerCase();
                if (!seenGroup.has(key) && groupedByLine.length < FOLDER_COUNT) {
                    seenGroup.add(key);
                    groupedByLine.push({ name: rl.name || hint, path: rl.directory || '' });
                }
            }
            groupedByLine.forEach((g, i) => {
                if (!getLineName(i)) folderNames[i] = g.name;
                folderPaths[i] = g.path;
            });
            if (groupedByLine.length > 0) {
                ensureActiveIndexValid();
                saveAllSettings();
                updateActiveDisplay();
                configured = getConfiguredIndexes();
            }
        }

        let matchedAny = false;
        const scanStamp = cacheObj.updated_iso ? new Date(cacheObj.updated_iso) : new Date();
        const validStamp = isNaN(scanStamp.getTime()) ? new Date() : scanStamp;

        for (const idx of configured) {
            const lName = getLineName(idx);
            const lNameLow = lName.toLowerCase();
            const basePath = folderPatterns[idx] ? resolvePath(folderPatterns[idx]) : folderPaths[idx];
            const normBase = normSlashPath(basePath);
            const targetSuffix = getMeaningfulEndFolder(basePath) || (DEFAULT_LINES[idx] ? DEFAULT_LINES[idx].folderSuffix : '');

            const matchedEntries = remoteLines.filter(rl => {
                const rDir = normSlashPath(rl.directory);
                const rName = String(rl.name || '').trim().toLowerCase();
                if (normBase && rDir && (rDir === normBase || rDir.startsWith(normBase + '/') || normBase.startsWith(rDir + '/'))) {
                    return true;
                }
                if (targetSuffix && pathMatchesTargetSuffix(rl.directory, targetSuffix)) {
                    return true;
                }
                if (lNameLow && rName && rName === lNameLow) {
                    return true;
                }
                return false;
            });

            // Если линия всего 1 и не совпала по имени/пути — пробуем взять все данные из cache.json
            const effectiveEntries = (matchedEntries.length > 0)
                ? matchedEntries
                : (configured.length === 1 ? remoteLines : []);

            if (effectiveEntries.length === 0) continue;

            const collected = [];
            for (const ent of effectiveEntries) {
                const blks = Array.isArray(ent.blocks) ? ent.blocks : [];
                for (const b of blks) {
                    collected.push(Object.assign({}, b, {
                        lineName: lName,
                        sourcePath: ent.directory || basePath || ''
                    }));
                }
            }

            blocksByFolder[idx] = trimToFreshest(collected, blockLimit);
            lastScanTime[idx] = validStamp;
            syncAndroidKnownFoldersForLine(idx, collected);
            matchedAny = true;
        }

        if (matchedAny) {
            lastDataSource = 'yandex';
            saveCachedData();
            if (blocksByFolder[activeIndex]) {
                currentBlocks = blocksByFolder[activeIndex];
                displayBlocks(currentBlocks);
                prepareChartDataFromBlocks(currentBlocks);
            }
            const upd = cacheObj.updated_at || formatCacheTime(validStamp);
            updateStatus('Данные обновлены (' + upd + ')');
            return true;
        }
        if (showErrors) {
            updateStatus('Не найдено подходящих линий');
        }
        return false;
    } catch (e) {
        console.warn('Ошибка загрузки с Яндекс Диска:', e);
        if (showErrors) {
            updateStatus('Ошибка загрузки данных: ' + e.message);
        }
        return false;
    } finally {
        if (!isScanning) setHeaderBrandLoading(false);
    }
}

const MONTHS_RU = ['январь','февраль','март','апрель','май','июнь','июль','август','сентябрь','октябрь','ноябрь','декабрь'];

