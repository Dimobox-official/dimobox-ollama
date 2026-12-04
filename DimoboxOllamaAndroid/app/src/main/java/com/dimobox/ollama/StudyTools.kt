package com.dimobox.ollama

import android.content.Context
import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.graphics.Path
import org.json.JSONArray
import org.json.JSONObject
import java.io.File
import java.math.BigInteger
import kotlin.math.abs

object StudyTools {
    val request = Regex("""(?iu)дроб|уравнени|вектор|черт[её]ж|диаграм|таблиц|рисунок|нарисуй|разбор.{0,30}предложени|синтаксическ|сочинени|доклад|презентаци|эйлер|fraction|equation|vector|geometry|diagram|chart|table|drawing|essay|report|presentation|euler|sentence.{0,20}(?:parse|analysis)""")
    const val instructions =
        "When asked for a study artifact, use the app renderer: output one JSON object. " +
            "Required: kind, title. Schemas: table uses rows (array of arrays of string cells, first row headings); " +
            "chart uses labels and values (matching arrays), style: bar, line or pie; geometry uses points (array of [x,y], closed polygon) " +
            "and optional labels; drawing uses paths (array of strokes, each an array of [x,y]); " +
            "fraction uses a,b (strings like '2/3'), op ('+','-','*','/'); equation solves ax+b=c, fields a,b,c (integers or fraction strings); " +
            "vector uses a,b (arrays of 2 or 3 integer or fraction coordinates), op ('+','-','dot'); " +
            "sentence uses words (tokens in original order), marks (one per word: subject, predicate, modifier, object, adverb or none), " +
            "and links (objects from, to, label with the grammatical question; indices start at zero). " +
            "euler uses sets (two or three short set names); overlapping circles. " +
            "document for essays and reports; slides for presentations. Both use sections (objects heading and text). Every section needs text. Follow any attached photo of a plan. " +
            "Copy values from the user's problem. Do not invent missing data. If unsupported or ambiguous, " +
            "return {\"kind\":\"explain\",\"text\":\"your answer or clarification\"}. No code, no markdown."

    fun explicitFraction(text: String, title: String): JSONObject? {
        val match = Regex("""(?<![\d/])([+-]?\d{1,12}/[+-]?\d{1,12})\s*([+−*×÷/-])\s*([+-]?\d{1,12}/[+-]?\d{1,12})(?![\d/])""").find(text) ?: return null
        val op = match.groupValues[2].replace('−', '-').replace('×', '*').replace('÷', '/')
        return JSONObject().put("kind", "fraction").put("title", title).put("a", match.groupValues[1])
            .put("b", match.groupValues[3]).put("op", op)
    }

    fun explicitEquation(text: String, title: String): JSONObject? {
        val normalized = text.replace('−', '-')
        val match = Regex("""(?iu)^(?:(?:реши(?:те)?\s+уравнение|solve(?:\s+the\s+equation)?)\s*[:：]?\s*)?([+-]?\s*(?:\d{1,12}(?:/\d{1,12})?)?)\s*[xх](?:\s*([+-])\s*(\d{1,12}(?:/\d{1,12})?))?\s*=\s*([+-]?\s*\d{1,12}(?:/\d{1,12})?)\s*[.!?]?$""")
            .matchEntire(normalized.trim()) ?: return null
        val (coefficient, sign, offset, result) = match.destructured
        val a = when (val clean = coefficient.filterNot(Char::isWhitespace)) {
            "", "+" -> "1"
            "-" -> "-1"
            else -> clean
        }
        return JSONObject().put("kind", "equation").put("title", title).put("a", a)
            .put("b", if (offset.isEmpty()) "0" else sign + offset)
            .put("c", result.filterNot(Char::isWhitespace))
    }

