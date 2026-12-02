package com.dimobox.ollama

import android.content.Context
import android.os.Environment
import org.json.JSONObject
import java.io.File
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

/**
 * Медиа-инструменты агента: чертежи (SVG), покадровый разбор видео,
 * офлайн-расшифровка аудио через whisper в Termux, рендер формул LaTeX в юникод.
 */
object MediaTools {

    private var appContext: Context? = null

    fun init(context: Context) {
        appContext = context.applicationContext
    }

    fun execute(name: String, args: JSONObject): String = when (name) {
        "draw" -> draw(args)
        "video_frames" -> videoFrames(args)
        "transcribe_audio" -> transcribeAudio(args)
        "apk_inspect" -> apkInspect(args)
        else -> "Неизвестный инструмент: $name"
    }

    /** Инспекция APK перед установкой: разрешения, компоненты, SDK. Через aapt в Termux. */
    private fun apkInspect(args: JSONObject): String {
        val path = args.optString("path")
        val f = File(path)
        if (path.isBlank() || !f.isFile) return "APK не найден: $path"
        val ctx = appContext ?: return "Нет контекста приложения."
        if (!TermuxBridge.isInstalled(ctx)) {
            return "Для инспекции APK нужен Termux (пакет aapt). Установи Termux или проверяй APK на ПК."
        }
        val check = try {
            ShellTools.execute("shell_exec", JSONObject().put("command", "command -v aapt && echo AAPT_OK").put("timeout_sec", 60))
        } catch (_: Exception) { "" }
        if (!check.contains("AAPT_OK")) {
            return "aapt не найден в Termux. Установи через shell_exec: pkg install -y aapt — и вызови apk_inspect снова."
        }
        val q = shQuote(path)
        val cmd = "aapt dump badging $q 2>/dev/null | grep -E \"^(package|application-label|sdkVersion|targetSdkVersion|uses-permission|launchable-activity)\" | head -60"
        val out = try {
            ShellTools.execute("shell_exec", JSONObject().put("command", cmd).put("timeout_sec", 120))
        } catch (e: Exception) {
            return "Ошибка инспекции: ${e.message}"
        }
        return "Инспекция ${f.name} (${f.length() / 1024} КБ):\n$out\n" +
            "ОЦЕНИ разрешения: опасные (SMS, контакты, accessibility, device admin, запись звонков) — " +
            "обязательно предупреди пользователя ДО установки. Подозрительные APK не ставь без явного «да»."
    }

    // ---------- draw: сохранение SVG-чертежа ----------

    private fun draw(args: JSONObject): String {
        val svg = args.optString("svg")
        if (svg.isBlank()) return "Пустой SVG-код."
        if (svg.length > 200000) return "SVG слишком большой (больше 200 000 символов). Разбей чертёж на несколько вызовов draw."
        if (!svg.contains("<svg")) return "Это не SVG: передай полный код, начинающийся с <svg ...>."
        val ctx = appContext ?: return "Нет контекста приложения."
        var safe = args.optString("title").ifBlank { "drawing" }
            .replace(Regex("[^\\p{L}\\p{Nd}_ -]"), "").trim().replace(Regex("\\s+"), "-")
        if (safe.isEmpty()) safe = "drawing"
        if (safe.length > 60) safe = safe.substring(0, 60)
        val stamp = SimpleDateFormat("yyyyMMdd-HHmmss", Locale.US).format(Date())
        val workspaceDir = File(ctx.filesDir, "workspace/drawings").apply { mkdirs() }
        val file = File(workspaceDir, "$stamp-$safe.svg")
        file.writeText(svg)
        var exported = ""
        try {
            val picDir = ctx.getExternalFilesDir(Environment.DIRECTORY_PICTURES)
            if (picDir != null) {
                picDir.mkdirs()
                val pub = File(picDir, file.name)
                file.copyTo(pub, overwrite = true)
                exported = pub.absolutePath
            }
        } catch (_: Exception) {}
        val base = "Чертёж сохранён: ${file.absolutePath}" +
            (if (exported.isNotEmpty()) "\nКопия в галерее: $exported" else "")
        return base + "\nОБЯЗАТЕЛЬНО укажи полный путь к файлу отдельной строкой в ответе — чат покажет карточку файла, пользователь откроет его одним нажатием. " +
            "Если нужна миниатюра PNG прямо в чате, отрисуй через Python/matplotlib в Termux (shell_exec)."
    }

