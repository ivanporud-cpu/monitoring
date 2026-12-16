using System;
using System.Diagnostics;
using System.Drawing;
using System.IO;
using System.Reflection;
using System.Text.Json;
using System.Threading;
using System.Threading.Tasks;
using System.Windows.Forms;
using Microsoft.Web.WebView2.Core;
using Microsoft.Web.WebView2.WinForms;

namespace MskMonitoringDesktop
{
    public sealed class MainForm : Form
    {
        private readonly DesktopSettings _settings;
        private readonly LocalBridgeServer _bridge;
        private readonly DiskCacheManager _cache;
        private readonly EventWaitHandle _restoreSignal;

        private WebView2 _webView;
        private NotifyIcon _trayIcon;
        private ContextMenuStrip _trayMenu;
        private bool _forceExit = false;
        private bool _isHiddenInTray = false;
        private bool _webViewReady = false;
        private bool _boundsInitialized = false;
        private CancellationTokenSource _signalCts;

        public MainForm(DesktopSettings settings, LocalBridgeServer bridge, DiskCacheManager cache, EventWaitHandle restoreSignal)
        {
            _settings = settings;
            _bridge = bridge;
            _cache = cache;
            _restoreSignal = restoreSignal;

            Text = "МСК-Технологии — Мониторинг производства";
            MinimumSize = new Size(720, 520);
            KeyPreview = true;
            BackColor = _settings.Theme == "dark" ? Color.FromArgb(15, 22, 38) : Color.FromArgb(242, 242, 242);

            Icon appIcon = LoadEmbeddedIcon();
            if (appIcon != null) Icon = appIcon;

            RestoreWindowBounds();
            InitTrayIcon(appIcon);
            InitWebViewControl();

            Move += (_, __) => SaveCurrentNormalBounds();
            ResizeEnd += (_, __) => SaveCurrentNormalBounds();
            Resize += MainForm_Resize;
            FormClosing += MainForm_FormClosing;
            Shown += async (_, __) => await InitializeWebViewAsync();
            KeyDown += MainForm_KeyDown;

            StartRestoreSignalListener();
        }

        public static Icon LoadEmbeddedIcon()
        {
            try
            {
                using Stream s = Assembly.GetExecutingAssembly().GetManifestResourceStream("app.ico");
                if (s != null) return new Icon(s);
            }
            catch { }
            return SystemIcons.Application;
        }

        private void RestoreWindowBounds()
        {
            int w = Math.Max(MinimumSize.Width, _settings.WindowWidth);
            int h = Math.Max(MinimumSize.Height, _settings.WindowHeight);

            if (_settings.WindowX.HasValue && _settings.WindowY.HasValue)
            {
                Rectangle desired = new Rectangle(_settings.WindowX.Value, _settings.WindowY.Value, w, h);
                bool visibleOnAnyScreen = false;
                foreach (Screen scr in Screen.AllScreens)
                {
                    Rectangle inter = Rectangle.Intersect(scr.WorkingArea, desired);
                    if (inter.Width >= 180 && inter.Height >= 120)
                    {
                        visibleOnAnyScreen = true;
                        break;
                    }
                }

                if (visibleOnAnyScreen)
                {
                    StartPosition = FormStartPosition.Manual;
                    Bounds = desired;
                }
                else
                {
                    StartPosition = FormStartPosition.CenterScreen;
                    Size = new Size(w, h);
                }
            }
            else
            {
                StartPosition = FormStartPosition.CenterScreen;
                Size = new Size(w, h);
            }

            if (_settings.WindowMaximized)
            {
                WindowState = FormWindowState.Maximized;
            }
            _boundsInitialized = true;
        }

        private void SaveCurrentNormalBounds()
        {
            if (!_boundsInitialized || _isHiddenInTray) return;
            try
            {
                if (WindowState == FormWindowState.Normal)
                {
                    _settings.WindowX = Location.X;
                    _settings.WindowY = Location.Y;
                    _settings.WindowWidth = Math.Max(MinimumSize.Width, Size.Width);
                    _settings.WindowHeight = Math.Max(MinimumSize.Height, Size.Height);
                    _settings.WindowMaximized = false;
                }
                else if (WindowState == FormWindowState.Maximized)
                {
                    Rectangle rb = RestoreBounds;
                    if (rb.Width >= MinimumSize.Width && rb.Height >= MinimumSize.Height)
                    {
                        _settings.WindowX = rb.X;
                        _settings.WindowY = rb.Y;
                        _settings.WindowWidth = rb.Width;
                        _settings.WindowHeight = rb.Height;
                    }
                    _settings.WindowMaximized = true;
                }
                _settings.Save();
            }
            catch { }
        }

