// ==================== СООБЩИТЬ О ПРОБЛЕМЕ С ИЗДЕЛИЕМ ====================
function getSavedReporterProfile() {
    let name = '';
    let department = '';
    let clientId = '';
    try {
        clientId = localStorage.getItem('monitoring_client_uid_v1') || '';
        const authRaw = localStorage.getItem('monitoring_emp_auth_v1');
        if (authRaw) {
            const a = JSON.parse(authRaw);
            if (a && typeof a === 'object') {
                name = a.employee_name
                    || [a.last_name, a.first_name].filter(Boolean).join(' ')
                    || a.employeeName
                    || [a.lastName, a.firstName].filter(Boolean).join(' ')
                    || '';
                department = a.department || '';
            }
        }
        if (!name && currentExternalMeta && currentExternalMeta.reporterName) {
            name = currentExternalMeta.reporterName;
        }
        if (!department && currentExternalMeta && currentExternalMeta.reporterDepartment) {
            department = currentExternalMeta.reporterDepartment;
        }
        if (!name) {
            name = localStorage.getItem('monitoring_feedback_author') || '';
        }
    } catch (e) {}
    return {
        name: String(name || '').trim(),
        department: String(department || '').trim(),
        clientId: String(clientId || '').trim()
    };
}

function openIssueReportModal(triggerEl) {
    if (!currentModalItem) return;
    const modal = document.getElementById('issueReportModal');
    if (!modal) return;
    lastFocusedBeforeIssue = triggerEl || document.activeElement || null;

    const item = currentModalItem;
    const isSash = item.entityType === 'sash' || !!item.isStandaloneSash;
    const isCombined = item.entityType === 'combined' && !item.isStandaloneSash;
    const kindTitle = isSash
        ? (item.isFixedSash ? `Глухая створка ${item.subCode}` : `Створка ${item.subCode}`)
        : (isCombined ? 'Изделие (рама + створка)' : 'Рама');
    const bcs = collectEntityBarcodes(item);
    const mainBarcode = (bcs && bcs.length > 0) ? bcs[0].code : (item.barcodeCode || '');
    const orderNoStr = String(item.orderNo || '').trim();

    const summaryEl = document.getElementById('issueItemSummary');
    if (summaryEl) {
        summaryEl.innerHTML =
            `<strong>${escapeHtml(kindTitle)}</strong> • Заказ № <strong>${escapeHtml(orderNoStr || '—')}</strong>` +
            `${item.itemNo ? ` / изд. <strong>${escapeHtml(item.itemNo)}</strong>` : ''}<br>` +
            `Габариты: <strong>${formatMm(item.widthMm)} × ${formatMm(item.heightMm)} мм</strong>` +
            `${mainBarcode ? ` • Штрихкод: <strong>${escapeHtml(mainBarcode)}</strong>` : ''}`;
    }

    const orderPrefix = orderNoStr ? `Заказ № ${orderNoStr}: ` : '';
    const descInput = document.getElementById('issueDescriptionInput');
    if (descInput) {
        descInput.value = orderPrefix;
        descInput.dataset.orderPrefix = orderPrefix;
    }
    const statusEl = document.getElementById('issueStatusMsg');
    if (statusEl) {
        statusEl.textContent = '';
        statusEl.className = 'issue-status-msg';
    }
    const submitBtn = document.getElementById('submitIssueBtn');
    if (submitBtn) {
        submitBtn.disabled = false;
        submitBtn.textContent = 'Отправить';
    }

    modal.classList.add('open');
    if (isTvModeActive()) {
        setTvFocus(descInput || submitBtn, false);
    } else if (descInput) {
        setTimeout(() => {
            descInput.focus();
            try {
                const len = descInput.value.length;
                descInput.setSelectionRange(len, len);
            } catch (e) {}
        }, 60);
    }
}

function closeIssueReportModal() {
    const modal = document.getElementById('issueReportModal');
    if (!modal) return;
    modal.classList.remove('open');
    if (lastFocusedBeforeIssue && document.contains(lastFocusedBeforeIssue)) {
        setTvFocus(lastFocusedBeforeIssue, false);
    }
    lastFocusedBeforeIssue = null;
}

