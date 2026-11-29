package com.landpoint.app.data.export

import com.landpoint.app.data.model.Land
import java.io.ByteArrayOutputStream
import java.util.zip.ZipEntry
import java.util.zip.ZipOutputStream

/**
 * Builds the KML 2.2 document — and its zipped KMZ form — from stored lands.
 *
 * Pure string building with no Android dependency, so the output format is unit
 * testable — which matters more here than elsewhere, because these files are
 * read by other people's software (Google Earth first among them) and a
 * malformed tag is silent until someone else's importer rejects it.
 *
 * One parcel is one `<Placemark>`: a parcel with a stored boundary becomes a
 * `<Polygon>` over its corners, a point-only parcel becomes a `<Point>`. Writing
 * a polygon parcel as a pin plus a shape made Earth list one record as two
 * features in its sidebar, so the geometry picks the single element instead.
 *
 * The document body carries no timestamps at all: two exports of the same
 * parcels are byte-identical, which keeps diffs between exported files
 * meaningful and the format tests honest.
 *
 * Coordinates go through [num], never `String.format`: the app ships an
 * Indonesian locale, and a comma decimal separator would produce a file that
 * every Earth import refuses. KML orders them lon,lat[,alt] — the opposite of
 * the lat,lon order used everywhere else in the app.
 */
object KmlExporter {

    /** The entry name every KML-reading tool looks for inside a KMZ. */
    private const val KMZ_ENTRY = "doc.kml"

    /** Locale-independent by construction — [Double.toString] always uses a dot. */
    private fun num(value: Double): String = value.toString()

    private fun esc(text: String): String = buildString(text.length) {
        text.forEach { c ->
            when (c) {
                '&' -> append("&amp;")
                '<' -> append("&lt;")
                '>' -> append("&gt;")
                '"' -> append("&quot;")
                '\'' -> append("&apos;")
                else -> append(c)
            }
        }
    }

    /**
     * The free-text fields the CSV export carries, joined for Earth's
     * description balloon: description, area in m², status, then notes when
     * present. The status travels as the stored key ("aktif", "sengketa", …) —
     * exactly the value the CSV column holds — so the file reads the same in
     * every locale. The disclaimer rides along last, like it does in every geo
     * export: a file opened months later has none of the app's on-screen
     * context, so the "not a legal survey" note has to travel with the data.
     */
    private fun describe(land: Land, disclaimer: String): String {
        val parts = buildList {
            land.description.takeIf { it.isNotBlank() }?.let { add(it) }
            land.areaSqm?.let { add("${it.toLong()} m²") }
            add(land.status)
            land.notes.takeIf { it.isNotBlank() }?.let { add(it) }
            add(disclaimer)
        }
        return parts.joinToString(" — ")
    }

    fun toKml(lands: List<Land>, disclaimer: String): String = buildString {
        append("<?xml version=\"1.0\" encoding=\"UTF-8\"?>\n")
        append("<kml xmlns=\"http://www.opengis.net/kml/2.2\">\n")
        append("  <Document>\n")
        append("    <name>LandPoint</name>\n")
        append("    <description>").append(esc(disclaimer)).append("</description>\n")
        append("    <Style id=\"landpoint-boundary\">\n")
        append("      <LineStyle><color>ff2b8c2b</color><width>3</width></LineStyle>\n")
        append("      <PolyStyle><color>402b8c2b</color></PolyStyle>\n")
        append("    </Style>\n")

        lands.forEach { land ->
            append("    <Placemark>\n")
            append("      <name>").append(esc(land.name)).append("</name>\n")
            append("      <description>")
            append(esc(describe(land, disclaimer)))
            append("</description>\n")

            val ring = land.boundary
            if (land.isPolygon && ring.size >= 3) {
                append("      <styleUrl>#landpoint-boundary</styleUrl>\n")
                append("      <Polygon><outerBoundaryIs><LinearRing><coordinates>\n")
                // A LinearRing must repeat its first point as the last one, and
                // corners carry no altitude of their own — only the parcel's
                // own pin position does — so each corner is written lon,lat.
                (ring + ring.first()).forEach { point ->
                    append("        ")
                    append(num(point.longitude)).append(',').append(num(point.latitude))
                    append('\n')
                }
                append("      </coordinates></LinearRing></outerBoundaryIs></Polygon>\n")
            } else {
                // Point-only parcel (or a boundary too degenerate to be a ring):
                // the pin position carries the parcel, altitude appended when known.
                append("      <Point><coordinates>")
                append(num(land.longitude)).append(',').append(num(land.latitude))
                land.altitude?.let { append(',').append(num(it)) }
                append("</coordinates></Point>\n")
            }
            append("    </Placemark>\n")
        }

        append("  </Document>\n")
        append("</kml>\n")
    }

    /**
     * The same document [toKml] builds, zipped as a KMZ — the archive form
     * Google Earth itself saves — with the KML stored under the entry name
     * every reader looks for. The entry's clock is pinned to a fixed value so
     * two exports of the same parcels are byte-identical archives, not just
     * byte-identical documents; otherwise `ZipOutputStream` would stamp "now"
     * into every file and no two exports would ever compare equal.
     */
    fun toKmz(lands: List<Land>, disclaimer: String): ByteArray {
        val bytes = ByteArrayOutputStream()
        ZipOutputStream(bytes).use { zip ->
            val entry = ZipEntry(KMZ_ENTRY)
            entry.time = 0L
            zip.putNextEntry(entry)
            zip.write(toKml(lands, disclaimer).toByteArray(Charsets.UTF_8))
            zip.closeEntry()
        }
        return bytes.toByteArray()
    }
}
