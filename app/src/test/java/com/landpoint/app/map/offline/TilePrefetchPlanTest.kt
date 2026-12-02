package com.landpoint.app.map.offline

import com.landpoint.app.util.GeoPoint
import com.landpoint.app.util.GeoUtils
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class TilePrefetchPlanTest {

    // A centroid in Bandung, where the app's users actually are.
    private val centroid = GeoPoint(latitude = -6.914744, longitude = 107.609810)

    @Test
    fun `default radius is five hundred metres`() {
        assertEquals(500.0, TilePrefetchPlan.PREFETCH_RADIUS_METRES, 0.0)
    }

    @Test
    fun `default battery threshold is thirty percent`() {
        assertEquals(30, TilePrefetchPlan.DEFAULT_BATTERY_THRESHOLD_PERCENT)
    }

    @Test
    fun `bounding box is centred on the centroid`() {
        val box = TilePrefetchPlan.boundingBox(centroid)

        assertEquals(centroid.latitude, box.centreLatitude, 1e-9)
        assertEquals(centroid.longitude, box.centreLongitude, 1e-9)
    }

    @Test
    fun `bounding box north edge is the radius north of the centroid`() {
        val box = TilePrefetchPlan.boundingBox(centroid, radiusMetres = 500.0)

        // The box is built from GeoUtils.destination, so the source of truth for
        // its north edge is the same great-circle call — not the flat
        // metres-per-degree figure, which differs by half a metre at this
        // radius and would make the test assert against an approximation.
        val north = GeoUtils.destination(centroid.latitude, centroid.longitude, 0.0, 500.0)
        assertEquals(north.latitude, box.north, 1e-12)
    }

    @Test
    fun `bounding box south edge is the radius south of the centroid`() {
        val box = TilePrefetchPlan.boundingBox(centroid, radiusMetres = 500.0)

        val south = GeoUtils.destination(centroid.latitude, centroid.longitude, 180.0, 500.0)
        assertEquals(south.latitude, box.south, 1e-12)
    }

    @Test
    fun `bounding box is square in metres, not in degrees`() {
        // At non-equatorial latitudes a degree of longitude is shorter than a
        // degree of latitude, so a square-in-metres box is wider in longitude
        // degrees than it is tall in latitude degrees.
        val box = TilePrefetchPlan.boundingBox(centroid, radiusMetres = 500.0)

        val heightDeg = box.north - box.south
        val widthDeg = box.east - box.west
        assertTrue("width $widthDeg should exceed height $heightDeg at this latitude", widthDeg > heightDeg)

        // And the two sides, measured back in metres, should agree: that is the
        // whole point of building the box from great-circle destinations rather
        // than flat-earth degree offsets.
        val heightMetres = heightDeg * 111_320.0
        val widthMetres = widthDeg * metresPerDegreeLongitude(centroid.latitude)
        assertEquals(heightMetres, widthMetres, 5.0)
    }

    @Test
    fun `bounding box respects a custom radius`() {
        val small = TilePrefetchPlan.boundingBox(centroid, radiusMetres = 100.0)
        val large = TilePrefetchPlan.boundingBox(centroid, radiusMetres = 1000.0)

        assertTrue(small.north - small.south < large.north - large.south)
        assertTrue(small.east - small.west < large.east - large.west)
    }

    @Test
    fun `bounding box never inverts south-north or west-east`() {
        val box = TilePrefetchPlan.boundingBox(centroid)
        assertTrue(box.south <= box.north)
        assertTrue(box.west <= box.east)
    }

    @Test
    fun `merged box is null for no centroids`() {
        assertNull(TilePrefetchPlan.mergedBox(emptyList()))
    }

    @Test
    fun `merged box equals the single box for one centroid`() {
        val single = TilePrefetchPlan.mergedBox(listOf(centroid))
        val direct = TilePrefetchPlan.boundingBox(centroid)

        assertNotNull(single)
        assertEquals(direct.south, single!!.south, 1e-12)
        assertEquals(direct.north, single.north, 1e-12)
        assertEquals(direct.west, single.west, 1e-12)
        assertEquals(direct.east, single.east, 1e-12)
    }

    @Test
    fun `merged box covers every centroid's box`() {
        val a = GeoPoint(-6.91, 107.60)
        val b = GeoPoint(-6.95, 107.66)
        val merged = TilePrefetchPlan.mergedBox(listOf(a, b))
        assertNotNull(merged)

        val boxA = TilePrefetchPlan.boundingBox(a)
        val boxB = TilePrefetchPlan.boundingBox(b)
        // The merged south is the minimum of the two, the merged north the max,
        // and likewise for west/east — so every edge of either box is inside.
        assertTrue(merged!!.south <= minOf(boxA.south, boxB.south) + 1e-12)
        assertTrue(merged.north >= maxOf(boxA.north, boxB.north) - 1e-12)
        assertTrue(merged.west <= minOf(boxA.west, boxB.west) + 1e-12)
        assertTrue(merged.east >= maxOf(boxA.east, boxB.east) - 1e-12)
    }

    @Test
    fun `gate allows wifi and unmetered at the threshold`() {
        val conditions = PrefetchConditions(onUnmeteredWifi = true, batteryPercent = 30)
        assertTrue(conditions.allows())
    }

    @Test
    fun `gate allows wifi and unmetered above the threshold`() {
        val conditions = PrefetchConditions(onUnmeteredWifi = true, batteryPercent = 80)
        assertTrue(conditions.allows())
    }

    @Test
    fun `gate refuses metered wifi even with a full battery`() {
        val conditions = PrefetchConditions(onUnmeteredWifi = false, batteryPercent = 100)
        assertFalse(conditions.allows())
    }

    @Test
    fun `gate refuses wifi below the threshold`() {
        val conditions = PrefetchConditions(onUnmeteredWifi = true, batteryPercent = 29)
        assertFalse(conditions.allows())
    }

    @Test
    fun `gate refuses low battery even on unmetered wifi`() {
        val conditions = PrefetchConditions(onUnmeteredWifi = true, batteryPercent = 5)
        assertFalse(conditions.allows())
    }

    @Test
    fun `gate honours a custom threshold`() {
        // A configurable threshold of 50 means 49% is refused and 50% allowed.
        val refused = PrefetchConditions(
            onUnmeteredWifi = true,
            batteryPercent = 49,
            batteryThresholdPercent = 50
        )
        val allowed = PrefetchConditions(
            onUnmeteredWifi = true,
            batteryPercent = 50,
            batteryThresholdPercent = 50
        )
        assertFalse(refused.allows())
        assertTrue(allowed.allows())
    }

    @Test
    fun `gate treats exactly the threshold as allowed`() {
        // Boundary: the brief says ">=30%", so 30 must pass.
        val conditions = PrefetchConditions(onUnmeteredWifi = true, batteryPercent = 30)
        assertTrue(conditions.allows())
    }

    @Test
    fun `default threshold matches the constant`() {
        // A conditions built without an explicit threshold uses the plan default,
        // so the gate and the user-facing default stay in lockstep.
        val conditions = PrefetchConditions(onUnmeteredWifi = true, batteryPercent = 30)
        assertEquals(TilePrefetchPlan.DEFAULT_BATTERY_THRESHOLD_PERCENT, conditions.batteryThresholdPercent)
    }

    @Test
    fun `metres per degree longitude shrinks away from the equator`() {
        val atEquator = metresPerDegreeLongitude(0.0)
        val atBandung = metresPerDegreeLongitude(-6.9)
        assertTrue("equator $atEquator should exceed bandung $atBandung", atEquator > atBandung)
        // And the equator value is the same constant the latitude uses.
        assertEquals(111_320.0, atEquator, 1e-6)
    }

    @Test
    fun `bounding box at the equator is square in metres`() {
        // At the equator a square-in-metres box is also square-in-degrees (cos 0
        // = 1), so the height and width measured back in metres agree exactly.
        // The two are built from the same great-circle formula, so they agree to
        // floating-point precision here — a stronger assertion than the
        // flat-earth constant, which differs from the sphere by half a metre.
        val equator = GeoPoint(0.0, 0.0)
        val box = TilePrefetchPlan.boundingBox(equator, radiusMetres = 500.0)
        val heightMetres = (box.north - box.south) * 111_320.0
        val widthMetres = (box.east - box.west) * metresPerDegreeLongitude(0.0)
        assertEquals(heightMetres, widthMetres, 1e-6)
        // And both sides are ~1000 m (twice the radius): a sanity bound, not an
        // exact figure. The 111_320 metres-per-degree constant is itself an
        // approximation (the geoid's true figure is ~111195 m per degree), so
        // the conversion back from degrees lands a metre or so off the true
        // 1000 m the great-circle radius actually produced.
        assertEquals(1000.0, heightMetres, 2.0)
        assertEquals(1000.0, widthMetres, 2.0)
    }
}
