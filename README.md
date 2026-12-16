# МСК-Технологии — Мониторинг производства (Android APK / TV / Windows / Web)

Модульная структура Android-приложения (WebView + WorkManager + ZXing) и веб-интерфейса.

## Структура проекта

### 1. Android (Java) — `app/src/main/java/com/production/monitoring/`
- `MainActivity.java` — главный экран, WebView, JS-мосты (`AndroidBridge`, `VisualizerBridge`), сканер ШК и пульт ТВ
- `LocalAssetInterceptor.java` — мгновенная локальная отдача `/css/*`, `/js/*`, `/visualizer/*` из `assets/` для обоих WebView (работает без интернета)
- `BannerMediaCacheManager.java` — кэш фото/видео/PDF для оповещений, HTTP Range 206 для видео, рендер PDF в JPEG (`PdfRenderer`)
- `AppUpdater.java` — проверка релизов GitHub, показ списка изменений, загрузка и установка APK через `FileProvider`
- `RotatableHostLayout.java` — поворот контейнера 0°/90°/180°/270° для вертикального Android TV и маппинг D-pad
- `YandexDiskClient.java` — API Яндекс.Диска, потоковое HTTP/gzip-скачивание и загрузка файлов
- `ServerDiscovery.java` — проверка Wi-Fi/LAN и автопоиск локального сервера на порту 5000
- `NewDayWorker.java` — фоновый воркер WorkManager (проверка новых смен и срочных объявлений)
- `NotificationDismissReceiver.java` — очистка уведомлений при смахивании

### 2. Главный веб-интерфейс — `app/src/main/assets/`
- `index.html` — HTML-разметка, модальные окна и SVG-логотип
- `css/01-theme-base.css` — палитра тем, сетка смен, график
- `css/02-modals-controls.css` — модалки, настройки, файловый менеджер, генератор ШК
- `css/03-logo-weather.css` — логотип-окно, погода Саратова, контурный градиент
- `css/04-mobile-tv.css` — мобильные правила, свайпы, Android TV и портретный режим
- `css/05-auth.css` — экран авторизации сотрудника
- `css/06-broadcast-notifications.css` — колокольчик, оповещения, ТВ fullscreen, PIN 1502, обучение
- `css/07-holidays.css` — все 12 праздников РФ + переезд с башенным краном (исправлена ёлка за окном)
- `js/01-theme-holidays.js` — светлая/тёмная тема и праздничные темы
- `js/02-broadcast.js` — оповещения (текст/фото/видео/PDF, расписание, ТВ fullscreen)
- `js/03-notifications-ui.js` — центр уведомлений, обновления, PIN 1502, обучение
- `js/04-weather-logo.js` — погода Саратова и анимации логотипа/праздников
- `js/05-config-yandex.js` — настройки, Яндекс.Диск, ID устройства, «Предложения», автопоиск папок
- `js/06-storage-timers.js` — кэш дней в `localStorage`, таймеры переключения и обновления
- `js/07-scanner-chart-blocks.js` — сканирование папок месяцев, Chart.js график, карточки смен
- `js/08-files-reinforcement.js` — модалка файлов, визуализатор, расчёт армирования (хлысты 6 м)
- `js/09-search-barcode.js` — глобальный поиск, офлайн-генератор Code 128, сканер ШК
- `js/10-employee-auth.js` — контроль доступа сотрудников
- `js/11-app-init.js` — инициализация и обработчики интерфейса
- `js/12-tv-gestures.js` — жесты (pull-to-refresh, свайпы) и пульт Android TV

### 3. Визуализатор чертежей — `app/src/main/assets/frame_visualizer-v7.html` + `visualizer/`
- `visualizer/css/01-base.css`, `02-modal-details.css`, `03-holidays-issues-tv.css`
- `visualizer/js/01-theme-holidays-server.js` — темы, праздники и проводник сервера
- `visualizer/js/02-csv-parser.js` — парсер CSV раскроев, импосты, пороги, штульпы, ламинация
- `visualizer/js/03-svg-renderer.js` — SVG-рендеринг окон и дверей
- `visualizer/js/04-cards-barcodes-modal.js` — карточки изделий, штрих-коды Code 128, детали
- `visualizer/js/05-issues-embed.js` — «Сообщить об ошибке» и встроенный режим
- `visualizer/js/06-tv-init.js` — пульт Android TV и инициализация

### 4. Windows Desktop (WebView2, .NET 8) — `windows/`
- `MskMonitoringDesktop.csproj` — сборка в один самодостаточный `Production-Monitoring-Windows.exe` со встроенными ресурсами из `app/src/main/assets/`
- `Program.cs` / `MainForm.cs` — окно WebView2, сохранение координат и размера окна, сворачивание в системный трей, пауза анимаций/опросов при скрытии
- `FallbackTrayContext.cs` — запасной вариант при отсутствии WebView2 Runtime (открытие в системном браузере + иконка в трее)
- `DesktopSettings.cs` / `DiskCacheManager.cs` — хранение настроек (`settings.json`), профиля WebView2 и кэша (`packs/`, `yandex/`, `kv/`, `banner_media/`) в `%LOCALAPPDATA%\MSK-Monitoring`
- `LocalBridgeServer.cs` — встроенный локальный HTTP-мост (на `TcpListener`, без прав администратора): раздача ассетов, прокси `/api/*` к локальному серверу цеха, Яндекс.Диск и медиа с HTTP Range 206
- `ServerDiscovery.cs` / `YandexDiskService.cs` / `DesktopUpdater.cs` — автопоиск сервера на порту 5000, клиент Яндекс.Диска и проверка обновлений на GitHub Releases

## Сборка APK и Windows EXE через GitHub Actions
Загрузите содержимое архива в репозиторий GitHub — workflow `.github/workflows/main.yml` параллельно соберёт `Production-Monitoring.apk` (JDK 17 + Gradle 8.7) и `Production-Monitoring-Windows.exe` (.NET 8 + WebView2) и прикрепит оба файла к одному релизу GitHub Releases. На заглушке Vercel доступна кнопка скачивания `/download-exe`.
