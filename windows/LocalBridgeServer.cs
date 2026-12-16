using System;
using System.Collections.Generic;
using System.IO;
using System.Net;
using System.Net.Http;
using System.Net.Sockets;
using System.Reflection;
using System.Text;
using System.Text.Json;
using System.Threading;
using System.Threading.Tasks;

namespace MskMonitoringDesktop
{
    public sealed class LocalBridgeServer : IDisposable
    {
        private readonly DesktopSettings _settings;
        private readonly DiskCacheManager _cache;
        private readonly YandexDiskService _yandex;
        private readonly bool _isBrowserFallback;
        private readonly Action _onSettingsChanged;
        private readonly Action _onRequestExitForUpdate;

        private readonly Dictionary<string, string> _assetResourceMap = new Dictionary<string, string>(StringComparer.OrdinalIgnoreCase);
        private readonly Assembly _assembly = Assembly.GetExecutingAssembly();
        private readonly HttpClient _proxyClient;

        private TcpListener _listener;
        private CancellationTokenSource _cts;
        private Task _listenTask;

        public int Port { get; private set; }
        public string BaseUrl => $"http://127.0.0.1:{Port}";

        private sealed class SimpleHttpRequest
        {
            public string Method = "GET";
            public string RawUrl = "/";
            public string Path = "/";
            public Dictionary<string, string> Query = new Dictionary<string, string>(StringComparer.OrdinalIgnoreCase);
            public Dictionary<string, string> Headers = new Dictionary<string, string>(StringComparer.OrdinalIgnoreCase);
            public byte[] Body = Array.Empty<byte>();

            public string GetQuery(string key) => Query.TryGetValue(key, out string v) ? v : "";
            public string GetHeader(string key) => Headers.TryGetValue(key, out string v) ? v : "";
        }

        public LocalBridgeServer(
            DesktopSettings settings,
            DiskCacheManager cache,
            YandexDiskService yandex,
            bool isBrowserFallback,
            Action onSettingsChanged,
            Action onRequestExitForUpdate)
        {
            _settings = settings;
            _cache = cache;
            _yandex = yandex;
            _isBrowserFallback = isBrowserFallback;
            _onSettingsChanged = onSettingsChanged;
            _onRequestExitForUpdate = onRequestExitForUpdate;

            _proxyClient = new HttpClient(new HttpClientHandler
            {
                AllowAutoRedirect = true,
                AutomaticDecompression = DecompressionMethods.GZip | DecompressionMethods.Deflate
            })
            {
                Timeout = TimeSpan.FromSeconds(40)
            };

            BuildAssetMap();
        }

        private void BuildAssetMap()
        {
            foreach (string resName in _assembly.GetManifestResourceNames())
            {
                string norm = resName.Replace('\\', '/');
                if (norm.StartsWith("assets/", StringComparison.OrdinalIgnoreCase))
                {
                    string webPath = norm.Substring("assets/".Length).TrimStart('/');
                    _assetResourceMap[webPath] = resName;
                }
            }
        }

        public void Start()
        {
            _cts = new CancellationTokenSource();
            for (int port = 18457; port <= 18487; port++)
            {
                var candidate = new TcpListener(IPAddress.Loopback, port);
                try
                {
                    candidate.Start();
                    _listener = candidate;
                    Port = port;
                    break;
                }
                catch
                {
                    try { candidate.Stop(); } catch { }
                }
            }

            if (_listener == null)
            {
                throw new InvalidOperationException("Не удалось запустить локальный мост на 127.0.0.1 (порты 18457–18487 заняты).");
            }

            _listenTask = Task.Run(() => AcceptLoopAsync(_cts.Token));
        }

        private async Task AcceptLoopAsync(CancellationToken ct)
        {
            while (!ct.IsCancellationRequested && _listener != null)
            {
                TcpClient client;
                try
                {
                    client = await _listener.AcceptTcpClientAsync(ct).ConfigureAwait(false);
                }
                catch
                {
                    break;
                }

                _ = Task.Run(() => HandleClientSafeAsync(client, ct), ct);
            }
        }

