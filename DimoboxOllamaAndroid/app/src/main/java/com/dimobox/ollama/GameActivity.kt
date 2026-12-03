package com.dimobox.ollama

import android.os.Bundle
import android.webkit.WebView
import androidx.appcompat.app.AppCompatActivity

class GameActivity : AppCompatActivity() {
    private lateinit var game: WebView

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        game = WebView(this)
        game.settings.apply {
            javaScriptEnabled = true
            blockNetworkLoads = true
            allowFileAccess = false
            allowContentAccess = false
        }
        game.webViewClient = object : android.webkit.WebViewClient() {
            override fun shouldOverrideUrlLoading(view: WebView, request: android.webkit.WebResourceRequest) = true
        }
        setContentView(game)
        try {
            val source = AndroidGameDev.prepare(this)
            require(source.length() <= 2 * 1024 * 1024) { "Исходник игры больше 2 МБ." }
            game.loadDataWithBaseURL(null, source.readText(), "text/html", "UTF-8", null)
        } catch (e: Exception) {
            android.widget.Toast.makeText(this, e.localizedMessage, android.widget.Toast.LENGTH_LONG).show()
            finish()
        }
    }

    override fun onDestroy() {
        if (::game.isInitialized) {
            (game.parent as? android.view.ViewGroup)?.removeView(game)
            game.destroy()
        }
        super.onDestroy()
    }
}
