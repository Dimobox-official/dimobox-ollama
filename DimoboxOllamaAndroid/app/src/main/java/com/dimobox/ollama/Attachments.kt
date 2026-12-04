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
    const val NO_CURRENT_FILES = "The latest user turn has no attachments. Files in earlier turns, project context, or tool results are not new attachments. Never claim a file was attached unless it is in the current turn."

    private const val MAX_IMAGE_DIM = 1280
    private const val MAX_TEXT = 1_000_000

    /** Копирует выбранный файл во внутреннюю папку; возвращает локальный путь. */
    fun importFile(context: Context, uri: Uri, displayName: String?): String {
        val dir = File(context.filesDir, "attachments").apply { mkdirs() }
        val safeName = (displayName ?: "file").replace(Regex("[^A-Za-z0-9А-Яа-я._-]"), "_")
        val target = File(dir, "${System.currentTimeMillis()}-$safeName")
        context.contentResolver.openInputStream(uri)?.use { input ->
            FileOutputStream(target).use { output -> input.copyTo(output) }
        } ?: throw RuntimeException("Не удалось открыть файл")
        return target.absolutePath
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

    /** Текстовый файл → выдержка для подстановки в текст сообщения (потоково, без чтения целиком). */
    fun textExcerpt(path: String): String {
        val file = File(path)
        val sb = StringBuilder()
        file.bufferedReader().use { reader ->
            val buf = CharArray(8192)
            var total = 0
            var n = reader.read(buf)
            while (n >= 0 && total < MAX_TEXT) {
                val take = minOf(n, MAX_TEXT - total)
                sb.append(buf, 0, take)
                total += take
                n = reader.read(buf)
            }
        }
        val note = if (file.length() > MAX_TEXT)
            "\n[Файл ${file.length() / 1048576} МБ — показан первый 1 МБ текста, модель видит только его]" else ""
        return "\n\n--- ${file.name} ---\n$sb$note"
    }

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
