package com.dimobox.ollama

import android.content.Context
import org.json.JSONArray
import org.json.JSONObject
import java.io.File
import java.util.UUID

/** Одна сессия чата: сообщения {role, content, images:[пути]}. */
class ChatSession(
    var id: String = UUID.randomUUID().toString().replace("-", ""),
    var title: String = "Новый чат",
    var model: String = "",
    val messages: JSONArray = JSONArray(),
    var allowInternet: Boolean = false,
    var agentTools: Set<String> = setOf("files", "media", "plugins")
) {
    fun toJson(): JSONObject = JSONObject()
        .put("id", id).put("title", title).put("model", model).put("messages", messages).put("allowInternet", allowInternet).put("agentTools", JSONArray(agentTools.toList()))

    companion object {
        fun fromJson(o: JSONObject) = ChatSession(
            id = o.optString("id"),
            title = o.optString("title", "Чат"),
            model = o.optString("model"),
            messages = o.optJSONArray("messages") ?: JSONArray(),
            allowInternet = o.optBoolean("allowInternet", false),
            agentTools = o.optJSONArray("agentTools")?.let { values ->
                (0 until values.length()).map { values.getString(it) }.toSet()
            } ?: setOf("files", "media", "plugins")
        )
    }
}

/** Локальное хранилище сессий в файле sessions.json (как сессии ПК-версии). */
class SessionStore(context: Context) {

    private val file = File(context.filesDir, "sessions.json")
    val sessions = mutableListOf<ChatSession>()

    fun load() {
        sessions.clear()
        if (!file.exists()) return
        try {
            val arr = JSONArray(file.readText())
            for (i in 0 until arr.length()) sessions.add(ChatSession.fromJson(arr.getJSONObject(i)))
        } catch (_: Exception) {
            file.renameTo(File(file.parentFile, "sessions-broken-${System.currentTimeMillis()}.json"))
        }
    }

    fun save() {
        val arr = JSONArray()
        sessions.forEach { arr.put(it.toJson()) }
        val tmp = File(file.parentFile, "sessions.tmp")
        tmp.writeText(arr.toString())
        tmp.renameTo(file)
    }

    fun add(session: ChatSession) {
        sessions.add(0, session)
        save()
    }

    fun remove(session: ChatSession) {
        sessions.remove(session)
        save()
    }
}
