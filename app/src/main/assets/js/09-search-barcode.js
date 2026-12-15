// ==================== ГЛОБАЛЬНЫЙ ПОИСК ЗАКАЗА ПО ВСЕМ ДАТАМ И ЛИНИЯМ ====================
let lastGlobalSearchMatches = [];

function showGlobalSearchModal() {
    initBarcodeScanButtons();
    const modal = document.getElementById('globalSearchModal');
    if (!modal) return;
    modal.style.display = 'block';
    updateBodyScrollLock();
    const inp = document.getElementById('globalOrderSearchInput');
    if (inp) {
        if (!isTvMode()) setTimeout(() => inp.focus(), 60);
        runGlobalOrderSearch(inp.value);
    }
}

function hideGlobalSearchModal() {
    const modal = document.getElementById('globalSearchModal');
    if (modal) modal.style.display = 'none';
    updateBodyScrollLock();
}

function runGlobalOrderSearch(rawQuery) {
    const q = String(rawQuery || '').trim();
    const qLow = q.toLowerCase();
    const statusEl = document.getElementById('globalOrderSearchStatus');
    const resultsEl = document.getElementById('globalOrderSearchResults');
    const openAllBtn = document.getElementById('openGlobalAllBtn');
    lastGlobalSearchMatches = [];

    if (!q || q.length < 2) {
        if (statusEl) statusEl.textContent = 'Введите минимум 2 символа номера заказа для поиска по всем линиям и сменам';
        if (resultsEl) resultsEl.innerHTML = '';
        if (openAllBtn) openAllBtn.style.display = 'none';
        return;
    }

    const matches = [];
    const configured = getConfiguredIndexes();
    const lineIndices = configured.length > 0 ? configured : [activeIndex];

    for (const idx of lineIndices) {
        const blocks = blocksByFolder[idx];
        if (!Array.isArray(blocks) || blocks.length === 0) continue;
        const lName = getLineName(idx) || ('Линия ' + (idx + 1));

        for (const block of blocks) {
            if (!block || !Array.isArray(block.processed_files)) continue;
            const bDate = getBlockDate(block);
            const ts = bDate ? bDate.getTime() : 0;

            for (const file of block.processed_files) {
                const matchedOrders = getMatchingOrdersForFile(file, qLow);
                const nameHit = String(file.filename || '').toLowerCase().includes(qLow);
                if (matchedOrders.length > 0 || nameHit) {
                    matches.push({
                        lineIdx: idx,
                        lineName: block.lineName || lName,
                        block: block,
                        file: file,
                        matchedOrders: matchedOrders,
                        ts: ts
                    });
                }
            }
        }
    }

    // Сначала самые свежие смены
    matches.sort((a, b) => (b.ts - a.ts) || a.lineName.localeCompare(b.lineName, 'ru'));
    lastGlobalSearchMatches = matches;

    if (matches.length === 0) {
        if (statusEl) statusEl.textContent = 'Заказ «' + q + '» не найден в загруженных сменах';
        if (resultsEl) resultsEl.innerHTML = '<div style="padding:1rem; text-align:center; color:var(--text-muted);">Совпадений не найдено</div>';
        if (openAllBtn) openAllBtn.style.display = 'none';
        return;
    }

    if (statusEl) {
        statusEl.textContent = 'Найдено файлов с заказом «' + q + '»: ' + matches.length + ' — нажмите на любой для просмотра чертежей';
    }
    if (openAllBtn) {
        openAllBtn.style.display = matches.length > 1 ? 'inline-block' : 'none';
        openAllBtn.textContent = 'Все (' + matches.length + ')';
    }

    const formatCleanFileName = (raw) => String(raw || '').trim().replace(/\.csv$/i, '').replace(/_/g, ' ').replace(/\s{2,}/g, ' ').trim();
    let resHtml = '';
    matches.forEach((m, idx) => {
        resHtml += '<div class="file-item" data-global-idx="' + idx + '">';
        resHtml += '<div class="file-item-top">';
        resHtml += '<strong>' + escapeHtmlSimple(formatCleanFileName(m.file.filename)) + '</strong>';
        resHtml += '<span class="file-open-hint">Чертеж</span>';
        resHtml += '</div>';
        resHtml += '<div class="file-counts">';
        resHtml += '<span class="count-badge badge-line">' + escapeHtmlSimple(m.lineName) + '</span>';
        resHtml += '<span class="count-badge badge-date">' + escapeHtmlSimple(m.block.folder_name || '') + ' ' + escapeHtmlSimple(m.block.day_night || '') + '</span>';
        if (m.matchedOrders.length > 0) {
            resHtml += '<span class="order-match-badge">Заказ: ' + escapeHtmlSimple(m.matchedOrders.slice(0, 4).join(', ')) + '</span>';
        }
        resHtml += '</div></div>';
    });

    resultsEl.innerHTML = resHtml;

    resultsEl.querySelectorAll('.file-item[data-global-idx]').forEach(el => {
        el.addEventListener('click', function() {
            const idx = parseInt(this.getAttribute('data-global-idx'), 10);
            const m = lastGlobalSearchMatches[idx];
            if (m) {
                const title = 'Заказ ' + q + ' • ' + (m.block.folder_name || '') + ' (' + m.lineName + ')';
                openFilesInVisualizer(m.block, [m.file], q, title);
            }
        });
    });
}

