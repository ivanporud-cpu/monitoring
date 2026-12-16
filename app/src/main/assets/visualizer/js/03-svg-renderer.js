let realisticSvgUidCounter = 0;

function shouldUseSvgShadows() {
    if (document.documentElement && document.documentElement.classList.contains('low-spec-mode')) return false;
    return !(typeof isTvModeActive === 'function' && isTvModeActive());
}

function svgFilterAttr(filterId) {
    return shouldUseSvgShadows() ? ` filter="url(#${filterId})"` : '';
}

// Реальные видимые ширины ПВХ-профилей (мм) для точного соблюдения пропорций
function getFrameFaceMm(article) {
    const a = String(article || '').toUpperCase();
    if (a.includes('DD ') || a.includes('GD ') || a.includes('/74') || a.includes('R360') || a.includes('R670') || a.includes('ДВЕР')) {
        return 70;
    }
    return 64;
}

function getSashFaceMm(article) {
    const a = String(article || '').toUpperCase();
    if (a.includes('DD ') || a.includes('GD ') || a.includes('/118')) return 118;
    if (a.includes('S360.10')) return 105;
    if (a.includes('007 06 1006')) return 104;
    if (a.includes('S670.10')) return 100;
    return 78;
}

function getImpostFaceMm(article) {
    const a = String(article || '').toUpperCase();
    if (a.includes('DD ') || a.includes('GD ') || a.includes('/118')) return 92;
    return 80;
}

function buildRealisticDefs(uid, isLaminated) {
    const woodPatterns = isLaminated ? `
            <pattern id="${uid}_woodH" width="72" height="18" patternUnits="userSpaceOnUse">
                <path d="M0 3.2 Q 18 1.6 36 3.5 T 72 3.2" fill="none" stroke="#281207" stroke-width="0.95" opacity="0.34"/>
                <path d="M0 7.4 Q 20 8.9 42 7.1 T 72 7.6" fill="none" stroke="#b9835c" stroke-width="0.65" opacity="0.22"/>
                <path d="M0 11.2 Q 16 9.8 34 11.6 T 72 11.0" fill="none" stroke="#230f05" stroke-width="1.05" opacity="0.30"/>
                <path d="M0 15.2 Q 22 16.4 46 14.8 T 72 15.3" fill="none" stroke="#a66f48" stroke-width="0.55" opacity="0.20"/>
            </pattern>
            <pattern id="${uid}_woodV" width="18" height="72" patternUnits="userSpaceOnUse">
                <path d="M3.2 0 Q 1.6 18 3.5 36 T 3.2 72" fill="none" stroke="#281207" stroke-width="0.95" opacity="0.34"/>
                <path d="M7.4 0 Q 8.9 20 7.1 42 T 7.6 72" fill="none" stroke="#b9835c" stroke-width="0.65" opacity="0.22"/>
                <path d="M11.2 0 Q 9.8 16 11.6 34 T 11.0 72" fill="none" stroke="#230f05" stroke-width="1.05" opacity="0.30"/>
                <path d="M15.2 0 Q 16.4 22 14.8 46 T 15.3 72" fill="none" stroke="#a66f48" stroke-width="0.55" opacity="0.20"/>
            </pattern>
            <pattern id="${uid}_woodD" width="44" height="44" patternUnits="userSpaceOnUse" patternTransform="rotate(-24)">
                <path d="M0 6 Q 14 4 28 6.5 T 44 6" fill="none" stroke="#281207" stroke-width="0.9" opacity="0.28"/>
                <path d="M0 16 Q 16 18 32 15.5 T 44 16" fill="none" stroke="#b9835c" stroke-width="0.6" opacity="0.18"/>
                <path d="M0 28 Q 12 26 26 28.5 T 44 28" fill="none" stroke="#230f05" stroke-width="0.95" opacity="0.26"/>
                <path d="M0 38 Q 15 40 30 37.5 T 44 38" fill="none" stroke="#a66f48" stroke-width="0.55" opacity="0.17"/>
            </pattern>
    ` : '';

    const pvcGradients = isLaminated ? `
            <linearGradient id="${uid}_pvcTop" x1="0%" y1="0%" x2="0%" y2="100%">
                <stop offset="0%" stop-color="#8b593a"/>
                <stop offset="24%" stop-color="#734529"/>
                <stop offset="72%" stop-color="#59321b"/>
                <stop offset="100%" stop-color="#3e2111"/>
            </linearGradient>
            <linearGradient id="${uid}_pvcBot" x1="0%" y1="0%" x2="0%" y2="100%">
                <stop offset="0%" stop-color="#7c4e32"/>
                <stop offset="28%" stop-color="#663d24"/>
                <stop offset="78%" stop-color="#4e2c18"/>
                <stop offset="100%" stop-color="#371d0f"/>
            </linearGradient>
            <linearGradient id="${uid}_pvcLeft" x1="0%" y1="0%" x2="100%" y2="0%">
                <stop offset="0%" stop-color="#885738"/>
                <stop offset="26%" stop-color="#6f4327"/>
                <stop offset="74%" stop-color="#56301a"/>
                <stop offset="100%" stop-color="#3b1f10"/>
            </linearGradient>
            <linearGradient id="${uid}_pvcRight" x1="0%" y1="0%" x2="100%" y2="0%">
                <stop offset="0%" stop-color="#7a4c30"/>
                <stop offset="28%" stop-color="#643b22"/>
                <stop offset="76%" stop-color="#4d2b17"/>
                <stop offset="100%" stop-color="#361c0e"/>
            </linearGradient>
            <linearGradient id="${uid}_pvcPoly" x1="0%" y1="0%" x2="100%" y2="100%">
                <stop offset="0%" stop-color="#865537"/>
                <stop offset="38%" stop-color="#6b4026"/>
                <stop offset="75%" stop-color="#522e19"/>
                <stop offset="100%" stop-color="#391e0f"/>
            </linearGradient>
            <linearGradient id="${uid}_impostV" x1="0%" y1="0%" x2="100%" y2="0%">
                <stop offset="0%" stop-color="#432413"/>
                <stop offset="18%" stop-color="#875638"/>
                <stop offset="52%" stop-color="#6c4126"/>
                <stop offset="84%" stop-color="#532f19"/>
                <stop offset="100%" stop-color="#381d0f"/>
            </linearGradient>
            <linearGradient id="${uid}_impostH" x1="0%" y1="0%" x2="0%" y2="100%">
                <stop offset="0%" stop-color="#89583a"/>
                <stop offset="22%" stop-color="#704327"/>
                <stop offset="72%" stop-color="#56311a"/>
                <stop offset="100%" stop-color="#391e0f"/>
            </linearGradient>
            <linearGradient id="${uid}_stulpV" x1="0%" y1="0%" x2="100%" y2="0%">
                <stop offset="0%" stop-color="#3e2111"/>
                <stop offset="22%" stop-color="#835335"/>
                <stop offset="56%" stop-color="#673e24"/>
                <stop offset="85%" stop-color="#4f2d18"/>
                <stop offset="100%" stop-color="#351b0d"/>
            </linearGradient>
            <linearGradient id="${uid}_sandwich" x1="0%" y1="0%" x2="100%" y2="100%">
                <stop offset="0%" stop-color="#72462b"/>
                <stop offset="55%" stop-color="#5f3820"/>
                <stop offset="100%" stop-color="#4a2a16"/>
            </linearGradient>
            <linearGradient id="${uid}_hwMetal" x1="0%" y1="0%" x2="100%" y2="100%">
                <stop offset="0%" stop-color="#8c6246"/>
                <stop offset="45%" stop-color="#633f28"/>
                <stop offset="100%" stop-color="#3d2415"/>
            </linearGradient>
    ` : `
            <linearGradient id="${uid}_pvcTop" x1="0%" y1="0%" x2="0%" y2="100%">
                <stop offset="0%" stop-color="#ffffff"/>
                <stop offset="22%" stop-color="#f7f9fc"/>
                <stop offset="72%" stop-color="#e8eef4"/>
                <stop offset="100%" stop-color="#cdd6e0"/>
            </linearGradient>
            <linearGradient id="${uid}_pvcBot" x1="0%" y1="0%" x2="0%" y2="100%">
                <stop offset="0%" stop-color="#fcfdff"/>
                <stop offset="28%" stop-color="#edf2f7"/>
                <stop offset="78%" stop-color="#dce3ec"/>
                <stop offset="100%" stop-color="#c0cad5"/>
            </linearGradient>
            <linearGradient id="${uid}_pvcLeft" x1="0%" y1="0%" x2="100%" y2="0%">
                <stop offset="0%" stop-color="#ffffff"/>
                <stop offset="24%" stop-color="#f4f7fb"/>
                <stop offset="74%" stop-color="#e4ebf2"/>
                <stop offset="100%" stop-color="#cbd4df"/>
            </linearGradient>
            <linearGradient id="${uid}_pvcRight" x1="0%" y1="0%" x2="100%" y2="0%">
                <stop offset="0%" stop-color="#fbfdff"/>
                <stop offset="26%" stop-color="#eef3f8"/>
                <stop offset="76%" stop-color="#dde5ee"/>
                <stop offset="100%" stop-color="#c2ccd8"/>
            </linearGradient>
            <linearGradient id="${uid}_pvcPoly" x1="0%" y1="0%" x2="100%" y2="100%">
                <stop offset="0%" stop-color="#ffffff"/>
                <stop offset="38%" stop-color="#f3f6fa"/>
                <stop offset="75%" stop-color="#e4ebf2"/>
                <stop offset="100%" stop-color="#cbd5e0"/>
            </linearGradient>
            <linearGradient id="${uid}_impostV" x1="0%" y1="0%" x2="100%" y2="0%">
                <stop offset="0%" stop-color="#c6d0db"/>
                <stop offset="18%" stop-color="#ffffff"/>
                <stop offset="52%" stop-color="#f3f7fb"/>
                <stop offset="84%" stop-color="#e3eaf2"/>
                <stop offset="100%" stop-color="#bcc6d2"/>
            </linearGradient>
            <linearGradient id="${uid}_impostH" x1="0%" y1="0%" x2="0%" y2="100%">
                <stop offset="0%" stop-color="#ffffff"/>
                <stop offset="22%" stop-color="#f6f9fc"/>
                <stop offset="72%" stop-color="#e6edf4"/>
                <stop offset="100%" stop-color="#bcc6d2"/>
            </linearGradient>
            <linearGradient id="${uid}_stulpV" x1="0%" y1="0%" x2="100%" y2="0%">
                <stop offset="0%" stop-color="#bcc6d2"/>
                <stop offset="22%" stop-color="#ffffff"/>
                <stop offset="56%" stop-color="#f2f6fa"/>
                <stop offset="85%" stop-color="#dfe7f0"/>
                <stop offset="100%" stop-color="#b5c0cd"/>
            </linearGradient>
            <linearGradient id="${uid}_sandwich" x1="0%" y1="0%" x2="100%" y2="100%">
                <stop offset="0%" stop-color="#f7f9fb"/>
                <stop offset="55%" stop-color="#edf1f5"/>
                <stop offset="100%" stop-color="#e0e6ed"/>
            </linearGradient>
            <linearGradient id="${uid}_hwMetal" x1="0%" y1="0%" x2="100%" y2="100%">
                <stop offset="0%" stop-color="#ffffff"/>
                <stop offset="45%" stop-color="#e8edf3"/>
                <stop offset="100%" stop-color="#c3cdd8"/>
            </linearGradient>
    `;

    return `
        <defs>
            ${shouldUseSvgShadows() ? `
            <filter id="${uid}_winShadow" x="-15%" y="-15%" width="135%" height="135%">
                <feDropShadow dx="1.8" dy="3.2" stdDeviation="3.0" flood-color="#0b1220" flood-opacity="0.30"/>
            </filter>
            <filter id="${uid}_sashShadow" x="-20%" y="-20%" width="145%" height="145%">
                <feDropShadow dx="1.3" dy="1.7" stdDeviation="1.6" flood-color="#0f172a" flood-opacity="0.40"/>
            </filter>
            <filter id="${uid}_hwShadow" x="-40%" y="-40%" width="190%" height="190%">
                <feDropShadow dx="0.9" dy="1.2" stdDeviation="0.9" flood-color="#0f172a" flood-opacity="0.38"/>
            </filter>` : ''}

            ${woodPatterns}
            ${pvcGradients}

            <linearGradient id="${uid}_glass" x1="8%" y1="4%" x2="92%" y2="96%">
                <stop offset="0%" stop-color="#cce5f5"/>
                <stop offset="32%" stop-color="#b1d6ec"/>
                <stop offset="65%" stop-color="#c9e3f4"/>
                <stop offset="100%" stop-color="#96c2de"/>
            </linearGradient>
            <linearGradient id="${uid}_glassGlare" x1="0%" y1="0%" x2="100%" y2="100%">
                <stop offset="0%" stop-color="#ffffff" stop-opacity="0.46"/>
                <stop offset="45%" stop-color="#ffffff" stop-opacity="0.16"/>
                <stop offset="100%" stop-color="#ffffff" stop-opacity="0.02"/>
            </linearGradient>

            <linearGradient id="${uid}_aluThresh" x1="0%" y1="0%" x2="0%" y2="100%">
                <stop offset="0%" stop-color="#e5e9ee"/>
                <stop offset="28%" stop-color="#b3bcc6"/>
                <stop offset="62%" stop-color="#d4dbe2"/>
                <stop offset="100%" stop-color="#838d98"/>
            </linearGradient>
        </defs>
    `;
}

