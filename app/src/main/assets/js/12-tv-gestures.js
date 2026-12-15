// ==================== ЖЕСТЫ: PULL-TO-REFRESH И СВАЙП МЕЖДУ ЛИНИЯМИ ====================
function isAnyModalOpen() {
    const authOv = document.getElementById('employeeAuthOverlay');
    if (authOv && authOv.classList.contains('active')) return true;
    const bcZoom = document.getElementById('barcodeZoomModal');
    if (bcZoom && bcZoom.classList.contains('open')) return true;
    const ids = [
        'fileManager',
        'filesModal',
        'settingsModal',
        'globalSearchModal',
        'barcodeGenModal',
        'feedbackModal',
        'onboardingModal',
        'devPinModal',
        'notificationsModal',
        'browserVisualizerOverlay'
    ];
    return ids.some(id => {
        const el = document.getElementById(id);
        return el && el.style.display === 'block';
    });
}

function setupTouchGestures() {
    const headerLogoRays = document.querySelector('#headerBrandLogo .brand-rays');
    const swipeStage = document.getElementById('lineSwipeStage');

    let startX = 0;
    let startY = 0;
    let startTime = 0;
    let startedAtTop = false;
    let startedInChart = false;
    let gestureMode = null; // 'ptr' | 'swipe' | 'ignore' | null
    let currentPull = 0;
    let isPtrRefreshing = false;

    const PTR_THRESHOLD = 64;
    const PTR_MAX = 110;
    const SWIPE_THRESHOLD = 60;

    function resetSwipeStagePosition(withSpring) {
        if (!swipeStage || isSwipeAnimating) return;
        swipeStage.style.pointerEvents = '';
        if (withSpring) {
            swipeStage.classList.remove('slide-out');
            swipeStage.classList.add('animating');
            swipeStage.style.transform = 'translate3d(0, 0, 0)';
            swipeStage.style.opacity = '1';
            setTimeout(() => {
                if (!isSwipeAnimating) swipeStage.classList.remove('animating');
            }, 260);
        } else {
            swipeStage.classList.remove('animating', 'slide-out');
            swipeStage.style.transform = 'translate3d(0, 0, 0)';
            swipeStage.style.opacity = '1';
        }
    }

    document.addEventListener('touchstart', function(e) {
        if (e.touches.length !== 1) return;
        if (isAnyModalOpen() || isSwipeAnimating || livingBrand.isDragging ||
            (e.target && e.target.closest && e.target.closest('#headerBrandLogo'))) {
            gestureMode = null;
            return;
        }
        const t = e.touches[0];
        startX = t.clientX;
        startY = t.clientY;
        startTime = Date.now();
        const scrollTop = window.pageYOffset || document.documentElement.scrollTop || document.body.scrollTop || 0;
        startedAtTop = scrollTop <= 2;

        const chartWrap = e.target && e.target.closest ? e.target.closest('.chart-scroll-wrapper') : null;
        startedInChart = !!(chartWrap && chartWrap.scrollWidth > chartWrap.clientWidth + 4);

        gestureMode = null;
        currentPull = 0;
    }, { passive: true });

    document.addEventListener('touchmove', function(e) {
        if (e.touches.length !== 1 || isAnyModalOpen() || isPtrRefreshing || isSwipeAnimating || livingBrand.isDragging) return;
        const t = e.touches[0];
        const dx = t.clientX - startX;
        const dy = t.clientY - startY;

        if (gestureMode === null) {
            if (Math.abs(dx) < 10 && Math.abs(dy) < 10) return;
            if (startedAtTop && dy > 10 && Math.abs(dy) > Math.abs(dx) * 1.3 && !isScanning) {
                gestureMode = 'ptr';
            } else if (!startedInChart && Math.abs(dx) > Math.abs(dy) * 1.45) {
                gestureMode = 'swipe';
                if (swipeStage) {
                    swipeStage.classList.remove('animating', 'slide-out');
                    swipeStage.style.pointerEvents = 'none';
                }
            } else {
                gestureMode = 'ignore';
            }
        }

        if (gestureMode === 'ptr') {
            if (dy <= 0) {
                currentPull = 0;
                livingBrand.ptrRayOffset = 0;
                return;
            }
            currentPull = Math.min(PTR_MAX, dy * 0.45);
            livingBrand.ptrRayOffset = Math.round(currentPull * 2.8);
        } else if (gestureMode === 'swipe' && swipeStage) {
            const configured = getConfiguredIndexes();
            if (configured.length <= 1) {
                const damped = dx * 0.22;
                swipeStage.style.transform = 'translate3d(' + damped.toFixed(1) + 'px, 0, 0)';
            } else {
                const maxDrag = window.innerWidth * 0.65;
                const dragX = Math.max(-maxDrag, Math.min(maxDrag, dx * 0.85));
                const fade = Math.max(0.45, 1 - Math.abs(dragX) / (window.innerWidth * 1.15));
                swipeStage.style.transform = 'translate3d(' + dragX.toFixed(1) + 'px, 0, 0)';
                swipeStage.style.opacity = fade.toFixed(2);

                const step = dx < 0 ? 1 : -1;
                const preview = getTargetFolderByOffset(step);
                if (preview.nextIdx >= 0) {
                    const ready = Math.abs(dx) >= SWIPE_THRESHOLD;
                    const label = lineLabel(preview.nextIdx) + ' (' + preview.posNum + '/' + configured.length + ')';
                    if (dx < 0) {
                        showSwipeToast(ready ? ('Отпустите → ' + label) : (label + ' ▶'), 0);
                    } else {
                        showSwipeToast(ready ? ('← ' + label + ' — отпустите') : ('◀ ' + label), 0);
                    }
                }
            }
        }
    }, { passive: true });

    async function finishTouchGesture(e) {
        if (gestureMode === 'ptr') {
            livingBrand.ptrRayOffset = 0;
            if (currentPull >= PTR_THRESHOLD && !isPtrRefreshing && !isScanning) {
                isPtrRefreshing = true;
                setHeaderBrandLoading(true);
                try {
                    await refreshAllFolders();
                    refreshCountdown = refreshInterval;
                } finally {
                    isPtrRefreshing = false;
                    setHeaderBrandLoading(false);
                }
            }
        } else if (gestureMode === 'swipe' && !isAnyModalOpen() && !startedInChart) {
            const touch = (e.changedTouches && e.changedTouches[0]) ? e.changedTouches[0] : null;
            let switched = false;
            if (touch) {
                const dx = touch.clientX - startX;
                const dy = touch.clientY - startY;
                const dt = Date.now() - startTime;
                const isFastFlick = dt < 320 && Math.abs(dx) >= 38 && Math.abs(dx) > Math.abs(dy) * 1.4;
                const isFarDrag = dt < 1200 && Math.abs(dx) >= SWIPE_THRESHOLD && Math.abs(dx) > Math.abs(dy) * 1.4;

                if (isFastFlick || isFarDrag) {
                    const step = dx < 0 ? 1 : -1;
                    const configured = getConfiguredIndexes();
                    if (configured.length > 1) {
                        switched = true;
                        animateLineSwitch(step, true);
                    } else {
                        resetSwipeStagePosition(true);
                        switchToFolderByOffset(step, true);
                        switched = true;
                    }
                }
            }
            if (!switched) {
                resetSwipeStagePosition(true);
                hideSwipeToast();
            }
        }
        gestureMode = null;
        currentPull = 0;
    }

    document.addEventListener('touchend', finishTouchGesture, { passive: true });
    document.addEventListener('touchcancel', function() {
        if (gestureMode === 'swipe') {
            resetSwipeStagePosition(true);
            hideSwipeToast();
        }
        if (gestureMode === 'ptr') {
            livingBrand.ptrRayOffset = 0;
        }
        gestureMode = null;
        currentPull = 0;
    }, { passive: true });
}


