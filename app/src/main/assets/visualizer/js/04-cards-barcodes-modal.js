let oversizeQuickFilter = null; // null | 'large' | 'small'
let lastOversizeItemsRef = null;
let isShiftOversizeMode = false;

function formatSourceFileLabel(rawFileName) {
    const raw = String(rawFileName || '');
    if (!raw) return '';
    return typeof formatDisplayTitle === 'function'
        ? formatDisplayTitle(raw)
        : raw.replace(/\.csv\b/gi, '').replace(/_/g, ' ').replace(/\s{2,}/g, ' ').trim();
}

function toggleOversizeQuickFilter(kind) {
    oversizeQuickFilter = (oversizeQuickFilter === kind) ? null : kind;
    renderEntities();
}

function renderEntities() {
    const grid = document.getElementById('framesGrid');
    const toolbar = document.getElementById('toolbar');
    const statsRow = document.getElementById('statsRow');

    if (allItems !== lastOversizeItemsRef) {
        lastOversizeItemsRef = allItems;
        oversizeQuickFilter = null;
    }

    if (allItems.length === 0) {
        toolbar.classList.remove('visible');
        grid.innerHTML = '';
        return;
    }

    toolbar.classList.add('visible');

    const query = document.getElementById('searchInput').value.trim().toLowerCase();
    const viewMode = document.getElementById('viewModeSelect').value;
    const extraFilter = document.getElementById('extraFilterSelect').value;
    const sortMode = document.getElementById('sortSelect').value;
    const uniqueLoadedFiles = new Set(allItems.map(x => x.fileName).filter(Boolean));
    const showSourceFileInSearch = (extraFilter === 'oversize' || oversizeQuickFilter !== null)
        && (isShiftOversizeMode || uniqueLoadedFiles.size > 1);

    const baseFiltered = allItems.filter(item => {
        if (entityMode === 'frames' && item.entityType !== 'frame') return false;
        if (entityMode === 'sashes' && item.entityType !== 'sash') return false;
        if (entityMode === 'combined' && item.entityType !== 'combined') return false;
        if (entityMode === 'both' && item.entityType === 'combined') return false;

        if (extraFilter === 'oversize' && !item.isOversize) return false;
        const hasAnyMullions = (item.mullions && item.mullions.length > 0) ||
            (item.entityType === 'combined' && item.sashes && item.sashes.some(s => s.mullions && s.mullions.length > 0));
        if (extraFilter === 'with_mullions' && !hasAnyMullions) return false;
        if (extraFilter === 'no_mullions' && hasAnyMullions) return false;

        if (!query) return true;
        const dimStr = `${formatMm(item.widthMm)}x${formatMm(item.heightMm)} ${formatMm(item.widthMm)}×${formatMm(item.heightMm)}`;
        const mulStr = (item.mullions || []).map(m => m.label).join(' ');
        const handleStr = item.handleSide
            ? `ручка ${HANDLE_SIDE_LABELS[item.handleSide] || item.handleSide}`
            : (item.sashes || []).map(s => s.handleSide ? `ручка ${HANDLE_SIDE_LABELS[s.handleSide] || s.handleSide}` : '').join(' ');
        const kindStr = item.entityType === 'sash'
            ? `створка ${item.subCode}`
            : (item.entityType === 'combined' ? 'изделие рама створка' : 'рама');
        const aluStr = item.hasAluThreshold ? `алюминиевый порог алюм ${item.aluThresholdArticle || ''}` : '';
        const stulpStr = (item.stulps && item.stulps.length > 0) ? 'штульп ш1' : '';
        const manualStr = item.hasManualCut ? 'ручная резка' : '';
        const lamStr = item.isLaminated ? 'ламинация ламинированный коричневый дерево' : 'белый';
        const fileStr = showSourceFileInSearch ? formatSourceFileLabel(item.fileName) : '';
        const hay = `${item.orderNo} ${item.itemNo} ${kindStr} ${item.article} ${dimStr} ${mulStr} ${handleStr} ${aluStr} ${stulpStr} ${manualStr} ${lamStr} ${fileStr}`.toLowerCase();
        return hay.includes(query);
    });

    const tooLargeTotal = baseFiltered.filter(x => x.isTooLarge).length;
    const tooSmallTotal = baseFiltered.filter(x => x.isTooSmall).length;

    if (oversizeQuickFilter === 'large' && tooLargeTotal === 0) oversizeQuickFilter = null;
    if (oversizeQuickFilter === 'small' && tooSmallTotal === 0) oversizeQuickFilter = null;

    const showSourceFileOnCard = (extraFilter === 'oversize' || oversizeQuickFilter !== null)
        && (isShiftOversizeMode || uniqueLoadedFiles.size > 1);

    let filtered = baseFiltered;
    if (oversizeQuickFilter === 'large') {
        filtered = baseFiltered.filter(x => x.isTooLarge);
    } else if (oversizeQuickFilter === 'small') {
        filtered = baseFiltered.filter(x => x.isTooSmall);
    }

    if (sortMode === 'order') {
        filtered = filtered.slice().sort((a, b) => {
            const cmp = a.orderNo.localeCompare(b.orderNo, 'ru', { numeric: true });
            if (cmp !== 0) return cmp;
            const cmpItem = a.itemNo.localeCompare(b.itemNo, 'ru', { numeric: true });
            if (cmpItem !== 0) return cmpItem;
            return a.entityType.localeCompare(b.entityType);
        });
    } else if (sortMode === 'width_desc') {
        filtered = filtered.slice().sort((a, b) => b.widthMm - a.widthMm || b.heightMm - a.heightMm);
    } else if (sortMode === 'area_desc') {
        filtered = filtered.slice().sort((a, b) => (b.widthMm * b.heightMm) - (a.widthMm * a.heightMm));
    }

    const framesTotal = allItems.filter(x => x.entityType === 'frame').length;
    const sashesTotal = allItems.filter(x => x.entityType === 'sash').length;
    const uniqueOrders = new Set(allItems.map(f => f.orderNo));

    statsRow.innerHTML = `
        <div class="stat-pill">Рам: <strong>${framesTotal}</strong> • Створок: <strong>${sashesTotal}</strong></div>
        <div class="stat-pill">Показано: <strong>${filtered.length}</strong></div>
        <div class="stat-pill">Заказов: <strong>${uniqueOrders.size}</strong></div>
        ${tooLargeTotal > 0 ? `<button type="button" class="stat-pill warn-pill clickable-pill${oversizeQuickFilter === 'large' ? ' active-filter' : ''}" data-oversize-filter="large" aria-pressed="${oversizeQuickFilter === 'large'}">Большой негабарит (&gt;3100 мм): <strong>${tooLargeTotal}</strong>${oversizeQuickFilter === 'large' ? ' <span class="pill-clear-x">✕</span>' : ''}</button>` : ''}
        ${tooSmallTotal > 0 ? `<button type="button" class="stat-pill warn-small-pill clickable-pill${oversizeQuickFilter === 'small' ? ' active-filter' : ''}" data-oversize-filter="small" aria-pressed="${oversizeQuickFilter === 'small'}">Малый негабарит (&lt;400 мм): <strong>${tooSmallTotal}</strong>${oversizeQuickFilter === 'small' ? ' <span class="pill-clear-x">✕</span>' : ''}</button>` : ''}
    `;

    statsRow.querySelectorAll('[data-oversize-filter]').forEach(btn => {
        btn.addEventListener('click', () => {
            const kind = btn.getAttribute('data-oversize-filter');
            toggleOversizeQuickFilter(kind);
        });
    });

    if (filtered.length === 0) {
        grid.innerHTML = '<div class="empty-state">По выбранным параметрам изделий не найдено</div>';
        return;
    }

    const orderCounts = new Map();
    for (const f of filtered) {
        orderCounts.set(f.orderNo, (orderCounts.get(f.orderNo) || 0) + 1);
    }

    let html = '';
    let lastOrderNo = null;

    filtered.forEach((item, idx) => {
        if (viewMode === 'grouped' && item.orderNo !== lastOrderNo) {
            lastOrderNo = item.orderNo;
            const cnt = orderCounts.get(item.orderNo) || 1;
            html += `
                <div class="order-group-header">
                    <div class="order-group-title">Заказ № ${escapeHtml(item.orderNo)}</div>
                    <div class="order-group-meta">Позиций: <strong>${cnt}</strong></div>
                </div>
            `;
        }

        const isSash = item.entityType === 'sash' || !!item.isStandaloneSash;
        const isCombined = item.entityType === 'combined' && !item.isStandaloneSash;

        let kindBadge = `<span class="kind-badge frame-kind">Рама</span>`;
        if (isSash) {
            const sashLabel = item.isFixedSash ? `Глух. створка ${item.subCode}` : `Створка ${item.subCode}`;
            kindBadge = `<span class="kind-badge sash-kind">${escapeHtml(sashLabel)}</span>`;
        } else if (isCombined) {
            kindBadge = `<span class="kind-badge combined-kind">Изделие</span>`;
        }

        const itemBadge = item.itemNo ? `<span class="item-subbadge">изд. ${escapeHtml(item.itemNo)}</span>` : '';
        const dupBadge = item.duplicateTotal > 1 ? `<span class="item-subbadge">шт. ${item.duplicateIndex}/${item.duplicateTotal}</span>` : '';

        const handleTag = isSash
            ? (item.handleSide
                ? `<span class="tag handle-tag">Ручка: ${escapeHtml(HANDLE_SIDE_LABELS[item.handleSide] || item.handleSide)}</span>`
                : '')
            : '';

        let combinedSashTags = '';
        if (isCombined && item.sashes && item.sashes.length > 0) {
            combinedSashTags = item.sashes.map(s => {
                const hLabel = s.handleSide ? `, ручка ${HANDLE_SIDE_LABELS[s.handleSide] || s.handleSide}` : '';
                return `<span class="tag handle-tag">Створка ${formatMm(s.widthMm)}×${formatMm(s.heightMm)}${escapeHtml(hLabel)}</span>`;
            }).join('');
        }

        const allMullionLabels = [
            ...(item.mullions || []).map(m => m.label),
            ...(isCombined && item.sashes ? item.sashes.flatMap(s => (s.mullions || []).map(m => m.label)) : [])
        ];
        const mullionTags = allMullionLabels.map(lbl =>
            `<span class="tag mullion-tag">Импост: ${escapeHtml(lbl)}</span>`
        ).join('');

        const cardWarnClass = item.isTooLarge
            ? 'oversize-warn'
            : (item.isTooSmall ? 'undersize-warn' : '');
        const tagWarnClass = item.isTooLarge ? 'warn' : 'warn-small';
        const oversizeTag = item.isOversize
            ? `<span class="tag ${tagWarnClass}">Негабарит: ${escapeHtml(item.oversizeReasons.join(', '))}</span>`
            : '';

        const displayFileName = showSourceFileOnCard ? formatSourceFileLabel(item.fileName) : '';
        const sourceFileHtml = displayFileName
            ? `<div class="card-source-file" title="${escapeHtml(displayFileName)}"><span class="card-source-file-label">Файл:</span><span class="card-source-file-name">${escapeHtml(displayFileName)}</span></div>`
            : '';

        html += `
            <div class="frame-card ${cardWarnClass}" data-item-idx="${idx}" tabindex="0">
                <div class="frame-card-header">
                    <div>
                        <span class="order-badge">Заказ № ${escapeHtml(item.orderNo)}</span>
                        ${kindBadge}${itemBadge}${dupBadge}
                    </div>
                    <span class="frame-index">#${idx + 1}</span>
                </div>
                ${sourceFileHtml}
                <div class="svg-stage">${item.__cardSvgCache || (item.__cardSvgCache = createEntitySvg(item))}</div>
                <div class="frame-card-footer">
                    <div class="dim-summary-line">
                        <span>Ш × В: ${formatMm(item.widthMm)} × ${formatMm(item.heightMm)} мм</span>
                        ${item.cell ? `<span style="font-size:0.8rem; color:var(--text-secondary);">Яч. ${escapeHtml(item.cell)}</span>` : ''}
                    </div>
                    <div class="meta-tags">
                        ${oversizeTag}
                        ${item.isLaminated ? '<span class="tag laminated-tag">Ламинация</span>' : ''}
                        ${item.hasAluThreshold ? `<span class="tag alu-tag">Алюм. порог${item.aluThresholdArticle ? ' ' + escapeHtml(item.aluThresholdArticle) : ''}</span>` : ''}
                        ${(item.stulps && item.stulps.length > 0) ? `<span class="tag stulp-tag">Штульп ${formatMm(item.stulps[0].cutMm)} мм</span>` : ''}
                        ${item.hasManualCut ? '<span class="tag manual-tag">Ручная резка</span>' : ''}
                        ${handleTag}
                        ${combinedSashTags}
                        ${mullionTags}
                        ${item.article ? `<span class="tag">${escapeHtml(item.article)}</span>` : ''}
                    </div>
                </div>
            </div>
        `;
    });

    grid.__renderedFiltered = filtered;
    grid.innerHTML = html;

    if (!grid.dataset.delegatedCardClickBound) {
        grid.dataset.delegatedCardClickBound = '1';
        grid.addEventListener('click', e => {
            const card = e.target && e.target.closest ? e.target.closest('.frame-card[data-item-idx]') : null;
            if (!card) return;
            const idx = parseInt(card.getAttribute('data-item-idx'), 10);
            const list = grid.__renderedFiltered;
            const item = list && list[idx];
            if (item) openItemModal(item, card);
        });
    }

    if (typeof isTvModeActive === 'function' && isTvModeActive()) {
        if (!tvFocusEl || !document.contains(tvFocusEl) || !isElementFocusableVisible(tvFocusEl)) {
            setTimeout(() => ensureInitialTvFocus(), 30);
        }
    }
}

