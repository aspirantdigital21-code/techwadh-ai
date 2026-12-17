package com.techwadh.ai

import android.Manifest
import android.app.AlertDialog
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.graphics.Color
import android.graphics.Typeface
import android.net.Uri
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.os.SystemClock
import android.security.keystore.KeyGenParameterSpec
import android.security.keystore.KeyProperties
import android.speech.RecognizerIntent
import android.speech.tts.TextToSpeech
import android.text.InputType
import android.util.Base64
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
import com.techwadh.ai.Saffron.panel
import com.techwadh.ai.Saffron.surface
import java.net.HttpURLConnection
import java.net.URL
import java.security.KeyStore
import java.util.concurrent.Executors
import javax.crypto.Cipher
import javax.crypto.KeyGenerator
import javax.crypto.SecretKey
import javax.crypto.spec.GCMParameterSpec
import org.json.JSONArray
import org.json.JSONObject

class MainActivity : SaffronActivity() {
    private val worker = Executors.newSingleThreadExecutor()
    private val clock = Handler(Looper.getMainLooper())
    private val model
        get() = prefs.getString("model", ULTRA) ?: ULTRA

    private lateinit var root: LinearLayout
    private lateinit var scroll: RecyclerView
    private lateinit var layout: DrawerLayout
    private lateinit var side: LinearLayout
    private lateinit var jump: View
    private var following = true
    private var loaded = ""
    private val drafts
        get() = ChatRuntime.drafts

    private var details = false
    private val version by lazy { packageManager.getPackageInfo(packageName, 0) }
    private lateinit var header: TextView
    private lateinit var input: EditText
    private lateinit var status: TextView
    private lateinit var send: ImageButton
    private var stopping = false
    private var animateMessage = false
    private lateinit var modelBtn: TextView
    private var live: TextView? = null
    private var revision = -1
    private var lastPartial = ""
    private var searchMode = "Auto"
    private var deep = false
    private var tts: TextToSpeech? = null
    private var ttsReady = false
    private val tick =
        object : Runnable {
            override fun run() {
                if (isDestroyed) return
                if (revision != ChatRuntime.revision) {
                    revision = ChatRuntime.revision
                    animateMessage = true
                    render()
                }
                updateProgress()
                if (busy()) clock.postDelayed(this, 150)
            }
        }

    private fun active() = ChatStore.active()

    private fun busy() = ChatRuntime.active != null

    private fun canChange(): Boolean {
        if (busy()) {
            toast("Stop or finish the current response first.")
            return false
        }
        return true
    }

