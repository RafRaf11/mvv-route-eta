package de.mvvroute.app.ui.components

import androidx.core.graphics.drawable.toDrawable
import androidx.core.graphics.createBitmap
import androidx.core.graphics.toColorInt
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
import androidx.lifecycle.compose.LocalLifecycleOwner
import androidx.compose.ui.viewinterop.AndroidView
import androidx.compose.ui.graphics.luminance
import androidx.core.content.ContextCompat
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import de.mvvroute.app.R
import de.mvvroute.app.domain.model.MapPoint
import de.mvvroute.app.domain.model.RouteMapData
import org.osmdroid.config.Configuration
import org.osmdroid.events.MapListener
import org.osmdroid.events.ScrollEvent
import org.osmdroid.events.ZoomEvent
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
/** Below this zoom the station names would pile on top of each other, so only the dots are drawn. */
private const val LABEL_MIN_ZOOM = 14.5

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
    val dotIcon = remember(context) { stopDotIcon(context) }
    // Every stop marker with its two looks, so a zoom change can swap them without a rebuild.
    val stopMarkers = remember { ArrayList<Pair<Marker, LabeledStopIcon>>() }
    val labelsShown = remember { booleanArrayOf(false) }
    val userLocationIcon = remember(context) { ContextCompat.getDrawable(context, R.drawable.ic_user_location) }
    // `update` re-runs on every recomposition, so fitting the route each time would yank the map
    // back and undo any panning or zooming. Fit once per set of route data instead.
    val fittedRoute = remember { arrayOfNulls<RouteMapData>(1) }
    val handledCenterRequest = remember { intArrayOf(0) }
    // Dark map only while the app itself is dark, and only if not switched off in Settings.
    val darkMap = LocalDarkMapEnabled.current &&
        androidx.compose.material3.MaterialTheme.colorScheme.background.luminance() < 0.5f

    AndroidView(
        // Sizing is entirely up to the caller - a small thumbnail in one place, a full-screen
        // view in another - rather than a fixed height baked in here.
        modifier = modifier,
        factory = { context ->
            Configuration.getInstance().load(context, context.getSharedPreferences("osmdroid", Context.MODE_PRIVATE))
            MapView(context).apply {
                setTileSource(TileSourceFactory.MAPNIK)
                isTilesScaledToDpi = true
                setMultiTouchControls(true)
                // Pinch-to-zoom (above) is enough at thumbnail size; the +/- button overlay just
                // ate into the little space this view has, unlike the official app's plain preview.
                zoomController.setVisibility(org.osmdroid.views.CustomZoomButtonsController.Visibility.NEVER)
                addMapListener(object : MapListener {
                    override fun onScroll(event: ScrollEvent?) = false
                    override fun onZoom(event: ZoomEvent?): Boolean {
                        val show = zoomLevelDouble >= LABEL_MIN_ZOOM
                        if (show != labelsShown[0]) {
                            labelsShown[0] = show
                            applyStopIcons(stopMarkers, dotIcon, show)
                            invalidate()
                        }
                        return false
                    }
                })
                mapViewHolder[0] = this
            }
        },
        update = { mapView ->
            mapView.overlays.clear()
            // The original OSM map in light mode; a darkened one in dark mode (see MapTileFilters).
            mapView.overlayManager.tilesOverlay.setColorFilter(if (darkMap) MapTileFilters.dark else null)

            for (segment in mapData.segments) {
                val color = resolveLineColor(segment.lineShortName, lineColors).toArgb()
                // A light casing under each line keeps it readable over busy streets.
                mapView.overlays.add(
                    Polyline(mapView).apply {
                        setPoints(segment.points.map { GeoPoint(it.lat, it.lon) })
                        outlinePaint.color = if (darkMap) MapTileFilters.DARK_CASING else Color.WHITE
                        outlinePaint.strokeWidth = SEGMENT_STROKE_WIDTH_PX + 6f
                        outlinePaint.strokeCap = Paint.Cap.ROUND
                    },
                )
                val polyline = Polyline(mapView).apply {
                    setPoints(segment.points.map { GeoPoint(it.lat, it.lon) })
                    outlinePaint.color = color
                    outlinePaint.strokeWidth = SEGMENT_STROKE_WIDTH_PX
                    outlinePaint.strokeCap = Paint.Cap.ROUND
                }
                mapView.overlays.add(polyline)
            }

            stopMarkers.clear()
            labelsShown[0] = mapView.zoomLevelDouble >= LABEL_MIN_ZOOM
            // Walks between legs: white dots with a dark edge, the official app's footpath style.
            val density = mapView.resources.displayMetrics.density
            for (walk in mapData.walks) {
                val geo = walk.points.map { GeoPoint(it.lat, it.lon) }
                for ((width, color) in listOf(7f * density to "#661B2333".toColorInt(), 4.5f * density to Color.WHITE)) {
                    mapView.overlays.add(
                        Polyline(mapView).apply {
                            setPoints(geo)
                            outlinePaint.color = color
                            outlinePaint.strokeWidth = width
                            outlinePaint.strokeCap = Paint.Cap.ROUND
                            outlinePaint.pathEffect = android.graphics.DashPathEffect(floatArrayOf(0f, 9f * density), 0f)
                        },
                    )
                }
            }

            for (stop in mapData.stops) {
                val icon = labelIconCache.getOrPut(stop.name) { labeledStopIcon(context, stop.name) }
                val marker = Marker(mapView).apply {
                    position = GeoPoint(stop.point.lat, stop.point.lon)
                    title = stop.name
                }
                stopMarkers += marker to icon
                mapView.overlays.add(marker)
            }
            applyStopIcons(stopMarkers, dotIcon, labelsShown[0])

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
                // Stops plus walks, so a walk from the user's position is in view too.
                val points = (mapData.stops.map { it.point } + mapData.walks.flatMap { it.points })
                    .map { GeoPoint(it.lat, it.lon) }
                if (points.isNotEmpty()) {
                    val box = BoundingBox.fromGeoPoints(points).increaseByScale(1.3f)
                    // Only fit once the view has a real size: osmdroid's zoom maths on a detached or
                    // zero-sized view (a map scrolled out of the list mid-load) can hang.
                    fun fit() {
                        if (mapView.isAttachedToWindow && mapView.width > 0 && mapView.height > 0) {
                            runCatching { mapView.zoomToBoundingBox(box, false, BOUNDING_BOX_PADDING_PX) }
                        }
                    }
                    if (mapView.width > 0 && mapView.height > 0) mapView.post { fit() }
                    else mapView.addOnFirstLayoutListener { _, _, _, _, _ -> fit() }
                }
            }

            if (centerOnUserRequest != handledCenterRequest[0] && userLocation != null) {
                handledCenterRequest[0] = centerOnUserRequest
                mapView.post {
                    if (!mapView.isAttachedToWindow) return@post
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

/** Shows each stop as a named label when zoomed in, or just its dot when zoomed out. */
private fun applyStopIcons(markers: List<Pair<Marker, LabeledStopIcon>>, dot: LabeledStopIcon, showLabels: Boolean) {
    for ((marker, labeled) in markers) {
        val icon = if (showLabels) labeled else dot
        marker.icon = icon.drawable
        // Fractional anchor within the bitmap: the geo position belongs at the dot.
        marker.setAnchor(icon.dotAnchorX, icon.dotAnchorY)
    }
}

/** A plain stop dot: white with a dark ring, the way the reference app marks stops along a line. */
private fun stopDotIcon(context: Context): LabeledStopIcon {
    val density = context.resources.displayMetrics.density
    val radius = 6f * density
    val stroke = 2f * density
    val size = (radius * 2 + 2).toInt()
    val bitmap = createBitmap(size, size)
    val canvas = Canvas(bitmap)
    val c = size / 2f
    canvas.drawCircle(c, c, radius, Paint(Paint.ANTI_ALIAS_FLAG).apply { color = "#FF1B2333".toColorInt() })
    canvas.drawCircle(c, c, radius - stroke, Paint(Paint.ANTI_ALIAS_FLAG).apply { color = Color.WHITE })
    return LabeledStopIcon(
        drawable = bitmap.toDrawable(context.resources).apply { setBounds(0, 0, size, size) },
        dotAnchorX = 0.5f,
        dotAnchorY = 0.5f,
    )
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

    val bitmap = createBitmap(totalWidth.toInt().coerceAtLeast(1), totalHeight.toInt().coerceAtLeast(1))
    val canvas = Canvas(bitmap)

    val chipLeft = (totalWidth - chipWidth) / 2f
    val chipPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = "#E61B2333".toColorInt() }
    canvas.drawRoundRect(RectF(chipLeft, 0f, chipLeft + chipWidth, chipHeight), cornerRadiusPx, cornerRadiusPx, chipPaint)
    canvas.drawText(label, chipLeft + paddingXPx, chipHeight - paddingYPx - fontMetrics.descent, textPaint)

    val dotCenterX = totalWidth / 2f
    val dotCenterY = chipHeight + gapPx + dotRadiusPx
    canvas.drawCircle(dotCenterX, dotCenterY, dotRadiusPx, Paint(Paint.ANTI_ALIAS_FLAG).apply { color = "#FF1B2333".toColorInt() })
    canvas.drawCircle(dotCenterX, dotCenterY, dotRadiusPx - dotStrokePx, Paint(Paint.ANTI_ALIAS_FLAG).apply { color = Color.WHITE })

    return LabeledStopIcon(
        drawable = bitmap.toDrawable(context.resources).apply { setBounds(0, 0, bitmap.width, bitmap.height) },
        dotAnchorX = dotCenterX / totalWidth,
        dotAnchorY = dotCenterY / totalHeight,
    )
}