// ==================== ГЕНЕРАТОР ШТРИХ-КОДА CODE 128 (ОФЛАЙН SVG) ====================
const VIS_CODE128_PATTERNS = [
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

function visCharToWin1251(ch) {
    const cp = ch.charCodeAt(0);
    if (cp >= 0x0410 && cp <= 0x044F) return cp - 0x0410 + 192;
    if (cp === 0x0401) return 168;
    if (cp === 0x0451) return 184;
    return -1;
}

function renderCode128Svg(text, barHeight = 58) {
    const str = String(text || '').trim();
    if (!str) return '';
    const codes = [104]; // Start B
    for (let i = 0; i < str.length; i++) {
        const cp = str.charCodeAt(i);
        if (cp >= 32 && cp <= 126) {
            codes.push(cp - 32);
        } else {
            const b = visCharToWin1251(str[i]);
            if (b >= 160 && b <= 254) {
                codes.push(100);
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
    codes.push(106);

    const quiet = 10;
    const modW = 2;
    let x = quiet * modW;
    let rects = '';
    for (let ci = 0; ci < codes.length; ci++) {
        const pat = VIS_CODE128_PATTERNS[codes[ci]];
        if (!pat) continue;
        for (let pi = 0; pi < pat.length; pi++) {
            const w = parseInt(pat[pi], 10) * modW;
            if (pi % 2 === 0) {
                rects += `<rect x="${x}" y="0" width="${w}" height="${barHeight}" fill="#000000"/>`;
            }
            x += w;
        }
    }
    const totalW = x + quiet * modW;
    return `<svg xmlns="http://www.w3.org/2000/svg" viewBox="0 0 ${totalW} ${barHeight}" shape-rendering="crispEdges" role="img" aria-label="${escapeHtml(str)}"><rect x="0" y="0" width="${totalW}" height="${barHeight}" fill="#ffffff"/>${rects}</svg>`;
}

function collectEntityBarcodes(item) {
    const list = [];
    const seen = new Set();
    function addEntry(roleClass, roleTitle, detail, code) {
        const c = String(code || '').trim();
        if (!c || seen.has(c)) return;
        seen.add(c);
        list.push({ roleClass, roleTitle, detail, code: c });
    }

    const isSash = item.entityType === 'sash' || !!item.isStandaloneSash;
    const isCombined = item.entityType === 'combined' && !item.isStandaloneSash;

    // 1. Рама
    if (!isSash) {
        const fr = isCombined && item.frame ? item.frame : item;
        const frCode = fr.barcodeCode || (fr.bars && fr.bars[0] && fr.bars[0].barcodeCode) || '';
        addEntry('role-frame', 'Рама', `${formatMm(fr.widthMm)}×${formatMm(fr.heightMm)} мм`, frCode);
    }

    // 2. Створки
    if (isSash) {
        const sCode = item.barcodeCode || (item.bars && item.bars[0] && item.bars[0].barcodeCode) || '';
        const sTitle = item.isFixedSash ? `Глух. створка ${item.subCode}` : `Створка ${item.subCode}`;
        addEntry('role-sash', sTitle, `${formatMm(item.widthMm)}×${formatMm(item.heightMm)} мм`, sCode);
    } else if (isCombined && item.sashes && item.sashes.length > 0) {
        const sortedSashes = item.sashes.slice().sort((a, b) => a.subCode.localeCompare(b.subCode, 'ru', { numeric: true }));
        for (const s of sortedSashes) {
            const sCode = s.barcodeCode || (s.bars && s.bars[0] && s.bars[0].barcodeCode) || '';
            const sTitle = s.isFixedSash ? `Глух. створка ${s.subCode}` : `Створка ${s.subCode}`;
            addEntry('role-sash', sTitle, `${formatMm(s.widthMm)}×${formatMm(s.heightMm)} мм`, sCode);
        }
    }

    // 3. Импосты
    const imps = (item.itemImposts || []).slice().sort((a, b) =>
        String(a.barcodeCode || a.code || '').localeCompare(String(b.barcodeCode || b.code || ''), 'ru', { numeric: true })
    );
    for (const imp of imps) {
        const iCode = imp.barcodeCode || '';
        const elemTitle = imp.elem || imp.code || 'Импост';
        addEntry('role-impost', `Импост ${elemTitle}`, `рез ${formatMm(imp.cutMm)} мм`, iCode);
    }

    // 4. Штульпы (если есть)
    for (const sh of (item.stulps || [])) {
        const shCode = sh.barcodeCode || '';
        addEntry('role-stulp', `Штульп ${sh.code || 'Ш1'}`, `рез ${formatMm(sh.cutMm)} мм`, shCode);
    }

    return list;
}

function openVisBarcodeZoom(code, label, triggerEl) {
    const modal = document.getElementById('barcodeZoomModal');
    const lblEl = document.getElementById('visBcZoomLabel');
    const svgEl = document.getElementById('visBcZoomSvg');
    const codeEl = document.getElementById('visBcZoomCode');
    if (!modal || !svgEl || !code) return;
    lastFocusedBeforeBcZoom = triggerEl || document.activeElement || null;
    if (lblEl) lblEl.textContent = label || 'Штрих-код';
    svgEl.innerHTML = renderCode128Svg(code, 108);
    if (codeEl) codeEl.textContent = code;
    modal.classList.add('open');
    if (isTvModeActive()) {
        const closeBtn = document.getElementById('closeVisBcZoomBtn');
        if (closeBtn) setTvFocus(closeBtn, false);
    }
}

function closeVisBarcodeZoom() {
    const modal = document.getElementById('barcodeZoomModal');
    if (modal) modal.classList.remove('open');
    if (lastFocusedBeforeBcZoom && document.contains(lastFocusedBeforeBcZoom)) {
        setTvFocus(lastFocusedBeforeBcZoom, false);
    }
    lastFocusedBeforeBcZoom = null;
}

let lastFocusedBeforeModal = null;
let lastFocusedBeforeBcZoom = null;
let lastFocusedBeforeIssue = null;
let currentModalItem = null;

function closeItemModal() {
    const modal = document.getElementById('detailModal');
    if (!modal) return;
    modal.classList.remove('open');
    if (lastFocusedBeforeModal && document.contains(lastFocusedBeforeModal)) {
        setTvFocus(lastFocusedBeforeModal, false);
    }
    lastFocusedBeforeModal = null;
}

function openItemModal(item, triggerEl) {
    const modal = document.getElementById('detailModal');
    const title = document.getElementById('modalTitle');
    const body = document.getElementById('modalBody');
    currentModalItem = item;
    lastFocusedBeforeModal = triggerEl || document.activeElement || null;

    const isSash = item.entityType === 'sash' || !!item.isStandaloneSash;
    const isCombined = item.entityType === 'combined' && !item.isStandaloneSash;
    const kindTitle = isSash ? (item.isFixedSash ? `Глухая створка ${item.subCode}` : `Створка ${item.subCode}`) : (isCombined ? 'Изделие' : 'Рама');

    title.textContent = `${kindTitle} — Заказ № ${item.orderNo}${item.itemNo ? ' / изд. ' + item.itemNo : ''} (${formatMm(item.widthMm)} × ${formatMm(item.heightMm)} мм)`;

    // Пометка по дренажам (наружные / скрытые)
    const outerList = item.outerDrainages || [];
    const hiddenList = item.hiddenDrainages || [];
    let drainageHtml = '';

    if (outerList.length > 0 || hiddenList.length > 0) {
        const parts = [];
        if (outerList.length > 0) {
            const chips = outerList.map(d =>
                `<span class="detail-chip chip-drain-outer">${escapeHtml(SIDE_NAMES[d.side] || d.side)}: ${escapeHtml(d.mm !== null ? formatMm(d.mm) + ' мм' : d.valStr)}</span>`
            ).join('');
            parts.push(`
                <div class="detail-drainage-row">
                    <div class="detail-drainage-head">
                        <span class="drainage-badge outer">Наружные дренажи</span>
                        <span>${outerList.length} отв.</span>
                    </div>
                    <div class="detail-chips-wrap">${chips}</div>
                </div>
            `);
        }
        if (hiddenList.length > 0) {
            const chips = hiddenList.map(d =>
                `<span class="detail-chip chip-drain-hidden">${escapeHtml(SIDE_NAMES[d.side] || d.side)}: ${escapeHtml(d.mm !== null ? formatMm(d.mm) + ' мм' : d.valStr)}</span>`
            ).join('');
            parts.push(`
                <div class="detail-drainage-row">
                    <div class="detail-drainage-head">
                        <span class="drainage-badge hidden">Скрытые дренажи</span>
                        <span>${hiddenList.length} отв.</span>
                    </div>
                    <div class="detail-chips-wrap">${chips}</div>
                </div>
            `);
        }
        const boxClass = hiddenList.length > 0 ? 'has-hidden' : 'has-outer';
        drainageHtml = `<div class="section-box drainage-callout ${boxClass}"><div class="detail-drainage-group">${parts.join('')}</div></div>`;
    } else if (!isSash) {
        drainageHtml = `<div class="section-box"><span class="drainage-badge none">Дренажи</span> на раме отсутствуют</div>`;
    }

    // Список створок в изделии (структурированные карточки)
    let sashesBlockHtml = '';
    if (isCombined && item.sashes && item.sashes.length > 0) {
        const sashCards = item.sashes.map((s, idx) => {
            const hLabel = HANDLE_SIDE_LABELS[s.handleSide] || 'Не указана';
            const sTitle = s.isFixedSash ? `Глухая створка ${s.subCode || ''}` : `Створка ${s.subCode || (idx + 1)}`;
            return `
                <div class="detail-bar-card">
                    <div class="detail-bar-head">
                        <div class="detail-bar-side">
                            <span class="detail-bar-num">${idx + 1}</span>
                            <span>${escapeHtml(sTitle.trim())}</span>
                        </div>
                        <div class="detail-bar-len">
                            <div class="detail-bar-len-main">${formatMm(s.widthMm)} × ${formatMm(s.heightMm)} мм</div>
                        </div>
                    </div>
                    <div class="detail-bar-kv-list">
                        <div class="detail-bar-kv">
                            <span class="detail-bar-k">Сторона ручки</span>
                            <span class="detail-bar-v" style="color:#f0883e;">${escapeHtml(hLabel)}</span>
                        </div>
                        ${s.article ? `
                        <div class="detail-bar-kv">
                            <span class="detail-bar-k">Артикул</span>
                            <span class="detail-bar-v">${escapeHtml(s.article)}</span>
                        </div>` : ''}
                    </div>
                </div>
            `;
        }).join('');
        sashesBlockHtml = `
            <div class="detail-section-title">
                <span>Створки в изделии</span>
                <span>${item.sashes.length} шт.</span>
            </div>
            <div class="detail-cards-grid">${sashCards}</div>
        `;
    }

    // Карточки заготовок (профилей по сторонам) — удобно на любом экране
    const barCardsHtml = item.bars.map((b, i) => {
        const mulList = (b.mullionOps || []).map(op => {
            const mm = Math.round((op.valRaw / 10) * 10) / 10;
            return `${formatMm(mm)} мм`;
        }).join(', ');

        const drainChips = [];
        if (b.outerDrainageOps && b.outerDrainageOps.length > 0) {
            const vals = b.outerDrainageOps.map(op => isFinite(op.valRaw) ? formatMm(Math.round(op.valRaw) / 10) + ' мм' : op.valStr).join(', ');
            drainChips.push(`<span class="detail-chip chip-drain-outer">Наружн.: ${escapeHtml(vals)}</span>`);
        }
        if (b.hiddenDrainageOps && b.hiddenDrainageOps.length > 0) {
            const vals = b.hiddenDrainageOps.map(op => isFinite(op.valRaw) ? formatMm(Math.round(op.valRaw) / 10) + ' мм' : op.valStr).join(', ');
            drainChips.push(`<span class="detail-chip chip-drain-hidden">Скрытые: ${escapeHtml(vals)}</span>`);
        }

        const noteChips = [];
        if (b.hasHandleRPlus) noteChips.push('<span class="detail-chip chip-handle">Ручка</span>');
        if (mulList) noteChips.push(`<span class="detail-chip chip-mullion">Импост: ${escapeHtml(mulList)}</span>`);
        if (b.isManualCut) noteChips.push('<span class="detail-chip">Ручная резка</span>');
        if (item.hasAluThreshold && b.side === 'Н') noteChips.push(`<span class="detail-chip">Алюм. порог${b.article ? ' ' + escapeHtml(b.article) : ''}</span>`);

        const angText = (b.profileAngles && (b.profileAngles.a1 !== null || b.profileAngles.a2 !== null))
            ? `${b.profileAngles.a1 ?? '—'}° / ${b.profileAngles.a2 ?? '—'}°`
            : (b.isManualCut ? 'ручн.' : '—');
        const sideShort = b.side || '—';
        const sideFull = SIDE_NAMES[b.side] || 'Наклон / сост.';
        const allChips = [...noteChips, ...drainChips].join('');

        return `
            <div class="detail-bar-card">
                <div class="detail-bar-head">
                    <div class="detail-bar-side">
                        <span class="detail-bar-num">${i + 1}</span>
                        <span>${escapeHtml(sideShort)} — ${escapeHtml(sideFull)}</span>
                    </div>
                    <div class="detail-bar-len">
                        <div class="detail-bar-len-main">${formatMm(b.cutMm)} мм</div>
                        <div class="detail-bar-len-sub">Углы: ${escapeHtml(angText)}</div>
                    </div>
                </div>
                <div class="detail-bar-kv-list">
                    <div class="detail-bar-kv">
                        <span class="detail-bar-k">Армирование</span>
                        <span class="detail-bar-v">${escapeHtml(b.steel || 'нет')}</span>
                    </div>
                    ${allChips ? `<div class="detail-chips-wrap" style="margin-top:3px;">${allChips}</div>` : ''}
                </div>
            </div>
        `;
    }).join('') + ((item.hasAluThreshold && !item.bars.some(b => b.side === 'Н')) ? `
        <div class="detail-bar-card card-alu">
            <div class="detail-bar-head">
                <div class="detail-bar-side">
                    <span class="detail-bar-num">Н</span>
                    <span>Нижняя сторона</span>
                </div>
                <div class="detail-bar-len">
                    <div class="detail-bar-len-main">Алюм. порог</div>
                </div>
            </div>
            <div class="detail-bar-kv-list">
                <div class="detail-bar-kv">
                    <span class="detail-bar-k">Примечание</span>
                    <span class="detail-bar-v">Без ПВХ-заготовки${item.aluThresholdArticle ? ' (' + escapeHtml(item.aluThresholdArticle) + ')' : ''}</span>
                </div>
            </div>
        </div>
    ` : '') + ((item.stulps || []).map(sh => `
        <div class="detail-bar-card card-stulp">
            <div class="detail-bar-head">
                <div class="detail-bar-side">
                    <span class="detail-bar-num">Ш</span>
                    <span>Штульп (${escapeHtml(sh.code)})</span>
                </div>
                <div class="detail-bar-len">
                    <div class="detail-bar-len-main">${formatMm(sh.cutMm)} мм</div>
                    ${sh.article ? `<div class="detail-bar-len-sub">${escapeHtml(sh.article)}</div>` : ''}
                </div>
            </div>
            <div class="detail-bar-kv-list">
                <div class="detail-bar-kv">
                    <span class="detail-bar-k">Армирование</span>
                    <span class="detail-bar-v">${escapeHtml(sh.steel || 'нет')}</span>
                </div>
            </div>
        </div>
    `).join(''));

    const modalMullionList = [
        ...(item.mullions || []).map(m => m.label + (m.sourceHint ? ` (${m.sourceHint})` : '')),
        ...(isCombined && item.sashes ? item.sashes.flatMap(s => (s.mullions || []).map(m => m.label + (m.sourceHint ? ` (${m.sourceHint})` : ''))) : [])
    ];

    const handleSummary = isSash
        ? (item.handleSide
            ? `${HANDLE_SIDE_LABELS[item.handleSide] || item.handleSide}${item.handlePosMm ? ' (высота: ' + formatMm(item.handlePosMm) + ' мм)' : ''}`
            : 'не указана')
        : '';

    const specRows = [];
    specRows.push(`
        <div class="detail-spec-row">
            <span class="detail-spec-label">Габариты</span>
            <span class="detail-spec-value accent-dim">${formatMm(item.widthMm)} × ${formatMm(item.heightMm)} мм</span>
        </div>
    `);
    if (item.isOversize) {
        specRows.push(`
            <div class="detail-spec-row stack-row">
                <span class="detail-spec-label">Негабарит</span>
                <span class="detail-spec-value accent-warn">${escapeHtml(item.oversizeReasons.join(', '))}</span>
            </div>
        `);
    }
    if (item.fileName) {
        specRows.push(`
            <div class="detail-spec-row stack-row">
                <span class="detail-spec-label">Файл раскроя</span>
                <span class="detail-spec-value">${escapeHtml(formatDisplayTitle(item.fileName))}</span>
            </div>
        `);
    }
    if (item.isLaminated) {
        specRows.push(`
            <div class="detail-spec-row">
                <span class="detail-spec-label">Цвет профиля</span>
                <span class="detail-spec-value accent-lam">Ламинация (коричневый)</span>
            </div>
        `);
    }
    if (isSash) {
        specRows.push(`
            <div class="detail-spec-row">
                <span class="detail-spec-label">Сторона ручки</span>
                <span class="detail-spec-value accent-handle">${escapeHtml(handleSummary)}</span>
            </div>
        `);
    }
    if (item.hasAluThreshold) {
        specRows.push(`
            <div class="detail-spec-row">
                <span class="detail-spec-label">Порог</span>
                <span class="detail-spec-value">Алюминиевый${item.aluThresholdArticle ? ' (' + escapeHtml(item.aluThresholdArticle) + ')' : ''}</span>
            </div>
        `);
    }
    if (item.stulps && item.stulps.length > 0) {
        specRows.push(`
            <div class="detail-spec-row stack-row">
                <span class="detail-spec-label">Штульп</span>
                <span class="detail-spec-value">${escapeHtml(item.stulps.map(sh => `${sh.code}: ${formatMm(sh.cutMm)} мм${sh.article ? ' (' + sh.article + ')' : ''}`).join(', '))}</span>
            </div>
        `);
    }
    if (modalMullionList.length > 0) {
        const mulChips = modalMullionList.map(lbl => `<span class="detail-chip chip-mullion">${escapeHtml(lbl)}</span>`).join('');
        specRows.push(`
            <div class="detail-spec-row stack-row">
                <span class="detail-spec-label">Импосты (${modalMullionList.length})</span>
                <div class="detail-chips-wrap">${mulChips}</div>
            </div>
        `);
    } else {
        specRows.push(`
            <div class="detail-spec-row">
                <span class="detail-spec-label">Импосты</span>
                <span class="detail-spec-value" style="color:var(--text-muted); font-weight:600;">нет</span>
            </div>
        `);
    }

    const totalBarsCount = (item.bars ? item.bars.length : 0) + (item.stulps ? item.stulps.length : 0);

    body.innerHTML = `
        <div class="modal-preview-stage" id="modalPreviewStage" tabindex="0" aria-label="Увеличенное изображение изделия">
            ${createEntitySvg(item)}
        </div>
        <button type="button" class="modal-scroll-hint" id="modalScrollHintBtn">
            <span>↓</span>
            <span>Пролистайте вниз для подробной информации и штрих-кодов</span>
        </button>
        <div class="modal-details-section" id="modalDetailsStart">
        <div class="detail-section-title"><span>Основные параметры</span></div>
        <div class="detail-specs-card">${specRows.join('')}</div>
        ${drainageHtml}
        ${sashesBlockHtml}
        <div class="detail-section-title">
            <span>Заготовки профиля</span>
            <span>${totalBarsCount} шт.</span>
        </div>
        <div class="detail-cards-grid">${barCardsHtml}</div>
        ${(() => {
            const bcs = collectEntityBarcodes(item);
            if (!bcs || bcs.length === 0) return '';
            const cardsHtml = bcs.map(bc => {
                const fullLabel = `${bc.roleTitle} (${bc.detail})`;
                return `
                    <div class="barcode-card" data-bc-code="${escapeHtml(bc.code)}" data-bc-label="${escapeHtml(fullLabel)}" tabindex="0" title="Нажмите для увеличения">
                        <div class="barcode-card-head">
                            <span class="bc-role-badge ${bc.roleClass}">${escapeHtml(bc.roleTitle)}</span>
                            <span>${escapeHtml(bc.detail)}</span>
                        </div>
                        <div class="barcode-card-svg">${renderCode128Svg(bc.code, 54)}</div>
                        <div class="barcode-card-code">${escapeHtml(bc.code)}</div>
                    </div>
                `;
            }).join('');
            return `
                <div class="barcodes-section">
                    <div class="barcodes-section-title">
                        <span>Штрих-коды изделия (${bcs.length})</span>
                        <span class="barcodes-section-hint">Нажмите для увеличения</span>
                    </div>
                    <div class="barcodes-grid">${cardsHtml}</div>
                </div>
            `;
        })()}
        </div>
    `;

    body.scrollTop = 0;

    const scrollHintBtn = document.getElementById('modalScrollHintBtn');
    if (scrollHintBtn) {
        scrollHintBtn.addEventListener('click', () => {
            const detailsEl = document.getElementById('modalDetailsStart');
            if (detailsEl) detailsEl.scrollIntoView({ behavior: 'smooth', block: 'start' });
        });
    }

    body.querySelectorAll('.barcode-card[data-bc-code]').forEach(card => {
        card.addEventListener('click', () => {
            const code = card.getAttribute('data-bc-code');
            const label = card.getAttribute('data-bc-label');
            if (code) openVisBarcodeZoom(code, label, card);
        });
    });

    modal.classList.add('open');
    if (isTvModeActive()) {
        const previewEl = document.getElementById('modalPreviewStage');
        if (previewEl) setTvFocus(previewEl, false);
    }
}

function applyLoadedItems(parsedAll, names, sourceLabel, options) {
    allItems = parsedAll;
    isShiftOversizeMode = Boolean(options && options.isShiftOversizeMode);
    const framesCnt = allItems.filter(x => x.entityType === 'frame').length;
    const sashesCnt = allItems.filter(x => x.entityType === 'sash').length;

    const dz = document.getElementById('dropzone');
    dz.classList.add('compact');
    const namesPreview = names.length > 3
        ? `${names.slice(0, 3).join(', ')} и ещё ${names.length - 3}`
        : names.join(', ');
    document.getElementById('dropzoneTitle').textContent =
        `Загружено ${sourceLabel}: ${namesPreview} (рам: ${framesCnt}, створок: ${sashesCnt})`;
    document.getElementById('dropzoneSub').textContent =
        'Нажмите сюда или «Файлы с сервера», чтобы открыть другой раскрой';

    renderEntities();
}

async function handleLocalFiles(fileList) {
    const files = Array.from(fileList || []);
    if (files.length === 0) return;

    const parsedAll = [];
    const names = [];

    for (const file of files) {
        const buffer = await file.arrayBuffer();
        const text = decodeCsvBuffer(buffer);
        const sourcePath = [file.webkitRelativePath, file.name].filter(Boolean).join('/');
        const items = parseCsvContent(text, file.name, sourcePath);
        parsedAll.push(...items);
        names.push(file.name);
    }

    applyLoadedItems(parsedAll, names, 'с компьютера');
}

// Инициализация событий
const dropzone = document.getElementById('dropzone');
dropzone.addEventListener('click', () => {
    const sp = document.getElementById('serverPanel');
    sp.classList.add('open');
    if (!currentServerPath) checkServerAndLoad(true);
});

// События панели сервера
const serverPanel = document.getElementById('serverPanel');
document.getElementById('toggleServerBtn').addEventListener('click', () => {
    const isOpen = serverPanel.classList.toggle('open');
    if (isOpen && !currentServerPath) {
        checkServerAndLoad(true);
    }
});

document.getElementById('serverStatusPill').addEventListener('click', () => {
    serverPanel.classList.add('open');
    checkServerAndLoad(true);
});

document.getElementById('closeServerPanelBtn').addEventListener('click', () => {
    serverPanel.classList.remove('open');
});

document.getElementById('connectServerBtn').addEventListener('click', () => {
    checkServerAndLoad(true);
});

document.getElementById('serverUrlInput').addEventListener('keydown', e => {
    if (e.key === 'Enter') checkServerAndLoad(true);
});

document.getElementById('serverUpBtn').addEventListener('click', () => {
    if (parentServerPath) loadServerDirectory(parentServerPath);
});

document.getElementById('serverRootBtn').addEventListener('click', () => {
    if (rootServerPath) loadServerDirectory(rootServerPath);
});

document.getElementById('loadAllFolderBtn').addEventListener('click', loadAllCsvFromCurrentFolder);

// Запоминание последнего режима и фильтров
const UI_PREFS_STORAGE_KEY = 'frame_visualizer_ui_prefs_v1';

function saveUiPrefs() {
    try {
        const prefs = {
            entityMode: entityMode,
            viewMode: document.getElementById('viewModeSelect').value,
            extraFilter: document.getElementById('extraFilterSelect').value,
            sortMode: document.getElementById('sortSelect').value
        };
        localStorage.setItem(UI_PREFS_STORAGE_KEY, JSON.stringify(prefs));
    } catch (e) {}
}

function restoreUiPrefs() {
    try {
        const raw = localStorage.getItem(UI_PREFS_STORAGE_KEY);
        if (!raw) return;
        const prefs = JSON.parse(raw);
        if (!prefs || typeof prefs !== 'object') return;

        if (prefs.entityMode && ['combined', 'frames', 'sashes', 'both'].includes(prefs.entityMode)) {
            entityMode = prefs.entityMode;
            document.querySelectorAll('#entityModeGroup .seg-btn').forEach(b => {
                b.classList.toggle('active', b.getAttribute('data-mode') === entityMode);
            });
        }
        const vm = document.getElementById('viewModeSelect');
        if (vm && prefs.viewMode && ['flat', 'grouped'].includes(prefs.viewMode)) {
            vm.value = prefs.viewMode;
        }
        const ef = document.getElementById('extraFilterSelect');
        if (ef && prefs.extraFilter && ['all', 'oversize', 'with_mullions', 'no_mullions'].includes(prefs.extraFilter)) {
            ef.value = prefs.extraFilter;
        }
        const sm = document.getElementById('sortSelect');
        if (sm && prefs.sortMode && ['file', 'order', 'width_desc', 'area_desc'].includes(prefs.sortMode)) {
            sm.value = prefs.sortMode;
        }
    } catch (e) {}
}

// Переключатели и фильтры
document.querySelectorAll('#entityModeGroup .seg-btn').forEach(btn => {
    btn.addEventListener('click', () => {
        document.querySelectorAll('#entityModeGroup .seg-btn').forEach(b => b.classList.remove('active'));
        btn.classList.add('active');
        entityMode = btn.getAttribute('data-mode') || 'combined';
        saveUiPrefs();
        renderEntities();
    });
});

let searchDebounceTimer = null;
document.getElementById('searchInput').addEventListener('input', () => {
    if (searchDebounceTimer) clearTimeout(searchDebounceTimer);
    searchDebounceTimer = setTimeout(() => {
        searchDebounceTimer = null;
        renderEntities();
    }, 180);
});
document.getElementById('viewModeSelect').addEventListener('change', () => { saveUiPrefs(); renderEntities(); });
document.getElementById('extraFilterSelect').addEventListener('change', () => { saveUiPrefs(); renderEntities(); });
document.getElementById('sortSelect').addEventListener('change', () => { saveUiPrefs(); renderEntities(); });



document.getElementById('closeModalBtn').addEventListener('click', closeItemModal);

document.getElementById('detailModal').addEventListener('click', e => {
    if (e.target.id === 'detailModal') {
        closeItemModal();
    }
});

document.getElementById('closeVisBcZoomBtn').addEventListener('click', closeVisBarcodeZoom);
document.getElementById('barcodeZoomModal').addEventListener('click', e => {
    if (e.target.id === 'barcodeZoomModal') closeVisBarcodeZoom();
});

