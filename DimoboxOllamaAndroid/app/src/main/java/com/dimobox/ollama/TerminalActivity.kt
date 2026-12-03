package com.dimobox.ollama

import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.text.method.ScrollingMovementMethod
import android.view.inputmethod.EditorInfo
import android.widget.Button
import android.widget.EditText
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.TextView
import androidx.appcompat.app.AppCompatActivity
import java.io.BufferedWriter
import java.io.OutputStreamWriter

/**
 * Видимое окно терминала. Пользователь и ИИ-агент (через автопилот — он видит
 * этот экран и умеет вводить текст) выполняют команды в одном из бэкендов:
 *  - Termux (полный Linux: bash, python3, git, clang, proot-distro/Ubuntu);
 *  - root (su), если включён и устройство рутировано;
 *  - sh-песочница приложения (постоянная сессия: cd и переменные сохраняются).
 */
class TerminalActivity : AppCompatActivity() {

    private lateinit var output: TextView
    private lateinit var scroll: ScrollView
    private lateinit var input: EditText
    private val handler = Handler(Looper.getMainLooper())

    private var process: Process? = null
    private var writer: BufferedWriter? = null
    @Volatile private var useTermux = false
    @Volatile private var busy = false

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        ShellTools.init(this)
        AdbTools.init(this)

        useTermux = ShellTools.termuxEnabled(this) &&
            TermuxBridge.isInstalled(this) && TermuxBridge.permissionGranted(this)
        val useRoot = !useTermux && ShellTools.rootEnabled(this) && ShellTools.suAvailable()

        title = getString(
            R.string.terminal_title
        ) + " — " + getString(
            when {
                useTermux -> R.string.terminal_mode_termux
                useRoot -> R.string.terminal_mode_root
                else -> R.string.terminal_mode_sandbox
            }
        )

