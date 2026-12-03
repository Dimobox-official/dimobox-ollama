package com.dimobox.ollama

import android.content.SharedPreferences
import android.graphics.Color
import org.json.JSONObject

/** Built-in plugin. A theme consists only of validated colors and a display name. */
object ThemeStudio {
    const val NAME = "theme_studio"
    private const val KEY = "generated_theme"
    private val hex = Regex("#[0-9a-fA-F]{6}")
    private val request = Regex(
        """(?iu)(?:создай|сделай|поставь|установи|поменяй|измени|create|make|apply|change|set).{0,80}(?:тем[уаы]|оформлен|палитр|\btheme\b|\bpalette\b)"""
    )
    private val jsonObject = Regex("""\{[^{}]{1,400}\}""")
    const val PALETTE_PROMPT =
        "Design a chat theme that meets the user’s request. Return only one JSON object with exactly " +
            "four string fields: title, background, surface and accent. Colors must be #RRGGBB. " +
            """Example: {"title":"Mandarin","background":"#181818","surface":"#282828","accent":"#B94F16"}"""

    fun requested(text: String): Boolean = request.containsMatchIn(text)

    fun parseReply(text: String): JSONObject {
        val candidate = jsonObject.find(text)?.value ?: error("Модель не вернула палитру в формате JSON.")
        return JSONObject(candidate)
    }
    val plugin = PluginTools.Plugin(
        NAME, "Конструктор тем", "Create and apply a chat theme only when the user asks to change the theme.",
        "builtin", "", "", "", "", listOf(
            PluginTools.Arg("title", "Display name, up to 48 characters"),
            PluginTools.Arg("background", "Main background as #RRGGBB"),
            PluginTools.Arg("surface", "Panels and assistant bubbles as #RRGGBB"),
            PluginTools.Arg("accent", "Send button and user bubbles as #RRGGBB")
        )
    )

    data class Palette(val title: String, val background: Int, val surface: Int, val accent: Int)

    private fun parse(json: JSONObject): Palette {
        val title = json.getString("title").trim()
        require(title.length in 1..48 && title.none { it.isISOControl() }) { "Укажите название до 48 символов." }
        fun color(key: String): Int {
            val value = json.getString(key)
            require(hex.matches(value)) { "Цвет $key должен иметь формат #RRGGBB." }
            return Color.parseColor(value)
        }
        return Palette(title, color("background"), color("surface"), color("accent"))
    }

    fun apply(prefs: SharedPreferences, args: JSONObject): String {
        val palette = parse(args)
        val data = JSONObject().put("title", palette.title)
        for (key in listOf("background", "surface", "accent")) data.put(key, args.getString(key))
        check(prefs.edit().putString(KEY, data.toString()).commit()) { "Не удалось сохранить тему." }
        return "Тема «${palette.title}» сохранена и будет применена в этом окне."
    }

    fun load(prefs: SharedPreferences?): Palette? {
        val json = prefs?.getString(KEY, null) ?: return null
        return runCatching { parse(JSONObject(json)) }.getOrNull()
    }

    fun readableOn(color: Int): Int =
        if (androidx.core.graphics.ColorUtils.calculateLuminance(color) > 0.179) Color.BLACK else Color.WHITE
}
