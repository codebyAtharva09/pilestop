package org.kohra.geo

/** Geohash encoding. Precision 5 is a cell of about 4.9 km x 4.9 km: the key of the Positions table. */
object Geohash {
    private const val B32 = "0123456789bcdefghjkmnpqrstuvwxyz"

    fun encode(lat: Double, lon: Double, precision: Int = 5): String {
        var latLo = -90.0; var latHi = 90.0; var lonLo = -180.0; var lonHi = 180.0
        val out = StringBuilder()
        var bits = 0; var ch = 0; var even = true
        while (out.length < precision) {
            if (even) {
                val mid = (lonLo + lonHi) / 2
                if (lon >= mid) { ch = (ch shl 1) or 1; lonLo = mid } else { ch = ch shl 1; lonHi = mid }
            } else {
                val mid = (latLo + latHi) / 2
                if (lat >= mid) { ch = (ch shl 1) or 1; latLo = mid } else { ch = ch shl 1; latHi = mid }
            }
            even = !even
            if (++bits == 5) { out.append(B32[ch]); bits = 0; ch = 0 }
        }
        return out.toString()
    }
}
