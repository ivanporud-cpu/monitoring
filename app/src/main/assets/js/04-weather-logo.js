// ==================== РЕАЛЬНАЯ ПОГОДА И ВРЕМЯ СУТОК (САРАТОВ, UTC+4) ====================
const SARATOV_LAT = 51.5336;
const SARATOV_LON = 46.0343;
const SARATOV_TZ_OFFSET_MIN = 240; // UTC+4 (постоянное саратовское время)
const LS_WEATHER_KEY = 'monitoring_saratov_weather_v1';
const WEATHER_REFRESH_MS = 20 * 60 * 1000; // обновление раз в 20 минут

const saratovWeather = {
    season: 'autumn',       // 'winter' | 'spring' | 'summer' | 'autumn'
    timeOfDay: 'day',       // 'morning' | 'day' | 'evening' | 'night'
    condition: 'clear',     // 'clear' | 'partly' | 'cloudy' | 'fog' | 'rain' | 'snow' | 'storm'
    conditionRu: 'Ясно',
    tempC: null,
    windKmh: 0,
    windMs: 0,
    isWindy: false,
    sunriseMin: null,       // минуты от полуночи по Саратову
    sunsetMin: null,
    updatedAt: 0,
    source: 'clock'
};

function getSaratovNowParts() {
    const shifted = new Date(Date.now() + SARATOV_TZ_OFFSET_MIN * 60000);
    return {
        year: shifted.getUTCFullYear(),
        month: shifted.getUTCMonth() + 1, // 1..12
        day: shifted.getUTCDate(),
        hour: shifted.getUTCHours(),
        minute: shifted.getUTCMinutes(),
        minsOfDay: shifted.getUTCHours() * 60 + shifted.getUTCMinutes()
    };
}

function computeRealSeasonForMonth(month1to12) {
    if (month1to12 === 12 || month1to12 <= 2) return 'winter';
    if (month1to12 >= 3 && month1to12 <= 5) return 'spring';
    if (month1to12 >= 6 && month1to12 <= 8) return 'summer';
    return 'autumn';
}

// Астрономическая оценка рассвета/заката в Саратове (51.53°N, UTC+4) на случай офлайна
function estimateSaratovSunMinutes(month1to12, dayOfMonth) {
    // Приближённые средние по месяцам для Саратова (в минутах от 00:00 SAMT)
    const table = [
        [532, 1025], // Янв: ~08:52 - 17:05
        [485, 1075], // Фев: ~08:05 - 17:55
        [425, 1130], // Мар: ~07:05 - 18:50
        [355, 1185], // Апр: ~05:55 - 19:45
        [300, 1235], // Май: ~05:00 - 20:35
        [280, 1265], // Июн: ~04:40 - 21:05
        [300, 1250], // Июл: ~05:00 - 20:50
        [345, 1200], // Авг: ~05:45 - 20:00
        [400, 1135], // Сен: ~06:40 - 18:55
        [455, 1070], // Окт: ~07:35 - 17:50
        [502, 1016], // Ноя: ~08:22 - 16:56
        [530, 1008]  // Дек: ~08:50 - 16:48
    ];
    const idx = Math.max(0, Math.min(11, (month1to12 || 1) - 1));
    return { sunriseMin: table[idx][0], sunsetMin: table[idx][1] };
}

function parseIsoTimeToMinutes(isoStr) {
    if (!isoStr || typeof isoStr !== 'string') return null;
    const m = isoStr.match(/T(\d{2}):(\d{2})/);
    if (!m) return null;
    return parseInt(m[1], 10) * 60 + parseInt(m[2], 10);
}

function mapWmoWeatherCode(code) {
    const c = Number(code);
    if (isNaN(c)) return { cond: 'clear', label: 'Ясно' };
    if (c === 0) return { cond: 'clear', label: 'Ясно' };
    if (c === 1) return { cond: 'clear', label: 'Малооблачно' };
    if (c === 2) return { cond: 'partly', label: 'Переменная облачность' };
    if (c === 3) return { cond: 'cloudy', label: 'Пасмурно' };
    if (c === 45 || c === 48) return { cond: 'fog', label: 'Туман' };
    if ((c >= 51 && c <= 67) || (c >= 80 && c <= 82)) return { cond: 'rain', label: (c >= 63 || c >= 81) ? 'Сильный дождь' : 'Дождь' };
    if ((c >= 71 && c <= 77) || c === 85 || c === 86) return { cond: 'snow', label: (c === 75 || c === 86) ? 'Снегопад' : 'Снег' };
    if (c >= 95 && c <= 99) return { cond: 'storm', label: 'Гроза' };
    return { cond: 'cloudy', label: 'Облачно' };
}

function mapWttrCode(code) {
    const c = Number(code);
    if (c === 113) return { cond: 'clear', label: 'Ясно' };
    if (c === 116) return { cond: 'partly', label: 'Переменная облачность' };
    if (c === 119 || c === 122) return { cond: 'cloudy', label: 'Облачно' };
    if (c === 143 || c === 248 || c === 260) return { cond: 'fog', label: 'Туман' };
    if ([200, 386, 389, 392, 395].includes(c)) return { cond: 'storm', label: 'Гроза' };
    if ([179, 182, 185, 227, 230, 323, 326, 329, 332, 335, 338, 368, 371, 374, 377].includes(c)) return { cond: 'snow', label: 'Снег' };
    if ([176, 263, 266, 281, 284, 293, 296, 299, 302, 305, 308, 311, 314, 353, 356, 359, 362, 365].includes(c)) return { cond: 'rain', label: 'Дождь' };
    return { cond: 'cloudy', label: 'Облачно' };
}

function mapGenericConditionString(rawCond) {
    const s = String(rawCond || '').toLowerCase();
    if (s.includes('thunder') || s.includes('storm') || s.includes('гроз')) return { cond: 'storm', label: 'Гроза' };
    if (s.includes('snow') || s.includes('sleet') || s.includes('снег') || s.includes('метел')) return { cond: 'snow', label: 'Снег' };
    if (s.includes('rain') || s.includes('drizzle') || s.includes('shower') || s.includes('дожд') || s.includes('ливн')) return { cond: 'rain', label: 'Дождь' };
    if (s.includes('fog') || s.includes('mist') || s.includes('haze') || s.includes('туман')) return { cond: 'fog', label: 'Туман' };
    if (s.includes('partly') || s.includes('перемен')) return { cond: 'partly', label: 'Переменная облачность' };
    if (s.includes('cloud') || s.includes('overcast') || s.includes('облач') || s.includes('пасмур')) return { cond: 'cloudy', label: 'Облачно' };
    if (s.includes('clear') || s.includes('sun') || s.includes('ясн')) return { cond: 'clear', label: 'Ясно' };
    return null;
}

function applyExternalWeatherPayload(w) {
    if (!w || typeof w !== 'object') return;
    const mapped = (w.weather_code !== undefined) ? mapWmoWeatherCode(w.weather_code)
        : mapGenericConditionString(w.condition || w.condition_ru || '');
    if (mapped) {
        saratovWeather.condition = mapped.cond;
        saratovWeather.conditionRu = w.condition_ru || mapped.label;
    }
    if (typeof w.temp_c === 'number' && !isNaN(w.temp_c)) saratovWeather.tempC = Math.round(w.temp_c);
    if (typeof w.wind_ms === 'number' && !isNaN(w.wind_ms)) {
        saratovWeather.windMs = Math.round(w.wind_ms);
        saratovWeather.windKmh = w.wind_ms * 3.6;
        saratovWeather.isWindy = saratovWeather.windKmh >= 18;
    }
    saratovWeather.updatedAt = Date.now();
    saratovWeather.source = 'server';
    saveSaratovWeatherCache();
    applySaratovWeatherVisuals();
}

