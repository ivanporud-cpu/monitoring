const YD_API = 'https://cloud-api.yandex.net/v1/disk/resources';
const APK_RELEASE_URL = 'https://github.com/ivanporud-cpu/monitoring/releases/latest';

// Белый список путей Яндекс.Диска для защиты от подмены cache.json / access.json / updates
const READ_ALLOW = [
  'app:/cache.json',
  'app:/ui_config.json',
  'app:/access.json',
  'app:/packs/'
];
const WRITE_ALLOW = [
  'app:/auth_requests/',
  'app:/users/',
  'app:/feedback/',
  'app:/issues/'
];
const MEDIA_ALLOW = ['app:/banner_media/'];

function isPathAllowed(path, allowList) {
  if (!path || path.includes('..') || path.includes('\\')) return false;
  return allowList.some(prefix =>
    prefix.endsWith('/') ? path.startsWith(prefix) : path === prefix
  );
}

function isIphoneRequest(request) {
  const ua = request.headers.get('User-Agent') || '';
  return /\biPhone\b/i.test(ua) && !/Android|Windows|Linux/i.test(ua);
}

function encodeYdPath(p) {
  return encodeURIComponent(p).replace(/%3A/gi, ':').replace(/%2F/gi, '/');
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
    <a class="btn" href="${APK_RELEASE_URL}">Скачать Android APK</a>
    <div class="hint">Если вы открыли ссылку на iPhone, но видите это окно: нажмите <b>аА</b> в адресной строке Safari и выберите «Запросить мобильный веб-сайт».</div>
  </div>
</body>
</html>`;
}

async function handleYdDownload(path, token) {
  if (!isPathAllowed(path, READ_ALLOW)) {
    return new Response('Forbidden path', { status: 403 });
  }
  const metaResp = await fetch(`${YD_API}/download?path=${encodeYdPath(path)}`, {
    headers: { Authorization: `OAuth ${token}`, Accept: 'application/json' }
  });
  if (!metaResp.ok) {
    return new Response('Yandex meta error', { status: metaResp.status });
  }
  const meta = await metaResp.json();
  if (!meta.href) return new Response('No href', { status: 502 });

  const fileResp = await fetch(meta.href);
  if (!fileResp.ok) {
    return new Response('Yandex download error', { status: fileResp.status });
  }

  const buf = await fileResp.arrayBuffer();
  const bytes = new Uint8Array(buf);
  let body;
  if (bytes.length >= 2 && bytes[0] === 0x1f && bytes[1] === 0x8b) {
    const ds = new DecompressionStream('gzip');
    body = await new Response(new Blob([bytes]).stream().pipeThrough(ds)).text();
  } else {
    body = new TextDecoder('utf-8').decode(bytes);
  }

  return new Response(body, {
    status: 200,
    headers: {
      'Content-Type': 'application/json; charset=utf-8',
      'Cache-Control': 'no-store'
    }
  });
}

async function handleYdUpload(path, request, token) {
  if (!isPathAllowed(path, WRITE_ALLOW)) {
    return new Response('Forbidden path', { status: 403 });
  }
  const slashIdx = path.lastIndexOf('/');
  if (slashIdx > 5) {
    const parent = path.slice(0, slashIdx);
    await fetch(`${YD_API}?path=${encodeYdPath(parent)}`, {
      method: 'PUT',
      headers: { Authorization: `OAuth ${token}`, Accept: 'application/json' }
    }).catch(() => {});
  }

  const metaResp = await fetch(`${YD_API}/upload?path=${encodeYdPath(path)}&overwrite=true`, {
    headers: { Authorization: `OAuth ${token}`, Accept: 'application/json' }
  });
  if (!metaResp.ok) {
    return new Response('Yandex upload meta error', { status: metaResp.status });
  }
  const meta = await metaResp.json();
  if (!meta.href) return new Response('No upload href', { status: 502 });

  const bodyText = await request.text();
  const putResp = await fetch(meta.href, {
    method: 'PUT',
    headers: { 'Content-Type': 'application/json; charset=utf-8' },
    body: bodyText
  });
  if (!putResp.ok) {
    return new Response('Yandex put error', { status: putResp.status });
  }
  return new Response('{"ok":true}', {
    status: 200,
    headers: { 'Content-Type': 'application/json' }
  });
}

async function handleYdMedia(path, request, token) {
  if (!isPathAllowed(path, MEDIA_ALLOW)) {
    return new Response('Forbidden path', { status: 403 });
  }
  const metaResp = await fetch(`${YD_API}/download?path=${encodeYdPath(path)}`, {
    headers: { Authorization: `OAuth ${token}`, Accept: 'application/json' }
  });
  if (!metaResp.ok) return new Response('Media meta error', { status: metaResp.status });
  const meta = await metaResp.json();
  if (!meta.href) return new Response('No media href', { status: 502 });

  const fwdHeaders = {};
  const range = request.headers.get('Range');
  if (range) fwdHeaders['Range'] = range;

  const mediaResp = await fetch(meta.href, { headers: fwdHeaders });
  const respHeaders = new Headers(mediaResp.headers);
  respHeaders.set('Cache-Control', 'public, max-age=3600');
  return new Response(mediaResp.body, {
    status: mediaResp.status,
    headers: respHeaders
  });
}

export default {
  async fetch(request, env) {
    const url = new URL(request.url);

    // Иконку и манифест отдаём без фильтра UA (системный загрузчик iOS не всегда шлёт "iPhone")
    if (url.pathname === '/apple-touch-icon.png' || url.pathname === '/manifest.json') {
      return env.ASSETS.fetch(request);
    }

    // Жёсткий фильтр: пропускаем только iPhone
    if (!isIphoneRequest(request)) {
      return new Response(buildBlockedHtml(), {
        status: 403,
        headers: { 'Content-Type': 'text/html; charset=utf-8', 'Cache-Control': 'no-store' }
      });
    }

    // Локального LAN-сервера здесь нет — отвечаем мгновенным 404, чтобы клиент сразу шёл в облако
    if (url.pathname.startsWith('/api/')) {
      return new Response('{"error":"cloud_only"}', {
        status: 404,
        headers: { 'Content-Type': 'application/json', 'Cache-Control': 'no-store' }
      });
    }

    // Прокси Яндекс.Диска (токен берётся только из секрета env.YANDEX_TOKEN)
    const token = (env.YANDEX_TOKEN || '').trim();
    if (url.pathname === '/yd/download') {
      if (!token) return new Response('Token not configured', { status: 500 });
      return handleYdDownload(url.searchParams.get('path') || '', token);
    }
    if (url.pathname === '/yd/upload' && (request.method === 'POST' || request.method === 'PUT')) {
      if (!token) return new Response('Token not configured', { status: 500 });
      return handleYdUpload(url.searchParams.get('path') || '', request, token);
    }
    if (url.pathname === '/yd/media') {
      if (!token) return new Response('Token not configured', { status: 500 });
      return handleYdMedia(url.searchParams.get('path') || '', request, token);
    }

    // Все остальные файлы (index.html, frame_visualizer-v7.html, css/*, js/*, visualizer/*)
    return env.ASSETS.fetch(request);
  }
};
