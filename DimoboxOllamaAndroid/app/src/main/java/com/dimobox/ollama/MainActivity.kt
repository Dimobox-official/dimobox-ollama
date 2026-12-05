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
import android.widget.HorizontalScrollView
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
import androidx.core.widget.doAfterTextChanged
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
    private lateinit var sendButton: ImageButton

    private val ui = Handler(Looper.getMainLooper())
    private var busy = false
    private var assistantView: TextView? = null
    private var assistantBuffer = StringBuilder()
    private val cancelled = AtomicBoolean(false)

    private lateinit var store: SessionStore
    private lateinit var session: ChatSession
    private val pendingAttachments = mutableListOf<String>()
    private var saveSource: String? = null
    private var themeMediaSlot: String? = null
    private var activeBackdrop: String? = null
    private val openThemeMedia = registerForActivityResult(ActivityResultContracts.OpenDocument()) { uri ->
        val slot = themeMediaSlot
        themeMediaSlot = null
        if (uri != null && slot != null) Thread {
            val result = runCatching {
                val type = contentResolver.getType(uri).orEmpty()
                val extension = android.webkit.MimeTypeMap.getSingleton().getExtensionFromMimeType(type).orEmpty()
                require(extension in ThemeStudio.imageExtensions ||
                    slot == "background" && extension in ThemeStudio.videoExtensions)
                val folder = java.io.File(filesDir, "workspace/themes").apply { mkdirs() }
                val target = java.io.File(folder, java.util.UUID.randomUUID().toString() + "." + extension)
                try {
                    val stream = contentResolver.openInputStream(uri) ?: error("Cannot open selected media.")
                    stream.use { input -> target.outputStream().use { out ->
                        val buffer = ByteArray(16 * 1024)
                        var total = 0L
                        while (true) {
                            val n = input.read(buffer)
                            if (n < 0) break
                            total += n
                            require(total <= 96L * 1024 * 1024) { "Theme file exceeds 96 MB." }
                            out.write(buffer, 0, n)
                        }
                    } }
                    PluginTools.editTheme(getString(R.string.theme_custom), slot, "", target.absolutePath)
                } catch (e: Exception) {
                    target.delete()
                    throw e
                }
            }
            ui.post {
                result.onSuccess { applyPluginTheme() }
                    .onFailure { Toast.makeText(this, it.localizedMessage, Toast.LENGTH_LONG).show() }
            }
        }.start()
    }
    private val openProjectFolder = registerForActivityResult(ActivityResultContracts.OpenDocumentTree()) { uri ->
        if (uri != null) {
            val grant = runCatching { ProjectFolder.grant(this, uri) }
            Toast.makeText(this, grant.fold({ getString(R.string.project_folder_ready) }, { it.localizedMessage }),
                Toast.LENGTH_LONG).show()
        }
    }
    private val saveDocument = registerForActivityResult(ActivityResultContracts.StartActivityForResult()) { result ->
        val source = saveSource
        saveSource = null
        val destination = result.data?.data
        if (result.resultCode == RESULT_OK && source != null && destination != null) Thread {
            val saved = runCatching {
                val file = FileTools.artifact(source)
                val out = contentResolver.openOutputStream(destination, "w") ?: error("Destination unavailable")
                out.use { stream -> file.inputStream().use { it.copyTo(stream) } }
                file.name
            }
            ui.post {
                val message = saved.fold({ getString(R.string.file_saved, it) }, { it.localizedMessage })
                Toast.makeText(this, message, Toast.LENGTH_LONG).show()
            }
        }.start()
    }

    private var recognizer: SpeechRecognizer? = null
    private var speaker: android.speech.tts.TextToSpeech? = null
    private var speakerReady = false
    private var voiceCall = false
    private var voiceSequence = 0
    private var listening = false

    // Локальный режим (llama.cpp на процессоре телефона)
    private var llmHandle: Long = 0
    private var loadedContextSize = 0
    @Volatile private var imageConnection: java.net.HttpURLConnection? = null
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
    private var fastLocal: Boolean
        get() = prefs.getBoolean("fast_local", true)
        set(value) = prefs.edit().putBoolean("fast_local", value).apply()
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
    private val pickFile = registerForActivityResult(ActivityResultContracts.GetMultipleContents()) { uris ->
        if (uris.isNotEmpty()) importAttachments(uris.distinct())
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
        saveSource = savedInstanceState?.getString("file_to_save")
        themeMediaSlot = savedInstanceState?.getString("theme_media_slot")
        setContentView(R.layout.activity_main)
        quickActionUi.restore(savedInstanceState)
        quickActionUi.onChanged = ::refreshQuickActions
        findViewById<View>(R.id.chatColumns).addOnLayoutChangeListener { _, left, _, right, _, oldLeft, _, oldRight, _ ->
            if (right - left != oldRight - oldLeft) {
                val width = (right - left) / resources.displayMetrics.density
                findViewById<View>(R.id.historyPane).visibility = if (width >= 730) View.VISIBLE else View.GONE
                findViewById<View>(R.id.workspacePane).visibility = if (width >= 970) View.VISIBLE else View.GONE
            }
        }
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
        inputText.doAfterTextChanged { refreshCommandHints(it?.toString().orEmpty()) }
        sendButton = findViewById(R.id.sendButton)
        statusText.doAfterTextChanged { statusText.visibility = if (it.isNullOrBlank()) View.GONE else View.VISIBLE }
        findViewById<View>(R.id.chatBody).addOnLayoutChangeListener { _, left, _, right, _, oldLeft, _, oldRight, _ ->
            if (right - left != oldRight - oldLeft) {
                val density = resources.displayMetrics.density
                val column = minOf(right - left, (740 * density).toInt())
                for (id in listOf(R.id.chatContainer, R.id.composerCard, R.id.statusText)) {
                    val view = findViewById<View>(id)
                    val margins = view.layoutParams as android.view.ViewGroup.MarginLayoutParams
                    margins.width = (column - margins.leftMargin - margins.rightMargin).coerceAtLeast(1)
                    view.layoutParams = margins
                }
            }
        }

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
        val examples = findViewById<LinearLayout>(R.id.welcomeActions)
        for ((label, prompt) in listOf(
            R.string.welcome_study to R.string.welcome_study_prompt,
            R.string.welcome_talk to R.string.welcome_talk_prompt,
            R.string.welcome_idea to R.string.welcome_idea_prompt
        )) {
            examples.addView(chatAction(getString(label)) {
                if (!busy && inputText.text.isBlank()) {
                    inputText.setText(prompt)
                    inputText.setSelection(inputText.length())
                    inputText.requestFocus()
                }
            })
        }

        findViewById<View>(R.id.internetButton).setOnClickListener {
            if (!busy) {
                session.allowInternet = !session.allowInternet
                store.save()
                refreshInternetButton()
            }
        }
        sendButton.setOnClickListener { if (busy) stopGeneration() else sendMessage() }
        settingsButton.setOnClickListener { if (!busy) showSettings() }
        sessionsButton.setOnClickListener { showSessions() }
        newChatButton.setOnClickListener { newSession() }
        attachButton.setOnClickListener { showAttachChoices() }
        micButton.setOnClickListener { if (voiceCall) endVoiceCall() else toggleVoice() }
        micButton.setOnLongClickListener { showVoiceCall(); true }

        refreshModeUi()
        if (!localMode) loadModels()
    }

    override fun onPause() {
        super.onPause()
        if (voiceCall && ContextCompat.checkSelfPermission(this, Manifest.permission.RECORD_AUDIO) == PackageManager.PERMISSION_GRANTED) endVoiceCall()
        speaker?.stop()
        findViewById<android.widget.VideoView>(R.id.themeBackgroundVideo).let { if (it.isPlaying) it.pause() }
        store.save()
    }

    override fun onSaveInstanceState(outState: Bundle) {
        quickActionUi.save(outState)
        outState.putString("file_to_save", saveSource)
        outState.putString("theme_media_slot", themeMediaSlot)
        super.onSaveInstanceState(outState)
    }

    override fun onDestroy() {
        findViewById<android.widget.VideoView>(R.id.themeBackgroundVideo)?.stopPlayback()
        recognizer?.destroy()
        speaker?.shutdown()
        if (llmHandle != 0L) {
            LlamaBridge.nativeFree(llmHandle)
            llmHandle = 0
            visionReady = false
        }
        super.onDestroy()
    }

    // ---------- Сессии ----------

    private fun newSession() {
        if (busy) return
        store.save()
        session = ChatSession(model = selectedModelName() ?: "")
        store.add(session)
        pendingAttachments.clear()
        renderSession()
    }

    private fun showSessions() {
        if (busy) return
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

    private data class ChatCommand(val name: String, val description: Int, val takesArguments: Boolean = false)

    private val chatCommands = listOf(
        ChatCommand("/project-files", R.string.project_files),
        ChatCommand("/project-read", R.string.command_project_read, true),
        ChatCommand("/attachments", R.string.command_attachments),
        ChatCommand("/attachment-list", R.string.attach_catalog),
        ChatCommand("/attachment-read", R.string.attach_read, true),
        ChatCommand("/attachment-use", R.string.attach_reuse, true),
        ChatCommand("/autopilot-status", R.string.command_autopilot_status),
        ChatCommand("/image", R.string.command_image, true),
        ChatCommand("/image-server", R.string.command_image_server, true),
        ChatCommand("/build", R.string.command_build)
    )

    private fun insertCommand(command: ChatCommand) {
        inputText.setText(command.name + if (command.takesArguments) " " else "")
        inputText.setSelection(inputText.length())
        inputText.requestFocus()
        getSystemService(android.view.inputmethod.InputMethodManager::class.java)
            .showSoftInput(inputText, android.view.inputmethod.InputMethodManager.SHOW_IMPLICIT)
    }

    private fun refreshCommandHints(text: String) {
        val scroll = findViewById<HorizontalScrollView>(R.id.commandHintScroll)
        val strip = findViewById<LinearLayout>(R.id.commandHintStrip)
        val prefix = text.trimStart()
        val matches = if (prefix.startsWith("/") && prefix.none(Char::isWhitespace)) {
            chatCommands.filter { it.name.startsWith(prefix, ignoreCase = true) }
        } else emptyList()
        strip.removeAllViews()
        for (command in matches) {
            val label = command.name + " · " + getString(command.description)
            strip.addView(chatAction(label) { insertCommand(command) }, LinearLayout.LayoutParams(-2, -2).apply {
                marginEnd = (6 * resources.displayMetrics.density).toInt()
            })
        }
        scroll.visibility = if (matches.isEmpty()) View.GONE else View.VISIBLE
        scroll.scrollTo(0, 0)
    }

    private fun attachCommandHints(bubble: LinearLayout, raw: String) {
        val names = Regex("""(?i)(?<![\w./-])/[a-z][a-z-]*(?![\w./-])""")
            .findAll(renderAnswer(raw)).map { it.value.lowercase() }.toSet()
        val commands = chatCommands.filter { it.name in names }
        if (commands.isEmpty()) return
        val row = LinearLayout(this)
        for (command in commands) {
            row.addView(chatAction(command.name) {
                if (inputText.text.isBlank()) insertCommand(command)
                else Toast.makeText(this, R.string.command_draft_present, Toast.LENGTH_SHORT).show()
            }, LinearLayout.LayoutParams(-2, -2).apply {
                marginEnd = (6 * resources.displayMetrics.density).toInt()
            })
        }
        bubble.addView(HorizontalScrollView(this).apply { addView(row) })
    }

    private fun refreshQuickActions() {
        val strip = findViewById<LinearLayout>(R.id.quickActionStrip)
        strip.removeAllViews()
        fun add(label: String, run: () -> Unit) {
            strip.addView(chatAction(label, run), LinearLayout.LayoutParams(-2, -2).apply {
                marginEnd = (6 * resources.displayMetrics.density).toInt()
            })
        }
        QuickActions.proposal(this)?.let { action ->
            add(getString(R.string.review_quick_action, action.title)) { quickActionUi.approve(action) }
        }
        QuickActions.list(this).forEach { action -> add(action.title) { quickActionUi.showShortcut(action) } }
        findViewById<View>(R.id.quickActionScroll).visibility = if (strip.childCount > 0) View.VISIBLE else View.GONE
    }

    private fun chatAction(label: String, run: () -> Unit) = Button(this).apply {
        val density = resources.displayMetrics.density
        val ink = composerTextColor()
        val surface = PluginTools.generatedTheme()?.surface
            ?: ContextCompat.getColor(this@MainActivity, R.color.dimobox_surface)
        val body = android.graphics.drawable.GradientDrawable().apply {
            cornerRadius = 13 * density
            setColor(surface)
            setStroke(density.toInt().coerceAtLeast(1), androidx.core.graphics.ColorUtils.setAlphaComponent(ink, 40))
        }
        background = android.graphics.drawable.RippleDrawable(
            android.content.res.ColorStateList.valueOf(androidx.core.graphics.ColorUtils.setAlphaComponent(ink, 25)),
            body, null
        )
        text = label
        isAllCaps = false
        textSize = 13f
        setTextColor(ink)
        minHeight = (44 * density).toInt()
        minimumHeight = minHeight
        val padding = (12 * density).toInt()
        setPaddingRelative(padding, 0, padding, 0)
        setOnClickListener { run() }
    }

    private fun refreshSidePanels() {
        val history = findViewById<LinearLayout>(R.id.historyPane)
        val workspace = findViewById<LinearLayout>(R.id.workspacePane)
        history.removeAllViews()
        workspace.removeAllViews()
        fun heading(panel: LinearLayout, textId: Int) {
            panel.addView(TextView(this).apply {
                setText(textId)
                textSize = 17f
                setTextColor(composerTextColor())
                setTypeface(typeface, android.graphics.Typeface.BOLD)
                setPadding(12, 12, 0, 12)
            })
        }
        fun button(panel: LinearLayout, title: String, selected: Boolean = false, run: () -> Unit) {
            panel.addView(Button(this).apply {
                text = title
                isAllCaps = false
                textSize = 14f
                gravity = Gravity.START or Gravity.CENTER_VERTICAL
                maxLines = 1
                ellipsize = android.text.TextUtils.TruncateAt.END
                val density = resources.displayMetrics.density
                minimumHeight = (44 * density).toInt()
                setPaddingRelative((12 * density).toInt(), 0, (8 * density).toInt(), 0)
                val palette = PluginTools.generatedTheme()
                val color = if (selected) palette?.accent ?: baseAccent()
                    else palette?.surface?.let(ThemeStudio::readableOn) ?: ContextCompat.getColor(this@MainActivity, R.color.dimobox_text)
                setTextColor(color)
                val attrs = android.util.TypedValue()
                theme.resolveAttribute(android.R.attr.selectableItemBackground, attrs, true)
                if (attrs.resourceId != 0) setBackgroundResource(attrs.resourceId)
                setOnClickListener { run() }
            })
        }
        heading(history, R.string.sessions)
        button(history, getString(R.string.new_chat)) { newSession() }
        val list = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL }
        history.addView(ScrollView(this).apply { addView(list) }, LinearLayout.LayoutParams(-1, 0, 1f))
        store.sessions.take(80).forEach { entry ->
            button(list, entry.title, selected = entry === session) {
                if (!busy && entry !== session) {
                    store.save()
                    session = entry
                    pendingAttachments.clear()
                    renderSession()
                }
            }
        }
        heading(workspace, R.string.workspace_panel)
        button(workspace, getString(R.string.link_pc)) { showPcLink() }
        button(workspace, getString(R.string.agent_permissions)) { if (!busy) showAgentPermissions() }
        button(workspace, getString(R.string.quick_actions)) { quickActionUi.show() }
        button(workspace, getString(R.string.command_image)) {
            if (!busy && inputText.text.isBlank()) insertCommand(chatCommands.first { it.name == "/image" })
        }
        button(workspace, getString(R.string.plugin_store)) { showPluginStore() }
        button(workspace, getString(R.string.games_button)) { startActivity(Intent(this, GameActivity::class.java)) }
        button(workspace, getString(R.string.project_folder)) { openProjectFolder.launch(null) }
        button(workspace, getString(R.string.project_files)) {
            if (!busy && inputText.text.isBlank() && pendingAttachments.isEmpty()) {
                inputText.setText("/project-files")
                sendProjectCommand()
            }
        }
        button(workspace, getString(R.string.terminal_button)) { startActivity(Intent(this, TerminalActivity::class.java)) }
    }

    private fun refreshInternetButton() {
        val button = findViewById<ImageButton>(R.id.internetButton)
        button.contentDescription = getString(if (session.allowInternet) R.string.internet_on else R.string.internet_off)
        button.alpha = if (session.allowInternet) 1f else 0.6f
        val color = if (session.allowInternet) PluginTools.generatedTheme()?.accent
            ?: baseAccent() else composerTextColor()
        applyThemeIcon(button, "internet", R.drawable.ic_chat_globe, color, PluginTools.generatedTheme())
    }

    private fun renderSession() {
        refreshInternetButton()
        refreshSidePanels()
        refreshQuickActions()
        chatContainer.removeAllViews()
        findViewById<View>(R.id.chatWelcome).visibility = View.VISIBLE
        for (i in 0 until session.messages.length()) {
            val m = session.messages.getJSONObject(i)
            val role = m.optString("role")
            if (role != "user" && role != "assistant") continue
            val images = m.optJSONArray("images")
            val imagePath = if (images != null && images.length() > 0) images.getString(0) else null
            if (m.optBoolean("tool_turn")) continue
            val displayText = if (role == "assistant") LocalModels.stripToolMarkup(m.optString("content")) else m.optString("content")
            if (role == "assistant" && LocalModels.parseToolCall(m.optString("content")) != null) continue
            val bubble = addBubble(displayText, role == "user", imagePath)
            if (m.optString("kind") == "android_game") {
                attachGameButton(bubble, m.optString("gameId", AndroidGameDev.LEGACY_ID))
            }
            attachDeliveries(bubble, m)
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

    private fun showPcLink() {
        if (busy) return
        val current = runCatching { java.net.URI(serverUrl) }.getOrNull()
        val form = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            val padding = (20 * resources.displayMetrics.density).toInt()
            setPadding(padding, padding, padding, padding / 2)
        }
        fun field(label: Int, initial: String, kind: Int): EditText {
            val input = EditText(this).apply {
                id = View.generateViewId()
                setSingleLine()
                inputType = kind
                setText(initial)
            }
            form.addView(TextView(this).apply { setText(label); labelFor = input.id })
            form.addView(input)
            return input
        }
        form.addView(TextView(this).apply { setText(R.string.link_pc_help) })
        val host = field(R.string.link_pc_host, if (serverUrl == DEFAULT_SERVER) "" else current?.host.orEmpty(),
            android.text.InputType.TYPE_CLASS_TEXT or android.text.InputType.TYPE_TEXT_VARIATION_URI)
        host.hint = "192.168.1.34"
        val port = field(R.string.link_pc_port, (current?.port?.takeIf { it > 0 } ?: 11434).toString(),
            android.text.InputType.TYPE_CLASS_NUMBER)
        val state = TextView(this)
        form.addView(state)
        val dialog = AlertDialog.Builder(this).setTitle(R.string.link_pc)
            .setView(ScrollView(this).apply { addView(form) })
            .setNegativeButton(android.R.string.cancel, null)
            .setPositiveButton(R.string.link_pc_connect, null).create()
        dialog.setOnShowListener {
            val connect = dialog.getButton(AlertDialog.BUTTON_POSITIVE)
            connect.setOnClickListener {
                val value = host.text.toString().trim()
                val rawPort = port.text.toString().toIntOrNull()
                val address = runCatching {
                    val full = if ("://" in value) java.net.URI(value) else null
                    val scheme = full?.scheme?.lowercase() ?: current?.scheme?.takeIf { value == current.host } ?: "http"
                    val name = if (full != null) full.host else value
                    val selectedPort = full?.port?.takeIf { it > 0 } ?: rawPort
                    require(scheme in listOf("http", "https") && !name.isNullOrBlank() && selectedPort != null && selectedPort in 1..65535)
                    require(full?.userInfo == null && full?.query == null && full?.fragment == null &&
                        full?.path.orEmpty() in listOf("", "/"))
                    val uri = java.net.URI(scheme, null, name, requireNotNull(selectedPort), null, null, null)
                    require(uri.host != null && '/' !in name && '@' !in name)
                    uri.toASCIIString()
                }.getOrElse { host.error = getString(R.string.link_pc_invalid); return@setOnClickListener }
                connect.isEnabled = false
                state.setText(R.string.link_pc_checking)
                Thread {
                    val result = runCatching { OllamaApi.fetchModels(address) }
                    ui.post {
                        if (!dialog.isShowing || isFinishing || isDestroyed) return@post
                        connect.isEnabled = true
                        result.onSuccess { models ->
                            serverUrl = address
                            localMode = false
                            refreshModeUi()
                            modelSpinner.adapter = null
                            applyModels(models)
                            if (models.isNotEmpty()) statusText.setText(R.string.link_pc_connected)
                            dialog.dismiss()
                        }.onFailure { state.setText(R.string.link_pc_failed) }
                    }
                }.start()
            }
        }
        dialog.show()
    }

    private fun showSettings() {
        fun dp(value: Int) = (value * resources.displayMetrics.density).toInt()
        val layout = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(dp(18), dp(6), dp(18), dp(14))
        }
        fun section(title: Int, vararg controls: View) {
            layout.addView(TextView(this).apply {
                setText(title)
                setTextColor(baseAccent())
                textSize = 13f
                typeface = android.graphics.Typeface.create("sans-serif-medium", 0)
                setPadding(dp(6), dp(14), dp(6), dp(7))
            })
            layout.addView(LinearLayout(this).apply {
                orientation = LinearLayout.VERTICAL
                setBackgroundResource(R.drawable.bg_chat_composer)
                setPadding(dp(7), dp(5), dp(7), dp(5))
                for (control in controls) {
                    if (control is Button && control !is android.widget.CompoundButton) {
                        control.isAllCaps = false
                        control.gravity = Gravity.START or Gravity.CENTER_VERTICAL
                        control.setPaddingRelative(dp(12), dp(4), dp(10), dp(4))
                    }
                    addView(control, LinearLayout.LayoutParams(-1, -2))
                }
            })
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
            setPadding(dp(10), dp(4), dp(10), dp(6))
        }
        val downloadButton = Button(this).apply {
            text = getString(R.string.local_download)
            setOnClickListener { showLocalModelChoices() }
        }
        val autopilotInfo = TextView(this).apply {
            text = if (PhoneAgentService.isEnabled()) getString(R.string.autopilot_on)
            else getString(R.string.autopilot_off)
            setTextColor(ContextCompat.getColor(this@MainActivity, R.color.dimobox_muted))
            setPadding(dp(10), dp(6), dp(10), dp(6))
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
        val keyboard = Button(this).apply {
            setText(R.string.agent_keyboard)
            setOnClickListener {
                AlertDialog.Builder(this@MainActivity).setTitle(R.string.agent_keyboard)
                    .setMessage(R.string.agent_keyboard_help)
                    .setPositiveButton(android.R.string.ok) { _, _ ->
                        startActivity(Intent(android.provider.Settings.ACTION_INPUT_METHOD_SETTINGS))
                    }.setNegativeButton(android.R.string.cancel, null).show()
            }
        }
        val permissions = Button(this).apply {
            setText(R.string.agent_permissions)
            setOnClickListener { if (!busy) showAgentPermissions() }
        }
        val appearance = Button(this).apply {
            setText(R.string.chat_appearance)
            setOnClickListener { showAppearance() }
        }
        val project = Button(this).apply {
            setText(R.string.project_folder)
            setOnClickListener { openProjectFolder.launch(null) }
        }
        val language = Button(this).apply {
            text = PluginTools.translate("app_language", getString(R.string.app_language))
            setOnClickListener { if (!busy) showLanguage() }
        }
        val quickPermissions = Button(this).apply {
            setText(R.string.quick_action_permissions)
            setOnClickListener { quickActionUi.permissions() }
        }
        val storeButton = Button(this).apply {
            setText(R.string.plugin_store)
            setOnClickListener { showPluginStore() }
        }
        val games = Button(this).apply {
            setText(R.string.games_button)
            setOnClickListener { startActivity(Intent(this@MainActivity, GameActivity::class.java)) }
        }
        val vision = Button(this).apply {
            setText(R.string.download_vision)
            setOnClickListener { showVisionModelChoices() }
        }
        val pairPc = Button(this).apply { setText(R.string.link_pc) }
        section(R.string.settings_section_models, pairPc, input, localCheck, localInfo, downloadButton, vision)
        val voiceMode = Button(this).apply { setText(R.string.voice_call) }
        section(R.string.settings_section_appearance, appearance, language, voiceMode)
        section(R.string.settings_section_access, permissions, quickPermissions, autopilotInfo, autopilotButton, keyboard)
        section(R.string.workspace_panel, project, pluginsButton, storeButton, games, terminalButton, adbButton)
        section(R.string.settings_section_device, advancedButton, batteryButton)
        val aboutInfo = TextView(this).apply {
            text = getString(R.string.about_author, packageManager.getPackageInfo(packageName, 0).versionName)
            setTextColor(ContextCompat.getColor(this@MainActivity, R.color.dimobox_muted))
            textSize = 12f
            setPadding(0, 20, 0, 0)
        }
        layout.addView(aboutInfo)
        val dialog = androidx.appcompat.app.AlertDialog.Builder(this)
            .setTitle(R.string.settings)
            .setView(ScrollView(this).apply { addView(layout) })
            .setPositiveButton(R.string.save) { _, _ ->
                val url = input.text.toString().trim()
                if (url.isNotEmpty()) serverUrl = url
                localMode = localCheck.isChecked
                refreshModeUi()
                if (!localMode) loadModels()
            }
            .setNegativeButton(R.string.cancel, null)
            .setOnDismissListener { autopilotLabel = null }
            .show()
        dialog.window?.setBackgroundDrawableResource(R.drawable.bg_chat_composer)
        pairPc.setOnClickListener { dialog.dismiss(); showPcLink() }
        voiceMode.setOnClickListener { dialog.dismiss(); showVoiceCall() }
    }

    private var autopilotLabel: TextView? = null

    override fun onWindowFocusChanged(hasFocus: Boolean) {
        super.onWindowFocusChanged(hasFocus)
        if (hasFocus) updateAutopilotLabel()
    }

    override fun onResume() {
        super.onResume()
        updateAutopilotLabel()
        findViewById<android.widget.VideoView>(R.id.themeBackgroundVideo)?.let {
            if (it.visibility == View.VISIBLE) it.start()
        }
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
        val fastCheck = android.widget.Switch(this).apply {
            setText(R.string.fast_local)
            isChecked = fastLocal
            layout.addView(this)
        }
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
                fastLocal = fastCheck.isChecked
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
        modelSpinner.visibility = if (localMode) View.GONE else View.VISIBLE
        statusText.text = if (localMode) {
            val name = localModelPath?.substringAfterLast('/') ?: getString(R.string.local_no_model)
            getString(R.string.local_active) + ": " + name
        } else {
            getString(R.string.empty_chat)
        }
    }

    private fun setSendState(stopping: Boolean) {
        val palette = PluginTools.generatedTheme()
        val accentText = ThemeStudio.readableOn(palette?.elements?.get("send")?.color
            ?: palette?.accent ?: ContextCompat.getColor(this, R.color.dimobox_text))
        applyThemeIcon(sendButton, if (stopping) "" else "send",
            if (stopping) R.drawable.ic_chat_stop else R.drawable.ic_chat_send, accentText, palette)
        sendButton.contentDescription = getString(if (stopping) R.string.stop else R.string.send)
    }

    private fun composerTextColor(): Int {
        val palette = PluginTools.generatedTheme()
        return (palette?.elements?.get("composer")?.color ?: palette?.surface)?.let(ThemeStudio::readableOn)
            ?: ContextCompat.getColor(this, R.color.dimobox_text)
    }

    private fun showAppearance() {
        val themes = listOfNotNull(getString(R.string.chat_orange_theme), getString(R.string.chat_blue_theme),
            PluginTools.savedTheme()?.title)
        val selected = if (PluginTools.generatedTheme() != null) 2 else if (usesBlueAccent()) 1 else 0
        AlertDialog.Builder(this).setTitle(R.string.chat_appearance)
            .setSingleChoiceItems(themes.toTypedArray(), selected) { dialog, which ->
                if (which < 2) prefs.edit().putBoolean("blue_chat_accent", which == 1).apply()
                PluginTools.useSavedTheme(which == 2)
                applyPluginTheme()
                renderSession()
                refreshModeUi()
                dialog.dismiss()
            }
            .setNegativeButton(android.R.string.cancel, null)
            .setNeutralButton(R.string.theme_edit) { _, _ -> showThemeEditor() }
            .show()
    }

    private fun usesBlueAccent() = prefs.getBoolean("blue_chat_accent", false)

    private fun baseAccent() = ContextCompat.getColor(this,
        if (usesBlueAccent()) R.color.dimobox_accent_blue else R.color.dimobox_accent)

    private fun showThemeEditor() {
        AlertDialog.Builder(this).setTitle(R.string.theme_edit)
            .setItems(resources.getStringArray(R.array.theme_slots)) { _, index ->
                val slot = ThemeStudio.slots[index]
                val fill = PluginTools.savedTheme()?.elements?.get(slot)?.color
                val field = EditText(this).apply {
                    setSingleLine()
                    setHint(R.string.theme_element_color)
                    if (fill != null) setText("#%06X".format(fill and 0xffffff))
                }
                val editor = AlertDialog.Builder(this).setTitle(resources.getStringArray(R.array.theme_slots)[index])
                    .setView(field)
                    .setNegativeButton(android.R.string.cancel, null)
                    .setPositiveButton(R.string.save) { _, _ ->
                        runCatching { PluginTools.editTheme(getString(R.string.theme_custom), slot, field.text.toString().trim(), null) }
                            .onSuccess { applyPluginTheme() }
                            .onFailure { Toast.makeText(this, it.localizedMessage, Toast.LENGTH_LONG).show() }
                    }
                if (slot == "background" || slot in ThemeStudio.icons) {
                    editor.setNeutralButton(R.string.theme_media_pick) { _, _ ->
                        themeMediaSlot = slot
                        openThemeMedia.launch(if (slot == "background") arrayOf("image/*", "video/*") else arrayOf("image/*"))
                    }
                }
                editor.show()
            }.setNegativeButton(android.R.string.cancel, null).show()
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
        setSendState(stopping = true)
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
                setSendState(stopping = false)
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
        setSendState(stopping = true)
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
                setSendState(stopping = false)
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

    private fun doImportAttachment(uri: android.net.Uri) = importAttachments(listOf(uri))

    private fun importAttachments(uris: List<android.net.Uri>) {
        val target = session
        statusText.setText(R.string.attachment_copying)
        Thread {
            var failed = 0
            val files = uris.mapNotNull { uri ->
                runCatching { Attachments.importFile(this, uri, Attachments.displayName(this, uri)) }
                    .onFailure { failed++ }.getOrNull()
            }
            ui.post {
                if (isDestroyed || isFinishing) return@post
                if (session === target) {
                    pendingAttachments.addAll(files)
                    refreshAttachmentsRow()
                    statusText.text = getString(R.string.attach_batch_result, files.size, failed)
                } else if (files.isNotEmpty()) {
                    target.messages.put(JSONObject().put("role", "user")
                        .put("content", getString(R.string.attach_batch_result, files.size, failed))
                        .put("attachment_paths", JSONArray(files)).put("local_only", true))
                    store.save()
                }
            }
        }.start()
    }

    private fun refreshAttachmentsRow() {
        attachmentsRow.removeAllViews()
        attachmentsRow.visibility = if (pendingAttachments.isEmpty()) View.GONE else View.VISIBLE
        pendingAttachments.take(3).forEachIndexed { index, path ->
            val chip = TextView(this).apply {
                text = "📎 " + Attachments.fileLabel(path).take(28) + "  ✕"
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
        if (pendingAttachments.size > 3) {
            attachmentsRow.addView(chatAction(getString(R.string.attach_batch_count, pendingAttachments.size)) {
                AlertDialog.Builder(this).setTitle(R.string.attach_batch_clear)
                    .setPositiveButton(android.R.string.ok) { _, _ ->
                        pendingAttachments.clear()
                        refreshAttachmentsRow()
                    }
                    .setNegativeButton(android.R.string.cancel, null).show()
            })
        }
    }

    // ---------- Голосовой ввод ----------

    private fun showVoiceCall() {
        if (voiceCall) {
            endVoiceCall()
            return
        }
        if (busy) return
        if (!localMode || localModelPath?.let { java.io.File(it).isFile } != true ||
            inputText.text.isNotBlank() || pendingAttachments.isNotEmpty()) {
            Toast.makeText(this, R.string.voice_call_requires_local, Toast.LENGTH_LONG).show()
            return
        }
        AlertDialog.Builder(this).setTitle(R.string.voice_call)
            .setMessage(R.string.voice_call_intro)
            .setNegativeButton(android.R.string.cancel, null)
            .setPositiveButton(R.string.voice_call_start) { _, _ ->
                voiceCall = true
                voiceSequence++
                micButton.contentDescription = getString(R.string.voice_call_stop)
                toggleVoice()
            }.show()
    }

    private fun endVoiceCall() {
        voiceCall = false
        voiceSequence++
        recognizer?.cancel()
        speaker?.stop()
        listening = false
        micButton.contentDescription = getString(R.string.command_voice_mic)
        if (!busy) refreshModeUi()
    }

    private fun readAloud(raw: String, resume: Boolean = false) {
        val phrase = renderAnswer(raw).toString().lines()
            .filterNot { it.trim().startsWith('/') || java.io.File(it.trim()).isAbsolute }
            .joinToString("\n").trim().take(3500)
        if (phrase.isBlank()) {
            if (resume) endVoiceCall()
            return
        }
        val ticket = (++voiceSequence).toString()
        fun speak() {
            if (ticket != voiceSequence.toString() || isDestroyed || isFinishing) return
            val engine = speaker
            if (engine == null || !speakerReady) {
                if (resume) endVoiceCall()
                Toast.makeText(this, R.string.voice_unavailable, Toast.LENGTH_SHORT).show()
                return
            }
            val russian = Regex("[А-Яа-яЁё]").containsMatchIn(phrase)
            engine.language = if (russian) java.util.Locale("ru", "RU") else java.util.Locale.ENGLISH
            engine.setOnUtteranceProgressListener(object : android.speech.tts.UtteranceProgressListener() {
                override fun onStart(id: String?) {}
                override fun onDone(id: String?) {
                    if (resume) ui.postDelayed({
                        if (voiceCall && id == voiceSequence.toString() && !busy) startVoice()
                    }, 350)
                }
                override fun onError(id: String?) {
                    if (resume) ui.post { if (id == voiceSequence.toString()) endVoiceCall() }
                }
            })
            if (engine.speak(phrase, android.speech.tts.TextToSpeech.QUEUE_FLUSH, null, ticket) < 0 && resume) endVoiceCall()
        }
        if (speaker == null) {
            speaker = android.speech.tts.TextToSpeech(this) { result ->
                ui.post {
                    speakerReady = result == android.speech.tts.TextToSpeech.SUCCESS
                    if (!speakerReady) { speaker?.shutdown(); speaker = null }
                    speak()
                }
            }
        } else speak()
    }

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
            if (voiceCall) endVoiceCall()
            Toast.makeText(this, R.string.mic_permission, Toast.LENGTH_SHORT).show()
        }
    }

    private fun startVoice() {
        if (!SpeechRecognizer.isRecognitionAvailable(this)) {
            if (voiceCall) endVoiceCall()
            Toast.makeText(this, R.string.voice_unavailable, Toast.LENGTH_SHORT).show()
            return
        }
        if (recognizer == null) recognizer = SpeechRecognizer.createSpeechRecognizer(this)
        val intent = Intent(RecognizerIntent.ACTION_RECOGNIZE_SPEECH).apply {
            putExtra(RecognizerIntent.EXTRA_LANGUAGE_MODEL, RecognizerIntent.LANGUAGE_MODEL_FREE_FORM)
            putExtra(RecognizerIntent.EXTRA_LANGUAGE, "ru-RU")
            putExtra(RecognizerIntent.EXTRA_PARTIAL_RESULTS, !voiceCall)
            if (voiceCall) putExtra(RecognizerIntent.EXTRA_PREFER_OFFLINE, true)
        }
        recognizer?.setRecognitionListener(object : RecognitionListener {
            override fun onResults(results: Bundle) {
                val text = results.getStringArrayList(SpeechRecognizer.RESULTS_RECOGNITION)?.firstOrNull()
                stopVoiceUi()
                if (voiceCall && !text.isNullOrBlank() && !busy && inputText.text.isBlank() && pendingAttachments.isEmpty()) {
                    inputText.setText(text)
                    sendLocalMessage()
                } else if (voiceCall) endVoiceCall()
                else if (!text.isNullOrBlank()) appendVoiceText(text)
            }
            override fun onPartialResults(partialResults: Bundle) {}
            override fun onError(error: Int) {
                if (voiceCall) endVoiceCall() else stopVoiceUi()
            }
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

    private fun renderAnswer(rawText: String): CharSequence {
        val text = rawText.replace(Regex("""(?iu)^\s*(?:(?:ах|ох|ой|эх|ah|oh|oops)[!,.…]+\s*)+"""), "")
        val sb = android.text.SpannableStringBuilder()
        val hidden = Regex("<(think|work_note)>([\\s\\S]*?)(?:</\\1>|$)", RegexOption.IGNORE_CASE)
        sb.append(hidden.replace(text, "").trim())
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
        if (tools.isEmpty() && changes.isEmpty()) return@buildString
        append("\n\n<work_note>")
        if (tools.isNotEmpty()) append(getString(R.string.work_summary))
            .append(":\n").append(tools.mapIndexed { index, tool -> "${index + 1}. $tool" }.joinToString("\n"))
        if (changes.isNotEmpty()) {
            if (tools.isNotEmpty()) append("\n\n")
            append(getString(R.string.file_changes)).append(":\n").append(changes.joinToString("\n"))
        }
        append("</work_note>")
    }

    private fun applyPluginTheme() {
        val palette = PluginTools.generatedTheme()
        fun color(id: Int) = ContextCompat.getColor(this, id)
        fun element(key: String) = palette?.elements?.get(key)?.color
        val background = element("background") ?: palette?.background ?: color(R.color.dimobox_base)
        val surface = element("composer") ?: palette?.surface ?: color(R.color.dimobox_surface)
        val accent = element("send") ?: palette?.accent ?: baseAccent()
        val media = palette?.media?.let { runCatching { ThemeStudio.validateMedia(it, video = true) }.getOrNull() }
        applyBackdrop(media)
        findViewById<View>(R.id.chatRoot).setBackgroundColor(if (activeBackdrop != null) android.graphics.Color.TRANSPARENT else background)
        val foreground = element("text") ?: if (activeBackdrop != null) color(R.color.dimobox_text)
            else palette?.let { ThemeStudio.readableOn(background) } ?: color(R.color.dimobox_text)
        val toolbar = element("toolbar")
        findViewById<View>(R.id.chatToolbar).setBackgroundColor(toolbar ?: android.graphics.Color.TRANSPARENT)
        val toolbarText = toolbar?.let(ThemeStudio::readableOn) ?: foreground
        for ((key, id) in listOf("history" to R.id.historyPane, "workspace" to R.id.workspacePane)) {
            findViewById<View>(id).setBackgroundColor(element(key) ?: palette?.surface ?: color(R.color.dimobox_sidebar))
        }
        val composer = findViewById<View>(R.id.composerCard)
        composer.backgroundTintList = palette?.let { android.content.res.ColorStateList.valueOf(surface) }
        val surfaceText = composerTextColor()
        sendButton.backgroundTintList = android.content.res.ColorStateList.valueOf(accent)
        setSendState(stopping = busy)
        applyThemeIcon(sessionsButton, "sessions", R.drawable.ic_chat_history, toolbarText, palette)
        applyThemeIcon(newChatButton, "newChat", R.drawable.ic_chat_new, toolbarText, palette)
        applyThemeIcon(settingsButton, "settings", R.drawable.ic_chat_settings, toolbarText, palette)
        applyThemeIcon(attachButton, "attach", R.drawable.ic_chat_attach, surfaceText, palette)
        applyThemeIcon(micButton, "mic", R.drawable.ic_chat_voice, surfaceText, palette)
        applyThemeIcon(findViewById(R.id.quickActionsButton), "actions", R.drawable.ic_chat_actions, surfaceText, palette)
        for (id in listOf(R.id.chatBrand, R.id.chatWelcomeTitle)) findViewById<TextView>(id).setTextColor(foreground)
        inputText.setTextColor(surfaceText)
        inputText.setHintTextColor(if (palette != null) surfaceText else color(R.color.dimobox_muted))
        statusText.setTextColor(if (palette != null) foreground else color(R.color.dimobox_muted))
        for (i in 0 until chatContainer.childCount) {
            styleChatBubble(chatContainer.getChildAt(i) as LinearLayout, palette)
        }
        refreshInternetButton()
        refreshSidePanels()
    }

    private fun applyBackdrop(path: String?) {
        if (path == activeBackdrop) return
        val image = findViewById<ImageView>(R.id.themeBackgroundImage)
        val video = findViewById<android.widget.VideoView>(R.id.themeBackgroundVideo)
        val shade = findViewById<View>(R.id.themeBackgroundShade)
        video.stopPlayback()
        image.setImageDrawable(null)
        image.visibility = View.GONE
        video.visibility = View.GONE
        shade.visibility = View.GONE
        activeBackdrop = path
        if (path == null) return
        if (java.io.File(path).extension.lowercase() in ThemeStudio.videoExtensions) {
            video.visibility = View.VISIBLE
            video.setOnPreparedListener { it.isLooping = true; it.setVolume(0f, 0f) }
            video.setOnErrorListener { _, _, _ ->
                if (activeBackdrop == path) {
                    applyBackdrop(null)
                    findViewById<View>(R.id.chatRoot).setBackgroundResource(R.color.dimobox_base)
                }
                true
            }
            video.setVideoPath(path)
            video.start()
        } else {
            val bitmap = decodeThemeBitmap(path, 1600)
            if (bitmap == null) {
                activeBackdrop = null
                return
            }
            image.setImageBitmap(bitmap)
            image.visibility = View.VISIBLE
        }
        shade.visibility = View.VISIBLE
    }

    private fun decodeThemeBitmap(path: String, edge: Int): android.graphics.Bitmap? {
        val options = BitmapFactory.Options().apply { inJustDecodeBounds = true }
        BitmapFactory.decodeFile(path, options)
        options.inSampleSize = 1
        while (maxOf(options.outWidth, options.outHeight) / options.inSampleSize > edge * 2) {
            options.inSampleSize *= 2
        }
        options.inJustDecodeBounds = false
        return BitmapFactory.decodeFile(path, options)
    }

    private fun applyThemeIcon(button: ImageButton, slot: String, fallback: Int, tint: Int, palette: ThemeStudio.Palette?) {
        val style = palette?.elements?.get(slot)
        val image = style?.image?.let { decodeThemeBitmap(it, 96) }
        button.clearColorFilter()
        if (image != null) {
            button.imageTintList = null
            button.setImageBitmap(image)
            button.scaleType = ImageView.ScaleType.FIT_CENTER
            val pad = (9 * resources.displayMetrics.density).toInt()
            button.setPadding(pad, pad, pad, pad)
        } else {
            button.setImageResource(fallback)
            button.imageTintList = android.content.res.ColorStateList.valueOf(
                if (slot == "send") tint else style?.color ?: tint)
            button.scaleType = ImageView.ScaleType.CENTER
            button.setPadding(0, 0, 0, 0)
        }
    }

    private fun styleChatBubble(row: LinearLayout, palette: ThemeStudio.Palette?) {
        val isUser = (row.gravity and Gravity.RELATIVE_HORIZONTAL_GRAVITY_MASK) == Gravity.END
        val bubble = row.findViewById<View>(R.id.bubble)
        val text = row.findViewById<TextView>(R.id.messageText)
        val fill = palette?.elements?.get(if (isUser) "user" else "assistant")?.color
            ?: palette?.let { if (isUser) it.accent else it.surface }
            ?: if (isUser && usesBlueAccent()) 0xff233e62.toInt() else null
        if (isUser || fill != null) {
            bubble.setBackgroundResource(if (isUser) R.drawable.bg_bubble_user else R.drawable.bg_bubble_assistant)
        } else {
            bubble.background = null
        }
        bubble.backgroundTintList = fill?.let { android.content.res.ColorStateList.valueOf(it) }
        text.setTextColor(palette?.elements?.get("text")?.color ?: fill?.let(ThemeStudio::readableOn)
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
        row.gravity = if (isUser) Gravity.END else Gravity.START
        if (isUser) {
            row.setPaddingRelative((36 * resources.displayMetrics.density).toInt(), 0, 0, 0)
        } else {
            val line = (4 * resources.displayMetrics.density).toInt()
            view.setPaddingRelative(line, view.paddingTop, line, view.paddingBottom)
        }
        styleChatBubble(row, PluginTools.generatedTheme())
        if (imagePath != null && java.io.File(imagePath).exists()) {
            val opts = BitmapFactory.Options().apply { inSampleSize = 4 }
            imageView.setImageBitmap(BitmapFactory.decodeFile(imagePath, opts))
            imageView.visibility = View.VISIBLE
            imageView.setOnClickListener { openFile(imagePath) }
        }
        attachMedia(row, bubble, view, text)
        if (!isUser) {
            attachWorkDetails(bubble, text)
            attachCommandHints(bubble, text)
        }
        view.setOnLongClickListener {
            showMessageMenu(view)
            true
        }
        chatContainer.addView(row)
        findViewById<View>(R.id.chatWelcome).visibility = View.GONE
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
        for (path in files + images) addFileCard(bubble, path)
    }

    /** Дорисовывает медиа в пузырь ассистента после завершения потоковой генерации. */
    private fun finalizeAssistantMedia(view: TextView?) {
        if (view == null) return
        val raw = (view.tag as? String) ?: return
        val row = view.parent?.parent as? LinearLayout ?: return
        val bubble = view.parent as? LinearLayout ?: return
        attachMedia(row, bubble, view, raw)
        attachWorkDetails(bubble, raw)
        attachCommandHints(bubble, raw)
    }

    private fun attachWorkDetails(bubble: LinearLayout, raw: String) {
        val notes = Regex("<work_note>([\\s\\S]*?)</work_note>", RegexOption.IGNORE_CASE)
            .findAll(raw).map { it.groupValues[1].trim() }.filter { it.isNotEmpty() }.toList()
        if (notes.isEmpty()) return
        val color = ContextCompat.getColor(this, R.color.dimobox_muted)
        val details = TextView(this).apply {
            text = notes.joinToString("\n\n")
            textSize = 12f
            setTextColor(color)
            setTextIsSelectable(true)
            visibility = View.GONE
        }
        val toggle = TextView(this).apply {
            textSize = 13f
            text = getString(R.string.work_summary) + " ▸"
            minHeight = (44 * resources.displayMetrics.density).toInt()
            gravity = Gravity.CENTER_VERTICAL
            setTextColor(color)
            isFocusable = true
            setOnClickListener {
                val expanded = details.visibility != View.VISIBLE
                details.visibility = if (expanded) View.VISIBLE else View.GONE
                text = getString(R.string.work_summary) + if (expanded) " ▾" else " ▸"
            }
        }
        bubble.addView(toggle)
        bubble.addView(details)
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
        runCatching {
            val file = FileTools.artifact(path)
            saveSource = file.absolutePath
            saveDocument.launch(Intent(Intent.ACTION_CREATE_DOCUMENT).apply {
                type = mimeOf(path).takeUnless { it == "*/*" } ?: "application/octet-stream"
                addCategory(Intent.CATEGORY_OPENABLE)
                putExtra(Intent.EXTRA_TITLE, file.name)
            })
        }.onFailure { Toast.makeText(this, it.localizedMessage, Toast.LENGTH_SHORT).show() }
    }

    private fun storeDeliveries(message: JSONObject, deliveries: FileTools.Deliveries): JSONObject {
        if (deliveries.files.isNotEmpty()) message.put("files", JSONArray(deliveries.files))
        deliveries.release?.let { message.put("release", it.json()) }
        return message
    }

    private fun attachDeliveries(answer: TextView, message: JSONObject) {
        val bubble = answer.parent as LinearLayout
        val files = message.optJSONArray("files")
        for (index in 0 until (files?.length() ?: 0)) {
            addFileCard(bubble, files!!.getString(index))
        }
        message.optJSONObject("release")?.let { proposal ->
            val cached = runCatching { PhoneBuildTools.release(proposal) }.getOrNull() ?: return@let
            bubble.addView(chatAction(getString(R.string.github_release_action)) { confirmRelease(cached) },
                LinearLayout.LayoutParams(-2, -2))
        }
    }

    private fun addFileCard(bubble: LinearLayout, path: String) {
        val file = runCatching { FileTools.artifact(path) }.getOrNull() ?: return
        val canonical = file.absolutePath
        if ((0 until bubble.childCount).any { bubble.getChildAt(it).tag == canonical }) return
        val card = LinearLayout(this).apply {
            tag = canonical
            orientation = LinearLayout.VERTICAL
            setBackgroundResource(R.drawable.bg_chat_composer)
            val pad = (10 * resources.displayMetrics.density).toInt()
            setPadding(pad, pad, pad, pad)
            addView(TextView(this@MainActivity).apply {
                text = file.name
                setTextColor(ContextCompat.getColor(this@MainActivity, R.color.dimobox_text))
                textSize = 14f
                setOnClickListener { openFile(canonical) }
            })
            addView(LinearLayout(this@MainActivity).apply {
                addView(chatAction(getString(R.string.file_save_as)) { saveToDownloads(canonical) })
                addView(chatAction(getString(R.string.file_share)) { shareFile(canonical) })
            })
            addView(chatAction(getString(R.string.github_release_action)) { showReleaseForm(canonical) })
        }
        bubble.addView(card, LinearLayout.LayoutParams(-2, -2).apply {
            topMargin = (8 * resources.displayMetrics.density).toInt()
        })
    }

    private fun showReleaseForm(path: String) {
        if (busy) return
        val form = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            val pad = (20 * resources.displayMetrics.density).toInt()
            setPadding(pad, 0, pad, 0)
        }
        val repo = EditText(this).apply { hint = "owner/repo"; setSingleLine() }
        val tag = EditText(this).apply { hint = "v1.0.0"; setSingleLine() }
        form.addView(repo)
        form.addView(tag)
        AlertDialog.Builder(this).setTitle(R.string.github_release_action).setView(form)
            .setNegativeButton(android.R.string.cancel, null)
            .setPositiveButton(android.R.string.ok) { _, _ ->
                runCatching {
                    PhoneBuildTools.release(JSONObject().put("path", path)
                        .put("repo", repo.text.toString()).put("tag", tag.text.toString()))
                }.onSuccess(::confirmRelease)
                    .onFailure { Toast.makeText(this, it.localizedMessage, Toast.LENGTH_LONG).show() }
            }.show()
    }

    private fun confirmRelease(release: PhoneBuildTools.Release) {
        if (busy) return
        if (!session.allowInternet || !session.agentTools.containsAll(listOf("files", "terminal"))) {
            Toast.makeText(this, R.string.github_release_permissions, Toast.LENGTH_LONG).show()
            return
        }
        val filename = java.io.File(release.path).name
        AlertDialog.Builder(this).setTitle(R.string.github_release_action)
            .setMessage(getString(R.string.github_release_confirm, filename, release.repo, release.tag))
            .setNegativeButton(android.R.string.cancel, null)
            .setPositiveButton(R.string.github_release_publish) { _, _ ->
                runArtifactTask(R.string.github_release_progress) {
                    val url = PhoneBuildTools.publish(applicationContext, release)
                    JSONObject().put("content", getString(R.string.github_release_done, url))
                }
            }.show()
    }

    private fun runArtifactTask(status: Int, action: () -> JSONObject) {
        if (busy) return
        busy = true
        sendButton.isEnabled = false
        statusText.setText(status)
        Thread {
            val message = runCatching(action).getOrElse {
                JSONObject().put("content", getString(R.string.file_action_error, it.localizedMessage.orEmpty()))
            }.put("role", "assistant")
            ui.post {
                busy = false
                sendButton.isEnabled = true
                session.messages.put(message)
                store.save()
                attachDeliveries(addBubble(message.optString("content"), false), message)
                refreshModeUi()
                scrollDown()
            }
        }.start()
    }

    /** Долгое нажатие на сообщение: копировать/спросить + действия с файлами. */
    private fun showMessageMenu(anchor: TextView) {
        val raw = (anchor.tag as? String) ?: anchor.text.toString()
        val popup = android.widget.PopupMenu(this, anchor)
        popup.menu.add(0, 1, 0, R.string.menu_copy_text)
        popup.menu.add(0, 2, 1, R.string.menu_ask_model)
        popup.menu.add(0, 3, 2, R.string.voice_read)
        val (images, files) = MediaTools.findMedia(raw)
        val fileActions = HashMap<Int, Pair<String, Int>>()
        var nextId = 10
        for (path in images + files) {
            val name = java.io.File(path).name
            val sub = popup.menu.addSubMenu(0, 0, 2, "📄 $name")
            val actions = listOf(
                R.string.file_open, R.string.file_send, R.string.file_ask,
                R.string.file_copy_path, R.string.file_share, R.string.file_save_as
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
                3 -> { readAloud(raw); true }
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
        imageConnection?.disconnect()
        OllamaApi.cancelActive()
        try { LlamaBridge.nativeCancel() } catch (_: Throwable) {}
    }

    // ---------- Локальный режим (llama.cpp + агент-цикл) ----------

    private fun sendLocalMessage() {
        if (busy) return
        val spokenTurn = voiceCall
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
        val hasAttachments = pendingAttachments.isNotEmpty()
        val allPaths = pendingAttachments.toList()
        val textPaths = pendingAttachments.filterNot(Attachments::isImagePath)
        if (text.isBlank() && textPaths.isNotEmpty()) text = getString(R.string.attachment_default_request)
        pendingAttachments.clear()
        refreshAttachmentsRow()
        if (text.isEmpty() && imagePath == null) return
        if (text.isEmpty()) text = getString(R.string.vision_default_question)

        val userMsg = JSONObject().put("role", "user").put("content", text)
        if (allPaths.isNotEmpty()) userMsg.put("attachment_paths", JSONArray(allPaths))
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
        setSendState(stopping = true)
        assistantBuffer = StringBuilder()
        assistantView = addBubble(getString(R.string.thinking), isUser = false)
        statusText.text = getString(R.string.local_loading)

        val useFastLocal = fastLocal
        val webAllowed = !spokenTurn && session.allowInternet
        val toolPermissions = if (spokenTurn) emptySet() else session.agentTools
        Thread {
            var error: String? = null
            WebTools.beginInternetAccess(webAllowed)
            WebTools.beginToolPermissions(toolPermissions, session.id)
            val toolTrace = mutableListOf<String>()
            FileTools.beginChanges()
            try {
                val started = android.os.SystemClock.elapsedRealtime()
                val memory = android.app.ActivityManager.MemoryInfo()
                getSystemService(android.app.ActivityManager::class.java).getMemoryInfo(memory)
                val modelBytes = java.io.File(modelPath).length()
                val visionBytes = if (imagePath != null && mmprojPath != null) java.io.File(mmprojPath).length() else 0L
                val mib = 1024L * 1024
                val memoryTight = memory.lowMemory || memory.availMem < modelBytes + visionBytes + 768 * mib
                val heavy = modelBytes >= 3500 * mib
                val context = minOf(ctxSize, when {
                    memoryTight -> 1024
                    heavy -> 2048
                    else -> ctxSize
                })
                var attachmentBudget = Attachments.textBudget(context, text.length, imagePath != null)
                var attachmentText = Attachments.textBundle(textPaths, attachmentBudget)
                fun attachmentNote(): String = makeAttachmentNote(textPaths.size, attachmentText, context)
                val cores = Runtime.getRuntime().availableProcessors()
                val threads = cores.coerceIn(1, if (useFastLocal || heavy || memoryTight) 4 else 8)
                android.util.Log.i("DimoboxInference", "weightsMiB=" + modelBytes / mib +
                    ", projectorMiB=" + visionBytes / mib + ", availableMiB=" + memory.availMem / mib +
                    ", context=" + context + ", threads=" + threads)
                if (llmHandle != 0L && loadedContextSize != context) {
                    LlamaBridge.nativeFree(llmHandle)
                    llmHandle = 0L
                    visionReady = false
                }
                if (llmHandle == 0L && !cancelled.get()) {
                    try {
                        llmHandle = LlamaBridge.nativeInit(modelPath, threads, context)
                        check(llmHandle != 0L) { getString(R.string.local_decode_failed) }
                        loadedContextSize = context
                    } finally {
                        android.util.Log.i("DimoboxInference", "loadMs=" + (android.os.SystemClock.elapsedRealtime() - started))
                    }
                }
                if (cancelled.get()) throw java.util.concurrent.CancellationException()
                if (memoryTight) ui.post { statusText.text = getString(R.string.local_memory_pressure, context) }
                if (imagePath != null && mmprojPath != null && !visionReady) {
                    visionReady = LlamaBridge.nativeInitVision(llmHandle, mmprojPath, threads)
                    check(visionReady) { getString(R.string.vision_projector_failed) }
                }
                val template = modelInfo?.template ?: LocalModels.TEMPLATE_CHATML
                val themeRequest = imagePath == null && "plugins" in toolPermissions && PluginTools.isEnabled(ThemeStudio.NAME) &&
                    ThemeStudio.requested(text)
                val quickRequest = imagePath == null && !themeRequest && "plugins" in toolPermissions && PluginTools.isEnabled(QuickActions.NAME) &&
                    QuickActions.requested(text)
                val studyRequest = !spokenTurn && !themeRequest && !quickRequest && StudyTools.request.containsMatchIn(text)
                val structuredPrompt = when {
                    themeRequest -> ThemeStudio.PALETTE_PROMPT
                    quickRequest -> QuickActions.PROPOSAL_PROMPT
                    studyRequest -> StudyTools.instructions
                    else -> null
                }
                val projectData = readProjectContext(text, "files" in toolPermissions)
                var round = 0
                var done = false
                while (!done && round < agentRounds && !cancelled.get()) {
                    round++
                    val useImage = imagePath != null && round == 1
                    val roundBuffer = StringBuilder()
                    ui.post {
                        statusText.text = if (memoryTight) getString(R.string.local_memory_pressure, context)
                            else getString(R.string.local_prefill)
                        assistantView?.text = renderAnswer(activitySummary(toolTrace.toList(), emptyList()))
                    }
                    var lastPreviewAt = -100L
                    val roundStarted = android.os.SystemClock.elapsedRealtime()
                    val tokenCallback = object : LlamaBridge.TokenCallback {
                        override fun onToken(piece: String): Boolean {
                            val previousLength = roundBuffer.length
                            if (previousLength == 0) {
                                android.util.Log.i("DimoboxInference", "firstTokenMs=" +
                                    (android.os.SystemClock.elapsedRealtime() - roundStarted))
                                ui.post { statusText.text = getString(R.string.thinking) }
                            }
                            roundBuffer.append(piece)
                            val stopAt = if (template == LocalModels.TEMPLATE_GEMMA) {
                                GemmaTurnEnd.find(roundBuffer, maxOf(0, previousLength - 16))?.range?.first
                            } else null
                            if (stopAt != null) roundBuffer.setLength(stopAt)
                            val now = android.os.SystemClock.uptimeMillis()
                            if (structuredPrompt == null && (now - lastPreviewAt >= 75 || stopAt != null)) {
                                lastPreviewAt = now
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
                    val shortGreeting = useFastLocal && imagePath == null &&
                        Regex("""(?iu)^\s*(привет|здравствуй|hello|hi|hey|спасибо|thanks)[.!?\s]*$""").matches(text)
                    val recentLimit = if (memoryTight || heavy) 6 else if (useFastLocal && imagePath == null) 12 else 24
                    var historySize = if (structuredPrompt != null || shortGreeting) 1 else minOf(recentLimit, messages.length())
                    if ((useFastLocal || memoryTight || heavy) && imagePath == null && structuredPrompt == null && !shortGreeting) {
                        var budget = if (memoryTight || heavy) 2800 else 6500
                        var count = 0
                        for (index in messages.length() - 1 downTo maxOf(0, messages.length() - historySize)) {
                            val size = messages.getJSONObject(index).optString("content").length
                            if (index != messages.length() - 1 && size > budget) break
                            budget -= size
                            count++
                        }
                        historySize = count.coerceAtLeast(1)
                    }
                    val effectiveHistory = historySize
                    var includeTools = !spokenTurn && structuredPrompt == null && !shortGreeting && template != LocalModels.TEMPLATE_SMOLVLM
                    var retryEmpty = false
                    while (!cancelled.get()) {
                        val instructions = when {
                            spokenTurn -> "Answer conversationally in the user's language in at most two short sentences."
                            shortGreeting -> "Reply briefly and naturally to the user in their language."
                            else -> structuredPrompt
                        }
                        val prompt = LocalModels.buildPrompt(messages, historySize, includeTools,
                            template, useImage, instructions, hasAttachments, projectData, attachmentText.text, userMsg)
                        try {
                            val ok = if (useImage && imagePath != null) {
                                LlamaBridge.nativeGenerateImage(llmHandle, prompt, imagePath, maxTokens, tokenCallback)
                            } else {
                                val limit = when {
                                    spokenTurn -> minOf(maxTokens, 120)
                                    studyRequest -> minOf(maxTokens, 1200)
                                    structuredPrompt != null -> minOf(maxTokens, 384)
                                    shortGreeting -> minOf(maxTokens, 48)
                                    memoryTight || heavy || useFastLocal && imagePath == null -> minOf(maxTokens, 512)
                                    else -> maxTokens
                                }
                                LlamaBridge.nativeGenerate(llmHandle, prompt, limit, tokenCallback)
                            }
                            if (!ok) throw IllegalStateException(getString(R.string.local_decode_failed))
                            if (roundBuffer.isBlank() && !cancelled.get()) {
                                if (!retryEmpty) {
                                    retryEmpty = true
                                    roundBuffer.clear()
                                    continue
                                }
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
                                    historySize = effectiveHistory
                                }
                                textPaths.isNotEmpty() && attachmentBudget > 600 -> {
                                    attachmentBudget = maxOf(600, attachmentBudget / 2)
                                    attachmentText = Attachments.textBundle(textPaths, attachmentBudget)
                                }
                                else -> throw IllegalArgumentException(getString(R.string.local_prompt_too_long, e.message))
                            }
                        }
                    }
                    if (cancelled.get()) break

                    val reply = Regex("(?is)<think>.*?(?:</think>|$)").replace(roundBuffer.toString(), "").trim()
                    var answer = when {
                        themeRequest -> PluginTools.execute(ThemeStudio.plugin.toolName, ThemeStudio.parseReply(reply))
                        quickRequest -> PluginTools.execute(QuickActions.plugin.toolName, QuickActions.parseReply(reply, text))
                        studyRequest -> StudyTools.render(this, reply, imagePath)
                        else -> reply
                    }
                    val call = if (includeTools) LocalModels.parseToolCall(answer) else null
                    if (call == null) {
                        answer += attachmentNote() + activitySummary(toolTrace, FileTools.endChanges())
                        assistantBuffer = StringBuilder(answer)
                    }
                    val turn = JSONObject().put("role", "assistant").put("content", answer)
                    session.messages.put(turn)
                    if (call != null) turn.put("tool_turn", true)
                    store.save()

                    if (call == null || cancelled.get()) {
                        done = true
                    } else {
                        val (toolName, toolArgs) = call
                        ui.post { statusText.text = getString(R.string.tool_working) + toolName }
                        val result = try {
                            WebTools.execute(toolName, toolArgs)
                        } catch (e: Exception) {
                            "Ошибка инструмента: ${e.message}"
                        }
                        toolTrace.add(toolName + " — " + result.lineSequence().firstOrNull().orEmpty().take(240))
                        session.messages.put(JSONObject().put("role", "tool").put("content", result))
                        store.save()
                        ui.post {
                            assistantView?.text = renderAnswer("<work_note>" +
                                getString(R.string.tool_working) + toolName + "</work_note>")
                        }
                    }
                }
            } catch (e: Exception) {
                if (!cancelled.get()) error = e.message ?: e.javaClass.simpleName
            }
            FileTools.endChanges()
            val deliveries = FileTools.takeDeliveries()
            WebTools.endInternetAccess()
            ui.post {
                busy = false
                setSendState(stopping = false)
                val lastView = assistantView
                assistantView = null
                applyPluginTheme()
                refreshQuickActions()
                refreshSidePanels()
                if (spokenTurn && (cancelled.get() || error != null)) endVoiceCall()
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
                            val last = session.messages.optJSONObject(session.messages.length() - 1)
                            if (last != null && last.optString("role") == "assistant") {
                                attachDeliveries(v, storeDeliveries(last, deliveries))
                            }
                        }
                        store.save()
                        refreshModeUi()
                        if (spokenTurn && voiceCall) readAloud(assistantBuffer.toString(), resume = true)
                    }
                }
            }
        }.start()
    }

    private fun sendExactMath(): Boolean {
        if (pendingAttachments.isNotEmpty()) return false
        val text = inputText.text.toString().trim()
        val spec = StudyTools.explicitEquation(text, getString(R.string.equation_title))
            ?: StudyTools.explicitParabola(text, getString(R.string.parabola_vertex))
            ?: StudyTools.explicitGeometry(text, getString(R.string.geometry_title))
            ?: StudyTools.explicitFraction(text, getString(R.string.fractions_title)) ?: return false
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

    private fun attachGameButton(answer: TextView, id: String) {
        val action = chatAction(getString(R.string.game_open_project)) { startActivity(GameActivity.projectIntent(this, id)) }
        val bubble = answer.parent as LinearLayout
        bubble.addView(action, LinearLayout.LayoutParams(-2, -2))
        bubble.addView(chatAction(getString(R.string.apk_build_action)) { buildGameApk(id) },
            LinearLayout.LayoutParams(-2, -2))
    }

    private fun buildGameApk(id: String) {
        if (!session.agentTools.containsAll(listOf("files", "terminal"))) {
            Toast.makeText(this, R.string.apk_build_permissions, Toast.LENGTH_LONG).show()
            return
        }
        buildAndroidProject("games/$id", "$id.apk")
    }

    private fun buildAndroidProject(path: String, filename: String) {
        runArtifactTask(R.string.apk_build_progress) {
            if (path.startsWith("games/")) AndroidGameDev.open(applicationContext, path.substringAfter('/'))
            val apk = PhoneBuildTools.build(applicationContext, path, filename)
            JSONObject().put("content", getString(R.string.apk_project_done, apk.name))
                .put("files", JSONArray(listOf(apk.absolutePath)))
        }
    }

    private fun sendSavedGameApk(): Boolean {
        if (pendingAttachments.isNotEmpty()) return false
        val text = inputText.text.toString().trim()
        val plain = Regex("""(?iu)^(?:/build|(?:собери|скомпилируй)\s+(?:мне\s+)?(?:apk|проект|приложение|игру)|build\s+(?:an?\s+|the\s+)?(?:apk|project|app|game))(?:\s+(?:для\s+игры|for\s+(?:the\s+)?game))?[.!\s]*$""")
        if (!plain.matches(text)) return false
        val game = (session.messages.length() - 1 downTo 0).asSequence()
            .mapNotNull { session.messages.optJSONObject(it) }
            .firstOrNull { it.optString("kind") == "android_game" }
        if (!session.agentTools.containsAll(listOf("files", "terminal"))) {
            Toast.makeText(this, R.string.apk_build_permissions, Toast.LENGTH_LONG).show()
            return true
        }
        session.messages.put(JSONObject().put("role", "user").put("content", text))
        store.save()
        addBubble(text, true)
        inputText.text.clear()
        val gameRequest = text.contains("игр", true) || text.contains("game", true)
        if (game != null && (gameRequest || !ProjectFolder.isSelected(this))) {
            buildGameApk(game.optString("gameId", AndroidGameDev.LEGACY_ID))
        } else if (ProjectFolder.isSelected(this)) {
            buildAndroidProject("@selected", "app-debug.apk")
        } else {
            val message = getString(R.string.apk_select_project)
            session.messages.put(JSONObject().put("role", "assistant").put("content", message))
            store.save()
            addBubble(message, false)
        }
        return true
    }

    private fun sendGameStarter(): Boolean {
        if (pendingAttachments.isNotEmpty() || "plugins" !in session.agentTools ||
            !PluginTools.isEnabled(AndroidGameDev.NAME)) return false
        val text = inputText.text.toString().trim()
        val request = Regex("""(?isu)^(?:(?:пожалуйста|please),?\s*)?(?:создай|сделай|сгенерируй|разработай|create|make|build)\s+.{0,120}(?:игр[уы]|\bgame\b)""")
        if (!request.containsMatchIn(text)) return false
        val project = runCatching { AndroidGameDev.create(this, AndroidGameDev.argumentsFrom(text)) }
            .getOrElse {
                android.widget.Toast.makeText(this, it.localizedMessage, android.widget.Toast.LENGTH_LONG).show()
                return true
            }
        val result = AndroidGameDev.result(this, project)
        session.messages.put(JSONObject().put("role", "user").put("content", text))
            .put(JSONObject().put("role", "assistant").put("content", result).put("kind", "android_game")
                .put("gameId", project.id))
        if (session.title == "Новый чат") session.title = text.take(38)
        store.save()
        addBubble(text, true)
        attachGameButton(addBubble(result, false), project.id)
        inputText.text.clear()
        refreshSidePanels()
        return true
    }

    private fun localChatReply(text: String, reply: String) {
        session.messages.put(JSONObject().put("role", "user").put("content", text).put("local_only", true))
        session.messages.put(JSONObject().put("role", "assistant").put("content", reply).put("local_only", true))
        if (session.title == "Новый чат") session.title = text.take(38)
        store.save()
        inputText.text.clear()
        addBubble(text, true)
        addBubble(reply, false)
        refreshModeUi()
        refreshSidePanels()
    }

    private fun sendChatStatus(): Boolean {
        if (pendingAttachments.isNotEmpty()) return false
        val text = inputText.text.toString().trim()
        val hello = Regex("""(?iu)^(привет|здравствуй(?:те)?|добрый (?:день|вечер)|доброе утро|hi|hello|hey)[\s!.,?…]*$""")
            .matchEntire(text)
        val reply = when {
            hello != null -> if (hello.value.first().lowercaseChar() in 'a'..'z') "Hi! How can I help?" else "Привет! Чем помочь?"
            text.equals("/attachments", true) ||
                Regex("""(?iu)^(?:а\s+)?(?:что (?:там )?за|какое(?: я)? (?:тебе )?(?:отправил[а]?|прикрепил[а]?)?)\s*(?:изображение|фото|картинк[ау])[?!.\s]*$""")
                    .matches(text) -> getString(R.string.current_no_image)
            text.equals("/autopilot-status", true) -> getString(when {
                !PhoneAgentService.isEnabled() -> R.string.autopilot_off
                "phone" !in session.agentTools -> R.string.autopilot_chat_off
                else -> R.string.autopilot_access_ready
            })
            else -> return false
        }
        localChatReply(text, reply)
        return true
    }

    private fun sendAttachmentCatalog(): Boolean {
        if (pendingAttachments.isNotEmpty()) return false
        val text = inputText.text.toString().trim()
        val match = Regex("""(?is)^/attachment-(list|(?:read|use)\s+(.+))$""").matchEntire(text) ?: return false
        val query = match.groupValues[2].trim()
        val reuse = match.groupValues[1].startsWith("use", ignoreCase = true)
        val target = session
        val paths = (0 until target.messages.length()).flatMap { index ->
            val items = target.messages.optJSONObject(index)?.optJSONArray("attachment_paths")
            if (items == null) emptyList() else (0 until items.length()).map { items.optString(it) }
        }.filter { it.isNotBlank() }.distinct()
        val number = query.toIntOrNull()
        val found = if (number != null) listOfNotNull(paths.getOrNull(number-1))
            else paths.filter { Attachments.fileLabel(it).equals(query, ignoreCase = true) }
        if (query.isBlank() || found.size != 1) {
            val answer = when {
                paths.isEmpty() -> getString(R.string.attach_empty_catalog)
                query.isNotBlank() -> getString(R.string.attach_use_index)
                else -> paths.mapIndexed { index, path -> (index + 1).toString() + ". " + Attachments.fileLabel(path) }
                    .joinToString("\n")
            }
            localChatReply(text, answer)
        } else if (reuse) {
            val path = found.single()
            if (!java.io.File(path).isFile) localChatReply(text, getString(R.string.attach_empty_catalog))
            else {
                pendingAttachments.add(path)
                inputText.text.clear()
                refreshAttachmentsRow()
            }
        } else {
            busy = true
            Thread {
                val path = found.single()
                val answer = runCatching {
                    val result = Attachments.excerpt(java.io.File(path), 9000)
                    val note = if (result.partial) "\n" + getString(R.string.attach_excerpt_label) else ""
                    Attachments.fileLabel(path) + "\n" + result.text + note
                }.getOrElse { it.localizedMessage.orEmpty().ifBlank { getString(R.string.attach_empty_catalog) } }
                ui.post {
                    busy = false
                    if (!isDestroyed && !isFinishing && session === target) localChatReply(text, answer)
                }
            }.start()
        }
        return true
    }

    private fun sendProjectCommand(): Boolean {
        val text = inputText.text.toString().trim()
        if (pendingAttachments.isNotEmpty()) return false
        val match = Regex("""(?is)^/project-(files|read\s+(.+))$""").matchEntire(text)
        val requestsList = Regex("""(?iu)(?:\b(?:какие|список|перечисли|покажи|посмотри|просмотри)\b.{0,65}\b(?:файлы|файлов|файлах)\b|\b(?:видишь|доступна|доступен)\b.{0,55}\b(?:папк\w*|файлы|проект)\b|\b(?:list|show|what)\b.{0,55}\bfiles\b)""").containsMatchIn(text) &&
            !Regex("""(?iu)\b(?:содержим\w*|прочитай|открой|проанализируй|измени|создай|удали|read|open|analy[sz]e|edit|delete|create)\b""").containsMatchIn(text)
        if (match == null && !requestsList) return false
        if ("files" !in session.agentTools) {
            localChatReply(text, getString(R.string.project_permission_off))
            return true
        }
        if (!ProjectFolder.isSelected(this)) {
            localChatReply(text, getString(R.string.project_folder_required))
            return true
        }
        val target = session
        val path = match?.groupValues?.get(2).orEmpty().trim()
        busy = true
        statusText.setText(R.string.local_prefill)
        Thread {
            val result = runCatching {
                if (path.isEmpty()) ProjectFolder.list(this, "") else ProjectFolder.readProjectText(this, path)
            }.getOrElse { it.localizedMessage.orEmpty().ifBlank { getString(R.string.project_folder_required) } }
            ui.post {
                busy = false
                if (isFinishing || isDestroyed) return@post
                val reply = result.ifBlank { getString(R.string.project_empty_file) }
                target.messages.put(JSONObject().put("role", "user").put("content", text).put("local_only", true))
                target.messages.put(JSONObject().put("role", "assistant").put("content", reply).put("local_only", true))
                store.save()
                if (session === target) {
                    inputText.text.clear()
                    addBubble(text, true)
                    addBubble(reply, false)
                    refreshModeUi()
                }
            }
        }.start()
        return true
    }

    private fun readProjectContext(question: String, allowed: Boolean): String {
        if (!allowed) return ""
        return runCatching { ProjectFolder.projectContext(this, question) }.getOrElse {
            android.util.Log.w("DimoboxProject", "Unable to read selected project: " + it.javaClass.simpleName)
            ""
        }
    }

    private fun sendImageCommand(): Boolean {
        val text = inputText.text.toString().trim()
        val configuration = Regex("""(?i)^/image-server\s+(\S+)\s+(\S+)$""").matchEntire(text)
        if (configuration != null) {
            val (address, model) = configuration.destructured
            val url = runCatching { java.net.URL(address) }.getOrNull()
            if (url == null || url.protocol !in listOf("http", "https") || !url.userInfo.isNullOrEmpty()) {
                statusText.setText(R.string.image_server_help)
                return true
            }
            prefs.edit().putString("image_endpoint", url.toExternalForm()).putString("image_model", model).apply()
            inputText.text.clear()
            statusText.setText(R.string.image_server_saved)
            return true
        }
        val match = Regex("""(?isu)^(?:/image\s+|(?:сгенерируй|создай)\s+(?:изображение|картинку|иллюстрацию)\s*[:—-]?\s+|generate\s+(?:an?\s+)?(?:image|picture)\s*[:—-]?\s+)(.+)$""")
            .matchEntire(text) ?: return false
        val endpoint = prefs.getString("image_endpoint", null)
        val model = prefs.getString("image_model", null)
        if (endpoint == null || model == null || pendingAttachments.isNotEmpty()) {
            statusText.setText(R.string.image_server_help)
            return true
        }
        val target = session
        target.messages.put(JSONObject().put("role", "user").put("content", text))
        if (target.title == "Новый чат") target.title = text.take(38)
        store.save()
        addBubble(text, true)
        inputText.text.clear()
        val bubble = addBubble(getString(R.string.thinking), false)
        busy = true
        cancelled.set(false)
        setSendState(stopping = true)
        Thread {
            val result = runCatching {
                val connection = java.net.URL(endpoint).openConnection() as java.net.HttpURLConnection
                imageConnection = connection
                try {
                    connection.instanceFollowRedirects = false
                    connection.connectTimeout = 10000
                    connection.readTimeout = 180000
                    connection.requestMethod = "POST"
                    connection.doOutput = true
                    connection.setRequestProperty("Content-Type", "application/json; charset=utf-8")
                    val request = JSONObject().put("model", model).put("prompt", match.groupValues[1])
                    connection.outputStream.use { it.write(request.toString().toByteArray(Charsets.UTF_8)) }
                    check(connection.responseCode in 200..299) { "HTTP " + connection.responseCode }
                    val json = connection.inputStream.use { stream ->
                        val output = java.io.ByteArrayOutputStream()
                        val buffer = ByteArray(16384)
                        while (!cancelled.get()) {
                            val count = stream.read(buffer)
                            if (count < 0) break
                            check(output.size() + count <= 24 * 1024 * 1024)
                            output.write(buffer, 0, count)
                        }
                        check(!cancelled.get())
                        JSONObject(output.toString("UTF-8"))
                    }
                    val image = android.util.Base64.decode(json.getJSONArray("data").getJSONObject(0).getString("b64_json"),
                        android.util.Base64.DEFAULT)
                    val bitmap = requireNotNull(BitmapFactory.decodeByteArray(image, 0, image.size))
                    try {
                        val folder = java.io.File(getExternalFilesDir(null) ?: filesDir, "generated-images").apply { mkdirs() }
                        val file = java.io.File(folder, java.util.UUID.randomUUID().toString() + ".png")
                        file.outputStream().use { check(bitmap.compress(android.graphics.Bitmap.CompressFormat.PNG, 100, it)) }
                        file
                    } finally { bitmap.recycle() }
                } finally {
                    imageConnection = null
                    connection.disconnect()
                }
            }
            ui.post {
                busy = false
                setSendState(stopping = false)
                val file = result.getOrNull()
                val answer = when {
                    cancelled.get() -> getString(R.string.stopped)
                    file != null -> getString(R.string.image_ready) + "\n" + file.absolutePath +
                        "\n<work_note>" + getString(R.string.image_saved_note) + "</work_note>"
                    else -> getString(R.string.image_server_error) + " " + result.exceptionOrNull()?.localizedMessage.orEmpty()
                }
                bubble.tag = answer
                bubble.text = renderAnswer(answer)
                finalizeAssistantMedia(bubble)
                target.messages.put(JSONObject().put("role", "assistant").put("content", answer))
                store.save()
            }
        }.start()
        return true
    }

    private fun makeAttachmentNote(total: Int, bundle: Attachments.TextBundle, context: Int): String {
        if (total == 0) return ""
        val note = getString(R.string.attachment_context_note, total, bundle.partial, bundle.unreadable, context)
        return "\n\n<work_note>" + note + "</work_note>"
    }

    private fun sendMessage() {
        if (!busy && inputText.text.toString().trim() == "/sandbox") {
            if ("terminal" !in session.agentTools) {
                statusText.setText(R.string.apk_build_permissions)
                return
            }
            val chatId = session.id
            inputText.text.clear()
            runArtifactTask(R.string.sandbox_checking) {
                IsolatedWorkspace.execute(applicationContext, JSONObject().put("operation", "status"), chatId)
                JSONObject().put("content", getString(R.string.sandbox_ready))
            }
            return
        }
        if (busy || sendChatStatus() || sendAttachmentCatalog() || sendProjectCommand() || sendImageCommand() || sendSavedGameApk() || sendExactMath() || sendGameStarter()) return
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
        val allPaths = pendingAttachments.toList()
        val textPaths = pendingAttachments.filterNot(Attachments::isImagePath)
        if (text.isBlank() && textPaths.isNotEmpty()) text = getString(R.string.attachment_default_request)
        pendingAttachments.clear()
        refreshAttachmentsRow()

        val userMsg = JSONObject().put("role", "user").put("content", text)
        if (allPaths.isNotEmpty()) userMsg.put("attachment_paths", JSONArray(allPaths))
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
        setSendState(stopping = true)
        assistantBuffer = StringBuilder()
        assistantView = addBubble(getString(R.string.thinking), isUser = false)
        statusText.text = getString(R.string.thinking)

        val base = serverUrl
        val remoteContext = ctxSize
        val studyRequest = StudyTools.request.containsMatchIn(text)
        val history = (0 until session.messages.length()).map { session.messages.getJSONObject(it) }
        val webAllowed = session.allowInternet
        val toolPermissions = session.agentTools
        Thread {
            var error: String? = null
            WebTools.beginInternetAccess(webAllowed)
            WebTools.beginToolPermissions(toolPermissions, session.id)
            val toolTrace = mutableListOf<String>()
            FileTools.beginChanges()
            val attachmentText = Attachments.textBundle(textPaths,
                Attachments.textBudget(remoteContext, text.length, imagePaths.isNotEmpty()))
            try {
                val requestMessages = JSONArray()
                requestMessages.put(
                    JSONObject().put("role", "system").put(
                        "content",
                        if (studyRequest) StudyTools.instructions
                        else (if (imagePaths.isEmpty()) "You are Dimobox. Reply in the user’s language." else LocalModels.IMAGE_ASSISTANT) +
                            PluginTools.systemPromptAdditions()
                    )
                )
                if (imagePaths.isEmpty() && !studyRequest) {
                    val system = requestMessages.getJSONObject(0)
                    system.put("content", system.getString("content") + "\n\n" + Attachments.NO_CURRENT_FILES)
                }
                val recentHistory = history.takeLast(16)
                var remainingHistory = remoteContext.coerceAtLeast(512)
                val contextHistory = recentHistory.dropLast(1).asReversed().takeWhile { turn ->
                    remainingHistory -= turn.optString("content").length
                    remainingHistory >= 0
                }.asReversed() + recentHistory.last()
                for (m in contextHistory) {
                    val role = m.optString("role")
                    if (role != "user" && role != "assistant") continue
                    if (m.optBoolean("local_only")) continue
                    if (m !== history.last()) {
                        requestMessages.put(JSONObject().put("role", role).put("content", m.optString("content")))
                        continue
                    }
                    requestMessages.put(try { Attachments.toApiMessage(m) } catch (e: Exception) {
                        JSONObject().put("role", role).put("content", m.optString("content"))
                    })
                }

                val current = requestMessages.getJSONObject(requestMessages.length() - 1)
                if (attachmentText.text.isNotBlank()) current.put("content", current.optString("content") + attachmentText.text)
                val projectData = readProjectContext(text, "files" in toolPermissions)
                if (projectData.isNotBlank()) {
                    val last = requestMessages.getJSONObject(requestMessages.length() - 1)
                    last.put("content", last.optString("content") + "\n\n[Selected project data]\n" + projectData)
                }

                if (imagePaths.isNotEmpty() &&
                    requestMessages.optJSONObject(requestMessages.length() - 1)?.optJSONArray("images")?.length() != imagePaths.size) {
                    throw IllegalArgumentException(getString(R.string.vision_read_failed))
                }
                OllamaApi.chatWithTools(base, model, requestMessages, !studyRequest, remoteContext, cancelled,
                    onDelta = { delta ->
                        assistantBuffer.append(delta)
                        if (!studyRequest) ui.post {
                            assistantView?.text = renderAnswer(MediaTools.mathToUnicode(assistantBuffer.toString()))
                            scrollDown()
                        }
                    },
                    onTool = { name, result ->
                        if (result == null) ui.post { statusText.text = getString(R.string.tool_working) + name }
                        else {
                            val summary = result.lineSequence().firstOrNull().orEmpty().take(240)
                                .replace('<', '‹').replace('>', '›')
                            toolTrace.add("$name — $summary")
                        }
                    })
                if (studyRequest && !cancelled.get()) {
                    assistantBuffer = StringBuilder(StudyTools.render(this, assistantBuffer.toString(), imagePaths.firstOrNull()))
                }
            } catch (_: VisionUnsupportedException) {
                if (!cancelled.get()) error = getString(R.string.vision_server_missing)
            } catch (e: Exception) {
                if (!cancelled.get()) error = e.message ?: e.javaClass.simpleName
            }
            val answer = assistantBuffer.toString() +
                makeAttachmentNote(textPaths.size, attachmentText, remoteContext) + activitySummary(toolTrace, FileTools.endChanges())
            val deliveries = FileTools.takeDeliveries()
            WebTools.endInternetAccess()
            ui.post {
                busy = false
                setSendState(stopping = false)
                val lastView = assistantView
                assistantView = null
                applyPluginTheme()
                refreshQuickActions()
                refreshSidePanels()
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
                        val message = storeDeliveries(JSONObject().put("role", "assistant").put("content", answer), deliveries)
                        session.messages.put(message)
                        lastView?.let { attachDeliveries(it, message) }
                        store.save()
                        statusText.text = getString(R.string.empty_chat)
                    }
                }
            }
        }.start()
    }
}