    // ---------- video_frames: кадры + звук из видео через ffmpeg ----------

    private fun shQuote(s: String): String = "'" + s.replace("'", "'\\''") + "'"

    private fun videoFrames(args: JSONObject): String {
        val video = args.optString("path")
        if (video.isBlank() || !File(video).exists()) return "Видеофайл не найден: $video"
        val ctx = appContext ?: return "Нет контекста приложения."
        if (!TermuxBridge.isInstalled(ctx)) {
            return "Для разбора видео нужен Termux с ffmpeg. Скажи пользователю установить Termux, либо выполни установку сам через shell_exec, если Termux-режим уже включён."
        }
        val framesWanted = args.optInt("frames", 6).coerceIn(1, 16)
        val dir = File(ctx.filesDir, "frames-" + SimpleDateFormat("yyyyMMdd-HHmmss", Locale.US).format(Date()))
        dir.mkdirs()
        val q = shQuote(video)
        val d = shQuote(dir.absolutePath)
        val cmd = "D=\$(ffprobe -v error -show_entries format=duration -of default=nw=1:nk=1 $q 2>/dev/null); " +
            "D=\${D%.*}; [ -z \"\$D\" ] && D=60; S=\$((D / $framesWanted + 1)); " +
            "ffmpeg -y -i $q -vf \"fps=1/\$S,scale=640:-2\" -frames:v $framesWanted $d/frame-%02d.jpg -loglevel error; " +
            "ffmpeg -y -i $q -vn -ac 1 -ar 16000 $d/audio.wav -loglevel error; " +
            "ls -la $d"
        val out = try {
            ShellTools.execute("shell_exec", JSONObject().put("command", cmd).put("timeout_sec", 600))
        } catch (e: Exception) {
            "Ошибка shell: ${e.message}"
        }
        val frameFiles = dir.listFiles { f -> f.name.startsWith("frame-") && f.extension == "jpg" }
            ?.sortedBy { it.name } ?: emptyList()
        if (frameFiles.isEmpty()) {
            return "Не удалось извлечь кадры. Похоже, ffmpeg не установлен в Termux. " +
                "Установи его через shell_exec командой: pkg install -y ffmpeg — затем вызови video_frames снова. Вывод: ${out.take(400)}"
        }
        val sb = StringBuilder("Извлечено кадров: ${frameFiles.size} из $video\n")
        frameFiles.forEach { sb.append("FRAME:").append(it.absolutePath).append('\n') }
        val audio = File(dir, "audio.wav")
        if (audio.exists()) sb.append("AUDIO:").append(audio.absolutePath).append('\n')
        sb.append(
            "Кадры уже показаны тебе как изображения, если у модели есть зрение. " +
            "Звук расшифруй инструментом transcribe_audio по пути AUDIO. " +
            "Затем собери полный ответ: что происходит на видео + что говорят."
        )
        return sb.toString().trim()
    }

    // ---------- transcribe_audio: whisper в Termux, офлайн ----------

    private fun transcribeAudio(args: JSONObject): String {
        val audio = args.optString("path")
        if (audio.isBlank() || !File(audio).exists()) return "Аудиофайл не найден: $audio"
        val ctx = appContext ?: return "Нет контекста приложения."
        if (!TermuxBridge.isInstalled(ctx)) {
            return "На Android расшифровка аудио работает через whisper в Termux, а Termux не установлен. " +
                "На ПК-версии Dimobox это работает из коробки без интернета. Скажи пользователю об этом."
        }
        val check = try {
            ShellTools.execute("shell_exec", JSONObject().put("command", "command -v whisper && echo WHISPER_OK").put("timeout_sec", 60))
        } catch (e: Exception) { "" }
        if (!check.contains("WHISPER_OK")) {
            return "whisper не установлен в Termux. Установи один раз (нужен интернет): " +
                "shell_exec с командой 'pkg install -y python ffmpeg && pip install -U openai-whisper' (1-2 ГБ). " +
                "После установки всё работает офлайн. Затем вызови transcribe_audio снова."
        }
        val lang = args.optString("language").ifBlank { "ru" }
        val outDir = File(ctx.filesDir, "transcripts").apply { mkdirs() }
        val cmd = "whisper ${shQuote(audio)} --language $lang --model tiny --output_format txt " +
            "--output_dir ${shQuote(outDir.absolutePath)} 2>&1 | tail -3"
        val out = try {
            ShellTools.execute("shell_exec", JSONObject().put("command", cmd).put("timeout_sec", 600))
        } catch (e: Exception) {
            return "Ошибка запуска whisper: ${e.message}"
        }
        val txt = outDir.listFiles { f -> f.extension == "txt" }?.maxByOrNull { it.lastModified() }
            ?.readText()?.take(12000)
        return if (txt.isNullOrBlank()) {
            "whisper отработал, но текст не получен. Вывод: ${out.take(600)}"
        } else {
            "Расшифровка аудио:\n$txt"
        }
    }