async function openAllGlobalMatchesInVisualizer() {
    if (!lastGlobalSearchMatches || lastGlobalSearchMatches.length === 0) return;
    const q = (document.getElementById('globalOrderSearchInput')?.value || '').trim();
    const statusEl = document.getElementById('globalOrderSearchStatus');
    const prevStatus = statusEl ? statusEl.textContent : '';
    if (statusEl) statusEl.textContent = 'Загрузка всех найденных файлов (' + lastGlobalSearchMatches.length + ')...';

    try {
        const filesPayload = [];
        let lastErrMsg = '';
        for (const m of lastGlobalSearchMatches) {
            try {
                const content = await fetchCsvContentForFile(m.block, m.file, true, (msg) => {
                    if (statusEl) statusEl.textContent = msg;
                });
                if (content) {
                    const labelName = (m.block.folder_name ? (m.block.folder_name + ' / ') : '') + (m.file.filename || 'file.csv');
                    const mLineName = m.lineName || ((typeof getLineName === 'function' && typeof m.lineIndex === 'number') ? getLineName(m.lineIndex) : '');
                    const mFolderPath = (m.block && (m.block.source_path || m.block.folder_path || m.block.path)) || '';
                    const mIsLam = !!(
                        (m.block && (m.block.is_laminated === true || m.block.isLaminated === true))
                        || /(ламинац|ламинир|laminat|laminac)/i.test([mLineName, mFolderPath, m.block && m.block.folder_name].filter(Boolean).join('/'))
                    );
                    filesPayload.push({
                        name: labelName,
                        content: content,
                        path: (m.file && (m.file.path || m.file.file_path)) || mFolderPath,
                        isLaminated: mIsLam
                    });
                }
            } catch (e) {
                lastErrMsg = e.message || String(e);
            }
        }
        if (filesPayload.length === 0) {
            throw new Error(lastErrMsg || 'Не удалось загрузить файлы раскроя');
        }
        const curTheme = document.documentElement.getAttribute('data-theme') || 'light';
        const curServerUrl = (window.AndroidApp && typeof window.AndroidApp.getServerUrl === 'function')
            ? (window.AndroidApp.getServerUrl() || '') : '';
        launchVisualizerPayload({
            type: 'LOAD_CSV_DATA',
            files: filesPayload,
            initialQuery: q,
            title: 'Заказ ' + q + ' (все найденные)',
            embedded: true,
            theme: curTheme,
            holidayTheme: (typeof currentHolidayRaw !== 'undefined' && currentHolidayRaw) ? currentHolidayRaw : 'none',
            effectiveHolidayTheme: (typeof currentHolidayEffective !== 'undefined' && currentHolidayEffective) ? currentHolidayEffective : 'none',
            newYearTheme: (typeof newYearActive !== 'undefined') ? !!newYearActive : false,
            yandexToken: (typeof getEffectiveYandexToken === 'function') ? getEffectiveYandexToken() : '',
            serverUrl: curServerUrl
        });
    } catch (e) {
        alert(e.message || 'Ошибка открытия чертежей');
    } finally {
        if (statusEl) statusEl.textContent = prevStatus;
    }
}


