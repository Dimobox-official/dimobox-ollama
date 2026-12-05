package com.dimobox.ollama

import android.content.Context
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.net.Uri
import android.util.Base64
import org.json.JSONObject
import java.io.ByteArrayOutputStream
import java.io.File
import java.io.FileOutputStream

/** Вложения сообщений: фото (base64 для vision-моделей) и текстовые файлы. */
object Attachments {
    const val NO_CURRENT_FILES = "This turn has no image attachment. Answer the message as text."

    private const val MAX_IMAGE_DIM = 1280

    /** Копирует выбранный файл во внутреннюю папку; возвращает локальный путь. */
    fun importFile(context: Context, uri: Uri, displayName: String?): String {
        val dir = File(context.filesDir, "attachments").apply { mkdirs() }
        val safeName = (displayName ?: "file").replace(Regex("[^A-Za-z0-9А-Яа-я._-]"), "_")
        val folder = File(dir, java.util.UUID.randomUUID().toString()).apply { check(mkdir()) }
        val target = File(folder, safeName.take(180).takeUnless { it.isBlank() || it == "." || it == ".." } ?: "file")
        try {
            context.contentResolver.openInputStream(uri)?.use { input ->
                FileOutputStream(target).use { output -> input.copyTo(output) }
            } ?: throw java.io.IOException("Не удалось открыть файл")
            return target.absolutePath
        } catch (e: Exception) {
            target.delete()
            folder.delete()
            throw e
        }
    }

    fun displayName(context: Context, uri: Uri): String? {
        val cursor = context.contentResolver.query(uri, null, null, null, null) ?: return null
        cursor.use {
            val idx = it.getColumnIndex(android.provider.OpenableColumns.DISPLAY_NAME)
            return if (it.moveToFirst() && idx >= 0) it.getString(idx) else null
        }
    }

    fun isImagePath(path: String): Boolean =
        path.substringAfterLast('.', "").lowercase() in listOf("png", "jpg", "jpeg", "webp")

    /** Файл → уменьшенный JPEG в base64 для поля images[] сообщения. */
    fun imageToBase64(path: String): String {
        val bounds = BitmapFactory.Options().apply { inJustDecodeBounds = true }
        BitmapFactory.decodeFile(path, bounds)
        var sample = 1
        val maxSide = maxOf(bounds.outWidth, bounds.outHeight)
        while (maxSide / (sample * 2) > MAX_IMAGE_DIM) sample *= 2
        val opts = BitmapFactory.Options().apply { inSampleSize = sample }
        var bitmap = BitmapFactory.decodeFile(path, opts)
            ?: throw RuntimeException("Не удалось прочитать изображение")
        if (maxOf(bitmap.width, bitmap.height) > MAX_IMAGE_DIM) {
            val scale = MAX_IMAGE_DIM.toFloat() / maxOf(bitmap.width, bitmap.height)
            val scaled = Bitmap.createScaledBitmap(
                bitmap, (bitmap.width * scale).toInt(), (bitmap.height * scale).toInt(), true)
            if (scaled != bitmap) bitmap.recycle()
            bitmap = scaled
        }
        val out = ByteArrayOutputStream()
        bitmap.compress(Bitmap.CompressFormat.JPEG, 85, out)
        bitmap.recycle()
        return Base64.encodeToString(out.toByteArray(), Base64.NO_WRAP)
    }

    fun fileLabel(path: String): String = File(path).name.replace(Regex("""^\d{13}-"""), "")

    private val binaryExtensions = setOf("exe", "dll", "msi", "so", "elf", "bin", "dex", "class", "gguf",
        "pdf", "doc", "xls", "ppt", "docx", "xlsx", "pptx", "iso", "7z", "rar", "tar", "gz", "mp3", "mp4", "mkv")
    private val zipExtensions = setOf("zip", "apk", "aab", "jar")
    data class Excerpt(val text: String, val partial: Boolean)

