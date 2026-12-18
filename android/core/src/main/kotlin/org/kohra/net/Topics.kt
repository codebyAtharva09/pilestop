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
    const val FOG_ALL = "kohra/fog/#"
}

/** What the phone needs from an MQTT connection. The Android side wraps the AWS IoT Device SDK. */
interface Publisher {
    fun publish(topic: String, json: String, qos: Int)
}
