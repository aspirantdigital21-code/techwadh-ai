package com.techwadh.ai

import android.app.AlertDialog
import android.widget.*
import androidx.core.view.*
import androidx.recyclerview.widget.*
import kotlinx.coroutines.*

internal fun MainActivity.researchPicker() {
    val options =
        listOf(
            "Regular search",
            "Quick · 1 search",
            "Standard · up to 3 searches",
            "Deep · up to 5 searches",
        )
    val values = listOf(0, 1, 3, 5)
    sheet(
        "Research uses NVIDIA and Tavily quota. Applies to Search On.",
        options,
        options[values.indexOf(prefs.getInt("research", 0)).coerceAtLeast(0)],
    ) {
        val depth = values[options.indexOf(it)]
        prefs.edit().putInt("research", depth).apply()
        if (depth != 0) {
            searchMode = "On"
            prefs.edit().putString("search_mode", "On").apply()
        }
        updateProgress()
    }
}

internal fun MainActivity.toolsSheet(fromSettings: Boolean = false) {
    val choices = mutableListOf("Auto", "On", "Off", "Research depth")
    if (!fromSettings) {
        if (!active().temporary) choices.add("Attachments")
        choices.addAll(listOf("Find in chat", "Settings"))
    }
    sheet("Web search and tools", choices, searchMode) {
        when (it) {
            "Attachments" -> files("chat:" + active().id)
            "Settings" -> settings()
            "Research depth" -> researchPicker()
            "Find in chat" ->
                editValue("Find in chat") { q ->
                    val messages = active().messages
                    val hits =
                        (0 until messages.length()).filter {
                            messages.getJSONObject(it).optString("content").contains(q, true)
                        }
                    val names =
                        hits.map {
                            "Message ${it+1} · " +
                                messages.getJSONObject(it).optString("content").take(60)
                        }
                    if (hits.isEmpty()) toast("No matches")
                    else
                        sheet("Matches", names) { name ->
                            following = false
                            (scroll.layoutManager as LinearLayoutManager)
                                .scrollToPositionWithOffset(hits[names.indexOf(name)], 0)
                        }
                }
            else -> {
                searchMode = it
                prefs.edit().putString("search_mode", it).apply()
                updateProgress()
            }
        }
    }
}

internal fun MainActivity.modelDialog() {
    if (!canChange()) return
    val ultra = "Nemotron 3 Ultra\n$ULTRA"
    val custom = "Custom NVIDIA model"
    val fast = "Fast · Direct answers"
    val slow = "Deep Think · More time for reasoning"
    val choices = mutableListOf(ultra, custom)
    if (model == ULTRA) choices.addAll(listOf(fast, slow, "Automatic · Match task complexity"))
    sheet(
        "Model · " + if (model == ULTRA) "Nemotron 3 Ultra" else model,
        choices,
        if (model != ULTRA) custom
        else if (autoThink) "Automatic · Match task complexity" else if (deep) slow else fast,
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
            else -> {
                autoThink = it.startsWith("Automatic")
                deep = it == slow
            }
        }
        render()
    }
}
