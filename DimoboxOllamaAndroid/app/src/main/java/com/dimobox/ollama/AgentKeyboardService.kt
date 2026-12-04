package com.dimobox.ollama

import android.inputmethodservice.InputMethodService
import android.os.SystemClock
import android.text.InputType
import android.view.KeyEvent
import android.view.View
import android.view.inputmethod.InputMethodManager
import android.widget.Button
import android.widget.LinearLayout

/** Optional input method selected by the user. Commands affect only the current editor. */
class AgentKeyboardService : InputMethodService() {
    override fun onCreate() {
        super.onCreate()
        active = this
    }

    override fun onDestroy() {
        if (active === this) active = null
        super.onDestroy()
    }

    override fun onCreateInputView(): View = LinearLayout(this).apply {
        addView(Button(this@AgentKeyboardService).apply {
            setText(R.string.agent_keyboard_switch)
            setOnClickListener {
                getSystemService(InputMethodManager::class.java).showInputMethodPicker()
            }
        })
        addView(Button(this@AgentKeyboardService).apply {
            text = "↵"
            setOnClickListener { key("enter") }
        })
        addView(Button(this@AgentKeyboardService).apply {
            text = "⌫"
            setOnClickListener { key("delete") }
        })
    }

    private fun writable(): Boolean {
        val info = currentInputEditorInfo ?: return false
        if (!isInputViewShown && currentInputConnection == null) return false
        val variation = info.inputType and InputType.TYPE_MASK_VARIATION
        val kind = info.inputType and InputType.TYPE_MASK_CLASS
        return when (kind) {
            InputType.TYPE_CLASS_TEXT -> variation !in setOf(
                InputType.TYPE_TEXT_VARIATION_PASSWORD, InputType.TYPE_TEXT_VARIATION_VISIBLE_PASSWORD,
                InputType.TYPE_TEXT_VARIATION_WEB_PASSWORD
            )
            InputType.TYPE_CLASS_NUMBER -> variation != InputType.TYPE_NUMBER_VARIATION_PASSWORD
            else -> true
        }
    }

    companion object {
        private var active: AgentKeyboardService? = null
        private val keys = mapOf(
            "enter" to KeyEvent.KEYCODE_ENTER, "tab" to KeyEvent.KEYCODE_TAB,
            "escape" to KeyEvent.KEYCODE_ESCAPE, "delete" to KeyEvent.KEYCODE_DEL,
            "forward_delete" to KeyEvent.KEYCODE_FORWARD_DEL, "space" to KeyEvent.KEYCODE_SPACE,
            "left" to KeyEvent.KEYCODE_DPAD_LEFT, "right" to KeyEvent.KEYCODE_DPAD_RIGHT,
            "up" to KeyEvent.KEYCODE_DPAD_UP, "down" to KeyEvent.KEYCODE_DPAD_DOWN
        )

        fun commit(text: String): Boolean {
            val service = active ?: return false
            return service.writable() && service.currentInputConnection?.commitText(text, 1) == true
        }

        fun key(command: String): Boolean {
            val service = active ?: return false
            if (!service.writable()) return false
            val editor = service.currentInputConnection ?: return false
            val parts = command.lowercase(java.util.Locale.ROOT).split("+")
            if (parts.size > 3) return false
            var meta = 0
            for (modifier in parts.dropLast(1)) {
                meta = meta or when (modifier) {
                    "ctrl" -> KeyEvent.META_CTRL_ON
                    "alt" -> KeyEvent.META_ALT_ON
                    "shift" -> KeyEvent.META_SHIFT_ON
                    else -> return false
                }
            }
            val key = parts.last()
            val code = keys[key] ?: key.singleOrNull()?.let { letter ->
                when (letter) {
                    in 'a'..'z' -> KeyEvent.KEYCODE_A + (letter - 'a')
                    in '0'..'9' -> KeyEvent.KEYCODE_0 + (letter - '0')
                    else -> null
                }
            } ?: return false
            val now = SystemClock.uptimeMillis()
            val down = editor.sendKeyEvent(KeyEvent(now, now, KeyEvent.ACTION_DOWN, code, 0, meta))
            val up = editor.sendKeyEvent(KeyEvent(now, now, KeyEvent.ACTION_UP, code, 0, meta))
            return down && up
        }
    }
}
