package com.dimobox.ollama

import android.content.Context
import android.content.Intent
import android.os.Bundle
import android.view.ViewGroup
import android.webkit.WebView
import android.widget.ArrayAdapter
import android.widget.Button
import android.widget.EditText
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.Spinner
import android.widget.TextView
import android.widget.Toast
import androidx.activity.result.contract.ActivityResultContracts
import androidx.appcompat.app.AlertDialog
import androidx.appcompat.app.AppCompatActivity

class GameActivity : AppCompatActivity() {
    private var game: WebView? = null
    private var currentProject: AndroidGameDev.Project? = null
    private var exportId: String? = null

    private val exportSource = registerForActivityResult(ActivityResultContracts.CreateDocument("application/zip")) { uri ->
        val id = exportId
        exportId = null
        if (uri != null && id != null) Thread {
            val result = runCatching {
                val project = AndroidGameDev.open(this, id)
                val destination = contentResolver.openOutputStream(uri) ?: error("Cannot open destination")
                destination.use { AndroidGameDev.export(project, it) }
            }
            runOnUiThread { toast(if (result.isSuccess) "$id.zip" else result.exceptionOrNull()?.localizedMessage) }
        }.start()
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        exportId = savedInstanceState?.getString("export")
        val id = if (savedInstanceState != null) savedInstanceState.getString("project")
            else intent.getStringExtra(AndroidGameDev.EXTRA_PROJECT)
        if (id == null) showLibrary() else open(id)
    }

    private fun showLibrary() {
        disposeWebView()
        currentProject = null
        title = getString(R.string.games_button)
        val padding = (20 * resources.displayMetrics.density).toInt()
        val list = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(padding, padding, padding, padding)
            addView(TextView(this@GameActivity).apply {
                setText(R.string.game_library)
                textSize = 24f
            })
            addView(Button(this@GameActivity).apply {
                setText(R.string.game_new)
                setOnClickListener { showNewProject() }
            })
            for (project in AndroidGameDev.projects(this@GameActivity)) {
                addView(Button(this@GameActivity).apply {
                    text = project.title
                    setOnClickListener { open(project.id) }
                })
            }
            addView(Button(this@GameActivity).apply {
                setText(R.string.game_legacy_title)
                setOnClickListener { open(AndroidGameDev.LEGACY_ID) }
            })
        }
        setContentView(ScrollView(this).apply { addView(list) })
    }

    private fun showNewProject() {
        val padding = (20 * resources.displayMetrics.density).toInt()
        val form = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(padding, 0, padding, 0)
        }
        val name = EditText(this).apply {
            setHint(R.string.game_name)
            setSingleLine()
            filters = arrayOf(android.text.InputFilter.LengthFilter(60))
        }
        form.addView(name)
        fun choices(label: Int, items: List<AndroidGameDev.Choice>): Spinner {
            val picker = Spinner(this).apply {
                id = android.view.View.generateViewId()
                adapter = ArrayAdapter(this@GameActivity, android.R.layout.simple_spinner_item,
                    items.map { it.label(this@GameActivity) }).apply {
                    setDropDownViewResource(android.R.layout.simple_spinner_dropdown_item)
                }
            }
            form.addView(TextView(this).apply {
                setText(label)
                labelFor = picker.id
            })
            form.addView(picker)
            return picker
        }
        val modes = choices(R.string.game_mode, AndroidGameDev.modes)
        val themes = choices(R.string.game_theme, AndroidGameDev.themes)
        AlertDialog.Builder(this).setTitle(R.string.game_new).setView(form)
            .setNegativeButton(android.R.string.cancel, null)
            .setPositiveButton(R.string.game_create) { _, _ ->
                runCatching {
                    val args = org.json.JSONObject()
                        .put("title", name.text.toString())
                        .put("mode", AndroidGameDev.modes[modes.selectedItemPosition].id)
                        .put("theme", AndroidGameDev.themes[themes.selectedItemPosition].id)
                    open(AndroidGameDev.create(this, args).id)
                }.onFailure { toast(it.localizedMessage) }
            }.show()
    }

    private fun open(id: String) {
        try {
            val project = AndroidGameDev.open(this, id)
            require(project.source.length() <= 2 * 1024 * 1024) { getString(R.string.game_source_too_large) }
            val html = project.source.readText()
            disposeWebView()
            currentProject = project
            title = project.title
            val preview = WebView(this).apply {
                settings.javaScriptEnabled = true
                settings.blockNetworkLoads = true
                settings.allowFileAccess = false
                settings.allowContentAccess = false
                webViewClient = object : android.webkit.WebViewClient() {
                    override fun shouldOverrideUrlLoading(view: WebView, request: android.webkit.WebResourceRequest) = true
                }
            }
            game = preview
            val bar = LinearLayout(this).apply {
                addView(Button(this@GameActivity).apply {
                    setText(R.string.games_button)
                    setOnClickListener { showLibrary() }
                })
                addView(Button(this@GameActivity).apply {
                    setText(R.string.game_export_project)
                    setOnClickListener {
                        exportId = id
                        exportSource.launch("$id.zip")
                    }
                })
            }
            setContentView(LinearLayout(this).apply {
                orientation = LinearLayout.VERTICAL
                addView(bar)
                addView(preview, LinearLayout.LayoutParams(-1, 0, 1f))
            })
            preview.loadDataWithBaseURL(null, html, "text/html", "UTF-8", null)
        } catch (e: Exception) {
            toast(e.localizedMessage)
            showLibrary()
        }
    }

    private fun toast(text: String?) {
        if (!text.isNullOrBlank()) Toast.makeText(this, text, Toast.LENGTH_LONG).show()
    }

    override fun onSaveInstanceState(outState: Bundle) {
        outState.putString("project", currentProject?.id)
        outState.putString("export", exportId)
        super.onSaveInstanceState(outState)
    }

    private fun disposeWebView() {
        game?.let {
            (it.parent as? ViewGroup)?.removeView(it)
            it.destroy()
        }
        game = null
    }

    override fun onDestroy() {
        disposeWebView()
        super.onDestroy()
    }

    companion object {
        fun projectIntent(context: Context, id: String) =
            Intent(context, GameActivity::class.java).putExtra(AndroidGameDev.EXTRA_PROJECT, id)
    }
}
