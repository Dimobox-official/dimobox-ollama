package com.dimobox.ollama

import android.content.Context
import org.json.JSONArray
import org.json.JSONObject
import java.io.File
import java.io.OutputStreamWriter
import java.net.HttpURLConnection
import java.net.URL
import java.net.URLEncoder

/**
 * Плагины Dimobox: пользовательские JSON-файлы в папке
 * Android/data/com.dimobox.ollama/files/plugins — видны любому файловому менеджеру,
 * можно добавлять без пересборки приложения.
 *
 * Тип "http": объявляет инструмент plugin_<name> — модель вызывает его с аргументами,
 * плагин подставляет {аргумент} в url/body и возвращает ответ сервиса.
 * Тип "prompt": добавляет системную инструкцию (роль/пресет), пока плагин включён.
 *
 * Пример файла weather.json:
 * {
 *   "name": "weather", "title": "Погода", "type": "http", "method": "GET",
 *   "url": "https://wttr.in/{city}?format=j1",
 *   "description": "Current weather in a city",
 *   "args": [{"name": "city", "description": "City name"}]
 * }
 */
object PluginTools {

    data class Arg(val name: String, val description: String, val required: Boolean = true)

    data class Plugin(
        val name: String,
        val title: String,
        val description: String,
        val type: String,
        val url: String,
        val method: String,
        val body: String,
        val prompt: String,
        val args: List<Arg>,
        val raw: String = ""
    ) {
        val toolName get() = "plugin_$name"
    }

    /** Кнопка ui-плагина: подпись и текст, который уходит в чат по нажатию. */
    data class UiButton(val title: String, val prompt: String)

    /** Кнопки всех включённых ui-плагинов. */
    fun uiButtons(): List<UiButton> {
        val out = mutableListOf<UiButton>()
        enabledPlugins().filter { it.type == "ui" }.forEach { p ->
            try {
                JSONObject(p.raw).optJSONArray("buttons")?.let { arr ->
                    for (i in 0 until arr.length()) {
                        val b = arr.optJSONObject(i) ?: continue
                        val t = b.optString("title").trim()
                        val pr = b.optString("prompt")
                        if (t.isNotBlank() && pr.isNotBlank()) out.add(UiButton(t, pr))
                    }
                }
            } catch (_: Exception) { }
        }
        return out
    }

    /** Акцентный цвет из тем ui-плагинов (hex, например "#7C4DFF"); null — тема не задана. */
    fun uiAccent(): String? {
        enabledPlugins().filter { it.type == "ui" }.forEach { p ->
            try {
                val c = JSONObject(p.raw).optJSONObject("theme")?.optString("accent")?.trim()
                if (!c.isNullOrBlank() && c.matches(Regex("#[0-9a-fA-F]{6,8}"))) return c
            } catch (_: Exception) { }
        }
        return null
    }

    /** Размер шрифта чата из тем ui-плагинов (sp); null — не задан. */
    fun uiFontSize(): Float? {
        enabledPlugins().filter { it.type == "ui" }.forEach { p ->
            try {
                val f = JSONObject(p.raw).optJSONObject("theme")?.optDouble("font") ?: 0.0
                if (f != null && f in 10.0..28.0) return f.toFloat()
            } catch (_: Exception) { }
        }
        return null
    }

    private const val MAX_RESPONSE = 16000
    private var plugins = mutableListOf<Plugin>()
    private val enabled = mutableSetOf<String>()
    private var prefs: android.content.SharedPreferences? = null
    private lateinit var appContext: Context
    private val bundledPlugins = listOf(ThemeStudio.plugin, AndroidGameDev.plugin, QuickActions.plugin)

    fun init(context: Context) {
        appContext = context.applicationContext
        prefs = context.getSharedPreferences("dimobox_plugins", Context.MODE_PRIVATE)
        enabled.clear()
        enabled.addAll(prefs?.getStringSet("enabled", emptySet()) ?: emptySet())
        for (plugin in bundledPlugins) {
            val flag = plugin.name + "_initialized"
            if (prefs?.getBoolean(flag, false) != true) {
                enabled.add(plugin.name)
                prefs?.edit()?.putStringSet("enabled", enabled.toSet())?.putBoolean(flag, true)?.apply()
            }
        }
        val dir = pluginsDir(context)
        if (dir.listFiles { f -> f.extension == "json" }.isNullOrEmpty()) {
            writeExamples(dir)
        }
        reload(context)
    }

    fun pluginsDir(context: Context): File =
        (context.getExternalFilesDir("plugins") ?: File(context.filesDir, "plugins")).apply { mkdirs() }

