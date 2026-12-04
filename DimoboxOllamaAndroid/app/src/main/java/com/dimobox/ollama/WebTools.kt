package com.dimobox.ollama

import android.os.Environment
import org.json.JSONObject
import java.io.File
import java.io.FileOutputStream
import java.net.HttpURLConnection
import java.net.URL
import java.net.URLEncoder

/** Веб-инструменты модели: поиск, чтение страниц, скачивание. Как в ПК-версии. */
object WebTools {

    private const val UA = "DimoboxOllamaAndroid/1.5"
    private const val MAX_PAGE = 40000

    var downloadDir: File? = null

    private val internet = ThreadLocal<Boolean>()
    fun beginInternetAccess(allowed: Boolean) { internet.set(allowed) }
    private val toolPermissions = ThreadLocal<Set<String>>()
    private val chatScope = ThreadLocal<String>()
    fun beginToolPermissions(permissions: Set<String>, chatId: String) {
        toolPermissions.set(permissions)
        chatScope.set(chatId)
    }
    fun endInternetAccess() { internet.remove(); toolPermissions.remove(); chatScope.remove() }
    fun chatId(): String = chatScope.get().orEmpty()
    private fun isAllowed(name: String): Boolean {
        val category = when {
            name.startsWith("fs_") -> "files"
            name == "android_build_apk" || name == "github_prepare_release" ->
                return toolPermissions.get()?.containsAll(listOf("files", "terminal")) != false
            name.startsWith("shell_") -> "terminal"
            name.startsWith("phone_") -> "phone"
            name.startsWith("adb_") || name == "apk_inspect" -> "adb"
            name in listOf("draw", "video_frames", "transcribe_audio") -> "media"
            name.startsWith("plugin_") -> "plugins"
            else -> return true
        }
        return toolPermissions.get()?.contains(category) != false
    }
    fun internetAllowed(): Boolean = internet.get() != false
    fun isNetworkTool(name: String): Boolean =
        name in listOf("web_search", "open_webpage", "download_file", "github_prepare_release") ||
            name.startsWith("browser_") || PluginTools.isNetworkTool(name)

    fun toolAvailable(name: String): Boolean = isAllowed(name) &&
        (internetAllowed() || !isNetworkTool(name)) &&
        (!name.startsWith("phone_") || PhoneAgentService.isEnabled())

    fun execute(name: String, args: JSONObject): String = when {
        !isAllowed(name) -> "This tool is disabled in the chat’s agent permissions."
        !internetAllowed() && isNetworkTool(name) -> "Internet tools are disabled for this chat. The user can turn on Internet in the composer."
        name == "web_search" -> webSearch(args.optString("query"))
        name == "open_webpage" -> openWebpage(args.optString("url"))
        name == "download_file" -> downloadFile(args.optString("url"), args.optString("filename"))
        name == "android_build_apk" -> FileTools.buildApk(args)
        name == "github_prepare_release" -> FileTools.prepareRelease(args)
        name == "draw" || name == "video_frames" || name == "transcribe_audio" || name == "apk_inspect" -> MediaTools.execute(name, args)
        name.startsWith("fs_") -> FileTools.execute(name, args)
        name.startsWith("browser_") -> AgentBrowser.execute(name, args)
        name.startsWith("phone_") -> PhoneAgentService.execute(name, args)
        name.startsWith("plugin_") -> PluginTools.execute(name, args)
        name.startsWith("shell_") -> ShellTools.execute(name, args)
        name.startsWith("adb_") -> AdbTools.execute(name, args)
        else -> "Неизвестный инструмент: $name"
    }

    private fun httpGet(url: String, accept: String = "text/html,*/*"): Pair<Int, String> {
        val conn = URL(url).openConnection() as HttpURLConnection
        conn.connectTimeout = 15000
        conn.readTimeout = 30000
        conn.instanceFollowRedirects = true
        conn.setRequestProperty("User-Agent", UA)
        conn.setRequestProperty("Accept", accept)
        try {
            val code = conn.responseCode
            val stream = if (code in 200..299) conn.inputStream else conn.errorStream
            val text = stream?.bufferedReader()?.use { it.readText() }.orEmpty()
            return code to text
        } finally {
            conn.disconnect()
        }
    }

