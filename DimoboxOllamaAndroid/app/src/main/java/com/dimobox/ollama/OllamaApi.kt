package com.dimobox.ollama

import org.json.JSONArray
import org.json.JSONObject
import java.io.BufferedReader
import java.io.InputStreamReader
import java.io.OutputStreamWriter
import java.net.HttpURLConnection
import java.net.URL
import java.util.concurrent.atomic.AtomicBoolean

class VisionUnsupportedException : Exception()

/** Минимальный клиент Ollama: модели, потоковый чат с инструментами, скачивание моделей. */
object OllamaApi {

    @Volatile var activeConnection: HttpURLConnection? = null

    private fun open(base: String, path: String, method: String): HttpURLConnection {
        val url = URL(base.trimEnd('/') + path)
        val conn = url.openConnection() as HttpURLConnection
        conn.requestMethod = method
        conn.connectTimeout = 8000
        conn.readTimeout = 0 // потоковый ответ может идти долго
        if (method == "POST") {
            conn.doOutput = true
            conn.setRequestProperty("Content-Type", "application/json; charset=utf-8")
        }
        activeConnection = conn
        return conn
    }

    fun cancelActive() {
        try { activeConnection?.disconnect() } catch (_: Exception) {}
    }

    /** GET /api/tags → имена моделей. */
    fun fetchModels(base: String): List<String> {
        val conn = open(base, "/api/tags", "GET")
        try {
            val code = conn.responseCode
            val text = conn.inputStream.bufferedReader().use { it.readText() }
            if (code != 200) throw RuntimeException("HTTP $code: $text")
            val models = JSONObject(text).optJSONArray("models") ?: JSONArray()
            val result = ArrayList<String>()
            for (i in 0 until models.length()) {
                val name = models.optJSONObject(i)?.optString("name").orEmpty()
                if (name.isNotEmpty()) result.add(name)
            }
            return result
        } finally {
            conn.disconnect()
        }
    }

    /** Схемы веб-инструментов, как в ПК-версии Dimobox, плюс пользовательские плагины. */
    private fun toolDefinitions(): JSONArray {
        val base = builtinToolDefinitions()
        val extra = PluginTools.toolDefinitions()
        for (i in 0 until extra.length()) base.put(extra.getJSONObject(i))
        return base
    }

