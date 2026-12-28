package com.watchtv.data

private val episodeUpdate = Regex("^(?:第\\s*)?(\\d+)\\s*集$", RegexOption.IGNORE_CASE)
private val episodeEnglish = Regex("^(?:EP|EPISODE)\\s*0*(\\d+)$", RegexOption.IGNORE_CASE)
private val availableCount = Regex("^(?:(?:更新至|更新到|更新|全|共)\\s*)?(?:第\\s*)?(\\d{1,4})\\s*(?:集|期)(?:\\s*(?:全|完|完结|已完结|[（(]\\s*(?:完|完结|已完结)\\s*[）)]))?$", RegexOption.IGNORE_CASE)

internal fun episodeCountFromRemark(raw: String): Int? = availableCount.matchEntire(raw.trim())?.groupValues?.get(1)
    ?.toIntOrNull()?.takeIf { it > 0 } ?: episodeEnglish.matchEntire(raw.trim())?.groupValues?.get(1)?.toIntOrNull()?.takeIf { it in 1..9999 }

private val completedRemark = Regex("已完结|完结|已完|全集|全\\s*\\d+\\s*[集期]|\\d+\\s*[集期]\\s*全|大结局|收官|已更新完毕")
private val ongoingRemark = Regex("连载|更新至|更新到|更新中")

internal fun completionFromRemark(raw: String): Boolean? = when {
    raw.isEmpty() -> null
    "未完" in raw -> false
    completedRemark.containsMatchIn(raw) -> true
    ongoingRemark.containsMatchIn(raw) -> false
    else -> null
}

fun episodeUpdateLabel(raw: String): String {
    val text = raw.trim()
    if (text.isEmpty() || text.contains("更新") || text.contains("全") || text.contains("完结")) return text
    val match = episodeUpdate.matchEntire(text) ?: episodeEnglish.matchEntire(text) ?: return text
    val count = match.groupValues[1].toIntOrNull()?.takeIf { it > 0 } ?: return text
    return "更新至${count}集"
}
