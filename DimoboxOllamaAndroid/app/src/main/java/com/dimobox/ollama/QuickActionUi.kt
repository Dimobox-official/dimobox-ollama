package com.dimobox.ollama

import android.app.AlertDialog
import android.content.Intent
import android.net.Uri
import android.os.Bundle
import android.widget.EditText
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.Toast
import androidx.activity.result.contract.ActivityResultContracts
import org.json.JSONObject
import java.io.File

class QuickActionUi(private val activity: MainActivity) {
    private fun label(id: Int): String =
        PluginTools.translate(activity.resources.getResourceEntryName(id), activity.getString(id))
    private fun text(key: String, ru: String, en: String): String =
        PluginTools.translate(key, if (activity.resources.configuration.locales[0].language == "ru") ru else en)

    var onChanged: (() -> Unit)? = null

    private var staged: File? = null
    private var staging = false
    private val savePicker = activity.registerForActivityResult(ActivityResultContracts.CreateDocument("application/octet-stream")) { uri ->
        val file = staged
        staged = null
        if (file != null) {
            if (uri == null) file.delete()
            else Thread {
                val result = runCatching {
                    val resolver = activity.contentResolver
                    val output = resolver.openOutputStream(uri, "wt") ?: error("Не удалось открыть выбранный файл.")
                    output.use { dest -> file.inputStream().use { it.copyTo(dest) } }
                    resolver.query(uri, arrayOf(android.provider.OpenableColumns.DISPLAY_NAME), null, null, null)?.use {
                        if (it.moveToFirst()) it.getString(0) else null
                    } ?: uri.lastPathSegment.orEmpty()
                }
                file.delete()
                activity.runOnUiThread {
                    result.onSuccess { toast("Сохранено: $it") }.onFailure { toastError(it) }
                }
            }.start()
        }
    }

    fun restore(state: Bundle?) {
        val filename = state?.getString("quick_save_staging") ?: return
        if (filename.matches(Regex("quick-save-[0-9]+\\.part"))) {
            staged = File(activity.cacheDir, filename).takeIf { it.isFile }
        }
    }

    fun save(state: Bundle) {
        staged?.let { state.putString("quick_save_staging", it.name) }
    }

    fun show() {
        val proposal = QuickActions.proposal(activity)
        val items = QuickActions.list(activity)
        val labels = items.map { it.title }.toMutableList()
        if (proposal != null) labels.add(0, "Предложение модели: ${proposal.title}")
        val dialog = AlertDialog.Builder(activity).setTitle(label(R.string.quick_actions))
            .setPositiveButton(text("new_action", "Новая кнопка", "New button")) { _, _ -> chooseOperation() }
            .setNeutralButton(label(R.string.quick_action_permissions)) { _, _ -> permissions() }
            .setNegativeButton(android.R.string.cancel, null)
        if (labels.isEmpty()) dialog.setMessage("Добавьте кнопку вручную или попросите модель создать её.")
        else dialog.setItems(labels.toTypedArray()) { _, index ->
            if (proposal != null && index == 0) approve(proposal)
            else showShortcut(items[index - if (proposal == null) 0 else 1])
        }
        dialog.show().listView?.setOnItemLongClickListener { _, _, index, _ ->
            val shortcut = items.getOrNull(index - if (proposal == null) 0 else 1)
            if (shortcut == null) false
            else {
                AlertDialog.Builder(activity).setMessage("Удалить кнопку «${shortcut.title}»?")
                    .setPositiveButton("Удалить") { _, _ -> QuickActions.remove(activity, shortcut.id); onChanged?.invoke(); show() }
                    .setNegativeButton(android.R.string.cancel, null).show()
                true
            }
        }
    }

    fun permissions() {
        val modes = activity.resources.getStringArray(R.array.quick_action_modes)
        AlertDialog.Builder(activity).setTitle(label(R.string.quick_action_permissions))
            .setSingleChoiceItems(modes, QuickActions.access(activity)) { dialog, index ->
                QuickActions.setAccess(activity, index)
                dialog.dismiss()
            }
            .setNegativeButton(android.R.string.cancel, null).show()
    }

    fun openLink(url: String) {
        runCatching { QuickActions.parse(JSONObject().put("title", url.take(48))
            .put("operation", QuickActions.OPEN).put("value", url)) }
            .onSuccess(::chooseRun).onFailure(::toastError)
    }

    private fun actionName(operation: String) = when (operation) {
        QuickActions.OPEN -> text("open_action", "Открыть страницу", "Open page")
        QuickActions.DOWNLOAD -> text("download_action", "Скачать файл", "Download file")
        else -> text("save_text_action", "Сохранить текст", "Save text")
    }

    private fun details(shortcut: QuickActions.Shortcut) = buildString {
        append(actionName(shortcut.operation)).append("\n\n").append(shortcut.value)
        if (shortcut.operation != QuickActions.OPEN) append("\n\nИмя файла: ").append(shortcut.filename)
    }

