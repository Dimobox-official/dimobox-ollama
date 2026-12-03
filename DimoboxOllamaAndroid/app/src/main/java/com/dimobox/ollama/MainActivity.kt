package com.dimobox.ollama

import android.Manifest
import android.app.AlertDialog
import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.graphics.BitmapFactory
import android.os.Bundle
import android.os.Environment
import android.os.Handler
import android.os.Looper
import android.speech.RecognitionListener
import android.speech.RecognizerIntent
import android.speech.SpeechRecognizer
import android.view.Gravity
import android.view.LayoutInflater
import android.view.View
import android.widget.ArrayAdapter
import android.widget.Button
import android.widget.EditText
import android.widget.ImageButton
import android.widget.ImageView
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.Spinner
import android.widget.TextView
import android.widget.Toast
import androidx.activity.result.contract.ActivityResultContracts
import androidx.appcompat.app.AppCompatActivity
import androidx.core.app.ActivityCompat
import androidx.core.content.ContextCompat
import org.json.JSONArray
import org.json.JSONObject
import java.util.concurrent.atomic.AtomicBoolean

class MainActivity : AppCompatActivity() {

    private lateinit var modelSpinner: Spinner
    private lateinit var settingsButton: ImageButton
    private lateinit var sessionsButton: ImageButton
    private lateinit var newChatButton: ImageButton
    private lateinit var attachButton: ImageButton
    private lateinit var micButton: ImageButton
    private lateinit var statusText: TextView
    private lateinit var chatScroll: ScrollView
    private lateinit var chatContainer: LinearLayout
    private lateinit var attachmentsRow: LinearLayout
    private lateinit var inputText: EditText
    private lateinit var sendButton: Button

    private val ui = Handler(Looper.getMainLooper())
    private var busy = false
    private var assistantView: TextView? = null
    private var assistantBuffer = StringBuilder()
    private val cancelled = AtomicBoolean(false)

    private lateinit var store: SessionStore
    private lateinit var session: ChatSession
    private val pendingAttachments = mutableListOf<String>()

    private var recognizer: SpeechRecognizer? = null
    private var listening = false

    // Локальный режим (llama.cpp на процессоре телефона)
    private var llmHandle: Long = 0
    private var visionReady: Boolean = false
    private var localMode: Boolean
        get() = prefs.getBoolean("local_mode", false)
        set(value) = prefs.edit().putBoolean("local_mode", value).apply()
    private var localModelPath: String?
        get() = prefs.getString("local_model", null)
        set(value) = prefs.edit().putString("local_model", value).apply()
    private var ctxSize: Int
        get() = prefs.getInt("ctx_size", 8192)
        set(value) = prefs.edit().putInt("ctx_size", value).apply()
    private var agentRounds: Int
        get() = prefs.getInt("agent_rounds", 8)
        set(value) = prefs.edit().putInt("agent_rounds", value).apply()
    private var maxTokens: Int
        get() = prefs.getInt("max_tokens", 1024)
        set(value) = prefs.edit().putInt("max_tokens", value).apply()

    private val prefs by lazy { getSharedPreferences("dimobox", Context.MODE_PRIVATE) }
    private val quickActionUi = QuickActionUi(this)
    private var serverUrl: String
        get() = prefs.getString("server", DEFAULT_SERVER) ?: DEFAULT_SERVER
        set(value) = prefs.edit().putString("server", value).apply()

    companion object {
        private val GemmaTurnEnd = Regex("<end_of_turn>|<start_of_turn>")
        private const val DEFAULT_SERVER = "http://192.168.1.10:11434"
        private const val MIC_REQUEST = 42
    }

    private val pickImage = registerForActivityResult(ActivityResultContracts.GetContent()) { uri ->
        uri?.let { importAttachment(it, true) }
    }
    private val pickFile = registerForActivityResult(ActivityResultContracts.GetContent()) { uri ->
        uri?.let { importAttachment(it, false) }
    }
    private var cameraPhotoPath: String? = null
    private val takePicture = registerForActivityResult(ActivityResultContracts.TakePicture()) { success ->
        val path = cameraPhotoPath
        if (success && path != null && java.io.File(path).exists()) {
            pendingAttachments.add(path)
            refreshAttachmentsRow()
        } else if (!success) {
            Toast.makeText(this, R.string.camera_error, Toast.LENGTH_SHORT).show()
        }
        cameraPhotoPath = null
    }

    // Запрос разрешения Termux RUN_COMMAND при включении Termux-режима.
    private val requestTermuxPermission =
        registerForActivityResult(ActivityResultContracts.RequestPermission()) { granted ->
            if (granted) {
                prefs.edit().putBoolean("shell_termux", true).apply()
                statusText.text = getString(R.string.shell_termux_granted)
                maybeRunTermuxSetupStorage()
            } else {
                prefs.edit().putBoolean("shell_termux", false).apply()
                statusText.text = getString(R.string.shell_termux_denied)
            }
        }

    // Просит Termux один раз выполнить termux-setup-storage — доступ к памяти телефона
    // (~/storage/shared, ~/storage/downloads и т.д. внутри Termux).
    private fun maybeRunTermuxSetupStorage() {
        if (prefs.getBoolean("termux_storage_setup_done", false)) return
        if (!TermuxBridge.isInstalled(this) || !TermuxBridge.permissionGranted(this)) return
        prefs.edit().putBoolean("termux_storage_setup_done", true).apply()
        Thread {
            // Покажет системный диалог «Разрешить Termux доступ к файлам».
            TermuxBridge.execute(this, "termux-setup-storage; echo STORAGE_OK", 90)
        }.start()
    }

    // Выбор APK для установки на другое устройство через ADB по Wi-Fi.
    private var adbInstallTarget: Pair<String, Int>? = null
    private val pickApkForAdb = registerForActivityResult(ActivityResultContracts.GetContent()) { uri ->
        val target = adbInstallTarget ?: return@registerForActivityResult
        uri ?: return@registerForActivityResult
        busy = true
        statusText.text = getString(R.string.adb_working)
        Thread {
            val result = try {
                val tmp = java.io.File(cacheDir, "adb-install.apk")
                contentResolver.openInputStream(uri)?.use { input ->
                    tmp.outputStream().use { output -> input.copyTo(output) }
                } ?: throw RuntimeException("Не удалось открыть APK")
                AdbTools.installApk(target.first, target.second, tmp.absolutePath)
            } catch (e: Exception) {
                "ADB: " + (e.message ?: e.javaClass.simpleName)
            }
            ui.post {
                busy = false
                statusText.text = getString(R.string.adb_done)
                showTextDialog(getString(R.string.adb_title), result)
            }
        }.start()
    }

    // Импорт своей .gguf-модели из хранилища (USB/флешка) — интернет не нужен.
    private val importModel = registerForActivityResult(ActivityResultContracts.OpenDocument()) { uri ->
        uri ?: return@registerForActivityResult
        val name = contentResolver.query(uri, null, null, null, null)?.use { c ->
            val i = c.getColumnIndex(android.provider.OpenableColumns.DISPLAY_NAME)
            if (c.moveToFirst() && i >= 0) c.getString(i) else null
        }
        busy = true
        statusText.text = getString(R.string.local_importing)
        Thread {
            var error: String? = null
            var path: String? = null
            try {
                path = LocalModels.import(this, uri, name, cancelled) { done ->
                    ui.post { statusText.text = getString(R.string.local_importing) + " ${done / 1048576} МБ" }
                }
            } catch (e: Exception) {
                error = e.message
            }
            val importedPath = path
            ui.post {
                busy = false
                if (error != null) {
                    statusText.text = error
                } else if (importedPath != null) {
                    if (llmHandle != 0L) {
                        LlamaBridge.nativeFree(llmHandle)
                        llmHandle = 0
                        visionReady = false
                    }
                    localModelPath = importedPath
                    localMode = true
                    refreshModeUi()
                }
            }
        }.start()
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        setContentView(R.layout.activity_main)
        quickActionUi.restore(savedInstanceState)
        findViewById<View>(R.id.quickActionsButton).setOnClickListener { quickActionUi.show() }

        // Termux-режим включён по умолчанию: при установленном Termux просим разрешение один раз.
        if (TermuxBridge.isInstalled(this) && !TermuxBridge.permissionGranted(this) && !prefs.getBoolean("termux_perm_asked", false)) {
            prefs.edit().putBoolean("termux_perm_asked", true).apply()
            requestTermuxPermission.launch(TermuxBridge.PERMISSION_RUN_COMMAND)
        }

        modelSpinner = findViewById(R.id.modelSpinner)
        settingsButton = findViewById(R.id.settingsButton)
        sessionsButton = findViewById(R.id.sessionsButton)
        newChatButton = findViewById(R.id.newChatButton)
        attachButton = findViewById(R.id.attachButton)
        micButton = findViewById(R.id.micButton)
        statusText = findViewById(R.id.statusText)
        chatScroll = findViewById(R.id.chatScroll)
        chatContainer = findViewById(R.id.chatContainer)
        attachmentsRow = findViewById(R.id.attachmentsRow)
        inputText = findViewById(R.id.inputText)
        sendButton = findViewById(R.id.sendButton)

        WebTools.downloadDir = getExternalFilesDir(Environment.DIRECTORY_DOWNLOADS)
        FileTools.init(this)
        FileTools.onPluginWritten = { file -> ui.post { askEnablePlugin(file) } }
        PluginTools.init(this)
        ShellTools.init(this)
        MediaTools.init(this)
        AdbTools.init(this)
        AgentBrowser.init(this, findViewById(R.id.agentBrowser))

        store = SessionStore(this)
        store.load()
        session = store.sessions.firstOrNull() ?: ChatSession().also { store.add(it) }
        renderSession()
        applyPluginTheme()

        findViewById<View>(R.id.internetButton).setOnClickListener {
            if (!busy) {
                session.allowInternet = !session.allowInternet
                store.save()
                refreshInternetButton()
            }
        }
        sendButton.setOnClickListener { if (busy) stopGeneration() else sendMessage() }
        settingsButton.setOnClickListener { showSettings() }
        sessionsButton.setOnClickListener { showSessions() }
        newChatButton.setOnClickListener { newSession() }
        attachButton.setOnClickListener { showAttachChoices() }
        micButton.setOnClickListener { toggleVoice() }

        refreshModeUi()
        if (!localMode) loadModels()
    }

