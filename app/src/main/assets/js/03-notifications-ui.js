// ==================== ЦЕНТР УВЕДОМЛЕНИЙ (КОЛОКОЛЬЧИК) ====================
function loadNotificationsHistory() {
    try {
        const raw = localStorage.getItem(LS_NOTIF_HISTORY_KEY);
        const arr = raw ? JSON.parse(raw) : [];
        return Array.isArray(arr) ? arr : [];
    } catch (e) {
        return [];
    }
}

function saveNotificationsHistory(list) {
    try {
        const trimmed = (Array.isArray(list) ? list : []).slice(0, 120);
        localStorage.setItem(LS_NOTIF_HISTORY_KEY, JSON.stringify(trimmed));
    } catch (e) {}
}

function updateNotificationsBellBadge() {
    const list = loadNotificationsHistory();
    const unread = list.filter(x => !x.read).length;
    const badge = document.getElementById('notifBellBadge');
    if (!badge) return;
    if (unread > 0) {
        badge.textContent = unread > 99 ? '99+' : String(unread);
        badge.classList.add('visible');
    } else {
        badge.classList.remove('visible');
    }
}

function playNotification() {
    try {
        const AudioCtx = window.AudioContext || window.webkitAudioContext;
        if (!AudioCtx) return;
        const ctx = new AudioCtx();
        if (ctx.state === 'suspended') {
            ctx.resume().catch(() => {});
        }
        const now = ctx.currentTime;

        // Пресет: Квантовый Сигнал (Quantum Ping)
        const master = ctx.createGain();
        master.gain.setValueAtTime(1.00, now);
        master.connect(ctx.destination);

        // Эффект космического эха (Delay + Feedback)
        const delay = ctx.createDelay();
        delay.delayTime.setValueAtTime(0.18, now);
        const feedback = ctx.createGain();
        feedback.gain.setValueAtTime(0.38, now);

        delay.connect(feedback);
        feedback.connect(delay);
        delay.connect(master);

        const notes = [
            { freq: 1977.76, time: 0.0 },
            { freq: 2963.30, time: 0.11 }
        ];

        notes.forEach(({ freq, time }) => {
            const osc = ctx.createOscillator();
            const g = ctx.createGain();
            osc.type = 'sine';
            osc.frequency.setValueAtTime(freq, now + time);

            g.gain.setValueAtTime(0.001, now + time);
            g.gain.linearRampToValueAtTime(0.45, now + time + 0.01);
            g.gain.exponentialRampToValueAtTime(0.001, now + time + 0.38);

            osc.connect(g);
            g.connect(master);
            g.connect(delay);

            osc.start(now + time);
            osc.stop(now + time + 0.4);
        });

        setTimeout(() => {
            try { ctx.close(); } catch (e) {}
        }, 2000);
    } catch (e) {}
}
window.playNotification = playNotification;

function pushAppNotification(entry) {
    if (!entry || (!entry.title && !entry.body)) return;
    const list = loadNotificationsHistory();
    const dedupeKey = entry.dedupeKey ? String(entry.dedupeKey) : '';
    if (dedupeKey && list.some(x => x.dedupeKey === dedupeKey)) {
        return;
    }
    const ts = Number(entry.ts) || Date.now();
    const item = {
        id: entry.id || ('ntf_' + ts + '_' + Math.random().toString(36).slice(2, 6)),
        title: String(entry.title || 'Уведомление'),
        body: String(entry.body || ''),
        kind: String(entry.kind || 'info'),
        ts: ts,
        read: !!entry.read,
        dedupeKey: dedupeKey
    };
    list.unshift(item);
    list.sort((a, b) => (Number(b.ts) || 0) - (Number(a.ts) || 0));
    saveNotificationsHistory(list);
    updateNotificationsBellBadge();
}
window.__pushAppNotification = pushAppNotification;

function syncNativeNotificationHistory() {
    if (window.AndroidApp && typeof window.AndroidApp.getNotificationHistory === 'function') {
        try {
            const raw = window.AndroidApp.getNotificationHistory();
            if (!raw) return;
            const arr = JSON.parse(raw);
            if (Array.isArray(arr)) {
                arr.forEach(n => {
                    if (n && (n.title || n.body)) {
                        pushAppNotification({
                            title: n.title || 'Новая смена',
                            body: n.body || '',
                            kind: n.kind || 'new_day',
                            ts: Number(n.ts) || Date.now(),
                            dedupeKey: n.id || ('native_' + (n.ts || '') + '_' + (n.title || ''))
                        });
                    }
                });
            }
        } catch (e) {}
    }
}