    fun approve(shortcut: QuickActions.Shortcut) {
        AlertDialog.Builder(activity).setTitle(shortcut.title).setMessage(details(shortcut))
            .setPositiveButton(text("add_action", "Добавить", "Add")) { _, _ -> add(shortcut) }
            .setNegativeButton(text("reject_action", "Отклонить", "Reject")) { _, _ -> QuickActions.dismiss(activity, shortcut.id); onChanged?.invoke() }
            .show()
    }

    fun showShortcut(shortcut: QuickActions.Shortcut) {
        if (QuickActions.access(activity) == 1) {
            run(shortcut)
            return
        }
        AlertDialog.Builder(activity).setTitle(shortcut.title).setMessage(details(shortcut))
            .setPositiveButton(actionName(shortcut.operation)) { _, _ -> runIfAllowed(shortcut) }
            .setNeutralButton(text("delete_action", "Удалить кнопку", "Delete button")) { _, _ -> QuickActions.remove(activity, shortcut.id); onChanged?.invoke(); show() }
            .setNegativeButton(android.R.string.cancel, null).show()
    }

    private fun chooseRun(shortcut: QuickActions.Shortcut) {
        when (QuickActions.access(activity)) {
            1, 2 -> runIfAllowed(shortcut)
            else -> AlertDialog.Builder(activity).setMessage(details(shortcut))
                .setPositiveButton(actionName(shortcut.operation)) { _, _ -> runIfAllowed(shortcut) }
                .setNegativeButton(android.R.string.cancel, null).show()
        }
    }

    private fun runIfAllowed(shortcut: QuickActions.Shortcut) {
        if (QuickActions.access(activity) == 2) toast(activity.getString(R.string.quick_actions_denied))
        else run(shortcut)
    }

    private fun chooseOperation() {
        AlertDialog.Builder(activity).setTitle("Что делает кнопка?")
            .setItems(QuickActions.operations.map(::actionName).toTypedArray()) { _, index ->
                edit(QuickActions.operations[index])
            }.show()
    }

    private fun edit(operation: String) {
        val layout = LinearLayout(activity).apply { orientation = LinearLayout.VERTICAL; setPadding(48, 12, 48, 0) }
        fun field(label: String, multiline: Boolean = false) = EditText(activity).apply {
            hint = label
            setSingleLine(!multiline)
            layout.addView(this)
        }
        val title = field("Название кнопки")
        val value = field(if (operation == QuickActions.SAVE) "Текст файла" else "https://…", operation == QuickActions.SAVE)
        val filename = if (operation != QuickActions.OPEN) field("Имя файла") else null
        val dialog = AlertDialog.Builder(activity).setTitle(actionName(operation))
            .setView(ScrollView(activity).apply { addView(layout) })
            .setPositiveButton(text("add_action", "Добавить", "Add"), null).setNegativeButton(android.R.string.cancel, null).show()
        dialog.getButton(AlertDialog.BUTTON_POSITIVE).setOnClickListener {
            runCatching {
                val shortcut = QuickActions.parse(JSONObject().put("title", title.text.toString())
                    .put("operation", operation).put("value", value.text.toString().trim())
                    .put("filename", filename?.text?.toString().orEmpty()))
                QuickActions.add(activity, shortcut)
            }.onSuccess { dialog.dismiss(); onChanged?.invoke(); show() }.onFailure { toastError(it) }
        }
    }

    private fun add(shortcut: QuickActions.Shortcut) {
        runCatching { QuickActions.add(activity, shortcut) }.onSuccess { onChanged?.invoke(); show() }.onFailure { toastError(it) }
    }

    private fun run(shortcut: QuickActions.Shortcut) {
        if (shortcut.operation == QuickActions.OPEN) {
            runCatching {
                activity.startActivity(Intent(Intent.ACTION_VIEW, Uri.parse(shortcut.value)).addCategory(Intent.CATEGORY_BROWSABLE))
            }.onFailure { toastError(it) }
            return
        }
        if (staging || staged != null) return
        staging = true
        if (shortcut.operation == QuickActions.DOWNLOAD) toast("Скачиваю файл…")
        Thread {
            val result = runCatching { QuickActions.stage(activity.applicationContext, shortcut) }
            activity.runOnUiThread {
                staging = false
                result.onFailure { toastError(it) }.onSuccess { file ->
                    if (activity.isFinishing || activity.isDestroyed) file.delete()
                    else {
                        staged = file
                        runCatching { savePicker.launch(shortcut.filename) }.onFailure {
                            staged = null
                            file.delete()
                            toastError(it)
                        }
                    }
                }
            }
        }.start()
    }

    private fun toast(message: String) = Toast.makeText(activity, message, Toast.LENGTH_LONG).show()
    private fun toastError(e: Throwable) = toast(e.localizedMessage ?: "Действие не выполнено.")
}
