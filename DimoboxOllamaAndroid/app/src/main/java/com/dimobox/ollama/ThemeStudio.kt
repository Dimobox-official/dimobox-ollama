package com.dimobox.ollama

import android.content.SharedPreferences
import android.graphics.Color
import org.json.JSONObject

/** Built-in plugin. A theme consists only of validated colors and a display name. */
object ThemeStudio {
    const val NAME = "theme_studio"
    private const val KEY = "generated_theme"
    private const val USE_SAVED = "use_generated_theme"
    private val hex = Regex("#[0-9a-fA-F]{6}")
    private val request = Regex(
        """(?iu)(?:создай|сделай|поставь|установи|поменяй|измени|create|make|apply|change|set).{0,80}(?:тем[уаы]|оформлен|палитр|\btheme\b|\bpalette\b)"""
    )
    const val PALETTE_PROMPT =
        "Design a chat theme that meets the user’s request. Return only one JSON object with " +
            "title, background, surface and accent as strings. Colors must be #RRGGBB. " +
            "Optionally use background_media for an existing workspace image/video and elements for a map of UI slots " +
            "to objects with color and/or image paths. Only use media paths the user actually supplied. " +
            """Example: {"title":"Mandarin","background":"#181818","surface":"#282828","accent":"#B94F16"}"""

    fun requested(text: String): Boolean = request.containsMatchIn(text)

    fun parseReply(text: String): JSONObject {
        val start = text.indexOf('{')
        val end = text.lastIndexOf('}')
        require(start >= 0 && end > start && end - start < 16_000) { "Модель не вернула палитру в формате JSON." }
        return JSONObject(text.substring(start, end + 1))
    }
    val plugin = PluginTools.Plugin(
        NAME, "Конструктор тем", "Create and apply a chat theme only when the user asks to change the theme.",
        "builtin", "", "", "", "", listOf(
            PluginTools.Arg("title", "Display name, up to 48 characters"),
            PluginTools.Arg("background", "Main background as #RRGGBB"),
            PluginTools.Arg("surface", "Panels and assistant bubbles as #RRGGBB"),
            PluginTools.Arg("accent", "Send button and user bubbles as #RRGGBB"),
            PluginTools.Arg("background_media", "Optional existing workspace image or video file", required = false),
            PluginTools.Arg("elements", "Optional JSON map of UI slots to objects with color and image", required = false)
        )
    )

    data class Element(val color: Int?, val image: String?)
    data class Palette(val title: String, val background: Int, val surface: Int, val accent: Int,
                       val media: String?, val elements: Map<String, Element>)
    val slots = listOf("background", "toolbar", "composer", "history", "workspace", "user", "assistant", "text",
        "send", "attach", "internet", "mic", "actions", "settings", "newChat", "sessions")
    val icons = setOf("send", "attach", "internet", "mic", "actions", "settings", "newChat", "sessions")
    val imageExtensions = setOf("png", "jpg", "jpeg", "webp", "bmp")
    val videoExtensions = setOf("mp4", "webm", "m4v")

    fun validateMedia(path: String, video: Boolean): String {
        val file = FileTools.artifact(path)
        val ext = file.extension.lowercase()
        require(ext in imageExtensions || video && ext in videoExtensions) { "Unsupported theme file type." }
        require(file.length() in 1..96L * 1024 * 1024) { "Theme file exceeds 96 MB." }
        return file.absolutePath
    }

    private fun parse(json: JSONObject): Palette {
        val title = json.getString("title").trim()
        require(title.length in 1..48 && title.none { it.isISOControl() }) { "Укажите название до 48 символов." }
        fun color(key: String): Int {
            val value = json.getString(key)
            require(hex.matches(value)) { "Цвет $key должен иметь формат #RRGGBB." }
            return Color.parseColor(value)
        }
        val input = json.optJSONObject("elements") ?: json.optString("elements").takeIf { it.isNotBlank() }
            ?.let(::JSONObject) ?: JSONObject()
        val elements = slots.mapNotNull { slot ->
            val item = input.optJSONObject(slot) ?: return@mapNotNull null
            val fill = item.optString("color").takeIf { it.isNotBlank() }?.let {
                require(hex.matches(it)) { "Color $slot must be #RRGGBB." }
                Color.parseColor(it)
            }
            val image = item.optString("image").takeIf { it.isNotBlank() && slot in icons }
            slot to Element(fill, image)
        }.toMap()
        return Palette(title, color("background"), color("surface"), color("accent"),
            json.optString("background_media").takeIf { it.isNotBlank() }, elements)
    }

    fun apply(prefs: SharedPreferences, args: JSONObject): String {
        val palette = parse(args)
        val data = JSONObject().put("title", palette.title)
        for (key in listOf("background", "surface", "accent")) data.put(key, args.getString(key))
        palette.media?.let { data.put("background_media", validateMedia(it, video = true)) }
        val elements = JSONObject()
        for ((key, style) in palette.elements) {
            val item = JSONObject()
            style.color?.let { item.put("color", "#%06X".format(it and 0xffffff)) }
            style.image?.let { item.put("image", validateMedia(it, video = false)) }
            elements.put(key, item)
        }
        data.put("elements", elements)
        check(prefs.edit().putString(KEY, data.toString()).putBoolean(USE_SAVED, true).commit()) {
            "Не удалось сохранить тему."
        }
        return "Тема «${palette.title}» сохранена и будет применена в этом окне."
    }

    fun load(prefs: SharedPreferences?): Palette? {
        val json = prefs?.getString(KEY, null) ?: return null
        return runCatching { parse(JSONObject(json)) }.getOrNull()
    }

    fun usesSaved(prefs: SharedPreferences?) = prefs?.getBoolean(USE_SAVED, false) == true

    fun useSaved(prefs: SharedPreferences?, value: Boolean) {
        prefs?.edit()?.putBoolean(USE_SAVED, value)?.apply()
    }

    fun edit(prefs: SharedPreferences, title: String, slot: String, color: String, image: String?) {
        require(slot in slots)
        val data = prefs.getString(KEY, null)?.let(::JSONObject)
            ?: JSONObject().put("title", title).put("background", "#151515")
                .put("surface", "#232323").put("accent", "#FFA469")
        val elements = data.optJSONObject("elements") ?: JSONObject()
        val element = elements.optJSONObject(slot) ?: JSONObject()
        if (color.isNotBlank()) element.put("color", color)
        if (image != null) {
            if (slot == "background") data.put("background_media", image)
            else element.put("image", image)
        }
        elements.put(slot, element)
        data.put("elements", elements)
        apply(prefs, data)
    }

    fun readableOn(color: Int): Int =
        if (androidx.core.graphics.ColorUtils.calculateLuminance(color) > 0.179) Color.BLACK else Color.WHITE
}
