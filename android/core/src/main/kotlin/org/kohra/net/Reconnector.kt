package org.kohra.net

/**
 * At most one connection attempt at a time. The first version started a new attempt on every dropped
 * connection; with the same client id each new connection knocked the previous one off, which dropped it
 * again: over a thousand failed attempts a minute and Cognito refusing sign-ins ("Rate exceeded").
 *
 * [request] may be called from any thread and as often as you like. [connectOnce] replaces the old
 * connection with a new one and throws if it cannot; failures back off 1, 2, 4 ... 30 seconds.
 */
class Reconnector(
    private val start: (Runnable) -> Unit,
    private val pause: (Long) -> Unit,
    private val connectOnce: () -> Unit,
    private val onFailure: (Exception) -> Unit = {},
) {
    private val lock = Any()
    private var running = false
    private var needed = false
    private var stopped = false

    fun request() {
        synchronized(lock) {
            if (stopped) return
            needed = true
            if (running) return
            running = true
        }
        start(Runnable { loop() })
    }

    fun stop() = synchronized(lock) { stopped = true }

    private fun loop() {
        var backoffMs = 1_000L
        while (true) {
            synchronized(lock) {
                if (stopped || !needed) {
                    running = false
                    return
                }
                needed = false
            }
            try {
                connectOnce()
                backoffMs = 1_000L
            } catch (e: Exception) {
                onFailure(e)
                synchronized(lock) { needed = true }
                pause(backoffMs)
                backoffMs = (backoffMs * 2).coerceAtMost(30_000L)
            }
        }
    }
}

/** Reuses credentials until [marginS] seconds before they expire, so reconnecting never hammers Cognito. */
class CredentialCache(
    private val fetch: () -> AwsCredentials,
    private val nowS: () -> Long,
    private val marginS: Long = 300,
) {
    private var cached: AwsCredentials? = null

    @Synchronized
    fun get(): AwsCredentials {
        cached?.let { if (it.expirationEpochS - nowS() > marginS) return it }
        return fetch().also { cached = it }
    }
}