    /** Поиск через DuckDuckGo HTML — без ключей, как простой клиент. */
    private fun webSearch(query: String): String {
        if (query.isBlank()) return "Пустой поисковый запрос."
        val url = "https://html.duckduckgo.com/html/?q=" + URLEncoder.encode(query, "UTF-8")
        val (code, html) = httpGet(url)
        if (code != 200) return "Поиск вернул HTTP $code."
        val results = StringBuilder()
        val linkRe = Regex("""<a[^>]*class="result__a"[^>]*href="([^"]+)"[^>]*>(.*?)</a>""", RegexOption.DOT_MATCHES_ALL)
        val snipRe = Regex("""<a[^>]*class="result__snippet"[^>]*>(.*?)</a>""", RegexOption.DOT_MATCHES_ALL)
        val links = linkRe.findAll(html).take(6).toList()
        val snippets = snipRe.findAll(html).take(6).toList()
        if (links.isEmpty()) return "Ничего не найдено по запросу: $query"
        links.forEachIndexed { i, m ->
            val title = stripTags(m.groupValues[2])
            val href = decodeDuckLink(m.groupValues[1])
            val snippet = snippets.getOrNull(i)?.let { stripTags(it.groupValues[1]) }.orEmpty()
            results.append("${i + 1}. $title\n$href\n$snippet\n\n")
        }
        return results.toString().trim()
    }

    private fun decodeDuckLink(href: String): String {
        val marker = "uddg="
        val i = href.indexOf(marker)
        if (i < 0) return href
        val encoded = href.substring(i + marker.length).substringBefore('&')
        return try { java.net.URLDecoder.decode(encoded, "UTF-8") } catch (_: Exception) { href }
    }

    private fun openWebpage(url: String): String {
        if (!url.startsWith("http")) return "Некорректный адрес: $url"
        val (code, html) = httpGet(url)
        if (code != 200) return "Страница вернула HTTP $code."
        var text = html
            .replace(Regex("(?s)<(script|style|noscript)[^>]*>.*?</\\1>"), " ")
            .replace(Regex("(?s)<!--.*?-->"), " ")
        text = stripTags(text)
            .replace(Regex("[ \t]+"), " ")
            .replace(Regex("\\n\\s*\\n+"), "\n\n")
            .trim()
        if (text.length > MAX_PAGE) text = text.substring(0, MAX_PAGE) + "\n[Текст страницы обрезан]"
        return "Содержимое $url:\n$text"
    }

    private fun downloadFile(url: String, filename: String): String {
        if (!url.startsWith("http")) return "Некорректный адрес: $url"
        val name = filename.ifBlank { url.substringAfterLast('/').substringBefore('?').ifBlank { "download.bin" } }
            .replace(Regex("[^A-Za-z0-9А-Яа-я._-]"), "_")
        val dir = downloadDir ?: return "Папка загрузок недоступна."
        dir.mkdirs()
        val target = File(dir, name)
        val conn = URL(url).openConnection() as HttpURLConnection
        conn.connectTimeout = 15000
        conn.readTimeout = 60000
        conn.instanceFollowRedirects = true
        conn.setRequestProperty("User-Agent", UA)
        try {
            val code = conn.responseCode
            if (code != 200) return "Скачивание вернуло HTTP $code."
            conn.inputStream.use { input ->
                FileOutputStream(target).use { output ->
                    val buffer = ByteArray(64 * 1024)
                    var total = 0L
                    var read = input.read(buffer)
                    while (read >= 0) {
                        total += read
                        output.write(buffer, 0, read)
                        read = input.read(buffer)
                    }
                    return "Файл сохранён: ${target.absolutePath} (${total / 1024} КБ). Файл не запускается автоматически."
                }
            }
        } finally {
            conn.disconnect()
        }
    }

    private fun stripTags(html: String): String {
        return html.replace(Regex("<[^>]+>"), " ")
            .replace("&nbsp;", " ").replace("&amp;", "&").replace("&lt;", "<")
            .replace("&gt;", ">").replace("&quot;", "\"").replace("&#39;", "'")
            .replace(Regex("\\s+"), " ").trim()
    }
}