async function uploadIssueToYandexFallback(issuePayload) {
    if (!window.AndroidVisualizer && location.protocol === 'https:') {
        const remotePath = `app:/issues/${issuePayload.id}.json`;
        const resp = await fetch('/yd/upload?path=' + encodeURIComponent(remotePath), {
            method: 'POST',
            headers: { 'Content-Type': 'application/json; charset=utf-8' },
            body: JSON.stringify(issuePayload)
        });
        if (!resp.ok) throw new Error('Ошибка отправки: HTTP ' + resp.status);
        return true;
    }

    const isDesktopLoopback = !window.AndroidVisualizer
        && (location.hostname === '127.0.0.1' || location.hostname === 'localhost')
        && Number(location.port) >= 18457 && Number(location.port) <= 18487;
    if (isDesktopLoopback) {
        const remotePath = `app:/issues/${issuePayload.id}.json`;
        const resp = await fetch('/desktop/yd/upload?path=' + encodeURIComponent(remotePath), {
            method: 'POST',
            headers: { 'Content-Type': 'application/json; charset=utf-8' },
            body: JSON.stringify(issuePayload)
        });
        if (!resp.ok) throw new Error('Ошибка отправки: HTTP ' + resp.status);
        return true;
    }

    let token = currentExternalMeta.yandexToken || '';
    if (!token) {
        try { token = localStorage.getItem('monitoring_yandex_token') || ''; } catch (e) {}
    }
    token = String(token || DEFAULT_YANDEX_TOKEN_VIS).trim();
    if (!token) throw new Error('Нет токена облачной синхронизации');

    const remotePath = `app:/issues/${issuePayload.id}.json`;
    const encFolder = encodeURIComponent('app:/issues').replace(/%3A/g, ':').replace(/%2F/g, '/');
    try {
        await fetch(`https://cloud-api.yandex.net/v1/disk/resources?path=${encFolder}`, {
            method: 'PUT',
            headers: { 'Authorization': 'OAuth ' + token, 'Accept': 'application/json' }
        });
    } catch (e) {}

    const encPath = encodeURIComponent(remotePath).replace(/%3A/g, ':').replace(/%2F/g, '/');
    const metaResp = await fetch(
        `https://cloud-api.yandex.net/v1/disk/resources/upload?path=${encPath}&overwrite=true`,
        { headers: { 'Authorization': 'OAuth ' + token, 'Accept': 'application/json' } }
    );
    if (!metaResp.ok) throw new Error('Облако: HTTP ' + metaResp.status);
    const meta = await metaResp.json();
    if (!meta.href) throw new Error('Не получена ссылка загрузки');
    const putResp = await fetch(meta.href, {
        method: 'PUT',
        headers: { 'Content-Type': 'application/json; charset=utf-8' },
        body: JSON.stringify(issuePayload)
    });
    if (!putResp.ok) throw new Error('Ошибка отправки: HTTP ' + putResp.status);
    return true;
}

