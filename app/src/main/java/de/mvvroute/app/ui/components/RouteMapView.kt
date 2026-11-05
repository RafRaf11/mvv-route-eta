package de.mvvroute.app.ui.components

import android.content.Context
import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.graphics.RectF
import android.graphics.Typeface
import android.graphics.drawable.BitmapDrawable
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.remember
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.toArgb
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalLifecycleOwner
import androidx.compose.ui.viewinterop.AndroidView
import androidx.core.content.ContextCompat
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import de.mvvroute.app.R
import de.mvvroute.app.domain.model.MapPoint
import de.mvvroute.app.domain.model.RouteMapData
import org.osmdroid.config.Configuration
import org.osmdroid.tileprovider.tilesource.TileSourceFactory
import org.osmdroid.util.BoundingBox
import org.osmdroid.util.GeoPoint
import org.osmdroid.views.MapView
import org.osmdroid.views.overlay.CopyrightOverlay
import org.osmdroid.views.overlay.Marker
import org.osmdroid.views.overlay.Polyline

private const val SEGMENT_STROKE_WIDTH_PX = 10f
private const val BOUNDING_BOX_PADDING_PX = 48
private const val USER_LOCATION_ZOOM = 16.0

/**
 * A pannable OSM-tile map showing a journey's legs as colored lines through every real stop each
 * leg's trip calls at, with a marker at each one - the MVV-App's own map view, minus the real
 * street/rail path: this GTFS feed has no shapes.txt data at all, so each [RouteMapData] segment
 * is straight hops stop-to-stop, not the actual route geometry.
 */
@Composable
fun RouteMapView(
    mapData: RouteMapData,
    lineColors: Map<String, String>,
    modifier: Modifier = Modifier,
    userLocation: MapPoint? = null,
    /** Increment to recentre the map on [userLocation]; each new value triggers one recentre. */
    centerOnUserRequest: Int = 0,
) {
    val context = LocalContext.current
    val lifecycleOwner = LocalLifecycleOwner.current
    val mapViewHolder = remember { arrayOfNulls<MapView>(1) }
    // Each label's text differs, so the marker icon has to be generated per station name - cache
    // by name so panning/zooming (which re-runs `update`) doesn't redraw every bitmap each time.
    val labelIconCache = remember { HashMap<String, LabeledStopIcon>() }
    val userLocationIcon = remember(context) { ContextCompat.getDrawable(context, R.drawable.ic_user_location) }
    // `update` re-runs on every recomposition, so fitting the route each time would yank the map
    // back and undo any panning or zooming. Fit once per set of route data instead.
    val fittedRoute = remember { arrayOfNulls<RouteMapData>(1) }
    val handledCenterRequest = remember { intArrayOf(0) }

    AndroidView(
        // Sizing is entirely up to the caller - a small thumbnail in one place, a full-screen
        // view in another - rather than a fixed height baked in here.
        modifier = modifier,
        factory = { context ->
            Configuration.getInstance().load(context, android.preference.PreferenceManager.getDefaultSharedPreferences(context))
            MapView(context).apply {
                setTileSource(TileSourceFactory.MAPNIK)
                setMultiTouchControls(true)
                // Pinch-to-zoom (above) is enough at thumbnail size; the +/- button overlay just
                // ate into the little space this view has, unlike the official app's plain preview.
                setBuiltInZoomControls(false)
                mapViewHolder[0] = this
            }
        },
        update = { mapView ->
            mapView.overlays.clear()

            for (segment in mapData.segments) {
                val color = resolveLineColor(segment.lineShortName, lineColors).toArgb()
                val polyline = Polyline(mapView).apply {
                    setPoints(segment.points.map { GeoPoint(it.lat, it.lon) })
                    outlinePaint.color = color
                    outlinePaint.strokeWidth = SEGMENT_STROKE_WIDTH_PX
                }
                mapView.overlays.add(polyline)
            }

            for (stop in mapData.stops) {
                val icon = labelIconCache.getOrPut(stop.name) { labeledStopIcon(context, stop.name) }
                val marker = Marker(mapView).apply {
                    position = GeoPoint(stop.point.lat, stop.point.lon)
                    title = stop.name
                    this.icon = icon.drawable
                    // Fractional anchor within the generated bitmap, not its center - see
                    // labeledStopIcon(): the dot (the actual geo position) sits below the label.
                    setAnchor(icon.dotAnchorX, icon.dotAnchorY)
                }
                mapView.overlays.add(marker)
            }

            if (userLocation != null) {
                val marker = Marker(mapView).apply {
                    position = GeoPoint(userLocation.lat, userLocation.lon)
                    icon = userLocationIcon
                    setAnchor(Marker.ANCHOR_CENTER, Marker.ANCHOR_CENTER)
                }
                mapView.overlays.add(marker)
            }

            // OSM's tile usage policy requires visible attribution on the map; this also credits
            // bus legs' road-snapped routing, which is computed from the same OSM road network.
            mapView.overlays.add(CopyrightOverlay(context))

            if (fittedRoute[0] !== mapData) {
                fittedRoute[0] = mapData
                val points = mapData.stops.map { GeoPoint(it.point.lat, it.point.lon) }
                if (points.isNotEmpty()) {
                    val box = BoundingBox.fromGeoPoints(points).increaseByScale(1.3f)
                    mapView.post { mapView.zoomToBoundingBox(box, false, BOUNDING_BOX_PADDING_PX) }
                }
            }

            if (centerOnUserRequest != handledCenterRequest[0] && userLocation != null) {
                handledCenterRequest[0] = centerOnUserRequest
                mapView.post {
                    mapView.controller.animateTo(GeoPoint(userLocation.lat, userLocation.lon))
                    mapView.controller.setZoom(USER_LOCATION_ZOOM)
                }
            }

            mapView.invalidate()
        },
    )

    DisposableEffect(lifecycleOwner) {
        val observer = LifecycleEventObserver { _, event ->
            when (event) {
                Lifecycle.Event.ON_RESUME -> mapViewHolder[0]?.onResume()
                Lifecycle.Event.ON_PAUSE -> mapViewHolder[0]?.onPause()
                else -> Unit
            }
        }
        lifecycleOwner.lifecycle.addObserver(observer)
        onDispose {
            lifecycleOwner.lifecycle.removeObserver(observer)
            mapViewHolder[0]?.onDetach()
        }
    }
}