// ==================== ANDROID TV: НАВИГАЦИЯ ПУЛЬТОМ (D-PAD) ====================
const TV_FOCUS_IDLE_MS = 3000;
const tvNav = {
    currentEl: null,
    lastScopeId: 'main',
    savedFocusByScope: new Map(),
    syncTimer: null,
    hintTimer: null,
    focusHideTimer: null
};

function tvShowFocusRingTemporarily() {
    if (!isTvMode()) return;
    if (document.documentElement.classList.contains('tv-focus-idle')) {
        document.documentElement.classList.remove('tv-focus-idle');
    }
    clearTimeout(tvNav.focusHideTimer);
    tvNav.focusHideTimer = setTimeout(() => {
        document.documentElement.classList.add('tv-focus-idle');
    }, TV_FOCUS_IDLE_MS);
}

function showTvRemoteHintTemporarily() {
    if (!isTvMode()) return;
    tvShowFocusRingTemporarily();
    const hint = document.getElementById('tvRemoteHint');
    if (!hint) return;
    if (!hint.classList.contains('is-visible')) {
        hint.classList.add('is-visible');
    }
    clearTimeout(tvNav.hintTimer);
    tvNav.hintTimer = setTimeout(() => {
        hint.classList.remove('is-visible');
    }, TV_FOCUS_IDLE_MS);
}

