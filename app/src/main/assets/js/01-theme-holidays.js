// ==================== ТЕМА ====================
const LS_THEME_KEY = 'monitoring_theme';

function applyTheme(theme) {
    if (theme !== 'dark' && theme !== 'light') theme = 'light';
    document.documentElement.setAttribute('data-theme', theme);
    localStorage.setItem(LS_THEME_KEY, theme);
    const themeColorMeta = document.querySelector('meta[name="theme-color"]');
    if (themeColorMeta) themeColorMeta.setAttribute('content', theme === 'dark' ? '#0f1626' : '#F2F2F2');
    if (window.AndroidApp && typeof window.AndroidApp.syncTheme === 'function') {
        try { window.AndroidApp.syncTheme(theme); } catch (e) {}
    }
    if (window.isDesktopApp && window.isDesktopApp()) {
        try { window.desktopSaveSettingsPatch({ theme: theme }); } catch (e) {}
        try { window.desktopPostMessage({ type: 'SYNC_THEME', theme: theme }); } catch (e) {}
    }
    const visOverlay = document.getElementById('browserVisualizerOverlay');
    if (visOverlay) visOverlay.style.background = (theme === 'dark' ? '#0d1117' : '#F2F2F2');
    const visFrame = document.getElementById('browserVisualizerFrame');
    if (visFrame && visFrame.contentWindow) {
        try { visFrame.contentWindow.postMessage({ type: 'THEME_CHANGE', theme: theme }, '*'); } catch (e) {}
    }
    if (typeof productionChart !== 'undefined' && productionChart) {
        updateChart();
    }
}

function initTheme() {
    const saved = localStorage.getItem(LS_THEME_KEY);
    if (saved === 'dark' || saved === 'light') {
        applyTheme(saved);
    } else {
        // По умолчанию при первом включении всегда светлая фирменная тема
        applyTheme('light');
    }
}

// ==================== ПРАЗДНИЧНЫЕ ТЕМЫ РФ, ПЕРЕЕЗД И ОБЪЯВЛЕНИЯ ====================
const LS_NY_SERVER_KEY = 'monitoring_new_year_server';
const LS_HOLIDAY_THEME_KEY = 'monitoring_holiday_theme';
const LS_BROADCAST_CACHE_KEY = 'monitoring_broadcast_banner_cache_v1';
const LS_NOTIF_HISTORY_KEY = 'monitoring_notifications_history_v1';
const LS_ONBOARDING_DONE_KEY = 'monitoring_onboarding_done_v1';

let newYearServerFlag = false;
let newYearActive = false;
let currentHolidayRaw = 'none';
let currentHolidayEffective = 'none';
let currentBroadcastData = { enabled: false, message: '', style: 'info', updated_at: '', updated_ts: 0, media: [] };
let lastRecordedBroadcastKey = '';

const RU_HOLIDAY_THEMES = {
    none:             { label: '', particles: [] },
    new_year:         { label: '🎄 С Новым годом и Рождеством!', particles: [] },
    defender_day:     { label: '⭐ С Днём защитника Отечества — 23 Февраля!', particles: ['⭐', '✦'] },
    womens_day:       { label: '🌷 С Международным женским днём — 8 Марта!', particles: ['🌸', '🌷', '✿'] },
    cosmonautics_day: { label: '🚀 С Днём космонавтики — 12 Апреля!', particles: ['✦', '★', '🚀'] },
    labor_day:        { label: '🌿 С Праздником Весны и Труда — 1 Мая!', particles: ['🌿', '✿', '☀'] },
    victory_day:      { label: '🎖 С Днём Победы — 9 Мая!', particles: ['★', '✦', '🎗'] },
    russia_day:       { label: '🇷🇺 С Днём России — 12 Июня!', particles: ['✦', '★'] },
    family_day:       { label: '🌼 С Днём семьи, любви и верности!', particles: ['🌼', '✿'] },
    builder_day:      { label: '🏗 С Днём строителя!', particles: ['✦', '🧱', '⭐'] },
    knowledge_day:    { label: '🍂 С Днём знаний — 1 Сентября!', particles: ['🍂', '🍁'] },
    unity_day:        { label: '🤝 С Днём народного единства — 4 Ноября!', particles: ['✦', '★'] },
    moving:           { label: '🏗 Переезд предприятия — грузим цех!', particles: ['📦', '✦', '📦'] }
};

function resolveHolidayAutoClient(themeId) {
    const id = String(themeId || 'none').trim().toLowerCase();
    if (id !== 'auto') return RU_HOLIDAY_THEMES[id] ? id : 'none';
    const now = new Date();
    const m = now.getMonth() + 1;
    const d = now.getDate();
    if ((m === 12 && d >= 20) || (m === 1 && d <= 14)) return 'new_year';
    if (m === 2 && d >= 21 && d <= 24) return 'defender_day';
    if (m === 3 && d >= 6 && d <= 9) return 'womens_day';
    if (m === 4 && d >= 11 && d <= 13) return 'cosmonautics_day';
    if ((m === 4 && d === 30) || (m === 5 && d <= 2)) return 'labor_day';
    if (m === 5 && d >= 7 && d <= 10) return 'victory_day';
    if (m === 6 && d >= 11 && d <= 13) return 'russia_day';
    if (m === 7 && d >= 7 && d <= 9) return 'family_day';
    if (m === 8) {
        const first = new Date(now.getFullYear(), 7, 1);
        const sun = 1 + ((7 - first.getDay()) % 7) + 7;
        if (d >= sun - 2 && d <= sun) return 'builder_day';
    }
    if ((m === 8 && d === 31) || (m === 9 && d <= 2)) return 'knowledge_day';
    if (m === 11 && d >= 3 && d <= 5) return 'unity_day';
    return 'none';
}

