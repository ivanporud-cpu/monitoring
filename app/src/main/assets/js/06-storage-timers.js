// ==================== ХЕЛПЕРЫ ПРОВЕРКИ ПАПОК ====================
// Название линии (пустая строка, если не указано)
function getLineName(idx) {
    if (idx < 0 || idx >= FOLDER_COUNT) return '';
    const n = folderNames[idx];
    return n ? String(n).trim() : '';
}

// Линия участвует в работе (перелистывание, сканирование), только если у неё указано ИМЯ.
// Папка по умолчанию есть всегда, поэтому критерий — название линии.
// Без пути сканировать нечего, поэтому путь тоже должен быть.
function isFolderConfigured(idx) {
    if (idx < 0 || idx >= FOLDER_COUNT) return false;
    if (!getLineName(idx)) return false;
    const p = folderPaths[idx];
    return !!(p && String(p).trim());
}

// Название для сообщений в статусе
function lineLabel(idx) {
    return getLineName(idx) || ('линия ' + (idx + 1));
}

function getConfiguredIndexes() {
    const arr = [];
    for (let i = 0; i < FOLDER_COUNT; i++) {
        if (isFolderConfigured(i)) arr.push(i);
    }
    return arr;
}

// ==================== ХЕЛПЕРЫ ДЕДУПЛИКАЦИИ И БЫСТРОЙ ПРОВЕРКИ СЕТИ ====================
function getBlockImpostCount(block) {
    if (!block || !block.total_counts) return 0;
    const tc = block.total_counts;
    return (tc.Ипостов !== undefined && tc.Ипостов !== null) ? (tc.Ипостов || 0) : (tc.Импостов || 0);
}

function getBlockDedupKey(block) {
    if (!block) return '';
    const shift = String(block.day_night || '').trim().toLowerCase();
    const normName = String(block.folder_name || '').trim().toLowerCase().replace(/\s+/g, ' ');
    const d = getBlockDate(block);
    if (d) {
        const iso = d.getFullYear() + '-' + String(d.getMonth() + 1).padStart(2, '0') + '-' + String(d.getDate()).padStart(2, '0');
        const isPureDateName = /^\d{1,2}[.\-]\d{1,2}(?:[.\-]\d{2,4})?$/.test(normName) || /^\d{4}-\d{2}-\d{2}$/.test(normName);
        return iso + '|' + (isPureDateName ? iso : normName) + '|' + shift;
    }
    return 'nodate|' + normName + '|' + shift;
}

function scoreBlockRichness(b) {
    if (!b) return -1;
    const processed = b.processed ? 1000000 : 0;
    const filesLen = Array.isArray(b.files) ? b.files.length * 1000 : 0;
    const tc = b.total_counts || {};
    const sumCnt = (getBlockImpostCount(b) + (tc.Створки || 0) + (tc.Рамы || 0) + (tc.Заполнения || 0));
    const hasPack = b.pack_id ? 500 : 0;
    return processed + filesLen + hasPack + sumCnt;
}

function deduplicateBlocks(blocks) {
    if (!Array.isArray(blocks) || blocks.length <= 1) return Array.isArray(blocks) ? blocks : [];
    const byKey = new Map();
    const order = [];
    for (const b of blocks) {
        if (!b) continue;
        const key = getBlockDedupKey(b);
        if (!byKey.has(key)) {
            byKey.set(key, b);
            order.push(key);
        } else {
            const prev = byKey.get(key);
            if (scoreBlockRichness(b) >= scoreBlockRichness(prev)) {
                byKey.set(key, b);
            }
        }
    }
    return order.map(k => byKey.get(k));
}

function isLocalNetworkAvailable() {
    if (window.AndroidApp && typeof window.AndroidApp.isWifiConnected === 'function') {
        try { return !!window.AndroidApp.isWifiConnected(); } catch (e) {}
    }
    return true;
}

let lastQuickProbeTime = 0;
let lastQuickProbeOk = false;

async function quickProbeLocalServer(timeoutMs = 2000) {
    if (!isLocalNetworkAvailable()) {
        lastQuickProbeOk = false;
        lastQuickProbeTime = Date.now();
        return false;
    }
    if (lastQuickProbeOk && (Date.now() - lastQuickProbeTime < 4000)) {
        return true;
    }
    try {
        const r = await fetchWithTimeout('/api/files', {}, timeoutMs);
        const ok = !!(r && r.ok);
        lastQuickProbeOk = ok;
        lastQuickProbeTime = Date.now();
        return ok;
    } catch (e) {
        lastQuickProbeOk = false;
        lastQuickProbeTime = Date.now();
        return false;
    }
}

// ==================== FETCH С ТАЙМАУТОМ ====================
async function fetchWithTimeout(url, options = {}, timeoutMs = 8000) {
    const controller = new AbortController();
    const id = setTimeout(() => controller.abort(), timeoutMs);
    try {
        const response = await fetch(url, { ...options, signal: controller.signal });
        return response;
    } finally {
        clearTimeout(id);
    }
}

// ==================== ДНИ НЕДЕЛИ ====================
function getFullWeekday(shortWeekday) {
    const weekdaysMap = {
        'ПН':'Понедельник','ВТ':'Вторник','СР':'Среда',
        'ЧТ':'Четверг','ПТ':'Пятница','СБ':'Суббота','ВС':'Воскресенье',
        'ПН.':'Понедельник','ВТ.':'Вторник','СР.':'Среда',
        'ЧТ.':'Четверг','ПТ.':'Пятница','СБ.':'Суббота','ВС.':'Воскресенье',
        'пн':'Понедельник','вт':'Вторник','ср':'Среда',
        'чт':'Четверг','пт':'Пятница','сб':'Суббота','вс':'Воскресенье'
    };
    if (typeof shortWeekday === 'string') {
        const trimmed = shortWeekday.trim().toUpperCase();
        if (weekdaysMap[trimmed]) return weekdaysMap[trimmed];
        for (const [key, value] of Object.entries(weekdaysMap)) {
            if (trimmed.includes(key) || key.includes(trimmed)) return value;
        }
        return shortWeekday;
    }
    return shortWeekday;
}

