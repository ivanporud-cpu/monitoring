function formatFileSize(bytes) {
    if (!bytes || bytes <= 0) return '0 Б';
    if (bytes < 1024) return `${bytes} Б`;
    if (bytes < 1024 * 1024) return `${(bytes / 1024).toFixed(1)} КБ`;
    return `${(bytes / (1024 * 1024)).toFixed(1)} МБ`;
}

function decodeCsvBuffer(buffer) {
    const bytes = new Uint8Array(buffer);
    if (bytes.length >= 3 && bytes[0] === 0xEF && bytes[1] === 0xBB && bytes[2] === 0xBF) {
        return new TextDecoder('utf-8').decode(bytes);
    }
    try {
        return new TextDecoder('utf-8', { fatal: true }).decode(bytes);
    } catch (e) {
        return new TextDecoder('windows-1251').decode(bytes);
    }
}

function safeCol(cols, index) {
    if (!cols || index < 0 || index >= cols.length) return '';
    const v = cols[index];
    return v === undefined || v === null ? '' : String(v).trim();
}

function parseNumberSafe(str) {
    if (!str) return NaN;
    const cleaned = str.replace(',', '.').replace(/[^0-9.\-]/g, '');
    return cleaned ? parseFloat(cleaned) : NaN;
}

function extractDimsFromEncodedCol(encodedStr) {
    const m = String(encodedStr || '').match(/(\d{6})(\d{6})$/);
    if (!m) return null;
    const w = parseInt(m[1], 10);
    const h = parseInt(m[2], 10);
    if (w > 0 && h > 0) return { widthRaw: w, heightRaw: h };
    return null;
}

function formatMm(val) {
    if (!isFinite(val) || val <= 0) return '0';
    return Number.isInteger(val) ? String(val) : val.toFixed(1).replace(/\.0$/, '');
}