// ==================== ГЕНЕРАТОР ШТРИХ-КОДА CODE 128 (ОФЛАЙН SVG) ====================
const CODE128_PATTERNS = [
    '212222','222122','222221','121223','121322','131222','122213','122312','132212','221213',
    '221312','231212','112232','122132','122231','113222','123122','123221','223211','221132',
    '221231','213212','223112','312131','311222','321122','321221','312212','322112','322211',
    '212123','212321','232121','111323','131123','131321','112313','132113','132311','211313',
    '231113','231311','112133','112331','132131','113123','113321','133121','313121','211331',
    '231131','213113','213311','213131','311123','311321','331121','312113','312311','332111',
    '314111','221411','431111','111224','111422','121124','121421','141122','141221','112214',
    '112412','122114','122411','142112','142211','241211','221114','413111','241112','134111',
    '111242','121142','121241','114212','124112','124211','411212','421112','421211','212141',
    '214121','412121','111143','111341','131141','114113','114311','411113','411311','113141',
    '114131','311141','411131','211412','211214','211232','2331112'
];

function charToWin1251Byte(ch) {
    const cp = ch.charCodeAt(0);
    if (cp >= 0x0410 && cp <= 0x044F) return cp - 0x0410 + 192;
    if (cp === 0x0401) return 168;
    if (cp === 0x0451) return 184;
    return -1;
}

function buildCode128Svg(text, barHeight = 76) {
    const str = String(text || '').trim();
    if (!str) return '';
    const codes = [104]; // Start Code B
    for (let i = 0; i < str.length; i++) {
        const cp = str.charCodeAt(i);
        if (cp >= 32 && cp <= 126) {
            codes.push(cp - 32);
        } else {
            const b = charToWin1251Byte(str[i]);
            if (b >= 160 && b <= 254) {
                codes.push(100); // FNC4 (+128 shift)
                codes.push((b - 128) - 32);
            }
        }
    }
    if (codes.length <= 1) return '';

    let sum = codes[0];
    for (let i = 1; i < codes.length; i++) {
        sum += codes[i] * i;
    }
    codes.push(sum % 103);
    codes.push(106); // Stop

    const quiet = 10;
    const modW = 2;
    let x = quiet * modW;
    let rects = '';

    for (let ci = 0; ci < codes.length; ci++) {
        const pat = CODE128_PATTERNS[codes[ci]];
        if (!pat) continue;
        for (let pi = 0; pi < pat.length; pi++) {
            const w = parseInt(pat[pi], 10) * modW;
            if (pi % 2 === 0) {
                rects += '<rect x="' + x + '" y="0" width="' + w + '" height="' + barHeight + '" fill="#000000"/>';
            }
            x += w;
        }
    }
    const totalW = x + quiet * modW;
    return '<svg xmlns="http://www.w3.org/2000/svg" viewBox="0 0 ' + totalW + ' ' + barHeight + '" shape-rendering="crispEdges" role="img" aria-label="' + escapeHtmlSimple(str) + '">' +
           '<rect x="0" y="0" width="' + totalW + '" height="' + barHeight + '" fill="#ffffff"/>' +
           rects + '</svg>';
}

const bcGenState = { type: 'C', sub: '', item: '1' };

function getBcGenTypeLabel(t) {
    if (t === 'P') return 'Рама';
    if (t === 'I') return 'Импост';
    return 'Створка';
}

