package com.techwadh.ai

import android.content.SharedPreferences
import java.util.UUID
import org.json.JSONArray
import org.json.JSONObject

class ArchiveStore(val db: Vault) {
    val dao = db.archive()

    fun append(chat: String, pos: Int, message: JSONObject) {
        val body = message.getString("content")
        val meta = JSONObject(message.toString())
        meta.remove("content")
        val sources = meta.remove("sources") as? JSONArray
        if (sources != null) meta.put("hasReferences", true)
        dao.insert(
            Turn(
                chat,
                pos,
                message.getString("role"),
                body,
                message.optLong("time"),
                message.optString(
                    "state",
                    if (message.optBoolean("incomplete")) "Interrupted" else "Completed",
                ),
                message.optString("model"),
                message.optInt("usage", -1),
                meta.toString(),
            )
        )
        if (sources != null)
            for (i in 0 until sources.length()) dao.insert(
                Reference(chat, pos, i, sources.getJSONObject(i).toString())
            )
        dao.index(Lookup(chat, body))
    }

    fun decode(row: Turn): JSONObject {
        val result = JSONObject(row.metadata).put("content", row.body)
        if (result.remove("hasReferences") == true) {
            val sources = JSONArray()
            dao.refs(row.chat, row.position).forEach { sources.put(JSONObject(it.data)) }
            result.put("sources", sources)
        }
        return result
    }

    fun remove(id: String) {
        dao.trim(id, 0)
        dao.trimRefs(id, 0)
        dao.unindex(id)
        dao.clearDraft(id)
        dao.finish(id)
        dao.remove(id)
        dao.clearScope("chat:$id")
    }

    fun write(row: ThreadRow, from: Int, tail: List<JSONObject>, complete: Boolean = false) {
        db.runInTransaction {
            dao.put(row)
            if (dao.count(row.id) > from) {
                dao.trim(row.id, from)
                dao.trimRefs(row.id, from)
                dao.unindex(row.id)
                for (start in 0 until from step 128) dao.turns(row.id, start, 128).forEach {
                    dao.index(Lookup(row.id, it.body))
                }
            }
            tail.forEachIndexed { i, m -> append(row.id, from + i, m) }
            if (complete) dao.finish(row.id)
        }
    }

    fun migrate(p: SharedPreferences) {
        db.runInTransaction {
            if (dao.meta("migration") == null) {
                check(dao.size() == 0)
                // Build 7 kept its original history after conversion. Its v1 array is
                // authoritative.
                val rows =
                    if (p.contains("chats_v1")) JSONArray(p.getString("chats_v1", null)!!)
                    else
                        JSONArray()
                            .put(
                                JSONObject()
                                    .put("id", UUID.randomUUID().toString())
                                    .put("messages", JSONArray(p.getString("history", "[]")!!))
                            )
                if (rows.length() == 0)
                    rows.put(
                        JSONObject()
                            .put("id", UUID.randomUUID().toString())
                            .put("messages", JSONArray())
                    )
                val seen = mutableSetOf<String>()
                for (i in 0 until rows.length()) {
                    val raw = rows.getJSONObject(i)
                    val id = raw.getString("id")
                    check(id.isNotBlank() && seen.add(id))
                    val turns = raw.getJSONArray("messages")
                    val row =
                        ThreadRow(
                            id,
                            raw.optString(
                                "title",
                                ChatStore.titleFor(
                                    turns.optJSONObject(0)?.optString("content").orEmpty()
                                ),
                            ),
                            raw.optBoolean("pinned"),
                            raw.optLong("updated"),
                        )
                    dao.put(row)
                    for (k in 0 until turns.length()) append(id, k, turns.getJSONObject(k))
                    check(dao.count(id) == turns.length())
                    for (offset in 0 until turns.length() step 100) {
                        dao.turns(id, offset, 100).forEach { turn ->
                            val original = turns.getJSONObject(turn.position)
                            val restored = decode(turn)
                            check(
                                original.length() == restored.length() &&
                                    original.keys().asSequence().all { key ->
                                        original.get(key).toString() == restored.get(key).toString()
                                    }
                            )
                        }
                    }
                }
                check(dao.size() == seen.size)
                dao.put(
                    Meta(
                        "current",
                        p.getString("current_chat", "")?.takeIf { it in seen }
                            ?: rows.getJSONObject(0).getString("id"),
                    )
                )
                dao.put(Meta("migration", "verified-v1"))
            }
            for (task in dao.pending()) {
                val pos = dao.count(task.chat)
                if (pos > 0 && task.text.isNotBlank())
                    append(
                        task.chat,
                        pos,
                        JSONObject()
                            .put("role", "assistant")
                            .put("content", task.text)
                            .put("incomplete", true)
                            .put("state", "Interrupted")
                            .put("sources", JSONArray(task.sources))
                            .put("model", task.model),
                    )
                dao.finish(task.chat)
            }
        }
        check(dao.meta("migration") == "verified-v1")
        if (p.contains("history") || p.contains("chats_v1"))
            check(p.edit().remove("history").remove("chats_v1").remove("current_chat").commit())
    }
}
