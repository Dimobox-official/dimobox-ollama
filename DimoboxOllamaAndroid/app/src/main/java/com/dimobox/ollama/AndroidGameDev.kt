package com.dimobox.ollama

import android.content.Context
import android.util.AtomicFile
import org.json.JSONObject
import java.io.File
import java.io.OutputStream
import java.util.UUID
import java.util.zip.ZipEntry
import java.util.zip.ZipOutputStream

object AndroidGameDev {
    const val NAME = "android_game_dev"
    const val EXTRA_PROJECT = "game_project"
    const val LEGACY_ID = "neon-track"
    private val projectId = Regex("[a-z0-9-]{1,50}")

    data class Choice(val id: String, val ru: String, val en: String, val words: String) {
        fun label(context: Context) = if (isRussian(context)) ru else en
    }

    data class Project(val id: String, val title: String, val source: File) {
        val path get() = "games/$id/index.html"
    }

    val modes = listOf(
        Choice("race", "Гонки", "Racing", "гонк|трасс|runner|race|racing|drive"),
        Choice("maze", "Лабиринт", "Maze", "лабиринт|maze"),
        Choice("collect", "Сбор предметов", "Collect items", "собира|собрать|сбор|collect|treasure"),
        Choice("survive", "Выживание", "Survival", "выжив|surviv|dodge|уклон")
    )

    val themes = listOf(
        Choice("neon", "Неон", "Neon", "неон|neon|кибер|cyber"),
        Choice("space", "Космос", "Space", "косм|планет|лун|space|planet|moon"),
        Choice("forest", "Лес", "Forest", "лес|джунгл|forest|jungle"),
        Choice("desert", "Пустыня", "Desert", "пустын|песчан|desert|sand"),
        Choice("ice", "Лёд", "Ice", "снеж|снег|льд|лёд|лед|ice|snow|arctic"),
        Choice("ocean", "Океан", "Ocean", "океан|подвод|морск|ocean|underwater"),
        Choice("candy", "Сладости", "Candy", "слад|конфет|candy|sweets"),
        Choice("castle", "Замок", "Castle", "замок|замк|средневек|castle|medieval")
    )

    val plugin = PluginTools.Plugin(
        NAME, "GameDev для Android",
        "Create an original offline Android 3D mini-game in a new editable project. " +
            "Choose game mechanics and theme from the arguments. Supports touch and keyboard. " +
            "After creating, tell the user to open Games in Dimobox to play or export a Java project for Termux.",
        "builtin", "", "", "", "",
        listOf(
            PluginTools.Arg("title", "An original name for the game"),
            PluginTools.Arg("mode", "race, maze, collect or survive"),
            PluginTools.Arg("theme", "neon, space, forest, desert, ice, ocean, candy or castle")
        )
    )

    private fun isRussian(context: Context) =
        context.resources.configuration.locales[0].language == "ru"

    private fun folder(context: Context) = File(context.filesDir, "workspace/games")

    fun argumentsFrom(text: String): JSONObject {
        fun match(choices: List<Choice>) = choices.firstOrNull {
            Regex(it.words, RegexOption.IGNORE_CASE).containsMatchIn(text)
        }?.id ?: ""
        val title = Regex("[«“\"]([^»”\"]{1,60})[»”\"]").find(text)?.groupValues?.get(1).orEmpty()
        return JSONObject().put("mode", match(modes)).put("theme", match(themes)).put("title", title)
    }

    @Synchronized
    fun create(context: Context, args: JSONObject): Project {
        val mode = modes.firstOrNull { it.id == args.optString("mode") } ?: modes.first()
        val theme = themes.firstOrNull { it.id == args.optString("theme") } ?: themes.first()
        val title = args.optString("title").trim().take(60).ifBlank {
            "${mode.label(context)} · ${theme.label(context)}"
        }
        val id = "${mode.id}-${theme.id}-${UUID.randomUUID().toString().take(8)}"
        val dir = File(folder(context), id)
        check(dir.mkdirs()) { "Could not create game project" }
        val source = File(dir, "index.html")
        val config = JSONObject().put("title", title).put("mode", mode.id).put("theme", theme.id)
            .put("language", if (isRussian(context)) "ru" else "en")
        val asset = context.assets.open("game-studio.html").bufferedReader().use { it.readText() }
        // Keep user text inside the JSON value when the HTML parser reads the script.
        val html = asset.replace("__DIMOBOX_GAME_CONFIG__", config.toString().replace("<", "\\u003c"))
        File(dir, "game.json").writeText(config.toString())
        source.writeText(html)
        return Project(id, title, source)
    }

    private fun existing(dir: File): Project? {
        val source = File(dir, "index.html")
        if (!source.isFile) return null
        val title = runCatching { JSONObject(File(dir, "game.json").readText()).getString("title") }
            .getOrDefault(dir.name)
        return Project(dir.name, title, source)
    }

