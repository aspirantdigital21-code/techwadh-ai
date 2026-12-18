package com.techwadh.ai

import android.app.AlertDialog
import android.graphics.Typeface
import android.text.InputType
import android.view.Gravity
import android.widget.*
import androidx.core.view.*
import androidx.core.widget.doAfterTextChanged
import androidx.recyclerview.widget.*
import com.techwadh.ai.Saffron.accent
import com.techwadh.ai.Saffron.bg
import com.techwadh.ai.Saffron.ink
import com.techwadh.ai.Saffron.muted
import com.techwadh.ai.Saffron.surface
import java.net.HttpURLConnection
import java.net.URL
import kotlinx.coroutines.*
import org.json.JSONArray
import org.json.JSONObject

internal fun MainActivity.settings() {
    val dialog = android.app.Dialog(this, R.style.AppTheme)
    val v =
        col().apply {
            setPadding(dp(18))
            setBackgroundColor(bg)
        }
    var group = v
    fun section(name: String) {
        gap(v, 20)
        v.addView(label(name, 19f, accent).apply { typeface = Typeface.SERIF })
        gap(v)
        group =
            col().apply {
                background = shape(surface, 18, true)
                setPadding(dp(2))
            }
        v.addView(group)
    }
    fun item(name: String, click: () -> Unit) {
        group.addView(
            action(name, run = click).apply {
                gravity = Gravity.START or Gravity.CENTER_VERTICAL
                textSize = 15f
                setTypeface(null, Typeface.NORMAL)
                background = Saffron.ripple(shape(surface, 16))
                setTextColor(ink)
            }
        )
    }
    fun toggle(k: String, title: String, default: Boolean) {
        group.addView(
            Switch(this).apply {
                setPadding(dp(13), dp(4), dp(13), dp(4))
                text = title
                minHeight = dp(52)
                textSize = 15f
                setTypeface(null, Typeface.NORMAL)
                background = Saffron.ripple(shape(surface, 16))
                setTextColor(ink)
                isChecked = prefs.getBoolean(k, default)
                setOnCheckedChangeListener { _, b ->
                    prefs.edit().putBoolean(k, b).apply()
                    if (k == "cache" && !b) ResearchCache.clear()
                    if (k == "deep_default") {
                        deep = b
                        updateProgress()
                        render()
                    }
                }
            }
        )
    }
    val top = row()
    top.addView(
        label("Settings", 28f).apply { typeface = Typeface.SERIF },
        LinearLayout.LayoutParams(0, -2, 1f),
    )
    top.addView(action("Done") { dialog.dismiss() })
    v.addView(top)
    section("AI configuration")
    item("NVIDIA and Tavily API keys") { keysDialog() }
    item("Test connections · Uses API quota") { testKeys() }
    toggle("titles", "AI titles · One extra call after first answer", false)
    item("Fallback on model not found · Blank disables") {
        textSetting("fallback", "NVIDIA model ID for HTTP 404", "")
    }
    item("Default model") { modelDialog() }
    item("Custom instructions") { textSetting("instructions", "Custom instructions", "") }
    item("Maximum output tokens") {
        chooseInt("tokens", "Maximum output tokens", arrayOf(1024, 2048, 4096, 8192), 2048) {}
    }
    item("Temperature") {
        sheet(
            "Temperature",
            listOf("0.1", "0.3", "0.7", "1.0"),
            prefs.getFloat("temperature", .3f).toString(),
        ) {
            prefs.edit().putFloat("temperature", it.toFloat()).apply()
        }
    }
    item("Input and output budget") {
        chooseInt(
            "context",
            "Estimated context limit",
            arrayOf(16384, 32768, 65536),
            if (model == ULTRA) 32768 else 16384,
        ) {}
    }
    section("Memory and personalization")
    toggle("remember", "Use saved memories in this workspace", false)
    toggle(
        "previous",
        "When memory is on, include relevant earlier chats from the same workspace",
        false,
    )
    item("Review personal memories") { memories() }
    item("Projects and knowledge") {
        dialog.dismiss()
        projects()
    }
    section("Search and research")
    toggle("ai_planner", "AI search planning · Extra NVIDIA call", false)
    item("Research depth") { researchPicker() }
    item("Request deadline") {
        chooseInt("timeout", "Maximum seconds", arrayOf(60, 120, 180, 300), 180) {}
    }
    section("Background and performance")
    item("Parallel conversations") {
        chooseInt("parallel", "Concurrent requests", arrayOf(1, 2, 3), 2) {}
    }
    toggle("cache", "Reuse first-question searches for 3 minutes", false)
    item("Clear search cache") {
        ResearchCache.clear()
        toast("Cache cleared")
    }
    toggle("retry_busy", "Retry rejected requests up to twice", false)
    section("Chat preferences")
    item("Web search") { toolsSheet(true) }
    if (model == ULTRA) toggle("deep_default", "Deep Think by default", false)
    toggle("background", "Continue when minimized", true)
    toggle("notify", "Completion notifications", true)
    item("Start incognito chat") {
        dialog.dismiss()
        switchTo { ChatStore.newChat(true) }
    }
    section("Appearance · Light Saffron")
    item("Chat font size") {
        chooseInt("font", "Font size", arrayOf(14, 16, 18, 20), 16) {
            input.textSize = font
            render()
        }
    }
    toggle("motion", "Interface animations", true)
    toggle("haptic", "Haptic feedback", true)
    section("Voice")
    item("Playback speed") {
        chooseInt("speed", "Speed in percent", arrayOf(75, 100, 125, 150, 175), 100) {}
    }
    item("Reading voice") {
        val voices =
            tts?.voices
                .orEmpty()
                .filter { it.locale.language == language.language }
                .sortedBy { it.name }
        if (voices.isEmpty()) toast("No matching voices installed")
        else
            sheet(
                "Android voices",
                voices.map { it.name },
                prefs.getString("voice", "").orEmpty(),
            ) {
                prefs.edit().putString("voice", it).apply()
            }
    }
    item("Voice typing") {
        dialog.dismiss()
        voice()
    }
    item("Read a sample aloud") { speak("Welcome to Techwadh AI") }
    item("Speech language · " + language.displayName) {
        val locales = tts?.availableLanguages.orEmpty().sortedBy { it.displayName }
        if (locales.isEmpty()) toast("No speech languages available")
        else
            AlertDialog.Builder(this)
                .setTitle("Read aloud and dictation")
                .setItems(locales.map { it.displayName }.toTypedArray()) { _, i ->
                    prefs.edit().putString("language", locales[i].toLanguageTag()).apply()
                    dialog.dismiss()
                    settings()
                }
                .show()
    }
    section("Data and privacy")
    item("Usage and private diagnostics") { diagnostics() }
    item("Export chat backup · Plaintext JSON") {
        saveFile(Documents.backup(ChatStore.chats), "json")
    }
    item("Import chat backup · Up to 2 MB") { pick("import") }
    item("Export current chat") { exportAnswer(export(active())) }
    item("Export saved chats (${ChatStore.chats.size})") {
        saveFile(ChatStore.chats.joinToString("\n") { export(it) })
    }
    item("Manage saved chats") {
        dialog.dismiss()
        layout.openDrawer(side, motion)
    }
    item("Delete all saved conversations") {
        if (ChatRuntime.jobs.isNotEmpty())
            toast("Finish active responses before deleting all chats")
        else
            AlertDialog.Builder(this)
                .setMessage("Permanently delete all saved conversations on this device?")
                .setNegativeButton("Cancel", null)
                .setPositiveButton("Delete") { _, _ ->
                    if (ChatRuntime.jobs.isEmpty()) {
                        ChatStore.chats.clear()
                        drafts.clear()
                        prefs.edit().remove("history").apply()
                        ChatStore.newChat()
                        input.text.clear()
                        dialog.dismiss()
                        render()
                    }
                }
                .show()
    }
    v.addView(
        label(
            "Keys use Android Keystore. Regular chats are stored locally. Incognito skips local history. NVIDIA receives chat requests and Tavily receives search queries. Voice services may process speech externally.",
            14f,
            muted,
        )
    )
    section("About")
    item("Open-source licenses") {
        val names = assets.list("licenses").orEmpty().toList()
        sheet("AndroidX and Kotlin · Apache 2.0", names) { file ->
            AlertDialog.Builder(this)
                .setTitle(file)
                .setMessage(assets.open("licenses/$file").bufferedReader().use { it.readText() })
                .setPositiveButton("Done", null)
                .show()
        }
    }
    v.addView(
        label("Techwadh AI ${version.versionName} · Build ${version.versionCode}", 14f, muted)
    )
    val repo = "https://github.com/aspirantdigital21-code/techwadh-ai"
    item("GitHub repository") { open(repo) }
    item("View releases and updates") { open("$repo/releases") }
    val screen =
        ScrollView(this).apply {
            setBackgroundColor(bg)
            addView(v)
        }
    dialog.setContentView(screen)
    ViewCompat.setOnApplyWindowInsetsListener(screen) { view, i ->
        val b =
            i.getInsets(
                WindowInsetsCompat.Type.systemBars() or WindowInsetsCompat.Type.displayCutout()
            )
        view.setPadding(b.left, b.top, b.right, b.bottom)
        i
    }
    dialog.show()
    v.arrive(motion)
}

