package com.dimobox.ollama

import android.content.Context
import java.io.File
import java.io.InputStream
import java.net.HttpURLConnection
import java.net.URI
import java.util.UUID
import org.json.JSONArray
import org.json.JSONObject

object QuickActions {
    const val NAME = "quick_action"
    const val OPEN = "open_page"
    const val DOWNLOAD = "download"
    const val SAVE = "save_text"
    val operations = listOf(OPEN, DOWNLOAD, SAVE)
    val accessModes = listOf("ask", "always", "deny")
    private const val LIMIT = 32L * 1024 * 1024
    private const val MAX_ACTIONS = 20
    private val filenameInvalid = Regex("""[\\/:*?"<>|\p{Cc}]""")
    private val request = Regex("""(?iu)(?:создай|сделай|добавь|create|make|add).{0,80}(?:кнопк[уаи]|button|shortcut)""")
    const val PROPOSAL_PROMPT =
        "Propose a reusable button for the requested action. Return one JSON object with string fields " +
            "title, operation, value and filename. Operations: open_page and download use an HTTPS URL; " +
            "save_text uses literal text. Filename can be empty. Copy any user-supplied URL exactly. " +
            "Use straight double quotes for JSON. Choose download for a download request. Do not execute the action."

    fun requested(text: String): Boolean = request.containsMatchIn(text)

    fun parseReply(text: String, requestText: String): JSONObject {
        val start = text.indexOf('{')
        val end = text.lastIndexOf('}')
        require(start >= 0 && end > start) { "Модель не вернула описание кнопки." }
        val raw = text.substring(start, end + 1)
        val result = try {
            JSONObject(raw)
        } catch (_: org.json.JSONException) {
            runCatching { JSONObject(raw.replace('“', '"').replace('”', '"')) }
                .getOrElse { throw IllegalArgumentException("Модель вернула некорректное описание кнопки.") }
        }
        val userUrl = Regex("""https://[^\s<>"\]]+""", RegexOption.IGNORE_CASE)
            .find(requestText)?.value?.trimEnd('.', ',', ';', '!', ')', '`')
        if (userUrl != null) {
            val words = requestText.replace(userUrl, "")
            when {
                Regex("""(?iu)скача|загрузить|\bdownload\b""").containsMatchIn(words) ->
                    result.put("operation", DOWNLOAD).put("value", userUrl)
                Regex("""(?iu)откры|\bopen\b""").containsMatchIn(words) ->
                    result.put("operation", OPEN).put("value", userUrl)
            }
        }
        return result
    }
    val plugin = PluginTools.Plugin(
        NAME, "Быстрые действия",
        "Propose a reusable Android button only when the user asks for one. The user approves it before it can run.",
        "builtin", "", "", "", "", listOf(
            PluginTools.Arg("title", "Button label"),
            PluginTools.Arg("operation", "open_page, download, or save_text"),
            PluginTools.Arg("value", "HTTPS URL for open_page or download; literal text for save_text"),
            PluginTools.Arg("filename", "Suggested name for the save dialog, or empty")
        )
    )

    data class Shortcut(val id: String, val title: String, val operation: String, val value: String, val filename: String) {
        fun toJson(): JSONObject = JSONObject().put("id", id).put("title", title)
            .put("operation", operation).put("value", value).put("filename", filename)
    }

    private fun prefs(context: Context) = context.getSharedPreferences("quick_actions", Context.MODE_PRIVATE)

    fun access(context: Context): Int =
        accessModes.indexOf(prefs(context).getString("access", "ask")).coerceAtLeast(0)

    fun setAccess(context: Context, index: Int) {
        prefs(context).edit().putString("access", accessModes[index]).apply()
    }

    fun parse(data: JSONObject): Shortcut {
        val title = data.getString("title").trim()
        val operation = data.getString("operation")
        val value = data.getString("value")
        require(title.length in 1..48 && title.none { it.isISOControl() }) { "Название должно содержать 1–48 символов." }
        require(operation in operations) { "Неизвестный тип действия." }
        if (operation == SAVE) {
            require(value.toByteArray(Charsets.UTF_8).size in 1..16384) { "Текст должен занимать от 1 байта до 16 КБ." }
        } else {
            requireHttps(value)
        }
        val filename = data.optString("filename").trim().ifBlank { if (operation == SAVE) "note.txt" else "download.bin" }
        require(filename.length <= 100 && filename !in listOf(".", "..") && !filenameInvalid.containsMatchIn(filename)) {
            "Укажите только имя файла. Папку можно выбрать при сохранении."
        }
        return Shortcut(data.optString("id").ifBlank { UUID.randomUUID().toString() }, title, operation, value, filename)
    }

