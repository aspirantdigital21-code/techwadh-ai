package com.techwadh.ai

import java.net.URI
import java.util.Locale
import org.json.*

object Intelligence {
    private val words = Regex("[\\p{L}\\p{N}]{3,}")

    fun terms(s: String) = words.findAll(s.lowercase()).map { it.value }.distinct().take(64).toSet()

    fun score(query: Set<String>, text: String): Int = terms(text).count { it in query }

    fun complex(q: String) =
        q.length > 480 ||
            Regex(
                    "(?i)\\b(compare|analy[sz]e|research|evaluate|debug|derive|prove|architecture|tradeoffs?)\\b|तुलना|विश्लेषण"
                )
                .containsMatchIn(q)

    fun search(q: String): Boolean {
        val text = q.trim().lowercase()
        if (
            Regex("^(translate|rewrite|summari[sz]e this|write (a |an )?(story|poem|song)|अनुवाद)")
                .containsMatchIn(text)
        )
            return false
        return SearchRules.fresh(q) ||
            Regex(
                    "(?i)\\b(search|look up|find online|weather|stock price|exchange rate|near me|price|release date|live score|who is currently|this year|right now|sources for|verify online|actualidad|últimas noticias)\\b|सर्च|खोज|मौसम|कीमत|最新|新闻"
                )
                .containsMatchIn(q)
    }

    fun query(q: String, history: JSONArray): String {
        val prior =
            (history.length() - 1 downTo 0)
                .map { history.getJSONObject(it) }
                .firstOrNull { it.optString("role") == "user" }
                ?.optString("content")
                .orEmpty()
        val follow = Regex("(?i)^(and |what about |how about |और )").containsMatchIn(q)
        return ((if (follow) prior.take(150) + " " else "") +
                q.replace(Regex("(?i)^search (the web )?(for )?"), ""))
            .trim()
            .take(380)
    }

    fun plan(query: String, budget: Int): List<String> {
        val parts =
            query
                .split(Regex("(?i)\\s+(?:vs\\.?|versus|and|और)\\s+|[?;]"))
                .map { it.trim() }
                .filter { it.length > 5 }
        return (listOf(query) +
                parts +
                listOf(
                    "$query official data",
                    "$query independent analysis limitations",
                    "$query conflicting evidence",
                ))
            .distinct()
            .take(budget.coerceIn(1, 5))
    }

    // Conservative local estimate; token boundaries vary across provider tokenizers.
    fun estimate(s: String) = (s.toByteArray().size + 1) / 2 + 6

    fun context(history: JSONArray, query: String, capacity: Int): JSONArray {
        val result = JSONArray()
        val keys = terms(query)
        var remaining = capacity
        val selected = sortedMapOf<Int, JSONObject>()
        val scores =
            (0 until history.length())
                .map { i ->
                    val m = history.getJSONObject(i)
                    val content = m.optString("content")
                    val value =
                        if (i >= history.length() - 6) 10000 + i
                        else
                            score(keys, content.take(1800)) * 100 +
                                if (m.optBoolean("important")) 1000 else 0
                    i to value
                }
                .sortedWith(
                    compareByDescending<Pair<Int, Int>> { it.second }.thenByDescending { it.first }
                )
        for ((i, _) in scores) {
            if (remaining < 48) break
            val m = history.getJSONObject(i)
            val role = m.optString("role")
            if (role != "user" && role != "assistant") continue
            var content = m.optString("content")
            if (
                estimate(content) > remaining || i < history.length() - 10 && content.length > 1200
            ) {
                val excerpt =
                    content
                        .lineSequence()
                        .filter { it.isNotBlank() }
                        .take(100)
                        .maxByOrNull { score(keys, it) } ?: continue
                content = "[Earlier excerpt] " + excerpt.take(minOf(520, remaining))
            }
            val cost = estimate(content)
            if (cost <= remaining) {
                remaining -= cost
                selected[i] = JSONObject().put("role", role).put("content", content)
            }
        }
        selected.values.forEach { result.put(it) }
        return result
    }
}

object Evidence {
    fun canonical(value: String): String? =
        runCatching {
                val uri = URI(value).normalize()
                val host = uri.host?.lowercase(Locale.ROOT) ?: return null
                if (
                    uri.scheme !in listOf("http", "https") ||
                        uri.userInfo != null ||
                        host == "localhost" ||
                        !host.contains('.')
                )
                    return null
                val query =
                    uri.rawQuery
                        ?.split('&')
                        ?.filterNot { it.startsWith("utm_") || it.startsWith("fbclid=") }
                        ?.joinToString("&")
                        .orEmpty()
                uri.scheme +
                    "://" +
                    host +
                    (if (uri.port != -1) ":" + uri.port else "") +
                    uri.rawPath.orEmpty().trimEnd('/') +
                    (if (query.isEmpty()) "" else "?" + query)
            }
            .getOrNull()

    fun rank(raw: List<JSONObject>, q: String): JSONArray {
        val keys = Intelligence.terms(q)
        val seen = mutableSetOf<String>()
        val out = JSONArray()
        fun score(s: JSONObject): Double {
            val url = canonical(s.optString("url")) ?: return -1000.0
            val host = URI(url).host
            val primary =
                if (
                    host.endsWith(".gov") ||
                        host.endsWith(".gov.in") ||
                        host.endsWith(".edu") ||
                        host.startsWith("docs.")
                )
                    0.15
                else 0.0
            val days =
                runCatching {
                        java.time.temporal.ChronoUnit.DAYS.between(
                            java.time.ZonedDateTime.parse(
                                    s.optString("published_date"),
                                    java.time.format.DateTimeFormatter.RFC_1123_DATE_TIME,
                                )
                                .toLocalDate(),
                            java.time.LocalDate.now(),
                        )
                    }
                    .getOrNull()
            val fresh = if (SearchRules.fresh(q) && days != null && days in 0..7) 0.25 else 0.0
            return s.optDouble("score", 0.0) +
                Intelligence.score(keys, s.optString("title")) * .15 +
                primary +
                fresh
        }
        for (s in raw.sortedByDescending(::score)) {
            val url = canonical(s.optString("url")) ?: continue
            if (!seen.add(url)) continue
            out.put(
                JSONObject()
                    .put("url", s.getString("url"))
                    .put("title", s.optString("title", URI(url).host).take(260))
                    .put("date", s.opt("published_date") as? String ?: "")
                    .put(
                        "excerpt",
                        ((s.opt("raw_content") as? String)?.takeIf { it.isNotBlank() }
                                ?: s.optString("content"))
                            .take(1800),
                    )
            )
            if (out.length() >= 10) break
        }
        return out
    }

    fun warning(text: String, count: Int): String {
        val ids =
            Regex("\\[([0-9]+)\\](?!\\()")
                .findAll(text.replace(Regex("(?s)```.*?```"), ""))
                .map { it.groupValues[1].toIntOrNull() ?: 0 }
                .toList()
        return when {
            ids.any { it !in 1..count } -> "Some references do not match retrieved sources."
            count > 0 && ids.isEmpty() -> "No inline source references provided."
            else -> ""
        }
    }
}
