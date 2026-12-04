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

    fun grant(context: Context, uri: Uri) {
        val flags = Intent.FLAG_GRANT_READ_URI_PERMISSION or Intent.FLAG_GRANT_WRITE_URI_PERMISSION
        context.contentResolver.takePersistableUriPermission(uri, flags)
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