        output = TextView(this).apply {
            typeface = android.graphics.Typeface.MONOSPACE
            textSize = 12f
            setTextIsSelectable(true)
            movementMethod = ScrollingMovementMethod()
        }
        scroll = ScrollView(this).apply { addView(output) }
        input = EditText(this).apply {
            typeface = android.graphics.Typeface.MONOSPACE
            hint = getString(R.string.terminal_hint)
            setSingleLine()
            imeOptions = EditorInfo.IME_ACTION_SEND
        }
        val send = Button(this).apply { text = getString(R.string.send) }
        val row = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            addView(input, LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f))
            addView(send)
        }
        val ubuntu = Button(this).apply {
            text = getString(R.string.terminal_install_ubuntu)
            isEnabled = useTermux
            setOnClickListener { installUbuntu() }
        }
        val sdkButton = Button(this).apply {
            text = getString(R.string.sdk_button)
            isEnabled = useTermux
            setOnClickListener { installAndroidSdk() }
        }
        val adbButton = Button(this).apply {
            text = getString(R.string.adb_button)
            setOnClickListener { showAdbDialog() }
        }
        val buttons = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            addView(ubuntu, LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f))
            addView(sdkButton, LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f))
            addView(adbButton, LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f))
        }
        val root = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            addView(scroll, LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, 0, 1f))
            addView(buttons)
            addView(row)
        }
        setContentView(root)

        if (!useTermux) startSession(useRoot)
        append(getString(R.string.terminal_welcome) + "\n")

        val run: () -> Unit = {
            val cmd = input.text.toString()
            if (cmd.isNotBlank() && !busy) {
                input.text.clear()
                runCommand(cmd)
            }
        }
        send.setOnClickListener { run() }
        input.setOnEditorActionListener { _, actionId, _ ->
            if (actionId == EditorInfo.IME_ACTION_SEND) { run(); true } else false
        }
    }

    /** Постоянная локальная сессия sh/su: cd, переменные и история живут между командами. */
    private fun startSession(useRoot: Boolean) {
        try {
            val pb = ProcessBuilder(if (useRoot) listOf("su") else listOf("sh"))
                .directory(java.io.File(filesDir, "workspace").apply { mkdirs() })
                .redirectErrorStream(true)
            val env = pb.environment()
            env["HOME"] = java.io.File(filesDir, "workspace").absolutePath
            env["TMPDIR"] = cacheDir.absolutePath
            env["PATH"] = "/system/bin:/system/xbin:/sbin:/vendor/bin" + (env["PATH"]?.let { ":$it" } ?: "")
            env["PS1"] = ""
            val p = pb.start()
            process = p
            writer = BufferedWriter(OutputStreamWriter(p.outputStream))
            Thread {
                val reader = p.inputStream.bufferedReader()
                val buf = CharArray(4096)
                try {
                    var n = reader.read(buf)
                    while (n >= 0) {
                        append(String(buf, 0, n))
                        n = reader.read(buf)
                    }
                } catch (_: Exception) {
                }
            }.start()
        } catch (e: Exception) {
            append(getString(R.string.terminal_error) + ": " + (e.message ?: "") + "\n")
        }
    }

    private fun runCommand(cmd: String) {
        append("$ $cmd\n")
        if (useTermux) {
            busy = true
            val interactive = Regex("""^pkg\s+(up|upgrade)(?:\s|$)""").containsMatchIn(cmd.trim())
            append(getString(if (interactive) R.string.terminal_interactive else R.string.terminal_running) + "\n")
            Thread {
                val result = TermuxBridge.execute(this, cmd, 600L, interactive) {
                    if (interactive) runOnUiThread {
                        packageManager.getLaunchIntentForPackage(TermuxBridge.TERMUX_PACKAGE)?.let {
                            if (!isFinishing && !isDestroyed) startActivity(it)
                        }
                    }
                }
                busy = false
                append(result.removePrefix("[termux] ") + "\n")
            }.start()
        } else {
            val w = writer
            if (w == null) {
                append(getString(R.string.terminal_error) + "\n")
                return
            }
            Thread {
                try {
                    // Маркер конца команды, чтобы вывод не слипался.
                    w.write(cmd + "\nprintf '\\n__DONE__$?\\n'\n")
                    w.flush()
                } catch (e: Exception) {
                    append(getString(R.string.terminal_error) + ": " + (e.message ?: "") + "\n")
                }
            }.start()
        }
    }

    /** Установка Ubuntu через proot-distro в Termux (интернет нужен, ~5–10 минут). */
    private fun installUbuntu() {
        if (busy) return
        busy = true
        append(getString(R.string.terminal_installing_ubuntu) + "\n")
        Thread {
            val result = TermuxBridge.execute(
                this,
                "pkg install -y proot-distro && proot-distro install ubuntu && " +
                    "echo UBUNTU_READY || echo UBUNTU_FAIL",
                600L
            )
            busy = false
            append(result + "\n")
            append(
                getString(
                    if (result.contains("UBUNTU_READY")) R.string.terminal_ubuntu_ready
                    else R.string.terminal_ubuntu_fail
                ) + "\n"
            )
        }.start()
    }

    /** Среда сборки APK на телефоне: aapt2, d8, apksigner, JDK + скрипт build-apk (через Termux). */
    private fun installAndroidSdk() {
        if (busy) return
        busy = true
        append(getString(R.string.sdk_installing) + "\n")
        Thread {
            val url = "https://raw.githubusercontent.com/Dimobox-official/" +
                "dimobox-ollama/main/DimoboxOllamaAndroid/sdk-on-phone/setup-android-sdk.sh"
            val result = TermuxBridge.execute(
                this,
                "curl -sL $url -o /tmp/setup-sdk.sh && bash /tmp/setup-sdk.sh && echo SDK_READY || echo SDK_FAIL",
                600L
            )
            busy = false
            append(result + "\n")
            if (result.contains("SDK_READY")) append(getString(R.string.sdk_done) + "\n")
        }.start()
    }

    /** ADB по Wi-Fi прямо из терминала: команда на другом устройстве, вывод — в этот экран. */
    private fun showAdbDialog() {
        val layout = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(48, 24, 48, 0)
        }
        val hostField = EditText(this).apply {
            hint = getString(R.string.adb_host_hint)
            setSingleLine()
        }
        val cmdField = EditText(this).apply {
            hint = getString(R.string.adb_command_hint)
            setSingleLine()
        }
        val help = TextView(this).apply {
            text = getString(R.string.adb_instructions)
            textSize = 12f
            setPadding(0, 24, 0, 0)
        }
        layout.addView(hostField)
        layout.addView(cmdField)
        layout.addView(help)
        android.app.AlertDialog.Builder(this)
            .setTitle(R.string.adb_title)
            .setView(ScrollView(this).apply { addView(layout) })
            .setPositiveButton(R.string.adb_run) { _, _ ->
                val host = hostField.text.toString().trim()
                val cmd = cmdField.text.toString().trim()
                if (host.isEmpty() || cmd.isEmpty() || busy) return@setPositiveButton
                busy = true
                append("$ adb $host: $cmd\n")
                Thread {
                    val result = AdbTools.shell(host, 5555, cmd, null, 120)
                    busy = false
                    append(result + "\n")
                }.start()
            }
            .setNegativeButton(R.string.cancel, null)
            .show()
    }

    private fun append(text: String) {
        handler.post {
            output.append(text)
            scroll.post { scroll.fullScroll(ScrollView.FOCUS_DOWN) }
        }
    }

    override fun onDestroy() {
        super.onDestroy()
        try {
            writer?.write("exit\n")
            writer?.flush()
        } catch (_: Exception) {
        }
        process?.destroy()
    }
}