    private fun requireHttps(raw: String): URI {
        require(raw.length in 1..2048) { "Укажите HTTPS-адрес." }
        val uri = URI(raw)
        require(uri.scheme.equals("https", true) && uri.host != null && uri.userInfo == null) { "Требуется HTTPS-адрес без логина и пароля." }
        return uri
    }

    @Synchronized
    fun proposal(context: Context): Shortcut? = prefs(context).getString("proposal", null)
        ?.let { runCatching { parse(JSONObject(it)) }.getOrNull() }

    @Synchronized
    fun propose(context: Context, data: JSONObject): String {
        check(access(context) != 2) { "Быстрые действия запрещены в настройках." }
        // Assign IDs locally; a proposal can never replace an approved button.
        val shortcut = parse(data).copy(id = UUID.randomUUID().toString())
        prefs(context).edit().putString("proposal", shortcut.toJson().toString()).apply()
        return "Предложена кнопка «${shortcut.title}». Её можно проверить и добавить в разделе «Действия»."
    }

    @Synchronized
    fun list(context: Context): List<Shortcut> {
        val stored = prefs(context).getString("buttons", "[]") ?: "[]"
        val array = runCatching { JSONArray(stored) }.getOrElse { JSONArray() }
        return (0 until array.length()).mapNotNull { runCatching { parse(array.getJSONObject(it)) }.getOrNull() }
    }

    @Synchronized
    fun add(context: Context, shortcut: Shortcut) {
        val current = list(context)
        require(current.size < MAX_ACTIONS) { "Достигнут лимит в $MAX_ACTIONS кнопок." }
        require(current.none { it.id == shortcut.id }) { "Кнопка уже добавлена." }
        save(context, current + shortcut)
        dismiss(context, shortcut.id)
    }

    @Synchronized
    fun dismiss(context: Context, id: String) {
        if (proposal(context)?.id == id) prefs(context).edit().remove("proposal").apply()
    }

    @Synchronized
    fun remove(context: Context, id: String) = save(context, list(context).filterNot { it.id == id })

    private fun save(context: Context, list: List<Shortcut>) {
        val data = JSONArray()
        list.forEach { data.put(it.toJson()) }
        prefs(context).edit().putString("buttons", data.toString()).apply()
    }

    fun stage(context: Context, shortcut: Shortcut): File {
        val out = File.createTempFile("quick-save-", ".part", context.cacheDir)
        try {
            if (shortcut.operation == SAVE) out.writeText(shortcut.value, Charsets.UTF_8)
            else download(shortcut.value, out)
            return out
        } catch (e: Exception) {
            out.delete()
            throw e
        }
    }

    private fun download(url: String, file: File) {
        var uri = requireHttps(url)
        repeat(5) {
            val conn = uri.toURL().openConnection() as HttpURLConnection
            conn.connectTimeout = 10000
            conn.readTimeout = 15000
            conn.instanceFollowRedirects = false
            try {
                when (val code = conn.responseCode) {
                    200 -> {
                        require(conn.contentLengthLong <= LIMIT) { "Файл больше 32 МБ." }
                        conn.inputStream.use { input -> copyLimited(input, file) }
                        return
                    }
                    301, 302, 303, 307, 308 -> {
                        val location = conn.getHeaderField("Location") ?: error("Сервер не указал новый адрес.")
                        uri = requireHttps(uri.resolve(location).toString())
                    }
                    else -> error("Сервер вернул HTTP $code.")
                }
            } finally {
                conn.disconnect()
            }
        }
        error("Слишком много перенаправлений.")
    }

    private fun copyLimited(input: InputStream, file: File) {
        val buffer = ByteArray(16384)
        var size = 0L
        file.outputStream().use { output ->
            while (true) {
                val count = input.read(buffer)
                if (count < 0) break
                size += count
                require(size <= LIMIT) { "Файл больше 32 МБ." }
                output.write(buffer, 0, count)
            }
        }
    }
}
