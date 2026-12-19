package com.watchtv.data

fun sortedPlaybackLines(lines: List<PlayLine>, probes: Map<String, ProbedLine>): List<PlayLine> = lines.sortedWith(
    compareBy<PlayLine> { line -> when { probes[line.id]?.elapsedMs != null -> 0; probes[line.id] == null -> 1; else -> 2 } }
        .thenBy { probes[it.id]?.elapsedMs ?: Long.MAX_VALUE }
)

fun probeDisplay(probe: ProbedLine?, probing: Boolean): String = when {
    probe?.elapsedMs != null -> "${probe.elapsedMs}ms"
    probe != null -> probe.error.orEmpty().ifBlank { "不可用" }
    probing -> "测速中"
    else -> ""
}
