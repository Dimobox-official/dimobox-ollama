package com.dimobox.ollama

import android.content.Context
import org.json.JSONObject
import java.io.File
import java.io.InputStream
import java.net.InetAddress
import java.net.ServerSocket
import java.util.UUID
import java.util.zip.ZipEntry
import java.util.zip.ZipOutputStream

/** Exchanges temporary project and artifact files with Termux on this device. */
object PhoneBuildTools {
    private const val MAX_TRANSFER = 256L * 1024 * 1024
    private val repoPattern = Regex("[A-Za-z0-9][A-Za-z0-9-]{0,38}/[A-Za-z0-9_][A-Za-z0-9_.-]{0,99}")
    private val tagPattern = Regex("[A-Za-z0-9][A-Za-z0-9_.-]{0,99}")
    private val namePattern = Regex("[A-Za-z0-9][A-Za-z0-9_.-]{0,79}\\.apk", RegexOption.IGNORE_CASE)

    data class Release(val path: String, val repo: String, val tag: String) {
        fun json() = JSONObject().put("path", path).put("repo", repo).put("tag", tag)
    }

    fun release(args: JSONObject): Release {
        val repo = args.optString("repo").trim().removePrefix("https://github.com/").trimEnd('/')
        val tag = args.optString("tag").trim()
        require(repoPattern.matches(repo) && ".." !in repo && tagPattern.matches(tag) && ".." !in tag) {
            "Enter a GitHub repository as owner/repo and a valid tag such as v1.0.0."
        }
        val file = FileTools.artifact(args.optString("path"))
        require(file.isFile) { "Build or create the artifact first." }
        return Release(file.absolutePath, repo, tag)
    }

    fun build(context: Context, path: String, requestedName: String): File {
        val name = requestedName.ifBlank { "app-debug.apk" }
        require(namePattern.matches(name)) { "Use an APK name such as MyApp.apk." }
        requireTermux(context)
        val staging = File(context.cacheDir, "apk-${UUID.randomUUID()}").apply { check(mkdir()) }
        try {
            val project = if (path == "@selected") File(staging, "selected").apply {
                check(mkdir())
                ProjectFolder.copyJavaProject(context, this)
            }.canonicalFile else FileTools.project(path)
            val archive = File(staging, "source.zip")
            if (File(project, "game.json").isFile || project.name == AndroidGameDev.LEGACY_ID && File(project,"index.html").isFile) {
                val game = AndroidGameDev.open(context, project.name)
                require(game.source.parentFile?.canonicalFile == project)
                archive.outputStream().use { AndroidGameDev.export(game, it) }
            } else {
                require(File(project, "AndroidManifest.xml").isFile && File(project, "src").isDirectory) {
                    context.getString(R.string.apk_java_project_required)
                }
                archive.outputStream().use { file ->
                    ZipOutputStream(file).use { zip ->
                        val entries = sequenceOf("AndroidManifest.xml", "assets", "src", "res", "libs")
                            .map { File(project, it) }.filter { it.exists() }
                            .flatMap { it.walkTopDown().maxDepth(20).onEnter { dir -> dir.canonicalFile == dir.absoluteFile } }
                            .filter { it.isFile && !it.name.endsWith(".bak") }
                        var total = 0L
                        for (entry in entries) {
                            require(entry.canonicalFile == entry.absoluteFile)
                            total += entry.length()
                            require(total <= MAX_TRANSFER) { "The project is too large for the phone builder." }
                            zip.putNextEntry(ZipEntry("project/${entry.relativeTo(project).invariantSeparatorsPath}"))
                            entry.inputStream().use { it.copyTo(zip) }
                            zip.closeEntry()
                        }
                    }
                }
            }
            val apk = File(staging, name)
            val root = if (File(project, "game.json").isFile || project.name == AndroidGameDev.LEGACY_ID && File(project, "index.html").isFile)
                project.name else "project"
            Bridge(archive, apk).use { relay ->
                termux(context, """
                    set -e
                    command -v build-apk >/dev/null || { echo 'Install Android SDK in Dimobox Terminal first.' >&2; exit 1; }
                    work=$(mktemp -d)
                    trap 'rm -rf -- "${'$'}work"' EXIT
                    cd "${'$'}work"
                    curl -fsS --noproxy '*' '${relay.sourceUrl}' -o source.zip
                    jar xf source.zip
                    DIMOBOX_SKIP_DOWNLOADS=1 build-apk '$root' '$name'
                    curl -fsS --noproxy '*' -H 'Expect:' --upload-file '$root/build/$name' '${relay.outputUrl}'
                """.trimIndent(), 300)
            }
            require(apk.isFile && apk.length() > 0) { "Termux did not return an APK." }
            val dir = File(context.filesDir, "workspace/artifacts/${UUID.randomUUID().toString().take(12)}")
                .apply { check(mkdirs()) }
            return apk.copyTo(File(dir, name))
        } finally {
            staging.deleteRecursively()
        }
    }

