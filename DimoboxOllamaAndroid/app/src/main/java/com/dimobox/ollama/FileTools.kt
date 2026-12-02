package com.dimobox.ollama

import android.content.Context
import org.json.JSONObject
import java.io.File

/** Файловые инструменты агента: чтение и запись кода в рабочей папке на телефоне. */
object FileTools {

    private var workspace: File? = null

    fun init(context: Context) {
        workspace = File(context.filesDir, "workspace").apply { mkdirs() }
    }

    fun workspacePath(): String = workspace?.absolutePath ?: ""

    /** Разрешает путь только внутри рабочей папки (защита от ../). */
    private fun resolve(path: String): File {
        val root = workspace ?: throw RuntimeException("Рабочая папка не инициализирована")
        val target = File(root, path.trim().removePrefix("/")).canonicalFile
        if (!target.path.startsWith(root.canonicalPath)) {
            throw RuntimeException("Путь вне рабочей папки запрещён")
        }
        return target
    }

    fun execute(name: String, args: JSONObject): String = when (name) {
        "fs_list" -> list(args.optString("path", "."))
        "fs_read" -> read(args.optString("path"))
        "fs_write" -> write(args.optString("path"), args.optString("content"))
        else -> "Неизвестный инструмент: $name"
    }

    private fun list(path: String): String {
        val dir = resolve(path)
        if (!dir.exists()) return "Папка не существует: $path"
        if (!dir.isDirectory) return "Это файл, а не папка: $path"
        val sb = StringBuilder("Содержимое $path (рабочая папка ${workspacePath()}):\n")
        var count = 0
        fun walk(f: File, depth: Int, prefix: String) {
            if (count >= 200 || depth > 3) return
            f.listFiles()?.sortedBy { it.name }?.forEach { child ->
                if (count >= 200) return
                count++
                sb.append(prefix)
                    .append(if (child.isDirectory) "📁 " else "📄 ")
                    .append(child.name)
                    .append(if (child.isDirectory) "/" else " (${child.length() / 1024} КБ)")
                    .append('\n')
                if (child.isDirectory) walk(child, depth + 1, "$prefix  ")
            }
        }
        walk(dir, 0, "")
        if (count == 0) sb.append("(пусто)")
        return sb.toString()
    }

    private fun read(path: String): String {
        val file = resolve(path)
        if (!file.exists()) return "Файл не найден: $path"
        val sb = StringBuilder()
        file.bufferedReader().use { reader ->
            val buf = CharArray(8192)
            var total = 0
            var n = reader.read(buf)
            while (n >= 0 && total < 1_000_000) {
                val take = minOf(n, 1_000_000 - total)
                sb.append(buf, 0, take)
                total += take
                n = reader.read(buf)
            }
        }
        val note = if (file.length() > 1_000_000)
            "\n[Файл ${file.length() / 1048576} МБ — показан первый 1 МБ; попроси прочитать кусками через смещение, если нужно дальше]" else ""
        return "--- $path ---\n$sb$note"
    }

    private fun write(path: String, content: String): String {
        if (path.isBlank()) return "Пустой путь."
        val file = resolve(path)
        file.parentFile?.mkdirs()
        var backup = ""
        if (file.exists()) {
            val bak = File(file.parentFile, file.name + ".bak")
            file.copyTo(bak, overwrite = true)
            backup = " Прежняя версия сохранена в ${file.name}.bak."
        }
        file.writeText(content)
        return "Файл записан: $path (${content.length} символов).$backup"
    }
}