function ensureNySnowFlakes() {
    if ((typeof isTvMode === 'function' && isTvMode()) || (window.isLowSpecMode && window.isLowSpecMode())) return;
    const layer = document.getElementById('nySnowLayer');
    if (!layer || layer.dataset.built === '1') return;
    layer.dataset.built = '1';
    const frag = document.createDocumentFragment();
    for (let i = 0; i < 18; i++) {
        const fl = document.createElement('span');
        fl.className = 'ny-bg-flake';
        const sz = (3.5 + (i % 5) * 1.4).toFixed(1);
        fl.style.width = sz + 'px';
        fl.style.height = sz + 'px';
        fl.style.left = ((i * 5.6 + (i % 3) * 1.9) % 98).toFixed(1) + '%';
        fl.style.animationDuration = (6.5 + (i % 6) * 1.45).toFixed(2) + 's';
        fl.style.animationDelay = (-((i * 1.37) % 10)).toFixed(2) + 's';
        frag.appendChild(fl);
    }
    layer.appendChild(frag);
}

function ensureHolidayParticles(effId) {
    if ((typeof isTvMode === 'function' && isTvMode()) || (window.isLowSpecMode && window.isLowSpecMode())) return;
    const layer = document.getElementById('holidayParticlesLayer');
    if (!layer) return;
    const meta = RU_HOLIDAY_THEMES[effId] || RU_HOLIDAY_THEMES.none;
    if (!meta.particles || !meta.particles.length) {
        layer.innerHTML = '';
        layer.dataset.builtHoliday = '';
        return;
    }
    if (layer.dataset.builtHoliday === effId) return;
    layer.innerHTML = '';
    layer.dataset.builtHoliday = effId;
    const frag = document.createDocumentFragment();
    for (let i = 0; i < 14; i++) {
        const sp = document.createElement('span');
        sp.className = 'holiday-bg-particle';
        sp.textContent = meta.particles[i % meta.particles.length];
        sp.style.left = ((i * 7.2 + (i % 3) * 2.1) % 96).toFixed(1) + '%';
        sp.style.fontSize = (12 + (i % 4) * 2.5).toFixed(1) + 'px';
        sp.style.animationDuration = (7.2 + (i % 5) * 1.65).toFixed(2) + 's';
        sp.style.animationDelay = (-((i * 1.4) % 10)).toFixed(2) + 's';
        frag.appendChild(sp);
    }
    layer.appendChild(frag);
}

function applyHolidayThemeClient(rawThemeId) {
    const raw = String(rawThemeId || 'none').trim().toLowerCase();
    const eff = resolveHolidayAutoClient(raw);
    currentHolidayRaw = raw;
    currentHolidayEffective = eff;
    newYearServerFlag = (eff === 'new_year');
    newYearActive = newYearServerFlag;

    const root = document.documentElement;
    Object.keys(RU_HOLIDAY_THEMES).forEach(k => root.classList.remove('holiday-' + k));
    root.classList.toggle('theme-new-year', newYearActive);
    if (eff && eff !== 'none') {
        root.setAttribute('data-holiday', eff);
        root.classList.add('holiday-' + eff);
    } else {
        root.removeAttribute('data-holiday');
    }

    try {
        localStorage.setItem(LS_HOLIDAY_THEME_KEY, eff);
        localStorage.setItem(LS_NY_SERVER_KEY, String(newYearActive));
    } catch (e) {}

    if (newYearActive) ensureNySnowFlakes();
    ensureHolidayParticles(eff);

    const brandSvg = document.getElementById('headerBrandSvg');
    if (brandSvg) brandSvg.style.transform = '';
    if (typeof setStaticHolidayLogoPoseForTv === 'function') {
        setStaticHolidayLogoPoseForTv(eff);
    }
    const ribbon = document.getElementById('headerHolidayRibbon');
    const meta = RU_HOLIDAY_THEMES[eff] || RU_HOLIDAY_THEMES.none;
    if (ribbon) {
        ribbon.textContent = meta.label || '';
    }

    // Синхронизируем с открытым iframe чертежей (веб-режим)
    const frame = document.getElementById('browserVisualizerFrame');
    if (frame && frame.contentWindow) {
        try {
            frame.contentWindow.postMessage({
                type: 'HOLIDAY_CHANGE',
                holidayTheme: raw,
                effectiveHolidayTheme: eff
            }, '*');
        } catch (e) {}
    }
}

function updateNewYearThemeState() {
    applyHolidayThemeClient(newYearServerFlag ? 'new_year' : 'none');
}

function initNewYearTheme() {
    const savedHol = localStorage.getItem(LS_HOLIDAY_THEME_KEY);
    if (savedHol) {
        applyHolidayThemeClient(savedHol);
    } else {
        newYearServerFlag = localStorage.getItem(LS_NY_SERVER_KEY) === 'true';
        applyHolidayThemeClient(newYearServerFlag ? 'new_year' : 'none');
    }
    try {
        const cachedBc = JSON.parse(localStorage.getItem(LS_BROADCAST_CACHE_KEY) || 'null');
        if (cachedBc && typeof cachedBc === 'object') {
            currentBroadcastData = cachedBc;
        }
    } catch (e) {}
    renderBroadcastBanner();
}

function applyServerNewYearFlag(val) {
    if (typeof val !== 'boolean') return;
    if (currentHolidayRaw && currentHolidayRaw !== 'none' && currentHolidayRaw !== 'new_year') return;
    applyHolidayThemeClient(val ? 'new_year' : 'none');
}

