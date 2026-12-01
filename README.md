# Dimobox Ollama Setup

Графический установщик для Windows в формате MSI. Он определяет объём оперативной памяти, предлагает подходящую модель Qwen 3.5, загружает официальный Ollama Setup и показывает ход загрузки модели.

## Запуск

Скачайте последнюю версию `Dimobox-Ollama-Setup-x64.msi` из раздела Releases и запустите её. Нужны Windows 10 или новее и доступ к интернету. MSI устанавливает файлы мастера и предлагает запустить мастер Ollama после завершения. Сам Ollama устанавливается официальным установщиком в профиль текущего пользователя.

В окне можно отметить несколько моделей. Установщик сохраняет их рядом и не удаляет ранее загруженные. После установки ярлык на рабочем столе и в меню «Пуск» открывает графический **Dimobox Oolama Manager** без окна командной строки. В менеджере можно выбрать модель и открыть графический чат, скачать дополнительные модели или удалить выбранную.

Графический чат содержит список сессий с автосохранением, поиск/переименование/экспорт диалогов, меню команд, выбор локальной модели и папки проекта, прикрепление файлов и перетаскивание. PDF и документы Office преобразуются в текст, изображения размером до 20 МБ каждое отправляются моделям со зрением; камера Windows открывается из меню, после снимка фотографию можно прикрепить вручную. Включённый доступ к интернету добавляет модели поиск, чтение публичных веб-страниц и скачивание файлов (максимум 100 МБ) в `Загрузки\Dimobox Oolama`; файлы не запускаются автоматически, исполняемые/скриптовые типы всегда требуют отдельного подтверждения. Интернет по умолчанию выключен. Поддержка веб-инструментов зависит от выбранной модели. Разделитель сессий можно перетаскивать мышью, окно масштабируется с учётом DPI. Модели с режимом рассуждений получают запрос не показывать ход размышлений.

## Модели и требования

Установщик ориентируется на общий объём ОЗУ и оставляет запас памяти для Windows. Это приблизительная рекомендация: скорость и доступный размер модели зависят также от видеокарты, занятой памяти и других приложений.

| Модель | Размер загрузки | Для чего | Рекомендуемая ОЗУ |
|---|---:|---|---:|
| `qwen3.5:0.8b` | 1,3 ГБ | быстрый общий чат | 6+ ГБ |
| `deepseek-r1:1.5b` | 1,1 ГБ | рассуждения, distill | 6+ ГБ |
| `qwen3.5:2b` | 3,1 ГБ | общий чат | 8+ ГБ |
| `gemma4:e2b` | 4,6–7,5 ГБ | лёгкая, изображения | 12+ ГБ |
| `qwen3.5:4b` | 4 ГБ | общий чат, изображения | 12+ ГБ |
| `deepseek-r1:7b` | 4,7 ГБ | рассуждения, distill | 12+ ГБ |
| `deepseek-r1:8b` | 5,2 ГБ | рассуждения, distill | 16+ ГБ |
| `gemma4:e4b` | 6,6–9,5 ГБ | чат, изображения | 16+ ГБ |
| `qwen3.5:9b` | 7,6 ГБ | усиленный общий чат | 20+ ГБ |
| `phi4:14b` | 9,1 ГБ | аналитика | 20+ ГБ |
| `gemma4:12b` | 8 ГБ | чат, изображения | 24+ ГБ |
| `deepseek-r1:14b` | 9 ГБ | рассуждения, distill | 24+ ГБ |
| `gpt-oss:20b` | 14 ГБ | рассуждения, открытые веса OpenAI | 32+ ГБ |
| `mistral-small3.2:24b` | 15 ГБ | общий чат, изображения | 32+ ГБ |
| `qwen3-coder:30b` | 19 ГБ | программирование | 32+ ГБ |
| `qwen3.5:27b` | 20 ГБ | большой общий чат | 32+ ГБ |
| `gemma4:26b` | 16–19 ГБ | большая мультимодальная | 40+ ГБ |
| `qwen3.5:35b` | 22 ГБ | максимальное качество | 40+ ГБ |

Размеры ориентировочные и могут измениться в каталоге Ollama. Рекомендации ОЗУ оставляют запас для Windows, но скорость зависит также от видеокарты и её памяти. За один запуск мастер может загружать несколько отмеченных моделей. Они хранятся рядом; удалить их можно отдельно в менеджере.

## Claude и ChatGPT

Официальные модели Claude и закрытые модели ChatGPT нельзя скачать в Ollama и запускать локально. `gpt-oss:20b` — открытая модель от OpenAI, но это отдельная модель, а не утечка или локальная версия ChatGPT. Модели DeepSeek R1 в списке — опубликованные distill-модели. Я не включаю непроверенные файлы, которые выдаются за веса Claude.