function renderGlassPaneSvg(x, y, w, h, scale, uid, paneKey, isSandwich, isLaminated) {
    if (w <= 1.5 || h <= 1.5) return '';
    const clipId = `${uid}_gp_${paneKey}`;
    const gasketW = Math.max(0.85, Math.min(2.0, 3.2 * scale));
    const spacerInset = gasketW + Math.max(0.9, Math.min(1.8, 2.5 * scale));
    const innerSh = Math.max(1.5, Math.min(3.5, 6 * scale));

    if (isSandwich) {
        return `
            <g>
                <rect x="${x.toFixed(1)}" y="${y.toFixed(1)}" width="${w.toFixed(1)}" height="${h.toFixed(1)}" fill="url(#${uid}_sandwich)"/>
                ${isLaminated ? `<rect x="${x.toFixed(1)}" y="${y.toFixed(1)}" width="${w.toFixed(1)}" height="${h.toFixed(1)}" fill="url(#${uid}_woodV)" opacity="0.72"/>` : ''}
                <rect x="${x.toFixed(1)}" y="${y.toFixed(1)}" width="${w.toFixed(1)}" height="${innerSh.toFixed(1)}" fill="#0f172a" opacity="0.16"/>
                <rect x="${x.toFixed(1)}" y="${y.toFixed(1)}" width="${innerSh.toFixed(1)}" height="${h.toFixed(1)}" fill="#0f172a" opacity="0.12"/>
                <rect x="${(x + gasketW * 0.5).toFixed(1)}" y="${(y + gasketW * 0.5).toFixed(1)}" width="${Math.max(0.5, w - gasketW).toFixed(1)}" height="${Math.max(0.5, h - gasketW).toFixed(1)}" fill="none" stroke="#181c22" stroke-width="${gasketW.toFixed(2)}"/>
            </g>
        `;
    }

    // Диагональные световые блики на стеклопакете (обрезаны строго по границам стекла)
    const s1x1 = x - h * 0.15;
    const s1w = Math.max(8, w * 0.28);
    const s2x1 = x + w * 0.44;
    const s2w = Math.max(4, w * 0.12);
    const slant = h * 0.52;

    const streak1 = `${s1x1.toFixed(1)},${(y + h).toFixed(1)} ${(s1x1 + s1w).toFixed(1)},${(y + h).toFixed(1)} ${(s1x1 + s1w + slant).toFixed(1)},${y.toFixed(1)} ${(s1x1 + slant).toFixed(1)},${y.toFixed(1)}`;
    const streak2 = `${s2x1.toFixed(1)},${(y + h).toFixed(1)} ${(s2x1 + s2w).toFixed(1)},${(y + h).toFixed(1)} ${(s2x1 + s2w + slant).toFixed(1)},${y.toFixed(1)} ${(s2x1 + slant).toFixed(1)},${y.toFixed(1)}`;

    const showSpacer = (w > spacerInset * 2 + 5) && (h > spacerInset * 2 + 5);

    return `
        <g>
            <clipPath id="${clipId}">
                <rect x="${x.toFixed(1)}" y="${y.toFixed(1)}" width="${w.toFixed(1)}" height="${h.toFixed(1)}"/>
            </clipPath>
            <rect x="${x.toFixed(1)}" y="${y.toFixed(1)}" width="${w.toFixed(1)}" height="${h.toFixed(1)}" fill="url(#${uid}_glass)"/>
            <g clip-path="url(#${clipId})">
                <polygon points="${streak1}" fill="url(#${uid}_glassGlare)"/>
                <polygon points="${streak2}" fill="#ffffff" opacity="0.22"/>
                <rect x="${x.toFixed(1)}" y="${y.toFixed(1)}" width="${w.toFixed(1)}" height="${(innerSh * 1.15).toFixed(1)}" fill="#0e2238" opacity="0.20"/>
                <rect x="${x.toFixed(1)}" y="${y.toFixed(1)}" width="${innerSh.toFixed(1)}" height="${h.toFixed(1)}" fill="#0e2238" opacity="0.15"/>
                ${showSpacer ? `
                    <rect x="${(x + spacerInset).toFixed(1)}" y="${(y + spacerInset).toFixed(1)}" width="${(w - spacerInset * 2).toFixed(1)}" height="${(h - spacerInset * 2).toFixed(1)}" fill="none" stroke="#8a97a6" stroke-width="0.85" opacity="0.62"/>
                    <rect x="${(x + spacerInset + 0.8).toFixed(1)}" y="${(y + spacerInset + 0.8).toFixed(1)}" width="${Math.max(0.5, w - (spacerInset + 0.8) * 2).toFixed(1)}" height="${Math.max(0.5, h - (spacerInset + 0.8) * 2).toFixed(1)}" fill="none" stroke="#eaf1f7" stroke-width="0.6" opacity="0.55"/>
                ` : ''}
            </g>
            <rect x="${(x + gasketW * 0.5).toFixed(1)}" y="${(y + gasketW * 0.5).toFixed(1)}" width="${Math.max(0.5, w - gasketW).toFixed(1)}" height="${Math.max(0.5, h - gasketW).toFixed(1)}" fill="none" stroke="#1a1f26" stroke-width="${gasketW.toFixed(2)}"/>
        </g>
    `;
}

function renderAluThresholdSvg(x, y, w, h, uid) {
    if (w <= 2 || h <= 0.5) return '';
    const mid1 = y + h * 0.34;
    const mid2 = y + h * 0.66;
    return `
        <g>
            <rect x="${x.toFixed(1)}" y="${y.toFixed(1)}" width="${w.toFixed(1)}" height="${h.toFixed(1)}" fill="url(#${uid}_aluThresh)" stroke="#5c6672" stroke-width="0.9"/>
            <line x1="${(x + 0.8).toFixed(1)}" y1="${(y + 0.7).toFixed(1)}" x2="${(x + w - 0.8).toFixed(1)}" y2="${(y + 0.7).toFixed(1)}" stroke="#2b323b" stroke-width="0.85" opacity="0.75"/>
            ${h >= 3.2 ? `
                <line x1="${(x + 1).toFixed(1)}" y1="${mid1.toFixed(1)}" x2="${(x + w - 1).toFixed(1)}" y2="${mid1.toFixed(1)}" stroke="#66707c" stroke-width="0.55" opacity="0.65"/>
                <line x1="${(x + 1).toFixed(1)}" y1="${mid2.toFixed(1)}" x2="${(x + w - 1).toFixed(1)}" y2="${mid2.toFixed(1)}" stroke="#f3f6fa" stroke-width="0.55" opacity="0.7"/>
            ` : ''}
        </g>
    `;
}

