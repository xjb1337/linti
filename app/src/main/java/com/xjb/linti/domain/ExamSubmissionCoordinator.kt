package com.xjb.linti.domain

import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

internal class ExamSubmissionCoordinator(private val scope: CoroutineScope) {
    private class Attempt(val token: Long) {
        var committed = false
        lateinit var job: Job
    }

    private val lock = Any()
    private val attempts = LinkedHashMap<Long, Attempt>()

    fun submit(token: Long, operation: suspend (markCommitted: () -> Unit) -> Unit): Job =
        synchronized(lock) {
            attempts[token]?.let { return@synchronized it.job }
            val attempt = Attempt(token)
            attempt.job = scope.launch(start = CoroutineStart.LAZY) {
                try {
                    operation { synchronized(lock) { attempt.committed = true } }
                } finally {
                    clearIfUncommitted(attempt)
                }
            }
            attempts[token] = attempt
            trimCommittedLocked()
            attempt.job.invokeOnCompletion { clearIfUncommitted(attempt) }
            attempt.job.start()
            attempt.job
        }

    suspend fun grade(
        questions: List<QuizQuestion>,
        answers: Map<Long, String>,
        config: ExamConfig,
    ): GradingResult = withContext(Dispatchers.Default) {
        Grader.grade(questions, answers, config)
    }

    private fun clearIfUncommitted(attempt: Attempt) {
        synchronized(lock) {
            if (!attempt.committed && attempts[attempt.token] === attempt) {
                attempts.remove(attempt.token)
            }
        }
    }

    private fun trimCommittedLocked() {
        if (attempts.size <= MAX_TRACKED_ATTEMPTS) return
        val iterator = attempts.entries.iterator()
        while (attempts.size > MAX_TRACKED_ATTEMPTS && iterator.hasNext()) {
            val entry = iterator.next()
            if (entry.value.committed) iterator.remove()
        }
    }

    private companion object {
        const val MAX_TRACKED_ATTEMPTS = 64
    }
}

internal class ExamNavigationEvent {
    private val pendingToken = MutableStateFlow<Long?>(null)
    val pending: StateFlow<Long?> = pendingToken.asStateFlow()

    fun publish(token: Long) {
        pendingToken.value = token
    }

    fun clear() {
        pendingToken.value = null
    }

    fun consume(token: Long, currentSessionToken: Long): Boolean =
        token == currentSessionToken && pendingToken.compareAndSet(token, null)
}
