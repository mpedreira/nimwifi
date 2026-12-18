package com.mpedreira.nimwifi

import android.content.ContentResolver
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.Matrix
import android.media.ExifInterface
import android.net.Uri

/**
 * Photos in a project are documentation, not art: a camera picture is reduced to at most
 * [MAX_SIDE] pixels on its long side and re-saved as JPEG at [QUALITY] (a few hundred KB instead of
 * several MB). The camera's rotation is applied to the pixels, since the new file carries no EXIF.
 */
object PhotoShrink {
    const val MAX_SIDE = 1280
    const val QUALITY = 70

    /** Side of the reduced picture for an original of [width]×[height]; never enlarges. */
    fun targetSize(width: Int, height: Int, maxSide: Int = MAX_SIDE): Pair<Int, Int> {
        val longest = maxOf(width, height)
        if (longest <= maxSide || width <= 0 || height <= 0) return width to height
        val k = maxSide.toDouble() / longest
        return maxOf(1, Math.round(width * k).toInt()) to maxOf(1, Math.round(height * k).toInt())
    }

    /** Largest power-of-two sample size that still leaves at least [maxSide] on the long side. */
    fun sampleSize(width: Int, height: Int, maxSide: Int = MAX_SIDE): Int {
        var sample = 1
        while (maxOf(width, height) / (sample * 2) >= maxSide) sample *= 2
        return sample
    }

    /** Reduces the picture at [uri] in place. Returns false (leaving it as it was) if it cannot be read or written. */
    fun shrink(resolver: ContentResolver, uri: Uri): Boolean = runCatching {
        val bounds = BitmapFactory.Options().apply { inJustDecodeBounds = true }
        resolver.openInputStream(uri)?.use { BitmapFactory.decodeStream(it, null, bounds) } ?: return false
        if (bounds.outWidth <= 0 || bounds.outHeight <= 0) return false
        val decoded = resolver.openInputStream(uri)?.use {
            BitmapFactory.decodeStream(it, null, BitmapFactory.Options().apply { inSampleSize = sampleSize(bounds.outWidth, bounds.outHeight) })
        } ?: return false
        val orientation = resolver.openInputStream(uri)?.use {
            ExifInterface(it).getAttributeInt(ExifInterface.TAG_ORIENTATION, ExifInterface.ORIENTATION_NORMAL)
        } ?: ExifInterface.ORIENTATION_NORMAL
        val (w, h) = targetSize(decoded.width, decoded.height)
        val matrix = Matrix().apply {
            postScale(w.toFloat() / decoded.width, h.toFloat() / decoded.height)
            when (orientation) {
                ExifInterface.ORIENTATION_ROTATE_90 -> postRotate(90f)
                ExifInterface.ORIENTATION_ROTATE_180 -> postRotate(180f)
                ExifInterface.ORIENTATION_ROTATE_270 -> postRotate(270f)
            }
        }
        val out = Bitmap.createBitmap(decoded, 0, 0, decoded.width, decoded.height, matrix, true)
        val written = resolver.openOutputStream(uri, "wt")?.use { out.compress(Bitmap.CompressFormat.JPEG, QUALITY, it) } ?: false
        if (out !== decoded) decoded.recycle()
        out.recycle()
        written
    }.getOrDefault(false)
}