    fun publish(context: Context, release: Release): String {
        val valid = release(release.json())
        val file = FileTools.artifact(valid.path)
        requireTermux(context)
        val safeName = file.name.replace(Regex("[^a-zA-Z0-9_.-]"), "_").trimStart('.', '-')
            .ifBlank { "artifact" }
        Bridge(file, null).use { relay ->
            val output = termux(context, """
                set -e
                command -v gh >/dev/null || { echo 'pkg install gh' >&2; exit 1; }
                GH_PROMPT_DISABLED=1 gh auth status --hostname github.com >/dev/null 2>&1 ||
                    { echo 'gh auth login --hostname github.com --web' >&2; exit 1; }
                work=$(mktemp -d)
                trap 'rm -rf -- "${'$'}work"' EXIT
                cd "${'$'}work"
                curl -fsS --noproxy '*' '${relay.sourceUrl}' -o '$safeName'
                GH_PROMPT_DISABLED=1 gh release create '${valid.tag}' './$safeName' --repo 'github.com/${valid.repo}'                     --title '${valid.tag}' --notes 'Built with Dimobox on Android.'
            """.trimIndent(), 300)
            return output.lineSequence().firstOrNull {
                it.startsWith("https://github.com/${valid.repo}/releases/", ignoreCase = true)
            } ?: error(output)
        }
    }

    private fun requireTermux(context: Context) {
        require(ShellTools.termuxEnabled(context) && TermuxBridge.isInstalled(context) &&
            TermuxBridge.permissionGranted(context)) { "Connect Termux in Dimobox settings first." }
    }

    private fun termux(context: Context, command: String, timeout: Long): String {
        val result = TermuxBridge.execute(context, command, timeout)
        check(result.lineSequence().firstOrNull() == "[termux] exit=0") {
            if (result.length <= 2400) result else result.take(180) + "\n…\n" + result.takeLast(2100)
        }
        return result
    }

    private class Bridge(private val source: File, private val output: File?) : AutoCloseable {
        private val server = ServerSocket(0, 4, InetAddress.getByName("127.0.0.1"))
        private val key = UUID.randomUUID().toString()
        private val origin = "http://127.0.0.1:${server.localPort}/$key"
        val sourceUrl = "$origin/source"
        val outputUrl = "$origin/result"

        init {
            require(source.length() <= MAX_TRANSFER)
            Thread({
                while (!server.isClosed) {
                    val socket = runCatching { server.accept() }.getOrNull() ?: break
                    socket.use { client ->
                        runCatching {
                            client.soTimeout = 8000
                            val input = client.getInputStream().buffered()
                            val out = client.getOutputStream().buffered()
                            val line = input.headerLine()
                            val headers = mutableMapOf<String, String>()
                            for (i in 0 until 40) {
                                val header = input.headerLine()
                                if (header.isEmpty()) break
                                headers[header.substringBefore(':').lowercase()] = header.substringAfter(':').trim()
                            }
                            when {
                                line == "GET /$key/source HTTP/1.1" -> {
                                    out.write("HTTP/1.1 200 OK\r\nContent-Length: ${source.length()}\r\nConnection: close\r\n\r\n".toByteArray())
                                    source.inputStream().use { it.copyTo(out) }
                                }
                                line == "PUT /$key/result HTTP/1.1" && output != null && !output.exists() -> {
                                    var left = headers["content-length"]?.toLongOrNull() ?: 0L
                                    require(left in 1..MAX_TRANSFER)
                                    val tmp = File(output.parentFile, output.name + ".part")
                                    tmp.outputStream().use { file ->
                                        val buffer = ByteArray(16 * 1024)
                                        while (left > 0) {
                                            val read = input.read(buffer, 0, minOf(left, buffer.size.toLong()).toInt())
                                            check(read > 0)
                                            file.write(buffer, 0, read)
                                            left -= read
                                        }
                                    }
                                    check(tmp.renameTo(output))
                                    out.write("HTTP/1.1 200 OK\r\nContent-Length: 0\r\nConnection: close\r\n\r\n".toByteArray())
                                }
                                else -> out.write("HTTP/1.1 404 Not Found\r\nContent-Length: 0\r\nConnection: close\r\n\r\n".toByteArray())
                            }
                            out.flush()
                        }
                    }
                }
            }, "Dimobox-Termux-transfer").apply { isDaemon = true; start() }
        }

        private fun InputStream.headerLine(): String {
            val line = StringBuilder()
            repeat(4096) {
                val ch = read()
                check(ch >= 0)
                if (ch == 10) return line.toString().trimEnd('\r')
                line.append(ch.toChar())
            }
            error("Request header too large")
        }

        override fun close() { server.close() }
    }
}