        private async Task HandleClientSafeAsync(TcpClient client, CancellationToken ct)
        {
            using (client)
            {
                try
                {
                    client.ReceiveTimeout = 15000;
                    client.SendTimeout = 30000;
                    await using NetworkStream ns = client.GetStream();

                    SimpleHttpRequest req = await ReadHttpRequestAsync(ns, ct).ConfigureAwait(false);
                    if (req == null) return;

                    if (req.Path.StartsWith("/desktop/", StringComparison.OrdinalIgnoreCase))
                    {
                        await HandleDesktopEndpointAsync(req, ns, ct).ConfigureAwait(false);
                    }
                    else if (req.Path.StartsWith("/api/", StringComparison.OrdinalIgnoreCase))
                    {
                        await HandleLanApiProxyAsync(req, ns, ct).ConfigureAwait(false);
                    }
                    else
                    {
                        await HandleStaticAssetAsync(req, ns, ct).ConfigureAwait(false);
                    }
                }
                catch
                {
                    // Ignore disconnected sockets
                }
            }
        }

        private static async Task<SimpleHttpRequest> ReadHttpRequestAsync(NetworkStream ns, CancellationToken ct)
        {
            using var headerBuf = new MemoryStream();
            byte[] chunk = new byte[4096];
            int headerEndIdx = -1;
            int totalRead = 0;

            while (headerEndIdx < 0 && totalRead < 65536)
            {
                int n = await ns.ReadAsync(chunk, 0, chunk.Length, ct).ConfigureAwait(false);
                if (n <= 0) return null;
                headerBuf.Write(chunk, 0, n);
                totalRead += n;

                byte[] arr = headerBuf.GetBuffer();
                for (int i = Math.Max(0, totalRead - n - 3); i <= totalRead - 4; i++)
                {
                    if (arr[i] == 13 && arr[i + 1] == 10 && arr[i + 2] == 13 && arr[i + 3] == 10)
                    {
                        headerEndIdx = i;
                        break;
                    }
                }
            }

            if (headerEndIdx < 0) return null;

            byte[] allBytes = headerBuf.ToArray();
            string headerText = Encoding.ASCII.GetString(allBytes, 0, headerEndIdx);
            string[] lines = headerText.Split(new[] { "\r\n" }, StringSplitOptions.None);
            if (lines.Length == 0) return null;

            string[] reqParts = lines[0].Split(' ');
            if (reqParts.Length < 2) return null;

            var req = new SimpleHttpRequest
            {
                Method = reqParts[0].Trim().ToUpperInvariant(),
                RawUrl = reqParts[1].Trim()
            };

            int qIdx = req.RawUrl.IndexOf('?');
            if (qIdx >= 0)
            {
                req.Path = Uri.UnescapeDataString(req.RawUrl.Substring(0, qIdx));
                ParseQueryString(req.RawUrl.Substring(qIdx + 1), req.Query);
            }
            else
            {
                req.Path = Uri.UnescapeDataString(req.RawUrl);
            }

            for (int i = 1; i < lines.Length; i++)
            {
                int colon = lines[i].IndexOf(':');
                if (colon > 0)
                {
                    string hName = lines[i].Substring(0, colon).Trim();
                    string hVal = lines[i].Substring(colon + 1).Trim();
                    req.Headers[hName] = hVal;
                }
            }

            int contentLength = 0;
            if (req.Headers.TryGetValue("Content-Length", out string clStr))
            {
                int.TryParse(clStr, out contentLength);
            }

            if (contentLength > 0 && contentLength <= 25 * 1024 * 1024)
            {
                int bodyStart = headerEndIdx + 4;
                int alreadyHave = Math.Min(contentLength, Math.Max(0, allBytes.Length - bodyStart));
                byte[] body = new byte[contentLength];
                if (alreadyHave > 0)
                {
                    Buffer.BlockCopy(allBytes, bodyStart, body, 0, alreadyHave);
                }
                int offset = alreadyHave;
                while (offset < contentLength)
                {
                    int n = await ns.ReadAsync(body, offset, contentLength - offset, ct).ConfigureAwait(false);
                    if (n <= 0) break;
                    offset += n;
                }
                req.Body = body;
            }

            return req;
        }

