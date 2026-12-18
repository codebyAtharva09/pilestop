package org.kohra

import org.kohra.geo.Geohash
import org.kohra.net.CognitoCredentials
import org.kohra.net.HttpPost
import org.json.JSONObject
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

class GeohashAndCognitoTest {
    @Test fun `known geohashes`() {
        assertEquals("u4pruydqqvj", Geohash.encode(57.64911, 10.40744, 11))     // the standard reference example
        assertEquals("ezs42", Geohash.encode(42.6, -5.6, 5))
        assertEquals("tsyzb", Geohash.encode(28.1012, 77.0034, 5))                // near Nuh
    }

    @Test fun `default precision is 5 characters`() {
        assertEquals(5, Geohash.encode(28.1, 77.0).length)
    }

    @Test fun `points about 1 km apart usually share a cell`() {
        assertEquals(Geohash.encode(28.1000, 77.0000), Geohash.encode(28.1005, 77.0005))
    }

    private class FakeHttp : HttpPost {
        val calls = mutableListOf<Triple<String, Map<String, String>, String>>()
        override fun post(url: String, headers: Map<String, String>, body: String): String {
            calls += Triple(url, headers, body)
            return when (headers["X-Amz-Target"]) {
                "AWSCognitoIdentityService.GetId" -> """{"IdentityId":"ap-south-1:abc-123"}"""
                else -> """{"IdentityId":"ap-south-1:abc-123","Credentials":{"AccessKeyId":"ASIAEXAMPLE","SecretKey":"s3cret","SessionToken":"tok","Expiration":1.766034E9}}"""
            }
        }
    }

    @Test fun `first run gets an identity and credentials with two calls`() {
        val http = FakeHttp()
        val c = CognitoCredentials("ap-south-1", "ap-south-1:pool", http).fetch()
        assertEquals("ap-south-1:abc-123", c.identityId)
        assertEquals("ASIAEXAMPLE", c.accessKeyId)
        assertEquals(1_766_034_000L, c.expirationEpochS)
        assertEquals(2, http.calls.size)
        assertEquals("https://cognito-identity.ap-south-1.amazonaws.com/", http.calls[0].first)
        assertEquals("application/x-amz-json-1.1", http.calls[0].second["Content-Type"])
        assertEquals("ap-south-1:pool", JSONObject(http.calls[0].third).getString("IdentityPoolId"))
    }

    @Test fun `a saved identity id is reused so the device id stays the same`() {
        val http = FakeHttp()
        val c = CognitoCredentials("ap-south-1", "ap-south-1:pool", http).fetch("ap-south-1:saved")
        assertEquals("ap-south-1:saved", c.identityId)
        assertEquals(1, http.calls.size)
        assertTrue(http.calls[0].second["X-Amz-Target"]!!.endsWith("GetCredentialsForIdentity"))
    }
}