function updateGlobalBarcodeGenerator() {
    const orderInp = document.getElementById('bcGenOrderInput');
    const itemInp = document.getElementById('bcGenItemInput');
    const subRow = document.getElementById('bcGenSubRow');
    const previewBox = document.getElementById('bcGenPreviewBox');
    const svgWrap = document.getElementById('bcGenSvgContainer');
    const codeEl = document.getElementById('bcGenCodeText');
    if (!orderInp || !previewBox || !svgWrap || !codeEl) return;

    if (subRow) {
        subRow.style.display = (bcGenState.type === 'P') ? 'none' : 'flex';
    }

    const orderVal = String(orderInp.value || '').trim().replace(/\s+/g, '');
    const itemVal = String((itemInp ? itemInp.value : bcGenState.item) || '1').trim().replace(/\s+/g, '') || '1';
    if (!orderVal) {
        previewBox.style.display = 'none';
        svgWrap.innerHTML = '';
        codeEl.textContent = '';
        return;
    }

    const prefix = bcGenState.type === 'P' ? 'P' : (bcGenState.type + (bcGenState.sub || ''));
    const fullCode = prefix + '/' + orderVal + '/' + itemVal;
    const svg = buildCode128Svg(fullCode, 76);
    if (!svg) {
        previewBox.style.display = 'none';
        return;
    }
    svgWrap.innerHTML = svg;
    codeEl.textContent = fullCode;
    previewBox.dataset.code = fullCode;
    previewBox.dataset.title = getBcGenTypeLabel(bcGenState.type) + ' • Заказ ' + orderVal + ' / изд. ' + itemVal;
    previewBox.style.display = 'block';
}

function openBarcodeZoomModal(codeText, titleText) {
    const modal = document.getElementById('barcodeZoomModal');
    const titleEl = document.getElementById('bcZoomTitle');
    const svgWrap = document.getElementById('bcZoomSvgContainer');
    const codeEl = document.getElementById('bcZoomCodeText');
    if (!modal || !svgWrap || !codeText) return;
    if (titleEl) titleEl.textContent = titleText || 'Штрих-код';
    svgWrap.innerHTML = buildCode128Svg(codeText, 110);
    if (codeEl) codeEl.textContent = codeText;
    modal.classList.add('open');
    if (typeof updateBodyScrollLock === 'function') updateBodyScrollLock();
}

function showBarcodeGenModal() {
    const modal = document.getElementById('barcodeGenModal');
    if (!modal) return;
    modal.style.display = 'block';
    updateBodyScrollLock();
    const orderInp = document.getElementById('bcGenOrderInput');
    const searchVal = (document.getElementById('globalOrderSearchInput')?.value || '').trim();
    if (orderInp && searchVal && !orderInp.value.trim()) {
        orderInp.value = searchVal;
    }
    updateGlobalBarcodeGenerator();
    if (orderInp && !isTvMode()) setTimeout(() => orderInp.focus(), 60);
}

function hideBarcodeGenModal() {
    const modal = document.getElementById('barcodeGenModal');
    if (modal) modal.style.display = 'none';
    updateBodyScrollLock();
}

function closeBarcodeZoomModal() {
    const modal = document.getElementById('barcodeZoomModal');
    if (modal) modal.classList.remove('open');
    if (typeof updateBodyScrollLock === 'function') updateBodyScrollLock();
}

window.closeTopModalIfOpen = function() {
    if (isTvMode() && typeof showTvRemoteHintTemporarily === 'function') {
        showTvRemoteHintTemporarily();
    }
    if (isTvMode() && document.activeElement) {
        const tag = (document.activeElement.tagName || '').toUpperCase();
        if (tag === 'INPUT' || tag === 'TEXTAREA') {
            const typ = (document.activeElement.type || '').toLowerCase();
            if (typ !== 'checkbox' && typ !== 'button' && typ !== 'submit') {
                document.activeElement.blur();
                if (window.AndroidApp && typeof window.AndroidApp.hideSoftKeyboard === 'function') {
                    try { window.AndroidApp.hideSoftKeyboard(); } catch (e) {}
                }
                return true;
            }
        }
    }
    if (typeof dismissActiveTvBroadcastOverlay === 'function' && dismissActiveTvBroadcastOverlay()) { return true; }
    const obMod = document.getElementById('onboardingModal');
    if (obMod && obMod.style.display === 'block') { finishOnboardingModal(); return true; }
    const pinMod = document.getElementById('devPinModal');
    if (pinMod && pinMod.style.display === 'block') { hideDevPinModal(); return true; }
    const ntfMod = document.getElementById('notificationsModal');
    if (ntfMod && ntfMod.style.display === 'block') { hideNotificationsModal(); return true; }
    const fbMod = document.getElementById('feedbackModal');
    if (fbMod && fbMod.style.display === 'block') { hideFeedbackModal(); return true; }
    const bcZoom = document.getElementById('barcodeZoomModal');
    if (bcZoom && bcZoom.classList.contains('open')) { closeBarcodeZoomModal(); return true; }
    const bcGen = document.getElementById('barcodeGenModal');
    if (bcGen && bcGen.style.display === 'block') { hideBarcodeGenModal(); return true; }
    const gs = document.getElementById('globalSearchModal');
    if (gs && gs.style.display === 'block') { hideGlobalSearchModal(); return true; }
    const fm = document.getElementById('fileManager');
    if (fm && fm.style.display === 'block') { hideFileManager(); return true; }
    const flm = document.getElementById('filesModal');
    if (flm && flm.style.display === 'block') { hideFilesModal(); return true; }
    const sm = document.getElementById('settingsModal');
    if (sm && sm.style.display === 'block') { hideSettingsModal(); return true; }
    return false;
};

