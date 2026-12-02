// ==================== ПОДДЕРЖКА ПУЛЬТА ANDROID TV (D-PAD) ====================
const TV_UA_REGEX = /Android.*TV|GoogleTV|BRAVIA|AFT[A-Z0-9]|MIBOX|SHIELD|SmartTV|CrKey|TV Safari|Web0S|Tizen/i;
let tvFocusEl = null;
let lastTvActionTs = 0;
let tvToastTimer = null;

function showTvToast(text) {
    const el = document.getElementById('tvToast');
    if (!el || !text) return;
    el.textContent = text;
    el.classList.add('show');
    if (tvToastTimer) clearTimeout(tvToastTimer);
    tvToastTimer = setTimeout(() => el.classList.remove('show'), 1800);
}

function isTvModeActive() {
    return document.body.classList.contains('tv-mode');
}

function enableTvMode() {
    if (!document.body.classList.contains('tv-mode')) {
        document.body.classList.add('tv-mode');
    }
}

function scrollElementIntoSafeView(el) {
    if (!el) return;
    const detailModal = document.getElementById('detailModal');
    const issueModal = document.getElementById('issueReportModal');
    if (issueModal && issueModal.classList.contains('open') && issueModal.contains(el)) {
        try { el.scrollIntoView({ behavior: 'smooth', block: 'nearest' }); } catch (e) {}
        return;
    }
    if (detailModal && detailModal.classList.contains('open') && detailModal.contains(el)) {
        try { el.scrollIntoView({ behavior: 'smooth', block: 'nearest' }); } catch (e) {}
        return;
    }
    try {
        const topbar = document.querySelector('.topbar');
        const topPad = (topbar ? topbar.getBoundingClientRect().height : 72) + 22;
        const rect = el.getBoundingClientRect();
        const vh = window.innerHeight || document.documentElement.clientHeight || 720;
        if (rect.top < topPad) {
            window.scrollBy({ top: rect.top - topPad, behavior: 'smooth' });
        } else if (rect.bottom > vh - 44) {
            window.scrollBy({ top: rect.bottom - (vh - 44), behavior: 'smooth' });
        }
    } catch (e) {
        try { el.scrollIntoView({ behavior: 'smooth', block: 'nearest' }); } catch (err) {}
    }
}

function setTvFocus(el, shouldScroll = true) {
    if (!el || !document.contains(el)) return;
    if (tvFocusEl && tvFocusEl !== el) {
        tvFocusEl.classList.remove('tv-focused');
    }
    tvFocusEl = el;
    el.classList.add('tv-focused');
    try {
        el.focus({ preventScroll: true });
    } catch (e) {
        try { el.focus(); } catch (err) {}
    }
    if (shouldScroll) {
        scrollElementIntoSafeView(el);
    }
}

function isElementFocusableVisible(el) {
    if (!el || el.disabled) return false;
    if (el.getAttribute('aria-hidden') === 'true') return false;
    const style = window.getComputedStyle(el);
    if (!style || style.display === 'none' || style.visibility === 'hidden' || style.opacity === '0') {
        return false;
    }
    const rect = el.getBoundingClientRect();
    return rect.width > 2 && rect.height > 2;
}

function ensureInitialTvFocus() {
    const candidates = getActiveTvFocusables();
    if (!candidates.length) return;
    const firstCard = document.querySelector('.frames-grid .frame-card[tabindex="0"]');
    if (firstCard && candidates.includes(firstCard)) {
        setTvFocus(firstCard, false);
        return;
    }
    const activeSeg = document.querySelector('#entityModeGroup .seg-btn.active');
    if (activeSeg && candidates.includes(activeSeg)) {
        setTvFocus(activeSeg, false);
        return;
    }
    setTvFocus(candidates[0], false);
}