    fun explicitParabola(text: String, vertexLabel: String): JSONObject? {
        val expression = text.lowercase().replace("²", "^2").replace('−', '-')
            .replace('х', 'x').replace('у', 'y').filterNot(Char::isWhitespace)
        val match = Regex("""y=([+-]?(?:\d{1,5}(?:[.,]\d{1,6})?)?)\*?x\^2(?:([+-](?:\d{1,5}(?:[.,]\d{1,6})?)?)\*?x)?([+-]\d{1,5}(?:[.,]\d{1,6})?)?(?=[.!?;]?$)""")
            .find(expression) ?: return null
        fun coefficient(index: Int) = when (val value = match.groupValues[index]) {
            "" -> if (index == 1) 1.0 else 0.0
            "+" -> 1.0
            "-" -> -1.0
            else -> value.replace(',', '.').toDouble()
        }
        val a = coefficient(1)
        if (a == 0.0) return null
        val b = coefficient(2)
        val c = coefficient(3)
        val vertex = -b / (2 * a)
        val height = a * vertex * vertex + b * vertex + c
        val points = JSONArray()
        for (i in -26..26) {
            val x = vertex + i / 5.0
            points.put(JSONArray().put(x).put(a * x * x + b * x + c))
        }
        val format = java.text.DecimalFormat("0.######")
        val caption = vertexLabel + " (" + format.format(vertex) + "; " + format.format(height) + ")"
        return JSONObject().put("kind", "drawing").put("title", match.value)
            .put("paths", JSONArray().put(points)).put("caption", caption).put("axes", true)
    }

    fun explicitGeometry(text: String, title: String): JSONObject? {
        if (!Regex("""(?iu)черт[её]ж|нарисуй|треугольник|многоугольник|geometry|diagram|draw|triangle|polygon""")
                .containsMatchIn(text)) return null
        val coordinates = Regex("""(?iu)(?<![\p{L}\p{N}])([\p{L}][\p{L}\p{N}]{0,5})\s*\(\s*([+-]?\d+(?:\.\d+)?)\s*[,;]\s*([+-]?\d+(?:\.\d+)?)\s*\)""")
            .findAll(text).take(21).toList()
        if (coordinates.size !in 3..20 ||
            coordinates.map { it.groupValues[1].lowercase() }.distinct().size != coordinates.size) return null
        val points = JSONArray()
        val labels = JSONArray()
        for (coordinate in coordinates) {
            val (_, label, x, y) = coordinate.groupValues
            val vx = x.toDoubleOrNull() ?: return null
            val vy = y.toDoubleOrNull() ?: return null
            if (!vx.isFinite() || !vy.isFinite()) return null
            points.put(JSONArray().put(vx).put(vy))
            labels.put(label)
        }
        return JSONObject().put("kind", "geometry").put("title", title).put("points", points).put("labels", labels)
    }

    private data class Fraction private constructor(val n: BigInteger, val d: BigInteger) {
        companion object {
            fun of(n: BigInteger, d: BigInteger): Fraction {
                require(d.signum() != 0) { "Denominator cannot be zero." }
                val gcd = n.gcd(d)
                val sign = BigInteger.valueOf(d.signum().toLong())
                return Fraction(n.divide(gcd).multiply(sign), d.divide(gcd).abs())
            }
            fun parse(value: String): Fraction {
                require(value.trim().matches(Regex("""[+-]?\d{1,12}(?:/[+-]?\d{1,12})?"""))) { "Use integers or fractions a/b." }
                val parts = value.trim().split('/')
                return of(parts[0].toBigInteger(), parts.getOrNull(1)?.toBigInteger() ?: BigInteger.ONE)
            }
        }
        operator fun plus(other: Fraction) = of(n * other.d + other.n * d, d * other.d)
        operator fun minus(other: Fraction) = of(n * other.d - other.n * d, d * other.d)
        operator fun times(other: Fraction) = of(n * other.n, d * other.d)
        operator fun div(other: Fraction) = of(n * other.d, d * other.n)
        override fun toString() = if (d == BigInteger.ONE) "$n" else "$n/$d"
        fun double() = n.toDouble() / d.toDouble()
    }