        private static void ParseQueryString(string qs, Dictionary<string, string> target)
        {
            if (string.IsNullOrEmpty(qs)) return;
            foreach (string pair in qs.Split('&', StringSplitOptions.RemoveEmptyEntries))
            {
                int eq = pair.IndexOf('=');
                if (eq >= 0)
                {
                    string k = Uri.UnescapeDataString(pair.Substring(0, eq).Replace('+', ' '));
                    string v = Uri.UnescapeDataString(pair.Substring(eq + 1).Replace('+', ' '));
                    target[k] = v;
                }
                else
                {
                    string k = Uri.UnescapeDataString(pair.Replace('+', ' '));
                    target[k] = "";
                }
            }
        }

        private async Task HandleDesktopEndpointAsync(SimpleHttpRequest req, NetworkStream ns, CancellationToken ct)
        {
            string lower = req.Path.ToLowerInvariant();

            if (lower == "/desktop/info")
            {
                var stats = _cache.GetStats();
                var payload = new
                {
                    isDesktop = true,
                    isBrowserFallback = _isBrowserFallback,
                    version = DesktopUpdater.GetFormattedVersion(),
                    buildNumber = DesktopUpdater.GetCurrentBuildNumber(),
                    appDataDir = DesktopSettings.AppDataDir,
                    settingsPath = DesktopSettings.SettingsPath,
                    cacheDir = _cache.RootDir,
                    cacheFiles = stats.fileCount,
                    cacheBytes = stats.totalBytes,
                    clientId = _settings.ClientId,
                    serverUrl = ServerDiscovery.DisplayUrl(_settings.ServerUrl),
                    lowSpecMode = _settings.LowSpecMode,
                    minimizeToTray = _settings.MinimizeToTray,
                    disableGpuAcceleration = _settings.DisableGpuAcceleration,
                    theme = _settings.Theme,
                    yandexEnabled = _settings.YandexEnabled,
                    yandexToken = _settings.GetEffectiveYandexToken(),
                    authStateJson = _settings.AuthStateJson ?? ""
                };
                await WriteJsonAsync(ns, 200, payload, ct).ConfigureAwait(false);
                return;
            }

            if (lower == "/desktop/settings")
            {
                if (req.Method == "POST" || req.Method == "PUT")
                {
                    string body = Encoding.UTF8.GetString(req.Body);
                    using JsonDocument doc = JsonDocument.Parse(string.IsNullOrWhiteSpace(body) ? "{}" : body);
                    JsonElement root = doc.RootElement;

                    if (root.TryGetProperty("lowSpecMode", out var elLow) && (elLow.ValueKind == JsonValueKind.True || elLow.ValueKind == JsonValueKind.False))
                        _settings.LowSpecMode = elLow.GetBoolean();
                    if (root.TryGetProperty("minimizeToTray", out var elTray) && (elTray.ValueKind == JsonValueKind.True || elTray.ValueKind == JsonValueKind.False))
                        _settings.MinimizeToTray = elTray.GetBoolean();
                    if (root.TryGetProperty("disableGpuAcceleration", out var elGpu) && (elGpu.ValueKind == JsonValueKind.True || elGpu.ValueKind == JsonValueKind.False))
                        _settings.DisableGpuAcceleration = elGpu.GetBoolean();
                    if (root.TryGetProperty("serverUrl", out var elSrv) && elSrv.ValueKind == JsonValueKind.String)
                        _settings.ServerUrl = ServerDiscovery.NormalizeBaseUrl(elSrv.GetString());
                    if (root.TryGetProperty("theme", out var elTheme) && elTheme.ValueKind == JsonValueKind.String)
                    {
                        string t = elTheme.GetString();
                        if (t == "light" || t == "dark") _settings.Theme = t;
                    }
                    if (root.TryGetProperty("yandexEnabled", out var elYdEn) && (elYdEn.ValueKind == JsonValueKind.True || elYdEn.ValueKind == JsonValueKind.False))
                        _settings.YandexEnabled = elYdEn.GetBoolean();
                    if (root.TryGetProperty("yandexToken", out var elYdTok) && elYdTok.ValueKind == JsonValueKind.String)
                    {
                        string tok = (elYdTok.GetString() ?? "").Trim();
                        bool isPlaceholder = string.IsNullOrEmpty(tok)
                            || tok.Equals("proxy", StringComparison.OrdinalIgnoreCase)
                            || tok.Equals("desktop", StringComparison.OrdinalIgnoreCase)
                            || string.Equals(tok, DesktopSettings.DefaultYandexToken, StringComparison.Ordinal);
                        _settings.YandexToken = isPlaceholder ? "" : tok;
                    }
                    if (root.TryGetProperty("authStateJson", out var elAuth) && elAuth.ValueKind == JsonValueKind.String)
                        _settings.AuthStateJson = elAuth.GetString() ?? "";
                    if (root.TryGetProperty("clientId", out var elCid) && elCid.ValueKind == JsonValueKind.String)
                    {
                        string cand = elCid.GetString();
                        if (!DesktopSettings.IsValidClientId(_settings.ClientId) && DesktopSettings.IsValidClientId(cand))
                            _settings.ClientId = cand.Trim();
                    }

                    _settings.Save();
                    _onSettingsChanged?.Invoke();
                    await WriteJsonAsync(ns, 200, new { ok = true }, ct).ConfigureAwait(false);
                    return;
                }

                await WriteJsonAsync(ns, 200, _settings, ct).ConfigureAwait(false);
                return;
            }

            if (lower == "/desktop/server/discover")
            {
                bool force = req.GetQuery("force") == "1";
                var found = await ServerDiscovery.FindWorkingServersAsync(_settings.ServerUrl, force, ct).ConfigureAwait(false);
                if (found.Count > 0)
                {
                    _settings.ServerUrl = found[0];
                    _settings.Save();
                    _onSettingsChanged?.Invoke();
                }
                var displayList = new List<string>();
                foreach (string u in found) displayList.Add(ServerDiscovery.DisplayUrl(u));
                await WriteJsonAsync(ns, 200, new
                {
                    ok = found.Count > 0,
                    found = displayList,
                    activeUrl = ServerDiscovery.DisplayUrl(_settings.ServerUrl)
                }, ct).ConfigureAwait(false);
                return;
            }

            if (lower == "/desktop/yd/download")
            {
                string remotePath = req.GetQuery("path");
                string token = ResolveBridgeYandexToken(req.GetQuery("token"));
                bool forceRefresh = req.GetQuery("refresh") == "1";

                try
                {
                    string text = await _yandex.DownloadTextCachedAsync(remotePath, token, forceRefresh, ct).ConfigureAwait(false);
                    await WriteTextAsync(ns, 200, "application/json; charset=utf-8", text, ct).ConfigureAwait(false);
                }
                catch (Exception ex)
                {
                    await WriteTextAsync(ns, 502, "text/plain; charset=utf-8", ex.Message, ct).ConfigureAwait(false);
                }
                return;
            }

            if (lower == "/desktop/yd/upload")
            {
                string remotePath = req.GetQuery("path");
                string token = ResolveBridgeYandexToken(req.GetQuery("token"));
                string body = Encoding.UTF8.GetString(req.Body);
                try
                {
                    await _yandex.UploadTextAsync(remotePath, body, token, ct).ConfigureAwait(false);
                    await WriteJsonAsync(ns, 200, new { ok = true }, ct).ConfigureAwait(false);
                }
                catch (Exception ex)
                {
                    await WriteTextAsync(ns, 502, "text/plain; charset=utf-8", ex.Message, ct).ConfigureAwait(false);
                }
                return;
            }

            if (lower == "/desktop/banner-media")
            {
                string name = req.GetQuery("name");
                string remotePath = req.GetQuery("path");
                string localUrl = req.GetQuery("url");
                string token = ResolveBridgeYandexToken(req.GetQuery("token"));

                try
                {
                    string cachedFile = await _yandex.EnsureBannerMediaCachedAsync(name, remotePath, localUrl, token, _settings.ServerUrl, ct).ConfigureAwait(false);
                    await ServeFileWithRangeAsync(req, ns, cachedFile, ct).ConfigureAwait(false);
                }
                catch (Exception ex)
                {
                    await WriteTextAsync(ns, 502, "text/plain; charset=utf-8", ex.Message, ct).ConfigureAwait(false);
                }
                return;
            }

            if (lower == "/desktop/kv")
            {
                string key = req.GetQuery("key");
                if (string.IsNullOrWhiteSpace(key))
                {
                    await WriteTextAsync(ns, 400, "text/plain; charset=utf-8", "Missing key", ct).ConfigureAwait(false);
                    return;
                }

                if (req.Method == "POST" || req.Method == "PUT")
                {
                    string body = Encoding.UTF8.GetString(req.Body);
                    _cache.SetKv(key, body);
                    await WriteJsonAsync(ns, 200, new { ok = true }, ct).ConfigureAwait(false);
                    return;
                }

                string val = _cache.GetKv(key);
                if (val == null)
                {
                    await WriteTextAsync(ns, 404, "application/json; charset=utf-8", "null", ct).ConfigureAwait(false);
                    return;
                }
                await WriteTextAsync(ns, 200, "application/json; charset=utf-8", val, ct).ConfigureAwait(false);
                return;
            }

            if (lower == "/desktop/cache/stats")
            {
                var stats = _cache.GetStats();
                await WriteJsonAsync(ns, 200, new { files = stats.fileCount, bytes = stats.totalBytes, dir = _cache.RootDir }, ct).ConfigureAwait(false);
                return;
            }

            if (lower == "/desktop/cache/clear")
            {
                _cache.ClearAll();
                await WriteJsonAsync(ns, 200, new { ok = true }, ct).ConfigureAwait(false);
                return;
            }

            if (lower == "/desktop/update/check")
            {
                try
                {
                    var upd = await DesktopUpdater.CheckLatestReleaseAsync(ct).ConfigureAwait(false);
                    await WriteJsonAsync(ns, 200, upd, ct).ConfigureAwait(false);
                }
                catch (Exception ex)
                {
                    await WriteJsonAsync(ns, 502, new { hasUpdate = false, error = ex.Message }, ct).ConfigureAwait(false);
                }
                return;
            }

            if (lower == "/desktop/update/install")
            {
                string body = Encoding.UTF8.GetString(req.Body);
                string dlUrl = "";
                try
                {
                    using JsonDocument doc = JsonDocument.Parse(string.IsNullOrWhiteSpace(body) ? "{}" : body);
                    if (doc.RootElement.TryGetProperty("downloadUrl", out var uEl)) dlUrl = uEl.GetString() ?? "";
                }
                catch { }

                if (string.IsNullOrWhiteSpace(dlUrl))
                {
                    await WriteJsonAsync(ns, 400, new { ok = false, error = "Нет ссылки на обновление" }, ct).ConfigureAwait(false);
                    return;
                }

                try
                {
                    bool started = await DesktopUpdater.DownloadAndApplyUpdateAsync(dlUrl, _onRequestExitForUpdate, ct).ConfigureAwait(false);
                    await WriteJsonAsync(ns, started ? 200 : 500, new { ok = started }, ct).ConfigureAwait(false);
                }
                catch (Exception ex)
                {
                    await WriteJsonAsync(ns, 502, new { ok = false, error = ex.Message }, ct).ConfigureAwait(false);
                }
                return;
            }

            await WriteTextAsync(ns, 404, "text/plain; charset=utf-8", "Not found", ct).ConfigureAwait(false);
        }