function renderMiteredProfileFrameSvg(x, y, w, h, tSide, tTop, tBot, beadPx, hasAluBottom, uid, isSash, isLaminated) {
    const ix = x + tSide;
    const iy = y + tTop;
    const iw = Math.max(1, w - tSide * 2);
    const ih = Math.max(1, h - tTop - tBot);

    const x2 = x + w;
    const y2 = y + h;
    const ix2 = ix + iw;
    const iy2 = iy + ih;

    const threshY = y2 - tBot;

    const topPts = `${x.toFixed(1)},${y.toFixed(1)} ${x2.toFixed(1)},${y.toFixed(1)} ${ix2.toFixed(1)},${iy.toFixed(1)} ${ix.toFixed(1)},${iy.toFixed(1)}`;
    const leftPts = hasAluBottom
        ? `${x.toFixed(1)},${y.toFixed(1)} ${ix.toFixed(1)},${iy.toFixed(1)} ${ix.toFixed(1)},${threshY.toFixed(1)} ${x.toFixed(1)},${threshY.toFixed(1)}`
        : `${x.toFixed(1)},${y.toFixed(1)} ${ix.toFixed(1)},${iy.toFixed(1)} ${ix.toFixed(1)},${iy2.toFixed(1)} ${x.toFixed(1)},${y2.toFixed(1)}`;
    const rightPts = hasAluBottom
        ? `${x2.toFixed(1)},${y.toFixed(1)} ${x2.toFixed(1)},${threshY.toFixed(1)} ${ix2.toFixed(1)},${threshY.toFixed(1)} ${ix2.toFixed(1)},${iy.toFixed(1)}`
        : `${x2.toFixed(1)},${y.toFixed(1)} ${x2.toFixed(1)},${y2.toFixed(1)} ${ix2.toFixed(1)},${iy2.toFixed(1)} ${ix2.toFixed(1)},${iy.toFixed(1)}`;
    const botPts = `${x.toFixed(1)},${y2.toFixed(1)} ${ix.toFixed(1)},${iy2.toFixed(1)} ${ix2.toFixed(1)},${iy2.toFixed(1)} ${x2.toFixed(1)},${y2.toFixed(1)}`;

    // Линия штапика (отступ от края стекла внутрь профиля)
    const bSide = Math.min(beadPx, tSide * 0.42);
    const bTop = Math.min(beadPx, tTop * 0.42);
    const bBot = hasAluBottom ? 0 : Math.min(beadPx, tBot * 0.42);
    const showBead = bSide >= 1.1 && iw > 4 && ih > 4;

    const outerStroke = isLaminated ? (isSash ? '#2a160b' : '#311a0d') : (isSash ? '#6d7a89' : '#7b8795');
    const outerSw = isSash ? '1.15' : '1.05';
    const miterStroke = isLaminated ? '#2f190c' : '#adb8c4';
    const beadDark = isLaminated ? '#3b2011' : '#c0cad5';
    const beadLight = isLaminated ? '#ad7753' : '#ffffff';
    const beadLightOp = isLaminated ? '0.38' : '0.72';
    const edgeHighlight = isLaminated ? '#ba855f' : '#ffffff';
    const edgeHiOpTop = isLaminated ? '0.42' : '0.82';
    const edgeHiOpLeft = isLaminated ? '0.35' : '0.72';
    const innerStroke = isLaminated ? '#3b2011' : '#9aa6b4';

    return `
        <g>
            <polygon points="${topPts}" fill="url(#${uid}_pvcTop)"/>
            <polygon points="${leftPts}" fill="url(#${uid}_pvcLeft)"/>
            <polygon points="${rightPts}" fill="url(#${uid}_pvcRight)"/>
            ${hasAluBottom
                ? renderAluThresholdSvg(x, threshY, w, tBot, uid)
                : `<polygon points="${botPts}" fill="url(#${uid}_pvcBot)"/>`
            }

            ${isLaminated ? `
                <polygon points="${topPts}" fill="url(#${uid}_woodH)"/>
                <polygon points="${leftPts}" fill="url(#${uid}_woodV)"/>
                <polygon points="${rightPts}" fill="url(#${uid}_woodV)"/>
                ${hasAluBottom ? '' : `<polygon points="${botPts}" fill="url(#${uid}_woodH)"/>`}
            ` : ''}

            <!-- Сварные швы углов под 45° -->
            <line x1="${x.toFixed(1)}" y1="${y.toFixed(1)}" x2="${ix.toFixed(1)}" y2="${iy.toFixed(1)}" stroke="${miterStroke}" stroke-width="0.7" opacity="0.82"/>
            <line x1="${x2.toFixed(1)}" y1="${y.toFixed(1)}" x2="${ix2.toFixed(1)}" y2="${iy.toFixed(1)}" stroke="${miterStroke}" stroke-width="0.7" opacity="0.82"/>
            ${hasAluBottom ? '' : `
                <line x1="${x.toFixed(1)}" y1="${y2.toFixed(1)}" x2="${ix.toFixed(1)}" y2="${iy2.toFixed(1)}" stroke="${miterStroke}" stroke-width="0.7" opacity="0.82"/>
                <line x1="${x2.toFixed(1)}" y1="${y2.toFixed(1)}" x2="${ix2.toFixed(1)}" y2="${iy2.toFixed(1)}" stroke="${miterStroke}" stroke-width="0.7" opacity="0.82"/>
            `}

            <!-- Контур штапика (фаска профиля) -->
            ${showBead ? `
                <rect x="${(ix - bSide).toFixed(1)}" y="${(iy - bTop).toFixed(1)}" width="${(iw + bSide * 2).toFixed(1)}" height="${(ih + bTop + bBot).toFixed(1)}" fill="none" stroke="${beadDark}" stroke-width="0.65" opacity="0.85"/>
                <rect x="${(ix - bSide + 0.6).toFixed(1)}" y="${(iy - bTop + 0.6).toFixed(1)}" width="${Math.max(1, iw + bSide * 2 - 1.2).toFixed(1)}" height="${Math.max(1, ih + bTop + bBot - 1.2).toFixed(1)}" fill="none" stroke="${beadLight}" stroke-width="0.55" opacity="${beadLightOp}"/>
            ` : ''}

            <!-- Внешний и внутренний контур профиля -->
            <rect x="${x.toFixed(1)}" y="${y.toFixed(1)}" width="${w.toFixed(1)}" height="${(hasAluBottom ? (h - tBot) : h).toFixed(1)}" fill="none" stroke="${outerStroke}" stroke-width="${outerSw}"/>
            <line x1="${(x + 0.9).toFixed(1)}" y1="${(y + 0.9).toFixed(1)}" x2="${(x2 - 0.9).toFixed(1)}" y2="${(y + 0.9).toFixed(1)}" stroke="${edgeHighlight}" stroke-width="0.8" opacity="${edgeHiOpTop}"/>
            <line x1="${(x + 0.9).toFixed(1)}" y1="${(y + 0.9).toFixed(1)}" x2="${(x + 0.9).toFixed(1)}" y2="${((hasAluBottom ? threshY : y2) - 0.9).toFixed(1)}" stroke="${edgeHighlight}" stroke-width="0.8" opacity="${edgeHiOpLeft}"/>
            <rect x="${ix.toFixed(1)}" y="${iy.toFixed(1)}" width="${iw.toFixed(1)}" height="${ih.toFixed(1)}" fill="none" stroke="${innerStroke}" stroke-width="0.7" opacity="0.75"/>
        </g>
    `;
}

function renderRealisticImpostSvg(x, y, w, h, orient, beadPx, uid, isLaminated) {
    if (w <= 0.5 || h <= 0.5) return '';
    const gradId = orient === 'V' ? `${uid}_impostV` : `${uid}_impostH`;
    const woodPat = orient === 'V' ? `${uid}_woodV` : `${uid}_woodH`;
    const b = Math.min(beadPx, (orient === 'V' ? w : h) * 0.26);
    const strokeCol = isLaminated ? '#331b0e' : '#83909e';
    const beadCol = isLaminated ? '#3e2212' : '#c2ccd7';
    const hiCol = isLaminated ? '#b9835c' : '#ffffff';
    const hiOp = isLaminated ? '0.35' : '0.68';

    if (orient === 'V') {
        return `
            <g>
                <rect x="${(x + w).toFixed(1)}" y="${y.toFixed(1)}" width="1.9" height="${h.toFixed(1)}" fill="#0e2238" opacity="0.18"/>
                <rect x="${x.toFixed(1)}" y="${y.toFixed(1)}" width="${w.toFixed(1)}" height="${h.toFixed(1)}" fill="url(#${gradId})" stroke="${strokeCol}" stroke-width="0.85"/>
                ${isLaminated ? `<rect x="${x.toFixed(1)}" y="${y.toFixed(1)}" width="${w.toFixed(1)}" height="${h.toFixed(1)}" fill="url(#${woodPat})"/>` : ''}
                ${b >= 1.0 ? `
                    <line x1="${(x + b).toFixed(1)}" y1="${y.toFixed(1)}" x2="${(x + b).toFixed(1)}" y2="${(y + h).toFixed(1)}" stroke="${beadCol}" stroke-width="0.6" opacity="0.85"/>
                    <line x1="${(x + w - b).toFixed(1)}" y1="${y.toFixed(1)}" x2="${(x + w - b).toFixed(1)}" y2="${(y + h).toFixed(1)}" stroke="${beadCol}" stroke-width="0.6" opacity="0.85"/>
                ` : ''}
                <line x1="${(x + 0.8).toFixed(1)}" y1="${y.toFixed(1)}" x2="${(x + 0.8).toFixed(1)}" y2="${(y + h).toFixed(1)}" stroke="${hiCol}" stroke-width="0.65" opacity="${hiOp}"/>
            </g>
        `;
    }
    return `
        <g>
            <rect x="${x.toFixed(1)}" y="${(y + h).toFixed(1)}" width="${w.toFixed(1)}" height="2.0" fill="#0e2238" opacity="0.20"/>
            <rect x="${x.toFixed(1)}" y="${y.toFixed(1)}" width="${w.toFixed(1)}" height="${h.toFixed(1)}" fill="url(#${gradId})" stroke="${strokeCol}" stroke-width="0.85"/>
            ${isLaminated ? `<rect x="${x.toFixed(1)}" y="${y.toFixed(1)}" width="${w.toFixed(1)}" height="${h.toFixed(1)}" fill="url(#${woodPat})"/>` : ''}
            ${b >= 1.0 ? `
                <line x1="${x.toFixed(1)}" y1="${(y + b).toFixed(1)}" x2="${(x + w).toFixed(1)}" y2="${(y + b).toFixed(1)}" stroke="${beadCol}" stroke-width="0.6" opacity="0.85"/>
                <line x1="${x.toFixed(1)}" y1="${(y + h - b).toFixed(1)}" x2="${(x + w).toFixed(1)}" y2="${(y + h - b).toFixed(1)}" stroke="${beadCol}" stroke-width="0.6" opacity="0.85"/>
            ` : ''}
            <line x1="${x.toFixed(1)}" y1="${(y + 0.8).toFixed(1)}" x2="${(x + w).toFixed(1)}" y2="${(y + 0.8).toFixed(1)}" stroke="${hiCol}" stroke-width="0.65" opacity="${hiOp}"/>
        </g>
    `;
}

function renderRealisticStulpSvg(cx, y1, y2, stulpW, uid, isLaminated) {
    const h = Math.max(4, y2 - y1);
    const x = cx - stulpW / 2;
    const strokeCol = isLaminated ? '#2e180c' : '#758291';
    const centerCol = isLaminated ? '#3b2010' : '#8d99a7';
    return `
        <g>
            <rect x="${(x + stulpW).toFixed(1)}" y="${y1.toFixed(1)}" width="1.6" height="${h.toFixed(1)}" fill="#0f172a" opacity="0.22"/>
            <rect x="${(x - 1.2).toFixed(1)}" y="${y1.toFixed(1)}" width="1.2" height="${h.toFixed(1)}" fill="#0f172a" opacity="0.14"/>
            <rect x="${x.toFixed(1)}" y="${y1.toFixed(1)}" width="${stulpW.toFixed(1)}" height="${h.toFixed(1)}" fill="url(#${uid}_stulpV)" stroke="${strokeCol}" stroke-width="0.85"/>
            ${isLaminated ? `<rect x="${x.toFixed(1)}" y="${y1.toFixed(1)}" width="${stulpW.toFixed(1)}" height="${h.toFixed(1)}" fill="url(#${uid}_woodV)"/>` : ''}
            <line x1="${cx.toFixed(1)}" y1="${y1.toFixed(1)}" x2="${cx.toFixed(1)}" y2="${y2.toFixed(1)}" stroke="${centerCol}" stroke-width="0.6" opacity="0.75"/>
        </g>
    `;
}

