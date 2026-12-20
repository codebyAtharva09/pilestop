package org.kohra

import android.content.Context
import org.kohra.nav.Place
import org.kohra.nav.Places
import org.kohra.ui.Appearance

/**
 * The only things kept on the phone: set-up done, vehicle type, the appearance (light, dark or system), the anonymous Cognito identity id, and the
 * driver's own recent searches and saved places (never sent anywhere; "Clear" in search removes the recents).
 */
class Prefs(ctx: Context) {
    private val sp = ctx.getSharedPreferences("kohra", Context.MODE_PRIVATE)

    var setupDone: Boolean
        get() = sp.getBoolean("setupDone", false)
        set(v) = sp.edit().putBoolean("setupDone", v).apply()

    var vehicleType: String
        get() = sp.getString("vehicleType", "CAR") ?: "CAR"
        set(v) = sp.edit().putString("vehicleType", v).apply()

    var recent: List<Place>
        get() = Places.fromJson(sp.getString("recent", null))
        set(v) = sp.edit().putString("recent", Places.toJson(v)).apply()

    var saved: List<Place>
        get() = Places.fromJson(sp.getString("saved", null))
        set(v) = sp.edit().putString("saved", Places.toJson(v)).apply()

    /** Debug builds only: use only fixes from Android's test providers, never a real one (see LocationGuard). */
    var simulatedOnly: Boolean
        get() = sp.getBoolean("simulatedOnly", false)
        set(v) = sp.edit().putBoolean("simulatedOnly", v).apply()

    /** Debug builds only: keep every message about this device (position, stops, SOS, acknowledgements) on the phone, never sent to AWS. */
    /** Debug builds only: a labelled TEST fog zone starting this many metres ahead of where Fog Drive was started (0 = off, the real forecast). */
    var testFogAheadM: Int
        get() = sp.getInt("testFogAheadM", 0)
        set(v) = sp.edit().putInt("testFogAheadM", v).apply()
    var telemetryOff: Boolean
        get() = sp.getBoolean("telemetryOff", false)
        set(v) = sp.edit().putBoolean("telemetryOff", v).apply()

    /** Light, Dark or System default (org.kohra.ui.Appearance); Dark until the driver chooses. Kept across restarts. */
    var appearance: Appearance
        get() = Appearance.fromKey(sp.getString("appearance", null))
        set(v) = sp.edit().putString("appearance", v.key).apply()

    /** The language of the spoken warnings: "en" (default) or "hi". */
    var voiceLang: String
        get() = sp.getString("voiceLang", "en").let { if (it == "hi") "hi" else "en" }
        set(v) = sp.edit().putString("voiceLang", if (v == "hi") "hi" else "en").apply()

    var identityId: String?
        get() = sp.getString("identityId", null)
        set(v) = sp.edit().putString("identityId", v).apply()
}