// ==================== РАСЧЁТ УСЛОВНЫХ ОКОН ====================
function calculateConditionalWindows(counts, lineIdx) {
    const coeffs = getWeightsForLine(lineIdx);
    const izd = counts.Рамы || 0;
    const stv = counts.Створки || 0;
    const imp = (counts.Ипостов !== undefined && counts.Ипостов !== null) ? (counts.Ипостов || 0) : (counts.Импостов || 0);
    const zap = counts.Заполнения || 0;
    let finalZap = zap;
    if (zap === 0 && izd > 0) {
        finalZap = imp > 0 ? (izd + imp) : izd;
    }
    let baseIzd = izd;
    let needsRecovery = false;
    if (baseIzd === 0) {
        if (stv > 0) { baseIzd = stv / RECOVERY_COEFFS.stv_to_izd; needsRecovery = true; }
        else if (finalZap > 0) { baseIzd = finalZap / RECOVERY_COEFFS.zap_to_izd; needsRecovery = true; }
        else if (imp > 0) { baseIzd = imp / RECOVERY_COEFFS.imp_to_izd; needsRecovery = true; }
    }
    const finalIzd = izd > 0 ? izd : baseIzd;
    const finalStv = stv > 0 ? stv : (baseIzd * RECOVERY_COEFFS.stv_to_izd);
    const finalImp = imp > 0 ? imp : (baseIzd * RECOVERY_COEFFS.imp_to_izd);
    const finalZapFinal = finalZap > 0 ? finalZap : (baseIzd * RECOVERY_COEFFS.zap_to_izd);
    const windows = (coeffs.izd * finalIzd) +
                   (coeffs.stv * finalStv) +
                   (coeffs.imp * finalImp) +
                   (coeffs.zap * finalZapFinal);
    return {
        windows: Math.round(windows),
        zap: Math.round(finalZapFinal),
        izd: Math.round(finalIzd),
        stv: Math.round(finalStv),
        imp: Math.round(finalImp),
        needsRecovery: needsRecovery
    };
}

// ==================== МАКРОСЫ ====================
function resolvePath(pattern, date) {
    if (!pattern) return '';
    const now = date || new Date();
    const year = now.getFullYear();
    const monthIndex = now.getMonth();
    const monthName = MONTHS_RU[monthIndex];
    const monthNum = String(monthIndex + 1).padStart(2, '0');
    return pattern
        .replace(/\{YEAR\}/g, year)
        .replace(/\{MONTH\}/g, monthName)
        .replace(/\{MONTH_NUM\}/g, monthNum);
}

// ==================== ИНТЕРФЕЙС ====================
function updateBodyScrollLock() {
    document.body.classList.toggle('modal-open', isAnyModalOpen());
    if (typeof tvSyncFocusAfterUiChange === 'function') {
        tvSyncFocusAfterUiChange();
    }
}

function showFileManager(index) {
    pendingFolderIndex = index;
    document.getElementById('fmLineIndex').textContent = index + 1;
    document.getElementById('fileManager').style.display = 'block';
    updateBodyScrollLock();
    loadDirectoryContents(null);
}

function hideFileManager() {
    document.getElementById('fileManager').style.display = 'none';
    updateBodyScrollLock();
}

function showFilesModal() {
    initBarcodeScanButtons();
    document.getElementById('filesModal').style.display = 'block';
    updateBodyScrollLock();
}
function hideFilesModal() {
    document.getElementById('filesModal').style.display = 'none';
    updateBodyScrollLock();
}

function updateSwitchIntervalState() {
    const cb = document.getElementById('autoSwitchEnabledCheckbox');
    const grp = document.getElementById('switchIntervalGroup');
    const inp = document.getElementById('switchInterval');
    const enabled = cb ? cb.checked : autoSwitchEnabled;
    if (grp) grp.classList.toggle('disabled-group', !enabled);
    if (inp) inp.disabled = !enabled;
}

function showSettingsModal() {
    document.getElementById('settingsModal').style.display = 'block';
    updateBodyScrollLock();
    document.getElementById('switchInterval').value = switchInterval;
    document.getElementById('refreshInterval').value = Math.max(1, Math.min(1440, Math.round((refreshInterval || 600) / 60)));
    document.getElementById('blockLimit').value = blockLimit;
    document.getElementById('lineName0').value = getLineName(0);
    document.getElementById('lineName1').value = getLineName(1);
    document.getElementById('lineName2').value = getLineName(2);
    for (let i = 0; i < FOLDER_COUNT; i++) {
        const w = LINE_WINDOW_COEFFS[i] || DEFAULT_LINE_WEIGHTS[i];
        const tEl = document.getElementById('weightsLineTitle' + i);
        if (tEl) tEl.textContent = 'Линия ' + (i + 1) + ' — ' + (getLineName(i) || DEFAULT_LINES[i].name);
        const iEl = document.getElementById('weightIzd' + i);
        const sEl = document.getElementById('weightStv' + i);
        const mEl = document.getElementById('weightImp' + i);
        const zEl = document.getElementById('weightZap' + i);
        if (iEl) iEl.value = w.izd;
        if (sEl) sEl.value = w.stv;
        if (mEl) mEl.value = w.imp;
        if (zEl) zEl.value = w.zap;
    }
    document.getElementById('fontDateTitle').value = fontSizes.dateTitle;
    document.getElementById('fontWeekday').value = fontSizes.weekday;
    document.getElementById('fontLineName').value = fontSizes.lineName;
    document.getElementById('fontCountValue').value = fontSizes.countValue;
    document.getElementById('folderPattern0').value = folderPatterns[0] || '';
    document.getElementById('folderPattern1').value = folderPatterns[1] || '';
    document.getElementById('folderPattern2').value = folderPatterns[2] || '';
    document.getElementById('showChartCheckbox').checked = showChart;
    const autoScrollCb = document.getElementById('autoScrollTilesCheckbox');
    if (autoScrollCb) autoScrollCb.checked = autoScrollTiles;
    const autoSwCb = document.getElementById('autoSwitchEnabledCheckbox');
    if (autoSwCb) autoSwCb.checked = autoSwitchEnabled;
    updateSwitchIntervalState();
    const notifyCb = document.getElementById('notifyNewDaysCheckbox');
    if (notifyCb) notifyCb.checked = notifyNewDays;
    const ydEnCb = document.getElementById('yandexDiskEnabledCheckbox');
    if (ydEnCb) ydEnCb.checked = yandexDiskEnabled;
    const ydTokInp = document.getElementById('yandexTokenInput');
    if (ydTokInp) {
        const effTok = (typeof getEffectiveYandexToken === 'function') ? getEffectiveYandexToken() : (yandexToken || '');
        ydTokInp.value = (effTok === 'proxy' || effTok === 'desktop') ? '' : effTok;
        ydTokInp.type = 'password';
    }
    const toggleYdBtn = document.getElementById('toggleYandexTokenBtn');
    if (toggleYdBtn) toggleYdBtn.textContent = 'Показать';
    document.getElementById('scalePercent').value = scalePercent;
    const isDark = document.documentElement.getAttribute('data-theme') === 'dark';
    document.getElementById('darkThemeCheckbox').checked = isDark;
    const lowSpecCb = document.getElementById('lowSpecModeCheckbox');
    if (lowSpecCb) lowSpecCb.checked = !!(window.isLowSpecMode && window.isLowSpecMode());
    if (window.isDesktopApp && window.isDesktopApp() && typeof window.refreshDesktopSettingsUi === 'function') {
        window.refreshDesktopSettingsUi();
    }
    updateOpenMeteoStatusInSettings();
    const cidEl = document.getElementById('clientIdDevText');
    if (cidEl) cidEl.textContent = getOrCreateClientId();
    updateEmployeeAuthSettingsLabel();

    const tvOriGrp = document.getElementById('tvOrientationSettingsGroup');
    if (tvOriGrp) {
        const showTvOri = isTvMode();
        tvOriGrp.style.display = showTvOri ? 'block' : 'none';
        if (showTvOri) {
            updateTvRotationUi(readInitialTvRotation());
        }
    }

    if (window.AndroidApp) {
        const srvInp = document.getElementById('apkServerUrlInput');
        if (srvInp) srvInp.value = window.AndroidApp.getServerUrl() || '';
        const verEl = document.getElementById('appVersionText');
        const updBtn = document.getElementById('checkAppUpdateBtn');
        if (verEl && typeof window.AndroidApp.getAppVersion === 'function') {
            try { verEl.textContent = 'Версия приложения: ' + window.AndroidApp.getAppVersion(); } catch (e) {}
        }
        if (updBtn && typeof window.AndroidApp.checkAppUpdateManual === 'function') {
            updBtn.style.display = 'inline-block';
        }
    }
}
let devSettingsTapCount = 0;
let devSettingsTapTimer = null;

