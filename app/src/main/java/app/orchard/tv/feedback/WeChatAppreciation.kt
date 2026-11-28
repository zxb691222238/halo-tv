package app.orchard.tv.feedback

import android.content.res.Resources
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.BitmapRegionDecoder
import android.graphics.Rect
import java.io.ByteArrayOutputStream

internal object WeChatAppreciation {
    // White scan field (including its quiet margin) in the supplied 1152 × 1152 poster.
    private val field = Rect(318, 183, 834, 699)

    @Suppress("DEPRECATION") // This decoder also runs on the Android 4.x Lite edition.
    fun mark(resources: Resources, poster: Int, target: Int = field.width()): Bitmap? =
        resources.openRawResource(poster).use { input ->
            val decoder = BitmapRegionDecoder.newInstance(input, false) ?: return@use null
            try {
                val options = BitmapFactory.Options().apply {
                    inSampleSize = Integer.highestOneBit((field.width() / target.coerceAtLeast(1)).coerceAtLeast(1))
                }
                decoder.decodeRegion(field, options)
            } finally {
                decoder.recycle()
            }
        }

    // Keep the existing phone PNG endpoint native-long-pressable. The original JPEG is served separately.
    fun markPng(resources: Resources, poster: Int): ByteArray? {
        val bitmap = mark(resources, poster) ?: return null
        return try {
            val output = ByteArrayOutputStream()
            if (bitmap.compress(Bitmap.CompressFormat.PNG, 100, output)) output.toByteArray() else null
        } finally {
            bitmap.recycle()
        }
    }
}
