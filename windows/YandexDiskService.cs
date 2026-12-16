using System;
using System.IO;
using System.IO.Compression;
using System.Net.Http;
using System.Net.Http.Headers;
using System.Text;
using System.Text.Json;
using System.Threading;
using System.Threading.Tasks;

namespace MskMonitoringDesktop
{
    public sealed class YandexDiskService
    {
        private const string ApiBase = "https://cloud-api.yandex.net/v1/disk/resources";
        private readonly HttpClient _http;
        private readonly DiskCacheManager _cache;

        public YandexDiskService(DiskCacheManager cache)
        {
            _cache = cache;
            var handler = new HttpClientHandler
            {
                AllowAutoRedirect = true,
                MaxAutomaticRedirections = 8
            };
            _http = new HttpClient(handler)
            {
                Timeout = TimeSpan.FromSeconds(45)
            };
            _http.DefaultRequestHeaders.UserAgent.ParseAdd("MskMonitoringDesktop/1.0");
        }

        private static string EncodeYandexPath(string remotePath)
        {
            return Uri.EscapeDataString(remotePath ?? "")
                .Replace("%3A", ":", StringComparison.OrdinalIgnoreCase)
                .Replace("%2F", "/", StringComparison.OrdinalIgnoreCase);
        }

        public async Task<string> DownloadTextCachedAsync(string remotePath, string token, bool forceRefresh, CancellationToken ct)
        {
            if (string.IsNullOrWhiteSpace(remotePath)) throw new ArgumentException("Пустой путь");
            bool isPack = remotePath.StartsWith("app:/packs/", StringComparison.OrdinalIgnoreCase);

            if (isPack && !forceRefresh)
            {
                string cachedPack = _cache.GetPackText(remotePath);
                if (!string.IsNullOrEmpty(cachedPack)) return cachedPack;
            }

            try
            {
                string fresh = await DownloadTextDirectAsync(remotePath, token, ct).ConfigureAwait(false);
                if (isPack) _cache.SavePackText(remotePath, fresh);
                else _cache.SaveYandexSnapshot(remotePath, fresh);
                return fresh;
            }
            catch
            {
                string fallback = isPack ? _cache.GetPackText(remotePath) : _cache.GetYandexSnapshot(remotePath);
                if (!string.IsNullOrEmpty(fallback)) return fallback;
                throw;
            }
        }

        public async Task<string> DownloadTextDirectAsync(string remotePath, string token, CancellationToken ct)
        {
            string href = await GetDownloadHrefAsync(remotePath, token, ct).ConfigureAwait(false);
            using HttpResponseMessage resp = await _http.GetAsync(href, ct).ConfigureAwait(false);
            resp.EnsureSuccessStatusCode();
            byte[] rawBytes = await resp.Content.ReadAsByteArrayAsync(ct).ConfigureAwait(false);

            if (rawBytes.Length >= 2 && rawBytes[0] == 0x1F && rawBytes[1] == 0x8B)
            {
                using var msIn = new MemoryStream(rawBytes);
                using var gz = new GZipStream(msIn, CompressionMode.Decompress);
                using var msOut = new MemoryStream();
                await gz.CopyToAsync(msOut, ct).ConfigureAwait(false);
                rawBytes = msOut.ToArray();
            }

            return Encoding.UTF8.GetString(rawBytes);
        }

        public async Task<string> GetDownloadHrefAsync(string remotePath, string token, CancellationToken ct)
        {
            if (string.IsNullOrWhiteSpace(token)) throw new InvalidOperationException("Токен Яндекс.Диска не настроен");
            string url = $"{ApiBase}/download?path={EncodeYandexPath(remotePath)}";
            using var req = new HttpRequestMessage(HttpMethod.Get, url);
            req.Headers.Authorization = new AuthenticationHeaderValue("OAuth", token.Trim());
            req.Headers.Accept.Add(new MediaTypeWithQualityHeaderValue("application/json"));

            using HttpResponseMessage metaResp = await _http.SendAsync(req, ct).ConfigureAwait(false);
            metaResp.EnsureSuccessStatusCode();
            string metaJson = await metaResp.Content.ReadAsStringAsync(ct).ConfigureAwait(false);
            using JsonDocument doc = JsonDocument.Parse(metaJson);
            if (!doc.RootElement.TryGetProperty("href", out JsonElement hrefEl))
                throw new IOException("Яндекс.Диск не вернул ссылку для скачивания");
            string href = hrefEl.GetString();
            if (string.IsNullOrWhiteSpace(href))
                throw new IOException("Пустая ссылка для скачивания");
            return href;
        }

