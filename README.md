# Dimobox Ollama Setup

Сводка текущей версии и план следующих работ: [PROJECT_NOTES.md](PROJECT_NOTES.md).

## Изменения 1.0.25

- Добавлены разрешения для снимков экрана и управления мышью (движение, ЛКМ, ПКМ, колесо); всё выключено по умолчанию. Снимки передаются выбранной модели локальной Ollama.
- Добавлена команда `/screen`; при прямой просьбе модель может вернуть координатные действия мыши. Доступны и ручные команды `/mouse move x y`, `/mouse left x y`, `/mouse right x y`, `/mouse scroll x y delta`.
- Добавлена отдельная папка рабочей среды и запуск команды в Windows Sandbox с выключенной сетью; вывод записывается в `run-output.txt` и прикрепляется через `/sandbox read`.
- Windows Sandbox может отсутствовать или быть выключена в данной редакции Windows. Окно Sandbox может открыться свёрнутым; программы запускаются внутри него и не создают окон на основном рабочем столе.

## Изменения 1.0.23

- Обновлён внешний вид менеджера и графического чата: добавлены акцентные действия, более ровные отступы, улучшенная типографика, состояния кнопок и единая тёмная палитра.
- В менеджере переразмещена шапка и вкладки, добавлено место для изменения размера окна без наложения нижних ссылок.
- Логика чатов, моделей, загрузок и разрешений сохранена.

## Изменения 1.0.24

- Добавлен голосовой ввод на русском и английском через установленное распознавание речи Windows. Аудио распознаётся локально; язык выбирается рядом с полем сообщения.
- Текстовые и исходные файлы размером более 4 ГБ можно прикреплять: в модель передаются ограниченные фрагменты из разных частей файла, без загрузки целиком в память.
- История чата после загрузки прокручивается к первой реплике пользователя после завершения отрисовки.
- Для больших PDF и Office-документов действуют отдельные ограничения чтения; целиком многогигабайтный файл в контекст модели не передаётся.

## Изменения 1.0.22

- Добавлено контекстное меню по правому клику на выделенном фрагменте ответа: копирование, подготовка вопроса модели и вставка цитаты в поле ввода.
- Вопрос по выделению подготавливается как черновик, чтобы его можно было проверить и изменить перед отправкой.

## Изменения 1.0.21

- Исправлено открепление конкретного файла: используется общий обработчик пункта меню и полный путь вложения.
- Графическое окно чата напрямую загружает значок `.ico` приложения, чтобы показывать его в заголовке и панели задач.

## Изменения 1.0.20

- Исправлен сбой при клике в меню открепления: пункты меню больше не вызывают ручное закрытие уже закрывающегося окна меню.
- Добавлена обработка ошибок в действия «Открепить файл» и «Открепить все»: вместо JIT-окна сообщение об ошибке отображается в строке состояния.

## Изменения 1.0.19

- Исправлена загрузка истории: неверный тип `DecoderFallback` вызывал ошибку при обработке каждого JSON-файла. Теперь проверены и отображаются все 9 сохранённых сессий.
- Исправлено открепление отдельного вложения: меню удаляет выбранный путь, обновляет список вложений и сохраняет изменения в текущей сессии.

## Изменения 1.0.18

- Для модели без зрения перед отправкой фото показывается предупреждение; можно отменить отправку или локально распознать текст через OCR Windows.
- При подтверждённом OCR модели передаются только распознанные слова, а не само изображение. Ответ помечается предупреждением, что визуальные детали недоступны.
- В истории видны сохранённые чаты, первая реплика и счётчик сессий; добавлено выборочное открепление файлов.
- Ошибка выбранной текстовой модели больше не выдаёт пользователю внутренний стек PowerShell.

## Изменения 1.0.17

- Окно чата размещает рабочую область строго ниже меню, чтобы названия сверху не обрезались.
- Список истории переведён на стандартную отрисовку Windows для надёжного отображения сохранённых чатов.
- После открытия или ответа показывается последняя реплика пользователя, чтобы длинный ответ не уводил её за верх экрана.
- Запросы к Ollama отправляются как явный UTF-8 JSON, а для русскоязычных сообщений ассистент получает усиленное указание отвечать кириллицей.

## Изменения 1.0.16

- Исправлен запуск запросов к локальной модели: они выполняются в отдельном PowerShell runspace, поэтому чат получает ответ и остаётся отзывчивым.
- Исправлена отрисовка истории диалогов в боковой панели и добавлен заголовок «История чатов».
- Исправлено перекрытие верхнего меню, убраны чрезмерно скруглённые кнопки, индикатор ожидания больше не остаётся в переписке после ошибки.
- Запрошен будущий переключатель интерфейса RU/EN; английская локализация запланирована отдельным этапом.