function renderRealisticHingesSvg(x, y, w, h, handleSide, scale, sashHeightMm, uid, isLaminated) {
    if (!handleSide || w < 14 || h < 16) return '';
    const hingeW = Math.max(2.4, Math.min(4.8, 17 * scale));
    const hingeH = Math.max(7.5, Math.min(16, 82 * scale));
    const isTallDoor = sashHeightMm >= 1750;
    const hStroke = isLaminated ? '#27140a' : '#6c7886';
    const hLine = isLaminated ? '#3b2112' : '#808d9b';

    function drawVertHinge(hx, hy) {
        return `
            <g${svgFilterAttr(`${uid}_hwShadow`)}>
                <rect x="${hx.toFixed(1)}" y="${hy.toFixed(1)}" width="${hingeW.toFixed(1)}" height="${hingeH.toFixed(1)}" rx="${(hingeW * 0.42).toFixed(1)}" fill="url(#${uid}_hwMetal)" stroke="${hStroke}" stroke-width="0.7"/>
                <line x1="${hx.toFixed(1)}" y1="${(hy + hingeH * 0.48).toFixed(1)}" x2="${(hx + hingeW).toFixed(1)}" y2="${(hy + hingeH * 0.48).toFixed(1)}" stroke="${hLine}" stroke-width="0.6"/>
            </g>
        `;
    }

    function drawHorizHinge(hx, hy) {
        return `
            <g${svgFilterAttr(`${uid}_hwShadow`)}>
                <rect x="${hx.toFixed(1)}" y="${hy.toFixed(1)}" width="${hingeH.toFixed(1)}" height="${hingeW.toFixed(1)}" rx="${(hingeW * 0.42).toFixed(1)}" fill="url(#${uid}_hwMetal)" stroke="${hStroke}" stroke-width="0.7"/>
                <line x1="${(hx + hingeH * 0.48).toFixed(1)}" y1="${hy.toFixed(1)}" x2="${(hx + hingeH * 0.48).toFixed(1)}" y2="${(hy + hingeW).toFixed(1)}" stroke="${hLine}" stroke-width="0.6"/>
            </g>
        `;
    }

    if (handleSide === 'П' || handleSide === 'Л') {
        const hx = handleSide === 'П' ? (x - hingeW * 0.42) : (x + w - hingeW * 0.58);
        const margin = Math.max(3, Math.min(h * 0.14, 95 * scale));
        const yTop = y + margin;
        const yBot = y + h - margin - hingeH;
        let out = drawVertHinge(hx, yTop);
        if (yBot > yTop + hingeH + 4) {
            out += drawVertHinge(hx, yBot);
        }
        if (isTallDoor && h > hingeH * 4.5) {
            out += drawVertHinge(hx, y + h * 0.30);
        }
        return out;
    }
    if (handleSide === 'В' || handleSide === 'Н') {
        const hy = handleSide === 'В' ? (y + h - hingeW * 0.58) : (y - hingeW * 0.42);
        const margin = Math.max(3, Math.min(w * 0.16, 95 * scale));
        const xLeft = x + margin;
        const xRight = x + w - margin - hingeH;
        let out = drawHorizHinge(xLeft, hy);
        if (xRight > xLeft + hingeH + 4) {
            out += drawHorizHinge(xRight, hy);
        }
        return out;
    }
    return '';
}

function renderSashHandleOverlay(x, y, w, h, profThick, handleSide, scale, sashHeightMm, uid, isLaminated) {
    if (!handleSide || w <= 10 || h <= 10) return '';
    const sc = (typeof scale === 'number' && scale > 0) ? scale : 0.15;
    const uidSafe = uid || 'hw';
    const midProf = profThick * 0.5;
    const plateW = Math.max(4.0, Math.min(7.8, 28 * sc));
    const plateH = Math.max(9.5, Math.min(18.5, 66 * sc));
    const leverW = Math.max(2.8, Math.min(5.2, 18 * sc));
    const leverL = Math.max(12.5, Math.min(26, 132 * sc));
    const isTallDoor = (sashHeightMm || 0) >= 1800;

    const plateStroke = isLaminated ? '#27140a' : '#5b6775';
    const pivotFill = isLaminated ? '#523320' : '#e3e8ee';
    const pivotStroke = isLaminated ? '#27140a' : '#63707f';
    const leverStroke = isLaminated ? '#211008' : '#4f5b68';
    const leverHi = isLaminated ? '#c5926c' : '#ffffff';
    const leverHiOp = isLaminated ? '0.45' : '0.85';

    if (handleSide === 'П' || handleSide === 'Л') {
        const hx = handleSide === 'П' ? (x + w - midProf) : (x + midProf);
        const hy = isTallDoor ? (y + h * 0.52) : (y + h * 0.50);
        const px = hx - plateW / 2;
        const py = hy - plateH / 2;
        const ly = hy - leverW * 0.35;
        const leverPath = `M ${(hx - leverW * 0.52).toFixed(1)} ${ly.toFixed(1)}
            L ${(hx + leverW * 0.52).toFixed(1)} ${ly.toFixed(1)}
            L ${(hx + leverW * 0.42).toFixed(1)} ${(ly + leverL - 1.5).toFixed(1)}
            Q ${hx.toFixed(1)} ${(ly + leverL + 1.2).toFixed(1)} ${(hx - leverW * 0.42).toFixed(1)} ${(ly + leverL - 1.5).toFixed(1)} Z`;

        return `
            <g${svgFilterAttr(`${uidSafe}_hwShadow`)}>
                <rect x="${px.toFixed(1)}" y="${py.toFixed(1)}" width="${plateW.toFixed(1)}" height="${plateH.toFixed(1)}" rx="${(plateW * 0.46).toFixed(1)}" fill="url(#${uidSafe}_hwMetal)" stroke="${plateStroke}" stroke-width="0.8"/>
                <circle cx="${hx.toFixed(1)}" cy="${hy.toFixed(1)}" r="${(leverW * 0.62).toFixed(1)}" fill="${pivotFill}" stroke="${pivotStroke}" stroke-width="0.65"/>
                <path d="${leverPath}" fill="url(#${uidSafe}_hwMetal)" stroke="${leverStroke}" stroke-width="0.8" stroke-linejoin="round"/>
                <line x1="${(hx - leverW * 0.14).toFixed(1)}" y1="${(ly + 1.5).toFixed(1)}" x2="${(hx - leverW * 0.14).toFixed(1)}" y2="${(ly + leverL - 2.2).toFixed(1)}" stroke="${leverHi}" stroke-width="0.7" opacity="${leverHiOp}"/>
            </g>
        `;
    }

    if (handleSide === 'В' || handleSide === 'Н') {
        const hx = x + w * 0.50;
        const hy = handleSide === 'В' ? (y + midProf) : (y + h - midProf);
        const px = hx - plateH / 2;
        const py = hy - plateW / 2;
        const lx = hx - leverW * 0.35;
        const leverPath = `M ${lx.toFixed(1)} ${(hy - leverW * 0.52).toFixed(1)}
            L ${(lx + leverL - 1.5).toFixed(1)} ${(hy - leverW * 0.42).toFixed(1)}
            Q ${(lx + leverL + 1.2).toFixed(1)} ${hy.toFixed(1)} ${(lx + leverL - 1.5).toFixed(1)} ${(hy + leverW * 0.42).toFixed(1)}
            L ${lx.toFixed(1)} ${(hy + leverW * 0.52).toFixed(1)} Z`;

        return `
            <g${svgFilterAttr(`${uidSafe}_hwShadow`)}>
                <rect x="${px.toFixed(1)}" y="${py.toFixed(1)}" width="${plateH.toFixed(1)}" height="${plateW.toFixed(1)}" rx="${(plateW * 0.46).toFixed(1)}" fill="url(#${uidSafe}_hwMetal)" stroke="${plateStroke}" stroke-width="0.8"/>
                <circle cx="${hx.toFixed(1)}" cy="${hy.toFixed(1)}" r="${(leverW * 0.62).toFixed(1)}" fill="${pivotFill}" stroke="${pivotStroke}" stroke-width="0.65"/>
                <path d="${leverPath}" fill="url(#${uidSafe}_hwMetal)" stroke="${leverStroke}" stroke-width="0.8" stroke-linejoin="round"/>
                <line x1="${(lx + 1.5).toFixed(1)}" y1="${(hy - leverW * 0.14).toFixed(1)}" x2="${(lx + leverL - 2.2).toFixed(1)}" y2="${(hy - leverW * 0.14).toFixed(1)}" stroke="${leverHi}" stroke-width="0.7" opacity="${leverHiOp}"/>
            </g>
        `;
    }
    return '';
}

function renderLabelPillSvg(cx, cy, text, textColor, fontSize) {
    const fs = fontSize || 9.2;
    const charW = fs * 0.58;
    const pw = Math.max(24, text.length * charW + 8);
    const ph = fs + 4.5;
    return `
        <g>
            <rect x="${(cx - pw / 2).toFixed(1)}" y="${(cy - ph + 2.6).toFixed(1)}" width="${pw.toFixed(1)}" height="${ph.toFixed(1)}" rx="3.2" fill="#0d1520" fill-opacity="0.68" stroke="#ffffff" stroke-opacity="0.22" stroke-width="0.6"/>
            <text x="${cx.toFixed(1)}" y="${cy.toFixed(1)}" text-anchor="middle" fill="${textColor || '#ffffff'}" font-size="${fs}" font-weight="700" font-family="system-ui, -apple-system, sans-serif">${text}</text>
        </g>
    `;
}

function isArchEntity(item) {
    const w = item && item.widthMm > 0 ? item.widthMm : 1000;
    const bars = (item && item.bars) || [];
    const barV = bars.find(b => b.side === 'В');
    return !!(barV && barV.cutMm > w * 1.35);
}