function tvGetActiveScope() {
    const authOv = document.getElementById('employeeAuthOverlay');
    if (authOv && authOv.classList.contains('active')) {
        return { id: 'employeeAuthOverlay', root: authOv, scrollBox: authOv };
    }
    const bcZoom = document.getElementById('barcodeZoomModal');
    if (bcZoom && bcZoom.classList.contains('open')) return { id: 'barcodeZoomModal', root: bcZoom, scrollBox: null };

    const orderedModals = [
        { id: 'onboardingModal', scrollSel: '.modal-body' },
        { id: 'devPinModal', scrollSel: '.modal-body' },
        { id: 'notificationsModal', scrollSel: '.modal-body' },
        { id: 'feedbackModal', scrollSel: '.modal-body' },
        { id: 'fileManager', scrollSel: '.file-manager-body' },
        { id: 'filesModal', scrollSel: '.modal-body' },
        { id: 'globalSearchModal', scrollSel: '.modal-body' },
        { id: 'barcodeGenModal', scrollSel: '.modal-body' },
        { id: 'settingsModal', scrollSel: '.settings-body' }
    ];
    for (const m of orderedModals) {
        const el = document.getElementById(m.id);
        if (el && el.style.display === 'block') {
            return { id: m.id, root: el, scrollBox: el.querySelector(m.scrollSel) };
        }
    }
    return { id: 'main', root: document.getElementById('mainContainer') || document.body, scrollBox: null };
}

function tvIsElementVisibleAndEnabled(el) {
    if (!el || !el.isConnected || el.disabled) return false;
    if (el.style && (el.style.visibility === 'hidden' || el.style.display === 'none')) return false;
    if (el.offsetWidth <= 2 || el.offsetHeight <= 2) return false;
    if (el.closest && el.closest('.disabled-group')) return false;
    return true;
}

function tvGetFocusableElements(scope) {
    if (!scope || !scope.root) return [];
    let selector = '';
    if (scope.id === 'main') {
        selector = '#mainHeader .header-actions button, #mainHeader .header-actions-right button, #headerBrandLogo, #chartContainer:not(.hidden) .chart-control-btn, #blocksGrid .date-block[data-folder]';
    } else if (scope.id === 'settingsModal') {
        selector = '.settings-topbar button, .settings-body .checkbox-group, .settings-body button, .settings-body input[type="text"], .settings-body input[type="number"], .settings-body input[type="password"], #appVersionText';
    } else if (scope.id === 'fileManager') {
        selector = '#closeFileManagerBtn, #selectCurrentFolderBtn, #fileManagerContent .folder-item[data-path]';
    } else if (scope.id === 'filesModal') {
        selector = '#closeFilesModalBtn, #orderSearchInput, #openOrderInVisualizerBtn, #filesList .file-item[data-file-idx]';
    } else if (scope.id === 'globalSearchModal') {
        selector = '#closeGlobalSearchBtn, #globalOrderSearchInput, #openGlobalAllBtn, #globalOrderSearchResults .file-item[data-global-idx]';
    } else if (scope.id === 'barcodeGenModal') {
        selector = '#closeBarcodeGenBtn, #bcGenTypeGroup .bc-pill-btn, #bcGenSubGroup .bc-pill-btn, #bcGenOrderInput, #bcGenItemGroup .bc-pill-btn, #bcGenItemInput, #bcGenPreviewBox';
    } else if (scope.id === 'onboardingModal') {
        selector = '#skipOnboardingTopBtn, #onboardingPrevBtn, #onboardingNextBtn';
    } else if (scope.id === 'devPinModal') {
        selector = '#closeDevPinModalBtn, #devPinInput, #cancelDevPinBtn, #confirmDevPinBtn';
    } else if (scope.id === 'notificationsModal') {
        selector = '#clearNotificationsBtn, #closeNotificationsModalBtn';
    } else if (scope.id === 'feedbackModal') {
        selector = '#closeFeedbackModalBtn, #feedbackTypeGroup .bc-pill-btn, #feedbackAuthorInput, #feedbackMessageInput, #cancelFeedbackBtn, #sendFeedbackBtn';
    } else if (scope.id === 'employeeAuthOverlay') {
        selector = '#empAuthForm input, #empAuthSubmitBtn, #empAuthActions button';
    } else if (scope.id === 'barcodeZoomModal') {
        selector = '#closeBcZoomBtn';
    }
    const raw = Array.from(scope.root.querySelectorAll(selector));
    return raw.filter(el => tvIsElementVisibleAndEnabled(el));
}

