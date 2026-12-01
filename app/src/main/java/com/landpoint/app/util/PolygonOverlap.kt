package com.landpoint.app.util

import kotlin.math.abs
import kotlin.math.cos
import kotlin.math.min

/**
 * One stored parcel offered to the overlap check as a possible competitor.
 *
 * Held with its corners already decoded, because the check reads them several
 * times and [com.landpoint.app.data.model.Land.boundary] re-parses its JSON on
 * every read.
 */
data class ParcelOutline(val id: String, val name: String, val corners: List<GeoPoint>)

/**
 * One parcel whose boundary crosses the one being worked on.
 *
 * [areaSqm] is how much ground the two shapes share, or null when that figure
 * cannot be computed honestly — see [PolygonOverlap] for exactly when. A null
 * area still means a real overlap: the boundaries were seen crossing each
 * other, which is not in doubt; only its size is.
 */
data class ParcelOverlapHit(val id: String, val name: String, val areaSqm: Double?)

/**
 * Where one boundary crosses into another, and by how much.
 *
 * Parcels here are the closed rings the editor stores — convex squares, but
 * just as often concave L-shapes and walked outlines with a hundred corners —
 * and the honest answer has to cover all of them. The approach follows what a
 * surveyor would do with two tracings on a light table, in three steps:
 *
 * 1. **Quick reject.** Both rings are projected flat around the subject's
 *    first corner (the same local equirectangular projection
 *    [PolygonMath.selfCrossing] uses: metres-per-degree from the same sphere
 *    as [GeoUtils.distance]) and their bounding boxes compared. Two parcels on
 *    opposite sides of the district cost one rectangle test each.
 * 2. **Do they meet at all?** Either a side of one ring properly crosses a
 *    side of the other — the strict orientation test of [PolygonMath], so
 *    sides that merely touch end to end or lie along each other are not
 *    reported — or a corner of one ring falls strictly inside the other ring
 *    (ray casting, with points *on* the boundary deliberately counted as
 *    outside). A shared edge, a shared corner or a boundary resting exactly on
 *    its neighbour's is not an overlap, and must not become one through float
 *    noise: GPS fixes differ by metres between two walks of the same peg.
 * 3. **How much?** Three cases, each as exact as it can honestly be:
 *    - One ring holds the other with no sides crossing (either shape, convex
 *      or not): the intersection is simply the inner ring, so the smaller of
 *      the two areas is returned.
 *    - Both rings convex and their sides cross: Sutherland–Hodgman clipping —
 *      the subject is cut by each half-plane of the neighbour in turn and the
 *      surviving polygon measured with the shoelace formula. Exact.
 *    - Anything else — a concave ring whose sides cross — has no area figure
 *      this file will vouch for. Sutherland–Hodgman answers only convex clip
 *      polygons; the exact algorithms that handle concave ones (Weiler–
 *      Atherton, Greiner–Hormann) are hundreds of lines of degenerate-case
 *      handling, and a wrong figure here is worse than no figure. So the
 *      overlap is reported with `areaSqm = null` and the UI says so.
 *
 * The one shape class this check does not certify is a ring that crosses
 * *itself*. [PolygonMath.selfCrossing] already catches those at entry, and a
 * self-crossed ring has no honest interior to clip, so any overlap involving
 * one is reported without an area — the crossing itself is still detected,
 * because sides crossing sides survives any amount of self-inflicted disorder.
 *
 * Two rings that are exactly identical are a special silence: every corner of
 * one lies *on* the other's boundary rather than strictly inside it, and no
 * side properly crosses, so only the both-convex path below notices them — it
 * clips and measures the full area. Identical concave rings slip through
 * unheard, which is accepted: a duplicate entry is already caught by the
 * save-time duplicate check, and two parcels recorded with the exact same
 * concave ring, to the last decimal, twice, is a smaller everyday risk than a
 * warning that cannot decide.
 *
 * Everything below this header is pure and deterministic: degrees in, metres
 * out, no clock, no locale, no Android. The 1 m² floor ([MIN_OVERLAP_SQM])
 * exists because two parcels that share a peg or an edge produce clip
 * polygons a hair wide from accumulated rounding, and a warning of "0.0004
 * m²" would be noise the farmer has to dismiss forever.
 */
object PolygonOverlap {

    /**
     * Intersections smaller than this many square metres are treated as no
     * overlap at all. One square metre is well under the difference two GPS
     * walks of the same boundary produce, and no farm decision turns on less.
     */
    const val MIN_OVERLAP_SQM = 1.0

