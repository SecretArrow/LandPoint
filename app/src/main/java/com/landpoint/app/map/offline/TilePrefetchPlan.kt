package com.landpoint.app.map.offline

import com.landpoint.app.map.GeoBounds
import com.landpoint.app.util.GeoUtils
import kotlin.math.cos

/**
 * The prefetch: every stored parcel polygon gets the map tiles around its
 * centroid fetched ahead of time, so the field view is ready the moment the
 * user opens it with no signal.
 *
 * The pieces in this file are pure arithmetic on purpose. Whether the gate is
 * satisfied and how big a box a centroid turns into are the two things a unit
 * test has to be able to drive without a device, because they are also the two
 * things that decide whether the phone quietly moves megabytes in the
 * background. The Android-bound half — reading the radios, the battery and the
 * parcel list, and handing the boxes to [OfflineDownloadCoordinator] — lives in
 * [TilePrefetchWorker].
 */
object TilePrefetchPlan {

    /**
     * Half the side of the square of tiles fetched around each parcel centroid,
     * in metres.
     *
     * A tradeoff, not a tuning knob: smaller and a parcel whose boundary was
     * edited since the last prefetch has stale tiles at its new edge the next
     * time it is opened, because the fetched box no longer covers the moved
     * corner; larger and the same budget of tiles covers fewer parcels, so the
     * ones near the end of the list stop being prefetched at all. Five hundred
     * metres is the smallest radius that still covers a typical Indonesian
     * smallholder plot plus its access road with room for a boundary edit on
     * any side, which is the case this feature exists for — a surveyor opening
     * the parcel in the field, offline, and finding the ground already drawn.
     */
    const val PREFETCH_RADIUS_METRES = 500.0

    /**
     * The battery percentage at and above which prefetch is allowed.
     *
     * Defaulting to thirty rather than fifty because a phone that has reached
     * the threshold is going to keep draining while the download runs, and a
     * prefetch that finishes by killing the surveyor's phone on the way to the
     * field defeats its own purpose. Configurable through the settings gate so
     * a device on a bench, or someone who is happy to spend the charge, can
     * lower it.
     */
    const val DEFAULT_BATTERY_THRESHOLD_PERCENT = 30

    /**
     * The axis-aligned box that holds every point within
     * [PREFETCH_RADIUS_METRES] of [centroid].
     *
     * Built from [GeoUtils.destination] so the box edges follow the same sphere
     * the rest of the app measures on, rather than the flat-earth approximation
     * [GeoBounds] itself uses for area — the edges only have to be roughly
     * right, but they have to be roughly right in the same world the parcel's
     * corners were recorded in. The box is square in metres, which means it is
     * slightly wider in longitude than it is in degrees of latitude at the
     * equator and narrower towards the poles, exactly as the projection asks.
     */
    fun boundingBox(centroid: com.landpoint.app.util.GeoPoint, radiusMetres: Double = PREFETCH_RADIUS_METRES): GeoBounds {
        val north = GeoUtils.destination(centroid.latitude, centroid.longitude, 0.0, radiusMetres)
        val east = GeoUtils.destination(centroid.latitude, centroid.longitude, 90.0, radiusMetres)
        val south = GeoUtils.destination(centroid.latitude, centroid.longitude, 180.0, radiusMetres)
        val west = GeoUtils.destination(centroid.latitude, centroid.longitude, 270.0, radiusMetres)
        return GeoBounds(
            south = south.latitude,
            west = west.longitude,
            north = north.latitude,
            east = east.longitude
        )
    }

    /**
     * The merged box covering every centroid at once, or null when there is
     * nothing to prefetch.
     *
     * One region rather than one per parcel because [OfflineDownloadCoordinator]
     * serialises downloads and caps their count, and a prefetch that produced
     * one region per parcel would both fill that cap and queue behind itself
     * for hours. Merging first means one download carries every parcel's
     * tiles, and a parcel outside the merged box — rare, given the radius — is
     * simply not covered this run and will be next time the boundary moves it
     * inside.
     */
    fun mergedBox(centroids: List<com.landpoint.app.util.GeoPoint>, radiusMetres: Double = PREFETCH_RADIUS_METRES): GeoBounds? {
        if (centroids.isEmpty()) return null
        var south = Double.MAX_VALUE
        var north = -Double.MAX_VALUE
        var west = Double.MAX_VALUE
        var east = -Double.MAX_VALUE
        centroids.forEach { centroid ->
            val box = boundingBox(centroid, radiusMetres)
            if (box.south < south) south = box.south
            if (box.north > north) north = box.north
            if (box.west < west) west = box.west
            if (box.east > east) east = box.east
        }
        return GeoBounds(south = south, west = west, north = north, east = east)
    }
}

/**
 * What the radios and the battery currently say, in the plain shape the gate
 * consumes.
 *
 * A snapshot rather than the live Android objects because the gate is a pure
 * function: the worker reads the platform once, builds this, and asks [allows]
 * the one question that matters. Keeping the platform read out of the decision
 * is what lets both halves be tested without a device.
 */
data class PrefetchConditions(
    val onUnmeteredWifi: Boolean,
    val batteryPercent: Int,
    val batteryThresholdPercent: Int = TilePrefetchPlan.DEFAULT_BATTERY_THRESHOLD_PERCENT
)

/**
 * Whether a prefetch may run under [conditions].
 *
 * Three answers, all required: WiFi alone is not enough, because a captive
 * portal or a metered hotspot can present as WiFi while charging for every
 * byte; unmetered alone is not enough, because an unmetered cellular plan is
 * still a radio that flattens a battery; and a good connection on a low battery
 * is the worst combination of all, since the download will finish by killing
 * the phone it was meant to help. The battery is read as a percentage rather
 * than the raw level-and-scale pair the platform reports, because the threshold
 * the user configures is a percentage and the comparison has to mean the same
 * thing on both sides.
 */
fun PrefetchConditions.allows(): Boolean = onUnmeteredWifi && batteryPercent >= batteryThresholdPercent

/**
 * Reused by [TilePrefetchPlan.boundingBox] and by the gate's own docstring; kept
 * here so a future caller that wants the latitude correction for its own math
 * reaches for the same constant rather than re-deriving the metres-per-degree
 * figure [GeoBounds] keeps private.
 */
internal const val METRES_PER_DEGREE_LATITUDE = 111_320.0

/**
 * Metres of longitude per degree at [latitude], the cosine correction the box's
 * east and west edges have already baked in via [GeoUtils.destination]. Exposed
 * for the tests, which assert the box is square in metres rather than in degrees.
 */
internal fun metresPerDegreeLongitude(latitude: Double): Double = METRES_PER_DEGREE_LATITUDE * cos(Math.toRadians(latitude))