    fun excerpt(file: File, maxChars: Int): Excerpt {
        if (!file.isFile) throw java.io.IOException("File unavailable")
        if (maxChars <= 0) return Excerpt("", true)
        val type = file.extension.lowercase()
        val size = file.length()
        val metadata = "[" + type.ifBlank { "file" } + ", " + size + " bytes]"
        if (type in zipExtensions || type in binaryExtensions) {
            val text = if (type in zipExtensions && size <= 128L * 1024 * 1024) {
                try {
                    java.util.zip.ZipFile(file).use { zip ->
                        val entries = zip.entries().asSequence().take(24).joinToString("\n") {
                            it.name.filterNot(Char::isISOControl).take(160)
                        }
                        metadata + " · " + zip.size() + " entries\n" + entries
                    }
                } catch (_: java.io.IOException) { metadata }
            } else metadata
            return Excerpt(text.take(maxChars), true)
        }
        var charset = Charsets.UTF_8
        java.io.RandomAccessFile(file, "r").use { stream ->
            val start = ByteArray(minOf(256L, size).toInt())
            stream.readFully(start)
            val utf16 = start.size >= 2 && ((start[0] == (-1).toByte() && start[1] == (-2).toByte()) ||
                (start[0] == (-2).toByte() && start[1] == (-1).toByte()))
            if (!utf16 && start.any { it == 0.toByte() }) return Excerpt(metadata.take(maxChars), true)
            if (utf16) charset = Charsets.UTF_16
            if (size > 2L * 1024 * 1024 && maxChars >= 260 && !utf16) {
                val count = (maxChars - 122) / 3
                val last = size - count
                val offsets = listOf(0L, last / 2, last)
                val result = offsets.joinToString("\n") { offset ->
                    stream.seek(offset)
                    val block = ByteArray(count)
                    stream.readFully(block)
                    "[Byte $offset]\n" + block.toString(Charsets.UTF_8).trimStart('\uFEFF', '\uFFFD')
                }
                return Excerpt(result.take(maxChars), true)
            }
        }
        return file.bufferedReader(charset).use { reader ->
            val buffer = CharArray(maxChars)
            var offset = 0
            while (offset < buffer.size) {
                val count = reader.read(buffer, offset, buffer.size - offset)
                if (count < 1) break
                offset += count
            }
            Excerpt(String(buffer, 0, offset).trimStart('\uFEFF'), reader.read() != -1)
        }
    }

    data class TextBundle(val text: String, val partial: Int, val unreadable: Int)

    fun textBundle(paths: List<String>, budget: Int): TextBundle {
        if (paths.isEmpty()) return TextBundle("", 0, 0)
        val limit = (budget / paths.size - 40).coerceIn(0, 24_000)
        var clipped = 0
        var inaccessible = 0
        val content = buildString {
            append("\n\n[Attachment excerpts. Only analyse the supplied text.]\n")
            for ((index, path) in paths.withIndex()) {
                if (length + 40 >= budget) {
                    clipped += paths.size - index
                    break
                }
                val name = fileLabel(path)
                append("\n[").append(name.take(48)).append("]\n")
                try {
                    val sample = excerpt(File(path), minOf(limit, (budget - length - 20).coerceAtLeast(0)))
                    append(sample.text)
                    if (sample.partial) {
                        append("\n[Excerpt only]\n")
                        clipped++
                    }
                } catch (_: java.io.IOException) {
                    append("[Unreadable]\n")
                    inaccessible++
                }
            }
        }
        return TextBundle(content, clipped, inaccessible)
    }

    fun textBudget(context: Int, questionLength: Int, withImage: Boolean): Int =
        (context * (if (withImage) 1 else 2) - questionLength - 640).coerceIn(600, 48_000)

    /** Собирает сообщение user для /api/chat с картинками из message-JSON. */
    fun toApiMessage(message: JSONObject): JSONObject {
        val api = JSONObject()
            .put("role", message.optString("role"))
            .put("content", message.optString("content"))
        val images = message.optJSONArray("images")
        if (images != null && images.length() > 0) {
            val encoded = org.json.JSONArray()
            for (i in 0 until images.length()) {
                val path = images.getString(i)
                if (File(path).exists()) encoded.put(imageToBase64(path))
            }
            if (encoded.length() > 0) api.put("images", encoded)
        }
        return api
    }
}
