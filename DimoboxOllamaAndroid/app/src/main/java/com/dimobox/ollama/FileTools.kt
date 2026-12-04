package com.dimobox.ollama

import android.content.Context
import org.json.JSONObject
import java.io.File

/** Файловые инструменты агента: чтение и запись кода в рабочей папке на телефоне. */
object FileTools {

    private var workspace: File? = null
    private var appContext: Context? = null

    fun init(context: Context) {
        appContext = context.applicationContext
        workspace = File(context.filesDir, "workspace").apply { mkdirs() }
    }

    private val changes = ThreadLocal<MutableList<String>>()
    data class Deliveries(val files: List<String>, val release: PhoneBuildTools.Release?)
    private val files = ThreadLocal<LinkedHashSet<String>>()
    private val release = ThreadLocal<PhoneBuildTools.Release>()
    fun beginChanges() {
        changes.set(mutableListOf())
        files.set(linkedSetOf())
        release.remove()
    }
    fun endChanges(): List<String> = changes.get().orEmpty().toList().also { changes.remove() }

    fun takeDeliveries(): Deliveries = Deliveries(files.get().orEmpty().takeLastFiles(), release.get()).also {
        files.remove()
        release.remove()
    }

    private fun Set<String>.takeLastFiles() = toList().takeLast(8)

    private fun deliver(file: File) { files.get()?.add(file.absolutePath) }

    private fun inside(file: File, root: File) =
        file == root || file.path.startsWith(root.path + File.separator)

    fun project(path: String): File {
        val root = checkNotNull(workspace).canonicalFile
        val file = (if (File(path).isAbsolute) File(path) else File(root, path)).canonicalFile
        require(file != root && inside(file, root) && file.isDirectory) { "Project folder not found in the workspace." }
        return file
    }

    fun artifact(path: String): File {
        require(path.isNotBlank())
        val ctx = checkNotNull(appContext)
        val root = checkNotNull(workspace)
        val file = (if (File(path).isAbsolute) File(path) else File(root, path)).canonicalFile
        val allowed = listOfNotNull(root, File(ctx.filesDir, "attachments"),
            ctx.getExternalFilesDir(android.os.Environment.DIRECTORY_DOWNLOADS),
            ctx.getExternalFilesDir(android.os.Environment.DIRECTORY_PICTURES))
        require(file.isFile && allowed.any { inside(file, it.canonicalFile) }) { "File not available in the workspace." }
        return file
    }

    fun buildApk(args: JSONObject): String {
        val file = PhoneBuildTools.build(checkNotNull(appContext), args.optString("path"), args.optString("filename"))
        deliver(file)
        return "Signed APK built successfully and attached to the chat: ${file.absolutePath}"
    }

    fun prepareRelease(args: JSONObject): String {
        val proposal = PhoneBuildTools.release(args)
        release.set(proposal)
        deliver(artifact(proposal.path))
        return "Release prepared for ${proposal.repo} at ${proposal.tag}. The user can confirm publication in chat."
    }

    private fun record(path: String, before: List<String>, after: List<String>) {
        val log = changes.get() ?: return
        val common = if (before.size.toLong() * after.size <= 1_000_000L) {
            val row = IntArray(after.size + 1)
            for (old in before) {
                var diagonal = 0
                for (j in after.indices) {
                    val previous = row[j + 1]
                    row[j + 1] = if (old == after[j]) diagonal + 1 else maxOf(row[j], previous)
                    diagonal = previous
                }
            }
            row.last()
        } else {
            val prefix = before.zip(after).takeWhile { it.first == it.second }.size
            prefix + before.asReversed().take(before.size - prefix).zip(after.asReversed().take(after.size - prefix))
                .takeWhile { it.first == it.second }.size
        }
        if (common != before.size || common != after.size) log.add("$path  +${after.size - common} −${before.size - common}")
    }

    fun workspacePath(): String = workspace?.absolutePath ?: ""

    /** Коллбек: агент записал .json в папку плагинов (для диалога «Подключить?»). Фоновый поток. */
    @Volatile var onPluginWritten: ((java.io.File) -> Unit)? = null

    /** Разрешает путь только внутри рабочей папки (защита от ../).
     *  Спец-префикс "plugins/" — папка плагинов приложения: так агент создаёт свои плагины. */
    private fun resolve(path: String): File {
        val clean = path.trim().removePrefix("/")
        val ctx = appContext
        if ((clean == "plugins" || clean.startsWith("plugins/")) && ctx != null) {
            val root = PluginTools.pluginsDir(ctx)
            val sub = clean.removePrefix("plugins").removePrefix("/")
            val target = File(root, sub).canonicalFile
            if (!inside(target, root.canonicalFile)) {
                throw RuntimeException("Путь вне папки плагинов запрещён")
            }
            return target
        }
        val root = workspace ?: throw RuntimeException("Рабочая папка не инициализирована")
        val target = File(root, clean).canonicalFile
        if (!inside(target, root.canonicalFile)) {
            throw RuntimeException("Путь вне рабочей папки запрещён")
        }
        return target
    }

