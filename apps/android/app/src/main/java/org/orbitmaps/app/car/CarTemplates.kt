package org.orbitmaps.app.car

import android.text.Spannable
import android.text.SpannableString
import androidx.car.app.model.CarColor
import androidx.car.app.model.CarIcon
import androidx.car.app.model.Distance
import androidx.car.app.model.DistanceSpan
import androidx.car.app.model.DurationSpan
import androidx.car.app.navigation.model.Destination
import androidx.car.app.navigation.model.Lane
import androidx.car.app.navigation.model.LaneDirection
import androidx.car.app.navigation.model.Maneuver
import androidx.car.app.navigation.model.MessageInfo
import androidx.car.app.navigation.model.RoutingInfo
import androidx.car.app.navigation.model.Step
import androidx.car.app.navigation.model.TravelEstimate
import androidx.car.app.navigation.model.Trip
import androidx.core.graphics.drawable.IconCompat
import android.content.Context
import java.time.Instant
import java.time.ZoneId
import java.time.ZonedDateTime

/**
 * [CarGuidance] (plain data, mapped and unit-tested in CarGuidance.kt) as the car app library's model
 * objects. Only construction happens here: no decisions, so nothing in it needs a test of its own.
 */
object CarTemplates {
    fun distance(d: CarDistance): Distance = Distance.create(d.value, d.unit)

    /**
     * The step for the turn card. The host refuses a current step with lanes but no picture of them
     * ([RoutingInfo.Builder.build] throws), so the lanes go in only with [lanesImage] (drawn by
     * [CarLaneImage] from [CarStep.laneImage]); without one the card shows the maneuver and the road.
     * Lanes and lanes images are in every car API level (no level check needed).
     */
    fun step(s: CarStep, lanesImage: CarIcon? = null): Step {
        val maneuver = Maneuver.Builder(s.kind.type).apply { s.kind.roundaboutExit?.let(::setRoundaboutExitNumber) }.build()
        val b = Step.Builder(s.cue).setManeuver(maneuver)
        if (s.road.isNotBlank()) b.setRoad(s.road)
        if (lanesImage != null && s.lanes.isNotEmpty()) {
            for (lane in s.lanes) {
                val l = Lane.Builder()
                lane.forEach { l.addDirection(LaneDirection.create(it.shape, it.recommended)) }
                b.addLane(l.build())
            }
            b.setLanesImage(lanesImage)
        }
        return b.build()
    }

    fun routingInfo(g: CarGuidance, lanesImage: CarIcon? = null): RoutingInfo =
        RoutingInfo.Builder().setCurrentStep(step(g.step, lanesImage), distance(g.distanceToStep)).build()

    fun loadingInfo(): RoutingInfo = RoutingInfo.Builder().setLoading(true).build()

    /** While rerouting ([CarGuidance.reroute]): the phone's reroute line as the card; null otherwise. */
    fun rerouteInfo(g: CarGuidance): MessageInfo? = g.reroute?.let { MessageInfo.Builder(it).build() }

    fun estimate(g: CarGuidance, zone: ZoneId = ZoneId.systemDefault()): TravelEstimate =
        TravelEstimate.Builder(distance(g.remaining), arrival(g.arrivalAtMs, zone))
            .setRemainingTimeSeconds(g.remainingSeconds)
            .build()

    /** What the host keeps for the car's cluster and the like: the next step and the destination. */
    fun trip(g: CarGuidance, zone: ZoneId = ZoneId.systemDefault()): Trip {
        val destination = Destination.Builder().setName(g.destination.ifBlank { "Destination" }).build()
        // While rerouting the cluster shows the trip loading, with no step: the old one is on the route the car left.
        if (g.reroute != null) return Trip.Builder().addDestination(destination, estimate(g, zone)).setLoading(true).build()
        val stepArrival = arrival(System.currentTimeMillis() + g.stepSeconds * 1000, zone)
        val stepEstimate = TravelEstimate.Builder(distance(g.distanceToStep), stepArrival)
            .setRemainingTimeSeconds(g.stepSeconds)
            .build()
        return Trip.Builder()
            .addDestination(destination, estimate(g, zone))
            .addStep(step(g.step), stepEstimate)
            .setCurrentRoad(g.step.road.ifBlank { "" })
            .build()
    }

    private fun arrival(ms: Long, zone: ZoneId): ZonedDateTime = ZonedDateTime.ofInstant(Instant.ofEpochMilli(ms), zone)

    fun icon(context: Context, res: Int, tint: CarColor? = null): CarIcon {
        val b = CarIcon.Builder(IconCompat.createWithResource(context, res))
        if (tint != null) b.setTint(tint)
        return b.build()
    }

    /** "  " with a duration the host fills in and formats in the car's language. */
    fun durationText(seconds: Long): CharSequence = SpannableString(" ").apply {
        setSpan(DurationSpan.create(seconds), 0, 1, Spannable.SPAN_INCLUSIVE_INCLUSIVE)
    }

    /** A distance the host formats, then [after] ("  Fastest"). */
    fun distanceText(d: CarDistance, after: String = ""): CharSequence = SpannableString(" $after").apply {
        setSpan(DistanceSpan.create(distance(d)), 0, 1, Spannable.SPAN_INCLUSIVE_INCLUSIVE)
    }
}
