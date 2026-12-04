package com.dimobox.ollama

import android.accessibilityservice.AccessibilityService
import android.accessibilityservice.GestureDescription
import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
import android.content.Intent
import android.graphics.Path
import android.graphics.Rect
import android.graphics.PixelFormat
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.view.accessibility.AccessibilityEvent
import android.view.accessibility.AccessibilityNodeInfo
import android.view.accessibility.AccessibilityWindowInfo
import android.view.Gravity
import android.view.View
import android.view.WindowManager
import android.widget.TextView
import org.json.JSONArray
import org.json.JSONObject
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicReference

/**
 * Автопилот телефона: accessibility-сервис, через который модель видит экран,
 * тапает, свайпает, печатает и открывает приложения — как управление мышью
 * и клавиатурой в ПК-версии. Пользователь включает сервис в настройках системы.
 */
class PhoneAgentService : AccessibilityService() {

    companion object {
        @Volatile
        var instance: PhoneAgentService? = null

        fun isEnabled(): Boolean = instance != null

        /** Выполняет phone_*-инструмент. Вызывается из фонового потока агента. */
        fun execute(name: String, args: JSONObject): String {
            val svc = instance
                ?: return "Автопилот выключен. Откройте настройки приложения и включите «Автопилот телефона» (служба специальных возможностей)."
            return try {
                when (name) {
                    "phone_screen" -> svc.screenTree()
                    "phone_tap" -> svc.tap(args.optDouble("x", -1.0), args.optDouble("y", -1.0))
                    "phone_swipe" -> svc.swipe(
                        args.optDouble("x1", -1.0), args.optDouble("y1", -1.0),
                        args.optDouble("x2", -1.0), args.optDouble("y2", -1.0),
                        args.optLong("duration_ms", 400L)
                    )
                    "phone_gesture" -> svc.gesture(args.getJSONArray("paths"), args.optLong("duration_ms", 400L))
                    "phone_cursor" -> svc.cursor(args)
                    "phone_type" -> svc.typeText(args.optString("text"), args.optString("mode", "replace"))
                    "phone_key" -> svc.systemKey(args.optString("key"))
                    "phone_app" -> svc.openApp(args.optString("query"))
                    "phone_apps" -> svc.listApps()
                    else -> "Неизвестный phone-инструмент: $name"
                }
            } catch (e: Exception) {
                "Ошибка автопилота: ${e.message ?: e.javaClass.simpleName}"
            }
        }
    }

    private val mainHandler = Handler(Looper.getMainLooper())
    private var pointer: TextView? = null
    private val windowsManager get() = getSystemService(WindowManager::class.java)

    override fun onServiceConnected() {
        super.onServiceConnected()
        instance = this
    }

    override fun onUnbind(intent: Intent?): Boolean {
        hideCursor()
        if (instance === this) instance = null
        return super.onUnbind(intent)
    }

    override fun onDestroy() {
        hideCursor()
        if (instance === this) instance = null
        super.onDestroy()
    }

    override fun onAccessibilityEvent(event: AccessibilityEvent?) {}

    override fun onInterrupt() { hideCursor() }

    /** Выполняет блок на главном потоке и ждёт результат. */
    private fun <T> onMain(block: () -> T): T {
        if (Looper.myLooper() == Looper.getMainLooper()) return block()
        val ref = AtomicReference<T>()
        val err = AtomicReference<Throwable>()
        val latch = CountDownLatch(1)
        mainHandler.post {
            try {
                ref.set(block())
            } catch (t: Throwable) {
                err.set(t)
            } finally {
                latch.countDown()
            }
        }
        check(latch.await(10, TimeUnit.SECONDS)) { "Служба не ответила за 10 секунд" }
        err.get()?.let { throw RuntimeException(it) }
        @Suppress("UNCHECKED_CAST")
        return ref.get() as T
    }

    // ---------- Инструменты ----------

