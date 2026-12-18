package com.techwadh.ai

import android.app.AlertDialog
import android.view.Gravity
import android.view.View
import android.widget.*
import androidx.core.view.*
import androidx.core.widget.doAfterTextChanged
import androidx.recyclerview.widget.*
import com.techwadh.ai.Saffron.ink
import com.techwadh.ai.Saffron.muted
import com.techwadh.ai.Saffron.panel
import com.techwadh.ai.Saffron.surface
import kotlinx.coroutines.*

internal fun MainActivity.drawer() {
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
    val secondary = row()
    secondary.addView(
        action("Projects") {
            layout.closeDrawer(side, motion)
            projects()
        },
        LinearLayout.LayoutParams(0, -2, 1f),
    )
    secondary.addView(
        action("Active") {
            val jobs = ChatRuntime.jobs.values.toList()
            if (jobs.isEmpty()) toast("No active requests")
            else {
                val labels =
                    jobs.mapIndexed { i, j ->
                        "${i+1}. " + (ChatStore.find(j.id)?.title ?: "Chat") + " · " + j.phase
                    }
                sheet("Active requests", labels) { choice ->
                    val j = jobs[labels.indexOf(choice)]
                    if (ChatRuntime.jobs[j.id] === j)
                        sheet(j.phase, listOf("Open chat", "Cancel request")) {
                            if (it == "Cancel request") ChatRuntime.stop(j)
                            else if (active().id == j.id) layout.closeDrawer(side, motion)
                            else switchTo { ChatStore.select(j.id) }
                        }
                }
            }
        },
        LinearLayout.LayoutParams(0, -2, 1f),
    )
    side.addView(secondary)
    val list = ListView(this).apply { divider = null }
    side.addView(list, LinearLayout.LayoutParams(-1, 0, 1f))
    var hits = emptySet<String>()
    refreshHistory = {
        val q = query.text.toString().trim()
        val items = mutableListOf<Pair<String, ChatStore.Conversation?>>()
        val groups =
            ChatStore.chats
                .filter { c -> q.isEmpty() || c.title.contains(q, true) || c.id in hits }
                .groupBy { historyGroup(it.pinned, it.updated) }
        for (group in
            listOf("Pinned", "Today", "Yesterday", "Previous 7 Days", "Older", "Undated")) {
            val entries = groups[group] ?: continue
            items.add(group to null)
            entries.forEach {
                items.add((if (it.id in ChatRuntime.jobs) "Active · " else "") + it.title to it)
            }
        }
        if (items.isEmpty()) items.add("No matching conversations" to null)
        list.adapter =
            object : BaseAdapter() {
                override fun getCount() = items.size

                override fun getItem(i: Int) = items[i]

                override fun getItemId(i: Int) = i.toLong()

                override fun getView(i: Int, reused: View?, parent: android.view.ViewGroup): View {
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
                                    if (c.id !in ChatRuntime.jobs) chatOptions(c)
                                    else toast("Stop this response to manage its chat")
                                    true
                                }
                            },
                        LinearLayout.LayoutParams(0, -2, 1f),
                    )
                    line.addView(
                        icon(R.drawable.ic_more, "Options for $title") {
                            if (c.id !in ChatRuntime.jobs) chatOptions(c)
                            else toast("Stop this response to manage its chat")
                        }
                    )
                    return line
                }
            }
    }
    query.doAfterTextChanged {
        val q = it.toString().trim()
        hits = emptySet()
        refreshHistory()
        if (q.isNotEmpty())
            ChatStore.search(q) { found ->
                if (query.text.toString().trim() == q) {
                    hits = found
                    refreshHistory()
                }
            }
    }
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

internal fun MainActivity.chatOptions(c: ChatStore.Conversation) {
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
                            c.renamed = true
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