    fun projects(context: Context): List<Project> = folder(context).listFiles().orEmpty()
        .filter { it.isDirectory && it.name != LEGACY_ID && projectId.matches(it.name) }
        .mapNotNull(::existing).sortedByDescending { it.source.lastModified() }

    @Synchronized
    fun open(context: Context, id: String): Project {
        require(projectId.matches(id))
        val dir = File(folder(context), id)
        if (id == LEGACY_ID) {
            val file = File(dir, "index.html")
            val bundled = context.assets.open("neon-track.html").use { it.readBytes() }
            val cache = AtomicFile(file)
            val current = if (file.isFile) runCatching { cache.readFully() }.getOrNull() else null
            if (current == null || !current.contentEquals(bundled)) {
                check(dir.isDirectory || dir.mkdirs())
                val stream = cache.startWrite()
                try {
                    stream.write(bundled)
                    cache.finishWrite(stream)
                } catch (e: Exception) {
                    cache.failWrite(stream)
                    throw e
                }
            }
            return Project(id, context.getString(R.string.game_legacy_title), file)
        }
        return requireNotNull(existing(dir)) { "Game project was not found" }
    }

    fun result(context: Context, project: Project) =
        context.getString(R.string.game_created, project.title, project.path)

    fun export(project: Project, destination: OutputStream) {
        val packageName = if (project.id == LEGACY_ID) "com.dimobox.neontrack"
            else "com.dimobox.game.${project.id.replace('-', '_')}"
        val root = project.id
        val safeLabel = project.title.filter { it.isLetterOrDigit() || it in " -·" }.trim().ifBlank { "Dimobox Game" }
        ZipOutputStream(destination).use { zip ->
            fun add(path: String, data: ByteArray) {
                zip.putNextEntry(ZipEntry("$root/$path"))
                zip.write(data)
                zip.closeEntry()
            }
            add("AndroidManifest.xml", MANIFEST.replace("APP_PACKAGE", packageName).replace("APP_LABEL", safeLabel).toByteArray())
            add("src/${packageName.replace('.', '/')}/MainActivity.java", ACTIVITY.replace("APP_PACKAGE", packageName).toByteArray())
            add("assets/index.html", project.source.readBytes())
            add("README.txt", "build-apk $root $root.apk\n".toByteArray())
        }
    }

    private const val MANIFEST = """
<manifest xmlns:android="http://schemas.android.com/apk/res/android" package="APP_PACKAGE">
    <uses-sdk android:minSdkVersion="24" android:targetSdkVersion="36"/>
    <application android:label="APP_LABEL" android:theme="@android:style/Theme.Material.NoActionBar">
        <activity android:name=".MainActivity" android:exported="true">
            <intent-filter>
                <action android:name="android.intent.action.MAIN"/>
                <category android:name="android.intent.category.LAUNCHER"/>
            </intent-filter>
        </activity>
    </application>
</manifest>
"""

    private const val ACTIVITY = """
package APP_PACKAGE;

import android.app.Activity;
import android.graphics.Color;
import android.graphics.Insets;
import android.os.Build;
import android.os.Bundle;
import android.view.View;
import android.view.WindowInsets;
import android.webkit.WebView;
import android.webkit.WebViewClient;
import android.widget.FrameLayout;

public class MainActivity extends Activity {
    @Override public void onCreate(Bundle state) {
        super.onCreate(state);
        WebView view = new WebView(this);
        view.getSettings().setJavaScriptEnabled(true);
        view.getSettings().setAllowFileAccess(false);
        view.getSettings().setAllowContentAccess(false);
        view.getSettings().setBlockNetworkLoads(true);
        view.setWebViewClient(new WebViewClient() {
            @Override public boolean shouldOverrideUrlLoading(WebView w, android.webkit.WebResourceRequest request) {
                return true;
            }
        });
        FrameLayout root = new FrameLayout(this);
        root.setBackgroundColor(Color.rgb(16, 21, 40));
        root.addView(view, new FrameLayout.LayoutParams(-1, -1));
        if (Build.VERSION.SDK_INT >= 35) {
            root.setOnApplyWindowInsetsListener(new View.OnApplyWindowInsetsListener() {
                @Override public WindowInsets onApplyWindowInsets(View v, WindowInsets insets) {
                    Insets safe = insets.getInsets(WindowInsets.Type.systemBars() | WindowInsets.Type.displayCutout());
                    v.setPadding(safe.left, safe.top, safe.right, safe.bottom);
                    return WindowInsets.CONSUMED;
                }
            });
        }
        setContentView(root);
        view.loadUrl("file:///android_asset/index.html");
    }
}
"""
}
