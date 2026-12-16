// ==================== КОНТРОЛЬ ДОСТУПА СОТРУДНИКОВ ====================
let employeeAuthState = {
    bypass: false,
    status: 'unregistered', // 'approved' | 'pending' | 'blocked' | 'rejected' | 'not_found' | 'unregistered'
    first_name: '',
    last_name: '',
    department: '',
    employee_name: '',
    reason: '',
    verified_at: 0
};
let employeeAuthStartedData = false;
let employeeAuthPollTimer = null;
let employeeAuthCheckInFlight = null;

function isPrivateLanHostname(hostname) {
    const h = String(hostname || '').trim().toLowerCase();
    if (!h) return false;
    if (h === 'localhost' || h === '127.0.0.1' || h === '::1' || h.endsWith('.local')) return true;
    if (/^192\.168\.\d{1,3}\.\d{1,3}$/.test(h)) return true;
    if (/^10\.\d{1,3}\.\d{1,3}\.\d{1,3}$/.test(h)) return true;
    if (/^172\.(1[6-9]|2\d|3[01])\.\d{1,3}\.\d{1,3}$/.test(h)) return true;
    if (!h.includes('.') && /^[a-z0-9-]+$/.test(h)) return true;
    return false;
}

function getAuthDeviceType() {
    if (isTvMode()) return 'tv';
    if (window.AndroidApp || isMobileVersion()) return 'phone';
    return 'pc';
}

function getAuthDeviceLabel(dt) {
    if (dt === 'tv') return '📺 Телевизор';
    if (dt === 'pc') return '💻 Компьютер';
    return '📱 Телефон';
}

// Компьютеры из локальной сети проходят без авторизации
function isLocalNetworkPcBypassSync() {
    if (window.AndroidApp) return false;
    if (window.isDesktopApp && window.isDesktopApp()) return false;
    if (isTvMode()) return false;
    if (isMobileVersion()) return false;
    return isPrivateLanHostname(window.location.hostname);
}

function syncClientIdToAndroidNative() {
    const uid = getOrCreateClientId();
    if (window.AndroidApp && typeof window.AndroidApp.syncClientId === 'function') {
        try { window.AndroidApp.syncClientId(uid); } catch (e) {}
    }
    return uid;
}

function serializeEmployeeAuthState() {
    return JSON.stringify({
        status: employeeAuthState.status,
        first_name: employeeAuthState.first_name || '',
        last_name: employeeAuthState.last_name || '',
        department: employeeAuthState.department || '',
        employee_name: employeeAuthState.employee_name || '',
        reason: employeeAuthState.reason || '',
        verified_at: employeeAuthState.verified_at || 0
    });
}

function loadSavedEmployeeAuth() {
    let lsParsed = null;
    let nativeParsed = null;
    try {
        const raw = localStorage.getItem(STORAGE_KEYS.AUTH_STATE);
        if (raw) {
            const p = JSON.parse(raw);
            if (p && typeof p === 'object') lsParsed = p;
        }
    } catch (e) {}

    if (window.AndroidApp && typeof window.AndroidApp.getAuthState === 'function') {
        try {
            const nRaw = window.AndroidApp.getAuthState();
            if (nRaw) {
                const np = JSON.parse(nRaw);
                if (np && typeof np === 'object') nativeParsed = np;
            }
        } catch (e) {}
    }

    let chosen = null;
    if (lsParsed && nativeParsed) {
        const lsTs = Number(lsParsed.verified_at) || 0;
        const nTs = Number(nativeParsed.verified_at) || 0;
        if (nTs > lsTs) {
            chosen = nativeParsed;
        } else if (lsTs > nTs) {
            chosen = lsParsed;
        } else {
            chosen = (nativeParsed.status === 'approved' && lsParsed.status !== 'approved')
                ? nativeParsed
                : lsParsed;
        }
    } else {
        chosen = nativeParsed || lsParsed;
    }

    if (chosen) {
        employeeAuthState = Object.assign(employeeAuthState, chosen, { bypass: false });
        try {
            const serialized = serializeEmployeeAuthState();
            // При смене IP сервера (пустой localStorage) восстанавливаем статус в новый origin,
            // а при обновлении со старого APK — переносим уже одобренный статус в SharedPreferences
            if (!lsParsed || chosen === nativeParsed) {
                localStorage.setItem(STORAGE_KEYS.AUTH_STATE, serialized);
            }
            if ((!nativeParsed || chosen === lsParsed) && window.AndroidApp && typeof window.AndroidApp.saveAuthState === 'function') {
                window.AndroidApp.saveAuthState(serialized);
            }
        } catch (e) {}
    }
}

