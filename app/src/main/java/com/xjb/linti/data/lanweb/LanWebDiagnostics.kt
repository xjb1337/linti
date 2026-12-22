package com.xjb.linti.data.lanweb

import java.time.LocalTime
import java.time.format.DateTimeFormatter
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.collectLatest
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.isActive

/** Process-local only. Do not include addresses, credentials, request bodies or exception messages. */
object LanWebDiagnostics {
    private val time = DateTimeFormatter.ofPattern("HH:mm:ss")
    private val recent = MutableStateFlow<List<String>>(emptyList())
    val entries: StateFlow<List<String>> = recent.asStateFlow()
    internal val screenOff = MutableStateFlow(false)

    internal fun record(message: String) {
        val line = "${LocalTime.now().format(time)}  $message"
        recent.update { listOf(line) + it.take(79) }
    }
}

// Only authenticated, already open SSE streams send these comments. They never reset idle time.
internal suspend fun sendEventHeartbeats(screenOff: StateFlow<Boolean>, ping: suspend () -> Unit) {
    screenOff.collectLatest { off ->
        if (off) ping()
        while (currentCoroutineContext().isActive) {
            delay(if (off) 5_000L else 20_000L)
            ping()
        }
    }
}
