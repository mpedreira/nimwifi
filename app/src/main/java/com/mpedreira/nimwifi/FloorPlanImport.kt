package com.mpedreira.nimwifi

import android.content.Context
import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.graphics.pdf.PdfRenderer
import android.net.Uri
import android.os.ParcelFileDescriptor
import android.provider.OpenableColumns
import java.io.File
import java.io.IOException
import kotlin.math.max

/** Why a file offered as a floor plan could not be turned into an image. */
class FloorPlanImportException(val reason: Reason, cause: Throwable? = null) : Exception(reason.name, cause) {
    enum class Reason { DWG, DXF_BINARY, EMPTY, PDF_UNREADABLE, DXF_UNREADABLE, TOO_LARGE }
}

/** A PDF or DXF turned into a PNG the rest of the app reads like any other floor-plan image. */
class ConvertedFloorPlan(
    val png: File,
    val format: FloorPlanFormat,
    /** Unit the DXF says its drawing is in (`$INSUNITS`), as a label; null when it does not say. A hint only: the scale is still set by the user. */
    val dxfUnit: String? = null,
    /** DXF entity types left out (text, hatches, dimensions…), by count. */
    val skipped: Map<String, Int> = emptyMap(),
    val truncated: Boolean = false
)

/**
 * PDF and DXF floor plans. They are rasterised once, here, to a PNG in the app's cache, and from then on everything (the new-project form,
 * adding a floor, the scale, the export) treats the plan as the image it is: nothing downstream knows the original was a PDF or a drawing.
 * The scale is never taken from the file: it is set in the survey by marking a distance, as for a photo. AutoCAD's `.dwg` is a closed format
 * and is not supported yet: it is refused with a clear message (save it as DXF or PDF from AutoCAD).
 */
object FloorPlanImport {
    /** Longest side of the image made from a PDF or DXF. */
    const val MAX_SIDE = 4096
    private const val MAX_PIXELS = 16_000_000L
    private const val MAX_SOURCE_BYTES = 150L * 1024 * 1024
    private const val DIRECTORY = "floorplan-import"

    class Source(val file: File, val format: FloorPlanFormat, val pages: Int?)

    /** Copies [uri] into the cache (a PDF needs a seekable file) and says what it is; for a PDF, how many pages. */
    fun open(context: Context, uri: Uri): Source {
        val directory = File(context.cacheDir, DIRECTORY).apply { deleteRecursively(); mkdirs() }
        val source = File(directory, "source")
        val input = context.contentResolver.openInputStream(uri) ?: throw IOException("Cannot open the file")
        try {
            input.use { BoundedIo.copyToFile(it, source, MAX_SOURCE_BYTES, "The file is too large") }
        } catch (e: IllegalArgumentException) {
            throw FloorPlanImportException(FloorPlanImportException.Reason.TOO_LARGE, e)
        }
        val head = source.inputStream().use { s -> ByteArray(512).let { buf -> buf.copyOf(maxOf(0, s.read(buf))) } }
        val format = FloorPlanFormat.detect(displayName(context, uri), head)
        val pages = if (format == FloorPlanFormat.PDF) pageCount(source) else null
        return Source(source, format, pages)
    }

    /** Whether [source] goes through [convert] (a PDF or a DXF, or a CAD file it must refuse); false for an image or something this does not know (the usual path decides). */
    fun needsConversion(source: Source) = source.format in setOf(FloorPlanFormat.PDF, FloorPlanFormat.DXF, FloorPlanFormat.DWG, FloorPlanFormat.DXF_BINARY)

    /** Turns [source] into a PNG. [page] is 0-based and only for a PDF. */
    fun convert(context: Context, source: Source, page: Int = 0): ConvertedFloorPlan = when (source.format) {
        FloorPlanFormat.DWG -> throw FloorPlanImportException(FloorPlanImportException.Reason.DWG)
        FloorPlanFormat.DXF_BINARY -> throw FloorPlanImportException(FloorPlanImportException.Reason.DXF_BINARY)
        FloorPlanFormat.PDF -> renderPdf(context, source.file, page)
        FloorPlanFormat.DXF -> renderDxf(context, source.file)
        else -> throw FloorPlanImportException(FloorPlanImportException.Reason.EMPTY)
    }

    private fun pageCount(file: File): Int = try {
        ParcelFileDescriptor.open(file, ParcelFileDescriptor.MODE_READ_ONLY).use { fd -> PdfRenderer(fd).use { it.pageCount } }
    } catch (e: Exception) { // a password, a damaged file: SecurityException or IOException
        throw FloorPlanImportException(FloorPlanImportException.Reason.PDF_UNREADABLE, e)
    }

