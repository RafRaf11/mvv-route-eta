package de.mvvroute.app.ui.components

import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.remember
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.toArgb
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalLifecycleOwner
import androidx.compose.ui.unit.dp
import androidx.compose.ui.viewinterop.AndroidView
import androidx.core.content.ContextCompat
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import de.mvvroute.app.R
import de.mvvroute.app.domain.model.RouteMapData
import org.osmdroid.config.Configuration
import org.osmdroid.tileprovider.tilesource.TileSourceFactory
import org.osmdroid.util.BoundingBox
import org.osmdroid.util.GeoPoint
import org.osmdroid.views.MapView
import org.osmdroid.views.overlay.Marker
import org.osmdroid.views.overlay.Polyline

private const val SEGMENT_STROKE_WIDTH_PX = 10f
private const val BOUNDING_BOX_PADDING_PX = 48

/**
 * A pannable OSM-tile map showing a journey's legs as colored straight lines with stop markers -
 * the MVV-App's own map view, minus the real street/rail path: this GTFS feed has no shapes.txt
 * data, so [RouteMapData]'s segments are "as the crow flies" between each leg's stops, not the
 * actual route geometry.
 */
@Composable
fun RouteMapView(mapData: RouteMapData, lineColors: Map<String, String>, modifier: Modifier = Modifier) {
    val context = LocalContext.current
    val lifecycleOwner = LocalLifecycleOwner.current
    val mapViewHolder = remember { arrayOfNulls<MapView>(1) }
    val stopMarkerIcon = remember(context) { ContextCompat.getDrawable(context, R.drawable.marker_stop) }

    AndroidView(
        modifier = modifier.fillMaxWidth().height(120.dp),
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
                    setPoints(
                        listOf(
                            GeoPoint(segment.from.lat, segment.from.lon),
                            GeoPoint(segment.to.lat, segment.to.lon),
                        ),
                    )
                    outlinePaint.color = color
                    outlinePaint.strokeWidth = SEGMENT_STROKE_WIDTH_PX
                }
                mapView.overlays.add(polyline)
            }

            for (stop in mapData.stops) {
                val marker = Marker(mapView).apply {
                    position = GeoPoint(stop.point.lat, stop.point.lon)
                    title = stop.name
                    icon = stopMarkerIcon
                    setAnchor(Marker.ANCHOR_CENTER, Marker.ANCHOR_CENTER)
                }
                mapView.overlays.add(marker)
            }

            val points = mapData.stops.map { GeoPoint(it.point.lat, it.point.lon) }
            if (points.isNotEmpty()) {
                val box = BoundingBox.fromGeoPoints(points).increaseByScale(1.3f)
                mapView.post { mapView.zoomToBoundingBox(box, false, BOUNDING_BOX_PADDING_PX) }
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