    private fun screenTree(): String = onMain {
        val root = rootInActiveWindow ?: return@onMain "Экран недоступен (заблокирован или нет активного окна)."
        val sb = StringBuilder()
        val count = intArrayOf(0)
        dumpNode(root, sb, 0, count)
        root.recycle()
        for (window in windows.orEmpty()) {
            if (window.type != AccessibilityWindowInfo.TYPE_INPUT_METHOD) continue
            window.root?.let { keyboard ->
                sb.append("\nKeyboard:\n")
                dumpNode(keyboard, sb, 0, count)
                keyboard.recycle()
            }
        }
        if (count[0] == 0) "Экран пуст или недоступен." else "Экран телефона (${count[0]} элементов, формат: номер. тип «текст» [x1,y1,x2,y2] флаги):\n$sb"
    }

    private fun dumpNode(node: AccessibilityNodeInfo, sb: StringBuilder, depth: Int, count: IntArray) {
        if (count[0] >= 180 || depth > 20 || !node.isVisibleToUser) return
        val text = if (node.isPassword) "" else (node.text ?: node.contentDescription)?.toString()?.trim().orEmpty()
        val rect = Rect()
        node.getBoundsInScreen(rect)
        val interesting = text.isNotEmpty() || node.isClickable || node.isEditable || node.isScrollable
        if (interesting && !rect.isEmpty) {
            count[0]++
            val flags = buildString {
                if (node.isClickable) append(",клик")
                if (node.isEditable) append(",ввод")
                if (node.isScrollable) append(",скролл")
                if (node.isCheckable) append(if (node.isChecked) ",вкл" else ",выкл")
            }
            sb.append(count[0]).append(". ")
                .append(node.className?.toString()?.substringAfterLast('.') ?: "?")
                .append(" «").append(text.take(60)).append("» [")
                .append(rect.left).append(',').append(rect.top).append(',')
                .append(rect.right).append(',').append(rect.bottom).append(']')
                .append(flags).append('\n')
        }
        for (i in 0 until node.childCount) {
            node.getChild(i)?.let { child ->
                dumpNode(child, sb, depth + 1, count)
                child.recycle()
            }
        }
    }

    private fun tap(x: Double, y: Double): String {
        validatePoint(x, y)
        val path = Path().apply { moveTo(x.toFloat(), y.toFloat()) }
        val stroke = GestureDescription.StrokeDescription(path, 0, 80)
        val ok = finishGesture(listOf(stroke))
        return if (ok) "Нажал на ($x, $y). Подожди секунду и сними phone_screen, чтобы увидеть результат."
        else "Жест нажатия не принят системой."
    }

    private fun swipe(x1: Double, y1: Double, x2: Double, y2: Double, durationMs: Long): String {
        validatePoint(x1, y1)
        validatePoint(x2, y2)
        val path = Path().apply { moveTo(x1.toFloat(), y1.toFloat()); lineTo(x2.toFloat(), y2.toFloat()) }
        val stroke = GestureDescription.StrokeDescription(path, 0, durationMs.coerceIn(100L, 3000L))
        val ok = finishGesture(listOf(stroke))
        return if (ok) "Свайп ($x1,$y1) → ($x2,$y2) выполнен. Сними phone_screen для результата."
        else "Жест свайпа не принят системой."
    }

    private fun validatePoint(x: Double, y: Double) {
        val size = android.graphics.Point()
        @Suppress("DEPRECATION")
        windowsManager.defaultDisplay.getRealSize(size)
        require(x >= 0 && y >= 0 && x < size.x && y < size.y) { "Coordinates must be within ${size.x}×${size.y}." }
    }