function getActiveTvFocusables() {
    const bcModal = document.getElementById('barcodeZoomModal');
    if (bcModal && bcModal.classList.contains('open')) {
        return Array.from(bcModal.querySelectorAll('button, [tabindex="0"]')).filter(isElementFocusableVisible);
    }
    const issueModal = document.getElementById('issueReportModal');
    if (issueModal && issueModal.classList.contains('open')) {
        return Array.from(issueModal.querySelectorAll(
            '#closeIssueModalBtn, #issueDescriptionInput, #submitIssueBtn'
        )).filter(isElementFocusableVisible);
    }
    const detailModal = document.getElementById('detailModal');
    if (detailModal && detailModal.classList.contains('open')) {
        return Array.from(detailModal.querySelectorAll('#closeModalBtn, #reportIssueBtn, #modalPreviewStage, #modalScrollHintBtn, .barcode-card[tabindex="0"]'))
            .filter(isElementFocusableVisible);
    }
    const selector = [
        '.topbar button',
        '.server-panel.open input',
        '.server-panel.open button',
        '.server-panel.open .server-item[tabindex="0"]',
        '.dropzone[tabindex="0"]',
        '.toolbar.visible .seg-btn',
        '.toolbar.visible input',
        '.toolbar.visible select',
        '.frames-grid .frame-card[tabindex="0"]'
    ].join(', ');
    return Array.from(document.querySelectorAll(selector)).filter(isElementFocusableVisible);
}

function findBestSpatialCandidate(currentEl, dir, candidates) {
    if (!candidates || candidates.length === 0) return null;
    if (!currentEl || !candidates.includes(currentEl)) {
        return candidates[0];
    }

    const curRect = currentEl.getBoundingClientRect();
    const cx = curRect.left + curRect.width / 2;
    const cy = curRect.top + curRect.height / 2;

    let best = null;
    let bestScore = Infinity;

    for (const cand of candidates) {
        if (cand === currentEl) continue;
        const r = cand.getBoundingClientRect();
        const tx = r.left + r.width / 2;
        const ty = r.top + r.height / 2;
        const dx = tx - cx;
        const dy = ty - cy;

        let primary = 0;
        let secondary = 0;
        let overlapBonus = 0;

        if (dir === 'right') {
            if (dx <= 6) continue;
            primary = Math.max(0, r.left - curRect.right);
            if (primary === 0) primary = dx * 0.6;
            secondary = Math.abs(dy);
            const overlapY = Math.min(curRect.bottom, r.bottom) - Math.max(curRect.top, r.top);
            if (overlapY > 4) overlapBonus = -Math.min(200, overlapY * 1.5);
        } else if (dir === 'left') {
            if (dx >= -6) continue;
            primary = Math.max(0, curRect.left - r.right);
            if (primary === 0) primary = (-dx) * 0.6;
            secondary = Math.abs(dy);
            const overlapY = Math.min(curRect.bottom, r.bottom) - Math.max(curRect.top, r.top);
            if (overlapY > 4) overlapBonus = -Math.min(200, overlapY * 1.5);
        } else if (dir === 'down') {
            if (dy <= 6) continue;
            primary = Math.max(0, r.top - curRect.bottom);
            if (primary === 0) primary = dy * 0.6;
            secondary = Math.abs(dx);
            const overlapX = Math.min(curRect.right, r.right) - Math.max(curRect.left, r.left);
            if (overlapX > 4) overlapBonus = -Math.min(200, overlapX * 1.5);
        } else if (dir === 'up') {
            if (dy >= -6) continue;
            primary = Math.max(0, curRect.top - r.bottom);
            if (primary === 0) primary = (-dy) * 0.6;
            secondary = Math.abs(dx);
            const overlapX = Math.min(curRect.right, r.right) - Math.max(curRect.left, r.left);
            if (overlapX > 4) overlapBonus = -Math.min(200, overlapX * 1.5);
        }

        const score = primary + secondary * 2.2 + overlapBonus;
        if (score < bestScore) {
            bestScore = score;
            best = cand;
        }
    }

    // Запасной переход: если вниз/вверх строго по оси не нашлось (например, последняя строка карточек короче),
    // ищем ближайший элемент в следующем/предыдущем ряду
    if (!best && (dir === 'down' || dir === 'up')) {
        const ordered = candidates.slice().sort((a, b) => {
            const ra = a.getBoundingClientRect();
            const rb = b.getBoundingClientRect();
            return (ra.top - rb.top) || (ra.left - rb.left);
        });
        const idx = ordered.indexOf(currentEl);
        if (dir === 'down' && idx >= 0 && idx < ordered.length - 1) return ordered[idx + 1];
        if (dir === 'up' && idx > 0) return ordered[idx - 1];
    }
    return best;
}

