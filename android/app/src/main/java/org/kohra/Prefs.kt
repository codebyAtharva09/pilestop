package org.kohra

import android.content.Context

/** The only things kept on the phone: set-up done, vehicle type, and the anonymous Cognito identity id. */
class Prefs(ctx: Context) {
    private val sp = ctx.getSharedPreferences("kohra", Context.MODE_PRIVATE)

    var setupDone: Boolean
        get() = sp.getBoolean("setupDone", false)
        set(v) = sp.edit().putBoolean("setupDone", v).apply()

    var vehicleType: String
        get() = sp.getString("vehicleType", "CAR") ?: "CAR"
        set(v) = sp.edit().putString("vehicleType", v).apply()

    /** The spoken warning's language: "en" (default) or "hi". */
    var voice: String
        get() = sp.getString("voice", "en") ?: "en"
        set(v) = sp.edit().putString("voice", if (v == "hi") "hi" else "en").apply()

    var identityId: String?
        get() = sp.getString("identityId", null)
        set(v) = sp.edit().putString("identityId", v).apply()
}
