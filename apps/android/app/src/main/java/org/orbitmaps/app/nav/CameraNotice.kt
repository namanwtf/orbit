package org.orbitmaps.app.nav

import org.orbitmaps.app.features.RoadFeature
import org.orbitmaps.app.features.RouteFeature

/**
 * "Speed camera ahead" once per camera. A reroute (or a new stop) matches the road features onto
 * the new route again, with new distances along it, so the camera is known by the pack's row
 * (kind, position, label), not by its place on one route. Pure.
 */
object CameraNotice {
    /** Whether [next] (the camera ahead, if any) is one not yet announced ([announced]: the last one said). */
    fun isNew(next: RouteFeature?, announced: RoadFeature?): Boolean = next != null && next.feature != announced
}
