package com.techwadh.ai

import android.Manifest
import android.app.AlertDialog
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.graphics.Color
import android.graphics.Typeface
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.os.SystemClock
import android.speech.RecognizerIntent
import android.speech.tts.TextToSpeech
import android.text.InputType
import android.view.Gravity
import android.view.View
import android.view.inputmethod.InputMethodManager
import android.widget.*
import androidx.core.view.*
import androidx.core.widget.doAfterTextChanged
import androidx.drawerlayout.widget.DrawerLayout
import androidx.recyclerview.widget.*
import com.techwadh.ai.Saffron.accent
import com.techwadh.ai.Saffron.bg
import com.techwadh.ai.Saffron.ink
import com.techwadh.ai.Saffron.muted
import com.techwadh.ai.Saffron.surface
import java.util.concurrent.Executors
import kotlinx.coroutines.*
import org.json.JSONArray

class MainActivity : WorkspaceActivity() {
    internal val worker = Executors.newSingleThreadExecutor()
    private val clock = Handler(Looper.getMainLooper())
    internal val model
        get() = prefs.getString("model", ULTRA) ?: ULTRA

    private lateinit var root: LinearLayout
    internal lateinit var scroll: RecyclerView
    internal lateinit var layout: DrawerLayout
    internal lateinit var side: LinearLayout
    private lateinit var jump: View
    internal var following = true
    private var loaded = ""
    internal val drafts
        get() = ChatRuntime.drafts

    private var details = false
    internal val version by lazy { packageManager.getPackageInfo(packageName, 0) }
    private lateinit var header: TextView
    internal lateinit var input: EditText
    private lateinit var status: TextView
    private lateinit var send: ImageButton
    private var stopping = false
    internal var animateMessage = false
    private lateinit var modelBtn: TextView
    private var live: LiveAnswer? = null
    private var revision = -1
    private var lastPartial = ""
    internal var searchMode = "Auto"
    internal var autoThink = false
    internal var deep = false
    internal var tts: TextToSpeech? = null
    private var ttsReady = false
    private val tick =
        object : Runnable {
            override fun run() {
                if (isDestroyed) return
                if (revision != ChatRuntime.revision()) {
                    revision = ChatRuntime.revision()
                    animateMessage = true
                    render()
                }
                updateProgress()
                if (busy()) clock.postDelayed(this, 150)
            }
        }

    internal fun active() = ChatStore.active()

    internal fun busy() = ChatRuntime.active != null

    internal fun canChange(): Boolean {
        if (busy()) {
            toast("Stop or finish the current response first.")
            return false
        }
        return true
    }

    override fun onCreate(state: Bundle?) {
        super.onCreate(state)
        if (ChatStore.ready()) bindStore()
        else {
            setContentView(label("Opening encrypted chats…").apply { gravity = Gravity.CENTER })
            screen.launch {
                val opened = runCatching {
                    withContext(Dispatchers.IO) { ChatStore.init(applicationContext) }
                }
                if (!isActive) return@launch
                if (opened.isSuccess) bindStore()
                else
                    setContentView(
                        action("Unable to open local storage. Keep your data intact and retry.") {
                            recreate()
                        }
                    )
            }
        }
    }

