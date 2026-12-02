package com.dimobox.ollama

import android.app.Activity
import android.view.View
import android.webkit.WebView
import android.webkit.WebViewClient
import org.json.JSONObject
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit

/**
 * Встроенный браузер агента: модель сама открывает страницы, листает,
 * читает текст, кликает по ссылкам и скачивает файлы — как на ПК, но на телефоне.
 * Все вызовы синхронные (инструменты работают в фоновом потоке), UI — через runOnUiThread.
 */
object AgentBrowser {

    private var webView: WebView? = null
    private var activity: Activity? = null

    fun init(activity: Activity, webView: WebView) {
        this.activity = activity
        this.webView = webView
        webView.settings.javaScriptEnabled = true
        webView.settings.domStorageEnabled = true
        webView.webViewClient = WebViewClient()
        // Скачивание по клику пользователя/страницы — в загрузки приложения.
        webView.setDownloadListener { url, _, _, _, _ ->
            Thread {
                val result = WebTools.execute("download_file", JSONObject().put("url", url))
                activity.runOnUiThread {
                    android.widget.Toast.makeText(activity, result, android.widget.Toast.LENGTH_LONG).show()
                }
            }.start()
        }
    }

    fun show() {
        activity?.runOnUiThread { webView?.visibility = View.VISIBLE }
    }

    private fun <T> onUi(block: () -> T): T {
        val act = activity ?: throw RuntimeException("Браузер не инициализирован")
        if (android.os.Looper.myLooper() == android.os.Looper.getMainLooper()) return block()
        var result: T? = null
        var error: Throwable? = null
        val latch = CountDownLatch(1)
        act.runOnUiThread {
            try { result = block() } catch (e: Throwable) { error = e } finally { latch.countDown() }
        }
        latch.await(30, TimeUnit.SECONDS)
        error?.let { throw RuntimeException(it) }
        @Suppress("UNCHECKED_CAST")
        return result as T
    }

    private fun evalJs(script: String, timeoutSec: Long = 15): String {
        val latch = CountDownLatch(1)
        var output = ""
        onUi {
            webView?.evaluateJavascript(script) { value ->
                output = value ?: "null"
                latch.countDown()
            } ?: latch.countDown()
        }
        latch.await(timeoutSec, TimeUnit.SECONDS)
        // evaluateJavascript возвращает JSON-строку в кавычках
        return try {
            org.json.JSONArray("[$output]").getString(0)
        } catch (_: Exception) {
            output.removeSurrounding("\"").replace("\\n", "\n").replace("\\\"", "\"")
        }
    }

    fun execute(name: String, args: JSONObject): String = when (name) {
        "browser_open" -> open(args.optString("url"))
        "browser_read" -> read()
        "browser_scroll" -> scroll(args.optString("direction", "down"))
        "browser_links" -> links()
        "browser_click" -> click(args.optInt("index", -1))
        "browser_download" -> WebTools.execute("download_file", args)
        else -> "Неизвестный инструмент: $name"
    }

    private fun open(url: String): String {
        if (!url.startsWith("http")) return "Некорректный адрес: $url"
        val loaded = CountDownLatch(1)
        onUi {
            show()
            webView?.webViewClient = object : WebViewClient() {
                override fun onPageFinished(view: WebView?, pageUrl: String?) {
                    loaded.countDown()
                }
            }
            webView?.loadUrl(url)
        }
        loaded.await(30, TimeUnit.SECONDS)
        val title = onUi { webView?.title ?: "" }
        return "Открыта страница: $title ($url)\n" + read()
    }

    private fun read(): String {
        val text = evalJs("document.body ? document.body.innerText.slice(0, 8000) : ''")
        return "Текст страницы:\n$text"
    }

    private fun scroll(direction: String): String {
        val delta = if (direction.equals("up", true)) -900 else 900
        evalJs("window.scrollBy(0, $delta); 'ok'")
        return "Прокручено $direction.\n" + read()
    }

    private fun links(): String {
        return evalJs("""
            (function() {
                var items = [];
                var links = document.querySelectorAll('a[href]');
                for (var i = 0; i < links.length && items.length < 30; i++) {
                    var t = (links[i].innerText || '').trim().slice(0, 80);
                    var h = links[i].href;
                    if (t && h && h.startsWith('http')) items.push(i + '. ' + t + ' -> ' + h);
                }
                return items.join('\n') || 'Ссылки не найдены';
            })();
        """.trimIndent())
    }

    private fun click(index: Int): String {
        if (index < 0) return "Укажи номер ссылки из browser_links."
        val done = evalJs("""
            (function() {
                var links = document.querySelectorAll('a[href]');
                if ($index >= links.length) return 'Нет ссылки с номером $index';
                links[$index].click();
                return 'clicked';
            })();
        """.trimIndent(), timeoutSec = 20)
        if (done != "clicked") return done
        Thread.sleep(2500) // дать странице прогрузиться
        val url = onUi { webView?.url ?: "" }
        return "Переход выполнен: $url\n" + read()
    }
}
