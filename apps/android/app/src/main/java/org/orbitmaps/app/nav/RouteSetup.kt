package org.orbitmaps.app.nav

/**
 * The road features, closed lanes and guidance for a route are worked out off the main thread
 * after a trip starts or Ferrostar reroutes. A result may be shown only while the route it was
 * worked out for is still the one being navigated: a slower job for an older route (or one that
 * finishes after the trip ended) must never overwrite the current route's results or the
 * end-of-trip reset.
 */
object RouteSetup {
    /** Do results computed for [computedFor] still apply, with [navigated] the route on screen now (null: no trip)? */
    fun <T : Any> applies(computedFor: T, navigated: T?): Boolean = navigated != null && navigated === computedFor
}
