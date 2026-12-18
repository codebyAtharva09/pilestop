package org.kohra.net

import org.json.JSONObject

/** Temporary AWS credentials for the MQTT-over-WebSocket connection (SigV4). */
data class AwsCredentials(
    val identityId: String,
    val accessKeyId: String,
    val secretKey: String,
    val sessionToken: String,
    val expirationEpochS: Long,
)

/** HTTP POST abstraction so the request shapes can be tested without a network. */
fun interface HttpPost {
    fun post(url: String, headers: Map<String, String>, body: String): String
}

/**
 * Gets an identity and credentials from the Cognito identity pool with plain HTTPS calls
 * (GetId, GetCredentialsForIdentity). The AWS SDK for Android is not used: its support ended on
 * 1 August 2026. The pool allows unauthenticated identities (demo grade); the IAM role limits the
 * identity to its own client id and topics. The MQTT client id MUST equal [AwsCredentials.identityId].
 */
class CognitoCredentials(
    private val region: String,
    private val identityPoolId: String,
    private val http: HttpPost,
) {
    private val endpoint = "https://cognito-identity.$region.amazonaws.com/"

    private fun call(target: String, body: JSONObject): JSONObject = JSONObject(
        http.post(
            endpoint,
            mapOf("Content-Type" to "application/x-amz-json-1.1", "X-Amz-Target" to "AWSCognitoIdentityService.$target"),
            body.toString(),
        ),
    )

    /** Pass the identity id saved from the last run to keep the same anonymous device id. */
    fun fetch(savedIdentityId: String? = null): AwsCredentials {
        val id = savedIdentityId
            ?: call("GetId", JSONObject().put("IdentityPoolId", identityPoolId)).getString("IdentityId")
        val c = call("GetCredentialsForIdentity", JSONObject().put("IdentityId", id)).getJSONObject("Credentials")
        return AwsCredentials(
            identityId = id,
            accessKeyId = c.getString("AccessKeyId"),
            secretKey = c.getString("SecretKey"),
            sessionToken = c.getString("SessionToken"),
            expirationEpochS = c.getDouble("Expiration").toLong(),
        )
    }
}
