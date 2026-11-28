package app.orchard.tv.apps

import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Paint
import android.graphics.Rect
import android.graphics.drawable.Drawable

/** The original mark stays square. Only the slim background strips extend to the sides. */
internal fun wideIconPlate(icon: Drawable, width: Int, height: Int): Bitmap {
    val square = Bitmap.createBitmap(height, height, Bitmap.Config.ARGB_8888)
    val original = icon.copyBounds()
    try {
        icon.setBounds(0, 0, height, height)
        icon.draw(Canvas(square))
        val plate = Bitmap.createBitmap(width, height, Bitmap.Config.ARGB_8888)
        val canvas = Canvas(plate)
        // The square is already at the final height. Filtering a 1-pixel side strip would
        // blend in neighboring art when it is stretched across a large horizontal margin.
        val paint = Paint().apply { isFilterBitmap = false }
        // These two illustrations have transparent rounded corners and blank side margins.
        val inset = height / 8
        val right = height - inset
        val leftOnTile = (width - (right - inset)) / 2
        val rightOnTile = leftOnTile + right - inset
        fun strip(from: Int, until: Int, left: Int, end: Int) {
            canvas.drawBitmap(square, Rect(from, 0, until, height), Rect(left, 0, end, height), paint)
        }
        strip(inset, inset + 1, 0, leftOnTile)
        strip(inset, right, leftOnTile, rightOnTile)
        strip(right - 1, right, rightOnTile, width)
        return plate
    } finally {
        icon.bounds = original
        square.recycle()
    }
}