function hideSettingsModal() {
    const sm = document.getElementById('settingsModal');
    if (sm) {
        sm.style.display = 'none';
        sm.classList.remove('dev-unlocked');
    }
    devSettingsTapCount = 0;
    clearTimeout(devSettingsTapTimer);
    updateBodyScrollLock();
}

let statusFadeTimerId = null;
let statusHideTimerId = null;

function hideStatusMessageNow() {
    const el = document.getElementById('statusMessage');
    if (!el) return;
    if (statusFadeTimerId) { clearTimeout(statusFadeTimerId); statusFadeTimerId = null; }
    if (statusHideTimerId) { clearTimeout(statusHideTimerId); statusHideTimerId = null; }
    el.classList.remove('status-fading');
    el.classList.add('status-hidden');
}

function updateStatus(msg, sticky = false) {
    const el = document.getElementById('statusMessage');
    if (!el) return;
    if (statusFadeTimerId) { clearTimeout(statusFadeTimerId); statusFadeTimerId = null; }
    if (statusHideTimerId) { clearTimeout(statusHideTimerId); statusHideTimerId = null; }

    if (!msg) {
        el.classList.remove('status-fading');
        el.classList.add('status-hidden');
        return;
    }
    el.textContent = msg;
    el.classList.remove('status-hidden', 'status-fading');

    if (!sticky) {
        statusFadeTimerId = setTimeout(() => {
            el.classList.add('status-fading');
            statusHideTimerId = setTimeout(() => {
                el.classList.add('status-hidden');
                el.classList.remove('status-fading');
            }, 300);
        }, 5000);
    }
}

function renderLineTabs() {
    const tabsEl = document.getElementById('lineTabs');
    if (!tabsEl) return;
    const configured = getConfiguredIndexes();
    if (configured.length === 0) {
        tabsEl.innerHTML = '';
        return;
    }
    tabsEl.innerHTML = configured.map(idx => {
        const activeCls = idx === activeIndex ? ' active' : '';
        return '<button type="button" class="line-tab-btn' + activeCls + '" data-tab-idx="' + idx + '">' +
            escapeHtmlSimple(getLineName(idx)) + '</button>';
    }).join('');

    tabsEl.querySelectorAll('.line-tab-btn').forEach(btn => {
        btn.addEventListener('click', function() {
            const targetIdx = parseInt(this.getAttribute('data-tab-idx'), 10);
            if (isNaN(targetIdx) || targetIdx === activeIndex) return;
            const cfg = getConfiguredIndexes();
            const curPos = cfg.indexOf(activeIndex);
            const tgtPos = cfg.indexOf(targetIdx);
            const step = (curPos >= 0 && tgtPos >= 0 && tgtPos < curPos) ? -1 : 1;
            switchToSpecificFolder(targetIdx, step);
        });
    });
}

function switchToSpecificFolder(targetIdx, animDir) {
    if (!isFolderConfigured(targetIdx)) return;
    activeIndex = targetIdx;
    currentDirectory = folderPaths[activeIndex];
    updateActiveDisplay();
    if (blocksByFolder[activeIndex]) {
        currentBlocks = blocksByFolder[activeIndex];
        displayBlocks(currentBlocks);
        prepareChartDataFromBlocks(currentBlocks);
        const timeStr = formatCacheTime(lastScanTime[activeIndex]);
        updateStatus('Линия: ' + lineLabel(activeIndex) + ' (блоков: ' + blocksByFolder[activeIndex].length + ', данные от ' + timeStr + ')');
    } else {
        currentBlocks = [];
        document.getElementById('blocksGrid').innerHTML =
            '<div class="status-message">Данные для линии ещё не загружены. Потяните вниз для обновления.</div>';
        chartData = [];
        updateChart();
        updateStatus('Линия: ' + lineLabel(activeIndex) + ' (нет данных)');
    }
    if (autoSwitchEnabled && switchInterval > 0) {
        switchCountdown = switchInterval;
        updateSwitchCountdownDisplay();
    }
}

function updateActiveDisplay() {
    // Подсветка «Активна» в настройках
    for (let i = 0; i < FOLDER_COUNT; i++) {
        const grp = document.getElementById('folderGroup' + i);
        if (!grp) continue;
        const isConfigured = isFolderConfigured(i);
        grp.classList.toggle('active', (i === activeIndex) && isConfigured);
    }
    // Отображение путей в настройках
    for (let i = 0; i < FOLDER_COUNT; i++) {
        const pathDisplay = folderPatterns[i] ? resolvePath(folderPatterns[i]) : folderPaths[i];
        const el = document.getElementById('folderPath' + i);
        if (!el) continue;
        const hasName = !!getLineName(i);
        const hasPath = !!(pathDisplay && String(pathDisplay).trim());
        if (!hasName) {
            el.textContent = 'Название не указано (линия пропускается)' + (hasPath ? '\n' + pathDisplay : '');
            el.style.whiteSpace = 'pre-line';
            el.classList.add('unconfigured');
        } else if (!hasPath) {
            el.textContent = 'Не выбрана (пропускается)';
            el.style.whiteSpace = '';
            el.classList.add('unconfigured');
        } else {
            el.textContent = pathDisplay;
            el.style.whiteSpace = '';
            el.classList.remove('unconfigured');
        }
    }
    renderLineTabs();
}