function saveEmployeeAuthState() {
    try {
        const serialized = serializeEmployeeAuthState();
        localStorage.setItem(STORAGE_KEYS.AUTH_STATE, serialized);
        if (window.AndroidApp && typeof window.AndroidApp.saveAuthState === 'function') {
            window.AndroidApp.saveAuthState(serialized);
        }
        if (window.isDesktopApp && window.isDesktopApp() && typeof window.desktopSaveSettingsPatch === 'function') {
            window.desktopSaveSettingsPatch({ authStateJson: serialized });
        }
    } catch (e) {}
    updateEmployeeAuthSettingsLabel();
}

function isEmployeeAccessAllowed() {
    return !!(employeeAuthState.bypass || employeeAuthState.status === 'approved');
}

function updateEmployeeAuthSettingsLabel() {
    const el = document.getElementById('employeeAuthSettingsText');
    if (!el) return;
    if (employeeAuthState.bypass) {
        el.textContent = '💻 Локальный ПК (свободный доступ)';
        return;
    }
    const nm = employeeAuthState.employee_name ||
        ((employeeAuthState.last_name + ' ' + employeeAuthState.first_name).trim()) || 'Не авторизован';
    const dept = employeeAuthState.department ? (' • ' + employeeAuthState.department) : '';
    const st = employeeAuthState.status === 'approved' ? '🟢 ' : '🔒 ';
    el.textContent = st + nm + dept;
}

function purgeLocalDataCacheForRevokedAccess() {
    try {
        dayCache = {};
        monthCache.clear();
        csvContentCache.clear();
        yandexPackCache.clear();
        shiftReinforcementCache.clear();
        blocksByFolder = [null, null, null];
        lastScanTime = [null, null, null];
        currentBlocks = [];
        chartData = [];
        localStorage.removeItem(STORAGE_KEYS.DAY_CACHE);
        localStorage.removeItem(STORAGE_KEYS.CACHED_BLOCKS);
        localStorage.removeItem(STORAGE_KEYS.CACHED_SCAN_TIME);
        if (productionChart) {
            try { productionChart.destroy(); } catch (e) {}
            productionChart = null;
        }
        const grid = document.getElementById('blocksGrid');
        if (grid) grid.innerHTML = '';
    } catch (e) {}
}

function stopEmployeeAuthPolling() {
    if (employeeAuthPollTimer) {
        clearInterval(employeeAuthPollTimer);
        employeeAuthPollTimer = null;
    }
}

function startEmployeeAuthPolling(intervalMs = 6000) {
    stopEmployeeAuthPolling();
    employeeAuthPollTimer = setInterval(async () => {
        if (isEmployeeAccessAllowed()) {
            stopEmployeeAuthPolling();
            return;
        }
        await verifyEmployeeAccess(true);
    }, intervalMs);
}

