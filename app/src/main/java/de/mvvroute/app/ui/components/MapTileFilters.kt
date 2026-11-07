package de.mvvroute.app.ui.components

import android.graphics.ColorMatrix
import android.graphics.ColorMatrixColorFilter
import androidx.compose.runtime.staticCompositionLocalOf

/** Whether the map may be darkened in dark mode (Settings > Appearance > Dark map). */
val LocalDarkMapEnabled = staticCompositionLocalOf { true }

/**
 * A dark version of the standard OSM tiles, worked out on real Munich tiles. Brightness is
 * inverted but hues are kept - invert, then turn every hue back by 180° - so the Isar stays blue
 * and parks green instead of the grey (or purple/cyan) a plain inversion gives; then most colour
 * is taken out and the result is pulled toward the app's dark slate, so it reads as a calm dark
 * basemap with the coloured lines on top. An earlier greyscale-only filter was dropped because it
 * flattened everything.
 */
object MapTileFilters {
    private const val SATURATION = 0.3f
    private const val CONTRAST = 0.72f
    private val SLATE = floatArrayOf(24f, 28f, 34f)

    fun darkMatrix(): ColorMatrix {
        val invert = ColorMatrix(
            floatArrayOf(
                -1f, 0f, 0f, 0f, 255f,
                0f, -1f, 0f, 0f, 255f,
                0f, 0f, -1f, 0f, 255f,
                0f, 0f, 0f, 1f, 0f,
            ),
        )
        // Luminance-preserving hue rotation by 180° (the feColorMatrix hueRotate formula).
        val hueBack = ColorMatrix(
            floatArrayOf(
                -0.574f, 1.430f, 0.144f, 0f, 0f,
                0.426f, 0.430f, 0.144f, 0f, 0f,
                0.426f, 1.430f, -0.856f, 0f, 0f,
                0f, 0f, 0f, 1f, 0f,
            ),
        )
        val muted = ColorMatrix().apply { setSaturation(SATURATION) }
        val toSlate = ColorMatrix(
            floatArrayOf(
                CONTRAST, 0f, 0f, 0f, SLATE[0],
                0f, CONTRAST, 0f, 0f, SLATE[1],
                0f, 0f, CONTRAST, 0f, SLATE[2],
                0f, 0f, 0f, 1f, 0f,
            ),
        )
        return ColorMatrix(invert).apply {
            postConcat(hueBack)
            postConcat(muted)
            postConcat(toSlate)
        }
    }

    val dark: ColorMatrixColorFilter by lazy { ColorMatrixColorFilter(darkMatrix()) }

    /** Under each line on the dark map: a dark edge instead of the white one. */
    const val DARK_CASING = 0xFF1B1F26.toInt()
}