    // ---------- Поиск файлов и изображений в тексте ответа ----------

    private val IMAGE_EXT = setOf("png", "jpg", "jpeg", "gif", "bmp", "webp")

    private val PATH_RE = Regex(
        "(?<![\\w/])/(?:[\\wа-яА-ЯёЁ .()\\[\\]+=-]+/)*[\\wа-яА-ЯёЁ .()\\[\\]+=-]*?" +
            "\\.(?:png|jpg|jpeg|gif|bmp|svg|webp|pdf|docx|pptx|xlsx|xls|txt|md|csv|json|zip|7z|rar|exe|apk|aab|py|ps1|cs|java|kt|js|ts|html|htm|css|log|xml|yaml|yml|mp3|mp4|mkv|wav|avi|mov|gguf|bin|iso|jar|drawio)",
        RegexOption.IGNORE_CASE
    )

    /** Находит существующие файлы по путям в тексте: изображения отдельно, прочие файлы отдельно. */
    fun findMedia(text: String): Pair<List<String>, List<String>> {
        if (!text.contains('/')) return emptyList<String>() to emptyList()
        val images = LinkedHashSet<String>()
        val files = LinkedHashSet<String>()
        for (m in PATH_RE.findAll(text)) {
            val p = m.value.trimEnd('.', ',', ')', ']', '"', '\'')
            val f = File(p)
            if (!f.isFile) continue
            if (f.extension.lowercase() in IMAGE_EXT) images.add(p) else files.add(p)
            if (images.size + files.size > 8) break
        }
        return images.toList() to files.toList()
    }

    // ---------- Формулы: LaTeX → юникод ----------

    private val SUP = mapOf(
        '0' to '⁰', '1' to '¹', '2' to '²', '3' to '³', '4' to '⁴', '5' to '⁵', '6' to '⁶',
        '7' to '⁷', '8' to '⁸', '9' to '⁹', '+' to '⁺', '-' to '⁻', '=' to '⁼', '(' to '⁽',
        ')' to '⁾', 'n' to 'ⁿ', 'i' to 'ⁱ', 'a' to 'ᵃ', 'b' to 'ᵇ', 'c' to 'ᶜ', 'd' to 'ᵈ',
        'e' to 'ᵉ', 'f' to 'ᶠ', 'g' to 'ᵍ', 'h' to 'ʰ', 'j' to 'ʲ', 'k' to 'ᵏ', 'l' to 'ˡ',
        'm' to 'ᵐ', 'o' to 'ᵒ', 'p' to 'ᵖ', 'r' to 'ʳ', 's' to 'ˢ', 't' to 'ᵗ', 'u' to 'ᵘ',
        'v' to 'ᵛ', 'w' to 'ʷ', 'x' to 'ˣ', 'y' to 'ʸ', 'z' to 'ᶻ', '*' to '*', '.' to '·'
    )
    private val SUB = mapOf(
        '0' to '₀', '1' to '₁', '2' to '₂', '3' to '₃', '4' to '₄', '5' to '₅', '6' to '₆',
        '7' to '₇', '8' to '₈', '9' to '₉', '+' to '₊', '-' to '₋', '=' to '₌', '(' to '₍',
        ')' to '₎', 'a' to 'ₐ', 'e' to 'ₑ', 'o' to 'ₒ', 'x' to 'ₓ', 'h' to 'ₕ', 'k' to 'ₖ',
        'l' to 'ₗ', 'm' to 'ₘ', 'n' to 'ₙ', 'p' to 'ₚ', 's' to 'ₛ', 't' to 'ₜ', 'i' to 'ᵢ',
        'r' to 'ᵣ', 'u' to 'ᵤ', 'v' to 'ᵥ'
    )

