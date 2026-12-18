package org.kohra.net

import android.util.Log
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.launch
import software.amazon.awssdk.crt.auth.credentials.StaticCredentialsProvider
import software.amazon.awssdk.crt.mqtt.MqttClientConnection
import software.amazon.awssdk.crt.mqtt.MqttClientConnectionEvents
import software.amazon.awssdk.crt.mqtt.MqttMessage
import software.amazon.awssdk.crt.mqtt.QualityOfService
import software.amazon.awssdk.iot.AwsIotMqttConnectionBuilder
import java.util.concurrent.TimeUnit

/**
 * MQTT over WebSocket with SigV4 and Cognito credentials, through the AWS IoT Device SDK for Java v2.
 * The client id equals the Cognito identity id (the IAM role enforces it). Reconnects with
 * exponential backoff from 1 s to 30 s and re-subscribes to its own alert and control topics.
 *
 * NOTE: written against the documented SDK API but not compiled in the environment that produced
 * it. Go/no-go test G2 (phone A publishes 10 messages, phone B receives 10 of 10) is the first
 * real check; if the WSS connection with Cognito fails after an hour, switch to the API Gateway
 * WebSocket fallback (TRD 3) and say so.
 */
class MqttClient(
    private val config: AppConfig,
    private val credentials: () -> AwsCredentials,
    private val subscriptions: List<Pair<String, (String) -> Unit>>,
    private val scope: CoroutineScope,
) : Publisher {
    private val _connected = MutableStateFlow(false)
    val isConnected: StateFlow<Boolean> = _connected
    @Volatile var lastConnectedMs: Long? = null
        private set

    @Volatile private var connection: MqttClientConnection? = null
    @Volatile private var closing = false

    fun connect() {
        closing = false
        scope.launch(Dispatchers.IO) {
            var backoffMs = 1_000L
            while (!closing && !_connected.value) {
                try {
                    open()
                    backoffMs = 1_000L
                } catch (e: Exception) {
                    Log.w(TAG, "connect failed: ${e.message}")
                    delay(backoffMs)
                    backoffMs = (backoffMs * 2).coerceAtMost(30_000L)
                }
            }
        }
    }

    private fun open() {
        val c = credentials()
        val provider = StaticCredentialsProvider.StaticCredentialsProviderBuilder()
            .withAccessKeyId(c.accessKeyId.toByteArray())
            .withSecretAccessKey(c.secretKey.toByteArray())
            .withSessionToken(c.sessionToken.toByteArray())
            .build()
        val builder = AwsIotMqttConnectionBuilder.newDefaultBuilder()
            .withEndpoint(config.iotEndpoint)
            .withClientId(c.identityId)                      // MUST equal the Cognito identity id
            .withWebsockets(true)
            .withWebsocketSigningRegion(config.region)
            .withWebsocketCredentialsProvider(provider)
            .withKeepAliveSecs(30)
            .withConnectionEventCallbacks(object : MqttClientConnectionEvents {
                override fun onConnectionInterrupted(errorCode: Int) { _connected.value = false; if (!closing) connect() }
                override fun onConnectionResumed(sessionPresent: Boolean) { _connected.value = true; lastConnectedMs = System.currentTimeMillis() }
            })
        val conn = builder.build()
        builder.close()
        conn.connect().get(10, TimeUnit.SECONDS)
        for ((topic, cb) in subscriptions) {
            conn.subscribe(topic, QualityOfService.AT_LEAST_ONCE) { m: MqttMessage -> cb(String(m.payload, Charsets.UTF_8)) }
                .get(10, TimeUnit.SECONDS)
        }
        connection = conn
        _connected.value = true
        lastConnectedMs = System.currentTimeMillis()
    }

    override fun publish(topic: String, json: String, qos: Int) {
        val conn = connection ?: return
        if (!_connected.value) return                         // positions are best effort; never queue stale ones
        val q = if (qos >= 1) QualityOfService.AT_LEAST_ONCE else QualityOfService.AT_MOST_ONCE
        conn.publish(MqttMessage(topic, json.toByteArray(Charsets.UTF_8), q, false))
    }

    fun disconnect() {
        closing = true
        _connected.value = false
        runCatching { connection?.disconnect()?.get(3, TimeUnit.SECONDS); connection?.close() }
        connection = null
    }

    private companion object { const val TAG = "KohraMqtt" }
}
