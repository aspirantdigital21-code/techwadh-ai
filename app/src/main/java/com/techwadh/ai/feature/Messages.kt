package com.techwadh.ai

import android.app.AlertDialog
import android.graphics.Typeface
import android.net.Uri
import android.view.Gravity
import android.view.View
import android.view.inputmethod.InputMethodManager
import android.widget.*
import androidx.core.view.*
import androidx.recyclerview.widget.*
import com.techwadh.ai.Saffron.ink
import com.techwadh.ai.Saffron.muted
import com.techwadh.ai.Saffron.panel
import kotlinx.coroutines.*

internal fun MainActivity.message(box: LinearLayout, c: ChatStore.Conversation, i: Int) {
    val m = c.messages.getJSONObject(i)
    val user = m.optString("role") == "user"
    val text = m.optString("content")
    fun options() {
        val names = mutableListOf("Copy", "Select text", "Share", "Read aloud", "Stop reading")
        names.addAll(listOf("Export answer", "Branch here"))
        val priority = if (m.optBoolean("important")) "Remove priority" else "Prioritize in context"
        names.add(priority)
        if (!c.temporary) names.add("Remember excerpt")
        if (m.has("alternatives")) names.add("Previous answers")
        if (m.has("contextEstimate")) names.add("Request details")
        if (user) names.add("Edit and resend")
        if (!user && i == c.messages.length() - 1) names.add("Regenerate")
        sheet("Message", names) {
            when (it) {
                priority ->
                    if (canChange()) {
                        val updated =
                            org.json
                                .JSONObject(m.toString())
                                .put("important", !m.optBoolean("important"))
                        c.messages.put(i, updated)
                        c.persisted = minOf(c.persisted, i)
                        ChatStore.persist(c)
                        render()
                    }
                "Remember excerpt" ->
                    editValue("Review saved memory · 500 characters", text.take(500)) { fact ->
                        ChatStore.note(
                            Note(
                                java.util.UUID.randomUUID().toString(),
                                c.project,
                                "memory",
                                fact.take(500),
                            )
                        )
                        toast("Saved in this workspace")
                    }
                "Export answer" -> exportAnswer(text)
                "Branch here" -> branch(c, i)
                "Request details" ->
                    AlertDialog.Builder(this)
                        .setTitle(m.optString("model"))
                        .setMessage(
                            "Estimated input · " +
                                m.optInt("contextEstimate") +
                                " tokens\nSearch requests · " +
                                m.optInt("searchCount") +
                                "\nFirst output · " +
                                m.optLong("firstMs") +
                                " ms\nRetries · " +
                                m.optInt("retries")
                        )
                        .setPositiveButton("Done", null)
                        .show()
                "Previous answers" -> {
                    val a = m.getJSONArray("alternatives")
                    val labels = (0 until a.length()).map { "Answer " + (it + 1) }
                    sheet("Alternatives", labels) { choice ->
                        val old = a.getJSONObject(labels.indexOf(choice))
                        val v = col().apply { setPadding(dp(18)) }
                        renderMarkdown(v, old.optString("content"), old.optJSONArray("sources"))
                        AlertDialog.Builder(this)
                            .setView(ScrollView(this).apply { addView(v) })
                            .setPositiveButton("Done", null)
                            .show()
                    }
                }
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
                "Stop reading" -> playback.stop()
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
    if (m.optBoolean("important")) box.addView(label("Prioritized in context", 12f, Saffron.accent))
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
                            date +
                            if (s.has("excerpt")) "\n" + s.optString("excerpt").take(230) else ""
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
        val warning = Evidence.warning(text, sources?.length() ?: 0)
        if (warning.isNotEmpty()) box.addView(label(warning, 13f, Saffron.error))
        val usage = m.optInt("usage", -1)
        box.addView(
            label(
                (if (m.optBoolean("incomplete")) m.optString("state", "Incomplete") + " · "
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
        actions.addView(icon(R.drawable.ic_stop, "Stop reading") { playback.stop() })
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

internal fun MainActivity.welcome(box: LinearLayout) {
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