    override val screen = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)
    private val saveDraft = Runnable {
        if (::input.isInitialized && !active().temporary)
            ChatStore.draft(active().id, input.text.toString())
    }

    private fun bindStore() {
        searchMode = prefs.getString("search_mode", "Auto") ?: "Auto"
        deep = prefs.getBoolean("deep_default", false)
        tts = TextToSpeech(this) { ttsReady = it == TextToSpeech.SUCCESS }
        val target = intent.getStringExtra("open_chat")
        if (target != null && ChatStore.privateChat == null) ChatStore.select(target)
        buildUi()
        clock.post(tick)
    }

    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        val id = intent.getStringExtra("open_chat") ?: return
        if (::input.isInitialized && ChatStore.chats.any { it.id == id })
            switchTo { ChatStore.select(id) }
    }

    private fun requestNotifications() {
        if (
            android.os.Build.VERSION.SDK_INT >= 33 &&
                checkSelfPermission(Manifest.permission.POST_NOTIFICATIONS) !=
                    PackageManager.PERMISSION_GRANTED &&
                !prefs.getBoolean("asked_notify", false)
        ) {
            prefs.edit().putBoolean("asked_notify", true).apply()
            requestPermissions(arrayOf(Manifest.permission.POST_NOTIFICATIONS), 101)
        }
    }

    private fun buildUi() {
        WindowCompat.setDecorFitsSystemWindows(window, false)
        WindowCompat.getInsetsController(window, window.decorView).isAppearanceLightNavigationBars =
            true
        window.statusBarColor = Color.TRANSPARENT
        window.navigationBarColor = Color.TRANSPARENT
        layout = DrawerLayout(this).apply { setScrimColor(0x5530251D) }
        root = col().apply { setBackgroundColor(bg) }
        layout.addView(root)
        side = col().apply { setBackgroundColor(Saffron.secondary) }
        layout.addView(
            side,
            DrawerLayout.LayoutParams(
                minOf(dp(364), resources.displayMetrics.widthPixels - dp(60)),
                -1,
                Gravity.START,
            ),
        )
        ViewCompat.setOnApplyWindowInsetsListener(layout) { _, i ->
            val b =
                i.getInsets(
                    WindowInsetsCompat.Type.systemBars() or
                        WindowInsetsCompat.Type.ime() or
                        WindowInsetsCompat.Type.displayCutout()
                )
            root.setPadding(dp(12) + b.left, b.top + dp(6), dp(12) + b.right, b.bottom + dp(10))
            side.setPadding(dp(16) + b.left, b.top + dp(16), dp(16) + b.right, b.bottom + dp(12))
            i
        }
        layout.addDrawerListener(
            object : DrawerLayout.SimpleDrawerListener() {
                override fun onDrawerClosed(drawerView: View) {
                    hideKeyboard()
                }

                override fun onDrawerOpened(drawerView: View) {
                    refreshHistory()
                }
            }
        )
        setContentView(layout)
        val bar = row()
        bar.addView(icon(R.drawable.ic_menu, "Conversations") { layout.openDrawer(side, motion) })
        header =
            label("Techwadh AI", 18f).apply {
                setTextIsSelectable(false)
                gravity = Gravity.CENTER
                typeface = Typeface.SERIF
                maxLines = 1
                ellipsize = android.text.TextUtils.TruncateAt.END
            }
        bar.addView(header, LinearLayout.LayoutParams(0, -2, 1f))
        bar.addView(icon(R.drawable.ic_add, "New chat") { switchTo { ChatStore.newChat() } })
        root.addView(bar)
        val stage = FrameLayout(this)
        scroll =
            RecyclerView(this).apply {
                layoutManager = LinearLayoutManager(this@MainActivity)
                itemAnimator = null
                addOnScrollListener(
                    object : RecyclerView.OnScrollListener() {
                        override fun onScrollStateChanged(rv: RecyclerView, state: Int) {
                            if (state == RecyclerView.SCROLL_STATE_DRAGGING) following = false
                            if (
                                state == RecyclerView.SCROLL_STATE_IDLE &&
                                    !rv.canScrollVertically(1)
                            )
                                following = true
                        }

                        override fun onScrolled(rv: RecyclerView, dx: Int, dy: Int) {
                            val show = rv.canScrollVertically(1)
                            if (show && jump.visibility != View.VISIBLE) jump.arrive(motion)
                            jump.visibility = if (show) View.VISIBLE else View.GONE
                        }
                    }
                )
            }
        scroll.addOnLayoutChangeListener { _, _, top, _, bottom, _, oldTop, _, oldBottom ->
            if (
                following &&
                    oldBottom > 0 &&
                    bottom - top != oldBottom - oldTop &&
                    active().messages.length() > 0
            )
                this.bottom()
        }
        stage.addView(scroll)
        jump =
            icon(R.drawable.ic_down, "Latest message") {
                    following = true
                    bottom()
                }
                .apply {
                    visibility = View.GONE
                    elevation = dp(3).toFloat()
                }
        stage.addView(
            jump,
            FrameLayout.LayoutParams(dp(48), dp(48), Gravity.BOTTOM or Gravity.CENTER_HORIZONTAL)
                .apply { bottomMargin = dp(8) },
        )
        root.addView(stage, LinearLayout.LayoutParams(-1, 0, 1f))
        status =
            label("", Saffron.caption, muted).apply {
                setTextIsSelectable(false)
                setPadding(dp(8))
                setOnClickListener {
                    if (busy()) {
                        details = !details
                        updateProgress()
                    } else if (!ChatRuntime.errors[active().id].isNullOrBlank()) retry(active())
                    else toolsSheet()
                }
            }
        status.visibility = View.GONE
        status.background = shape(Saffron.secondary, 16)
        status.setCompoundDrawablesWithIntrinsicBounds(R.drawable.ic_mark, 0, 0, 0)
        status.compoundDrawablePadding = dp(8)
        status.gravity = Gravity.CENTER_VERTICAL
        status.minHeight = dp(48)
        root.addView(status, LinearLayout.LayoutParams(-1, -2).apply { bottomMargin = dp(8) })
        val composer =
            col().apply {
                background = shape(surface, 26, true)
                setPadding(dp(8))
                elevation = dp(Saffron.elevation).toFloat()
            }
        input =
            EditText(this).apply {
                hint = "Ask Techwadh AI…"
                setTextColor(ink)
                setHintTextColor(muted)
                background = null
                setPadding(dp(10))
                maxLines = 5
                inputType = InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_FLAG_MULTI_LINE
                textSize = font
                setOnFocusChangeListener { _, focused ->
                    composer
                        .animate()
                        .translationZ(if (focused) dp(3).toFloat() else 0f)
                        .setDuration(if (motion) Saffron.quick else 0)
                        .start()
                }
                doAfterTextChanged {
                    refreshSend()
                    clock.removeCallbacks(saveDraft)
                    if (!active().temporary) clock.postDelayed(saveDraft, 350)
                }
            }
        composer.addView(input)
        val tools = row()
        tools.addView(icon(R.drawable.ic_tools, "Web search and tools") { toolsSheet() })
        modelBtn =
            action("") { modelDialog() }
                .apply {
                    background = null
                    maxLines = 1
                    ellipsize = android.text.TextUtils.TruncateAt.END
                    setPadding(0)
                }
        tools.addView(modelBtn, LinearLayout.LayoutParams(0, -2, 1f))
        tools.addView(icon(R.drawable.ic_voice, "Voice typing") { voice() })
        send =
            icon(R.drawable.ic_send, "Send") {
                    if (busy()) {
                        ChatRuntime.stop()
                        startService(Intent(this, ChatService::class.java).setAction("refresh"))
                    } else submit()
                }
                .apply {
                    background = Saffron.ripple(shape(accent, 24))
                    setColorFilter(surface)
                }
        tools.addView(send)
        composer.addView(tools)
        root.addView(composer)
        drawer()
        revision = ChatRuntime.revision()
        root.arrive(motion)
        if (active().temporary) window.addFlags(android.view.WindowManager.LayoutParams.FLAG_SECURE)
        else window.clearFlags(android.view.WindowManager.LayoutParams.FLAG_SECURE)
        input.setText(drafts[active().id].orEmpty())
        render()
    }

    private fun refreshSend() {
        if (!::send.isInitialized) return
        val working = busy()
        if (working != stopping) {
            stopping = working
            send.setImageResource(if (working) R.drawable.ic_stop else R.drawable.ic_send)
            send.contentDescription = if (working) "Stop generation" else "Send"
            send.tooltipText = send.contentDescription
            send.arrive(motion)
        }
        send.isEnabled = working || input.text.isNotBlank()
        send.alpha = if (send.isEnabled) 1f else Saffron.disabled
    }

    private inner class Holder(val box: LinearLayout) : RecyclerView.ViewHolder(box)

    private inner class Messages(val c: ChatStore.Conversation) : RecyclerView.Adapter<Holder>() {
        private val count = c.messages.length()
        private val working = busy()

        override fun getItemCount() = maxOf(1, count + if (working) 1 else 0)

        override fun onCreateViewHolder(parent: android.view.ViewGroup, type: Int) =
            Holder(
                col().apply {
                    layoutParams = RecyclerView.LayoutParams(-1, -2)
                    setPadding(dp(6), dp(12), dp(6), dp(12))
                }
            )

        override fun onBindViewHolder(holder: Holder, position: Int) {
            val box = holder.box
            box.removeAllViews()
            box.gravity = Gravity.START
            box.minimumHeight = 0
            when {
                count == 0 -> welcome(box)
                position == count -> {
                    val j = ChatRuntime.active
                    live = LiveAnswer(box).also { if (j != null) it.update(j.partial, j.sources) }
                }
                else -> message(box, c, position)
            }
        }

        override fun onViewRecycled(holder: Holder) {
            if (live?.box === holder.box) live = null
            holder.box.setOnLongClickListener(null)
        }
    }

    private fun bottom() {
        scroll.post {
            if (!following) return@post
            scroll.scrollToPosition((scroll.adapter?.itemCount ?: 1) - 1)
            scroll.doOnNextLayout {
                if (following)
                    scroll.scrollBy(
                        0,
                        (scroll.getChildAt(scroll.childCount - 1)?.bottom ?: scroll.height)
                            .minus(scroll.height)
                            .coerceAtLeast(0),
                    )
            }
        }
    }

    override fun render() {
        val c = active()
        val lm = scroll.layoutManager as LinearLayoutManager
        val first = lm.findFirstVisibleItemPosition()
        val offset = lm.findViewByPosition(first)?.top ?: 0
        if (loaded != c.id) following = true
        loaded = c.id
        val attached = ChatStore.notes.any { it.scope == "chat:" + c.id }
        input.hint = if (attached) "Ask about attached files…" else "Ask Techwadh AI…"
        header.text =
            if (c.temporary) "Incognito"
            else if (c.project.isNotBlank())
                (ChatStore.projects.find { it.id == c.project }?.name ?: "Project") +
                    " · " +
                    c.title
            else if (c.title == "New chat") "Techwadh AI" else c.title
        modelBtn.text =
            if (model == ULTRA)
                "Ultra · " + if (autoThink) "Auto" else if (deep) "Deep Think" else "Fast"
            else model.substringAfterLast('/')
        live = null
        lastPartial = ""
        scroll.adapter = Messages(c)
        if (following && c.messages.length() > 0) bottom()
        else if (first >= 0) lm.scrollToPositionWithOffset(first, offset)
        updateProgress()
    }

    internal fun updateProgress() {
        refreshSend()
        val j = ChatRuntime.active
        val error = ChatRuntime.errors[active().id].orEmpty()
        val now = SystemClock.elapsedRealtime()
        val line =
            when {
                ChatStore.writeFailed -> "Local save failed. Export chats before exiting."
                j != null ->
                    j.phase.removeSuffix("…") +
                        (if (motion) ".".repeat(1 + (now / 400 % 3).toInt()) else "…") +
                        "  ·  ${(now-j.started)/1000}s" +
                        (if (j.searches.get() > 0)
                            " · ${j.searches.get()} searches · ${j.sources.length()} sources"
                        else "") +
                        if (details)
                            "\n${j.model}\n" +
                                j.events.joinToString("  ·  ") +
                                if (j.sources.length() > 0) " · ${j.sources.length()} sources"
                                else ""
                        else ""
                error.isNotEmpty() -> if (error == "Cancelled") error else "Failed · $error"
                searchMode == "On" ->
                    when (prefs.getInt("research", 0)) {
                        1 -> "Quick research"
                        3 -> "Standard research · up to 3 searches"
                        5 -> "Deep research · up to 5 searches"
                        else -> "Web search on"
                    }
                else -> ""
            }
        status.accessibilityLiveRegion =
            if (j == null && error.isNotBlank()) View.ACCESSIBILITY_LIVE_REGION_POLITE
            else View.ACCESSIBILITY_LIVE_REGION_NONE
        if (status.text.toString() != line) {
            if (status.visibility != View.VISIBLE) status.arrive(motion)
            status.setCompoundDrawablesWithIntrinsicBounds(
                if (j?.phase?.contains("Searching") == true) R.drawable.ic_research
                else R.drawable.ic_mark,
                0,
                if (j != null) R.drawable.ic_down else 0,
                0,
            )
            status.text = line
            status.visibility = if (line.isBlank()) View.GONE else View.VISIBLE
            status.setTextColor(
                if (error.isEmpty() || error == "Cancelled") muted else Saffron.error
            )
        }
        if (j != null && j.partial != lastPartial) {
            val next = j.partial
            live?.update(next, j.sources)
            lastPartial = next
            if (following) bottom()
        }
    }

    private fun hideKeyboard() {
        getSystemService(InputMethodManager::class.java)
            .hideSoftInputFromWindow(root.windowToken, 0)
    }

    override fun switchTo(change: () -> Unit) {
        if (active().temporary && !canChange()) return
        val leaving = active()
        if (leaving.temporary) {
            ChatRuntime.errors.remove(leaving.id)
            ChatRuntime.revisions.remove(leaving.id)
        }
        scrollPositions[leaving.id] =
            (scroll.layoutManager as LinearLayoutManager).findFirstVisibleItemPosition()
        saveDraft.run()
        change()
        refreshHistory()
        layout.closeDrawer(side, motion)
        if (active().temporary) window.addFlags(android.view.WindowManager.LayoutParams.FLAG_SECURE)
        else window.clearFlags(android.view.WindowManager.LayoutParams.FLAG_SECURE)
        input.setText(drafts[active().id].orEmpty())
        input.setSelection(input.length())
        revision = ChatRuntime.revision()
        val position = scrollPositions[active().id]
        following = position == null || busy()
        render()
        if (position != null && !busy() && position >= 0) {
            following = false
            (scroll.layoutManager as LinearLayoutManager).scrollToPositionWithOffset(position, 0)
        }
        clock.removeCallbacks(tick)
        clock.post(tick)
        scroll.arrive(motion)
    }

    private val scrollPositions = mutableMapOf<String, Int>()
    internal lateinit var refreshHistory: () -> Unit

    override fun onBackPressed() {
        if (!::layout.isInitialized) {
            super.onBackPressed()
            return
        }
        if (layout.isDrawerVisible(side)) layout.closeDrawer(side, motion)
        else if (active().temporary) switchTo { ChatStore.privateChat = null }
        else super.onBackPressed()
    }

    private fun submit() {
        val q = input.text.toString().trim()
        if (q.isBlank() || busy()) return
        val c = active()
        start(c, q, searchMode, if (autoThink) Intelligence.complex(q) else deep, false)
    }

    private fun start(
        c: ChatStore.Conversation,
        q: String,
        mode: String,
        thinking: Boolean,
        already: Boolean,
        truncateAt: Int? = null,
    ) {
        if (busy()) return
        val n = readKey("nvidia")
        val t = readKey("tavily")
        if (
            n.isBlank() ||
                ((mode == "On" || (mode == "Auto" && SearchRules.shouldSearch(q))) && t.isBlank())
        ) {
            keysDialog()
            return
        }
        if (truncateAt != null && !already) ChatStore.truncate(c, truncateAt)
        val context = JSONArray()
        val end = truncateAt ?: c.messages.length()
        for (i in 0 until end) context.put(c.messages.getJSONObject(i))
        if (already && context.length() > 0) context.remove(context.length() - 1)
        if (!already) ChatStore.appendUser(c, q, mode, thinking)
        if (!already && truncateAt == null) {
            ChatStore.draft(c.id, "")
            input.text.clear()
        }
        (getSystemService(Context.INPUT_METHOD_SERVICE) as InputMethodManager)
            .hideSoftInputFromWindow(input.windowToken, 0)
        val j =
            ChatRuntime.Job(
                c.id,
                q,
                context,
                n,
                t,
                model,
                mode,
                thinking && model == ULTRA,
                prefs.getString("instructions", "") ?: "",
                prefs.getInt("tokens", if (thinking) 4096 else 2048),
                prefs.getFloat("temperature", 0.3f).toDouble(),
                prefs.getBoolean("notify", true),
                prefs.getBoolean("background", true),
            )
        if (already && end < c.messages.length()) j.replaceIndex = end
        details = false
        j.cache = prefs.getBoolean("cache", false)
        j.persistent = !c.temporary
        if (
            j.persistent &&
                prefs.getBoolean("remember", false) &&
                prefs.getBoolean("previous", false)
        )
            j.previousScope = c.project
        j.planWithAI = prefs.getBoolean("ai_planner", false)
        j.autoTitle =
            !c.temporary &&
                !c.renamed &&
                c.messages.length() == 1 &&
                !already &&
                prefs.getBoolean("titles", false)
        j.fallback = prefs.getString("fallback", "").orEmpty().trim()
        j.budget = prefs.getInt("context", if (model == ULTRA) 32768 else 16384)
        j.timeout = prefs.getInt("timeout", 180)
        j.allowRetry = prefs.getBoolean("retry_busy", false)
        j.depth = if (mode == "On") prefs.getInt("research", 0) else 0
        j.workspace = Workspace.snapshot(c, q, prefs.getBoolean("remember", false))
        if (!ChatRuntime.enqueue(j)) return
        j.checkpoint()
        if (j.notifications || j.background) requestNotifications()

        try {
            startForegroundService(Intent(this, ChatService::class.java))
        } catch (e: Exception) {
            ChatRuntime.complete(j, "Could not start AI processing. Retry.")
            ChatStore.persist(c, true)
        }
        animateMessage = true
        following = true
        render()
        clock.removeCallbacks(tick)
        clock.post(tick)
    }

    internal fun retry(c: ChatStore.Conversation) {
        if (!canChange()) return
        var i = c.messages.length() - 1
        while (i >= 0 && c.messages.getJSONObject(i).optString("role") != "user") i--
        if (i < 0) return
        val m = c.messages.getJSONObject(i)
        start(
            c,
            m.optString("content"),
            m.optString("search", searchMode),
            m.optBoolean("deep", deep),
            true,
            i + 1,
        )
    }

    internal fun edit(c: ChatStore.Conversation, i: Int, old: String) {
        val field =
            EditText(this).apply {
                setText(old)
                inputType = InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_FLAG_MULTI_LINE
            }
        AlertDialog.Builder(this)
            .setTitle("Edit and resend")
            .setMessage("Later messages in this chat will be replaced.")
            .setView(field)
            .setNegativeButton("Cancel", null)
            .setPositiveButton("Resend") { _, _ ->
                val q = field.text.toString().trim()
                if (q.isNotBlank()) {
                    start(c, q, searchMode, deep, false, i)
                }
            }
            .show()
    }

    internal fun export(c: ChatStore.Conversation): String {
        val out = StringBuilder(c.title + "\n\n")
        for (i in 0 until c.messages.length()) {
            val m = c.messages.getJSONObject(i)
            out.append(m.optString("role"))
                .append(":\n")
                .append(m.optString("content"))
                .append("\n\n")
            val sources = m.optJSONArray("sources")
            if (sources != null)
                for (k in 0 until sources.length()) out.append(
                        sources.getJSONObject(k).optString("url")
                    )
                    .append("\n")
        }
        return out.toString()
    }

    internal fun share(s: String) {
        startActivity(
            Intent.createChooser(
                Intent(Intent.ACTION_SEND).setType("text/plain").putExtra(Intent.EXTRA_TEXT, s),
                "Share",
            )
        )
    }

    internal val playback by lazy { Playback(this) }

    internal fun speak(s: String) {
        if (!ttsReady) {
            toast("Speech engine is not ready")
            return
        }
        val engine = tts ?: return
        if (engine.setLanguage(language) < 0) {
            toast("Speech language is unavailable")
            return
        }
        engine.setSpeechRate(prefs.getInt("speed", 100) / 100f)
        tts?.voices
            ?.find {
                it.name == prefs.getString("voice", "") && it.locale.language == language.language
            }
            ?.let { engine.voice = it }
        playback.read(engine, s)
    }

    internal fun voice() {
        try {
            startActivityForResult(
                Intent(RecognizerIntent.ACTION_RECOGNIZE_SPEECH)
                    .putExtra(
                        RecognizerIntent.EXTRA_LANGUAGE_MODEL,
                        RecognizerIntent.LANGUAGE_MODEL_FREE_FORM,
                    )
                    .putExtra(RecognizerIntent.EXTRA_LANGUAGE, language.toLanguageTag())
                    .putExtra(RecognizerIntent.EXTRA_PROMPT, "Ask Techwadh AI"),
                51,
            )
        } catch (e: Exception) {
            toast("No compatible speech recognition app installed")
        }
    }

    override fun onActivityResult(requestCode: Int, resultCode: Int, data: Intent?) {
        super.onActivityResult(requestCode, resultCode, data)
        if (requestCode == 77 && resultCode == RESULT_OK) data?.data?.let { document(it) }
        if (requestCode == 52) {
            val format = exportFormat
            val content = pendingExport
            pendingExport = null
            val uri = data?.data
            if (resultCode == RESULT_OK && uri != null && content != null)
                worker.execute {
                    val ok =
                        runCatching {
                                requireNotNull(contentResolver.openOutputStream(uri)).use {
                                    Documents.write(it, format, content)
                                }
                            }
                            .isSuccess
                    runOnUiThread { toast(if (ok) "Export saved" else "Export failed") }
                }
        }
        if (requestCode == 51 && resultCode == RESULT_OK) {
            val t =
                data?.getStringArrayListExtra(RecognizerIntent.EXTRA_RESULTS)?.firstOrNull()
                    ?: return
            input.append(t)
        }
    }

    internal val language
        get() =
            java.util.Locale.forLanguageTag(
                prefs.getString("language", java.util.Locale.getDefault().toLanguageTag()).orEmpty()
            )

    private var pendingExport: String? = null

    override fun saveCode(code: String, extension: String) {
        val ext =
            mapOf(
                "python" to "py",
                "javascript" to "js",
                "typescript" to "ts",
                "kotlin" to "kt",
                "bash" to "sh",
                "rust" to "rs",
                "c++" to "cpp",
            )[extension] ?: extension
        saveFile(
            code,
            if (ext in "kt java py js ts html css sh sql json xml c cpp rs go yaml".split(" ")) ext
            else "txt",
        )
    }

    private var exportFormat = "txt"

    override fun saveFile(content: String, format: String) {
        exportFormat = format
        pendingExport = content
        runCatching {
                startActivityForResult(
                    Intent(Intent.ACTION_CREATE_DOCUMENT).apply {
                        addCategory(Intent.CATEGORY_OPENABLE)
                        type =
                            when (format) {
                                "pdf" -> "application/pdf"
                                "csv" -> "text/csv"
                                "md" -> "text/markdown"
                                "json" -> "application/json"
                                else -> "text/plain"
                            }
                        putExtra(Intent.EXTRA_TITLE, "Techwadh.$format")
                    },
                    52,
                )
            }
            .onFailure {
                pendingExport = null
                toast("No document provider available")
            }
    }

    private val credentials by lazy { Credentials(prefs) }

    internal fun readKey(name: String) = credentials.readKey(name)

    internal fun encrypt(value: String) = credentials.encrypt(value)

    override fun onStart() {
        super.onStart()
        if (!::input.isInitialized) return
        clock.removeCallbacks(tick)
        clock.post(tick)
    }

    override fun onStop() {
        super.onStop()
        if (!::input.isInitialized) return
        clock.removeCallbacks(saveDraft)
        saveDraft.run()
        if (!active().temporary) drafts[active().id] = input.text.toString()
        clock.removeCallbacks(tick)
        if (!isChangingConfigurations && !prefs.getBoolean("background", true))
            ChatRuntime.jobs.values.forEach { ChatRuntime.stop(it) }
    }

    override fun onTrimMemory(level: Int) {
        super.onTrimMemory(level)
        if (level >= 10) ResearchCache.clear()
    }

    override fun onDestroy() {
        clock.removeCallbacks(tick)
        screen.cancel()
        clock.removeCallbacksAndMessages(null)
        worker.shutdownNow()
        playback.stop()
        tts?.shutdown()
        super.onDestroy()
    }
}
