package org.kohra.net

import android.util.Log
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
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
 * The client id equals the Cognito identity id (the IAM role enforces it). One [Reconnector] handles
 * every drop with backoff from 1 s to 30 s and re-subscribes to the phone's own alert and control topics.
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
    @Volatile private var generation = 0             // callbacks of a replaced connection are ignored

    private val reconnector = Reconnector(
        start = { loop -> scope.launch(Dispatchers.IO) { loop.run() } },
        pause = { Thread.sleep(it) },
        connectOnce = { drop(); open() },
        onFailure = { Log.w(TAG, "connect failed: ${it.message}") },
    )

    fun connect() {
        closing = false
        reconnector.request()
    }

    /** Close the current connection completely, which also stops its own automatic reconnecting. */
    private fun drop() {
        val old = connection ?: return
        connection = null
        generation++
        runCatching { old.disconnect().get(3, TimeUnit.SECONDS) }
        runCatching { old.close() }
    }

    private fun open() {
        val c = credentials()
        val mine = ++generation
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
                override fun onConnectionInterrupted(errorCode: Int) {
                    if (mine != generation || closing) return
                    Log.w(TAG, "connection interrupted, code $errorCode")
                    _connected.value = false
                    reconnector.request()
                }
                override fun onConnectionResumed(sessionPresent: Boolean) {
                    if (mine != generation) return
                    _connected.value = true
                    lastConnectedMs = System.currentTimeMillis()
                }
            })
        val conn = builder.build()
        builder.close()
        try {
            conn.connect().get(10, TimeUnit.SECONDS)
            // Stop was pressed while this attempt was in flight: do not go on to hold a connection nobody wants (FE-22)
            if (closing) throw IllegalStateException("closed while connecting")
            for ((topic, cb) in subscriptions) {
                conn.subscribe(topic, QualityOfService.AT_LEAST_ONCE) { m: MqttMessage -> cb(String(m.payload, Charsets.UTF_8)) }
                    .get(10, TimeUnit.SECONDS)
            }
        } catch (e: Exception) {
            runCatching { conn.disconnect() }
            runCatching { conn.close() }
            throw e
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

    override fun publishAwait(topic: String, json: String, qos: Int, timeoutMs: Long): org.kohra.net.Delivery {
        val conn = connection ?: return org.kohra.net.Delivery.NO_LINK
        if (!_connected.value) return org.kohra.net.Delivery.NO_LINK
        val q = if (qos >= 1) QualityOfService.AT_LEAST_ONCE else QualityOfService.AT_MOST_ONCE
        return try {
            val f = conn.publish(MqttMessage(topic, json.toByteArray(Charsets.UTF_8), q, false))
            if (q == QualityOfService.AT_MOST_ONCE) org.kohra.net.Delivery.HANDED_OFF
            else { f.get(timeoutMs, TimeUnit.MILLISECONDS); org.kohra.net.Delivery.BROKER_ACKED }     // PUBACK from the broker: it received it
        } catch (e: Exception) {
            Log.w(TAG, "publish failed: ${e.javaClass.simpleName}")
            org.kohra.net.Delivery.FAILED
        }
    }

    fun disconnect() {
        closing = true
        reconnector.stop()
        _connected.value = false
        drop()
    }

    private companion object { const val TAG = "KohraMqtt" }
}
