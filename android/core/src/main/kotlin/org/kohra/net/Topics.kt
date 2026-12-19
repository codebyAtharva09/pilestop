package org.kohra.net

/** MQTT topics (TRD 4.1). deviceId is the Cognito identity id and also the MQTT client id. */
object Topics {
    // Phone to cloud. The $aws/rules/... form is IoT Basic Ingest: no messaging charge for rule-bound traffic.
    fun position(deviceId: String) = "\$aws/rules/kohra_pos/v1/$deviceId"
    fun stop(deviceId: String) = "\$aws/rules/kohra_stop/v1/$deviceId"
    fun ack(deviceId: String) = "\$aws/rules/kohra_ack/v1/$deviceId"

    // Cloud to phone.
    fun alert(deviceId: String) = "kohra/alert/$deviceId"
    fun control(deviceId: String) = "kohra/control/$deviceId"
    fun fog(corridorId: String) = "kohra/fog/$corridorId"
}

/** What the phone needs from an MQTT connection. The Android side wraps the AWS IoT Device SDK. */
interface Publisher {
    fun publish(topic: String, json: String, qos: Int)

    /**
     * Like [publish], but says how far the message got (FE-04). Blocks up to [timeoutMs]: call it off the main thread.
     * The default cannot know more than that the message was handed on.
     */
    fun publishAwait(topic: String, json: String, qos: Int, timeoutMs: Long = 5_000L): Delivery { publish(topic, json, qos); return Delivery.HANDED_OFF }
}

/** How far a message got. BROKER_ACKED is the strongest thing a phone can know: the cloud broker acknowledged it (not that any rule or Lambda accepted it). */
enum class Delivery { WITHHELD, NO_LINK, FAILED, HANDED_OFF, BROKER_ACKED;
    val delivered: Boolean get() = this == HANDED_OFF || this == BROKER_ACKED
}

/**
 * Everything about this device that leaves the phone goes through here. With [withhold] true (a debug build's
 * "do not send telemetry" switch, for testing) nothing is published and each message is only counted; otherwise it
 * goes to [target] once there is one (until then messages are dropped, never queued).
 */
class TelemetryGate(private val withhold: () -> Boolean, private val target: () -> Publisher?) : Publisher {
    @Volatile var sent: Int = 0
        private set
    @Volatile var withheld: Int = 0
        private set

    override fun publish(topic: String, json: String, qos: Int) {
        if (withhold()) { withheld++; return }
        val t = target() ?: return
        sent++
        t.publish(topic, json, qos)
    }

    override fun publishAwait(topic: String, json: String, qos: Int, timeoutMs: Long): Delivery {
        if (withhold()) { withheld++; return Delivery.WITHHELD }
        val t = target() ?: return Delivery.NO_LINK
        sent++
        return t.publishAwait(topic, json, qos, timeoutMs)
    }
}
