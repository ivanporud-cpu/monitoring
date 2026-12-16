using System;
using System.Collections.Concurrent;
using System.Collections.Generic;
using System.Linq;
using System.Net.Http;
using System.Net.NetworkInformation;
using System.Net.Sockets;
using System.Text.Json;
using System.Threading;
using System.Threading.Tasks;

namespace MskMonitoringDesktop
{
    public static class ServerDiscovery
    {
        public const int ScanPort = 5000;
        public const int SocketTimeoutMs = 260;
        public const int VerifyTimeoutMs = 1100;
        public const string FallbackSubnet = "192.168.57.";
        public const string DefaultServerUrl = "http://192.168.57.107:5000/";

        private static readonly HttpClient VerifyClient = new HttpClient
        {
            Timeout = TimeSpan.FromMilliseconds(VerifyTimeoutMs)
        };

        public static string NormalizeBaseUrl(string raw)
        {
            if (string.IsNullOrWhiteSpace(raw)) return "";
            string u = raw.Trim();
            if (!u.StartsWith("http://", StringComparison.OrdinalIgnoreCase) &&
                !u.StartsWith("https://", StringComparison.OrdinalIgnoreCase))
            {
                u = "http://" + u;
            }
            if (!u.EndsWith("/")) u += "/";
            return u;
        }

        public static string DisplayUrl(string raw)
        {
            string u = NormalizeBaseUrl(raw);
            return u.EndsWith("/") ? u.Substring(0, u.Length - 1) : u;
        }

        public static List<string> GetLocalSubnetPrefixes()
        {
            var result = new List<string>();
            try
            {
                foreach (NetworkInterface ni in NetworkInterface.GetAllNetworkInterfaces())
                {
                    if (ni.OperationalStatus != OperationalStatus.Up) continue;
                    if (ni.NetworkInterfaceType == NetworkInterfaceType.Loopback ||
                        ni.NetworkInterfaceType == NetworkInterfaceType.Tunnel) continue;
                    string name = (ni.Name + " " + ni.Description).ToLowerInvariant();
                    if (name.Contains("virtual") || name.Contains("vmware") || name.Contains("vbox") || name.Contains("vethernet"))
                        continue;

                    IPInterfaceProperties props = ni.GetIPProperties();
                    foreach (UnicastIPAddressInformation ua in props.UnicastAddresses)
                    {
                        if (ua.Address.AddressFamily != AddressFamily.InterNetwork) continue;
                        byte[] b = ua.Address.GetAddressBytes();
                        bool isPrivate = b[0] == 10 || (b[0] == 192 && b[1] == 168) || (b[0] == 172 && b[1] >= 16 && b[1] <= 31);
                        if (!isPrivate) continue;
                        string prefix = $"{b[0]}.{b[1]}.{b[2]}.";
                        if (!result.Contains(prefix)) result.Add(prefix);
                    }
                }
            }
            catch { }
            if (!result.Contains(FallbackSubnet)) result.Add(FallbackSubnet);
            return result;
        }

        public static async Task<bool> IsMonitoringServerAsync(string baseUrl, CancellationToken ct = default)
        {
            try
            {
                string norm = NormalizeBaseUrl(baseUrl);
                if (string.IsNullOrEmpty(norm)) return false;
                using var cts = CancellationTokenSource.CreateLinkedTokenSource(ct);
                cts.CancelAfter(VerifyTimeoutMs);
                using HttpResponseMessage resp = await VerifyClient.GetAsync(norm + "api/files", cts.Token).ConfigureAwait(false);
                if (!resp.IsSuccessStatusCode) return false;
                string body = await resp.Content.ReadAsStringAsync(cts.Token).ConfigureAwait(false);
                using JsonDocument doc = JsonDocument.Parse(body);
                return doc.RootElement.ValueKind == JsonValueKind.Object &&
                       (doc.RootElement.TryGetProperty("items", out _) || doc.RootElement.TryGetProperty("current_path", out _));
            }
            catch
            {
                return false;
            }
        }

        public static async Task<List<string>> FindWorkingServersAsync(string savedUrl, bool forceFullScan, CancellationToken ct = default)
        {
            string normSaved = NormalizeBaseUrl(savedUrl);
            if (!forceFullScan && !string.IsNullOrEmpty(normSaved))
            {
                if (await IsMonitoringServerAsync(normSaved, ct).ConfigureAwait(false))
                {
                    return new List<string> { normSaved };
                }
            }

            string normDefault = NormalizeBaseUrl(DefaultServerUrl);
            if (!forceFullScan && !string.Equals(normDefault, normSaved, StringComparison.OrdinalIgnoreCase))
            {
                if (await IsMonitoringServerAsync(normDefault, ct).ConfigureAwait(false))
                {
                    return new List<string> { normDefault };
                }
            }

            string localLoop = $"http://127.0.0.1:{ScanPort}/";
            if (await IsMonitoringServerAsync(localLoop, ct).ConfigureAwait(false))
            {
                return new List<string> { localLoop };
            }

            foreach (string prefix in GetLocalSubnetPrefixes())
            {
                var found = await ScanAndVerifySubnetAsync(prefix, ct).ConfigureAwait(false);
                if (found.Count > 0) return found;
            }

            return new List<string>();
        }

        public static async Task<List<string>> ScanAndVerifySubnetAsync(string prefix, CancellationToken ct = default)
        {
            var openUrls = new ConcurrentBag<string>();
            using var sem = new SemaphoreSlim(64, 64);
            var tasks = new List<Task>(254);

            for (int i = 1; i <= 254; i++)
            {
                string ip = prefix + i;
                tasks.Add(Task.Run(async () =>
                {
                    await sem.WaitAsync(ct).ConfigureAwait(false);
                    try
                    {
                        using var tcp = new TcpClient();
                        using var cts = CancellationTokenSource.CreateLinkedTokenSource(ct);
                        cts.CancelAfter(SocketTimeoutMs);
                        await tcp.ConnectAsync(ip, ScanPort, cts.Token).ConfigureAwait(false);
                        openUrls.Add($"http://{ip}:{ScanPort}/");
                    }
                    catch { }
                    finally
                    {
                        sem.Release();
                    }
                }, ct));
            }

            try { await Task.WhenAll(tasks).ConfigureAwait(false); } catch { }

            var candidates = openUrls.OrderBy(x => x, StringComparer.Ordinal).ToList();
            var verified = new List<string>();
            foreach (string cand in candidates)
            {
                if (await IsMonitoringServerAsync(cand, ct).ConfigureAwait(false))
                {
                    verified.Add(cand);
                }
            }
            return verified;
        }
    }
}