    /**
     * Whether the two rings share any ground. Shared edges and shared corners
     * do not count — that is two parcels standing next to each other, which is
     * exactly how parcels are recorded.
     */
    fun intersects(a: List<GeoPoint>, b: List<GeoPoint>): Boolean = evaluate(a, b).intersects

    /**
     * The shared ground in m², when the two rings overlap.
     *
     * `0.0` when they do not overlap at all; `null` when they do but the area
     * is beyond this file's honesty — a concave ring among them whose sides
     * cross, or a self-crossed ring. See the class header for the case table.
     */
    fun overlapAreaSqm(a: List<GeoPoint>, b: List<GeoPoint>): Double? = evaluate(a, b).let {
        if (it.intersects) it.areaSqm else 0.0
    }

    /**
     * The stored parcels whose boundary crosses [subject], with the shared
     * area where it is computable. Candidates with fewer than three corners
     * are skipped — a ring that cannot enclose anything cannot overlap — and
     * overlaps under [MIN_OVERLAP_SQM] are dropped as the rounding noise of
     * neighbours that share an edge or a peg.
     */
    fun findOverlaps(subject: List<GeoPoint>, others: List<ParcelOutline>): List<ParcelOverlapHit> = others.mapNotNull { other ->
        val verdict = evaluate(subject, other.corners)
        when {
            !verdict.intersects -> null
            verdict.areaSqm == null -> ParcelOverlapHit(other.id, other.name, null)
            verdict.areaSqm < MIN_OVERLAP_SQM -> null
            else -> ParcelOverlapHit(other.id, other.name, verdict.areaSqm)
        }
    }

    /** Verdict of one pairwise check: do they meet, and by how much if known. */
    private data class Verdict(val intersects: Boolean, val areaSqm: Double?) {
        companion object {
            val NO = Verdict(false, null)
        }
    }

    private fun evaluate(a: List<GeoPoint>, b: List<GeoPoint>): Verdict {
        val origin = a.firstOrNull() ?: return Verdict.NO
        val ra = toPlanar(a, origin) ?: return Verdict.NO
        // Around the SAME origin — projecting each ring into its own local
        // frame would make two parcels a district apart land in the same few
        // metres and see overlaps that are not there.
        val rb = toPlanar(b, origin) ?: return Verdict.NO
        if (minOf(ra.maxX, rb.maxX) < maxOf(ra.minX, rb.minX) ||
            minOf(ra.maxY, rb.maxY) < maxOf(ra.minY, rb.minY)
        ) {
            // Bounding boxes apart: no projection subtlety can close a gap this
            // size, and this is the test that keeps the check cheap while the
            // user drags a corner around a map.
            return Verdict.NO
        }

        val cross = edgesCross(ra, rb)
        val contained = containsVertex(ra, rb) || containsVertex(rb, ra)
        if (!cross && !contained) {
            // Nothing strict was found, but two convex rings that merely touch
            // or sit exactly one inside the other with shared edges also pass
            // both strict tests — every shared point lies ON a boundary. The
            // clip decides: identical or edge-sharing containment yields the
            // inner ring's area, a shared edge yields a sliver under the
            // epsilon, and both answers are then honest.
            if (isConvex(ra) && isConvex(rb)) {
                val area = clipArea(ra, rb)
                return if (area >= MIN_OVERLAP_SQM) Verdict(true, area) else Verdict.NO
            }
            return Verdict.NO
        }

        // A crossing or a corner inside is an overlap; the only question left
        // is whether its size can be stated.
        if (PolygonMath.selfCrossing(a) != null || PolygonMath.selfCrossing(b) != null) {
            return Verdict(true, null)
        }
        val area = when {
            // One ring holds the other and no sides cross: the intersection is
            // the inner ring, whatever its shape.
            !cross && contained -> min(planarArea(ra), planarArea(rb))
            isConvex(ra) && isConvex(rb) -> clipArea(ra, rb)
            // Concave and crossing: no figure this file will vouch for.
            else -> null
        }
        return Verdict(true, area)
    }

    // ------------------------------------------------------------------
    // The planar model
    //
    // Degrees are a bad unit for geometry arithmetic; metres around the
    // subject's first corner are the same local flat-earth projection
    // PolygonMath.selfCrossing already uses, for the same reasons. Over the
    // few kilometres a district spans the distortion is orders of magnitude
    // below the GPS noise in the corners, and a crossing or a containment is
    // a topological fact that survives any projection this local. Both rings
    // are projected with the SAME origin and scale, which is what makes their
    // coordinates comparable — a ring projected around its own corner would
    // land in a different plane.
    // ------------------------------------------------------------------