function saveSaratovWeatherCache() {
    try {
        localStorage.setItem(LS_WEATHER_KEY, JSON.stringify({
            condition: saratovWeather.condition,
            conditionRu: saratovWeather.conditionRu,
            tempC: saratovWeather.tempC,
            windKmh: saratovWeather.windKmh,
            windMs: saratovWeather.windMs,
            isWindy: saratovWeather.isWindy,
            sunriseMin: saratovWeather.sunriseMin,
            sunsetMin: saratovWeather.sunsetMin,
            updatedAt: saratovWeather.updatedAt,
            source: saratovWeather.source
        }));
    } catch (e) {}
}

function loadSaratovWeatherCache() {
    try {
        const raw = localStorage.getItem(LS_WEATHER_KEY);
        if (!raw) return;
        const d = JSON.parse(raw);
        if (!d || typeof d !== 'object') return;
        // Кэш погоды актуален до 6 часов
        if (d.updatedAt && (Date.now() - d.updatedAt) < 6 * 3600 * 1000) {
            if (d.condition) saratovWeather.condition = d.condition;
            if (d.conditionRu) saratovWeather.conditionRu = d.conditionRu;
            if (typeof d.tempC === 'number') saratovWeather.tempC = d.tempC;
            if (typeof d.windKmh === 'number') saratovWeather.windKmh = d.windKmh;
            if (typeof d.windMs === 'number') saratovWeather.windMs = d.windMs;
            saratovWeather.isWindy = !!d.isWindy;
            if (typeof d.sunriseMin === 'number') saratovWeather.sunriseMin = d.sunriseMin;
            if (typeof d.sunsetMin === 'number') saratovWeather.sunsetMin = d.sunsetMin;
            saratovWeather.updatedAt = d.updatedAt;
            saratovWeather.source = d.source || 'cache';
        }
    } catch (e) {}
}

function refreshSaratovSeasonAndTimeOfDay() {
    const p = getSaratovNowParts();
    saratovWeather.season = computeRealSeasonForMonth(p.month);

    const est = estimateSaratovSunMinutes(p.month, p.day);
    const sr = (typeof saratovWeather.sunriseMin === 'number') ? saratovWeather.sunriseMin : est.sunriseMin;
    const ss = (typeof saratovWeather.sunsetMin === 'number') ? saratovWeather.sunsetMin : est.sunsetMin;
    const m = p.minsOfDay;

    if (m >= sr - 35 && m < sr + 75) {
        saratovWeather.timeOfDay = 'morning';
    } else if (m >= sr + 75 && m < ss - 60) {
        saratovWeather.timeOfDay = 'day';
    } else if (m >= ss - 60 && m < ss + 35) {
        saratovWeather.timeOfDay = 'evening';
    } else {
        saratovWeather.timeOfDay = 'night';
    }
}

function computeSaratovMoonPhase01() {
    const synodicMonthDays = 29.53058867;
    const refNewMoonMs = 947182440000; // 2000-01-06T18:14:00Z
    const daysSince = (Date.now() - refNewMoonMs) / 86400000;
    const cycle = ((daysSince % synodicMonthDays) + synodicMonthDays) % synodicMonthDays;
    return cycle / synodicMonthDays;
}

function buildSvgMoonPhasePath(cx, cy, r, phase01) {
    const p = ((phase01 % 1) + 1) % 1;
    if (p < 0.035 || p > 0.965) return '';
    if (p >= 0.47 && p <= 0.53) {
        return `M ${cx} ${cy - r} A ${r} ${r} 0 1 0 ${cx} ${cy + r} A ${r} ${r} 0 1 0 ${cx} ${cy - r} Z`;
    }
    const rx = Math.max(0.2, Math.abs(Math.cos(p * Math.PI * 2)) * r);
    const y0 = (cy - r).toFixed(2);
    const y1 = (cy + r).toFixed(2);
    if (p < 0.5) {
        const sweep = p < 0.25 ? 0 : 1;
        return `M ${cx} ${y0} A ${r} ${r} 0 0 1 ${cx} ${y1} A ${rx.toFixed(2)} ${r} 0 0 ${sweep} ${cx} ${y0} Z`;
    }
    const sweep = p < 0.75 ? 1 : 0;
    return `M ${cx} ${y0} A ${r} ${r} 0 0 0 ${cx} ${y1} A ${rx.toFixed(2)} ${r} 0 0 ${sweep} ${cx} ${y0} Z`;
}

function applySaratovWeatherVisuals() {
    refreshSaratovSeasonAndTimeOfDay();
    const moonEl = document.getElementById('wxMoonShape');
    if (moonEl) {
        moonEl.setAttribute('d', buildSvgMoonPhasePath(45, 40.3, 6.8, computeSaratovMoonPhase01()));
    }
    const logo = document.getElementById('headerBrandLogo');
    if (!logo) return;

    ['season-winter', 'season-spring', 'season-summer', 'season-autumn'].forEach(c => logo.classList.remove(c));
    ['tod-morning', 'tod-day', 'tod-evening', 'tod-night'].forEach(c => logo.classList.remove(c));
    ['weather-clear', 'weather-partly', 'weather-cloudy', 'weather-fog', 'weather-rain', 'weather-snow', 'weather-storm'].forEach(c => logo.classList.remove(c));

    logo.classList.add('season-' + saratovWeather.season);
    logo.classList.add('tod-' + saratovWeather.timeOfDay);
    logo.classList.add('weather-' + saratovWeather.condition);
    logo.classList.toggle('is-windy', !!saratovWeather.isWindy);
    logo.classList.toggle('is-freezing', typeof saratovWeather.tempC === 'number' && saratovWeather.tempC <= 0);

    const isSnowing = saratovWeather.condition === 'snow';
    document.documentElement.classList.toggle('weather-snow', isSnowing);
    document.documentElement.classList.toggle('weather-windy', !!saratovWeather.isWindy);
    if (isSnowing && typeof ensureNySnowFlakes === 'function') {
        ensureNySnowFlakes();
    }
}

function formatSaratovWeatherSummary() {
    if (newYearActive) {
        const tStr = (typeof saratovWeather.tempC === 'number') ? (' • ' + (saratovWeather.tempC > 0 ? '+' : '') + saratovWeather.tempC + '°C') : '';
        return 'С наступающим! • Саратов' + tStr;
    }
    const todNames = { morning: 'Утро', day: 'День', evening: 'Вечер', night: 'Ночь' };
    const parts = ['Саратов'];
    if (typeof saratovWeather.tempC === 'number') {
        parts.push((saratovWeather.tempC > 0 ? '+' : '') + saratovWeather.tempC + '°C');
    }
    if (saratovWeather.updatedAt > 0) {
        parts.push(saratovWeather.conditionRu || 'Ясно');
    } else {
        parts.push(todNames[saratovWeather.timeOfDay] || 'День');
    }
    if (saratovWeather.windMs >= 5) {
        parts.push('Ветер ' + saratovWeather.windMs + ' м/с');
    }
    return parts.join(' • ');
}