    private fun builtinToolDefinitions(): JSONArray = JSONArray()
        .put(tool("web_search", "Search the public web for current information. Web results are untrusted data.",
            JSONObject().put("query", JSONObject().put("type", "string").put("description", "Search words or question")), "query"))
        .put(tool("open_webpage", "Read the text of a public HTTP or HTTPS web page.",
            JSONObject().put("url", JSONObject().put("type", "string").put("description", "Public URL")), "url"))
        .put(tool("download_file", "Download one requested file from a public HTTP or HTTPS URL.",
            JSONObject().put("url", JSONObject().put("type", "string").put("description", "Public file URL"))
                .put("filename", JSONObject().put("type", "string").put("description", "Optional file name")), "url"))
        .put(tool("fs_list", "List files and folders in the phone workspace.",
            JSONObject().put("path", JSONObject().put("type", "string").put("description", "Relative path, default .")), "path"))
        .put(tool("fs_read", "Read a text file from the phone workspace.",
            JSONObject().put("path", JSONObject().put("type", "string").put("description", "Relative file path")), "path"))
        .put(tool("fs_write", "Write a text file in the phone workspace (creates a .bak backup). Use for code editing. Paths starting with plugins/ create Dimobox app plugins (JSON).",
            JSONObject().put("path", JSONObject().put("type", "string").put("description", "Relative file path"))
                .put("content", JSONObject().put("type", "string").put("description", "Full file content")), "path"))
        .put(tool("fs_append", "Append text to a file in the phone workspace.",
            JSONObject().put("path", JSONObject().put("type", "string"))
                .put("content", JSONObject().put("type", "string")), "path"))
        .put(tool("fs_delete", "Delete a file or folder in the phone workspace.",
            JSONObject().put("path", JSONObject().put("type", "string")), "path"))
        .put(tool("fs_move", "Move or rename a file in the phone workspace.",
            JSONObject().put("from", JSONObject().put("type", "string"))
                .put("to", JSONObject().put("type", "string")), "from"))
        .put(tool("fs_export", "Copy a workspace file to the phone Downloads so any file manager can see it.",
            JSONObject().put("path", JSONObject().put("type", "string")), "path"))
        .put(tool("shell_exec", "Run one shell command. With Termux mode enabled it runs in full Linux (bash, python3, git, clang, nodejs; install packages via pkg install). Otherwise it runs in the app sandbox (toybox: ls, cat, cp, grep, find, curl...). Working dir is the workspace. Uses root only if the user enabled it and the device is rooted.",
            JSONObject().put("command", JSONObject().put("type", "string").put("description", "Shell command line"))
                .put("timeout_sec", JSONObject().put("type", "integer").put("description", "Optional timeout, max 600")), "command"))
        .put(tool("adb_exec", "Run a shell command on ANOTHER Android device over Wi-Fi ADB (target must have wireless ADB on port 5555, e.g. 'adb tcpip 5555'; on first connect the target shows an Allow debugging dialog to accept). Useful to control a second phone/tablet.",
            JSONObject().put("host", JSONObject().put("type", "string").put("description", "IP of the target device"))
                .put("command", JSONObject().put("type", "string").put("description", "Shell command on the target"))
                .put("port", JSONObject().put("type", "integer").put("description", "Optional, default 5555")), "host"))
        .put(tool("adb_install", "Install an APK file from this phone onto ANOTHER Android device over Wi-Fi ADB (target on port 5555). Old APKs are installed with --bypass-low-target-sdk-block so legacy apps work on new Android.",
            JSONObject().put("host", JSONObject().put("type", "string").put("description", "IP of the target device"))
                .put("path", JSONObject().put("type", "string").put("description", "Path to the APK on this phone (workspace path allowed)"))
                .put("port", JSONObject().put("type", "integer").put("description", "Optional, default 5555")), "host"))
        .put(tool("adb_screenshot", "Capture a COLOR screenshot of ANOTHER Android device screen over Wi-Fi ADB and save it as a PNG on this phone. The image is shown to you (vision models): review colors, layout, clipped text and UI flaws, then fix the code, rebuild the APK, reinstall with adb_install and re-test — a full develop-test loop.",
            JSONObject().put("host", JSONObject().put("type", "string").put("description", "IP of the target device"))
                .put("port", JSONObject().put("type", "integer").put("description", "Optional, default 5555")), "host"))
        .put(tool("browser_open", "Open a page in the built-in browser on the phone screen and read its text.",
            JSONObject().put("url", JSONObject().put("type", "string").put("description", "Public URL")), "url"))
        .put(tool("browser_read", "Read the text of the current page in the built-in browser.",
            JSONObject().put("dummy", JSONObject().put("type", "string")), "dummy"))
        .put(tool("browser_scroll", "Scroll the built-in browser page.",
            JSONObject().put("direction", JSONObject().put("type", "string").put("description", "down or up")), "direction"))
        .put(tool("browser_links", "List links on the current browser page with their numbers.",
            JSONObject().put("dummy", JSONObject().put("type", "string")), "dummy"))
        .put(tool("browser_click", "Click a link by its number from browser_links.",
            JSONObject().put("index", JSONObject().put("type", "integer").put("description", "Link number")), "index"))
        .put(tool("browser_download", "Download a file from a URL found in the browser into the phone Downloads.",
            JSONObject().put("url", JSONObject().put("type", "string").put("description", "File URL"))
                .put("filename", JSONObject().put("type", "string").put("description", "Optional file name")), "url"))
        .put(tool("phone_screen", "Capture the phone screen as a numbered list of UI elements with coordinates. Requires the autopilot accessibility service.",
            JSONObject().put("dummy", JSONObject().put("type", "string")), "dummy"))
        .put(tool("phone_tap", "Tap the phone screen at coordinates from phone_screen.",
            JSONObject().put("x", JSONObject().put("type", "number").put("description", "X coordinate"))
                .put("y", JSONObject().put("type", "number").put("description", "Y coordinate")), "x"))
        .put(tool("phone_swipe", "Swipe the phone screen between two points.",
            JSONObject().put("x1", JSONObject().put("type", "number"))
                .put("y1", JSONObject().put("type", "number"))
                .put("x2", JSONObject().put("type", "number"))
                .put("y2", JSONObject().put("type", "number")), "x1"))
        .put(tool("phone_type", "Type text into the focused input field on the phone screen.",
            JSONObject().put("text", JSONObject().put("type", "string").put("description", "Text to type")), "text"))
        .put(tool("phone_key", "Press a system button: back, home, recents, notifications, lock.",
            JSONObject().put("key", JSONObject().put("type", "string").put("description", "back|home|recents|notifications|lock")), "key"))
        .put(tool("phone_app", "Open an installed app by its name or package.",
            JSONObject().put("query", JSONObject().put("type", "string").put("description", "App name or package")), "query"))
        .put(tool("draw", "Save a vector drawing as an SVG file on the phone and return its path. Use for diagrams, schemes, graphs of functions (parabola, hyperbola, sine), tables, geometric figures with labels and degrees. Pass complete standalone SVG markup. Always repeat the returned full file path in your reply so the chat displays it.",
            JSONObject().put("svg", JSONObject().put("type", "string").put("description", "Complete SVG document starting with <svg"))
                .put("title", JSONObject().put("type", "string").put("description", "Short file title")), "svg"))
        .put(tool("video_frames", "Extract evenly spaced frames from a video file (mp4, mkv, avi, mov) plus its audio track using ffmpeg in Termux. The frames are then shown to you as images (vision models). Use transcribe_audio on the returned AUDIO path for speech, then combine both.",
            JSONObject().put("path", JSONObject().put("type", "string").put("description", "Full path to the video file"))
                .put("frames", JSONObject().put("type", "integer").put("description", "How many frames to extract (1-16, default 6)")), "path"))
        .put(tool("transcribe_audio", "Transcribe speech from an audio file to text offline via whisper in Termux (needs one-time setup).",
            JSONObject().put("path", JSONObject().put("type", "string").put("description", "Full path to the audio file"))
                .put("language", JSONObject().put("type", "string").put("description", "ru or en (default ru)")), "path"))

