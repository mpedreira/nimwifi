package com.mpedreira.nimwifi

import android.content.Context
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.Color
import android.graphics.Paint
import android.graphics.pdf.PdfDocument
import android.net.Uri
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import java.io.File
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Assert.fail
import org.junit.Test
import org.junit.runner.RunWith

/** PDF and DXF plans become images on a real device: the renderers are Android's (`PdfRenderer`, `Canvas`), so they are tried here, not on the JVM. */
@RunWith(AndroidJUnit4::class)
class FloorPlanImportInstrumentedTest {
    private val context: Context get() = InstrumentationRegistry.getInstrumentation().targetContext

    private fun fileWith(name: String, bytes: ByteArray): Uri {
        val file = File(context.cacheDir, "fpi-test-$name").apply { writeBytes(bytes) }
        return Uri.fromFile(file)
    }

    private fun pdf(pages: Int): ByteArray {
        val doc = PdfDocument()
        repeat(pages) { i ->
            val page = doc.startPage(PdfDocument.PageInfo.Builder(842, 595, i + 1).create()) // A4 landscape, in points
            page.canvas.drawRect(100f, 100f, 700f, 500f, Paint().apply { color = Color.BLACK; style = Paint.Style.STROKE; strokeWidth = 4f })
            doc.finishPage(page)
        }
        val out = java.io.ByteArrayOutputStream()
        doc.writeTo(out); doc.close()
        return out.toByteArray()
    }

    private fun decode(file: File): Bitmap = BitmapFactory.decodeFile(file.path)

    /** Dark pixels, every one counted (the lines of a DXF are about 2 px wide: sampling could step over them). */
    private fun dark(bitmap: Bitmap): Int {
        val row = IntArray(bitmap.width)
        var count = 0
        for (y in 0 until bitmap.height) {
            bitmap.getPixels(row, 0, bitmap.width, 0, y, bitmap.width, 1)
            count += row.count { Color.red(it) < 100 }
        }
        return count
    }

    @Test fun aPdfPageBecomesAWhiteImageOfTheRightProportionWithItsLines() {
        val source = FloorPlanImport.open(context, fileWith("one.pdf", pdf(1)))
        assertEquals(FloorPlanFormat.PDF, source.format)
        assertEquals(1, source.pages)
        val result = FloorPlanImport.convert(context, source, 0)
        val image = decode(result.png)
        assertEquals(FloorPlanImport.MAX_SIDE, image.width) // the longest side
        assertEquals(842.0 / 595.0, image.width.toDouble() / image.height, 0.01)
        assertEquals(Color.WHITE, image.getPixel(2, 2)) // not transparent: a PDF page has no background
        assertTrue("the rectangle is drawn", dark(image) > 100)
        image.recycle()
    }

    @Test fun aPdfWithSeveralPagesReportsThemAndEachCanBeChosen() {
        val source = FloorPlanImport.open(context, fileWith("three.pdf", pdf(3)))
        assertEquals(3, source.pages)
        val second = decode(FloorPlanImport.convert(context, source, 1).png)
        assertTrue(second.width > 0 && dark(second) > 100)
        second.recycle()
    }

    @Test fun aDxfIsDrawnAsLinesOnWhite() {
        val dxf = "0\nSECTION\n2\nENTITIES\n" +
            listOf(0 to 0, 20 to 0, 20 to 10, 0 to 10).let { p -> p.indices.joinToString("") { i ->
                val (x1, y1) = p[i]; val (x2, y2) = p[(i + 1) % p.size]
                "0\nLINE\n8\n0\n10\n$x1\n20\n$y1\n11\n$x2\n21\n$y2\n" } } + "0\nENDSEC\n0\nEOF\n"
        val source = FloorPlanImport.open(context, fileWith("plan.dxf", dxf.toByteArray()))
        assertEquals(FloorPlanFormat.DXF, source.format)
        val result = FloorPlanImport.convert(context, source)
        val image = decode(result.png)
        assertEquals(FloorPlanImport.MAX_SIDE, image.width)
        assertEquals(2.0, image.width.toDouble() / image.height, 0.1) // 20 x 10 drawing units
        assertEquals(Color.WHITE, image.getPixel(image.width / 2, image.height / 2))
        assertTrue("the outline is drawn", dark(image) > 100)
        image.recycle()
    }

    @Test fun dwgBinaryDxfAndBrokenPdfAreRefusedWithTheirOwnReason() {
        fun reason(name: String, bytes: ByteArray): FloorPlanImportException.Reason {
            try {
                FloorPlanImport.convert(context, FloorPlanImport.open(context, fileWith(name, bytes)))
            } catch (e: FloorPlanImportException) {
                return e.reason
            }
            fail("expected a refusal for $name"); throw IllegalStateException()
        }
        assertEquals(FloorPlanImportException.Reason.DWG, reason("a.dwg", "AC1032".toByteArray() + ByteArray(100)))
        assertEquals(FloorPlanImportException.Reason.DXF_BINARY, reason("b.dxf", "AutoCAD Binary DXF\r\n\u001a\u0000".toByteArray() + ByteArray(50)))
        assertEquals(FloorPlanImportException.Reason.PDF_UNREADABLE, reason("c.pdf", "%PDF-1.4\nnot really a pdf".toByteArray()))
    }
}