function formatNotifTime(ts) {
    try {
        const d = new Date(Number(ts) || Date.now());
        const pad = n => String(n).padStart(2, '0');
        return `${pad(d.getDate())}.${pad(d.getMonth() + 1)}.${d.getFullYear()} ${pad(d.getHours())}:${pad(d.getMinutes())}`;
    } catch (e) {
        return '';
    }
}

function renderNotificationsModalList() {
    const box = document.getElementById('notificationsList');
    if (!box) return;
    const list = loadNotificationsHistory().sort((a, b) => (Number(b.ts) || 0) - (Number(a.ts) || 0));
    if (list.length === 0) {
        box.innerHTML = '<div class="notif-empty">Уведомлений пока нет.<br><span style="font-size:0.8rem;">Здесь будут появляться оповещения о новых сменах, объявлениях и обновлениях.</span></div>';
        return;
    }
    const esc = s => String(s || '')
        .replace(/&/g, '&amp;')
        .replace(/</g, '&lt;')
        .replace(/>/g, '&gt;')
        .replace(/"/g, '&quot;')
        .replace(/'/g, '&#39;');
    box.innerHTML = list.map(n => {
        const safeKind = String(n.kind || 'info').replace(/[^a-zA-Z0-9_-]/g, '') || 'info';
        return `
        <div class="notif-item kind-${safeKind} ${n.read ? '' : 'unread'}">
            <div class="notif-item-head">
                <div class="notif-item-title">${esc(n.title)}</div>
                <div class="notif-item-time">${esc(formatNotifTime(n.ts))}</div>
            </div>
            ${n.body ? `<div class="notif-item-body">${esc(n.body)}</div>` : ''}
        </div>
    `;
    }).join('');
}

function showNotificationsModal() {
    syncNativeNotificationHistory();
    const list = loadNotificationsHistory();
    renderNotificationsModalList();
    // Помечаем все прочитанными после открытия
    if (list.some(x => !x.read)) {
        list.forEach(x => { x.read = true; });
        saveNotificationsHistory(list);
        updateNotificationsBellBadge();
    }
    const m = document.getElementById('notificationsModal');
    if (m) m.style.display = 'block';
    if (typeof updateBodyScrollLock === 'function') updateBodyScrollLock();
}

function hideNotificationsModal() {
    const m = document.getElementById('notificationsModal');
    if (m) m.style.display = 'none';
    if (typeof updateBodyScrollLock === 'function') updateBodyScrollLock();
}

// ==================== ПЛАШКА ОБНОВЛЕНИЯ СО СПИСКОМ ИЗМЕНЕНИЙ ====================
let pendingAppUpdateInfo = null;

window.__showAppUpdateBanner = function(versionName, changelogText, downloadUrl) {
    pendingAppUpdateInfo = {
        version: String(versionName || ''),
        changelog: String(changelogText || '').trim(),
        url: String(downloadUrl || '')
    };
    const banner = document.getElementById('appUpdateBanner');
    const titleEl = document.getElementById('appUpdateTitle');
    const logEl = document.getElementById('appUpdateChangelog');
    if (titleEl) titleEl.textContent = '🆕 Доступно обновление' + (pendingAppUpdateInfo.version ? ' v' + pendingAppUpdateInfo.version : '');
    if (logEl) {
        logEl.textContent = pendingAppUpdateInfo.changelog || '• Улучшена стабильность и исправлены ошибки';
    }
    if (banner) banner.classList.add('visible');

    pushAppNotification({
        title: '🆕 Доступно обновление ' + (pendingAppUpdateInfo.version || ''),
        body: pendingAppUpdateInfo.changelog || 'Доступна новая версия приложения.',
        kind: 'update',
        ts: Date.now(),
        dedupeKey: 'upd_' + pendingAppUpdateInfo.version
    });
};

// ==================== ПАРОЛЬ СКРЫТЫХ НАСТРОЕК (1502) ====================
const DEV_SETTINGS_PIN = '1502';

function showDevPinModal() {
    const m = document.getElementById('devPinModal');
    const inp = document.getElementById('devPinInput');
    const err = document.getElementById('devPinError');
    if (inp) inp.value = '';
    if (err) err.textContent = '';
    if (m) m.style.display = 'block';
    if (typeof updateBodyScrollLock === 'function') updateBodyScrollLock();
    if (inp && !(typeof isTvMode === 'function' && isTvMode())) setTimeout(() => inp.focus(), 60);
}

function hideDevPinModal() {
    const m = document.getElementById('devPinModal');
    if (m) m.style.display = 'none';
    if (typeof updateBodyScrollLock === 'function') updateBodyScrollLock();
}

function submitDevPinCheck() {
    const inp = document.getElementById('devPinInput');
    const err = document.getElementById('devPinError');
    const val = String(inp ? inp.value : '').trim();
    if (val !== DEV_SETTINGS_PIN) {
        if (err) err.textContent = 'Неверный пароль';
        if (inp) { inp.value = ''; inp.focus(); }
        return;
    }
    hideDevPinModal();
    const sm = document.getElementById('settingsModal');
    if (sm) {
        sm.classList.add('dev-unlocked');
        const sb = sm.querySelector('.settings-body');
        if (sb) sb.scrollTo({ top: 0, behavior: 'smooth' });
    }
    if (typeof showSwipeToast === 'function') {
        showSwipeToast('🔐 Скрытые настройки и веса открыты', 2000);
    }
}

// ==================== КУРС ОБУЧЕНИЯ ПРИ ПЕРВОМ ВКЛЮЧЕНИИ ====================
const ONBOARDING_STEPS = [
    {
        icon: '🏭',
        title: 'Добро пожаловать в приложение МСК-Технологии',
        desc: 'Приложение МСК-Технологии показывает загрузку производственных линий по сменам, состав заказов, расчёт армирования и чертежи всех изделий.',
        points: [
            '<strong>Свайпы влево/вправо</strong> по экрану (или кнопки CH± на пульте ТВ) переключают линии производства.',
            '<strong>Потяните экран вниз</strong>, чтобы мгновенно обновить данные по сменам.',
            '<strong>График загрузки</strong> наглядно показывает объём изделий и условных окон по дням.'
        ],
        tip: '💡 Все функции МСК-Технологии работают как в цеховом Wi-Fi, так и удалённо через облако.'
    },
    {
        icon: '📋',
        title: 'Карточки смен и профильные системы',
        desc: 'Каждая карточка на главном экране — это одна производственная смена (дата и день недели).',
        points: [
            '<strong>Нажмите на карточку дня</strong>, чтобы открыть список профильных систем.',
            '<strong>Поиск внутри смены</strong> позволяет сразу найти нужный номер заказа и открыть его чертежи.',
            '<strong>Вкладка «Армирование»</strong> внутри смены автоматически считает потребность в хлыстах армирования по 6 м.'
        ],
        tip: '💡 Зелёная подсветка показывает, что данные по смене свежие.'
    },
    {
        icon: '📐',
        title: 'Чертежи изделий и «Сообщить о проблеме»',
        desc: 'Нажмите на любую профильную систему или кнопку чертежей, чтобы открыть визуализатор рам, створок и изделий.',
        points: [
            '<strong>Режимы отображения:</strong> «Рама + створка», только «Рамы», только «Створки» или раздельно.',
            '<strong>Нажмите на карточку изделия</strong>, чтобы увеличить чертёж, посмотреть дренажи, импосты, ручки и штрих-коды.',
            '<strong>Кнопка «🚨 Сообщить о проблеме»</strong> в окне подробностей изделия отправляет заявку прямо инженеру с номером заказа и штрих-кодом.'
        ],
        tip: '💡 Нажмите на любой штрих-код внизу окна изделия, чтобы открыть его крупно для сканера.'
    },
    {
        icon: '🔍',
        title: 'Глобальный поиск заказа и сканер',
        desc: 'Кнопка с лупой в шапке ищет заказ сразу по всем линиям и всем загруженным сменам.',
        points: [
            '<strong>Введите номер заказа</strong> — МСК-Технологии покажет дату смены, линию и нужный файл.',
            '<strong>Кнопка сканера штрих-кода</strong> позволяет навести камеру телефона на этикетку профиля — номер заказа подставится автоматически.',
            '<strong>Нажмите на найденный файл</strong>, чтобы сразу открыть чертёж нужного заказа.'
        ],
        tip: '💡 Поиск работает даже по последним цифрам заказа.'
    },
    {
        icon: '🏷',
        title: 'Генератор штрих-кодов',
        desc: 'Кнопка со значком штрих-кода в шапке позволяет вручную создать читаемый сканером штрих-код Code 128.',
        points: [
            '<strong>Выберите тип элемента</strong> (Рама, Створка, Импост, Штульп) и введите номер заказа и изделия.',
            '<strong>Нажмите на готовый штрих-код</strong>, чтобы развернуть его на весь экран с максимальной яркостью для сканера.'
        ],
        tip: '💡 Удобно, если бумажная этикетка на профиле повредилась или затёрлась.'
    },
    {
        icon: '🔔',
        title: 'Уведомления и плашка объявлений',
        desc: 'Будьте в курсе новых смен и важных сообщений от руководства.',
        points: [
            '<strong>Кнопка колокольчика 🔔 в верхнем правом углу</strong> открывает всю историю уведомлений от новых к старым.',
            '<strong>Плашка объявлений под шапкой</strong> показывает важные общие сообщения для всего цеха (текст, фото или видео). Её включает и выключает администратор на сервере; важность видна по цвету текста: синий — информация, оранжевый — внимание, красный — срочно.',
            '<strong>Уведомления о новых сменах</strong> приходят в фоне, когда появляется новая дата смены.'
        ],
        tip: '🎉 Готово! Этот курс всегда можно открыть повторно в Настройках → «🎓 Обучение».'
    }
];

let onboardingStepIdx = 0;

function renderOnboardingStep() {
    const step = ONBOARDING_STEPS[onboardingStepIdx] || ONBOARDING_STEPS[0];
    const total = ONBOARDING_STEPS.length;
    const iconEl = document.getElementById('onboardingStepIcon');
    const titleEl = document.getElementById('onboardingStepTitle');
    const cntEl = document.getElementById('onboardingStepCounter');
    const descEl = document.getElementById('onboardingStepDesc');
    const listEl = document.getElementById('onboardingStepList');
    const tipEl = document.getElementById('onboardingStepTip');
    const barEl = document.getElementById('onboardingProgressBar');
    const prevBtn = document.getElementById('onboardingPrevBtn');
    const nextBtn = document.getElementById('onboardingNextBtn');

    if (iconEl) iconEl.textContent = step.icon;
    if (titleEl) titleEl.textContent = step.title;
    if (cntEl) cntEl.textContent = `Шаг ${onboardingStepIdx + 1} из ${total}`;
    if (descEl) descEl.textContent = step.desc;
    if (listEl) listEl.innerHTML = step.points.map(p => `<li>${p}</li>`).join('');
    if (tipEl) tipEl.textContent = step.tip;
    if (barEl) barEl.style.width = Math.round(((onboardingStepIdx + 1) / total) * 100) + '%';
    if (prevBtn) prevBtn.style.visibility = onboardingStepIdx === 0 ? 'hidden' : 'visible';
    if (nextBtn) nextBtn.textContent = (onboardingStepIdx >= total - 1) ? '✅ Начать работу' : 'Далее →';
}

function showOnboardingModal(startStep = 0) {
    onboardingStepIdx = Math.max(0, Math.min(ONBOARDING_STEPS.length - 1, startStep));
    renderOnboardingStep();
    const m = document.getElementById('onboardingModal');
    if (m) m.style.display = 'block';
    if (typeof updateBodyScrollLock === 'function') updateBodyScrollLock();
}

function finishOnboardingModal() {
    try { localStorage.setItem(LS_ONBOARDING_DONE_KEY, '1'); } catch (e) {}
    const m = document.getElementById('onboardingModal');
    if (m) m.style.display = 'none';
    if (typeof updateBodyScrollLock === 'function') updateBodyScrollLock();
}

function maybeShowFirstLaunchOnboarding() {
    try {
        if (localStorage.getItem(LS_ONBOARDING_DONE_KEY) === '1') return;
    } catch (e) { return; }
    const authOverlay = document.getElementById('employeeAuthOverlay');
    if (authOverlay && authOverlay.style.display !== 'none' && getComputedStyle(authOverlay).display !== 'none') {
        // Ждём, пока сотрудник пройдёт авторизацию
        setTimeout(maybeShowFirstLaunchOnboarding, 1800);
        return;
    }
    showOnboardingModal(0);
}

