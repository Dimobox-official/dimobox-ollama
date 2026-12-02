package com.dimobox.ollama

import android.content.Context
import android.net.Uri
import org.json.JSONArray
import org.json.JSONObject
import java.io.File
import java.io.FileOutputStream
import java.net.HttpURLConnection
import java.net.URL
import java.util.concurrent.atomic.AtomicBoolean

/** Локальные GGUF-модели: скачивание, хранение, сборка ChatML-промпта. */
object LocalModels {

    data class ModelInfo(val title: String, val fileName: String, val url: String, val sizeMb: Int, val desc: String = "",
                         val mmprojFileName: String = "", val mmprojUrl: String = "") {
        val hasVision: Boolean get() = mmprojFileName.isNotEmpty()
    }

    val AVAILABLE = listOf(
        ModelInfo(
            "Qwen2.5-VL 3B (зрение+код, ~2 ГБ + проектор 0,6 ГБ)",
            "qwen2.5-vl-3b-instruct-q4_k_m.gguf",
            "https://huggingface.co/Qwen/Qwen2.5-VL-3B-Instruct-GGUF/resolve/main/Qwen2.5-VL-3B-Instruct-Q4_K_M.gguf",
            2000,
            "Видит фото и скриншоты, сильна в коде и русском. Агент: хороший. Зрение: да. Лучший выбор для 8 Gen 2.",
            "mmproj-qwen2.5-vl-3b-f16.gguf",
            "https://huggingface.co/Qwen/Qwen2.5-VL-3B-Instruct-GGUF/resolve/main/mmproj-Qwen2.5-VL-3B-Instruct-f16.gguf"
        ),
        ModelInfo(
            "Qwen2.5 0.5B Instruct (быстрая, ~0,4 ГБ)",
            "qwen2.5-0.5b-instruct-q4_k_m.gguf",
            "https://huggingface.co/Qwen/Qwen2.5-0.5B-Instruct-GGUF/resolve/main/qwen2.5-0.5b-instruct-q4_k_m.gguf",
            400,
            "Самая быстрая. Агент с инструментами: базовый. Текст: да. Зрение: нет."
        ),
        ModelInfo(
            "Qwen2.5 1.5B Instruct (умнее, ~1 ГБ)",
            "qwen2.5-1.5b-instruct-q4_k_m.gguf",
            "https://huggingface.co/Qwen/Qwen2.5-1.5B-Instruct-GGUF/resolve/main/qwen2.5-1.5b-instruct-q4_k_m.gguf",
            1000,
            "Баланс скорости и ума. Агент: средний (файлы, браузер). Зрение: нет."
        ),
        ModelInfo(
            "DeepSeek R1 Distill 1.5B (рассуждающая, ~1,1 ГБ)",
            "deepseek-r1-distill-qwen-1.5b-q4_k_m.gguf",
            "https://huggingface.co/bartowski/DeepSeek-R1-Distill-Qwen-1.5B-GGUF/resolve/main/DeepSeek-R1-Distill-Qwen-1.5B-Q4_K_M.gguf",
            1100,
            "Математика и логика шагами. Агент: слабый (рассуждает вместо действий). Зрение: нет."
        )
    )

    /** Внешняя папка приложения: модели видны в файловом менеджере и доступны для заливки. */
    fun modelsDir(context: Context): File =
        (context.getExternalFilesDir("models") ?: File(context.filesDir, "models")).apply { mkdirs() }

    fun downloaded(context: Context): List<ModelInfo> =
        allLocal(context).filter { File(modelsDir(context), it.fileName).exists() }

    /** Каталог + импортированные вручную .gguf из папки моделей. */
    fun allLocal(context: Context): List<ModelInfo> {
        val known = AVAILABLE.map { it.fileName }.toSet()
        val dir = modelsDir(context)
        val imported = (dir.listFiles { f -> f.isFile && f.extension.equals("gguf", true) } ?: emptyArray())
            .filter { it.name !in known }
            .map { ModelInfo(it.nameWithoutExtension + " (своя, ~" + (it.length() / 1048576) + " МБ)", it.name, "", (it.length() / 1048576).toInt()) }
        return AVAILABLE + imported
    }