function cycleDrawingModeFromRemote(step) {
    const btns = Array.from(document.querySelectorAll('#entityModeGroup .seg-btn')).filter(isElementFocusableVisible);
    if (!btns.length) return;
    const curIdx = Math.max(0, btns.findIndex(b => b.classList.contains('active')));
    const nextIdx = (curIdx + step + btns.length) % btns.length;
    const targetBtn = btns[nextIdx];
    if (targetBtn) {
        targetBtn.click();
        showTvToast('Режим: ' + targetBtn.textContent.trim());
        setTimeout(() => ensureInitialTvFocus(), 40);
    }
}

function handleTvModalDpad(dir) {
    const modalBody = document.getElementById('modalBody');
    const reportBtn = document.getElementById('reportIssueBtn');
    const closeBtn = document.getElementById('closeModalBtn');
    const previewStage = document.getElementById('modalPreviewStage');
    const barcodeCards = modalBody ? Array.from(modalBody.querySelectorAll('.barcode-card[tabindex="0"]')).filter(isElementFocusableVisible) : [];
    const detailModal = document.getElementById('detailModal');
    const cur = (document.activeElement && detailModal && detailModal.contains(document.activeElement))
        ? document.activeElement
        : tvFocusEl;

    if (!modalBody) return;

    const isHeaderBtn = (cur === closeBtn || cur === reportBtn);
    const isBarcodeFocused = !!(cur && cur.classList && cur.classList.contains('barcode-card'));
    const maxScroll = Math.max(0, modalBody.scrollHeight - modalBody.clientHeight);
    const scrollStep = Math.max(180, Math.round(modalBody.clientHeight * 0.44));

    if (dir === 'down') {
        if (isHeaderBtn) {
            if (previewStage) {
                setTvFocus(previewStage, false);
                modalBody.scrollTo({ top: 0, behavior: 'smooth' });
            }
            return;
        }
        if (isBarcodeFocused) {
            const nextBc = findBestSpatialCandidate(cur, 'down', barcodeCards);
            if (nextBc) {
                setTvFocus(nextBc, true);
            } else if (modalBody.scrollTop < maxScroll - 4) {
                modalBody.scrollBy({ top: scrollStep, behavior: 'smooth' });
            }
            return;
        }
        if (modalBody.scrollTop < maxScroll - 12) {
            const nextTop = Math.min(maxScroll, modalBody.scrollTop + scrollStep);
            modalBody.scrollTo({ top: nextTop, behavior: 'smooth' });
            if (barcodeCards.length > 0 && nextTop >= maxScroll - 48) {
                setTimeout(() => setTvFocus(barcodeCards[0], true), 180);
            }
            return;
        }
        if (barcodeCards.length > 0) {
            setTvFocus(barcodeCards[0], true);
        }
        return;
    }

    if (dir === 'up') {
        if (isBarcodeFocused) {
            const prevBc = findBestSpatialCandidate(cur, 'up', barcodeCards);
            if (prevBc) {
                setTvFocus(prevBc, true);
            } else {
                if (previewStage) setTvFocus(previewStage, false);
                modalBody.scrollBy({ top: -scrollStep, behavior: 'smooth' });
            }
            return;
        }
        if (modalBody.scrollTop > 12) {
            modalBody.scrollTo({ top: Math.max(0, modalBody.scrollTop - scrollStep), behavior: 'smooth' });
            return;
        }
        if (!isHeaderBtn) {
            setTvFocus(reportBtn || closeBtn, false);
        }
        return;
    }

    if (dir === 'left' || dir === 'right') {
        if (isHeaderBtn) {
            if (dir === 'right' && cur === reportBtn && closeBtn) setTvFocus(closeBtn, false);
            else if (dir === 'left' && cur === closeBtn && reportBtn) setTvFocus(reportBtn, false);
            return;
        }
        if (isBarcodeFocused && barcodeCards.length > 1) {
            const nextBc = findBestSpatialCandidate(cur, dir, barcodeCards);
            if (nextBc) setTvFocus(nextBc, true);
        } else if (dir === 'right' && closeBtn && modalBody.scrollTop <= 12) {
            setTvFocus(reportBtn || closeBtn, false);
        } else if (dir === 'left' && previewStage) {
            setTvFocus(previewStage, false);
        }
    }
}

