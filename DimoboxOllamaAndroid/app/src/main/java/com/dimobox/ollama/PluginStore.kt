package com.dimobox.ollama

import android.content.Context
import org.json.JSONObject
import java.io.ByteArrayOutputStream
import java.io.File
import java.io.IOException
import java.io.FileNotFoundException
import java.net.HttpURLConnection
import java.net.URL
import java.security.MessageDigest

object PluginStore {
    private const val INDEX_URL =
        "https://raw.githubusercontent.com/Dimobox-official/dimobox-ollama/main/plugins/android/index.json"
    private const val MAX_BYTES = 256 * 1024

    data class Entry(val name: String, val title: String, val desc: String, val owner: String,
                     val repo: String, val commit: String, val file: String, val sha256: String) {
        val source get() = "https://github.com/$owner/$repo/blob/$commit/$file"
    }

    data class Catalog(val entries: List<Entry>, val offlineReason: String? = null)

    private fun download(url: String): ByteArray {
        val conn = URL(url).openConnection() as HttpURLConnection
        conn.connectTimeout = 10000
        conn.readTimeout = 20000
        try {
            val code = conn.responseCode
            if (code == 404) throw FileNotFoundException("HTTP 404")
            if (code != 200) throw IOException("GitHub HTTP $code")
            return conn.inputStream.use { input ->
                val out = ByteArrayOutputStream()
                val buffer = ByteArray(8192)
                while (true) {
                    val n = input.read(buffer)
                    if (n < 0) break
                    require(out.size() + n <= MAX_BYTES) { "Файл больше 256 КБ" }
                    out.write(buffer, 0, n)
                }
                out.toByteArray()
            }
        } finally {
            conn.disconnect()
        }
    }

    fun fetchCatalog(context: Context): Catalog {
        val bundled = { context.resources.openRawResource(R.raw.plugin_catalog).bufferedReader().use { it.readText() } }
        return try {
            Catalog(parse(download(INDEX_URL).toString(Charsets.UTF_8)))
        } catch (_: FileNotFoundException) {
            Catalog(parse(bundled()))
        } catch (e: Exception) {
            Catalog(parse(bundled()), e.localizedMessage ?: "GitHub")
        }
    }

    private fun parse(text: String): List<Entry> {
        val catalog = JSONObject(text)
        require(catalog.getInt("schema_version") == 1)
        val rows = catalog.getJSONArray("entries")
        return (0 until rows.length()).map { i ->
            val o = rows.getJSONObject(i)
            val e = Entry(o.getString("name"), o.getString("title"), o.optString("desc"),
                o.getString("owner"), o.getString("repo"), o.getString("commit"),
                o.getString("file"), o.getString("sha256").lowercase())
            require(e.name.matches(Regex("[a-z0-9_]{2,40}")) &&
                listOf(e.owner, e.repo).all { it.matches(Regex("[A-Za-z0-9_.-]{1,100}")) && it !in listOf(".", "..") } &&
                e.file.split('/').all { it.matches(Regex("[A-Za-z0-9_.-]+")) && it !in listOf(".", "..") } &&
                e.file.endsWith(".json") && e.commit.matches(Regex("[0-9a-f]{40}")) &&
                e.sha256.matches(Regex("[0-9a-f]{64}")))
            e
        }
    }

    fun isInstalled(e: Entry) =
        PluginTools.all().any { it.name == e.name }

    fun install(context: Context, e: Entry) {
        val bytes = download("https://raw.githubusercontent.com/${e.owner}/${e.repo}/${e.commit}/${e.file}")
        val hash = MessageDigest.getInstance("SHA-256").digest(bytes).joinToString("") { "%02x".format(it) }
        require(hash == e.sha256) { "SHA-256 файла не совпал с каталогом" }
        require(JSONObject(bytes.toString(Charsets.UTF_8)).getString("name") == e.name) { "Имя плагина не совпало" }
        val dir = PluginTools.pluginsDir(context)
        val temp = File.createTempFile("plugin-", ".part", dir)
        try {
            temp.writeBytes(bytes)
            PluginTools.validate(temp)?.let { throw IOException(it) }
            val target = File(dir, e.name + ".json")
            require(!target.exists()) { "Плагин уже установлен" }
            check(temp.renameTo(target)) { "Не удалось сохранить файл" }
        } finally {
            temp.delete()
        }
    }
}