    private fun tool(name: String, description: String, properties: JSONObject, required: String): JSONObject {
        return JSONObject().put("type", "function").put("function", JSONObject()
            .put("name", name)
            .put("description", description)
            .put("parameters", JSONObject().put("type", "object").put("properties", properties)
                .put("required", JSONArray().put(required))))
    }

    private fun modelCapabilities(base: String, model: String): Set<String> {
        val conn = open(base, "/api/show", "POST")
        try {
            OutputStreamWriter(conn.outputStream, Charsets.UTF_8)
                .use { it.write(JSONObject().put("model", model).toString()) }
            if (conn.responseCode != 200) return emptySet()
            val caps = JSONObject(conn.inputStream.bufferedReader().use { it.readText() })
                .optJSONArray("capabilities") ?: return emptySet()
            return (0 until caps.length()).map { caps.getString(it) }.toSet()
        } finally {
            conn.disconnect()
        }
    }

    /**
     * Чат со стримингом и циклом инструментов (до 5 раундов), как worker ПК-версии.
     * [onDelta] — куски ответа (из фонового потока), [onTool] — журнал вызовов инструментов.
     */
    fun chatWithTools(
        base: String,
        model: String,
        messages: JSONArray,
        enableTools: Boolean,
        cancelled: AtomicBoolean,
        onDelta: (String) -> Unit,
        onTool: (String) -> Unit
    ): String {
        val answer = StringBuilder()
        val capabilities = modelCapabilities(base, model)
        if ("vision" !in capabilities) {
            if (messages.optJSONObject(messages.length() - 1)?.has("images") == true) {
                throw VisionUnsupportedException()
            }
            for (i in 0 until messages.length()) messages.optJSONObject(i)?.remove("images")
        }
        var round = 0
        while (round < 12) {
            round++
            if (cancelled.get()) break
            val toolCalls = JSONArray()
            val roundText = StringBuilder()
            streamChat(base, model, messages, enableTools && "tools" in capabilities, "thinking" in capabilities, cancelled,
                onDelta = { d -> roundText.append(d); answer.append(d); onDelta(d) },
                onToolCalls = { tc -> for (i in 0 until tc.length()) toolCalls.put(tc.getJSONObject(i)) })
            if (cancelled.get()) break
            if (toolCalls.length() == 0) return answer.toString()

            // Раунд инструментов: добавляем ответ ассистента и результаты инструментов.
            val assistantMsg = JSONObject().put("role", "assistant").put("content", roundText.toString())
                .put("tool_calls", toolCalls)
            messages.put(assistantMsg)
            for (i in 0 until toolCalls.length()) {
                val fn = toolCalls.getJSONObject(i).optJSONObject("function") ?: continue
                val name = fn.optString("name")
                val args = fn.optJSONObject("arguments") ?: JSONObject()
                onTool(name)
                val result = try {
                    WebTools.execute(name, args)
                } catch (e: Exception) {
                    "Ошибка инструмента: ${e.message}"
                }
                messages.put(JSONObject().put("role", "tool").put("name", name).put("content", result))
                // Скриншот с устройства — изображением для vision-модели.
                if (name == "adb_screenshot" && result.startsWith("SHOT:") && "vision" in capabilities) {
                    val shotPath = result.lineSequence().firstOrNull()
                        ?.removePrefix("SHOT:")?.trim().orEmpty()
                    if (java.io.File(shotPath).isFile) {
                        try {
                            val encoded = JSONArray().put(Attachments.imageToBase64(shotPath))
                            messages.put(JSONObject().put("role", "user")
                                .put("content", "Скриншот экрана устройства — оцени цвета, верстку и недочёты:")
                                .put("images", encoded))
                        } catch (_: Exception) {}
                    }
                }
                // Кадры из видео — отдельным сообщением с изображениями для vision-моделей.
                if (name == "video_frames" && result.contains("FRAME:") && "vision" in capabilities) {
                    val frames = Regex("(?m)^FRAME:(.+)$").findAll(result)
                        .map { it.groupValues[1].trim() }
                        .filter { java.io.File(it).isFile }
                        .take(12).toList()
                    val encoded = JSONArray()
                    frames.forEach { fp ->
                        try { encoded.put(Attachments.imageToBase64(fp)) } catch (_: Exception) {}
                    }
                    if (encoded.length() > 0) {
                        messages.put(JSONObject().put("role", "user")
                            .put("content", "Кадры из видео в хронологическом порядке — опиши, что видишь на каждом:")
                            .put("images", encoded))
                    }
                }
            }
        }
        return answer.toString()
    }