        public async Task UploadTextAsync(string remotePath, string content, string token, CancellationToken ct)
        {
            if (string.IsNullOrWhiteSpace(token)) throw new InvalidOperationException("Токен Яндекс.Диска не настроен");

            int slashIdx = remotePath.LastIndexOf('/');
            if (slashIdx > 5)
            {
                string parentDir = remotePath.Substring(0, slashIdx);
                try
                {
                    using var mkReq = new HttpRequestMessage(HttpMethod.Put, $"{ApiBase}?path={EncodeYandexPath(parentDir)}");
                    mkReq.Headers.Authorization = new AuthenticationHeaderValue("OAuth", token.Trim());
                    mkReq.Headers.Accept.Add(new MediaTypeWithQualityHeaderValue("application/json"));
                    using var _ = await _http.SendAsync(mkReq, ct).ConfigureAwait(false);
                }
                catch { }
            }

            using var metaReq = new HttpRequestMessage(HttpMethod.Get, $"{ApiBase}/upload?path={EncodeYandexPath(remotePath)}&overwrite=true");
            metaReq.Headers.Authorization = new AuthenticationHeaderValue("OAuth", token.Trim());
            metaReq.Headers.Accept.Add(new MediaTypeWithQualityHeaderValue("application/json"));

            using HttpResponseMessage metaResp = await _http.SendAsync(metaReq, ct).ConfigureAwait(false);
            metaResp.EnsureSuccessStatusCode();
            string metaJson = await metaResp.Content.ReadAsStringAsync(ct).ConfigureAwait(false);
            using JsonDocument doc = JsonDocument.Parse(metaJson);
            string href = doc.RootElement.GetProperty("href").GetString();

            using var putReq = new HttpRequestMessage(HttpMethod.Put, href)
            {
                Content = new StringContent(content ?? "", new UTF8Encoding(false), "application/json")
            };
            using HttpResponseMessage putResp = await _http.SendAsync(putReq, ct).ConfigureAwait(false);
            putResp.EnsureSuccessStatusCode();
        }

        public async Task<string> EnsureBannerMediaCachedAsync(string name, string remotePath, string localUrl, string token, string lanServerUrl, CancellationToken ct)
        {
            string fileName = !string.IsNullOrWhiteSpace(name) ? name : (!string.IsNullOrWhiteSpace(remotePath) ? remotePath : localUrl);
            string targetFile = _cache.GetBannerMediaPath(fileName);
            if (File.Exists(targetFile) && new FileInfo(targetFile).Length > 0)
            {
                return targetFile;
            }

            string tmpFile = targetFile + "." + Guid.NewGuid().ToString("N").Substring(0, 6) + ".tmp";
            Exception lastErr = null;
            bool ok = false;

            if (!string.IsNullOrWhiteSpace(localUrl))
            {
                string resolved = localUrl.Trim();
                if (resolved.StartsWith("/") && !string.IsNullOrWhiteSpace(lanServerUrl))
                {
                    resolved = ServerDiscovery.DisplayUrl(lanServerUrl) + resolved;
                }
                if (resolved.StartsWith("http://", StringComparison.OrdinalIgnoreCase) ||
                    resolved.StartsWith("https://", StringComparison.OrdinalIgnoreCase))
                {
                    try
                    {
                        await DownloadToFileAsync(resolved, tmpFile, ct).ConfigureAwait(false);
                        ok = true;
                    }
                    catch (Exception ex) { lastErr = ex; }
                }
            }

            if (!ok && !string.IsNullOrWhiteSpace(remotePath))
            {
                try
                {
                    string href = await GetDownloadHrefAsync(remotePath.Trim(), token, ct).ConfigureAwait(false);
                    await DownloadToFileAsync(href, tmpFile, ct).ConfigureAwait(false);
                    ok = true;
                }
                catch (Exception ex) { lastErr = ex; }
            }

            if (!ok)
            {
                try { if (File.Exists(tmpFile)) File.Delete(tmpFile); } catch { }
                throw new IOException("Не удалось загрузить медиа: " + (lastErr?.Message ?? fileName));
            }

            File.Move(tmpFile, targetFile, true);
            return targetFile;
        }

        private async Task DownloadToFileAsync(string url, string destPath, CancellationToken ct)
        {
            using HttpResponseMessage resp = await _http.GetAsync(url, HttpCompletionOption.ResponseHeadersRead, ct).ConfigureAwait(false);
            resp.EnsureSuccessStatusCode();
            await using Stream src = await resp.Content.ReadAsStreamAsync(ct).ConfigureAwait(false);
            await using FileStream dst = new FileStream(destPath, FileMode.Create, FileAccess.Write, FileShare.None, 32768, true);
            await src.CopyToAsync(dst, ct).ConfigureAwait(false);
        }
    }
}