Графический установщик для Windows в формате MSI. Он определяет объём оперативной памяти, предлагает подходящую модель Qwen 3.5, загружает официальный Ollama Setup и показывает ход загрузки модели.

## Запуск

Скачайте последнюю версию `Dimobox-Ollama-Setup-x64.msi` из раздела Releases и запустите её. Нужны Windows 10 или новее и доступ к интернету. MSI устанавливает файлы мастера и предлагает запустить мастер Ollama после завершения. Сам Ollama устанавливается официальным установщиком в профиль текущего пользователя.

В окне можно отметить несколько моделей. Установщик сохраняет их рядом и не удаляет ранее загруженные. После установки ярлык на рабочем столе и в меню «Пуск» открывает графический **Dimobox Ollama Manager** без окна командной строки. В менеджере можно выбрать модель и открыть графический чат, скачать дополнительные модели или удалить выбранную.

Графический чат содержит список сессий с автосохранением, поиск/переименование/экспорт диалогов, меню команд, выбор локальной модели и папки проекта, прикрепление файлов и перетаскивание. За один запрос можно прикрепить до 20 файлов по 500 МБ каждый; текст считывается частями — до 250 000 символов на файл и до 600 000 символов суммарно. PDF (до 200 МБ) и документы Office (до 50 МБ) преобразуются в текст. Можно передать до 8 изображений (до 40 МБ каждое, до 80 МБ суммарно) модели со зрением; камера Windows открывается из меню, снимок затем прикрепляется вручную. Для проекта индексируется до 1000 файлов, в запрос включаются 32 подходящих файла с общим лимитом 120 000 символов. Большая локальная модель может иметь меньший лимит контекста — тогда нужно сузить запрос или прикрепить меньше данных. Включённый доступ к интернету добавляет модели поиск, чтение публичных веб-страниц и скачивание файлов (максимум 100 МБ) в `Загрузки\Dimobox Oolama`; файлы не запускаются автоматически, исполняемые/скриптовые типы всегда требуют отдельного подтверждения.

### Фото и модели со зрением

Официальные модели из каталога Ollama, которые принимают изображения: `minicpm-v4.6` (компактная, около 1.6 ГБ), `qwen3-vl:2b` или `qwen3-vl:4b`, `gemma4:e2b`, `qwen2.5vl:3b` и `llava:7b`. Уточняй размер загрузки в каталоге перед установкой. Для Qwen3-VL нужна актуальная версия Ollama (страница модели указывает 0.12.7 или новее). Если выбрана текстовая модель, чат предупредит об этом и предложит OCR Windows: в модель уйдут только распознанные слова, поэтому описание цветов, предметов и других визуальных деталей недоступно. Для OCR в Windows должен быть установлен соответствующий языковой пакет распознавания.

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

1. Установи MSI и запусти ярлык **Dimobox Ollama Manager** с рабочего стола или из меню «Пуск». Откроется графическое окно без консоли.
2. На вкладке **Установить** отметь одну или несколько моделей и нажми **Скачать и подготовить**. Прогресс загрузки показывается в менеджере.
3. На вкладке **Установленные** выбери модель. Нажми **Графический чат** для окна приложения или **Чат в консоли** для текстового режима PowerShell. Модель выбирается вверху графического чата; **Новый чат** создаёт сессию, история и папка проекта сохраняются автоматически. Ввод Enter отправляет сообщение, Shift+Enter добавляет строку.
4. Нажми **+** или перетащи файлы в графический чат. Можно прикрепить до 20 файлов по 500 МБ каждый; текст считывается фрагментами до 250 000 символов на файл и 600 000 суммарно. PDF ограничен 200 МБ, Office-файлы — 50 МБ. Для проекта индексируется до 1000 файлов; в запрос попадает до 32 подходящих файлов и 120 000 символов. Контекст всё равно ограничен размером выбранной локальной модели.
5. Чтобы открыть проект в Visual Studio или VS Code, выбери папку и нажми **Открыть IDE**. Чтобы разрешить читать исходники и применять изменения к проекту, открой менеджер → **Разрешения** и включи соответствующие переключатели. Отдельные выключенные по умолчанию параметры позволяют сохранить автоматическое подтверждение для записи кода, Git-команд, удаления и включения модов. Для кода кнопка **Применить код** всё равно нажимается вручную; при её нажатии резервная копия сохраняется в `%LOCALAPPDATA%\Dimobox Ollama\backups`.
6. Выбери тему в выпадающем списке. Есть тёмные серые и графитовые варианты, OLED-чёрная, полностью чёрная, светлая, океан, лес, фиолетовая и закатная темы. Размер окна и положение разделителя сессий изменяются мышью. DPI-aware режим работает на Windows 10 и новее.
7. Git-команды доступны после разрешения в менеджере. Вводи `/help`, `/git status`, `/git diff`, `/git commit <тема>`, `/git push`, `/git publish private`, `/git publish public` или `/github`. Подтверждения commit, push и публикации можно включить отдельно на вкладке **Разрешения**; все эти переключатели изначально выключены. Команды установки сторонних модов перечислены на вкладке **Моды**.
8. Пользовательские моды устанавливаются из публичных GitHub-репозиториев и должны иметь исходник `.psm1`, manifest `dimobox-plugin.json` и открытую лицензию. Их API и пример на двух языках находятся в [PLUGIN_API.md](PLUGIN_API.md). Мод остаётся отключённым после установки; перед включением можно оставить предупреждение или один раз разрешить менеджеру запоминать это решение. Мод запускает PowerShell-код с правами текущей учётной записи; открытая лицензия и анализ ИИ не доказывают безопасность.

