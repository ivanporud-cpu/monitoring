using System;
using System.IO;
using System.Security.Cryptography;
using System.Text;
using System.Text.Json;
using System.Text.Json.Serialization;

namespace MskMonitoringDesktop
{
    public sealed class DesktopSettings
    {
        private static readonly object FileLock = new object();
        private static readonly JsonSerializerOptions JsonOpts = new JsonSerializerOptions
        {
            WriteIndented = true,
            PropertyNameCaseInsensitive = true
        };

        public const string DefaultYandexToken = "y0__wgBENuj48EGGKDzUCCm37zvGTDzmKv3CCTYq0IcMxZ4g_rmD135_SjlzCdA";
        public const string DefaultServerUrl = "http://192.168.57.107:5000/";

        public static string AppDataDir
        {
            get
            {
                string localAppData = Environment.GetFolderPath(Environment.SpecialFolder.LocalApplicationData);
                if (string.IsNullOrWhiteSpace(localAppData))
                {
                    localAppData = AppContext.BaseDirectory;
                }
                string dir = Path.Combine(localAppData, "MSK-Monitoring");
                Directory.CreateDirectory(dir);
                return dir;
            }
        }

        public static string SettingsPath => Path.Combine(AppDataDir, "settings.json");
        public static string WebView2ProfileDir => Path.Combine(AppDataDir, "WebView2Profile");
        public static string CacheRootDir => Path.Combine(AppDataDir, "cache");
        public static string UpdatesDir => Path.Combine(AppDataDir, "updates");

        [JsonPropertyName("windowX")]
        public int? WindowX { get; set; }

        [JsonPropertyName("windowY")]
        public int? WindowY { get; set; }

        [JsonPropertyName("windowWidth")]
        public int WindowWidth { get; set; } = 1240;

        [JsonPropertyName("windowHeight")]
        public int WindowHeight { get; set; } = 820;

        [JsonPropertyName("windowMaximized")]
        public bool WindowMaximized { get; set; } = false;

        [JsonPropertyName("minimizeToTray")]
        public bool MinimizeToTray { get; set; } = true;

        [JsonPropertyName("lowSpecMode")]
        public bool LowSpecMode { get; set; } = false;

        [JsonPropertyName("disableGpuAcceleration")]
        public bool DisableGpuAcceleration { get; set; } = false;

        [JsonPropertyName("serverUrl")]
        public string ServerUrl { get; set; } = DefaultServerUrl;

        [JsonPropertyName("theme")]
        public string Theme { get; set; } = "light";

        [JsonPropertyName("yandexEnabled")]
        public bool YandexEnabled { get; set; } = true;

        [JsonPropertyName("yandexToken")]
        public string YandexToken { get; set; } = DefaultYandexToken;

        [JsonPropertyName("clientId")]
        public string ClientId { get; set; } = "";

        [JsonPropertyName("authStateJson")]
        public string AuthStateJson { get; set; } = "";

        [JsonPropertyName("trayHintShown")]
        public bool TrayHintShown { get; set; } = false;

        public string GetEffectiveYandexToken()
        {
            return string.IsNullOrWhiteSpace(YandexToken) ? DefaultYandexToken : YandexToken.Trim();
        }

        public static DesktopSettings Load()
        {
            lock (FileLock)
            {
                DesktopSettings settings = TryReadFile(SettingsPath) ?? TryReadFile(SettingsPath + ".bak") ?? new DesktopSettings();
                bool dirty = false;

                if (settings.WindowWidth < 640) { settings.WindowWidth = 1240; dirty = true; }
                if (settings.WindowHeight < 480) { settings.WindowHeight = 820; dirty = true; }
                if (string.IsNullOrWhiteSpace(settings.Theme) || (settings.Theme != "dark" && settings.Theme != "light"))
                {
                    settings.Theme = "light";
                    dirty = true;
                }
                if (string.IsNullOrWhiteSpace(settings.ServerUrl))
                {
                    settings.ServerUrl = DefaultServerUrl;
                    dirty = true;
                }
                if (string.IsNullOrWhiteSpace(settings.YandexToken))
                {
                    settings.YandexToken = DefaultYandexToken;
                    dirty = true;
                }
                if (!IsValidClientId(settings.ClientId))
                {
                    settings.ClientId = GenerateStableMachineClientId();
                    dirty = true;
                }

                if (dirty || !File.Exists(SettingsPath))
                {
                    settings.Save();
                }
                return settings;
            }
        }

        public void Save()
        {
            lock (FileLock)
            {
                try
                {
                    Directory.CreateDirectory(AppDataDir);
                    string json = JsonSerializer.Serialize(this, JsonOpts);
                    string tmp = SettingsPath + ".tmp";
                    string bak = SettingsPath + ".bak";

                    File.WriteAllText(tmp, json, new UTF8Encoding(false));
                    if (File.Exists(SettingsPath))
                    {
                        try { File.Copy(SettingsPath, bak, true); } catch { }
                    }
                    File.Move(tmp, SettingsPath, true);
                }
                catch
                {
                }
            }
        }

        private static DesktopSettings TryReadFile(string path)
        {
            try
            {
                if (!File.Exists(path)) return null;
                string raw = File.ReadAllText(path, Encoding.UTF8);
                if (string.IsNullOrWhiteSpace(raw)) return null;
                return JsonSerializer.Deserialize<DesktopSettings>(raw, JsonOpts);
            }
            catch
            {
                return null;
            }
        }

        public static bool IsValidClientId(string id)
        {
            if (string.IsNullOrWhiteSpace(id)) return false;
            string s = id.Trim();
            if (s.Length < 8 || s.Length > 64) return false;
            foreach (char ch in s)
            {
                if (!char.IsLetterOrDigit(ch) && ch != '_' && ch != '-') return false;
            }
            return true;
        }

        private static string GenerateStableMachineClientId()
        {
            try
            {
                string seed = "msk_win_v1:" + Environment.MachineName + ":" + Environment.UserName + ":" + Environment.OSVersion.VersionString;
                byte[] hash = SHA256.HashData(Encoding.UTF8.GetBytes(seed));
                StringBuilder sb = new StringBuilder("win_", 24);
                for (int i = 0; i < 10 && i < hash.Length; i++)
                {
                    sb.Append(hash[i].ToString("x2"));
                }
                return sb.ToString();
            }
            catch
            {
                return "win_" + Guid.NewGuid().ToString("N").Substring(0, 20);
            }
        }
    }
}
