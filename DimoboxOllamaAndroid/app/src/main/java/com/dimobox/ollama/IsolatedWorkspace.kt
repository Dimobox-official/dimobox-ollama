package com.dimobox.ollama

import android.app.Service
import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.content.ServiceConnection
import android.os.Bundle
import android.os.Handler
import android.os.IBinder
import android.os.Looper
import android.os.Message
import android.os.Messenger
import org.json.JSONObject
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicReference

/** The sandbox process has Android's isolated UID, with no inherited app permissions. */
class IsolatedWorkspaceService : Service() {
    private val workspaces = linkedMapOf<String, MutableMap<String, String>>()
    private val messenger = Messenger(Handler(Looper.getMainLooper()) { message ->
        val request = message.data
        val response = runCatching { perform(request) }.getOrElse { it.localizedMessage ?: "Sandbox error" }
        message.replyTo?.let { reply ->
            runCatching { reply.send(Message.obtain().apply { data = Bundle().apply { putString("result", response) } }) }
        }
        true
    })

    override fun onBind(intent: Intent?): IBinder = messenger.binder

    private fun perform(request: Bundle): String {
        val operation = request.getString("operation", "")
        if (operation == "status") return "Android isolated process, temporary text files, no host filesystem or network access."
        val scope = request.getString("scope", "")
        require(scope.matches(Regex("[a-f0-9]{32}"))) { "Invalid chat scope." }
        if (operation == "reset") { workspaces.remove(scope); return "Sandbox cleared." }
        val files = workspaces.getOrPut(scope) {
            if (workspaces.size >= 24) workspaces.remove(workspaces.keys.first())
            linkedMapOf()
        }
        if (operation == "list") return files.keys.joinToString("\n").ifBlank { "Sandbox is empty." }
        val path = request.getString("path", "")
        require(path.matches(Regex("[\\p{L}\\p{N}_. /-]{1,120}")) &&
            path.split('/').all { it.isNotBlank() && it !in listOf(".", "..") }) { "Use a relative sandbox path." }
        return when (operation) {
            "read" -> files[path] ?: error("Sandbox file not found.")
            "write" -> {
                val text = request.getString("text", "")
                require(text.length <= 16000 && (path in files || files.size < 24)) { "Sandbox file limit reached." }
                files[path] = text
                "Saved $path inside the temporary sandbox."
            }
            else -> error("Use status, list, read, write or reset.")
        }
    }
}

object IsolatedWorkspace {
    private val handler = Handler(Looper.getMainLooper())
    @Volatile private var remote: Messenger? = null
    private var connection: ServiceConnection? = null

    @Synchronized
    private fun start(context: Context): Messenger {
        remote?.let { return it }
        val ready = CountDownLatch(1)
        val binding = object : ServiceConnection {
            override fun onServiceConnected(name: ComponentName, binder: IBinder) {
                remote = Messenger(binder)
                ready.countDown()
            }
            override fun onServiceDisconnected(name: ComponentName) { remote = null }
            override fun onBindingDied(name: ComponentName) { remote = null; ready.countDown() }
            override fun onNullBinding(name: ComponentName) { ready.countDown() }
        }
        connection?.let { runCatching { context.unbindService(it) } }
        connection = null
        check(context.bindService(Intent(context, IsolatedWorkspaceService::class.java), binding, Context.BIND_AUTO_CREATE)) {
            "Android could not start the isolated workspace."
        }
        connection = binding
        check(ready.await(5, TimeUnit.SECONDS)) { "The isolated workspace did not start." }
        return checkNotNull(remote) { "The isolated workspace is unavailable." }
    }

    fun execute(context: Context, args: JSONObject, chatId: String): String {
        val target = start(context.applicationContext)
        val done = CountDownLatch(1)
        val result = AtomicReference<String>()
        val receiver = Messenger(Handler(handler.looper) {
            result.set(it.data.getString("result"))
            done.countDown()
            true
        })
        try {
            target.send(Message.obtain().apply {
                replyTo = receiver
                data = Bundle().apply {
                    putString("scope", chatId)
                    putString("operation", args.optString("operation").take(32))
                    putString("path", args.optString("path").take(121))
                    putString("text", args.optString("text").take(16001))
                }
            })
        } catch (e: android.os.RemoteException) {
            remote = null
            throw IllegalStateException("The sandbox ended. Start a new sandbox operation.", e)
        }
        check(done.await(5, TimeUnit.SECONDS)) { "The isolated workspace did not respond." }
        return result.get().orEmpty()
    }
}