/** A generated marker icon plus the fractional anchor (within the bitmap) of its dot - the geo position belongs at the dot, not the label above it. */
private class LabeledStopIcon(val drawable: BitmapDrawable, val dotAnchorX: Float, val dotAnchorY: Float)

/**
 * Draws a small brand-colored dot with the station's name in a pill label above it, composed into
 * one bitmap (osmdroid markers don't support a separate always-visible text layer, so the label
 * has to be baked into the icon itself). Sized in actual pixels from the display density, since
 * this is drawn with [Canvas]/[Paint] rather than dp-aware Compose/View layout.
 */
private fun labeledStopIcon(context: Context, label: String): LabeledStopIcon {
    val density = context.resources.displayMetrics.density
    val dotRadiusPx = 7f * density
    val dotStrokePx = 2.5f * density
    val gapPx = 3f * density
    val paddingXPx = 6f * density
    val paddingYPx = 3f * density
    val cornerRadiusPx = 5f * density

    val textPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        color = Color.WHITE
        textSize = 11f * density
        typeface = Typeface.DEFAULT_BOLD
    }
    val fontMetrics = textPaint.fontMetrics
    val textWidth = textPaint.measureText(label)
    val textHeight = fontMetrics.descent - fontMetrics.ascent

    val chipWidth = textWidth + paddingXPx * 2
    val chipHeight = textHeight + paddingYPx * 2
    val dotDiameter = dotRadiusPx * 2
    val totalWidth = maxOf(chipWidth, dotDiameter)
    val totalHeight = chipHeight + gapPx + dotDiameter

    val bitmap = Bitmap.createBitmap(totalWidth.toInt().coerceAtLeast(1), totalHeight.toInt().coerceAtLeast(1), Bitmap.Config.ARGB_8888)
    val canvas = Canvas(bitmap)

    val chipLeft = (totalWidth - chipWidth) / 2f
    val chipPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = Color.parseColor("#DD00355C") }
    canvas.drawRoundRect(RectF(chipLeft, 0f, chipLeft + chipWidth, chipHeight), cornerRadiusPx, cornerRadiusPx, chipPaint)
    canvas.drawText(label, chipLeft + paddingXPx, chipHeight - paddingYPx - fontMetrics.descent, textPaint)

    val dotCenterX = totalWidth / 2f
    val dotCenterY = chipHeight + gapPx + dotRadiusPx
    canvas.drawCircle(dotCenterX, dotCenterY, dotRadiusPx, Paint(Paint.ANTI_ALIAS_FLAG).apply { color = Color.parseColor("#FF00355C") })
    canvas.drawCircle(dotCenterX, dotCenterY, dotRadiusPx - dotStrokePx, Paint(Paint.ANTI_ALIAS_FLAG).apply { color = Color.parseColor("#FFC0D101") })

    return LabeledStopIcon(
        drawable = BitmapDrawable(context.resources, bitmap).apply { setBounds(0, 0, bitmap.width, bitmap.height) },
        dotAnchorX = dotCenterX / totalWidth,
        dotAnchorY = dotCenterY / totalHeight,
    )
}