function handleTvBackKey() {
    const bcModal = document.getElementById('barcodeZoomModal');
    if (bcModal && bcModal.classList.contains('open')) {
        closeVisBarcodeZoom();
        return true;
    }
    const issueModal = document.getElementById('issueReportModal');
    if (issueModal && issueModal.classList.contains('open')) {
        closeIssueReportModal();
        return true;
    }
    const detailModal = document.getElementById('detailModal');
    if (detailModal && detailModal.classList.contains('open')) {
        closeItemModal();
        return true;
    }
    const srvPanel = document.getElementById('serverPanel');
    if (srvPanel && srvPanel.classList.contains('open')) {
        srvPanel.classList.remove('open');
        const toggleBtn = document.getElementById('toggleServerBtn');
        if (toggleBtn && isElementFocusableVisible(toggleBtn)) setTvFocus(toggleBtn, false);
        return true;
    }
    if (isEmbeddedLaunch) {
        closeEmbeddedVisualizer();
        return true;
    }
    return false;
}

// Вызывается из MainActivity.onBackPressed() перед закрытием всего визуализатора
window.closeTopModalIfOpen = function() {
    const bcModal = document.getElementById('barcodeZoomModal');
    if (bcModal && bcModal.classList.contains('open')) {
        closeVisBarcodeZoom();
        return true;
    }
    const issueModal = document.getElementById('issueReportModal');
    if (issueModal && issueModal.classList.contains('open')) {
        closeIssueReportModal();
        return true;
    }
    const detailModal = document.getElementById('detailModal');
    if (detailModal && detailModal.classList.contains('open')) {
        closeItemModal();
        return true;
    }
    const srvPanel = document.getElementById('serverPanel');
    if (srvPanel && srvPanel.classList.contains('open')) {
        srvPanel.classList.remove('open');
        return true;
    }
    return false;
};