## Что делает установщик

- Скачивает `OllamaSetup.exe` с официального сайта Ollama только если Ollama ещё не найдена.
- Проверяет цифровую подпись загруженного установщика перед запуском.
- Дожидается локального API Ollama и загружает модель через локальный API с отображением прогресса.
- Создаёт для каждой модели отдельный локальный профиль `dimobox-<модель>`. Профиль просит отвечать на языке пользователя кратко; качество зависит от базовой модели.
- Создаёт ярлыки графического менеджера в меню «Пуск» и на рабочем столе.
- Менеджер устанавливает выбранные модели через локальный API Ollama, создаёт для них отдельные профили и может удалить выбранный локальный тег.
- Для чтения вложений чат использует текстовый фрагмент выбранного файла. Список файлов папки проекта используется как контекст, содержимое файлов добавляется только после явного прикрепления.

Скрипт не отправляет характеристики компьютера или содержимое запросов автору. Модель загружается с серверов Ollama. Если пользователь включил разрешение на URL и ввёл `/url`, приложение получает текст указанной страницы на компьютере и передаёт его только локальной модели Ollama.

## Автор

Dimobox

- Telegram: [@dimobox_official](https://t.me/dimobox_official)
- YouTube: [@dimabox_tests](https://youtube.com/@dimabox_tests?si=kAxgWQBDacU2y_Vq)
- Boosty: [boosty.to/dimobox](https://boosty.to/dimobox)

## Официальные ссылки

- [Загрузка Ollama для Windows](https://ollama.com/download/windows)
- [Документация Ollama для Windows](https://github.com/ollama/ollama/blob/main/docs/windows.mdx)
- [Каталог Qwen 3.5 в Ollama](https://ollama.com/library/qwen3.5)
- [DeepSeek R1 в Ollama](https://ollama.com/library/deepseek-r1)
- [Gemma 4 в Ollama](https://ollama.com/library/gemma4)
- [gpt-oss в Ollama](https://ollama.com/library/gpt-oss)
- [Mistral Small 3.2 в Ollama](https://ollama.com/library/mistral-small3.2)
- [Phi-4 в Ollama](https://ollama.com/library/phi4)
- [Qwen3 Coder в Ollama](https://ollama.com/library/qwen3-coder)
- [Модели Anthropic](https://www.anthropic.com/news/models)
- [Исходники установщика](Dimobox-Ollama-Setup.ps1)

## Пересборка MSI

В Windows запустите `powershell.exe -ExecutionPolicy Bypass -File .\Build-MSI.ps1`. Скрипт скачает portable WiX Toolset 3.14.1 с официального GitHub релиза, проверит SHA-256 и создаст MSI в папке `dist`.

## Полная инструкция на русском

1. Установи MSI и запусти ярлык **Dimobox Oolama Manager** с рабочего стола или из меню «Пуск». Откроется графическое окно без консоли.
2. На вкладке **Установить** отметь одну или несколько моделей и нажми **Скачать и подготовить**. Прогресс загрузки показывается в менеджере.
3. На вкладке **Установленные** выбери модель и нажми **Открыть чат**. В чате модель выбирается вверху; кнопка **Новый чат** создаёт сессию. Переключайся между сохранёнными сессиями слева; они автоматически сохраняют историю, модель и папку проекта.
4. Нажми **+** или перетащи файлы в чат. Текстовые вложения размером до 100 МБ принимаются, но модели передаётся только начало файла — до 100 000 символов на вложение. Более крупные файлы пропускаются. Для проекта выбери **Папка проекта…**: чат индексирует до 300 текстовых исходников, добавляет в запрос не более 16 наиболее подходящих файлов и до 35 000 символов кода. Это ограничение контекста локальной модели, поэтому крупный проект целиком за один запрос не помещается.
5. Чтобы открыть проект в Visual Studio или VS Code, выбери папку и нажми **Открыть IDE**. Чтобы разрешить читать исходники и применять изменения к проекту, открой менеджер → **Разрешения** и включи соответствующие переключатели. Отдельные выключенные по умолчанию параметры позволяют сохранить автоматическое подтверждение для записи кода, Git-команд, удаления и включения модов. Для кода кнопка **Применить код** всё равно нажимается вручную; при её нажатии резервная копия сохраняется в `%LOCALAPPDATA%\Dimobox Ollama\backups`.
6. Выбери тему в выпадающем списке. Есть тёмные серые и графитовые варианты, OLED-чёрная, полностью чёрная, светлая, океан, лес, фиолетовая и закатная темы. Размер окна и положение разделителя сессий изменяются мышью. DPI-aware режим работает на Windows 10 и новее.
7. Git-команды доступны после разрешения в менеджере. Вводи `/help`, `/git status`, `/git diff`, `/git commit <тема>`, `/git push`, `/git publish private`, `/git publish public` или `/github`. Подтверждения commit, push и публикации можно включить отдельно на вкладке **Разрешения**; все эти переключатели изначально выключены. Команды установки сторонних модов перечислены на вкладке **Моды**.
8. Пользовательские моды устанавливаются из публичных GitHub-репозиториев и должны иметь исходник `.psm1`, manifest `dimobox-plugin.json` и открытую лицензию. Их API и пример на двух языках находятся в [PLUGIN_API.md](PLUGIN_API.md). Мод остаётся отключённым после установки; перед включением можно оставить предупреждение или один раз разрешить менеджеру запоминать это решение. Мод запускает PowerShell-код с правами текущей учётной записи; открытая лицензия и анализ ИИ не доказывают безопасность.

При разрешённом интернете модель сама выбирает поиск и чтение страниц; текст сайтов передаётся локальной модели как недоверенные данные. Каждый адрес проверяется на локальные/частные IP и ограничен HTTP/HTTPS; загрузки ограничены 100 МБ. Не включай автосохранение загрузок, если не хочешь, чтобы модель сохраняла файлы без отдельного окна. Даже при этом исполняемые файлы требуют подтверждения и никогда не запускаются автоматически. `/browse URL` открывает адрес в обычном браузере.

## Full instructions in English

1. Install the MSI, then open **Dimobox Oolama Manager** from the desktop or Start menu. It opens as a graphical app without a console window.
2. In **Install**, select one or more models and click **Download and prepare**. Download progress is shown in the Manager.
3. In **Installed**, select a model and click **Open chat**. The chat window lets you select a model at the top. **New chat** creates a session; the list on the left switches between saved sessions. History, model, and project folder are autosaved.
4. Click **+** or drag files into the chat. Text attachments up to 100 MB are accepted, but only the first 100,000 characters per file are passed to the model. Larger files are skipped. Select **Project folder…** to attach a project: the app indexes up to 300 text source files and adds at most 16 relevant files with a combined code limit of 35,000 characters per prompt. A large repository cannot fit into one local model context.
5. Select a project folder and click **Open IDE** to open it in Visual Studio or VS Code. To let the chat read source files or apply edits, open Manager → **Permissions** and enable the matching options. Separate, off-by-default settings can remember confirmations for code writes, Git actions, deletion, and enabling mods. You still click **Apply code** manually; a backup is saved under `%LOCALAPPDATA%\Dimobox Ollama\backups`.
6. Pick a theme from the dropdown. Choices include dark gray, graphite, OLED black, pure black, light, ocean, forest, purple, and sunset. Resize the window and drag the session divider. DPI-aware scaling targets Windows 10 and newer.
7. Enable Git commands in Manager permissions. Use `/help`, `/git status`, `/git diff`, `/git commit <subject>`, `/git push`, `/git publish private`, `/git publish public`, or `/github`. Commit, push, and publication confirmations can be remembered individually in **Permissions**; each option is off by default. Plugin installation is available in **Mods**.
8. User mods are installed from public GitHub repositories and must include a `.psm1` source module, `dimobox-plugin.json`, and an open-source license. [PLUGIN_API.md](PLUGIN_API.md) contains the API and examples in Russian and English. A new mod stays disabled after installation; you can keep the warning or let the Manager remember permission to enable mods. A mod runs PowerShell code as your Windows user; an open-source license and local AI analysis cannot prove it is safe.

The chat includes File/Edit/Tools/View/Help menus, session search, chat rename/export, a project-folder terminal shortcut, Git shortcuts, and theme selection. When Internet access is enabled, the local model can search the web, read public pages, and download files up to 100 MB into `Downloads\Dimobox Oolama`. Files are never run automatically; executable and script files always require a separate confirmation. `/browse URL` opens the address in your normal browser.

## Source code, releases, and Android

Keep the source, plug-in API, issue tracker, and tagged versions in a public GitHub repository. Publish the MSI as a versioned GitHub Release asset rather than committing installers into the source tree. Add a project license before inviting code reuse; MIT permits broad reuse, while GPL requires distributed derivatives to keep their source open. Windows 7/Vista/XP support is a separate future port and is not included in this MSI. An Android client can later connect to Ollama running on the PC; running inference directly on a phone would need a separate Android runtime.

## Complete usage and mod authoring guide

See [PLUGIN_API.md](PLUGIN_API.md) for installing third-party mods, the trust warning, manifest requirements, API, and bilingual source examples. The Android on-device inference plan is in [ROADMAP_ANDROID.md](ROADMAP_ANDROID.md).