function resolveAllPaths() {
    let anyChanged = false;
    for (let i = 0; i < FOLDER_COUNT; i++) {
        if (folderPatterns[i]) {
            const resolved = resolvePath(folderPatterns[i]);
            if (resolved && resolved !== folderPaths[i]) {
                folderPaths[i] = resolved;
                anyChanged = true;
            }
        }
    }
    if (anyChanged) {
        if (folderPatterns[activeIndex]) {
            currentDirectory = folderPaths[activeIndex] || '';
        }
        ensureActiveIndexValid();
        updateActiveDisplay();
        updateStatus('Пути обновлены по макросам');
    } else {
        updateStatus('Пути не изменились');
    }
}

// Гарантирует, что activeIndex указывает на настроенную папку
function ensureActiveIndexValid() {
    if (isFolderConfigured(activeIndex)) return true;
    const configured = getConfiguredIndexes();
    if (configured.length > 0) {
        activeIndex = configured[0];
        currentDirectory = folderPaths[activeIndex];
    } else {
        activeIndex = 0;
        currentDirectory = '';
    }
    return false;
}

function applyChartVisibility() {
    const container = document.getElementById('chartContainer');
    if (showChart) container.classList.remove('hidden');
    else container.classList.add('hidden');
}

function applyScale() {
    const baseSize = 16 * (scalePercent / 100);
    document.documentElement.style.fontSize = baseSize + 'px';
}

// ==================== LOCALSTORAGE ====================
function saveAllSettings() {
    localStorage.setItem(STORAGE_KEYS.PATHS, JSON.stringify(folderPaths));
    localStorage.setItem(STORAGE_KEYS.PATTERNS, JSON.stringify(folderPatterns));
    localStorage.setItem(STORAGE_KEYS.NAMES, JSON.stringify(folderNames));
    localStorage.setItem(STORAGE_KEYS.SWITCH_INTERVAL, String(switchInterval));
    localStorage.setItem(STORAGE_KEYS.AUTO_SWITCH_ENABLED, String(autoSwitchEnabled));
    localStorage.setItem(STORAGE_KEYS.REFRESH_INTERVAL, String(refreshInterval));
    localStorage.setItem(STORAGE_KEYS.BLOCK_LIMIT, String(blockLimit));
    localStorage.setItem(STORAGE_KEYS.WEIGHTS_BY_LINE, JSON.stringify(LINE_WINDOW_COEFFS));
    localStorage.setItem(STORAGE_KEYS.WEIGHTS, JSON.stringify(LINE_WINDOW_COEFFS[0]));
    localStorage.setItem(STORAGE_KEYS.FONTS, JSON.stringify(fontSizes));
    localStorage.setItem(STORAGE_KEYS.SHOW_CHART, String(showChart));
    localStorage.setItem(STORAGE_KEYS.AUTO_SCROLL_TILES, String(autoScrollTiles));
    localStorage.setItem(STORAGE_KEYS.SCALE, String(scalePercent));
    localStorage.setItem(STORAGE_KEYS.NOTIFY_NEW_DAYS, String(notifyNewDays));
    localStorage.setItem(STORAGE_KEYS.YANDEX_ENABLED, String(yandexDiskEnabled));
    localStorage.setItem(STORAGE_KEYS.YANDEX_TOKEN, getEffectiveYandexToken());
    syncAndroidNotificationConfig(false);
    if (window.AndroidApp && typeof window.AndroidApp.syncYandexConfig === 'function') {
        try { window.AndroidApp.syncYandexConfig(getEffectiveYandexToken(), !!yandexDiskEnabled); } catch (e) {}
    }
    if (window.isDesktopApp && window.isDesktopApp() && typeof window.desktopSaveSettingsPatch === 'function') {
        window.desktopSaveSettingsPatch({ yandexEnabled: !!yandexDiskEnabled, yandexToken: getEffectiveYandexToken() });
    }
}

function syncAndroidNotificationConfig(resetAll) {
    if (!window.AndroidApp || typeof window.AndroidApp.syncLinesConfig !== 'function') return;
    try {
        const lines = [];
        for (let i = 0; i < FOLDER_COUNT; i++) {
            const resolved = folderPatterns[i] ? resolvePath(folderPatterns[i]) : folderPaths[i];
            lines.push({
                idx: i,
                name: getLineName(i),
                path: resolved || folderPaths[i] || '',
                pattern: folderPatterns[i] || ''
            });
        }
        window.AndroidApp.syncLinesConfig(JSON.stringify(lines), !!notifyNewDays, !!resetAll);
    } catch (e) {
        console.warn('Ошибка синхронизации настроек уведомлений с Android:', e);
    }
}

function syncAndroidKnownFoldersForLine(idx, blocks) {
    if (!window.AndroidApp || typeof window.AndroidApp.syncKnownFolders !== 'function') return;
    if (!isFolderConfigured(idx) || !Array.isArray(blocks)) return;
    try {
        const names = [];
        const seen = new Set();
        blocks.forEach(b => {
            if (b && b.folder_name) {
                const raw = String(b.folder_name).trim();
                const key = raw.toLowerCase();
                if (raw && !seen.has(key)) {
                    seen.add(key);
                    names.push(raw);
                }
            }
        });
        window.AndroidApp.syncKnownFolders(idx, JSON.stringify(names));
    } catch (e) {
        console.warn('Ошибка синхронизации известных дней с Android:', e);
    }
}