// Равномерное смещение многоугольника внутрь (insetPx может быть числом или массивом по рёбрам)
function offsetPolygonPoints(ptsSvg, insetPx) {
    const n = ptsSvg.length;
    if (n < 3) return ptsSvg;

    let area2 = 0;
    for (let i = 0; i < n; i++) {
        const a = ptsSvg[i];
        const b = ptsSvg[(i + 1) % n];
        area2 += a.x * b.y - b.x * a.y;
    }
    const sign = area2 >= 0 ? 1 : -1;

    const lines = [];
    for (let i = 0; i < n; i++) {
        const p1 = ptsSvg[i];
        const p2 = ptsSvg[(i + 1) % n];
        const edgeInset = Array.isArray(insetPx) ? (insetPx[i] ?? insetPx[0] ?? 6) : insetPx;
        const dx = p2.x - p1.x;
        const dy = p2.y - p1.y;
        const len = Math.hypot(dx, dy);
        if (len < 1e-6) {
            lines.push({ px: p1.x, py: p1.y, dx: 1, dy: 0, inset: edgeInset });
            continue;
        }
        const ux = dx / len;
        const uy = dy / len;
        // Внутренняя нормаль к ребру (p1 -> p2) в SVG-координатах (X вправо, Y вниз)
        const nx = sign * (-uy);
        const ny = sign * ux;
        lines.push({
            px: p1.x + nx * edgeInset,
            py: p1.y + ny * edgeInset,
            dx: ux,
            dy: uy,
            inset: edgeInset
        });
    }

    function intersectLines(l1, l2) {
        const det = l1.dx * (-l2.dy) - l1.dy * (-l2.dx);
        const maxIns = Math.max(l1.inset || 6, l2.inset || 6);
        if (Math.abs(det) < 1e-4) {
            return { x: (l1.px + l2.px) / 2, y: (l1.py + l2.py) / 2 };
        }
        const rx = l2.px - l1.px;
        const ry = l2.py - l1.py;
        const t = (rx * (-l2.dy) - ry * (-l2.dx)) / det;
        const ix = l1.px + l1.dx * t;
        const iy = l1.py + l1.dy * t;
        if (Math.hypot(ix - l2.px, iy - l2.py) > maxIns * 3.5) {
            return { x: l2.px, y: l2.py };
        }
        return { x: ix, y: iy };
    }

    const out = [];
    for (let i = 0; i < n; i++) {
        const prevLine = lines[(i - 1 + n) % n];
        const curLine = lines[i];
        out.push(intersectLines(prevLine, curLine));
    }
    return out;
}

function pointsToSvgPath(ptsSvg) {
    if (!ptsSvg || ptsSvg.length < 3) return '';
    return ptsSvg.map((p, i) => `${i === 0 ? 'M' : 'L'} ${p.x.toFixed(1)} ${p.y.toFixed(1)}`).join(' ') + ' Z';
}

// Строит контур изделия (прямоугольник, трапеция Л-В / П-В с верхом В или без, фронтон, треугольник или арка)
function buildEntityContour(item) {
    const w = item.widthMm > 0 ? item.widthMm : 1000;
    const h = item.heightMm > 0 ? item.heightMm : 1000;
    const bars = item.bars || [];
    const g = computeTopBarGeometry(bars, w, h);
    const { hasLV, hasPV, barL, barP, barV, isArch, hasFlatTop, yL, yP, peakX, topStartX, topEndX } = g;

    let archRiseMm = Math.min(w * 0.36, h * 0.22);
    if (isArch) {
        const sideBar = (barL && barL.cutMm > 0 && barL.cutMm < h - 30)
            ? barL
            : ((barP && barP.cutMm > 0 && barP.cutMm < h - 30) ? barP : null);
        if (sideBar) {
            const aluOff = item.hasAluThreshold ? 20 : 0;
            const sideNet = getBarNetLengthMm(sideBar);
            archRiseMm = Math.max(60, Math.min(h - aluOff - sideNet, w * 0.52));
        } else {
            const impH = (item.mullions || []).find(m => m.orient === 'H' && m.posMm > 200);
            if (impH && impH.posMm < h * 0.5) {
                archRiseMm = Math.max(80, Math.min(impH.posMm * 0.85, w * 0.45));
            }
        }
    }

    function topYAt(x) {
        const cx = Math.max(0, Math.min(w, x));
        if (isArch) {
            const midX = w / 2;
            const halfW = Math.max(1, w / 2);
            const dx = (cx - midX) / halfW;
            const norm = Math.max(0, 1 - dx * dx);
            return Math.max(0, archRiseMm * (1 - Math.sqrt(norm)));
        }
        if (hasLV && hasPV && hasFlatTop) {
            if (cx <= topStartX) {
                const t = topStartX > 0 ? (cx / topStartX) : 0;
                return yL * (1 - t);
            }
            if (cx <= topEndX) return 0;
            const span = Math.max(1, w - topEndX);
            const t = (cx - topEndX) / span;
            return yP * t;
        }
        if (hasLV && hasPV) {
            if (cx <= peakX) {
                const t = peakX > 0 ? (cx / peakX) : 0;
                return yL * (1 - t);
            }
            const span = Math.max(1, w - peakX);
            const t = (cx - peakX) / span;
            return yP * t;
        }
        if (hasLV) {
            if (cx <= topStartX) {
                const t = topStartX > 0 ? (cx / topStartX) : 0;
                return yL * (1 - t);
            }
            return 0;
        }
        if (hasPV) {
            if (cx <= topEndX) return 0;
            const span = Math.max(1, w - topEndX);
            const t = (cx - topEndX) / span;
            return yP * t;
        }
        return 0;
    }

    function dedupPts(arr) {
        const res = [];
        for (const p of arr) {
            const prev = res[res.length - 1];
            if (!prev || Math.hypot(p.x - prev.x, p.y - prev.y) > 1.0) {
                res.push(p);
            }
        }
        if (res.length > 2 && Math.hypot(res[0].x - res[res.length - 1].x, res[0].y - res[res.length - 1].y) <= 1.0) {
            res.pop();
        }
        return res;
    }

    let mmPts = [];
    if (isArch) {
        const steps = 36;
        for (let i = 0; i <= steps; i++) {
            const x = (w * i) / steps;
            mmPts.push({ x: x, y: topYAt(x) });
        }
        mmPts.push({ x: w, y: h });
        mmPts.push({ x: 0, y: h });
    } else if (hasLV && hasPV && hasFlatTop) {
        const raw = [];
        if (yL < h - 1) raw.push({ x: 0, y: yL });
        raw.push({ x: topStartX, y: 0 });
        raw.push({ x: topEndX, y: 0 });
        if (yP < h - 1) raw.push({ x: w, y: yP });
        raw.push({ x: w, y: h });
        raw.push({ x: 0, y: h });
        mmPts = dedupPts(raw);
    } else if (hasLV && hasPV) {
        const raw = [];
        if (yL < h - 1) raw.push({ x: 0, y: yL });
        raw.push({ x: peakX, y: 0 });
        if (yP < h - 1) raw.push({ x: w, y: yP });
        raw.push({ x: w, y: h });
        raw.push({ x: 0, y: h });
        mmPts = dedupPts(raw);
    } else if (hasLV) {
        const raw = [];
        if (yL < h - 1) raw.push({ x: 0, y: yL });
        raw.push({ x: topStartX, y: 0 });
        if (topStartX < w - 1) raw.push({ x: w, y: 0 });
        raw.push({ x: w, y: h });
        raw.push({ x: 0, y: h });
        mmPts = dedupPts(raw);
    } else if (hasPV) {
        const raw = [{ x: 0, y: 0 }];
        if (topEndX > 1) raw.push({ x: topEndX, y: 0 });
        if (yP < h - 1) raw.push({ x: w, y: yP });
        raw.push({ x: w, y: h });
        raw.push({ x: 0, y: h });
        mmPts = dedupPts(raw);
    }

    const isPolygon = isArch || hasLV || hasPV;
    const isTriangle = isPolygon && !isArch && mmPts.length === 3;
    return { isPolygon, isArch, isTriangle, hasLV, hasPV, hasFlatTop, topStartX, topEndX, mmPts, topYAt, archRiseMm };
}

function isSpanOccupiedBySash(sp, comparison) {
    if (!sp || !comparison) return false;
    const spans = comparison.spans || [];
    for (let i = 0; i < spans.length; i++) {
        const orig = spans[i];
        if (!orig || (!orig.hasSash && !orig.assignedSash)) continue;
        if (Math.abs(orig.x1 - sp.x1) <= 1.5
            && Math.abs(orig.y1 - sp.y1) <= 1.5
            && Math.abs(orig.x2 - sp.x2) <= 1.5
            && Math.abs(orig.y2 - sp.y2) <= 1.5) {
            return true;
        }
    }
    const matches = comparison.matches || [];
    for (let i = 0; i < matches.length; i++) {
        const mSp = matches[i] && matches[i].span;
        if (!mSp) continue;
        const ovX = Math.min(sp.x2, mSp.x2) - Math.max(sp.x1, mSp.x1);
        const ovY = Math.min(sp.y2, mSp.y2) - Math.max(sp.y1, mSp.y1);
        const mW = Math.max(1, mSp.x2 - mSp.x1);
        const mH = Math.max(1, mSp.y2 - mSp.y1);
        if (ovX > mW * 0.45 && ovY > mH * 0.45) {
            return true;
        }
    }
    return false;
}

