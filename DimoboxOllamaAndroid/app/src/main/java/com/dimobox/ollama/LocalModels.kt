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

    /** Шаблоны разметки диалога: у каждого семейства моделей свой формат. */
    const val TEMPLATE_CHATML = "chatml"
    const val TEMPLATE_QWEN3 = "qwen3"
    const val TEMPLATE_GEMMA = "gemma"
    const val TEMPLATE_LLAMA3 = "llama3"
    const val TEMPLATE_PHI3 = "phi3"
    const val TEMPLATE_SMOLVLM = "smolvlm"

    /** Место изображения для mtmd (совпадает с mtmd_default_marker в llama.cpp). */
    const val MEDIA_MARKER = "<__media__>"

    data class ModelInfo(val title: String, val fileName: String, val url: String, val sizeMb: Int, val desc: String = "",
                         val mmprojFileName: String = "", val mmprojUrl: String = "",
                         val template: String = TEMPLATE_CHATML) {
        val hasVision: Boolean get() = mmprojFileName.isNotEmpty()
    }

    private const val HF = "https://huggingface.co"

    private fun hf(repo: String, file: String) = "$HF/$repo/resolve/main/$file"

    /**
     * Встроенный каталог. Все ссылки проверены HEAD-запросом: ответ 200 и реальный размер файла.
     * Сначала идут модели со зрением, затем текстовые — от лёгких к тяжёлым.
     */
    val AVAILABLE = listOf(
        // ---------- Со зрением (качается ещё и mmproj-проектор) ----------
        ModelInfo(
            "Qwen2.5-VL 3B — зрение + код, 1,8 ГБ + проектор 0,8 ГБ",
            "qwen2.5-vl-3b-instruct-q4_k_m.gguf",
            hf("ggml-org/Qwen2.5-VL-3B-Instruct-GGUF", "Qwen2.5-VL-3B-Instruct-Q4_K_M.gguf"),
            1840,
            "Видит фото, скриншоты и интерфейсы, понимает русский и код. Агент: хороший. Зрение: да. Лучший выбор при 8 ГБ ОЗУ.",
            "mmproj-qwen2.5-vl-3b-q8_0.gguf",
            hf("ggml-org/Qwen2.5-VL-3B-Instruct-GGUF", "mmproj-Qwen2.5-VL-3B-Instruct-Q8_0.gguf")
        ),
        ModelInfo(
            "Qwen2-VL 2B — лёгкое зрение, 0,9 ГБ + проектор 0,7 ГБ",
            "qwen2-vl-2b-instruct-q4_k_m.gguf",
            hf("ggml-org/Qwen2-VL-2B-Instruct-GGUF", "Qwen2-VL-2B-Instruct-Q4_K_M.gguf"),
            940,
            "Читает скриншоты и фото, отвечает проще, чем 3B, но заметно быстрее. Зрение: да. Для 6 ГБ ОЗУ.",
            "mmproj-qwen2-vl-2b-q8_0.gguf",
            hf("ggml-org/Qwen2-VL-2B-Instruct-GGUF", "mmproj-Qwen2-VL-2B-Instruct-Q8_0.gguf")
        ),
        ModelInfo(
            "Gemma 3 4B — зрение + текст, 2,4 ГБ + проектор 0,8 ГБ",
            "gemma-3-4b-it-q4_k_m.gguf",
            hf("ggml-org/gemma-3-4b-it-GGUF", "gemma-3-4b-it-Q4_K_M.gguf"),
            2374,
            "Google Gemma 3: аккуратный русский, хорошее зрение, длинный контекст. Зрение: да. Нужно ~6 ГБ свободной ОЗУ.",
            "mmproj-gemma-3-4b-f16.gguf",
            hf("ggml-org/gemma-3-4b-it-GGUF", "mmproj-model-f16.gguf"),
            TEMPLATE_GEMMA
        ),
        ModelInfo(
            "SmolVLM 500M — мини-зрение, 0,4 ГБ + проектор 0,1 ГБ",
            "smolvlm-500m-instruct-q8_0.gguf",
            hf("ggml-org/SmolVLM-500M-Instruct-GGUF", "SmolVLM-500M-Instruct-Q8_0.gguf"),
            417,
            "Самая маленькая зрительная: опишет картинку и прочитает крупный текст. Сложные вопросы ей не по силам. Для 3 ГБ ОЗУ.",
            "mmproj-smolvlm-500m-q8_0.gguf",
            hf("ggml-org/SmolVLM-500M-Instruct-GGUF", "mmproj-SmolVLM-500M-Instruct-Q8_0.gguf"),
            TEMPLATE_SMOLVLM
        ),
        ModelInfo(
            "Qwen2.5-VL 7B — максимум зрения, 4,5 ГБ + проектор 1,3 ГБ",
            "qwen2.5-vl-7b-instruct-q4_k_m.gguf",
            hf("ggml-org/Qwen2.5-VL-7B-Instruct-GGUF", "Qwen2.5-VL-7B-Instruct-Q4_K_M.gguf"),
            4466,
            "Только для флагманов с 12+ ГБ ОЗУ: точнее разбирает скриншоты, таблицы и код, но отвечает медленнее. Зрение: да.",
            "mmproj-qwen2.5-vl-7b-f16.gguf",
            hf("ggml-org/Qwen2.5-VL-7B-Instruct-GGUF", "mmproj-Qwen2.5-VL-7B-Instruct-f16.gguf")
        ),
        // ---------- Текстовые ----------
        ModelInfo(
            "Qwen2.5 0.5B Instruct — самая быстрая, 0,5 ГБ",
            "qwen2.5-0.5b-instruct-q4_k_m.gguf",
            hf("Qwen/Qwen2.5-0.5B-Instruct-GGUF", "qwen2.5-0.5b-instruct-q4_k_m.gguf"),
            469,
            "Мгновенные ответы на слабых телефонах. Агент с инструментами: базовый. Зрение: нет."
        ),
        ModelInfo(
            "Qwen2.5 1.5B Instruct — баланс, 1,1 ГБ",
            "qwen2.5-1.5b-instruct-q4_k_m.gguf",
            hf("Qwen/Qwen2.5-1.5B-Instruct-GGUF", "qwen2.5-1.5b-instruct-q4_k_m.gguf"),
            1066,
            "Быстрая и толковая: файлы, браузер, простые цепочки действий. Зрение: нет."
        ),
        ModelInfo(
            "Qwen2.5 3B Instruct — лучший агент, 2,0 ГБ",
            "qwen2.5-3b-instruct-q4_k_m.gguf",
            hf("Qwen/Qwen2.5-3B-Instruct-GGUF", "qwen2.5-3b-instruct-q4_k_m.gguf"),
            2007,
            "Самый надёжный вызов инструментов на телефоне: файлы, shell, браузер, плагины. Зрение: нет. Нужно ~3 ГБ ОЗУ."
        ),
        ModelInfo(
            "Qwen2.5 Coder 1.5B — код, 1,1 ГБ",
            "qwen2.5-coder-1.5b-instruct-q4_k_m.gguf",
            hf("Qwen/Qwen2.5-Coder-1.5B-Instruct-GGUF", "qwen2.5-coder-1.5b-instruct-q4_k_m.gguf"),
            1066,
            "Специализация на программировании: правки файлов, объяснение кода. Зрение: нет."
        ),
        ModelInfo(
            "Qwen2.5 Coder 3B — код, 2,0 ГБ",
            "qwen2.5-coder-3b-instruct-q4_k_m.gguf",
            hf("Qwen/Qwen2.5-Coder-3B-Instruct-GGUF", "qwen2.5-coder-3b-instruct-q4_k_m.gguf"),
            2007,
            "Заметно точнее в коде, чем 1.5B, и хорошо дружит с инструментами. Зрение: нет."
        ),
        ModelInfo(
            "Qwen3 1.7B — новое поколение, 1,1 ГБ",
            "qwen3-1.7b-q4_k_m.gguf",
            hf("unsloth/Qwen3-1.7B-GGUF", "Qwen3-1.7B-Q4_K_M.gguf"),
            1056,
            "Qwen3 с отключённым режимом размышлений: быстрые ответы и неплохой агент. Зрение: нет.",
            "", "", TEMPLATE_QWEN3
        ),
        ModelInfo(
            "Qwen3 4B — умнее, 2,4 ГБ",
            "qwen3-4b-q4_k_m.gguf",
            hf("unsloth/Qwen3-4B-GGUF", "Qwen3-4B-Q4_K_M.gguf"),
            2382,
            "Заметный прирост в рассуждениях и коде, размышления отключены для скорости. Зрение: нет.",
            "", "", TEMPLATE_QWEN3
        ),
        ModelInfo(
            "Llama 3.2 1B Instruct — быстрая, 0,8 ГБ",
            "llama-3.2-1b-instruct-q4_k_m.gguf",
            hf("bartowski/Llama-3.2-1B-Instruct-GGUF", "Llama-3.2-1B-Instruct-Q4_K_M.gguf"),
            770,
            "Лёгкая модель Meta: стабильные короткие ответы, простой агент. Русский слабее, чем у Qwen. Зрение: нет.",
            "", "", TEMPLATE_LLAMA3
        ),
        ModelInfo(
            "Llama 3.2 3B Instruct — аккуратная, 1,9 ГБ",
            "llama-3.2-3b-instruct-q4_k_m.gguf",
            hf("bartowski/Llama-3.2-3B-Instruct-GGUF", "Llama-3.2-3B-Instruct-Q4_K_M.gguf"),
            1926,
            "Ровные ответы без фантазий, хорошо держит инструкции. Зрение: нет.",
            "", "", TEMPLATE_LLAMA3
        ),
        ModelInfo(
            "Gemma 2 2B Instruct — мягкий стиль, 1,6 ГБ",
            "gemma-2-2b-it-q4_k_m.gguf",
            hf("bartowski/gemma-2-2b-it-GGUF", "gemma-2-2b-it-Q4_K_M.gguf"),
            1629,
            "Аккуратный русский и приятный стиль, но инструменты вызывает неохотно. Зрение: нет.",
            "", "", TEMPLATE_GEMMA
        ),
        ModelInfo(
            "Phi-3.5 mini Instruct — логика, 2,3 ГБ",
            "phi-3.5-mini-instruct-q4_k_m.gguf",
            hf("bartowski/Phi-3.5-mini-instruct-GGUF", "Phi-3.5-mini-instruct-Q4_K_M.gguf"),
            2282,
            "Microsoft Phi-3.5: сильна в логике, математике и коде на английском. Зрение: нет.",
            "", "", TEMPLATE_PHI3
        ),
        ModelInfo(
            "DeepSeek R1 Distill 1.5B — рассуждающая, 1,1 ГБ",
            "deepseek-r1-distill-qwen-1.5b-q4_k_m.gguf",
            hf("bartowski/DeepSeek-R1-Distill-Qwen-1.5B-GGUF", "DeepSeek-R1-Distill-Qwen-1.5B-Q4_K_M.gguf"),
            1066,
            "Думает шагами: математика, логика, разбор задач. Агент слабый — рассуждает вместо действий. Зрение: нет."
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
            .map {
                ModelInfo(
                    it.nameWithoutExtension + " (своя, ~" + (it.length() / 1048576) + " МБ)",
                    it.name,
                    "",
                    (it.length() / 1048576).toInt(),
                    "",
                    "",
                    "",
                    guessTemplate(it.name)
                )
            }
        return AVAILABLE + imported
    }

    /** Шаблон диалога для чужого .gguf — по имени файла; по умолчанию ChatML. */
    fun guessTemplate(fileName: String): String {
        val n = fileName.lowercase()
        return when {
            n.contains("gemma") -> TEMPLATE_GEMMA
            n.contains("llama-3") || n.contains("llama3") -> TEMPLATE_LLAMA3
            n.contains("phi-3") || n.contains("phi3") -> TEMPLATE_PHI3
            n.contains("smolvlm") -> TEMPLATE_SMOLVLM
            n.contains("qwen3") -> TEMPLATE_QWEN3
            else -> TEMPLATE_CHATML
        }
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
                val file = o.getString("file")
                out.add(
                    ModelInfo(
                        o.getString("title"),
                        file,
                        o.getString("url"),
                        o.optInt("size_mb", 0),
                        o.optString("desc"),
                        o.optString("mmproj_file"),
                        o.optString("mmproj_url"),
                        o.optString("template").ifBlank { guessTemplate(file) }
                    )
                )
            }
            out
        } catch (_: Exception) {
            emptyList()
        }
    }

    /**
     * Скачивает модель (и mmproj-проектор для зрительных) с прогрессом.
     * Файл пишется в .part, недокачанный хвост продолжается запросом Range, при обрыве — до трёх попыток.
     * Бросает исключение с понятным текстом при ошибке/отмене.
     */
    fun download(context: Context, info: ModelInfo, cancelled: AtomicBoolean,
                 onProgress: (Long, Long, String) -> Unit) {
        downloadFile(context, info.fileName, info.url, info.sizeMb.toLong(), info.title, cancelled, onProgress)
        // Зрительная модель: докачиваем mmproj-проектор тем же механизмом.
        if (info.hasVision && info.mmprojUrl.isNotEmpty()) {
            if (!File(modelsDir(context), info.mmprojFileName).exists()) {
                downloadFile(context, info.mmprojFileName, info.mmprojUrl, 0L,
                    "проектор зрения для " + info.title, cancelled, onProgress)
            }
        }
    }

    private fun downloadFile(context: Context, fileName: String, url: String, expectedMb: Long, label: String,
                             cancelled: AtomicBoolean, onProgress: (Long, Long, String) -> Unit) {
        val target = File(modelsDir(context), fileName)
        val tmp = File(modelsDir(context), "$fileName.part")
        var lastError = ""
        for (attempt in 1..3) {
            if (cancelled.get()) { tmp.delete(); throw RuntimeException("Скачивание отменено") }
            val offset = if (tmp.exists()) tmp.length() else 0L
            val conn = URL(url).openConnection() as HttpURLConnection
            try {
                conn.connectTimeout = 20000
                conn.readTimeout = 90000
                conn.instanceFollowRedirects = true
                conn.setRequestProperty("User-Agent", "DimoboxOllamaAndroid/1.13")
                if (offset > 0) conn.setRequestProperty("Range", "bytes=$offset-")
                val code = conn.responseCode
                if (code != 200 && code != 206) {
                    // 4xx — ссылка битая или файл удалён: повторять бессмысленно.
                    tmp.delete()
                    throw RuntimeException("HTTP $code: ссылка недоступна ($fileName). Проверьте каталог моделей.")
                }
                val append = code == 206 && offset > 0
                val length = conn.contentLength.toLong()
                val total = if (append) offset + length else length
                FileOutputStream(tmp, append).use { output ->
                    conn.inputStream.use { input ->
                        val buffer = ByteArray(512 * 1024)
                        var done = if (append) offset else 0L
                        var read = input.read(buffer)
                        while (read >= 0) {
                            if (cancelled.get()) throw RuntimeException("Скачивание отменено")
                            output.write(buffer, 0, read)
                            done += read
                            onProgress(done, if (total > 0) total else expectedMb * 1048576L, label)
                            read = input.read(buffer)
                        }
                    }
                }
                if (total > 0 && tmp.length() < total) throw RuntimeException("соединение прервано")
                if (!tmp.renameTo(target)) {
                    tmp.copyTo(target, overwrite = true)
                    tmp.delete()
                }
                return
            } catch (e: Exception) {
                lastError = e.message ?: e.javaClass.simpleName
                if (cancelled.get()) { tmp.delete(); throw RuntimeException("Скачивание отменено") }
                if (lastError.startsWith("HTTP ")) throw RuntimeException(lastError)
                Thread.sleep(1500L * attempt)
            } finally {
                conn.disconnect()
            }
        }
        tmp.delete()
        throw RuntimeException("Не удалось скачать $fileName: $lastError")
    }

    /** Сколько байт нужно свободно, чтобы скачать модель целиком (с запасом на .part). */
    fun requiredBytes(info: ModelInfo): Long =
        (info.sizeMb.toLong() * 1048576L) + if (info.hasVision) 1400L * 1048576L else 0L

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

    /** Системная часть промпта: личность агента + описание инструментов. */
    private fun systemText(toolsEnabled: Boolean): String {
        val sb = StringBuilder(AGENT_PERSONA)
        if (toolsEnabled) {
            sb.append("\n\n").append(AGENT_CAPABILITIES)
            sb.append(TOOLS_PROMPT)
            sb.append(PluginTools.describeForLocalPrompt())
            sb.append(TOOLS_PROMPT_TAIL)
        }
        sb.append(PluginTools.systemPromptAdditions())
        return sb.toString()
    }

    /** Собирает ChatML-промпт из истории сообщений (как шаблон Qwen2.5). */
    fun buildChatMlPrompt(messages: JSONArray, maxMessages: Int = 12, toolsEnabled: Boolean = false): String =
        buildPrompt(messages, maxMessages, toolsEnabled, TEMPLATE_CHATML, false)

    /**
     * Промпт под конкретное семейство моделей. withImage вставляет маркер картинки
     * в последнее сообщение пользователя (так его видит mtmd).
     */
    fun buildPrompt(messages: JSONArray, maxMessages: Int = 12, toolsEnabled: Boolean = false,
                    template: String = TEMPLATE_CHATML, withImage: Boolean = false,
                    instructions: String? = null, hasAttachments: Boolean = withImage,
                    projectData: String = "", attachments: String = "", currentUser: JSONObject? = null): String {
        val base = instructions ?: buildString {
            append(if (withImage) IMAGE_ASSISTANT else "You are Dimobox. Answer in the user’s language.")
            if (toolsEnabled) append("\n\n").append(OllamaApi.agentInstructions())
            if (!withImage) append(PluginTools.systemPromptAdditions())
        }
        val system = when {
            !withImage && template == TEMPLATE_SMOLVLM -> instructions ?: "Answer briefly in the user's language."
            !hasAttachments || !withImage -> base + "\n\n" + Attachments.NO_CURRENT_FILES
            else -> base
        }
        var start = maxOf(0, messages.length() - maxMessages)
        // Начинаем с сообщения пользователя: иначе первый ход будет репликой ассистента.
        while (start < messages.length() - 1 && messages.getJSONObject(start).optString("role") !in
            listOf("user", "tool")) start++
        val items = (start until messages.length()).map { messages.getJSONObject(it) }.filterNot { it.optBoolean("local_only") }
            .map { message ->
                val isLatestUser = message === messages.optJSONObject(messages.length() - 1)
                if (message.optString("role") == "user" &&
                    ((isLatestUser && projectData.isNotBlank()) || (message === currentUser && attachments.isNotEmpty()))) {
                    val content = message.optString("content") + (if (message === currentUser) attachments else "") +
                        (if (isLatestUser && projectData.isNotBlank()) "\n\n[Selected project data]\n" + projectData else "")
                    JSONObject(message.toString()).put("content", content)
                } else message
            }
        val sb = StringBuilder()
        when (template) {
            TEMPLATE_GEMMA -> {
                // Gemma не знает системной роли: инструкции кладём в первый ход пользователя,
                // а соседние реплики одного говорящего склеиваем — turn'ы должны чередоваться.
                val turns = ArrayList<Pair<String, String>>()
                fun addTurn(speaker: String, text: String) {
                    if (text.isBlank()) return
                    val last = turns.lastOrNull()
                    if (last != null && last.first == speaker) turns[turns.size - 1] = speaker to (last.second + "\n\n" + text)
                    else turns.add(speaker to text)
                }
                var systemInjected = false
                for (m in items) {
                    when (m.optString("role")) {
                        "user" -> {
                            val body = withMedia(m.optString("content"), withImage && m === items.last())
                            if (systemInjected) addTurn("user", body)
                            else { addTurn("user", system + "\n\n" + body); systemInjected = true }
                        }
                        "assistant" -> addTurn("model", m.optString("content"))
                        "tool" -> addTurn("user", "Результат инструмента:\n" + m.optString("content"))
                    }
                }
                if (!systemInjected) addTurn("user", system)
                for (t in turns) sb.append("<start_of_turn>").append(t.first).append('\n')
                    .append(t.second).append("<end_of_turn>\n")
                sb.append("<start_of_turn>model\n")
            }
            TEMPLATE_LLAMA3 -> {
                sb.append("<|start_header_id|>system<|end_header_id|>\n\n").append(system).append("<|eot_id|>")
                for (m in items) {
                    val role = m.optString("role")
                    val content = m.optString("content")
                    if (role == "assistant") {
                        sb.append("<|start_header_id|>assistant<|end_header_id|>\n\n").append(content).append("<|eot_id|>")
                    } else {
                        val body = if (role == "tool") "Результат инструмента:\n$content" else content
                        sb.append("<|start_header_id|>user<|end_header_id|>\n\n")
                            .append(withMedia(body, withImage && m === items.last())).append("<|eot_id|>")
                    }
                }
                sb.append("<|start_header_id|>assistant<|end_header_id|>\n\n")
            }
            TEMPLATE_PHI3 -> {
                sb.append("<|system|>\n").append(system).append("<|end|>\n")
                for (m in items) {
                    val role = m.optString("role")
                    val content = m.optString("content")
                    if (role == "assistant") {
                        sb.append("<|assistant|>\n").append(content).append("<|end|>\n")
                    } else {
                        val body = if (role == "tool") "Результат инструмента:\n$content" else content
                        sb.append("<|user|>\n").append(withMedia(body, withImage && m === items.last())).append("<|end|>\n")
                    }
                }
                sb.append("<|assistant|>\n")
            }
            TEMPLATE_SMOLVLM -> {
                // SmolVLM uses a single start token followed by all turns.
                sb.append("<|im_start|>")
                var first = true
                for (m in items) {
                    val role = m.optString("role")
                    val content = m.optString("content")
                    if (role == "assistant") {
                        sb.append("Assistant: ").append(content).append("<end_of_utterance>\n")
                    } else {
                        val body = if (role == "tool") "Результат инструмента:\n$content" else content
                        val hasImage = withImage && m === items.last()
                        sb.append(if (hasImage) "User:" else "User: ")
                        if (hasImage) sb.append(MEDIA_MARKER).append('\n')
                        if (first) { sb.append(system).append("\n\n"); first = false }
                        sb.append(body).append("<end_of_utterance>\n")
                    }
                }
                sb.append("Assistant:")
            }
            else -> {
                sb.append("<|im_start|>system\n").append(system).append("<|im_end|>\n")
                for (m in items) {
                    val role = m.optString("role")
                    val content = m.optString("content")
                    when (role) {
                        "user", "assistant" -> {
                            sb.append("<|im_start|>").append(role).append('\n')
                                .append(withMedia(content, withImage && m === items.last())).append("<|im_end|>\n")
                        }
                        "tool" -> sb.append("<|im_start|>user\n<tool_response>\n")
                            .append(content).append("\n</tool_response><|im_end|>\n")
                    }
                }
                sb.append("<|im_start|>assistant\n")
            }
        }
        return sb.toString()
    }

    const val IMAGE_ASSISTANT = "Answer the user’s question using the attached image. " +
        "Respond in the user’s language. Describe what you can actually see. " +
        "Provide code only when the user explicitly asks for code."

    private fun withMedia(content: String, addImage: Boolean): String =
        if (addImage) MEDIA_MARKER + "\n" + content else content
}