// ==================== СКАНЕР ШТРИХ-КОДОВ ====================
function extractOrderFromBarcode(rawText) {
    const s = String(rawText || '').trim();
    if (!s) return { order: '', isProfileBarcode: false };

    // Левый длинный штрих-код профиля вида "000000000GZ 70/80045700137600" (без номера заказа)
    if (/^0{5,}/.test(s) && /\d{12}$/.test(s)) {
        return { order: '', isProfileBarcode: true };
    }

    // Правый верхний штрих-код этикетки вида "C1/18467/8", "P/34930/1", "I2/34419/2"
    if (s.includes('/')) {
        const parts = s.split('/').map(p => p.trim()).filter(Boolean);
        if (parts.length >= 2 && /\d{3,}/.test(parts[1])) {
            return { order: parts[1], isProfileBarcode: false };
        }
    }

    // Чистый номер заказа или произвольный код
    return { order: s, isProfileBarcode: false };
}

window.__onBarcodeScanned = function(target, rawText) {
    const parsed = extractOrderFromBarcode(rawText);

    if (parsed.isProfileBarcode) {
        const msg = 'Считан штрих-код профиля — наведите на правый верхний штрих-код (вида C1/18467/8)';
        if (target === 'date') {
            const st = document.getElementById('orderSearchStatus');
            if (st) st.textContent = msg;
        } else {
            const st = document.getElementById('globalOrderSearchStatus');
            if (st) st.textContent = msg;
        }
        return;
    }

    const orderNo = parsed.order;
    if (!orderNo) return;

    if (target === 'date' && currentModalBlock) {
        currentFilesModalMode = 'files';
        updateReinforcementToggleUi();
        const inp = document.getElementById('orderSearchInput');
        if (inp) inp.value = orderNo;
        renderDateModalFiles(currentModalBlock, orderNo);
    } else {
        const modal = document.getElementById('globalSearchModal');
        if (modal && modal.style.display !== 'block') {
            showGlobalSearchModal();
        }
        const inp = document.getElementById('globalOrderSearchInput');
        if (inp) inp.value = orderNo;
        runGlobalOrderSearch(orderNo);
    }
};

// ==================== ПРОКРУТКА ====================
function scheduleAutoScrollToPriorityBlock(delayMs = 300) {
    if (!autoScrollTiles) return;
    if (typeof isBroadcastBannerVisibleNow === 'function' && isBroadcastBannerVisibleNow()) return;
    if (autoScrollTimerId) {
        clearTimeout(autoScrollTimerId);
        autoScrollTimerId = null;
    }
    autoScrollTimerId = setTimeout(() => {
        autoScrollTimerId = null;
        const bcBlocksScroll = (typeof isBroadcastBannerVisibleNow === 'function' && isBroadcastBannerVisibleNow()) &&
            !(typeof isMobileVersion === 'function' && isMobileVersion());
        if (autoScrollTiles && !isAnyModalOpen() && !bcBlocksScroll) {
            scrollToTodayOrTomorrowBlock();
        }
    }, delayMs);
}

