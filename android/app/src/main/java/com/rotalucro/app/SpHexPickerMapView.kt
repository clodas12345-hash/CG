package com.rotalucro.app

import android.annotation.SuppressLint
import android.content.Context
import android.graphics.Color
import android.graphics.Typeface
import android.graphics.drawable.GradientDrawable
import android.util.AttributeSet
import android.view.Gravity
import android.view.MotionEvent
import android.widget.Button
import android.widget.FrameLayout
import android.widget.TextView
import org.osmdroid.config.Configuration
import org.osmdroid.events.DelayedMapListener
import org.osmdroid.events.MapEventsReceiver
import org.osmdroid.events.MapListener
import org.osmdroid.events.ScrollEvent
import org.osmdroid.events.ZoomEvent
import org.osmdroid.tileprovider.tilesource.TileSourceFactory
import org.osmdroid.util.GeoPoint
import org.osmdroid.views.CustomZoomButtonsController
import org.osmdroid.views.MapView
import org.osmdroid.views.overlay.MapEventsOverlay
import org.osmdroid.views.overlay.Polygon
import java.io.File
import kotlin.math.PI
import kotlin.math.cos
import kotlin.math.sin
import kotlin.math.sqrt

class SpHexPickerMapView @JvmOverloads constructor(
    context: Context,
    attrs: AttributeSet? = null,
    defStyleAttr: Int = 0
) : FrameLayout(context, attrs, defStyleAttr) {

    var onPreferredKeysChanged: ((Set<String>) -> Unit)? = null

    private val density = context.resources.displayMetrics.density
    private var mapView: MapView? = null
    private var badgeView: TextView? = null
    private var zoomPromptBtn: Button? = null
    private var placeholderView: TextView? = null
    private var initialized = false
    private var initFailed = false

    private var gridMode: String = "a" // "a" = 500 m² exato | "z" = 500 m entre centros
    private var brushRadius: Int = 0
    private var paintAddMode: Boolean = true
    private var preferredKeys: MutableSet<String> = linkedSetOf()

    private val spCenter = GeoPoint(RideStorage.SP_CENTER_LAT, RideStorage.SP_CENTER_LNG)

    init {
        background = GradientDrawable().apply {
            shape = GradientDrawable.RECTANGLE
            cornerRadius = 12f * density
            setColor(Color.parseColor("#E2E8F0"))
            setStroke((1 * density).toInt().coerceAtLeast(1), Color.parseColor("#334155"))
        }
        placeholderView = TextView(context).apply {
            text = "Carregando mapa hexagonal de São Paulo…"
            textSize = 12f
            gravity = Gravity.CENTER
            setTextColor(Color.parseColor("#334155"))
        }
        addView(placeholderView, LayoutParams(LayoutParams.MATCH_PARENT, LayoutParams.MATCH_PARENT))
    }

    fun ensureInitialized() {
        if (initialized || initFailed) return
        try {
            val cfg = Configuration.getInstance()
            cfg.userAgentValue = "ClickCertoGKD/1.2 (${context.packageName}; Android)"
            val baseDir = File(context.cacheDir, "osmdroid").apply { mkdirs() }
            cfg.osmdroidBasePath = baseDir
            cfg.osmdroidTileCache = File(baseDir, "tiles").apply { mkdirs() }

            val mv = MapView(context).apply {
                setTileSource(TileSourceFactory.MAPNIK)
                setMultiTouchControls(true)
                isTilesScaledToDpi = true
                minZoomLevel = 10.0
                maxZoomLevel = 19.5
                zoomController.setVisibility(CustomZoomButtonsController.Visibility.SHOW_AND_FADEOUT)
                overlayManager.tilesOverlay.setColorFilter(null)
                controller.setZoom(if (gridMode == "a") 17.0 else 12.5)
                controller.setCenter(spCenter)
            }

            @SuppressLint("ClickableViewAccessibility")
            val touchListener = OnTouchListener { v, event ->
                when (event.actionMasked) {
                    MotionEvent.ACTION_DOWN, MotionEvent.ACTION_MOVE, MotionEvent.ACTION_POINTER_DOWN -> {
                        v.parent?.requestDisallowInterceptTouchEvent(true)
                    }
                    MotionEvent.ACTION_UP, MotionEvent.ACTION_CANCEL -> {
                        v.parent?.requestDisallowInterceptTouchEvent(false)
                    }
                }
                false
            }
            mv.setOnTouchListener(touchListener)

            mv.addMapListener(
                DelayedMapListener(
                    object : MapListener {
                        override fun onScroll(event: ScrollEvent?): Boolean {
                            redraw()
                            return false
                        }

                        override fun onZoom(event: ZoomEvent?): Boolean {
                            redraw()
                            return false
                        }
                    },
                    180L
                )
            )

            removeAllViews()
            placeholderView = null
            mapView = mv
            addView(mv, LayoutParams(LayoutParams.MATCH_PARENT, LayoutParams.MATCH_PARENT))

            badgeView = TextView(context).apply {
                textSize = 10.5f
                typeface = Typeface.create(Typeface.DEFAULT, Typeface.BOLD)
                setTextColor(Color.WHITE)
                setPadding((9 * density).toInt(), (5 * density).toInt(), (9 * density).toInt(), (5 * density).toInt())
                background = GradientDrawable().apply {
                    shape = GradientDrawable.RECTANGLE
                    cornerRadius = 8f * density
                    setColor(Color.parseColor("#CC0B1220"))
                    setStroke((1 * density).toInt().coerceAtLeast(1), Color.parseColor("#334155"))
                }
            }
            addView(
                badgeView,
                LayoutParams(LayoutParams.WRAP_CONTENT, LayoutParams.WRAP_CONTENT).apply {
                    gravity = Gravity.TOP or Gravity.START
                    setMargins((10 * density).toInt(), (10 * density).toInt(), 0, 0)
                }
            )

            zoomPromptBtn = Button(context).apply {
                text = "Aproximar p/ ver 500 m²"
                isAllCaps = false
                textSize = 11f
                typeface = Typeface.create(Typeface.DEFAULT, Typeface.BOLD)
                setTextColor(Color.WHITE)
                minimumWidth = 0
                minWidth = 0
                minimumHeight = 0
                minHeight = 0
                setPadding((12 * density).toInt(), (6 * density).toInt(), (12 * density).toInt(), (6 * density).toInt())
                background = GradientDrawable().apply {
                    shape = GradientDrawable.RECTANGLE
                    cornerRadius = 8f * density
                    setColor(Color.parseColor("#E6059669"))
                }
                setOnClickListener {
                    mapView?.controller?.animateTo(mapView?.mapCenter ?: spCenter, 17.2, 260L)
                }
                visibility = GONE
            }
            addView(
                zoomPromptBtn,
                LayoutParams(LayoutParams.WRAP_CONTENT, (34 * density).toInt()).apply {
                    gravity = Gravity.BOTTOM or Gravity.CENTER_HORIZONTAL
                    setMargins(0, 0, 0, (12 * density).toInt())
                }
            )

            initialized = true
            mv.onResume()
            redraw()
        } catch (_: Throwable) {
            initFailed = true
            placeholderView?.text = "Mapa indisponível neste aparelho."
        }
    }

    fun setState(mode: String, keys: Set<String>, brush: Int, addMode: Boolean) {
        val modeChanged = gridMode != mode
        gridMode = if (mode == "z") "z" else "a"
        preferredKeys = LinkedHashSet(keys)
        brushRadius = brush.coerceIn(0, 2)
        paintAddMode = addMode
        if (initialized) {
            if (modeChanged) {
                val mv = mapView
                if (mv != null) {
                    if (gridMode == "a" && mv.zoomLevelDouble < 17.0) {
                        mv.controller.setZoom(17.2)
                    } else if (gridMode == "z" && mv.zoomLevelDouble > 14.5) {
                        mv.controller.setZoom(12.5)
                    }
                }
            }
            redraw()
        }
    }

    fun jumpTo(lat: Double, lng: Double) {
        val mv = mapView ?: return
        val zoom = if (gridMode == "a") 17.2 else 13.0
        mv.controller.animateTo(GeoPoint(lat, lng), zoom, 280L)
    }

    private fun handleMapTap(point: GeoPoint) {
        val spacing = RideStorage.spacingForHexMode(gridMode)
        val (q, r) = RideStorage.latLngToHexAxial(
            point.latitude,
            point.longitude,
            RideStorage.SP_CENTER_LAT,
            RideStorage.SP_CENTER_LNG,
            spacing
        )
        val centerKey = RideStorage.makeSpHexKey(gridMode, q, r)
        val shouldAdd = if (brushRadius == 0) centerKey !in preferredKeys else paintAddMode
        val affected = RideStorage.spBrushHexKeys(gridMode, q, r, brushRadius)
        for (k in affected) {
            if (shouldAdd) {
                if (preferredKeys.size < 4000) preferredKeys.add(k)
            } else {
                preferredKeys.remove(k)
            }
        }
        val snapshot = LinkedHashSet(preferredKeys)
        onPreferredKeysChanged?.invoke(snapshot)
        mapView?.post { redraw() }
    }

    private fun buildHexGeoVertices(center: GeoPoint, spacingMeters: Double): List<GeoPoint> {
        val metersPerDegLat = 111_320.0
        val metersPerDegLng = 111_320.0 * cos(Math.toRadians(center.latitude)).coerceAtLeast(0.1)
        val radius = (spacingMeters / sqrt(3.0)) * 0.985
        val pts = ArrayList<GeoPoint>(6)
        for (i in 0 until 6) {
            val angle = (60.0 * i - 30.0) * PI / 180.0
            val dx = radius * cos(angle)
            val dy = radius * sin(angle)
            pts.add(GeoPoint(center.latitude + dy / metersPerDegLat, center.longitude + dx / metersPerDegLng))
        }
        return pts
    }

    private fun redraw() {
        val mv = mapView ?: return
        try {
            mv.overlays.clear()

            // Receiver captura toques livres no mapa para marcar/desmarcar hexágonos
            mv.overlays.add(
                MapEventsOverlay(
                    object : MapEventsReceiver {
                        override fun singleTapConfirmedHelper(p: GeoPoint?): Boolean {
                            if (p != null) handleMapTap(p)
                            return true
                        }

                        override fun longPressHelper(p: GeoPoint?): Boolean = false
                    }
                )
            )

            val zoom = mv.zoomLevelDouble
            val box = mv.boundingBox
            val minGridZoom = if (gridMode == "a") 16.5 else 11.2
            zoomPromptBtn?.visibility = if (zoom < minGridZoom) VISIBLE else GONE
            zoomPromptBtn?.text = if (gridMode == "a") "Aproximar p/ ver 500 m²" else "Aproximar p/ ver grade 500 m"

            badgeView?.text = if (gridMode == "a") {
                "SP · 500 m² · ${preferredKeys.size} sel."
            } else {
                "SP · 500 m · ${preferredKeys.size} sel."
            }

            // 1) Desenha hexágonos já selecionados dentro da janela visível
            var drawnSelected = 0
            for (key in preferredKeys) {
                if (drawnSelected >= 320) break
                val parsed = RideStorage.parseSpHexKey(key) ?: continue
                val spacing = RideStorage.spacingForHexMode(parsed.first)
                val (cLat, cLng) = RideStorage.hexCenterLatLng(
                    parsed.second,
                    parsed.third,
                    RideStorage.SP_CENTER_LAT,
                    RideStorage.SP_CENTER_LNG,
                    spacing
                )
                if (!box.contains(cLat, cLng)) continue
                val poly = Polygon(mv).apply {
                    points = buildHexGeoVertices(GeoPoint(cLat, cLng), spacing)
                    fillPaint.color = Color.parseColor("#6610B981")
                    outlinePaint.color = Color.parseColor("#047857")
                    outlinePaint.strokeWidth = 1.6f * density
                    setOnClickListener { _, _, eventPos ->
                        if (eventPos != null) handleMapTap(eventPos)
                        true
                    }
                }
                mv.overlays.add(poly)
                drawnSelected++
            }

            // 2) Desenha a grade vazia visível somente em zoom adequado (fluidez total)
            if (zoom >= minGridZoom) {
                val spacing = RideStorage.spacingForHexMode(gridMode)
                val nw = RideStorage.latLngToHexAxial(box.latNorth, box.lonWest, RideStorage.SP_CENTER_LAT, RideStorage.SP_CENTER_LNG, spacing)
                val se = RideStorage.latLngToHexAxial(box.latSouth, box.lonEast, RideStorage.SP_CENTER_LAT, RideStorage.SP_CENTER_LNG, spacing)
                val ne = RideStorage.latLngToHexAxial(box.latNorth, box.lonEast, RideStorage.SP_CENTER_LAT, RideStorage.SP_CENTER_LNG, spacing)
                val sw = RideStorage.latLngToHexAxial(box.latSouth, box.lonWest, RideStorage.SP_CENTER_LAT, RideStorage.SP_CENTER_LNG, spacing)

                val minQ = minOf(nw.first, se.first, ne.first, sw.first) - 1
                val maxQ = maxOf(nw.first, se.first, ne.first, sw.first) + 1
                val minR = minOf(nw.second, se.second, ne.second, sw.second) - 1
                val maxR = maxOf(nw.second, se.second, ne.second, sw.second) + 1

                var drawnGrid = 0
                val maxCells = 280
                for (r in minR..maxR) {
                    if (drawnGrid >= maxCells) break
                    for (q in minQ..maxQ) {
                        if (drawnGrid >= maxCells) break
                        val key = RideStorage.makeSpHexKey(gridMode, q, r)
                        if (key in preferredKeys) continue
                        val (cLat, cLng) = RideStorage.hexCenterLatLng(
                            q,
                            r,
                            RideStorage.SP_CENTER_LAT,
                            RideStorage.SP_CENTER_LNG,
                            spacing
                        )
                        if (!box.contains(cLat, cLng)) continue
                        val poly = Polygon(mv).apply {
                            points = buildHexGeoVertices(GeoPoint(cLat, cLng), spacing)
                            fillPaint.color = Color.parseColor("#0A64748B")
                            outlinePaint.color = Color.parseColor("#59334155")
                            outlinePaint.strokeWidth = 0.85f * density
                            setOnClickListener { _, _, eventPos ->
                                if (eventPos != null) handleMapTap(eventPos)
                                true
                            }
                        }
                        mv.overlays.add(poly)
                        drawnGrid++
                    }
                }
            }

            mv.invalidate()
        } catch (_: Throwable) {
        }
    }

    fun onResume() {
        try {
            mapView?.onResume()
        } catch (_: Throwable) {
        }
    }

    fun onPause() {
        try {
            mapView?.onPause()
        } catch (_: Throwable) {
        }
    }
}
