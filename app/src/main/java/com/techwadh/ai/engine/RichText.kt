package com.techwadh.ai

import android.text.SpannableString
import android.text.Spanned
import android.text.style.ForegroundColorSpan
import org.json.JSONObject

object RichText {
    private val groups =
        mapOf(
            "kt kotlin java c cpp c++" to
                "val var fun class private public void int static import package new extends data object when interface protected override final string boolean long double struct include",
            "py python" to
                "def import from as print lambda yield in async await elif pass except class self",
            "js javascript ts typescript" to
                "function let const var async await export import from new class type interface",
            "go golang" to "func package import range var type struct defer go chan select",
            "rs rust" to "fn let pub mut struct impl match use mod enum crate trait",
            "sql" to
                "select insert into update where set from join as order by group delete table create limit values and or distinct",
            "sh bash zsh" to "echo then fi do done export local function esac case",
            "xml html css" to
                "html div span head body title section link style id color background display margin padding",
            "yaml yml json" to "true false null yes no",
        )
    private val lexical =
        Regex(
            """//[^\n]*|#[^\n]*|--[^\n]*|"[^"\n]*"|'[^'\n]*'|\b\d+(?:\.\d+)?\b|[a-zA-Z_][a-zA-Z_0-9]*"""
        )

    fun highlight(code: String, lang: String): CharSequence {
        if (code.length > 60000) return code
        val keys =
            (groups.entries.firstOrNull { lang.lowercase() in it.key.split(" ") }?.value.orEmpty() +
                    " if else return for while true false null const break try catch throw")
                .split(" ")
                .toSet()
        val result = SpannableString(code)
        for (m in lexical.findAll(code).take(6000)) {
            val token = m.value
            val color =
                when {
                    token.startsWith("//") || token.startsWith("#") || token.startsWith("--") ->
                        Saffron.muted
                    token.first() in listOf('"', '\'') -> 0xff27613e.toInt()
                    token.first().isDigit() -> 0xff6c4683.toInt()
                    token.lowercase() in keys -> Saffron.accent
                    else -> continue
                }
            result.setSpan(
                ForegroundColorSpan(color),
                m.range.first,
                m.range.last + 1,
                Spanned.SPAN_EXCLUSIVE_EXCLUSIVE,
            )
        }
        return result
    }

    data class Card(val type: String, val title: String, val items: List<String>, val answer: Int)

    fun parse(s: String): Card? =
        runCatching {
                require(s.length < 8000)
                val o = JSONObject(s)
                val type = o.getString("type")
                require(
                    type in
                        setOf(
                            "checklist",
                            "quiz",
                            "timeline",
                            "calculator",
                            "chart",
                            "comparison",
                            "flow",
                        )
                )
                require(
                    o.keys().asSequence().all { it in setOf("title", "type", "items", "answer") }
                )
                val items = o.getJSONArray("items")
                require(items.length() in 1..16)
                val choices =
                    (0 until items.length()).map {
                        (items.get(it) as String).also { v -> require(v.length in 1..300) }
                    }
                if (type == "calculator") require(choices.size == 2)
                if (type == "chart")
                    require(
                        choices.all { entry ->
                            val value = entry.substringAfterLast('|').trim().toDoubleOrNull()
                            entry.contains('|') &&
                                entry.substringBeforeLast('|').isNotBlank() &&
                                value != null &&
                                value.isFinite() &&
                                value in 0.0..1e15
                        }
                    )
                if (type != "quiz") require(!o.has("answer"))
                val answer = if (type == "quiz") o.get("answer") as Int else -1
                if (type == "quiz") require(answer in choices.indices && choices.size > 1)
                Card(
                    type,
                    (o.get("title") as String).also { require(it.length in 1..150) },
                    choices,
                    answer,
                )
            }
            .getOrNull()
}
