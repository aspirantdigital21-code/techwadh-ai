package com.techwadh.ai

import java.time.*

fun historyGroup(pinned: Boolean, updated: Long, today: LocalDate = LocalDate.now()): String {
    if (pinned) return "Pinned"
    if (updated == 0L) return "Undated"
    val date = Instant.ofEpochMilli(updated).atZone(ZoneId.systemDefault()).toLocalDate()
    return when (today.toEpochDay() - date.toEpochDay()) {
        0L -> "Today"
        1L -> "Yesterday"
        in 2L..8L -> "Previous 7 Days"
        else -> "Older"
    }
}

const val ULTRA = "nvidia/nemotron-3-ultra-550b-a55b"