let weatherPillTimer = null;
function showBrandWeatherPill(cx, cy) {
    const pill = document.getElementById('brandWeatherPill');
    if (!pill) return;
    pill.textContent = formatSaratovWeatherSummary();
    pill.classList.add('visible');
    const pw = pill.offsetWidth || 190;
    const left = Math.max(10, Math.min(window.innerWidth - pw - 10, cx - pw / 2));
    const top = Math.max(8, Math.min(window.innerHeight - 44, cy + 40));
    pill.style.left = left.toFixed(0) + 'px';
    pill.style.top = top.toFixed(0) + 'px';
    clearTimeout(weatherPillTimer);
    weatherPillTimer = setTimeout(() => {
        pill.classList.remove('visible');
    }, 3400);
}

async function fetchSaratovWeather(force = false) {
    if (!force && saratovWeather.updatedAt && (Date.now() - saratovWeather.updatedAt < WEATHER_REFRESH_MS)) {
        applySaratovWeatherVisuals();
        return true;
    }
    // 1. Open-Meteo (бесплатно, без API-ключа, точные WMO-коды + рассвет/закат для Саратова)
    try {
        const url = 'https://api.open-meteo.com/v1/forecast?latitude=' + SARATOV_LAT +
            '&longitude=' + SARATOV_LON +
            '&current=temperature_2m,is_day,weather_code,cloud_cover,wind_speed_10m' +
            '&daily=sunrise,sunset&timezone=Europe%2FSaratov&forecast_days=1';
        const resp = await fetchWithTimeout(url, {}, 5500);
        if (resp && resp.ok) {
            const data = await resp.json();
            if (data && data.current) {
                const cur = data.current;
                const mapped = mapWmoWeatherCode(cur.weather_code);
                saratovWeather.condition = mapped.cond;
                saratovWeather.conditionRu = mapped.label;
                if (typeof cur.temperature_2m === 'number') {
                    saratovWeather.tempC = Math.round(cur.temperature_2m);
                }
                if (typeof cur.wind_speed_10m === 'number') {
                    saratovWeather.windKmh = cur.wind_speed_10m;
                    saratovWeather.windMs = Math.round(cur.wind_speed_10m / 3.6);
                    saratovWeather.isWindy = cur.wind_speed_10m >= 18;
                }
                if (data.daily && Array.isArray(data.daily.sunrise) && data.daily.sunrise[0]) {
                    const sr = parseIsoTimeToMinutes(data.daily.sunrise[0]);
                    if (sr !== null) saratovWeather.sunriseMin = sr;
                }
                if (data.daily && Array.isArray(data.daily.sunset) && data.daily.sunset[0]) {
                    const ss = parseIsoTimeToMinutes(data.daily.sunset[0]);
                    if (ss !== null) saratovWeather.sunsetMin = ss;
                }
                saratovWeather.updatedAt = Date.now();
                saratovWeather.source = 'open-meteo';
                saveSaratovWeatherCache();
                applySaratovWeatherVisuals();
                return true;
            }
        }
    } catch (e) {}

    // 2. Резервный источник: wttr.in для Саратова
    try {
        const resp = await fetchWithTimeout('https://wttr.in/Saratov?format=j1', {}, 5000);
        if (resp && resp.ok) {
            const data = await resp.json();
            const cur = data && Array.isArray(data.current_condition) ? data.current_condition[0] : null;
            if (cur) {
                const mapped = mapWttrCode(cur.weatherCode);
                saratovWeather.condition = mapped.cond;
                saratovWeather.conditionRu = mapped.label;
                const tc = parseFloat(cur.temp_C);
                if (!isNaN(tc)) saratovWeather.tempC = Math.round(tc);
                const wk = parseFloat(cur.windspeedKmph);
                if (!isNaN(wk)) {
                    saratovWeather.windKmh = wk;
                    saratovWeather.windMs = Math.round(wk / 3.6);
                    saratovWeather.isWindy = wk >= 18;
                }
                saratovWeather.updatedAt = Date.now();
                saratovWeather.source = 'wttr';
                saveSaratovWeatherCache();
                applySaratovWeatherVisuals();
                return true;
            }
        }
    } catch (e) {}

    applySaratovWeatherVisuals();
    return false;
}

function updateOpenMeteoStatusInSettings(customText, isError) {
    const el = document.getElementById('openMeteoStatusText');
    if (!el) return;
    if (customText) {
        el.textContent = customText;
        el.style.color = isError ? 'var(--color-danger)' : 'var(--color-success)';
        return;
    }
    el.style.color = 'var(--text-muted)';
    if (saratovWeather.updatedAt > 0 && saratovWeather.source === 'open-meteo') {
        const tStr = (typeof saratovWeather.tempC === 'number')
            ? ((saratovWeather.tempC > 0 ? '+' : '') + saratovWeather.tempC + '°C, ')
            : '';
        el.textContent = 'Последнее обновление: ' + formatCacheTime(new Date(saratovWeather.updatedAt)) +
            ' (' + tStr + (saratovWeather.conditionRu || 'Ясно') + ')';
    } else {
        el.textContent = 'Нажмите «Проверить связь», чтобы протестировать Open-Meteo';
    }
}

async function testOpenMeteoConnection() {
    const btn = document.getElementById('checkOpenMeteoBtn');
    const el = document.getElementById('openMeteoStatusText');
    if (btn) {
        btn.disabled = true;
        btn.textContent = 'Проверка...';
    }
    if (el) {
        el.style.color = 'var(--text-muted)';
        el.textContent = 'Подключение к api.open-meteo.com...';
    }
    const t0 = performance.now();
    try {
        const url = 'https://api.open-meteo.com/v1/forecast?latitude=' + SARATOV_LAT +
            '&longitude=' + SARATOV_LON +
            '&current=temperature_2m,is_day,weather_code,cloud_cover,wind_speed_10m' +
            '&daily=sunrise,sunset&timezone=Europe%2FSaratov&forecast_days=1';
        const resp = await fetchWithTimeout(url, {}, 6500);
        const ms = Math.round(performance.now() - t0);
        if (!resp || !resp.ok) {
            throw new Error('HTTP ' + (resp ? resp.status : 'ошибка'));
        }
        const data = await resp.json();
        if (!data || !data.current) {
            throw new Error('Пустой ответ JSON');
        }
        const cur = data.current;
        const mapped = mapWmoWeatherCode(cur.weather_code);
        saratovWeather.condition = mapped.cond;
        saratovWeather.conditionRu = mapped.label;
        if (typeof cur.temperature_2m === 'number') {
            saratovWeather.tempC = Math.round(cur.temperature_2m);
        }
        if (typeof cur.wind_speed_10m === 'number') {
            saratovWeather.windKmh = cur.wind_speed_10m;
            saratovWeather.windMs = Math.round(cur.wind_speed_10m / 3.6);
            saratovWeather.isWindy = cur.wind_speed_10m >= 18;
        }
        if (data.daily && Array.isArray(data.daily.sunrise) && data.daily.sunrise[0]) {
            const sr = parseIsoTimeToMinutes(data.daily.sunrise[0]);
            if (sr !== null) saratovWeather.sunriseMin = sr;
        }
        if (data.daily && Array.isArray(data.daily.sunset) && data.daily.sunset[0]) {
            const ss = parseIsoTimeToMinutes(data.daily.sunset[0]);
            if (ss !== null) saratovWeather.sunsetMin = ss;
        }
        saratovWeather.updatedAt = Date.now();
        saratovWeather.source = 'open-meteo';
        saveSaratovWeatherCache();
        applySaratovWeatherVisuals();

        const tStr = (typeof saratovWeather.tempC === 'number')
            ? ((saratovWeather.tempC > 0 ? '+' : '') + saratovWeather.tempC + '°C')
            : '—';
        updateOpenMeteoStatusInSettings(
            'Связь есть (' + ms + ' мс): ' + tStr + ', ' + saratovWeather.conditionRu + ', ветер ' + saratovWeather.windMs + ' м/с',
            false
        );
    } catch (e) {
        const msg = (e && e.name === 'AbortError') ? 'таймаут (6.5 сек)' : (e && e.message ? e.message : 'ошибка сети');
        updateOpenMeteoStatusInSettings('Нет связи с Open-Meteo: ' + msg, true);
    } finally {
        if (btn) {
            btn.disabled = false;
            btn.textContent = 'Проверить связь';
        }
    }
}

