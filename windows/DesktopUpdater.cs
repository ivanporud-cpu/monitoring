using System;
using System.Diagnostics;
using System.IO;
using System.Net.Http;
using System.Net.Http.Headers;
using System.Reflection;
using System.Text;
using System.Text.Json;
using System.Text.RegularExpressions;
using System.Threading;
using System.Threading.Tasks;

namespace MskMonitoringDesktop
{
    public sealed class DesktopUpdateInfo
    {
        public bool HasUpdate { get; set; }
        public string CurrentVersion { get; set; }
        public string LatestTag { get; set; }
        public int CurrentBuild { get; set; }
        public int LatestBuild { get; set; }
        public string DownloadUrl { get; set; }
        public string Changelog { get; set; }
    }

    public static class DesktopUpdater
    {
        public const string ReleasesLatestApi = "https://api.github.com/repos/ivanporud-cpu/monitoring/releases/latest";
        public const string ReleasesPageUrl = "https://github.com/ivanporud-cpu/monitoring/releases/latest";

        private static readonly HttpClient Http = CreateClient();

        private static HttpClient CreateClient()
        {
            var c = new HttpClient { Timeout = TimeSpan.FromSeconds(15) };
            c.DefaultRequestHeaders.UserAgent.ParseAdd("MskMonitoringDesktop/1.0");
            c.DefaultRequestHeaders.Accept.Add(new MediaTypeWithQualityHeaderValue("application/vnd.github+json"));
            return c;
        }

        public static int GetCurrentBuildNumber()
        {
            Version v = Assembly.GetExecutingAssembly().GetName().Version;
            if (v == null) return 0;
            return v.Minor;
        }

        public static string GetFormattedVersion()
        {
            int b = GetCurrentBuildNumber();
            return b > 0 ? $"Windows v1.{b} (WebView2)" : "Windows (локальная сборка)";
        }

        private static int ParseBuildFromTag(string tag)
        {
            if (string.IsNullOrWhiteSpace(tag)) return 0;
            int dot = tag.LastIndexOf('.');
            string part = dot >= 0 ? tag.Substring(dot + 1) : tag;
            string digits = Regex.Replace(part, "[^0-9]", "");
            return int.TryParse(digits, out int n) ? n : 0;
        }

        public static async Task<DesktopUpdateInfo> CheckLatestReleaseAsync(CancellationToken ct = default)
        {
            int curBuild = GetCurrentBuildNumber();
            var info = new DesktopUpdateInfo
            {
                CurrentBuild = curBuild,
                CurrentVersion = GetFormattedVersion(),
                LatestTag = "",
                DownloadUrl = ReleasesPageUrl,
                Changelog = ""
            };

            using HttpResponseMessage resp = await Http.GetAsync(ReleasesLatestApi, ct).ConfigureAwait(false);
            if (!resp.IsSuccessStatusCode) return info;

            string raw = await resp.Content.ReadAsStringAsync(ct).ConfigureAwait(false);
            using JsonDocument doc = JsonDocument.Parse(raw);
            JsonElement root = doc.RootElement;

            string tag = root.TryGetProperty("tag_name", out var tagEl) ? (tagEl.GetString() ?? "") : "";
            int remoteBuild = ParseBuildFromTag(tag);
            string body = root.TryGetProperty("body", out var bodyEl) ? (bodyEl.GetString() ?? "").Trim() : "";
            if (body.Length > 1200) body = body.Substring(0, 1200) + "...";

            string exeUrl = "";
            if (root.TryGetProperty("assets", out var assetsEl) && assetsEl.ValueKind == JsonValueKind.Array)
            {
                foreach (JsonElement asset in assetsEl.EnumerateArray())
                {
                    string name = asset.TryGetProperty("name", out var nEl) ? (nEl.GetString() ?? "") : "";
                    string dl = asset.TryGetProperty("browser_download_url", out var uEl) ? (uEl.GetString() ?? "") : "";
                    if (name.EndsWith(".exe", StringComparison.OrdinalIgnoreCase) && !string.IsNullOrWhiteSpace(dl))
                    {
                        exeUrl = dl;
                        break;
                    }
                }
            }

            info.LatestTag = tag;
            info.LatestBuild = remoteBuild;
            info.Changelog = string.IsNullOrEmpty(body) ? "• Улучшена стабильность и исправлены ошибки" : body;
            info.DownloadUrl = !string.IsNullOrEmpty(exeUrl) ? exeUrl : ReleasesPageUrl;
            info.HasUpdate = remoteBuild > curBuild && !string.IsNullOrEmpty(exeUrl);
            return info;
        }

        public static async Task<bool> DownloadAndApplyUpdateAsync(string downloadUrl, Action onBeforeExit, CancellationToken ct = default)
        {
            if (string.IsNullOrWhiteSpace(downloadUrl)) return false;
            string currentExe = Environment.ProcessPath;
            if (string.IsNullOrWhiteSpace(currentExe) || !File.Exists(currentExe)) return false;

            Directory.CreateDirectory(DesktopSettings.UpdatesDir);
            string newExePath = Path.Combine(DesktopSettings.UpdatesDir, "update_new.exe");
            string batPath = Path.Combine(DesktopSettings.UpdatesDir, "apply_update.cmd");

            using var dlClient = new HttpClient { Timeout = TimeSpan.FromMinutes(3) };
            dlClient.DefaultRequestHeaders.UserAgent.ParseAdd("MskMonitoringDesktop/1.0");
            using HttpResponseMessage resp = await dlClient.GetAsync(downloadUrl, HttpCompletionOption.ResponseHeadersRead, ct).ConfigureAwait(false);
            resp.EnsureSuccessStatusCode();
            await using (Stream src = await resp.Content.ReadAsStreamAsync(ct).ConfigureAwait(false))
            await using (FileStream dst = new FileStream(newExePath, FileMode.Create, FileAccess.Write, FileShare.None, 32768, true))
            {
                await src.CopyToAsync(dst, ct).ConfigureAwait(false);
            }

            if (new FileInfo(newExePath).Length < 200_000) return false;

            int pid = Environment.ProcessId;
            string script =
                "@echo off\r\n" +
                "chcp 65001 >nul\r\n" +
                ":waitloop\r\n" +
                $"tasklist /FI \"PID eq {pid}\" 2>nul | find \"{pid}\" >nul\r\n" +
                "if not errorlevel 1 (\r\n" +
                "  timeout /t 1 /nobreak >nul\r\n" +
                "  goto waitloop\r\n" +
                ")\r\n" +
                $"copy /y \"{newExePath}\" \"{currentExe}\" >nul\r\n" +
                $"start \"\" \"{currentExe}\"\r\n" +
                $"del /q \"{newExePath}\" >nul 2>&1\r\n" +
                "del /q \"%~f0\" >nul 2>&1\r\n";

            File.WriteAllText(batPath, script, new UTF8Encoding(false));
            onBeforeExit?.Invoke();
            Process.Start(new ProcessStartInfo
            {
                FileName = "cmd.exe",
                Arguments = $"/c \"{batPath}\"",
                WindowStyle = ProcessWindowStyle.Hidden,
                CreateNoWindow = true,
                UseShellExecute = false
            });
            return true;
        }
    }
}
