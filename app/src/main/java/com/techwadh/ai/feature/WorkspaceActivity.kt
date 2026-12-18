package com.techwadh.ai

import android.app.AlertDialog
import android.content.Intent
import android.widget.*
import java.util.UUID
import kotlinx.coroutines.*
import org.json.*

abstract class WorkspaceActivity : SaffronActivity() {
    internal abstract fun switchTo(change: () -> Unit)

    internal abstract fun render()

    internal abstract fun saveFile(content: String, format: String = "txt")

    internal abstract val screen: CoroutineScope
    private var destination: String? = null

    internal fun editValue(title: String, initial: String = "", apply: (String) -> Unit) {
        val value =
            EditText(this).apply {
                setText(initial)
                maxLines = 8
            }
        AlertDialog.Builder(this)
            .setTitle(title)
            .setView(value)
            .setNegativeButton("Cancel", null)
            .setPositiveButton("Save") { _, _ ->
                value.text.toString().trim().takeIf { it.isNotEmpty() }?.let(apply)
            }
            .show()
    }

    private fun confirm(text: String, apply: () -> Unit) {
        AlertDialog.Builder(this)
            .setMessage(text)
            .setNegativeButton("Cancel", null)
            .setPositiveButton("Confirm") { _, _ -> apply() }
            .show()
    }

    internal fun projects() {
        val entries = ChatStore.projects.toList()
        val names = entries.mapIndexed { i, p -> "${i+1}. ${p.name}" }
        sheet("Projects", listOf("Create project") + names) { key ->
            if (key == "Create project")
                editValue("Project name") { name ->
                    val p = Project(UUID.randomUUID().toString(), name.take(80), "", "")
                    saveProject(p)
                    project(p)
                }
            else project(entries[names.indexOf(key)])
        }
    }

    private fun saveProject(p: Project) {
        ChatStore.projects.removeAll { it.id == p.id }
        ChatStore.projects.add(p)
        ChatStore.dispatch { it.dao.put(p) }
    }

    private fun project(p: Project) {
        val chats = ChatStore.chats.filter { it.project == p.id }
        val menu =
            listOf(
                "New project chat",
                "Search chats",
                "Description",
                "Instructions",
                "Knowledge files",
                "Project memories",
                "Export project",
                "Delete project",
            )
        val titles = chats.mapIndexed { i, c -> "${i+1}. ${c.title}" }
        sheet(p.name + "\n" + p.description, menu + titles) { key ->
            when (key) {
                menu[0] -> switchTo { ChatStore.newChat(project = p.id) }
                menu[1] ->
                    editValue("Search in project") { q ->
                        val hits =
                            chats.filter { c ->
                                c.title.contains(q, true) ||
                                    (0 until c.messages.length()).any {
                                        c.messages
                                            .getJSONObject(it)
                                            .optString("content")
                                            .contains(q, true)
                                    }
                            }
                        if (hits.isEmpty()) toast("No matches")
                        else {
                            val labels = hits.mapIndexed { i, c -> "${i+1}. ${c.title}" }
                            sheet("Results", labels) {
                                switchTo { ChatStore.select(hits[labels.indexOf(it)].id) }
                            }
                        }
                    }
                menu[2] ->
                    editValue("Description", p.description) {
                        saveProject(p.copy(description = it))
                    }
                menu[3] ->
                    editValue("Project instructions", p.instructions) {
                        saveProject(p.copy(instructions = it.take(1000)))
                    }
                menu[4] -> files(p.id)
                menu[5] -> memories(p.id)
                menu[6] -> {
                    val json =
                        JSONObject(Documents.backup(chats))
                            .put("project", p.name)
                            .put("instructions", p.instructions)
                            .put("description", p.description)
                    json.put(
                        "notes",
                        JSONArray(
                            ChatStore.notes
                                .filter { it.scope == p.id }
                                .map { JSONObject().put("type", it.kind).put("text", it.content) }
                        ),
                    )
                    saveFile(json.toString(), "json")
                }
                menu[7] ->
                    confirm("Delete this project, its chats, memories and files?") {
                        if (chats.any { it.id in ChatRuntime.jobs })
                            toast("Stop project requests first")
                        else
                            switchTo {
                                ChatStore.projects.removeAll { it.id == p.id }
                                ChatStore.notes
                                    .filter { it.scope == p.id }
                                    .forEach { ChatStore.note(it, true) }
                                ChatStore.dispatch { it.dao.deleteProject(p.id) }
                                chats.forEach { ChatStore.delete(it.id) }
                            }
                    }
                else -> switchTo { ChatStore.select(chats[titles.indexOf(key)].id) }
            }
        }
    }

    internal fun memories(scope: String = "") {
        val notes = ChatStore.notes.filter { it.scope == scope && it.kind == "memory" }
        val names = notes.mapIndexed { i, m -> "${i+1}. " + m.content.take(80) }
        val menu = listOf("Remember a fact", "Export memories", "Clear memories")
        sheet(
            if (prefs.getBoolean("remember", false)) "Saved memories · Retrieval enabled"
            else "Saved memories · Retrieval off",
            menu + names,
        ) { key ->
            when (key) {
                menu[0] ->
                    editValue("Remember for this workspace") {
                        ChatStore.note(
                            Note(UUID.randomUUID().toString(), scope, "memory", it.take(500))
                        )
                    }
                menu[1] -> saveFile(notes.joinToString("\n") { it.content })
                menu[2] ->
                    confirm("Delete all memories in this workspace?") {
                        notes.forEach { ChatStore.note(it, true) }
                    }
                else -> {
                    val n = notes[names.indexOf(key)]
                    sheet(n.content, listOf("Edit", "Delete")) {
                        if (it == "Edit")
                            editValue("Memory", n.content) { text ->
                                ChatStore.note(n.copy(content = text.take(500)))
                            }
                        else ChatStore.note(n, true)
                    }
                }
            }
        }
    }

