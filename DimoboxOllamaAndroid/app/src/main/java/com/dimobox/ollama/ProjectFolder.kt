package com.dimobox.ollama

import android.content.Context
import android.content.Intent
import android.net.Uri
import android.provider.DocumentsContract
import android.provider.DocumentsContract.Document
import java.io.File

object ProjectFolder {
    private const val KEY = "agent_project_tree"

    private data class Entry(val uri: Uri, val name: String, val mime: String)

    private fun prefs(context: Context) = context.getSharedPreferences("dimobox", Context.MODE_PRIVATE)
    fun isSelected(context: Context) = prefs(context).contains(KEY)

    fun copyJavaProject(context: Context, destination: File) {
        val entries = children(context, root(context))
        require(entries.any { it.name == "AndroidManifest.xml" && it.mime != Document.MIME_TYPE_DIR } &&
            entries.any { it.name == "src" && it.mime == Document.MIME_TYPE_DIR }) {
            context.getString(R.string.apk_java_project_required)
        }
        var count = 0
        var size = 0L
        fun copy(entry: Entry, folder: File, depth: Int) {
            require(parts(entry.name).size == 1 && depth <= 16 && ++count <= 5000) {
                context.getString(R.string.apk_project_size)
            }
            val target = File(folder, entry.name)
            require(!target.exists()) { "Duplicate project entry: ${entry.name}" }
            if (entry.mime == Document.MIME_TYPE_DIR) {
                check(target.mkdir())
                children(context, entry).forEach { copy(it, target, depth + 1) }
            } else {
                val input = context.contentResolver.openInputStream(entry.uri) ?: error("Cannot read ${entry.name}")
                input.use { stream ->
                    target.outputStream().use { out ->
                        val buffer = ByteArray(32 * 1024)
                        while (true) {
                            val bytes = stream.read(buffer)
                            if (bytes < 0) break
                            size += bytes
                            require(size <= 256L * 1024 * 1024) { context.getString(R.string.apk_project_size) }
                            out.write(buffer, 0, bytes)
                        }
                    }
                }
            }
        }
        entries.filter { it.name in listOf("AndroidManifest.xml", "assets", "src", "res", "libs") }
            .forEach { copy(it, destination, 0) }
    }

    fun grant(context: Context, uri: Uri) {
        val flags = Intent.FLAG_GRANT_READ_URI_PERMISSION or Intent.FLAG_GRANT_WRITE_URI_PERMISSION
        try {
            context.contentResolver.takePersistableUriPermission(uri, flags)
        } catch (_: SecurityException) {
            context.contentResolver.takePersistableUriPermission(uri, Intent.FLAG_GRANT_READ_URI_PERMISSION)
        }
        val old = prefs(context).getString(KEY, null)
        prefs(context).edit().putString(KEY, uri.toString()).apply()
        if (old != null && old != uri.toString()) {
            runCatching { context.contentResolver.releasePersistableUriPermission(Uri.parse(old), flags) }
        }
    }

    private fun root(context: Context): Entry {
        val saved = prefs(context).getString(KEY, null)
            ?: error("Choose and authorize a project folder in Dimobox Settings first.")
        val tree = Uri.parse(saved)
        return Entry(DocumentsContract.buildDocumentUriUsingTree(tree, DocumentsContract.getTreeDocumentId(tree)),
            "", Document.MIME_TYPE_DIR)
    }

    private fun parts(path: String): List<String> {
        if (path.isBlank() || path == ".") return emptyList()
        require(path.length <= 512 && !path.startsWith('/') && '\\' !in path && ':' !in path)
        val pieces = path.split('/')
        require(pieces.size <= 12 && pieces.all { it.isNotBlank() && it !in listOf(".", "..") && it.none(Char::isISOControl) })
        return pieces
    }

    private fun children(context: Context, folder: Entry): List<Entry> {
        require(folder.mime == Document.MIME_TYPE_DIR) { "A path component is not a folder." }
        val parent = DocumentsContract.getDocumentId(folder.uri)
        val collection = DocumentsContract.buildChildDocumentsUriUsingTree(folder.uri, parent)
        val columns = arrayOf(Document.COLUMN_DOCUMENT_ID, Document.COLUMN_DISPLAY_NAME, Document.COLUMN_MIME_TYPE)
        return context.contentResolver.query(collection, columns, null, null, null)?.use { cursor ->
            buildList {
                while (cursor.moveToNext()) {
                    add(Entry(DocumentsContract.buildDocumentUriUsingTree(folder.uri, cursor.getString(0)),
                        cursor.getString(1), cursor.getString(2)))
                }
            }
        }.orEmpty()
    }

    private fun walk(context: Context, pieces: List<String>, create: Boolean): Entry =
        pieces.fold(root(context)) { parent, piece ->
            children(context, parent).firstOrNull { it.name == piece }
                ?: if (create) {
                    val uri = DocumentsContract.createDocument(context.contentResolver, parent.uri, Document.MIME_TYPE_DIR, piece)
                        ?: error("Could not create folder $piece")
                    Entry(uri, piece, Document.MIME_TYPE_DIR)
                } else error("Path not found: $piece")
        }