    private fun renderPdf(context: Context, file: File, pageIndex: Int): ConvertedFloorPlan {
        try {
            ParcelFileDescriptor.open(file, ParcelFileDescriptor.MODE_READ_ONLY).use { fd ->
                PdfRenderer(fd).use { renderer ->
                    require(renderer.pageCount > 0)
                    renderer.openPage(pageIndex.coerceIn(0, renderer.pageCount - 1)).use { page ->
                        val (w, h) = fit(page.width.toDouble(), page.height.toDouble())
                        val bitmap = Bitmap.createBitmap(w, h, Bitmap.Config.ARGB_8888)
                        try {
                            bitmap.eraseColor(Color.WHITE) // a PDF page has no background of its own
                            page.render(bitmap, null, null, PdfRenderer.Page.RENDER_MODE_FOR_DISPLAY)
                            return ConvertedFloorPlan(writePng(context, bitmap), FloorPlanFormat.PDF)
                        } finally {
                            bitmap.recycle()
                        }
                    }
                }
            }
        } catch (e: FloorPlanImportException) {
            throw e
        } catch (e: Exception) {
            throw FloorPlanImportException(FloorPlanImportException.Reason.PDF_UNREADABLE, e)
        }
    }

    private fun renderDxf(context: Context, file: File): ConvertedFloorPlan {
        val drawing = try {
            file.reader(Charsets.ISO_8859_1).use(DxfParser::parse)
        } catch (e: DxfException) {
            throw FloorPlanImportException(FloorPlanImportException.Reason.DXF_UNREADABLE, e)
        } catch (e: OutOfMemoryError) {
            throw FloorPlanImportException(FloorPlanImportException.Reason.TOO_LARGE)
        }
        val bounds = drawing.robustBounds() ?: throw FloorPlanImportException(FloorPlanImportException.Reason.EMPTY)
        val bw = (bounds[2] - bounds[0]).toDouble()
        val bh = (bounds[3] - bounds[1]).toDouble()
        val (w, h) = fit(bw, bh)
        val scale = w / bw
        val bitmap = Bitmap.createBitmap(w, h, Bitmap.Config.ARGB_8888)
        try {
            bitmap.eraseColor(Color.WHITE)
            val canvas = Canvas(bitmap)
            val paint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
                color = Color.BLACK
                style = Paint.Style.STROKE
                strokeCap = Paint.Cap.ROUND
                strokeWidth = max(1.5f, MAX_SIDE / 2000f)
            }
            drawing.polylines.forEach { p ->
                val n = p.size / 2
                if (n < 2) return@forEach
                val segments = FloatArray((n - 1) * 4)
                for (i in 0 until n - 1) {
                    segments[i * 4] = ((p[i * 2] - bounds[0]) * scale).toFloat()
                    segments[i * 4 + 1] = ((bounds[3] - p[i * 2 + 1]) * scale).toFloat() // DXF's y points up, the image's down
                    segments[i * 4 + 2] = ((p[i * 2 + 2] - bounds[0]) * scale).toFloat()
                    segments[i * 4 + 3] = ((bounds[3] - p[i * 2 + 3]) * scale).toFloat()
                }
                canvas.drawLines(segments, paint)
            }
            return ConvertedFloorPlan(writePng(context, bitmap), FloorPlanFormat.DXF, unitLabel(drawing.unitsCode), drawing.skipped, drawing.truncated)
        } finally {
            bitmap.recycle()
        }
    }

    /** The size of the image for a page or a box of [w] × [h] units: the longest side [MAX_SIDE], never beyond [MAX_PIXELS] pixels. */
    internal fun fit(w: Double, h: Double): Pair<Int, Int> {
        val longest = max(w, h).takeIf { it > 0 } ?: 1.0
        var scale = MAX_SIDE / longest
        while ((w * scale).toLong().coerceAtLeast(1) * (h * scale).toLong().coerceAtLeast(1) > MAX_PIXELS) scale *= 0.9
        return (w * scale).toInt().coerceAtLeast(1) to (h * scale).toInt().coerceAtLeast(1)
    }

    internal fun unitLabel(code: Int?): String? = when (code) {
        1 -> "in"; 2 -> "ft"; 4 -> "mm"; 5 -> "cm"; 6 -> "m"; 14 -> "dm"; else -> null
    }

    private fun writePng(context: Context, bitmap: Bitmap): File {
        val png = File(File(context.cacheDir, DIRECTORY).apply { mkdirs() }, "plan-${System.nanoTime()}.png")
        png.outputStream().buffered().use { check(bitmap.compress(Bitmap.CompressFormat.PNG, 100, it)) { "Cannot write the image" } }
        return png
    }

    private fun displayName(context: Context, uri: Uri): String? =
        context.contentResolver.query(uri, arrayOf(OpenableColumns.DISPLAY_NAME), null, null, null)?.use { c ->
            val column = c.getColumnIndex(OpenableColumns.DISPLAY_NAME)
            if (column >= 0 && c.moveToFirst()) c.getString(column) else null
        } ?: uri.lastPathSegment
}