function tvScrollElementIntoView(el, scope) {
    if (!el) return;
    if (scope && scope.scrollBox && scope.scrollBox.contains(el)) {
        const box = scope.scrollBox;
        const boxRect = box.getBoundingClientRect();
        const elRect = el.getBoundingClientRect();
        const pad = 28;
        if (elRect.top < boxRect.top + pad) {
            box.scrollTop -= (boxRect.top + pad - elRect.top);
        } else if (elRect.bottom > boxRect.bottom - pad) {
            box.scrollTop += (elRect.bottom - (boxRect.bottom - pad));
        }
        return;
    }
    const r = el.getBoundingClientRect();
    const vh = window.innerHeight || 800;
    const pad = 36;
    const curY = window.pageYOffset || document.documentElement.scrollTop || 0;
    if (r.top < pad) {
        window.scrollTo(0, Math.max(0, Math.round(curY + r.top - pad)));
    } else if (r.bottom > vh - pad) {
        window.scrollTo(0, Math.max(0, Math.round(curY + r.bottom - vh + pad)));
    }
}

function tvSetFocus(el, shouldScroll = true) {
    if (tvNav.currentEl && tvNav.currentEl !== el) {
        tvNav.currentEl.classList.remove('tv-focus');
    }
    tvNav.currentEl = el || null;
    if (el) {
        el.classList.add('tv-focus');
        const scope = tvGetActiveScope();
        tvNav.savedFocusByScope.set(scope.id, el);
        if (shouldScroll) {
            tvScrollElementIntoView(el, scope);
        }
    }
}

function tvPickDefaultElement(scope, items) {
    if (!items || items.length === 0) return null;
    if (scope.id === 'main') {
        const blocks = items.filter(el => el.classList.contains('date-block'));
        if (blocks.length > 0) {
            // Выбираем ближайшую видимую карточку (или последнюю актуальную)
            const vh = window.innerHeight || 800;
            const visible = blocks.filter(b => {
                const r = b.getBoundingClientRect();
                return r.bottom > 40 && r.top < vh - 20;
            });
            if (visible.length > 0) return visible[visible.length - 1];
            return blocks[blocks.length - 1];
        }
        const setBtn = document.getElementById('settingsBtn');
        if (setBtn && items.includes(setBtn)) return setBtn;
    } else if (scope.id === 'settingsModal') {
        const saveBtn = document.getElementById('saveSettingsBtn');
        if (saveBtn && items.includes(saveBtn)) return saveBtn;
    }
    return items[0];
}