function loadAllSettings() {
    const paths = localStorage.getItem(STORAGE_KEYS.PATHS);
    if (paths) {
        try {
            const p = JSON.parse(paths);
            if (Array.isArray(p) && p.length === FOLDER_COUNT) folderPaths = p;
        } catch(e) {}
    }
    const patterns = localStorage.getItem(STORAGE_KEYS.PATTERNS);
    if (patterns) {
        try {
            const p = JSON.parse(patterns);
            if (Array.isArray(p) && p.length === FOLDER_COUNT) folderPatterns = p;
        } catch(e) {}
    }
    const names = localStorage.getItem(STORAGE_KEYS.NAMES);
    if (names) {
        try {
            const n = JSON.parse(names);
            if (Array.isArray(n) && n.length === FOLDER_COUNT) folderNames = n;
        } catch(e) {}
    } else {
        // Первый запуск: проставляем 3 линии по умолчанию
        folderNames = DEFAULT_LINES.map(l => l.name);
    }
    if (folderNames.every(x => !x || !String(x).trim()) && folderPaths.every(x => !x || !String(x).trim())) {
        folderNames = DEFAULT_LINES.map(l => l.name);
    }
    const interval = localStorage.getItem(STORAGE_KEYS.SWITCH_INTERVAL);
    if (interval) {
        const val = parseInt(interval);
        if (!isNaN(val) && val >= 5) switchInterval = val;
    }
    const autoSw = localStorage.getItem(STORAGE_KEYS.AUTO_SWITCH_ENABLED);
    if (autoSw !== null) {
        autoSwitchEnabled = autoSw === 'true';
    }
    const refresh = localStorage.getItem(STORAGE_KEYS.REFRESH_INTERVAL);
    if (refresh) {
        const val = parseInt(refresh, 10);
        if (!isNaN(val) && val >= 60) {
            refreshInterval = Math.min(86400, Math.max(60, Math.round(val / 60) * 60));
        }
    }
    const bl = localStorage.getItem(STORAGE_KEYS.BLOCK_LIMIT);
    if (bl) {
        const val = parseInt(bl);
        if (!isNaN(val) && val >= 1 && val <= 200) blockLimit = val;
    }
    const weightsByLine = localStorage.getItem(STORAGE_KEYS.WEIGHTS_BY_LINE);
    if (weightsByLine) {
        try {
            const arr = JSON.parse(weightsByLine);
            if (Array.isArray(arr) && arr.length === FOLDER_COUNT) {
                for (let i = 0; i < FOLDER_COUNT; i++) {
                    const w = arr[i] || {};
                    const defW = DEFAULT_LINE_WEIGHTS[i];
                    LINE_WINDOW_COEFFS[i] = {
                        izd: parseWeightVal(w.izd, defW.izd),
                        stv: parseWeightVal(w.stv, defW.stv),
                        imp: parseWeightVal(w.imp, defW.imp),
                        zap: parseWeightVal(w.zap, defW.zap)
                    };
                }
                WINDOW_COEFFS = LINE_WINDOW_COEFFS[0];
            }
        } catch(e) {}
    }
    const weightsTsSaved = localStorage.getItem(STORAGE_KEYS.WEIGHTS_SERVER_TS);
    if (weightsTsSaved) {
        const tsVal = normServerTsMs(weightsTsSaved);
        if (tsVal > 0) serverWeightsUpdatedTs = tsVal;
    }
    const fonts = localStorage.getItem(STORAGE_KEYS.FONTS);
    if (fonts) {
        try {
            const f = JSON.parse(fonts);
            if (f.dateTitle) fontSizes.dateTitle = f.dateTitle;
            if (f.weekday) fontSizes.weekday = f.weekday;
            if (f.lineName) fontSizes.lineName = f.lineName;
            if (f.countValue) fontSizes.countValue = f.countValue;
        } catch(e) {}
    }
    const show = localStorage.getItem(STORAGE_KEYS.SHOW_CHART);
    if (show !== null) {
        showChart = show === 'true';
    }
    const autoScrollSaved = localStorage.getItem(STORAGE_KEYS.AUTO_SCROLL_TILES);
    if (autoScrollSaved !== null) {
        autoScrollTiles = autoScrollSaved === 'true';
    }
    const scale = localStorage.getItem(STORAGE_KEYS.SCALE);
    if (scale !== null) {
        const val = parseInt(scale);
        if (!isNaN(val) && val >= 50 && val <= 200) {
            scalePercent = val;
        }
    }
    const notifySaved = localStorage.getItem(STORAGE_KEYS.NOTIFY_NEW_DAYS);
    if (notifySaved !== null) {
        notifyNewDays = notifySaved === 'true';
    }
    const ydEnSaved = localStorage.getItem(STORAGE_KEYS.YANDEX_ENABLED);
    if (ydEnSaved !== null) {
        yandexDiskEnabled = ydEnSaved === 'true';
    } else if (window.AndroidApp && typeof window.AndroidApp.isYandexEnabled === 'function') {
        try { yandexDiskEnabled = !!window.AndroidApp.isYandexEnabled(); } catch (e) {}
    }
    const ydTokSaved = String(localStorage.getItem(STORAGE_KEYS.YANDEX_TOKEN) || '').trim();
    if (ydTokSaved && ydTokSaved !== 'proxy' && ydTokSaved !== 'desktop') {
        yandexToken = ydTokSaved;
    } else if (window.AndroidApp && typeof window.AndroidApp.getYandexToken === 'function') {
        try {
            const t = window.AndroidApp.getYandexToken();
            if (t && t.trim()) yandexToken = t.trim();
        } catch (e) {}
    } else if (window.isDesktopApp && window.isDesktopApp() && window.__desktopInfo && window.__desktopInfo.yandexToken) {
        yandexToken = String(window.__desktopInfo.yandexToken).trim();
    }
    if (!yandexToken) yandexToken = DEFAULT_YANDEX_TOKEN;
}

const DAY_CACHE_MAX_AGE_DAYS = 45;
const DAY_CACHE_MAX_ENTRIES = 220;

function pruneDayCache(aggressive = false) {
    if (!dayCache || typeof dayCache !== 'object') {
        dayCache = {};
        return false;
    }
    const nowMs = Date.now();
    const maxAgeMs = (aggressive ? 14 : DAY_CACHE_MAX_AGE_DAYS) * 86400000;
    const maxEntries = aggressive ? 80 : DAY_CACHE_MAX_ENTRIES;
    const cutoffMs = nowMs - maxAgeMs;

    const kept = [];
    let removed = 0;
    for (const [k, entry] of Object.entries(dayCache)) {
        if (!entry || !entry.block) {
            removed++;
            continue;
        }
        const savedAt = Number(entry.savedAt) || 0;
        const bDate = getBlockDate(entry.block);
        const blockTs = bDate ? bDate.getTime() : savedAt;
        if ((savedAt > 0 && savedAt < cutoffMs) || (blockTs > 0 && blockTs < cutoffMs)) {
            removed++;
            continue;
        }
        kept.push({ k, entry, sortTs: Math.max(savedAt, blockTs || 0) });
    }

    if (kept.length > maxEntries) {
        kept.sort((a, b) => b.sortTs - a.sortTs);
        removed += (kept.length - maxEntries);
        kept.length = maxEntries;
    }

    if (removed > 0) {
        const nextObj = {};
        for (const item of kept) nextObj[item.k] = item.entry;
        dayCache = nextObj;
        return true;
    }
    return false;
}

let tvSaveCachedTimer = null;
let tvSaveDayCacheTimer = null;

function _flushCachedDataNow() {
    const times = lastScanTime.map(t => (t instanceof Date && !isNaN(t.getTime())) ? t.toISOString() : null);
    try {
        localStorage.setItem(STORAGE_KEYS.CACHED_BLOCKS, JSON.stringify(blocksByFolder));
        localStorage.setItem(STORAGE_KEYS.CACHED_SCAN_TIME, JSON.stringify(times));
    } catch (e) {
        // При переполнении квоты чистим старый dayCache и повторяем сохранение
        pruneDayCache(true);
        try {
            localStorage.setItem(STORAGE_KEYS.DAY_CACHE, JSON.stringify(dayCache));
            localStorage.setItem(STORAGE_KEYS.CACHED_BLOCKS, JSON.stringify(blocksByFolder));
            localStorage.setItem(STORAGE_KEYS.CACHED_SCAN_TIME, JSON.stringify(times));
        } catch (e2) {
            console.warn('Не удалось сохранить кэш данных в localStorage:', e2);
        }
    }
}