        private void InitTrayIcon(Icon icon)
        {
            _trayMenu = new ContextMenuStrip();

            var openItem = new ToolStripMenuItem("Открыть окно", null, (_, __) => RestoreFromTray());
            openItem.Font = new Font(openItem.Font, FontStyle.Bold);

            var refreshItem = new ToolStripMenuItem("Обновить данные", null, (_, __) => SendTrayAction("refresh"));
            var settingsItem = new ToolStripMenuItem("Настройки", null, (_, __) =>
            {
                RestoreFromTray();
                SendTrayAction("settings");
            });
            var discoverItem = new ToolStripMenuItem("Найти сервер в сети", null, async (_, __) => await RunQuickServerDiscoveryAsync(true));
            var openDataDirItem = new ToolStripMenuItem("Папка настроек и кэша (AppData\\Local)", null, (_, __) =>
            {
                try { Process.Start(new ProcessStartInfo("explorer.exe", DesktopSettings.AppDataDir) { UseShellExecute = true }); } catch { }
            });
            var updateItem = new ToolStripMenuItem("Проверить обновления", null, async (_, __) => await CheckUpdateInteractiveAsync());
            var exitItem = new ToolStripMenuItem("Выход", null, (_, __) => PerformTrueExit());

            _trayMenu.Items.Add(openItem);
            _trayMenu.Items.Add(refreshItem);
            _trayMenu.Items.Add(settingsItem);
            _trayMenu.Items.Add(new ToolStripSeparator());
            _trayMenu.Items.Add(discoverItem);
            _trayMenu.Items.Add(openDataDirItem);
            _trayMenu.Items.Add(updateItem);
            _trayMenu.Items.Add(new ToolStripSeparator());
            _trayMenu.Items.Add(exitItem);

            _trayIcon = new NotifyIcon
            {
                Icon = icon ?? SystemIcons.Application,
                Text = "МСК-Технологии — Мониторинг",
                ContextMenuStrip = _trayMenu,
                Visible = true
            };
            _trayIcon.DoubleClick += (_, __) => RestoreFromTray();
        }

        private void InitWebViewControl()
        {
            _webView = new WebView2
            {
                Dock = DockStyle.Fill,
                DefaultBackgroundColor = BackColor
            };
            Controls.Add(_webView);
        }

        private async Task InitializeWebViewAsync()
        {
            try
            {
                Directory.CreateDirectory(DesktopSettings.WebView2ProfileDir);
                CoreWebView2EnvironmentOptions opts = null;
                if (_settings.DisableGpuAcceleration)
                {
                    opts = new CoreWebView2EnvironmentOptions("--disable-gpu --disable-gpu-compositing");
                }
                CoreWebView2Environment env = await CoreWebView2Environment.CreateAsync(null, DesktopSettings.WebView2ProfileDir, opts);
                await _webView.EnsureCoreWebView2Async(env);

                _webView.CoreWebView2.Settings.AreDefaultContextMenusEnabled = true;
                _webView.CoreWebView2.Settings.IsStatusBarEnabled = false;
                _webView.CoreWebView2.Settings.AreDevToolsEnabled = false;
                _webView.CoreWebView2.Settings.IsZoomControlEnabled = false;

                _webView.CoreWebView2.WebMessageReceived += CoreWebView2_WebMessageReceived;
                _webView.CoreWebView2.NewWindowRequested += (s, e) =>
                {
                    e.Handled = true;
                    if (!string.IsNullOrWhiteSpace(e.Uri) &&
                        (e.Uri.StartsWith("http://", StringComparison.OrdinalIgnoreCase) || e.Uri.StartsWith("https://", StringComparison.OrdinalIgnoreCase)))
                    {
                        try { Process.Start(new ProcessStartInfo(e.Uri) { UseShellExecute = true }); } catch { }
                    }
                };
                _webView.CoreWebView2.NavigationCompleted += (_, __) =>
                {
                    _webViewReady = true;
                    NotifyJsVisibility(!_isHiddenInTray && WindowState != FormWindowState.Minimized);
                };

                _webView.Source = new Uri(_bridge.BaseUrl + "/index.html");

                _ = Task.Run(() => RunQuickServerDiscoveryAsync(false));
            }
            catch (Exception ex)
            {
                DialogResult res = MessageBox.Show(
                    "Не удалось инициализировать WebView2:\n" + ex.Message +
                    "\n\nОткрыть запасной вариант в браузере по умолчанию?",
                    "МСК-Технологии — WebView2",
                    MessageBoxButtons.YesNo,
                    MessageBoxIcon.Warning);

                if (res == DialogResult.Yes)
                {
                    try { Process.Start(new ProcessStartInfo(_bridge.BaseUrl + "/index.html") { UseShellExecute = true }); } catch { }
                    HideToTray(false);
                }
                else
                {
                    PerformTrueExit();
                }
            }
        }

