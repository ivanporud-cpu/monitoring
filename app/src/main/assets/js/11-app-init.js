// ==================== ИНИЦИАЛИЗАЦИЯ ====================
function initBarcodeScanButtons() {
    const scanGlobalBtn = document.getElementById('scanGlobalBarcodeBtn');
    const scanDateBtn = document.getElementById('scanDateBarcodeBtn');
    const hasNativeScan = !!(window.AndroidApp && typeof window.AndroidApp.startBarcodeScan === 'function');
    if (scanGlobalBtn) {
        scanGlobalBtn.style.display = hasNativeScan ? 'inline-flex' : 'none';
        if (hasNativeScan && !scanGlobalBtn.dataset.bound) {
            scanGlobalBtn.dataset.bound = '1';
            scanGlobalBtn.addEventListener('click', function() {
                window.AndroidApp.startBarcodeScan('global');
            });
        }
    }
    if (scanDateBtn) {
        scanDateBtn.style.display = hasNativeScan ? 'inline-flex' : 'none';
        if (hasNativeScan && !scanDateBtn.dataset.bound) {
            scanDateBtn.dataset.bound = '1';
            scanDateBtn.addEventListener('click', function() {
                window.AndroidApp.startBarcodeScan('date');
            });
        }
    }
}

function shouldRequireIosHomeScreen() {
    if (window.AndroidApp) return false;
    const ua = navigator.userAgent || '';
    const isIphone = /\biPhone\b/i.test(ua);
    if (!isIphone) return false;
    const isStandalone = window.navigator.standalone === true ||
        (window.matchMedia && window.matchMedia('(display-mode: standalone)').matches);
    return !isStandalone;
}

function showIosHomeScreenGate() {
    if (document.getElementById('iosA2hsGateOverlay') || !document.body) return;

    const ua = navigator.userAgent || '';
    const isSafari = /Safari/i.test(ua) && !/CriOS|FxiOS|EdgiOS|OPiOS|YaBrowser|Telegram|WhatsApp/i.test(ua);

    const container = document.getElementById('mainContainer');
    if (container) container.style.display = 'none';
    const authOverlay = document.getElementById('employeeAuthOverlay');
    if (authOverlay) authOverlay.style.display = 'none';

    const overlay = document.createElement('div');
    overlay.id = 'iosA2hsGateOverlay';
    overlay.style.cssText = 'position:fixed;inset:0;z-index:999999;background:#0f1626;color:#e6ecf5;display:flex;align-items:center;justify-content:center;padding:20px 20px calc(20px + env(safe-area-inset-bottom));font-family:-apple-system,BlinkMacSystemFont,"Segoe UI",Roboto,sans-serif;overflow:auto;';

    const stepsHtml = isSafari
        ? '<div style="margin-bottom:8px;"><b>1.</b> Нажмите кнопку <b>Поделиться</b> (квадрат со стрелкой вверх) внизу Safari.</div>' +
          '<div style="margin-bottom:8px;"><b>2.</b> Выберите <b>На экран «Домой»</b> и нажмите <b>Добавить</b>.</div>' +
          '<div><b>3.</b> Закройте Safari и откройте <b>МСК-Тех</b> с новой иконки на рабочем столе — после этого откроется вход.</div>'
        : '<div style="margin-bottom:8px;"><b>1.</b> Откройте эту ссылку в браузере <b>Safari</b> (не во встроенном браузере мессенджера).</div>' +
          '<div style="margin-bottom:8px;"><b>2.</b> Нажмите <b>Поделиться → На экран «Домой» → Добавить</b>.</div>' +
          '<div><b>3.</b> Запустите <b>МСК-Тех</b> с иконки на рабочем столе для входа в систему.</div>';

    overlay.innerHTML =
        '<div style="max-width:410px;width:100%;background:#1a212e;border:1px solid #2b3543;border-radius:20px;padding:24px 20px;text-align:center;box-shadow:0 16px 40px rgba(0,0,0,.45);box-sizing:border-box;">' +
            '<img src="/apple-touch-icon.png" alt="МСК-Технологии" style="width:68px;height:68px;border-radius:16px;margin:0 auto 14px;display:block;">' +
            '<h1 style="margin:0 0 8px;font-size:20px;font-weight:700;color:#ffffff;">Добавьте на экран «Домой»</h1>' +
            '<p style="margin:0 0 16px;font-size:14px;line-height:1.5;color:#94a3b8;">Вход и привязка устройства на iPhone работают только при запуске с иконки на рабочем столе (в полноэкранном режиме).</p>' +
            '<div style="background:#0f1626;border:1px solid #2b3543;border-radius:14px;padding:14px;text-align:left;font-size:13.5px;line-height:1.5;color:#cbd5e1;">' +
                stepsHtml +
            '</div>' +
        '</div>';

    document.body.appendChild(overlay);
}