function processTvRemoteAction(action) {
    enableTvMode();
    const act = String(action || '').toLowerCase();

    if (act === 'back') {
        return handleTvBackKey();
    }
    if (act === 'prev_line') {
        if (!document.querySelector('.modal-backdrop.open, .issue-modal-backdrop.open, .bc-zoom-backdrop.open')) {
            cycleDrawingModeFromRemote(-1);
        }
        return true;
    }
    if (act === 'next_line') {
        if (!document.querySelector('.modal-backdrop.open, .issue-modal-backdrop.open, .bc-zoom-backdrop.open')) {
            cycleDrawingModeFromRemote(1);
        }
        return true;
    }
    if (act === 'menu') {
        const detailModal = document.getElementById('detailModal');
        if (detailModal && detailModal.classList.contains('open')) {
            openIssueReportModal(document.getElementById('reportIssueBtn'));
            return true;
        }
        const firstSeg = document.querySelector('#entityModeGroup .seg-btn.active') || document.querySelector('#entityModeGroup .seg-btn');
        if (firstSeg && isElementFocusableVisible(firstSeg)) {
            setTvFocus(firstSeg, true);
            return true;
        }
        return false;
    }

    if (act === 'up' || act === 'down' || act === 'left' || act === 'right') {
        const bcModal = document.getElementById('barcodeZoomModal');
        if (bcModal && bcModal.classList.contains('open')) {
            const closeBtn = document.getElementById('closeVisBcZoomBtn');
            if (closeBtn) setTvFocus(closeBtn, false);
            return true;
        }

        const issueModal = document.getElementById('issueReportModal');
        if (issueModal && issueModal.classList.contains('open')) {
            const candidates = getActiveTvFocusables();
            if (!candidates.length) return true;
            const active = document.activeElement;
            const cur = (active && candidates.includes(active))
                ? active
                : (tvFocusEl && candidates.includes(tvFocusEl) ? tvFocusEl : null);
            if (!cur) {
                setTvFocus(candidates[0], true);
                return true;
            }
            const next = findBestSpatialCandidate(cur, act, candidates);
            if (next) setTvFocus(next, true);
            return true;
        }

        const detailModal = document.getElementById('detailModal');
        if (detailModal && detailModal.classList.contains('open')) {
            handleTvModalDpad(act);
            return true;
        }

        const candidates = getActiveTvFocusables();
        if (!candidates.length) return true;
        const active = document.activeElement;
        const cur = (active && candidates.includes(active))
            ? active
            : (tvFocusEl && candidates.includes(tvFocusEl) ? tvFocusEl : null);

        if (!cur) {
            ensureInitialTvFocus();
            return true;
        }

        const next = findBestSpatialCandidate(cur, act, candidates);
        if (next) {
            setTvFocus(next, true);
        }
        return true;
    }

    if (act === 'ok') {
        const bcModal = document.getElementById('barcodeZoomModal');
        if (bcModal && bcModal.classList.contains('open')) {
            closeVisBarcodeZoom();
            return true;
        }

        const candidates = getActiveTvFocusables();
        const active = (document.activeElement && candidates.includes(document.activeElement))
            ? document.activeElement
            : (tvFocusEl && candidates.includes(tvFocusEl) ? tvFocusEl : null);

        if (!active) {
            ensureInitialTvFocus();
            return true;
        }

        // На Android TV нативный <select> часто перехватывает и теряет фокус — переключаем циклически по OK
        if (active.tagName === 'SELECT') {
            const len = active.options ? active.options.length : 0;
            if (len > 0) {
                active.selectedIndex = (active.selectedIndex + 1) % len;
                active.dispatchEvent(new Event('change', { bubbles: true }));
                const opt = active.options[active.selectedIndex];
                if (opt) showTvToast('Выбрано: ' + opt.textContent.trim());
                setTvFocus(active, false);
            }
            return true;
        }

        if (active.id === 'modalPreviewStage') {
            const detailsEl = document.getElementById('modalDetailsStart');
            if (detailsEl) detailsEl.scrollIntoView({ behavior: 'smooth', block: 'start' });
            return true;
        }

        if (active.tagName === 'INPUT' || active.tagName === 'TEXTAREA') {
            try { active.focus(); } catch (e) {}
            return true;
        }

        // Кнопки, карточки изделий, штрихкоды, чипсы пресетов, seg-btn
        active.click();
        if (active.classList.contains('seg-btn')) {
            showTvToast('Режим: ' + active.textContent.trim());
            setTvFocus(active, false);
        }
        return true;
    }
    return false;
}

// Мост для прямых вызовов из MainActivity.dispatchKeyEvent
window.__onTvRemoteKey = function(action) {
    lastTvActionTs = Date.now();
    return processTvRemoteAction(action);
};

