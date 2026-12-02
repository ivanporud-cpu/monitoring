# МСК-Технологии — Мониторинг производства (Android APK / TV / Web)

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

## Сборка APK через GitHub Actions
Загрузите содержимое архива в репозиторий GitHub — workflow `.github/workflows/main.yml` автоматически соберёт `Production-Monitoring.apk` на JDK 17 + Gradle 8.7.