        private void CoreWebView2_WebMessageReceived(object sender, CoreWebView2WebMessageReceivedEventArgs e)
        {
            try
            {
                string raw = e.TryGetWebMessageAsString();
                if (string.IsNullOrWhiteSpace(raw)) return;
                using JsonDocument doc = JsonDocument.Parse(raw);
                string type = doc.RootElement.TryGetProperty("type", out var tEl) ? (tEl.GetString() ?? "") : "";
                switch (type)
                {
                    case "OPEN_EXTERNAL":
                        if (doc.RootElement.TryGetProperty("url", out var uEl))
                        {
                            string u = uEl.GetString() ?? "";
                            if (u.StartsWith("http://", StringComparison.OrdinalIgnoreCase) || u.StartsWith("https://", StringComparison.OrdinalIgnoreCase))
                            {
                                Process.Start(new ProcessStartInfo(u) { UseShellExecute = true });
                            }
                        }
                        break;
                    case "OPEN_DATA_DIR":
                        Process.Start(new ProcessStartInfo("explorer.exe", DesktopSettings.AppDataDir) { UseShellExecute = true });
                        break;
                    case "SYNC_THEME":
                        if (doc.RootElement.TryGetProperty("theme", out var thEl))
                        {
                            string th = thEl.GetString() ?? "light";
                            Color bg = th == "dark" ? Color.FromArgb(15, 22, 38) : Color.FromArgb(242, 242, 242);
                            BackColor = bg;
                            if (_webView != null) _webView.DefaultBackgroundColor = bg;
                        }
                        break;
                    case "CHECK_UPDATE_MANUAL":
                        _ = CheckUpdateInteractiveAsync();
                        break;
                    case "EXIT_APP":
                        PerformTrueExit();
                        break;
                }
            }
            catch { }
        }

        private void MainForm_Resize(object sender, EventArgs e)
        {
            if (!_boundsInitialized) return;
            if (WindowState == FormWindowState.Minimized)
            {
                NotifyJsVisibility(false);
            }
            else if (!_isHiddenInTray)
            {
                NotifyJsVisibility(true);
                SaveCurrentNormalBounds();
            }
        }

        private void MainForm_FormClosing(object sender, FormClosingEventArgs e)
        {
            SaveCurrentNormalBounds();
            if (!_forceExit && _settings.MinimizeToTray && e.CloseReason == CloseReason.UserClosing)
            {
                e.Cancel = true;
                HideToTray(true);
                return;
            }
            CleanupOnExit();
        }

        private void MainForm_KeyDown(object sender, KeyEventArgs e)
        {
            if (!_webViewReady) return;
            if (e.KeyCode == Keys.F5)
            {
                e.Handled = true;
                SendTrayAction("refresh");
            }
            else if (e.Control && e.KeyCode == Keys.F)
            {
                e.Handled = true;
                SendTrayAction("search");
            }
            else if (e.KeyCode == Keys.Escape)
            {
                SendTrayAction("escape");
            }
        }

        public void HideToTray(bool showFirstTimeTip)
        {
            _isHiddenInTray = true;
            NotifyJsVisibility(false);
            Hide();
            ShowInTaskbar = false;

            if (showFirstTimeTip && !_settings.TrayHintShown && _trayIcon != null)
            {
                _settings.TrayHintShown = true;
                _settings.Save();
                _trayIcon.ShowBalloonTip(
                    2500,
                    "МСК-Технологии",
                    "Приложение свёрнуто в трей. Анимации и лишние опросы приостановлены.",
                    ToolTipIcon.Info);
            }
        }

        public void RestoreFromTray()
        {
            if (InvokeRequired)
            {
                BeginInvoke(new Action(RestoreFromTray));
                return;
            }
            _isHiddenInTray = false;
            ShowInTaskbar = true;
            Show();
            if (WindowState == FormWindowState.Minimized)
            {
                WindowState = _settings.WindowMaximized ? FormWindowState.Maximized : FormWindowState.Normal;
            }
            Activate();
            BringToFront();
            NotifyJsVisibility(true);
        }

        public void PerformTrueExit()
        {
            if (InvokeRequired)
            {
                BeginInvoke(new Action(PerformTrueExit));
                return;
            }
            _forceExit = true;
            SaveCurrentNormalBounds();
            CleanupOnExit();
            Close();
            Application.Exit();
        }

