const fs = require('fs');
const path = require('path');

const APK_RELEASE_URL = 'https://github.com/ivanporud-cpu/monitoring/releases/latest';
const GITHUB_LATEST_API = 'https://api.github.com/repos/ivanporud-cpu/monitoring/releases/latest';
const ALLOWED_FILES = new Set(['index.html', 'frame_visualizer-v7.html']);

function isIphoneRequest(req) {
  const ua = String(req.headers['user-agent'] || '');
  return /\biPhone\b/i.test(ua) && !/Android|Windows|Linux/i.test(ua);
}

function buildBlockedHtml() {
  return `<!DOCTYPE html>
<html lang="ru">
<head>
  <meta charset="UTF-8">
  <meta name="viewport" content="width=device-width, initial-scale=1.0">
  <title>МСК-Технологии — Только для iPhone</title>
  <style>
    body { margin:0; min-height:100vh; display:flex; align-items:center; justify-content:center;
      font-family:-apple-system,BlinkMacSystemFont,"Segoe UI",Roboto,sans-serif;
      background:#0f1626; color:#e6ecf5; padding:20px; box-sizing:border-box; }
    .card { max-width:420px; width:100%; background:#1a212e; border:1px solid #2b3543;
      border-radius:16px; padding:26px 22px; text-align:center; }
    h1 { margin:0 0 10px; font-size:20px; }
    p { margin:0 0 16px; font-size:14px; line-height:1.5; color:#94a3b8; }
    .btn { display:inline-block; background:#E07A22; color:#fff; text-decoration:none;
      font-weight:700; padding:12px 20px; border-radius:10px; font-size:15px; }
    .hint { margin-top:16px; font-size:12px; color:#64748b; }
  </style>
</head>
<body>
  <div class="card">
    <h1>Эта ссылка работает только на iPhone</h1>
    <p>Для телефонов и планшетов Android установите официальное приложение МСК-Технологии.</p>
    <a class="btn" href="/download-apk">Скачать Android APK</a>
    <div class="hint">Если вы открыли ссылку на iPhone, но видите это окно: нажмите <b>аА</b> в адресной строке Safari и выберите «Запросить мобильный веб-сайт».</div>
  </div>
</body>
</html>`;
}

async function handleApkDownload(res) {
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
      const apkAsset = assets.find(a => a && typeof a.name === 'string' && /\.apk$/i.test(a.name) && a.browser_download_url);
      if (apkAsset) {
        targetUrl = apkAsset.browser_download_url;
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
    await handleApkDownload(res);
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