    private fun toSuperSub(text: String, sup: Boolean): String {
        val map = if (sup) SUP else SUB
        val sb = StringBuilder()
        for (c in text) {
            val rep = map[c]
            if (rep != null) sb.append(rep) else sb.append(if (sup) "^$c" else "_$c")
        }
        return sb.toString()
    }

    private val SYMBOLS: List<Pair<String, String>> = listOf(
        "\\\\varepsilon" to "ε", "\\\\epsilon" to "ε", "\\\\vartheta" to "ϑ", "\\\\varphi" to "φ",
        "\\\\alpha" to "α", "\\\\beta" to "β", "\\\\gamma" to "γ", "\\\\delta" to "δ",
        "\\\\zeta" to "ζ", "\\\\eta" to "η", "\\\\theta" to "θ", "\\\\iota" to "ι",
        "\\\\kappa" to "κ", "\\\\lambda" to "λ", "\\\\mu" to "μ", "\\\\nu" to "ν",
        "\\\\xi" to "ξ", "\\\\pi" to "π", "\\\\rho" to "ρ", "\\\\sigma" to "σ",
        "\\\\tau" to "τ", "\\\\phi" to "φ", "\\\\chi" to "χ", "\\\\psi" to "ψ",
        "\\\\omega" to "ω", "\\\\Delta" to "Δ", "\\\\Theta" to "Θ", "\\\\Lambda" to "Λ",
        "\\\\Xi" to "Ξ", "\\\\Pi" to "Π", "\\\\Sigma" to "Σ", "\\\\Phi" to "Φ",
        "\\\\Psi" to "Ψ", "\\\\Omega" to "Ω", "\\\\Gamma" to "Γ",
        "\\\\simeq" to "≃", "\\\\sim" to "~",
        "\\\\subseteq" to "⊆", "\\\\supseteq" to "⊇", "\\\\subset" to "⊂", "\\\\supset" to "⊃",
        "\\\\notin" to "∉", "\\\\in\\b" to "∈",
        "\\\\iiint" to "∭", "\\\\iint" to "∬", "\\\\oint" to "∮", "\\\\int" to "∫",
        "\\\\Leftrightarrow" to "⇔", "\\\\Rightarrow" to "⇒", "\\\\Leftarrow" to "⇐",
        "\\\\leftrightarrow" to "↔", "\\\\rightarrow" to "→", "\\\\leftarrow" to "←",
        "\\\\mapsto" to "↦", "\\\\uparrow" to "↑", "\\\\downarrow" to "↓",
        "\\\\cdot" to "·", "\\\\times" to "×", "\\\\div" to "÷", "\\\\pm" to "±", "\\\\mp" to "∓",
        "\\\\leq?" to "≤", "\\\\geq?" to "≥", "\\\\neq?" to "≠", "\\\\approx" to "≈", "\\\\equiv" to "≡",
        "\\\\infty" to "∞", "\\\\sum" to "∑", "\\\\prod" to "∏", "\\\\partial" to "∂", "\\\\nabla" to "∇",
        "\\\\cup" to "∪", "\\\\cap" to "∩", "\\\\forall" to "∀", "\\\\exists" to "∃",
        "\\\\varnothing" to "∅", "\\\\emptyset" to "∅", "\\\\propto" to "∝",
        "\\\\parallel" to "∥", "\\\\perp" to "⊥", "\\\\angle" to "∠", "\\\\triangle" to "△",
        "\\\\square" to "□", "\\\\circ" to "∘", "\\\\prime" to "′", "\\\\ldots" to "…", "\\\\dots" to "…",
        "\\\\hbar" to "ℏ", "\\\\ell" to "ℓ", "\\\\aleph" to "ℵ",
        "\\\\oplus" to "⊕", "\\\\otimes" to "⊗", "\\\\ominus" to "⊖", "\\\\odot" to "⊙",
        "\\\\langle" to "⟨", "\\\\rangle" to "⟩", "\\\\lceil" to "⌈", "\\\\rceil" to "⌉",
        "\\\\lfloor" to "⌊", "\\\\rfloor" to "⌋", "\\\\ohm" to "Ω", "\\\\degree" to "°",
        "\\\\to\\b" to "→", "\\\\%" to "%"
    )

    private val FORMULA_RE = Regex(
        "\\$\\$([\\s\\S]+?)\\$\\$|\\$([^$\r\n]+)\\$|\\\\\\(([\\s\\S]+?)\\\\\\)|\\\\\\[([\\s\\S]+?)\\\\\\]"
    )