function tvEnsureValidFocus(shouldScroll = false) {
    if (!isTvMode()) return;
    if (document.documentElement.classList.contains('tv-broadcast-active')) return;
    const scope = tvGetActiveScope();
    const items = tvGetFocusableElements(scope);
    if (items.length === 0) {
        tvSetFocus(null, false);
        return;
    }
    if (scope.id !== tvNav.lastScopeId) {
        tvNav.lastScopeId = scope.id;
        const saved = tvNav.savedFocusByScope.get(scope.id);
        if (saved && items.includes(saved)) {
            tvSetFocus(saved, shouldScroll);
            return;
        }
        tvSetFocus(tvPickDefaultElement(scope, items), shouldScroll);
        return;
    }
    if (!tvNav.currentEl || !items.includes(tvNav.currentEl)) {
        tvSetFocus(tvPickDefaultElement(scope, items), shouldScroll);
    }
}

function tvSyncFocusAfterUiChange() {
    if (!isTvMode()) return;
    clearTimeout(tvNav.syncTimer);
    tvNav.syncTimer = setTimeout(() => {
        tvEnsureValidFocus(false);
    }, 90);
}

function tvFindNextSpatial(current, items, dir) {
    if (!current || items.length <= 1) return items[0] || null;
    const rects = items.map(el => el.getBoundingClientRect());
    const curIdx = items.indexOf(current);
    const cur = curIdx >= 0 ? rects[curIdx] : current.getBoundingClientRect();
    const cx = cur.left + cur.width / 2;
    const cy = cur.top + cur.height / 2;

    let best = null;
    let bestScore = Infinity;

    for (let i = 0; i < items.length; i++) {
        const cand = items[i];
        if (cand === current) continue;
        const r = rects[i];
        const tx = r.left + r.width / 2;
        const ty = r.top + r.height / 2;
        const dx = tx - cx;
        const dy = ty - cy;

        let primary = 0;
        let secondary = 0;
        let overlap = false;

        if (dir === 'up') {
            if (dy >= -4) continue;
            primary = -dy;
            secondary = Math.abs(dx);
            overlap = (r.right > cur.left + 4 && r.left < cur.right - 4);
        } else if (dir === 'down') {
            if (dy <= 4) continue;
            primary = dy;
            secondary = Math.abs(dx);
            overlap = (r.right > cur.left + 4 && r.left < cur.right - 4);
        } else if (dir === 'left') {
            if (dx >= -4) continue;
            primary = -dx;
            secondary = Math.abs(dy);
            overlap = (r.bottom > cur.top + 4 && r.top < cur.bottom - 4);
        } else if (dir === 'right') {
            if (dx <= 4) continue;
            primary = dx;
            secondary = Math.abs(dy);
            overlap = (r.bottom > cur.top + 4 && r.top < cur.bottom - 4);
        }

        // Для горизонтального перемещения строго предпочитаем элементы на той же строке
        if ((dir === 'left' || dir === 'right') && !overlap && secondary > Math.max(cur.height, r.height) * 0.9) {
            continue;
        }

        const weightSec = overlap ? 0.35 : 2.6;
        const score = primary + secondary * weightSec;
        if (score < bestScore) {
            bestScore = score;
            best = cand;
        }
    }

    // Запасной последовательный шаг для списков (настройки, файлы, папки) при Up/Down
    if (!best && (dir === 'up' || dir === 'down')) {
        const idx = items.indexOf(current);
        if (idx >= 0) {
            const nextIdx = dir === 'down' ? Math.min(items.length - 1, idx + 1) : Math.max(0, idx - 1);
            if (nextIdx !== idx) best = items[nextIdx];
        }
    }
    return best;
}