    /** Перечитывает папку плагинов. */
    fun reload(context: Context) {
        val list = mutableListOf<Plugin>()
        pluginsDir(context).listFiles { f -> f.extension == "json" }?.forEach { file ->
            try {
                val j = JSONObject(file.readText())
                val name = j.optString("name").trim()
                if (name.isBlank() || !name.matches(Regex("[a-z0-9_]+"))) return@forEach
                val args = mutableListOf<Arg>()
                j.optJSONArray("args")?.let { arr ->
                    for (i in 0 until arr.length()) {
                        val a = arr.optJSONObject(i) ?: continue
                        val an = a.optString("name").trim()
                        if (an.isNotBlank()) args.add(Arg(an, a.optString("description")))
                    }
                }
                list.add(
                    Plugin(
                        name = name,
                        title = j.optString("title").ifBlank { name },
                        description = j.optString("description"),
                        type = j.optString("type", "http"),
                        url = j.optString("url"),
                        method = j.optString("method", "GET").uppercase(),
                        body = j.optString("body"),
                        prompt = j.optString("prompt"),
                        args = args,
                        raw = j.toString()
                    )
                )
            } catch (_: Exception) {
                // битый файл плагина пропускаем
            }
        }
        plugins = (list.filter { installed -> bundledPlugins.none { it.name == installed.name } } +
            bundledPlugins).toMutableList()
    }

    fun all(): List<Plugin> = plugins

    /**
     * Проверяет JSON-файл плагина. Возвращает null, если всё в порядке,
     * или текст ошибки — агент показывает её и исправляет файл.
     */
    fun validate(file: File): String? {
        val j = try {
            JSONObject(file.readText())
        } catch (e: Exception) {
            return "JSON не читается: ${e.message}"
        }
        val name = j.optString("name").trim()
        if (name.isBlank()) return "нет поля \"name\""
        if (!name.matches(Regex("[a-z0-9_]+"))) return "поле \"name\" должно быть из a-z, 0-9 и _"
        val type = j.optString("type", "http")
        if (type !in listOf("http", "prompt", "ui", "language")) return "Unknown plugin type."
        if (type == "language" && j.optJSONObject("strings") == null) return "Language plugin requires a strings object."
        if (type == "http" && j.optString("url").isBlank()) return "для http-плагина нужно поле \"url\""
        if (type == "prompt" && j.optString("prompt").isBlank()) return "для prompt-плагина нужно поле \"prompt\""
        return null
    }

    fun translate(key: String, fallback: String): String =
        enabledPlugins().asSequence().filter { it.type == "language" }.mapNotNull { plugin ->
            runCatching { JSONObject(plugin.raw).optJSONObject("strings")?.optString(key) }.getOrNull()
                ?.takeIf { it.isNotBlank() }
        }.lastOrNull() ?: fallback

    fun isEnabled(name: String): Boolean = enabled.contains(name)

    fun isNetworkTool(name: String): Boolean = enabledPlugins().any {
        it.toolName == name && it.type == "http" &&
            !(it.name == "time" && it.url == "https://worldtimeapi.org/api/timezone/{zone}")
    }

    fun savedTheme(): ThemeStudio.Palette? = ThemeStudio.load(prefs)

    fun generatedTheme(): ThemeStudio.Palette? =
        if (isEnabled(ThemeStudio.NAME) && ThemeStudio.usesSaved(prefs)) savedTheme() else null

    fun useSavedTheme(value: Boolean) {
        if (value && !isEnabled(ThemeStudio.NAME)) setEnabled(ThemeStudio.NAME, true)
        ThemeStudio.useSaved(prefs, value)
    }

    fun editTheme(title: String, slot: String, color: String, media: String?) {
        ThemeStudio.edit(checkNotNull(prefs), title, slot, color, media)
        useSavedTheme(true)
    }

    fun setEnabled(name: String, value: Boolean) {
        if (value) enabled.add(name) else enabled.remove(name)
        prefs?.edit()?.putStringSet("enabled", enabled.toSet())?.apply()
    }

    private fun enabledPlugins(): List<Plugin> = plugins.filter { enabled.contains(it.name) }

    /** Системные инструкции включённых prompt-плагинов. */
    fun systemPromptAdditions(): String {
        val parts = enabledPlugins().filter { it.type == "prompt" && it.prompt.isNotBlank() }
            .map { it.prompt.trim() }
        return if (parts.isEmpty()) "" else "\n\n" + parts.joinToString("\n\n")
    }

    /** Строки для текстового промпта локальной модели. */
    fun describeForLocalPrompt(): String {
        val sb = StringBuilder()
        enabledPlugins().filter { it.type == "http" || it in bundledPlugins }.forEach { p ->
            val sig = p.args.joinToString(", ") { "${it.name}: string" }
            sb.append("- ").append(p.toolName).append('(').append(sig).append(") — ")
                .append(p.description.ifBlank { p.title }).append(";\n")
        }
        return sb.toString()
    }

