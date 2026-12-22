package com.mpedreira.nimwifi

import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.Matrix
import android.media.ExifInterface
import java.io.File

/**
 * A floor plan taken with a camera is stored rotated by its EXIF tag, but the pixel sizes read with
 * BitmapFactory ignore the tag while the viewer applies it: points would be placed on swapped axes.
 * A plan imported by the user is therefore re-saved once with the rotation applied to its pixels
 * (and no EXIF), so the stored size, the viewer and the exported plan all agree.
 *
 * Plans imported from an ESX file are not touched (they are kept as they came).
 */
object PlanOrientation {
    /** Most pixels decoded to rotate a plan; larger pictures are decoded at a reduced size. */
    const val DECODE_BUDGET_PIXELS = 24_000_000L
    private const val QUALITY = 92

    /** True for the EXIF orientations that swap width and height (5, 6, 7, 8). */
    fun swapsAxes(orientation: Int): Boolean = orientation in 5..8

    fun orientedSize(width: Int, height: Int, orientation: Int): Pair<Int, Int> =
        if (swapsAxes(orientation)) height to width else width to height

    /** Smallest power-of-two sample size whose result fits in [budget] pixels. */
    fun sampleSizeFor(width: Int, height: Int, budget: Long = DECODE_BUDGET_PIXELS): Int {
        var sample = 1
        while (width.toLong() * height / (sample.toLong() * sample) > budget) sample *= 2
        return sample
    }

    fun matrixFor(orientation: Int): Matrix? = Matrix().apply {
        when (orientation) {
            ExifInterface.ORIENTATION_FLIP_HORIZONTAL -> postScale(-1f, 1f)
            ExifInterface.ORIENTATION_ROTATE_180 -> postRotate(180f)
            ExifInterface.ORIENTATION_FLIP_VERTICAL -> postScale(1f, -1f)
            ExifInterface.ORIENTATION_TRANSPOSE -> { postRotate(90f); postScale(-1f, 1f) }
            ExifInterface.ORIENTATION_ROTATE_90 -> postRotate(90f)
            ExifInterface.ORIENTATION_TRANSVERSE -> { postRotate(270f); postScale(-1f, 1f) }
            ExifInterface.ORIENTATION_ROTATE_270 -> postRotate(270f)
            else -> return null
        }
    }

    /**
     * Re-saves [file] as a JPEG with its EXIF rotation applied. Does nothing (returns false) for a
     * plan that needs no rotation, is not a JPEG, or cannot be read; a failure leaves the file as it was.
     */
    fun normalize(file: File): Boolean = runCatching {
        val orientation = ExifInterface(file.absolutePath)
            .getAttributeInt(ExifInterface.TAG_ORIENTATION, ExifInterface.ORIENTATION_NORMAL)
        val matrix = matrixFor(orientation) ?: return false
        val bounds = BitmapFactory.Options().apply { inJustDecodeBounds = true }
        BitmapFactory.decodeFile(file.absolutePath, bounds)
        if (bounds.outWidth <= 0 || bounds.outHeight <= 0) return false
        val decoded = BitmapFactory.decodeFile(
            file.absolutePath,
            BitmapFactory.Options().apply { inSampleSize = sampleSizeFor(bounds.outWidth, bounds.outHeight) }
        ) ?: return false
        val rotated = Bitmap.createBitmap(decoded, 0, 0, decoded.width, decoded.height, matrix, true)
        val temporary = File(file.parentFile, file.name + ".rotated")
        val written = temporary.outputStream().use { rotated.compress(Bitmap.CompressFormat.JPEG, QUALITY, it) }
        if (rotated !== decoded) decoded.recycle()
        rotated.recycle()
        if (!written) {
            temporary.delete()
            return false
        }
        java.nio.file.Files.move(temporary.toPath(), file.toPath(), java.nio.file.StandardCopyOption.REPLACE_EXISTING)
        true
    }.getOrDefault(false)
}
