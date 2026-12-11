package com.landpoint.app.data

import android.content.Context
import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Matrix
import androidx.ink.rendering.android.canvas.CanvasStrokeRenderer
import androidx.ink.strokes.Stroke
import java.io.File
import java.util.UUID
import kotlin.math.max
import kotlin.math.min
import kotlin.math.roundToInt
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

/**
 * Where a signed boundary agreement goes once the finger leaves the glass.
 *
 * The sketch is rasterised to a PNG and stored in the same app-private
 * `images/` directory the camera photos use, and recorded as a photo row
 * whose caption is [CAPTION] — a photo-type asset with a distinct flag, in
 * other words, rather than a new entity with its own table, export schema
 * version and migration. That choice buys the whole pipeline for free: the
 * sketch is deleted with its parcel, swept with the purge, carried by the
 * zip backup, linked back on restore and thumbnailed by the detail screen
 * exactly as a photo is, because to everything downstream it *is* one.
 *
 * A JPEG would have rounded the anti-aliased stroke edges into muddy
 * halos; the sketch is line art on flat paper-white, which is PNG's home
 * ground, so it is stored as `.png` — the extension is cosmetic (files are
 * only ever opened through their recorded path), but a PNG keeps what the
 * signer drew legible when it is zoomed later.
 */
class AgreementStore(private val context: Context) {

    private val dir: File
        get() = File(context.filesDir, "images").apply { if (!exists()) mkdirs() }

    /**
     * Renders [strokes] onto a white page, stores the PNG, and returns its
     * path. Returns null when nothing could be written — a failed save must
     * cost the sketch, never the record it belongs to, so failures surface
     * as null exactly as [PhotoStore]'s do.
     */
    suspend fun persist(landId: String, strokes: List<Stroke>): String? = withContext(Dispatchers.IO) {
        if (strokes.isEmpty()) return@withContext null
        val bitmap = renderToBitmap(strokes) ?: return@withContext null
        val target = File(dir, "agreement_${UUID.randomUUID()}.png")
        runCatching {
            target.outputStream().use { out ->
                bitmap.compress(Bitmap.CompressFormat.PNG, 100, out)
            }
            storedOrSwept(target)
        }.getOrElse {
            // A copy that ran out of disk leaves a half-written file
            // behind; left in place it would show up as a corrupt
            // thumbnail forever.
            target.delete()
            null
        }
    }

    /**
     * Moves an already-rendered sheet into permanent storage — the same
     * contract as [persist] for a PNG another path produced. Split from the
     * rasterising method so the file discipline (non-empty check, sweep on
     * failure) is one piece of code with one set of tests, whatever wrote
     * the bytes.
     */
    suspend fun persistFile(landId: String, source: File): String? = withContext(Dispatchers.IO) {
        if (!source.exists() || source.length() == 0L) return@withContext null
        val target = File(dir, "agreement_${UUID.randomUUID()}.png")
        runCatching {
            source.copyTo(target, overwrite = true)
            source.delete()
            storedOrSwept(target)
        }.getOrElse {
            target.delete()
            null
        }
    }

    /** A stored path, or null when the file came out empty and was swept. */
    private fun storedOrSwept(target: File): String? = if (target.length() == 0L) {
        target.delete()
        null
    } else {
        target.absolutePath
    }

    /**
     * The caption that marks a photo row as a signed agreement. Never
     * localised: it is a stable discriminator read back by
     * [isAgreementCaption], not text shown to the user (the screen says
     * what the asset is in the locale the user is reading).
     */
    companion object {
        const val AGREEMENT_CAPTION = "\u200bagreement-sketch"

        /** The caption that marks a photo row as an agreement sketch. */
        fun isAgreementCaption(caption: String): Boolean = caption == AGREEMENT_CAPTION

        /** Blank paper around the drawing, in pixels. */
        private const val PADDING_PX = 24f

        /** White, fully opaque: the page the signature sits on. */
        private const val BACKGROUND_COLOR = 0xFFFFFFFF.toInt()
    }

    /**
     * Draws the finished strokes into a bitmap sized to their own bounds, so
     * the PNG is as big as the signature and no bigger — a paragraph of
     * whitespace around two initials would only blur and bloat it.
     *
     * Pure-JVM maths decides the bounds and the scale; the one Android call
     * is the rasterisation itself, which has no substitute. Ink inputs are
     * in stroke space, which here is canvas pixels, so the stroke-to-screen
     * matrix is the identity apart from the translation that recentres the
     * drawing into the page — and [CanvasStrokeRenderer.draw] applies the
     * translation through the matrix it is handed.
     */
    internal fun renderToBitmap(strokes: List<Stroke>): Bitmap? {
        if (strokes.isEmpty()) return null

        // Input-space bounds across every stroke, read back through the
        // batch's own getter — the batch is the compacted form ink keeps, so
        // `stroke.inputs[index]` is the cheapest true position. (The mesh
        // bounds would need one BoxAccumulator per stroke; the input bounds
        // are the geometry the signature covers, and the padding below stands
        // in for the brush width.)
        var minX = Float.MAX_VALUE
        var minY = Float.MAX_VALUE
        var maxX = -Float.MAX_VALUE
        var maxY = -Float.MAX_VALUE
        for (stroke in strokes) {
            val inputs = stroke.inputs
            for (index in 0 until inputs.size) {
                val input = inputs[index]
                minX = min(minX, input.x)
                minY = min(minY, input.y)
                maxX = max(maxX, input.x)
                maxY = max(maxY, input.y)
            }
        }
        if (minX > maxX || minY > maxY) return null

        val width = (maxX - minX + PADDING_PX * 2).roundToInt().coerceAtLeast(1)
        val height = (maxY - minY + PADDING_PX * 2).roundToInt().coerceAtLeast(1)

        val bitmap = Bitmap.createBitmap(width, height, Bitmap.Config.ARGB_8888)
        val canvas = Canvas(bitmap)
        canvas.drawColor(BACKGROUND_COLOR)

        val renderer = CanvasStrokeRenderer.create()
        // Ink draws in stroke space; the page starts at its own (0, 0), so
        // the strokes are translated by the padding minus the drawing's own
        // top-left corner.
        val matrix = Matrix()
        matrix.setTranslate(PADDING_PX - minX, PADDING_PX - minY)
        for (stroke in strokes) {
            renderer.draw(canvas, stroke, matrix)
        }
        return bitmap
    }
}