async function submitProductIssueReport() {
    if (!currentModalItem) return;
    const descEl = document.getElementById('issueDescriptionInput');
    const statusEl = document.getElementById('issueStatusMsg');
    const submitBtn = document.getElementById('submitIssueBtn');

    const rawDescription = String(descEl ? descEl.value : '').trim();
    const prefixTrimmed = String(descEl && descEl.dataset.orderPrefix ? descEl.dataset.orderPrefix : '').trim();
    const meaningfulText = prefixTrimmed && rawDescription.startsWith(prefixTrimmed)
        ? rawDescription.slice(prefixTrimmed.length).trim()
        : rawDescription;

    if (!meaningfulText) {
        if (statusEl) {
            statusEl.textContent = 'Введите текст сообщения об ошибке';
            statusEl.className = 'issue-status-msg err';
        }
        if (descEl) descEl.focus();
        return;
    }

    const item = currentModalItem;
    const isSash = item.entityType === 'sash' || !!item.isStandaloneSash;
    const isCombined = item.entityType === 'combined' && !item.isStandaloneSash;
    const kindTitle = isSash
        ? (item.isFixedSash ? `Глухая створка ${item.subCode}` : `Створка ${item.subCode}`)
        : (isCombined ? 'Изделие' : 'Рама');
    const bcs = collectEntityBarcodes(item);
    const mainBarcode = (bcs && bcs.length > 0) ? bcs[0].code : (item.barcodeCode || '');
    const prof = getSavedReporterProfile();
    const reporterName = prof.name || 'Сотрудник';

    const issueId = 'iss_' + Date.now() + '_' + Math.random().toString(36).slice(2, 8);
    const issuePayload = {
        id: issueId,
        created_at: new Date().toISOString(),
        category: 'other',
        description: rawDescription,
        order_number: String(item.orderNo || ''),
        product_name: `${kindTitle}${item.itemNo ? ' #' + item.itemNo : ''} (${formatMm(item.widthMm)}×${formatMm(item.heightMm)} мм)`,
        barcode: String(mainBarcode || ''),
        line_name: String(currentExternalMeta.lineName || ''),
        shift_date: String(currentExternalMeta.shiftDate || ''),
        file_name: String(item.fileName || ''),
        reporter_name: reporterName,
        department: prof.department || '',
        client_id: prof.clientId || '',
        platform: window.AndroidVisualizer ? (isTvModeActive() ? 'android_tv' : 'android_apk') : 'web',
        app_version: 'vis-v7.2',
        details: {
            entity_type: item.entityType || '',
            width_mm: item.widthMm || 0,
            height_mm: item.heightMm || 0,
            article: item.article || '',
            is_laminated: !!item.isLaminated,
            is_oversize: !!item.isOversize,
            all_barcodes: (bcs || []).map(x => x.code)
        }
    };

    if (submitBtn) {
        submitBtn.disabled = true;
        submitBtn.textContent = 'Отправка...';
    }
    if (statusEl) {
        statusEl.textContent = 'Отправляем сообщение на сервер...';
        statusEl.className = 'issue-status-msg';
    }

    let sent = false;
    let lastErr = '';

    // 1. Локальный сервер /api/issues/report
    const localBase = normalizeServerUrl(currentExternalMeta.serverUrl || serverBaseUrl || getDefaultServerUrl());
    if ((localBase && /^https?:\/\//i.test(localBase) && !/localhost:?\d*$/i.test(localBase)) || (window.location.protocol === 'http:' || window.location.protocol === 'https:')) {
        try {
            const ctrl = new AbortController();
            const timer = setTimeout(() => ctrl.abort(), 3500);
            const resp = await fetch(`${localBase}/api/issues/report`, {
                method: 'POST',
                headers: { 'Content-Type': 'application/json' },
                body: JSON.stringify(issuePayload),
                signal: ctrl.signal
            });
            clearTimeout(timer);
            if (resp.ok) {
                const resJson = await resp.json();
                if (resJson && resJson.success) sent = true;
            }
        } catch (e) {
            lastErr = e.message || String(e);
        }
    }

    // 2. Мост AndroidVisualizer.reportIssue (если есть в APK — надёжная фоновая отправка)
    if (!sent && window.AndroidVisualizer && typeof window.AndroidVisualizer.reportIssue === 'function') {
        try {
            const r = window.AndroidVisualizer.reportIssue(JSON.stringify(issuePayload));
            if (r === true || r === 'ok' || r === '1') sent = true;
        } catch (e) {
            lastErr = e.message || String(e);
        }
    }

    // 3. Прямая выгрузка в облако app:/issues/
    if (!sent) {
        try {
            await uploadIssueToYandexFallback(issuePayload);
            sent = true;
        } catch (e) {
            lastErr = e.message || String(e);
        }
    }

    if (sent) {
        if (statusEl) {
            statusEl.textContent = 'Сообщение отправлено!';
            statusEl.className = 'issue-status-msg ok';
        }
        showTvToast('Сообщение отправлено');
        setTimeout(() => closeIssueReportModal(), 1050);
    } else {
        if (submitBtn) {
            submitBtn.disabled = false;
            submitBtn.textContent = 'Повторить отправку';
        }
        if (statusEl) {
            statusEl.textContent = 'Не удалось отправить: ' + (lastErr || 'нет связи с сервером');
            statusEl.className = 'issue-status-msg err';
        }
    }
}

document.getElementById('reportIssueBtn').addEventListener('click', e => openIssueReportModal(e.currentTarget));
document.getElementById('closeIssueModalBtn').addEventListener('click', closeIssueReportModal);
document.getElementById('submitIssueBtn').addEventListener('click', submitProductIssueReport);
document.getElementById('issueReportModal').addEventListener('click', e => {
    if (e.target.id === 'issueReportModal') closeIssueReportModal();
});

// ==================== ЗАПУСК ИЗ ПРИЛОЖЕНИЯ МОНИТОРИНГА ====================
let isEmbeddedLaunch = false;

function closeEmbeddedVisualizer() {
    if (window.AndroidVisualizer && typeof window.AndroidVisualizer.close === 'function') {
        window.AndroidVisualizer.close();
        return;
    }
    if (window.parent && window.parent !== window) {
        window.parent.postMessage({ type: 'CLOSE_VISUALIZER' }, '*');
        return;
    }
    window.history.back();
}

function formatDisplayTitle(rawTitle) {
    return String(rawTitle || '')
        .replace(/\.csv\b/gi, '')
        .replace(/_/g, ' ')
        .replace(/\s{2,}/g, ' ')
        .trim();
}

function setEmbeddedModeUI(titleText) {
    isEmbeddedLaunch = true;
    const backBtn = document.getElementById('backToAppBtn');
    if (backBtn) backBtn.style.display = 'inline-flex';
    const serverPill = document.getElementById('serverStatusPill');
    if (serverPill) serverPill.style.display = 'none';
    const toggleSrvBtn = document.getElementById('toggleServerBtn');
    if (toggleSrvBtn) toggleSrvBtn.style.display = 'none';
    const dz = document.getElementById('dropzone');
    if (dz) dz.style.display = 'none';
    const subtitle = document.querySelector('.title-block p');
    if (subtitle) subtitle.style.display = 'none';
    if (titleText) {
        const h1 = document.querySelector('.title-block h1');
        if (h1) h1.textContent = formatDisplayTitle(titleText);
    }
}

window.loadExternalCsvData = function(payload) {
    try {
        if (typeof payload === 'string') {
            payload = JSON.parse(payload);
        }
        if (!payload || !Array.isArray(payload.files)) return;

        if (payload.embedded !== false) {
            setEmbeddedModeUI(payload.title || 'Чертежи из раскроя');
        }
        if (payload.theme === 'light' || payload.theme === 'dark') {
            applyAppTheme(payload.theme);
        } else {
            syncThemeFromMainApp();
        }
        if (typeof payload.lowSpecMode === 'boolean') {
            document.documentElement.classList.toggle('low-spec-mode', payload.lowSpecMode);
        }
        if (payload.effectiveHolidayTheme || payload.holidayTheme) {
            applyHolidayThemeVis(payload.effectiveHolidayTheme || payload.holidayTheme);
        } else if (typeof payload.newYearTheme === 'boolean') {
            applyHolidayThemeVis(payload.newYearTheme ? 'new_year' : 'none');
        } else {
            syncHolidayFromMainApp();
        }
        currentExternalMeta = {
            lineName: payload.lineName || '',
            shiftDate: payload.shiftDate || '',
            folderPath: payload.folderPath || '',
            yandexToken: payload.yandexToken || '',
            serverUrl: payload.serverUrl || ''
        };

        const parsedAll = [];
        const names = [];
        const payloadSourceHint = [payload.lineName, payload.folderPath, payload.path, payload.dir, payload.title].filter(Boolean).join('/');
        for (const f of payload.files) {
            if (!f || !f.content) continue;
            const fileSourcePath = [payloadSourceHint, f.path, f.folder, f.dir, f.name].filter(Boolean).join('/');
            const forceLam = (f.isLaminated === true) || (payload.isLaminated === true);
            const items = parseCsvContent(f.content, f.name || 'file.csv', forceLam ? ('ламинация/' + fileSourcePath) : fileSourcePath);
            parsedAll.push(...items);
            names.push(f.name || 'file.csv');
        }

        const searchEl = document.getElementById('searchInput');
        if (searchEl) {
            searchEl.value = payload.initialQuery ? String(payload.initialQuery) : '';
        }

        const reqExtraFilter = payload.initialExtraFilter ? String(payload.initialExtraFilter).trim() : '';
        const efEl = document.getElementById('extraFilterSelect');
        if (efEl) {
            if (reqExtraFilter && ['all', 'oversize', 'with_mullions', 'no_mullions'].includes(reqExtraFilter)) {
                efEl.value = reqExtraFilter;
            } else if (efEl.value === 'oversize') {
                efEl.value = 'all';
            }
        }

        const subtitle = document.querySelector('.title-block p');
        if (subtitle) {
            if (payload.initialQuery) {
                subtitle.textContent = `Заказ: ${payload.initialQuery}` + (reqExtraFilter === 'oversize' ? ' • Все негабариты' : '');
                subtitle.style.display = '';
            } else if (reqExtraFilter === 'oversize') {
                subtitle.textContent = 'Фильтр: все негабариты смены (большие >3100 мм и малые <400 мм)';
                subtitle.style.display = '';
            } else {
                subtitle.textContent = '';
                subtitle.style.display = 'none';
            }
        }

        applyLoadedItems(parsedAll, names, 'из мониторинга', {
            isShiftOversizeMode: reqExtraFilter === 'oversize'
        });
        window.scrollTo(0, 0);
        if (isTvModeActive()) {
            setTimeout(() => ensureInitialTvFocus(), 60);
        }
    } catch (e) {
        console.error('Ошибка загрузки переданных CSV данных:', e);
    }
};

document.getElementById('backToAppBtn').addEventListener('click', closeEmbeddedVisualizer);

window.addEventListener('message', event => {
    const msg = event && event.data;
    if (!msg) return;
    if (msg.type === 'LOAD_CSV_DATA') {
        window.loadExternalCsvData(msg);
    } else if (msg.type === 'THEME_CHANGE' && (msg.theme === 'light' || msg.theme === 'dark')) {
        applyAppTheme(msg.theme);
    } else if (msg.type === 'HOLIDAY_CHANGE') {
        applyHolidayThemeVis(msg.effectiveHolidayTheme || msg.holidayTheme || 'none');
    } else if (msg.type === 'LOW_SPEC_CHANGE') {
        document.documentElement.classList.toggle('low-spec-mode', !!msg.lowSpecMode);
        if (typeof allItems !== 'undefined' && Array.isArray(allItems)) {
            allItems.forEach(it => { if (it) it.__cardSvgCache = ''; });
            if (typeof renderEntities === 'function') renderEntities();
        }
    }
});