        private void CleanupOnExit()
        {
            try { _signalCts?.Cancel(); } catch { }
            if (_trayIcon != null)
            {
                try { _trayIcon.Visible = false; _trayIcon.Dispose(); } catch { }
                _trayIcon = null;
            }
        }

        private void NotifyJsVisibility(bool isVisible)
        {
            if (!_webViewReady || _webView?.CoreWebView2 == null) return;
            try
            {
                string val = isVisible ? "true" : "false";
                _webView.CoreWebView2.ExecuteScriptAsync($"if (window.__onDesktopVisibilityChanged) window.__onDesktopVisibilityChanged({val});");
            }
            catch { }
        }

        private void SendTrayAction(string action)
        {
            if (!_webViewReady || _webView?.CoreWebView2 == null) return;
            try
            {
                string safe = JsonSerializer.Serialize(action);
                _webView.CoreWebView2.ExecuteScriptAsync($"if (window.__onDesktopTrayAction) window.__onDesktopTrayAction({safe});");
            }
            catch { }
        }

        private async Task RunQuickServerDiscoveryAsync(bool notifyUser)
        {
            try
            {
                var found = await ServerDiscovery.FindWorkingServersAsync(_settings.ServerUrl, notifyUser);
                if (found.Count > 0)
                {
                    bool changed = !string.Equals(_settings.ServerUrl, found[0], StringComparison.OrdinalIgnoreCase);
                    _settings.ServerUrl = found[0];
                    _settings.Save();
                    if (changed || notifyUser)
                    {
                        BeginInvoke(new Action(() =>
                        {
                            SendTrayAction("refresh");
                            if (notifyUser && _trayIcon != null)
                            {
                                _trayIcon.ShowBalloonTip(2200, "Сервер найден", ServerDiscovery.DisplayUrl(found[0]), ToolTipIcon.Info);
                            }
                        }));
                    }
                }
                else if (notifyUser)
                {
                    BeginInvoke(new Action(() =>
                    {
                        MessageBox.Show(this, "Локальный сервер на порту 5000 не найден. Приложение продолжит работу через облачный кэш.", "Поиск сервера", MessageBoxButtons.OK, MessageBoxIcon.Information);
                    }));
                }
            }
            catch { }
        }

        private async Task CheckUpdateInteractiveAsync()
        {
            try
            {
                var info = await DesktopUpdater.CheckLatestReleaseAsync();
                BeginInvoke(new Action(async () =>
                {
                    if (!info.HasUpdate)
                    {
                        MessageBox.Show(this,
                            $"Установлена актуальная версия: {info.CurrentVersion}." +
                            (string.IsNullOrEmpty(info.LatestTag) ? "" : $"\nПоследний релиз на GitHub: {info.LatestTag}"),
                            "Обновлений нет", MessageBoxButtons.OK, MessageBoxIcon.Information);
                        return;
                    }

                    DialogResult dr = MessageBox.Show(this,
                        $"Доступна новая версия {info.LatestTag}!\nТекущая: {info.CurrentVersion}\n\n{info.Changelog}\n\nСкачать и установить обновление сейчас?",
                        "Доступно обновление",
                        MessageBoxButtons.YesNo,
                        MessageBoxIcon.Information);

                    if (dr == DialogResult.Yes)
                    {
                        try
                        {
                            bool ok = await DesktopUpdater.DownloadAndApplyUpdateAsync(info.DownloadUrl, PerformTrueExit);
                            if (!ok)
                            {
                                Process.Start(new ProcessStartInfo(info.DownloadUrl) { UseShellExecute = true });
                            }
                        }
                        catch
                        {
                            Process.Start(new ProcessStartInfo(info.DownloadUrl) { UseShellExecute = true });
                        }
                    }
                }));
            }
            catch
            {
                BeginInvoke(new Action(() =>
                {
                    MessageBox.Show(this, "Не удалось связаться с GitHub для проверки обновлений.", "Ошибка", MessageBoxButtons.OK, MessageBoxIcon.Warning);
                }));
            }
        }

        private void StartRestoreSignalListener()
        {
            if (_restoreSignal == null) return;
            _signalCts = new CancellationTokenSource();
            CancellationToken ct = _signalCts.Token;
            Task.Run(() =>
            {
                WaitHandle[] handles = { _restoreSignal, ct.WaitHandle };
                while (!ct.IsCancellationRequested)
                {
                    int idx = WaitHandle.WaitAny(handles);
                    if (idx == 0)
                    {
                        RestoreFromTray();
                    }
                    else
                    {
                        break;
                    }
                }
            }, ct);
        }
    }
}