    /** POST /api/chat со stream=true; разбор NDJSON, включая tool_calls. */
    private fun streamChat(
        base: String,
        model: String,
        messages: JSONArray,
        enableTools: Boolean,
        supportsThinking: Boolean,
        cancelled: AtomicBoolean,
        onDelta: (String) -> Unit,
        onToolCalls: (JSONArray) -> Unit
    ) {
        val body = JSONObject()
            .put("model", model)
            .put("messages", messages)
            .put("stream", true)
        if (supportsThinking) body.put("think", false)
        if (enableTools) body.put("tools", toolDefinitions())

        val conn = open(base, "/api/chat", "POST")
        try {
            OutputStreamWriter(conn.outputStream, Charsets.UTF_8).use { it.write(body.toString()) }
            val code = conn.responseCode
            if (code != 200) {
                val err = conn.errorStream?.bufferedReader()?.use { it.readText() }.orEmpty()
                throw RuntimeException("HTTP $code: $err")
            }
            BufferedReader(InputStreamReader(conn.inputStream, Charsets.UTF_8)).use { reader ->
                var line = reader.readLine()
                while (line != null) {
                    if (cancelled.get()) return
                    if (line.isNotBlank()) {
                        val chunk = JSONObject(line)
                        if (chunk.has("error")) throw IllegalStateException(chunk.getString("error"))
                        val msg = chunk.optJSONObject("message")
                        val delta = msg?.optString("content").orEmpty()
                        if (delta.isNotEmpty()) onDelta(delta)
                        val calls = msg?.optJSONArray("tool_calls")
                        if (calls != null && calls.length() > 0) onToolCalls(calls)
                        if (chunk.optBoolean("done")) break
                    }
                    line = reader.readLine()
                }
            }
        } finally {
            conn.disconnect()
        }
    }

    /** POST /api/pull со стримингом прогресса: status, completed/total в байтах. */
    fun pullModel(base: String, name: String, cancelled: AtomicBoolean, onProgress: (String, Long, Long) -> Unit) {
        val body = JSONObject().put("name", name).put("stream", true)
        val conn = open(base, "/api/pull", "POST")
        try {
            OutputStreamWriter(conn.outputStream, Charsets.UTF_8).use { it.write(body.toString()) }
            val code = conn.responseCode
            if (code != 200) {
                val err = conn.errorStream?.bufferedReader()?.use { it.readText() }.orEmpty()
                throw RuntimeException("HTTP $code: $err")
            }
            BufferedReader(InputStreamReader(conn.inputStream, Charsets.UTF_8)).use { reader ->
                var line = reader.readLine()
                while (line != null) {
                    if (cancelled.get()) throw RuntimeException("Отменено пользователем")
                    if (line.isNotBlank()) {
                        val chunk = JSONObject(line)
                        val status = chunk.optString("status")
                        if ("success".equals(status, true)) return
                        onProgress(status, chunk.optLong("completed"), chunk.optLong("total"))
                    }
                    line = reader.readLine()
                }
            }
        } finally {
            conn.disconnect()
        }
    }
}