    fun list(context: Context, path: String): String =
        children(context, walk(context, parts(path), false)).take(200).joinToString("\n") { entry ->
            entry.name + if (entry.mime == Document.MIME_TYPE_DIR) "/" else ""
        }.ifBlank { "Folder is empty." }

    fun read(context: Context, path: String): String {
        val entry = walk(context, parts(path), false)
        require(entry.mime != Document.MIME_TYPE_DIR)
        val input = context.contentResolver.openInputStream(entry.uri) ?: error("Cannot open $path")
        return input.bufferedReader().use { reader ->
            val text = CharArray(32_000)
            val count = reader.read(text)
            if (count < 0) "" else String(text, 0, count)
        }
    }

    private val textual = setOf("txt", "md", "csv", "json", "xml", "html", "css", "js", "ts", "tsx",
        "jsx", "kt", "java", "kts", "gradle", "py", "ps1", "yaml", "yml", "cs", "cpp", "h", "c",
        "go", "rs", "toml", "sql", "ini", "cfg", "sh", "rb", "php", "swift")
    private val ignore = setOf(".git", ".idea", ".gradle", "build", "dist", "node_modules", "obj", "bin")
    private fun isText(name: String): Boolean {
        val lower = name.lowercase()
        return lower.substringAfterLast('.', "") in textual &&
            !Regex("""(^\.env(?:\.|$)|(?:secret|credential|password|token)s?\.[^.]+$)""").containsMatchIn(lower)
    }

    fun projectContext(context: Context, question: String): String {
        if (!isSelected(context) ||
            !Regex("""(?iu)проект|исходник|репозитори|файл|код|сборк|папк|project|source|repository|code|files?|folder|\.[a-z][a-z0-9]{0,8}\b""")
                .containsMatchIn(question)) return ""
        val folders = ArrayDeque<Pair<Entry, String>>()
        folders.add(root(context) to "")
        val files = mutableListOf<Pair<Entry, String>>()
        var scanned = 0
        while (folders.isNotEmpty() && scanned < 300 && files.size < 60) {
            val (dir, prefix) = folders.removeFirst()
            for (entry in children(context, dir)) {
                if (++scanned > 300 || files.size >= 60) break
                val path = prefix + entry.name
                if (entry.mime == Document.MIME_TYPE_DIR) {
                    if (entry.name !in ignore && !entry.name.startsWith('.') && prefix.count { it == '/' } < 4) {
                        folders.add(entry to (path + "/"))
                    }
                } else if (isText(entry.name)) files.add(entry to path)
            }
        }
        if (files.isEmpty()) return ""
        val candidates = files.filter { (entry, _) ->
            question.contains(entry.name, ignoreCase = true) ||
                entry.name.lowercase() in listOf("readme.md", "package.json", "build.gradle", "settings.gradle")
        }.sortedByDescending { (entry, _) -> question.contains(entry.name, ignoreCase = true) }.take(3)
        return buildString {
            append(files.joinToString("\n") { it.second }.take(2200))
            for ((entry, path) in candidates) {
                val text = runCatching { readText(context, entry, 1000) }.getOrNull() ?: continue
                append("\n\n").append(path).append("\n").append(text)
            }
        }
    }

    fun readProjectText(context: Context, path: String): String {
        val entry = walk(context, parts(path), false)
        require(isText(entry.name)) { context.getString(R.string.project_text_only) }
        return readText(context, entry, 12000)
    }

    private fun readText(context: Context, entry: Entry, limit: Int): String {
        require(entry.mime != Document.MIME_TYPE_DIR)
        val input = context.contentResolver.openInputStream(entry.uri) ?: error("Cannot open " + entry.name)
        return input.bufferedReader().use { reader ->
            val text = CharArray(limit)
            var length = 0
            while (length < text.size) {
                val count = reader.read(text, length, text.size - length)
                if (count <= 0) break
                length += count
            }
            String(text, 0, length)
        }
    }

    fun save(context: Context, source: File, path: String): String {
        val destination = parts(path)
        require(destination.isNotEmpty())
        val parent = walk(context, destination.dropLast(1), true)
        val name = destination.last()
        require(children(context, parent).none { it.name == name }) { "The destination already exists: $path" }
        val mime = android.webkit.MimeTypeMap.getSingleton().getMimeTypeFromExtension(name.substringAfterLast('.', ""))
            ?: "application/octet-stream"
        val resolver = context.contentResolver
        val uri = DocumentsContract.createDocument(resolver, parent.uri, mime, name)
            ?: error("Could not create $path")
        try {
            val stream = resolver.openOutputStream(uri, "w") ?: error("Cannot write $path")
            stream.use { out -> source.inputStream().use { it.copyTo(out) } }
        } catch (e: Exception) {
            runCatching { DocumentsContract.deleteDocument(resolver, uri) }
            throw e
        }
        return "Saved in authorized project folder: $path"
    }
}