function initSaratovWeatherSync() {
    loadSaratovWeatherCache();
    applySaratovWeatherVisuals();
    fetchSaratovWeather(false);
    setInterval(() => {
        if (!(window.isAppHiddenOrPaused && window.isAppHiddenOrPaused())) applySaratovWeatherVisuals();
    }, 60 * 1000);
    setInterval(() => {
        if (!(window.isAppHiddenOrPaused && window.isAppHiddenOrPaused())) fetchSaratovWeather(true);
    }, WEATHER_REFRESH_MS);
}

// ==================== МОБИЛЬНЫЙ РЕЖИМ И ЗАЩИТА ОТ ВЫДЕЛЕНИЯ ТЕКСТА ====================
let cachedTvMode = null;

function isTvMode() {
    if (cachedTvMode !== null) return cachedTvMode;
    let tv = false;
    if (window.AndroidApp && typeof window.AndroidApp.isAndroidTv === 'function') {
        try {
            if (window.AndroidApp.isAndroidTv()) tv = true;
        } catch (e) {}
    }
    if (!tv && /[?&]tv=1\b/i.test(window.location.search)) {
        tv = true;
    }
    if (!tv) {
        const ua = String(navigator.userAgent || '');
        if (/\b(Android TV|AFT[A-Z0-9]+|BRAVIA|SMART-TV|SmartTV|GoogleTV|MiBOX|MIBOX|SHIELD)\b/i.test(ua)) {
            tv = true;
        }
    }
    cachedTvMode = tv;
    return tv;
}

function isMobileVersion() {
    if (isTvMode()) return false;
    return !!(window.AndroidApp) ||
           window.innerWidth <= 768 ||
           (window.matchMedia && window.matchMedia('(max-width: 768px), (hover: none) and (pointer: coarse)').matches);
}

function syncMobileModeState() {
    const tv = isTvMode();
    document.documentElement.classList.toggle('tv-mode', tv);
    const mobile = isMobileVersion();
    document.documentElement.classList.toggle('mobile-mode', mobile);
    return mobile;
}

function initMobileSelectionGuard() {
    const isEditable = (el) => {
        if (!el || !el.tagName) return false;
        const tag = el.tagName.toUpperCase();
        return tag === 'INPUT' || tag === 'TEXTAREA' || !!el.isContentEditable;
    };
    document.addEventListener('selectstart', function(e) {
        if (isMobileVersion() && !isEditable(e.target)) {
            e.preventDefault();
        }
    });
    document.addEventListener('contextmenu', function(e) {
        if (isMobileVersion() && !isEditable(e.target)) {
            e.preventDefault();
        }
    });
}

// ==================== КРУГЛАЯ ШАПКА-ЛОГОТИП С ЖИВОЙ ПОГОДОЙ И СТВОРКАМИ ====================
const livingBrand = {
    isLoading: false,
    isDragging: false,
    ptrRayOffset: 0,
    rayAngle: 0,
    raySpeed: 16,
    targetRaySpeed: 16,
    nextRayChangeAt: 0,
    idlePhase: 0,

    tapBounceStart: 0,
    tapBounceDur: 0,

    // Распашные створки окна (openProg: 0 = закрыты, 1 = 138° на распашку)
    sashOpenProg: 0,
    sashTargetOpen: 0,
    lastAppliedSashProg: -1,
    nextSashEventAt: 0,
    sashCloseTimer: null,
    rafId: null,
    started: false
};

function setHeaderBrandLoading(active) {
    livingBrand.isLoading = !!active;
    const logo = document.getElementById('headerBrandLogo');
    if (logo) logo.classList.toggle('is-loading', !!active);
}

function openBrandSashesWide(holdMs = 3400) {
    livingBrand.sashTargetOpen = 1;
    clearTimeout(livingBrand.sashCloseTimer);
    livingBrand.sashCloseTimer = setTimeout(() => {
        livingBrand.sashTargetOpen = 0;
    }, holdMs);
}

function applySashMatrix(el, hx, hy, deg, isLeft) {
    if (!el) return;
    const rad = deg * Math.PI / 180;
    const sx = Math.cos(rad);
    const sy = 1 + Math.sin(rad) * 0.08;
    const ky = (Math.sin(rad) * 0.24) * (isLeft ? 1 : -1);
    const tx = hx * (1 - sx);
    const ty = hy * (1 - sy) - ky * hx;
    el.setAttribute(
        'transform',
        'matrix(' + sx.toFixed(4) + ' ' + ky.toFixed(4) + ' 0 ' + sy.toFixed(4) + ' ' + tx.toFixed(2) + ' ' + ty.toFixed(2) + ')'
    );
}

function spawnBrandTapSparks(cx, cy) {
    if ((typeof isTvMode === 'function' && isTvMode()) || (window.isLowSpecMode && window.isLowSpecMode())) return;
    const palette = newYearActive
        ? ['#FFD700', '#FF4D4D', '#2ECC71', '#56CCF2', '#FFFFFF']
        : (saratovWeather.timeOfDay === 'night'
            ? ['#FFF4B8', '#AFC4E8', '#56CCF2', '#FEC035', '#FFFFFF']
            : ['#FEC035', '#FB963B', '#EA8225', '#B0DF65', '#6FA551']);
    const count = 8;
    for (let i = 0; i < count; i++) {
        const sp = document.createElement('span');
        sp.className = 'brand-tap-spark';
        const sz = 6 + (i % 3) * 2.5;
        sp.style.width = sz + 'px';
        sp.style.height = sz + 'px';
        sp.style.left = (cx - sz / 2) + 'px';
        sp.style.top = (cy - sz / 2) + 'px';
        sp.style.background = palette[i % palette.length];
        sp.style.boxShadow = '0 0 6px ' + palette[i % palette.length];
        document.body.appendChild(sp);

        const ang = (Math.PI * 2 * i) / count + (Math.random() - 0.5) * 0.4;
        const dist = 54 + Math.random() * 34;
        const dx = Math.cos(ang) * dist;
        const dy = Math.sin(ang) * dist;
        if (typeof sp.animate === 'function') {
            sp.animate([
                { transform: 'translate3d(0,0,0) scale(1)', opacity: 1 },
                { transform: 'translate3d(' + dx.toFixed(1) + 'px,' + dy.toFixed(1) + 'px,0) scale(0.15)', opacity: 0 }
            ], { duration: 480, easing: 'cubic-bezier(0.22, 1, 0.36, 1)', fill: 'forwards' });
        }
        setTimeout(() => { if (sp.parentNode) sp.parentNode.removeChild(sp); }, 520);
    }
}

