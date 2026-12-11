package com.landpoint.app.data

import android.content.Context
import androidx.test.core.app.ApplicationProvider
import java.io.File
import kotlinx.coroutines.test.runTest
import org.junit.After
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner

/**
 * The sketch store's own promises: the PNG lands beside the photos with the
 * caption that marks it as an agreement, and a failure costs the file, not
 * the record it was attached to.
 *
 * The rasteriser itself takes real ink `Stroke` objects, whose geometry
 * lives in the library's native code — Android-ABI natives only, which
 * Robolectric on the JVM cannot load — so the stroke-fuelled path is
 * exercised on the device by the Maestro flow instead, and what is pinned
 * here is everything around it: the caption discriminator every photo
 * row round-trips through, and the file-writing discipline the failure
 * paths depend on, driven by a stand-in writer (the PNG bytes the store
 * would have compressed are written by hand).
 */
@RunWith(RobolectricTestRunner::class)
class AgreementStoreTest {

    private lateinit var context: Context
    private lateinit var store: AgreementStore

    private val imagesDir: File get() = File(context.filesDir, "images")

    @Before
    fun setUp() {
        context = ApplicationProvider.getApplicationContext()
        store = AgreementStore(context)
    }

    @After
    fun tearDown() {
        imagesDir.setWritable(true)
        imagesDir.deleteRecursively()
    }

    @Test
    fun `the agreement caption is a stable discriminator`() {
        assertTrue(AgreementStore.isAgreementCaption(AgreementStore.AGREEMENT_CAPTION))
        assertFalse("an ordinary photo caption is not an agreement", AgreementStore.isAgreementCaption(""))
        assertFalse(AgreementStore.isAgreementCaption("boundary marker on the north side"))
    }

    @Test
    fun `nothing drawn persists nothing`() = runTest {
        assertNull(store.persist("land-1", emptyList()))
    }

    @Test
    fun `a written sheet lands in the images directory as a png`() = runTest {
        val png = File(context.cacheDir, "sheet.png").apply { writeBytes(PNG_HEADER) }

        val stored = store.persistFile("land-1", png)

        assertNotNull("a written sheet must be stored", stored)
        val file = File(stored!!)
        assertTrue(file.exists())
        assertTrue(file.name.startsWith("agreement_"))
        assertTrue("PNG, not the photo pipeline's JPEG", file.name.endsWith(".png"))
        assertTrue(
            "next to the parcel's photos, in app-private storage",
            file.absolutePath.startsWith(imagesDir.absolutePath)
        )
        assertFalse("the staged copy must not be left behind", png.exists())
    }

    @Test
    fun `an empty sheet is rejected`() = runTest {
        val empty = File(context.cacheDir, "empty.png").apply { createNewFile() }

        assertNull(store.persistFile("land-1", empty))
    }

    @Test
    fun `a failed write leaves no partial file behind`() = runTest {
        val source = File(context.cacheDir, "sheet.png").apply { writeBytes(PNG_HEADER) }
        imagesDir.mkdirs()
        assumeWritableToggleWorks()
        imagesDir.setWritable(false)

        assertNull("a failed write must be reported as null", store.persistFile("land-1", source))

        imagesDir.setWritable(true)
        val leftovers = imagesDir.listFiles()?.filter { it.name.startsWith("agreement_") }.orEmpty()
        assertTrue("Expected no partial sheets, found $leftovers", leftovers.isEmpty())
    }

    /**
     * Running as root ignores the permission bit, which would make the
     * failure test silently prove nothing. Fail loudly rather than pass
     * vacuously. (Same guard as PhotoStoreTest.)
     */
    private fun assumeWritableToggleWorks() {
        val probe = File(imagesDir, "probe")
        imagesDir.setWritable(false)
        val blocked = runCatching { probe.writeText("x") }.isFailure
        imagesDir.setWritable(true)
        probe.delete()
        assertTrue(
            "This environment ignores the read-only bit, so the disk-full test would be vacuous",
            blocked
        )
    }

    private companion object {
        /** Eight bytes is enough for the store's non-empty check. */
        val PNG_HEADER = byteArrayOf(0x89.toByte(), 0x50, 0x4E, 0x47, 0x0D, 0x0A, 0x1A, 0x0A)
    }
}