    override fun onCreate(state: Bundle?) {
        super.onCreate(state)
        ChatStore.init(this)
        searchMode = prefs.getString("search_mode", "Auto") ?: "Auto"
        deep = prefs.getBoolean("deep_default", false)
        tts = TextToSpeech(this) { ttsReady = it == TextToSpeech.SUCCESS }
        buildUi()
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
                    } else if (
                        ChatRuntime.errorChat == active().id && ChatRuntime.lastError.isNotBlank()
                    )
                        retry(active())
                    else toolsSheet()
                }
            }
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
                doAfterTextChanged { refreshSend() }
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
            icon(R.drawable.ic_send, "Send") { if (busy()) ChatRuntime.stop() else submit() }
                .apply {
                    background = Saffron.ripple(shape(accent, 24))
                    setColorFilter(surface)
                }
        tools.addView(send)
        composer.addView(tools)
        root.addView(composer)
        drawer()
        revision = ChatRuntime.revision
        root.arrive(motion)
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

    private fun welcome(box: LinearLayout) {
        box.gravity = Gravity.CENTER
        box.minimumHeight = (scroll.height * .92).toInt()
        val hour = java.time.LocalTime.now().hour
        val greeting =
            when {
                hour < 12 -> "Good morning"
                hour < 18 -> "Good afternoon"
                else -> "Good evening"
            }
        box.addView(
            ImageView(this).apply {
                setImageResource(R.drawable.ic_mark)
                arrive(motion)
            },
            dp(58),
            dp(58),
        )
        gap(box, 16)
        box.addView(
            label(greeting, Saffron.title).apply {
                typeface = Typeface.SERIF
                gravity = Gravity.CENTER
            }
        )
        box.addView(
            label(
                    if (active().temporary) "Incognito · This chat stays out of history"
                    else "What would you like to explore?",
                    16f,
                    muted,
                )
                .apply { gravity = Gravity.CENTER }
        )
        gap(box, 28)
        val options =
            listOf(
                Triple("Code", R.drawable.ic_code, "Help me debug this code"),
                Triple("Research", R.drawable.ic_research, "Search the web for recent research on"),
                Triple("Write", R.drawable.ic_write, "Help me draft a clear email about"),
                Triple("Learn", R.drawable.ic_learn, "Teach me step by step about"),
            )
        options.chunked(2).forEach { pair ->
            val line = row()
            for ((name, id, prompt) in pair) {
                val chip =
                    action(name) {
                        input.text.insert(input.selectionStart.coerceAtLeast(0), "$prompt ")
                        input.requestFocus()
                        getSystemService(InputMethodManager::class.java).showSoftInput(input, 0)
                    }
                chip.setCompoundDrawablesWithIntrinsicBounds(id, 0, 0, 0)
                chip.compoundDrawablePadding = dp(6)
                line.addView(
                    chip,
                    LinearLayout.LayoutParams(0, -2, 1f).apply {
                        setMargins(dp(4), dp(4), dp(4), dp(4))
                    },
                )
            }
            box.addView(line, minOf(dp(352), maxOf(dp(120), scroll.width - dp(16))), -2)
        }
        box.arrive(motion)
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
                position == count ->
                    box.addView(label(ChatRuntime.active?.partial.orEmpty()).also { live = it })
                else -> message(box, c, position)
            }
        }

        override fun onViewRecycled(holder: Holder) {
            if (live?.parent === holder.box) live = null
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

    private fun render() {
        val c = active()
        val lm = scroll.layoutManager as LinearLayoutManager
        val first = lm.findFirstVisibleItemPosition()
        val offset = lm.findViewByPosition(first)?.top ?: 0
        if (loaded != c.id) following = true
        loaded = c.id
        header.text =
            if (c.temporary) "Incognito" else if (c.title == "New chat") "Techwadh AI" else c.title
        modelBtn.text =
            if (model == ULTRA) "Ultra · " + if (deep) "Deep Think" else "Fast"
            else model.substringAfterLast('/')
        live = null
        lastPartial = ""
        scroll.adapter = Messages(c)
        if (following && c.messages.length() > 0) bottom()
        else if (first >= 0) lm.scrollToPositionWithOffset(first, offset)
        updateProgress()
    }

    private fun message(box: LinearLayout, c: ChatStore.Conversation, i: Int) {
        val m = c.messages.getJSONObject(i)
        val user = m.optString("role") == "user"
        val text = m.optString("content")
        fun options() {
            val names = mutableListOf("Copy", "Select text", "Share", "Read aloud", "Stop reading")
            if (user) names.add("Edit and resend")
            if (!user && i == c.messages.length() - 1) names.add("Regenerate")
            sheet("Message", names) {
                when (it) {
                    "Copy" -> copy(text)
                    "Select text" ->
                        AlertDialog.Builder(this)
                            .setView(
                                ScrollView(this).apply {
                                    addView(label(text).apply { setPadding(dp(20)) })
                                }
                            )
                            .setPositiveButton("Done", null)
                            .show()
                    "Share" -> share(text)
                    "Read aloud" -> speak(text)
                    "Stop reading" -> tts?.stop()
                    "Edit and resend" -> if (canChange()) edit(c, i, text)
                    "Regenerate" -> retry(c)
                }
            }
        }
        if (i == c.messages.length() - 1 && animateMessage) {
            box.arrive(motion)
            animateMessage = false
        }
        if (user) {
            box.gravity = Gravity.END
            box.addView(
                label(text).apply {
                    maxWidth = (scroll.width * .88).toInt()
                    background = shape(panel, 20)
                    setPadding(dp(16), dp(12), dp(16), dp(12))
                },
                -2,
                -2,
            )
        } else renderMarkdown(box, text, m.optJSONArray("sources"))
        box.setOnLongClickListener {
            options()
            true
        }
        box.children.filterIsInstance<TextView>().forEach { view ->
            view.setOnLongClickListener {
                options()
                true
            }
        }
        val sources = m.optJSONArray("sources")
        if (sources != null && sources.length() > 0) {
            val cards = col().apply { visibility = View.GONE }
            val toggle =
                action(if (sources.length() == 1) "1 source" else "${sources.length()} sources") {
                    cards.visibility = if (cards.isVisible) View.GONE else View.VISIBLE
                    if (cards.isVisible) cards.arrive(motion)
                }
            box.addView(toggle, -2, -2)
            for (k in 0 until sources.length()) {
                val s = sources.getJSONObject(k)
                val url = s.optString("url")
                val date = s.optString("date").takeUnless { it == "null" }.orEmpty()
                cards.addView(
                    action(
                            "[${k+1}] " +
                                s.optString("title") +
                                "\n" +
                                Uri.parse(url).host.orEmpty() +
                                "  " +
                                date
                        ) {
                            open(url)
                        }
                        .apply { gravity = Gravity.START }
                )
                gap(cards, 4)
            }
            box.addView(cards)
        }
        val actions = row()
        if (!user) {
            val usage = m.optInt("usage", -1)
            box.addView(
                label(
                    (if (m.optBoolean("incomplete")) "Incomplete · "
                    else if (m.has("elapsed")) "Completed in ${m.optLong("elapsed")}s · " else "") +
                        if (usage >= 0) "$usage tokens"
                        else "~${maxOf(1,text.length/4)} output tokens (estimate)",
                    12f,
                    if (m.optBoolean("incomplete")) Saffron.error else muted,
                )
            )
            val button = icon(R.drawable.ic_copy, "Copy") { copy(text) }
            button.setOnClickListener {
                copy(text)
                button.setImageResource(R.drawable.ic_check)
                button.setColorFilter(Saffron.success)
                button.postDelayed(
                    {
                        button.setImageResource(R.drawable.ic_copy)
                        button.setColorFilter(ink)
                    },
                    1100,
                )
            }
            actions.addView(button)
            if (i == c.messages.length() - 1)
                actions.addView(icon(R.drawable.ic_again, "Regenerate") { retry(c) })
            actions.addView(icon(R.drawable.ic_share, "Share") { share(text) })
            actions.addView(icon(R.drawable.ic_read, "Read aloud") { speak(text) })
            actions.addView(icon(R.drawable.ic_stop, "Stop reading") { tts?.stop() })
        } else {
            if (m.has("time"))
                actions.addView(
                    label(
                        android.text.format.DateFormat.getTimeFormat(this)
                            .format(java.util.Date(m.getLong("time"))),
                        12f,
                        muted,
                    )
                )
            actions.addView(icon(R.drawable.ic_write, "Edit") { if (canChange()) edit(c, i, text) })
        }
        actions.addView(icon(R.drawable.ic_more, "More options") { options() })
        box.addView(HorizontalScrollView(this).apply { addView(actions) }, -2, -2)
        if (user && i == c.messages.length() - 1 && !busy())
            box.addView(action("No completed response · Retry") { retry(c) })
    }

    private fun updateProgress() {
        refreshSend()
        val j = ChatRuntime.active
        val error = if (ChatRuntime.errorChat == active().id) ChatRuntime.lastError else ""
        val now = SystemClock.elapsedRealtime()
        val line =
            when {
                j != null ->
                    j.phase.removeSuffix("…") +
                        (if (motion) ".".repeat(1 + (now / 400 % 3).toInt()) else "…") +
                        "  ·  ${(now-j.started)/1000}s" +
                        if (details)
                            "\n${j.model}\n" +
                                j.events.joinToString("  ·  ") +
                                if (j.sources.length() > 0) " · ${j.sources.length()} sources"
                                else ""
                        else ""
                error.isNotEmpty() -> if (error == "Cancelled") error else "Failed · $error"
                searchMode == "On" -> "Web search on"
                else -> ""
            }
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
            live?.let {
                if (next.length >= it.length()) it.append(next, it.length(), next.length)
                else it.text = next
            }
            lastPartial = next
            if (following) bottom()
        }
    }

    private fun hideKeyboard() {
        getSystemService(InputMethodManager::class.java)
            .hideSoftInputFromWindow(root.windowToken, 0)
    }

    private fun switchTo(change: () -> Unit) {
        if (!canChange()) return
        val previous = active()
        if (!previous.temporary) drafts[previous.id] = input.text.toString()
        change()
        refreshHistory()
        layout.closeDrawer(side, motion)
        input.setText(drafts[active().id].orEmpty())
        input.setSelection(input.length())
        following = true
        render()
    }

    private lateinit var refreshHistory: () -> Unit

    private fun drawer() {
        val query =
            EditText(this).apply {
                hint = "Search conversations"
                isSingleLine = true
                textSize = 16f
                background = shape(surface, 16, true)
                setPadding(dp(12))
            }
        side.addView(query)
        gap(side)
        val shortcuts = row()
        shortcuts.addView(
            action("New chat", true) { switchTo { ChatStore.newChat() } },
            LinearLayout.LayoutParams(0, -2, 1f),
        )
        gap(shortcuts)
        shortcuts.addView(
            action("Incognito") { switchTo { ChatStore.newChat(true) } },
            LinearLayout.LayoutParams(0, -2, 1f),
        )
        side.addView(shortcuts)
        val list = ListView(this).apply { divider = null }
        side.addView(list, LinearLayout.LayoutParams(-1, 0, 1f))
        refreshHistory = {
            val q = query.text.toString().trim()
            val items = mutableListOf<Pair<String, ChatStore.Conversation?>>()
            val groups =
                ChatStore.chats
                    .filter { c ->
                        q.isEmpty() ||
                            c.title.contains(q, true) ||
                            (0 until c.messages.length()).any {
                                c.messages
                                    .optJSONObject(it)
                                    ?.optString("content")
                                    ?.contains(q, true) == true
                            }
                    }
                    .groupBy { historyGroup(it.pinned, it.updated) }
            for (group in
                listOf("Pinned", "Today", "Yesterday", "Previous 7 Days", "Older", "Undated")) {
                val entries = groups[group] ?: continue
                items.add(group to null)
                entries.forEach { items.add(it.title to it) }
            }
            if (items.isEmpty()) items.add("No matching conversations" to null)
            list.adapter =
                object : BaseAdapter() {
                    override fun getCount() = items.size

                    override fun getItem(i: Int) = items[i]

                    override fun getItemId(i: Int) = i.toLong()

                    override fun getView(
                        i: Int,
                        reused: View?,
                        parent: android.view.ViewGroup,
                    ): View {
                        val (title, c) = items[i]
                        if (c == null)
                            return label(title, 13f, muted).apply {
                                setPadding(dp(12))
                                setTextIsSelectable(false)
                            }
                        val line = row()
                        if (c.id == active().id) line.background = shape(panel)
                        line.addView(
                            action(title) { switchTo { ChatStore.select(c.id) } }
                                .apply {
                                    background = null
                                    gravity = Gravity.START or Gravity.CENTER_VERTICAL
                                    maxLines = 2
                                    ellipsize = android.text.TextUtils.TruncateAt.END
                                    setTextColor(ink)
                                    setOnLongClickListener {
                                        if (canChange()) chatOptions(c)
                                        true
                                    }
                                },
                            LinearLayout.LayoutParams(0, -2, 1f),
                        )
                        line.addView(
                            icon(R.drawable.ic_more, "Options for $title") {
                                if (canChange()) chatOptions(c)
                            }
                        )
                        return line
                    }
                }
        }
        query.doAfterTextChanged { refreshHistory() }
        refreshHistory()
        side.addView(
            action("Settings") {
                layout.closeDrawer(side, motion)
                settings()
            }
        )
        side.addView(
            label("Techwadh AI  ·  ${version.versionName}", 12f, muted).apply {
                gravity = Gravity.CENTER
                setPadding(dp(8))
            }
        )
    }

    override fun onBackPressed() {
        if (layout.isDrawerVisible(side)) layout.closeDrawer(side, motion)
        else if (active().temporary) switchTo { ChatStore.privateChat = null }
        else super.onBackPressed()
    }

    private fun toolsSheet(fromSettings: Boolean = false) {
        if (!canChange()) return
        sheet(
            "Web search",
            listOf("Auto", "On", "Off") + if (fromSettings) emptyList() else listOf("Settings"),
            searchMode,
        ) {
            if (it == "Settings") settings()
            else {
                searchMode = it
                prefs.edit().putString("search_mode", it).apply()
                updateProgress()
            }
        }
    }

    private fun modelDialog() {
        if (!canChange()) return
        val ultra = "Nemotron 3 Ultra\n$ULTRA"
        val custom = "Custom NVIDIA model"
        val fast = "Fast · Direct answers"
        val slow = "Deep Think · More time for reasoning"
        val choices = mutableListOf(ultra, custom)
        if (model == ULTRA) choices.addAll(listOf(fast, slow))
        sheet(
            "Model · " + if (model == ULTRA) "Nemotron 3 Ultra" else model,
            choices,
            if (model != ULTRA) custom else if (deep) slow else fast,
        ) {
            when (it) {
                custom -> {
                    val field =
                        EditText(this).apply {
                            setText(model)
                            isSingleLine = true
                        }
                    AlertDialog.Builder(this)
                        .setTitle(custom)
                        .setMessage("Enter a chat model ID from your NVIDIA catalog.")
                        .setView(field)
                        .setNegativeButton("Cancel", null)
                        .setPositiveButton("Save") { _, _ ->
                            val id = field.text.toString().trim()
                            if (id.isNotBlank()) {
                                prefs.edit().putString("model", id).apply()
                                render()
                            }
                        }
                        .show()
                }
                ultra -> prefs.edit().remove("model").apply()
                else -> deep = it == slow
            }
            render()
        }
    }

    private fun submit() {
        val q = input.text.toString().trim()
        if (q.isBlank() || busy()) return
        val c = active()
        start(c, q, searchMode, deep, false)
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
        for (i in maxOf(0, end - 21) until end) context.put(c.messages.getJSONObject(i))
        if (already && context.length() > 0) context.remove(context.length() - 1)
        if (!already) ChatStore.appendUser(c, q, mode, thinking)
        if (!already && truncateAt == null) {
            drafts.remove(c.id)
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
        ChatRuntime.lastError = ""
        if (j.notifications || j.background) requestNotifications()
        ChatRuntime.active = j
        try {
            startForegroundService(Intent(this, ChatService::class.java))
        } catch (e: Exception) {
            ChatRuntime.active = null
            ChatRuntime.lastError = "Could not start AI processing. Retry."
            ChatRuntime.errorChat = c.id
        }
        animateMessage = true
        following = true
        render()
        clock.removeCallbacks(tick)
        clock.post(tick)
    }

    private fun retry(c: ChatStore.Conversation) {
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

    private fun edit(c: ChatStore.Conversation, i: Int, old: String) {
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

    private fun chatOptions(c: ChatStore.Conversation) {
        val names =
            arrayOf("Open", "Rename", if (c.pinned) "Unpin" else "Pin", "Share", "Delete", "Export")
        AlertDialog.Builder(this)
            .setTitle(c.title)
            .setItems(names) { _, i ->
                when (i) {
                    0 -> {
                        switchTo { ChatStore.select(c.id) }
                    }
                    1 -> {
                        val e = EditText(this).apply { setText(c.title) }
                        AlertDialog.Builder(this)
                            .setTitle("Rename")
                            .setView(e)
                            .setNegativeButton("Cancel", null)
                            .setPositiveButton("Save") { _, _ ->
                                c.title = e.text.toString().trim().ifBlank { "New chat" }
                                ChatStore.save()
                                refreshHistory()
                                render()
                            }
                            .show()
                    }
                    2 -> {
                        c.pinned = !c.pinned
                        ChatStore.save()
                        refreshHistory()
                        render()
                    }
                    3 -> share(export(c))
                    5 -> saveFile(export(c))
                    4 ->
                        AlertDialog.Builder(this)
                            .setMessage("Delete this conversation?")
                            .setNegativeButton("Cancel", null)
                            .setPositiveButton("Delete") { _, _ ->
                                switchTo { ChatStore.delete(c.id) }
                                drafts.remove(c.id)
                            }
                            .show()
                }
            }
            .show()
    }

    private fun export(c: ChatStore.Conversation): String {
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

    private fun share(s: String) {
        startActivity(
            Intent.createChooser(
                Intent(Intent.ACTION_SEND).setType("text/plain").putExtra(Intent.EXTRA_TEXT, s),
                "Share",
            )
        )
    }

    private fun speak(s: String) {
        if (!ttsReady) {
            toast("Speech engine is not ready")
            return
        }
        val engine = tts ?: return
        if (engine.setLanguage(language) < 0) {
            toast("Speech language is unavailable")
            return
        }
        if (engine.isSpeaking) engine.stop()
        run {
            for ((i, part) in s.chunked(3000).withIndex()) engine.speak(
                part,
                if (i == 0) TextToSpeech.QUEUE_FLUSH else TextToSpeech.QUEUE_ADD,
                null,
                "read" + i,
            )
        }
    }

    private fun voice() {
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
        if (requestCode == 52) {
            val content = pendingExport
            pendingExport = null
            val uri = data?.data
            if (resultCode == RESULT_OK && uri != null && content != null)
                worker.execute {
                    val ok =
                        runCatching {
                                requireNotNull(contentResolver.openOutputStream(uri))
                                    .bufferedWriter()
                                    .use { it.write(content) }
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

    private val language
        get() =
            java.util.Locale.forLanguageTag(
                prefs.getString("language", java.util.Locale.getDefault().toLanguageTag()).orEmpty()
            )

    private fun settings() {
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
        item("Export current chat") { saveFile(export(active())) }
        item("Export saved chats (${ChatStore.chats.size})") {
            saveFile(ChatStore.chats.joinToString("\n") { export(it) })
        }
        item("Manage saved chats") {
            dialog.dismiss()
            layout.openDrawer(side, motion)
        }
        item("Delete all saved conversations") {
            if (canChange())
                AlertDialog.Builder(this)
                    .setMessage("Permanently delete all saved conversations on this device?")
                    .setNegativeButton("Cancel", null)
                    .setPositiveButton("Delete") { _, _ ->
                        if (canChange()) {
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

    private var pendingExport: String? = null

    private fun saveFile(content: String) {
        pendingExport = content
        runCatching {
                startActivityForResult(
                    Intent(Intent.ACTION_CREATE_DOCUMENT).apply {
                        addCategory(Intent.CATEGORY_OPENABLE)
                        type = "text/plain"
                        putExtra(Intent.EXTRA_TITLE, "Techwadh.txt")
                    },
                    52,
                )
            }
            .onFailure {
                pendingExport = null
                toast("No document provider available")
            }
    }

    private fun chooseInt(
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

    private fun textSetting(k: String, title: String, default: String) {
        val e =
            EditText(this).apply {
                setText(prefs.getString(k, default))
                inputType = InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_FLAG_MULTI_LINE
            }
        AlertDialog.Builder(this)
            .setTitle(title)
            .setView(e)
            .setNegativeButton("Cancel", null)
            .setPositiveButton("Save") { _, _ ->
                prefs.edit().putString(k, e.text.toString()).apply()
            }
            .show()
    }

    private fun testKeys() {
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
            if (selected.startsWith("nvidia/nemotron-3"))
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
                        .setMessage(
                            "NVIDIA: " + a + "\nTavily: " + b + "\nTests consume API quota."
                        )
                        .setPositiveButton("OK", null)
                        .show()
            }
        }
    }

    private fun secret(): SecretKey {
        val store = KeyStore.getInstance("AndroidKeyStore").apply { load(null) }
        (store.getKey("techwadh_ai_keys", null) as? SecretKey)?.let {
            return it
        }
        return KeyGenerator.getInstance(KeyProperties.KEY_ALGORITHM_AES, "AndroidKeyStore")
            .apply {
                init(
                    KeyGenParameterSpec.Builder(
                            "techwadh_ai_keys",
                            KeyProperties.PURPOSE_ENCRYPT or KeyProperties.PURPOSE_DECRYPT,
                        )
                        .setBlockModes(KeyProperties.BLOCK_MODE_GCM)
                        .setEncryptionPaddings(KeyProperties.ENCRYPTION_PADDING_NONE)
                        .build()
                )
            }
            .generateKey()
    }

    private fun encrypt(value: String): String {
        if (value.isBlank()) return ""
        val cipher =
            Cipher.getInstance("AES/GCM/NoPadding").apply { init(Cipher.ENCRYPT_MODE, secret()) }
        return Base64.encodeToString(cipher.iv, Base64.NO_WRAP) +
            ":" +
            Base64.encodeToString(cipher.doFinal(value.toByteArray(Charsets.UTF_8)), Base64.NO_WRAP)
    }

    fun readKey(name: String): String =
        runCatching {
                val parts = (prefs.getString(name, "") ?: "").split(":")
                if (parts.size != 2) ""
                else
                    Cipher.getInstance("AES/GCM/NoPadding").run {
                        init(
                            Cipher.DECRYPT_MODE,
                            secret(),
                            GCMParameterSpec(128, Base64.decode(parts[0], Base64.NO_WRAP)),
                        )
                        String(doFinal(Base64.decode(parts[1], Base64.NO_WRAP)), Charsets.UTF_8)
                    }
            }
            .getOrDefault("")

    private fun keysDialog() {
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

    override fun onStart() {
        super.onStart()
        clock.removeCallbacks(tick)
        clock.post(tick)
    }

    override fun onStop() {
        super.onStop()
        if (!active().temporary) drafts[active().id] = input.text.toString()
        clock.removeCallbacks(tick)
        if (!isChangingConfigurations && !prefs.getBoolean("background", true)) ChatRuntime.stop()
    }

    override fun onDestroy() {
        clock.removeCallbacks(tick)
        worker.shutdownNow()
        tts?.stop()
        tts?.shutdown()
        super.onDestroy()
    }
}