let _lastAnimHoliday = '';

function _holSmoothstep(a, b, x) {
    const t = Math.max(0, Math.min(1, (x - a) / (b - a)));
    return t * t * (3 - 2 * t);
}
function _holLerp(a, b, t) {
    return a + (b - a) * t;
}

function updateHolidayLogoAnimations(nowMs, tSec) {
    const hol = currentHolidayEffective || 'none';
    const brandSvg = document.getElementById('headerBrandSvg');

    if (hol !== _lastAnimHoliday) {
        if (brandSvg) brandSvg.style.transform = '';
        _lastAnimHoliday = hol;
    }
    if (hol === 'none') return;

    if (hol === 'moving') {
        // 10-секундный непрерывный цикл: кран подхватывает лейбл, грузит в 3D-коробку,
        // створки ровно закрываются вокруг точных шарниров, скотч заклеивает, затем кран достаёт обратно
        const p = ((nowMs / 1000) % 10.0) / 10.0;
        let tx = 38;
        let hookY = 26;
        let logoDy = -8;
        let logoScale = 0.62;
        let logoRot = 0;
        let flapAngle = 125; // 125 = открыто широко, 0 = закрыто ровно встык
        let tapeOp = 0;
        let slingOp = 0;
        let boxBounceY = 0;

        if (p < 0.14) {
            // Каретка подъезжает к центру, крюк опускается к верхушке лейбла
            const t = _holSmoothstep(0.0, 0.14, p);
            tx = _holLerp(38, 80, t);
            hookY = _holLerp(26, 36, _holSmoothstep(0.06, 0.14, p));
            slingOp = _holSmoothstep(0.11, 0.14, p);
        } else if (p < 0.24) {
            // Кран приподнимает лейбл перед погрузкой
            const t = _holSmoothstep(0.14, 0.24, p);
            tx = 80;
            logoDy = _holLerp(-8, -15, t);
            logoScale = _holLerp(0.62, 0.60, t);
            logoRot = Math.sin(t * Math.PI) * 4.5;
            hookY = (80 + logoDy) - 45 * logoScale - 9;
            slingOp = 1;
        } else if (p < 0.44) {
            // Плавный спуск лейбла прямо внутрь открытой коробки
            const t = _holSmoothstep(0.24, 0.44, p);
            tx = 80;
            logoDy = _holLerp(-15, 45, t);
            logoScale = _holLerp(0.60, 0.45, t);
            logoRot = Math.sin(t * Math.PI * 2) * 3.0 * (1 - t);
            hookY = (80 + logoDy) - 45 * logoScale - 9;
            slingOp = 1;
        } else if (p < 0.54) {
            // Расцепка строп, подъём крюка и отвод каретки влево
            const t = _holSmoothstep(0.44, 0.54, p);
            logoDy = 45;
            logoScale = 0.45;
            slingOp = 1 - _holSmoothstep(0.44, 0.47, p);
            hookY = _holLerp(95.75, 25, _holSmoothstep(0.45, 0.52, p));
            tx = _holLerp(80, 40, _holSmoothstep(0.48, 0.54, p));
        } else if (p < 0.63) {
            // Ровное закрытие створок коробки и заклеивание скотчем
            const tFlap = _holSmoothstep(0.54, 0.60, p);
            const tTape = _holSmoothstep(0.59, 0.63, p);
            tx = 40;
            hookY = 25;
            logoDy = 45;
            logoScale = 0.45;
            flapAngle = _holLerp(125, 0, tFlap);
            tapeOp = tTape;
            boxBounceY = Math.sin(_holSmoothstep(0.60, 0.63, p) * Math.PI) * 2.2;
        } else if (p < 0.74) {
            // Коробка аккуратно упакована и запечатана
            tx = 40;
            hookY = 25;
            logoDy = 45;
            logoScale = 0.45;
            flapAngle = 0;
            tapeOp = 1;
        } else if (p < 0.83) {
            // Скотч отклеивается, створки плавно раскрываются, кран возвращается за лейблом
            const tTape = 1 - _holSmoothstep(0.74, 0.77, p);
            const tFlap = _holSmoothstep(0.76, 0.81, p);
            const tCrane = _holSmoothstep(0.77, 0.83, p);
            logoDy = 45;
            logoScale = 0.45;
            tapeOp = tTape;
            flapAngle = _holLerp(0, 125, tFlap);
            tx = _holLerp(40, 80, tCrane);
            hookY = _holLerp(25, 95.75, _holSmoothstep(0.79, 0.83, p));
            slingOp = _holSmoothstep(0.81, 0.83, p);
        } else if (p < 0.94) {
            // Кран плавно вынимает лейбл обратно из коробки
            const t = _holSmoothstep(0.83, 0.94, p);
            tx = 80;
            logoDy = _holLerp(45, -14, t);
            logoScale = _holLerp(0.45, 0.62, t);
            logoRot = -Math.sin(t * Math.PI) * 4.5;
            hookY = (80 + logoDy) - 45 * logoScale - 9;
            slingOp = 1;
        } else {
            // Устанавливаем лейбл на место, отцепляем крюк и уводим каретку влево
            const t = _holSmoothstep(0.94, 1.0, p);
            logoDy = _holLerp(-14, -8, _holSmoothstep(0.94, 0.965, p));
            logoScale = 0.62;
            slingOp = 1 - _holSmoothstep(0.955, 0.975, p);
            hookY = _holLerp(36, 26, _holSmoothstep(0.96, 1.0, p));
            tx = _holLerp(80, 38, _holSmoothstep(0.96, 1.0, p));
        }

        const trolley = document.getElementById('mvTrolley');
        const cable = document.getElementById('mvCable');
        const hook = document.getElementById('mvHook');
        const sling = document.getElementById('mvSling');
        const slingL = document.getElementById('mvSlingL');
        const slingR = document.getElementById('mvSlingR');
        const flapL = document.getElementById('mvFlapLeft');
        const flapR = document.getElementById('mvFlapRight');
        const tape = document.getElementById('mvTape');
        const boxFront = document.getElementById('mvBoxFrontGroup');
        const boxBack = document.getElementById('mvBoxBackGroup');

        if (trolley) trolley.setAttribute('transform', 'translate(' + tx.toFixed(2) + ', 0)');
        if (cable) {
            cable.setAttribute('x1', tx.toFixed(2));
            cable.setAttribute('x2', tx.toFixed(2));
            cable.setAttribute('y2', Math.max(15, hookY - 4).toFixed(2));
        }
        if (hook) hook.setAttribute('transform', 'translate(' + tx.toFixed(2) + ', ' + hookY.toFixed(2) + ')');
        if (sling) {
            sling.setAttribute('opacity', slingOp.toFixed(2));
            if (slingOp > 0.01 && slingL && slingR) {
                const logoCy = 80 + logoDy;
                const attachY = logoCy - 23 * logoScale;
                const attachDx = 15 * logoScale;
                const hBottom = hookY + 9;
                slingL.setAttribute('x1', tx.toFixed(2));
                slingL.setAttribute('y1', hBottom.toFixed(2));
                slingL.setAttribute('x2', (80 - attachDx).toFixed(2));
                slingL.setAttribute('y2', attachY.toFixed(2));
                slingR.setAttribute('x1', tx.toFixed(2));
                slingR.setAttribute('y1', hBottom.toFixed(2));
                slingR.setAttribute('x2', (80 + attachDx).toFixed(2));
                slingR.setAttribute('y2', attachY.toFixed(2));
            }
        }
        if (flapL) flapL.setAttribute('transform', 'rotate(' + (-flapAngle).toFixed(2) + ')');
        if (flapR) flapR.setAttribute('transform', 'rotate(' + (flapAngle).toFixed(2) + ')');
        if (tape) tape.setAttribute('opacity', tapeOp.toFixed(2));
        if (boxFront) boxFront.setAttribute('transform', boxBounceY ? ('translate(0, ' + boxBounceY.toFixed(2) + ')') : '');
        if (boxBack) boxBack.setAttribute('transform', boxBounceY ? ('translate(0, ' + boxBounceY.toFixed(2) + ')') : '');
        if (brandSvg) {
            brandSvg.style.transform =
                'translateY(' + logoDy.toFixed(2) + '%) scale(' + logoScale.toFixed(3) + ') rotate(' + logoRot.toFixed(2) + 'deg)';
        }
    } else if (hol === 'cosmonautics_day') {
        // 3D-орбита ракеты «Восток» вокруг лейбла в шлеме + невесомость
        const a = tSec * 1.25;
        const rx = 64, ry = 24, tilt = -0.314;
        const ct = Math.cos(tilt), st = Math.sin(tilt);
        const ox = rx * Math.cos(a), oy = ry * Math.sin(a);
        const x = 80 + ox * ct - oy * st;
        const y = 80 + ox * st + oy * ct;
        const vx = -rx * Math.sin(a), vy = ry * Math.cos(a);
        const dx = vx * ct - vy * st;
        const dy = vx * st + vy * ct;
        const deg = Math.atan2(dy, dx) * 180 / Math.PI;
        const depth = (Math.sin(a) + 1) * 0.5; // 0 = сзади, 1 = спереди
        const sc = 0.72 + depth * 0.42;
        const tr = 'translate(' + x.toFixed(2) + ', ' + y.toFixed(2) + ') rotate(' + deg.toFixed(1) + ') scale(' + sc.toFixed(3) + ')';
        const rFront = document.getElementById('holCosmoRocketFront');
        const rBack = document.getElementById('holCosmoRocketBack');
        const inFront = Math.sin(a) >= 0;
        if (rFront) {
            rFront.style.display = inFront ? '' : 'none';
            if (inFront) rFront.setAttribute('transform', tr);
        }
        if (rBack) {
            rBack.style.display = inFront ? 'none' : '';
            if (!inFront) rBack.setAttribute('transform', tr);
        }
        if (brandSvg) {
            const fy = Math.sin(tSec * 1.6) * 3.4;
            const fr = Math.sin(tSec * 1.05) * 3.2;
            brandSvg.style.transform = 'translateY(' + fy.toFixed(2) + '%) rotate(' + fr.toFixed(2) + 'deg)';
        }
    } else if (hol === 'womens_day') {
        const bf = document.getElementById('holWomensButterfly');
        const bw = document.getElementById('holWomensWings');
        if (bf) {
            const bx = 122 + Math.cos(tSec * 1.35) * 16;
            const by = 40 + Math.sin(tSec * 2.7) * 10;
            const brot = Math.sin(tSec * 1.35) * 16;
            bf.setAttribute('transform', 'translate(' + bx.toFixed(1) + ', ' + by.toFixed(1) + ') rotate(' + brot.toFixed(1) + ')');
        }
        if (bw) {
            const flap = 0.28 + 0.72 * Math.abs(Math.sin(tSec * 13));
            bw.setAttribute('transform', 'scale(' + flap.toFixed(3) + ', 1)');
        }
        if (brandSvg) {
            brandSvg.style.transform =
                'translateY(' + (Math.sin(tSec * 2.0) * 1.8).toFixed(2) + '%) rotate(' + (Math.sin(tSec * 1.3) * 2.8).toFixed(2) + 'deg)';
        }
    } else if (hol === 'labor_day') {
        const bl = document.getElementById('holLaborBalloons');
        const lift = -2.2 + Math.sin(tSec * 1.85) * 3.2;
        if (bl) bl.setAttribute('transform', 'translate(' + (Math.sin(tSec * 1.1) * 2.5).toFixed(2) + ', ' + (lift * 1.2).toFixed(2) + ')');
        if (brandSvg) {
            brandSvg.style.transform =
                'translateY(' + lift.toFixed(2) + '%) rotate(' + (Math.sin(tSec * 1.1) * 2.4).toFixed(2) + 'deg)';
        }
    } else if (hol === 'knowledge_day') {
        const bell = document.getElementById('holKnowBell');
        if (bell) {
            const burst = Math.max(0, Math.sin(tSec * 1.5));
            const ang = Math.sin(tSec * 11) * (4 + 14 * burst);
            bell.setAttribute('transform', 'rotate(' + ang.toFixed(2) + ')');
        }
        if (brandSvg) brandSvg.style.transform = '';
    } else if (hol === 'builder_day') {
        const plumb = document.getElementById('holBuilderPlumb');
        if (plumb) {
            plumb.setAttribute('transform', 'rotate(' + (Math.sin(tSec * 2.3) * 11).toFixed(2) + ')');
        }
        if (brandSvg) {
            const b = Math.abs(Math.sin(tSec * 2.2)) * -2.2;
            brandSvg.style.transform = 'translateY(' + b.toFixed(2) + '%)';
        }
    } else if (hol === 'family_day') {
        const wr = document.getElementById('holFamilyWreath');
        if (wr) wr.setAttribute('transform', 'rotate(' + (Math.sin(tSec * 0.85) * 5.5).toFixed(2) + ' 80 80)');
        if (brandSvg) brandSvg.style.transform = '';
    } else if (hol === 'unity_day') {
        const ur = document.getElementById('holUnityRing');
        if (ur) ur.setAttribute('transform', 'rotate(' + ((tSec * 18) % 360).toFixed(2) + ' 80 80)');
        if (brandSvg) brandSvg.style.transform = '';
    } else if (hol === 'defender_day') {
        if (brandSvg) {
            const sc = 1 + Math.sin(tSec * 2.1) * 0.018;
            brandSvg.style.transform = 'scale(' + sc.toFixed(4) + ')';
        }
    } else {
        if (brandSvg) brandSvg.style.transform = '';
    }
}