internal fun MainActivity.chooseInt(
    k: String,
    title: String,
    values: Array<Int>,
    default: Int,
    done: () -> Unit,
) {
    val current = prefs.getInt(k, default)
    AlertDialog.Builder(this)
        .setTitle(title)
        .setSingleChoiceItems(
            values.map { it.toString() }.toTypedArray(),
            values.indexOf(current),
        ) { d, i ->
            prefs.edit().putInt(k, values[i]).apply()
            d.dismiss()
            done()
        }
        .setNegativeButton("Cancel", null)
        .show()
}

internal fun MainActivity.textSetting(k: String, title: String, default: String) {
    val e =
        EditText(this).apply {
            setText(prefs.getString(k, default))
            inputType = InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_FLAG_MULTI_LINE
        }
    AlertDialog.Builder(this)
        .setTitle(title)
        .setView(e)
        .setNegativeButton("Cancel", null)
        .setPositiveButton("Save") { _, _ -> prefs.edit().putString(k, e.text.toString()).apply() }
        .show()
}

internal fun MainActivity.testKeys() {
    val n = readKey("nvidia")
    val t = readKey("tavily")
    val selected = model
    toast("Testing API connections…")
    worker.execute {
        fun test(url: String, key: String, payload: JSONObject): String {
            if (key.isBlank()) return "Not configured"
            return runCatching {
                    val c = URL(url).openConnection() as HttpURLConnection
                    try {
                        c.requestMethod = "POST"
                        c.instanceFollowRedirects = false
                        c.connectTimeout = 15000
                        c.readTimeout = 45000
                        c.doOutput = true
                        c.setRequestProperty("Authorization", "Bearer " + key)
                        c.setRequestProperty("Content-Type", "application/json")
                        c.outputStream.use { it.write(payload.toString().toByteArray()) }
                        val status = c.responseCode
                        if (status in 200..299) "Connected" else "HTTP " + status
                    } finally {
                        c.disconnect()
                    }
                }
                .getOrDefault("Network error")
        }
        val p =
            JSONObject()
                .put("model", selected)
                .put(
                    "messages",
                    JSONArray().put(JSONObject().put("role", "user").put("content", "Say OK")),
                )
                .put("max_tokens", 32)
                .put("stream", false)
        if (selected == ULTRA)
            p.put("chat_template_kwargs", JSONObject().put("enable_thinking", false))
        val a = test("https://integrate.api.nvidia.com/v1/chat/completions", n, p)
        val b =
            test(
                "https://api.tavily.com/search",
                t,
                JSONObject().put("query", "Android").put("max_results", 1),
            )
        runOnUiThread {
            if (!isDestroyed)
                AlertDialog.Builder(this)
                    .setTitle("API connection test")
                    .setMessage("NVIDIA: " + a + "\nTavily: " + b + "\nTests consume API quota.")
                    .setPositiveButton("OK", null)
                    .show()
        }
    }
}