    fun render(context: Context, reply: String, imagePath: String? = null): String {
        require(reply.length <= 24000) { "Study document is too large." }
        val first = reply.indexOf('{')
        val last = reply.lastIndexOf('}')
        if (first < 0 || last <= first) return reply
        val raw = reply.substring(first, last + 1)
        val data = runCatching { JSONObject(raw) }.recoverCatching {
            JSONObject(raw.replace('“', '"').replace('”', '"'))
        }.getOrElse { return reply }
        val kind = data.getString("kind")
        if (kind == "explain") return data.getString("text")
        val title = data.optString("title", "Dimobox").take(60)
        val en = context.resources.configuration.locales[0].language != "ru"
        val dir = File(context.filesDir, "attachments/study").apply { mkdirs() }
        val name = "study-${java.util.UUID.randomUUID()}"
        if (kind == "document" || kind == "slides") return writeDocument(data, title, kind == "slides", dir, name, imagePath)
        val canvas = Sheet(900, 590)
        var result = title
        val file = File(dir, "$name.png")
        var csv: File? = null
        try {
            canvas.label(title, 42f, 60f, 34f)
            when (kind) {
                "table" -> {
                    val rows = data.getJSONArray("rows")
                    require(rows.length() in 1..13) { "Use at most 13 table rows." }
                    val columns = rows.getJSONArray(0).length()
                    require(columns in 1..7) { "Use 1–7 columns." }
                    val cells = (0 until rows.length()).map { i ->
                        val row = rows.getJSONArray(i)
                        require(row.length() == columns) { "Table rows must have the same number of columns." }
                        (0 until columns).map { row.getString(it).replace('\n', ' ').take(200) }
                    }
                    val width = 816f / columns
                    cells.forEachIndexed { i, row -> row.forEachIndexed { j, cell ->
                        val x = 42 + j * width
                        val y = 88f + i * 36
                        canvas.box(x, y, x + width - 1, y + 35, if (i == 0) 0xffcfe5ff.toInt() else 0xffeef3fb.toInt())
                        canvas.label(cell, x + 7, y + 24, 17f, width - 14)
                    } }
                    csv = File(dir, "$name.csv")
                    csv.writeText("\uFEFF" + cells.joinToString("\r\n") { row ->
                        row.joinToString(",") { value ->
                            val safe = if (value.trimStart().firstOrNull() in listOf('=', '+', '-', '@') &&
                                value.toBigDecimalOrNull() == null) "'$value" else value
                            "\"${safe.replace("\"", "\"\"")}\""
                        }
                    }, Charsets.UTF_8)
                }
                "chart" -> {
                    val labels = data.getJSONArray("labels")
                    val values = data.getJSONArray("values")
                    require(values.length() in 1..10 && values.length() == labels.length()) { "Provide 1–10 matching labels and values." }
                    val numbers = (0 until values.length()).map { number(values, it) }
                    val style = data.optString("style", "bar")
                    if (style == "pie") {
                        require(numbers.all { it >= 0 } && numbers.sum() > 0) { "Pie charts require positive total and non-negative values." }
                        var angle = -90f
                        numbers.forEachIndexed { index, value ->
                            val sweep = (360 * value / numbers.sum()).toFloat()
                            val color = Color.HSVToColor(floatArrayOf(index * 137.5f % 360, 0.62f, 0.84f))
                            canvas.arc(angle, sweep, color)
                            canvas.box(540f, 124f + index * 36, 555f, 139f + index * 36, color)
                            canvas.label(labels.getString(index) + " · " + values.getString(index), 565f, 139f + index * 36, 17f, 275f)
                            angle += sweep
                        }
                    } else {
                    val min = minOf(0.0, numbers.minOrNull()!!)
                    val max = maxOf(0.0, numbers.maxOrNull()!!)
                    fun y(number: Double) = (475 - 345 * (number - min) / (max - min).coerceAtLeast(1e-9)).toFloat()
                    val zero = y(0.0)
                    val column = 780f / numbers.size
                    canvas.line(55f, zero, 845f, zero)
                    numbers.forEachIndexed { i, value ->
                        val x = 60f + i * column
                        val bar = y(value)
                        if (style == "line") {
                            if (i > 0) canvas.line(x - column / 2, y(numbers[i - 1]), x + column / 2, bar)
                            canvas.box(x + column / 2 - 4, bar - 4, x + column / 2 + 4, bar + 4, 0xff2877c8.toInt())
                        } else canvas.box(x + 8, minOf(zero, bar), x + column - 8, maxOf(zero, bar) + 1, 0xff2877c8.toInt())
                        canvas.label(labels.getString(i), x + 3, 520f, 16f, column - 6)
                        canvas.label(values.getString(i), x + 6, if (value >= 0) bar - 8 else bar + 19, 16f, column - 10)
                    }
                    }
                }
                "geometry", "drawing" -> {
                    val geometry = kind == "geometry"
                    val paths = if (geometry) JSONArray().put(data.optJSONArray("points") ?: data.getJSONArray("geometry"))
                        else data.getJSONArray("paths")
                    require(paths.length() in 1..16) { "Use 1–16 paths." }
                    val lines = (0 until paths.length()).map { i ->
                        val path = paths.getJSONArray(i)
                        require(path.length() in (if (geometry) 3 else 2)..64) { "Invalid number of points." }
                        (0 until path.length()).map { j ->
                            val point = path.getJSONArray(j)
                            number(point, 0) to number(point, 1)
                        }
                    }
                    canvas.plot(lines, geometry, data.optJSONArray("labels"), axes = data.optBoolean("axes"))
                    if (!geometry && data.has("caption")) result = data.optString("caption")
                }
                "sentence" -> {
                    val words = data.getJSONArray("words")
                    val links = data.getJSONArray("links")
                    require(words.length() in 2..12 && links.length() <= 11) { "Use 2–12 words and at most 11 links." }
                    val width = 810f / words.length()
                    val marks = data.optJSONArray("marks")
                    fun x(index: Int) = 45f + (index + 0.5f) * width
                    for (i in 0 until words.length()) {
                        canvas.label(words.getString(i), 45f + i * width, 518f, 18f, width - 2)
                        canvas.mark(45f + i * width, minOf(width - 8, 10f * words.getString(i).length), marks?.optString(i).orEmpty())
                    }
                    for (i in 0 until links.length()) {
                        val link = links.getJSONObject(i)
                        val from = link.getInt("from"); val to = link.getInt("to")
                        require(from in 0 until words.length() && to in 0 until words.length() && from != to) { "Invalid word index." }
                        val y = 468f - i * 31f
                        canvas.line(x(from), 491f, x(from), y)
                        canvas.line(x(from), y, x(to), y)
                        canvas.line(x(to), y, x(to), 491f)
                        canvas.line(x(to), 491f, x(to) - 5, 481f)
                        canvas.line(x(to), 491f, x(to) + 5, 481f)
                        canvas.label(link.optString("label"), minOf(x(from), x(to)) + 6, y - 6, 15f)
                    }
                    result = (0 until words.length()).joinToString(" ") { words.getString(it) }
                }
                "euler" -> {
                    val sets = data.getJSONArray("sets")
                    require(sets.length() in 2..3) { "Provide two or three sets." }
                    for (i in 0 until sets.length()) {
                        val x = listOf(353f, 547f, 450f)[i]
                        val y = if (i == 2) 367f else 265f
                        canvas.circle(x, y, 142f, listOf(0x643a9df0, 0x64ff9340, 0x6478b94f)[i])
                        canvas.label(sets.getString(i), x + if (i == 0) -95f else 41f, y + 15f, 22f, 110f)
                    }
                }
                "fraction" -> {
                    val a = Fraction.parse(data.getString("a")); val b = Fraction.parse(data.getString("b"))
                    val op = data.getString("op")
                    val answer = when (op) { "+" -> a + b; "-" -> a - b; "*" -> a * b; "/" -> a / b; else -> error("Unknown operation.") }
                    result = "$a $op $b = $answer"
                    canvas.fraction(a, 100f); canvas.label(op, 280f, 286f, 40f)
                    canvas.fraction(b, 350f); canvas.label("=", 528f, 286f, 40f)
                    canvas.fraction(answer, 610f)
                }
                "equation" -> {
                    val a = Fraction.parse(data.getString("a")); val b = Fraction.parse(data.getString("b"))
                    val c = Fraction.parse(data.getString("c"))
                    val delta = c - b
                    result = if (a.n.signum() != 0) "x = ${delta / a}"
                    else if (delta.n.signum() == 0) (if (en) "Infinitely many solutions" else "Бесконечно много решений")
                    else if (en) "No solution" else "Нет решений"
                    canvas.label("($a)x + ($b) = $c", 52f, 180f, 32f)
                    canvas.label("($a)x = $c − ($b) = $delta", 52f, 267f, 32f)
                    canvas.label(result, 52f, 355f, 38f)
                }
                "vector" -> {
                    fun vector(name: String): List<Fraction> = data.getJSONArray(name).let { values ->
                        require(values.length() in 2..3) { "Provide 2 or 3 vector coordinates." }
                        (0 until values.length()).map { Fraction.parse(values.getString(it)) }
                    }
                    val a = vector("a"); val b = vector("b"); val op = data.getString("op")
                    require(a.size == b.size) { "Vector dimensions must match." }
                    val output = when (op) {
                        "+" -> a.zip(b, Fraction::plus).joinToString(", ", "(", ")")
                        "-" -> a.zip(b, Fraction::minus).joinToString(", ", "(", ")")
                        "dot" -> a.zip(b, Fraction::times).reduce(Fraction::plus).toString()
                        else -> error("Unknown vector operation.")
                    }
                    result = "a ${if (op == "dot") "·" else op} b = $output"
                    canvas.label("a = ${a.joinToString(", ", "(", ")")}", 48f, 145f, 28f)
                    canvas.label("b = ${b.joinToString(", ", "(", ")")}", 48f, 192f, 28f)
                    if (a.size == 2) canvas.plot(listOf(listOf(0.0 to 0.0, a[0].double() to a[1].double()),
                        listOf(0.0 to 0.0, b[0].double() to b[1].double())), false, null, 235f, 454f)
                    canvas.label(result, 48f, 538f, 32f)
                }
                else -> error("Unknown study document type.")
            }
            canvas.write(file)
            return listOfNotNull(result, file.absolutePath, csv?.absolutePath).joinToString("\n\n")
        } finally {
            canvas.bitmap.recycle()
        }
    }

    private fun number(array: JSONArray, index: Int): Double =
        array.getDouble(index).also { require(it.isFinite() && abs(it) <= 1e9) { "Number is out of range." } }

    private fun writeDocument(data: JSONObject, title: String, slides: Boolean, dir: File, name: String, imagePath: String?): String {
        val sections = data.getJSONArray("sections")
        require(sections.length() in 1..16) { "Use 1–16 sections." }
        val parts = (0 until sections.length()).map { index ->
            val section = sections.getJSONObject(index)
            section.optString("heading") to section.getString("text").also { require(it.isNotBlank()) { "Every section needs text." } }
        }
        val ext = if (slides) "html" else "md"
        val file = File(dir, "$name.$ext")
        if (slides) {
            fun e(value: String) = android.text.TextUtils.htmlEncode(value)
            val image = imagePath?.let {
                "<img alt=\"\" src=\"data:image/jpeg;base64,${Attachments.imageToBase64(it)}\">"
            }.orEmpty()
            file.writeText("<!doctype html><meta charset=utf-8><meta name=viewport content='width=device-width,initial-scale=1'>" +
                "<title>${e(title)}</title><style>body{margin:0;background:#142236;color:white;font:clamp(18px,3vw,34px) system-ui}section{min-height:100vh;box-sizing:border-box;padding:8vw;scroll-snap-align:start;white-space:pre-wrap}html{scroll-snap-type:y mandatory}h1{color:#ffb567}img{display:block;max-height:42vh;max-width:100%;margin-top:24px}@media print{section{break-after:page;color:#15273d;background:white}}</style>" +
                parts.mapIndexed { i, (heading, text) -> "<section><h1>${e(heading)}</h1>${e(text)}${if (i == 0) image else ""}</section>" }.joinToString(""))
        } else file.writeText("# $title\n\n" + parts.joinToString("\n\n") { (heading, text) -> "## $heading\n\n$text" })
        return "$title\n\n${file.absolutePath}"
    }

    private class Sheet(width: Int, height: Int) {
        val bitmap = Bitmap.createBitmap(width, height, Bitmap.Config.ARGB_8888)
        private val canvas = Canvas(bitmap).apply { drawColor(Color.WHITE) }
        private val paint = Paint(Paint.ANTI_ALIAS_FLAG)
        private val ink = 0xff15273d.toInt()

        fun label(text: String, x: Float, y: Float, size: Float, max: Float = 800f) {
            paint.style = Paint.Style.FILL; paint.color = ink; paint.textSize = size
            val end = paint.breakText(text, true, max, null)
            canvas.drawText(if (end < text.length) text.take((end - 1).coerceAtLeast(0)) + "…" else text, x, y, paint)
        }
        fun box(x: Float, y: Float, right: Float, bottom: Float, color: Int) {
            paint.style = Paint.Style.FILL; paint.color = color
            canvas.drawRect(x, y, right, bottom, paint)
        }
        fun line(x: Float, y: Float, right: Float, bottom: Float, color: Int = ink) {
            paint.color = color; paint.strokeWidth = 2f
            canvas.drawLine(x, y, right, bottom, paint)
        }
        fun circle(x: Float, y: Float, radius: Float, color: Int) {
            paint.style = Paint.Style.FILL; paint.color = color
            canvas.drawCircle(x, y, radius, paint)
            paint.style = Paint.Style.STROKE; paint.color = ink; paint.strokeWidth = 2f
            canvas.drawCircle(x, y, radius, paint)
            paint.style = Paint.Style.FILL
        }
        fun arc(start: Float, sweep: Float, color: Int) {
            paint.style = Paint.Style.FILL; paint.color = color
            canvas.drawArc(80f, 118f, 485f, 523f, start, sweep, true, paint)
        }
        fun mark(x: Float, width: Float, role: String) {
            if (width <= 0 || role.isEmpty() || role == "none") return
            if (role == "subject" || role == "predicate") {
                line(x, 524f, x + width, 524f)
                if (role == "predicate") line(x, 528f, x + width, 528f)
            } else {
                var at = 0f
                while (at < width) {
                    if (role == "modifier") {
                        line(x + at, 524f, x + minOf(at + 3, width), 521f)
                        line(x + minOf(at + 3, width), 521f, x + minOf(at + 6, width), 524f)
                        at += 6
                    } else {
                        line(x + at, 524f, x + minOf(at + 6, width), 524f)
                        if (role == "adverb" && at + 8 < width) line(x + at + 8, 524f, x + at + 9, 524f)
                        at += 11
                    }
                }
            }
        }
        fun fraction(value: Fraction, x: Float) {
            if (value.d == BigInteger.ONE) label(value.toString(), x, 286f, 33f, 145f)
            else {
                label("${value.n}", x, 245f, 32f, 145f)
                line(x, 266f, x + 148, 266f)
                label("${value.d}", x, 310f, 32f, 145f)
            }
        }
        fun plot(lines: List<List<Pair<Double, Double>>>, closed: Boolean, labels: JSONArray?,
                 top: Float = 120f, bottom: Float = 510f, axes: Boolean = false) {
            val all = lines.flatten()
            val xMin = all.minOf { it.first }; val yMin = all.minOf { it.second }
            val xSpan = all.maxOf { it.first } - xMin; val ySpan = all.maxOf { it.second } - yMin
            require(xSpan > 0 || ySpan > 0) { "Points must not all coincide." }
            val scale = minOf(if (xSpan > 0) 720 / xSpan else Double.MAX_VALUE,
                if (ySpan > 0) (bottom - top) / ySpan else Double.MAX_VALUE)
            val xPad = (900 - xSpan * scale) / 2
            val yPad = (bottom - top - ySpan * scale) / 2
            fun x(v: Double) = (xPad + (v - xMin) * scale).toFloat()
            fun y(v: Double) = (bottom - yPad - (v - yMin) * scale).toFloat()
            if (axes) {
                val zeroX = x(0.0)
                val zeroY = y(0.0)
                val color = 0xff8894a5.toInt()
                if (zeroY in top..bottom) {
                    line(72f, zeroY, 828f, zeroY, color)
                    label("x", 836f, zeroY - 5f, 16f, 20f)
                }
                if (zeroX in 72f..828f) {
                    line(zeroX, top, zeroX, bottom, color)
                    label("y", zeroX + 6f, top - 8f, 16f, 20f)
                }
            }
            lines.forEachIndexed { index, points ->
                val path = Path().apply {
                    moveTo(x(points[0].first), y(points[0].second))
                    for (point in points.drop(1)) lineTo(x(point.first), y(point.second))
                    if (closed) close()
                }
                paint.style = Paint.Style.STROKE; paint.strokeWidth = 4f
                paint.color = if (index % 2 == 0) 0xff1375b5.toInt() else 0xffb9571b.toInt()
                canvas.drawPath(path, paint)
                if (closed) points.forEachIndexed { i, p ->
                    label(labels?.optString(i)?.takeIf { it.isNotBlank() } ?: ('A' + i).toString(),
                        x(p.first) + 9, y(p.second) - 7, 22f, 90f)
                }
            }
        }
        fun write(file: File) {
            file.outputStream().use { check(bitmap.compress(Bitmap.CompressFormat.PNG, 100, it)) }
        }
    }
}