    private const val EARTH_RADIUS_M = 6371000.0

    /** Tolerance for "lies on this segment", in squared metres of cross product. */
    private const val ON_EDGE_EPSILON = 1e-6

    private class PlanarRing(val xs: DoubleArray, val ys: DoubleArray) {
        val size: Int = xs.size
        val minX: Double = xs.min()
        val maxX: Double = xs.max()
        val minY: Double = ys.min()
        val maxY: Double = ys.max()
    }

    /** Flat metres of [points] measured from [origin], or null for a ring too short to enclose anything. */
    private fun toPlanar(points: List<GeoPoint>, origin: GeoPoint): PlanarRing? {
        if (points.size < 3) return null
        val metresPerDegree = EARTH_RADIUS_M * Math.PI / 180.0
        val metresPerDegreeLon = metresPerDegree * cos(Math.toRadians(origin.latitude))
        val xs = DoubleArray(points.size) { (points[it].longitude - origin.longitude) * metresPerDegreeLon }
        val ys = DoubleArray(points.size) { (points[it].latitude - origin.latitude) * metresPerDegree }
        return PlanarRing(xs, ys)
    }

    /** Signed area of a planar ring; the sign says which way it is wound. */
    private fun signedArea(ring: PlanarRing): Double {
        var total = 0.0
        for (i in 0 until ring.size) {
            val j = (i + 1) % ring.size
            total += ring.xs[i] * ring.ys[j] - ring.xs[j] * ring.ys[i]
        }
        return total / 2.0
    }

    private fun planarArea(ring: PlanarRing): Double = abs(signedArea(ring))

    /** Which side of the line through (x1,y1)-(x2,y2) the point (px,py) falls on. */
    private fun side(x1: Double, y1: Double, x2: Double, y2: Double, px: Double, py: Double): Double =
        (x2 - x1) * (py - y1) - (y2 - y1) * (px - x1)

    // ------------------------------------------------------------------
    // Meeting tests
    // ------------------------------------------------------------------

    /**
     * Whether any side of one ring properly crosses a side of the other.
     *
     * Strict, exactly as [PolygonMath.selfCrossing]'s test is strict: a zero
     * orientation — an endpoint resting on the other side, two sides lying
     * along each other — is a touch, not a crossing, and every one of those
     * comes from parcels that share a peg or an edge.
     */
    private fun edgesCross(a: PlanarRing, b: PlanarRing): Boolean {
        for (i in 0 until a.size) {
            val iNext = (i + 1) % a.size
            for (j in 0 until b.size) {
                val jNext = (j + 1) % b.size
                val d1 = side(b.xs[j], b.ys[j], b.xs[jNext], b.ys[jNext], a.xs[i], a.ys[i])
                val d2 = side(b.xs[j], b.ys[j], b.xs[jNext], b.ys[jNext], a.xs[iNext], a.ys[iNext])
                if (d1 == 0.0 || d2 == 0.0) continue
                if ((d1 > 0.0) != (d2 > 0.0)) {
                    // A's side straddles B's line; now the reverse, or the
                    // crossing missed B's side entirely.
                    val d3 = side(a.xs[i], a.ys[i], a.xs[iNext], a.ys[iNext], b.xs[j], b.ys[j])
                    val d4 = side(a.xs[i], a.ys[i], a.xs[iNext], a.ys[iNext], b.xs[jNext], b.ys[jNext])
                    if (d3 != 0.0 && d4 != 0.0 && (d3 > 0.0) != (d4 > 0.0)) return true
                }
            }
        }
        return false
    }

    /**
     * Whether any corner of [inner] falls strictly inside [outer].
     *
     * A corner exactly on the boundary is outside for this purpose: parcels
     * that share a peg or an edge must not read as containing each other.
     */
    private fun containsVertex(inner: PlanarRing, outer: PlanarRing): Boolean {
        for (i in 0 until inner.size) {
            if (strictlyInside(outer, inner.xs[i], inner.ys[i])) return true
        }
        return false
    }

