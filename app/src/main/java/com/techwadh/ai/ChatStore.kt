package com.techwadh.ai

import android.content.Context
import java.util.UUID
import org.json.JSONArray
import org.json.JSONObject

object ChatStore {
    private lateinit var preferences: android.content.SharedPreferences
    private var initialized = false
    val chats = mutableListOf<Conversation>()
    var current = ""
    var privateChat: Conversation? = null

    data class Conversation(
        val id: String,
        var title: String,
        var pinned: Boolean = false,
        val messages: JSONArray = JSONArray(),
        val temporary: Boolean = false,
        var updated: Long = 0,
    )

    @Synchronized
    fun init(context: Context) {
        if (initialized) return
        preferences = context.applicationContext.getSharedPreferences("local", Context.MODE_PRIVATE)
        val p = preferences
        val stored =
            runCatching { JSONArray(p.getString("chats_v1", "[]") ?: "[]") }
                .getOrDefault(JSONArray())
        for (i in 0 until stored.length()) {
            val o = stored.optJSONObject(i) ?: continue
            chats.add(
                Conversation(
                    o.getString("id"),
                    o.optString("title", "New chat"),
                    o.optBoolean("pinned"),
                    o.optJSONArray("messages") ?: JSONArray(),
                    updated = o.optLong("updated"),
                )
            )
        }
        if (chats.isEmpty()) {
            val legacy =
                runCatching { JSONArray(p.getString("history", "[]") ?: "[]") }
                    .getOrDefault(JSONArray())
            val c =
                Conversation(
                    UUID.randomUUID().toString(),
                    if (legacy.length() > 0)
                        titleFor(legacy.optJSONObject(0)?.optString("content") ?: "")
                    else "New chat",
                    messages = legacy,
                )
            chats.add(c)
        }
        current = p.getString("current_chat", "") ?: ""
        if (chats.none { it.id == current }) current = chats.first().id
        initialized = true
        save()
    }

    fun active(): Conversation = privateChat ?: chats.first { it.id == current }

    fun find(id: String): Conversation? =
        if (privateChat?.id == id) privateChat else chats.firstOrNull { it.id == id }

    fun newChat(temporary: Boolean = false): Conversation {
        val c =
            Conversation(
                UUID.randomUUID().toString(),
                if (temporary) "Incognito chat" else "New chat",
                temporary = temporary,
            )
        if (temporary) privateChat = c
        else {
            privateChat = null
            chats.add(0, c)
            current = c.id
            save()
        }
        return c
    }

    fun select(id: String) {
        if (chats.any { it.id == id }) {
            privateChat = null
            current = id
            save()
        }
    }

    fun delete(id: String) {
        chats.removeAll { it.id == id }
        if (chats.isEmpty()) newChat()
        if (chats.none { it.id == current }) current = chats.first().id
        save()
    }

    fun appendUser(c: Conversation, text: String, mode: String, deep: Boolean) {
        c.updated = System.currentTimeMillis()
        c.messages.put(
            JSONObject()
                .put("time", c.updated)
                .put("role", "user")
                .put("content", text)
                .put("search", mode)
                .put("deep", deep)
        )
        if (!c.temporary && c.title == "New chat") c.title = titleFor(text)
        if (!c.temporary) {
            chats.remove(c)
            chats.add(0, c)
            save()
        }
    }

    fun truncate(c: Conversation, at: Int) {
        while (c.messages.length() > at) c.messages.remove(c.messages.length() - 1)
        if (!c.temporary) save()
    }

    fun save() {
        if (!initialized) return
        val arr = JSONArray()
        for (c in chats) arr.put(
            JSONObject()
                .put("id", c.id)
                .put("title", c.title)
                .put("updated", c.updated)
                .put("pinned", c.pinned)
                .put("messages", c.messages)
        )
        preferences
            .edit()
            .putString("chats_v1", arr.toString())
            .putString("current_chat", current)
            .apply()
    }

    fun titleFor(text: String) =
        text.trim().replace(Regex("\\s+"), " ").take(55).ifBlank { "New chat" }
}

object SearchRules {
    fun fresh(q: String): Boolean =
        Regex(
                "(?i)\\b(latest|today|current|breaking|recent|news|yesterday|this week|this month)\\b|आज|ताज़ा|ताजा|खबर|अभी|आजकल|kal|aaj"
            )
            .containsMatchIn(q)

    fun shouldSearch(q: String): Boolean =
        fresh(q) ||
            Regex(
                    "(?i)\\b(search|look up|find online|weather|stock price|exchange rate|near me|price|release date)\\b|सर्च|खोज|मौसम|कीमत"
                )
                .containsMatchIn(q)
}