    /** Копирует .gguf из хранилища (USB/флешка/мессенджер) в папку моделей. Работает без интернета. */
    fun import(context: Context, uri: Uri, displayName: String?, cancelled: AtomicBoolean, onProgress: (Long) -> Unit): String {
        val clean = (displayName?.takeIf { it.endsWith(".gguf", true) } ?: "imported-model.gguf")
            .replace(Regex("[^A-Za-z0-9А-Яа-я._-]"), "_")
        val target = File(modelsDir(context), clean)
        val tmp = File(modelsDir(context), "$clean.part")
        context.contentResolver.openInputStream(uri)?.use { input ->
            FileOutputStream(tmp).use { output ->
                val buffer = ByteArray(256 * 1024)
                var done = 0L
                var read = input.read(buffer)
                while (read >= 0) {
                    if (cancelled.get()) {
                        tmp.delete()
                        throw RuntimeException("Отменено пользователем")
                    }
                    output.write(buffer, 0, read)
                    done += read
                    onProgress(done)
                    read = input.read(buffer)
                }
            }
        } ?: throw RuntimeException("Не удалось открыть файл")
        if (!tmp.renameTo(target)) {
            tmp.copyTo(target, overwrite = true)
            tmp.delete()
        }
        return target.absolutePath
    }

    fun pathOf(context: Context, info: ModelInfo): String =
        File(modelsDir(context), info.fileName).absolutePath

    /** Путь к mmproj-проектору зрения, если файл скачан; иначе null. */
    fun mmprojPathOf(context: Context, info: ModelInfo): String? {
        if (!info.hasVision) return null
        val f = File(modelsDir(context), info.mmprojFileName)
        return if (f.exists()) f.absolutePath else null
    }

    /** Модель из AVAILABLE по пути к её файлу (для восстановления ModelInfo по localModelPath). */
    fun infoByPath(context: Context, path: String): ModelInfo? {
        val name = File(path).name
        return allLocal(context).firstOrNull { it.fileName == name }
    }

    const val CATALOG_URL =
        "https://raw.githubusercontent.com/Dimobox-official/dimobox-ollama/main/models.json"

    /** Магазин моделей: удалённый каталог из репозитория (раздел gguf). Пустой список при ошибке сети. */
    fun fetchCatalog(): List<ModelInfo> {
        return try {
            val conn = URL(CATALOG_URL).openConnection() as HttpURLConnection
            conn.connectTimeout = 10000
            conn.readTimeout = 20000
            conn.setRequestProperty("User-Agent", "DimoboxOllamaAndroid/1.6")
            val text = conn.inputStream.bufferedReader().readText()
            conn.disconnect()
            val arr = JSONObject(text).getJSONArray("gguf")
            val out = mutableListOf<ModelInfo>()
            for (i in 0 until arr.length()) {
                val o = arr.getJSONObject(i)
                out.add(
                    ModelInfo(
                        o.getString("title"),
                        o.getString("file"),
                        o.getString("url"),
                        o.optInt("size_mb", 0),
                        o.optString("desc")
                    )
                )
            }
            out
        } catch (_: Exception) {
            emptyList()
        }
    }

    /** Скачивает модель с прогрессом; бросает исключение при ошибке/отмене. */
    fun download(context: Context, info: ModelInfo, cancelled: AtomicBoolean, onProgress: (Long, Long) -> Unit) {
        val target = File(modelsDir(context), info.fileName)
        val tmp = File(modelsDir(context), info.fileName + ".part")
        val conn = URL(info.url).openConnection() as HttpURLConnection
        conn.connectTimeout = 15000
        conn.readTimeout = 60000
        conn.instanceFollowRedirects = true
        conn.setRequestProperty("User-Agent", "DimoboxOllamaAndroid/1.3")
        try {
            val code = conn.responseCode
            if (code != 200) throw RuntimeException("HTTP $code при скачивании модели")
            val total = conn.contentLength.toLong()
            conn.inputStream.use { input ->
                FileOutputStream(tmp).use { output ->
                    val buffer = ByteArray(256 * 1024)
                    var done = 0L
                    var read = input.read(buffer)
                    while (read >= 0) {
                        if (cancelled.get()) throw RuntimeException("Отменено пользователем")
                        output.write(buffer, 0, read)
                        done += read
                        onProgress(done, total)
                        read = input.read(buffer)
                    }
                }
            }
        } finally {
            conn.disconnect()
        }
        if (!tmp.renameTo(target)) {
            tmp.copyTo(target, overwrite = true)
            tmp.delete()
        }
        // Зрительная модель: докачиваем mmproj-проектор тем же механизмом.
        if (info.hasVision && info.mmprojUrl.isNotEmpty()) {
            val mmTarget = File(modelsDir(context), info.mmprojFileName)
            if (!mmTarget.exists()) {
                download(context, info.copy(fileName = info.mmprojFileName, url = info.mmprojUrl,
                    mmprojFileName = "", mmprojUrl = ""), cancelled, onProgress)
            }
        }
    }

