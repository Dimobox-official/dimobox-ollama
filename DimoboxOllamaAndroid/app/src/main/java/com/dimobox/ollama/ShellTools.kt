package com.dimobox.ollama

import android.content.Context
import org.json.JSONObject
import java.io.File
import java.util.concurrent.TimeUnit

/**
 * Shell-песочница: выполнение команд через /system/bin/sh (toybox: ls, cat, cp,
 * mv, mkdir, grep, find, curl и др.) — работает без root в пределах прав приложения.
 * Опциональный root-режим (su) включается пользователем в «Продвинутых» и только
 * если устройство рутировано. Рабочая папка — workspace приложения.
 */
object ShellTools {

    private const val MAX_OUTPUT = 65536
    private const val DEFAULT_TIMEOUT_SEC = 120L
    private const val MAX_TIMEOUT_SEC = 600L

    private var appContext: Context? = null

    fun init(context: Context) {
        appContext = context.applicationContext
    }

    fun shellEnabled(context: Context): Boolean =
        context.getSharedPreferences("dimobox", Context.MODE_PRIVATE).getBoolean("shell_enabled", true)

    fun rootEnabled(context: Context): Boolean =
        context.getSharedPreferences("dimobox", Context.MODE_PRIVATE).getBoolean("shell_root", false)

    fun termuxEnabled(context: Context): Boolean =
        context.getSharedPreferences("dimobox", Context.MODE_PRIVATE).getBoolean("shell_termux", true)

    /** Process.waitFor(timeout, unit) есть только с API 26; minSdk 24 — опрашиваем exitValue(). */
    private fun waitForCompat(p: Process, timeout: Long, unit: TimeUnit): Boolean {
        if (android.os.Build.VERSION.SDK_INT >= 26) return p.waitFor(timeout, unit)
        val deadline = System.currentTimeMillis() + unit.toMillis(timeout)
        while (true) {
            try {
                p.exitValue()
                return true
            } catch (_: IllegalThreadStateException) {
                if (System.currentTimeMillis() >= deadline) return false
                Thread.sleep(100)
            }
        }
    }

    fun suAvailable(): Boolean {
        val paths = listOf("/system/bin/su", "/system/xbin/su", "/sbin/su", "/su/bin/su", "/magisk/su")
        if (paths.any { File(it).exists() }) return true
        return try {
            val p = ProcessBuilder("sh", "-c", "command -v su").start()
            waitForCompat(p, 3, TimeUnit.SECONDS)
            p.inputStream.bufferedReader().readText().isNotBlank()
        } catch (_: Exception) {
            false
        }
    }

    fun execute(name: String, args: JSONObject): String {
        if (name != "shell_exec") return "Неизвестный инструмент: $name"
        val ctx = appContext ?: return "Shell не инициализирован."
        if (!shellEnabled(ctx)) return "Shell-песочница выключена пользователем (Настройки → Продвинутые)."
        val command = args.optString("command").trim()
        if (command.isEmpty()) return "Пустая команда."
        val timeout = args.optLong("timeout_sec", DEFAULT_TIMEOUT_SEC).coerceIn(5L, MAX_TIMEOUT_SEC)

        // Приоритет бэкендов: Termux (полный Linux) → root (su) → sh-песочница.
        if (termuxEnabled(ctx) && TermuxBridge.isInstalled(ctx)) {
            if (TermuxBridge.permissionGranted(ctx)) {
                return TermuxBridge.execute(ctx, command, timeout)
            }
            return "[sandbox] Termux установлен, но нет разрешения «Выполнять команды в Termux» " +
                "(Настройки → Продвинутые). Команда выполнена в песочнице:\n" +
                runLocal(ctx, command, timeout, useRoot = false)
        }

        return runLocal(ctx, command, timeout, rootEnabled(ctx) && suAvailable())
    }

    /** Локальное выполнение: sh-песочница или su (root-режим). */
    private fun runLocal(ctx: Context, command: String, timeout: Long, useRoot: Boolean): String {
        val workspace = File(ctx.filesDir, "workspace").apply { mkdirs() }
        val argv = if (useRoot) listOf("su", "-c", command) else listOf("sh", "-c", command)

        return try {
            val pb = ProcessBuilder(argv)
                .directory(workspace)
                .redirectErrorStream(true)
            val env = pb.environment()
            env["HOME"] = workspace.absolutePath
            env["TMPDIR"] = ctx.cacheDir.absolutePath
            env["PATH"] = "/system/bin:/system/xbin:/sbin:/vendor/bin" + (env["PATH"]?.let { ":$it" } ?: "")
            val process = pb.start()
            val output = StringBuilder()
            val reader = process.inputStream.bufferedReader()
            val readerThread = Thread {
                try {
                    val buf = CharArray(4096)
                    var n = reader.read(buf)
                    while (n >= 0) {
                        if (output.length < MAX_OUTPUT) output.append(buf, 0, n)
                        n = reader.read(buf)
                    }
                } catch (_: Exception) {
                }
            }
            readerThread.start()
            val finished = waitForCompat(process, timeout, TimeUnit.SECONDS)
            if (!finished) {
                process.destroy()
                Thread.sleep(300)
                if (android.os.Build.VERSION.SDK_INT >= 26) process.destroyForcibly()
            }
            readerThread.join(2000)
            var text = output.toString()
            if (text.length > MAX_OUTPUT) text = text.substring(0, MAX_OUTPUT) + "\n[Вывод обрезан]"
            val mode = if (useRoot) "root" else "sandbox"
            if (!finished) "[$mode] Команда прервана по таймауту ${timeout}с.\n$text"
            else "[$mode] exit=${process.exitValue()}\n$text".trimEnd()
        } catch (e: Exception) {
            "Ошибка shell: ${e.message ?: e.javaClass.simpleName}"
        }
    }
}