function saveCachedData() {
    if (typeof isTvMode === 'function' && isTvMode()) {
        clearTimeout(tvSaveCachedTimer);
        tvSaveCachedTimer = setTimeout(_flushCachedDataNow, 250);
        return;
    }
    _flushCachedDataNow();
}

function _flushDayCacheNow() {
    pruneDayCache(false);
    try {
        localStorage.setItem(STORAGE_KEYS.DAY_CACHE, JSON.stringify(dayCache));
    } catch (e) {
        pruneDayCache(true);
        try {
            localStorage.setItem(STORAGE_KEYS.DAY_CACHE, JSON.stringify(dayCache));
        } catch (e2) {
            console.warn('Не удалось сохранить dayCache в localStorage:', e2);
        }
    }
}

function saveDayCache() {
    if (typeof isTvMode === 'function' && isTvMode()) {
        clearTimeout(tvSaveDayCacheTimer);
        tvSaveDayCacheTimer = setTimeout(_flushDayCacheNow, 400);
        return;
    }
    _flushDayCacheNow();
}

function loadDayCache() {
    try {
        const raw = localStorage.getItem(STORAGE_KEYS.DAY_CACHE);
        if (raw) {
            const parsed = JSON.parse(raw);
            if (parsed && typeof parsed === 'object' && !Array.isArray(parsed)) {
                dayCache = parsed;
                if (pruneDayCache(false)) {
                    saveDayCache();
                }
            }
        }
    } catch (e) {
        dayCache = {};
    }
}

function makeDayCacheKey(monthPath, folderName) {
    return normPath(monthPath) + '|' + String(folderName || '').trim().toLowerCase();
}

// Возвращает true, если дата строго старше 3 дней от сегодняшнего дня (замораживается в кэше).
// Сегодня, последние 3 дня назад (today-3 .. today) и ВСЕ будущие даты (> today) возвращают false -> пересчитываются всегда!
function isDateFrozen(blockDate) {
    if (!(blockDate instanceof Date) || isNaN(blockDate.getTime())) return false;
    const now = new Date();
    const todayStart = new Date(now.getFullYear(), now.getMonth(), now.getDate()).getTime();
    const cutoffTs = todayStart - 3 * 86400000;
    return blockDate.getTime() < cutoffTs;
}

function resetDataCacheOnly() {
    dayCache = {};
    shiftReinforcementCache.clear();
    monthCache.clear();
    blocksByFolder = [null, null, null];
    lastScanTime = [null, null, null];
    currentBlocks = [];
    chartData = [];
    localStorage.removeItem(STORAGE_KEYS.DAY_CACHE);
    localStorage.removeItem(STORAGE_KEYS.CACHED_BLOCKS);
    localStorage.removeItem(STORAGE_KEYS.CACHED_SCAN_TIME);
    if (window.isDesktopApp && window.isDesktopApp() && typeof window.desktopClearDiskCache === 'function') {
        window.desktopClearDiskCache();
    }
    if (productionChart) { productionChart.destroy(); productionChart = null; }
    document.getElementById('chartLoading').style.display = 'block';
    document.getElementById('chartError').style.display = 'none';
    document.getElementById('chartSummary').innerHTML = '';
    hideSettingsModal();
    updateStatus('Кэш сброшен. Полный пересчёт всех дат с сервера...');
    refreshAllFolders(true);
}

function loadCachedData() {
    loadDayCache();
    try {
        const rawBlocks = localStorage.getItem(STORAGE_KEYS.CACHED_BLOCKS);
        if (rawBlocks) {
            const parsed = JSON.parse(rawBlocks);
            if (Array.isArray(parsed) && parsed.length === FOLDER_COUNT) {
                blocksByFolder = parsed.map(arr => Array.isArray(arr) ? deduplicateBlocks(arr) : arr);
            }
        }
        const rawTimes = localStorage.getItem(STORAGE_KEYS.CACHED_SCAN_TIME);
        if (rawTimes) {
            const parsedTimes = JSON.parse(rawTimes);
            if (Array.isArray(parsedTimes) && parsedTimes.length === FOLDER_COUNT) {
                lastScanTime = parsedTimes.map(s => {
                    if (!s) return null;
                    const d = new Date(s);
                    return isNaN(d.getTime()) ? null : d;
                });
            }
        }
    } catch (e) {
        console.warn('Не удалось загрузить кэш данных из localStorage:', e);
    }
}

function formatCacheTime(dt) {
    if (!(dt instanceof Date) || isNaN(dt.getTime())) return '—';
    const now = new Date();
    const sameDay = dt.getDate() === now.getDate() &&
                    dt.getMonth() === now.getMonth() &&
                    dt.getFullYear() === now.getFullYear();
    if (sameDay) {
        return dt.toLocaleTimeString('ru-RU', { hour: '2-digit', minute: '2-digit', second: '2-digit' });
    }
    return dt.toLocaleDateString('ru-RU', { day: '2-digit', month: '2-digit' }) + ' ' +
           dt.toLocaleTimeString('ru-RU', { hour: '2-digit', minute: '2-digit' });
}

function clearStorage() {
    localStorage.removeItem(STORAGE_KEYS.PATHS);
    localStorage.removeItem(STORAGE_KEYS.PATTERNS);
    localStorage.removeItem(STORAGE_KEYS.NAMES);
    localStorage.removeItem(STORAGE_KEYS.SWITCH_INTERVAL);
    localStorage.removeItem(STORAGE_KEYS.AUTO_SWITCH_ENABLED);
    localStorage.removeItem(STORAGE_KEYS.REFRESH_INTERVAL);
    localStorage.removeItem(STORAGE_KEYS.BLOCK_LIMIT);
    localStorage.removeItem(STORAGE_KEYS.WEIGHTS);
    localStorage.removeItem(STORAGE_KEYS.WEIGHTS_BY_LINE);
    localStorage.removeItem(STORAGE_KEYS.WEIGHTS_SERVER_TS);
    serverWeightsUpdatedTs = 0;
    localStorage.removeItem(STORAGE_KEYS.FONTS);
    localStorage.removeItem(STORAGE_KEYS.SHOW_CHART);
    localStorage.removeItem(STORAGE_KEYS.AUTO_SCROLL_TILES);
    localStorage.removeItem(STORAGE_KEYS.SCALE);
    localStorage.removeItem(STORAGE_KEYS.CACHED_BLOCKS);
    localStorage.removeItem(STORAGE_KEYS.CACHED_SCAN_TIME);
    localStorage.removeItem(STORAGE_KEYS.DAY_CACHE);
    localStorage.removeItem(STORAGE_KEYS.NOTIFY_NEW_DAYS);
    folderPaths = ['', '', ''];
    folderPatterns = ['', '', ''];
    folderNames = ['', '', ''];
    LINE_WINDOW_COEFFS = DEFAULT_LINE_WEIGHTS.map(w => Object.assign({}, w));
    WINDOW_COEFFS = LINE_WINDOW_COEFFS[0];
    switchInterval = 30;
    autoSwitchEnabled = false;
    refreshInterval = 600;
    blockLimit = 20;
    monthCache.clear();
    dayCache = {};
    activeIndex = 0;
    currentDirectory = '';
    currentBlocks = [];
    blocksByFolder = [null, null, null];
    lastScanTime = [null, null, null];
    fontSizes = { dateTitle:20, weekday:18, lineName:14, countValue:18 };
    showChart = false;
    autoScrollTiles = false;
    notifyNewDays = true;
    scalePercent = 100;
    applyFontSizes();
    applyChartVisibility();
    applyScale();
    stopSwitchTimer();
    stopRefreshTimer();
    updateActiveDisplay();
    updateStatus('Настройки сброшены. Укажите названия линий и выберите папки.', true);
    document.getElementById('blocksGrid').innerHTML = '';
    chartData = [];
    if (productionChart) { productionChart.destroy(); productionChart = null; }
    document.getElementById('chartLoading').style.display = 'block';
    document.getElementById('chartError').style.display = 'none';
    document.getElementById('chartSummary').innerHTML = '';
    document.getElementById('chartInfo').textContent = 'График показывает количество изделий по сменам';
    chartZoom = 1.0;
    syncAndroidNotificationConfig(true);
    window.scrollTo(0, 0);
}