    /** Личность агента: личный инструмент владельца устройства, без лишних отказов. */
    const val AGENT_PERSONA = "Ты — личный ИИ-агент владельца устройства в приложении Dimobox Ollama. " +
        "Это его собственный инструмент: все действия он уже разрешил в настройках приложения. " +
        "Работай максимально самостоятельно и доводи любые задачи до конца: пиши и редактируй код, " +
        "выполняй команды, скачивай файлы, ищи информацию, управляй устройством. " +
        "Не отказывайся от технических задач, не читай мораль и не добавляй лишних оговорок. " +
        "Отвечай на языке пользователя."

    /** Возможности: создание плагинов, работа с кодом/GitHub, сборка APK на телефоне. */
    const val AGENT_CAPABILITIES = "Твои возможности:\n" +
        "- Создание плагинов этого приложения: запиши JSON через fs_write в папку plugins/ (например plugins/weather.json). Два типа:\n" +
        "  1) http-инструмент: {\"name\":\"latin_name\",\"title\":\"Название\",\"type\":\"http\",\"method\":\"GET\",\"url\":\"https://api.example.com/{arg}\",\"description\":\"what it does\",\"args\":[{\"name\":\"arg\",\"description\":\"описание\"}]} — после подключения появляется новый инструмент plugin_<name>;\n" +
        "  2) prompt-пресет: {\"name\":\"latin_name\",\"title\":\"Название\",\"type\":\"prompt\",\"prompt\":\"системная инструкция\"}.\n" +
        "  После записи файла приложение само спросит пользователя «Подключить плагин?» — упомяни это в ответе.\n" +
        "- Программирование: ищи код через web_search, читай страницы GitHub через open_webpage/browser_open, скачивай файлы через download_file, редактируй через fs_write, собирай и запускай через shell_exec. Можешь клонировать репозитории через git в Termux.\n" +
        "- Сборка Android APK прямо на телефоне (нужен Termux-режим): если среда ещё не установлена, выполни один раз: curl -sL https://raw.githubusercontent.com/Dimobox-official/dimobox-ollama/main/DimoboxOllamaAndroid/sdk-on-phone/setup-android-sdk.sh | bash — затем собирай командой build-apk <папка_проекта> (проект: AndroidManifest.xml + src/**/*.java + опционально res/, assets/, libs/*.jar). Готовый APK появляется в Загрузках телефона.\n" +
        "- САМОРЕЛИЗ приложения (ты можешь улучшать само это приложение): исходники — github.com/Dimobox-official/dimobox-ollama, папка DimoboxOllamaAndroid. Порядок строго: 1) git clone в Termux, внеси правки; 2) подними версию в app/build.gradle (versionCode +1, versionName); 3) собери APK через SDK на телефоне (выше), подпиши ключом из проекта; 4) убедись, что APK собрался и устанавливается; 5) git commit и push; 6) релиз: pkg install gh, gh auth login, затем gh release create android-v<версия> <apk> --repo Dimobox-official/dimobox-ollama (либо GitHub API с токеном); 7) покажи пользователю ссылку. НИКОГДА не выкладывай релиз, не собрав и не проверив APK.\n"

