package org.kohra.weather

import kotlin.math.abs
import kotlin.math.atan2
import kotlin.math.cos
import kotlin.math.floor
import kotlin.math.sin
import kotlin.math.sqrt

/**
 * Live distance to the vehicles stopped ahead, and a recommended speed that falls as the driver closes on them.
 *
 * The distance is the straight line from the phone to the stopped vehicles' position (carried by the alert), so on a bend it is a little
 * shorter than the road. The recommended speed is the LOWEST of three ceilings and is advice, not a measurement or a legal limit:
 *  1. an approach curve: v = sqrt(2 * 0.5 m/s^2 * (distance - 30 m)), a gentle deceleration spread over the whole approach, so
 *     the figure comes down steadily and reaches 0 about 30 m short of the vehicles;
 *  2. a stopping-distance ceiling for the visibility, if it is known: the speed from which the driver can react (2 s) and brake
 *     (2 m/s^2, wet road, heavy traffic) within the visible distance;
 *  3. the fog level's own ceiling (High 40, Medium 60, Low 80 km/h) and a general ceiling of 100 km/h.
 * All the figures are the project's defaults for review. They are not validated, and not a substitute for the driver's judgement.
 * Sources: none yet. The formula is the usual reaction-plus-braking stopping distance, s = v*t + v^2/(2b). Other projects quote 2.5 s reaction time
 * and about 0.35 g friction for Indian road design (IRC:66); that has NOT been checked here, so REACTION_S stays at 2.0 s until someone reads the code and decides.
 */
object HazardGuidance {
    const val GENERAL_CAP_KMH = 100
    const val STOP_MARGIN_M = 30.0
    const val APPROACH_DECEL = 0.5
    const val BRAKE_DECEL = 2.0
    const val REACTION_S = 2.0
    /** A stopped vehicle that is behind the driver (more than this far off the direction of travel) has been passed. */
    const val PASSED_ANGLE_DEG = 100.0
    /** The vehicle counts as passed only once the distance has grown by this much beyond the closest it came. */
    const val PASSED_GROWTH_M = 40.0
    /** Guidance is shown while the hazard is within this distance. The backend only warns phones within 3.2 km. */
    const val SHOW_WITHIN_M = 5_000.0

    data class Point(val lat: Double, val lon: Double)

    data class Guidance(
        val distanceM: Int,
        /** Recommended speed, whole 5 km/h steps, 0 when the driver should be stopped. */
        val recommendedKmh: Int,
        /** True when the driver is over the recommended speed by more than 5 km/h (the screen can make this stand out). */
        val tooFast: Boolean,
        val stop: Boolean,
        /** What set the ceiling: "approach", "visibility", "fog" or "general". */
        val limitedBy: String,
    )

    /** What the screen says about the distance, e.g. "1.8 km ahead", "350 m ahead". */
    fun distanceText(m: Int): String = if (m >= 1000) "%.1f km ahead".format(m / 1000.0) else "${(m / 10) * 10} m ahead"

    fun haversineM(a: Point, b: Point): Double {
        val r = 6_371_000.0
        val dp = Math.toRadians(b.lat - a.lat); val dl = Math.toRadians(b.lon - a.lon)
        val h = sin(dp / 2) * sin(dp / 2) + cos(Math.toRadians(a.lat)) * cos(Math.toRadians(b.lat)) * sin(dl / 2) * sin(dl / 2)
        return 2 * r * kotlin.math.asin(sqrt(h))
    }

    /** Direction of travel from one position to the next, degrees clockwise from north. For a phone whose GPS gives no heading. */
    fun bearing(a: Point, b: Point): Double {
        val p1 = Math.toRadians(a.lat); val p2 = Math.toRadians(b.lat); val dl = Math.toRadians(b.lon - a.lon)
        val y = sin(dl) * cos(p2); val x = cos(p1) * sin(p2) - sin(p1) * cos(p2) * cos(dl)
        return (Math.toDegrees(atan2(y, x)) + 360) % 360
    }

    private fun angleDiff(a: Double, b: Double): Double { val d = abs(a - b) % 360; return if (d > 180) 360 - d else d }

    /** Speed (km/h) from which a driver can react and stop within [m] metres. */
    fun stoppingSpeedKmh(m: Double): Double {
        if (m <= 0) return 0.0
        val v = BRAKE_DECEL * (-REACTION_S + sqrt(REACTION_S * REACTION_S + 2 * m / BRAKE_DECEL))
        return v * 3.6
    }

    private fun floor5(v: Double): Int = (floor(v / 5.0) * 5).toInt().coerceAtLeast(0)

    /**
     * Guidance for a driver at [driver], travelling [headingDeg] (null if unknown) at [speedKmh] (null if unknown), with vehicles stopped at
     * [hazard] and a visibility of [visibilityM] (null if unknown). Null when the vehicles are more than [SHOW_WITHIN_M] away, or the
     * driver has passed them (a known heading pointing away from them). With no known heading the guidance is still given: showing it too
     * long is safer than hiding it.
     */
    fun compute(
        driver: Point, headingDeg: Double?, speedKmh: Double?, hazard: Point, visibilityM: Int?,
        closestM: Double? = null, fogOnWay: FogLevel? = null,
    ): Guidance? {
        val d = haversineM(driver, hazard)
        if (d > SHOW_WITHIN_M) return null
        // passed: the vehicle is behind AND the distance has been growing. On a bend the straight line to the vehicle can point sideways or even
        // backwards while the road still leads to it, so the angle alone must not end the warning (the driver would not hear "stop now")
        if (headingDeg != null && d > 40 && angleDiff(headingDeg, bearing(driver, hazard)) > PASSED_ANGLE_DEG && (closestM == null || d > closestM + PASSED_GROWTH_M)) return null
        val approach = sqrt(2 * APPROACH_DECEL * (d - STOP_MARGIN_M).coerceAtLeast(0.0)) * 3.6
        val visible = visibilityM?.let { stoppingSpeedKmh(it.toDouble()) } ?: Double.MAX_VALUE
        // the fog cap: the lower of the regional reading and any fog on the way to the vehicle (the yellow stretch the driver is in or drives into)
        val fogCap = listOfNotNull(FogLevel.of(visibilityM), fogOnWay).minOfOrNull { it.speedCapKmh.toDouble() } ?: Double.MAX_VALUE
        val ceilings = listOf("approach" to approach, "visibility" to visible, "fog" to fogCap, "general" to GENERAL_CAP_KMH.toDouble())
        val (why, v) = ceilings.minByOrNull { it.second }!!
        val rec = floor5(v)
        val stop = d <= STOP_MARGIN_M + 5 || rec == 0
        return Guidance(
            distanceM = d.toInt(), recommendedKmh = if (stop) 0 else rec,
            tooFast = speedKmh != null && speedKmh > (if (stop) 0 else rec) + 5, stop = stop, limitedBy = why,
        )
    }
}
