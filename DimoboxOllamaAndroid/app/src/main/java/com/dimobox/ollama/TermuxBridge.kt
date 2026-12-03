package com.dimobox.ollama

import android.content.BroadcastReceiver
import android.app.PendingIntent
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.os.Bundle
import androidx.core.content.ContextCompat
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicInteger

/**
 * Мост в Termux: отправка команд в com.termux.app.RunCommandService
 * (action com.termux.RUN_COMMAND) и ожидание результата через
 * PendingIntent -> TermuxResultReceiver. Даёт полноценный Linux-окруж:
 * bash, python, git, nodejs, clang и любые пакеты `pkg install`.
 *
 * Требования на устройстве пользователя:
 *  - установлен Termux (>= 0.109), запущен хотя бы раз (bootstrap);
 *  - в ~/.termux/termux.properties строка allow-external-apps=true;
 *  - выдано разрешение com.termux.permission.RUN_COMMAND (диалог Android).
 */
object TermuxBridge {

    val CONNECT_COMMAND = """mkdir -p ~/.termux && touch ~/.termux/termux.properties && sed -i '/^[[:space:]]*allow-external-apps[[:space:]]*=/d' ~/.termux/termux.properties && echo 'allow-external-apps=true' >> ~/.termux/termux.properties && termux-reload-settings"""
    const val TERMUX_PACKAGE = "com.termux"
    const val PERMISSION_RUN_COMMAND = "com.termux.permission.RUN_COMMAND"

    private const val ACTION_RUN_COMMAND = "com.termux.RUN_COMMAND"
    private const val SERVICE_RUN_COMMAND = "com.termux.app.RunCommandService"
    private const val PREFIX = "/data/data/com.termux/files"
    private const val BASH = "$PREFIX/usr/bin/bash"
    private const val HOME = "$PREFIX/home"

    private const val EXTRA_PATH = "com.termux.RUN_COMMAND_PATH"
    private const val EXTRA_ARGUMENTS = "com.termux.RUN_COMMAND_ARGUMENTS"
    private const val EXTRA_WORKDIR = "com.termux.RUN_COMMAND_WORKDIR"
    private const val EXTRA_BACKGROUND = "com.termux.RUN_COMMAND_BACKGROUND"
    private const val EXTRA_STDIN = "com.termux.RUN_COMMAND_STDIN"
    private const val EXTRA_PENDING_INTENT = "com.termux.RUN_COMMAND_PENDING_INTENT"

    const val EXTRA_RESULT_BUNDLE = "result"
    const val EXTRA_EXECUTION_ID = "com.dimobox.ollama.TERMUX_EXECUTION_ID"

    private const val MAX_OUTPUT = 65536
    private const val MAX_WAIT_EXTRA_SEC = 15L

    private val results = ConcurrentHashMap<Int, Bundle>()
    private val latches = ConcurrentHashMap<Int, CountDownLatch>()
    private val nextId = AtomicInteger(1)

    fun isInstalled(context: Context): Boolean = try {
        context.packageManager.getPackageInfo(TERMUX_PACKAGE, 0)
        true
    } catch (_: PackageManager.NameNotFoundException) {
        false
    } catch (_: Exception) {
        false
    }

    fun permissionGranted(context: Context): Boolean =
        ContextCompat.checkSelfPermission(context, PERMISSION_RUN_COMMAND) ==
            PackageManager.PERMISSION_GRANTED

    /** Принимает результат только для команды, которую ещё ждёт вызывающий поток. */
    fun onResult(executionId: Int, bundle: Bundle?) {
        val latch = latches[executionId] ?: return
        if (bundle != null) results[executionId] = bundle
        latch.countDown()
    }