    override fun onPause() {
        super.onPause()
        store.save()
    }

    override fun onSaveInstanceState(outState: Bundle) {
        quickActionUi.save(outState)
        super.onSaveInstanceState(outState)
    }

    override fun onDestroy() {
        recognizer?.destroy()
        if (llmHandle != 0L) {
            LlamaBridge.nativeFree(llmHandle)
            llmHandle = 0
            visionReady = false
        }
        super.onDestroy()
    }

    // ---------- Сессии ----------

    private fun newSession() {
        store.save()
        session = ChatSession(model = selectedModelName() ?: "")
        store.add(session)
        pendingAttachments.clear()
        renderSession()
    }

    private fun showSessions() {
        if (store.sessions.isEmpty()) return
        val titles = store.sessions.map { it.title }.toTypedArray()
        AlertDialog.Builder(this)
            .setTitle(R.string.sessions)
            .setItems(titles) { _, which ->
                store.save()
                session = store.sessions[which]
                pendingAttachments.clear()
                renderSession()
            }
            .setNeutralButton(R.string.delete) { _, _ ->
                AlertDialog.Builder(this)
                    .setMessage(R.string.delete_chat)
                    .setPositiveButton(R.string.delete) { _, _ ->
                        store.remove(session)
                        session = store.sessions.firstOrNull() ?: ChatSession().also { store.add(it) }
                        renderSession()
                    }
                    .setNegativeButton(R.string.cancel, null)
                    .show()
            }
            .setNegativeButton(R.string.cancel, null)
            .show()
    }

    private fun refreshInternetButton() {
        val button = findViewById<ImageButton>(R.id.internetButton)
        button.contentDescription = getString(if (session.allowInternet) R.string.internet_on else R.string.internet_off)
        button.alpha = if (session.allowInternet) 1f else 0.55f
    }

    private fun renderSession() {
        refreshInternetButton()
        chatContainer.removeAllViews()
        for (i in 0 until session.messages.length()) {
            val m = session.messages.getJSONObject(i)
            val role = m.optString("role")
            if (role != "user" && role != "assistant") continue
            val images = m.optJSONArray("images")
            val imagePath = if (images != null && images.length() > 0) images.getString(0) else null
            val displayText = if (role == "assistant") LocalModels.stripToolMarkup(m.optString("content")) else m.optString("content")
            addBubble(displayText, role == "user", imagePath)
        }
        refreshAttachmentsRow()
        statusText.text = getString(R.string.empty_chat)
        title = session.title
    }

    // ---------- Сервер и модели ----------