        private string ResolveBridgeYandexToken(string queryToken)
        {
            string s = (queryToken ?? "").Trim();
            if (string.IsNullOrEmpty(s) ||
                s.Equals("proxy", StringComparison.OrdinalIgnoreCase) ||
                s.Equals("desktop", StringComparison.OrdinalIgnoreCase))
            {
                return _settings.GetEffectiveYandexToken();
            }
            return s;
        }

        private async Task HandleLanApiProxyAsync(SimpleHttpRequest req, NetworkStream ns, CancellationToken ct)
        {
            string lanBase = ServerDiscovery.DisplayUrl(_settings.ServerUrl);
            if (string.IsNullOrWhiteSpace(lanBase))
            {
                await WriteTextAsync(ns, 503, "application/json; charset=utf-8", "{\"error\":\"no_lan_server\"}", ct).ConfigureAwait(false);
                return;
            }

            string targetUrl = lanBase + req.RawUrl;
            using var forward = new HttpRequestMessage(new HttpMethod(req.Method), targetUrl);
            if (req.Body != null && req.Body.Length > 0)
            {
                var content = new ByteArrayContent(req.Body);
                string ctype = req.GetHeader("Content-Type");
                if (!string.IsNullOrWhiteSpace(ctype))
                {
                    content.Headers.TryAddWithoutValidation("Content-Type", ctype);
                }
                forward.Content = content;
            }

            int timeoutMs = req.RawUrl.Contains("scan-directory", StringComparison.OrdinalIgnoreCase) ? 35000 : 3500;
            using var cts = CancellationTokenSource.CreateLinkedTokenSource(ct);
            cts.CancelAfter(timeoutMs);

            try
            {
                using HttpResponseMessage upstream = await _proxyClient.SendAsync(forward, HttpCompletionOption.ResponseHeadersRead, cts.Token).ConfigureAwait(false);
                string ctHeader = upstream.Content.Headers.ContentType != null
                    ? upstream.Content.Headers.ContentType.ToString()
                    : "application/json; charset=utf-8";
                byte[] respBytes = await upstream.Content.ReadAsByteArrayAsync(cts.Token).ConfigureAwait(false);
                await WriteBytesAsync(ns, (int)upstream.StatusCode, ctHeader, respBytes, "no-store", null, ct).ConfigureAwait(false);
            }
            catch
            {
                await WriteTextAsync(ns, 503, "application/json; charset=utf-8", "{\"error\":\"lan_unreachable\"}", ct).ConfigureAwait(false);
            }
        }

