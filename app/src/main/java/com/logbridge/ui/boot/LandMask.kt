package com.logbridge.ui.boot

import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.graphics.Path
import androidx.core.graphics.createBitmap

/**
 * The world as a 360 x 180 grid, one cell per degree, filled from [LAND_POLYGONS].
 *
 * The globe asks this table roughly a thousand times per frame. Testing 253 line segments at that
 * rate would be absurd, so the polygons are rasterised once and every query becomes an index into
 * a byte array.
 */
internal object LandMask {

    const val COLUMNS = 360
    const val ROWS = 180

    /** Row major. Row 0 is 90° north, column 0 is 180° west. */
    private val cells: ByteArray by lazy { rasterise() }

    /** True when the degree at [latitude] / [longitude] is land; longitude is geographic. */
    fun isLand(latitude: Float, longitude: Float): Boolean {
        val row = (90f - latitude).toInt().coerceIn(0, ROWS - 1)
        // The grid starts at 180° west, so a geographic longitude shifts by half a turn.
        val column = (longitude + 180f).toInt().let { ((it % COLUMNS) + COLUMNS) % COLUMNS }
        return cells[row * COLUMNS + column] != 0.toByte()
    }

    private fun rasterise(): ByteArray {
        val bitmap = createBitmap(COLUMNS, ROWS)
        val canvas = Canvas(bitmap)
        val paint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            color = Color.WHITE
            style = Paint.Style.FILL
        }

        for (polygon in LAND_POLYGONS) {
            val path = Path()
            var index = 0
            while (index < polygon.size) {
                // The mask counts columns from 180° west and rows from 90° north, so the sketch's
                // longitude/latitude pairs land straight on pixel centres.
                val x = polygon[index] + 180f
                val y = 90f - polygon[index + 1]
                if (index == 0) path.moveTo(x, y) else path.lineTo(x, y)
                index += 2
            }
            path.close()
            canvas.drawPath(path, paint)
        }

        val pixels = IntArray(COLUMNS * ROWS)
        bitmap.getPixels(pixels, 0, COLUMNS, 0, 0, COLUMNS, ROWS)
        bitmap.recycle()

        return ByteArray(pixels.size) { if (pixels[it] ushr 24 > 127) 1 else 0 }
    }
}
