using System;
using System.Collections.Concurrent;
using System.IO;
using System.Linq;
using System.Security.Cryptography;
using System.Text;

namespace MskMonitoringDesktop
{
    public sealed class DiskCacheManager
    {
        private readonly string _rootDir;
        private readonly string _packsDir;
        private readonly string _yandexDir;
        private readonly string _kvDir;
        private readonly string _mediaDir;

        private readonly ConcurrentDictionary<string, CacheEntry> _memCache = new ConcurrentDictionary<string, CacheEntry>(StringComparer.OrdinalIgnoreCase);
        private const int MaxMemEntries = 64;

        private sealed class CacheEntry
        {
            public string Value;
            public long LastAccessTicks;
        }

        public DiskCacheManager()
        {
            _rootDir = DesktopSettings.CacheRootDir;
            _packsDir = Path.Combine(_rootDir, "packs");
            _yandexDir = Path.Combine(_rootDir, "yandex");
            _kvDir = Path.Combine(_rootDir, "kv");
            _mediaDir = Path.Combine(_rootDir, "banner_media");
            EnsureDirectories();
        }

        public string RootDir => _rootDir;
        public string MediaDir => _mediaDir;

        private void EnsureDirectories()
        {
            Directory.CreateDirectory(_rootDir);
            Directory.CreateDirectory(_packsDir);
            Directory.CreateDirectory(_yandexDir);
            Directory.CreateDirectory(_kvDir);
            Directory.CreateDirectory(_mediaDir);
        }

        private static string HashKey(string rawKey)
        {
            byte[] hash = SHA256.HashData(Encoding.UTF8.GetBytes(rawKey ?? ""));
            StringBuilder sb = new StringBuilder(32);
            for (int i = 0; i < 16; i++) sb.Append(hash[i].ToString("x2"));
            return sb.ToString();
        }

        public static string SanitizeFileName(string rawName)
        {
            string n = (rawName ?? "").Trim();
            int slash = Math.Max(n.LastIndexOf('/'), n.LastIndexOf('\\'));
            if (slash >= 0) n = n.Substring(slash + 1);
            int q = n.IndexOf('?');
            if (q >= 0) n = n.Substring(0, q);
            StringBuilder sb = new StringBuilder(n.Length);
            foreach (char ch in n)
            {
                if (char.IsLetterOrDigit(ch) || ch == '.' || ch == '_' || ch == '-') sb.Append(ch);
                else sb.Append('_');
            }
            string clean = sb.ToString().TrimStart('.', '_');
            if (string.IsNullOrEmpty(clean)) clean = "media_" + DateTimeOffset.UtcNow.ToUnixTimeMilliseconds();
            if (clean.Length > 100)
            {
                string ext = Path.GetExtension(clean);
                if (ext.Length > 8) ext = "";
                clean = clean.Substring(0, 90) + ext;
            }
            return clean;
        }

        private void PutMemory(string key, string value)
        {
            if (string.IsNullOrEmpty(key) || value == null) return;
            _memCache[key] = new CacheEntry { Value = value, LastAccessTicks = DateTime.UtcNow.Ticks };
            if (_memCache.Count > MaxMemEntries)
            {
                try
                {
                    var oldest = _memCache.OrderBy(kv => kv.Value.LastAccessTicks).Take(_memCache.Count - MaxMemEntries + 8).Select(kv => kv.Key).ToList();
                    foreach (string k in oldest) _memCache.TryRemove(k, out _);
                }
                catch { }
            }
        }

        private string GetMemory(string key)
        {
            if (string.IsNullOrEmpty(key)) return null;
            if (_memCache.TryGetValue(key, out var entry))
            {
                entry.LastAccessTicks = DateTime.UtcNow.Ticks;
                return entry.Value;
            }
            return null;
        }

        public string GetPackText(string remotePath)
        {
            string memKey = "pack:" + remotePath;
            string mem = GetMemory(memKey);
            if (mem != null) return mem;

            string filePath = Path.Combine(_packsDir, HashKey(remotePath) + ".json");
            if (!File.Exists(filePath)) return null;
            try
            {
                string text = File.ReadAllText(filePath, Encoding.UTF8);
                if (!string.IsNullOrEmpty(text))
                {
                    PutMemory(memKey, text);
                    return text;
                }
            }
            catch { }
            return null;
        }

