let allItems = [];
let entityMode = 'combined'; // 'combined' | 'frames' | 'sashes' | 'both'

// Настройки подключения к серверу (2new.py)
const SERVER_STORAGE_KEY = 'frame_visualizer_server_url';
let serverBaseUrl = '';
let currentServerPath = '';
let parentServerPath = null;
let rootServerPath = '';

const APP_THEME_STORAGE_KEY = 'monitoring_theme';
const APP_HOLIDAY_STORAGE_KEY = 'monitoring_holiday_theme';
const DEFAULT_YANDEX_TOKEN_VIS = 'y0__wgBENuj48EGGKDzUCCm37zvGTDzmKv3CCTYq0IcMxZ4g_rmD135_SjlzCdA';
let currentExternalMeta = {
    lineName: '',
    shiftDate: '',
    folderPath: '',
    yandexToken: '',
    serverUrl: ''
};

const VIS_HOLIDAY_META = {
    none: { label: '', particles: [] },
    new_year: { label: '🎄 Новый год', particles: ['❄', '✦', '❄', '✨'] },
    defender_day: { label: '⭐ 23 Февраля', particles: ['⭐', '✦'] },
    womens_day: { label: '🌷 8 Марта', particles: ['🌸', '🌷', '✿'] },
    cosmonautics_day: { label: '🚀 День космонавтики', particles: ['✦', '★', '🚀'] },
    labor_day: { label: '🌿 1 Мая', particles: ['🌿', '✿', '☀'] },
    victory_day: { label: '🎖 9 Мая', particles: ['★', '✦', '🎗'] },
    russia_day: { label: '🇷🇺 День России', particles: ['✦', '★'] },
    family_day: { label: '🌼 День семьи', particles: ['🌼', '✿'] },
    builder_day: { label: '🏗 День строителя', particles: ['✦', '🧱', '⭐'] },
    knowledge_day: { label: '🍂 1 Сентября', particles: ['🍂', '🍁'] },
    unity_day: { label: '🤝 4 Ноября', particles: ['✦', '★'] },
    moving: { label: '📦 Переезд цеха', particles: ['📦', '✦', '📦'] }
};