function showEmployeeAuthOverlay(mode, messageText) {
    const ov = document.getElementById('employeeAuthOverlay');
    if (!ov) return;
    const form = document.getElementById('empAuthForm');
    const statusBox = document.getElementById('empAuthStatusBox');
    const actions = document.getElementById('empAuthActions');
    const iconEl = document.getElementById('empAuthIcon');
    const titleEl = document.getElementById('empAuthTitle');
    const subEl = document.getElementById('empAuthSub');
    const devBadge = document.getElementById('empAuthDeviceBadge');
    const cidCode = document.getElementById('empAuthClientIdCode');
    const lnInp = document.getElementById('empAuthLastName');
    const fnInp = document.getElementById('empAuthFirstName');
    const deptInp = document.getElementById('empAuthDepartment');

    const uid = getOrCreateClientId();
    if (devBadge) devBadge.textContent = getAuthDeviceLabel(getAuthDeviceType());
    if (cidCode) cidCode.textContent = uid;

    if (lnInp && !lnInp.value && employeeAuthState.last_name) lnInp.value = employeeAuthState.last_name;
    if (fnInp && !fnInp.value && employeeAuthState.first_name) fnInp.value = employeeAuthState.first_name;
    if (deptInp && !deptInp.value && employeeAuthState.department) deptInp.value = employeeAuthState.department;

    document.body.classList.add('emp-auth-locked');
    ov.classList.add('active');

    if (mode === 'pending') {
        if (iconEl) iconEl.textContent = '⏳';
        if (titleEl) titleEl.textContent = 'Ожидает подтверждения';
        if (subEl) subEl.textContent = 'Запрос на подключение этого устройства отправлен администратору.';
        if (form) form.style.display = 'none';
        if (statusBox) {
            statusBox.className = 'emp-auth-status visible pending';
            statusBox.textContent = messageText || 'Ожидает подтверждения администратора. Статус проверяется автоматически.';
        }
        if (actions) actions.classList.add('visible');
        startEmployeeAuthPolling(6000);
    } else if (mode === 'blocked' || mode === 'rejected') {
        if (iconEl) iconEl.textContent = '🚫';
        if (titleEl) titleEl.textContent = (mode === 'rejected') ? 'Запрос отклонён' : 'Доступ закрыт';
        if (subEl) subEl.textContent = 'Обратитесь к администратору, если считаете это ошибкой.';
        if (form) form.style.display = 'none';
        if (statusBox) {
            statusBox.className = 'emp-auth-status visible error';
            statusBox.textContent = messageText || 'Доступ к данным компании для этого устройства отключён.';
        }
        if (actions) actions.classList.add('visible');
        stopEmployeeAuthPolling();
    } else if (mode === 'not_found') {
        if (iconEl) iconEl.textContent = '⚠';
        if (titleEl) titleEl.textContent = 'Сотрудник не найден';
        if (subEl) subEl.textContent = 'Проверьте правильность написания фамилии и имени (отчество вводить не нужно).';
        if (form) form.style.display = 'block';
        if (statusBox) {
            statusBox.className = 'emp-auth-status visible error';
            statusBox.textContent = messageText || 'Имя и фамилия не найдены в списке сотрудников компании.';
        }
        if (actions) actions.classList.remove('visible');
        stopEmployeeAuthPolling();
    } else if (mode === 'checking') {
        if (iconEl) iconEl.textContent = '⏳';
        if (titleEl) titleEl.textContent = 'Проверка доступа...';
        if (subEl) subEl.textContent = 'Сверяем устройство с базой сотрудников компании.';
        if (form) form.style.display = 'none';
        if (statusBox) {
            statusBox.className = 'emp-auth-status visible info';
            statusBox.textContent = messageText || 'Ожидаем ответ сервера (обычно до 15 секунд)...';
        }
        if (actions) actions.classList.add('visible');
        startEmployeeAuthPolling(4000);
    } else {
        // 'form' / 'unregistered'
        if (iconEl) iconEl.textContent = '🔐';
        if (titleEl) titleEl.textContent = 'Вход для сотрудников';
        if (subEl) subEl.textContent = 'Введите ваши фамилию и имя из списка компании. Отчество вводить не нужно.';
        if (form) form.style.display = 'block';
        if (statusBox) {
            if (messageText) {
                statusBox.className = 'emp-auth-status visible info';
                statusBox.textContent = messageText;
            } else {
                statusBox.className = 'emp-auth-status';
                statusBox.textContent = '';
            }
        }
        if (actions) actions.classList.remove('visible');
        stopEmployeeAuthPolling();
    }
    if (typeof tvSyncFocusAfterUiChange === 'function') {
        tvSyncFocusAfterUiChange();
    }
}

function hideEmployeeAuthOverlay() {
    stopEmployeeAuthPolling();
    document.body.classList.remove('emp-auth-locked');
    const ov = document.getElementById('employeeAuthOverlay');
    if (ov) ov.classList.remove('active');
    if (typeof tvSyncFocusAfterUiChange === 'function') {
        tvSyncFocusAfterUiChange();
    }
    if (typeof resumeBroadcastVideoIfNeeded === 'function') {
        setTimeout(resumeBroadcastVideoIfNeeded, 80);
    }
}

