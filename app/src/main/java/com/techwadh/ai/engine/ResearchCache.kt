package com.techwadh.ai

import android.os.SystemClock
import android.util.LruCache
import org.json.JSONArray

/** Short-lived, conversation-scoped results. Never cache an incognito or time-sensitive search. */
object ResearchCache {
    private data class Hit(val until: Long, val results: String)

    private val values = LruCache<String, Hit>(12)

    @Synchronized fun clear() = values.evictAll()

    @Synchronized
    fun forget(id: String) {
        values.snapshot().keys.filter { it.startsWith("$id/") }.forEach { values.remove(it) }
    }

    private fun key(j: ChatRuntime.Job) = j.id + "/" + j.depth + "/" + j.prompt.trim()

    fun eligible(j: ChatRuntime.Job) =
        j.cache && j.persistent && !SearchRules.fresh(j.prompt) && j.history.length() == 0

    fun read(j: ChatRuntime.Job): JSONArray? {
        if (!eligible(j)) return null
        val hit = values.get(key(j)) ?: return null
        return if (hit.until > SystemClock.elapsedRealtime()) JSONArray(hit.results) else null
    }

    fun put(j: ChatRuntime.Job, data: JSONArray) {
        if (eligible(j) && data.length() > 0)
            values.put(key(j), Hit(SystemClock.elapsedRealtime() + 180000, data.toString()))
    }
}
