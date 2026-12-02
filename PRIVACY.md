# Политика конфиденциальности Dimobox Ollama / Privacy Policy

**Дата вступления в силу: 2 декабря 2026 г. / Effective date: December 2, 2026**

---

## Русская версия

### Кратко

Dimobox Ollama обрабатывает данные **локально на вашем устройстве**. Мы не собираем, не храним и не передаём третьим лицам никакие персональные данные. В приложении нет аналитики, трекеров, рекламы и аккаунтов.

### 1. Кто мы

Dimobox Ollama — приложение с открытым исходным кодом: https://github.com/Dimobox-official/dimobox-ollama. Связь с разработчиком — через Issues репозитория.

### 2. Какие данные обрабатываются и где

| Данные | Где обрабатываются | Куда передаются |
|---|---|---|
| Тексты чатов, история сессий | Локально на устройстве (память приложения) | Никуда* |
| Вложения (фото, файлы) | Локально | Никуда* |
| Локальные модели (.gguf) | Локально, хранилище приложения | Никуда |
| Настройки (адрес сервера, включённые плагины) | Локально | Никуда |

\* Исключение — действия, которые вы явно запрашиваете: веб-поиск, открытие веб-страниц, скачивание файлов/моделей и вызовы http-плагинов отправляют соответствующие запросы в интернет напрямую с вашего устройства. В серверном режиме тексты чата и изображения передаются на **ваш собственный компьютер** с Ollama в вашей локальной сети — и никуда больше.

### 3. Разрешения

- **Интернет** — скачивание моделей, веб-поиск и http-плагины по вашей команде.
- **Микрофон** — только голосовой ввод, распознавание системным сервисом Android/Windows. Запись не сохраняется.
- **Камера** — только съёмка фото для вложения по вашему действию.
- **Специальные возможности (Accessibility Service, «Автопилот»)** — по вашему явному включению в системных настройках. Используется только для: чтения структуры экрана (текст и координаты элементов), нажатий, свайпов, ввода текста и открытия приложений — по командам языковой модели в рамках вашего запроса. Данные экрана обрабатываются локально моделью на устройстве либо на вашем ПК (в серверном режиме) и **никому не передаются**. Служба не собирает пароли и не работает в фоне без запросов.

### 4. Хранение и удаление

Все данные хранятся только в памяти приложения на устройстве. Удаление приложения (или очистка его данных) полностью удаляет чаты, модели, плагины и настройки. Резервные копии `.bak` файлов рабочей папки также локальны.

### 5. Дети

Приложение не предназначено для детей младше 13 лет и не собирает их данные.

### 6. Изменения политики

Актуальная версия публикуется в репозитории проекта. Дата вступления в силу указана выше.

---

## English version

### In short

Dimobox Ollama processes data **locally on your device**. We do not collect, store, or share any personal data with third parties. The app contains no analytics, no trackers, no ads, and no accounts.

### 1. Who we are

Dimobox Ollama is an open-source application: https://github.com/Dimobox-official/dimobox-ollama. Contact the developer via repository Issues.

### 2. What data is processed and where

| Data | Where processed | Where sent |
|---|---|---|
| Chat texts, session history | Locally on the device (app storage) | Nowhere* |
| Attachments (photos, files) | Locally | Nowhere* |
| Local models (.gguf) | Locally, app storage | Nowhere |
| Settings (server address, enabled plugins) | Locally | Nowhere |

\* Exception — actions you explicitly request: web search, opening web pages, downloading files/models, and http plugin calls send the corresponding requests to the internet directly from your device. In server mode, chat texts and images are sent to **your own computer** running Ollama on your local network — and nowhere else.

### 3. Permissions

- **Internet** — downloading models, web search, and http plugins at your command.
- **Microphone** — voice input only, recognized by the Android/Windows system service. No recordings are stored.
- **Camera** — taking photos for attachments only, at your action.
- **Accessibility Service ("Autopilot")** — only after you explicitly enable it in system settings. Used solely for: reading screen structure (element text and coordinates), taps, swipes, text input, and opening apps — as directed by the language model within your request. Screen data is processed locally by the on-device model or on your own PC (server mode) and is **never shared with anyone**. The service does not collect passwords and does not run in the background without requests.

### 4. Storage and deletion

All data is stored only in the app's storage on the device. Uninstalling the app (or clearing its data) completely removes chats, models, plugins, and settings. Workspace `.bak` backups are local as well.

### 5. Children

The app is not intended for children under 13 and does not collect their data.

### 6. Changes to this policy

The current version is published in the project repository. The effective date is stated above.
