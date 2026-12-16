// ==================== ПОИСК ПАПОК МЕСЯЦЕВ ====================
const MONTH_NAME_RE = [/январ/, /феврал/, /март/, /апрел/, /ма[йя]/, /июн/, /июл/, /август/, /сентябр/, /октябр/, /ноябр/, /декабр/];

// Номер месяца (0-11) по имени папки: «ноябрь», «Ноября», «11», «11 ноябрь». -1 — не месяц.
function getMonthIndexFromName(name) {
    if (!name) return -1;
    const n = String(name).toLowerCase().trim();
    if (/^\d{1,2}[.\-]\d{1,2}/.test(n) || /\d{4}-\d{2}-\d{2}/.test(n)) return -1;   // это папка с датой, не месяц
    for (let i = 0; i < 12; i++) {
        const m = n.match(MONTH_NAME_RE[i]);
        if (m && (m.index === 0 || !/[а-яё]/.test(n[m.index - 1]))) return i;
    }
    const num = n.match(/^(\d{1,2})(?!\d)/);
    if (num) {
        const v = parseInt(num[1], 10);
        if (v >= 1 && v <= 12) return v - 1;
    }
    return -1;
}

function baseName(path) {
    const parts = String(path || '').split(/[\\/]/).filter(Boolean);
    return parts.length ? parts[parts.length - 1] : '';
}

