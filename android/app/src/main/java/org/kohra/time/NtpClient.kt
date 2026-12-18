package org.kohra.time

import java.net.DatagramPacket
import java.net.DatagramSocket
import java.net.InetAddress

/**
 * A minimal SNTP client: 4 samples against time.google.com, keeping the lowest round-trip one
 * (ClockSync.offsetFrom). Returns null if every attempt fails, and then the trial is excluded
 * from the latency report instead of reporting a wrong number. Must run off the main thread.
 */
object NtpClient {
    private const val NTP_EPOCH_OFFSET_S = 2_208_988_800L

    fun measureOffsetMs(host: String = "time.google.com", samples: Int = 4): Long? {
        val results = (1..samples).mapNotNull { runCatching { one(host) }.getOrNull() }
        return ClockSync.offsetFrom(results)
    }

    private fun one(host: String): ClockSync.Sample {
        DatagramSocket().use { socket ->
            socket.soTimeout = 1_500
            val buf = ByteArray(48).also { it[0] = 0x1B }                 // LI 0, version 3, mode 3 (client)
            val addr = InetAddress.getByName(host)
            val t1 = System.currentTimeMillis()
            socket.send(DatagramPacket(buf, buf.size, addr, 123))
            val reply = DatagramPacket(ByteArray(48), 48)
            socket.receive(reply)
            val t4 = System.currentTimeMillis()
            val b = reply.data
            return ClockSync.Sample(t1, readMs(b, 32), readMs(b, 40), t4)  // receive and transmit timestamps
        }
    }

    private fun readMs(b: ByteArray, off: Int): Long {
        var sec = 0L; var frac = 0L
        for (i in 0..3) sec = (sec shl 8) or (b[off + i].toLong() and 0xFF)
        for (i in 4..7) frac = (frac shl 8) or (b[off + i].toLong() and 0xFF)
        return (sec - NTP_EPOCH_OFFSET_S) * 1000 + frac * 1000 / 0x100000000L
    }
}