function resolveHolidayAutoVis(themeId) {
    const id = String(themeId || 'none').trim().toLowerCase();
    if (id !== 'auto') return VIS_HOLIDAY_META[id] ? id : 'none';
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

function applyHolidayThemeVis(rawThemeId) {
    const eff = resolveHolidayAutoVis(rawThemeId);
    const root = document.documentElement;
    Object.keys(VIS_HOLIDAY_META).forEach(k => root.classList.remove('holiday-' + k));
    if (eff && eff !== 'none') {
        root.setAttribute('data-holiday', eff);
        root.classList.add('holiday-' + eff);
    } else {
        root.removeAttribute('data-holiday');
    }
    const badge = document.getElementById('visHolidayBadge');
    const meta = VIS_HOLIDAY_META[eff] || VIS_HOLIDAY_META.none;
    if (badge) {
        badge.textContent = meta.label || '';
    }
    const layer = document.getElementById('visHolidayLayer');
    if (layer) {
        if (eff === 'none' || !meta.particles.length) {
            layer.innerHTML = '';
            layer.dataset.builtHoliday = '';
        } else if (layer.dataset.builtHoliday !== eff) {
            layer.innerHTML = '';
            layer.dataset.builtHoliday = eff;
            const frag = document.createDocumentFragment();
            const count = 12;
            for (let i = 0; i < count; i++) {
                const sp = document.createElement('span');
                sp.className = 'vis-holiday-particle';
                sp.textContent = meta.particles[i % meta.particles.length];
                sp.style.left = ((i * 8.3 + (i % 3) * 2.1) % 96).toFixed(1) + '%';
                sp.style.fontSize = (11 + (i % 4) * 2.2).toFixed(1) + 'px';
                sp.style.animationDuration = (7.5 + (i % 5) * 1.6).toFixed(2) + 's';
                sp.style.animationDelay = (-((i * 1.45) % 10)).toFixed(2) + 's';
                frag.appendChild(sp);
            }
            layer.appendChild(frag);
        }
    }
}

function syncHolidayFromMainApp() {
    try {
        if (window.parent && window.parent !== window && window.parent.document && window.parent.document.documentElement) {
            const ph = window.parent.document.documentElement.getAttribute('data-holiday');
            if (ph) {
                applyHolidayThemeVis(ph);
                return;
            }
        }
    } catch (e) {}
    try {
        const saved = localStorage.getItem(APP_HOLIDAY_STORAGE_KEY);
        if (saved) {
            applyHolidayThemeVis(saved);
            return;
        }
        if (localStorage.getItem('monitoring_new_year_server') === 'true') {
            applyHolidayThemeVis('new_year');
            return;
        }
    } catch (e) {}
    applyHolidayThemeVis('none');
}

async function fetchStandaloneHolidayConfig() {
    try {
        const base = normalizeServerUrl(serverBaseUrl || getDefaultServerUrl());
        if (!base) return;
        const ctrl = new AbortController();
        const t = setTimeout(() => ctrl.abort(), 2000);
        const r = await fetch(`${base}/api/ui-config`, { signal: ctrl.signal });
        clearTimeout(t);
        if (!r.ok) return;
        const d = await r.json();
        if (d && typeof d === 'object') {
            const hol = d.effective_holiday_theme || d.holiday_theme || (d.new_year_theme ? 'new_year' : 'none');
            applyHolidayThemeVis(hol);
        }
    } catch (e) {}
}

function applyAppTheme(themeName) {
    const isLight = (themeName === 'light');
    document.documentElement.classList.toggle('light-theme', isLight);
    document.documentElement.setAttribute('data-theme', isLight ? 'light' : 'dark');
    if (document.body) {
        document.body.classList.toggle('light-theme', isLight);
    }
}

function syncThemeFromMainApp() {
    try {
        if (window.parent && window.parent !== window && window.parent.document && window.parent.document.documentElement) {
            const parentTheme = window.parent.document.documentElement.getAttribute('data-theme');
            if (parentTheme === 'light' || parentTheme === 'dark') {
                applyAppTheme(parentTheme);
                return;
            }
        }
    } catch (e) {}

    try {
        const saved = localStorage.getItem(APP_THEME_STORAGE_KEY);
        if (saved === 'light' || saved === 'dark') {
            applyAppTheme(saved);
            return;
        }
    } catch (e) {}

    applyAppTheme('light');
}

window.addEventListener('storage', e => {
    if (e.key === APP_THEME_STORAGE_KEY && (e.newValue === 'light' || e.newValue === 'dark')) {
        applyAppTheme(e.newValue);
    } else if (e.key === APP_HOLIDAY_STORAGE_KEY) {
        applyHolidayThemeVis(e.newValue || 'none');
    }
});

const SIDE_NAMES = {
    'П': 'Правая',
    'Л': 'Левая',
    'В': 'Верхняя',
    'Н': 'Нижняя'
};

const HANDLE_SIDE_LABELS = {
    'П': 'Справа',
    'Л': 'Слева',
    'В': 'Сверху',
    'Н': 'Снизу'
};

function getDefaultServerUrl() {
    const saved = localStorage.getItem(SERVER_STORAGE_KEY);
    if (saved) return saved;
    if (window.location.protocol === 'http:' || window.location.protocol === 'https:') {
        return window.location.origin;
    }
    return 'http://localhost:5000';
}

function normalizeServerUrl(url) {
    return String(url || '').trim().replace(/\/+$/, '');
}

function setServerStatus(online, text) {
    const pill = document.getElementById('serverStatusPill');
    const label = document.getElementById('serverStatusText');
    pill.classList.remove('online', 'offline');
    if (online === true) pill.classList.add('online');
    else if (online === false) pill.classList.add('offline');
    label.textContent = text;
}

async function checkServerAndLoad(openPanelOnSuccess = false) {
    const inputVal = normalizeServerUrl(document.getElementById('serverUrlInput').value);
    serverBaseUrl = inputVal || getDefaultServerUrl();
    document.getElementById('serverUrlInput').value = serverBaseUrl;
    localStorage.setItem(SERVER_STORAGE_KEY, serverBaseUrl);

    setServerStatus(null, 'Сервер: подключение...');
    try {
        const controller = new AbortController();
        const timer = setTimeout(() => controller.abort(), 3500);
        const resp = await fetch(`${serverBaseUrl}/api/root-info`, { signal: controller.signal });
        clearTimeout(timer);
        if (!resp.ok) throw new Error(`HTTP ${resp.status}`);
        const data = await resp.json();
        if (data.error) throw new Error(data.error);

        rootServerPath = data.root_path || '';
        setServerStatus(true, `Сервер: подключён`);
        await loadServerDirectory(rootServerPath);
        if (openPanelOnSuccess) {
            document.getElementById('serverPanel').classList.add('open');
        }
    } catch (err) {
        setServerStatus(false, 'Сервер: недоступен');
        document.getElementById('serverList').innerHTML =
            `<div class="server-msg error">Не удалось подключиться к ${escapeHtml(serverBaseUrl)}. Проверьте, запущен ли сервер и правильный ли IP/порт.</div>`;
        document.getElementById('serverUpBtn').disabled = true;
        document.getElementById('serverRootBtn').disabled = true;
        document.getElementById('loadAllFolderBtn').disabled = true;
    }
}

async function loadServerDirectory(path) {
    const listEl = document.getElementById('serverList');
    listEl.innerHTML = '<div class="server-msg">Загрузка списка папок и файлов...</div>';
    try {
        const url = path
            ? `${serverBaseUrl}/api/files?path=${encodeURIComponent(path)}`
            : `${serverBaseUrl}/api/files`;
        const resp = await fetch(url);
        if (!resp.ok) throw new Error(`HTTP ${resp.status}`);
        const data = await resp.json();
        if (data.error) throw new Error(data.error);

        currentServerPath = data.current_path || '';
        parentServerPath = data.parent_path || null;
        if (data.root_path) rootServerPath = data.root_path;

        document.getElementById('serverCurrentPath').textContent = currentServerPath || 'Корень';
        document.getElementById('serverUpBtn').disabled = !parentServerPath;
        document.getElementById('serverRootBtn').disabled = !!data.is_root;
        document.getElementById('loadAllFolderBtn').disabled = !currentServerPath;

        const items = (data.items || []).filter(it =>
            it.is_directory || /\.(csv|txt)$/i.test(it.name || '')
        );

        if (items.length === 0) {
            listEl.innerHTML = '<div class="server-msg">В этой папке нет подпапок и файлов раскроя</div>';
            return;
        }

        listEl.innerHTML = items.map((it, idx) => {
            const icon = it.is_directory ? '📁' : '📄';
            const sizeStr = it.is_directory ? 'Папка' : formatFileSize(it.size);
            return `
                <div class="server-item ${it.is_directory ? 'is-dir' : 'is-file'}" data-idx="${idx}" tabindex="0">
                    <div class="server-item-left">
                        <span>${icon}</span>
                        <span class="server-item-name">${escapeHtml(it.name)}</span>
                    </div>
                    <span class="server-item-meta">${sizeStr}</span>
                </div>
            `;
        }).join('');

        listEl.querySelectorAll('.server-item').forEach(el => {
            el.addEventListener('click', () => {
                const idx = parseInt(el.getAttribute('data-idx'), 10);
                const item = items[idx];
                if (!item) return;
                if (item.is_directory) {
                    loadServerDirectory(item.path);
                } else {
                    loadSingleFileFromServer(item.path, item.name);
                }
            });
        });
    } catch (err) {
        listEl.innerHTML = `<div class="server-msg error">Ошибка чтения папки: ${escapeHtml(err.message)}</div>`;
    }
}

async function loadSingleFileFromServer(filePath, displayName) {
    const dz = document.getElementById('dropzone');
    dz.classList.add('compact');
    document.getElementById('dropzoneTitle').textContent = `Загрузка с сервера: ${displayName}...`;
    document.getElementById('dropzoneSub').textContent = 'Подождите немного';

    try {
        const resp = await fetch(`${serverBaseUrl}/api/read-file?path=${encodeURIComponent(filePath)}`);
        if (!resp.ok) throw new Error(`HTTP ${resp.status}`);
        const data = await resp.json();
        if (data.error) throw new Error(data.error);

        const sourcePath = [currentServerPath, filePath, data.file_name, displayName].filter(Boolean).join('/');
        const items = parseCsvContent(data.content || '', data.file_name || displayName, sourcePath);
        applyLoadedItems(items, [data.file_name || displayName], 'с сервера');
        document.getElementById('serverPanel').classList.remove('open');
    } catch (err) {
        document.getElementById('dropzoneTitle').textContent = `Ошибка загрузки файла: ${err.message}`;
        document.getElementById('dropzoneSub').textContent = 'Проверьте подключение к серверу';
    }
}

async function loadAllCsvFromCurrentFolder() {
    if (!currentServerPath) return;
    const btn = document.getElementById('loadAllFolderBtn');
    btn.disabled = true;
    btn.textContent = 'Загрузка...';

    const dz = document.getElementById('dropzone');
    dz.classList.add('compact');
    document.getElementById('dropzoneTitle').textContent = 'Поиск файлов в папке на сервере...';
    document.getElementById('dropzoneSub').textContent = currentServerPath;

    try {
        const resp = await fetch(`${serverBaseUrl}/api/find-csv-files?folder_path=${encodeURIComponent(currentServerPath)}`);
        if (!resp.ok) throw new Error(`HTTP ${resp.status}`);
        const data = await resp.json();
        if (data.error) throw new Error(data.error);

        const files = data.files || [];
        if (files.length === 0) {
            document.getElementById('dropzoneTitle').textContent = 'В выбранной папке файлы раскроя не найдены';
            document.getElementById('dropzoneSub').textContent = 'Выберите другую папку на сервере';
            return;
        }

        const parsedAll = [];
        const loadedNames = [];

        for (let i = 0; i < files.length; i++) {
            const f = files[i];
            document.getElementById('dropzoneTitle').textContent = `Загрузка с сервера (${i + 1}/${files.length}): ${f.name}`;
            try {
                const r = await fetch(`${serverBaseUrl}/api/read-file?path=${encodeURIComponent(f.path)}`);
                if (!r.ok) continue;
                const fileData = await r.json();
                if (fileData.content) {
                    const sourcePath = [currentServerPath, f.path, fileData.file_name, f.name].filter(Boolean).join('/');
                    const items = parseCsvContent(fileData.content, fileData.file_name || f.name, sourcePath);
                    parsedAll.push(...items);
                    loadedNames.push(fileData.file_name || f.name);
                }
            } catch (e) {
                // пропускаем недоступный файл
            }
        }

        applyLoadedItems(parsedAll, loadedNames, 'с сервера');
        document.getElementById('serverPanel').classList.remove('open');
    } catch (err) {
        document.getElementById('dropzoneTitle').textContent = `Ошибка загрузки папки: ${err.message}`;
        document.getElementById('dropzoneSub').textContent = 'Проверьте подключение к серверу';
    } finally {
        btn.disabled = false;
        btn.textContent = 'Загрузить всю папку';
    }
}