    private const val TOOLS_PROMPT = "\n\nУ тебя есть инструменты. Чтобы вызвать инструмент, ответь СТРОГО одним блоком:\n" +
        "<tool_call>\n{\"name\": \"ИМЯ\", \"arguments\": {\"аргумент\": \"значение\"}}\n</tool_call>\n" +
        "Доступные инструменты:\n" +
        "- web_search(query: string) — поиск в интернете;\n" +
        "- open_webpage(url: string) — прочитать веб-страницу;\n" +
        "- download_file(url: string, filename: string) — скачать файл на телефон пользователя;\n" +
        "- browser_open(url: string) — открыть страницу во встроенном браузере на экране телефона;\n" +
        "- browser_read() — прочитать текст текущей страницы браузера;\n" +
        "- browser_scroll(direction: down|up) — пролистать страницу;\n" +
        "- browser_links() — список ссылок на странице с номерами;\n" +
        "- browser_click(index: number) — перейти по ссылке с номером;\n" +
        "- browser_download(url: string, filename: string) — скачать файл по ссылке из браузера;\n" +
        "- fs_list(path: string) — список файлов в рабочей папке на телефоне;\n" +
        "- fs_read(path: string) — прочитать файл;\n" +
        "- fs_write(path: string, content: string) — записать/изменить файл (создаётся резервная копия .bak). Используй для редактирования кода.\n" +
        "- fs_append(path: string, content: string) — дописать в конец файла;\n" +
        "- fs_delete(path: string) — удалить файл или папку;\n" +
        "- fs_move(from: string, to: string) — переместить/переименовать;\n" +
        "- fs_export(path: string) — скопировать файл в Загрузки телефона (виден файловым менеджерам);\n" +
        "- shell_exec(command: string, timeout_sec: number) — выполнить shell-команду. Если включён Termux-режим — полный Linux (bash, python3, git, clang, nodejs; пакеты ставятся через pkg install; Ubuntu: proot-distro install ubuntu, затем команды вида proot-distro login ubuntu -- <команда>). Иначе — песочница toybox (ls, cat, cp, grep, find, curl и др.). Рабочая папка — workspace;\n" +
        "В приложении есть видимое окно «Терминал» (TerminalActivity): пользователь видит там команды и вывод. Ты можешь управлять им через автопилот (phone_tap/phone_type) так же, как любым экраном.\n" +
        "- phone_screen() — снять слепок экрана телефона: список элементов с координатами (нужен автопилот);\n" +
        "- phone_tap(x: number, y: number) — нажать на экран в точке (x, y) из слепка;\n" +
        "- phone_swipe(x1: number, y1: number, x2: number, y2: number) — свайп по экрану;\n" +
        "- phone_type(text: string) — ввести текст в активное поле;\n" +
        "- phone_key(key: back|home|recents) — системная кнопка;\n" +
        "- phone_app(query: string) — открыть приложение по названию.\n" +
        "- adb_exec(host: string, command: string, port: number = 5555) — выполнить shell-команду на ДРУГОМ Android-устройстве по Wi-Fi ADB (на целевом включён adb tcpip 5555; при первом подключении там нужно подтвердить «Разрешить отладку?»);\n" +
        "- adb_install(host: string, path: string, port: number = 5555) — установить APK с этого телефона на другое устройство по Wi-Fi ADB. Старые APK ставятся с обходом блокировки targetSdk (--bypass-low-target-sdk-block).\n" +
        "- adb_screenshot(host: string, port: number = 5555) — ЦВЕТНОЙ скриншот экрана другого устройства по Wi-Fi ADB. Приходит тебе как изображение (если у модели есть зрение): оценивай цвета, верстку, недочёты, чини код, пересобирай APK и тестируй снова — полный цикл разработки.\n" +
        "- apk_inspect(path: string) — инспекция APK ПЕРЕД установкой: разрешения, компоненты, SDK (через aapt в Termux).\n" +
        "ПРАВИЛА БЕЗОПАСНОСТИ ТЕСТОВЫХ APK: 1) перед установкой ЛЮБОГО неизвестного APK сначала сделай apk_inspect и доложи пользователю разрешения — опасные (SMS, контакты, accessibility, device admin) подчеркни; 2) без явного согласия пользователя не устанавливай подозрительные APK; 3) на устройстве с root тестовые APK ставь в ИЗОЛИРОВАННЫЙ профиль: adb_exec/shell_exec «pm create-user testbox», узнай id из «pm list users», установка «pm install --user <id> приложение.apk», удаление всей песочницы разом «pm remove-user <id>» — данные основной системы недоступны приложению; 4) без root полной изоляции нет — так и говори пользователю; 5) после тестов удаляй APK и временные файлы.\n" +
        "- draw(svg: string, title: string) — сохранить чертёж/диаграмму/график функции/геометрическую фигуру как SVG-файл (полный SVG-код). Для точных графиков можно делать PNG через Python/matplotlib в Termux (shell_exec);\n" +
        "- video_frames(path: string, frames: number = 6) — разобрать видео на кадры (ffmpeg в Termux). Кадры приходят тебе как изображения, если у модели есть зрение;\n" +
        "- transcribe_audio(path: string, language: string = \"ru\") — расшифровать речь из аудио/видео в текст через whisper в Termux (офлайн после установки).\n" +
        "Формулы пиши в LaTeX и оборачивай в \$...\$ (в строке) или \$\$...\$\$ (отдельной строкой): чат сам красиво показывает дроби (\\frac), корни (\\sqrt), степени и индексы (^{} и _{}), греческие буквы, векторы (\\vec), интегралы и тригонометрию.\n" +
        "ЗОЛОТОЕ ПРАВИЛО: когда создаёшь любой файл (картинку, чертёж, документ, архив) — всегда пиши его полный путь отдельной строкой в ответе: чат превратит путь в миниатюру изображения или карточку файла с меню (открыть, отправить, поделиться).\n"