function initializeApp() {
    if (shouldRequireIosHomeScreen()) {
        showIosHomeScreenGate();
        return;
    }
    if (typeof isIosPwaStandalone === 'function' && isIosPwaStandalone()) {
        document.documentElement.classList.add('ios-pwa');
    }
    initErrorCaptureBuffer();
    getOrCreateClientId();
    getClientMeta(true);
    syncMobileModeState();
    initMobileSelectionGuard();
    initTheme();
    initNewYearTheme();
    initSaratovWeatherSync();
    initLivingBrandLogo();
    initBrandOutlineFeedback();
    initTvNavigation();
    initBarcodeScanButtons();

    const themeToggleBtn = document.getElementById('themeToggle');
    if (themeToggleBtn) {
        themeToggleBtn.addEventListener('click', function() {
            const cur = document.documentElement.getAttribute('data-theme') || 'light';
            applyTheme(cur === 'dark' ? 'light' : 'dark');
            const cb = document.getElementById('darkThemeCheckbox');
            if (cb) cb.checked = document.documentElement.getAttribute('data-theme') === 'dark';
        });
    }

    loadAllSettings();
    loadCachedData();
    applyFontSizes();
    applyChartVisibility();
    applyScale();

    for (let i = 0; i < FOLDER_COUNT; i++) {
        if (folderPatterns[i]) {
            const resolved = resolvePath(folderPatterns[i]);
            if (resolved) folderPaths[i] = resolved;
        }
    }

    syncAndroidNotificationConfig(false);

    // Активной делаем первую НАСТРОЕННУЮ папку (или ту, по уведомлению которой перешли)
    const configured = getConfiguredIndexes();
    let pendingIdx = -1;
    if (window.AndroidApp && typeof window.AndroidApp.getPendingOpenLine === 'function') {
        try { pendingIdx = parseInt(window.AndroidApp.getPendingOpenLine(), 10); } catch (e) { pendingIdx = -1; }
    }
    if (configured.length > 0) {
        activeIndex = configured.includes(pendingIdx) ? pendingIdx : configured[0];
        currentDirectory = folderPaths[activeIndex];
    } else {
        activeIndex = 0;
        currentDirectory = '';
    }
    updateActiveDisplay();

    window.startAuthorizedDataFlow = function() {
        if (employeeAuthStartedData) return;
        employeeAuthStartedData = true;
        const cfgNow = getConfiguredIndexes();

        // Сразу отображаем последние сохранённые данные из кэша (даже если нет связи с сервером)
        if (cfgNow.length > 0 && blocksByFolder[activeIndex]) {
            currentBlocks = blocksByFolder[activeIndex];
            displayBlocks(currentBlocks);
            prepareChartDataFromBlocks(currentBlocks);
            updateStatus('Показаны сохранённые данные (от ' + formatCacheTime(lastScanTime[activeIndex]) + '). Проверка сервера...');
        }

        const hasMissingDefaultFolders = [0, 1, 2].some(i => getLineName(i) && !folderPaths[i]);

        if (currentDirectory && !hasMissingDefaultFolders) {
            if (!blocksByFolder[activeIndex]) {
                updateStatus('Загрузка данных...');
            }
            setTimeout(async () => {
                await refreshAllFolders();
                restartSwitchTimer();
                startRefreshTimer();
            }, 120);
        } else {
            if (!blocksByFolder[activeIndex]) {
                updateStatus(isLocalNetworkAvailable() ? 'Поиск папок линий...' : 'Загрузка данных...');
            }
            setTimeout(async () => {
                if (isLocalNetworkAvailable()) {
                    await autoDiscoverFoldersFromLocalServer(false);
                    ensureActiveIndexValid();
                    updateActiveDisplay();
                }

                if (getConfiguredIndexes().length > 0) {
                    await refreshAllFolders();
                } else if (yandexDiskEnabled && getEffectiveYandexToken()) {
                    const ydOk = await loadFromYandexDisk(false);
                    if (!ydOk) {
                        updateStatus('Папки линий не найдены. Выберите их вручную в настройках (☰).', true);
                    }
                } else {
                    updateStatus('Папки линий не найдены. Выберите их вручную в настройках (☰).', true);
                }
                restartSwitchTimer();
                startRefreshTimer();
            }, 120);
        }
    };

    syncClientIdToAndroidNative();
    loadSavedEmployeeAuth();
    initEmployeeAuthControls();

    if (isLocalNetworkPcBypassSync()) {
        employeeAuthState.bypass = true;
        hideEmployeeAuthOverlay();
        updateEmployeeAuthSettingsLabel();
        startAuthorizedDataFlow();
    } else if (employeeAuthState.status === 'approved') {
        updateEmployeeAuthSettingsLabel();
        startAuthorizedDataFlow();
        // В фоне перепроверяем актуальность доступа (если сотрудника отключили — сразу заблокируем)
        setTimeout(() => { verifyEmployeeAccess(true); }, 350);
    } else {
        updateEmployeeAuthSettingsLabel();
        const initialMode = (employeeAuthState.status === 'pending' || employeeAuthState.status === 'blocked' || employeeAuthState.status === 'rejected')
            ? employeeAuthState.status
            : 'form';
        showEmployeeAuthOverlay(initialMode, employeeAuthState.reason || '');
        setTimeout(() => { verifyEmployeeAccess(true); }, 250);
    }

    document.querySelectorAll('#settingsModal .btn[data-index]').forEach(btn => {
        btn.addEventListener('click', function() {
            const idx = parseInt(this.getAttribute('data-index'), 10);
            showFileManager(idx);
        });
    });

    const autoFindBtn = document.getElementById('autoFindFoldersBtn');
    if (autoFindBtn) {
        autoFindBtn.addEventListener('click', async function() {
            this.disabled = true;
            const oldText = this.textContent;
            this.textContent = 'Поиск...';
            try {
                let found = await autoDiscoverFoldersFromLocalServer(true);
                if (!found && yandexDiskEnabled && getEffectiveYandexToken()) {
                    const raw = await yandexDownloadText('app:/cache.json').catch(() => '');
                    if (raw) {
                        const parsed = JSON.parse(raw);
                        found = autoDiscoverFoldersFromYandexCache(parsed, true);
                    }
                }
                if (found) {
                    showSettingsModal();
                    alert('Папки линий найдены и привязаны автоматически');
                    refreshAllFolders();
                } else {
                    alert('Не удалось найти папки автоматически. Проверьте подключение к серверу или выберите их вручную.');
                }
            } finally {
                this.disabled = false;
                this.textContent = oldText;
            }
        });
    }
    document.getElementById('closeFileManagerBtn').addEventListener('click', hideFileManager);
    document.getElementById('closeFilesModalBtn').addEventListener('click', hideFilesModal);

    const orderSearchInp = document.getElementById('orderSearchInput');
    if (orderSearchInp) {
        orderSearchInp.addEventListener('input', function() {
            if (!currentModalBlock) return;
            if (currentFilesModalMode === 'reinforcement') {
                const cacheKey = getReinforcementCacheKey(currentModalBlock);
                if (shiftReinforcementCache.has(cacheKey)) {
                    renderReinforcementList(shiftReinforcementCache.get(cacheKey), this.value);
                }
            } else {
                renderDateModalFiles(currentModalBlock, this.value);
            }
        });
    }
    const openOversizeBtn = document.getElementById('openOversizeInVisualizerBtn');
    if (openOversizeBtn) {
        openOversizeBtn.addEventListener('click', async function() {
            if (!currentModalBlock) return;
            const allFiles = Array.isArray(currentModalBlock.processed_files) ? currentModalBlock.processed_files : [];
            if (allFiles.length === 0) {
                alert('В этой смене нет файлов чертежей');
                return;
            }
            const q = (currentFilesModalMode === 'files')
                ? (document.getElementById('orderSearchInput')?.value || '').trim()
                : '';
            const title = 'Негабариты • ' + (currentModalBlock.folder_name || 'Смена');
            this.disabled = true;
            try {
                await openFilesInVisualizer(currentModalBlock, allFiles, q, title, 'oversize');
            } finally {
                this.disabled = allFiles.length === 0;
            }
        });
    }
    const toggleReinfBtn = document.getElementById('toggleReinforcementBtn');
    if (toggleReinfBtn) {
        toggleReinfBtn.addEventListener('click', async function() {
            if (!currentModalBlock || !isPhoneOnlyMode()) return;
            const searchInp = document.getElementById('orderSearchInput');
            if (currentFilesModalMode === 'reinforcement') {
                currentFilesModalMode = 'files';
                if (searchInp) searchInp.value = '';
                updateReinforcementToggleUi();
                renderDateModalFiles(currentModalBlock, '');
            } else {
                if (searchInp) searchInp.value = '';
                await showShiftReinforcementView(currentModalBlock, '');
            }
        });
    }
    const openOrderVisBtn = document.getElementById('openOrderInVisualizerBtn');
    if (openOrderVisBtn) {
        openOrderVisBtn.addEventListener('click', async function() {
            if (!currentModalBlock) return;
            const q = (document.getElementById('orderSearchInput')?.value || '').trim();
            if (q) {
                await ensureOrdersIndexedForBlock(currentModalBlock);
            }
            const targets = getFilteredModalFiles(currentModalBlock, q);
            if (targets.length === 0) {
                alert(q ? ('Заказ «' + q + '» за эту дату не найден') : 'В этой смене нет файлов');
                return;
            }
            const title = q
                ? ('Заказ ' + q + ' (' + (currentModalBlock.folder_name || '') + ')')
                : ('Смена ' + (currentModalBlock.folder_name || ''));
            openFilesInVisualizer(currentModalBlock, targets, q, title);
        });
    }

    const toggleYdTokBtn = document.getElementById('toggleYandexTokenBtn');
    const ydTokField = document.getElementById('yandexTokenInput');
    if (toggleYdTokBtn && ydTokField) {
        toggleYdTokBtn.addEventListener('click', function() {
            const isPass = ydTokField.type === 'password';
            ydTokField.type = isPass ? 'text' : 'password';
            toggleYdTokBtn.textContent = isPass ? 'Скрыть' : 'Показать';
        });
    }
    const ydLoadNowBtn = document.getElementById('yandexLoadNowBtn');
    if (ydLoadNowBtn) {
        ydLoadNowBtn.addEventListener('click', async function() {
            const ydEnSave = document.getElementById('yandexDiskEnabledCheckbox');
            if (ydEnSave) yandexDiskEnabled = ydEnSave.checked;
            if (ydTokField && ydTokField.value.trim()) yandexToken = ydTokField.value.trim();
            saveAllSettings();
            hideSettingsModal();
            await loadFromYandexDisk(true);
        });
    }

    document.getElementById('settingsBtn').addEventListener('click', showSettingsModal);

    const globalSearchBtn = document.getElementById('globalSearchBtn');
    if (globalSearchBtn) globalSearchBtn.addEventListener('click', showGlobalSearchModal);
    const closeGlobalBtn = document.getElementById('closeGlobalSearchBtn');
    if (closeGlobalBtn) closeGlobalBtn.addEventListener('click', hideGlobalSearchModal);
    const globalSearchInp = document.getElementById('globalOrderSearchInput');
    if (globalSearchInp) {
        globalSearchInp.addEventListener('input', function() {
            runGlobalOrderSearch(this.value);
        });
    }
    const openGlobalAllBtn = document.getElementById('openGlobalAllBtn');
    if (openGlobalAllBtn) openGlobalAllBtn.addEventListener('click', openAllGlobalMatchesInVisualizer);

    const headerBarcodeGenBtn = document.getElementById('barcodeGenBtn');
    const closeBarcodeGenBtn = document.getElementById('closeBarcodeGenBtn');
    const bcGenOrderInp = document.getElementById('bcGenOrderInput');
    const bcGenItemInp = document.getElementById('bcGenItemInput');
    const bcGenPreviewBox = document.getElementById('bcGenPreviewBox');

    if (headerBarcodeGenBtn) headerBarcodeGenBtn.addEventListener('click', showBarcodeGenModal);
    if (closeBarcodeGenBtn) closeBarcodeGenBtn.addEventListener('click', hideBarcodeGenModal);
    document.querySelectorAll('#bcGenTypeGroup .bc-pill-btn').forEach(btn => {
        btn.addEventListener('click', function() {
            document.querySelectorAll('#bcGenTypeGroup .bc-pill-btn').forEach(b => b.classList.remove('active'));
            this.classList.add('active');
            bcGenState.type = this.getAttribute('data-bc-type') || 'C';
            updateGlobalBarcodeGenerator();
        });
    });
    document.querySelectorAll('#bcGenSubGroup .bc-pill-btn').forEach(btn => {
        btn.addEventListener('click', function() {
            document.querySelectorAll('#bcGenSubGroup .bc-pill-btn').forEach(b => b.classList.remove('active'));
            this.classList.add('active');
            bcGenState.sub = this.getAttribute('data-bc-sub') || '';
            updateGlobalBarcodeGenerator();
        });
    });
    document.querySelectorAll('#bcGenItemGroup .bc-pill-btn').forEach(btn => {
        btn.addEventListener('click', function() {
            document.querySelectorAll('#bcGenItemGroup .bc-pill-btn').forEach(b => b.classList.remove('active'));
            this.classList.add('active');
            const val = this.getAttribute('data-bc-item') || '1';
            bcGenState.item = val;
            if (bcGenItemInp) bcGenItemInp.value = val;
            updateGlobalBarcodeGenerator();
        });
    });
    if (bcGenOrderInp) {
        bcGenOrderInp.addEventListener('input', updateGlobalBarcodeGenerator);
    }
    if (bcGenItemInp) {
        bcGenItemInp.addEventListener('input', function() {
            const v = this.value.trim();
            bcGenState.item = v || '1';
            document.querySelectorAll('#bcGenItemGroup .bc-pill-btn').forEach(b => {
                b.classList.toggle('active', b.getAttribute('data-bc-item') === v);
            });
            updateGlobalBarcodeGenerator();
        });
    }
    if (bcGenPreviewBox) {
        bcGenPreviewBox.addEventListener('click', function() {
            const code = this.dataset.code || '';
            if (code) openBarcodeZoomModal(code, this.dataset.title || 'Штрих-код');
        });
    }
    const closeBcZoomBtn = document.getElementById('closeBcZoomBtn');
    if (closeBcZoomBtn) closeBcZoomBtn.addEventListener('click', closeBarcodeZoomModal);
    const bcZoomModalEl = document.getElementById('barcodeZoomModal');
    if (bcZoomModalEl) {
        bcZoomModalEl.addEventListener('click', function(e) {
            if (e.target.id === 'barcodeZoomModal') closeBarcodeZoomModal();
        });
    }
    if (window.AndroidApp) {
        const srvBtn = document.getElementById('apkServerBtn');
        const srvGrp = document.getElementById('apkServerSettingsGroup');
        const srvInp = document.getElementById('apkServerUrlInput');
        const srvApply = document.getElementById('apkApplyServerBtn');
        if (srvBtn) {
            srvBtn.addEventListener('click', function() {
                window.AndroidApp.openServerDialog();
            });
        }
        if (srvGrp) srvGrp.style.display = 'block';
        if (srvInp) srvInp.value = window.AndroidApp.getServerUrl() || '';
        if (srvApply) {
            srvApply.addEventListener('click', function() {
                const val = (srvInp.value || '').trim();
                if (!val) { alert('Введите адрес сервера, например http://192.168.57.107:5000'); return; }
                window.AndroidApp.setServerUrl(val);
            });
        }
        const updBtn = document.getElementById('checkAppUpdateBtn');
        const verEl = document.getElementById('appVersionText');
        if (verEl && typeof window.AndroidApp.getAppVersion === 'function') {
            try { verEl.textContent = 'Версия приложения: ' + window.AndroidApp.getAppVersion(); } catch (e) {}
        }
        if (updBtn && typeof window.AndroidApp.checkAppUpdateManual === 'function') {
            updBtn.style.display = 'inline-block';
            updBtn.addEventListener('click', function() {
                window.AndroidApp.checkAppUpdateManual();
            });
        }
        const tvNativeWrap = document.getElementById('tvSwitchNativeWrap');
        const tvNativeBtn = document.getElementById('switchToNativeTvBtn');
        if (tvNativeWrap && tvNativeBtn && typeof window.AndroidApp.switchToNativeTvMode === 'function') {
            tvNativeWrap.style.display = 'block';
            tvNativeBtn.addEventListener('click', function() {
                window.AndroidApp.switchToNativeTvMode();
            });
        }
    }
    if (!isTvMode()) setupTouchGestures();
    const autoSwCheckboxEl = document.getElementById('autoSwitchEnabledCheckbox');
    if (autoSwCheckboxEl) {
        autoSwCheckboxEl.addEventListener('change', updateSwitchIntervalState);
    }
    const checkOpenMeteoBtnEl = document.getElementById('checkOpenMeteoBtn');
    if (checkOpenMeteoBtnEl) {
        checkOpenMeteoBtnEl.addEventListener('click', testOpenMeteoConnection);
    }
    const syncCidBtnEl = document.getElementById('syncClientIdNowBtn');
    if (syncCidBtnEl) {
        syncCidBtnEl.addEventListener('click', async function() {
            this.disabled = true;
            const prev = this.textContent;
            this.textContent = 'Отправка...';
            try {
                const ok = await registerUserPresenceOnYandex(true);
                showSwipeToast(ok ? 'Метка ID отправлена' : 'Не удалось отправить метку ID', 2000);
            } finally {
                this.disabled = false;
                this.textContent = prev;
            }
        });
    }

    // 6 нажатий по версии приложения открывают скрытые инженерные настройки (токен Яндекса и проверка погоды)
    const appVerEl = document.getElementById('appVersionText');
    if (appVerEl) {
        appVerEl.addEventListener('click', function() {
            const sm = document.getElementById('settingsModal');
            if (!sm || sm.classList.contains('dev-unlocked')) return;
            devSettingsTapCount++;
            clearTimeout(devSettingsTapTimer);
            devSettingsTapTimer = setTimeout(() => { devSettingsTapCount = 0; }, 2500);
            const remaining = 6 - devSettingsTapCount;
            if (remaining > 0 && remaining <= 3) {
                showSwipeToast('Инженерные настройки: ещё ' + remaining, 1100);
            } else if (remaining <= 0) {
                devSettingsTapCount = 0;
                showDevPinModal();
            }
        });
    }

    // Кнопка «Предложения» и обработчики окна обратной связи
    const openFbBtn = document.getElementById('openFeedbackBtn');
    if (openFbBtn) openFbBtn.addEventListener('click', showFeedbackModal);

    // Колокольчик уведомлений
    const bellBtn = document.getElementById('notificationsBellBtn');
    if (bellBtn) bellBtn.addEventListener('click', showNotificationsModal);
    const closeNotifBtn = document.getElementById('closeNotificationsModalBtn');
    if (closeNotifBtn) closeNotifBtn.addEventListener('click', hideNotificationsModal);
    const clearNotifBtn = document.getElementById('clearNotificationsBtn');
    if (clearNotifBtn) clearNotifBtn.addEventListener('click', function() {
        saveNotificationsHistory([]);
        if (window.AndroidApp && typeof window.AndroidApp.clearNotificationHistory === 'function') {
            try { window.AndroidApp.clearNotificationHistory(); } catch (e) {}
        }
        updateNotificationsBellBadge();
        renderNotificationsModalList();
    });
    const notifModEl = document.getElementById('notificationsModal');
    if (notifModEl) notifModEl.addEventListener('click', function(e) {
        if (e.target === notifModEl) hideNotificationsModal();
    });

    // Пароль скрытых настроек (1502)
    const closePinBtn = document.getElementById('closeDevPinModalBtn');
    if (closePinBtn) closePinBtn.addEventListener('click', hideDevPinModal);
    const cancelPinBtn = document.getElementById('cancelDevPinBtn');
    if (cancelPinBtn) cancelPinBtn.addEventListener('click', hideDevPinModal);
    const confirmPinBtn = document.getElementById('confirmDevPinBtn');
    if (confirmPinBtn) confirmPinBtn.addEventListener('click', submitDevPinCheck);
    const devPinInput = document.getElementById('devPinInput');
    if (devPinInput) devPinInput.addEventListener('keydown', function(e) {
        if (e.key === 'Enter') { e.preventDefault(); submitDevPinCheck(); }
    });

    // Курс обучения
    const openObBtn = document.getElementById('openOnboardingBtn');
    if (openObBtn) openObBtn.addEventListener('click', function() {
        hideSettingsModal();
        showOnboardingModal(0);
    });
    const skipObBtn = document.getElementById('skipOnboardingTopBtn');
    if (skipObBtn) skipObBtn.addEventListener('click', finishOnboardingModal);
    const prevObBtn = document.getElementById('onboardingPrevBtn');
    if (prevObBtn) prevObBtn.addEventListener('click', function() {
        if (onboardingStepIdx > 0) { onboardingStepIdx--; renderOnboardingStep(); }
    });
    const nextObBtn = document.getElementById('onboardingNextBtn');
    if (nextObBtn) nextObBtn.addEventListener('click', function() {
        if (onboardingStepIdx >= ONBOARDING_STEPS.length - 1) {
            finishOnboardingModal();
        } else {
            onboardingStepIdx++;
            renderOnboardingStep();
        }
    });

    // Плашка обновления
    const updDismissBtn = document.getElementById('appUpdateDismissBtn');
    if (updDismissBtn) updDismissBtn.addEventListener('click', function() {
        const b = document.getElementById('appUpdateBanner');
        if (b) b.classList.remove('visible');
    });
    const updInstallBtn = document.getElementById('appUpdateInstallBtn');
    if (updInstallBtn) updInstallBtn.addEventListener('click', async function() {
        if (window.AndroidApp && typeof window.AndroidApp.startPendingAppUpdate === 'function') {
            window.AndroidApp.startPendingAppUpdate();
        } else if (window.isDesktopApp && window.isDesktopApp() && pendingAppUpdateInfo && pendingAppUpdateInfo.url) {
            this.disabled = true;
            const prevTxt = this.textContent;
            this.textContent = 'Загрузка обновления...';
            try {
                const resp = await fetch('/desktop/update/install', {
                    method: 'POST',
                    headers: { 'Content-Type': 'application/json' },
                    body: JSON.stringify({ downloadUrl: pendingAppUpdateInfo.url })
                });
                const d = await resp.json().catch(() => ({}));
                if (!resp.ok || !d.ok) {
                    if (!window.desktopPostMessage({ type: 'OPEN_EXTERNAL', url: pendingAppUpdateInfo.url })) {
                        window.open(pendingAppUpdateInfo.url, '_blank');
                    }
                }
            } catch (e) {
                if (!window.desktopPostMessage({ type: 'OPEN_EXTERNAL', url: pendingAppUpdateInfo.url })) {
                    window.open(pendingAppUpdateInfo.url, '_blank');
                }
            } finally {
                this.disabled = false;
                this.textContent = prevTxt;
            }
        } else if (pendingAppUpdateInfo && pendingAppUpdateInfo.url) {
            window.open(pendingAppUpdateInfo.url, '_blank');
        }
    });

    syncNativeNotificationHistory();
    updateNotificationsBellBadge();
    setTimeout(maybeShowFirstLaunchOnboarding, 900);
    setTimeout(() => fetchServerUiConfig(true), 350);
    setInterval(() => {
        if (!(window.isAppHiddenOrPaused ? window.isAppHiddenOrPaused() : document.hidden)) fetchServerUiConfig(false);
    }, (isTvMode() || (window.isLowSpecMode && window.isLowSpecMode())) ? 20000 : 10000);
    document.addEventListener('visibilitychange', function() {
        if (!document.hidden) {
            fetchServerUiConfig(true);
            renderBroadcastBanner();
            if (typeof resumeBroadcastVideoIfNeeded === 'function') {
                setTimeout(resumeBroadcastVideoIfNeeded, 120);
            }
        }
    });
    const closeFbBtn = document.getElementById('closeFeedbackModalBtn');
    if (closeFbBtn) closeFbBtn.addEventListener('click', hideFeedbackModal);
    const cancelFbBtn = document.getElementById('cancelFeedbackBtn');
    if (cancelFbBtn) cancelFbBtn.addEventListener('click', hideFeedbackModal);
    const sendFbBtn = document.getElementById('sendFeedbackBtn');
    if (sendFbBtn) sendFbBtn.addEventListener('click', sendFeedbackToYandex);
    document.querySelectorAll('#feedbackTypeGroup .bc-pill-btn').forEach(btn => {
        btn.addEventListener('click', function() {
            document.querySelectorAll('#feedbackTypeGroup .bc-pill-btn').forEach(b => b.classList.remove('active'));
            this.classList.add('active');
            feedbackTypeSelected = this.getAttribute('data-fb-type') || 'idea';
        });
    });

    // Отложенная отправка уникального ID пользователя на Яндекс Диск (не тормозит старт)
    setTimeout(() => {
        if (isEmployeeAccessAllowed()) registerUserPresenceOnYandex(false);
    }, 2500);
    const resetCacheBtnEl = document.getElementById('resetDataCacheBtn');
    if (resetCacheBtnEl) {
        resetCacheBtnEl.addEventListener('click', resetDataCacheOnly);
    }
    const resetWeightsBtnEl = document.getElementById('resetWeightsTo1CBtn');
    if (resetWeightsBtnEl) {
        resetWeightsBtnEl.addEventListener('click', function() {
            for (let i = 0; i < FOLDER_COUNT; i++) {
                const defW = DEFAULT_LINE_WEIGHTS[i];
                const iEl = document.getElementById('weightIzd' + i);
                const sEl = document.getElementById('weightStv' + i);
                const mEl = document.getElementById('weightImp' + i);
                const zEl = document.getElementById('weightZap' + i);
                if (iEl) iEl.value = defW.izd;
                if (sEl) sEl.value = defW.stv;
                if (mEl) mEl.value = defW.imp;
                if (zEl) zEl.value = defW.zap;
            }
        });
    }
    document.getElementById('closeSettingsBtn').addEventListener('click', hideSettingsModal);
    document.getElementById('saveSettingsBtn').addEventListener('click', function() {
        const autoSwChecked = autoSwCheckboxEl ? autoSwCheckboxEl.checked : false;
        const interval = parseInt(document.getElementById('switchInterval').value) || 30;
        if (autoSwChecked && interval < 5) { alert('Минимальный интервал переключения - 5 секунд'); return; }
        autoSwitchEnabled = autoSwChecked;
        if (interval >= 5) switchInterval = interval;

        const refreshMinRaw = parseInt(document.getElementById('refreshInterval').value, 10);
        const refreshMin = isNaN(refreshMinRaw) ? 10 : refreshMinRaw;
        if (refreshMin < 1 || refreshMin > 1440) { alert('Интервал обновления с сервера должен быть от 1 до 1440 минут'); return; }
        refreshInterval = refreshMin * 60;

        const oldLimit = blockLimit;
        let newLimit = parseInt(document.getElementById('blockLimit').value);
        if (isNaN(newLimit)) newLimit = 20;
        blockLimit = Math.min(200, Math.max(1, newLimit));
        const limitChanged = (blockLimit !== oldLimit);

        folderNames[0] = document.getElementById('lineName0').value.trim();
        folderNames[1] = document.getElementById('lineName1').value.trim();
        folderNames[2] = document.getElementById('lineName2').value.trim();
        // Веса условных окон синхронизируются с сервера/админки и не перезаписываются локально при сохранении настроек

        fontSizes.dateTitle = parseInt(document.getElementById('fontDateTitle').value) || 20;
        fontSizes.weekday = parseInt(document.getElementById('fontWeekday').value) || 18;
        fontSizes.lineName = parseInt(document.getElementById('fontLineName').value) || 14;
        fontSizes.countValue = parseInt(document.getElementById('fontCountValue').value) || 18;
        applyFontSizes();

        folderPatterns[0] = document.getElementById('folderPattern0').value.trim();
        folderPatterns[1] = document.getElementById('folderPattern1').value.trim();
        folderPatterns[2] = document.getElementById('folderPattern2').value.trim();
        for (let i = 0; i < FOLDER_COUNT; i++) {
            if (folderPatterns[i]) {
                const resolved = resolvePath(folderPatterns[i]);
                if (resolved) folderPaths[i] = resolved;
            }
        }
        if (folderPatterns[activeIndex]) {
            currentDirectory = folderPaths[activeIndex] || '';
        }

        showChart = document.getElementById('showChartCheckbox').checked;
        applyChartVisibility();
        if (showChart && currentBlocks && currentBlocks.length > 0) {
            prepareChartDataFromBlocks(currentBlocks);
        }

        const autoScrollCbSave = document.getElementById('autoScrollTilesCheckbox');
        if (autoScrollCbSave) autoScrollTiles = autoScrollCbSave.checked;

        const notifyCbSave = document.getElementById('notifyNewDaysCheckbox');
        if (notifyCbSave) notifyNewDays = notifyCbSave.checked;

        const ydEnSave = document.getElementById('yandexDiskEnabledCheckbox');
        if (ydEnSave) yandexDiskEnabled = ydEnSave.checked;
        const ydTokSave = document.getElementById('yandexTokenInput');
        if (ydTokSave) {
            const rawT = ydTokSave.value.trim();
            yandexToken = rawT || DEFAULT_YANDEX_TOKEN;
        }

        const wantDark = document.getElementById('darkThemeCheckbox').checked;
        const curTheme = document.documentElement.getAttribute('data-theme') || 'light';
        const wantTheme = wantDark ? 'dark' : 'light';
        if (wantTheme !== curTheme) applyTheme(wantTheme);

        const lowSpecCbSave = document.getElementById('lowSpecModeCheckbox');
        if (lowSpecCbSave && typeof window.applyLowSpecMode === 'function') {
            window.applyLowSpecMode(lowSpecCbSave.checked, true);
        }
        if (window.isDesktopApp && window.isDesktopApp() && typeof window.desktopSaveSettingsPatch === 'function') {
            const deskPatch = {};
            const trayCb = document.getElementById('desktopMinimizeToTrayCheckbox');
            if (trayCb) deskPatch.minimizeToTray = !!trayCb.checked;
            const gpuCb = document.getElementById('desktopDisableGpuCheckbox');
            if (gpuCb) deskPatch.disableGpuAcceleration = !!gpuCb.checked;
            const dSrvInp = document.getElementById('desktopServerUrlInput');
            if (dSrvInp) deskPatch.serverUrl = (dSrvInp.value || '').trim();
            window.desktopSaveSettingsPatch(deskPatch);
        }



        let newScale = parseInt(document.getElementById('scalePercent').value);
        if (isNaN(newScale)) newScale = 100;
        newScale = Math.min(200, Math.max(50, newScale));
        scalePercent = newScale;
        applyScale();

        saveAllSettings();
        uploadConfigToYandexDisk();
        hideSettingsModal();

        // Если активная линия осталась без названия — переключаемся на первую настроенную
        const prevActive = activeIndex;
        const wasValid = isFolderConfigured(activeIndex);
        ensureActiveIndexValid();
        updateActiveDisplay();

        const configuredNow = getConfiguredIndexes();
        if (configuredNow.length === 0) {
            // Ни одной линии с названием — показывать нечего
            currentBlocks = [];
            chartData = [];
            document.getElementById('blocksGrid').innerHTML =
                '<div class="status-message">Нет линий с названием. Укажите название хотя бы одной линии в настройках.</div>';
            updateChart();
        } else if (!wasValid || prevActive !== activeIndex) {
            if (blocksByFolder[activeIndex]) {
                currentBlocks = blocksByFolder[activeIndex];
                displayBlocks(currentBlocks);
                prepareChartDataFromBlocks(currentBlocks);
            }
        } else if (currentBlocks && currentBlocks.length > 0) {
            // Название могло измениться — обновляем подписи у уже загруженных блоков
            const nm = getLineName(activeIndex);
            currentBlocks.forEach(b => { b.lineName = nm; });
            if (blocksByFolder[activeIndex]) {
                blocksByFolder[activeIndex].forEach(b => { b.lineName = nm; });
            }
            displayBlocks(currentBlocks);
            prepareChartDataFromBlocks(currentBlocks);
        }
        // Перезапускаем таймеры с новыми интервалами
        restartSwitchTimer();
        startRefreshTimer();
        updateStatus(configuredNow.length === 0 ? 'Настройки сохранены. Нет линий с названием.' : 'Настройки сохранены');

        // Линии, которые только что получили название, ещё не сканировались — загружаем
        if (limitChanged || configuredNow.some(i => !blocksByFolder[i])) {
            refreshAllFolders();
        } else if (autoScrollTiles) {
            scheduleAutoScrollToPriorityBlock(250);
        }
    });

    document.getElementById('scaleDecBtn').addEventListener('click', function() {
        let val = parseInt(document.getElementById('scalePercent').value) || 100;
        val = Math.max(50, val - 1);
        document.getElementById('scalePercent').value = val;
    });
    document.getElementById('scaleIncBtn').addEventListener('click', function() {
        let val = parseInt(document.getElementById('scalePercent').value) || 100;
        val = Math.min(200, val + 1);
        document.getElementById('scalePercent').value = val;
    });



    document.getElementById('refreshChartBtn').addEventListener('click', function() {
        refreshData();
    });
    document.getElementById('zoomInBtn').addEventListener('click', zoomIn);
    document.getElementById('zoomOutBtn').addEventListener('click', zoomOut);
    document.getElementById('resetZoomBtn').addEventListener('click', resetZoom);

    window.addEventListener('click', function(e) {
        if (e.target.id === 'fileManager') hideFileManager();
        if (e.target.id === 'filesModal') hideFilesModal();
        if (e.target.id === 'settingsModal') hideSettingsModal();
        if (e.target.id === 'globalSearchModal') hideGlobalSearchModal();
        if (e.target.id === 'barcodeGenModal') hideBarcodeGenModal();
        if (e.target.id === 'feedbackModal') hideFeedbackModal();
    });

    window.addEventListener('resize', function() {
        if (typeof fitBroadcastBannerMediaToViewport === 'function') {
            fitBroadcastBannerMediaToViewport();
        }
        if (productionChart) {
            setTimeout(() => { productionChart.resize(); updateChart(); }, 100);
        }
    });

    if (window.AndroidApp && typeof window.AndroidApp.markUiHealthy === 'function') {
        try { window.AndroidApp.markUiHealthy(); } catch (e) {}
    }
}

