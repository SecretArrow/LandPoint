package com.landpoint.app.util

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * The overlap check against shapes a land book actually holds: squares, the
 * L-shape two parcels make where one was recorded around the other, bow ties
 * from a corner out of sequence, and the shared edges and shared pegs that are
 * two neighbours standing next to each other — which must stay silent, or the
 * warning would fire on every honestly recorded boundary.
 */
class PolygonOverlapTest {

    private val lat = -6.914744
    private val lon = 107.609810

    /** A point [northM] metres north and [eastM] metres east of the origin. */
    private fun at(northM: Double, eastM: Double) = GeoPoint(
        latitude = lat + northM / 111_320.0,
        longitude = lon + eastM / (111_320.0 * Math.cos(Math.toRadians(lat)))
    )

    /**
     * An axis-aligned square with its south-west corner [northM] metres north
     * and [eastM] metres east of the origin, corners wound counter-clockwise.
     */
    private fun square(northM: Double, eastM: Double, sideM: Double) = listOf(
        at(northM, eastM),
        at(northM + sideM, eastM),
        at(northM + sideM, eastM + sideM),
        at(northM, eastM + sideM)
    )

    /** The L-shaped plot from the PolygonMath tests: 30 m legs, a 20 m notch cut out. */
    private val ell = listOf(
        at(0.0, 0.0),
        at(0.0, 30.0),
        at(10.0, 30.0),
        at(10.0, 10.0),
        at(30.0, 10.0),
        at(30.0, 0.0)
    )

    // ---- identical and disjoint ---------------------------------------------

    @Test
    fun `two identical squares share all their ground`() {
        val sq = square(0.0, 0.0, 20.0)
        // Every corner lies ON the neighbour's boundary, so this is found by
        // the clip, not by the strict tests — the exact duplicate case.
        val area = PolygonOverlap.overlapAreaSqm(sq, sq)
        assertEquals(400.0, area!!, 8.0)
        assertTrue(PolygonOverlap.intersects(sq, sq))
    }

    @Test
    fun `disjoint squares share nothing`() {
        val a = square(0.0, 0.0, 20.0)
        val b = square(60.0, 60.0, 20.0)
        assertEquals(0.0, PolygonOverlap.overlapAreaSqm(a, b)!!, 0.0)
        assertFalse(PolygonOverlap.intersects(a, b))
    }

    // ---- partial overlap ------------------------------------------------------

    @Test
    fun `a partial overlap is the area of the region both cover`() {
        // 20 m squares, the second pushed 5 m east and 10 m north: the common
        // ground is a 15 m x 10 m rectangle. The bottom edge of the second
        // square properly crosses the right edge of the first.
        val area = PolygonOverlap.overlapAreaSqm(square(0.0, 0.0, 20.0), square(10.0, 5.0, 20.0))
        assertEquals(150.0, area!!, 5.0)
    }

    @Test
    fun `two flush squares shifted along an edge are found by the clip`() {
        // Both squares sit on the same base line, the second one metre further
        // east: no corner falls strictly inside the other and no side properly
        // crosses — every meeting is a corner ON an edge. Only the both-convex
        // clip notices, and the shared ground is 1 m x 20 m.
        val area = PolygonOverlap.overlapAreaSqm(square(0.0, 0.0, 20.0), square(0.0, 19.0, 20.0))
        assertEquals(20.0, area!!, 1.0)
        assertTrue(PolygonOverlap.intersects(square(0.0, 0.0, 20.0), square(0.0, 19.0, 20.0)))
    }

    @Test
    fun `overlap under a square metre is rounding noise, not a warning`() {
        // The same flush pair, but one slide of two centimetres: 0.4 m² of
        // common ground, the kind of sliver two GPS walks of one shared edge
        // produce. The epsilon turns it into silence.
        val a = square(0.0, 0.0, 20.0)
        val b = square(0.0, 19.98, 20.0)
        assertFalse(PolygonOverlap.intersects(a, b))
        assertEquals(0.0, PolygonOverlap.overlapAreaSqm(a, b)!!, 0.0)
    }

    // ---- concave shapes -------------------------------------------------------

    @Test
    fun `an L-shape crossed by a square is an overlap without a figure`() {
        // The square straddles the notch: its sides cross the L's sides, so the
        // overlap is real, but a concave ring crossing leaves no area this
        // file will vouch for.
        val sq = square(5.0, 5.0, 20.0)
        assertTrue(PolygonOverlap.intersects(ell, sq))
        assertNull(PolygonOverlap.overlapAreaSqm(ell, sq))
    }

    @Test
    fun `a square inside the solid part of an L has its area`() {
        // Containment, not crossing: the small square sits whole inside the
        // L's bottom strip, so the shared ground is the square itself, concave
        // host or not.
        val area = PolygonOverlap.overlapAreaSqm(ell, square(2.0, 2.0, 6.0))
        assertEquals(36.0, area!!, 2.0)
    }

