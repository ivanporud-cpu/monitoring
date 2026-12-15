const zlib = require('zlib');

const YD_API = 'https://cloud-api.yandex.net/v1/disk/resources';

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

function isPathAllowed(p, allowList) {
  if (!p || p.includes('..') || p.includes('\\')) return false;
  return allowList.some(prefix =>
    prefix.endsWith('/') ? p.startsWith(prefix) : p === prefix
  );
}

function isIphoneRequest(req) {
  const ua = String(req.headers['user-agent'] || '');
  return /\biPhone\b/i.test(ua) && !/Android|Windows|Linux/i.test(ua);
}

function encodeYdPath(p) {
  return encodeURIComponent(p).replace(/%3A/gi, ':').replace(/%2F/gi, '/');
}

function readRawBody(req) {
  return new Promise((resolve, reject) => {
    if (typeof req.body === 'string') return resolve(req.body);
    if (Buffer.isBuffer(req.body)) return resolve(req.body.toString('utf8'));
    if (req.body && typeof req.body === 'object') return resolve(JSON.stringify(req.body));
    const chunks = [];
    req.on('data', c => chunks.push(c));
    req.on('end', () => resolve(Buffer.concat(chunks).toString('utf8')));
    req.on('error', reject);
  });
}

async function handleDownload(remotePath, token, res) {
  if (!isPathAllowed(remotePath, READ_ALLOW)) {
    return res.status(403).send('Forbidden path');
  }
  const metaResp = await fetch(`${YD_API}/download?path=${encodeYdPath(remotePath)}`, {
    headers: { Authorization: `OAuth ${token}`, Accept: 'application/json' }
  });
  if (!metaResp.ok) return res.status(metaResp.status).send('Yandex meta error');
  const meta = await metaResp.json();
  if (!meta.href) return res.status(502).send('No href');

  const fileResp = await fetch(meta.href);
  if (!fileResp.ok) return res.status(fileResp.status).send('Yandex download error');

  const buf = Buffer.from(await fileResp.arrayBuffer());
  const body = (buf.length >= 2 && buf[0] === 0x1f && buf[1] === 0x8b)
    ? zlib.gunzipSync(buf).toString('utf8')
    : buf.toString('utf8');

  res.status(200);
  res.setHeader('Content-Type', 'application/json; charset=utf-8');
  res.setHeader('Cache-Control', 'no-store');
  res.send(body);
}

async function handleUpload(remotePath, req, token, res) {
  if (!isPathAllowed(remotePath, WRITE_ALLOW)) {
    return res.status(403).send('Forbidden path');
  }
  const slashIdx = remotePath.lastIndexOf('/');
  if (slashIdx > 5) {
    const parent = remotePath.slice(0, slashIdx);
    await fetch(`${YD_API}?path=${encodeYdPath(parent)}`, {
      method: 'PUT',
      headers: { Authorization: `OAuth ${token}`, Accept: 'application/json' }
    }).catch(() => {});
  }

  const metaResp = await fetch(`${YD_API}/upload?path=${encodeYdPath(remotePath)}&overwrite=true`, {
    headers: { Authorization: `OAuth ${token}`, Accept: 'application/json' }
  });
  if (!metaResp.ok) return res.status(metaResp.status).send('Yandex upload meta error');
  const meta = await metaResp.json();
  if (!meta.href) return res.status(502).send('No upload href');

  const bodyText = await readRawBody(req);
  const putResp = await fetch(meta.href, {
    method: 'PUT',
    headers: { 'Content-Type': 'application/json; charset=utf-8' },
    body: bodyText
  });
  if (!putResp.ok) return res.status(putResp.status).send('Yandex put error');

  res.status(200);
  res.setHeader('Content-Type', 'application/json');
  res.send('{"ok":true}');
}

async function handleMedia(remotePath, req, token, res) {
  if (!isPathAllowed(remotePath, MEDIA_ALLOW)) {
    return res.status(403).send('Forbidden path');
  }
  const metaResp = await fetch(`${YD_API}/download?path=${encodeYdPath(remotePath)}`, {
    headers: { Authorization: `OAuth ${token}`, Accept: 'application/json' }
  });
  if (!metaResp.ok) return res.status(metaResp.status).send('Media meta error');
  const meta = await metaResp.json();
  if (!meta.href) return res.status(502).send('No media href');

  const fwdHeaders = {};
  if (req.headers.range) fwdHeaders.Range = req.headers.range;

  const mediaResp = await fetch(meta.href, { headers: fwdHeaders });
  const buf = Buffer.from(await mediaResp.arrayBuffer());

  res.status(mediaResp.status);
  const ct = mediaResp.headers.get('content-type');
  if (ct) res.setHeader('Content-Type', ct);
  const cr = mediaResp.headers.get('content-range');
  if (cr) res.setHeader('Content-Range', cr);
  const ar = mediaResp.headers.get('accept-ranges');
  if (ar) res.setHeader('Accept-Ranges', ar);
  res.setHeader('Cache-Control', 'public, max-age=3600');
  res.send(buf);
}

module.exports = async (req, res) => {
  if (!isIphoneRequest(req)) {
    return res.status(403).send('iPhone only');
  }

  const token = String(process.env.YANDEX_TOKEN || '').trim();
  if (!token) {
    return res.status(500).send('Token not configured');
  }

  const op = String((req.query && req.query.op) || '');
  const remotePath = String((req.query && req.query.path) || '');

  try {
    if (op === 'download') return await handleDownload(remotePath, token, res);
    if (op === 'upload' && (req.method === 'POST' || req.method === 'PUT')) {
      return await handleUpload(remotePath, req, token, res);
    }
    if (op === 'media') return await handleMedia(remotePath, req, token, res);
    res.status(404).send('Not found');
  } catch (err) {
    res.status(502).send('Proxy error');
  }
};