        public void SavePackText(string remotePath, string text)
        {
            if (string.IsNullOrEmpty(remotePath) || string.IsNullOrEmpty(text)) return;
            PutMemory("pack:" + remotePath, text);
            try
            {
                EnsureDirectories();
                string filePath = Path.Combine(_packsDir, HashKey(remotePath) + ".json");
                string tmp = filePath + ".tmp";
                File.WriteAllText(tmp, text, new UTF8Encoding(false));
                File.Move(tmp, filePath, true);
            }
            catch { }
        }

        public string GetYandexSnapshot(string remotePath)
        {
            string memKey = "yd:" + remotePath;
            string mem = GetMemory(memKey);
            if (mem != null) return mem;

            string filePath = Path.Combine(_yandexDir, HashKey(remotePath) + ".json");
            if (!File.Exists(filePath)) return null;
            try
            {
                string text = File.ReadAllText(filePath, Encoding.UTF8);
                if (!string.IsNullOrEmpty(text))
                {
                    PutMemory(memKey, text);
                    return text;
                }
            }
            catch { }
            return null;
        }

        public void SaveYandexSnapshot(string remotePath, string text)
        {
            if (string.IsNullOrEmpty(remotePath) || string.IsNullOrEmpty(text)) return;
            PutMemory("yd:" + remotePath, text);
            try
            {
                EnsureDirectories();
                string filePath = Path.Combine(_yandexDir, HashKey(remotePath) + ".json");
                string tmp = filePath + ".tmp";
                File.WriteAllText(tmp, text, new UTF8Encoding(false));
                File.Move(tmp, filePath, true);
            }
            catch { }
        }

        public string GetKv(string key)
        {
            if (string.IsNullOrWhiteSpace(key)) return null;
            string memKey = "kv:" + key;
            string mem = GetMemory(memKey);
            if (mem != null) return mem;

            string filePath = Path.Combine(_kvDir, HashKey(key) + ".json");
            if (!File.Exists(filePath)) return null;
            try
            {
                string text = File.ReadAllText(filePath, Encoding.UTF8);
                if (!string.IsNullOrEmpty(text))
                {
                    PutMemory(memKey, text);
                    return text;
                }
            }
            catch { }
            return null;
        }

        public void SetKv(string key, string jsonText)
        {
            if (string.IsNullOrWhiteSpace(key) || jsonText == null) return;
            PutMemory("kv:" + key, jsonText);
            try
            {
                EnsureDirectories();
                string filePath = Path.Combine(_kvDir, HashKey(key) + ".json");
                string tmp = filePath + ".tmp";
                File.WriteAllText(tmp, jsonText, new UTF8Encoding(false));
                File.Move(tmp, filePath, true);
            }
            catch { }
        }

        public string GetBannerMediaPath(string rawName)
        {
            EnsureDirectories();
            return Path.Combine(_mediaDir, SanitizeFileName(rawName));
        }

        public (int fileCount, long totalBytes) GetStats()
        {
            int count = 0;
            long bytes = 0;
            try
            {
                if (!Directory.Exists(_rootDir)) return (0, 0);
                foreach (string f in Directory.EnumerateFiles(_rootDir, "*", SearchOption.AllDirectories))
                {
                    try
                    {
                        FileInfo fi = new FileInfo(f);
                        count++;
                        bytes += fi.Length;
                    }
                    catch { }
                }
            }
            catch { }
            return (count, bytes);
        }

        public void ClearAll()
        {
            _memCache.Clear();
            foreach (string dir in new[] { _packsDir, _yandexDir, _kvDir, _mediaDir })
            {
                try
                {
                    if (!Directory.Exists(dir)) continue;
                    foreach (string f in Directory.EnumerateFiles(dir, "*", SearchOption.AllDirectories))
                    {
                        try { File.Delete(f); } catch { }
                    }
                }
                catch { }
            }
            EnsureDirectories();
        }
    }
}
