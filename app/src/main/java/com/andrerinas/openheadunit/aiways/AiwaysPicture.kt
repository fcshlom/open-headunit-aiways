package com.andrerinas.openheadunit.aiways

import android.graphics.Bitmap
import android.graphics.BitmapFactory
import java.io.ByteArrayOutputStream

/** The phone's pictures (a cover, a caller), small enough to go to the launcher in a broadcast. */
internal object AiwaysPicture {
    private const val JPEG_QUALITY = 85

    /**
     * [raw] as a JPEG of at most [AiwaysNowPlayingPolicy.ART_MAX_PX], null when it cannot be read. Logged under
     * [tag] as [what]. Decodes, so not on the transport's thread.
     */
    fun shrink(raw: ByteArray, tag: String, what: String): ByteArray? {
        try {
            val opts = BitmapFactory.Options()
            opts.inJustDecodeBounds = true
            BitmapFactory.decodeByteArray(raw, 0, raw.size, opts)
            val sourceWidth = opts.outWidth
            val sourceHeight = opts.outHeight
            if (sourceWidth <= 0 || sourceHeight <= 0) {
                AiwaysLog.event(tag, "$what of ${raw.size} bytes cannot be read")
                return null
            }
            opts.inJustDecodeBounds = false
            opts.inSampleSize = AiwaysNowPlayingPolicy.sampleSize(sourceWidth, sourceHeight)
            val decoded = BitmapFactory.decodeByteArray(raw, 0, raw.size, opts) ?: return null
            val (w, h) = AiwaysNowPlayingPolicy.fit(decoded.width, decoded.height)
            val small = if (w == decoded.width && h == decoded.height) decoded
            else Bitmap.createScaledBitmap(decoded, w, h, true)
            val out = ByteArrayOutputStream()
            small.compress(Bitmap.CompressFormat.JPEG, JPEG_QUALITY, out)
            if (small !== decoded) small.recycle()
            decoded.recycle()
            AiwaysLog.event(tag, "$what ${sourceWidth}x$sourceHeight (${raw.size} bytes) -> ${w}x$h (${out.size()} bytes)")
            return out.toByteArray()
        } catch (e: RuntimeException) {
            AiwaysLog.event(tag, "$what failed: $e")
        } catch (e: OutOfMemoryError) {
            AiwaysLog.event(tag, "no memory for a $what of ${raw.size} bytes")
        }
        return null
    }
}
