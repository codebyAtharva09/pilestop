package org.kohra.net

import android.content.Context
import org.json.JSONObject

/**
 * Written by `cdk deploy` into assets/config.json (the stack outputs). No secrets are in the app:
 * credentials come from the Cognito identity pool at run time.
 */
data class AppConfig(val region: String, val iotEndpoint: String, val identityPoolId: String) {
    companion object {
        fun load(ctx: Context): AppConfig? = runCatching {
            val j = JSONObject(ctx.assets.open("config.json").bufferedReader().readText())
            AppConfig(j.getString("region"), j.getString("iotEndpoint"), j.getString("identityPoolId"))
        }.getOrNull()
    }
}