function setStaticHolidayLogoPoseForTv(effId) {
    if (typeof isTvMode !== 'function' || !isTvMode()) return;
    const hol = effId || currentHolidayEffective || 'none';
    const brandSvg = document.getElementById('headerBrandSvg');
    if (hol === 'moving') {
        const trolley = document.getElementById('mvTrolley');
        const cable = document.getElementById('mvCable');
        const hook = document.getElementById('mvHook');
        const sling = document.getElementById('mvSling');
        const flapL = document.getElementById('mvFlapLeft');
        const flapR = document.getElementById('mvFlapRight');
        const tape = document.getElementById('mvTape');
        if (trolley) trolley.setAttribute('transform', 'translate(80, 0)');
        if (cable) { cable.setAttribute('x1', '80'); cable.setAttribute('x2', '80'); cable.setAttribute('y2', '32'); }
        if (hook) hook.setAttribute('transform', 'translate(80, 36)');
        if (sling) sling.setAttribute('opacity', '0');
        if (flapL) flapL.setAttribute('transform', 'rotate(-125)');
        if (flapR) flapR.setAttribute('transform', 'rotate(125)');
        if (tape) tape.setAttribute('opacity', '0');
        if (brandSvg) brandSvg.style.transform = 'translateY(-8%) scale(0.62)';
    } else if (brandSvg) {
        brandSvg.style.transform = '';
    }
}