    private fun gesture(fingers: JSONArray, duration: Long): String {
        require(fingers.length() in 1..minOf(5, GestureDescription.getMaxStrokeCount()))
        val strokes = (0 until fingers.length()).map { i ->
            val points = fingers.getJSONArray(i)
            require(points.length() in 1..32)
            val path = Path()
            for (j in 0 until points.length()) {
                val point = points.getJSONArray(j)
                val x = point.getDouble(0)
                val y = point.getDouble(1)
                validatePoint(x, y)
                if (j == 0) path.moveTo(x.toFloat(), y.toFloat()) else path.lineTo(x.toFloat(), y.toFloat())
            }
            GestureDescription.StrokeDescription(path, 0L, duration.coerceIn(50L, 4000L))
        }
        return if (finishGesture(strokes)) "Gesture completed with ${strokes.size} finger(s)."
            else "Android cancelled the gesture."
    }

    private fun finishGesture(strokes: List<GestureDescription.StrokeDescription>): Boolean {
        check(Looper.myLooper() != Looper.getMainLooper())
        val done = CountDownLatch(1)
        var completed = false
        val callback = object : GestureResultCallback() {
            override fun onCompleted(gesture: GestureDescription) {
                completed = true
                done.countDown()
            }
            override fun onCancelled(gesture: GestureDescription) { done.countDown() }
        }
        val gesture = GestureDescription.Builder().apply { strokes.forEach { addStroke(it) } }.build()
        return onMain { dispatchGesture(gesture, callback, mainHandler) } &&
            done.await(5, TimeUnit.SECONDS) && completed
    }

    private fun cursor(args: JSONObject): String = onMain {
        if (!args.optBoolean("visible", true)) {
            hideCursor()
            return@onMain "Cursor hidden."
        }
        val x = args.getDouble("x")
        val y = args.getDouble("y")
        validatePoint(x, y)
        val size = (24 * resources.displayMetrics.density).toInt()
        val layout = WindowManager.LayoutParams(size, size, WindowManager.LayoutParams.TYPE_ACCESSIBILITY_OVERLAY,
            WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE or WindowManager.LayoutParams.FLAG_NOT_TOUCHABLE or
                WindowManager.LayoutParams.FLAG_LAYOUT_IN_SCREEN, PixelFormat.TRANSLUCENT).apply {
            gravity = Gravity.TOP or Gravity.LEFT
            this.x = x.toInt() - size / 2
            this.y = y.toInt() - size / 2
        }
        val existing = pointer
        if (existing == null) {
            val view = TextView(this).apply {
                text = "⊙"
                textSize = 22f
                gravity = Gravity.CENTER
                setTextColor(0xFFFFA469.toInt())
                setShadowLayer(2f, 0f, 1f, android.graphics.Color.BLACK)
                importantForAccessibility = View.IMPORTANT_FOR_ACCESSIBILITY_NO
            }
            windowsManager.addView(view, layout)
            pointer = view
        } else windowsManager.updateViewLayout(existing, layout)
        "Cursor at ($x, $y)."
    }

    private fun hideCursor() {
        pointer?.let { runCatching { windowsManager.removeView(it) } }
        pointer = null
    }

    private fun typeText(text: String, mode: String): String {
        if (text.isEmpty()) return "Пустой текст."
        if (mode == "keyboard") {
            return if (onMain { AgentKeyboardService.commit(text) }) "Текст введён через клавиатуру Dimobox."
                else "Выберите клавиатуру Dimobox и откройте поле ввода."
        }
        return onMain {
            val root = rootInActiveWindow ?: return@onMain "Нет активного окна."
            val focused = root.findFocus(AccessibilityNodeInfo.FOCUS_INPUT)
            val target = if (focused?.isEditable == true) focused else {
                focused?.recycle()
                findEditable(root)
            }
            if (target == null) {
                root.recycle()
                return@onMain "Не нашёл поле ввода. Сначала тапни по полю (phone_tap), потом вызывай phone_type."
            }
            if (target.isPassword) {
                target.recycle()
                root.recycle()
                return@onMain "Enter password fields manually."
            }
            val value = if (mode == "append") target.text?.toString().orEmpty() + text else text
            val args = Bundle().apply {
                putCharSequence(AccessibilityNodeInfo.ACTION_ARGUMENT_SET_TEXT_CHARSEQUENCE, value)
            }
            var ok = target.performAction(AccessibilityNodeInfo.ACTION_SET_TEXT, args)
            if (!ok) {
                // Запасной путь: буфер обмена + вставка.
                val cm = getSystemService(Context.CLIPBOARD_SERVICE) as ClipboardManager
                cm.setPrimaryClip(ClipData.newPlainText("dimobox", text))
                ok = target.performAction(AccessibilityNodeInfo.ACTION_PASTE)
            }
            target.recycle()
            root.recycle()
            if (ok) "Ввёл текст (${text.length} символов)." else "Поле отклонило ввод текста."
        }
    }