function normPath(path) {
    return String(path || '').replace(/\//g, '\\').replace(/\\+$/, '').toLowerCase();
}

// Содержимое папки. null — папки нет/ошибка сервера. Сетевая ошибка пробрасывается наверх.
async function listDir(path) {
    try {
        const r = await fetchWithTimeout('/api/files?path=' + encodeURIComponent(path), {}, 5000);
        const d = await r.json();
        if (d.error) return null;
        return d;
    } catch (e) {
        if (e.name === 'AbortError' || e instanceof TypeError) throw e;
        return null;
    }
}

// Кандидаты путей по шаблону: текущий месяц и несколько предыдущих (с переходом через год)
function buildPatternCandidates(pattern) {
    const out = [];
    const seen = new Set();
    const now = new Date();
    for (let off = 0; off < MONTHS_BACK; off++) {
        const d = new Date(now.getFullYear(), now.getMonth() - off, 1);
        const p = resolvePath(pattern, d);
        const k = normPath(p);
        if (p && !seen.has(k)) { seen.add(k); out.push(p); }
    }
    return out;
}

// Превращает путь (папка месяца ИЛИ папка линии с месяцами внутри) в список папок месяцев, новые первыми.
// Если выбрана папка месяца — рядом ищутся соседние месяцы (так подхватывается новый месяц).
async function expandToMonthFolders(P) {
    const info = await listDir(P);
    if (!info) return [];
    const dirs = (info.items || []).filter(i => i.is_directory);

    const ownIdx = getMonthIndexFromName(baseName(P));
    if (ownIdx >= 0 && info.parent_path) {
        const parent = await listDir(info.parent_path);
        if (parent) {
            const sib = (parent.items || []).filter(i => i.is_directory)
                .map(i => ({ path: i.path, idx: getMonthIndexFromName(i.name) }))
                .filter(x => x.idx >= 0);
            if (sib.length > 0) {
                if (!sib.some(x => normPath(x.path) === normPath(P))) sib.push({ path: P, idx: ownIdx });
                return sib.sort((a, b) => b.idx - a.idx).map(x => x.path);
            }
        }
    }

    const hasDateSubs = dirs.some(i => extractDateFromFolderName(i.name));
    const monthSubs = dirs.map(i => ({ path: i.path, idx: getMonthIndexFromName(i.name) })).filter(x => x.idx >= 0);
    if (!hasDateSubs && monthSubs.length > 0) {
        return monthSubs.sort((a, b) => b.idx - a.idx).map(x => x.path);
    }

    // Если структура вида .../<Год>/<Месяц>/<Мурат Стандарт>/<даты>, подхватываем соседние месяцы с тем же именем линии
    if (hasDateSubs && info.parent_path) {
        const parentMonthIdx = getMonthIndexFromName(baseName(info.parent_path));
        if (parentMonthIdx >= 0) {
            const parentInfo = await listDir(info.parent_path);
            if (parentInfo && parentInfo.parent_path) {
                const grandInfo = await listDir(parentInfo.parent_path);
                if (grandInfo) {
                    const lineDirName = baseName(P);
                    const monthSibs = (grandInfo.items || [])
                        .filter(i => i.is_directory)
                        .map(i => ({ path: i.path, idx: getMonthIndexFromName(i.name) }))
                        .filter(x => x.idx >= 0)
                        .sort((a, b) => b.idx - a.idx);
                    const resolvedSibs = [];
                    for (const ms of monthSibs) {
                        const mInfo = await listDir(ms.path);
                        if (!mInfo) continue;
                        const matchSub = (mInfo.items || []).find(
                            it => it.is_directory && folderMatchesTarget(it.name, lineDirName)
                        );
                        if (matchSub) resolvedSibs.push(matchSub.path);
                    }
                    if (resolvedSibs.length > 0) return resolvedSibs;
                }
            }
        }
    }
    return [P];   // неизвестная структура — сканируем как есть
}

// Умное сканирование папки месяца:
// - даты старше 3 дней, уже сохранённые в dayCache, НЕ пересчитываются;
// - последние 3 дня назад, сегодня и ВСЕ будущие даты пересчитываются с сервера всегда.
async function scanMonthFolder(path, forceFullRecalc) {
    const hintYear = yearFromPath(path);
    const info = await listDir(path);
    if (!info) return null;

    const subDirs = (info.items || []).filter(i => i.is_directory);

    // Если внутри папки месяца все подпапки старше 3 дней И все уже есть в dayCache —
    // вообще не вызываем /api/scan-directory на сервере!
    if (!forceFullRecalc && subDirs.length > 0) {
        let allFrozenAndCached = true;
        const cachedBlocks = [];
        for (const sub of subDirs) {
            const d = extractDateFromFolderName(sub.name, hintYear);
            const cKey = makeDayCacheKey(path, sub.name);
            const entry = dayCache[cKey];
            if (isDateFrozen(d) && entry && entry.block) {
                cachedBlocks.push(entry.block);
            } else {
                allFrozenAndCached = false;
                break;
            }
        }
        if (allFrozenAndCached) {
            return cachedBlocks;
        }
    }

    const resp = await fetchWithTimeout('/api/scan-directory', {
        method: 'POST',
        headers: {'Content-Type': 'application/json'},
        body: JSON.stringify({directory: path})
    }, 60000);
    const res = await resp.json();
    if (res.error) {
        console.warn('Ошибка сканирования ' + path + ': ' + res.error);
        return null;
    }
    const serverBlocks = res.blocks || [];
    const merged = [];
    let cacheDirty = false;

    for (const b of serverBlocks) {
        const cKey = makeDayCacheKey(path, b.folder_name);
        const bDate = extractDateFromFolderName(b.folder_name, hintYear);
        const cachedEntry = dayCache[cKey];

        if (!forceFullRecalc && isDateFrozen(bDate) && cachedEntry && cachedEntry.block) {
            // Старше 3 дней и уже есть в кэше — оставляем кэшированный расчёт
            merged.push(cachedEntry.block);
        } else {
            // В пределах 3 дней назад, сегодня, будущие даты или новая папка — берём свежий расчёт
            merged.push(b);
            dayCache[cKey] = { block: b, savedAt: Date.now() };
            cacheDirty = true;
        }
    }
    if (cacheDirty) {
        saveDayCache();
    }
    return merged;
}

// Оставляет blockLimit самых свежих блоков по дате. Блоки без даты не обрезаются.
function trimToFreshest(blocks, limit) {
    const uniqueBlocks = deduplicateBlocks(blocks);
    const dated = [], undated = [];
    uniqueBlocks.forEach(b => {
        const d = getBlockDate(b);
        if (d) dated.push({ b: b, t: d.getTime() }); else undated.push(b);
    });
    dated.sort((x, y) => y.t - x.t);
    return dated.slice(0, limit).map(x => x.b).concat(undated);
}

// Сканирование конкретной линии по индексу, результат в blocksByFolder[idx]
async function scanFolderByIndex(idx, forceFullRecalc = false) {
    if (!isFolderConfigured(idx)) return false;   // пропускаем линии без названия
    if (isScanning) return false;
    isScanning = true;
    setHeaderBrandLoading(true);
    const scanBtn = document.getElementById('scanBtn');
    if (scanBtn && idx === activeIndex) {
        scanBtn.disabled = true;
        scanBtn.textContent = 'Сканирование...';
    }
    try {
        const lineName = getLineName(idx);

        // Пересчитываем путь по шаблону при каждом сканировании — смена месяца подхватывается сама
        if (folderPatterns[idx]) {
            const r = resolvePath(folderPatterns[idx]);
            if (r && r !== folderPaths[idx]) {
                folderPaths[idx] = r;
                saveAllSettings();
                updateActiveDisplay();
            }
        }
        const bases = folderPatterns[idx] ? buildPatternCandidates(folderPatterns[idx]) : [folderPaths[idx]];

        let collected = [];
        let scannedAny = false;
        const seenMonths = new Set();

        outer:
        for (const base of bases) {
            const monthPaths = await expandToMonthFolders(base);
            for (const mp of monthPaths) {
                const k = normPath(mp);
                if (seenMonths.has(k)) continue;
                seenMonths.add(k);

                if (!currentBlocks || currentBlocks.length === 0) updateStatus('Сканирование: ' + baseName(mp) + ' (' + lineName + ')', true);
                const blocks = await scanMonthFolder(mp, forceFullRecalc);
                if (blocks === null) continue;
                scannedAny = true;
                blocks.forEach(b => {
                    collected.push(Object.assign({}, b, { lineName: lineName, sourcePath: mp }));
                });
                // Набрали достаточно свежих блоков — более старые месяцы не нужны
                if (collected.length >= blockLimit) break outer;
            }
        }

        if (!scannedAny) throw new Error('Не удалось прочитать папки линии «' + lineName + '»');

        blocksByFolder[idx] = trimToFreshest(collected, blockLimit);
        lastScanTime[idx] = new Date();
        saveCachedData();
        syncAndroidKnownFoldersForLine(idx, collected);
        return true;

    } catch (error) {
        const isNetwork = error.name === 'AbortError' || error instanceof TypeError ||
                          (error.message && error.message.includes('Failed to fetch'));
        if (isNetwork) {
            console.warn('Сервер недоступен для линии ' + (idx+1) + ', повторим при следующем обновлении');
            if (window.AndroidApp && typeof window.AndroidApp.onServerUnreachable === 'function') {
                window.AndroidApp.onServerUnreachable();
            }
        } else {
            console.warn('Ошибка сканирования линии ' + (idx+1) + ': ' + error.message);
        }
        // Не перезаписываем blocksByFolder[idx] — оставляем старые данные
        return false;
    } finally {
        isScanning = false;
        setHeaderBrandLoading(false);
        if (scanBtn && idx === activeIndex) {
            scanBtn.disabled = false;
            scanBtn.textContent = 'Сканировать активную';
        }
    }
}

// ==================== ФУНКЦИИ ГРАФИКА ====================
function getChartTheme() {
    const isDark = document.documentElement.getAttribute('data-theme') === 'dark';
    return {
        grid: isDark ? 'rgba(255,255,255,0.08)' : 'rgba(0,0,0,0.05)',
        text: isDark ? '#a8b3c4' : '#666666',
        legend: isDark ? '#e6ecf5' : '#2c3e50'
    };
}

function prepareChartDataFromBlocks(blocks) {
    if (typeof isTvMode === 'function' && isTvMode() && !showChart) {
        chartData = [];
        return;
    }
    chartData = [];
    if (!blocks || blocks.length === 0) {
        updateChart();
        return;
    }

    const filteredBlocks = deduplicateBlocks(blocks).filter(block => !block.error && block.processed);
    filteredBlocks.sort((a, b) => {
        return compareBlocksAsc(a, b);
    });

    chartData = filteredBlocks.map((block, index) => {
        const date = getBlockDate(block);
        let dateStr = date ? date.toLocaleDateString('ru-RU', { day:'2-digit', month:'2-digit', year:'numeric' }) :
                            block.folder_name.length > 20 ? block.folder_name.substring(0,20)+'...' : block.folder_name;
        const counts = {
            Ипостов: getBlockImpostCount(block),
            Створки: block.total_counts?.Створки || 0,
            Рамы: block.total_counts?.Рамы || 0,
            Заполнения: block.total_counts?.Заполнения || 0
        };
        const windowResult = calculateConditionalWindows(counts, resolveLineIndexForBlock(block));
        const total = getBlockImpostCount(block) +
                     (block.total_counts?.Створки || 0) +
                     (block.total_counts?.Рамы || 0);
        return {
            label: dateStr,
            full_label: block.folder_name,
            Ипостов: getBlockImpostCount(block),
            Створки: block.total_counts?.Створки || 0,
            Рамы: block.total_counts?.Рамы || 0,
            Заполнения: windowResult.zap || 0,
            УсловныеОкна: windowResult.windows || 0,
            total: total,
            sort_date: date || new Date(),
            shift_type: block.day_night || '',
            index: index,
            windowResult: windowResult
        };
    });
    updateChart();
}

// Год из пути (…\2026\…), если он там есть
function yearFromPath(path) {
    const m = String(path || '').match(/(?:^|[\\/])(20\d{2})(?=[\\/]|$)/);
    return m ? parseInt(m[1], 10) : null;
}

function makeDate(y, mo, d) {
    if (mo < 1 || mo > 12 || d < 1 || d > 31) return null;
    const dt = new Date(y, mo - 1, d);
    return dt.getMonth() === mo - 1 ? dt : null;
}

// Дата из имени папки. Форматы: 11.10.2026, 11.10.26, 2026-10-11, 11-10-2026 и просто 11.10 (без года).
// Если года нет — берётся hintYear (из пути), иначе текущий год (с поправкой, если дата получилась «из будущего»).
function extractDateFromFolderName(folderName, hintYear) {
    if (!folderName) return null;
    const str = String(folderName);
    let m = str.match(/(\d{4})-(\d{2})-(\d{2})/);
    if (m) return makeDate(+m[1], +m[2], +m[3]);
    m = str.match(/(?<!\d)(\d{1,2})[.\-](\d{1,2})[.\-](\d{4})(?!\d)/);
    if (m) return makeDate(+m[3], +m[2], +m[1]);
    m = str.match(/(?<!\d)(\d{1,2})\.(\d{1,2})\.(\d{2})(?!\d)/);
    if (m) return makeDate(2000 + (+m[3]), +m[2], +m[1]);
    m = str.match(/(?<!\d)(\d{1,2})\.(\d{1,2})(?!\d)/);
    if (m) {
        const now = new Date();
        if (hintYear) return makeDate(hintYear, +m[2], +m[1]);
        let dt = makeDate(now.getFullYear(), +m[2], +m[1]);
        if (dt && dt.getTime() > now.getTime() + 45 * 86400000) dt = makeDate(now.getFullYear() - 1, +m[2], +m[1]);
        return dt;
    }
    return null;
}

// Дата блока с учётом года из пути месяца
function getBlockDate(block) {
    if (!block) return null;
    return extractDateFromFolderName(block.folder_name, yearFromPath(block.sourcePath));
}

// Сортировка блоков от старых к новым
function compareBlocksAsc(a, b) {
    const da = getBlockDate(a), db = getBlockDate(b);
    if (da && db) {
        const diff = da.getTime() - db.getTime();
        if (diff !== 0) return diff;
        return String(a.day_night || '').localeCompare(String(b.day_night || ''));
    }
    if (da && !db) return -1;
    if (!da && db) return 1;
    return String(a.folder_name).localeCompare(String(b.folder_name));
}

function calculatePercentageChange(index) {
    if (index === 0 || index >= chartData.length) return null;
    const prev = chartData[index-1].УсловныеОкна || 0;
    const curr = chartData[index].УсловныеОкна || 0;
    if (prev === 0) return curr > 0 ? 100 : 0;
    return ((curr - prev) / prev) * 100;
}

function calculateAveragePercentageAllDays() {
    if (chartData.length < 2) return null;
    const changes = [];
    for (let i=1; i<chartData.length; i++) {
        const ch = calculatePercentageChange(i);
        if (ch !== null) changes.push(ch);
    }
    if (changes.length === 0) return null;
    return changes.reduce((a,b) => a+b, 0) / changes.length;
}

function updateChart() {
    if (!showChart) return;
    const chartLoading = document.getElementById('chartLoading');
    const chartError = document.getElementById('chartError');
    const scrollHint = document.getElementById('scrollHint');
    const chartWrapper = document.getElementById('chartWrapper');

    chartLoading.style.display = 'none';
    chartError.style.display = 'none';
    scrollHint.style.display = 'block';

    if (chartData.length === 0) {
        document.getElementById('chartInfo').textContent = 'Нет данных для построения графика';
        if (productionChart) { productionChart.destroy(); productionChart = null; }
        return;
    }

    const baseWidthPerPoint = 50;
    const baseWidth = Math.max(100, chartData.length * baseWidthPerPoint);
    chartWidth = baseWidth * chartZoom;
    chartWrapper.style.minWidth = chartWidth + 'px';

    const labels = chartData.map(item => item.label);
    const ipostovData = chartData.map(item => item.Ипостов);
    const stvorkiData = chartData.map(item => item.Створки);
    const ramyData = chartData.map(item => item.Рамы);
    const windowsData = chartData.map(item => item.УсловныеОкна);
    const percentageChangeData = chartData.map((item, idx) => calculatePercentageChange(idx));
    const avg = calculateAveragePercentageAllDays();

    if (typeof Chart === 'undefined') {
        updateChartSummaryWithAverage(avg);
        document.getElementById('chartInfo').textContent = 'График недоступен офлайн (сводка по сменам показана ниже)';
        return;
    }

    const theme = getChartTheme();
    const tvNow = ((typeof isTvMode === 'function') && isTvMode()) || !!(window.isLowSpecMode && window.isLowSpecMode());

    // На Android TV обновляем существующий график на месте без пересоздания и без долгой анимации
    if (tvNow && productionChart && productionChart.data && productionChart.data.datasets && productionChart.data.datasets.length === 5) {
        productionChart.data.labels = labels;
        productionChart.data.datasets[0].data = ipostovData;
        productionChart.data.datasets[1].data = stvorkiData;
        productionChart.data.datasets[2].data = ramyData;
        productionChart.data.datasets[3].data = windowsData;
        productionChart.data.datasets[4].data = percentageChangeData;
        if (productionChart.options && productionChart.options.plugins && productionChart.options.plugins.legend && productionChart.options.plugins.legend.labels) {
            productionChart.options.plugins.legend.labels.color = theme.legend;
        }
        if (productionChart.options && productionChart.options.scales) {
            if (productionChart.options.scales.x) {
                productionChart.options.scales.x.grid.color = theme.grid;
                productionChart.options.scales.x.ticks.color = theme.text;
            }
            if (productionChart.options.scales.y) {
                productionChart.options.scales.y.grid.color = theme.grid;
                productionChart.options.scales.y.ticks.color = theme.text;
                productionChart.options.scales.y.title.color = theme.text;
            }
            if (productionChart.options.scales.y1) {
                productionChart.options.scales.y1.ticks.color = theme.text;
                productionChart.options.scales.y1.title.color = theme.text;
            }
        }
        productionChart.update('none');
        updateChartSummaryWithAverage(avg);
        const wrapper = document.getElementById('chartScrollWrapper');
        if (wrapper && chartWidth > 800) wrapper.scrollLeft = wrapper.scrollWidth;
        return;
    }

    const ctx = document.getElementById('productionChart').getContext('2d');
    if (productionChart) productionChart.destroy();

    productionChart = new Chart(ctx, {
        type: 'line',
        data: {
            labels: labels,
            datasets: [
                { label:'Импостов', data:ipostovData, borderColor:'#3498db', backgroundColor:'rgba(52,152,219,0.1)', borderWidth:2, tension:0.2, fill:false, pointRadius:4, pointHoverRadius:7, pointBackgroundColor:'#3498db', pointBorderColor:'#fff', pointBorderWidth:2, yAxisID:'y' },
                { label:'Створки', data:stvorkiData, borderColor:'#27ae60', backgroundColor:'rgba(39,174,96,0.1)', borderWidth:2, tension:0.2, fill:false, pointRadius:4, pointHoverRadius:7, pointBackgroundColor:'#27ae60', pointBorderColor:'#fff', pointBorderWidth:2, yAxisID:'y' },
                { label:'Рамы', data:ramyData, borderColor:'#e74c3c', backgroundColor:'rgba(231,76,60,0.1)', borderWidth:2, tension:0.2, fill:false, pointRadius:4, pointHoverRadius:7, pointBackgroundColor:'#e74c3c', pointBorderColor:'#fff', pointBorderWidth:2, yAxisID:'y' },
                { label:'Условные окна', data:windowsData, borderColor:'#9b59b6', backgroundColor:'rgba(155,89,182,0.1)', borderWidth:3, tension:0.2, fill:false, pointRadius:5, pointHoverRadius:8, pointBackgroundColor:'#9b59b6', pointBorderColor:'#fff', pointBorderWidth:2, borderDash:[8,4], yAxisID:'y1' },
                { label:'% изменения', data:percentageChangeData, borderColor:'#f39c12', backgroundColor:'rgba(243,156,18,0.1)', borderWidth:2, tension:0.2, fill:false, pointRadius:4, pointHoverRadius:7, pointBackgroundColor:'#f39c12', pointBorderColor:'#fff', pointBorderWidth:2, borderDash:[5,5], yAxisID:'y2' }
            ]
        },
        options: {
            responsive: true,
            maintainAspectRatio: false,
            animation: tvNow ? false : undefined,
            devicePixelRatio: tvNow ? Math.min(window.devicePixelRatio || 1, 1.5) : undefined,
            plugins: {
                legend: { position:'top', labels: { padding:20, usePointStyle:true, color: theme.legend, font: { size: window.innerWidth<768?12:14 } } },
                tooltip: {
                    mode:'index', intersect:false,
                    callbacks: {
                        label: function(ctx) {
                            let label = ctx.dataset.label || '';
                            if (label) label += ': ';
                            if (ctx.dataset.label === '% изменения') {
                                const v = ctx.parsed.y;
                                if (v === null) return label + 'нет данных';
                                return label + (v>=0?'▲':'▼') + ' ' + v.toFixed(1) + '%';
                            } else if (ctx.dataset.label === 'Условные окна') {
                                return label + Math.round(ctx.parsed.y) + ' усл.';
                            } else {
                                return label + ctx.parsed.y.toLocaleString() + ' шт.';
                            }
                        },
                        title: function(items) {
                            const idx = items[0].dataIndex;
                            const dp = chartData[idx];
                            return (dp.full_label || items[0].label) + ' (Всего: ' + (dp.total||0).toLocaleString() + ' шт.)';
                        }
                    }
                }
            },
            scales: {
                x: { grid:{display:true,color:theme.grid}, ticks:{ color: theme.text, maxRotation:45, minRotation:45, font:{size: chartZoom>1.5?10:(window.innerWidth<768?10:12)}, autoSkip: chartData.length>20, maxTicksLimit: chartData.length>20?20:undefined } },
                y: { type:'linear', display:true, position:'left', beginAtZero:true, title:{display:true,text:'Количество изделий (шт.)',color:theme.text,font:{size:window.innerWidth<768?11:12}}, ticks:{callback:function(v){return v.toLocaleString();},color:theme.text,font:{size:window.innerWidth<768?10:12}}, grid:{color:theme.grid} },
                y1: { type:'linear', display:true, position:'right', title:{display:true,text:'Условные окна',color:theme.text,font:{size:window.innerWidth<768?11:12}}, ticks:{callback:function(v){return Math.round(v);},color:theme.text,font:{size:window.innerWidth<768?9:11}}, grid:{drawOnChartArea:false} },
                y2: { type:'linear', display:false, position:'right', grid:{drawOnChartArea:false} }
            },
            interaction: { intersect:false, mode:'nearest' },
            elements: { line:{tension:0.2}, point:{ hoverRadius:8, radius: window.innerWidth<768?4:5 } }
        }
    });

    updateChartSummaryWithAverage(avg);
    setTimeout(() => {
        const wrapper = document.getElementById('chartScrollWrapper');
        if (wrapper && chartWidth > 800) wrapper.scrollLeft = wrapper.scrollWidth;
    }, 100);
}

function updateChartSummaryWithAverage(avg) {
    const summaryDiv = document.getElementById('chartSummary');
    const isMobile = window.innerWidth < 768;
    if (chartData.length === 0) {
        summaryDiv.innerHTML = '<div class="summary-item">Нет данных</div>';
        return;
    }
    let totalIpostov=0, totalStvorki=0, totalRamy=0, totalWindows=0, totalShifts=0, dayShifts=0, nightShifts=0;
    chartData.forEach(item => {
        totalIpostov += item.Ипостов || 0;
        totalStvorki += item.Створки || 0;
        totalRamy += item.Рамы || 0;
        totalWindows += item.УсловныеОкна || 0;
        totalShifts++;
        if (item.shift_type.includes('День')) dayShifts++;
        else if (item.shift_type.includes('Ночь')) nightShifts++;
    });
    function shorten(n) {
        if (n>=1e6) return (n/1e6).toFixed(1)+'M';
        if (n>=1e3) return (n/1e3).toFixed(1)+'K';
        return n.toLocaleString();
    }
    let html = `
        <div class="summary-item"><div class="summary-label">Смен</div><div class="summary-value">${totalShifts}</div></div>
        <div class="summary-item"><div class="summary-label">Импостов</div><div class="summary-value">${isMobile ? shorten(totalIpostov) : totalIpostov.toLocaleString()}</div></div>
        <div class="summary-item"><div class="summary-label">Створки</div><div class="summary-value">${isMobile ? shorten(totalStvorki) : totalStvorki.toLocaleString()}</div></div>
        <div class="summary-item"><div class="summary-label">Рамы</div><div class="summary-value">${isMobile ? shorten(totalRamy) : totalRamy.toLocaleString()}</div></div>
    `;
    if (totalWindows > 0) {
        html += `<div class="summary-item" style="grid-column: span ${isMobile?2:2}; background: var(--color-purple-bg);">
            <div class="summary-label">Условные окна (всего)</div>
            <div class="summary-value" style="color:var(--color-purple); font-size:${isMobile?'16px':'20px'}">${isMobile ? shorten(totalWindows) : totalWindows}</div>
        </div>`;
    }
    summaryDiv.innerHTML = html;
}

function zoomIn() {
    chartZoom = Math.min(MAX_ZOOM, chartZoom + ZOOM_STEP);
    updateChart();
    document.getElementById('chartInfo').textContent = `Увеличение: ${chartZoom.toFixed(1)}x`;
}
function zoomOut() {
    chartZoom = Math.max(MIN_ZOOM, chartZoom - ZOOM_STEP);
    updateChart();
    document.getElementById('chartInfo').textContent = `Уменьшение: ${chartZoom.toFixed(1)}x`;
}
function resetZoom() {
    chartZoom = 1.0;
    updateChart();
    document.getElementById('chartInfo').textContent = 'График показывает количество деталей по сменам';
}

// ==================== API ====================
async function loadDirectoryContents(path) {
    const contentDiv = document.getElementById('fileManagerContent');
    const pathDiv = document.getElementById('fileManagerPath');
    const selectBtn = document.getElementById('selectCurrentFolderBtn');
    contentDiv.innerHTML = '<div>Загрузка...</div>';
    if (selectBtn) {
        selectBtn.textContent = 'Выбрать эту папку для линии ' + (pendingFolderIndex + 1);
        selectBtn.disabled = true;
        selectBtn.onclick = null;
    }
    try {
        let url = '/api/files';
        if (path) url = '/api/files?path=' + encodeURIComponent(path);
        const response = await fetchWithTimeout(url, {}, 15000);
        const data = await response.json();
        if (data.error) {
            contentDiv.innerHTML = '<div class="error-message">' + escapeHtmlSimple(data.error) + '</div>';
            return;
        }
        pathDiv.textContent = 'Текущая папка: ' + data.current_path;
        let html = '';
        if (data.parent_path) {
            html += '<div class="folder-item" data-path="' + escapeHtmlSimple(data.parent_path) + '"><span class="folder-icon">↩</span><strong>Назад</strong></div>';
        }
        data.items.forEach(item => {
            if (item.is_directory) {
                html += '<div class="folder-item" data-path="' + escapeHtmlSimple(item.path) + '"><span class="folder-icon">📁</span>' + escapeHtmlSimple(item.name) + '</div>';
            }
        });
        if (!html) {
            html = '<div style="padding:1rem; color:var(--text-muted); text-align:center;">Подпапки не найдены</div>';
        }
        contentDiv.innerHTML = html;
        document.querySelectorAll('.folder-item[data-path]').forEach(el => {
            el.addEventListener('click', function() {
                const p = this.getAttribute('data-path');
                loadDirectoryContents(p);
            });
        });
        if (selectBtn) {
            selectBtn.disabled = false;
            selectBtn.onclick = function() {
                if (data.current_path) {
                    const selIdx = pendingFolderIndex;
                    folderPaths[selIdx] = data.current_path;
                    folderPatterns[selIdx] = '';
                    const patInp = document.getElementById('folderPattern' + selIdx);
                    if (patInp) patInp.value = '';
                    // Активной делаем линию, только если у неё указано название
                    if (isFolderConfigured(selIdx)) {
                        activeIndex = selIdx;
                    } else {
                        ensureActiveIndexValid();
                    }
                    currentDirectory = isFolderConfigured(activeIndex)
                        ? (folderPatterns[activeIndex] ? resolvePath(folderPatterns[activeIndex]) : folderPaths[activeIndex])
                        : '';
                    updateActiveDisplay();
                    saveAllSettings();
                    hideFileManager();
                    if (isFolderConfigured(selIdx)) {
                        updateStatus('Папка выбрана для линии: ' + lineLabel(selIdx));
                    } else {
                        updateStatus('Папка сохранена, но у линии ' + (selIdx + 1) + ' нет названия — она пропускается. Укажите название в настройках.');
                    }
                    // Сразу обновляем данные для этой папки + перезапускаем таймеры
                    setTimeout(async () => {
                        await scanFolderByIndex(selIdx);
                        if (isFolderConfigured(activeIndex) && blocksByFolder[activeIndex]) {
                            currentBlocks = blocksByFolder[activeIndex];
                            displayBlocks(currentBlocks);
                            prepareChartDataFromBlocks(currentBlocks);
                        }
                        restartSwitchTimer();
                        startRefreshTimer();
                    }, 300);
                }
            };
        }
    } catch (error) {
        contentDiv.innerHTML = '<div class="error-message">Ошибка: ' + escapeHtmlSimple(error && error.message ? error.message : String(error || '')) + '</div>';
    }
}

// ==================== ОТОБРАЖЕНИЕ БЛОКОВ ====================
function displayBlocks(blocks) {
    const grid = document.getElementById('blocksGrid');
    const isMobile = window.innerWidth < 768;
    const tvFast = (typeof isTvMode === 'function' && isTvMode());
    if (!blocks || blocks.length === 0) {
        const emptyHtml = '<div class="status-message">Нет данных</div>';
        if (grid.__lastBlocksHtml !== emptyHtml) {
            grid.__lastBlocksHtml = emptyHtml;
            grid.innerHTML = emptyHtml;
        }
        return;
    }

    // На ТВ кэшируем готовую разметку по ссылке на массив блоков и сигнатуре весов — переключение линий становится мгновенным
    const weightsSig = JSON.stringify(LINE_WINDOW_COEFFS);
    if (tvFast && blocks.__tvHtmlCache && blocks.__tvHtmlCache.weightsSig === weightsSig && blocks.__tvHtmlCache.lineName === getLineName(activeIndex)) {
        const cachedHtml = blocks.__tvHtmlCache.html;
        if (grid.__lastBlocksHtml !== cachedHtml) {
            grid.__lastBlocksHtml = cachedHtml;
            grid.innerHTML = cachedHtml;
        }
        if (autoScrollTiles && !isAnyModalOpen()) {
            scheduleAutoScrollToPriorityBlock(120);
        }
        return;
    }

    const sortedBlocks = deduplicateBlocks(blocks).sort(compareBlocksAsc);

    // Разделители месяцев показываем, только если на экране больше одного месяца
    const monthKeys = new Set();
    sortedBlocks.forEach(b => {
        const d = getBlockDate(b);
        if (d) monthKeys.add(d.getFullYear() + '-' + d.getMonth());
    });
    const showMonthDividers = monthKeys.size > 1;
    let lastMonthKey = null;

    let html = '';
    sortedBlocks.forEach(block => {
        if (showMonthDividers && !block.error) {
            const bd = getBlockDate(block);
            if (bd) {
                const key = bd.getFullYear() + '-' + bd.getMonth();
                if (key !== lastMonthKey) {
                    lastMonthKey = key;
                    const mn = MONTHS_RU[bd.getMonth()];
                    html += '<div class="month-divider">' + mn + ' ' + bd.getFullYear() + '</div>';
                }
            }
        }
        if (block.error) {
            html += '<div class="date-block"><div class="win-frame-bead"><div class="win-glass-pane"><div class="error-message">' + escapeHtmlSimple(block.folder_name) + ': ' + escapeHtmlSimple(block.error) + '</div></div></div></div>';
        } else if (block.processed) {
            const counts = {
                Ипостов: getBlockImpostCount(block),
                Створки: block.total_counts?.Створки || 0,
                Рамы: block.total_counts?.Рамы || 0,
                Заполнения: block.total_counts?.Заполнения || 0
            };
            const lineIdx = resolveLineIndexForBlock(block);
            const windowResult = calculateConditionalWindows(counts, lineIdx);
            const folderName = isMobile && block.folder_name.length > 30 ? block.folder_name.substring(0,30)+'...' : block.folder_name;
            const fullWeekday = getFullWeekday(block.weekday || '');
            const lineName = block.lineName || getLineName(activeIndex);
            const isLaminatedLine = (lineIdx === 2) || /ламинац/i.test(String(lineName || ''));

            const blockDate = getBlockDate(block);
            html += '<div class="date-block' + (isLaminatedLine ? ' win-laminated' : '') + '" data-folder="' + escapeHtmlSimple(block.folder_name) + '" data-source="' + escapeHtmlSimple(block.sourcePath || '') + '" data-ts="' + (blockDate ? blockDate.getTime() : '') + '">';
            html += '<div class="win-frame-bead">';
            html += '<div class="win-glass-pane">';
            html += '<div class="win-pane-section win-pane-top">';
            html += '<div class="date-header">';
            html += '<div class="date-header-top">';
            html += '<span class="date-title">' + escapeHtmlSimple(folderName) + '</span>';
            if (fullWeekday) html += '<span class="date-weekday">' + escapeHtmlSimple(fullWeekday) + '</span>';
            html += '</div>';
            if (lineName) html += '<div class="line-name-tag">' + escapeHtmlSimple(lineName) + '</div>';
            html += '</div>';
            html += '</div>';
            html += '<div class="win-impost-bar" aria-hidden="true"></div>';
            html += '<div class="win-pane-section win-pane-body">';
            html += '<div class="count-item"><span>Импостов:</span><span class="count-value">' + getBlockImpostCount(block) + '</span></div>';
            html += '<div class="count-item"><span>Створки:</span><span class="count-value">' + (block.total_counts?.Створки || 0) + '</span></div>';
            html += '<div class="count-item"><span>Рамы:</span><span class="count-value">' + (block.total_counts?.Рамы || 0) + '</span></div>';
            html += '<div class="count-item"><span>Контуров:</span><span class="count-value">' + windowResult.zap + '</span></div>';
            html += '<div class="count-item"><span>Условные окна:</span><span class="count-value">' + windowResult.windows + '</span></div>';
            html += '</div>';
            html += '</div>';
            html += '</div>';
            html += '</div>';
        }
    });
    if (!grid.dataset.delegatedClickBound) {
        grid.dataset.delegatedClickBound = '1';
        grid.addEventListener('click', function(ev) {
            const card = ev.target && ev.target.closest ? ev.target.closest('.date-block[data-folder]') : null;
            if (!card) return;
            const folderName = card.getAttribute('data-folder');
            const sourcePath = card.getAttribute('data-source');
            const blockData = currentBlocks.find(b => b.folder_name === folderName && (!sourcePath || b.sourcePath === sourcePath));
            if (blockData) {
                openDateFilesModal(blockData);
            }
        });
    }

    if (tvFast) {
        blocks.__tvHtmlCache = { weightsSig: weightsSig, lineName: getLineName(activeIndex), html: html };
    }
    if (tvFast && grid.__lastBlocksHtml === html) {
        if (autoScrollTiles && !isAnyModalOpen()) {
            scheduleAutoScrollToPriorityBlock(120);
        }
        return;
    }
    grid.__lastBlocksHtml = html;
    grid.innerHTML = html;

    if (autoScrollTiles && !isAnyModalOpen()) {
        scheduleAutoScrollToPriorityBlock(tvFast ? 120 : 300);
    }
}