    fun execute(name: String, args: JSONObject): String = when (name) {
        "fs_list" -> list(args.optString("path", "."))
        "fs_read" -> read(args.optString("path"))
        "fs_write" -> write(args.optString("path"), args.optString("content"))
        "fs_append" -> append(args.optString("path"), args.optString("content"))
        "fs_delete" -> delete(args.optString("path"))
        "fs_move" -> move(args.optString("from"), args.optString("to"))
        "fs_export" -> export(args.optString("path"))
        "fs_attach" -> {
            val file = artifact(args.optString("path"))
            deliver(file)
            "Attached to the chat: ${file.absolutePath}"
        }
        "fs_project_list" -> ProjectFolder.list(checkNotNull(appContext), args.optString("path"))
        "fs_project_read" -> ProjectFolder.read(checkNotNull(appContext), args.optString("path"))
        "fs_project_save" -> {
            val source = artifact(args.optString("source"))
            val destination = args.optString("destination").ifBlank { source.name }
            val result = ProjectFolder.save(checkNotNull(appContext), source, destination)
            deliver(source)
            result
        }
        else -> "Неизвестный инструмент: $name"
    }

    private fun append(path: String, content: String): String {
        if (path.isBlank()) return "Пустой путь."
        val file = resolve(path)
        val before = if (changes.get() != null && file.isFile) file.readLines() else emptyList()
        file.parentFile?.mkdirs()
        file.appendText(content)
        if (changes.get() != null) record(path, before, file.readLines())
        return "Дописано в $path (${file.length() / 1024} КБ всего)."
    }

    private fun delete(path: String): String {
        if (path.isBlank()) return "Пустой путь."
        val file = resolve(path)
        if (!file.exists()) return "Не существует: $path"
        val ok = if (file.isDirectory) file.deleteRecursively() else file.delete()
        return if (ok) "Удалено: $path" else "Не удалось удалить: $path"
    }

    private fun move(from: String, to: String): String {
        if (from.isBlank() || to.isBlank()) return "Нужны пути from и to."
        val src = resolve(from)
        val dst = resolve(to)
        if (!src.exists()) return "Не существует: $from"
        dst.parentFile?.mkdirs()
        return if (src.renameTo(dst)) "Перемещено: $from → $to" else "Не удалось переместить $from"
    }

    /** Копирует файл из рабочей папки в загрузки приложения — виден любому файловому менеджеру. */
    private fun export(path: String): String {
        val file = resolve(path)
        if (!file.exists() || file.isDirectory) return "Файл не найден: $path"
        val ctx = appContext ?: return "Нет контекста."
        val dir = ctx.getExternalFilesDir(android.os.Environment.DIRECTORY_DOWNLOADS)
            ?: return "Папка загрузок недоступна."
        dir.mkdirs()
        val target = File(dir, file.name)
        file.copyTo(target, overwrite = true)
        deliver(target)
        return "Экспортировано: ${target.absolutePath} (${target.length() / 1024} КБ). Файл виден в любом файловом менеджере."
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
        val before = if (changes.get() != null && file.isFile) file.readLines() else emptyList()
        file.parentFile?.mkdirs()
        var backup = ""
        if (file.exists()) {
            val bak = File(file.parentFile, file.name + ".bak")
            file.copyTo(bak, overwrite = true)
            backup = " Прежняя версия сохранена в ${file.name}.bak."
        }
        file.writeText(content)
        if (!path.trim().removePrefix("/").startsWith("plugins/")) deliver(file)
        if (changes.get() != null) record(path, before, file.readLines())
        if (path.trim().removePrefix("/").startsWith("plugins/") && file.extension == "json") {
            val problem = PluginTools.validate(file)
            if (problem == null) {
                try { onPluginWritten?.invoke(file) } catch (_: Exception) {}
                return "Файл записан: $path (${content.length} символов).$backup " +
                    "Плагин валиден — приложение спросит пользователя, подключить ли его."
            }
            return "Файл записан: $path (${content.length} символов).$backup " +
                "ВНИМАНИЕ: плагин не пройдёт проверку — $problem. Исправь файл через fs_write!"
        }
        return "Файл записан: $path (${content.length} символов).$backup"
    }
}