    private fun findEditable(node: AccessibilityNodeInfo): AccessibilityNodeInfo? {
        if (node.isEditable) return AccessibilityNodeInfo.obtain(node)
        for (i in 0 until node.childCount) {
            node.getChild(i)?.let { child ->
                val found = findEditable(child)
                child.recycle()
                if (found != null) return found
            }
        }
        return null
    }

    private fun systemKey(key: String): String = onMain {
        val action = when (key.lowercase()) {
            "back" -> GLOBAL_ACTION_BACK
            "home" -> GLOBAL_ACTION_HOME
            "recents" -> GLOBAL_ACTION_RECENTS
            "notifications" -> GLOBAL_ACTION_NOTIFICATIONS
            "lock" -> GLOBAL_ACTION_LOCK_SCREEN
            "quick_settings" -> GLOBAL_ACTION_QUICK_SETTINGS
            else -> {
                if (AgentKeyboardService.key(key)) return@onMain "Клавиша $key отправлена в поле ввода."
                if (key.equals("enter", ignoreCase = true) && android.os.Build.VERSION.SDK_INT >= 30) {
                    val root = rootInActiveWindow
                    val target = root?.findFocus(AccessibilityNodeInfo.FOCUS_INPUT)
                    val ok = target?.performAction(AccessibilityNodeInfo.AccessibilityAction.ACTION_IME_ENTER.id) == true
                    target?.recycle()
                    root?.recycle()
                    if (ok) return@onMain "Действие клавиатуры выполнено."
                }
                return@onMain "Клавиша $key недоступна. Выберите клавиатуру Dimobox или нажмите клавишу Gboard жестом."
            }
        }
        val ok = performGlobalAction(action)
        if (ok) "Кнопка $key нажата. Сними phone_screen для результата." else "Система не выполнила действие $key."
    }

    private fun launchableApps() = packageManager.queryIntentActivities(
        Intent(Intent.ACTION_MAIN).addCategory(Intent.CATEGORY_LAUNCHER), 0)

    private fun listApps(): String = launchableApps().distinctBy { it.activityInfo.packageName }
        .sortedBy { it.loadLabel(packageManager).toString().lowercase(java.util.Locale.ROOT) }
        .take(100).joinToString("\n") { "${it.loadLabel(packageManager)} — ${it.activityInfo.packageName}" }

    private fun openApp(query: String): String {
        if (query.isBlank()) return "Укажи название приложения."
        val pm = packageManager
        val q = query.lowercase()
        val apps = launchableApps()
        val match = apps.firstOrNull { it.activityInfo.packageName.lowercase() == q }
            ?: apps.firstOrNull { it.loadLabel(pm).toString().lowercase().contains(q) }
            ?: return "Приложение «$query» не найдено."
        val launch = pm.getLaunchIntentForPackage(match.activityInfo.packageName)
            ?: return "Не удалось открыть «$query»."
        launch.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
        startActivity(launch)
        return "Открыл «${match.loadLabel(pm)}». Подожди пару секунд и сними phone_screen."
    }
}