function tvActivateElement(el) {
    if (!el) return;
    if (el.classList.contains('checkbox-group')) {
        const cb = el.querySelector('input[type="checkbox"]');
        if (cb) {
            cb.checked = !cb.checked;
            cb.dispatchEvent(new Event('change', { bubbles: true }));
            triggerBrandOutlinePulse(el);
        }
        return;
    }
    const tag = (el.tagName || '').toUpperCase();
    if (tag === 'INPUT' || tag === 'TEXTAREA') {
        if (isTvMode() && window.AndroidApp && typeof window.AndroidApp.openTvTextInput === 'function') {
            let labelTxt = '';
            if (el.id) {
                const lbl = document.querySelector('label[for="' + el.id + '"]');
                if (lbl && lbl.textContent) labelTxt = lbl.textContent.trim();
            }
            if (!labelTxt) labelTxt = el.getAttribute('aria-label') || el.placeholder || 'Ввод текста';
            const inputType = (el.type || (el.getAttribute('inputmode') === 'numeric' ? 'number' : 'text')).toLowerCase();
            const isMultiline = (tag === 'TEXTAREA');
            const cbId = 'tv_inp_' + (++androidAsyncSeq) + '_' + Date.now();
            androidAsyncCallbacks.set(cbId, {
                resolve: (val) => {
                    el.value = String(val !== undefined && val !== null ? val : '');
                    el.dispatchEvent(new Event('input', { bubbles: true }));
                    el.dispatchEvent(new Event('change', { bubbles: true }));
                    tvShowFocusRingTemporarily();
                    if (el.id === 'devPinInput' && el.value.trim().length > 0 && typeof submitDevPinCheck === 'function') {
                        submitDevPinCheck();
                    }
                },
                reject: () => {
                    tvShowFocusRingTemporarily();
                }
            });
            try {
                window.AndroidApp.openTvTextInput(
                    labelTxt,
                    String(el.value || ''),
                    inputType,
                    String(el.placeholder || ''),
                    isMultiline,
                    cbId
                );
                return;
            } catch (e) {
                androidAsyncCallbacks.delete(cbId);
            }
        }
        el.focus();
        try { el.click(); } catch (e) {}
        if (typeof el.setSelectionRange === 'function') {
            try {
                const len = (el.value || '').length;
                el.setSelectionRange(len, len);
            } catch (e) {}
        }
        if (window.AndroidApp && typeof window.AndroidApp.showSoftKeyboard === 'function') {
            try { window.AndroidApp.showSoftKeyboard(); } catch (e) {}
        }
        triggerBrandOutlinePulse(el);
        return;
    }
    triggerBrandOutlinePulse(el);
    el.click();
    tvSyncFocusAfterUiChange();
}

