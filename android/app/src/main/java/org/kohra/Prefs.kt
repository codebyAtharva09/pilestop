package org.kohra

import android.content.Context
import org.kohra.nav.Place
import org.kohra.nav.Places

/**
 * The only things kept on the phone: set-up done, vehicle type, the anonymous Cognito identity id, and the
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

    var identityId: String?
        get() = sp.getString("identityId", null)
        set(v) = sp.edit().putString("identityId", v).apply()
}