При разрешённом интернете модель сама выбирает поиск и чтение страниц; текст сайтов передаётся локальной модели как недоверенные данные. Каждый адрес проверяется на локальные/частные IP и ограничен HTTP/HTTPS; загрузки ограничены 100 МБ. Не включай автосохранение загрузок, если не хочешь, чтобы модель сохраняла файлы без отдельного окна. Даже при этом исполняемые файлы требуют подтверждения и никогда не запускаются автоматически. `/browse URL` открывает адрес в обычном браузере.

## Full instructions in English

1. Install the MSI, then open **Dimobox Ollama Manager** from the desktop or Start menu. It opens as a graphical app without a console window.
2. In **Install**, select one or more models and click **Download and prepare**. Download progress is shown in the Manager.
3. In **Installed**, select a model, then choose **Graphical chat** or **Console chat**. The graphical chat lets you select the model at the top. **New chat** creates a session; history and project folder are autosaved. Enter sends a message; Shift+Enter inserts a newline.
4. Click **+** or drag files into the graphical chat. You can attach up to 20 files, each up to 500 MB; text is read in excerpts up to 250,000 characters per file and 600,000 total. PDFs are limited to 200 MB and Office files to 50 MB. For a project, the app indexes up to 1,000 files and adds up to 32 relevant files with a combined limit of 120,000 characters. The selected local model may have a smaller context window.
5. Select a project folder and click **Open IDE** to open it in Visual Studio or VS Code. To let the chat read source files or apply edits, open Manager → **Permissions** and enable the matching options. Separate, off-by-default settings can remember confirmations for code writes, Git actions, deletion, and enabling mods. You still click **Apply code** manually; a backup is saved under `%LOCALAPPDATA%\Dimobox Ollama\backups`.
6. Pick a theme from the dropdown. Choices include dark gray, graphite, OLED black, pure black, light, ocean, forest, purple, and sunset. Resize the window and drag the session divider. DPI-aware scaling targets Windows 10 and newer.
7. Enable Git commands in Manager permissions. Use `/help`, `/git status`, `/git diff`, `/git commit <subject>`, `/git push`, `/git publish private`, `/git publish public`, or `/github`. Commit, push, and publication confirmations can be remembered individually in **Permissions**; each option is off by default. Browse owner-reviewed mods in **Plugin Store**.
8. The **Plugin Store** lists only mods with an AI review record and a separate Dimobox owner approval. Downloads are pinned to a Git commit and checked against a SHA-256 archive hash. Submissions go through a GitHub issue and are not published automatically. See [PLUGIN_STORE.md](PLUGIN_STORE.md). Directly installing a mod from a folder or URL is still a manual trust decision. All installed mods stay disabled until enabled; they run PowerShell as your Windows user, and neither AI analysis nor owner approval proves a mod is safe. The bilingual mod API is in [PLUGIN_API.md](PLUGIN_API.md).

The chat includes File/Edit/Tools/View/Help menus, session search, chat rename/export, a project-folder terminal shortcut, Git shortcuts, and theme selection. When Internet access is enabled, the local model can search the web, read public pages, and download files up to 100 MB into `Downloads\Dimobox Oolama`. Files are never run automatically; executable and script files always require a separate confirmation. `/browse URL` opens the address in your normal browser.

## Source code, releases, and Android

Keep the source, plug-in API, issue tracker, and tagged versions in a public GitHub repository. Publish the MSI as a versioned GitHub Release asset rather than committing installers into the source tree. Add a project license before inviting code reuse; MIT permits broad reuse, while GPL requires distributed derivatives to keep their source open. Windows 7/Vista/XP support is a separate future port and is not included in this MSI. An Android client can later connect to Ollama running on the PC; running inference directly on a phone would need a separate Android runtime.

## Complete usage and mod authoring guide

See [PLUGIN_API.md](PLUGIN_API.md) for installing third-party mods, the trust warning, manifest requirements, API, and bilingual source examples. The Android on-device inference plan is in [ROADMAP_ANDROID.md](ROADMAP_ANDROID.md).