function handleTvRemoteAction(action) {
    if (!isTvMode()) return;
    const tvBcOv = document.getElementById('tvBroadcastOverlay');
    if (tvBcOv && tvBcOv.classList.contains('visible')) {
        if (action === 'right' || action === 'next_line') { stepBroadcastManual(1); return; }
        if (action === 'left' || action === 'prev_line') { stepBroadcastManual(-1); return; }
        if (action === 'ok') { toggleBroadcastVideoPlayback(); return; }
        if (action === 'menu') { dismissActiveTvBroadcastOverlay(); return; }
        return;
    }
    showTvRemoteHintTemporarily();

    if (action === 'menu') {
        const sm = document.getElementById('settingsModal');
        if (sm && sm.style.display === 'block') {
            hideSettingsModal();
        } else if (!isAnyModalOpen()) {
            showSettingsModal();
        }
        tvSyncFocusAfterUiChange();
        return;
    }

    if (action === 'prev_line' && !isAnyModalOpen()) {
        switchToPrevFolder();
        tvSyncFocusAfterUiChange();
        return;
    }
    if (action === 'next_line' && !isAnyModalOpen()) {
        switchToNextFolder();
        tvSyncFocusAfterUiChange();
        return;
    }

    // Отменяем отложенный syncTimer при активном нажатии, чтобы не дёргал курсор при быстрых нажатиях
    if (tvNav.syncTimer) {
        clearTimeout(tvNav.syncTimer);
        tvNav.syncTimer = null;
    }
    tvEnsureValidFocus(false);
    const scope = tvGetActiveScope();
    const items = tvGetFocusableElements(scope);
    if (items.length === 0) return;

    if (action === 'ok') {
        tvActivateElement(tvNav.currentEl || items[0]);
        return;
    }

    if (action === 'up' || action === 'down' || action === 'left' || action === 'right') {
        if ((action === 'up' || action === 'down') && document.activeElement) {
            const activeTag = (document.activeElement.tagName || '').toUpperCase();
            if (activeTag === 'INPUT' || activeTag === 'TEXTAREA') {
                document.activeElement.blur();
                if (window.AndroidApp && typeof window.AndroidApp.hideSoftKeyboard === 'function') {
                    try { window.AndroidApp.hideSoftKeyboard(); } catch (e) {}
                }
            }
        }
        const curEl = tvNav.currentEl || items[0];
        const nextEl = tvFindNextSpatial(curEl, items, action);
        if (nextEl) {
            tvSetFocus(nextEl, true);
        } else if (scope.id === 'main' && curEl && curEl.classList && curEl.classList.contains('date-block') && (action === 'right' || action === 'left')) {
            // На крайней правой или левой плитке повторное нажатие в ту же сторону переключает линию
            const rCur = curEl.getBoundingClientRect();
            const blocks = items.filter(el => el.classList.contains('date-block'));
            const sameRow = blocks.filter(b => {
                const rb = b.getBoundingClientRect();
                return Math.abs(rb.top - rCur.top) < Math.max(24, rCur.height * 0.45);
            });
            let isEdge = false;
            if (action === 'right') {
                isEdge = !sameRow.some(b => b !== curEl && b.getBoundingClientRect().left > rCur.right - 4);
            } else {
                isEdge = !sameRow.some(b => b !== curEl && b.getBoundingClientRect().right < rCur.left + 4);
            }
            if (isEdge && getConfiguredIndexes().length > 1) {
                const step = action === 'right' ? 1 : -1;
                const edgeColIdx = Math.max(0, sameRow.indexOf(curEl));
                switchToFolderByOffset(step, true);
                requestAnimationFrame(() => {
                    const newBlocks = tvGetFocusableElements(tvGetActiveScope()).filter(el => el.classList.contains('date-block'));
                    if (newBlocks.length > 0) {
                        const pick = (action === 'right')
                            ? newBlocks[0]
                            : newBlocks[Math.min(newBlocks.length - 1, edgeColIdx)];
                        const bcVis = (typeof isBroadcastBannerVisibleNow === 'function') && isBroadcastBannerVisibleNow();
                        tvSetFocus(pick || newBlocks[0], !bcVis);
                    }
                });
            }
        } else if (scope.id === 'main' && curEl && curEl.id === 'headerBrandLogo' && action === 'right') {
            switchToNextFolder();
            tvSyncFocusAfterUiChange();
        } else if (scope.id === 'main' && action === 'down') {
            window.scrollBy({ top: Math.round(window.innerHeight * 0.45), behavior: 'auto' });
        } else if (scope.id === 'main' && action === 'up') {
            window.scrollBy({ top: -Math.round(window.innerHeight * 0.45), behavior: 'auto' });
        }
    }
}

window.__onTvRemoteKey = handleTvRemoteAction;

// ==================== ОРИЕНТАЦИЯ ЭКРАНА В РЕЖИМЕ ANDROID TV ====================
const LS_TV_ROTATION_KEY = 'monitoring_tv_rotation_deg_v1';
let tvRotationDeg = 0;

function normalizeTvRotationDeg(deg) {
    const n = ((Number(deg) || 0) % 360 + 360) % 360;
    return (n === 90 || n === 180 || n === 270) ? n : 0;
}

function readInitialTvRotation() {
    if (window.AndroidApp && typeof window.AndroidApp.getTvRotation === 'function') {
        try {
            return normalizeTvRotationDeg(window.AndroidApp.getTvRotation());
        } catch (e) {}
    }
    try {
        return normalizeTvRotationDeg(localStorage.getItem(LS_TV_ROTATION_KEY));
    } catch (e) {
        return 0;
    }
}

function updateTvRotationUi(deg) {
    tvRotationDeg = normalizeTvRotationDeg(deg);
    const isPortrait = (tvRotationDeg === 90 || tvRotationDeg === 270);
    document.documentElement.classList.toggle('tv-portrait', isTvMode() && isPortrait);
    document.querySelectorAll('#tvRotationBtnGroup .tv-rot-btn').forEach(btn => {
        const btnDeg = normalizeTvRotationDeg(btn.getAttribute('data-tv-rot'));
        btn.classList.toggle('active', btnDeg === tvRotationDeg);
    });
    const dpadWrap = document.getElementById('tvDpadPhysicalWrap');
    const dpadCb = document.getElementById('tvDpadPhysicalCheckbox');
    if (dpadWrap) {
        const hasNativeDpad = !!(window.AndroidApp && typeof window.AndroidApp.setTvDpadPhysical === 'function');
        dpadWrap.style.display = (hasNativeDpad && tvRotationDeg !== 0) ? 'flex' : 'none';
    }
    if (dpadCb && window.AndroidApp && typeof window.AndroidApp.isTvDpadPhysical === 'function') {
        try {
            dpadCb.checked = !!window.AndroidApp.isTvDpadPhysical();
        } catch (e) {}
    }
}

