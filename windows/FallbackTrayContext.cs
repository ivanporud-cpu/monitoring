using System;
using System.Diagnostics;
using System.Drawing;
using System.Threading;
using System.Threading.Tasks;
using System.Windows.Forms;

namespace MskMonitoringDesktop
{
    public sealed class FallbackPromptForm : Form
    {
        public enum FallbackChoice { Exit, OpenInBrowser, DownloadWebView2 }
        public FallbackChoice Choice { get; private set; } = FallbackChoice.Exit;

        public FallbackPromptForm()
        {
            Text = "МСК-Технологии — Требуется WebView2";
            FormBorderStyle = FormBorderStyle.FixedDialog;
            MaximizeBox = false;
            MinimizeBox = false;
            StartPosition = FormStartPosition.CenterScreen;
            ClientSize = new Size(470, 225);
            BackColor = Color.FromArgb(242, 242, 242);
            Icon = MainForm.LoadEmbeddedIcon();

            var lbl = new Label
            {
                Left = 20,
                Top = 18,
                Width = 430,
                Height = 96,
                Font = new Font("Segoe UI", 9.5f),
                Text = "На этом компьютере не найден компонент Microsoft Edge WebView2 Runtime.\n\n" +
                       "Вы можете открыть запасной вариант прямо в браузере (приложение останется в трее и обеспечит работу локального сервера и кэша) или установить WebView2 Runtime."
            };

            var btnBrowser = new Button
            {
                Text = "Открыть запасной вариант (в браузере)",
                Left = 20,
                Top = 122,
                Width = 430,
                Height = 36,
                BackColor = Color.FromArgb(224, 122, 34),
                ForeColor = Color.White,
                FlatStyle = FlatStyle.Flat,
                Font = new Font("Segoe UI", 9.5f, FontStyle.Bold)
            };
            btnBrowser.FlatAppearance.BorderSize = 0;
            btnBrowser.Click += (_, __) => { Choice = FallbackChoice.OpenInBrowser; DialogResult = DialogResult.OK; Close(); };

            var btnDownload = new Button
            {
                Text = "Скачать WebView2 Runtime",
                Left = 20,
                Top = 168,
                Width = 265,
                Height = 34,
                Font = new Font("Segoe UI", 9f)
            };
            btnDownload.Click += (_, __) => { Choice = FallbackChoice.DownloadWebView2; DialogResult = DialogResult.OK; Close(); };

            var btnExit = new Button
            {
                Text = "Выход",
                Left = 295,
                Top = 168,
                Width = 155,
                Height = 34,
                Font = new Font("Segoe UI", 9f)
            };
            btnExit.Click += (_, __) => { Choice = FallbackChoice.Exit; DialogResult = DialogResult.Cancel; Close(); };

            Controls.Add(lbl);
            Controls.Add(btnBrowser);
            Controls.Add(btnDownload);
            Controls.Add(btnExit);
            AcceptButton = btnBrowser;
            CancelButton = btnExit;
        }
    }

    public sealed class FallbackTrayContext : ApplicationContext
    {
        private readonly LocalBridgeServer _bridge;
        private readonly DesktopSettings _settings;
        private readonly NotifyIcon _trayIcon;
        private readonly CancellationTokenSource _signalCts;

        public FallbackTrayContext(DesktopSettings settings, LocalBridgeServer bridge, EventWaitHandle restoreSignal)
        {
            _settings = settings;
            _bridge = bridge;

            var menu = new ContextMenuStrip();
            var openItem = new ToolStripMenuItem("Открыть в браузере", null, (_, __) => OpenInBrowser());
            openItem.Font = new Font(openItem.Font, FontStyle.Bold);
            var discoverItem = new ToolStripMenuItem("Найти сервер в сети", null, async (_, __) =>
            {
                var found = await ServerDiscovery.FindWorkingServersAsync(_settings.ServerUrl, true);
                if (found.Count > 0)
                {
                    _settings.ServerUrl = found[0];
                    _settings.Save();
                }
            });
            var dataDirItem = new ToolStripMenuItem("Папка настроек и кэша (AppData\\Local)", null, (_, __) =>
            {
                try { Process.Start(new ProcessStartInfo("explorer.exe", DesktopSettings.AppDataDir) { UseShellExecute = true }); } catch { }
            });
            var installWvItem = new ToolStripMenuItem("Скачать WebView2 Runtime", null, (_, __) =>
            {
                try { Process.Start(new ProcessStartInfo("https://go.microsoft.com/fwlink/p/?LinkId=2124703") { UseShellExecute = true }); } catch { }
            });
            var exitItem = new ToolStripMenuItem("Выход", null, (_, __) => ExitApp());

            menu.Items.Add(openItem);
            menu.Items.Add(discoverItem);
            menu.Items.Add(dataDirItem);
            menu.Items.Add(installWvItem);
            menu.Items.Add(new ToolStripSeparator());
            menu.Items.Add(exitItem);

            _trayIcon = new NotifyIcon
            {
                Icon = MskMonitoringDesktop.MainForm.LoadEmbeddedIcon(),
                Text = "МСК-Технологии (запасной режим браузера)",
                ContextMenuStrip = menu,
                Visible = true
            };
            _trayIcon.DoubleClick += (_, __) => OpenInBrowser();

            OpenInBrowser();
            _ = Task.Run(async () =>
            {
                var found = await ServerDiscovery.FindWorkingServersAsync(_settings.ServerUrl, false);
                if (found.Count > 0)
                {
                    _settings.ServerUrl = found[0];
                    _settings.Save();
                }
            });

            if (restoreSignal != null)
            {
                _signalCts = new CancellationTokenSource();
                CancellationToken ct = _signalCts.Token;
                Task.Run(() =>
                {
                    WaitHandle[] handles = { restoreSignal, ct.WaitHandle };
                    while (!ct.IsCancellationRequested)
                    {
                        if (WaitHandle.WaitAny(handles) == 0) OpenInBrowser();
                        else break;
                    }
                }, ct);
            }
        }

        private void OpenInBrowser()
        {
            try
            {
                Process.Start(new ProcessStartInfo(_bridge.BaseUrl + "/index.html") { UseShellExecute = true });
            }
            catch { }
        }

        private void ExitApp()
        {
            try { _signalCts?.Cancel(); } catch { }
            try { _trayIcon.Visible = false; _trayIcon.Dispose(); } catch { }
            ExitThread();
        }
    }
}
