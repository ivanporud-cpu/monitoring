const fs = require('fs');
const path = require('path');

const APK_RELEASE_URL = 'https://github.com/ivanporud-cpu/monitoring/releases/latest';
const GITHUB_LATEST_API = 'https://api.github.com/repos/ivanporud-cpu/monitoring/releases/latest';
const ALLOWED_FILES = new Set(['index.html', 'frame_visualizer-v7.html']);

function isIphoneRequest(req) {
  const ua = String(req.headers['user-agent'] || '');
  return /\biPhone\b/i.test(ua) && !/Android|Windows|Linux/i.test(ua);
}

function buildLandingHtml() {
  return `<!DOCTYPE html>
<html lang="ru">
<head>
  <meta charset="UTF-8">
  <meta name="viewport" content="width=device-width, initial-scale=1.0, viewport-fit=cover">
  <meta name="apple-mobile-web-app-capable" content="yes">
  <meta name="mobile-web-app-capable" content="yes">
  <meta name="apple-mobile-web-app-status-bar-style" content="black-translucent">
  <title>МСК-Технологии — Мониторинг</title>
  <link rel="apple-touch-icon" href="/apple-touch-icon.png">
  <link rel="manifest" href="/manifest.json">
  <style>
    * { box-sizing: border-box; }
    body { margin:0; min-height:100vh; display:flex; align-items:center; justify-content:center;
      font-family:-apple-system,BlinkMacSystemFont,"Segoe UI",Roboto,sans-serif;
      background:#0f1626; color:#e6ecf5; padding:20px; }
    .card { max-width:420px; width:100%; background:#1a212e; border:1px solid #2b3543;
      border-radius:18px; padding:28px 22px; text-align:center; box-shadow:0 12px 32px rgba(0,0,0,.35); }
    .logo { width:72px; height:72px; border-radius:16px; margin:0 auto 14px; display:block; }
    h1 { margin:0 0 8px; font-size:21px; }
    p { margin:0 0 20px; font-size:14px; line-height:1.5; color:#94a3b8; }
    .actions { display:flex; flex-direction:column; gap:12px; }
    .btn { display:block; width:100%; text-decoration:none; font-weight:700;
      padding:14px 18px; border-radius:12px; font-size:15px; transition:opacity .15s; }
    .btn:active { opacity:.85; }
    .btn-ios { background:#2563eb; color:#fff; }
    .btn-android { background:#E07A22; color:#fff; }
    .btn-pc { background:#10b981; color:#fff; }
    .hint { margin-top:16px; font-size:12px; line-height:1.45; color:#64748b; }
  </style>
</head>
<body>
  <div class="card">
    <img class="logo" src="/apple-touch-icon.png" alt="МСК-Технологии">
    <h1>МСК-Технологии — Мониторинг</h1>
    <p>Выберите версию для вашего устройства:</p>
    <div class="actions">
      <a class="btn btn-ios" href="/app">Открыть в Safari (только iPhone)</a>
      <a class="btn btn-android" href="/download-apk">Скачать приложение APK (Android)</a>
      <a class="btn btn-pc" href="/download-exe">Скачать для ПК (Windows .exe)</a>
    </div>
    <div class="hint">На iPhone откройте в Safari, затем нажмите <b>Поделиться → На экран «Домой»</b>.</div>
  </div>
</body>
</html>`;
}

function buildBlockedHtml() {
  return `<!DOCTYPE html>
<html lang="ru">
<head>
  <meta charset="UTF-8">
  <meta name="viewport" content="width=device-width, initial-scale=1.0">
  <title>МСК-Технологии — Только для iPhone</title>
  <style>
    * { box-sizing: border-box; }
    body { margin:0; min-height:100vh; display:flex; align-items:center; justify-content:center;
      font-family:-apple-system,BlinkMacSystemFont,"Segoe UI",Roboto,sans-serif;
      background:#0f1626; color:#e6ecf5; padding:20px; }
    .card { max-width:420px; width:100%; background:#1a212e; border:1px solid #2b3543;
      border-radius:18px; padding:26px 22px; text-align:center; }
    h1 { margin:0 0 10px; font-size:20px; }
    p { margin:0 0 18px; font-size:14px; line-height:1.5; color:#94a3b8; }
    .btn { display:inline-block; background:#E07A22; color:#fff; text-decoration:none;
      font-weight:700; padding:12px 20px; border-radius:10px; font-size:15px; }
    .back { display:block; margin-top:14px; font-size:13px; color:#94a3b8; text-decoration:none; }
    .hint { margin-top:16px; font-size:12px; color:#64748b; }
  </style>
</head>
<body>
  <div class="card">
    <h1>Веб-версия работает только на iPhone</h1>
    <p>Для Android и компьютеров Windows установите официальное приложение МСК-Технологии.</p>
    <div style="display:flex; flex-direction:column; gap:10px;">
      <a class="btn" href="/download-apk">Скачать приложение APK (Android)</a>
      <a class="btn" style="background:#10b981;" href="/download-exe">Скачать для ПК (Windows .exe)</a>
    </div>
    <a class="back" href="/">← Вернуться к выбору</a>
    <div class="hint">Если вы открыли ссылку на iPhone, но видите это окно: нажмите <b>аА</b> в адресной строке Safari и выберите «Запросить мобильный веб-сайт».</div>
  </div>
</body>
</html>`;
}

async function handleReleaseAssetDownload(res, extRe) {
  let targetUrl = APK_RELEASE_URL;
  try {
    const resp = await fetch(GITHUB_LATEST_API, {
      headers: {
        'User-Agent': 'msk-monitoring-ios',
        'Accept': 'application/vnd.github+json'
      }
    });
    if (resp.ok) {
      const release = await resp.json();
      const assets = Array.isArray(release.assets) ? release.assets : [];
      const matched = assets.find(a => a && typeof a.name === 'string' && extRe.test(a.name) && a.browser_download_url);
      if (matched) {
        targetUrl = matched.browser_download_url;
      }
    }
  } catch (e) {}

  res.status(302);
  res.setHeader('Location', targetUrl);
  res.setHeader('Cache-Control', 'no-store');
  res.end();
}

module.exports = async (req, res) => {
  if (req.query && req.query.download === 'apk') {
    await handleReleaseAssetDownload(res, /\.apk$/i);
    return;
  }
  if (req.query && req.query.download === 'exe') {
    await handleReleaseAssetDownload(res, /\.exe$/i);
    return;
  }

  if (req.query && req.query.page === 'landing') {
    res.status(200);
    res.setHeader('Content-Type', 'text/html; charset=utf-8');
    res.setHeader('Cache-Control', 'no-cache');
    res.send(buildLandingHtml());
    return;
  }

  if (!isIphoneRequest(req)) {
    res.status(403);
    res.setHeader('Content-Type', 'text/html; charset=utf-8');
    res.setHeader('Cache-Control', 'no-store');
    res.send(buildBlockedHtml());
    return;
  }

  const file = String((req.query && req.query.file) || 'index.html');
  if (!ALLOWED_FILES.has(file)) {
    res.status(404).send('Not found');
    return;
  }

  const filePath = path.join(process.cwd(), 'app', 'src', 'main', 'assets', file);
  const html = fs.readFileSync(filePath, 'utf8');
  res.status(200);
  res.setHeader('Content-Type', 'text/html; charset=utf-8');
  res.setHeader('Cache-Control', 'no-cache');
  res.send(html);
};