function applyTvRotationFromUi(deg) {
    const norm = normalizeTvRotationDeg(deg);
    try { localStorage.setItem(LS_TV_ROTATION_KEY, String(norm)); } catch (e) {}
    updateTvRotationUi(norm);
    if (window.AndroidApp && typeof window.AndroidApp.setTvRotation === 'function') {
        try {
            window.AndroidApp.setTvRotation(norm);
        } catch (e) {}
    }
    setTimeout(() => {
        try {
            if (typeof productionChart !== 'undefined' && productionChart) {
                productionChart.resize();
            }
        } catch (e) {}
        tvSyncFocusAfterUiChange();
    }, 220);
}

window.__onTvRotationChanged = function(deg) {
    updateTvRotationUi(deg);
    setTimeout(() => {
        try {
            if (typeof productionChart !== 'undefined' && productionChart) {
                productionChart.resize();
            }
        } catch (e) {}
        tvSyncFocusAfterUiChange();
    }, 200);
};

function initTvNavigation() {
    if (!isTvMode()) return;
    document.documentElement.classList.add('tv-mode');
    updateTvRotationUi(readInitialTvRotation());

    document.querySelectorAll('#tvRotationBtnGroup .tv-rot-btn').forEach(btn => {
        btn.addEventListener('click', function() {
            const deg = Number(this.getAttribute('data-tv-rot')) || 0;
            applyTvRotationFromUi(deg);
        });
    });
    const tvDpadCbEl = document.getElementById('tvDpadPhysicalCheckbox');
    if (tvDpadCbEl) {
        tvDpadCbEl.addEventListener('change', function() {
            if (window.AndroidApp && typeof window.AndroidApp.setTvDpadPhysical === 'function') {
                try { window.AndroidApp.setTvDpadPhysical(!!this.checked); } catch (e) {}
            }
        });
    }

    // Поддержка клавиатурных стрелок / Enter / Escape в режиме TV (для пультов с HID и отладки в браузере)
    document.addEventListener('keydown', function(e) {
        if (!isTvMode()) return;
        const activeTag = document.activeElement ? (document.activeElement.tagName || '').toUpperCase() : '';
        const inTextInput = (activeTag === 'INPUT' || activeTag === 'TEXTAREA') &&
            ((document.activeElement.type || '').toLowerCase() !== 'checkbox');

        if (e.key === 'ArrowUp') {
            e.preventDefault();
            handleTvRemoteAction('up');
        } else if (e.key === 'ArrowDown') {
            e.preventDefault();
            handleTvRemoteAction('down');
        } else if (e.key === 'ArrowLeft' && !inTextInput) {
            e.preventDefault();
            handleTvRemoteAction('left');
        } else if (e.key === 'ArrowRight' && !inTextInput) {
            e.preventDefault();
            handleTvRemoteAction('right');
        } else if (e.key === 'Enter' && !inTextInput) {
            e.preventDefault();
            handleTvRemoteAction('ok');
        } else if (e.key === 'Escape' || e.key === 'Backspace') {
            if (!inTextInput && typeof window.closeTopModalIfOpen === 'function') {
                if (window.closeTopModalIfOpen()) {
                    e.preventDefault();
                    tvSyncFocusAfterUiChange();
                }
            }
        }
    });

    // Следим за перерисовкой карточек, чтобы на TV всегда был активный фокус
    const grid = document.getElementById('blocksGrid');
    if (grid && typeof MutationObserver !== 'undefined') {
        const mo = new MutationObserver(() => tvSyncFocusAfterUiChange());
        mo.observe(grid, { childList: true });
    }
    tvSyncFocusAfterUiChange();
    showTvRemoteHintTemporarily();
}

document.addEventListener('DOMContentLoaded', initializeApp);