function initAndroidTvRemoteSupport() {
    if (TV_UA_REGEX.test(navigator.userAgent || '')) {
        enableTvMode();
    }

    document.addEventListener('pointerdown', () => {
        if (tvFocusEl) {
            tvFocusEl.classList.remove('tv-focused');
        }
    }, { passive: true });

    document.addEventListener('keydown', e => {
        // Защита от двойного срабатывания, если событие уже обработано через __onTvRemoteKey
        if (Date.now() - lastTvActionTs < 45) return;

        const key = e.key || '';
        const kc = e.keyCode || e.which || 0;

        let dir = null;
        if (key === 'ArrowUp' || key === 'DPadUp' || kc === 19 || kc === 38) dir = 'up';
        else if (key === 'ArrowDown' || key === 'DPadDown' || kc === 20 || kc === 40) dir = 'down';
        else if (key === 'ArrowLeft' || key === 'DPadLeft' || kc === 21 || kc === 37) dir = 'left';
        else if (key === 'ArrowRight' || key === 'DPadRight' || kc === 22 || kc === 39) dir = 'right';

        const isOk = (key === 'Enter' || key === 'DPadCenter' || key === 'Select' || kc === 23 || kc === 66 || kc === 13);
        const isBack = (key === 'Escape' || key === 'GoBack' || key === 'BrowserBack' || kc === 4 || kc === 27 || kc === 461 || kc === 10009);
        const isPageUp = (key === 'PageUp' || key === 'ChannelUp' || kc === 33 || kc === 166);
        const isPageDown = (key === 'PageDown' || key === 'ChannelDown' || kc === 34 || kc === 167);

        const active = document.activeElement;
        const isTextInput = !!(active && (
            (active.tagName === 'INPUT' && (active.type === 'text' || active.type === 'search' || !active.type)) ||
            active.tagName === 'TEXTAREA'
        ));
        const isBackspaceBack = (key === 'Backspace' || kc === 8) && !isTextInput;

        if (isBack || isBackspaceBack) {
            if (handleTvBackKey()) {
                e.preventDefault();
                e.stopPropagation();
            }
            return;
        }

        if (isPageUp || isPageDown) {
            if (processTvRemoteAction(isPageUp ? 'prev_line' : 'next_line')) {
                e.preventDefault();
                e.stopPropagation();
            }
            return;
        }

        if (dir) {
            if (isTextInput && (dir === 'left' || dir === 'right')) {
                const valLen = (active.value || '').length;
                const selStart = active.selectionStart ?? 0;
                const selEnd = active.selectionEnd ?? 0;
                if (dir === 'left' && selStart > 0) return;
                if (dir === 'right' && selEnd < valLen) return;
            }
            if (active && active.tagName === 'TEXTAREA' && (dir === 'up' || dir === 'down')) {
                const selStart = active.selectionStart ?? 0;
                const val = active.value || '';
                if (dir === 'up' && val.slice(0, selStart).includes('\n')) return;
                if (dir === 'down' && val.slice(selStart).includes('\n')) return;
            }
            e.preventDefault();
            e.stopPropagation();
            processTvRemoteAction(dir);
            return;
        }

        if (isOk) {
            if (isTextInput) return;
            if (isTvModeActive() || (active && (
                active.classList.contains('frame-card') ||
                active.classList.contains('server-item') ||
                active.classList.contains('barcode-card') ||
                active.id === 'dropzone' ||
                active.id === 'modalPreviewStage'
            ))) {
                e.preventDefault();
                e.stopPropagation();
                processTvRemoteAction('ok');
            }
        }
    }, true);
}

// Автоинициализация: подгружаем тему основного окна -> AndroidVisualizer -> iframe embedded -> URL ?file= -> обычный режим
window.addEventListener('DOMContentLoaded', async () => {
    syncThemeFromMainApp();
    syncHolidayFromMainApp();
    requestAnimationFrame(() => requestAnimationFrame(() => {
        document.documentElement.classList.remove('no-theme-anim');
    }));
    restoreUiPrefs();
    initAndroidTvRemoteSupport();
    document.getElementById('serverUrlInput').value = getDefaultServerUrl();

    if (window.AndroidVisualizer && typeof window.AndroidVisualizer.getPayload === 'function') {
        try {
            const rawPayload = window.AndroidVisualizer.getPayload();
            if (rawPayload) {
                window.loadExternalCsvData(rawPayload);
                return;
            }
        } catch (e) {
            console.error('Ошибка чтения payload из AndroidVisualizer:', e);
        }
    }

    const params = new URLSearchParams(window.location.search || '');
    const isEmb = params.get('embedded') === '1';
    const fileParam = params.get('file');
    const orderParam = params.get('order') || '';

    if (isEmb && window.parent && window.parent !== window) {
        setEmbeddedModeUI('Чертежи из раскроя');
        window.parent.postMessage({ type: 'VISUALIZER_READY' }, '*');
        return;
    }

    if (fileParam) {
        setEmbeddedModeUI('Чертежи из раскроя');
        serverBaseUrl = getDefaultServerUrl();
        try {
            const resp = await fetch(`${serverBaseUrl}/api/read-file?path=${encodeURIComponent(fileParam)}`);
            const data = await resp.json();
            if (data && data.content) {
                window.loadExternalCsvData({
                    files: [{ name: data.file_name || fileParam, path: fileParam, content: data.content }],
                    folderPath: fileParam,
                    initialQuery: orderParam,
                    title: data.file_name || 'Чертежи из раскроя',
                    embedded: true
                });
                return;
            }
        } catch (e) {
            console.error('Ошибка автозагрузки файла по URL:', e);
        }
    }

    fetchStandaloneHolidayConfig();
    checkServerAndLoad(false);
});
