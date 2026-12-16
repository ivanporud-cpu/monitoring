// ==================== МОДАЛКА ФАЙЛОВ, ПОИСК ПО ЗАКАЗУ И ВИЗУАЛИЗАТОР ====================
function escapeHtmlSimple(str) {
    return String(str || '')
        .replace(/&/g, '&amp;')
        .replace(/</g, '&lt;')
        .replace(/>/g, '&gt;')
        .replace(/"/g, '&quot;')
        .replace(/'/g, '&#39;');
}

function extractOrdersFromCsvText(csvText) {
    const orders = new Set();
    if (!csvText) return [];
    const lines = csvText.split(/\r?\n/);
    for (let i = 0; i < lines.length; i++) {
        const line = lines[i];
        if (!line) continue;
        if (line.length < 8 || line.slice(0, 7).toUpperCase() !== 'BARCODE') continue;
        const cols = line.split(';');
        if (cols.length > 7 && cols[7]) {
            const parts = cols[7].trim().split('/');
            if (parts.length > 1 && parts[1].trim()) {
                orders.add(parts[1].trim());
            }
        }
    }
    return Array.from(orders).sort();
}

async function loadYandexPackForBlock(blockData, forceReload = false) {
    if (!blockData || !blockData.pack_id) return null;
    const packId = blockData.pack_id;
    if (!forceReload && yandexPackCache.has(packId)) return yandexPackCache.get(packId);
    if (!yandexDiskEnabled || !getEffectiveYandexToken()) return null;

    const raw = await yandexDownloadText('app:/packs/' + packId + '.json.gz');
    if (!raw) return null;
    const parsed = JSON.parse(raw);
    yandexPackCache.set(packId, parsed);
    return parsed;
}

function findFreshBlockAndFile(oldBlock, oldFile) {
    const targetFolder = String((oldBlock && oldBlock.folder_name) || '').trim().toLowerCase();
    const targetShift = String((oldBlock && oldBlock.day_night) || '').trim().toLowerCase();
    const targetLine = String((oldBlock && oldBlock.lineName) || '').trim().toLowerCase();
    const targetKey = String((oldFile && (oldFile.file_key || oldFile.filename)) || '').replace(/\\/g, '/').toLowerCase();
    const targetBase = baseName(targetKey).toLowerCase();

    const indices = [];
    if (activeIndex >= 0 && activeIndex < FOLDER_COUNT) indices.push(activeIndex);
    for (let i = 0; i < FOLDER_COUNT; i++) {
        if (!indices.includes(i)) indices.push(i);
    }

    let bestBlock = null;
    let bestScore = -1;
    for (const idx of indices) {
        const list = blocksByFolder[idx];
        if (!Array.isArray(list)) continue;
        for (const b of list) {
            if (!b) continue;
            const bf = String(b.folder_name || '').trim().toLowerCase();
            if (bf !== targetFolder) continue;
            let sc = 10;
            if (targetShift && String(b.day_night || '').trim().toLowerCase() === targetShift) sc += 5;
            if (targetLine && String(b.lineName || '').trim().toLowerCase() === targetLine) sc += 8;
            if (b.pack_id) sc += 4;
            if (sc > bestScore) {
                bestScore = sc;
                bestBlock = b;
            }
        }
    }

    if (!bestBlock) return { block: null, file: null };

    let bestFile = null;
    const pfiles = Array.isArray(bestBlock.processed_files) ? bestBlock.processed_files : [];
    for (const f of pfiles) {
        const fk = String(f.file_key || f.filename || '').replace(/\\/g, '/').toLowerCase();
        if (fk === targetKey || (targetBase && baseName(fk).toLowerCase() === targetBase)) {
            bestFile = f;
            break;
        }
    }
    return { block: bestBlock, file: bestFile };
}

async function autoRefreshBaseForMissingDrawing(blockData, statusCallback) {
    if (typeof statusCallback === 'function') {
        statusCallback('База устарела — обновление данных...');
    }
    if (blockData && blockData.pack_id) {
        yandexPackCache.delete(blockData.pack_id);
    }
    csvContentCache.clear();
    shiftReinforcementCache.clear();

    let refreshed = false;
    if (isLocalNetworkAvailable() && await quickProbeLocalServer(1800)) {
        refreshed = await refreshAllFolders(false);
    }
    if (!refreshed && yandexDiskEnabled && getEffectiveYandexToken()) {
        refreshed = await loadFromYandexDisk(false);
    } else if (refreshed && yandexDiskEnabled && getEffectiveYandexToken()) {
        // Если локальный сервер отдал блок без pack_id, а облако доступно — подтянем свежий cache.json при необходимости
        const probe = findFreshBlockAndFile(blockData, null);
        if (!probe.block || !probe.block.pack_id) {
            await loadFromYandexDisk(false);
        }
    }
    return refreshed;
}

async function fetchCsvContentForFile(blockData, fileObj, allowAutoRefresh = true, statusCallback = null, forcePackReload = false) {
    const cacheKey = (blockData && blockData.pack_id ? blockData.pack_id + '|' : '') +
                     (fileObj.file_key || fileObj.file_path || fileObj.filename);
    if (!forcePackReload && csvContentCache.has(cacheKey)) {
        return csvContentCache.get(cacheKey);
    }

    // 1. Если мы сейчас подключены к локальному серверу — пробуем прочитать напрямую
    if (lastDataSource !== 'yandex' && fileObj.file_path) {
        try {
            const resp = await fetchWithTimeout(
                '/api/read-file?path=' + encodeURIComponent(fileObj.file_path),
                {},
                6000
            );
            if (resp.ok) {
                const data = await resp.json();
                if (data && data.content) {
                    csvContentCache.set(cacheKey, data.content);
                    if (!Array.isArray(fileObj.orders)) {
                        fileObj.orders = extractOrdersFromCsvText(data.content);
                    }
                    return data.content;
                }
            }
        } catch (e) {
            // перейдём к резервному чтению из пакета смены
        }
    }

    let packErr = '';
    // 2. Пробуем взять из сжатого пакета смены
    if (blockData && blockData.pack_id) {
        try {
            const pack = await loadYandexPackForBlock(blockData, forcePackReload);
            if (pack && pack.files) {
                const fKey = fileObj.file_key || String(fileObj.filename || '').replace(/\\/g, '/');
                let text = pack.files[fKey] || pack.files[fileObj.filename];
                if (!text) {
                    const targetBase = baseName(fKey).toLowerCase();
                    for (const [k, v] of Object.entries(pack.files)) {
                        if (baseName(k).toLowerCase() === targetBase) {
                            text = v;
                            break;
                        }
                    }
                }
                if (text) {
                    csvContentCache.set(cacheKey, text);
                    if (!Array.isArray(fileObj.orders)) {
                        fileObj.orders = extractOrdersFromCsvText(text);
                    }
                    return text;
                }
                packErr = 'Чертёж не найден в текущей базе';
            }
        } catch (e) {
            packErr = e.message || String(e);
            console.warn('Не удалось прочитать пакет смены:', e);
        }
    } else {
        packErr = 'Чертежи для этой смены ещё не обновлены';
    }

    // 3. Последняя попытка — локальный сервер (если сервер снова в сети)
    if (lastDataSource === 'yandex' && fileObj.file_path) {
        try {
            const resp = await fetchWithTimeout(
                '/api/read-file?path=' + encodeURIComponent(fileObj.file_path),
                {},
                4000
            );
            if (resp.ok) {
                const data = await resp.json();
                if (data && data.content) {
                    csvContentCache.set(cacheKey, data.content);
                    if (!Array.isArray(fileObj.orders)) {
                        fileObj.orders = extractOrdersFromCsvText(data.content);
                    }
                    return data.content;
                }
            }
        } catch (e) {}
    }

    // 4. Автообновление базы данных, если чертёж не найден (например, на сервере уже прошло обновление)
    if (allowAutoRefresh) {
        try {
            await autoRefreshBaseForMissingDrawing(blockData, statusCallback);
            const fresh = findFreshBlockAndFile(blockData, fileObj);
            const nextBlock = fresh.block || blockData;
            const nextFile = fresh.file || fileObj;

            // Обновляем открытое модальное окно, если оно показывало эту смену
            if (fresh.block && currentModalBlock &&
                String(currentModalBlock.folder_name || '').toLowerCase() === String(fresh.block.folder_name || '').toLowerCase()) {
                currentModalBlock = fresh.block;
            }

            if (typeof statusCallback === 'function') {
                statusCallback('Повторная загрузка чертежа...');
            }
            return await fetchCsvContentForFile(nextBlock, nextFile, false, statusCallback, true);
        } catch (retryErr) {
            packErr = (retryErr && retryErr.message) ? retryErr.message : packErr;
        }
    }

    throw new Error(packErr || 'Не удалось загрузить чертёж');
}

function getMatchingOrdersForFile(fileObj, query) {
    if (!query) return [];
    const q = query.trim().toLowerCase();
    if (!q || !Array.isArray(fileObj.orders)) return [];
    return fileObj.orders.filter(o => String(o).toLowerCase().includes(q));
}

function getFilteredModalFiles(blockData, query) {
    const files = (blockData && Array.isArray(blockData.processed_files)) ? blockData.processed_files : [];
    const q = String(query || '').trim().toLowerCase();
    if (!q) return files;
    return files.filter(f => {
        if (String(f.filename || '').toLowerCase().includes(q)) return true;
        return getMatchingOrdersForFile(f, q).length > 0;
    });
}

async function ensureOrdersIndexedForBlock(blockData) {
    const files = (blockData && Array.isArray(blockData.processed_files)) ? blockData.processed_files : [];
    const missing = files.filter(f => !Array.isArray(f.orders));
    if (missing.length === 0 || isIndexingModalOrders) return;

    isIndexingModalOrders = true;
    const statusEl = document.getElementById('orderSearchStatus');
    if (statusEl) statusEl.textContent = 'Индексация заказов по всем файлам смены (0/' + missing.length + ')...';

    try {
        const diskIdxKey = 'orders_idx|' + getReinforcementCacheKey(blockData);
        if (window.isDesktopApp && window.isDesktopApp() && typeof window.desktopDiskCacheGet === 'function') {
            const diskMap = await window.desktopDiskCacheGet(diskIdxKey);
            if (diskMap && typeof diskMap === 'object') {
                for (const f of missing) {
                    const fk = f.file_key || f.file_path || f.filename;
                    if (fk && Array.isArray(diskMap[fk])) {
                        f.orders = diskMap[fk];
                    }
                }
            }
        }

        const stillMissing = files.filter(f => !Array.isArray(f.orders));
        if (stillMissing.length > 0) {
            // Если есть пакет на Яндекс Диске и мы не в локальной сети — одним запросом загрузим все файлы смены
            if (lastDataSource === 'yandex' && blockData.pack_id) {
                await loadYandexPackForBlock(blockData);
            }

            let done = 0;
            for (const f of stillMissing) {
                try {
                    const txt = await fetchCsvContentForFile(blockData, f);
                    f.orders = extractOrdersFromCsvText(txt);
                } catch (e) {
                    f.orders = [];
                }
                done++;
                if (statusEl && currentModalBlock === blockData) {
                    statusEl.textContent = 'Индексация заказов (' + done + '/' + stillMissing.length + ')...';
                }
            }

            if (window.isDesktopApp && window.isDesktopApp() && typeof window.desktopDiskCacheSet === 'function') {
                const outMap = {};
                for (const f of files) {
                    const fk = f.file_key || f.file_path || f.filename;
                    if (fk && Array.isArray(f.orders)) outMap[fk] = f.orders;
                }
                window.desktopDiskCacheSet(diskIdxKey, outMap);
            }
        }
    } finally {
        isIndexingModalOrders = false;
        if (currentModalBlock === blockData) {
            const q = (document.getElementById('orderSearchInput')?.value || '').trim();
            renderDateModalFiles(blockData, q);
        }
    }
}

// ==================== АРМИРОВАНИЕ НА СМЕНУ (ТЕЛЕФОНЫ, IPHONE И WINDOWS) ====================
function isPhoneOnlyMode() {
    return !isTvMode();
}

function normalizeReinforcementKey(article) {
    return String(article || '').trim().toUpperCase().replace(/\s+/g, ' ').replace(/Х/g, 'X');
}

function parseReinforcementFromCsvText(csvText, accMap) {
    if (!csvText || !accMap) return;
    const lines = String(csvText).split(/\r?\n/);
    for (let i = 0; i < lines.length; i++) {
        const rawLine = lines[i];
        if (!rawLine) continue;
        const trimmed = rawLine.trim();
        if (trimmed.length < 8 || trimmed.slice(0, 7).toUpperCase() !== 'BARCODE') continue;

        const delim = trimmed.includes(';') ? ';' : ',';
        const cols = trimmed.split(delim);
        if (cols.length <= 12) continue;

        const col1 = (cols[1] || '').trim();
        const col7 = (cols[7] || '').trim();
        if (!col7 && (col1 === '0' || !col1)) continue;

        const lenStr = (cols[11] || '').trim();
        const artRaw = (cols[12] || '').trim();
        if (!artRaw || artRaw === '0' || artRaw === '-' || !lenStr) continue;

        const lenMm = parseFloat(lenStr.replace(',', '.'));
        if (!isFinite(lenMm) || lenMm <= 0) continue;

        const key = normalizeReinforcementKey(artRaw);
        if (!key) continue;

        let entry = accMap.get(key);
        if (!entry) {
            entry = { key: key, article: artRaw, totalMm: 0, pieces: 0 };
            accMap.set(key, entry);
        }
        entry.totalMm += lenMm;
        entry.pieces += 1;
    }
}

function buildReinforcementItemsFromMap(accMap) {
    const items = [];
    for (const entry of accMap.values()) {
        const roundedMm = Math.round(entry.totalMm * 10) / 10;
        const bars = Math.ceil(roundedMm / REINFORCEMENT_BAR_LENGTH_MM);
        items.push({
            key: entry.key,
            article: entry.article,
            totalMm: roundedMm,
            totalMeters: roundedMm / 1000,
            pieces: entry.pieces,
            bars: bars
        });
    }
    items.sort((a, b) => (b.bars - a.bars) || (b.totalMm - a.totalMm) || a.article.localeCompare(b.article, 'ru', { numeric: true }));
    return items;
}

function getReinforcementCacheKey(blockData) {
    const allFiles = (blockData && Array.isArray(blockData.processed_files)) ? blockData.processed_files : [];
    if (blockData && blockData.pack_id) {
        return 'pack|' + blockData.pack_id + '|' + allFiles.length;
    }
    return 'dir|' + (blockData?.sourcePath || '') + '|' + (blockData?.folder_name || '') + '|' + (blockData?.day_night || '') + '|' + allFiles.length;
}

function updateReinforcementToggleUi() {
    const btn = document.getElementById('toggleReinforcementBtn');
    const oversizeBtn = document.getElementById('openOversizeInVisualizerBtn');
    const searchInp = document.getElementById('orderSearchInput');
    const isReinf = currentFilesModalMode === 'reinforcement';
    const allFiles = (currentModalBlock && Array.isArray(currentModalBlock.processed_files)) ? currentModalBlock.processed_files : [];

    if (oversizeBtn) {
        oversizeBtn.disabled = allFiles.length === 0;
    }
    if (btn) {
        btn.disabled = allFiles.length === 0;
        btn.classList.toggle('active', isReinf);
        btn.textContent = isReinf ? '← К файлам' : '🔩 Армирование';
    }
    if (searchInp) {
        searchInp.placeholder = isReinf
            ? 'Поиск по артикулу армирования...'
            : 'Поиск по номеру заказа за всю дату (напр. 28775)...';
    }
}

function renderReinforcementList(cachedObj, query) {
    const listDiv = document.getElementById('filesList');
    const statusEl = document.getElementById('orderSearchStatus');
    const items = (cachedObj && Array.isArray(cachedObj.items)) ? cachedObj.items : [];
    const qRaw = String(query || '').trim();
    const qNorm = normalizeReinforcementKey(qRaw);

    const filtered = qNorm
        ? items.filter(it => it.key.includes(qNorm) || String(it.article).toLowerCase().includes(qRaw.toLowerCase()))
        : items;

    const totalBars = filtered.reduce((acc, it) => acc + (it.bars || 0), 0);
    const totalMeters = filtered.reduce((acc, it) => acc + (it.totalMeters || 0), 0);

    if (statusEl) {
        const failNote = cachedObj && cachedObj.failedCount > 0
            ? (' (не прочитано файлов: ' + cachedObj.failedCount + ')')
            : '';
        if (qRaw) {
            statusEl.textContent = 'Найдено артикулов: ' + filtered.length + ' из ' + items.length + ' • Хлыст 6 м' + failNote;
        } else {
            statusEl.textContent = 'Армирование на всю смену (хлыст 6 м, неполный хлыст округлён вверх)' + failNote;
        }
    }

    if (items.length === 0) {
        listDiv.innerHTML = '<div style="padding:1rem; text-align:center; color:var(--text-muted);">Данные об армировании в файлах этой смены не найдены</div>';
        return;
    }

    if (filtered.length === 0) {
        listDiv.innerHTML = '<div style="padding:1rem; text-align:center; color:var(--text-muted);">Артикул «' + escapeHtmlSimple(qRaw) + '» не найден</div>';
        return;
    }

    let htmlOut = '<div class="reinf-summary">' +
        '<span>Артикулов: <strong>' + filtered.length + '</strong></span>' +
        '<span>Всего: <strong>' + totalMeters.toFixed(2) + ' м</strong></span>' +
        '<span>Итого: <strong>' + totalBars + ' хл.</strong></span>' +
        '</div>';

    for (const it of filtered) {
        htmlOut += '<div class="reinf-item">' +
            '<div class="reinf-item-left">' +
                '<div class="reinf-article">' + escapeHtmlSimple(it.article) + '</div>' +
                '<div class="reinf-meta">' + it.totalMeters.toFixed(2) + ' м • ' + it.pieces + ' загот.</div>' +
            '</div>' +
            '<div class="reinf-bars-badge">' + it.bars + ' хл.</div>' +
        '</div>';
    }

    listDiv.innerHTML = htmlOut;
}

async function showShiftReinforcementView(blockData, query = '') {
    if (!blockData || !isPhoneOnlyMode()) return;
    currentFilesModalMode = 'reinforcement';
    updateReinforcementToggleUi();

    const listDiv = document.getElementById('filesList');
    const statusEl = document.getElementById('orderSearchStatus');
    const allFiles = Array.isArray(blockData.processed_files) ? blockData.processed_files : [];
    if (allFiles.length === 0) {
        listDiv.innerHTML = '<div style="padding:1rem; text-align:center; color:var(--text-muted);">В этой смене нет файлов раскроя</div>';
        if (statusEl) statusEl.textContent = 'В этой смене нет файлов раскроя';
        return;
    }

    const cacheKey = getReinforcementCacheKey(blockData);
    if (shiftReinforcementCache.has(cacheKey)) {
        renderReinforcementList(shiftReinforcementCache.get(cacheKey), query);
        return;
    }
    if (window.isDesktopApp && window.isDesktopApp() && typeof window.desktopDiskCacheGet === 'function') {
        const diskReinf = await window.desktopDiskCacheGet('reinf|' + cacheKey);
        if (diskReinf && Array.isArray(diskReinf.items)) {
            shiftReinforcementCache.set(cacheKey, diskReinf);
            renderReinforcementList(diskReinf, query);
            return;
        }
    }

    if (isCalculatingReinforcement) return;
    isCalculatingReinforcement = true;

    if (statusEl) statusEl.textContent = 'Подсчёт армирования (0/' + allFiles.length + ')...';
    listDiv.innerHTML = '<div style="padding:1.25rem; text-align:center; color:var(--text-muted);">Загрузка и подсчёт армирования по файлам смены...</div>';

    try {
        // В удалённом режиме одним запросом подгружаем сжатый пакет всех файлов смены
        if (lastDataSource === 'yandex' && blockData.pack_id) {
            try {
                await loadYandexPackForBlock(blockData);
            } catch (e) {}
        }

        const accMap = new Map();
        let done = 0;
        let failedCount = 0;

        for (const f of allFiles) {
            if (currentModalBlock !== blockData || currentFilesModalMode !== 'reinforcement') {
                return;
            }
            try {
                const txt = await fetchCsvContentForFile(blockData, f, true, (msg) => {
                    if (statusEl && currentModalBlock === blockData && currentFilesModalMode === 'reinforcement') {
                        statusEl.textContent = msg;
                    }
                });
                if (txt) {
                    parseReinforcementFromCsvText(txt, accMap);
                } else {
                    failedCount++;
                }
            } catch (e) {
                failedCount++;
            }
            done++;
            if (statusEl && currentModalBlock === blockData && currentFilesModalMode === 'reinforcement') {
                statusEl.textContent = 'Подсчёт армирования (' + done + '/' + allFiles.length + ')...';
            }
        }

        const resultObj = {
            items: buildReinforcementItemsFromMap(accMap),
            totalFiles: allFiles.length,
            failedCount: failedCount
        };
        if (failedCount < allFiles.length) {
            shiftReinforcementCache.set(cacheKey, resultObj);
            if (window.isDesktopApp && window.isDesktopApp() && typeof window.desktopDiskCacheSet === 'function') {
                window.desktopDiskCacheSet('reinf|' + cacheKey, resultObj);
            }
        }

        if (currentModalBlock === blockData && currentFilesModalMode === 'reinforcement') {
            const curQ = (document.getElementById('orderSearchInput')?.value || '').trim();
            renderReinforcementList(resultObj, curQ);
        }
    } finally {
        isCalculatingReinforcement = false;
    }
}

function openDateFilesModal(blockData) {
    currentModalBlock = blockData;
    currentFilesModalMode = 'files';
    document.getElementById('filesModalTitle').textContent =
        (blockData.folder_name || '') + ' ' + (blockData.day_night || '');
    const searchInp = document.getElementById('orderSearchInput');
    if (searchInp) searchInp.value = '';
    updateReinforcementToggleUi();
    renderDateModalFiles(blockData, '');
    showFilesModal();
}

function renderDateModalFiles(blockData, query) {
    const listDiv = document.getElementById('filesList');
    const statusEl = document.getElementById('orderSearchStatus');
    const openAllBtn = document.getElementById('openOrderInVisualizerBtn');
    const allFiles = (blockData && Array.isArray(blockData.processed_files)) ? blockData.processed_files : [];
    const q = String(query || '').trim();

    if (allFiles.length === 0) {
        listDiv.innerHTML = '<div>Файлы не найдены</div>';
        if (statusEl) statusEl.textContent = 'В этой смене нет файлов раскроя';
        if (openAllBtn) openAllBtn.disabled = true;
        return;
    }

    if (openAllBtn) {
        openAllBtn.disabled = false;
        openAllBtn.textContent = q ? ('Заказ ' + q) : 'Вся смена';
    }

    const needIndex = q && allFiles.some(f => !Array.isArray(f.orders));
    if (needIndex && !isIndexingModalOrders) {
        ensureOrdersIndexedForBlock(blockData);
    }

    const filtered = getFilteredModalFiles(blockData, q);

    if (statusEl && !isIndexingModalOrders) {
        if (q) {
            statusEl.textContent = filtered.length > 0
                ? ('Найдено файлов с заказом «' + q + '»: ' + filtered.length + ' из ' + allFiles.length + ' — нажмите на файл или кнопку «Заказ»')
                : ('Заказ «' + q + '» за эту дату не найден');
        } else {
            statusEl.textContent = 'Файлов в смене: ' + allFiles.length + ' — нажмите на файл для просмотра чертежей';
        }
    }

    if (filtered.length === 0) {
        listDiv.innerHTML = '<div style="padding:1rem; text-align:center; color:var(--text-muted);">Совпадений по запросу «' + escapeHtmlSimple(q) + '» не найдено</div>';
        return;
    }

    const formatCleanFileName = (raw) => String(raw || '').trim().replace(/\.csv$/i, '').replace(/_/g, ' ').replace(/\s{2,}/g, ' ').trim();
    let fileHtml = '';
    filtered.forEach((file, idx) => {
        const matchedOrders = q ? getMatchingOrdersForFile(file, q) : [];
        const ordersCnt = Array.isArray(file.orders) ? file.orders.length : 0;
        const cleanName = formatCleanFileName(file.filename);
        fileHtml += '<div class="file-item" data-file-idx="' + idx + '">';
        fileHtml += '<div class="file-item-top">';
        fileHtml += '<strong>' + escapeHtmlSimple(cleanName) + '</strong>';
        fileHtml += '<span class="file-open-hint">Чертеж</span>';
        fileHtml += '</div>';
        fileHtml += '<div class="file-counts">';
        fileHtml += '<span class="count-badge">И: ' + (file.counts?.Ипостов ?? file.counts?.Импостов ?? 0) + '</span>';
        fileHtml += '<span class="count-badge">С: ' + Math.floor((file.counts?.Створки || 0) / 4) + '</span>';
        fileHtml += '<span class="count-badge">Р: ' + Math.floor((file.counts?.Рамы || 0) / 4) + '</span>';
        if (ordersCnt > 0) {
            fileHtml += '<span class="count-badge">Заказов: ' + ordersCnt + '</span>';
        }
        if (matchedOrders.length > 0) {
            fileHtml += '<span class="order-match-badge">Заказ: ' + escapeHtmlSimple(matchedOrders.slice(0, 4).join(', ')) + '</span>';
        }
        fileHtml += '</div></div>';
    });

    listDiv.innerHTML = fileHtml;

    listDiv.querySelectorAll('.file-item[data-file-idx]').forEach(el => {
        el.addEventListener('click', function() {
            const idx = parseInt(this.getAttribute('data-file-idx'), 10);
            const targetFile = filtered[idx];
            if (targetFile) {
                const curQuery = (document.getElementById('orderSearchInput')?.value || '').trim();
                openFilesInVisualizer(blockData, [targetFile], curQuery, formatCleanFileName(targetFile.filename));
            }
        });
    });
}

async function openFilesInVisualizer(blockData, fileObjs, initialQuery, titleText, initialExtraFilter = '') {
    const statusEl = document.getElementById('orderSearchStatus');
    const prevStatus = statusEl ? statusEl.textContent : '';
    if (statusEl) statusEl.textContent = 'Загрузка чертежей (' + fileObjs.length + ' файл.)...';

    try {
        const filesPayload = [];
        let lastErrMsg = '';
        for (const f of fileObjs) {
            try {
                const content = await fetchCsvContentForFile(blockData, f, true, (msg) => {
                    if (statusEl) statusEl.textContent = msg;
                });
                if (content) {
                    filesPayload.push({
                        name: f.filename || 'file.csv',
                        content: content,
                        path: f.path || f.file_path || ''
                    });
                }
            } catch (e) {
                lastErrMsg = e.message || String(e);
                console.warn('Ошибка чтения файла ' + f.filename + ':', e);
            }
        }

        if (filesPayload.length === 0) {
            throw new Error(lastErrMsg || 'Не удалось загрузить содержимое раскроя');
        }

        const curTheme = document.documentElement.getAttribute('data-theme') || 'light';
        const activeLineTitle = (typeof getLineName === 'function' && typeof activeIndex === 'number') ? getLineName(activeIndex) : '';
        const blockFolderPath = (blockData && (blockData.source_path || blockData.folder_path || blockData.path)) ? String(blockData.source_path || blockData.folder_path || blockData.path) : '';
        const isBlockLaminated = !!(
            (blockData && (blockData.is_laminated === true || blockData.isLaminated === true))
            || /(ламинац|ламинир|laminat|laminac)/i.test([activeLineTitle, blockFolderPath, blockData && blockData.folder_name].filter(Boolean).join('/'))
        );
        const curServerUrl = (window.AndroidApp && typeof window.AndroidApp.getServerUrl === 'function')
            ? (window.AndroidApp.getServerUrl() || '') : '';
        const payload = {
            type: 'LOAD_CSV_DATA',
            files: filesPayload,
            initialQuery: initialQuery || '',
            initialExtraFilter: initialExtraFilter || '',
            title: titleText || ((blockData.folder_name || 'Смена') + (initialQuery ? (' • Заказ ' + initialQuery) : '')),
            embedded: true,
            theme: curTheme,
            holidayTheme: currentHolidayRaw || 'none',
            effectiveHolidayTheme: currentHolidayEffective || 'none',
            newYearTheme: !!newYearActive,
            lineName: activeLineTitle || '',
            shiftDate: (blockData && blockData.folder_name) ? String(blockData.folder_name) : '',
            folderPath: blockFolderPath,
            isLaminated: isBlockLaminated,
            lowSpecMode: !!(window.isLowSpecMode && window.isLowSpecMode()),
            yandexToken: (typeof getEffectiveYandexToken === 'function') ? getEffectiveYandexToken() : '',
            serverUrl: curServerUrl
        };

        launchVisualizerPayload(payload);
    } catch (e) {
        alert(e.message || 'Ошибка открытия чертежей');
    } finally {
        if (statusEl) statusEl.textContent = prevStatus;
    }
}

let pendingBrowserVisualizerPayload = null;

function launchVisualizerPayload(payload) {
    if (window.AndroidApp && typeof window.AndroidApp.openVisualizer === 'function') {
        window.AndroidApp.openVisualizer(JSON.stringify(payload));
        return;
    }

    // Веб-браузер (без APK): открываем frame_visualizer-v7.html во встроенном fullscreen iframe
    const overlay = document.getElementById('browserVisualizerOverlay');
    const frame = document.getElementById('browserVisualizerFrame');
    if (!overlay || !frame) return;

    pendingBrowserVisualizerPayload = payload;
    const curVisTheme = (payload && payload.theme === 'dark') ? 'dark' : 'light';
    overlay.style.background = (curVisTheme === 'dark' ? '#0d1117' : '#F2F2F2');
    frame.style.background = (curVisTheme === 'dark' ? '#0d1117' : '#F2F2F2');
    overlay.style.display = 'block';
    if (typeof updateBodyScrollLock === 'function') updateBodyScrollLock();

    if (!frame.getAttribute('src')) {
        frame.setAttribute('src', '/frame_visualizer-v7.html?embedded=1&theme=' + encodeURIComponent(curVisTheme));
    } else if (frame.contentWindow) {
        frame.contentWindow.postMessage(payload, '*');
    }
}

window.addEventListener('message', function(event) {
    const msg = event && event.data;
    if (!msg) return;
    if (msg.type === 'VISUALIZER_READY' && pendingBrowserVisualizerPayload) {
        const frame = document.getElementById('browserVisualizerFrame');
        if (frame && frame.contentWindow) {
            frame.contentWindow.postMessage(pendingBrowserVisualizerPayload, '*');
        }
    } else if (msg.type === 'CLOSE_VISUALIZER') {
        const overlay = document.getElementById('browserVisualizerOverlay');
        if (overlay) overlay.style.display = 'none';
        if (typeof updateBodyScrollLock === 'function') updateBodyScrollLock();
    }
});