    internal fun files(scope: String) {
        val groups =
            ChatStore.notes.filter { it.scope == scope && it.kind != "memory" }.groupBy { it.kind }
        sheet("Files · Selected excerpts go to NVIDIA", listOf("Attach document") + groups.keys) {
            key ->
            if (key == "Attach document") pick(scope)
            else {
                val chunks = groups.getValue(key)
                sheet(key + "\n" + chunks.first().content.take(450), listOf("Remove file")) {
                    chunks.forEach { ChatStore.note(it, true) }
                    render()
                }
            }
        }
    }

    internal fun pick(scope: String) {
        destination = scope
        runCatching {
                startActivityForResult(
                    Intent(Intent.ACTION_OPEN_DOCUMENT)
                        .setType("*/*")
                        .addCategory(Intent.CATEGORY_OPENABLE),
                    77,
                )
            }
            .onFailure { toast("No file picker available") }
    }

    internal fun document(uri: android.net.Uri) {
        val scope = destination ?: return
        destination = null
        screen.launch {
            try {
                val (name, text) =
                    withContext(Dispatchers.IO) { Documents.read(applicationContext, uri) }
                if (scope == "import") {
                    val rows = withContext(Dispatchers.Default) { Documents.parse(text) }
                    confirm(
                        "Import ${rows.size} chats as independent copies? Project data stays in the export."
                    ) {
                        ChatStore.chats.addAll(rows)
                        ChatStore.save()
                        switchTo { ChatStore.select(rows.first().id) }
                    }
                } else {
                    confirm(
                        "$name · ${text.length} characters\n\n" +
                            text.take(350) +
                            "\n\nSave locally and send selected passages with requests in this workspace?"
                    ) {
                        val chunks = Documents.chunks(text)
                        val tag = "File · $name · " + UUID.randomUUID().toString().take(6)
                        val rows =
                            chunks.mapIndexed { i, chunk ->
                                Note(tag + "-" + i.toString().padStart(5, '0'), scope, tag, chunk)
                            }
                        ChatStore.notes.addAll(rows)
                        ChatStore.dispatch { store ->
                            store.db.runInTransaction { rows.forEach { store.dao.put(it) } }
                        }
                        toast("Attached $name")
                        render()
                    }
                }
            } catch (e: Exception) {
                if (isActive)
                    toast(
                        "Cannot read file. Use UTF-8 text, DOCX or text PDF (Android 15+), up to 2 MB."
                    )
            }
        }
    }

    internal fun branch(c: ChatStore.Conversation, index: Int) {
        switchTo {
            val b = ChatStore.newChat(c.temporary, c.project)
            b.title = "Branch · " + c.title
            for (i in 0..index) b.messages.put(JSONObject(c.messages.getJSONObject(i).toString()))
            b.updated = System.currentTimeMillis()
            ChatStore.persist(b)
        }
    }

    internal fun exportAnswer(text: String) {
        sheet("Export answer", listOf("txt", "md", "csv", "json", "pdf")) {
            saveFile(if (it == "json") JSONObject().put("answer", text).toString() else text, it)
        }
    }

    internal fun diagnostics() {
        var today = 0L
        var requests = 0
        var searches = 0
        var chatTokens = 0L
        val records = JSONArray()
        val date = java.time.LocalDate.now()
        for (c in ChatStore.chats) for (i in 0 until c.messages.length()) {
            val m = c.messages.getJSONObject(i)
            if (!m.has("requestId")) continue
            val count = m.optInt("usage", -1).coerceAtLeast(0)
            if (ChatStore.active().id == c.id) chatTokens += count
            if (
                java.time.Instant.ofEpochMilli(m.optLong("time"))
                    .atZone(java.time.ZoneId.systemDefault())
                    .toLocalDate() == date
            ) {
                today += count
                requests++
                searches += m.optInt("searchCount")
            }
            val record = JSONObject()
            for (k in
                listOf(
                    "elapsed",
                    "firstMs",
                    "usage",
                    "inputTokens",
                    "outputTokens",
                    "searchCount",
                    "retries",
                    "contextEstimate",
                )) record.put(k, m.optLong(k, -1))
            records.put(record)
        }
        val info = packageManager.getPackageInfo(packageName, 0)
        val summary =
            "Today · $requests saved answers · $searches searches\nReported tokens · $today today · $chatTokens in current chat\nMissing provider counts excluded. Export contains only numeric metrics, version and migration status."
        confirm(summary + "\n\nExport diagnostics?") {
            saveFile(
                JSONObject()
                    .put("version", info.versionName)
                    .put("migration", "verified-v1")
                    .put("metrics", records)
                    .toString(),
                "json",
            )
        }
    }
}
