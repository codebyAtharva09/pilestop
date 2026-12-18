package org.kohra

import org.kohra.net.AwsCredentials
import org.kohra.net.CredentialCache
import org.kohra.net.Reconnector
import kotlin.test.Test
import kotlin.test.assertEquals

class ReconnectorTest {
    private val queued = mutableListOf<Runnable>()
    private val pauses = mutableListOf<Long>()
    private var attempts = 0

    private fun reconnector(connect: (Reconnector) -> Unit): Reconnector {
        lateinit var r: Reconnector
        r = Reconnector({ queued += it }, { pauses += it }, { attempts++; connect(r) })
        return r
    }

    private fun runQueued() {
        while (queued.isNotEmpty()) queued.removeAt(0).run()
    }

    @Test fun `many drop signals start only one loop and one attempt`() {
        val r = reconnector {}
        repeat(50) { r.request() }
        assertEquals(1, queued.size)
        runQueued()
        assertEquals(1, attempts)
    }

    @Test fun `failures back off 1, 2, 4, 8, 16, 30, 30 seconds and then stop trying once connected`() {
        val r = reconnector { if (attempts <= 7) throw IllegalStateException("down") }
        r.request()
        runQueued()
        assertEquals(listOf(1000L, 2000L, 4000L, 8000L, 16000L, 30000L, 30000L), pauses)
        assertEquals(8, attempts)
    }

    @Test fun `a drop during an attempt causes exactly one more attempt, not a second loop`() {
        val r = reconnector { if (attempts == 1) repeat(10) { _ -> it.request() } }
        r.request()
        runQueued()
        assertEquals(2, attempts)
        assertEquals(0, queued.size)
    }

    @Test fun `after stop nothing more is attempted`() {
        val r = reconnector { it.stop(); throw IllegalStateException("down") }
        r.request()
        runQueued()
        r.request()
        runQueued()
        assertEquals(1, attempts)
    }

    @Test fun `credentials are reused until five minutes before they expire`() {
        var now = 1_000L
        var fetched = 0
        val cache = CredentialCache({ fetched++; AwsCredentials("id", "a", "s", "t", now + 3600) }, { now })
        repeat(100) { cache.get() }
        assertEquals(1, fetched)
        now += 3600 - 301
        cache.get()
        assertEquals(1, fetched)
        now += 2
        cache.get()
        assertEquals(2, fetched)
    }
}