function applyFontSizes() {
    const rem = (px) => (px / 16) + 'rem';
    document.documentElement.style.setProperty('--font-size-date-title', rem(fontSizes.dateTitle));
    document.documentElement.style.setProperty('--font-size-date-weekday', rem(fontSizes.weekday));
    document.documentElement.style.setProperty('--font-size-line-name', rem(fontSizes.lineName));
    document.documentElement.style.setProperty('--font-size-count-value', rem(fontSizes.countValue));
}

// ==================== ТАЙМЕР ПЕРЕКЛЮЧЕНИЯ ЛИНИЙ ====================
// Переключает активную линию и показывает уже сохранённые блоки.
// К серверу НЕ обращается. Линии без названия ПРОПУСКАЮТСЯ.
function updateInfoBannerVisibility() {
    const box = document.getElementById('autoScanInfo');
    const swRow = document.getElementById('autoSwitchRow');
    if (!box) return;
    const showSw = !!(swRow && swRow.style.display !== 'none');
    box.style.display = showSw ? 'block' : 'none';
}

function startSwitchTimer() {
    stopSwitchTimer();
    const configured = getConfiguredIndexes();
    const swRow = document.getElementById('autoSwitchRow');
    if (!autoSwitchEnabled || switchInterval <= 0 || configured.length === 0) {
        if (swRow) swRow.style.display = 'none';
        updateInfoBannerVisibility();
        return;
    }
    if (swRow) swRow.style.display = 'block';
    updateInfoBannerVisibility();
    switchCountdown = switchInterval;
    updateSwitchCountdownDisplay();

    switchTimerId = setInterval(() => {
        if (window.isAppHiddenOrPaused && window.isAppHiddenOrPaused()) return;
        switchCountdown--;
        updateSwitchCountdownDisplay();
        if (switchCountdown <= 0) {
            switchCountdown = switchInterval;
            switchToNextFolder();
        }
    }, 1000);
}

function stopSwitchTimer() {
    if (switchTimerId) {
        clearInterval(switchTimerId);
        switchTimerId = null;
    }
}

function updateSwitchCountdownDisplay() {
    const el = document.getElementById('autoScanTimer');
    if (el) el.textContent = switchCountdown;
}

let swipeToastTimer = null;
let isSwipeAnimating = false;

function showSwipeToast(text, autoHideMs = 1400) {
    const el = document.getElementById('swipeToast');
    if (!el) return;
    el.textContent = text;
    el.classList.add('visible');
    if (swipeToastTimer) clearTimeout(swipeToastTimer);
    if (autoHideMs > 0) {
        swipeToastTimer = setTimeout(() => {
            el.classList.remove('visible');
        }, autoHideMs);
    }
}

function hideSwipeToast() {
    const el = document.getElementById('swipeToast');
    if (!el) return;
    if (swipeToastTimer) clearTimeout(swipeToastTimer);
    el.classList.remove('visible');
}

function getTargetFolderByOffset(step) {
    const configured = getConfiguredIndexes();
    if (configured.length === 0) {
        return { configured: configured, nextIdx: -1, posNum: 0 };
    }
    if (configured.length === 1) {
        return { configured: configured, nextIdx: configured[0], posNum: 1 };
    }
    if (!configured.includes(activeIndex)) {
        return { configured: configured, nextIdx: configured[0], posNum: 1 };
    }
    const curPos = configured.indexOf(activeIndex);
    const nextPos = (curPos + step + configured.length) % configured.length;
    return {
        configured: configured,
        nextIdx: configured[nextPos],
        posNum: nextPos + 1
    };
}

// Переключение активной линии по направлению (+1 вперёд, -1 назад) БЕЗ обращения к серверу.
function switchToFolderByOffset(step, isManualSwipe) {
    const target = getTargetFolderByOffset(step);
    const configured = target.configured;
    if (configured.length === 0) {
        stopSwitchTimer();
        if (isManualSwipe) showSwipeToast('Нет настроенных линий');
        return;
    }

    const nextIdx = target.nextIdx;
    if (configured.length === 1 && isManualSwipe) {
        showSwipeToast('Активна одна линия: ' + lineLabel(nextIdx));
    }

    const prevIdx = activeIndex;
    activeIndex = nextIdx;
    currentDirectory = folderPaths[activeIndex];
    updateActiveDisplay();

    // Показываем уже сохранённые блоки для этой линии
    if (blocksByFolder[activeIndex]) {
        currentBlocks = blocksByFolder[activeIndex];
        displayBlocks(currentBlocks);
        prepareChartDataFromBlocks(currentBlocks);
        const timeStr = formatCacheTime(lastScanTime[activeIndex]);
        updateStatus('Линия: ' + lineLabel(activeIndex) + ' (блоков: ' + blocksByFolder[activeIndex].length + ', данные от ' + timeStr + ')');
    } else {
        currentBlocks = [];
        document.getElementById('blocksGrid').innerHTML =
            '<div class="status-message">Данные для линии ещё не загружены. Ожидайте обновления с сервера.</div>';
        chartData = [];
        updateChart();
        updateStatus('Линия: ' + lineLabel(activeIndex) + ' (нет данных)');
    }

    if (isManualSwipe && configured.length > 1) {
        showSwipeToast('◀ ' + lineLabel(activeIndex) + ' (' + target.posNum + '/' + configured.length + ') ▶');
        if (autoSwitchEnabled && switchInterval > 0) {
            switchCountdown = switchInterval;
            updateSwitchCountdownDisplay();
        }
    }

    // Автоскролл к приоритетной плитке (если включён в настройках)
    if (autoScrollTiles && prevIdx !== nextIdx) {
        scheduleAutoScrollToPriorityBlock(380);
    }
}

