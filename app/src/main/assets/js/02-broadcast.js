// ==================== ОПОВЕЩЕНИЯ (ФОТО / ВИДЕО / PDF / РАСПИСАНИЕ / ТВ FULLSCREEN) ====================
const LS_BROADCAST_POS_KEY = 'monitoring_broadcast_pos_v2';
const LS_BROADCAST_CYCLE_KEY = 'monitoring_broadcast_cycle_v1';
const BC_CLIENT_VID_RE = /\.(mp4|webm|m4v|mov|mkv|avi|3gp|3g2|ogv|ogg|ts|mts|wmv|flv|mpg|mpeg)(\?|#|$)/i;
const BC_CLIENT_PDF_RE = /\.pdf(\?|#|$)/i;

function normalizeClientDailyTimes(raw) {
    const parts = String(raw || '').split(/[,;\s]+/).filter(Boolean);
    const out = [];
    for (const p of parts) {
        const m = p.match(/^(\d{1,2}):(\d{2})$/);
        if (!m) continue;
        const hh = Number(m[1]), mm = Number(m[2]);
        if (hh >= 0 && hh <= 23 && mm >= 0 && mm <= 59) {
            const t = String(hh).padStart(2, '0') + ':' + String(mm).padStart(2, '0');
            if (!out.includes(t)) out.push(t);
        }
    }
    return out.length ? out.slice(0, 24).join(', ') : '11:00';
}

function isPcBroadcastTarget() {
    if (typeof isTvMode === 'function' && isTvMode()) return false;
    if (typeof window.isDesktopApp === 'function' && window.isDesktopApp()) return true;
    if (window.AndroidApp) return false;
    const ua = String(navigator.userAgent || '');
    if (/\b(Android|iPhone|iPad|iPod|Mobile)\b/i.test(ua)) return false;
    return true;
}

function getBroadcastTargetConfig(bc) {
    if (typeof isTvMode === 'function' && isTvMode()) return bc.tv;
    if (isPcBroadcastTarget()) return bc.pc || bc.phone;
    return bc.phone;
}

function normalizeClientTargetSchedule(raw, fallbackEnabled, isTvTarget, isPcTarget) {
    const d = (raw && typeof raw === 'object') ? raw : {};
    const mode = ['always', 'interval', 'daily'].includes(String(d.mode || '').toLowerCase())
        ? String(d.mode).toLowerCase() : 'always';
    const interval_min = Math.max(1, Math.min(1440, Number(d.interval_min) || 60));
    const duration_min = Math.max(1, Math.min(1440, Number(d.duration_min) || (mode === 'daily' ? 10 : 1)));
    const daily_times = normalizeClientDailyTimes(d.daily_times || '11:00');
    const defFs = isTvTarget ? 28 : (isPcTarget ? 16 : 15);
    const font_size = Math.max(10, Math.min(96, Math.round(Number(d.font_size) || defFs)));
    const out = {
        enabled: (typeof d.enabled === 'boolean') ? d.enabled : !!fallbackEnabled,
        mode,
        interval_min,
        duration_min,
        daily_times,
        font_size
    };
    if (isTvTarget) out.fullscreen = (typeof d.fullscreen === 'boolean') ? d.fullscreen : true;
    return out;
}

function normalizeBroadcastMedia(bc) {
    const out = [];
    const seen = new Set();
    const defDur = Math.max(2, Math.min(120, Number((bc && (bc.slide_duration || bc.media_duration)) || 8)));
    const push = (m) => {
        if (!m) return;
        if (typeof m === 'object' && m.enabled === false) return;
        let url = '', path = '', name = '', type = '', dur = 0;
        if (typeof m === 'string') { url = m; }
        else if (typeof m === 'object') {
            url = String(m.url || m.src || '');
            path = String(m.path || '');
            name = String(m.name || '');
            type = String(m.type || m.kind || '').toLowerCase();
            dur = Number(m.duration || m.seconds || 0);
        }
        url = url.trim();
        path = path.trim();
        name = name.trim();
        if (!name && path.startsWith('app:/banner_media/')) name = path.slice('app:/banner_media/'.length);
        if (!name && url) {
            try { name = decodeURIComponent(url.split('?')[0].split('/').pop() || ''); } catch (e) {}
        }
        name = name.replace(/^.*[\\/]/, '').trim();
        if (!url && !path && !name) return;
        if (!path && name) path = 'app:/banner_media/' + name;
        const probe = name || url || path;
        if (type !== 'image' && type !== 'video' && type !== 'pdf') {
            if (BC_CLIENT_PDF_RE.test(probe)) type = 'pdf';
            else if (BC_CLIENT_VID_RE.test(probe)) type = 'video';
            else type = 'image';
        }
        const dedup = (name || path || url).toLowerCase();
        if (seen.has(dedup)) return;
        seen.add(dedup);
        out.push({
            name: name || probe,
            type,
            url,
            path,
            duration: (dur >= 2 ? Math.min(120, Math.round(dur)) : defDur)
        });
    };
    if (bc && Array.isArray(bc.media)) bc.media.forEach(push);
    else if (bc && bc.media) push(bc.media);
    if (bc && bc.media_url) push({ url: bc.media_url, type: bc.media_type });
    if (bc && bc.image_url) push({ url: bc.image_url, type: 'image' });
    if (bc && bc.video_url) push({ url: bc.video_url, type: 'video' });
    return out.slice(0, 30);
}

function extractAllBroadcastMediaNames(bc) {
    const names = [];
    const arr = (bc && Array.isArray(bc.media)) ? bc.media : [];
    for (const m of arr) {
        if (!m) continue;
        let nm = (typeof m === 'object') ? String(m.name || '') : '';
        if (!nm && typeof m === 'object' && m.path && String(m.path).startsWith('app:/banner_media/')) {
            nm = String(m.path).slice('app:/banner_media/'.length);
        }
        nm = nm.replace(/^.*[\\/]/, '').trim();
        if (nm && !names.includes(nm)) names.push(nm);
    }
    return names;
}

function normalizeBroadcastBannerClient(raw) {
    const b = (raw && typeof raw === 'object') ? raw : {};
    const slide_duration = Math.max(2, Math.min(120, Number(b.slide_duration || b.media_duration) || 8));
    const legacyEn = !!b.enabled;
    const phone = normalizeClientTargetSchedule(b.phone, legacyEn, false, false);
    const pc = (b.pc && typeof b.pc === 'object')
        ? normalizeClientTargetSchedule(b.pc, legacyEn, false, true)
        : normalizeClientTargetSchedule(phone, phone.enabled, false, true);
    const tv = normalizeClientTargetSchedule(b.tv, legacyEn, true, false);
    return {
        enabled: !!(phone.enabled || pc.enabled || tv.enabled),
        message: String(b.message || '').trim(),
        style: ['info', 'warning', 'urgent'].includes(String(b.style || '').toLowerCase()) ? String(b.style).toLowerCase() : 'info',
        slide_duration,
        updated_at: String(b.updated_at || ''),
        updated_ts: Number(b.updated_ts || 0),
        media: normalizeBroadcastMedia(b),
        all_media_names: extractAllBroadcastMediaNames(b),
        phone,
        pc,
        tv
    };
}

// Состояние периодического цикла: пауза стартует ПОСЛЕ окончания показа, а не по сетке часов
let bcIntervalCycle = {
    sig: '',
    phase: 'showing',   // 'showing' | 'paused'
    phaseStartMs: 0,
    runSeq: 0
};

function loadSavedIntervalCycle(sig) {
    try {
        const raw = JSON.parse(localStorage.getItem(LS_BROADCAST_CYCLE_KEY) || 'null');
        if (raw && raw.sig === sig && (raw.phase === 'showing' || raw.phase === 'paused') && raw.phaseStartMs > 0) {
            return { sig, phase: raw.phase, phaseStartMs: Number(raw.phaseStartMs), runSeq: Number(raw.runSeq) || 0 };
        }
    } catch (e) {}
    return null;
}

function saveIntervalCycle(cy) {
    try {
        localStorage.setItem(LS_BROADCAST_CYCLE_KEY, JSON.stringify({
            sig: cy.sig,
            phase: cy.phase,
            phaseStartMs: cy.phaseStartMs,
            runSeq: cy.runSeq
        }));
    } catch (e) {}
}

function evaluateBroadcastScheduleWindow(cfg, bcUpdatedTs, nowMs) {
    if (!cfg || !cfg.enabled) return { active: false, windowId: '' };
    const mode = cfg.mode || 'always';
    if (mode === 'always') return { active: true, windowId: 'always' };

    const now = nowMs || Date.now();
    const dNow = new Date(now);
    const ymd = dNow.getFullYear() + '-' + String(dNow.getMonth() + 1).padStart(2, '0') + '-' + String(dNow.getDate()).padStart(2, '0');

    if (mode === 'interval') {
        const durMs = Math.max(10000, (Number(cfg.duration_min) || 1) * 60000);
        const pauseMs = Math.max(10000, (Number(cfg.interval_min) || 60) * 60000);
        const sig = 'int|' + (bcUpdatedTs || 0) + '|' + durMs + '|' + pauseMs;

        if (bcIntervalCycle.sig !== sig) {
            const restored = loadSavedIntervalCycle(sig);
            if (restored) {
                bcIntervalCycle = restored;
            } else {
                bcIntervalCycle = { sig, phase: 'showing', phaseStartMs: now, runSeq: 1 };
                saveIntervalCycle(bcIntervalCycle);
            }
        }

        // Продвигаем фазы по реальному прошедшему времени: сначала показ durMs, затем пауза pauseMs
        let safety = 0;
        while (safety++ < 20) {
            const elapsed = now - bcIntervalCycle.phaseStartMs;
            if (bcIntervalCycle.phase === 'showing') {
                if (elapsed >= durMs) {
                    bcIntervalCycle.phase = 'paused';
                    bcIntervalCycle.phaseStartMs = bcIntervalCycle.phaseStartMs + durMs;
                    saveIntervalCycle(bcIntervalCycle);
                    continue;
                }
                break;
            } else {
                if (elapsed >= pauseMs) {
                    bcIntervalCycle.phase = 'showing';
                    bcIntervalCycle.phaseStartMs = bcIntervalCycle.phaseStartMs + pauseMs;
                    bcIntervalCycle.runSeq = (bcIntervalCycle.runSeq || 0) + 1;
                    saveIntervalCycle(bcIntervalCycle);
                    continue;
                }
                break;
            }
        }

        if (bcIntervalCycle.phase === 'showing') {
            return { active: true, windowId: 'run#' + bcIntervalCycle.runSeq + '@' + bcIntervalCycle.phaseStartMs };
        }
        return { active: false, windowId: '' };
    }

    if (mode === 'daily') {
        const secOfDay = dNow.getHours() * 3600 + dNow.getMinutes() * 60 + dNow.getSeconds();
        const durSec = Math.max(60, (Number(cfg.duration_min) || 10) * 60);
        const times = normalizeClientDailyTimes(cfg.daily_times || '11:00').split(/,\s*/);
        for (const t of times) {
            const m = t.match(/^(\d{2}):(\d{2})$/);
            if (!m) continue;
            const startSec = Number(m[1]) * 3600 + Number(m[2]) * 60;
            const endSec = startSec + durSec;
            if (secOfDay >= startSec && secOfDay < endSec) {
                return { active: true, windowId: ymd + '|daily|' + t };
            }
            if (endSec > 86400 && secOfDay < (endSec - 86400)) {
                return { active: true, windowId: ymd + '|daily_wrap|' + t };
            }
        }
        return { active: false, windowId: '' };
    }

    return { active: true, windowId: 'always' };
}

// --- Постоянная память позиции карусели (продолжение с места остановки) ---
let broadcastRunKey = '';
let broadcastMediaTimer = null;
let broadcastSlides = [];
let broadcastPlaylistKey = '';
let broadcastSlideIdx = 0;
let broadcastVideoPosSec = 0;
let broadcastSlideShownAtMs = 0;
let broadcastSlideExpectedMs = 8000;
let broadcastActiveVideoEl = null;
let broadcastActiveTargetEl = null;
let broadcastActiveCounterEl = null;
let broadcastSessionGen = 0;
let broadcastFadeTimer = null;
let broadcastFadeSeq = 0;
let broadcastDismissedWindowId = '';
let broadcastLastWindowId = '';
let broadcastLastCleanupKey = '';
let broadcastScheduleTickerStarted = false;
let broadcastLastScrolledWindowId = '';
let broadcastWasVisiblePrev = false;
let broadcastLastRenderSig = '';
let broadcastPendingCenterOnMediaLoad = false;

function isBroadcastBannerVisibleNow() {
    const inlineEl = document.getElementById('broadcastBanner');
    const tvOverlay = document.getElementById('tvBroadcastOverlay');
    return !!((inlineEl && inlineEl.classList.contains('visible'))
        || (tvOverlay && tvOverlay.classList.contains('visible')));
}

function fitBroadcastBannerMediaToViewport() {
    const inlineEl = document.getElementById('broadcastBanner');
    if (!inlineEl || !inlineEl.classList.contains('visible')) return;
    const bodyEl = inlineEl.querySelector('.broadcast-banner-body');
    const vh = window.innerHeight || 800;
    const bodyH = bodyEl ? bodyEl.offsetHeight : 0;
    const tvNow = (typeof isTvMode === 'function') && isTvMode();
    const reserve = bodyH + (tvNow ? 52 : 68);
    const rawAvail = Math.floor(vh - reserve);
    const cap = Math.floor(vh * (tvNow ? 0.82 : 0.72));
    const maxH = Math.max(110, Math.min(cap, rawAvail));
    inlineEl.style.setProperty('--bc-media-max-h', maxH + 'px');
}

function broadcastPlaylistKeyOf(items) {
    return (items || []).map(x => x.type + ':' + (x.name || x.path || x.url) + ':' + x.duration).join('|');
}

function loadBroadcastSavedPosition(plKey) {
    try {
        const raw = JSON.parse(localStorage.getItem(LS_BROADCAST_POS_KEY) || 'null');
        if (raw && raw.key === plKey) {
            return {
                slideIdx: Math.max(0, Number(raw.slideIdx) || 0),
                videoTime: Math.max(0, Number(raw.videoTime) || 0)
            };
        }
    } catch (e) {}
    return { slideIdx: 0, videoTime: 0 };
}

function saveBroadcastSavedPosition(plKey, slideIdx, videoTime) {
    if (!plKey) return;
    try {
        localStorage.setItem(LS_BROADCAST_POS_KEY, JSON.stringify({
            key: plKey,
            slideIdx: Math.max(0, Number(slideIdx) || 0),
            videoTime: Math.max(0, Number(videoTime) || 0),
            ts: Date.now()
        }));
    } catch (e) {}
}

function isBroadcastIosDevice() {
    return /iPad|iPhone|iPod/.test(navigator.userAgent || '')
        || (navigator.platform === 'MacIntel' && (navigator.maxTouchPoints || 0) > 1);
}

function guessBroadcastVideoMime(nameOrUrl, headerType) {
    const h = String(headerType || '').split(';')[0].trim().toLowerCase();
    if (h.startsWith('video/')) return h;
    const s = String(nameOrUrl || '').toLowerCase();
    if (/\.webm(\?|#|$)/.test(s)) return 'video/webm';
    if (/\.mov(\?|#|$)/.test(s)) return 'video/quicktime';
    if (/\.m4v(\?|#|$)/.test(s)) return 'video/mp4';
    if (/\.og[gv](\?|#|$)/.test(s)) return 'video/ogg';
    return 'video/mp4';
}

function getRawYandexOAuthTokenForMedia() {
    const t1 = (typeof yandexToken !== 'undefined' && yandexToken && yandexToken !== 'proxy')
        ? String(yandexToken).trim() : '';
    if (t1) return t1;
    const t2 = (typeof DEFAULT_YANDEX_TOKEN !== 'undefined' && DEFAULT_YANDEX_TOKEN)
        ? String(DEFAULT_YANDEX_TOKEN).trim() : '';
    return t2;
}

async function fetchVideoAsBlobUrl(url, fileName) {
    const isRel = /^\/(?!\/)/.test(String(url || ''));
    const opts = isRel ? { credentials: 'same-origin' } : {};
    const resp = await fetchWithTimeout(url, opts, 35000);
    if (!resp || !resp.ok) throw new Error('HTTP ' + (resp ? resp.status : 'err'));
    const cl = Number(resp.headers.get('Content-Length') || 0);
    if (cl > 90 * 1024 * 1024) throw new Error('too large for blob');
    const buf = await resp.arrayBuffer();
    if (!buf || !buf.byteLength) throw new Error('empty video');
    const mime = guessBroadcastVideoMime(fileName || url, resp.headers.get('Content-Type'));
    return URL.createObjectURL(new Blob([buf], { type: mime }));
}

async function resolveDirectYandexHrefForVideo(remotePath) {
    const rawTok = getRawYandexOAuthTokenForMedia();
    if (!remotePath || !rawTok) throw new Error('no token');
    const encPath = encodeURIComponent(remotePath).replace(/%3A/g, ':').replace(/%2F/g, '/');
    const r = await fetchWithTimeout(
        'https://cloud-api.yandex.net/v1/disk/resources/download?path=' + encPath,
        { headers: { 'Authorization': 'OAuth ' + rawTok, 'Accept': 'application/json' } },
        15000
    );
    if (!r || !r.ok) throw new Error('YD HTTP ' + (r ? r.status : 'err'));
    const m = await r.json();
    if (!m || !m.href) throw new Error('no href');
    return m.href;
}

function resumeBroadcastVideoIfNeeded() {
    const v = broadcastActiveVideoEl;
    if (!v || !v.isConnected) return;
    try {
        if (v.readyState === 0) v.load();
        if (v.paused) {
            const pr = v.play();
            if (pr && typeof pr.catch === 'function') {
                pr.catch(() => {
                    v.muted = true;
                    v.setAttribute('muted', '');
                    const pr2 = v.play();
                    if (pr2 && typeof pr2.catch === 'function') {
                        pr2.catch(() => {
                            if (isBroadcastIosDevice()) v.controls = true;
                        });
                    }
                });
            }
        }
    } catch (e) {}
}

function prepareBroadcastMediaItemNative(it) {
    const token = getEffectiveYandexToken();
    if (window.isDesktopApp && window.isDesktopApp() && typeof window.desktopBuildBannerMediaUrl === 'function') {
        return Promise.resolve({
            type: it.type,
            url: window.desktopBuildBannerMediaUrl(it, token),
            name: it.name
        });
    }
    if (window.AndroidApp && typeof window.AndroidApp.prepareBannerMediaAsync === 'function') {
        return new Promise((resolve, reject) => {
            const cbId = 'bm_prep_' + (++androidAsyncSeq) + '_' + Date.now();
            const timer = setTimeout(() => {
                if (androidAsyncCallbacks.has(cbId)) {
                    androidAsyncCallbacks.delete(cbId);
                    reject(new Error('timeout'));
                }
            }, 90000);
            androidAsyncCallbacks.set(cbId, {
                resolve: (val) => {
                    clearTimeout(timer);
                    try { resolve(JSON.parse(val)); } catch (e) { reject(e); }
                },
                reject: (err) => { clearTimeout(timer); reject(err); }
            });
            window.AndroidApp.prepareBannerMediaAsync(
                it.name || '',
                it.path || '',
                it.url || '',
                it.type || 'image',
                token || '',
                cbId
            );
        });
    }
    const isWebProxy = (typeof IS_WEB_YD_PROXY !== 'undefined')
        ? IS_WEB_YD_PROXY
        : (!window.AndroidApp && location.protocol === 'https:');

    // На HTTPS (iPhone / веб-прокси) при наличии path игнорируем локальные /api/... и http://... в it.url
    if (isWebProxy && it.path && yandexDiskEnabled && token && !/^https:\/\//i.test(it.url || '')) {
        return Promise.resolve({
            type: it.type,
            url: '/yd/media?path=' + encodeURIComponent(it.path),
            name: it.name
        });
    }
    if (it.url) {
        return Promise.resolve({ type: it.type, url: it.url, name: it.name });
    }
    if (!it.path || !yandexDiskEnabled || !token) {
        return Promise.reject(new Error('media unavailable'));
    }
    if (isWebProxy && it.path) {
        return Promise.resolve({
            type: it.type,
            url: '/yd/media?path=' + encodeURIComponent(it.path),
            name: it.name
        });
    }
    const encPath = encodeURIComponent(it.path).replace(/%3A/g, ':').replace(/%2F/g, '/');
    return fetchWithTimeout(
        'https://cloud-api.yandex.net/v1/disk/resources/download?path=' + encPath,
        { headers: { 'Authorization': 'OAuth ' + token, 'Accept': 'application/json' } },
        15000
    ).then(r => { if (!r.ok) throw new Error('HTTP ' + r.status); return r.json(); })
     .then(m => { if (!m.href) throw new Error('no href'); return { type: it.type, url: m.href, name: it.name }; });
}

async function buildPreparedBroadcastSlides(items) {
    const slides = [];
    for (const it of items) {
        try {
            const prep = await prepareBroadcastMediaItemNative(it);
            if (!prep) continue;
            if (prep.type === 'pdf_pages' && Array.isArray(prep.pages) && prep.pages.length) {
                const total = prep.pages.length;
                for (let p = 0; p < total; p++) {
                    slides.push({
                        type: 'image',
                        src: prep.pages[p],
                        path: it.path || '',
                        origUrl: it.url || '',
                        duration: it.duration || 8,
                        label: '',
                        name: it.name
                    });
                }
            } else if (prep.url) {
                slides.push({
                    type: prep.type || it.type || 'image',
                    src: prep.url,
                    path: it.path || '',
                    origUrl: it.url || '',
                    duration: it.duration || 8,
                    label: '',
                    name: it.name
                });
            }
        } catch (e) {}
    }
    return slides;
}

function releaseVideoElementCleanly(v) {
    if (!v) return;
    try {
        v.pause();
        if (v._bcBlobUrl) {
            try { URL.revokeObjectURL(v._bcBlobUrl); } catch (e) {}
            v._bcBlobUrl = '';
        }
        v.removeAttribute('src');
        if (v.firstChild) {
            while (v.firstChild) v.removeChild(v.firstChild);
        }
        v.load();
    } catch (e) {}
}

function clearBroadcastBoxExcept(box, keepEl) {
    if (!box) return;
    const kids = Array.from(box.childNodes);
    for (const ch of kids) {
        if (ch === keepEl) continue;
        if (ch.nodeType === 1) {
            if (ch.tagName === 'VIDEO') releaseVideoElementCleanly(ch);
            else if (ch.querySelectorAll) ch.querySelectorAll('video').forEach(releaseVideoElementCleanly);
        }
        try { box.removeChild(ch); } catch (e) {}
    }
}

function stopBroadcastMedia(preservePosition = true) {
    if (broadcastMediaTimer) { clearTimeout(broadcastMediaTimer); broadcastMediaTimer = null; }
    if (broadcastFadeTimer) { clearTimeout(broadcastFadeTimer); broadcastFadeTimer = null; }
    broadcastFadeSeq++;
    if (preservePosition && broadcastPlaylistKey && broadcastSlides.length > 0) {
        let saveIdx = broadcastSlideIdx;
        let saveVidSec = 0;
        if (broadcastActiveVideoEl) {
            try {
                const ct = Number(broadcastActiveVideoEl.currentTime || 0);
                const dur = Number(broadcastActiveVideoEl.duration || 0);
                if (ct > 0 && (!dur || ct < dur - 1.5)) {
                    saveVidSec = ct;
                } else if (broadcastSlides.length > 1) {
                    saveIdx = (broadcastSlideIdx + 1) % broadcastSlides.length;
                }
            } catch (e) {}
        } else if (broadcastSlides.length > 1 && broadcastSlideShownAtMs > 0) {
            const elapsed = Date.now() - broadcastSlideShownAtMs;
            if (elapsed >= Math.max(1500, broadcastSlideExpectedMs * 0.4)) {
                saveIdx = (broadcastSlideIdx + 1) % broadcastSlides.length;
            }
        }
        broadcastSlideIdx = saveIdx;
        broadcastVideoPosSec = saveVidSec;
        saveBroadcastSavedPosition(broadcastPlaylistKey, saveIdx, saveVidSec);
    }
    broadcastActiveVideoEl = null;
    broadcastSlideShownAtMs = 0;

    ['broadcastBannerMedia', 'tvBroadcastStage'].forEach(id => {
        const box = document.getElementById(id);
        if (!box) return;
        box.querySelectorAll('video').forEach(releaseVideoElementCleanly);
        box.innerHTML = '';
        box.style.minHeight = '';
        box.classList.remove('has-media');
    });
    const tvCnt = document.getElementById('tvBroadcastCounter');
    if (tvCnt) tvCnt.textContent = '';
    broadcastRunKey = '';
    broadcastSessionGen++;
}

function transitionBroadcastSlideElement(box, nextEl, myGen, onShown) {
    if (myGen !== broadcastSessionGen || !box || !nextEl) return;
    if (broadcastFadeTimer) { clearTimeout(broadcastFadeTimer); broadcastFadeTimer = null; }
    const myFadeSeq = ++broadcastFadeSeq;
    const FADE_OUT_MS = 380;

    nextEl.classList.add('bc-slide-el');

    const prevEls = Array.from(box.children).filter(ch =>
        ch !== nextEl && (ch.tagName === 'IMG' || ch.tagName === 'VIDEO' || ch.tagName === 'IFRAME')
    );

    const commitAndFadeIn = () => {
        if (myGen !== broadcastSessionGen || myFadeSeq !== broadcastFadeSeq || !box) return;
        clearBroadcastBoxExcept(box, nextEl);
        nextEl.style.position = '';
        nextEl.style.inset = '';
        nextEl.style.pointerEvents = '';
        nextEl.style.transition = 'opacity 0.44s ease-in-out';
        nextEl.style.opacity = '0.01';
        if (nextEl.parentNode !== box) {
            box.appendChild(nextEl);
        }
        if (typeof onShown === 'function') onShown();
        void nextEl.offsetWidth;
        requestAnimationFrame(() => {
            if (myGen === broadcastSessionGen && myFadeSeq === broadcastFadeSeq && nextEl) {
                nextEl.style.opacity = '1';
            }
        });
    };

    if (prevEls.length > 0) {
        // Плавно затухаем старое медиа, затем меняем и плавно проявляем новое (без моргания плиток)
        prevEls.forEach(el => {
            el.classList.add('bc-slide-el');
            el.style.transition = 'opacity 0.36s ease-in-out';
            void el.offsetWidth;
            el.style.opacity = '0';
        });
        broadcastFadeTimer = setTimeout(() => {
            broadcastFadeTimer = null;
            commitAndFadeIn();
        }, FADE_OUT_MS);
    } else {
        commitAndFadeIn();
    }
}

function showCurrentBroadcastSlide(myGen) {
    if (myGen !== broadcastSessionGen || !broadcastSlides.length || !broadcastActiveTargetEl) return;
    if (broadcastMediaTimer) { clearTimeout(broadcastMediaTimer); broadcastMediaTimer = null; }

    const box = broadcastActiveTargetEl;
    const total = broadcastSlides.length;
    broadcastSlideIdx = ((broadcastSlideIdx % total) + total) % total;
    const slide = broadcastSlides[broadcastSlideIdx];
    const resumeSec = broadcastVideoPosSec;
    broadcastVideoPosSec = 0;

    saveBroadcastSavedPosition(broadcastPlaylistKey, broadcastSlideIdx, resumeSec);
    if (broadcastActiveCounterEl) broadcastActiveCounterEl.textContent = '';

    // Фиксируем текущую высоту контейнера перед сменой слайда, чтобы плитки ниже не промаргивали
    const prevH = box.offsetHeight || 0;
    if (prevH > 40 && box.id === 'broadcastBannerMedia') {
        box.style.minHeight = prevH + 'px';
    }

    const releaseMinHeight = () => {
        fitBroadcastBannerMediaToViewport();
        requestAnimationFrame(() => {
            if (myGen === broadcastSessionGen && box) {
                box.style.minHeight = '';
                fitBroadcastBannerMediaToViewport();
                const isMobNow = (typeof isMobileVersion === 'function') && isMobileVersion();
                if (!isMobNow && broadcastPendingCenterOnMediaLoad && box.id === 'broadcastBannerMedia' && !isAnyModalOpen()) {
                    broadcastPendingCenterOnMediaLoad = false;
                    const inlineElNow = document.getElementById('broadcastBanner');
                    if (inlineElNow && inlineElNow.classList.contains('visible')) {
                        scrollToInlineBroadcastBanner(inlineElNow, true);
                    }
                }
            }
        });
    };

    const stepNext = () => {
        if (myGen !== broadcastSessionGen) return;
        broadcastVideoPosSec = 0;
        broadcastSlideIdx = (broadcastSlideIdx + 1) % total;
        saveBroadcastSavedPosition(broadcastPlaylistKey, broadcastSlideIdx, 0);
        showCurrentBroadcastSlide(myGen);
    };

    if (slide.type === 'video') {
        const isTvNow = (typeof isTvMode === 'function') && isTvMode();
        const isIOS = isBroadcastIosDevice();
        const v = document.createElement('video');

        // Обязательные JS-свойства и HTML-атрибуты для iOS Safari / WebKit
        v.muted = true;
        v.defaultMuted = true;
        v.autoplay = true;
        v.playsInline = true;
        v.preload = 'auto';
        v.loop = total === 1;
        v.setAttribute('muted', '');
        v.setAttribute('autoplay', '');
        v.setAttribute('playsinline', '');
        v.setAttribute('webkit-playsinline', '');
        if (total === 1) v.setAttribute('loop', '');
        v.classList.add('bc-slide-el');

        // opacity: 0.01 вместо 0, чтобы WebKit на iOS не блокировал декодирование и автоплей
        v.style.position = 'absolute';
        v.style.inset = '0';
        v.style.opacity = '0.01';
        v.style.pointerEvents = 'none';

        let committed = false;
        let hasStartedPlaying = false;
        let stallTimer = null;
        let commitFallbackTimer = null;
        let loadStage = 0; // 0 = основной src, 1 = Blob через fetch (обход 206/Content-Type), 2 = прямой href ЯД, 3 = ошибка
        let fallbackInProgress = false;

        const clearTimers = () => {
            if (stallTimer) { clearTimeout(stallTimer); stallTimer = null; }
            if (commitFallbackTimer) { clearTimeout(commitFallbackTimer); commitFallbackTimer = null; }
        };

        const trySafePlay = () => {
            try {
                const prPlay = v.play();
                if (prPlay && typeof prPlay.catch === 'function') {
                    prPlay.catch(() => {
                        v.muted = true;
                        v.setAttribute('muted', '');
                        const prMuted = v.play();
                        if (prMuted && typeof prMuted.catch === 'function') {
                            prMuted.catch(() => {
                                // Если iOS заблокировал автоплей (например, режим энергосбережения) — показываем элементы управления
                                if (isIOS) v.controls = true;
                            });
                        }
                    });
                }
            } catch (e) {}
        };

        const commitVideo = () => {
            if (committed || myGen !== broadcastSessionGen) return;
            committed = true;
            if (commitFallbackTimer) { clearTimeout(commitFallbackTimer); commitFallbackTimer = null; }
            transitionBroadcastSlideElement(box, v, myGen, () => {
                v.muted = !isTvNow;
                if (!isTvNow) v.setAttribute('muted', '');
                broadcastActiveVideoEl = v;
                if (v.paused) trySafePlay();
                releaseMinHeight();
            });
        };

        let applyVideoSource = null;

        const handleVideoLoadError = async () => {
            if (myGen !== broadcastSessionGen || hasStartedPlaying || fallbackInProgress) return;
            clearTimers();
            fallbackInProgress = true;

            try {
                // Попытка 1: загрузка через fetch -> Blob (video/mp4) — обходит отсутствие HTTP 206 и неверный Content-Type на /yd/media
                if (loadStage < 1 && slide.src && !String(slide.src).startsWith('blob:')) {
                    loadStage = 1;
                    try {
                        const blobUrl = await fetchVideoAsBlobUrl(slide.src, slide.name);
                        if (myGen !== broadcastSessionGen) {
                            try { URL.revokeObjectURL(blobUrl); } catch (e) {}
                            return;
                        }
                        if (v._bcBlobUrl) {
                            try { URL.revokeObjectURL(v._bcBlobUrl); } catch (e) {}
                        }
                        v._bcBlobUrl = blobUrl;
                        fallbackInProgress = false;
                        applyVideoSource(blobUrl, false);
                        return;
                    } catch (eBlob) {}
                }

                // Попытка 2: прямая ссылка с Яндекс Диска (downloader.disk.yandex.ru нативно поддерживает Range / 206 для iOS)
                if (loadStage < 2 && slide.path) {
                    loadStage = 2;
                    try {
                        const directHref = await resolveDirectYandexHrefForVideo(slide.path);
                        if (myGen !== broadcastSessionGen) return;
                        const directFinal = (isIOS && resumeSec <= 1 && directHref.indexOf('#') < 0)
                            ? (directHref + '#t=0.001')
                            : directHref;
                        fallbackInProgress = false;
                        applyVideoSource(directFinal, true);
                        return;
                    } catch (eDirect) {}
                }

                // Все попытки исчерпаны — убираем вечное «Загрузка медиа...»
                loadStage = 3;
                fallbackInProgress = false;
                if (myGen !== broadcastSessionGen) return;
                if (total > 1) {
                    broadcastMediaTimer = setTimeout(stepNext, 1200);
                } else {
                    clearBroadcastBoxExcept(box, null);
                    const errDiv = document.createElement('div');
                    errDiv.className = 'broadcast-error-msg';
                    errDiv.textContent = 'Не удалось загрузить видео • Нажмите, чтобы повторить';
                    errDiv.addEventListener('click', (ev) => {
                        if (ev && ev.stopPropagation) ev.stopPropagation();
                        box.innerHTML = '<div class="broadcast-loading-msg">Загрузка медиа...</div>';
                        showCurrentBroadcastSlide(myGen);
                    });
                    box.appendChild(errDiv);
                    releaseMinHeight();
                }
            } finally {
                if (loadStage >= 3) fallbackInProgress = false;
            }
        };

        const scheduleWatchdogs = () => {
            clearTimers();
            commitFallbackTimer = setTimeout(() => {
                if (myGen !== broadcastSessionGen || committed) return;
                if (!isIOS || v.readyState >= 1) {
                    commitVideo();
                }
            }, isIOS ? 2200 : 1200);

            stallTimer = setTimeout(() => {
                if (myGen !== broadcastSessionGen || hasStartedPlaying) return;
                if (document.body && document.body.classList.contains('emp-auth-locked')) return;
                if (v.readyState >= 2) {
                    commitVideo();
                    trySafePlay();
                    return;
                }
                if (loadStage < 2 && (v.readyState === 0 || v.networkState !== 2)) {
                    handleVideoLoadError();
                } else if (!isIOS && v.networkState !== 2) {
                    try { v.load(); } catch (e) {}
                    trySafePlay();
                }
            }, isIOS ? 4500 : 3500);
        };

        applyVideoSource = (url, useSourceTag) => {
            try {
                v.pause();
                v.removeAttribute('src');
                while (v.firstChild) v.removeChild(v.firstChild);
            } catch (e) {}
            if (useSourceTag) {
                const sourceEl = document.createElement('source');
                sourceEl.src = url;
                sourceEl.type = guessBroadcastVideoMime(slide.name || url);
                sourceEl.addEventListener('error', handleVideoLoadError);
                v.appendChild(sourceEl);
            } else {
                v.src = url;
            }
            scheduleWatchdogs();
            try { v.load(); } catch (e) {}
            trySafePlay();
        };

        v.addEventListener('loadedmetadata', () => {
            if (resumeSec > 1 && v.duration && resumeSec < v.duration - 1.5) {
                try { v.currentTime = resumeSec; } catch (e) {}
            }
            fitBroadcastBannerMediaToViewport();
            if (isIOS) commitVideo();
        });
        v.addEventListener('loadeddata', commitVideo);
        v.addEventListener('canplay', commitVideo);

        const onPlaying = () => {
            hasStartedPlaying = true;
            v.controls = false;
            commitVideo();
            if (stallTimer) { clearTimeout(stallTimer); stallTimer = null; }
        };
        v.addEventListener('playing', onPlaying);

        let lastSavedSec = -1;
        v.addEventListener('timeupdate', () => {
            if (myGen !== broadcastSessionGen) return;
            if ((v.currentTime || 0) > 0.1) onPlaying();
            const sec = Math.floor(v.currentTime || 0);
            if (sec > 0 && sec !== lastSavedSec && sec % 5 === 0) {
                lastSavedSec = sec;
                saveBroadcastSavedPosition(broadcastPlaylistKey, broadcastSlideIdx, sec);
            }
        });

        v.addEventListener('error', handleVideoLoadError);

        if (total > 1) {
            v.addEventListener('ended', () => {
                clearTimers();
                stepNext();
            });
        }

        v.addEventListener('click', (ev) => {
            if (ev && ev.stopPropagation) ev.stopPropagation();
            if (v.paused) {
                trySafePlay();
            } else {
                v.muted = !v.muted;
            }
        });

        // Не ломаем подписанные URL (Яндекс Диск) и iOS Range-кэш лишним ?_r=...
        const isSignedExternal = /^https?:\/\//i.test(slide.src) && slide.src.indexOf('?') >= 0;
        let finalSrc = slide.src;
        if (!isIOS && !isSignedExternal) {
            finalSrc += (finalSrc.indexOf('?') >= 0 ? '&' : '?') + '_r=' + myGen + '_' + Date.now();
        }
        // #t=0.001 заставляет iOS Safari сразу отрисовать первый кадр даже при блокировке автоплея
        if (isIOS && resumeSec <= 1 && finalSrc.indexOf('#') < 0) {
            finalSrc += '#t=0.001';
        }

        box.appendChild(v);
        applyVideoSource(finalSrc, true);
    } else if (slide.type === 'pdf') {
        const fr = document.createElement('iframe');
        fr.className = 'broadcast-pdf-frame bc-slide-el';
        const rawSrc = String(slide.src || '').trim();
        const isSafePdfUrl = /^(\/(?!\/)|https?:\/\/)/i.test(rawSrc);
        if (isSafePdfUrl) {
            fr.src = rawSrc + (rawSrc.includes('#') ? '' : '#toolbar=0&navpanes=0&view=FitH');
        } else {
            fr.src = 'about:blank';
        }
        const holdMs = Math.max(2, slide.duration || 8) * 1000;
        transitionBroadcastSlideElement(box, fr, myGen, () => {
            broadcastActiveVideoEl = null;
            broadcastSlideShownAtMs = Date.now();
            broadcastSlideExpectedMs = holdMs;
            releaseMinHeight();
            if (total > 1) {
                broadcastMediaTimer = setTimeout(stepNext, holdMs);
            }
        });
    } else {
        // Предзагружаем изображение вне DOM и переключаем с плавным затуханием и появлением
        const im = document.createElement('img');
        im.alt = '';
        im.classList.add('bc-slide-el');
        const holdMs = Math.max(2, slide.duration || 8) * 1000;
        im.addEventListener('load', () => {
            if (myGen !== broadcastSessionGen) return;
            transitionBroadcastSlideElement(box, im, myGen, () => {
                broadcastActiveVideoEl = null;
                broadcastSlideShownAtMs = Date.now();
                broadcastSlideExpectedMs = holdMs;
                releaseMinHeight();
                if (total > 1) {
                    broadcastMediaTimer = setTimeout(stepNext, holdMs);
                }
            });
        });
        im.addEventListener('error', () => {
            if (myGen !== broadcastSessionGen) return;
            if (total > 1) broadcastMediaTimer = setTimeout(stepNext, 1200);
        });
        im.src = slide.src;
    }
}

function stepBroadcastManual(delta) {
    if (!broadcastSlides.length || !broadcastRunKey) return;
    broadcastVideoPosSec = 0;
    broadcastSlideIdx = (broadcastSlideIdx + delta + broadcastSlides.length) % broadcastSlides.length;
    saveBroadcastSavedPosition(broadcastPlaylistKey, broadcastSlideIdx, 0);
    showCurrentBroadcastSlide(broadcastSessionGen);
}

function toggleBroadcastVideoPlayback() {
    if (!broadcastActiveVideoEl) return;
    try {
        broadcastActiveVideoEl.muted = !broadcastActiveVideoEl.muted;
        if (broadcastActiveVideoEl.paused) broadcastActiveVideoEl.play();
    } catch (e) {}
}

function startBroadcastMedia(items, targetBox, counterEl, runKey) {
    stopBroadcastMedia(true);
    if (!targetBox || !items.length) return;
    const myGen = ++broadcastSessionGen;
    broadcastRunKey = runKey;
    broadcastActiveTargetEl = targetBox;
    broadcastActiveCounterEl = counterEl || null;
    targetBox.classList.add('has-media');
    targetBox.innerHTML = '<div class="broadcast-loading-msg">Загрузка медиа...</div>';

    const plKey = broadcastPlaylistKeyOf(items);
    broadcastPlaylistKey = plKey;
    const saved = loadBroadcastSavedPosition(plKey);

    if (plKey !== broadcastLastCleanupKey && window.AndroidApp && typeof window.AndroidApp.cleanupBannerMediaCache === 'function') {
        broadcastLastCleanupKey = plKey;
        try {
            const keepAll = (currentBroadcastData && Array.isArray(currentBroadcastData.all_media_names) && currentBroadcastData.all_media_names.length)
                ? currentBroadcastData.all_media_names
                : items.map(x => x.name).filter(Boolean);
            window.AndroidApp.cleanupBannerMediaCache(JSON.stringify(keepAll));
        } catch (e) {}
    }

    buildPreparedBroadcastSlides(items).then(slides => {
        if (myGen !== broadcastSessionGen) return;
        if (!slides.length) {
            targetBox.innerHTML = '';
            targetBox.classList.remove('has-media');
            broadcastRunKey = '';
            return;
        }
        broadcastSlides = slides;
        broadcastSlideIdx = saved.slideIdx % slides.length;
        broadcastVideoPosSec = saved.videoTime || 0;
        showCurrentBroadcastSlide(myGen);
    }).catch(() => {
        if (myGen !== broadcastSessionGen) return;
        targetBox.innerHTML = '';
        targetBox.classList.remove('has-media');
        broadcastRunKey = '';
    });
}

function dismissActiveTvBroadcastOverlay() {
    const ov = document.getElementById('tvBroadcastOverlay');
    if (!ov || !ov.classList.contains('visible')) return false;
    broadcastDismissedWindowId = broadcastLastWindowId || 'always';
    ov.classList.remove('visible', 'style-info', 'style-warning', 'style-urgent');
    document.documentElement.classList.remove('tv-broadcast-active');
    broadcastLastRenderSig = '';
    stopBroadcastMedia(true);
    broadcastWasVisiblePrev = false;
    if (autoScrollTiles) scheduleAutoScrollToPriorityBlock(250);
    return true;
}

function scrollToInlineBroadcastBanner(inlineEl, smooth = true) {
    if (!inlineEl) return;
    // На мобильной версии не перехватываем фокус и не автоскроллим к блоку оповещения
    if (typeof isMobileVersion === 'function' && isMobileVersion()) return;
    const tvNow = (typeof isTvMode === 'function') && isTvMode();
    try {
        const r = inlineEl.getBoundingClientRect();
        const vh = window.innerHeight || document.documentElement.clientHeight || 800;
        const curY = window.pageYOffset || document.documentElement.scrollTop || 0;
        const centerDocY = curY + r.top + (r.height / 2);
        const targetY = Math.max(0, Math.round(centerDocY - (vh / 2)));
        window.scrollTo({ top: targetY, behavior: (smooth && !tvNow) ? 'smooth' : 'auto' });
    } catch (e) {
        try { window.scrollTo(0, 0); } catch (e2) {}
    }
}

function renderBroadcastBanner() {
    const inlineEl = document.getElementById('broadcastBanner');
    const textEl = document.getElementById('broadcastBannerText');
    const metaEl = document.getElementById('broadcastBannerMeta');
    const inlineMediaEl = document.getElementById('broadcastBannerMedia');

    const tvOverlay = document.getElementById('tvBroadcastOverlay');
    const tvStage = document.getElementById('tvBroadcastStage');
    const tvCounter = document.getElementById('tvBroadcastCounter');
    const tvCaption = document.getElementById('tvBroadcastCaption');
    const tvCaptionText = document.getElementById('tvBroadcastCaptionText');

    if (!inlineEl) return;

    const bc = normalizeBroadcastBannerClient(currentBroadcastData);
    const msg = bc.message;
    const media = bc.media;
    const tvNow = (typeof isTvMode === 'function') && isTvMode();
    const targetCfg = getBroadcastTargetConfig(bc);
    const nowMs = Date.now();
    const win = evaluateBroadcastScheduleWindow(targetCfg, bc.updated_ts, nowMs);

    if (win.windowId && win.windowId !== broadcastLastWindowId) {
        broadcastDismissedWindowId = '';
    }
    broadcastLastWindowId = win.windowId;

    const hasContent = !!msg || media.length > 0;
    const shouldShow = !!(win.active && hasContent && (!broadcastDismissedWindowId || broadcastDismissedWindowId !== win.windowId));

    const style = (bc.style === 'warning' || bc.style === 'urgent') ? bc.style : 'info';
    const useTvFullscreen = !!(shouldShow && tvNow && targetCfg.fullscreen !== false);

    if (!shouldShow) {
        const wasVisible = broadcastWasVisiblePrev;
        broadcastWasVisiblePrev = false;
        broadcastLastRenderSig = '';
        broadcastLastScrolledWindowId = '';
        broadcastPendingCenterOnMediaLoad = false;
        document.documentElement.classList.remove('tv-broadcast-active', 'inline-broadcast-active');
        inlineEl.classList.remove('visible', 'style-info', 'style-warning', 'style-urgent');
        if (tvOverlay) tvOverlay.classList.remove('visible', 'style-info', 'style-warning', 'style-urgent');
        if (broadcastRunKey) stopBroadcastMedia(true);
        // После отключения оповещения снова включаем автопрокрутку к актуальной дате (если была включена)
        if (wasVisible && autoScrollTiles) {
            scheduleAutoScrollToPriorityBlock(260);
        }
        return;
    }

    const isMobNow = (typeof isMobileVersion === 'function') && isMobileVersion();

    // На ТВ/ПК на время показа оповещения отключаем отложенную автопрокрутку плиток;
    // на мобильной версии не мешаем обычной прокрутке пользователя
    if (!isMobNow && autoScrollTimerId) {
        clearTimeout(autoScrollTimerId);
        autoScrollTimerId = null;
    }
    const justActivated = !broadcastWasVisiblePrev || (win.windowId && win.windowId !== broadcastLastScrolledWindowId);
    broadcastWasVisiblePrev = true;

    const renderSig = [
        useTvFullscreen ? 'tvfs' : 'inline',
        style,
        targetCfg.font_size || 0,
        msg,
        broadcastPlaylistKeyOf(media),
        win.windowId || ''
    ].join('||');
    if (tvNow && !justActivated && renderSig === broadcastLastRenderSig && broadcastRunKey) {
        return;
    }
    broadcastLastRenderSig = renderSig;

    if (useTvFullscreen && tvOverlay && tvStage) {
        broadcastPendingCenterOnMediaLoad = false;
        document.documentElement.classList.remove('inline-broadcast-active');
        document.documentElement.classList.add('tv-broadcast-active');
        inlineEl.classList.remove('visible', 'style-info', 'style-warning', 'style-urgent');
        tvOverlay.classList.remove('style-info', 'style-warning', 'style-urgent');
        tvOverlay.classList.add('visible', 'style-' + style);
        if (tvCounter) tvCounter.textContent = '';

        if (media.length > 0) {
            if (tvCaption && tvCaptionText) {
                if (msg) {
                    tvCaptionText.textContent = msg;
                    tvCaptionText.style.fontSize = (targetCfg.font_size || 28) + 'px';
                    tvCaption.classList.remove('hidden');
                } else {
                    tvCaptionText.textContent = '';
                    tvCaption.classList.add('hidden');
                }
            }
            const newRunKey = 'tvfs|' + broadcastPlaylistKeyOf(media);
            if (newRunKey !== broadcastRunKey) {
                startBroadcastMedia(media, tvStage, tvCounter, newRunKey);
            }
        } else {
            if (broadcastRunKey) stopBroadcastMedia(true);
            if (tvCaption) tvCaption.classList.add('hidden');
            tvStage.innerHTML = '';
            const card = document.createElement('div');
            card.className = 'tv-broadcast-text-only';
            card.style.fontSize = (targetCfg.font_size || 28) + 'px';
            card.textContent = msg;
            tvStage.appendChild(card);
            broadcastRunKey = 'tvfs_text|' + msg;
        }
    } else {
        document.documentElement.classList.remove('tv-broadcast-active');
        document.documentElement.classList.add('inline-broadcast-active');
        if (tvOverlay) tvOverlay.classList.remove('visible', 'style-info', 'style-warning', 'style-urgent');
        inlineEl.classList.remove('style-info', 'style-warning', 'style-urgent');
        inlineEl.classList.add('visible', 'style-' + style);
        const bodyEl = inlineEl.querySelector('.broadcast-banner-body');
        if (textEl) {
            textEl.textContent = msg;
            textEl.style.fontSize = (targetCfg.font_size || (tvNow ? 28 : (isPcBroadcastTarget() ? 16 : 15))) + 'px';
        }
        if (metaEl) {
            metaEl.textContent = '';
            metaEl.style.display = 'none';
        }
        if (bodyEl) {
            bodyEl.style.display = msg ? '' : 'none';
        }

        fitBroadcastBannerMediaToViewport();

        // Концентрация на баннере по центру экрана только для ТВ/ПК (на мобильном автоскролл отключён)
        if (justActivated && !isMobNow) {
            broadcastLastScrolledWindowId = win.windowId || 'always';
            broadcastPendingCenterOnMediaLoad = media.length > 0;
            if (!isAnyModalOpen()) {
                setTimeout(() => {
                    if (inlineEl.classList.contains('visible') && !isAnyModalOpen()) {
                        fitBroadcastBannerMediaToViewport();
                        scrollToInlineBroadcastBanner(inlineEl, true);
                    }
                }, 90);
            }
        } else if (justActivated && isMobNow) {
            broadcastLastScrolledWindowId = win.windowId || 'always';
            broadcastPendingCenterOnMediaLoad = false;
        }

        const newRunKey = 'inline|' + broadcastPlaylistKeyOf(media);
        if (media.length > 0) {
            if (newRunKey !== broadcastRunKey) {
                startBroadcastMedia(media, inlineMediaEl, null, newRunKey);
            }
        } else if (broadcastRunKey) {
            stopBroadcastMedia(true);
        }
    }

    if (!broadcastScheduleTickerStarted) {
        broadcastScheduleTickerStarted = true;
        const tickMs = ((typeof isTvMode === 'function') && isTvMode()) ? 5000 : 3000;
        setInterval(() => {
            if (!(window.isAppHiddenOrPaused ? window.isAppHiddenOrPaused() : document.hidden)) renderBroadcastBanner();
        }, tickMs);
    }
}

let lastHolidayServerTs = 0;

function applyServerUiConfigPayload(d) {
    if (!d || typeof d !== 'object') return;
    const ui = (d.ui_config && typeof d.ui_config === 'object') ? d.ui_config : d;

    const holTs = (typeof normServerTsMs === 'function')
        ? normServerTsMs(ui.holiday_updated_ts || d.holiday_updated_ts || 0)
        : 0;
    const allowHolidayUpdate = (lastHolidayServerTs === 0) || (holTs >= lastHolidayServerTs);
    if (allowHolidayUpdate) {
        if (holTs > lastHolidayServerTs) lastHolidayServerTs = holTs;
        if (typeof ui.effective_holiday_theme === 'string' || typeof ui.holiday_theme === 'string') {
            applyHolidayThemeClient(ui.effective_holiday_theme || ui.holiday_theme || 'none');
        } else {
            const flag = (typeof ui.new_year_theme === 'boolean') ? ui.new_year_theme
                : (typeof ui.newYearTheme === 'boolean') ? ui.newYearTheme
                : (typeof d.new_year_theme === 'boolean') ? d.new_year_theme
                : null;
            if (typeof flag === 'boolean') {
                applyHolidayThemeClient(flag ? 'new_year' : 'none');
            }
        }
    }

    // Веса калькулятора условных окон с сервера / админки
    const calcWeights = Array.isArray(ui.calculator_weights) ? ui.calculator_weights
        : (Array.isArray(d.calculator_weights) ? d.calculator_weights : null);
    if (calcWeights && typeof applyServerCalculatorWeights === 'function') {
        const wTs = ui.weights_updated_ts || d.weights_updated_ts || 0;
        applyServerCalculatorWeights(calcWeights, wTs);
    }

    const bc = ui.broadcast_banner || d.broadcast_banner;
    if (bc && typeof bc === 'object') {
        const prevNorm = normalizeBroadcastBannerClient(currentBroadcastData);
        const nextNorm = normalizeBroadcastBannerClient(bc);
        // Защита от затирания свежего ui_config.json более старым cache.json
        const isStaleBc = (nextNorm.updated_ts > 0 && prevNorm.updated_ts > 0 && nextNorm.updated_ts < prevNorm.updated_ts);
        if (!isStaleBc) {
            if (nextNorm.updated_ts !== prevNorm.updated_ts) {
                broadcastDismissedWindowId = '';
            }
            currentBroadcastData = nextNorm;
            try {
                localStorage.setItem(LS_BROADCAST_CACHE_KEY, JSON.stringify(currentBroadcastData));
            } catch (e) {}
            renderBroadcastBanner();

            // Если пришло новое активное оповещение для данного устройства — сохраняем в центр уведомлений
            const tvNow = (typeof isTvMode === 'function') && isTvMode();
            const tCfg = getBroadcastTargetConfig(currentBroadcastData);
            if (tCfg.enabled && (currentBroadcastData.message || currentBroadcastData.media.length)) {
                const bcKey = currentBroadcastData.message + '|' + currentBroadcastData.updated_ts;
                const willTriggerNativeUrgent = !tvNow && currentBroadcastData.style === 'urgent'
                    && window.AndroidApp && typeof window.AndroidApp.showUrgentBroadcastNotification === 'function';
                if (bcKey !== lastRecordedBroadcastKey && (currentBroadcastData.message !== prevNorm.message || currentBroadcastData.updated_ts > prevNorm.updated_ts)) {
                    lastRecordedBroadcastKey = bcKey;
                    const bcStyle = (currentBroadcastData.style === 'urgent' || currentBroadcastData.style === 'warning') ? currentBroadcastData.style : 'info';
                    pushAppNotification({
                        title: bcStyle === 'urgent' ? 'Срочное оповещение' : 'Оповещение администрации',
                        body: currentBroadcastData.message || 'Фото/видео/PDF в оповещениях',
                        kind: bcStyle,
                        ts: currentBroadcastData.updated_ts ? currentBroadcastData.updated_ts * 1000 : Date.now(),
                        dedupeKey: 'bc_' + bcKey
                    });
                    if (!willTriggerNativeUrgent && typeof playNotification === 'function') {
                        playNotification();
                    }
                }
                // Если в админке выбран стиль «Срочно» — отправляем системное уведомление на телефон
                if (willTriggerNativeUrgent) {
                    try {
                        const urgDedupe = currentBroadcastData.updated_ts + '|' + currentBroadcastData.message;
                        window.AndroidApp.showUrgentBroadcastNotification(
                            currentBroadcastData.message || 'Срочное оповещение (фото/видео/PDF)',
                            urgDedupe,
                            currentBroadcastData.updated_ts ? currentBroadcastData.updated_ts * 1000 : Date.now()
                        );
                    } catch (e) {}
                }
            }
        }
    }

    if (d.weather && typeof d.weather === 'object') {
        applyExternalWeatherPayload(d.weather);
    }
}

let isFetchingServerUiConfig = false;
let lastYandexUiConfigPollMs = 0;

async function fetchServerUiConfig(forceCloud) {
    if (isFetchingServerUiConfig) return;
    isFetchingServerUiConfig = true;
    try {
        // 1. Локальный сервер /api/ui-config
        if (isLocalNetworkAvailable()) {
            try {
                const r = await fetchWithTimeout('/api/ui-config', {}, 2200);
                if (r && r.ok) {
                    const d = await r.json();
                    applyServerUiConfigPayload(d);
                    return;
                }
            } catch (e) {}
        }
        // 2. Облачный быстрый файл app:/ui_config.json (если вне LAN или сервер недоступен)
        if (typeof yandexDiskEnabled !== 'undefined' && yandexDiskEnabled && typeof yandexDownloadText === 'function') {
            const now = Date.now();
            if (!forceCloud && (now - lastYandexUiConfigPollMs) < 60000) {
                return;
            }
            lastYandexUiConfigPollMs = now;
            try {
                const raw = await yandexDownloadText('app:/ui_config.json');
                if (raw) {
                    const d = JSON.parse(raw);
                    applyServerUiConfigPayload(d);
                }
            } catch (e) {}
        }
    } finally {
        isFetchingServerUiConfig = false;
    }
}

