package com.edsuuu.spotify.api

import com.intellij.openapi.diagnostic.Logger

/** Espera de 5 s a 60 s depois de falhas seguidas. Só a primeira falha da série vira aviso no log. */
class RetryBackoff(private val log: Logger, private val clock: () -> Long = System::currentTimeMillis) {

    private var failures = 0
    private var retryAtMs = 0L
    private var lastError = ""

    @Synchronized
    fun currentError(): String? = lastError.takeIf { clock() < retryAtMs }

    @Synchronized
    fun recordFailure(error: String, exception: Exception? = null) {
        if (failures == 0) log.warn(error, exception) else log.debug(error, exception)
        retryAtMs = clock() + (FIRST_WAIT_MS shl failures.coerceAtMost(4)).coerceAtMost(LONGEST_WAIT_MS)
        lastError = error
        failures++
    }

    @Synchronized
    fun reset() {
        failures = 0
        retryAtMs = 0
    }

    companion object {
        private const val FIRST_WAIT_MS = 5_000L
        private const val LONGEST_WAIT_MS = 60_000L
    }
}