function createEntitySvg(item) {
    const uid = 'w' + (++realisticSvgUidCounter);
    const svgW = 360;
    const svgH = 270;

    const w = item.widthMm > 0 ? item.widthMm : 1000;
    const h = item.heightMm > 0 ? item.heightMm : 1000;
    const isSash = item.entityType === 'sash' || !!item.isStandaloneSash;
    const isCombined = item.entityType === 'combined' && !item.isStandaloneSash;
    const isLaminated = !!item.isLaminated;

    const mullions = item.mullions || [];
    const vertMullions = mullions.filter(m => m.orient === 'V');
    const horizMullions = mullions.filter(m => m.orient === 'H');

    const padLeft = horizMullions.length > 0 ? 46 : 26;
    const padTop = 44;
    const padRight = 84;
    const padBottom = vertMullions.length > 0 ? 34 : 22;

    const availW = svgW - padLeft - padRight;
    const availH = svgH - padTop - padBottom;

    const scale = Math.min(availW / w, availH / h);
    const drawW = Math.max(24, Math.round(w * scale));
    const drawH = Math.max(24, Math.round(h * scale));

    const rectX = padLeft + Math.round((availW - drawW) / 2);
    const rectY = padTop + Math.round((availH - drawH) / 2);

    // Пропорциональные реальные толщины профилей (мм -> px в масштабе изделия)
    const pxPerMm = Math.min(drawW / w, drawH / h);
    const outerFaceMm = isSash ? getSashFaceMm(item.article) : getFrameFaceMm(item.article);
    const impostFaceMm = getImpostFaceMm(item.article);
    const aluThreshMm = 20;
    const beadMm = 18;

    const profileThick = Math.max(3.0, Math.min(outerFaceMm * pxPerMm, drawW * 0.36, drawH * 0.36));
    const hasAluThreshold = !isSash && !!item.hasAluThreshold;
    const botProfileThick = hasAluThreshold
        ? Math.max(2.2, Math.min(aluThreshMm * pxPerMm, drawH * 0.14))
        : profileThick;
    const mullionThick = Math.max(3.2, Math.min(impostFaceMm * pxPerMm, drawW * 0.25, drawH * 0.25));
    const halfMul = mullionThick / 2;
    const beadPx = Math.max(1.0, Math.min(beadMm * pxPerMm, profileThick * 0.38));
    const gasketPx = Math.max(0.85, Math.min(2.0, 3.2 * pxPerMm));

    const innerX = rectX + profileThick;
    const innerY = rectY + profileThick;
    const innerW = Math.max(4, drawW - profileThick * 2);
    const innerH = Math.max(4, drawH - profileThick - botProfileThick);

    const wText = formatMm(item.widthMm) + ' мм';
    const hText = formatMm(item.heightMm) + ' мм';
    const dimTopY = rectY - 15;
    const topMidX = rectX + drawW / 2;
    const dimRightX = rectX + drawW + 15;
    const rightMidY = rectY + drawH / 2;

    const orderedMullions = [
        ...mullions.filter(m => m.full),
        ...mullions.filter(m => !m.full)
    ];

    const contour = buildEntityContour(item);
    let outerSvgPts = null;
    let innerSvgPts = null;
    let beadSvgPts = null;
    let spacerSvgPts = null;
    let outerPolyPath = '';
    let innerPolyPath = '';
    let beadPolyPath = '';
    let spacerPolyPath = '';
    let polyMiterLinesSvg = '';

    if (contour.isPolygon && contour.mmPts) {
        outerSvgPts = contour.mmPts.map(p => ({
            x: rectX + (p.x / w) * drawW,
            y: rectY + (p.y / h) * drawH
        }));
        outerPolyPath = pointsToSvgPath(outerSvgPts);
        const botY = rectY + drawH;

        const edgeInsets = outerSvgPts.map((p, i) => {
            const q = outerSvgPts[(i + 1) % outerSvgPts.length];
            const isBottomEdge = Math.abs(p.y - botY) < 1.0 && Math.abs(q.y - botY) < 1.0;
            return (hasAluThreshold && isBottomEdge) ? botProfileThick : profileThick;
        });
        const beadEdgeInsets = outerSvgPts.map((p, i) => {
            const q = outerSvgPts[(i + 1) % outerSvgPts.length];
            const isBottomEdge = Math.abs(p.y - botY) < 1.0 && Math.abs(q.y - botY) < 1.0;
            if (hasAluThreshold && isBottomEdge) return botProfileThick;
            return Math.max(1.2, profileThick - Math.min(beadPx, profileThick * 0.40));
        });

        innerSvgPts = offsetPolygonPoints(outerSvgPts, edgeInsets);
        beadSvgPts = offsetPolygonPoints(outerSvgPts, beadEdgeInsets);
        spacerSvgPts = offsetPolygonPoints(innerSvgPts, gasketPx + 1.2);
        innerPolyPath = pointsToSvgPath(innerSvgPts);
        beadPolyPath = pointsToSvgPath(beadSvgPts);
        spacerPolyPath = pointsToSvgPath(spacerSvgPts);

        if (!contour.isArch && outerSvgPts.length === innerSvgPts.length) {
            for (let i = 0; i < outerSvgPts.length; i++) {
                if (hasAluThreshold && Math.abs(outerSvgPts[i].y - botY) < 1.0) continue;
                polyMiterLinesSvg += `<line x1="${outerSvgPts[i].x.toFixed(1)}" y1="${outerSvgPts[i].y.toFixed(1)}" x2="${innerSvgPts[i].x.toFixed(1)}" y2="${innerSvgPts[i].y.toFixed(1)}" stroke="${isLaminated ? '#2f190c' : '#adb8c4'}" stroke-width="0.7" opacity="0.82"/>`;
            }
        }
    }

    // 1. Заполнение проёмов стеклопакетами (или сэндвич-панелью в нижней части дверной створки)
    const isFrameOnly = item.entityType === 'frame';
    const spansForGlass = computeFrameSpans(w, h, mullions);
    const lowestSashHorizY = (isSash && h >= 1600 && horizMullions.length > 0)
        ? Math.max(...horizMullions.map(m => m.posMm))
        : null;

    let glassPanesSvg = '';
    let glazedSpanRectsSvg = '';
    let hasEmptySashSpan = false;
    const glassSpans = spansForGlass.length > 0
        ? spansForGlass
        : [{ x1: 0, y1: 0, x2: w, y2: h }];

    glassSpans.forEach((sp, spIdx) => {
        // В режимах «Рамы» и «Отдельно рамы и створки» проёмы под створку оставляем пустыми (без стекла)
        if (isFrameOnly && isSpanOccupiedBySash(sp, item.frameSpanComparison)) {
            hasEmptySashSpan = true;
            return;
        }

        const gx1 = rectX + (sp.x1 / w) * drawW + (sp.x1 <= 0.5 ? profileThick : halfMul);
        const gx2 = rectX + (sp.x2 / w) * drawW - (sp.x2 >= w - 0.5 ? profileThick : halfMul);
        const gy1 = rectY + (sp.y1 / h) * drawH + (sp.y1 <= 0.5 ? profileThick : halfMul);
        const gy2 = rectY + (sp.y2 / h) * drawH - (sp.y2 >= h - 0.5 ? botProfileThick : halfMul);
        const gw = Math.max(1, gx2 - gx1);
        const gh = Math.max(1, gy2 - gy1);

        const isLowerDoorSandwich = isSash
            && lowestSashHorizY !== null
            && sp.y1 >= lowestSashHorizY - 1.5
            && (h - lowestSashHorizY) <= 1050;

        glazedSpanRectsSvg += `<rect x="${gx1.toFixed(1)}" y="${gy1.toFixed(1)}" width="${gw.toFixed(1)}" height="${gh.toFixed(1)}"/>`;
        glassPanesSvg += renderGlassPaneSvg(
            gx1, gy1,
            gw, gh,
            pxPerMm,
            uid,
            'b' + spIdx,
            isLowerDoorSandwich,
            isLaminated
        );
    });

    // 2. Реалистичный профиль рамы (или отдельной створки) + контурный уплотнитель для арок/трапеций
    const threshY = rectY + drawH - botProfileThick;
    let baseWindowSvg = '';
    if (contour.isPolygon) {
        const polyClipId = `${uid}_polyInnerClip`;
        const polyGlazedClipId = `${uid}_polyGlazedClip`;
        const ringPolyPath = `${outerPolyPath} ${innerPolyPath}`;
        const aluPolyStrip = hasAluThreshold
            ? renderAluThresholdSvg(rectX, threshY, drawW, botProfileThick, uid)
            : '';
        const polySpacerSvg = !glazedSpanRectsSvg
            ? ''
            : (hasEmptySashSpan
                ? `<clipPath id="${polyGlazedClipId}">${glazedSpanRectsSvg}</clipPath><path d="${spacerPolyPath}" fill="none" stroke="#8a97a6" stroke-width="0.75" opacity="0.58" clip-path="url(#${polyGlazedClipId})"/>`
                : `<path d="${spacerPolyPath}" fill="none" stroke="#8a97a6" stroke-width="0.75" opacity="0.58"/>`);

        baseWindowSvg = `
            <clipPath id="${polyClipId}">
                <path d="${innerPolyPath}"/>
            </clipPath>
            <path d="${ringPolyPath}" fill="url(#${uid}_pvcPoly)" fill-rule="evenodd" stroke="none"/>
            ${isLaminated ? `<path d="${ringPolyPath}" fill="url(#${uid}_woodD)" fill-rule="evenodd" stroke="none"/>` : ''}
            <path d="${outerPolyPath}" fill="none" stroke="${isLaminated ? '#311a0d' : '#7b8795'}" stroke-width="1.15" stroke-linejoin="round"/>
            <path d="${beadPolyPath}" fill="none" stroke="${isLaminated ? '#3b2011' : '#c0cad5'}" stroke-width="0.7" stroke-linejoin="round" opacity="0.88"/>
            ${polyMiterLinesSvg}
            <g clip-path="url(#${polyClipId})">
                ${glassPanesSvg}
                ${polySpacerSvg}
            </g>
            <path d="${innerPolyPath}" fill="none" stroke="#1f252d" stroke-width="${gasketPx.toFixed(2)}" stroke-linejoin="round"/>
            ${aluPolyStrip}
        `;
    } else {
        const rectClipId = `${uid}_rectInnerClip`;
        baseWindowSvg = `
            <clipPath id="${rectClipId}">
                <rect x="${innerX.toFixed(1)}" y="${innerY.toFixed(1)}" width="${innerW.toFixed(1)}" height="${innerH.toFixed(1)}"/>
            </clipPath>
            <g clip-path="url(#${rectClipId})">
                ${glassPanesSvg}
            </g>
            ${renderMiteredProfileFrameSvg(
                rectX, rectY, drawW, drawH,
                profileThick, profileThick, botProfileThick,
                beadPx, hasAluThreshold, uid, isSash, isLaminated
            )}
        `;
    }

    // 3. Реалистичные импосты рамы (или отдельной створки) — аккуратно обрезаны по внутреннему контуру
    const innerClipRef = contour.isPolygon ? `${uid}_polyInnerClip` : `${uid}_rectInnerClip`;
    let mullionsSvg = '';
    for (const m of orderedMullions) {
        if (m.orient === 'V') {
            const mx = rectX + (m.x1 / w) * drawW;
            const topEdgeMm = contour.isPolygon ? contour.topYAt(m.x1) : 0;
            const effY1Mm = Math.max(m.y1, topEdgeMm);
            const rawY1 = rectY + (effY1Mm / h) * drawH;
            const rawY2 = rectY + (m.y2 / h) * drawH;
            const yTop = effY1Mm <= topEdgeMm + 1 ? (rectY + (topEdgeMm / h) * drawH + profileThick - 1.0) : (rawY1 + halfMul - 0.5);
            const yBot = m.y2 >= h - 1 ? (innerY + innerH + 1.0) : (rawY2 - halfMul + 0.5);
            const barH = Math.max(2, yBot - yTop);
            const xLeft = mx - halfMul;

            mullionsSvg += renderRealisticImpostSvg(xLeft, yTop, mullionThick, barH, 'V', beadPx, uid, isLaminated);
        } else {
            const my = rectY + (m.y1 / h) * drawH;
            const rawX1 = rectX + (m.x1 / w) * drawW;
            const rawX2 = rectX + (m.x2 / w) * drawW;
            const xLeft = m.x1 <= 1 ? (innerX - 1.0) : (rawX1 + halfMul - 0.5);
            const xRight = m.x2 >= w - 1 ? (innerX + innerW + 1.0) : (rawX2 - halfMul + 0.5);
            const barW = Math.max(2, xRight - xLeft);
            const yTop = my - halfMul;

            mullionsSvg += renderRealisticImpostSvg(xLeft, yTop, barW, mullionThick, 'H', beadPx, uid, isLaminated);
        }
    }
    const clippedMullionsSvg = mullionsSvg
        ? `<g clip-path="url(#${innerClipRef})">${mullionsSvg}</g>`
        : '';

    // 4. Реалистичные створки в режиме «Рама + створка» с точными реальными пропорциями
    let combinedSashesSvg = '';
    let combinedLabelsSvg = '';
    if (isCombined && item.spanComparison && item.spanComparison.matches) {
        item.spanComparison.matches.forEach((mInfo, mIdx) => {
            if (!mInfo.span) return;
            const sp = mInfo.span;
            const s = mInfo.sash;

            // Расчёт точного положения створки в пролёте по миллиметрам (нахлёст на раму ~33 мм, на импост ~11.5 мм)
            const leftExp = sp.isStulpSide === 'left' ? 1.5 : (sp.x1 <= 0.5 ? 33 : 11.5);
            const rightExp = sp.isStulpSide === 'right' ? 1.5 : (sp.x2 >= w - 0.5 ? 33 : 11.5);
            const topExp = sp.y1 <= 0.5 ? 33 : 11.5;
            const botExp = sp.y2 >= h - 0.5 ? (hasAluThreshold ? 20 : 33) : 11.5;

            let sx1Mm = sp.x1 + leftExp;
            let sx2Mm = sp.x2 - rightExp;
            if (s.widthMm > 0 && s.widthMm < sp.spanW - 2) {
                const remW = sp.spanW - s.widthMm;
                const totExpX = leftExp + rightExp;
                const lOff = totExpX > 0 ? remW * (leftExp / totExpX) : remW / 2;
                sx1Mm = sp.x1 + lOff;
                sx2Mm = sx1Mm + s.widthMm;
            }

            let sy1Mm = sp.y1 + topExp;
            let sy2Mm = sp.y2 - botExp;
            if (s.heightMm > 0 && sp.spanH - s.heightMm > 140) {
                sy2Mm = sp.y2 - botExp;
                sy1Mm = Math.max(sp.y1 + topExp, sy2Mm - s.heightMm);
            } else if (s.heightMm > 0 && s.heightMm < sp.spanH - 2) {
                const remH = sp.spanH - s.heightMm;
                const totExpY = topExp + botExp;
                const tOff = totExpY > 0 ? remH * (topExp / totExpY) : remH / 2;
                sy1Mm = sp.y1 + tOff;
                sy2Mm = sy1Mm + s.heightMm;
            }

            const sx1 = rectX + (sx1Mm / w) * drawW;
            const sx2 = rectX + (sx2Mm / w) * drawW;
            const sy1 = rectY + (sy1Mm / h) * drawH;
            const sy2 = rectY + (sy2Mm / h) * drawH;

            const sw = Math.max(12, sx2 - sx1);
            const sh = Math.max(12, sy2 - sy1);

            // Реальная пропорциональная толщина профиля створки (78 мм оконная / 100–118 мм дверная)
            const sashFaceMm = getSashFaceMm(s.article);
            const sashProf = Math.max(3.2, Math.min(sashFaceMm * pxPerMm, sw * 0.38, sh * 0.38));
            const sashBeadPx = Math.max(1.0, Math.min(beadMm * pxPerMm, sashProf * 0.38));

            const sInnerX = sx1 + sashProf;
            const sInnerY = sy1 + sashProf;
            const sInnerW = Math.max(3, sw - sashProf * 2);
            const sInnerH = Math.max(3, sh - sashProf * 2);

            const sContour = buildEntityContour(s);
            const sMullions = s.mullions || [];
            const sImpostThick = Math.max(3.0, Math.min(getImpostFaceMm(s.article) * pxPerMm, sw * 0.28, sh * 0.22));
            const sHalfMul = sImpostThick / 2;

            // Заполнение проёма(ов) внутри створки: стеклопакет (и сэндвич внизу дверной створки с гориз. импостом)
            let sashGlassSvg = '';
            let sashMullionsSvg = '';

            if (sContour.isPolygon && sContour.mmPts) {
                const sOuterPts = sContour.mmPts.map(p => ({
                    x: sx1 + (p.x / Math.max(1, s.widthMm)) * sw,
                    y: sy1 + (p.y / Math.max(1, s.heightMm)) * sh
                }));
                const sInnerPts = offsetPolygonPoints(sOuterPts, sashProf);
                const sBeadPts = offsetPolygonPoints(sOuterPts, Math.max(1.2, sashProf - sashBeadPx));
                const sSpacerPts = offsetPolygonPoints(sInnerPts, gasketPx + 1.1);
                const sOuterPath = pointsToSvgPath(sOuterPts);
                const sInnerPath = pointsToSvgPath(sInnerPts);
                const sBeadPath = pointsToSvgPath(sBeadPts);
                const sSpacerPath = pointsToSvgPath(sSpacerPts);
                const sPolyClip = `${uid}_spoly_${mIdx}`;

                let sPolyMiters = '';
                if (!sContour.isArch && sOuterPts.length === sInnerPts.length) {
                    for (let i = 0; i < sOuterPts.length; i++) {
                        sPolyMiters += `<line x1="${sOuterPts[i].x.toFixed(1)}" y1="${sOuterPts[i].y.toFixed(1)}" x2="${sInnerPts[i].x.toFixed(1)}" y2="${sInnerPts[i].y.toFixed(1)}" stroke="${isLaminated ? '#2f190c' : '#adb8c4'}" stroke-width="0.65" opacity="0.82"/>`;
                    }
                }

                combinedSashesSvg += `
                    <g${svgFilterAttr(`${uid}_sashShadow`)}>
                        <clipPath id="${sPolyClip}"><path d="${sInnerPath}"/></clipPath>
                        <path d="${sOuterPath}" fill="url(#${uid}_pvcPoly)" stroke="${isLaminated ? '#2a160b' : '#6d7a89'}" stroke-width="1.15" stroke-linejoin="round"/>
                        ${isLaminated ? `<path d="${sOuterPath}" fill="url(#${uid}_woodD)" stroke="none"/>` : ''}
                        <path d="${sBeadPath}" fill="none" stroke="${isLaminated ? '#3b2011' : '#c0cad5'}" stroke-width="0.65" stroke-linejoin="round"/>
                        ${sPolyMiters}
                        <g clip-path="url(#${sPolyClip})">
                            ${renderGlassPaneSvg(sx1, sy1, sw, sh, pxPerMm, uid, `s${mIdx}`, false, isLaminated)}
                            <path d="${sSpacerPath}" fill="none" stroke="#8a97a6" stroke-width="0.7" opacity="0.58"/>
                        </g>
                        <path d="${sInnerPath}" fill="none" stroke="#1f252d" stroke-width="${gasketPx.toFixed(2)}" stroke-linejoin="round"/>
                    </g>
                    ${(() => {
                        const effHingeRef = s.handleSide || (!s.isFixedSash && sp.isStulpSide === 'right' ? 'П' : (!s.isFixedSash && sp.isStulpSide === 'left' ? 'Л' : ''));
                        return renderRealisticHingesSvg(sx1, sy1, sw, sh, effHingeRef, pxPerMm, s.heightMm, uid, isLaminated);
                    })()}
                    ${renderSashHandleOverlay(sx1, sy1, sw, sh, sashProf, s.handleSide, pxPerMm, s.heightMm, uid, isLaminated)}
                `;
            } else {
                const sHorizMuls = sMullions.filter(sm => sm.orient === 'H');
                const sLowestHoriz = (s.heightMm >= 1600 && sHorizMuls.length > 0)
                    ? Math.max(...sHorizMuls.map(sm => sm.posMm))
                    : null;

                const sSpans = sMullions.length > 0
                    ? computeFrameSpans(s.widthMm, s.heightMm, sMullions)
                    : [{ x1: 0, y1: 0, x2: s.widthMm, y2: s.heightMm }];

                sSpans.forEach((ssp, sspIdx) => {
                    const sgx1 = sx1 + (ssp.x1 / Math.max(1, s.widthMm)) * sw + (ssp.x1 <= 0.5 ? sashProf : sHalfMul);
                    const sgx2 = sx1 + (ssp.x2 / Math.max(1, s.widthMm)) * sw - (ssp.x2 >= s.widthMm - 0.5 ? sashProf : sHalfMul);
                    const sgy1 = sy1 + (ssp.y1 / Math.max(1, s.heightMm)) * sh + (ssp.y1 <= 0.5 ? sashProf : sHalfMul);
                    const sgy2 = sy1 + (ssp.y2 / Math.max(1, s.heightMm)) * sh - (ssp.y2 >= s.heightMm - 0.5 ? sashProf : sHalfMul);

                    const isDoorBotSandwich = sLowestHoriz !== null
                        && ssp.y1 >= sLowestHoriz - 1.5
                        && (s.heightMm - sLowestHoriz) <= 1050;

                    sashGlassSvg += renderGlassPaneSvg(
                        sgx1, sgy1,
                        Math.max(1, sgx2 - sgx1),
                        Math.max(1, sgy2 - sgy1),
                        pxPerMm, uid, `s${mIdx}_${sspIdx}`, isDoorBotSandwich, isLaminated
                    );
                });

                for (const sm of sMullions) {
                    if (sm.orient === 'H') {
                        const my = sy1 + (sm.posMm / Math.max(1, s.heightMm)) * sh;
                        sashMullionsSvg += renderRealisticImpostSvg(
                            sInnerX - 0.6, my - sHalfMul,
                            sInnerW + 1.2, sImpostThick,
                            'H', sashBeadPx, uid, isLaminated
                        );
                        if (sInnerW >= 32 && sm.bottomMm) {
                            combinedLabelsSvg += renderLabelPillSvg(
                                sInnerX + sInnerW / 2,
                                my - sHalfMul - 4,
                                `~${formatMm(sm.bottomMm)}`,
                                '#ffd666',
                                8.4
                            );
                        }
                    } else if (sm.orient === 'V') {
                        const mx = sx1 + (sm.posMm / Math.max(1, s.widthMm)) * sw;
                        sashMullionsSvg += renderRealisticImpostSvg(
                            mx - sHalfMul, sInnerY - 0.6,
                            sImpostThick, sInnerH + 1.2,
                            'V', sashBeadPx, uid, isLaminated
                        );
                    }
                }

                combinedSashesSvg += `
                    <g${svgFilterAttr(`${uid}_sashShadow`)}>
                        ${sashGlassSvg}
                        ${sashMullionsSvg}
                        ${renderMiteredProfileFrameSvg(
                            sx1, sy1, sw, sh,
                            sashProf, sashProf, sashProf,
                            sashBeadPx, false, uid, true, isLaminated
                        )}
                    </g>
                    ${(() => {
                        const effHingeRef = s.handleSide || (!s.isFixedSash && sp.isStulpSide === 'right' ? 'П' : (!s.isFixedSash && sp.isStulpSide === 'left' ? 'Л' : ''));
                        return renderRealisticHingesSvg(sx1, sy1, sw, sh, effHingeRef, pxPerMm, s.heightMm, uid, isLaminated);
                    })()}
                    ${renderSashHandleOverlay(sx1, sy1, sw, sh, sashProf, s.handleSide, pxPerMm, s.heightMm, uid, isLaminated)}
                `;
            }

            if (sh >= 30 && sw >= 44) {
                combinedLabelsSvg += renderLabelPillSvg(
                    sx1 + sw / 2,
                    sy1 + sh - Math.max(sashProf + 5, 11),
                    `${formatMm(s.widthMm)}×${formatMm(s.heightMm)}`,
                    '#a7f3b5',
                    8.8
                );
            }
        });

        // Реалистичный ПВХ-штульп между штульповыми створками
        if (item.spanComparison.stulpDividers && item.spanComparison.stulpDividers.length > 0) {
            const stulpPx = Math.max(3.0, Math.min(46 * pxPerMm, drawW * 0.12));
            for (const sd of item.spanComparison.stulpDividers) {
                const sx = rectX + (sd.x / w) * drawW;
                const sy1 = rectY + (sd.y1 / h) * drawH + (sd.y1 <= 0.5 ? (33 * pxPerMm) : halfMul);
                const sy2 = rectY + (sd.y2 / h) * drawH - (sd.y2 >= h - 0.5 ? (hasAluThreshold ? botProfileThick : 33 * pxPerMm) : halfMul);
                combinedSashesSvg += renderRealisticStulpSvg(sx, sy1, sy2, stulpPx, uid, isLaminated);
            }
        }
    }

    // 5. Фурнитура (ручка и петли) для режима отдельной створки
    let sashHardwareSvg = '';
    if (isSash && item.handleSide) {
        sashHardwareSvg =
            renderRealisticHingesSvg(rectX, rectY, drawW, drawH, item.handleSide, pxPerMm, h, uid, isLaminated) +
            renderSashHandleOverlay(rectX, rectY, drawW, drawH, profileThick, item.handleSide, pxPerMm, h, uid, isLaminated);
    }

    // 6. Размерные линии и подписи габаритов (сохранены без изменений!)
    let bottomSubDimsSvg = '';
    if (vertMullions.length > 0) {
        const botTouchVerts = vertMullions.filter(m => m.y2 >= h - 1);
        const topOnlyVerts = vertMullions.filter(m => m.y1 <= 1 && m.y2 < h - 1);
        const primaryVerts = botTouchVerts.length > 0 ? botTouchVerts : vertMullions;
        const uniqueXs = Array.from(new Set(primaryVerts.map(m => m.posMm))).sort((a, b) => a - b);
        const points = [0, ...uniqueXs, w];
        const dimBotY = rectY + drawH + 13;

        for (let i = 0; i < points.length; i++) {
            const px = rectX + (points[i] / w) * drawW;
            bottomSubDimsSvg += `<line x1="${px.toFixed(1)}" y1="${rectY + drawH + 2}" x2="${px.toFixed(1)}" y2="${dimBotY + 4}" stroke="var(--subdim-color)" stroke-width="1.1" opacity="0.85"/>`;
            if (i < points.length - 1) {
                const nextPx = rectX + (points[i + 1] / w) * drawW;
                const segMm = Math.round((points[i + 1] - points[i]) * 10) / 10;
                const segW = nextPx - px;
                const midX = (px + nextPx) / 2;
                bottomSubDimsSvg += `
                    <line x1="${px.toFixed(1)}" y1="${dimBotY}" x2="${nextPx.toFixed(1)}" y2="${dimBotY}" stroke="var(--subdim-color)" stroke-width="1.2"/>
                    <circle cx="${px.toFixed(1)}" cy="${dimBotY}" r="1.8" fill="var(--subdim-color)"/>
                    <circle cx="${nextPx.toFixed(1)}" cy="${dimBotY}" r="1.8" fill="var(--subdim-color)"/>
                    ${segW >= 24 ? `<text x="${midX.toFixed(1)}" y="${dimBotY + 12}" text-anchor="middle" fill="var(--subdim-text)" font-size="11" font-weight="700" font-family="system-ui, -apple-system, sans-serif">${formatMm(segMm)}</text>` : ''}
                `;
            }
        }

        if (topOnlyVerts.length > 0 && botTouchVerts.length > 0) {
            const topTouchVerts = vertMullions.filter(m => m.y1 <= 1);
            const topXs = Array.from(new Set(topTouchVerts.map(m => m.posMm))).sort((a, b) => a - b);
            const topPts = [0, ...topXs, w];
            const topZoneY2 = Math.min(...topOnlyVerts.map(m => m.y2));
            const topLabelY = innerY + Math.min(16, Math.max(10, ((topZoneY2 / h) * drawH - profileThick) / 2 + 3));
            for (let i = 0; i < topPts.length - 1; i++) {
                const px = rectX + (topPts[i] / w) * drawW;
                const nextPx = rectX + (topPts[i + 1] / w) * drawW;
                const segMm = Math.round((topPts[i + 1] - topPts[i]) * 10) / 10;
                if (nextPx - px >= 28) {
                    bottomSubDimsSvg += renderLabelPillSvg((px + nextPx) / 2, topLabelY, formatMm(segMm), '#ffd666', 9.2);
                }
            }
        }
    }

    let leftSubDimsSvg = '';
    if (horizMullions.length > 0) {
        const leftTouchHoriz = horizMullions.filter(m => m.x1 <= 1);
        const primaryHoriz = leftTouchHoriz.length > 0 ? leftTouchHoriz : horizMullions;
        const uniqueYs = Array.from(new Set(primaryHoriz.map(m => m.posMm))).sort((a, b) => a - b);
        const points = [0, ...uniqueYs, h];
        const dimLeftX = rectX - 13;

        for (let i = 0; i < points.length; i++) {
            const py = rectY + (points[i] / h) * drawH;
            leftSubDimsSvg += `<line x1="${rectX - 2}" y1="${py.toFixed(1)}" x2="${dimLeftX - 4}" y2="${py.toFixed(1)}" stroke="var(--subdim-color)" stroke-width="1.1" opacity="0.85"/>`;
            if (i < points.length - 1) {
                const nextPy = rectY + (points[i + 1] / h) * drawH;
                const segMm = Math.round((points[i + 1] - points[i]) * 10) / 10;
                const segH = nextPy - py;
                const midY = (py + nextPy) / 2;
                leftSubDimsSvg += `
                    <line x1="${dimLeftX}" y1="${py.toFixed(1)}" x2="${dimLeftX}" y2="${nextPy.toFixed(1)}" stroke="var(--subdim-color)" stroke-width="1.2"/>
                    <circle cx="${dimLeftX}" cy="${py.toFixed(1)}" r="1.8" fill="var(--subdim-color)"/>
                    <circle cx="${dimLeftX}" cy="${nextPy.toFixed(1)}" r="1.8" fill="var(--subdim-color)"/>
                    ${segH >= 18 ? `<text x="${dimLeftX - 5}" y="${(midY + 3.5).toFixed(1)}" text-anchor="end" fill="var(--subdim-text)" font-size="11" font-weight="700" font-family="system-ui, -apple-system, sans-serif">${formatMm(segMm)}</text>` : ''}
                `;
            }
        }
    }

    return `
        <svg viewBox="0 0 ${svgW} ${svgH}" xmlns="http://www.w3.org/2000/svg" role="img" aria-label="${wText} на ${hText}">
            ${buildRealisticDefs(uid, isLaminated)}

            <!-- Габарит ширины сверху -->
            <line x1="${rectX}" y1="${rectY - 3}" x2="${rectX}" y2="${dimTopY - 5}" stroke="var(--dim-color)" stroke-width="1.2" opacity="0.75"/>
            <line x1="${rectX + drawW}" y1="${rectY - 3}" x2="${rectX + drawW}" y2="${dimTopY - 5}" stroke="var(--dim-color)" stroke-width="1.2" opacity="0.75"/>
            <line x1="${rectX}" y1="${dimTopY}" x2="${rectX + drawW}" y2="${dimTopY}" stroke="var(--dim-color)" stroke-width="1.5"/>
            <polygon points="${rectX},${dimTopY} ${rectX + 6},${dimTopY - 3} ${rectX + 6},${dimTopY + 3}" fill="var(--dim-color)"/>
            <polygon points="${rectX + drawW},${dimTopY} ${rectX + drawW - 6},${dimTopY - 3} ${rectX + drawW - 6},${dimTopY + 3}" fill="var(--dim-color)"/>
            <text x="${topMidX}" y="${dimTopY - 6}" text-anchor="middle" fill="var(--dim-text)" font-size="13" font-weight="700" font-family="system-ui, -apple-system, sans-serif">${wText}</text>

            <!-- Габарит высоты справа -->
            <line x1="${rectX + drawW + 3}" y1="${rectY}" x2="${dimRightX + 5}" y2="${rectY}" stroke="var(--dim-color)" stroke-width="1.2" opacity="0.75"/>
            <line x1="${rectX + drawW + 3}" y1="${rectY + drawH}" x2="${dimRightX + 5}" y2="${rectY + drawH}" stroke="var(--dim-color)" stroke-width="1.2" opacity="0.75"/>
            <line x1="${dimRightX}" y1="${rectY}" x2="${dimRightX}" y2="${rectY + drawH}" stroke="var(--dim-color)" stroke-width="1.5"/>
            <polygon points="${dimRightX},${rectY} ${dimRightX - 3},${rectY + 6} ${dimRightX + 3},${rectY + 6}" fill="var(--dim-color)"/>
            <polygon points="${dimRightX},${rectY + drawH} ${dimRightX - 3},${rectY + drawH - 6} ${dimRightX + 3},${rectY + drawH - 6}" fill="var(--dim-color)"/>
            <text x="${dimRightX + 7}" y="${rightMidY + 4}" text-anchor="start" fill="var(--dim-text)" font-size="13" font-weight="700" font-family="system-ui, -apple-system, sans-serif">${hText}</text>

            <!-- Реалистичное окно (рама, стеклопакеты, импосты, створки, фурнитура) -->
            <g${svgFilterAttr(`${uid}_winShadow`)}>
                ${baseWindowSvg}
                ${clippedMullionsSvg}
            </g>
            ${combinedSashesSvg}
            ${sashHardwareSvg}
            ${combinedLabelsSvg}

            <!-- Размерные цепочки импостов -->
            ${bottomSubDimsSvg}
            ${leftSubDimsSvg}
        </svg>
    `;
}

