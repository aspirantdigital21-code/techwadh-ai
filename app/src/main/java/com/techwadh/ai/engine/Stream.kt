package com.techwadh.ai

import java.io.BufferedReader
import org.json.JSONObject

/** Accept SSE frames and providers that omit the blank delimiter between JSON objects. */
object Stream {
    fun read(reader: BufferedReader, check: () -> Unit, emit: (JSONObject) -> Unit): Boolean {
        val ids = mutableSetOf<String>()
        var id = ""
        val data = StringBuilder()
        fun flush(): Boolean {
            if (data.isEmpty()) return false
            val raw = data.toString().trim()
            data.setLength(0)
            val duplicate = id.isNotBlank() && !ids.add(id)
            id = ""
            if (duplicate) return false
            if (raw == "[DONE]") return true
            if (raw.isNotEmpty()) emit(JSONObject(raw))
            return false
        }
        while (true) {
            check()
            val line = reader.readLine()?.removePrefix("\uFEFF") ?: return flush()
            when {
                line.isEmpty() -> {
                    if (flush()) return true
                    id = ""
                }
                line.startsWith("id:") -> id = line.drop(3).trim()
                line.startsWith("data:") -> {
                    val part = line.drop(5).removePrefix(" ")
                    if (
                        data.isNotEmpty() &&
                            (part.startsWith("{") || part == "[DONE]") &&
                            data.last() == '}' &&
                            runCatching { JSONObject(data.toString()) }.isSuccess
                    ) {
                        if (flush()) return true
                    }
                    if (data.isNotEmpty()) data.append('\n')
                    data.append(part)
                    require(data.length < 2_000_000)
                }
            }
        }
    }
}