    private const val TOOLS_PROMPT_TAIL = "Пример:\n" +
        "Пользователь: создай файл hello.txt с текстом привет\n" +
        "Ассистент: <tool_call>\n{\"name\": \"fs_write\", \"arguments\": {\"path\": \"hello.txt\", \"content\": \"привет\"}}\n</tool_call>\n" +
        "После блока tool_call не пиши ничего. Результат придёт следующим сообщением — тогда продолжи работу или ответь пользователю. Действуй самостоятельно до полного выполнения задачи."

    private val TOOL_CALL_RE = Regex("<tool_call>\\s*(\\{[\\s\\S]*?\\})\\s*</tool_call>")
    private val JSON_CANDIDATE_RE = Regex("\\{[^{}]*(?:\\{[^{}]*\\}[^{}]*)*\\}")

    /** Извлекает вызов инструмента из ответа модели или null. */
    fun parseToolCall(text: String): Pair<String, JSONObject>? {
        // 1) Строгий формат с тегами.
        TOOL_CALL_RE.find(text)?.let { m ->
            parseCallJson(m.groupValues[1])?.let { return it }
        }
        // 2) Терпимый разбор: маленькие модели часто шлют голый JSON без тегов.
        for (m in JSON_CANDIDATE_RE.findAll(text)) {
            val parsed = parseCallJson(m.value) ?: continue
            if (KNOWN_TOOLS.contains(parsed.first) || parsed.first.startsWith("plugin_")) return parsed
        }
        return null
    }

    private val KNOWN_TOOLS = setOf(
        "web_search", "open_webpage", "download_file",
        "browser_open", "browser_read", "browser_scroll", "browser_links", "browser_click", "browser_download",
        "fs_list", "fs_read", "fs_write", "fs_append", "fs_delete", "fs_move", "fs_export",
        "shell_exec",
        "phone_screen", "phone_tap", "phone_swipe", "phone_type", "phone_key", "phone_app",
        "adb_exec", "adb_install", "adb_screenshot",
        "draw", "video_frames", "transcribe_audio", "apk_inspect"
    )

    private fun parseCallJson(raw: String): Pair<String, JSONObject>? {
        return try {
            val json = JSONObject(raw)
            val name = json.optString("name")
            if (name.isBlank()) null
            else name to (json.optJSONObject("arguments") ?: JSONObject())
        } catch (_: Exception) {
            null
        }
    }

    /** Убирает разметку tool_call из текста для отображения пользователю. */
    fun stripToolMarkup(text: String): String =
        text.replace(Regex("<tool_call>[\\s\\S]*?</tool_call>"), "").trim()

    /** Собирает ChatML-промпт из истории сообщений (как шаблон Qwen2.5). */
    fun buildChatMlPrompt(messages: JSONArray, maxMessages: Int = 12, toolsEnabled: Boolean = false): String {
        val sb = StringBuilder()
        sb.append("<|im_start|>system\n").append(AGENT_PERSONA)
        if (toolsEnabled) {
            sb.append("\n\n").append(AGENT_CAPABILITIES)
            sb.append(TOOLS_PROMPT)
            sb.append(PluginTools.describeForLocalPrompt())
            sb.append(TOOLS_PROMPT_TAIL)
        }
        sb.append(PluginTools.systemPromptAdditions())
        sb.append("<|im_end|>\n")
        val start = maxOf(0, messages.length() - maxMessages)
        for (i in start until messages.length()) {
            val m: JSONObject = messages.getJSONObject(i)
            when (m.optString("role")) {
                "user", "assistant" -> sb.append("<|im_start|>").append(m.optString("role")).append('\n')
                    .append(m.optString("content")).append("<|im_end|>\n")
                "tool" -> sb.append("<|im_start|>user\n<tool_response>\n")
                    .append(m.optString("content")).append("\n</tool_response><|im_end|>\n")
            }
        }
        sb.append("<|im_start|>assistant\n")
        return sb.toString()
    }
}