function scrollToTodayOrTomorrowBlock() {
    const isMobNow = (typeof isMobileVersion === 'function') && isMobileVersion();
    if (!isMobNow && typeof isBroadcastBannerVisibleNow === 'function' && isBroadcastBannerVisibleNow()) return;
    const blocks = document.querySelectorAll('.date-block[data-folder]');
    if (blocks.length === 0) return;

    const now = new Date();
    const startOfDay = (d) => new Date(d.getFullYear(), d.getMonth(), d.getDate()).getTime();
    const todayTs = startOfDay(now);
    const tomorrowTs = new Date(now.getFullYear(), now.getMonth(), now.getDate() + 1).getTime();

    let targetBlock = null;

    // Приоритет 1: завтрашний день
    for (const block of blocks) {
        const v = parseInt(block.getAttribute('data-ts'), 10);
        if (!isNaN(v) && startOfDay(new Date(v)) === tomorrowTs) {
            targetBlock = block;
            break;
        }
    }

    // Приоритет 2: если завтрашнего нет — ближайшая будущая дата (послезавтра и далее)
    if (!targetBlock) {
        let bestFutureTs = Infinity;
        blocks.forEach(block => {
            const v = parseInt(block.getAttribute('data-ts'), 10);
            if (!isNaN(v)) {
                const dayTs = startOfDay(new Date(v));
                if (dayTs > tomorrowTs && dayTs < bestFutureTs) {
                    bestFutureTs = dayTs;
                    targetBlock = block;
                }
            }
        });
    }

    // Приоритет 3: если нет ни завтрашней, ни будущей даты — ближайшая прошедшая дата (включая сегодня)
    if (!targetBlock) {
        let bestPastTs = -Infinity;
        blocks.forEach(block => {
            const v = parseInt(block.getAttribute('data-ts'), 10);
            if (!isNaN(v)) {
                const dayTs = startOfDay(new Date(v));
                if (dayTs <= todayTs && dayTs > bestPastTs) {
                    bestPastTs = dayTs;
                    targetBlock = block;
                }
            }
        });
    }

    if (!targetBlock) targetBlock = blocks[blocks.length - 1];

    const rect = targetBlock.getBoundingClientRect();
    const bottomMargin = 20;
    const scrollToY = rect.bottom + window.pageYOffset - window.innerHeight + bottomMargin;
    window.scrollTo({ top: Math.max(0, scrollToY), behavior: 'smooth' });
}

// Ручное обновление активной линии (сразу, без ожидания таймера)
async function refreshData() {
    if (!isFolderConfigured(activeIndex)) {
        updateStatus('Нет активной линии: укажите название линии в настройках', true);
        return false;
    }
    const idx = activeIndex;
    const hasYandex = !!(yandexDiskEnabled && getEffectiveYandexToken());
    let ok = false;

    if (isLocalNetworkAvailable() && await quickProbeLocalServer(2200)) {
        ok = await scanFolderByIndex(idx);
    } else if (isLocalNetworkAvailable() && window.AndroidApp && typeof window.AndroidApp.onServerUnreachable === 'function') {
        window.AndroidApp.onServerUnreachable();
    }

    if (blocksByFolder[idx]) {
        currentBlocks = blocksByFolder[idx];
        displayBlocks(currentBlocks);
        prepareChartDataFromBlocks(currentBlocks);
    }
    if (ok) {
        lastDataSource = 'local';
        updateStatus('Линия ' + lineLabel(idx) + ' обновлена: ' + new Date().toLocaleTimeString('ru-RU'));
    } else {
        const ydOk = hasYandex ? await loadFromYandexDisk(false) : false;
        if (!ydOk) {
            if (blocksByFolder[idx]) {
                updateStatus('Нет связи с сервером — показаны последние данные (от ' + formatCacheTime(lastScanTime[idx]) + ')');
            } else {
                updateStatus('Нет связи с сервером');
            }
        }
    }
    // Сбрасываем счётчик обновления, чтобы следующее автообновление было через полный интервал
    refreshCountdown = refreshInterval;
    updateRefreshCountdownDisplay();
    return ok;
}