    /**
     * Выполняет скрипт bash внутри Termux и ждёт результат до timeoutSec секунд.
     * Возвращает человекочитаемую строку с префиксом [termux].
     */
    fun execute(context: Context, command: String, timeoutSec: Long, interactive: Boolean = false,
                onStarted: (() -> Unit)? = null): String {
        if (!isInstalled(context)) {
            return "[termux] Termux не установлен. Установите Termux (GitHub/F-Droid), " +
                "запустите его один раз и добавьте allow-external-apps=true в " +
                "~/.termux/termux.properties."
        }
        if (!permissionGranted(context)) {
            return "[termux] Нет разрешения «Выполнять команды в Termux». " +
                "Откройте Настройки → Продвинутые и включите Termux-режим заново, " +
                "либо выдайте разрешение в настройках приложения."
        }

        val id = nextId.getAndIncrement()
        val latch = CountDownLatch(1)
        latches[id] = latch
        try {
            val resultIntent = Intent(context, TermuxResultReceiver::class.java)
                .putExtra(EXTRA_EXECUTION_ID, id)
            val pendingIntent = PendingIntent.getBroadcast(
                context, id, resultIntent,
                PendingIntent.FLAG_MUTABLE or PendingIntent.FLAG_ONE_SHOT
            )
            val runIntent = Intent(ACTION_RUN_COMMAND).apply {
                setClassName(TERMUX_PACKAGE, SERVICE_RUN_COMMAND)
                putExtra(EXTRA_PATH, BASH)
                putExtra(EXTRA_ARGUMENTS, arrayOf("-lc", command))
                putExtra(EXTRA_WORKDIR, HOME)
                putExtra(EXTRA_BACKGROUND, !interactive)
                if (interactive) putExtra("com.termux.RUN_COMMAND_SESSION_ACTION", "0")
                putExtra(EXTRA_PENDING_INTENT, pendingIntent)
            }
            ContextCompat.startForegroundService(context, runIntent)
            onStarted?.invoke()
        } catch (e: Exception) {
            latches.remove(id)
            return "[termux] Не удалось отправить команду в Termux: " +
                (e.message ?: e.javaClass.simpleName) +
                ". Откройте Termux вручную один раз и повторите."
        }

        val waitSec = (timeoutSec + MAX_WAIT_EXTRA_SEC).coerceAtMost(660L)
        val finished = try {
            latch.await(waitSec, TimeUnit.SECONDS)
        } catch (_: InterruptedException) {
            false
        }
        latches.remove(id)
        val bundle = results.remove(id)
        if (!finished) {
            return "[termux] Таймаут ожидания результата ${waitSec}с. " +
                "Если команда долгая, увеличьте timeout_sec."
        }

        // В Termux успех = Errno.ERRNO_SUCCESS = Activity.RESULT_OK = -1,
        // 0 = отменено (RESULT_CANCELED), >0 = реальный код ошибки.
        if (bundle == null) return "[termux] Нет результата от службы Termux."
        val err = bundle.getInt("err", -1)
        val errmsg = bundle.getString("errmsg", "") ?: ""
        if (err != -1) {
            return "[termux] Ошибка Termux ($err): $errmsg"
        }
        var stdout = bundle.getString("stdout", "") ?: ""
        val stderr = bundle.getString("stderr", "") ?: ""
        val exitCode = bundle.getInt("exitCode", 0)
        val stdoutOrigLen = bundle.getString("stdout_original_length")?.toIntOrNull() ?: stdout.length
        if (stdout.length > MAX_OUTPUT) {
            stdout = stdout.substring(0, MAX_OUTPUT) + "\n[Вывод обрезан]"
        }
        val truncated = if (stdoutOrigLen > stdout.length)
            "\n[Termux передал $stdoutOrigLen символов, показана часть]" else ""
        val errPart = if (stderr.isNotBlank()) "\n--- stderr ---\n$stderr" else ""
        return "[termux] exit=$exitCode\n$stdout$errPart$truncated".trimEnd()
    }
}

/** Принимает PendingIntent-результат от Termux и передаёт в TermuxBridge. */
class TermuxResultReceiver : BroadcastReceiver() {
    override fun onReceive(context: Context, intent: Intent) {
        val id = intent.getIntExtra(TermuxBridge.EXTRA_EXECUTION_ID, -1)
        val bundle = intent.getBundleExtra(TermuxBridge.EXTRA_RESULT_BUNDLE)
        bundle?.classLoader = context.classLoader
        if (id >= 0) TermuxBridge.onResult(id, bundle)
    }
}