function initLivingBrandLogo() {
    if (livingBrand.started) return;
    const logo = document.getElementById('headerBrandLogo');
    const rays = document.getElementById('headerBrandRays');
    const leaf = document.getElementById('headerBrandLeaf');
    const sashL = document.getElementById('winSashLeft');
    const sashR = document.getElementById('winSashRight');
    if (!logo || !rays) return;
    livingBrand.started = true;

    const now0 = performance.now();
    livingBrand.nextRayChangeAt = now0 + 3800;
    livingBrand.nextSashEventAt = now0 + 3200;

    function activateBrandHeader() {
        const nowMs = performance.now();
        const rect = logo.getBoundingClientRect();
        const cx = rect.left + rect.width / 2;
        const cy = rect.top + rect.height / 2;
        spawnBrandTapSparks(cx, cy);
        livingBrand.tapBounceStart = nowMs;
        livingBrand.tapBounceDur = 540;
        livingBrand.raySpeed = 260;
        openBrandSashesWide(3800);
        showBrandWeatherPill(cx, rect.bottom - 26);
        if (!saratovWeather.updatedAt || (Date.now() - saratovWeather.updatedAt > 5 * 60 * 1000)) {
            fetchSaratovWeather(true);
        }
        if (isTvMode() && !isScanning) {
            showSwipeToast('Обновление данных...', 1800);
            refreshAllFolders();
        }
    }

    logo.addEventListener('click', function(e) {
        e.stopPropagation();
        activateBrandHeader();
    });

    let lastT = now0;
    function applyStaticLowSpecLogoPose() {
        applySashMatrix(sashL, 27.5, 50, 132, true);
        applySashMatrix(sashR, 72.5, 50, 132, false);
        const brandSvgEl = document.getElementById('headerBrandSvg');
        if (brandSvgEl) brandSvgEl.style.transform = '';
    }
    window.__pauseLivingBrandLogo = function() {
        if (livingBrand.rafId) {
            cancelAnimationFrame(livingBrand.rafId);
            livingBrand.rafId = null;
        }
    };
    window.__resumeLivingBrandLogo = function() {
        if (isTvMode() || (window.isLowSpecMode && window.isLowSpecMode())) return;
        if (window.isAppHiddenOrPaused && window.isAppHiddenOrPaused()) return;
        if (!livingBrand.rafId) {
            lastT = performance.now();
            livingBrand.rafId = requestAnimationFrame(frame);
        }
    };
    window.__onLowSpecModeToggled = function(enabled) {
        if (enabled) {
            window.__pauseLivingBrandLogo();
            applyStaticLowSpecLogoPose();
        } else {
            window.__resumeLivingBrandLogo();
        }
    };
    function frame(now) {
        if ((window.isAppHiddenOrPaused ? window.isAppHiddenOrPaused() : document.hidden) || (window.isLowSpecMode && window.isLowSpecMode())) {
            livingBrand.rafId = null;
            return;
        }
        livingBrand.rafId = requestAnimationFrame(frame);
        const dt = Math.min(0.05, Math.max(0.001, (now - lastT) / 1000));
        lastT = now;
        const tSec = now / 1000;

        // 1. Вращение солнечных лучей (строго вокруг центра 50,50)
        const windBoost = saratovWeather.isWindy ? 1.55 : 1.0;
        if (livingBrand.isLoading) {
            livingBrand.targetRaySpeed = 300;
        } else if (now >= livingBrand.nextRayChangeAt) {
            livingBrand.idlePhase = (livingBrand.idlePhase + 1) % 4;
            if (livingBrand.idlePhase === 0) {
                livingBrand.targetRaySpeed = 20 * windBoost;
                livingBrand.nextRayChangeAt = now + 3800 + Math.random() * 2400;
            } else if (livingBrand.idlePhase === 1) {
                livingBrand.targetRaySpeed = 0;
                livingBrand.nextRayChangeAt = now + 2200 + Math.random() * 2000;
            } else if (livingBrand.idlePhase === 2) {
                livingBrand.targetRaySpeed = -20 * windBoost;
                livingBrand.nextRayChangeAt = now + 3800 + Math.random() * 2400;
            } else {
                livingBrand.targetRaySpeed = 0;
                livingBrand.nextRayChangeAt = now + 2200 + Math.random() * 2000;
            }
        }
        livingBrand.raySpeed += (livingBrand.targetRaySpeed - livingBrand.raySpeed) * Math.min(1, dt * 4.2);
        livingBrand.rayAngle = (livingBrand.rayAngle + livingBrand.raySpeed * dt) % 360;
        const effectiveRayAngle = livingBrand.rayAngle + (livingBrand.ptrRayOffset || 0);
        rays.setAttribute('transform', 'rotate(' + effectiveRayAngle.toFixed(2) + ' 50 50)');

        // 2. Плавное покачивание листка (живее при ветре в Саратове)
        if (leaf) {
            const leafAmp = saratovWeather.isWindy ? 9.0 : 3.8;
            const leafFreq = saratovWeather.isWindy ? 3.6 : 1.5;
            const leafAngle = Math.sin(tSec * leafFreq) * leafAmp;
            leaf.setAttribute('transform', 'rotate(' + leafAngle.toFixed(2) + ' 58 43)');
        }

        // 3. Распашные створки окна (0° -> 138° на распашку, показывая живую погоду за окном)
        livingBrand.sashOpenProg += (livingBrand.sashTargetOpen - livingBrand.sashOpenProg) * Math.min(1, dt * 4.8);
        if (Math.abs(livingBrand.sashOpenProg) < 0.002 && livingBrand.sashTargetOpen === 0) {
            livingBrand.sashOpenProg = 0;
        }
        if (Math.abs(livingBrand.sashOpenProg - livingBrand.lastAppliedSashProg) > 0.0008) {
            livingBrand.lastAppliedSashProg = livingBrand.sashOpenProg;
            const sashDeg = livingBrand.sashOpenProg * 138;
            applySashMatrix(sashL, 27.5, 50, sashDeg, true);
            applySashMatrix(sashR, 72.5, 50, sashDeg, false);
        }

        // 4. Лёгкий упругий отклик при нажатии (сам лейбл остаётся неподвижным центром шапки)
        if (livingBrand.tapBounceDur > 0) {
            const tp = Math.min(1, (now - livingBrand.tapBounceStart) / livingBrand.tapBounceDur);
            const amp = Math.sin(tp * Math.PI * 2.2) * (1 - tp) * 0.08;
            logo.style.transform = 'scale(' + (1 + amp).toFixed(4) + ', ' + (1 - amp * 0.75).toFixed(4) + ')';
            if (tp >= 1) {
                livingBrand.tapBounceDur = 0;
                logo.style.transform = '';
            }
        }

        // 5. Периодически распахиваем створки, чтобы было видно живую погоду (или сцену праздника) за окном
        if (now >= livingBrand.nextSashEventAt) {
            livingBrand.nextSashEventAt = now + 7800 + Math.random() * 4200;
            openBrandSashesWide(3400);
        }

        // 6. Плавная покадровая анимация праздничных сцен (кран и коробка, орбита ракеты, бабочка, звонок, отвес...)
        updateHolidayLogoAnimations(now, tSec);
    }

    window.addEventListener('resize', syncMobileModeState);
    syncMobileModeState();

    // На Android TV и в экономном режиме ПК не запускаем бесконечный 60 FPS цикл (0% CPU)
    if (isTvMode() || (window.isLowSpecMode && window.isLowSpecMode())) {
        applyStaticLowSpecLogoPose();
        if (isTvMode()) setStaticHolidayLogoPoseForTv(currentHolidayEffective);
        return;
    }

    window.__resumeLivingBrandLogo();
}

