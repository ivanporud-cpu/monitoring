using System;
using System.Diagnostics;
using System.Threading;
using System.Windows.Forms;
using Microsoft.Web.WebView2.Core;

namespace MskMonitoringDesktop
{
    internal static class Program
    {
        private const string MutexName = "Local\\MSK_Monitoring_Desktop_SingleInstance_v1";
        private const string RestoreEventName = "Local\\MSK_Monitoring_Desktop_RestoreEvent_v1";
        private const string WebView2DownloadUrl = "https://go.microsoft.com/fwlink/p/?LinkId=2124703";

        [STAThread]
        private static void Main()
        {
            Application.SetHighDpiMode(HighDpiMode.PerMonitorV2);
            Application.EnableVisualStyles();
            Application.SetCompatibleTextRenderingDefault(false);

            using var singleMutex = new Mutex(true, MutexName, out bool isFirstInstance);
            using var restoreEvent = new EventWaitHandle(false, EventResetMode.AutoReset, RestoreEventName);

            if (!isFirstInstance)
            {
                try { restoreEvent.Set(); } catch { }
                return;
            }

            DesktopSettings settings = DesktopSettings.Load();
            var cache = new DiskCacheManager();
            var yandex = new YandexDiskService(cache);

            bool hasWebView2 = IsWebView2RuntimeInstalled();
            bool useBrowserFallback = false;

            if (!hasWebView2)
            {
                using var prompt = new FallbackPromptForm();
                prompt.ShowDialog();
                if (prompt.Choice == FallbackPromptForm.FallbackChoice.DownloadWebView2)
                {
                    try { Process.Start(new ProcessStartInfo(WebView2DownloadUrl) { UseShellExecute = true }); } catch { }
                    return;
                }
                if (prompt.Choice == FallbackPromptForm.FallbackChoice.OpenInBrowser)
                {
                    useBrowserFallback = true;
                }
                else
                {
                    return;
                }
            }

            MainForm activeForm = null;
            using var bridge = new LocalBridgeServer(
                settings,
                cache,
                yandex,
                useBrowserFallback,
                onSettingsChanged: () => { },
                onRequestExitForUpdate: () => activeForm?.PerformTrueExit()
            );

            try
            {
                bridge.Start();
            }
            catch (Exception ex)
            {
                MessageBox.Show(ex.Message, "МСК-Технологии — Ошибка запуска", MessageBoxButtons.OK, MessageBoxIcon.Error);
                return;
            }

            if (useBrowserFallback)
            {
                Application.Run(new FallbackTrayContext(settings, bridge, restoreEvent));
            }
            else
            {
                activeForm = new MainForm(settings, bridge, cache, restoreEvent);
                Application.Run(activeForm);
            }
        }

        private static bool IsWebView2RuntimeInstalled()
        {
            try
            {
                string ver = CoreWebView2Environment.GetAvailableBrowserVersionString();
                return !string.IsNullOrWhiteSpace(ver);
            }
            catch
            {
                return false;
            }
        }
    }
}
