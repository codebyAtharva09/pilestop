package org.kohra.net

import java.net.HttpURLConnection
import java.net.URL

/** Plain HTTPS POST for the two Cognito calls. Must run off the main thread. */
class HttpsPost : HttpPost {
    override fun post(url: String, headers: Map<String, String>, body: String): String {
        val c = URL(url).openConnection() as HttpURLConnection
        try {
            c.requestMethod = "POST"
            c.connectTimeout = 8_000
            c.readTimeout = 8_000
            c.doOutput = true
            headers.forEach { (k, v) -> c.setRequestProperty(k, v) }
            c.outputStream.use { it.write(body.toByteArray(Charsets.UTF_8)) }
            val stream = if (c.responseCode in 200..299) c.inputStream else c.errorStream
            val text = stream.bufferedReader().readText()
            check(c.responseCode in 200..299) { "HTTP ${c.responseCode}: $text" }
            return text
        } finally {
            c.disconnect()
        }
    }
}