        private async Task HandleStaticAssetAsync(SimpleHttpRequest req, NetworkStream ns, CancellationToken ct)
        {
            string rel = (req.Path ?? "/").TrimStart('/');
            if (string.IsNullOrEmpty(rel) || rel.Equals("app", StringComparison.OrdinalIgnoreCase))
            {
                rel = "index.html";
            }
            if (rel.Contains("..") || rel.Contains('\\'))
            {
                await WriteTextAsync(ns, 403, "text/plain; charset=utf-8", "Forbidden", ct).ConfigureAwait(false);
                return;
            }

            if (!_assetResourceMap.TryGetValue(rel, out string resName))
            {
                await WriteTextAsync(ns, 404, "text/plain; charset=utf-8", "Not found: " + rel, ct).ConfigureAwait(false);
                return;
            }

            await using Stream stream = _assembly.GetManifestResourceStream(resName);
            if (stream == null)
            {
                await WriteTextAsync(ns, 404, "text/plain; charset=utf-8", "Resource missing", ct).ConfigureAwait(false);
                return;
            }

            using var ms = new MemoryStream();
            await stream.CopyToAsync(ms, ct).ConfigureAwait(false);
            byte[] data = ms.ToArray();
            await WriteBytesAsync(ns, 200, GuessMimeType(rel), req.Method == "HEAD" ? Array.Empty<byte>() : data, "no-cache", null, ct, data.Length).ConfigureAwait(false);
        }