function applyEmployeeAuthResult(res, fromServer = true) {
    if (!res || !res.status) return false;
    const prevStatus = employeeAuthState.status;
    employeeAuthState.status = res.status;
    if (res.employee_name) employeeAuthState.employee_name = res.employee_name;
    if (res.department) employeeAuthState.department = res.department;
    employeeAuthState.reason = res.reason || '';
    if (fromServer) employeeAuthState.verified_at = Date.now();
    saveEmployeeAuthState();

    if (res.status === 'approved') {
        hideEmployeeAuthOverlay();
        if (!employeeAuthStartedData) {
            startAuthorizedDataFlow();
        } else if (prevStatus !== 'approved') {
            refreshAllFolders();
        }
        return true;
    }

    if (res.status === 'blocked' || res.status === 'rejected') {
        purgeLocalDataCacheForRevokedAccess();
        showEmployeeAuthOverlay(res.status, res.reason);
        return false;
    }

    if (res.status === 'pending') {
        showEmployeeAuthOverlay('pending', res.reason);
        return false;
    }

    if (res.status === 'not_found') {
        purgeLocalDataCacheForRevokedAccess();
        showEmployeeAuthOverlay('not_found', res.reason);
        return false;
    }

    // unregistered
    purgeLocalDataCacheForRevokedAccess();
    showEmployeeAuthOverlay('form', '');
    return false;
}

async function fetchAuthStatusFromServerOrYandex() {
    const uid = getOrCreateClientId();
    // 1. Пробуем локальный сервер (мгновенно)
    if (isLocalNetworkAvailable() && await quickProbeLocalServer(1800)) {
        try {
            const r = await fetchWithTimeout('/api/auth/status?client_id=' + encodeURIComponent(uid), {}, 3500);
            if (r && r.ok) {
                const d = await r.json();
                if (d && d.status) {
                    return { ok: true, source: 'local', data: d };
                }
            }
        } catch (e) {}
    }

    // 2. Пробуем app:/access.json на Яндекс Диске
    if (yandexDiskEnabled && getEffectiveYandexToken()) {
        try {
            const raw = await yandexDownloadText('app:/access.json');
            if (raw) {
                const obj = JSON.parse(raw);
                const devs = (obj && obj.devices && typeof obj.devices === 'object') ? obj.devices : {};
                if (devs[uid]) {
                    return { ok: true, source: 'yandex', data: devs[uid] };
                }
                return { ok: true, source: 'yandex', data: { status: 'unregistered', reason: '' } };
            }
        } catch (e) {
            // Файл access.json ещё не создан или нет сети
        }
    }

    return { ok: false, source: 'none', data: null };
}

async function verifyEmployeeAccess(silent = false) {
    if (employeeAuthState.bypass) return true;
    if (employeeAuthCheckInFlight) return employeeAuthCheckInFlight;

    employeeAuthCheckInFlight = (async () => {
        // Дополнительная проверка для десктопа (например, открытого по нестандартному локальному адресу):
        // если не Android/не мобилка/не ТВ и локальный сервер доступен — считаем локальным ПК
        if (!window.AndroidApp && !isTvMode() && !isMobileVersion()) {
            if (isLocalNetworkPcBypassSync() || await quickProbeLocalServer(1800)) {
                employeeAuthState.bypass = true;
                hideEmployeeAuthOverlay();
                updateEmployeeAuthSettingsLabel();
                if (!employeeAuthStartedData) startAuthorizedDataFlow();
                return true;
            }
        }

        const res = await fetchAuthStatusFromServerOrYandex();
        if (!res.ok || !res.data) {
            // Нет связи ни с сервером, ни с Яндекс Диском
            if (employeeAuthState.status === 'approved') {
                return true; // Разрешаем офлайн-просмотр уже подтверждённому сотруднику
            }
            if (!silent) {
                showEmployeeAuthOverlay(
                    employeeAuthState.status === 'pending' ? 'pending' : 'form',
                    'Нет связи с сервером. Проверьте интернет и нажмите «Проверить статус».'
                );
            }
            return false;
        }

        const st = res.data.status;
        // Если заявка была отправлена через Яндекс Диск недавно и сервер ещё не успел забрать её (цикл 12 сек)
        if (st === 'unregistered' && employeeAuthState.status === 'pending' && res.source === 'yandex') {
            const ageMs = Date.now() - (employeeAuthState.verified_at || 0);
            if (ageMs < 90000) {
                return false;
            }
        }

        return applyEmployeeAuthResult(res.data, true);
    })();

    try {
        return await employeeAuthCheckInFlight;
    } finally {
        employeeAuthCheckInFlight = null;
    }
}

