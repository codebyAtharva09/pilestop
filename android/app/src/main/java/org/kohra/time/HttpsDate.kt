package org.kohra.time

import org.kohra.reliability.ClockHealth
import java.net.HttpURLConnection
import java.net.URL

/**
 * Fallback when NTP (UDP 123) is blocked: the HTTPS Date header of a small neutral response. Accurate to about a second, which is
 * enough to tell a wrong phone clock from a right one. Sends no data about the user beyond the network address. Off the main thread only.
 */
object HttpsDate {
    private const val URL_TEXT = "https://www.google.com/generate_204"

    fun offsetMs(): Long? = runCatching {
        val c = URL(URL_TEXT).openConnection() as HttpURLConnection
        c.requestMethod = "HEAD"; c.connectTimeout = 4_000; c.readTimeout = 4_000
        c.setRequestProperty("User-Agent", "KohraAlert/0.1 (hackathon prototype)")
        val sent = System.currentTimeMillis()
        c.connect()
        val received = System.currentTimeMillis()
        val date = c.getHeaderField("Date")
        c.disconnect()
        ClockHealth.offsetFromHttpDate(date, sent, received)
    }.getOrNull()
}