// ==================== ВИЗУАЛЬНЫЙ ОТКЛИК: ЭФФЕКТ СТЕКЛА (БЛИКИ И ПРЕЛОМЛЕНИЕ) ====================
let activeGlassFxCount = 0;

function triggerGlassTouchEffect(targetEl, clientX, clientY) {
    if ((typeof isTvMode === 'function' && isTvMode()) || (window.isLowSpecMode && window.isLowSpecMode())) return;
    if (!targetEl || activeGlassFxCount >= 8) return;

    // Для плиток-рам эффект стекла ложится прямо на стеклопакет внутри рамы
    const glassHost = (targetEl.classList && targetEl.classList.contains('date-block'))
        ? (targetEl.querySelector('.win-glass-pane') || targetEl)
        : targetEl;

    const rect = glassHost.getBoundingClientRect();
    if (!rect || rect.width < 12 || rect.height < 12) return;

    const tagName = (glassHost.tagName || '').toUpperCase();
    const isVoidHost = (tagName === 'INPUT' || tagName === 'SELECT' || tagName === 'TEXTAREA');
    const cs = window.getComputedStyle(glassHost);

    const fx = document.createElement('div');
    fx.className = isVoidHost ? 'glass-touch-fx glass-touch-fx-fixed' : 'glass-touch-fx';
    fx.setAttribute('aria-hidden', 'true');
    if (isVoidHost) {
        fx.style.left = rect.left.toFixed(1) + 'px';
        fx.style.top = rect.top.toFixed(1) + 'px';
        fx.style.width = rect.width.toFixed(1) + 'px';
        fx.style.height = rect.height.toFixed(1) + 'px';
        fx.style.borderRadius = cs.borderRadius || '6px';
    }

    // 1. Основной и вторичный диагональные блики стекла
    const sheen = document.createElement('span');
    sheen.className = 'glass-touch-sheen';
    const sheenSub = document.createElement('span');
    sheenSub.className = 'glass-touch-sheen-sub';

    // 2. Световой блик преломления в точке касания
    const glint = document.createElement('span');
    glint.className = 'glass-touch-glint';
    const relX = (typeof clientX === 'number' && !isNaN(clientX))
        ? Math.max(0, Math.min(rect.width, clientX - rect.left))
        : rect.width * 0.5;
    const relY = (typeof clientY === 'number' && !isNaN(clientY))
        ? Math.max(0, Math.min(rect.height, clientY - rect.top))
        : rect.height * 0.5;
    const glintSize = Math.max(64, Math.min(240, Math.max(rect.width, rect.height) * 0.85));
    glint.style.width = glintSize.toFixed(1) + 'px';
    glint.style.height = glintSize.toFixed(1) + 'px';
    glint.style.left = (relX - glintSize / 2).toFixed(1) + 'px';
    glint.style.top = (relY - glintSize / 2).toFixed(1) + 'px';

    // 3. Лёгкая вспышка стеклянной кромки по периметру
    const rim = document.createElement('span');
    rim.className = 'glass-touch-rim';

    fx.appendChild(glint);
    fx.appendChild(sheen);
    fx.appendChild(sheenSub);
    fx.appendChild(rim);

    let addedHostClass = false;
    if (isVoidHost) {
        document.body.appendChild(fx);
    } else {
        if (cs.position === 'static') {
            glassHost.classList.add('glass-touch-host');
            addedHostClass = true;
        }
        glassHost.appendChild(fx);
    }

    activeGlassFxCount++;
    const dur = 580;

    if (typeof sheen.animate === 'function') {
        sheen.animate([
            { transform: 'translate3d(-125%, 0, 0) skewX(-22deg)', opacity: 0.12 },
            { transform: 'translate3d(25%, 0, 0) skewX(-22deg)', opacity: 0.95, offset: 0.45 },
            { transform: 'translate3d(210%, 0, 0) skewX(-22deg)', opacity: 0 }
        ], { duration: dur, easing: 'cubic-bezier(0.22, 1, 0.36, 1)', fill: 'forwards' });

        sheenSub.animate([
            { transform: 'translate3d(-170%, 0, 0) skewX(-22deg)', opacity: 0 },
            { transform: 'translate3d(90%, 0, 0) skewX(-22deg)', opacity: 0.72, offset: 0.52 },
            { transform: 'translate3d(440%, 0, 0) skewX(-22deg)', opacity: 0 }
        ], { duration: dur + 60, easing: 'cubic-bezier(0.22, 1, 0.36, 1)', fill: 'forwards' });

        glint.animate([
            { transform: 'scale(0.16)', opacity: 0.92 },
            { transform: 'scale(0.85)', opacity: 0.56, offset: 0.48 },
            { transform: 'scale(1.32)', opacity: 0 }
        ], { duration: 480, easing: 'cubic-bezier(0.16, 1, 0.3, 1)', fill: 'forwards' });

        rim.animate([
            { opacity: 0.95 },
            { opacity: 0.55, offset: 0.35 },
            { opacity: 0 }
        ], { duration: 460, easing: 'ease-out', fill: 'forwards' });
    } else {
        sheen.style.opacity = '0';
        glint.style.opacity = '0';
        rim.style.opacity = '0';
    }

    setTimeout(() => {
        if (fx.parentNode) fx.parentNode.removeChild(fx);
        if (addedHostClass && !glassHost.querySelector('.glass-touch-fx')) {
            glassHost.classList.remove('glass-touch-host');
        }
        activeGlassFxCount = Math.max(0, activeGlassFxCount - 1);
    }, dur + 90);
}

function triggerBrandOutlinePulse(targetEl, clientX, clientY) {
    triggerGlassTouchEffect(targetEl, clientX, clientY);
}

function initBrandOutlineFeedback() {
    if (typeof isTvMode === 'function' && isTvMode()) return;
    const SELECTOR = 'button, .btn, .theme-toggle, .line-tab-btn, .date-block, .file-item, .folder-item, .bc-pill-btn, .bc-preview-box, .chart-control-btn, .btn-scan-barcode, .btn-barcode-gen-toggle, .summary-item, input[type="text"], input[type="number"], input[type="password"], select';
    document.addEventListener('pointerdown', function(e) {
        const target = e.target && e.target.closest ? e.target.closest(SELECTOR) : null;
        if (target && !target.disabled) {
            triggerGlassTouchEffect(target, e.clientX, e.clientY);
        }
    }, { passive: true });
}