async function submitEmployeeAuthForm(ev) {
    if (ev) ev.preventDefault();
    const lnInp = document.getElementById('empAuthLastName');
    const fnInp = document.getElementById('empAuthFirstName');
    const deptInp = document.getElementById('empAuthDepartment');
    const submitBtn = document.getElementById('empAuthSubmitBtn');

    const lastName = String(lnInp ? lnInp.value : '').trim();
    const firstName = String(fnInp ? fnInp.value : '').trim();
    const department = String(deptInp ? deptInp.value : '').trim();

    if (lastName.length < 2 || firstName.length < 2) {
        showEmployeeAuthOverlay('form', 'Пожалуйста, введите корректные Фамилию и Имя.');
        return;
    }

    const uid = getOrCreateClientId();
    employeeAuthState.last_name = lastName;
    employeeAuthState.first_name = firstName;
    employeeAuthState.department = department;
    saveEmployeeAuthState();

    if (submitBtn) {
        submitBtn.disabled = true;
        submitBtn.textContent = 'Проверка...';
    }

    const payload = {
        client_id: uid,
        first_name: firstName,
        last_name: lastName,
        department: department,
        device_type: getAuthDeviceType(),
        platform: getClientPlatformString(),
        app_version: getAppVersionString(),
        user_agent: String(navigator.userAgent || '').slice(0, 240),
        requested_at: new Date().toISOString()
    };

    try {
        // 1. Если локальный сервер доступен — регистрируемся мгновенно
        if (isLocalNetworkAvailable() && await quickProbeLocalServer(2000)) {
            const r = await fetchWithTimeout('/api/auth/register', {
                method: 'POST',
                headers: { 'Content-Type': 'application/json' },
                body: JSON.stringify(payload)
            }, 6000);
            if (r && r.ok) {
                const d = await r.json();
                applyEmployeeAuthResult(d, true);
                return;
            }
        }

        // 2. Иначе отправляем заявку на Яндекс Диск (сервер подхватит её за ~12 сек)
        if (yandexDiskEnabled && getEffectiveYandexToken()) {
            await yandexUploadToSubfolder('auth_requests', uid + '.json', JSON.stringify(payload, null, 2));
            employeeAuthState.status = 'pending';
            employeeAuthState.verified_at = Date.now();
            saveEmployeeAuthState();
            showEmployeeAuthOverlay(
                'checking',
                'Заявка отправлена на сервер. Проверка займёт 10–20 секунд...'
            );
            return;
        }

        showEmployeeAuthOverlay('form', 'Нет связи с сервером. Проверьте подключение к сети.');
    } catch (e) {
        const msg = (e && e.message) ? e.message : 'ошибка сети';
        showEmployeeAuthOverlay('form', 'Не удалось отправить запрос: ' + msg);
    } finally {
        if (submitBtn) {
            submitBtn.disabled = false;
            submitBtn.textContent = 'Подтвердить и войти';
        }
    }
}

function initEmployeeAuthControls() {
    const form = document.getElementById('empAuthForm');
    if (form && !form.dataset.bound) {
        form.dataset.bound = '1';
        form.addEventListener('submit', submitEmployeeAuthForm);
    }
    const chkBtn = document.getElementById('empAuthCheckBtn');
    if (chkBtn && !chkBtn.dataset.bound) {
        chkBtn.dataset.bound = '1';
        chkBtn.addEventListener('click', async function() {
            this.disabled = true;
            const old = this.textContent;
            this.textContent = 'Проверка...';
            try {
                await verifyEmployeeAccess(false);
            } finally {
                this.disabled = false;
                this.textContent = old;
            }
        });
    }
    const editBtn = document.getElementById('empAuthEditBtn');
    if (editBtn && !editBtn.dataset.bound) {
        editBtn.dataset.bound = '1';
        editBtn.addEventListener('click', function() {
            showEmployeeAuthOverlay('form', '');
        });
    }
    const recheckSettingsBtn = document.getElementById('recheckEmployeeAuthBtn');
    if (recheckSettingsBtn && !recheckSettingsBtn.dataset.bound) {
        recheckSettingsBtn.dataset.bound = '1';
        recheckSettingsBtn.addEventListener('click', async function() {
            this.disabled = true;
            const old = this.textContent;
            this.textContent = 'Проверка...';
            try {
                const ok = await verifyEmployeeAccess(false);
                if (ok) showSwipeToast('Доступ подтверждён', 1800);
            } finally {
                this.disabled = false;
                this.textContent = old;
            }
        });
    }
}