        private static async Task ServeFileWithRangeAsync(SimpleHttpRequest req, NetworkStream ns, string filePath, CancellationToken ct)
        {
            FileInfo fi = new FileInfo(filePath);
            if (!fi.Exists || fi.Length <= 0)
            {
                await WriteTextAsync(ns, 404, "text/plain; charset=utf-8", "Media not found", ct).ConfigureAwait(false);
                return;
            }

            long fileLen = fi.Length;
            string mime = GuessMimeType(filePath);

            if (req.Method == "HEAD")
            {
                string headResp =
                    "HTTP/1.1 200 OK\r\n" +
                    $"Content-Type: {mime}\r\n" +
                    $"Content-Length: {fileLen}\r\n" +
                    "Accept-Ranges: bytes\r\n" +
                    "Cache-Control: public, max-age=3600\r\n" +
                    "Connection: close\r\n\r\n";
                byte[] hb = Encoding.ASCII.GetBytes(headResp);
                await ns.WriteAsync(hb, 0, hb.Length, ct).ConfigureAwait(false);
                return;
            }

            string rangeHeader = req.GetHeader("Range");
            long start = 0;
            long end = fileLen - 1;
            bool isPartial = false;

            if (!string.IsNullOrWhiteSpace(rangeHeader) && rangeHeader.StartsWith("bytes=", StringComparison.OrdinalIgnoreCase))
            {
                string spec = rangeHeader.Substring(6).Trim();
                int comma = spec.IndexOf(',');
                if (comma >= 0) spec = spec.Substring(0, comma).Trim();
                int dash = spec.IndexOf('-');
                if (dash >= 0)
                {
                    string sStart = spec.Substring(0, dash).Trim();
                    string sEnd = spec.Substring(dash + 1).Trim();
                    if (string.IsNullOrEmpty(sStart) && long.TryParse(sEnd, out long suffix))
                    {
                        start = Math.Max(0L, fileLen - suffix);
                    }
                    else
                    {
                        if (long.TryParse(sStart, out long parsedStart)) start = Math.Max(0L, parsedStart);
                        if (long.TryParse(sEnd, out long parsedEnd)) end = Math.Min(fileLen - 1, parsedEnd);
                    }
                    if (start >= fileLen)
                    {
                        string err416 =
                            "HTTP/1.1 416 Range Not Satisfiable\r\n" +
                            $"Content-Range: bytes */{fileLen}\r\n" +
                            "Content-Length: 0\r\n" +
                            "Connection: close\r\n\r\n";
                        byte[] eb = Encoding.ASCII.GetBytes(err416);
                        await ns.WriteAsync(eb, 0, eb.Length, ct).ConfigureAwait(false);
                        return;
                    }
                    if (end < start) end = fileLen - 1;
                    isPartial = true;
                }
            }

            long contentLen = end - start + 1;
            StringBuilder hdr = new StringBuilder();
            hdr.Append(isPartial ? "HTTP/1.1 206 Partial Content\r\n" : "HTTP/1.1 200 OK\r\n");
            hdr.Append($"Content-Type: {mime}\r\n");
            hdr.Append($"Content-Length: {contentLen}\r\n");
            hdr.Append("Accept-Ranges: bytes\r\n");
            hdr.Append("Cache-Control: public, max-age=3600\r\n");
            if (isPartial)
            {
                hdr.Append($"Content-Range: bytes {start}-{end}/{fileLen}\r\n");
            }
            hdr.Append("Connection: close\r\n\r\n");

            byte[] hdrBytes = Encoding.ASCII.GetBytes(hdr.ToString());
            await ns.WriteAsync(hdrBytes, 0, hdrBytes.Length, ct).ConfigureAwait(false);

            await using FileStream fs = new FileStream(filePath, FileMode.Open, FileAccess.Read, FileShare.ReadWrite, 32768, true);
            fs.Seek(start, SeekOrigin.Begin);
            byte[] buf = new byte[32768];
            long remaining = contentLen;
            while (remaining > 0)
            {
                int toRead = (int)Math.Min(buf.Length, remaining);
                int read = await fs.ReadAsync(buf, 0, toRead, ct).ConfigureAwait(false);
                if (read <= 0) break;
                await ns.WriteAsync(buf, 0, read, ct).ConfigureAwait(false);
                remaining -= read;
            }
        }