    @Test
    fun `a ring that swallows its neighbour reports the neighbour`() {
        // The other containment direction: a 40 m square around a 10 m one.
        // No side crosses; the smaller area IS the intersection.
        val area = PolygonOverlap.overlapAreaSqm(square(0.0, 0.0, 40.0), square(10.0, 10.0, 10.0))
        assertEquals(100.0, area!!, 3.0)
    }

    @Test
    fun `a square sitting wholly in the notch of an L is no overlap`() {
        // The notch is outside the L. The square there shares nothing with it —
        // and must not be warned about merely because their bounding boxes
        // intersect.
        val sq = square(12.0, 12.0, 8.0)
        assertFalse(PolygonOverlap.intersects(ell, sq))
        assertEquals(0.0, PolygonOverlap.overlapAreaSqm(ell, sq)!!, 0.0)
    }

    // ---- neighbours that must stay silent --------------------------------------

    @Test
    fun `squares that only touch along an edge are neighbours, not overlaps`() {
        val a = square(0.0, 0.0, 20.0)
        val b = square(20.0, 0.0, 20.0)
        assertFalse(PolygonOverlap.intersects(a, b))
        assertEquals(0.0, PolygonOverlap.overlapAreaSqm(a, b)!!, 0.0)
    }

    @Test
    fun `squares that share one corner are neighbours too`() {
        val a = square(0.0, 0.0, 20.0)
        val b = square(20.0, 20.0, 20.0)
        assertFalse(PolygonOverlap.intersects(a, b))
        assertEquals(0.0, PolygonOverlap.overlapAreaSqm(a, b)!!, 0.0)
    }

    // ---- degenerate and disorderly input ----------------------------------------

    @Test
    fun `a ring too short to enclose anything cannot overlap`() {
        val sq = square(0.0, 0.0, 20.0)
        assertFalse(PolygonOverlap.intersects(sq, emptyList()))
        assertFalse(PolygonOverlap.intersects(emptyList(), sq))
        assertEquals(0.0, PolygonOverlap.overlapAreaSqm(sq, listOf(at(0.0, 0.0)))!!, 0.0)
        assertEquals(0.0, PolygonOverlap.overlapAreaSqm(sq, listOf(at(0.0, 0.0), at(20.0, 0.0)))!!, 0.0)
        assertTrue(
            PolygonOverlap.findOverlaps(
                sq,
                listOf(ParcelOutline("id", "Two corners", listOf(at(0.0, 0.0), at(20.0, 0.0))))
            ).isEmpty()
        )
    }

    @Test
    fun `a self-crossing ring warns without a figure`() {
        // The bow tie's diagonal passes through the square's interior, so the
        // boundary is seen crossing; the area is refused, because a ring that
        // crosses itself has no honest interior to clip.
        val bowTie = listOf(at(0.0, 0.0), at(0.0, 20.0), at(20.0, 0.0), at(20.0, 20.0))
        val sq = square(6.0, 5.0, 10.0)
        assertTrue(PolygonOverlap.intersects(bowTie, sq))
        assertNull(PolygonOverlap.overlapAreaSqm(bowTie, sq))
    }

    @Test
    fun `winding order does not change the verdict`() {
        val a = square(0.0, 0.0, 20.0)
        val b = square(10.0, 5.0, 20.0)
        val forward = PolygonOverlap.overlapAreaSqm(a, b)
        val backward = PolygonOverlap.overlapAreaSqm(a.reversed(), b.reversed())
        assertEquals(forward!!, backward!!, 1e-6)
        // And the identical-rings case, whose answer rides on the clip's
        // winding normalisation entirely.
        val sq = square(0.0, 0.0, 20.0)
        assertEquals(400.0, PolygonOverlap.overlapAreaSqm(sq, sq.reversed())!!, 8.0)
    }

    // ---- the list API ------------------------------------------------------------

    @Test
    fun `findOverlaps names only the parcels that actually cross`() {
        val subject = square(0.0, 0.0, 20.0)
        val others = listOf(
            ParcelOutline("endut", "Sawah Pak Endut", square(10.0, 5.0, 20.0)),
            ParcelOutline("touching", "Sawah Tepong", square(20.0, 0.0, 20.0)),
            ParcelOutline("far", "Sawah Jauh", square(60.0, 60.0, 20.0))
        )
        val hits = PolygonOverlap.findOverlaps(subject, others)
        assertEquals(1, hits.size)
        assertEquals("endut", hits[0].id)
        assertEquals("Sawah Pak Endut", hits[0].name)
        assertEquals(150.0, hits[0].areaSqm!!, 5.0)
    }

    @Test
    fun `findOverlaps keeps an arealess hit when the figure cannot be computed`() {
        // Concave crossing: the parcel must still be named, only its number
        // is missing.
        val hits = PolygonOverlap.findOverlaps(
            ell,
            listOf(ParcelOutline("straddle", "Kebun Melintang", square(5.0, 5.0, 20.0)))
        )
        assertEquals(1, hits.size)
        assertNull(hits[0].areaSqm)
    }
}