    private fun strictlyInside(ring: PlanarRing, px: Double, py: Double): Boolean {
        if (px < ring.minX || px > ring.maxX || py < ring.minY || py > ring.maxY) return false
        // On the boundary is not inside, and is decided first: the ray cast
        // below would otherwise answer the question by the accident of which
        // way its comparisons round.
        for (i in 0 until ring.size) {
            val j = (i + 1) % ring.size
            val d = side(ring.xs[i], ring.ys[i], ring.xs[j], ring.ys[j], px, py)
            if (abs(d) <= ON_EDGE_EPSILON &&
                px >= minOf(ring.xs[i], ring.xs[j]) &&
                px <= maxOf(ring.xs[i], ring.xs[j]) &&
                py >= minOf(ring.ys[i], ring.ys[j]) &&
                py <= maxOf(ring.ys[i], ring.ys[j])
            ) {
                return false
            }
        }
        var inside = false
        var j = ring.size - 1
        for (i in 0 until ring.size) {
            if ((ring.ys[i] > py) != (ring.ys[j] > py)) {
                val xAtY = (ring.xs[j] - ring.xs[i]) * (py - ring.ys[i]) / (ring.ys[j] - ring.ys[i]) + ring.xs[i]
                if (px < xAtY) inside = !inside
            }
            j = i
        }
        return inside
    }

    /** True when the ring turns the same way at every corner — a convex outline, collinear corners allowed. */
    private fun isConvex(ring: PlanarRing): Boolean {
        var seenPositive = false
        var seenNegative = false
        for (i in 0 until ring.size) {
            val prevIndex = (i + ring.size - 1) % ring.size
            val nextIndex = (i + 1) % ring.size
            val turn = side(ring.xs[prevIndex], ring.ys[prevIndex], ring.xs[i], ring.ys[i], ring.xs[nextIndex], ring.ys[nextIndex])
            if (turn > 0.0) seenPositive = true
            if (turn < 0.0) seenNegative = true
        }
        return !(seenPositive && seenNegative)
    }

    // ------------------------------------------------------------------
    // The area
    // ------------------------------------------------------------------

    /**
     * Area of the piece of [subject] that survives being cut by every
     * half-plane of [clip], in m².
     *
     * Sutherland–Hodgman, iterated over the clip ring's edges. The clip ring
     * must be convex — the caller guarantees it — and is wound to
     * counter-clockwise first so "inside" is consistently the left of each
     * edge, whichever way the corners were recorded. Points exactly on the
     * clip line count as inside, which is what makes identical rings clip to
     * themselves and edge-sharing rings clip to a zero-area sliver the
     * epsilon then discards.
     */
    private fun clipArea(subject: PlanarRing, unWound: PlanarRing): Double {
        // Wound CCW first, so "inside" is consistently the left of each edge,
        // whichever way the corners were recorded.
        val clip = counterClockwise(unWound)
        var px = DoubleArray(subject.size) { subject.xs[it] }
        var py = DoubleArray(subject.size) { subject.ys[it] }

        for (i in 0 until clip.size) {
            if (px.isEmpty()) return 0.0
            val j = (i + 1) % clip.size
            val ax = clip.xs[i]
            val ay = clip.ys[i]
            val bx = clip.xs[j]
            val by = clip.ys[j]

            val inside = DoubleArray(px.size) { side(ax, ay, bx, by, px[it], py[it]) }
            val outX = ArrayList<Double>(px.size)
            val outY = ArrayList<Double>(px.size)
            for (k in 0 until px.size) {
                val cur = k
                val prev = (k + px.size - 1) % px.size
                val curIn = inside[cur] >= 0.0
                val prevIn = inside[prev] >= 0.0
                if (curIn) {
                    if (!prevIn) {
                        val t = inside[prev] / (inside[prev] - inside[cur])
                        outX.add(px[prev] + t * (px[cur] - px[prev]))
                        outY.add(py[prev] + t * (py[cur] - py[prev]))
                    }
                    outX.add(px[cur])
                    outY.add(py[cur])
                } else if (prevIn) {
                    val t = inside[prev] / (inside[prev] - inside[cur])
                    outX.add(px[prev] + t * (px[cur] - px[prev]))
                    outY.add(py[prev] + t * (py[cur] - py[prev]))
                }
            }
            px = outX.toDoubleArray()
            py = outY.toDoubleArray()
        }

        if (px.size < 3) return 0.0
        var total = 0.0
        for (i in 0 until px.size) {
            val j = (i + 1) % px.size
            total += px[i] * py[j] - px[j] * py[i]
        }
        return abs(total / 2.0)
    }

    /** Winds the ring counter-clockwise, so half-plane tests face a consistent inside. */
    private fun counterClockwise(ring: PlanarRing): PlanarRing {
        if (signedArea(ring) >= 0.0) return ring
        return PlanarRing(
            DoubleArray(ring.size) { ring.xs[ring.size - 1 - it] },
            DoubleArray(ring.size) { ring.ys[ring.size - 1 - it] }
        )
    }
}
