package com.techwadh.ai

import android.content.Context
import java.util.UUID
import org.json.JSONArray
import org.json.JSONObject

object ChatStore {
    internal var openDatabase: (Context) -> Vault = Vault.Companion::open
    lateinit var archive: ArchiveStore
    val notes = mutableListOf<Note>()
    val projects = mutableListOf<Project>()
    private val serial = java.util.concurrent.Executors.newSingleThreadExecutor()
    private val saved = mutableMapOf<String, ThreadRow>()
    private val main = android.os.Handler(android.os.Looper.getMainLooper())
    @Volatile var writeFailed = false

    fun ready() = initialized

    fun dispatch(action: (ArchiveStore) -> Unit) {
        val store = archive
        serial.execute {
            try {
                action(store)
            } catch (e: Exception) {
                writeFailed = true
            }
        }
    }

    fun draft(id: String, text: String) {
        if (chats.none { it.id == id }) return
        ChatRuntime.drafts[id] = text
        dispatch { if (text.isBlank()) it.dao.clearDraft(id) else it.dao.put(Draft(id, text)) }
    }

    fun search(query: String, callback: (Set<String>) -> Unit) {
        val expression =
            Regex("[\\p{L}\\p{N}]+").findAll(query).take(10).joinToString(" ") { it.value + "*" }
        if (expression.isEmpty()) {
            callback(emptySet())
            return
        }
        dispatch { store ->
            val hits = store.dao.find(expression).toSet()
            main.post { callback(hits) }
        }
    }

    fun note(note: Note, remove: Boolean = false) {
        notes.removeAll { it.id == note.id }
        if (!remove) notes.add(note)
        dispatch { store ->
            store.db.runInTransaction {
                store.dao.unindex("note:" + note.id)
                if (remove) store.dao.deleteNote(note.id)
                else {
                    store.dao.put(note)
                    store.dao.index(Lookup("note:" + note.id, note.content))
                }
            }
        }
    }

    @Volatile private var initialized = false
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
        var project: String = "",
        var renamed: Boolean = false,
        var persisted: Int = 0,
    )

    @Synchronized
    fun init(context: Context) {
        if (initialized) return
        val store = ArchiveStore(openDatabase(context.applicationContext))
        try {
            store.migrate(context.getSharedPreferences("local", Context.MODE_PRIVATE))
            val dao = store.dao
            val loaded = mutableListOf<Conversation>()
            saved.clear()
            for (skip in 0 until dao.size() step 128) {
                for (row in dao.page(skip, 128)) {
                    val messages = JSONArray()
                    for (start in 0 until dao.count(row.id) step 128) dao.turns(row.id, start, 128)
                        .forEach { messages.put(store.decode(it)) }
                    loaded.add(
                        Conversation(
                            row.id,
                            row.title,
                            row.pinned,
                            messages,
                            false,
                            row.updated,
                            row.project,
                            row.renamed,
                            messages.length(),
                        )
                    )
                    saved[row.id] = row
                }
            }
            check(loaded.isNotEmpty())
            chats.clear()
            chats.addAll(loaded)
            current = dao.meta("current")?.takeIf { it in saved } ?: chats.first().id
            notes.clear()
            notes.addAll(dao.notes())
            projects.clear()
            projects.addAll(dao.projects())
            ChatRuntime.drafts.clear()
            dao.drafts().forEach { ChatRuntime.drafts[it.chat] = it.text }
            archive = store
            initialized = true
        } catch (e: Exception) {
            store.db.close()
            throw e
        }
    }

    fun active(): Conversation = privateChat ?: chats.first { it.id == current }

    fun find(id: String): Conversation? =
        if (privateChat?.id == id) privateChat else chats.firstOrNull { it.id == id }

    fun newChat(temporary: Boolean = false, project: String = ""): Conversation {
        val c =
            Conversation(
                UUID.randomUUID().toString(),
                if (temporary) "Incognito chat" else "New chat",
                temporary = temporary,
                project = if (temporary) "" else project,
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
            dispatch { it.dao.put(Meta("current", id)) }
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
        if (!c.temporary && !c.renamed && c.title == "New chat") c.title = titleFor(text)
        if (!c.temporary) {
            chats.remove(c)
            chats.add(0, c)
            persist(c)
        }
    }

    fun truncate(c: Conversation, at: Int) {
        c.persisted = minOf(c.persisted, at)
        while (c.messages.length() > at) c.messages.remove(c.messages.length() - 1)
    }

    fun persist(c: Conversation, complete: Boolean = false) {
        if (c.temporary || !initialized) return
        val row = ThreadRow(c.id, c.title, c.pinned, c.updated, c.project, c.renamed)
        val from = c.persisted
        if (!complete && saved[c.id] == row && from == c.messages.length()) return
        val tail = (from until c.messages.length()).map { c.messages.getJSONObject(it) }
        c.persisted = c.messages.length()
        saved[c.id] = row
        dispatch { it.write(row, from, tail, complete) }
    }

    fun save() {
        if (!initialized) return
        val ids = chats.mapTo(hashSetOf()) { it.id }
        val deleted = saved.keys - ids
        for (id in deleted) {
            ResearchCache.forget(id)
            saved.remove(id)
            ChatRuntime.drafts.remove(id)
            notes.removeAll { it.scope == "chat:$id" }
        }
        chats.forEach { persist(it) }
        val chosen = current
        dispatch { store ->
            store.db.runInTransaction {
                deleted.forEach { store.remove(it) }
                store.dao.put(Meta("current", chosen))
            }
        }
    }

    fun titleFor(text: String) =
        text.trim().replace(Regex("\\s+"), " ").take(55).ifBlank { "New chat" }
}

object SearchRules {
    fun fresh(q: String): Boolean =
        Regex(
                "(?i)\\b(latest|today|current|breaking|recent|news|yesterday|this week|this month)\\b|आज|ताज़ा|ताजा|खबर|अभी|आजकल|\\b(?:kal|aaj)\\b"
            )
            .containsMatchIn(q)

    fun shouldSearch(q: String) = Intelligence.search(q)
}