    private fun showAgentPermissions() {
        val capabilities = linkedMapOf(
            "internet" to R.string.allow_internet, "files" to R.string.allow_files,
            "terminal" to R.string.allow_terminal, "phone" to R.string.autopilot_button,
            "adb" to R.string.adb_button, "media" to R.string.allow_media,
            "plugins" to R.string.plugins_title
        )
        val target = session
        val layout = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL; setPadding(48, 12, 48, 0) }
        fun toggle(textId: Int, checked: Boolean) = android.widget.Switch(this).apply {
            setText(textId)
            isChecked = checked
            layout.addView(this)
        }
        val all = toggle(R.string.allow_all_agent, capabilities.keys.all {
            if (it == "internet") target.allowInternet else it in target.agentTools
        })
        val controls = capabilities.mapValues { (key, label) ->
            toggle(label, if (key == "internet") target.allowInternet else key in target.agentTools)
        }
        var refreshing = false
        controls.values.forEach { control ->
            control.setOnCheckedChangeListener { _, _ ->
                if (!refreshing) {
                    refreshing = true
                    all.isChecked = controls.values.all { it.isChecked }
                    refreshing = false
                }
            }
        }
        all.setOnCheckedChangeListener { _, checked ->
            if (!refreshing) {
                refreshing = true
                controls.values.forEach { it.isChecked = checked }
                refreshing = false
            }
        }
        AlertDialog.Builder(this).setTitle(R.string.agent_permissions)
            .setView(ScrollView(this).apply { addView(layout) })
            .setPositiveButton(R.string.save) { _, _ ->
                target.allowInternet = controls.getValue("internet").isChecked
                target.agentTools = controls.filter { (key, value) -> key != "internet" && value.isChecked }.keys.toSet()
                store.save()
                refreshInternetButton()
            }.setNegativeButton(android.R.string.cancel, null).show()
    }

    private fun showLanguage() {
        val tags = listOf("", "ru", "en")
        val active = androidx.appcompat.app.AppCompatDelegate.getApplicationLocales().toLanguageTags()
        AlertDialog.Builder(this).setTitle(R.string.app_language)
            .setSingleChoiceItems(arrayOf(getString(R.string.device_language), "Русский", "English"), tags.indexOf(active).coerceAtLeast(0)) { dialog, index ->
                dialog.dismiss()
                androidx.appcompat.app.AppCompatDelegate.setApplicationLocales(
                    androidx.core.os.LocaleListCompat.forLanguageTags(tags[index])
                )
            }.setNegativeButton(android.R.string.cancel, null).show()
    }

    private fun showSettings() {
        val layout = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(56, 32, 56, 0)
        }
        val input = EditText(this).apply {
            setText(serverUrl)
            hint = getString(R.string.server_hint)
            setSingleLine()
        }
        val localCheck = android.widget.CheckBox(this).apply {
            text = getString(R.string.local_mode)
            isChecked = localMode
        }
        val downloaded = LocalModels.downloaded(this)
        val localInfo = TextView(this).apply {
            text = if (downloaded.isEmpty()) getString(R.string.local_none)
            else downloaded.joinToString("\n") { "✓ " + it.title }
            setTextColor(ContextCompat.getColor(this@MainActivity, R.color.dimobox_muted))
            setPadding(0, 12, 0, 0)
        }
        val downloadButton = Button(this).apply {
            text = getString(R.string.local_download)
            setOnClickListener { showLocalModelChoices() }
        }
        val autopilotInfo = TextView(this).apply {
            text = if (PhoneAgentService.isEnabled()) getString(R.string.autopilot_on)
            else getString(R.string.autopilot_off)
            setTextColor(ContextCompat.getColor(this@MainActivity, R.color.dimobox_muted))
            setPadding(0, 12, 0, 0)
        }
        autopilotLabel = autopilotInfo
        val autopilotButton = Button(this).apply {
            text = getString(R.string.autopilot_button)
            setOnClickListener {
                AlertDialog.Builder(this@MainActivity)
                    .setTitle(R.string.autopilot_button)
                    .setMessage(R.string.autopilot_setup)
                    .setPositiveButton(R.string.autopilot_settings) { _, _ ->
                        startActivity(Intent(android.provider.Settings.ACTION_ACCESSIBILITY_SETTINGS))
                    }
                    .setNeutralButton(R.string.app_info) { _, _ -> openAppInfo() }
                    .setNegativeButton(android.R.string.cancel, null).show()
            }
        }
        val pluginsButton = Button(this).apply {
            val active = PluginTools.all().count { PluginTools.isEnabled(it.name) }
            text = getString(R.string.plugins_button) + " (" + active + "/" + PluginTools.all().size + ")"
            setOnClickListener { showPluginsDialog() }
        }
        val terminalButton = Button(this).apply {
            text = getString(R.string.terminal_button)
            setOnClickListener {
                startActivity(Intent(this@MainActivity, TerminalActivity::class.java))
            }
        }
        val adbButton = Button(this).apply {
            text = getString(R.string.adb_button)
            setOnClickListener { showAdbDialog() }
        }
        val advancedButton = Button(this).apply {
            text = getString(R.string.advanced_button)
            setOnClickListener { showAdvancedDialog() }
        }
        val batteryButton = Button(this).apply {
            text = getString(R.string.battery_button)
            setOnClickListener { requestBatteryWhitelist() }
        }
        layout.addView(input)
        layout.addView(localCheck)
        layout.addView(localInfo)
        layout.addView(downloadButton)
        layout.addView(autopilotInfo)
        layout.addView(autopilotButton)
        layout.addView(pluginsButton)
        layout.addView(Button(this).apply {
            setText(R.string.agent_permissions)
            setOnClickListener { if (!busy) showAgentPermissions() }
        })
        layout.addView(Button(this).apply {
            text = PluginTools.translate("app_language", getString(R.string.app_language))
            setOnClickListener { if (!busy) showLanguage() }
        })
        layout.addView(Button(this).apply {
            setText(R.string.quick_action_permissions)
            setOnClickListener { quickActionUi.permissions() }
        })
        layout.addView(Button(this).apply {
            setText(R.string.plugin_store)
            setOnClickListener { showPluginStore() }
        })
        layout.addView(Button(this).apply {
            setText(R.string.games_button)
            setOnClickListener { startActivity(Intent(this@MainActivity, GameActivity::class.java)) }
        })
        layout.addView(terminalButton)
        layout.addView(adbButton)
        layout.addView(advancedButton)
        layout.addView(batteryButton)
        val aboutInfo = TextView(this).apply {
            text = getString(R.string.about_author, packageManager.getPackageInfo(packageName, 0).versionName)
            setTextColor(ContextCompat.getColor(this@MainActivity, R.color.dimobox_muted))
            textSize = 12f
            setPadding(0, 20, 0, 0)
        }
        layout.addView(aboutInfo)
        AlertDialog.Builder(this)
            .setTitle(R.string.server_url)
            .setMessage(R.string.server_help)
            .setView(ScrollView(this).apply { addView(layout) })
            .setPositiveButton(R.string.save) { _, _ ->
                val url = input.text.toString().trim()
                if (url.isNotEmpty()) serverUrl = url
                localMode = localCheck.isChecked
                refreshModeUi()
                if (!localMode) loadModels()
            }
            .setNeutralButton(R.string.download_vision) { _, _ -> showVisionModelChoices() }
            .setNegativeButton(R.string.cancel, null)
            .setOnDismissListener { autopilotLabel = null }
            .show()
    }

    private var autopilotLabel: TextView? = null

    override fun onWindowFocusChanged(hasFocus: Boolean) {
        super.onWindowFocusChanged(hasFocus)
        if (hasFocus) updateAutopilotLabel()
    }

    override fun onResume() {
        super.onResume()
        updateAutopilotLabel()
    }

    private fun updateAutopilotLabel() {
        autopilotLabel?.setText(if (PhoneAgentService.isEnabled()) R.string.autopilot_on else R.string.autopilot_off)
    }

    private fun openAppInfo() {
        startActivity(Intent(android.provider.Settings.ACTION_APPLICATION_DETAILS_SETTINGS,
            android.net.Uri.parse("package:$packageName")))
    }

    private fun requestBatteryWhitelist() {
        val pm = getSystemService(POWER_SERVICE) as android.os.PowerManager
        if (pm.isIgnoringBatteryOptimizations(packageName)) {
            Toast.makeText(this, R.string.battery_ok, Toast.LENGTH_SHORT).show()
            return
        }
        AlertDialog.Builder(this)
            .setMessage(R.string.battery_hint)
            .setPositiveButton(android.R.string.ok) { _, _ ->
                try {
                    startActivity(Intent(android.provider.Settings.ACTION_REQUEST_IGNORE_BATTERY_OPTIMIZATIONS).apply {
                        data = android.net.Uri.parse("package:$packageName")
                    })
                } catch (_: Exception) {
                    try {
                        startActivity(Intent(android.provider.Settings.ACTION_IGNORE_BATTERY_OPTIMIZATION_SETTINGS))
                    } catch (_: android.content.ActivityNotFoundException) { openAppInfo() }
                }
            }
            .setNegativeButton(R.string.cancel, null)
            .show()
    }

    private fun showAdvancedDialog() {
        val layout = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(48, 24, 48, 0)
        }
        fun field(label: String, value: Int): Pair<TextView, EditText> {
            val tv = TextView(this).apply { text = label }
            val et = EditText(this).apply {
                setText(value.toString())
                inputType = android.text.InputType.TYPE_CLASS_NUMBER
                setSingleLine()
            }
            layout.addView(tv)
            layout.addView(et)
            return tv to et
        }
        val (_, ctxField) = field(getString(R.string.advanced_ctx), ctxSize)
        val (_, roundsField) = field(getString(R.string.advanced_rounds), agentRounds)
        val (_, tokensField) = field(getString(R.string.advanced_tokens), maxTokens)
        val shellCheck = android.widget.CheckBox(this).apply {
            text = getString(R.string.shell_enabled)
            isChecked = prefs.getBoolean("shell_enabled", true)
        }
        val rootCheck = android.widget.CheckBox(this).apply {
            text = getString(R.string.shell_root)
            isChecked = prefs.getBoolean("shell_root", false)
        }
        val termuxInstalled = TermuxBridge.isInstalled(this)
        val termuxCheck = android.widget.CheckBox(this).apply {
            text = getString(R.string.shell_termux)
            isChecked = prefs.getBoolean("shell_termux", true)
            isEnabled = termuxInstalled
        }
        val termuxInfo = TextView(this).apply {
            textSize = 12f
            text = getString(
                if (termuxInstalled) R.string.shell_termux_status_ok
                else R.string.shell_termux_status_missing
            )
        }
        layout.addView(shellCheck)
        layout.addView(rootCheck)
        layout.addView(termuxCheck)
        layout.addView(termuxInfo)
        layout.addView(Button(this).apply {
            setText(R.string.copy_termux_connect)
            setOnClickListener {
                copyText(TermuxBridge.CONNECT_COMMAND)
            }
        })
        AlertDialog.Builder(this)
            .setTitle(R.string.advanced_button)
            .setView(ScrollView(this).apply { addView(layout) })
            .setPositiveButton(R.string.save) { _, _ ->
                ctxSize = ctxField.text.toString().toIntOrNull()?.coerceIn(512, 32768) ?: 8192
                agentRounds = roundsField.text.toString().toIntOrNull()?.coerceIn(1, 64) ?: 8
                maxTokens = tokensField.text.toString().toIntOrNull()?.coerceIn(128, 32768) ?: 1024
                prefs.edit().putBoolean("shell_enabled", shellCheck.isChecked).apply()
                if (termuxCheck.isChecked) {
                    if (termuxInstalled && !TermuxBridge.permissionGranted(this)) {
                        requestTermuxPermission.launch(TermuxBridge.PERMISSION_RUN_COMMAND)
                    } else {
                        prefs.edit().putBoolean("shell_termux", true).apply()
                        maybeRunTermuxSetupStorage()
                    }
                } else {
                    prefs.edit().putBoolean("shell_termux", false).apply()
                }
                if (rootCheck.isChecked && !prefs.getBoolean("shell_root", false)) {
                    if (ShellTools.suAvailable()) {
                        AlertDialog.Builder(this)
                            .setTitle(R.string.shell_root)
                            .setMessage(R.string.shell_root_warning)
                            .setPositiveButton(R.string.large_file_yes) { _, _ ->
                                prefs.edit().putBoolean("shell_root", true).apply()
                            }
                            .setNegativeButton(R.string.cancel, null)
                            .show()
                    } else {
                        statusText.text = getString(R.string.shell_root_missing)
                    }
                } else if (!rootCheck.isChecked) {
                    prefs.edit().putBoolean("shell_root", false).apply()
                }
                // Контекст применяется при следующей загрузке модели.
                if (llmHandle != 0L) {
                    LlamaBridge.nativeFree(llmHandle)
                    llmHandle = 0
                    visionReady = false
                }
            }
            .setNegativeButton(R.string.cancel, null)
            .show()
    }

    /** Диалог «Подключить плагин?» — появляется, когда агент создаёт JSON-файл в папке плагинов. */
    private fun askEnablePlugin(file: java.io.File) {
        if (isFinishing || isDestroyed) return
        PluginTools.reload(this)
        var name = file.nameWithoutExtension
        var title = name
        try {
            val j = org.json.JSONObject(file.readText())
            name = j.optString("name").trim().ifBlank { name }
            title = j.optString("title").trim().ifBlank { name }
        } catch (_: Exception) {
            return // битый JSON — молча игнорируем, агент увидит ошибку при вызове
        }
        if (PluginTools.isEnabled(name)) return // уже подключён — не спрашиваем повторно
        val pluginName = name
        AlertDialog.Builder(this)
            .setTitle(R.string.plugin_created_title)
            .setMessage(getString(R.string.plugin_created_message, title))
            .setPositiveButton(R.string.large_file_yes) { _, _ ->
                PluginTools.setEnabled(pluginName, true)
                Toast.makeText(this, getString(R.string.plugin_enabled_toast, title), Toast.LENGTH_LONG).show()
            }
            .setNegativeButton(R.string.cancel, null)
            .show()
    }

    private fun showPluginStore() {
        val progress = AlertDialog.Builder(this).setTitle(R.string.plugin_store)
            .setMessage(R.string.plugin_loading).show()
        Thread {
            val result = runCatching { PluginStore.fetchCatalog(this) }
            ui.post {
                if (isFinishing || isDestroyed || !progress.isShowing) return@post
                progress.dismiss()
                result.onFailure { showStoreError(it) }.onSuccess { catalog ->
                    catalog.offlineReason?.let {
                        Toast.makeText(this, getString(R.string.plugin_fallback, it), Toast.LENGTH_LONG).show()
                    }
                    val entries = catalog.entries
                    val dialog = AlertDialog.Builder(this).setTitle(R.string.plugin_store)
                        .setNegativeButton(android.R.string.cancel, null)
                    if (entries.isEmpty()) dialog.setMessage(R.string.plugin_empty)
                    else dialog.setItems(entries.map { e ->
                        val state = when {
                            !PluginStore.isInstalled(e) -> ""
                            PluginTools.isEnabled(e.name) -> " · " + getString(R.string.plugin_active)
                            else -> " · " + getString(R.string.plugin_installed)
                        }
                        e.title + state
                    }.toTypedArray()) { _, i -> showStoreEntry(entries[i]) }
                    dialog.show()
                }
            }
        }.start()
    }

    private fun showStoreError(e: Throwable) {
        AlertDialog.Builder(this).setTitle(R.string.plugin_store).setMessage(e.localizedMessage)
            .setPositiveButton(android.R.string.ok, null).show()
    }

    private fun showStoreEntry(e: PluginStore.Entry) {
        val installed = PluginStore.isInstalled(e)
        val enabled = installed && PluginTools.isEnabled(e.name)
        val action = when {
            enabled -> R.string.plugin_disable
            installed -> R.string.plugin_enable
            else -> R.string.plugin_install_enable
        }
        AlertDialog.Builder(this).setTitle(e.title).setMessage(e.desc + "\n\n" + e.source)
            .setNegativeButton(android.R.string.cancel, null)
            .setPositiveButton(action) { _, _ ->
                if (installed) {
                    PluginTools.setEnabled(e.name, !enabled)
                    showPluginsDialog()
                } else {
                    val progress = AlertDialog.Builder(this).setTitle(e.title)
                        .setMessage(R.string.plugin_downloading).setCancelable(false).show()
                    Thread {
                        val result = runCatching { PluginStore.install(this, e) }
                        ui.post {
                            if (!isFinishing && !isDestroyed) {
                                progress.dismiss()
                                result.onFailure { showStoreError(it) }.onSuccess {
                                    PluginTools.reload(this)
                                    PluginTools.setEnabled(e.name, true)
                                    showPluginsDialog()
                                }
                            }
                        }
                    }.start()
                }
            }.show()
    }

    private fun showPluginsDialog() {
        PluginTools.reload(this)
        val plugins = PluginTools.all()
        if (plugins.isEmpty()) {
            showPluginStore()
            return
        }
        val layout = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(48, 24, 48, 0)
        }
        val checks = plugins.map { plugin ->
            android.widget.CheckBox(this).apply {
                text = plugin.title + "  ·  " + plugin.type
                isChecked = PluginTools.isEnabled(plugin.name)
                setOnCheckedChangeListener { _, checked ->
                    PluginTools.setEnabled(plugin.name, checked)
                    applyPluginTheme()
                }
            }
        }
        checks.forEach { layout.addView(it) }
        layout.addView(TextView(this).apply {
            text = getString(R.string.plugins_help) + "\n" + PluginTools.pluginsDir(this@MainActivity).absolutePath
            setTextColor(ContextCompat.getColor(this@MainActivity, R.color.dimobox_muted))
            textSize = 12f
            setPadding(0, 16, 0, 0)
        })
        AlertDialog.Builder(this)
            .setTitle(R.string.plugins_title)
            .setNeutralButton("Магазин") { _, _ -> showPluginStore() }
            .setView(layout)
            .setPositiveButton(R.string.save, null)
            .show()
    }

    private fun refreshModeUi() {
        modelSpinner.isEnabled = !localMode
        statusText.text = if (localMode) {
            val name = localModelPath?.substringAfterLast('/') ?: getString(R.string.local_no_model)
            getString(R.string.local_active) + ": " + name
        } else {
            getString(R.string.empty_chat)
        }
    }

    private fun showLocalModelChoices() {
        val models = LocalModels.allLocal(this)
        val items = (models.map { info ->
            val mark = if (java.io.File(LocalModels.modelsDir(this), info.fileName).exists()) " ✓" else ""
            if (info.desc.isNotBlank()) info.title + mark + "\n" + info.desc else info.title + mark
        } + getString(R.string.local_import)).toTypedArray()
        AlertDialog.Builder(this)
            .setTitle(R.string.local_download)
            .setItems(items) { _, which ->
                if (which == models.size) {
                    importModel.launch(arrayOf("*/*"))
                    return@setItems
                }
                val info = models[which]
                val path = LocalModels.pathOf(this, info)
                if (java.io.File(path).exists()) {
                    AlertDialog.Builder(this)
                        .setTitle(info.title)
                        .setPositiveButton(R.string.use) { _, _ ->
                            if (localModelPath != path) {
                                if (llmHandle != 0L) {
                                    LlamaBridge.nativeFree(llmHandle)
                                    llmHandle = 0
                                    visionReady = false
                                }
                                localModelPath = path
                            }
                            localMode = true
                            refreshModeUi()
                        }
                        .setNeutralButton(R.string.delete) { _, _ ->
                            if (localModelPath == path && llmHandle != 0L) {
                                LlamaBridge.nativeFree(llmHandle)
                                llmHandle = 0
                                visionReady = false
                            }
                            java.io.File(path).delete()
                            if (localModelPath == path) localModelPath = null
                            refreshModeUi()
                        }
                        .setNegativeButton(R.string.cancel, null)
                        .show()
                } else {
                    downloadLocalModel(info)
                }
            }
            .setNeutralButton(R.string.store_button) { _, _ -> showModelStore() }
            .setNegativeButton(R.string.cancel, null)
            .show()
    }

    /** Магазин моделей: каталог из репозитория + загрузка по своей ссылке. */
    private fun showModelStore() {
        statusText.text = getString(R.string.store_loading)
        Thread {
            val remote = LocalModels.fetchCatalog()
            val known = LocalModels.allLocal(this).map { it.fileName }.toSet()
            val entries = remote.filter { it.fileName !in known }
            ui.post {
                statusText.text = ""
                if (entries.isEmpty()) {
                    statusText.text = getString(R.string.store_empty)
                }
                val items = (entries.map {
                    it.title + " (~" + it.sizeMb + " МБ)" +
                        (if (it.desc.isNotBlank()) "\n" + it.desc else "")
                } + getString(R.string.store_custom_url)).toTypedArray()
                AlertDialog.Builder(this)
                    .setTitle(R.string.store_title)
                    .setItems(items) { _, which ->
                        if (which == entries.size) {
                            showCustomModelUrlDialog()
                            return@setItems
                        }
                        downloadLocalModel(entries[which])
                    }
                    .setNegativeButton(R.string.cancel, null)
                    .show()
            }
        }.start()
    }

    /** Скачивание своей .gguf по прямой ссылке (например, с Hugging Face). */
    private fun showCustomModelUrlDialog() {
        val input = EditText(this).apply {
            hint = "https://huggingface.co/…/model.gguf"
            setSingleLine()
        }
        val pad = LinearLayout(this).apply {
            setPadding(48, 16, 48, 0)
            addView(input)
        }
        AlertDialog.Builder(this)
            .setTitle(R.string.store_custom_url)
            .setView(pad)
            .setPositiveButton(R.string.store_download) { _, _ ->
                val url = input.text.toString().trim()
                val fileName = url.substringAfterLast('/').substringBefore('?')
                if (!url.startsWith("http") || !fileName.endsWith(".gguf", true)) {
                    statusText.text = getString(R.string.store_invalid_url)
                    return@setPositiveButton
                }
                downloadLocalModel(
                    LocalModels.ModelInfo(
                        fileName, fileName, url, 0, "", "", "",
                        LocalModels.guessTemplate(fileName)
                    )
                )
            }
            .setNegativeButton(R.string.cancel, null)
            .show()
    }

    /** Диалог с длинным текстом (результат команды, вывод ADB). */
    private fun showTextDialog(title: String, text: String) {
        val view = TextView(this).apply {
            this.text = text
            textSize = 13f
            setTextIsSelectable(true)
            setPadding(40, 24, 40, 8)
        }
        AlertDialog.Builder(this)
            .setTitle(title)
            .setView(ScrollView(this).apply { addView(view) })
            .setPositiveButton(R.string.cancel, null)
            .show()
    }

    /** ADB по Wi-Fi: команды и установка APK на другое устройство + инструкция по сопряжению. */
    private fun showAdbDialog() {
        val layout = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(48, 24, 48, 0)
        }
        val hostField = EditText(this).apply {
            hint = getString(R.string.adb_host_hint)
            setSingleLine()
            inputType = android.text.InputType.TYPE_CLASS_TEXT
        }
        val portField = EditText(this).apply {
            setText("5555")
            setSingleLine()
            inputType = android.text.InputType.TYPE_CLASS_NUMBER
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
        layout.addView(portField)
        layout.addView(cmdField)
        layout.addView(help)
        AlertDialog.Builder(this)
            .setTitle(R.string.adb_title)
            .setView(ScrollView(this).apply { addView(layout) })
            .setPositiveButton(R.string.adb_run) { _, _ ->
                val host = hostField.text.toString().trim()
                val port = portField.text.toString().toIntOrNull()?.coerceIn(1, 65535) ?: 5555
                val cmd = cmdField.text.toString().trim()
                if (host.isEmpty() || cmd.isEmpty()) return@setPositiveButton
                busy = true
                statusText.text = getString(R.string.adb_working)
                Thread {
                    val result = AdbTools.shell(host, port, cmd, null, 120)
                    ui.post {
                        busy = false
                        statusText.text = getString(R.string.adb_done)
                        showTextDialog(getString(R.string.adb_title), result)
                    }
                }.start()
            }
            .setNeutralButton(R.string.adb_install) { _, _ ->
                val host = hostField.text.toString().trim()
                val port = portField.text.toString().toIntOrNull()?.coerceIn(1, 65535) ?: 5555
                if (host.isEmpty()) return@setNeutralButton
                adbInstallTarget = host to port
                pickApkForAdb.launch("*/*")
            }
            .setNegativeButton(R.string.cancel, null)
            .show()
    }

    private fun downloadLocalModel(info: LocalModels.ModelInfo) {
        if (busy) {
            // Раньше здесь просто ничего не происходило — и казалось, что скачивание не началось.
            statusText.text = getString(R.string.local_busy)
            return
        }
        val required = LocalModels.requiredBytes(info)
        val stat = android.os.StatFs(LocalModels.modelsDir(this).absolutePath)
        val free = stat.availableBytes
        if (free in 1 until required) {
            val msg = getString(R.string.local_no_space, formatSize(required), formatSize(free))
            statusText.text = msg
            showTextDialog(getString(R.string.download_error), msg)
            return
        }
        busy = true
        sendButton.text = getString(R.string.stop)
        cancelled.set(false)
        statusText.text = getString(R.string.local_downloading)
        Thread {
            var error: String? = null
            try {
                LocalModels.download(this, info, cancelled) { done, total, label ->
                    val mb = if (total > 0) " ${done / 1048576}/${total / 1048576} МБ" else " ${done / 1048576} МБ"
                    val pct = if (total > 0) " (" + (done * 100 / total) + "%)" else ""
                    val shortLabel = if (label.contains("проектор")) "проектор зрения" else ""
                    val prefix = if (shortLabel.isEmpty()) getString(R.string.local_downloading)
                    else shortLabel + ":"
                    ui.post { statusText.text = prefix + mb + pct }
                }
            } catch (e: Exception) {
                if (!cancelled.get()) error = e.message ?: e.javaClass.simpleName
            }
            ui.post {
                busy = false
                sendButton.text = getString(R.string.send)
                when {
                    cancelled.get() -> statusText.text = getString(R.string.stopped)
                    error != null -> {
                        statusText.text = error
                        showTextDialog(
                            getString(R.string.download_error),
                            error + "\n\n" + info.title + "\n" + info.url +
                                "\n\nСкачивание можно продолжить кнопкой «Локальные модели…» — недокачанный файл сохраняется."
                        )
                    }
                    else -> {
                        localModelPath = LocalModels.pathOf(this@MainActivity, info)
                        localMode = true
                        refreshModeUi()
                        Toast.makeText(
                            this@MainActivity,
                            "Модель скачана: " + info.title, Toast.LENGTH_SHORT
                        ).show()
                    }
                }
            }
        }.start()
    }

    private fun formatSize(bytes: Long): String =
        if (bytes >= 1073741824L) String.format("%.1f ГБ", bytes / 1073741824.0)
        else "${bytes / 1048576} МБ"

    private fun showVisionModelChoices() {
        val models = arrayOf("qwen2.5vl:3b (~3 ГБ)", "llava:7b (~4,7 ГБ)")
        val ids = arrayOf("qwen2.5vl:3b", "llava:7b")
        AlertDialog.Builder(this)
            .setTitle(R.string.download_vision)
            .setItems(models) { _, which -> pullModel(ids[which]) }
            .setNegativeButton(R.string.cancel, null)
            .show()
    }

    private fun pullModel(name: String) {
        if (busy) return
        busy = true
        sendButton.text = getString(R.string.stop)
        cancelled.set(false)
        val base = serverUrl
        Thread {
            var error: String? = null
            try {
                OllamaApi.pullModel(base, name, cancelled) { status, done, total ->
                    val mb = if (total > 0) " ${done / 1048576}/${total / 1048576} МБ" else ""
                    ui.post { statusText.text = "${getString(R.string.downloading_model)} $status$mb" }
                }
            } catch (e: Exception) {
                error = e.message
            }
            ui.post {
                busy = false
                sendButton.text = getString(R.string.send)
                if (error != null && !cancelled.get()) {
                    statusText.text = error
                } else if (cancelled.get()) {
                    statusText.text = getString(R.string.stopped)
                } else {
                    loadModels()
                }
            }
        }.start()
    }

    private fun loadModels() {
        val base = serverUrl
        statusText.text = getString(R.string.server_saved)
        Thread {
            try {
                val models = OllamaApi.fetchModels(base)
                ui.post { applyModels(models) }
            } catch (e: Exception) {
                ui.post { statusText.text = "${getString(R.string.connect_error)}: ${e.message}" }
            }
        }.start()
    }

    private fun applyModels(models: List<String>) {
        if (models.isEmpty()) {
            statusText.text = getString(R.string.no_models)
            return
        }
        val adapter = ArrayAdapter(this, android.R.layout.simple_spinner_dropdown_item, models)
        modelSpinner.adapter = adapter
        val wanted = session.model.ifBlank { prefs.getString("model", "") ?: "" }
        val index = models.indexOf(wanted)
        modelSpinner.setSelection(if (index >= 0) index else 0)
        statusText.text = getString(R.string.empty_chat)
    }

    private fun selectedModelName(): String? = modelSpinner.selectedItem?.toString()

    // ---------- Вложения ----------

    private fun showAttachChoices() {
        val items = arrayOf(
            getString(R.string.attach_camera),
            getString(R.string.attach_photo),
            getString(R.string.attach_file)
        )
        AlertDialog.Builder(this)
            .setTitle(R.string.attach)
            .setItems(items) { _, which ->
                when (which) {
                    0 -> launchCamera()
                    1 -> pickImage.launch("image/*")
                    else -> pickFile.launch("*/*")
                }
            }
            .setNegativeButton(R.string.cancel, null)
            .show()
    }

    private fun launchCamera() {
        try {
            val dir = java.io.File(cacheDir, "camera").apply { mkdirs() }
            val photo = java.io.File(dir, "photo-${System.currentTimeMillis()}.jpg")
            val uri = androidx.core.content.FileProvider.getUriForFile(
                this, "$packageName.fileprovider", photo)
            cameraPhotoPath = photo.absolutePath
            takePicture.launch(uri)
        } catch (e: Exception) {
            Toast.makeText(this, R.string.camera_error, Toast.LENGTH_SHORT).show()
        }
    }

    private fun importAttachment(uri: android.net.Uri, isImage: Boolean) {
        val size = contentResolver.query(uri, null, null, null, null)?.use { c ->
            val i = c.getColumnIndex(android.provider.OpenableColumns.SIZE)
            if (c.moveToFirst() && i >= 0) c.getLong(i) else -1L
        } ?: -1L
        if (size > 100L * 1024 * 1024) {
            val human = if (size >= 1073741824) String.format("%.1f ГБ", size / 1073741824.0)
            else String.format("%.0f МБ", size / 1048576.0)
            AlertDialog.Builder(this)
                .setTitle(R.string.large_file_title)
                .setMessage(getString(R.string.large_file_msg, human))
                .setPositiveButton(R.string.large_file_yes) { _, _ -> doImportAttachment(uri) }
                .setNegativeButton(R.string.cancel, null)
                .show()
        } else {
            doImportAttachment(uri)
        }
    }

    private fun doImportAttachment(uri: android.net.Uri) {
        statusText.text = getString(R.string.attachment_copying)
        Thread {
            var error: String? = null
            var path: String? = null
            try {
                val name = Attachments.displayName(this, uri)
                path = Attachments.importFile(this, uri, name)
            } catch (e: Exception) {
                error = e.message
            }
            val localPath = path
            ui.post {
                if (error != null) {
                    statusText.text = error
                    Toast.makeText(this, error, Toast.LENGTH_LONG).show()
                } else if (localPath != null) {
                    pendingAttachments.add(localPath)
                    refreshAttachmentsRow()
                    refreshModeUi()
                }
            }
        }.start()
    }

    private fun refreshAttachmentsRow() {
        attachmentsRow.removeAllViews()
        attachmentsRow.visibility = if (pendingAttachments.isEmpty()) View.GONE else View.VISIBLE
        pendingAttachments.forEachIndexed { index, path ->
            val chip = TextView(this).apply {
                text = "📎 " + path.substringAfterLast('/') + "  ✕"
                setTextColor(ContextCompat.getColor(context, R.color.dimobox_text))
                setBackgroundResource(R.drawable.bg_bubble_assistant)
                setPadding(16, 8, 16, 8)
                setOnClickListener {
                    pendingAttachments.removeAt(index)
                    refreshAttachmentsRow()
                }
            }
            val params = LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.WRAP_CONTENT, LinearLayout.LayoutParams.WRAP_CONTENT)
            params.setMargins(0, 4, 8, 4)
            attachmentsRow.addView(chip, params)
        }
    }

    // ---------- Голосовой ввод ----------

    private fun toggleVoice() {
        if (listening) {
            recognizer?.stopListening()
            stopVoiceUi()
            return
        }
        if (ContextCompat.checkSelfPermission(this, Manifest.permission.RECORD_AUDIO)
            != PackageManager.PERMISSION_GRANTED) {
            ActivityCompat.requestPermissions(this, arrayOf(Manifest.permission.RECORD_AUDIO), MIC_REQUEST)
            return
        }
        startVoice()
    }

    override fun onRequestPermissionsResult(requestCode: Int, permissions: Array<out String>, grantResults: IntArray) {
        super.onRequestPermissionsResult(requestCode, permissions, grantResults)
        if (requestCode == MIC_REQUEST && grantResults.firstOrNull() == PackageManager.PERMISSION_GRANTED) {
            startVoice()
        } else if (requestCode == MIC_REQUEST) {
            Toast.makeText(this, R.string.mic_permission, Toast.LENGTH_SHORT).show()
        }
    }

    private fun startVoice() {
        if (!SpeechRecognizer.isRecognitionAvailable(this)) {
            Toast.makeText(this, R.string.voice_unavailable, Toast.LENGTH_SHORT).show()
            return
        }
        if (recognizer == null) recognizer = SpeechRecognizer.createSpeechRecognizer(this)
        val intent = Intent(RecognizerIntent.ACTION_RECOGNIZE_SPEECH).apply {
            putExtra(RecognizerIntent.EXTRA_LANGUAGE_MODEL, RecognizerIntent.LANGUAGE_MODEL_FREE_FORM)
            putExtra(RecognizerIntent.EXTRA_LANGUAGE, "ru-RU")
            putExtra(RecognizerIntent.EXTRA_PARTIAL_RESULTS, true)
        }
        recognizer?.setRecognitionListener(object : RecognitionListener {
            override fun onResults(results: Bundle) {
                val text = results.getStringArrayList(SpeechRecognizer.RESULTS_RECOGNITION)?.firstOrNull()
                if (!text.isNullOrBlank()) appendVoiceText(text)
                stopVoiceUi()
            }
            override fun onPartialResults(partialResults: Bundle) {}
            override fun onError(error: Int) { stopVoiceUi() }
            override fun onReadyForSpeech(params: Bundle?) {}
            override fun onBeginningOfSpeech() {}
            override fun onRmsChanged(rmsdB: Float) {}
            override fun onBufferReceived(buffer: ByteArray?) {}
            override fun onEndOfSpeech() { stopVoiceUi() }
            override fun onEvent(eventType: Int, params: Bundle?) {}
        })
        recognizer?.startListening(intent)
        listening = true
        statusText.text = getString(R.string.listening)
    }

    private fun appendVoiceText(text: String) {
        val current = inputText.text.toString()
        inputText.setText(if (current.isBlank()) text else "$current $text")
        inputText.setSelection(inputText.text.length)
    }

    private fun stopVoiceUi() {
        listening = false
        statusText.text = getString(R.string.empty_chat)
    }

    // ---------- Чат ----------

    /** Мысли модели (блоки <think>...</think>) выводятся мелким серым текстом, как в других чатах. */
    private fun renderAnswer(text: String): CharSequence {
        val sb = android.text.SpannableStringBuilder()
        val re = Regex("<think>([\\s\\S]*?)(?:</think>|$)")
        var last = 0
        for (m in re.findAll(text)) {
            sb.append(text.substring(last, m.range.first))
            val thought = m.groupValues[1].trim()
            if (thought.isNotEmpty()) {
                val start = sb.length
                sb.append(thought)
                sb.setSpan(android.text.style.ForegroundColorSpan(ContextCompat.getColor(this, R.color.dimobox_muted)), start, sb.length, android.text.Spanned.SPAN_EXCLUSIVE_EXCLUSIVE)
                sb.setSpan(android.text.style.RelativeSizeSpan(0.8f), start, sb.length, android.text.Spanned.SPAN_EXCLUSIVE_EXCLUSIVE)
                sb.append("\n\n")
            }
            last = m.range.last + 1
        }
        sb.append(text.substring(last))
        for (match in Regex("""https://[^\s<>"\]]+""", RegexOption.IGNORE_CASE).findAll(sb.toString())) {
            val url = match.value.trimEnd('.', ',', ';', '!', ')', '`')
            val start = match.range.first
            sb.setSpan(object : android.text.style.ClickableSpan() {
                override fun onClick(widget: View) = quickActionUi.openLink(url)
                override fun updateDrawState(ds: android.text.TextPaint) {
                    ds.color = android.graphics.Color.rgb(54, 138, 243)
                    ds.isUnderlineText = true
                }
            }, start, start + url.length, android.text.Spanned.SPAN_EXCLUSIVE_EXCLUSIVE)
        }
        return sb
    }

    private fun activitySummary(tools: List<String>, changes: List<String>): String = buildString {
        if (tools.isNotEmpty()) append("\n\n").append(getString(R.string.work_summary))
            .append(": ").append(tools.distinct().joinToString(" → "))
        if (changes.isNotEmpty()) append("\n\n").append(getString(R.string.file_changes))
            .append(":\n").append(changes.joinToString("\n"))
    }

    private fun applyPluginTheme() {
        val palette = PluginTools.generatedTheme()
        fun color(id: Int) = ContextCompat.getColor(this, id)
        val background = palette?.background ?: color(R.color.dimobox_base)
        val surface = palette?.surface ?: color(R.color.dimobox_surface)
        val accent = palette?.accent ?: color(R.color.dimobox_user_bubble)
        findViewById<View>(R.id.chatRoot).setBackgroundColor(background)
        for (id in listOf(R.id.chatToolbar, R.id.chatComposer, R.id.attachmentsRow)) {
            findViewById<View>(id).setBackgroundColor(surface)
        }
        val accentText = if (palette != null) ThemeStudio.readableOn(accent) else android.graphics.Color.WHITE
        val surfaceText = if (palette != null) ThemeStudio.readableOn(surface) else color(R.color.dimobox_text)
        sendButton.backgroundTintList = android.content.res.ColorStateList.valueOf(accent)
        sendButton.setTextColor(accentText)
        inputText.backgroundTintList = palette?.let { android.content.res.ColorStateList.valueOf(surface) }
        inputText.setTextColor(surfaceText)
        inputText.setHintTextColor(if (palette != null) surfaceText else color(R.color.dimobox_muted))
        statusText.setTextColor(if (palette != null) ThemeStudio.readableOn(background) else color(R.color.dimobox_muted))
        for (i in 0 until chatContainer.childCount) {
            styleChatBubble(chatContainer.getChildAt(i) as LinearLayout, palette)
        }
    }

    private fun styleChatBubble(row: LinearLayout, palette: ThemeStudio.Palette?) {
        val isUser = row.gravity == Gravity.END
        val bubble = row.findViewById<View>(R.id.bubble)
        val text = row.findViewById<TextView>(R.id.messageText)
        val fill = palette?.let { if (isUser) it.accent else it.surface }
        bubble.backgroundTintList = fill?.let { android.content.res.ColorStateList.valueOf(it) }
        text.setTextColor(fill?.let(ThemeStudio::readableOn)
            ?: ContextCompat.getColor(this, R.color.dimobox_text))
    }

    private fun addBubble(text: String, isUser: Boolean, imagePath: String? = null): TextView {
        val row = LayoutInflater.from(this).inflate(R.layout.item_message, chatContainer, false) as LinearLayout
        val bubble = row.findViewById<LinearLayout>(R.id.bubble)
        val view = row.findViewById<TextView>(R.id.messageText)
        val imageView = row.findViewById<ImageView>(R.id.messageImage)
        view.tag = text // исходный текст для меню и медиа
        view.text = if (isUser) text else renderAnswer(MediaTools.mathToUnicode(text))
        if (!isUser) view.movementMethod = android.text.method.LinkMovementMethod.getInstance()
        bubble.setBackgroundResource(if (isUser) R.drawable.bg_bubble_user else R.drawable.bg_bubble_assistant)
        row.gravity = if (isUser) Gravity.END else Gravity.START
        styleChatBubble(row, PluginTools.generatedTheme())
        if (imagePath != null && java.io.File(imagePath).exists()) {
            val opts = BitmapFactory.Options().apply { inSampleSize = 4 }
            imageView.setImageBitmap(BitmapFactory.decodeFile(imagePath, opts))
            imageView.visibility = View.VISIBLE
            imageView.setOnClickListener { openFile(imagePath) }
        }
        attachMedia(row, bubble, view, text)
        view.setOnLongClickListener {
            showMessageMenu(view)
            true
        }
        chatContainer.addView(row)
        scrollDown()
        return view
    }

    /** Миниатюры изображений и карточки файлов по путям из текста сообщения. */
    private fun attachMedia(row: LinearLayout, bubble: LinearLayout, view: TextView, rawText: String) {
        val (images, files) = MediaTools.findMedia(rawText)
        val imageView = row.findViewById<ImageView>(R.id.messageImage)
        var firstImage = imageView.visibility != View.VISIBLE
        for (path in images) {
            val f = java.io.File(path)
            if (!f.isFile) continue
            val opts = BitmapFactory.Options().apply { inSampleSize = 4 }
            val bmp = BitmapFactory.decodeFile(path, opts) ?: continue
            if (firstImage) {
                imageView.setImageBitmap(bmp)
                imageView.visibility = View.VISIBLE
                imageView.setOnClickListener { openFile(path) }
                firstImage = false
            } else {
                val iv = ImageView(this)
                val width = (220 * resources.displayMetrics.density).toInt()
                iv.layoutParams = LinearLayout.LayoutParams(width, LinearLayout.LayoutParams.WRAP_CONTENT)
                iv.adjustViewBounds = true
                iv.setImageBitmap(bmp)
                iv.setOnClickListener { openFile(path) }
                bubble.addView(iv, 0)
            }
        }
        for (path in files) {
            val f = java.io.File(path)
            if (!f.isFile) continue
            val sizeKb = f.length() / 1024
            val sizeText = if (sizeKb >= 1024) String.format("%.1f МБ", sizeKb / 1024f) else "$sizeKb КБ"
            val card = TextView(this)
            card.text = "📄 ${f.name} · $sizeText"
            card.setBackgroundResource(R.drawable.bg_file_card)
            card.setTextColor(ContextCompat.getColor(this, R.color.dimobox_text))
            card.setPadding(28, 20, 28, 20)
            val lp = LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.WRAP_CONTENT, LinearLayout.LayoutParams.WRAP_CONTENT)
            lp.topMargin = 10
            lp.marginStart = 12
            card.layoutParams = lp
            card.setOnClickListener { openFile(path) }
            bubble.addView(card)
        }
    }

    /** Дорисовывает медиа в пузырь ассистента после завершения потоковой генерации. */
    private fun finalizeAssistantMedia(view: TextView?) {
        if (view == null) return
        val raw = (view.tag as? String) ?: return
        val row = view.parent?.parent as? LinearLayout ?: return
        val bubble = view.parent as? LinearLayout ?: return
        attachMedia(row, bubble, view, raw)
    }

    private fun copyText(text: String) {
        val clipboard = getSystemService(Context.CLIPBOARD_SERVICE) as ClipboardManager
        clipboard.setPrimaryClip(ClipData.newPlainText("message", text))
        Toast.makeText(this, R.string.copied, Toast.LENGTH_SHORT).show()
    }

    private fun contentUri(path: String): android.net.Uri =
        androidx.core.content.FileProvider.getUriForFile(this, "$packageName.fileprovider", java.io.File(path))

    private fun mimeOf(path: String): String {
        val ext = java.io.File(path).extension.lowercase()
        return android.webkit.MimeTypeMap.getSingleton().getMimeTypeFromExtension(ext) ?: "*/*"
    }

    private fun openFile(path: String) {
        try {
            val intent = Intent(Intent.ACTION_VIEW).apply {
                setDataAndType(contentUri(path), mimeOf(path))
                addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
            }
            startActivity(intent)
        } catch (_: Exception) {
            Toast.makeText(this, R.string.no_app_to_open, Toast.LENGTH_SHORT).show()
        }
    }

    private fun shareFile(path: String) {
        try {
            val intent = Intent(Intent.ACTION_SEND).apply {
                type = mimeOf(path)
                putExtra(Intent.EXTRA_STREAM, contentUri(path))
                addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
            }
            startActivity(Intent.createChooser(intent, java.io.File(path).name))
        } catch (_: Exception) {
            Toast.makeText(this, R.string.no_app_to_open, Toast.LENGTH_SHORT).show()
        }
    }

    private fun saveToDownloads(path: String) {
        try {
            val src = java.io.File(path)
            val dir = getExternalFilesDir(Environment.DIRECTORY_DOWNLOADS)
                ?: java.io.File(filesDir, "downloads").apply { mkdirs() }
            dir.mkdirs()
            val target = java.io.File(dir, src.name)
            src.copyTo(target, overwrite = true)
            Toast.makeText(this, getString(R.string.file_saved, target.absolutePath), Toast.LENGTH_LONG).show()
        } catch (e: Exception) {
            Toast.makeText(this, "Ошибка: ${e.message}", Toast.LENGTH_SHORT).show()
        }
    }

    /** Долгое нажатие на сообщение: копировать/спросить + действия с файлами. */
    private fun showMessageMenu(anchor: TextView) {
        val raw = (anchor.tag as? String) ?: anchor.text.toString()
        val popup = android.widget.PopupMenu(this, anchor)
        popup.menu.add(0, 1, 0, R.string.menu_copy_text)
        popup.menu.add(0, 2, 1, R.string.menu_ask_model)
        val (images, files) = MediaTools.findMedia(raw)
        val fileActions = HashMap<Int, Pair<String, Int>>()
        var nextId = 10
        for (path in images + files) {
            val name = java.io.File(path).name
            val sub = popup.menu.addSubMenu(0, 0, 2, "📄 $name")
            val actions = listOf(
                R.string.file_open, R.string.file_send, R.string.file_ask,
                R.string.file_copy_path, R.string.file_share, R.string.file_save_downloads
            )
            actions.forEachIndexed { idx, titleRes ->
                sub.add(0, nextId, 0, titleRes)
                fileActions[nextId] = path to (idx + 1)
                nextId++
            }
        }
        popup.setOnMenuItemClickListener { item ->
            when (item.itemId) {
                1 -> { copyText(raw); true }
                2 -> {
                    val quoted = raw.lines().joinToString("\n") { "> $it" }
                    inputText.setText(getString(R.string.menu_ask_prefix) + "\n" + quoted + "\n")
                    inputText.setSelection(inputText.text.length)
                    inputText.requestFocus()
                    true
                }
                else -> {
                    val action = fileActions[item.itemId]
                    if (action != null) {
                        val (path, kind) = action
                        when (kind) {
                            1 -> openFile(path)
                            2 -> {
                                if (!pendingAttachments.contains(path)) pendingAttachments.add(path)
                                refreshAttachmentsRow()
                                inputText.requestFocus()
                            }
                            3 -> {
                                if (!pendingAttachments.contains(path)) pendingAttachments.add(path)
                                refreshAttachmentsRow()
                                inputText.setText(getString(R.string.file_ask_prefix))
                                inputText.setSelection(inputText.text.length)
                            }
                            4 -> copyText(path)
                            5 -> shareFile(path)
                            6 -> saveToDownloads(path)
                        }
                        true
                    } else false
                }
            }
        }
        popup.show()
    }

    private fun scrollDown() {
        ui.post { chatScroll.fullScroll(View.FOCUS_DOWN) }
    }

    private fun stopGeneration() {
        cancelled.set(true)
        OllamaApi.cancelActive()
        try { LlamaBridge.nativeCancel() } catch (_: Throwable) {}
    }

    // ---------- Локальный режим (llama.cpp + агент-цикл) ----------

    private fun sendLocalMessage() {
        if (busy) return
        var text = inputText.text.toString().trim()
        if (text.isEmpty() && pendingAttachments.isEmpty()) return
        val modelPath = localModelPath
        if (modelPath == null || !java.io.File(modelPath).exists()) {
            statusText.text = getString(R.string.local_active) + ": " + getString(R.string.local_no_model)
            showLocalModelChoices()
            return
        }
        // Файлы — текстом; фото уходят в зрительную модель, если она с mmproj.
        val modelInfo = LocalModels.infoByPath(this, modelPath)
        val mmprojPath = modelInfo?.let { LocalModels.mmprojPathOf(this, it) }
        val images = pendingAttachments.filter { Attachments.isImagePath(it) }
        val imagePath = images.firstOrNull()
        if (imagePath != null && mmprojPath == null) {
            statusText.text = getString(R.string.vision_missing)
            return
        }
        if (images.size > 1) {
            statusText.text = getString(R.string.vision_one_image)
            return
        }
        pendingAttachments.filter { !Attachments.isImagePath(it) }.forEach { path ->
            text += try { Attachments.textExcerpt(path) } catch (e: Exception) { "\n[Не удалось прочитать $path]" }
        }
        pendingAttachments.clear()
        refreshAttachmentsRow()
        if (text.isEmpty() && imagePath == null) return
        if (text.isEmpty()) text = getString(R.string.vision_default_question)

        val userMsg = JSONObject().put("role", "user").put("content", text)
        if (imagePath != null) userMsg.put("images", JSONArray().put(imagePath))
        session.messages.put(userMsg)
        if (session.title == "Новый чат" && text.isNotBlank()) {
            session.title = if (text.length > 38) text.substring(0, 38) + "…" else text
        }
        store.save()

        addBubble(text, isUser = true, imagePath = imagePath)
        inputText.text.clear()

        busy = true
        cancelled.set(false)
        sendButton.text = getString(R.string.stop)
        assistantBuffer = StringBuilder()
        assistantView = addBubble(getString(R.string.thinking), isUser = false)
        statusText.text = getString(R.string.local_loading)

        val webAllowed = session.allowInternet
        val toolPermissions = session.agentTools
        Thread {
            var error: String? = null
            WebTools.beginInternetAccess(webAllowed)
            WebTools.beginToolPermissions(toolPermissions)
            val toolTrace = mutableListOf<String>()
            FileTools.beginChanges()
            try {
                val threads = Runtime.getRuntime().availableProcessors().coerceIn(2, 8)
                if (llmHandle == 0L) {
                    llmHandle = LlamaBridge.nativeInit(modelPath, threads, ctxSize)
                    if (llmHandle == 0L) throw RuntimeException("Не удалось загрузить модель в память")
                }
                if (imagePath != null && mmprojPath != null && !visionReady) {
                    visionReady = LlamaBridge.nativeInitVision(llmHandle, mmprojPath, threads)
                    check(visionReady) { getString(R.string.vision_projector_failed) }
                }
                val template = modelInfo?.template ?: LocalModels.TEMPLATE_CHATML
                val themeRequest = imagePath == null && "plugins" in toolPermissions && PluginTools.isEnabled(ThemeStudio.NAME) &&
                    ThemeStudio.requested(text)
                val quickRequest = imagePath == null && !themeRequest && "plugins" in toolPermissions && PluginTools.isEnabled(QuickActions.NAME) &&
                    QuickActions.requested(text)
                val studyRequest = !themeRequest && !quickRequest && StudyTools.request.containsMatchIn(text)
                val structuredPrompt = when {
                    themeRequest -> ThemeStudio.PALETTE_PROMPT
                    quickRequest -> QuickActions.PROPOSAL_PROMPT
                    studyRequest -> StudyTools.instructions
                    else -> null
                }
                var round = 0
                var done = false
                while (!done && round < agentRounds && !cancelled.get()) {
                    round++
                    val useImage = imagePath != null
                    val roundBuffer = StringBuilder()
                    ui.post {
                        statusText.text = getString(R.string.thinking)
                        assistantView?.text = ""
                    }
                    val tokenCallback = object : LlamaBridge.TokenCallback {
                        override fun onToken(piece: String): Boolean {
                            val previousLength = roundBuffer.length
                            roundBuffer.append(piece)
                            val stopAt = if (template == LocalModels.TEMPLATE_GEMMA) {
                                GemmaTurnEnd.find(roundBuffer, maxOf(0, previousLength - 16))?.range?.first
                            } else null
                            if (stopAt != null) roundBuffer.setLength(stopAt)
                            if (structuredPrompt == null) {
                                val display = MediaTools.mathToUnicode(LocalModels.stripToolMarkup(roundBuffer.toString()))
                                ui.post {
                                    assistantView?.text = renderAnswer(display)
                                    scrollDown()
                                }
                            }
                            return stopAt == null && !cancelled.get()
                        }
                    }
                    val messages = session.messages
                    var historySize = if (structuredPrompt != null) 1 else minOf(24, messages.length())
                    var includeTools = !useImage && structuredPrompt == null
                    while (!cancelled.get()) {
                        val prompt = LocalModels.buildPrompt(messages, historySize, includeTools,
                            template, useImage, structuredPrompt)
                        try {
                            val ok = if (useImage && imagePath != null) {
                                LlamaBridge.nativeGenerateImage(llmHandle, prompt, imagePath, maxTokens, tokenCallback)
                            } else {
                                val limit = if (studyRequest) minOf(maxTokens, 1200) else if (structuredPrompt != null) minOf(maxTokens, 384) else maxTokens
                                LlamaBridge.nativeGenerate(llmHandle, prompt, limit, tokenCallback)
                            }
                            if (!ok) throw IllegalStateException(getString(R.string.local_decode_failed))
                            if (roundBuffer.isBlank() && !cancelled.get()) {
                                throw IllegalStateException(getString(R.string.local_empty_reply))
                            }
                            break
                        } catch (e: PromptTooLongException) {
                            // Drop an old turn from the prompt only. Keep the current user request and tool results together.
                            val nextUser = (messages.length() - historySize + 1 until messages.length())
                                .firstOrNull { messages.getJSONObject(it).optString("role") == "user" }
                            when {
                                nextUser != null -> historySize = messages.length() - nextUser
                                includeTools -> {
                                    includeTools = false
                                    historySize = minOf(24, messages.length())
                                }
                                else -> throw IllegalArgumentException(getString(R.string.local_prompt_too_long, e.message))
                            }
                        }
                    }
                    if (cancelled.get()) break

                    val reply = roundBuffer.toString()
                    var answer = when {
                        themeRequest -> PluginTools.execute(ThemeStudio.plugin.toolName, ThemeStudio.parseReply(reply))
                        quickRequest -> PluginTools.execute(QuickActions.plugin.toolName, QuickActions.parseReply(reply, text))
                        studyRequest -> StudyTools.render(this, reply, imagePath)
                        else -> reply
                    }
                    val call = if (includeTools) LocalModels.parseToolCall(answer) else null
                    if (call == null) answer += activitySummary(toolTrace, FileTools.endChanges())
                    assistantBuffer = StringBuilder(answer)
                    session.messages.put(JSONObject().put("role", "assistant").put("content", answer))
                    store.save()

                    if (call == null || cancelled.get()) {
                        done = true
                    } else {
                        val (toolName, toolArgs) = call
                        toolTrace.add(toolName)
                        ui.post { statusText.text = getString(R.string.tool_working) + toolName }
                        val result = try {
                            WebTools.execute(toolName, toolArgs)
                        } catch (e: Exception) {
                            "Ошибка инструмента: ${e.message}"
                        }
                        session.messages.put(JSONObject().put("role", "tool").put("content", result))
                        store.save()
                        // новый пузырь для продолжения ответа
                        ui.post {
                            assistantBuffer = StringBuilder()
                            assistantView = addBubble("…", isUser = false)
                        }
                    }
                }
            } catch (e: Exception) {
                if (!cancelled.get()) error = e.message ?: e.javaClass.simpleName
            }
            FileTools.endChanges()
            WebTools.endInternetAccess()
            ui.post {
                busy = false
                sendButton.text = getString(R.string.send)
                val lastView = assistantView
                assistantView = null
                applyPluginTheme()
                when {
                    cancelled.get() -> statusText.text = getString(R.string.stopped)
                    error != null -> {
                        statusText.text = error
                        if (assistantBuffer.isEmpty()) addBubble("Ошибка: $error", isUser = false)
                    }
                    else -> {
                        lastView?.let { v ->
                            val full = LocalModels.stripToolMarkup(assistantBuffer.toString())
                            v.tag = full
                            v.text = renderAnswer(MediaTools.mathToUnicode(full))
                            finalizeAssistantMedia(v)
                        }
                        store.save()
                        refreshModeUi()
                    }
                }
            }
        }.start()
    }

    private fun sendExactFraction(): Boolean {
        if (pendingAttachments.isNotEmpty()) return false
        val text = inputText.text.toString().trim()
        val spec = StudyTools.explicitFraction(text, getString(R.string.fractions_title)) ?: return false
        val result = runCatching { StudyTools.render(this, spec.toString()) }
            .getOrElse { it.localizedMessage ?: getString(R.string.local_decode_failed) }
        val user = JSONObject().put("role", "user").put("content", text)
        val answer = JSONObject().put("role", "assistant").put("content", result)
        session.messages.put(user).put(answer)
        if (session.title == "Новый чат") session.title = text.take(38)
        store.save()
        addBubble(text, true)
        addBubble(result, false)
        inputText.text.clear()
        return true
    }

    private fun sendMessage() {
        if (busy || sendExactFraction()) return
        if (localMode) {
            sendLocalMessage()
            return
        }
        var text = inputText.text.toString().trim()
        val model = selectedModelName()
        if (model == null) {
            statusText.text = getString(R.string.choose_model)
            return
        }
        if (text.isEmpty() && pendingAttachments.isEmpty()) return

        // Вложения: фото — в images[], файлы — текстом в сообщение.
        val imagePaths = pendingAttachments.filter { Attachments.isImagePath(it) }
        pendingAttachments.filter { !Attachments.isImagePath(it) }.forEach { path ->
            text += try { Attachments.textExcerpt(path) } catch (e: Exception) { "\n[Не удалось прочитать $path]" }
        }
        pendingAttachments.clear()
        refreshAttachmentsRow()

        val userMsg = JSONObject().put("role", "user").put("content", text)
        if (imagePaths.isNotEmpty()) {
            if (text.isBlank()) {
                text = getString(R.string.vision_default_question)
                userMsg.put("content", text)
            }
            userMsg.put("images", JSONArray(imagePaths))
        }
        session.messages.put(userMsg)
        if (session.title == "Новый чат" && text.isNotBlank()) {
            session.title = if (text.length > 38) text.substring(0, 38) + "…" else text
        }
        session.model = model
        prefs.edit().putString("model", model).apply()
        store.save()

        addBubble(text, isUser = true, imagePath = imagePaths.firstOrNull())
        inputText.text.clear()

        busy = true
        cancelled.set(false)
        sendButton.text = getString(R.string.stop)
        assistantBuffer = StringBuilder()
        assistantView = addBubble(getString(R.string.thinking), isUser = false)
        statusText.text = getString(R.string.thinking)

        val base = serverUrl
        val studyRequest = StudyTools.request.containsMatchIn(text)
        val history = (0 until session.messages.length()).map { session.messages.getJSONObject(it) }
        val webAllowed = session.allowInternet
        val toolPermissions = session.agentTools
        Thread {
            var error: String? = null
            WebTools.beginInternetAccess(webAllowed)
            WebTools.beginToolPermissions(toolPermissions)
            val toolTrace = mutableListOf<String>()
            FileTools.beginChanges()
            try {
                val requestMessages = JSONArray()
                requestMessages.put(
                    JSONObject().put("role", "system").put(
                        "content",
                        if (studyRequest) StudyTools.instructions
                        else if (imagePaths.isEmpty()) LocalModels.AGENT_PERSONA + "\n\n" +
                            LocalModels.AGENT_CAPABILITIES + PluginTools.systemPromptAdditions()
                        else LocalModels.IMAGE_ASSISTANT
                    )
                )
                for (m in history) {
                    val role = m.optString("role")
                    if (role != "user" && role != "assistant") continue
                    requestMessages.put(try { Attachments.toApiMessage(m) } catch (e: Exception) {
                        JSONObject().put("role", role).put("content", m.optString("content"))
                    })
                }

                if (imagePaths.isNotEmpty() &&
                    requestMessages.optJSONObject(requestMessages.length() - 1)?.optJSONArray("images")?.length() != imagePaths.size) {
                    throw IllegalArgumentException(getString(R.string.vision_read_failed))
                }
                OllamaApi.chatWithTools(base, model, requestMessages, imagePaths.isEmpty() && !studyRequest, cancelled,
                    onDelta = { delta ->
                        assistantBuffer.append(delta)
                        if (!studyRequest) ui.post {
                            assistantView?.text = renderAnswer(MediaTools.mathToUnicode(assistantBuffer.toString()))
                            scrollDown()
                        }
                    },
                    onTool = { name ->
                        toolTrace.add(name)
                        ui.post { statusText.text = getString(R.string.tool_working) + name }
                    })
                if (studyRequest && !cancelled.get()) {
                    assistantBuffer = StringBuilder(StudyTools.render(this, assistantBuffer.toString(), imagePaths.firstOrNull()))
                }
            } catch (_: VisionUnsupportedException) {
                if (!cancelled.get()) error = getString(R.string.vision_server_missing)
            } catch (e: Exception) {
                if (!cancelled.get()) error = e.message ?: e.javaClass.simpleName
            }
            val answer = assistantBuffer.toString() + activitySummary(toolTrace, FileTools.endChanges())
            WebTools.endInternetAccess()
            ui.post {
                busy = false
                sendButton.text = getString(R.string.send)
                val lastView = assistantView
                assistantView = null
                applyPluginTheme()
                when {
                    cancelled.get() -> statusText.text = getString(R.string.stopped)
                    error != null -> {
                        statusText.text = error
                        if (answer.isEmpty()) addBubble("Ошибка: $error", isUser = false)
                    }
                    else -> {
                        lastView?.let { v ->
                            v.tag = answer
                            v.text = renderAnswer(MediaTools.mathToUnicode(answer))
                            finalizeAssistantMedia(v)
                        }
                        session.messages.put(JSONObject().put("role", "assistant").put("content", answer))
                        store.save()
                        statusText.text = getString(R.string.empty_chat)
                    }
                }
            }
        }.start()
    }
}