        private static Task WriteJsonAsync(NetworkStream ns, int statusCode, object obj, CancellationToken ct)
        {
            string json = JsonSerializer.Serialize(obj);
            return WriteTextAsync(ns, statusCode, "application/json; charset=utf-8", json, ct);
        }

        private static Task WriteTextAsync(NetworkStream ns, int statusCode, string contentType, string text, CancellationToken ct)
        {
            byte[] bytes = Encoding.UTF8.GetBytes(text ?? "");
            return WriteBytesAsync(ns, statusCode, contentType, bytes, "no-store", null, ct);
        }

        private static async Task WriteBytesAsync(
            NetworkStream ns,
            int statusCode,
            string contentType,
            byte[] bodyBytes,
            string cacheControl,
            Dictionary<string, string> extraHeaders,
            CancellationToken ct,
            long? explicitLength = null)
        {
            long len = explicitLength ?? (bodyBytes?.Length ?? 0);
            string reason = statusCode switch
            {
                200 => "OK",
                206 => "Partial Content",
                400 => "Bad Request",
                403 => "Forbidden",
                404 => "Not Found",
                502 => "Bad Gateway",
                503 => "Service Unavailable",
                _ => "Error"
            };
            StringBuilder sb = new StringBuilder();
            sb.Append($"HTTP/1.1 {statusCode} {reason}\r\n");
            sb.Append($"Content-Type: {contentType}\r\n");
            sb.Append($"Content-Length: {len}\r\n");
            sb.Append($"Cache-Control: {cacheControl}\r\n");
            if (extraHeaders != null)
            {
                foreach (var kv in extraHeaders)
                {
                    sb.Append($"{kv.Key}: {kv.Value}\r\n");
                }
            }
            sb.Append("Connection: close\r\n\r\n");

            byte[] hdr = Encoding.ASCII.GetBytes(sb.ToString());
            await ns.WriteAsync(hdr, 0, hdr.Length, ct).ConfigureAwait(false);
            if (bodyBytes != null && bodyBytes.Length > 0)
            {
                await ns.WriteAsync(bodyBytes, 0, bodyBytes.Length, ct).ConfigureAwait(false);
            }
        }

        private static string GuessMimeType(string path)
        {
            string ext = Path.GetExtension(path ?? "").ToLowerInvariant();
            return ext switch
            {
                ".html" or ".htm" => "text/html; charset=utf-8",
                ".css" => "text/css; charset=utf-8",
                ".js" => "application/javascript; charset=utf-8",
                ".json" => "application/json; charset=utf-8",
                ".svg" => "image/svg+xml",
                ".png" => "image/png",
                ".jpg" or ".jpeg" or ".jfif" => "image/jpeg",
                ".gif" => "image/gif",
                ".webp" => "image/webp",
                ".ico" => "image/x-icon",
                ".mp4" or ".m4v" => "video/mp4",
                ".webm" => "video/webm",
                ".mov" => "video/quicktime",
                ".ogv" or ".ogg" => "video/ogg",
                ".pdf" => "application/pdf",
                _ => "application/octet-stream"
            };
        }

        public void Dispose()
        {
            try { _cts?.Cancel(); } catch { }
            try { _listener?.Stop(); } catch { }
            try { _proxyClient?.Dispose(); } catch { }
        }
    }
}
