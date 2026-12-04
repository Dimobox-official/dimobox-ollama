package com.dimobox.ollama

import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.text.method.ScrollingMovementMethod
import android.view.inputmethod.EditorInfo
import android.widget.Button
import android.widget.EditText
import android.widget.ImageButton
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
        val actionSize = (48 * resources.displayMetrics.density).toInt()
        val send = ImageButton(this).apply {
            setImageResource(R.drawable.ic_chat_send)
            setBackgroundResource(R.drawable.bg_chat_send)
            contentDescription = getString(R.string.send)
            if (android.os.Build.VERSION.SDK_INT >= 26) tooltipText = contentDescription
        }
        val row = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            addView(input, LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f))
            addView(send, LinearLayout.LayoutParams(actionSize, actionSize))
        }
        val ubuntu = Button(this).apply {
            text = getString(R.string.terminal_install_ubuntu)
            setOnClickListener { if (useTermux) installUbuntu() else showTermuxConnect() }
        }
        val sdkButton = Button(this).apply {
            text = getString(R.string.sdk_button)
            setOnClickListener { if (useTermux) installAndroidSdk() else showTermuxConnect() }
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

    private fun runCommand(cmd: String, interactive: Boolean = Regex("""^pkg\s+(up|upgrade)(?:\s|$)""")
        .containsMatchIn(cmd.trim()), onResult: ((String) -> Unit)? = null) {
        append("$ $cmd\n")
        if (useTermux) {
            busy = true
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
                onResult?.invoke(result)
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
        append(getString(R.string.terminal_installing_ubuntu) + "\n")
        val script = """
            set -e
            command -v proot-distro >/dev/null || pkg install -y proot-distro
            if ! proot-distro login ubuntu -- /bin/true >/dev/null 2>&1; then
                if proot-distro install --help | grep -q -- '--name'; then
                    proot-distro install ubuntu:24.04 --name ubuntu
                else
                    proot-distro install ubuntu
                fi
            fi
            proot-distro login ubuntu -- cat /etc/os-release
        """.trimIndent()
        runCommand(script, interactive = true) { result ->
            append(getString(if (result.startsWith("[termux] exit=0\n"))
                R.string.terminal_ubuntu_ready else R.string.terminal_ubuntu_fail) + "\n")
        }
    }

    private val requestTermux = registerForActivityResult(
        androidx.activity.result.contract.ActivityResultContracts.RequestPermission()
    ) { granted ->
        if (granted) enableTermux()
    }

    private fun enableTermux() {
        getSharedPreferences("dimobox", MODE_PRIVATE).edit().putBoolean("shell_termux", true).apply()
        recreate()
    }

    private fun showTermuxConnect() {
        android.app.AlertDialog.Builder(this).setTitle(R.string.shell_termux)
            .setMessage(R.string.termux_connection_help)
            .setNegativeButton(android.R.string.cancel, null)
            .setNeutralButton(R.string.copy_termux_connect) { _, _ ->
                val clipboard = getSystemService(android.content.ClipboardManager::class.java)
                clipboard.setPrimaryClip(android.content.ClipData.newPlainText("Termux", TermuxBridge.CONNECT_COMMAND))
                packageManager.getLaunchIntentForPackage(TermuxBridge.TERMUX_PACKAGE)?.let { startActivity(it) }
            }
            .setPositiveButton(R.string.termux_connect) { _, _ ->
                if (TermuxBridge.isInstalled(this)) {
                    if (TermuxBridge.permissionGranted(this)) enableTermux()
                    else requestTermux.launch(TermuxBridge.PERMISSION_RUN_COMMAND)
                }
            }.show()
    }

    /** Среда сборки APK на телефоне: aapt2, d8, apksigner, JDK + скрипт build-apk (через Termux). */
    private fun installAndroidSdk() {
        if (busy) return
        busy = true
        append(getString(R.string.sdk_installing) + "\n")
        Thread {
            val result = runCatching {
                fun encoded(name: String): String = assets.open(name).use {
                    android.util.Base64.encodeToString(it.readBytes(), android.util.Base64.NO_WRAP)
                }
                val setup = encoded("setup-android-sdk.sh")
                val build = encoded("build-apk.sh")
                val command = """
                    temp=${'$'}(mktemp -d) || exit 1
                    trap 'rm -rf -- "${'$'}temp"' EXIT
                    printf %s '$setup' | base64 -d > "${'$'}temp/setup.sh" &&
                    printf %s '$build' | base64 -d > "${'$'}temp/build-apk" &&
                    DIMOBOX_BUILD_APK_SOURCE="${'$'}temp/build-apk" bash "${'$'}temp/setup.sh" &&
                    echo SDK_READY
                """.trimIndent()
                TermuxBridge.execute(this, command, 600L)
            }.getOrElse { it.localizedMessage ?: "SDK setup failed" }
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