internal fun MainActivity.keysDialog() {
    val v = col().apply { setPadding(dp(20), dp(8), dp(20), dp(8)) }
    val changed = mutableSetOf<String>()
    fun field(h: String, k: String) =
        EditText(this).apply {
            hint = h
            inputType = InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_VARIATION_PASSWORD
            setText(readKey(k))
            doAfterTextChanged { changed.add(k) }
            v.addView(this)
        }
    val n = field("NVIDIA API key", "nvidia")
    val t = field("Tavily API key (optional)", "tavily")
    val dialog =
        AlertDialog.Builder(this)
            .setTitle("Your API keys")
            .setMessage("Encrypted locally. Requests go directly to providers.")
            .setView(v)
            .setNegativeButton("Cancel", null)
            .setPositiveButton("Save", null)
            .create()
    dialog.window?.addFlags(android.view.WindowManager.LayoutParams.FLAG_SECURE)
    dialog.show()
    dialog.getButton(AlertDialog.BUTTON_POSITIVE).setOnClickListener {
        runCatching {
                val editor = prefs.edit()
                if ("nvidia" in changed)
                    editor.putString("nvidia", encrypt(n.text.toString().trim()))
                if ("tavily" in changed)
                    editor.putString("tavily", encrypt(t.text.toString().trim()))
                editor.apply()
            }
            .onSuccess {
                dialog.dismiss()
                toast("Keys saved")
            }
            .onFailure { toast("Could not save keys securely") }
    }
}