    /** Схемы инструментов для /api/chat (Ollama). */
    fun toolDefinitions(): JSONArray {
        val arr = JSONArray()
        enabledPlugins().filter { (it.type == "http" && it.url.isNotBlank()) || it in bundledPlugins }.forEach { p ->
            val props = JSONObject()
            val required = JSONArray()
            p.args.forEach { a ->
                props.put(a.name, JSONObject().put("type", "string").put("description", a.description))
                if (a.required) required.put(a.name)
            }
            arr.put(
                JSONObject().put("type", "function").put("function", JSONObject()
                    .put("name", p.toolName)
                    .put("description", (p.description.ifBlank { p.title }).take(300) + " (user plugin)")
                    .put("parameters", JSONObject().put("type", "object").put("properties", props).put("required", required)))
            )
        }
        return arr
    }

    /** Выполняет http-плагин: подстановка {аргументов}, запрос, ответ текстом. */
    fun execute(name: String, args: JSONObject): String {
        val plugin = enabledPlugins().firstOrNull { it.toolName == name }
            ?: return "Плагин не найден или выключен: $name"
        if (plugin === ThemeStudio.plugin) return ThemeStudio.apply(checkNotNull(prefs), args)
        if (plugin === AndroidGameDev.plugin) {
            return AndroidGameDev.result(appContext, AndroidGameDev.create(appContext, args))
        }
        if (plugin === QuickActions.plugin) return QuickActions.propose(appContext, args)
        if (plugin.name == "time" && plugin.url == "https://worldtimeapi.org/api/timezone/{zone}") {
            val zone = args.optString("zone")
            require(zone in java.util.TimeZone.getAvailableIDs()) { "Укажите часовой пояс, например Europe/Moscow." }
            val format = java.text.SimpleDateFormat("yyyy-MM-dd'T'HH:mm:ssXXX", java.util.Locale.ROOT)
            format.timeZone = java.util.TimeZone.getTimeZone(zone)
            return JSONObject().put("timezone", zone).put("datetime", format.format(java.util.Date())).toString()
        }
        if (plugin.url.isBlank()) return "В плагине ${plugin.title} не задан url."

        fun encode(v: String): String = try { URLEncoder.encode(v, "UTF-8") } catch (_: Exception) { v }
        var url = plugin.url
        var body = plugin.body
        plugin.args.forEach { a ->
            val value = args.optString(a.name)
            url = url.replace("{${a.name}}", encode(value))
            body = body.replace("{${a.name}}", value)
        }

        val conn = URL(url).openConnection() as HttpURLConnection
        conn.connectTimeout = 15000
        conn.readTimeout = 30000
        conn.instanceFollowRedirects = true
        conn.setRequestProperty("User-Agent", "DimoboxOllamaAndroid/1.4")
        try {
            if (plugin.method != "GET") {
                conn.requestMethod = plugin.method
                conn.doOutput = true
                conn.setRequestProperty("Content-Type", "application/json; charset=utf-8")
                OutputStreamWriter(conn.outputStream, Charsets.UTF_8).use { it.write(body) }
            }
            val code = conn.responseCode
            val stream = if (code in 200..299) conn.inputStream else conn.errorStream
            var text = stream?.bufferedReader()?.use { it.readText() }.orEmpty()
            if (text.length > MAX_RESPONSE) text = text.substring(0, MAX_RESPONSE) + "\n[Ответ плагина обрезан]"
            return if (code in 200..299) text.ifBlank { "Плагин ${plugin.title}: пустой ответ (HTTP $code)" }
            else "Плагин ${plugin.title} вернул HTTP $code: $text"
        } finally {
            conn.disconnect()
        }
    }

    private fun writeExamples(dir: File) {
        try {
            File(dir, "weather.json").writeText(
                """{
  "name": "weather",
  "title": "Погода (wttr.in)",
  "type": "http",
  "method": "GET",
  "url": "https://wttr.in/{city}?format=j1",
  "description": "Current weather and forecast for a city",
  "args": [{"name": "city", "description": "City name, e.g. Moscow"}]
}
"""
            )
            File(dir, "translator.json").writeText(
                """{
  "name": "translator",
  "title": "Переводчик",
  "type": "prompt",
  "prompt": "В этом чате ты — профессиональный переводчик. Переводи каждое сообщение пользователя на английский, а если сообщение на английском — на русский. Ничего не добавляй от себя, только перевод."
}
"""
            )
        } catch (_: Exception) {
        }
    }
}