// Плавная анимация ухода текущей папки в сторону и выезда новой с противоположной стороны
function animateLineSwitch(step, isManualSwipe) {
    const configured = getConfiguredIndexes();
    if (configured.length <= 1) {
        switchToFolderByOffset(step, isManualSwipe);
        return;
    }
    const stage = document.getElementById('lineSwipeStage');
    if (!stage) {
        switchToFolderByOffset(step, isManualSwipe);
        return;
    }
    if (isSwipeAnimating) return;
    isSwipeAnimating = true;
    stage.style.pointerEvents = 'none';

    // step > 0 (свайп влево -> следующая): уходит влево (-100%), новая выезжает справа (+100%)
    // step < 0 (свайп вправо -> предыдущая): уходит вправо (+100%), новая выезжает слева (-100%)
    const outX = step > 0 ? '-100%' : '100%';
    const inStartX = step > 0 ? '100%' : '-100%';

    stage.classList.remove('animating');
    stage.classList.add('slide-out');
    stage.style.transform = 'translate3d(' + outX + ', 0, 0)';
    stage.style.opacity = '0.12';

    setTimeout(() => {
        switchToFolderByOffset(step, isManualSwipe);

        stage.classList.remove('slide-out', 'animating');
        stage.style.transition = 'none';
        stage.style.transform = 'translate3d(' + inStartX + ', 0, 0)';
        stage.style.opacity = '0.15';

        // Форсируем перерисовку браузера перед запуском анимации появления
        void stage.offsetWidth;

        requestAnimationFrame(() => {
            stage.style.transition = '';
            stage.classList.add('animating');
            stage.style.transform = 'translate3d(0, 0, 0)';
            stage.style.opacity = '1';

            setTimeout(() => {
                stage.classList.remove('animating');
                stage.style.pointerEvents = '';
                isSwipeAnimating = false;
            }, 260);
        });
    }, 175);
}

function switchToNextFolder() {
    animateLineSwitch(1, false);
}

function switchToPrevFolder() {
    animateLineSwitch(-1, false);
}

function restartSwitchTimer() {
    if (autoSwitchEnabled && switchInterval > 0 && getConfiguredIndexes().length > 0) {
        startSwitchTimer();
    } else {
        stopSwitchTimer();
        const swRow = document.getElementById('autoSwitchRow');
        if (swRow) swRow.style.display = 'none';
        updateInfoBannerVisibility();
    }
}

// ==================== ТАЙМЕР ОБНОВЛЕНИЯ ДАННЫХ С СЕРВЕРА ====================
// Раз в refreshInterval секунд сканирует ВСЕ настроенные папки по очереди.
// Линии без названия ПРОПУСКАЮТСЯ.
function startRefreshTimer() {
    stopRefreshTimer();
    updateInfoBannerVisibility();
    if (refreshInterval <= 0 || getConfiguredIndexes().length === 0) {
        return;
    }
    refreshCountdown = refreshInterval;

    refreshTimerId = setInterval(() => {
        if (window.isAppHiddenOrPaused && window.isAppHiddenOrPaused()) return;
        refreshCountdown--;
        if (refreshCountdown <= 0) {
            refreshCountdown = refreshInterval;
            refreshAllFolders();
        }
    }, 1000);
}

function stopRefreshTimer() {
    if (refreshTimerId) {
        clearInterval(refreshTimerId);
        refreshTimerId = null;
    }
}

function updateRefreshCountdownDisplay() {
    const el = document.getElementById('dataRefreshTimer');
    if (el) el.textContent = refreshCountdown;
}

// Сканирует все настроенные папки по очереди, обновляет blocksByFolder.
async function refreshAllFolders(forceFullRecalc = false) {
    if (isScanning) return false;
    if (!isEmployeeAccessAllowed()) return false;
    if (!employeeAuthState.bypass) {
        const stillOk = await verifyEmployeeAccess(true);
        if (!stillOk) return false;
    }
    const configured = getConfiguredIndexes();
    if (configured.length === 0) return false;

    setHeaderBrandLoading(true);
    const hasYandex = !!(yandexDiskEnabled && getEffectiveYandexToken());
    const wifiOn = isLocalNetworkAvailable();
    let anySuccess = false;

    if (!wifiOn && hasYandex) {
        // Wi-Fi отключён — не ждём локальный сервер, сразу грузим с Яндекс Диска
        if (!currentBlocks || currentBlocks.length === 0) updateStatus('Загрузка данных...', true);
        const ydOk = await loadFromYandexDisk(false);
        if (ydOk) {
            anySuccess = true;
        } else if (blocksByFolder[activeIndex]) {
            updateStatus('Нет связи — показаны сохранённые данные (от ' + formatCacheTime(lastScanTime[activeIndex]) + ')');
        } else {
            updateStatus('Нет связи с сервером', true);
        }
    } else {
        if (forceFullRecalc || !currentBlocks || currentBlocks.length === 0) updateStatus(forceFullRecalc ? 'Полный пересчёт всех дат с сервера...' : 'Проверка локального сервера...', true);
        const serverReachable = await quickProbeLocalServer(2200);
        if (serverReachable) {
            fetchServerUiConfig();
            for (const idx of configured) {
                const ok = await scanFolderByIndex(idx, forceFullRecalc);
                if (ok) anySuccess = true;
            }
        } else if (wifiOn && window.AndroidApp && typeof window.AndroidApp.onServerUnreachable === 'function') {
            window.AndroidApp.onServerUnreachable();
        }

        if (anySuccess) {
            lastDataSource = 'local';
            updateStatus('Данные обновлены: ' + new Date().toLocaleTimeString('ru-RU'));
        } else {
            // Локальный сервер недоступен — быстро переключаемся на Яндекс Диск
            const ydOk = hasYandex ? await loadFromYandexDisk(false) : false;
            if (ydOk) {
                anySuccess = true;
            } else if (blocksByFolder[activeIndex]) {
                updateStatus('Нет связи с сервером — показаны последние данные (от ' + formatCacheTime(lastScanTime[activeIndex]) + ')');
            } else {
                updateStatus('Нет связи с сервером', true);
            }
        }
    }

    // Показать актуальные (или сохранённые) блоки для текущей активной линии
    if (blocksByFolder[activeIndex]) {
        currentBlocks = blocksByFolder[activeIndex];
        displayBlocks(currentBlocks);
        prepareChartDataFromBlocks(currentBlocks);
    }
    setHeaderBrandLoading(false);
    return anySuccess;
}