    /** Переводит $...$ / $$...$$ / \(...\) / \[...\] LaTeX-формулы в читаемый юникод. */
    fun mathToUnicode(text: String): String {
        if (!text.contains('$') && !text.contains("\\(") && !text.contains("\\[")) return text
        return FORMULA_RE.replace(text) { m ->
            val f = (1..4).firstOrNull { m.groups[it] != null && m.groups[it]!!.value.isNotEmpty() }
                ?.let { m.groups[it]!!.value } ?: return@replace m.value
            convertFormula(f)
        }
    }

    private fun convertFormula(input: String): String {
        var r = input
        r = r.replace(Regex("\\\\vec\\s*\\{([^{}]+)\\}"), "$1\u20D7")
            .replace(Regex("\\\\vec\\s*([A-Za-z])"), "$1\u20D7")
        r = r.replace(Regex("\\\\bar\\s*\\{([^{}]+)\\}"), "$1\u0305")
            .replace(Regex("\\\\hat\\s*\\{([^{}]+)\\}"), "$1\u0302")
            .replace(Regex("\\\\dot\\s*\\{([^{}]+)\\}"), "$1\u0307")
        r = r.replace(Regex("\\\\overrightarrow\\s*\\{([^{}]+)\\}"), "$1\u20D7")
            .replace(Regex("\\\\underline\\s*\\{([^{}]+)\\}"), "$1\u0332")
        r = r.replace(Regex("\\\\left\\s*(?=[(\\[|.])"), "")
            .replace(Regex("\\\\right\\s*(?=[)\\]|.])"), "")
        for ((pat, rep) in SYMBOLS) r = r.replace(Regex(pat), rep)
        r = r.replace(Regex("\\^\\\\circ"), "°")
        var pass = 0
        while (r.contains("^{") && pass < 8) {
            val nr = Regex("\\^\\{([^{}]*)\\}").replace(r) { mm -> toSuperSub(mm.groupValues[1], true) }
            if (nr == r) break
            r = nr; pass++
        }
        pass = 0
        while (r.contains("_{") && pass < 8) {
            val nr = Regex("_\\{([^{}]*)\\}").replace(r) { mm -> toSuperSub(mm.groupValues[1], false) }
            if (nr == r) break
            r = nr; pass++
        }
        r = Regex("\\^([0-9A-Za-z])").replace(r) { mm -> toSuperSub(mm.groupValues[1], true) }
        r = Regex("_([0-9A-Za-z])").replace(r) { mm -> toSuperSub(mm.groupValues[1], false) }
        pass = 0
        while (pass < 8) {
            val before = r
            r = r.replace(Regex("\\\\[dt]?frac\\s*\\{([^{}]+)\\}\\s*\\{([^{}]+)\\}"), "($1)⁄($2)")
            r = r.replace(Regex("\\\\sqrt\\s*\\[\\s*([^\\]]+)\\s*]\\s*\\{([^{}]+)\\}"), "($2)^(1/($1))")
            r = r.replace(Regex("\\\\sqrt\\s*\\{([^{}]+)\\}"), "√($1)")
            if (r == before) break
            pass++
        }
        r = r.replace(Regex("\\\\sqrt\\s*([A-Za-z0-9])"), "√$1")
        r = r.replace(
            Regex("\\\\(arccos|arcsin|arctan|cosh|sinh|tanh|cos|sin|tan|cot|sec|csc|ln|log|lg|lim|max|min|exp|deg|det|gcd|inf|sup|arg)\\b"),
            "$1"
        )
        r = r.replace(Regex("\\\\[,;:!]"), " ")
            .replace(Regex("\\\\quad"), "  ")
            .replace(Regex("\\\\qquad"), "   ")
            .replace(Regex("\\\\\\s"), " ")
        r = r.replace(Regex("\\\\text[a-z]*\\s*\\{([^{}]*)\\}"), "$1")
            .replace(Regex("\\\\math[a-z]*\\s*\\{([^{}]*)\\}"), "$1")
            .replace(Regex("\\\\operatorname\\s*\\{([^{}]*)\\}"), "$1")
        r = r.replace(Regex("\\\\boxed\\s*\\{([^{}]+)\\}"), "[$1]")
        r = r.replace("{", "").replace("}", "")
        r = r.replace(Regex("\\\\([A-Za-z]+)"), "$1")
        return r.trim()
    }
}
