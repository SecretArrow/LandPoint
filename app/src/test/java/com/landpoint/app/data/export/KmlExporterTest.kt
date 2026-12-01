package com.landpoint.app.data.export

import com.landpoint.app.data.model.GeometryCodec
import com.landpoint.app.data.model.GeometryType
import com.landpoint.app.data.model.Land
import com.landpoint.app.util.GeoPoint
import java.io.ByteArrayInputStream
import java.util.Locale
import java.util.zip.ZipInputStream
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class KmlExporterTest {

    private val disclaimer = "Not a legal survey document."

    private val ring = listOf(
        GeoPoint(-6.914744, 107.609810),
        GeoPoint(-6.915744, 107.609810),
        GeoPoint(-6.915744, 107.610810)
    )

    private fun land(
        name: String = "Kebun Utara",
        polygon: Boolean = false,
        description: String = "Sawah",
        notes: String = "",
        status: String = "aktif"
    ) = Land(
        id = "id-1",
        name = name,
        description = description,
        notes = notes,
        latitude = -6.914744,
        longitude = 107.609810,
        altitude = 768.0,
        accuracy = 4.2f,
        address = "Bandung",
        parcelNumber = "12.34",
        areaSqm = 1234.0,
        geometryType = if (polygon) GeometryType.POLYGON else GeometryType.POINT,
        geometryJson = if (polygon) GeometryCodec.encode(ring) else null,
        status = status,
        createdAt = 1_754_700_000_000L,
        updatedAt = 1_754_700_000_000L,
        photos = emptyList()
    )

    @After
    fun tearDown() {
        Locale.setDefault(Locale.US)
    }

    @Test
    fun `polygon land becomes a single placemark with a closed ring`() {
        val kml = KmlExporter.toKml(listOf(land(polygon = true)), disclaimer)

        assertEquals(1, Regex("<Placemark>").findAll(kml).count())
        assertTrue(kml.contains("<Polygon><outerBoundaryIs><LinearRing><coordinates>"))
        // KML writes lon,lat — the reverse of the app's stored order — and the
        // first corner returns as the last point to close the ring, so it must
        // appear twice.
        assertTrue(Regex("107\\.60981,-6\\.914744").findAll(kml).count() >= 2)
        assertFalse(kml.contains("<Point>"))
    }

    @Test
    fun `point only land becomes a point placemark with altitude`() {
        val kml = KmlExporter.toKml(listOf(land()), disclaimer)

        assertEquals(1, Regex("<Placemark>").findAll(kml).count())
        assertTrue(
            kml.contains("<Point><coordinates>107.60981,-6.914744,768.0</coordinates></Point>")
        )
        assertFalse(kml.contains("<Polygon>"))
    }

    @Test
    fun `every parcel becomes exactly one placemark`() {
        val lands = listOf(
            land(name = "Satu", polygon = true),
            land(name = "Dua"),
            land(name = "Tiga")
        )
        val kml = KmlExporter.toKml(lands, disclaimer)

        assertEquals(3, Regex("<Placemark>").findAll(kml).count())
        assertTrue(kml.contains("<name>Satu</name>"))
        assertTrue(kml.contains("<name>Dua</name>"))
        assertTrue(kml.contains("<name>Tiga</name>"))
    }

    /**
     * The description balloon carries the same free-text fields the CSV columns
     * do, in the same order the format promises: description, area in m²,
     * status (as the stored key, like the CSV), then notes, with the disclaimer
     * riding along last like every other geo export.
     */
    @Test
    fun `description carries the csv free-text fields`() {
        val kml = KmlExporter.toKml(
            listOf(land(notes = "Dekat jalan", status = "sengketa")),
            disclaimer
        )

        assertTrue(
            kml.contains(
                "<description>Sawah — 1234 m² — sengketa — Dekat jalan — " +
                    "Not a legal survey document.</description>"
            )
        )
    }

    @Test
    fun `kml uses lon lat order and keeps the disclaimer`() {
        val kml = KmlExporter.toKml(listOf(land()), disclaimer)

        assertTrue(kml.contains("<coordinates>107.60981,-6.914744,768.0</coordinates>"))
        assertTrue(kml.contains(disclaimer))
        assertTrue(kml.contains("</kml>"))
    }

    /**
     * The regression this format family shares with the GPX suite: under an
     * Indonesian locale a format-based implementation writes "-6,914744" and
     * every Earth import refuses the file. Nothing in the output may contain a
     * decimal comma.
     */
    @Test
    fun `indonesian locale does not produce comma decimals`() {
        Locale.setDefault(Locale.forLanguageTag("in-ID"))

        val kml = KmlExporter.toKml(listOf(land(polygon = true)), disclaimer)

        assertFalse(kml.contains("-6,9"))
        assertTrue(kml.contains("-6.914744"))
    }

    @Test
    fun `names and descriptions escape every xml special`() {
        val kml = KmlExporter.toKml(
            listOf(land(name = "Tanah <A> & \"B\"", notes = "Tanah & sawah")),
            disclaimer
        )

        assertTrue(kml.contains("<name>Tanah &lt;A&gt; &amp; &quot;B&quot;</name>"))
        assertTrue(kml.contains("Tanah &amp; sawah"))
        // Nothing raw survives inside an element.
        assertFalse(kml.contains("<name>Tanah <A>"))
    }

    /**
     * Determinism is the format's contract with this test suite: the body holds
     * no timestamps, so two exports of the same parcels are byte-identical and
     * every other assertion here can match exact strings.
     */
    @Test
    fun `document body carries no timestamps and repeats identically`() {
        val lands = listOf(land(polygon = true), land(name = "Warung"))
        val kml = KmlExporter.toKml(lands, disclaimer)

        assertFalse(kml.contains("<TimeStamp"))
        assertFalse(kml.contains("<when>"))
        assertEquals(kml, KmlExporter.toKml(lands, disclaimer))
    }

    @Test
    fun `kmz holds the kml document under doc kml`() {
        val lands = listOf(land(polygon = true), land(name = "Warung"))
        val zipBytes = KmlExporter.toKmz(lands, disclaimer)

        ZipInputStream(ByteArrayInputStream(zipBytes)).use { zip ->
            val entry = zip.nextEntry
            assertEquals("doc.kml", entry!!.name)
            val content = zip.readBytes().toString(Charsets.UTF_8)
            // The archive holds exactly the document the .kml export writes —
            // the two formats must never drift apart.
            assertEquals(KmlExporter.toKml(lands, disclaimer), content)
            assertTrue(content.startsWith("<?xml version=\"1.0\" encoding=\"UTF-8\"?>"))
            assertEquals(null, zip.nextEntry)
        }
        // The zip entry's clock is pinned, so even the archive bytes repeat.
        assertTrue(zipBytes.contentEquals(KmlExporter.toKmz(lands, disclaimer)))
    }
}