function escapeHtml(str) {
    return String(str || '')
        .replace(/&/g, '&amp;')
        .replace(/</g, '&lt;')
        .replace(/>/g, '&gt;')
        .replace(/"/g, '&quot;');
}

function checkOversize(widthMm, heightMm) {
    const reasons = [];
    let isTooLarge = false;
    let isTooSmall = false;
    if (widthMm > 0 && widthMm < 400) {
        isTooSmall = true;
        reasons.push(`ширина ${formatMm(widthMm)} < 400 мм`);
    }
    if (widthMm > 3100) {
        isTooLarge = true;
        reasons.push(`ширина ${formatMm(widthMm)} > 3100 мм`);
    }
    if (heightMm > 0 && heightMm < 400) {
        isTooSmall = true;
        reasons.push(`высота ${formatMm(heightMm)} < 400 мм`);
    }
    if (heightMm > 3100) {
        isTooLarge = true;
        reasons.push(`высота ${formatMm(heightMm)} > 3100 мм`);
    }
    return { isOversize: reasons.length > 0, isTooLarge, isTooSmall, reasons };
}

// Вычитает припуск на сварку по углам из PROFILE (по 3 мм на каждый конец с острым/ус резом != 90°)
function getBarNetLengthMm(bar) {
    if (!bar || !(bar.cutMm > 0)) return 0;
    const ang = bar.profileAngles;
    if (ang && (ang.a1 !== null || ang.a2 !== null)) {
        const w1 = (ang.a1 !== null && Math.abs(ang.a1 - 90) < 1.5) ? 0 : 3;
        const w2 = (ang.a2 !== null && Math.abs(ang.a2 - 90) < 1.5) ? 0 : 3;
        return Math.max(0, bar.cutMm - w1 - w2);
    }
    return Math.max(0, bar.cutMm - 6);
}

// Определяет наличие алюминиевого порога по 3 признакам:
// 1) отсутствует нижняя заготовка 'Н', или
// 2) у 'Н' углы 90°/90° (и боковые Л/П имеют 90° снизу), или
// 3) артикул 'Н' отличается от артикула верха 'В' (П360, СПА-3675, TS 62R, PT70 и т.п.)
function detectAluThresholdFromBars(bars, entityType) {
    if (entityType !== 'frame' || !bars || bars.length < 2) {
        return { hasAlu: false, article: '', threshOffsetMm: 0 };
    }
    const bySide = new Map();
    for (const b of bars) {
        if (b.side && !bySide.has(b.side)) bySide.set(b.side, b);
    }
    const barN = bySide.get('Н');
    const barV = bySide.get('В');
    const barL = bySide.get('Л');
    const barP = bySide.get('П');
    const hasTop = !!(barV || bySide.has('Л-В') || bySide.has('П-В'));
    const hasSides = !!(barL || barP);

    if (!barN && hasSides && hasTop) {
        return { hasAlu: true, article: '', threshOffsetMm: 20 };
    }

    if (barN) {
        const nAng = barN.profileAngles;
        const nIs90 = !!(nAng && nAng.a1 !== null && nAng.a2 !== null
            && Math.abs(nAng.a1 - 90) < 1.5 && Math.abs(nAng.a2 - 90) < 1.5);
        const diffArt = !!(barV && barN.article && barV.article && barN.article !== barV.article);
        const sideHas90 = !!(
            (barP && barP.profileAngles && barP.profileAngles.a1 !== null && Math.abs(barP.profileAngles.a1 - 90) < 1.5) ||
            (barL && barL.profileAngles && barL.profileAngles.a2 !== null && Math.abs(barL.profileAngles.a2 - 90) < 1.5)
        );
        if (diffArt || (nIs90 && (sideHas90 || !barV))) {
            return { hasAlu: true, article: barN.article || '', threshOffsetMm: 20 };
        }
    }
    return { hasAlu: false, article: '', threshOffsetMm: 0 };
}

// Общий расчёт верхних вершин контура (используется и в buildEntityContour, и в computeMullionsForEntity)
function computeTopBarGeometry(bars, widthMm, heightMm) {
    const w = widthMm > 0 ? widthMm : 1000;
    const h = heightMm > 0 ? heightMm : 1000;
    const bySide = new Map();
    for (const b of (bars || [])) {
        if (b.side && !bySide.has(b.side)) bySide.set(b.side, b);
    }
    const hasLV = bySide.has('Л-В');
    const hasPV = bySide.has('П-В');
    const barL = bySide.get('Л');
    const barP = bySide.get('П');
    const barV = bySide.get('В');
    const isArch = !!(barV && barV.cutMm > w * 1.35);

    let yL = 0;
    let yP = 0;
    let peakX = w / 2;
    let topStartX = 0;
    let topEndX = w;
    let hasFlatTop = !hasLV && !hasPV;

    if (hasLV && hasPV && barV && !isArch) {
        // Равнобедренная или несимметричная трапеция с горизонтальным верхом 'В' и двумя скатами 'Л-В' и 'П-В'
        hasFlatTop = true;
        const lvNet = getBarNetLengthMm(bySide.get('Л-В'));
        const pvNet = getBarNetLengthMm(bySide.get('П-В'));
        const topLen = Math.min(w, getBarNetLengthMm(barV));
        const lLen = barL ? getBarNetLengthMm(barL) : 0;
        const pLen = barP ? getBarNetLengthMm(barP) : 0;
        yL = barL ? Math.max(0, Math.min(h, h - lLen)) : h;
        yP = barP ? Math.max(0, Math.min(h, h - pLen)) : h;

        const remW = Math.max(0, w - topLen);
        const dxL = lvNet > yL ? Math.sqrt(Math.max(0, lvNet * lvNet - yL * yL)) : NaN;
        const dxP = pvNet > yP ? Math.sqrt(Math.max(0, pvNet * pvNet - yP * yP)) : NaN;
        let leftRun = remW / 2;
        if (isFinite(dxL) && isFinite(dxP) && (dxL + dxP) > 1) {
            leftRun = remW * (dxL / (dxL + dxP));
        }
        topStartX = Math.max(0, Math.min(w - topLen, Math.round(leftRun * 10) / 10));
        topEndX = Math.min(w, Math.round((topStartX + topLen) * 10) / 10);
    } else if (hasLV && hasPV) {
        // Фронтон или треугольник без горизонтального верха 'В'
        hasFlatTop = false;
        const lvNet = getBarNetLengthMm(bySide.get('Л-В'));
        const pvNet = getBarNetLengthMm(bySide.get('П-В'));
        const lLen = barL ? getBarNetLengthMm(barL) : 0;
        const pLen = barP ? getBarNetLengthMm(barP) : 0;
        yL = barL ? Math.max(0, Math.min(h, h - lLen)) : h;
        yP = barP ? Math.max(0, Math.min(h, h - pLen)) : h;

        const dxL = lvNet > yL ? Math.sqrt(Math.max(0, lvNet * lvNet - yL * yL)) : NaN;
        const dxP = pvNet > yP ? Math.sqrt(Math.max(0, pvNet * pvNet - yP * yP)) : NaN;
        if (isFinite(dxL) && isFinite(dxP) && dxL > 10 && dxP > 10) {
            peakX = (dxL + (w - dxP)) / 2;
        } else {
            const totalSlope = Math.max(1, lvNet + pvNet);
            peakX = w * (lvNet / totalSlope);
        }
        peakX = Math.max(w * 0.08, Math.min(w * 0.92, peakX));
        topStartX = peakX;
        topEndX = peakX;
    } else if (hasLV) {
        const lLen = barL ? getBarNetLengthMm(barL) : 0;
        yL = barL ? Math.max(0, Math.min(h, h - lLen)) : h;
        const topCut = barV ? getBarNetLengthMm(barV) : 0;
        hasFlatTop = !!barV && topCut > 1;
        topStartX = barV ? Math.max(0, Math.min(w, w - topCut)) : w;
        topEndX = w;
    } else if (hasPV) {
        const pLen = barP ? getBarNetLengthMm(barP) : 0;
        yP = barP ? Math.max(0, Math.min(h, h - pLen)) : h;
        const topCut = barV ? getBarNetLengthMm(barV) : 0;
        hasFlatTop = !!barV && topCut > 1;
        topStartX = 0;
        topEndX = barV ? Math.max(0, Math.min(w, topCut)) : 0;
    }

    return { hasLV, hasPV, barL, barP, barV, isArch, hasFlatTop, yL, yP, peakX, topStartX, topEndX };
}

// Разбиение рамы на пролёты с учётом как сквозных, так и Т-образных импостов
function computeFrameSpans(widthMm, heightMm, mullions) {
    if (widthMm <= 0 || heightMm <= 0) return [];
    let rects = [{ x1: 0, y1: 0, x2: widthMm, y2: heightMm }];

    const ordered = [
        ...(mullions || []).filter(m => m.full),
        ...(mullions || []).filter(m => !m.full)
    ];

    for (const m of ordered) {
        const nextRects = [];
        for (const r of rects) {
            if (m.orient === 'V') {
                const mx = m.x1;
                const overlapY = Math.min(r.y2, m.y2) - Math.max(r.y1, m.y1);
                if (mx > r.x1 + 5 && mx < r.x2 - 5 && overlapY > (r.y2 - r.y1) * 0.6) {
                    nextRects.push({ x1: r.x1, y1: r.y1, x2: mx, y2: r.y2 });
                    nextRects.push({ x1: mx, y1: r.y1, x2: r.x2, y2: r.y2 });
                } else {
                    nextRects.push(r);
                }
            } else {
                const my = m.y1;
                const overlapX = Math.min(r.x2, m.x2) - Math.max(r.x1, m.x1);
                if (my > r.y1 + 5 && my < r.y2 - 5 && overlapX > (r.x2 - r.x1) * 0.6) {
                    nextRects.push({ x1: r.x1, y1: r.y1, x2: r.x2, y2: my });
                    nextRects.push({ x1: r.x1, y1: my, x2: r.x2, y2: r.y2 });
                } else {
                    nextRects.push(r);
                }
            }
        }
        rects = nextRects;
    }

    rects.sort((a, b) => (Math.round(a.y1) - Math.round(b.y1)) || (Math.round(a.x1) - Math.round(b.x1)));

    return rects.map(r => ({
        x1: r.x1,
        y1: r.y1,
        x2: r.x2,
        y2: r.y2,
        spanW: Math.round((r.x2 - r.x1) * 10) / 10,
        spanH: Math.round((r.y2 - r.y1) * 10) / 10,
        leftIsFrame: r.x1 <= 1.0,
        rightIsFrame: r.x2 >= widthMm - 1.0,
        topIsFrame: r.y1 <= 1.0,
        botIsFrame: r.y2 >= heightMm - 1.0,
        assignedSash: null
    }));
}

// Оценка соответствия створки конкретному пролёту с учётом границ (рама/импост), арки/скоса, порога и стороны ручки
function scoreSashForSpan(sash, sp, frameItem, contour) {
    const frameW = frameItem ? frameItem.widthMm : 0;
    const hasAlu = !!(frameItem && frameItem.hasAluThreshold);
    const expW = (sp.leftIsFrame ? 33 : 11.5) + (sp.rightIsFrame ? 33 : 11.5);
    const expH = (sp.topIsFrame ? 33 : 11.5) + (sp.botIsFrame ? (hasAlu ? 20 : 33) : 11.5);

    const diffW = sp.spanW - sash.widthMm;
    const diffH = sp.spanH - sash.heightMm;

    if (diffW < 5 || diffH < 5) {
        return 10000 + Math.abs(diffW - expW) + Math.abs(diffH - expH);
    }

    const sizeErr = Math.abs(diffW - expW) + Math.abs(diffH - expH);

    // Если рама имеет арочный или скошенный верх, а створка прямоугольная — штрафуем пролёты,
    // верх которых срезан аркой или скатом (например, боковые треугольники в трапеции 31980/1)
    let shapePenalty = 0;
    if (frameItem) {
        const sashBars = sash.bars || [];
        const sashIsRect = !isArchEntity(sash) && !sashBars.some(b => b.side === 'Л-В' || b.side === 'П-В');
        if (sashIsRect && contour && contour.isPolygon && sp.topIsFrame) {
            const insetX = Math.min(25, sp.spanW * 0.15);
            const yAtLeft = contour.topYAt(sp.x1 + insetX);
            const yAtRight = contour.topYAt(sp.x2 - insetX);
            const maxSlopeCut = Math.max(yAtLeft, yAtRight);
            if (maxSlopeCut > sp.y1 + 35) {
                shapePenalty += 800 + maxSlopeCut;
            } else if (!sp.botIsFrame) {
                shapePenalty += 500;
            }
        }
    }

    // Логика ручки: створка открывается от импоста к краю рамы
    // Ручка справа (П) -> предпочтительно левый пролёт (справа импост, слева рама)
    // Ручка слева (Л) -> предпочтительно правый пролёт (слева импост, справа рама)
    let handleAdjust = 0;
    const hs = sash.handleSide;
    if (hs === 'П') {
        if (!sp.rightIsFrame) handleAdjust -= 8;
        if (sp.leftIsFrame) handleAdjust -= 4;
        if (frameW > 0) handleAdjust += (sp.x1 / frameW) * 1.5;
    } else if (hs === 'Л') {
        if (!sp.leftIsFrame) handleAdjust -= 8;
        if (sp.rightIsFrame) handleAdjust -= 4;
        if (frameW > 0) handleAdjust += ((frameW - sp.x2) / frameW) * 1.5;
    } else if (hs === 'В') {
        if (!sp.topIsFrame && sp.botIsFrame) handleAdjust -= 4;
    }

    return sizeErr + shapePenalty + handleAdjust;
}

// Сопоставление створок с пролётами рамы (включая штульповые пары в одном бес-импостном пролёте)
function matchSashesToFrameSpans(frameItem, sashItems) {
    const spans = computeFrameSpans(frameItem.widthMm, frameItem.heightMm, frameItem.mullions);
    const matches = [];
    const stulpDividers = [];

    if (!sashItems || sashItems.length === 0 || spans.length === 0) {
        return { spans, matches, stulpDividers };
    }

    const contour = buildEntityContour(frameItem);
    const sortedSashes = sashItems.slice().sort((a, b) => a.subCode.localeCompare(b.subCode, 'ru', { numeric: true }));
    const usedSpans = new Set();
    const assignedSashes = new Set();

    // Проверяем штульповую пару (2 створки в одном общем пролёте, например, двустворчатые двери и штульповые окна)
    const hasStulpBar = !!(frameItem.stulps && frameItem.stulps.length > 0);
    if (sortedSashes.length >= 2) {
        for (let si = 0; si < spans.length; si++) {
            if (usedSpans.has(si)) continue;
            const sp = spans[si];

            // Ищем пару неназначенных створок примерно одинаковой высоты, чья суммарная ширина равна пролёту минус ~55..130 мм
            let bestPair = null;
            let bestPairErr = Infinity;
            for (let a = 0; a < sortedSashes.length; a++) {
                if (assignedSashes.has(sortedSashes[a])) continue;
                for (let b = a + 1; b < sortedSashes.length; b++) {
                    if (assignedSashes.has(sortedSashes[b])) continue;
                    const sA = sortedSashes[a];
                    const sB = sortedSashes[b];
                    if (Math.abs(sA.heightMm - sB.heightMm) > 25) continue;
                    const sumW = sA.widthMm + sB.widthMm;
                    const diffW = sp.spanW - sumW;
                    const diffH = sp.spanH - Math.max(sA.heightMm, sB.heightMm);
                    if (diffW >= 40 && diffW <= 135 && diffH >= 10 && diffH <= 140) {
                        const err = Math.abs(diffW - 80) + Math.abs(diffH - 50);
                        if (err < bestPairErr) {
                            bestPairErr = err;
                            bestPair = [sA, sB];
                        }
                    }
                }
            }

            if (bestPair && (hasStulpBar || sortedSashes.length > spans.length)) {
                usedSpans.add(si);
                sp.hasSash = true;
                let [sLeft, sRight] = bestPair;
                // Если у одной створки ручка слева (Л) — ставим её справа; если ручка справа (П) — слева
                if (sLeft.handleSide === 'Л' && sRight.handleSide !== 'Л') {
                    [sLeft, sRight] = [sRight, sLeft];
                } else if (sRight.handleSide === 'П' && sLeft.handleSide !== 'П') {
                    [sLeft, sRight] = [sRight, sLeft];
                }
                assignedSashes.add(sLeft);
                assignedSashes.add(sRight);

                const totalSW = Math.max(1, sLeft.widthMm + sRight.widthMm);
                const splitX = Math.round((sp.x1 + sp.spanW * (sLeft.widthMm / totalSW)) * 10) / 10;

                const spLeft = Object.assign({}, sp, {
                    x2: splitX,
                    spanW: Math.round((splitX - sp.x1) * 10) / 10,
                    rightIsFrame: false,
                    isStulpSide: 'right'
                });
                const spRight = Object.assign({}, sp, {
                    x1: splitX,
                    spanW: Math.round((sp.x2 - splitX) * 10) / 10,
                    leftIsFrame: false,
                    isStulpSide: 'left'
                });

                const mLeft = { sash: sLeft, span: spLeft, isStulpPair: true };
                const mRight = { sash: sRight, span: spRight, isStulpPair: true };
                matches.push(mLeft, mRight);
                stulpDividers.push({
                    x: splitX,
                    y1: sp.y1,
                    y2: sp.y2,
                    cutMm: hasStulpBar ? frameItem.stulps[0].cutMm : Math.max(sLeft.heightMm, sRight.heightMm)
                });
            }
        }
    }

    // Остальные створки сопоставляем поштучно с оставшимися пролётами
    for (const s of sortedSashes) {
        if (assignedSashes.has(s)) continue;
        let bestIdx = -1;
        let bestScore = Infinity;

        for (let i = 0; i < spans.length; i++) {
            if (usedSpans.has(i)) continue;
            const score = scoreSashForSpan(s, spans[i], frameItem, contour);
            if (score < bestScore) {
                bestScore = score;
                bestIdx = i;
            }
        }

        if (bestIdx >= 0) {
            usedSpans.add(bestIdx);
            const sp = spans[bestIdx];
            const info = { sash: s, span: sp };
            sp.assignedSash = info;
            sp.hasSash = true;
            matches.push(info);
        } else {
            matches.push({ sash: s, span: null });
        }
    }

    return { spans, matches, stulpDividers };
}

// Уточняет сложную сетку импостов (как витраж 32376/1), используя кратность DATA;05 на вертикальных импостах (ИВ)
// и резервирует все строки ИГ, принадлежащие раме, чтобы они не попадали внутрь створок
function refineMultiBayFrameMullions(builtFrames, impostRows, usedImposts) {
    if (!impostRows || impostRows.length === 0 || !builtFrames || builtFrames.length === 0) return;

    const impostsByOrderItem = new Map();
    for (const imp of impostRows) {
        const k = imp.orderNo + '|' + imp.itemNo;
        if (!impostsByOrderItem.has(k)) impostsByOrderItem.set(k, []);
        impostsByOrderItem.get(k).push(imp);
    }

    for (const fr of builtFrames) {
        const k = fr.orderNo + '|' + fr.itemNo;
        const itemImposts = (impostsByOrderItem.get(k) || []).filter(imp => !usedImposts.has(imp));
        if (itemImposts.length === 0) continue;

        const vertMullions = (fr.mullions || []).filter(m => m.orient === 'V' && m.full).sort((a, b) => a.posMm - b.posMm);
        const horizFull = (fr.mullions || []).filter(m => m.orient === 'H' && m.full);
        const vertImpostBars = itemImposts.filter(imp => imp.orient === 'V' && imp.mullionOps && imp.mullionOps.length > 0);

        // Если в раме >= 2 сквозных вертикальных импостов и на строках ИВ есть метки DATA;05,
        // проверяем, проходит ли горизонтальный импост через центральную секцию (2 метки на одном Y = с обеих сторон, 1 метка = только снаружи)
        if (vertMullions.length >= 2 && horizFull.length > 0 && vertImpostBars.length > 0) {
            const updatedMullions = (fr.mullions || []).filter(m => !(m.orient === 'H' && m.full));
            const leftX = vertMullions[0].posMm;
            const rightX = vertMullions[vertMullions.length - 1].posMm;

            for (const hm of horizFull) {
                let singleSideCount = 0;
                let bothSideCount = 0;
                for (const vb of vertImpostBars) {
                    const topOffset = Math.max(0, (fr.heightMm - vb.cutMm) / 2);
                    const hits = vb.mullionOps.filter(op => {
                        const yA = (op.valRaw / 10) + topOffset;
                        const yB = fr.heightMm - ((op.valRaw / 10) + topOffset);
                        return Math.abs(yA - hm.posMm) <= 18 || Math.abs(yB - hm.posMm) <= 18;
                    }).length;
                    if (hits >= 2) bothSideCount++;
                    else if (hits === 1) singleSideCount++;
                }

                if (singleSideCount >= 2 && bothSideCount === 0) {
                    // Перемычки только в левом и правом боковых пролётах (центр свободен под дверь!)
                    updatedMullions.push({
                        orient: 'H', x1: 0, y1: hm.posMm, x2: leftX, y2: hm.posMm,
                        full: false, posMm: hm.posMm, label: `Гориз. (лево) ${formatMm(hm.posMm)} мм`
                    });
                    updatedMullions.push({
                        orient: 'H', x1: rightX, y1: hm.posMm, x2: fr.widthMm, y2: hm.posMm,
                        full: false, posMm: hm.posMm, label: `Гориз. (право) ${formatMm(hm.posMm)} мм`
                    });
                } else {
                    updatedMullions.push(hm);
                }
            }
            fr.mullions = updatedMullions;
        }

        // Резервируем все ИГ-заготовки, длины которых соответствуют сегментам горизонтальных импостов рамы
        const frameHorizSegs = [];
        const vXs = (fr.mullions || []).filter(m => m.orient === 'V').map(m => m.posMm).sort((a, b) => a - b);
        for (const hm of (fr.mullions || []).filter(m => m.orient === 'H')) {
            const innerVs = vXs.filter(vx => vx > hm.x1 + 10 && vx < hm.x2 - 10);
            const pts = [hm.x1, ...innerVs, hm.x2];
            for (let i = 0; i < pts.length - 1; i++) {
                const segLeftFrame = pts[i] <= 1;
                const segRightFrame = pts[i + 1] >= fr.widthMm - 1;
                const segW = pts[i + 1] - pts[i];
                const expDed = (segLeftFrame ? 42 : 20) + (segRightFrame ? 42 : 20);
                frameHorizSegs.push({ segW, expDed });
            }
        }

        for (const seg of frameHorizSegs) {
            const matchImp = itemImposts.find(imp =>
                !usedImposts.has(imp) &&
                (!imp.orient || imp.orient === 'H') &&
                Math.abs((seg.segW - imp.cutMm) - seg.expDed) <= 32
            );
            if (matchImp) {
                usedImposts.add(matchImp);
            }
        }
    }
}

// Восстанавливает горизонтальный импост рамы по строкам ИГ, когда в CSV нет DATA;05 на раме (например, арка 33570/1)
function assignMissingFrameImposts(builtFrames, builtSashes, impostRows, usedImposts) {
    if (!impostRows || impostRows.length === 0 || !builtFrames || builtFrames.length === 0) return;

    const impostsByOrderItem = new Map();
    for (const imp of impostRows) {
        const k = imp.orderNo + '|' + imp.itemNo;
        if (!impostsByOrderItem.has(k)) impostsByOrderItem.set(k, []);
        impostsByOrderItem.get(k).push(imp);
    }

    const sashesByOrderItem = new Map();
    for (const s of (builtSashes || [])) {
        const k = s.orderNo + '|' + s.itemNo;
        if (!sashesByOrderItem.has(k)) sashesByOrderItem.set(k, []);
        sashesByOrderItem.get(k).push(s);
    }

    for (const fr of builtFrames) {
        const k = fr.orderNo + '|' + fr.itemNo;
        const candidates = (impostsByOrderItem.get(k) || []).filter(imp => !usedImposts.has(imp));
        if (candidates.length === 0) continue;

        // Импосты ИГ, чья длина реза соответствует ширине рамы (вычет профиля ~55..115 мм)
        const frameHorizCands = candidates.filter(imp => {
            if (imp.orient && imp.orient !== 'H') return false;
            const diff = fr.widthMm - imp.cutMm;
            return diff >= 55 && diff <= 115;
        });
        if (frameHorizCands.length === 0) continue;

        const existingHoriz = (fr.mullions || []).filter(m => m.orient === 'H');
        if (existingHoriz.length > 0) {
            const toReserve = Math.min(existingHoriz.length, frameHorizCands.length);
            for (let i = 0; i < toReserve; i++) {
                usedImposts.add(frameHorizCands[i]);
            }
            continue;
        }

        const chosenImp = (fr.cell && frameHorizCands.find(imp => imp.cell && imp.cell === fr.cell)) || frameHorizCands[0];
        usedImposts.add(chosenImp);

        const itemSashes = sashesByOrderItem.get(k) || [];
        const rectLowerSash = itemSashes.find(s => s.heightMm > 0 && s.heightMm < fr.heightMm - 100);
        const archFrame = isArchEntity(fr);
        const barL = (fr.bars || []).find(b => b.side === 'Л');
        const barP = (fr.bars || []).find(b => b.side === 'П');

        let yFromTop = Math.round(fr.heightMm / 2);
        let sourceHint = 'по длине ИГ';

        if (rectLowerSash) {
            const botDed = fr.hasAluThreshold ? 20 : 33;
            const lowerSpanH = rectLowerSash.heightMm + botDed + 11.5;
            const rawY = Math.round((fr.heightMm - lowerSpanH) * 10) / 10;
            if (rawY > 60 && rawY < fr.heightMm - 60) {
                yFromTop = rawY;
                sourceHint = `над створкой ${formatMm(rectLowerSash.widthMm)}×${formatMm(rectLowerSash.heightMm)}`;
            }
        } else if (archFrame) {
            const sideBar = (barL && barL.cutMm > 0 && barL.cutMm < fr.heightMm - 30) ? barL : barP;
            if (sideBar) {
                const rise = Math.max(60, Math.min(fr.heightMm - getBarNetLengthMm(sideBar), fr.widthMm * 0.55));
                yFromTop = Math.round(rise * 10) / 10;
                sourceHint = 'по основанию арки';
            }
        }

        fr.mullions.push({
            orient: 'H',
            x1: 0,
            y1: yFromTop,
            x2: fr.widthMm,
            y2: yFromTop,
            full: true,
            posMm: yFromTop,
            cutMm: chosenImp.cutMm,
            estimated: true,
            sourceHint: sourceHint,
            label: `Гориз. ~${formatMm(yFromTop)} мм (рез ${formatMm(chosenImp.cutMm)} мм)`
        });
    }
}

// Ожидаемый вычет профиля створки на горизонтальный импост (оконные ~120 мм, входные 162–196 мм)
function expectedSashImpostDeduction(article) {
    const a = String(article || '').toUpperCase();
    if (a.includes('DD ') || a.includes('GD ') || a.includes('/118')) return 196;
    if (a.includes('S360.10')) return 174;
    if (a.includes('007 06 1006')) return 172;
    if (a.includes('S670.10')) return 162;
    return 120;
}

// Находит и рассчитывает положение импоста внутри створки/двери (когда в CSV нет DATA;05 на створке)
function assignDoorAndSashMullions(builtFrames, builtSashes, impostRows, usedImposts) {
    if (!impostRows || impostRows.length === 0 || !builtSashes || builtSashes.length === 0) return;

    const impostsByOrderItem = new Map();
    for (const imp of impostRows) {
        const k = imp.orderNo + '|' + imp.itemNo;
        if (!impostsByOrderItem.has(k)) impostsByOrderItem.set(k, []);
        impostsByOrderItem.get(k).push(imp);
    }

    const framesByOrder = new Map();
    const frameByOrderItem = new Map();
    for (const fr of builtFrames) {
        if (!framesByOrder.has(fr.orderNo)) framesByOrder.set(fr.orderNo, []);
        framesByOrder.get(fr.orderNo).push(fr);
        const k = fr.orderNo + '|' + fr.itemNo;
        if (!frameByOrderItem.has(k)) frameByOrderItem.set(k, fr);
    }

    if (!usedImposts) usedImposts = new Set();

    for (const s of builtSashes) {
        if (s.mullions && s.mullions.length > 0) continue;

        const k = s.orderNo + '|' + s.itemNo;
        const candidates = (impostsByOrderItem.get(k) || []).filter(imp => !usedImposts.has(imp));
        if (candidates.length === 0) continue;

        const parentFrame = frameByOrderItem.get(k) || null;
        const expDed = expectedSashImpostDeduction(s.article);

        // Горизонтальные импосты (ИГ): вычет 85..215 мм покрывает и оконные (120 мм), и широкие входные (162–196 мм) створки
        const horizCands = candidates.filter(imp => {
            if (imp.orient && imp.orient !== 'H') return false;
            const diff = s.widthMm - imp.cutMm;
            return diff >= 85 && diff <= 215;
        });

        if (horizCands.length > 0) {
            // Выбираем импост, наиболее точно соответствующий ширине этой створки (с приоритетом ячейки и ожидаемого вычета)
            horizCands.sort((a, b) => {
                const errA = Math.abs((s.widthMm - a.cutMm) - expDed) - ((s.cell && a.cell === s.cell) ? 4 : 0);
                const errB = Math.abs((s.widthMm - b.cutMm) - expDed) - ((s.cell && b.cell === s.cell) ? 4 : 0);
                return errA - errB;
            });
            const chosenImp = horizCands[0];
            usedImposts.add(chosenImp);

            const calc = calculateDoorImpostY(s, parentFrame, framesByOrder.get(s.orderNo) || []);
            const bottomMm = Math.round((s.heightMm - calc.yFromTop) * 10) / 10;

            s.mullions.push({
                orient: 'H',
                x1: 0,
                y1: calc.yFromTop,
                x2: s.widthMm,
                y2: calc.yFromTop,
                full: true,
                posMm: calc.yFromTop,
                cutMm: chosenImp.cutMm,
                bottomMm: bottomMm,
                estimated: true,
                sourceHint: calc.sourceHint,
                label: `Гориз. в створке (~${formatMm(bottomMm)} мм от низа, рез ${formatMm(chosenImp.cutMm)} мм)`
            });
        }

        // Редкий случай вертикального импоста внутри створки (ИВ)
        const frameVertCount = parentFrame ? (parentFrame.mullions || []).filter(m => m.orient === 'V').length : 0;
        if (frameVertCount === 0) {
            const vertCands = candidates.filter(imp => {
                if (usedImposts.has(imp)) return false;
                if (imp.orient !== 'V') return false;
                const diff = s.heightMm - imp.cutMm;
                return diff >= 85 && diff <= 215;
            });
            if (vertCands.length > 0) {
                const chosenV = (s.cell && vertCands.find(imp => imp.cell && imp.cell === s.cell)) || vertCands[0];
                usedImposts.add(chosenV);
                const midX = Math.round((s.widthMm / 2) * 10) / 10;
                s.mullions.push({
                    orient: 'V',
                    x1: midX,
                    y1: 0,
                    x2: midX,
                    y2: s.heightMm,
                    full: true,
                    posMm: midX,
                    cutMm: chosenV.cutMm,
                    estimated: true,
                    sourceHint: 'по центру створки',
                    label: `Верт. в створке (~${formatMm(midX)} мм, рез ${formatMm(chosenV.cutMm)} мм)`
                });
            }
        }
    }
}

// Расчёт высоты горизонтального импоста в створке/двери (от верха створки)
function calculateDoorImpostY(sash, parentFrame, orderFrames) {
    const sashH = sash.heightMm;
    const frameH = parentFrame ? parentFrame.heightMm : (sashH + 64);
    const topOffset = Math.max(20, Math.round((frameH - sashH) / 2));

    // 1. Ищем в том же заказе соседнее окно (балконный блок: высота рамы 1000..1750 мм и ниже двери минимум на 350 мм)
    const curItemNum = parseInt(sash.itemNo, 10);
    const windowCandidates = (orderFrames || []).filter(fr =>
        fr !== parentFrame &&
        fr.heightMm >= 1000 &&
        fr.heightMm <= 1750 &&
        (frameH - fr.heightMm) >= 350
    );

    if (windowCandidates.length > 0) {
        windowCandidates.sort((a, b) => {
            const da = isFinite(curItemNum) && isFinite(parseInt(a.itemNo, 10))
                ? Math.abs(parseInt(a.itemNo, 10) - curItemNum) : 99;
            const db = isFinite(curItemNum) && isFinite(parseInt(b.itemNo, 10))
                ? Math.abs(parseInt(b.itemNo, 10) - curItemNum) : 99;
            return da - db;
        });
        const adjWin = windowCandidates[0];
        const rawY = Math.round(adjWin.heightMm - topOffset);
        const clampedY = Math.max(350, Math.min(sashH - 350, rawY));
        return {
            yFromTop: clampedY,
            sourceHint: `по окну изд. ${adjWin.itemNo || ''} (В=${formatMm(adjWin.heightMm)} мм)`
        };
    }

    // 2. Отдельная дверь: стандартная нижняя глухая часть (сэндвич) ~720 мм от низа створки
    const bottomPanel = sashH >= 1650 ? 720 : Math.round(sashH * 0.35);
    const yFromTop = Math.max(300, Math.min(sashH - 300, Math.round(sashH - bottomPanel)));
    return {
        yFromTop: yFromTop,
        sourceHint: 'стандартный уровень двери'
    };
}

function isLaminationPath(pathStr) {
    return /(ламинац|ламинир|laminat|laminac)/i.test(String(pathStr || ''));
}

function parseCsvContent(text, fileName, sourcePath) {
    const fileIsLaminated = isLaminationPath(sourcePath) || isLaminationPath(fileName);
    const lines = text.split(/\r?\n/);
    const frameRows = [];
    const sashRows = [];
    const impostRows = [];
    const stulpRows = [];
    let pendingDataOps = [];
    let pendingProfileAngles = null;
    let afterManualSeparator = false;

    for (let i = 0; i < lines.length; i++) {
        const rawLine = lines[i];
        if (!rawLine || !rawLine.trim()) continue;

        const delimiter = rawLine.includes(';') ? ';' : ',';
        const cols = rawLine.split(delimiter);
        const rowType = safeCol(cols, 0).toUpperCase();

        if (rowType === 'PROFILE') {
            pendingDataOps = [];
            const a1Raw = parseNumberSafe(safeCol(cols, 4));
            const a2Raw = parseNumberSafe(safeCol(cols, 5));
            pendingProfileAngles = {
                a1: isFinite(a1Raw) ? Math.round((a1Raw / 10) * 10) / 10 : null,
                a2: isFinite(a2Raw) ? Math.round((a2Raw / 10) * 10) / 10 : null
            };
            continue;
        }

        if (rowType === 'DATA') {
            pendingDataOps.push({
                op: safeCol(cols, 1),
                valStr: safeCol(cols, 2),
                valRaw: parseNumberSafe(safeCol(cols, 2))
            });
            continue;
        }

        if (rowType !== 'BARCODE') {
            continue;
        }

        const currentData = pendingDataOps;
        const currentAngles = afterManualSeparator ? null : pendingProfileAngles;
        pendingDataOps = [];
        pendingProfileAngles = null;

        const code7 = safeCol(cols, 7);
        const col1Raw = safeCol(cols, 1);

        // Пустая строка-разделитель BARCODE;0;0;0;... — после неё идут короткие детали ручной резки без PROFILE
        if (!code7 && (col1Raw === '0' || !col1Raw)) {
            afterManualSeparator = true;
            continue;
        }

        const elemCode15 = safeCol(cols, 15).toUpperCase();
        const tokens = code7.split('/').map(t => t.trim());
        const prefix = (tokens[0] || '').toUpperCase();

        const orderNo = (tokens.length > 1 && tokens[1]) ? tokens[1] : (tokens[0] || 'Без номера');
        const itemNo = (tokens.length > 2 && tokens[2]) ? tokens[2] : '';

        const isStulp = prefix.startsWith('Ш');
        const isFixedSash = prefix.startsWith('Г') || elemCode15.startsWith('ГС');
        const isFrame = (prefix === 'P') || (!prefix && elemCode15 === 'Р');
        const isSash = prefix.startsWith('C') || elemCode15.startsWith('С') || isFixedSash;
        const isImpost = !isStulp && (prefix.startsWith('I') || elemCode15.startsWith('И'));

        if (isStulp) {
            const shCutRaw = parseNumberSafe(col1Raw);
            const shCutMm = isFinite(shCutRaw) && shCutRaw > 0 ? Math.round((shCutRaw / 10) * 10) / 10 : 0;
            if (shCutMm > 0) {
                stulpRows.push({
                    orderNo: orderNo,
                    itemNo: itemNo,
                    code: prefix || 'Ш1',
                    barcodeCode: code7,
                    cutMm: shCutMm,
                    article: safeCol(cols, 2),
                    cell: safeCol(cols, 18),
                    steel: safeCol(cols, 12),
                    isManualCut: afterManualSeparator
                });
            }
            continue;
        }

        if (isImpost) {
            const impCutRaw = parseNumberSafe(col1Raw);
            const impCutMm = isFinite(impCutRaw) && impCutRaw > 0 ? Math.round((impCutRaw / 10) * 10) / 10 : 0;
            if (impCutMm > 0) {
                const isHorizImp = elemCode15.startsWith('ИГ');
                const isVertImp = elemCode15.startsWith('ИВ');
                const impMullionOps = currentData.filter(d => d.op === '05' && isFinite(d.valRaw) && d.valRaw > 0);
                impostRows.push({
                    orderNo: orderNo,
                    itemNo: itemNo,
                    code: prefix || elemCode15,
                    barcodeCode: code7,
                    elem: elemCode15,
                    orient: isHorizImp ? 'H' : (isVertImp ? 'V' : ''),
                    cutMm: impCutMm,
                    article: safeCol(cols, 2),
                    cell: safeCol(cols, 18),
                    mullionOps: impMullionOps,
                    isManualCut: afterManualSeparator
                });
            }
            continue;
        }

        if (!isFrame && !isSash) {
            continue;
        }

        let wRaw = parseNumberSafe(safeCol(cols, 3));
        let hRaw = parseNumberSafe(safeCol(cols, 4));

        if (!isFinite(wRaw) || wRaw <= 0 || !isFinite(hRaw) || hRaw <= 0) {
            const fallback = extractDimsFromEncodedCol(safeCol(cols, 14));
            if (fallback) {
                if (!isFinite(wRaw) || wRaw <= 0) wRaw = fallback.widthRaw;
                if (!isFinite(hRaw) || hRaw <= 0) hRaw = fallback.heightRaw;
            }
        }

        const widthMm = isFinite(wRaw) && wRaw > 0 ? Math.round((wRaw / 10) * 10) / 10 : 0;
        const heightMm = isFinite(hRaw) && hRaw > 0 ? Math.round((hRaw / 10) * 10) / 10 : 0;
        const cutRaw = parseNumberSafe(col1Raw);
        const cutMm = isFinite(cutRaw) && cutRaw > 0 ? Math.round((cutRaw / 10) * 10) / 10 : 0;

        const mullionOps = currentData.filter(d => d.op === '05' && isFinite(d.valRaw) && d.valRaw > 0);
        const outerDrainageOps = currentData.filter(d => d.op === '02');
        const hiddenDrainageOps = currentData.filter(d => d.op === '07');
        const handlePosOps = currentData.filter(d => (d.op === '12' || d.op === '12-2' || d.op === '13') && isFinite(d.valRaw) && d.valRaw > 0);
        const hasHandleRPlus = cols.some(c => String(c || '').trim().toUpperCase() === 'R+');

        const rowObj = {
            entityType: isFrame ? 'frame' : 'sash',
            subCode: isFixedSash ? (elemCode15 || prefix || 'ГС-1') : (isSash ? (prefix || elemCode15 || 'C1') : 'P'),
            barcodeCode: code7,
            isFixedSash: isFixedSash,
            isManualCut: afterManualSeparator,
            fileName: fileName,
            isLaminated: fileIsLaminated,
            orderNo: orderNo,
            itemNo: itemNo,
            wRaw: isFinite(wRaw) ? wRaw : widthMm * 10,
            hRaw: isFinite(hRaw) ? hRaw : heightMm * 10,
            cutRaw: isFinite(cutRaw) ? cutRaw : 0,
            widthMm: widthMm,
            heightMm: heightMm,
            cutMm: cutMm,
            article: safeCol(cols, 2),
            steel: safeCol(cols, 12),
            side: safeCol(cols, 16).toUpperCase(),
            cell: safeCol(cols, 18),
            hasHandleRPlus: hasHandleRPlus,
            mullionOps: mullionOps,
            outerDrainageOps: outerDrainageOps,
            hiddenDrainageOps: hiddenDrainageOps,
            handlePosOps: handlePosOps,
            profileAngles: currentAngles
        };

        if (isFrame) frameRows.push(rowObj);
        else sashRows.push(rowObj);
    }

    const builtFrames = buildEntitiesFromRows(frameRows, 'frame');
    const builtSashes = buildEntitiesFromRows(sashRows, 'sash');

    // Привязываем штульпы (Ш1) к рамам
    const stulpsByOrderItem = new Map();
    for (const sh of stulpRows) {
        const k = sh.orderNo + '|' + sh.itemNo;
        if (!stulpsByOrderItem.has(k)) stulpsByOrderItem.set(k, []);
        stulpsByOrderItem.get(k).push(sh);
    }
    const allImpostsByOrderItem = new Map();
    for (const imp of impostRows) {
        const k = imp.orderNo + '|' + imp.itemNo;
        if (!allImpostsByOrderItem.has(k)) allImpostsByOrderItem.set(k, []);
        allImpostsByOrderItem.get(k).push(imp);
    }
    for (const fr of builtFrames) {
        const k = fr.orderNo + '|' + fr.itemNo;
        fr.stulps = stulpsByOrderItem.get(k) || [];
        fr.itemImposts = allImpostsByOrderItem.get(k) || [];
    }
    for (const s of builtSashes) {
        const k = s.orderNo + '|' + s.itemNo;
        s.itemImposts = allImpostsByOrderItem.get(k) || [];
    }

    // Уточняем многопролётные сетки (32376/1), восстанавливаем импосты рамы (33570/1) и импосты в створках (дверях)
    const sharedUsedImposts = new Set();
    refineMultiBayFrameMullions(builtFrames, impostRows, sharedUsedImposts);
    assignMissingFrameImposts(builtFrames, builtSashes, impostRows, sharedUsedImposts);
    assignDoorAndSashMullions(builtFrames, builtSashes, impostRows, sharedUsedImposts);

    // Распределяем створки по конкретным экземплярам рам
    const sashesByOrderItem = new Map();
    for (const s of builtSashes) {
        const k = s.orderNo + '|' + s.itemNo;
        if (!sashesByOrderItem.has(k)) sashesByOrderItem.set(k, []);
        sashesByOrderItem.get(k).push(s);
    }

    const usedSashSet = new Set();
    const builtCombined = [];

    for (const fr of builtFrames) {
        const k = fr.orderNo + '|' + fr.itemNo;
        const candidates = (sashesByOrderItem.get(k) || []).filter(s => !usedSashSet.has(s));

        const subCodeGroups = new Map();
        for (const s of candidates) {
            if (!subCodeGroups.has(s.subCode)) subCodeGroups.set(s.subCode, []);
            subCodeGroups.get(s.subCode).push(s);
        }

        const matchedSashes = [];
        for (const [subCode, list] of subCodeGroups.entries()) {
            let chosen = null;
            if (fr.cell) {
                chosen = list.find(s => s.cell && s.cell === fr.cell) || null;
            }
            if (!chosen && fr.duplicateIndex > 0) {
                chosen = list.find(s => s.duplicateIndex === fr.duplicateIndex) || null;
            }
            if (!chosen) {
                chosen = list[0];
            }
            if (chosen) {
                usedSashSet.add(chosen);
                matchedSashes.push(chosen);
            }
        }

        const comparison = matchSashesToFrameSpans(fr, matchedSashes);
        fr.frameSpanComparison = comparison;
        const anyTooLarge = fr.isTooLarge || matchedSashes.some(s => s.isTooLarge);
        const anyTooSmall = fr.isTooSmall || matchedSashes.some(s => s.isTooSmall);
        const anyOversize = anyTooLarge || anyTooSmall;
        const oversizeReasons = [
            ...fr.oversizeReasons.map(r => `рама: ${r}`),
            ...matchedSashes.flatMap(s => s.oversizeReasons.map(r => `${s.subCode}: ${r}`))
        ];

        const itemManualCut = fr.hasManualCut
            || matchedSashes.some(s => s.hasManualCut)
            || (impostRows.some(imp => imp.orderNo === fr.orderNo && imp.itemNo === fr.itemNo && imp.isManualCut));

        builtCombined.push({
            entityType: 'combined',
            fileName: fr.fileName,
            isLaminated: !!fr.isLaminated || matchedSashes.some(s => s.isLaminated),
            orderNo: fr.orderNo,
            itemNo: fr.itemNo,
            duplicateIndex: fr.duplicateIndex,
            duplicateTotal: fr.duplicateTotal,
            widthMm: fr.widthMm,
            heightMm: fr.heightMm,
            article: fr.article,
            cell: fr.cell,
            frame: fr,
            sashes: matchedSashes,
            stulps: fr.stulps || [],
            itemImposts: fr.itemImposts || [],
            barcodeCode: fr.barcodeCode || '',
            mullions: fr.mullions,
            outerDrainages: fr.outerDrainages,
            hiddenDrainages: fr.hiddenDrainages,
            spanComparison: comparison,
            bars: fr.bars,
            hasAluThreshold: !!fr.hasAluThreshold,
            aluThresholdArticle: fr.aluThresholdArticle || '',
            hasManualCut: itemManualCut,
            isOversize: anyOversize,
            isTooLarge: anyTooLarge,
            isTooSmall: anyTooSmall,
            oversizeReasons: oversizeReasons
        });
    }

    // Отдельные створки (в т.ч. глухие Г1/ГС-1 без рамы в файле) тоже показываем в режиме «Изделие», чтобы они не терялись
    for (const s of builtSashes) {
        if (usedSashSet.has(s)) continue;
        builtCombined.push(Object.assign({}, s, {
            entityType: 'combined',
            isStandaloneSash: true,
            sashes: [s],
            stulps: [],
            spanComparison: null
        }));
    }

    return [...builtCombined, ...builtFrames, ...builtSashes];
}

function buildEntitiesFromRows(rows, entityType) {
    const buckets = new Map();
    const bucketOrder = [];

    for (const row of rows) {
        const subKey = entityType === 'sash' ? row.subCode : 'P';
        const key = `${entityType}||${row.orderNo}||${row.itemNo}||${subKey}||${row.widthMm}||${row.heightMm}`;
        if (!buckets.has(key)) {
            buckets.set(key, []);
            bucketOrder.push(key);
        }
        buckets.get(key).push(row);
    }

    const result = [];
    for (const key of bucketOrder) {
        const groupRows = buckets.get(key);
        const subEntities = splitRowsIntoQuadruples(groupRows);
        const subTotal = subEntities.length;

        subEntities.forEach((bars, subIdx) => {
            const first = bars[0];
            const mullions = computeMullionsForEntity(bars, first.widthMm, first.heightMm, entityType);
            const oversize = checkOversize(first.widthMm, first.heightMm);

            let handleSide = '';
            let handlePosMm = null;
            for (const b of bars) {
                if (b.hasHandleRPlus && b.side) {
                    handleSide = b.side;
                    if (b.handlePosOps && b.handlePosOps.length > 0) {
                        handlePosMm = Math.round((b.handlePosOps[0].valRaw / 10) * 10) / 10;
                    }
                    break;
                }
            }

            const outerDrainages = [];
            const hiddenDrainages = [];
            for (const b of bars) {
                for (const op of (b.outerDrainageOps || [])) {
                    outerDrainages.push({
                        side: b.side || '—',
                        valStr: op.valStr,
                        mm: isFinite(op.valRaw) ? Math.round((op.valRaw / 10) * 10) / 10 : null
                    });
                }
                for (const op of (b.hiddenDrainageOps || [])) {
                    hiddenDrainages.push({
                        side: b.side || '—',
                        valStr: op.valStr,
                        mm: isFinite(op.valRaw) ? Math.round((op.valRaw / 10) * 10) / 10 : null
                    });
                }
            }

            let cellValue = '';
            for (const b of bars) {
                if (b.cell && b.cell.toUpperCase() !== 'R+') {
                    cellValue = b.cell;
                    break;
                }
            }

            const aluInfo = detectAluThresholdFromBars(bars, entityType);
            const hasManualCut = bars.some(b => b.isManualCut);
            const isFixedSash = bars.some(b => b.isFixedSash);

            const fallbackBarcode = first.barcodeCode || ((entityType === 'frame' ? 'P' : (first.subCode || 'C1')) + '/' + first.orderNo + (first.itemNo ? ('/' + first.itemNo) : ''));

            result.push({
                entityType: entityType,
                hasAluThreshold: aluInfo.hasAlu,
                aluThresholdArticle: aluInfo.article,
                hasManualCut: hasManualCut,
                isFixedSash: isFixedSash,
                subCode: first.subCode,
                barcodeCode: fallbackBarcode,
                fileName: first.fileName,
                isLaminated: !!first.isLaminated,
                orderNo: first.orderNo,
                itemNo: first.itemNo,
                duplicateIndex: subTotal > 1 ? (subIdx + 1) : 0,
                duplicateTotal: subTotal,
                widthMm: first.widthMm,
                heightMm: first.heightMm,
                article: first.article,
                cell: cellValue,
                bars: bars,
                mullions: mullions,
                handleSide: handleSide,
                handlePosMm: handlePosMm,
                outerDrainages: outerDrainages,
                hiddenDrainages: hiddenDrainages,
                isOversize: oversize.isOversize,
                isTooLarge: oversize.isTooLarge,
                isTooSmall: oversize.isTooSmall,
                oversizeReasons: oversize.reasons
            });
        });
    }

    return result;
}

function splitRowsIntoQuadruples(rows) {
    const entities = [];
    const remaining = rows.slice();
    const hasSideLabels = rows.some(r => !!r.side);

    while (remaining.length > 0) {
        const currentBars = [];
        const usedSides = new Set();

        // Если у заготовок указана ячейка (кроме R+), стараемся собирать стороны одной ячейки вместе
        const seedCell = remaining.find(r => r.cell && r.cell.toUpperCase() !== 'R+')?.cell || '';

        const hasSlopedSides = remaining.some(r => r.side === 'Л-В' || r.side === 'П-В');
        const maxBarsPerEntity = hasSlopedSides ? 6 : 4;

        if (seedCell) {
            for (let i = 0; i < remaining.length && currentBars.length < maxBarsPerEntity; ) {
                const r = remaining[i];
                const sameCellOrHandle = (r.cell === seedCell) || (r.cell.toUpperCase() === 'R+');
                if (sameCellOrHandle && r.side && !usedSides.has(r.side)) {
                    usedSides.add(r.side);
                    currentBars.push(remaining.splice(i, 1)[0]);
                } else {
                    i++;
                }
            }
        }

        for (let i = 0; i < remaining.length && currentBars.length < maxBarsPerEntity; ) {
            const s = remaining[i].side;
            if (s && !usedSides.has(s)) {
                usedSides.add(s);
                currentBars.push(remaining.splice(i, 1)[0]);
            } else {
                i++;
            }
        }

        // Не добираем дубли уже собранных сторон (иначе у треугольников из 3 сторон и дверей с порогом забирается заготовка соседнего изделия)
        if (!hasSideLabels || currentBars.length === 0) {
            while (currentBars.length < 4 && remaining.length > 0) {
                currentBars.push(remaining.shift());
            }
        } else {
            for (let i = 0; i < remaining.length && currentBars.length < maxBarsPerEntity; ) {
                if (!remaining[i].side) {
                    currentBars.push(remaining.splice(i, 1)[0]);
                } else {
                    i++;
                }
            }
        }

        entities.push(currentBars);
    }

    return entities;
}

function computeMullionsForEntity(bars, widthMm, heightMm, entityType) {
    if (widthMm <= 0 || heightMm <= 0) return [];
    const topGeom = computeTopBarGeometry(bars, widthMm, heightMm);
    const aluInfo = detectAluThresholdFromBars(bars, entityType || 'frame');
    const topXs = [];
    const botXs = [];
    const leftYs = [];
    const rightYs = [];

    for (const bar of bars) {
        if (!bar.mullionOps || bar.mullionOps.length === 0) continue;
        const side = bar.side;
        const isHorizBar = (side === 'В' || side === 'Н');
        const nominalRaw = (isHorizBar ? widthMm : heightMm) * 10;
        const cutRaw = bar.cutRaw > 0 ? bar.cutRaw : (nominalRaw + 60);
        // Припуск на сварку в начале заготовки (0 мм если угол 90°, иначе 3 мм)
        let weldStartRaw = 30;
        if (bar.profileAngles && bar.profileAngles.a1 !== null) {
            weldStartRaw = Math.abs(bar.profileAngles.a1 - 90) < 1.5 ? 0 : 30;
        } else if (cutRaw >= nominalRaw) {
            weldStartRaw = Math.max(0, (cutRaw - nominalRaw) / 2);
        }

        const netBarLenMm = getBarNetLengthMm(bar) || (isHorizBar ? widthMm : heightMm);
        // Если стойка 'П' стоит на алюминиевом пороге (90° снизу), её нижний край поднят на высоту порога (~20 мм)
        const botThreshMm = (aluInfo.hasAlu && (side === 'П' || side === 'Л')) ? aluInfo.threshOffsetMm : 0;
        // Верхний край левой стойки 'Л' смещён вниз, если стойка короче (высоты рамы - порог)
        const availVertH = Math.max(1, heightMm - botThreshMm);
        const leftTopStartMm = (side === 'Л' && netBarLenMm < availVertH - 10)
            ? Math.max(0, availVertH - netBarLenMm)
            : 0;
        // Правый край верхней заготовки 'В' равен topGeom.topEndX (для трапеции 31980/1 это 1990 мм, а не 2740 мм!)
        const topBarRightX = (side === 'В' && topGeom.hasFlatTop && netBarLenMm < widthMm - 10)
            ? topGeom.topEndX
            : widthMm;

        for (const op of bar.mullionOps) {
            const distFromBarStartMm = Math.max(0, (op.valRaw - weldStartRaw) / 10);

            if (side === 'В') {
                // Верхняя заготовка идёт справа налево от своего правого торца topBarRightX
                const x = Math.round((topBarRightX - distFromBarStartMm) * 10) / 10;
                if (x > 5 && x < widthMm - 5) topXs.push({ x: x, side: 'В' });
            } else if (side === 'Н') {
                // Нижняя заготовка идёт слева направо
                const x = Math.round(distFromBarStartMm * 10) / 10;
                if (x > 5 && x < widthMm - 5) botXs.push({ x: x, side: 'Н' });
            } else if (side === 'Л') {
                // Левая заготовка идёт сверху вниз (от своего верхнего торца leftTopStartMm)
                const y = Math.round((leftTopStartMm + distFromBarStartMm) * 10) / 10;
                if (y > 5 && y < heightMm - 5) leftYs.push({ y: y, side: 'Л' });
            } else if (side === 'П') {
                // Правая заготовка идёт снизу вверх (от heightMm - botThreshMm)
                const y = Math.round(((heightMm - botThreshMm) - distFromBarStartMm) * 10) / 10;
                if (y > 5 && y < heightMm - 5) rightYs.push({ y: y, side: 'П' });
            }
        }
    }

    const mullions = [];
    const TOL = 8.0;

    const usedBot = new Set();
    const partialTop = [];
    for (const t of topXs) {
        let matchIdx = -1;
        for (let i = 0; i < botXs.length; i++) {
            if (!usedBot.has(i) && Math.abs(t.x - botXs[i].x) <= TOL) {
                matchIdx = i;
                break;
            }
        }
        if (matchIdx >= 0) {
            usedBot.add(matchIdx);
            const avgX = Math.round(((t.x + botXs[matchIdx].x) / 2) * 10) / 10;
            mullions.push({
                orient: 'V', x1: avgX, y1: 0, x2: avgX, y2: heightMm,
                full: true, posMm: avgX, label: `Верт. ${formatMm(avgX)} мм`
            });
        } else {
            partialTop.push(t);
        }
    }
    const partialBot = botXs.filter((_, i) => !usedBot.has(i));

    const usedRight = new Set();
    const partialLeft = [];
    for (const l of leftYs) {
        let matchIdx = -1;
        for (let i = 0; i < rightYs.length; i++) {
            if (!usedRight.has(i) && Math.abs(l.y - rightYs[i].y) <= TOL) {
                matchIdx = i;
                break;
            }
        }
        if (matchIdx >= 0) {
            usedRight.add(matchIdx);
            const avgY = Math.round(((l.y + rightYs[matchIdx].y) / 2) * 10) / 10;
            mullions.push({
                orient: 'H', x1: 0, y1: avgY, x2: widthMm, y2: avgY,
                full: true, posMm: avgY, label: `Гориз. ${formatMm(avgY)} мм`
            });
        } else {
            partialLeft.push(l);
        }
    }
    const partialRight = rightYs.filter((_, i) => !usedRight.has(i));

    const horizYs = mullions.filter(m => m.orient === 'H').map(m => m.y1).sort((a, b) => a - b);
    for (const t of partialTop) {
        const hasTarget = horizYs.length > 0;
        const targetY = hasTarget ? horizYs[0] : heightMm;
        mullions.push({
            orient: 'V', x1: t.x, y1: 0, x2: t.x, y2: targetY,
            full: !hasTarget, posMm: t.x, label: `Верт.${hasTarget ? ' (верх)' : ''} ${formatMm(t.x)} мм`
        });
    }
    for (const bt of partialBot) {
        const hasTarget = horizYs.length > 0;
        const targetY = hasTarget ? horizYs[horizYs.length - 1] : 0;
        mullions.push({
            orient: 'V', x1: bt.x, y1: targetY, x2: bt.x, y2: heightMm,
            full: !hasTarget, posMm: bt.x, label: `Верт.${hasTarget ? ' (низ)' : ''} ${formatMm(bt.x)} мм`
        });
    }

    const vertXs = mullions.filter(m => m.orient === 'V').map(m => m.x1).sort((a, b) => a - b);
    for (const l of partialLeft) {
        const hasTarget = vertXs.length > 0;
        const targetX = hasTarget ? vertXs[0] : widthMm;
        mullions.push({
            orient: 'H', x1: 0, y1: l.y, x2: targetX, y2: l.y,
            full: !hasTarget, posMm: l.y, label: `Гориз.${hasTarget ? ' (лево)' : ''} ${formatMm(l.y)} мм`
        });
    }
    for (const rt of partialRight) {
        const hasTarget = vertXs.length > 0;
        const targetX = hasTarget ? vertXs[vertXs.length - 1] : 0;
        mullions.push({
            orient: 'H', x1: targetX, y1: rt.y, x2: widthMm, y2: rt.y,
            full: !hasTarget, posMm: rt.y, label: `Гориз.${hasTarget ? ' (право)' : ''} ${formatMm(rt.y)} мм`
        });
    }

    return mullions;
}

