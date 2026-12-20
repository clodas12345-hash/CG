package com.rotalucro.app

import android.annotation.SuppressLint
import android.content.Context
import android.graphics.Color
import android.graphics.DashPathEffect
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
import org.osmdroid.tileprovider.tilesource.XYTileSource
import org.osmdroid.util.BoundingBox
import org.osmdroid.util.GeoPoint
import org.osmdroid.views.CustomZoomButtonsController
import org.osmdroid.views.MapView
import org.osmdroid.views.overlay.MapEventsOverlay
import org.osmdroid.views.overlay.Polygon
import java.io.File
import kotlin.math.PI
import kotlin.math.abs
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
    private var appliedInitialViewport = false

    private var gridMode: String = "auto" // "auto" | "a" | "b" | "z" | "c" | "d" | "e"
    private var brushRadius: Int = 0
    private var paintAddMode: Boolean = true
    private var preferredKeys: MutableSet<String> = linkedSetOf()

    private val spCenter = GeoPoint(RideStorage.SP_CENTER_LAT, RideStorage.SP_CENTER_LNG)
    private var desiredCenter: GeoPoint = spCenter
    private var desiredZoom: Double = 11.0

    init {
        background = GradientDrawable().apply {
            shape = GradientDrawable.RECTANGLE
            cornerRadius = 12f * density
            setColor(Color.parseColor("#F8FAFC"))
            setStroke((1 * density).toInt().coerceAtLeast(1), Color.parseColor("#CBD5E1"))
        }
        placeholderView = TextView(context).apply {
            text = "Carregando mapa claro de São Paulo…"
            textSize = 12f
            gravity = Gravity.CENTER
            setTextColor(Color.parseColor("#334155"))
        }
        addView(placeholderView, LayoutParams(LayoutParams.MATCH_PARENT, LayoutParams.MATCH_PARENT))
    }

    private fun isValidPoint(p: GeoPoint?): Boolean =
        p != null &&
            (abs(p.latitude) > 0.1 || abs(p.longitude) > 0.1) &&
            p.latitude in -85.0..85.0 &&
            p.longitude in -180.0..180.0

    private fun currentSafeCenter(): GeoPoint {
        val c = mapView?.mapCenter
        val gp = if (c is GeoPoint) c else c?.let { GeoPoint(it.latitude, it.longitude) }
        return if (isValidPoint(gp)) gp!! else desiredCenter
    }

    private fun applyDesiredViewport(animate: Boolean) {
        val mv = mapView ?: return
        val target = if (isValidPoint(desiredCenter)) desiredCenter else spCenter
        mv.setExpectedCenter(target)
        if (mv.width > 0 && mv.height > 0 && animate) {
            mv.controller.animateTo(target, desiredZoom, 240L)
        } else {
            mv.controller.setZoom(desiredZoom)
            mv.controller.setCenter(target)
        }
        mv.post {
            val zNow = mv.zoomLevelDouble
            if (mv.width > 0 && mv.height > 0 && (!isValidPoint(currentSafeCenter()) || abs(zNow - desiredZoom) > 4.0)) {
                mv.controller.setZoom(desiredZoom)
                mv.controller.setCenter(target)
            }
            redraw()
        }
    }

    fun ensureInitialized() {
        if (initialized || initFailed) return
        try {
            val cfg = Configuration.getInstance()
            cfg.userAgentValue = "ClickCertoGKD/1.3 (${context.packageName}; Android)"
            val baseDir = File(context.cacheDir, "osmdroid").apply { mkdirs() }
            cfg.osmdroidBasePath = baseDir
            cfg.osmdroidTileCache = File(baseDir, "tiles").apply { mkdirs() }

            // Tile claro estilo Google Maps (fundo branco, vias nítidas, sem bloqueio do OSM)
            val brightTileSource = XYTileSource(
                "CartoVoyagerLight",
                0,
                20,
                256,
                ".png",
                arrayOf(
                    "https://a.basemaps.cartocdn.com/rastertiles/voyager/",
                    "https://b.basemaps.cartocdn.com/rastertiles/voyager/",
                    "https://c.basemaps.cartocdn.com/rastertiles/voyager/",
                    "https://d.basemaps.cartocdn.com/rastertiles/voyager/"
                )
            )

            desiredZoom = if (gridMode == "auto") 11.0 else RideStorage.idealZoomForHexTier(gridMode)
            desiredCenter = spCenter
            appliedInitialViewport = false

            val mv = MapView(context).apply {
                setTileSource(brightTileSource)
                setUseDataConnection(true)
                setBackgroundColor(Color.parseColor("#F8FAFC"))
                setMultiTouchControls(true)
                isTilesScaledToDpi = true
                minZoomLevel = 8.5
                maxZoomLevel = 19.5
                zoomController.setVisibility(CustomZoomButtonsController.Visibility.SHOW_AND_FADEOUT)
                overlayManager.tilesOverlay.setColorFilter(null)
                overlayManager.tilesOverlay.setLoadingBackgroundColor(Color.parseColor("#F1F5F9"))
                overlayManager.tilesOverlay.setLoadingLineColor(Color.parseColor("#E2E8F0"))
                setExpectedCenter(spCenter)
                controller.setZoom(desiredZoom)
                controller.setCenter(spCenter)
            }

            mv.addOnLayoutChangeListener { _, left, top, right, bottom, _, _, _, _ ->
                if (!appliedInitialViewport && right > left && bottom > top) {
                    appliedInitialViewport = true
                    mv.post {
                        mv.controller.setZoom(desiredZoom)
                        mv.controller.setCenter(if (isValidPoint(desiredCenter)) desiredCenter else spCenter)
                        redraw()
                    }
                }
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
                    160L
                )
            )

            removeAllViews()
            placeholderView = null
            mapView = mv
            addView(mv, LayoutParams(LayoutParams.MATCH_PARENT, LayoutParams.MATCH_PARENT))

            badgeView = TextView(context).apply {
                textSize = 10.5f
                typeface = Typeface.create(Typeface.DEFAULT, Typeface.BOLD)
                setTextColor(Color.parseColor("#0F172A"))
                setPadding((9 * density).toInt(), (5 * density).toInt(), (9 * density).toInt(), (5 * density).toInt())
                background = GradientDrawable().apply {
                    shape = GradientDrawable.RECTANGLE
                    cornerRadius = 8f * density
                    setColor(Color.parseColor("#EBFFFFFF"))
                    setStroke((1 * density).toInt().coerceAtLeast(1), Color.parseColor("#CBD5E1"))
                }
            }
            addView(
                badgeView,
                LayoutParams(LayoutParams.WRAP_CONTENT, LayoutParams.WRAP_CONTENT).apply {
                    gravity = Gravity.TOP or Gravity.START
                    setMargins((10 * density).toInt(), (10 * density).toInt(), 0, 0)
                }
            )

            val attribution = TextView(context).apply {
                text = "© OpenStreetMap · © CARTO"
                textSize = 9f
                setTextColor(Color.parseColor("#334155"))
                setPadding((6 * density).toInt(), (2 * density).toInt(), (6 * density).toInt(), (2 * density).toInt())
                background = GradientDrawable().apply {
                    cornerRadius = 4f * density
                    setColor(Color.parseColor("#E6FFFFFF"))
                }
            }
            addView(
                attribution,
                LayoutParams(LayoutParams.WRAP_CONTENT, LayoutParams.WRAP_CONTENT).apply {
                    gravity = Gravity.BOTTOM or Gravity.START
                    setMargins((8 * density).toInt(), 0, 0, (6 * density).toInt())
                }
            )

            zoomPromptBtn = Button(context).apply {
                text = "Aproximar p/ ver grade"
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
                    val mvCur = mapView ?: return@setOnClickListener
                    val tier = RideStorage.resolveActiveHexTier(gridMode, mvCur.zoomLevelDouble)
                    desiredCenter = currentSafeCenter()
                    desiredZoom = RideStorage.idealZoomForHexTier(tier)
                    applyDesiredViewport(animate = true)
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
            applyDesiredViewport(animate = false)
        } catch (_: Throwable) {
            initFailed = true
            placeholderView?.text = "Mapa indisponível neste aparelho."
        }
    }

    fun setState(mode: String, keys: Set<String>, brush: Int, addMode: Boolean) {
        val safeMode = if (mode == "auto" || mode in RideStorage.HEX_TIERS_FINE_TO_COARSE) mode else "auto"
        val modeChanged = gridMode != safeMode
        gridMode = safeMode
        preferredKeys = LinkedHashSet(keys)
        brushRadius = brush.coerceIn(0, 2)
        paintAddMode = addMode
        if (initialized) {
            if (modeChanged && safeMode != "auto") {
                desiredCenter = currentSafeCenter()
                desiredZoom = RideStorage.idealZoomForHexTier(safeMode)
                applyDesiredViewport(animate = appliedInitialViewport)
            } else {
                redraw()
            }
        } else {
            desiredZoom = if (safeMode == "auto") 11.0 else RideStorage.idealZoomForHexTier(safeMode)
        }
    }

    fun jumpTo(lat: Double, lng: Double, preferredZoom: Double? = null) {
        val target = GeoPoint(lat, lng)
        if (!isValidPoint(target)) return
        desiredCenter = target
        desiredZoom = if (gridMode == "auto") {
            preferredZoom ?: 12.5
        } else {
            RideStorage.idealZoomForHexTier(gridMode)
        }
        if (initialized) {
            applyDesiredViewport(animate = appliedInitialViewport)
        }
    }

    private fun handleMapTap(point: GeoPoint) {
        val mv = mapView ?: return
        // Evita gravar toques fantasmas em (0, 0) antes do mapa centralizar
        if (!isValidPoint(point)) return
        val activeTier = RideStorage.resolveActiveHexTier(gridMode, mv.zoomLevelDouble)
        val spacing = RideStorage.spacingForHexMode(activeTier)
        val (q, r) = RideStorage.latLngToHexAxial(
            point.latitude,
            point.longitude,
            RideStorage.SP_CENTER_LAT,
            RideStorage.SP_CENTER_LNG,
            spacing
        )
        preferredKeys = RideStorage.applySpHexBrush(
            preferredKeys,
            activeTier,
            q,
            r,
            brushRadius,
            paintAddMode
        )
        val snapshot = LinkedHashSet(preferredKeys)
        onPreferredKeysChanged?.invoke(snapshot)
        mv.post { redraw() }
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

    private fun isHexNearBounds(box: BoundingBox, cLat: Double, cLng: Double, tier: String): Boolean {
        val padMeters = RideStorage.spacingForHexMode(tier) * 0.75
        val padLat = padMeters / 111_320.0
        val padLng = padMeters / (111_320.0 * cos(Math.toRadians(RideStorage.SP_CENTER_LAT)).coerceAtLeast(0.1))
        return cLat >= box.latSouth - padLat &&
            cLat <= box.latNorth + padLat &&
            cLng >= box.lonWest - padLng &&
            cLng <= box.lonEast + padLng
    }

    private data class VisibleHex(
        val tier: String,
        val q: Int,
        val r: Int,
        val excluded: Boolean,
        val cLat: Double,
        val cLng: Double,
        val order: Int
    )

    private fun redraw() {
        val mv = mapView ?: return
        try {
            mv.overlays.clear()

            // Receiver captura toques livres no mapa para marcar/recortar hexágonos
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
            val boxValid = box.latNorth > box.latSouth &&
                box.lonEast > box.lonWest &&
                (abs(box.latNorth) > 0.1 || abs(box.lonEast) > 0.1)

            val activeTier = RideStorage.resolveActiveHexTier(gridMode, zoom)
            val activeIdx = RideStorage.HEX_TIERS_FINE_TO_COARSE.indexOf(activeTier)
            val minGridZoom = RideStorage.minZoomForHexTier(activeTier)
            val needsZoomPrompt = gridMode != "auto" && zoom < minGridZoom

            zoomPromptBtn?.visibility = if (needsZoomPrompt) VISIBLE else GONE
            zoomPromptBtn?.text = "Aproximar p/ ver ${RideStorage.labelForHexTier(activeTier)}"

            val posCount = preferredKeys.count { !RideStorage.isSpHexExclusion(it) }
            val prefix = if (gridMode == "auto") "Auto · " else ""
            badgeView?.text = "$prefix${RideStorage.labelForHexTier(activeTier)} · $posCount reg."

            if (!boxValid) {
                mv.invalidate()
                return
            }

            // 1) Desenha hexágonos selecionados de todas as escalas (macros abaixo, micros e recortes acima)
            val visible = mutableListOf<VisibleHex>()
            for (rawKey in preferredKeys) {
                val parsed = RideStorage.parseSpHexKey(rawKey) ?: continue
                val tier = parsed.first
                val spacing = RideStorage.spacingForHexMode(tier)
                val (cLat, cLng) = RideStorage.hexCenterLatLng(
                    parsed.second,
                    parsed.third,
                    RideStorage.SP_CENTER_LAT,
                    RideStorage.SP_CENTER_LNG,
                    spacing
                )
                if (!isHexNearBounds(box, cLat, cLng, tier)) continue
                val excluded = RideStorage.isSpHexExclusion(rawKey)
                val tIdx = RideStorage.HEX_TIERS_FINE_TO_COARSE.indexOf(tier)
                visible.add(
                    VisibleHex(
                        tier = tier,
                        q = parsed.second,
                        r = parsed.third,
                        excluded = excluded,
                        cLat = cLat,
                        cLng = cLng,
                        order = -tIdx * 2 + if (excluded) 1 else 0
                    )
                )
            }
            visible.sortBy { it.order }

            var drawnSelected = 0
            for (item in visible) {
                if (drawnSelected >= 340) break
                val itemIdx = RideStorage.HEX_TIERS_FINE_TO_COARSE.indexOf(item.tier)
                val isCoarser = itemIdx > activeIdx
                val isSame = item.tier == activeTier
                val spacing = RideStorage.spacingForHexMode(item.tier)
                val poly = Polygon(mv).apply {
                    points = buildHexGeoVertices(GeoPoint(item.cLat, item.cLng), spacing)
                    if (item.excluded) {
                        fillPaint.color = Color.parseColor("#52F43F5E")
                        outlinePaint.color = Color.parseColor("#BE123C")
                        outlinePaint.strokeWidth = 1.5f * density
                        outlinePaint.pathEffect = DashPathEffect(floatArrayOf(6f * density, 4f * density), 0f)
                    } else if (isCoarser) {
                        fillPaint.color = Color.parseColor("#3634D399")
                        outlinePaint.color = Color.parseColor("#B8059669")
                        outlinePaint.strokeWidth = 1.4f * density
                    } else {
                        fillPaint.color = Color.parseColor(if (isSame) "#6B10B981" else "#5C10B981")
                        outlinePaint.color = Color.parseColor("#047857")
                        outlinePaint.strokeWidth = (if (isSame) 1.8f else 1.2f) * density
                    }
                    setOnClickListener { _, _, eventPos ->
                        if (eventPos != null) handleMapTap(eventPos)
                        true
                    }
                }
                mv.overlays.add(poly)
                drawnSelected++
            }

            // 2) Desenha a grade vazia da escala ativa (cresce ao afastar zoom, diminui ao aproximar!)
            if (zoom >= minGridZoom) {
                val spacing = RideStorage.spacingForHexMode(activeTier)
                val nw = RideStorage.latLngToHexAxial(box.latNorth, box.lonWest, RideStorage.SP_CENTER_LAT, RideStorage.SP_CENTER_LNG, spacing)
                val se = RideStorage.latLngToHexAxial(box.latSouth, box.lonEast, RideStorage.SP_CENTER_LAT, RideStorage.SP_CENTER_LNG, spacing)
                val ne = RideStorage.latLngToHexAxial(box.latNorth, box.lonEast, RideStorage.SP_CENTER_LAT, RideStorage.SP_CENTER_LNG, spacing)
                val sw = RideStorage.latLngToHexAxial(box.latSouth, box.lonWest, RideStorage.SP_CENTER_LAT, RideStorage.SP_CENTER_LNG, spacing)

                val minQ = minOf(nw.first, se.first, ne.first, sw.first) - 1
                val maxQ = maxOf(nw.first, se.first, ne.first, sw.first) + 1
                val minR = minOf(nw.second, se.second, ne.second, sw.second) - 1
                val maxR = maxOf(nw.second, se.second, ne.second, sw.second) + 1

                var drawnGrid = 0
                val maxCells = 260
                for (r in minR..maxR) {
                    if (drawnGrid >= maxCells) break
                    for (q in minQ..maxQ) {
                        if (drawnGrid >= maxCells) break
                        val key = RideStorage.makeSpHexKey(activeTier, q, r)
                        if (key in preferredKeys || "!$key" in preferredKeys) continue
                        val (cLat, cLng) = RideStorage.hexCenterLatLng(
                            q,
                            r,
                            RideStorage.SP_CENTER_LAT,
                            RideStorage.SP_CENTER_LNG,
                            spacing
                        )
                        if (!isHexNearBounds(box, cLat, cLng, activeTier)) continue
                        val poly = Polygon(mv).apply {
                            points = buildHexGeoVertices(GeoPoint(cLat, cLng), spacing)
                            fillPaint.color = Color.parseColor("#0D64748B")
                            outlinePaint.color = Color.parseColor("#66334155")
                            outlinePaint.strokeWidth = (if (activeTier == "e" || activeTier == "d") 1.0f else 0.85f) * density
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
            if (initialized && !appliedInitialViewport) {
                applyDesiredViewport(animate = false)
            }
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
