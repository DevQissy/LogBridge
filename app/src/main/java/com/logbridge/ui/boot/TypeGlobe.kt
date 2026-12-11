package com.logbridge.ui.boot

import android.graphics.Paint
import androidx.compose.foundation.Canvas
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.runtime.withFrameNanos
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.drawscope.drawIntoCanvas
import androidx.compose.ui.graphics.drawscope.withTransform
import androidx.compose.ui.graphics.nativeCanvas
import androidx.compose.ui.graphics.toArgb
import androidx.compose.ui.platform.LocalContext
import androidx.core.content.res.ResourcesCompat
import com.logbridge.R
import com.logbridge.ui.theme.LogTextMuted
import com.logbridge.ui.theme.TerminalText
import kotlinx.coroutines.isActive
import kotlin.math.PI
import kotlin.math.asin
import kotlin.math.atan2
import kotlin.math.cos
import kotlin.math.max
import kotlin.math.min
import kotlin.math.sin
import kotlin.math.sqrt
import kotlin.random.Random

/**
 * A sphere built out of characters, spinning on its axis.
 *
 * The cells never move: what rotates is which cells count as land, so the coastline scrolls across
 * a fixed grid of glyphs. That is what keeps it cheap enough to run at 60 fps on a phone — no
 * per-frame geometry, just a latitude/longitude lookup per cell and one `drawText`.
 *
 * Characters are re-rolled now and then so the surface keeps flickering like a terminal reading
 * something.
 */
@Composable
fun TypeGlobe(modifier: Modifier = Modifier) {
    val context = LocalContext.current
    val landColor = TerminalText
    val seaColor = LogTextMuted

    val cells = remember { buildCells() }
    var longitude by remember { mutableFloatStateOf(START_LONGITUDE) }

    val landPaint = remember {
        Paint().apply {
            isAntiAlias = true
            textAlign = Paint.Align.CENTER
            textSize = GLYPH_SIZE
            typeface = ResourcesCompat.getFont(context, R.font.jetbrains_mono_bold)
        }
    }
    val seaPaint = remember {
        Paint().apply {
            isAntiAlias = true
            textAlign = Paint.Align.CENTER
            textSize = GLYPH_SIZE
            typeface = ResourcesCompat.getFont(context, R.font.jetbrains_mono_regular)
        }
    }
    val landOffset = remember(landPaint) { landPaint.baselineOffset() }
    val seaOffset = remember(seaPaint) { seaPaint.baselineOffset() }

    LaunchedEffect(Unit) {
        var previous = 0L
        while (isActive) {
            withFrameNanos { now ->
                val delta = if (previous == 0L) {
                    0f
                } else {
                    min(MAX_STEP_SECONDS, (now - previous) / NANOS_PER_SECOND)
                }
                previous = now
                longitude = (longitude + SPIN_DEGREES_PER_SECOND * delta) % FULL_TURN
                if (Random.nextFloat() < CHURN_PER_SECOND * delta) {
                    cells[Random.nextInt(cells.size)].reroll()
                }
            }
        }
    }

    Canvas(modifier) {
        landPaint.color = landColor.toArgb()
        seaPaint.color = seaColor.toArgb()

        val scale = min(size.width, size.height) / CANVAS_UNITS
        val pitch = PITCH_DEGREES * RADIANS
        val cosPitch = cos(pitch)
        val sinPitch = sin(pitch)
        val yaw = longitude

        // Everything below is drawn in the sketch's 700-unit space, centred on the canvas, so the
        // cell coordinates can be used exactly as they were laid out.
        withTransform({
            translate(size.width / 2f, size.height / 2f)
            scale(scale, scale, pivot = Offset.Zero)
        }) {
            drawIntoCanvas { canvas ->
                val native = canvas.nativeCanvas

                for (cell in cells) {
                    // Tilt the unit vector by the fixed pitch, then read off the latitude and the
                    // meridian the current yaw gives it.
                    val latitude = asin((cell.ny * cosPitch + cell.nz * sinPitch).coerceIn(-1f, 1f)) /
                        RADIANS
                    val turned = yaw + atan2(cell.nx, cell.nz * cosPitch - cell.ny * sinPitch) / RADIANS
                    val meridian = ((turned % FULL_TURN) + FULL_TURN) % FULL_TURN

                    if (LandMask.isLand(latitude, meridian)) {
                        native.drawText(cell.text, cell.x, cell.y + landOffset, landPaint)
                    } else {
                        native.drawText(cell.text, cell.x, cell.y + seaOffset, seaPaint)
                    }
                }
            }
        }
    }
}

/** One fixed point of the sphere: where it sits on screen and which way it faces. */
private class GlobeCell(
    val x: Float,
    val y: Float,
    val nx: Float,
    val ny: Float,
    val nz: Float,
) {
    var text: String = randomGlyph().toString()
        private set

    fun reroll() {
        text = randomGlyph().toString()
    }
}

/**
 * Lays out the cells on the visible hemisphere: rows are evenly spaced in screen space, and each
 * row is as wide as the circle allows, which is what gives the sphere its shape.
 */
private fun buildCells(): List<GlobeCell> {
    val cells = ArrayList<GlobeCell>(1400)
    for (row in 0 until ROWS) {
        val y = (row - (ROWS - 1) / 2f) * SPACING_Y
        val halfWidth = sqrt(RADIUS * RADIUS - y * y)
        val count = (2f * halfWidth / SPACING_X).toInt()
        for (index in 0 until count) {
            val x = (index - (count - 1) / 2f) * SPACING_X
            val nx = x / RADIUS
            val ny = -y / RADIUS
            val nz = sqrt(max(0f, 1f - nx * nx - ny * ny))
            cells += GlobeCell(x, y, nx, ny, nz)
        }
    }
    return cells
}

private fun randomGlyph(): Char = GLYPHS[Random.nextInt(GLYPHS.size)]

/** Vertical centring: Android draws from the baseline, the sketch centres the glyph box. */
private fun Paint.baselineOffset(): Float = -(fontMetrics.ascent + fontMetrics.descent) / 2f

private const val RADIUS = 335f
private const val SPACING_X = 16.7f
private const val SPACING_Y = 23.8f
private const val ROWS = 28
private const val GLYPH_SIZE = 19f

/** Everything below is expressed in the sketch's 700 x 700 coordinate space. */
private const val CANVAS_UNITS = 700f
private const val START_LONGITUDE = 230f
private const val SPIN_DEGREES_PER_SECOND = 14f
private const val PITCH_DEGREES = 18f
private const val FULL_TURN = 360f
private const val CHURN_PER_SECOND = 30f
private const val MAX_STEP_SECONDS = 0.05f
private const val NANOS_PER_SECOND = 1_000_000_000f
private const val RADIANS = (PI / 180.0).toFloat()

private val GLYPHS = (
    "ABCDEFGHIJKLMNOPRSTUVWXYZ" +
        "abcdghmnopqtuvxyz" +
        "ÀÁÂÃÇÈÉÊËÌÍÎÏÐÑÒÓÔÕÖØÙÚÛÜÝÞßàáâãåæçèéêëìíîïðñòóôõöøùúûüýþ" +
        "ΓΔΘΛΞΠΣΦΨΩαβγδεζηθλμξπρστφψω" +
        "БГДЖЗИЙЛПУФЦЧШЩЪЫЬЭЮЯбвгджзийклмнптфцчшщъыьэюя"
    ).toCharArray()
