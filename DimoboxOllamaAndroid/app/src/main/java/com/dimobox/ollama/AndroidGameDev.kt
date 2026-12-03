package com.dimobox.ollama

import android.content.Context
import java.io.File

object AndroidGameDev {
    const val NAME = "android_game_dev"
    private const val ASSET = "neon-track.html"
    private const val PROJECT = "games/neon-track/index.html"
    val plugin = PluginTools.Plugin(
        NAME, "GameDev для Android",
        "Create a tiny offline 3D game starter in the workspace when the user requests an Android game. " +
            "The starter uses a Canvas projection and touch controls. Edit the HTML with fs_read and fs_write. " +
            "Run it from Settings → Games in Dimobox. For a separate APK, use the Android SDK.",
        "builtin", "", "", "", "", emptyList()
    )

    @Synchronized
    fun prepare(context: Context): File {
        val project = File(context.filesDir, "workspace/$PROJECT")
        if (project.exists()) return project
        project.parentFile?.mkdirs()
        val tmp = File.createTempFile("game-", ".html", project.parentFile)
        try {
            context.assets.open(ASSET).use { input -> tmp.outputStream().use { input.copyTo(it) } }
            check(tmp.renameTo(project)) { "Не удалось создать проект игры." }
        } finally {
            tmp.delete()
        }
        return project
    }

    fun create(context: Context): String {
        prepare(context)
        return "Шаблон «Неоновая трасса» готов: $PROJECT. " +
            "Играть можно через Настройки → Игры. Исходник можно редактировать и повторно открывать там же."
    }
}
