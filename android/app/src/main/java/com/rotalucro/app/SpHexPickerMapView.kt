package com.rotalucro.app

import android.annotation.SuppressLint
import android.content.Context
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.CornerPathEffect
import android.graphics.Paint
import android.graphics.Path
import android.graphics.Point
import android.graphics.Typeface
import android.graphics.drawable.GradientDrawable
import android.util.AttributeSet
import android.view.Gravity
import android.view.MotionEvent
import android.view.View
import android.widget.Button
import android.widget.FrameLayout
import android.widget.TextView
import org.osmdroid.config.Configuration
import org.osmdroid.events.DelayedMapListener
import org.osmdroid.events.MapEventsReceiver
import org.osmdroid.events.MapListener
import org.osmdroid.events.ScrollEvent
import org.osmdroid.events.ZoomEvent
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
import kotlin.math.hypot
import kotlin.math.sin
import kotlin.math.sqrt

class SpHexPickerMapView @JvmOverloads constructor(
    context: Context,
    attrs: AttributeSet? = null,
    defStyleAttr: Int = 0
) : FrameLayout(context, attrs, defStyleAttr) {

    var onPreferredKeysChanged: ((Set<String>) -> Unit)? = null
    var onPolygonDrawn: ((tier: String, polygon: List<Pair<Double, Double>>) -> Unit)? = null
    var onPendingStrokesChanged: ((Boolean) -> Unit)? = null

    private val density = context.resources.displayMetrics.density
    private var mapView: MapView? = null
    private var drawOverlay: FreehandDrawOverlayView? = null
    private var badgeView: TextView? = null
    private var zoomPromptBtn: Button? = null
    private var placeholderView: TextView? = null
    private var initialized = false
    private var initFailed = false
    private var appliedInitialViewport = false

    private var gridMode: String = "auto" // "auto" | "a" | "b" | "z" | "c" | "d" | "e"
    private var brushRadius: Int = 0
    private var paintAddMode: Boolean = true
    private var pencilMode: Boolean = false
    private var riskTheme: Boolean = false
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

            // Mapa claro padrão Google Maps em português (ruas e avenidas nítidas, sem marca d'água)
            val brightTileSource = createGoogleLightTileSource()

            desiredZoom = if (gridMode == "auto") 11.0 else RideStorage.idealZoomForHexTier(gridMode)
            desiredCenter = spCenter
            appliedInitialViewport = false

            val mv = NoDoubleTapMapView(context).apply {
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
                            drawOverlay?.invalidate()
                            return false
                        }

                        override fun onZoom(event: ZoomEvent?): Boolean {
                            redraw()
                            drawOverlay?.invalidate()
                            return false
                        }
                    },
                    260L
                )
            )

            removeAllViews()
            placeholderView = null
            mapView = mv
            addView(mv, LayoutParams(LayoutParams.MATCH_PARENT, LayoutParams.MATCH_PARENT))

            val overlay = FreehandDrawOverlayView(context).apply {
                visibility = if (pencilMode) VISIBLE else GONE
            }
            drawOverlay = overlay
            addView(overlay, LayoutParams(LayoutParams.MATCH_PARENT, LayoutParams.MATCH_PARENT))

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
                text = "© Google Maps"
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
                    setColor(Color.parseColor(if (riskTheme) "#E6DC2626" else "#E6059669"))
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
        preferredKeys = RideStorage.sanitizeSpHexKeys(keys)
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

    fun setRiskTheme(isRisk: Boolean) {
        if (riskTheme == isRisk) return
        riskTheme = isRisk
        (zoomPromptBtn?.background as? GradientDrawable)?.setColor(
            Color.parseColor(if (riskTheme) "#E6DC2626" else "#E6059669")
        )
        drawOverlay?.applyTheme(riskTheme)
        if (initialized) {
            redraw()
        }
    }

    fun setPencilMode(enabled: Boolean) {
        pencilMode = enabled
        drawOverlay?.visibility = if (enabled || (drawOverlay?.hasPending() == true)) VISIBLE else GONE
        drawOverlay?.invalidate()
    }

    fun isPencilMode(): Boolean = pencilMode

    fun hasPendingDrawing(): Boolean = drawOverlay?.hasPending() == true

    fun undoLastPendingStroke(): Boolean {
        val ov = drawOverlay ?: return false
        val undone = ov.undoLastStroke()
        if (undone && !pencilMode && !ov.hasPending()) {
            ov.visibility = GONE
        }
        return undone
    }

    fun clearPendingDrawing() {
        drawOverlay?.clearAllStrokes()
        if (!pencilMode) {
            drawOverlay?.visibility = GONE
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

    fun getViewport(): Triple<Double, Double, Double> {
        val mv = mapView
        val center = if (mv != null) currentSafeCenter() else desiredCenter
        val zoom = mv?.zoomLevelDouble ?: desiredZoom
        return Triple(center.latitude, center.longitude, zoom)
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
            val unitLabel = if (riskTheme) "risco" else "reg."
            badgeView?.text = "$prefix${RideStorage.labelForHexTier(activeTier)} · $posCount $unitLabel"

            if (!boxValid) {
                mv.invalidate()
                return
            }

            // 1) Desenha hexágonos selecionados de todas as escalas (macros abaixo, micros acima — sempre verdes!)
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
                val tIdx = RideStorage.HEX_TIERS_FINE_TO_COARSE.indexOf(tier)
                visible.add(
                    VisibleHex(
                        tier = tier,
                        q = parsed.second,
                        r = parsed.third,
                        excluded = false,
                        cLat = cLat,
                        cLng = cLng,
                        order = -tIdx * 2
                    )
                )
            }
            visible.sortBy { it.order }

            var drawnSelected = 0
            for (item in visible) {
                if (drawnSelected >= 200) break
                val itemIdx = RideStorage.HEX_TIERS_FINE_TO_COARSE.indexOf(item.tier)
                val isCoarser = itemIdx > activeIdx
                val isSame = item.tier == activeTier
                val spacing = RideStorage.spacingForHexMode(item.tier)
                val poly = Polygon(mv).apply {
                    points = buildHexGeoVertices(GeoPoint(item.cLat, item.cLng), spacing)
                    if (isCoarser) {
                        fillPaint.color = Color.parseColor(if (riskTheme) "#36F87171" else "#3634D399")
                        outlinePaint.color = Color.parseColor(if (riskTheme) "#B8DC2626" else "#B8059669")
                        outlinePaint.strokeWidth = 1.4f * density
                    } else {
                        fillPaint.color = Color.parseColor(
                            if (riskTheme) {
                                if (isSame) "#6BEF4444" else "#5CEF4444"
                            } else {
                                if (isSame) "#6B10B981" else "#5C10B981"
                            }
                        )
                        outlinePaint.color = Color.parseColor(if (riskTheme) "#991B1B" else "#047857")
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
                val maxCells = 130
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

    private data class DrawPt(
        val x: Float,
        val y: Float,
        val lat: Double,
        val lng: Double
    )

    private data class SegInter(
        val x: Float,
        val y: Float,
        val lat: Double,
        val lng: Double,
        val tA: Float,
        val tB: Float
    )

    private data class JunctionStop(
        val pos: Double,
        val nodeId: Int,
        val pt: DrawPt
    )

    private data class PolyEdge(
        val id: Int,
        val u: Int,
        val v: Int,
        val pts: List<DrawPt>
    )

    private inner class FreehandDrawOverlayView(context: Context) : View(context) {
        private val pendingStrokes = mutableListOf<MutableList<GeoPoint>>()
        private val activeStroke = mutableListOf<GeoPoint>()
        private var previewClosedPts: List<DrawPt>? = null
        private var lastTouchX = 0f
        private var lastTouchY = 0f
        private var isDrawingNow = false
        private val tmpPoint = Point()
        private val drawPath = Path()
        private val previewPath = Path()

        private val strokePaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            color = Color.parseColor(if (riskTheme) "#DC2626" else "#059669")
            style = Paint.Style.STROKE
            strokeWidth = 3.8f * density
            strokeCap = Paint.Cap.ROUND
            strokeJoin = Paint.Join.ROUND
            pathEffect = CornerPathEffect(6f * density)
        }

        private val glowPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            color = Color.parseColor(if (riskTheme) "#4DF87171" else "#4D34D399")
            style = Paint.Style.STROKE
            strokeWidth = 9.5f * density
            strokeCap = Paint.Cap.ROUND
            strokeJoin = Paint.Join.ROUND
            pathEffect = CornerPathEffect(6f * density)
        }

        private val previewFillPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            color = Color.parseColor(if (riskTheme) "#4AEF4444" else "#4A10B981")
            style = Paint.Style.FILL
        }

        private val endpointFillPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            color = Color.parseColor(if (riskTheme) "#EF4444" else "#10B981")
            style = Paint.Style.FILL
        }

        private val endpointRingPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            color = Color.WHITE
            style = Paint.Style.STROKE
            strokeWidth = 2f * density
        }

        fun applyTheme(isRisk: Boolean) {
            strokePaint.color = Color.parseColor(if (isRisk) "#DC2626" else "#059669")
            glowPaint.color = Color.parseColor(if (isRisk) "#4DF87171" else "#4D34D399")
            previewFillPaint.color = Color.parseColor(if (isRisk) "#4AEF4444" else "#4A10B981")
            endpointFillPaint.color = Color.parseColor(if (isRisk) "#EF4444" else "#10B981")
            invalidate()
        }

        fun hasPending(): Boolean = pendingStrokes.isNotEmpty() || activeStroke.isNotEmpty()

        fun undoLastStroke(): Boolean {
            if (activeStroke.isNotEmpty()) {
                activeStroke.clear()
                isDrawingNow = false
                previewClosedPts = null
                invalidate()
                onPendingStrokesChanged?.invoke(hasPending())
                return true
            }
            if (pendingStrokes.isNotEmpty()) {
                pendingStrokes.removeAt(pendingStrokes.lastIndex)
                previewClosedPts = null
                invalidate()
                onPendingStrokesChanged?.invoke(hasPending())
                return true
            }
            return false
        }

        fun clearAllStrokes() {
            pendingStrokes.clear()
            activeStroke.clear()
            previewClosedPts = null
            isDrawingNow = false
            invalidate()
            onPendingStrokesChanged?.invoke(false)
        }

        @SuppressLint("ClickableViewAccessibility")
        override fun onTouchEvent(event: MotionEvent): Boolean {
            if (!pencilMode) return false
            val mv = mapView ?: return false

            when (event.actionMasked) {
                MotionEvent.ACTION_DOWN -> {
                    parent?.requestDisallowInterceptTouchEvent(true)
                    isDrawingNow = true
                    activeStroke.clear()
                    val gp = mv.projection.fromPixels(event.x.toInt(), event.y.toInt())
                    activeStroke.add(GeoPoint(gp.latitude, gp.longitude))
                    lastTouchX = event.x
                    lastTouchY = event.y
                    previewClosedPts = null
                    invalidate()
                    return true
                }

                MotionEvent.ACTION_MOVE -> {
                    if (!isDrawingNow) return true
                    parent?.requestDisallowInterceptTouchEvent(true)
                    val distPx = hypot(event.x - lastTouchX, event.y - lastTouchY)
                    if (distPx >= 7f * density) {
                        val gp = mv.projection.fromPixels(event.x.toInt(), event.y.toInt())
                        activeStroke.add(GeoPoint(gp.latitude, gp.longitude))
                        lastTouchX = event.x
                        lastTouchY = event.y
                        val allStrokes = buildList {
                            addAll(pendingStrokes)
                            if (activeStroke.size >= 2) add(activeStroke)
                        }
                        previewClosedPts = detectClosedPolygonPts(allStrokes, mv, allowWideSnap = false)
                        invalidate()
                    }
                    return true
                }

                MotionEvent.ACTION_UP, MotionEvent.ACTION_CANCEL -> {
                    parent?.requestDisallowInterceptTouchEvent(false)
                    if (!isDrawingNow) return true
                    isDrawingNow = false

                    val gp = mv.projection.fromPixels(event.x.toInt(), event.y.toInt())
                    if (activeStroke.isEmpty() || hypot(event.x - lastTouchX, event.y - lastTouchY) >= 2f * density) {
                        activeStroke.add(GeoPoint(gp.latitude, gp.longitude))
                    }

                    if (activeStroke.size >= 2) {
                        pendingStrokes.add(ArrayList(activeStroke))
                    }
                    activeStroke.clear()

                    val closed = detectClosedPolygonPts(pendingStrokes, mv, allowWideSnap = true)
                    if (closed != null && closed.size >= 3) {
                        val activeTier = RideStorage.resolveActiveHexTier(gridMode, mv.zoomLevelDouble)
                        val latLngPoly = closed.map { it.lat to it.lng }
                        pendingStrokes.clear()
                        previewClosedPts = null
                        onPendingStrokesChanged?.invoke(false)
                        invalidate()
                        onPolygonDrawn?.invoke(activeTier, latLngPoly)
                    } else {
                        previewClosedPts = null
                        onPendingStrokesChanged?.invoke(hasPending())
                        invalidate()
                    }
                    return true
                }
            }
            return true
        }

        override fun onDraw(canvas: Canvas) {
            super.onDraw(canvas)
            val mv = mapView ?: return

            val preview = previewClosedPts
            if (preview != null && preview.size >= 3) {
                previewPath.reset()
                previewPath.moveTo(preview[0].x, preview[0].y)
                for (i in 1 until preview.size) {
                    previewPath.lineTo(preview[i].x, preview[i].y)
                }
                previewPath.close()
                canvas.drawPath(previewPath, previewFillPaint)
            }

            fun drawGeoStroke(stroke: List<GeoPoint>) {
                if (stroke.isEmpty()) return
                val screenPts = ArrayList<Point>(stroke.size)
                for (gp in stroke) {
                    mv.projection.toPixels(gp, tmpPoint)
                    screenPts.add(Point(tmpPoint.x, tmpPoint.y))
                }
                if (screenPts.size >= 2) {
                    drawPath.reset()
                    drawPath.moveTo(screenPts[0].x.toFloat(), screenPts[0].y.toFloat())
                    for (i in 1 until screenPts.size) {
                        drawPath.lineTo(screenPts[i].x.toFloat(), screenPts[i].y.toFloat())
                    }
                    canvas.drawPath(drawPath, glowPaint)
                    canvas.drawPath(drawPath, strokePaint)
                }
                val start = screenPts.first()
                val end = screenPts.last()
                canvas.drawCircle(start.x.toFloat(), start.y.toFloat(), 5.5f * density, endpointFillPaint)
                canvas.drawCircle(start.x.toFloat(), start.y.toFloat(), 5.5f * density, endpointRingPaint)
                if (screenPts.size >= 2) {
                    canvas.drawCircle(end.x.toFloat(), end.y.toFloat(), 5.5f * density, endpointFillPaint)
                    canvas.drawCircle(end.x.toFloat(), end.y.toFloat(), 5.5f * density, endpointRingPaint)
                }
            }

            for (s in pendingStrokes) drawGeoStroke(s)
            if (activeStroke.isNotEmpty()) drawGeoStroke(activeStroke)
        }
    }

    private fun segmentIntersect(a1: DrawPt, a2: DrawPt, b1: DrawPt, b2: DrawPt): SegInter? {
        val dax = a2.x - a1.x
        val day = a2.y - a1.y
        val dbx = b2.x - b1.x
        val dby = b2.y - b1.y
        val den = dax * dby - day * dbx
        if (abs(den) < 1e-4f) return null
        val dx = b1.x - a1.x
        val dy = b1.y - a1.y
        val tA = (dx * dby - dy * dbx) / den
        val tB = (dx * day - dy * dax) / den
        if (tA in 0f..1f && tB in 0f..1f) {
            return SegInter(
                x = a1.x + dax * tA,
                y = a1.y + day * tA,
                lat = a1.lat + (a2.lat - a1.lat) * tA,
                lng = a1.lng + (a2.lng - a1.lng) * tA,
                tA = tA,
                tB = tB
            )
        }
        return null
    }

    private fun projectPointOnSeg(p: DrawPt, a: DrawPt, b: DrawPt): Pair<Float, DrawPt> {
        val dx = b.x - a.x
        val dy = b.y - a.y
        val lenSq = dx * dx + dy * dy
        val t = if (lenSq < 1e-4f) 0f else (((p.x - a.x) * dx + (p.y - a.y) * dy) / lenSq).coerceIn(0f, 1f)
        return t to DrawPt(
            x = a.x + dx * t,
            y = a.y + dy * t,
            lat = a.lat + (b.lat - a.lat) * t,
            lng = a.lng + (b.lng - a.lng) * t
        )
    }

    private fun polygonAreaPx(pts: List<DrawPt>): Float {
        if (pts.size < 3) return 0f
        var sum = 0f
        var j = pts.size - 1
        for (i in pts.indices) {
            sum += (pts[j].x + pts[i].x) * (pts[j].y - pts[i].y)
            j = i
        }
        return abs(sum) * 0.5f
    }

    private fun detectClosedPolygonPts(
        rawStrokes: List<List<GeoPoint>>,
        mv: MapView,
        allowWideSnap: Boolean
    ): List<DrawPt>? {
        if (rawStrokes.isEmpty()) return null
        val minAreaPx = 210f * density * density
        val tmp = Point()
        val strokes = ArrayList<List<DrawPt>>(rawStrokes.size)

        for (rs in rawStrokes) {
            val pts = ArrayList<DrawPt>(rs.size)
            for (gp in rs) {
                mv.projection.toPixels(gp, tmp)
                val x = tmp.x.toFloat()
                val y = tmp.y.toFloat()
                if (pts.isEmpty() || hypot(x - pts.last().x, y - pts.last().y) >= 2.5f) {
                    pts.add(DrawPt(x, y, gp.latitude, gp.longitude))
                }
            }
            if (pts.size >= 2) strokes.add(pts)
        }
        if (strokes.isEmpty()) return null

        // 1) Verifica fechamento em um único traço (auto-interseção ou encontro início↔fim)
        for (sIdx in strokes.indices.reversed()) {
            val pts = strokes[sIdx]
            if (pts.size < 4) continue
            for (i in 0 until pts.size - 3) {
                for (j in (i + 2) until pts.size - 1) {
                    val inter = segmentIntersect(pts[i], pts[i + 1], pts[j], pts[j + 1]) ?: continue
                    val hitPt = DrawPt(inter.x, inter.y, inter.lat, inter.lng)
                    val loop = ArrayList<DrawPt>(j - i + 2)
                    loop.add(hitPt)
                    for (k in (i + 1)..j) loop.add(pts[k])
                    if (loop.size >= 4 && polygonAreaPx(loop) >= minAreaPx) {
                        return loop
                    }
                }
            }
            var totalLen = 0f
            for (i in 0 until pts.size - 1) {
                totalLen += hypot(pts[i + 1].x - pts[i].x, pts[i + 1].y - pts[i].y)
            }
            val snapCloseDist = (if (allowWideSnap) 40f else 22f) * density
            if (pts.size >= 5 && totalLen >= 58f * density) {
                val endDist = hypot(pts.last().x - pts.first().x, pts.last().y - pts.first().y)
                if (endDist <= snapCloseDist && polygonAreaPx(pts) >= minAreaPx) {
                    return pts
                }
            }
        }

        // 2) Encontro entre múltiplos traços (cruzamentos e/ou junções de pontas formando polígono fechado)
        if (strokes.size < 2) return null

        val stopsPerStroke = Array(strokes.size) { mutableListOf<JunctionStop>() }
        var nextNodeId = 0

        fun findNearbyStopNode(sIdx: Int, x: Float, y: Float, maxDist: Float): Int? {
            for (st in stopsPerStroke[sIdx]) {
                if (hypot(st.pt.x - x, st.pt.y - y) <= maxDist) return st.nodeId
            }
            return null
        }

        // A) Cruzamentos geométricos entre traços diferentes
        val clusterDist = 14f * density
        for (a in 0 until strokes.size - 1) {
            val pa = strokes[a]
            for (b in (a + 1) until strokes.size) {
                val pb = strokes[b]
                for (i in 0 until pa.size - 1) {
                    for (j in 0 until pb.size - 1) {
                        val inter = segmentIntersect(pa[i], pa[i + 1], pb[j], pb[j + 1]) ?: continue
                        val existing = findNearbyStopNode(a, inter.x, inter.y, clusterDist)
                            ?: findNearbyStopNode(b, inter.x, inter.y, clusterDist)
                        val nid = existing ?: nextNodeId++
                        val hitPt = DrawPt(inter.x, inter.y, inter.lat, inter.lng)
                        stopsPerStroke[a].add(JunctionStop(i + inter.tA.toDouble(), nid, hitPt))
                        stopsPerStroke[b].add(JunctionStop(j + inter.tB.toDouble(), nid, hitPt))
                    }
                }
            }
        }

        // B) Encaixe de pontas (endpoint ↔ endpoint ou endpoint ↔ meio de outro traço)
        val snapEndDist = (if (allowWideSnap) 38f else 22f) * density
        val snapSegDist = (if (allowWideSnap) 30f else 18f) * density
        for (s in strokes.indices) {
            val ps = strokes[s]
            val ends = listOf(0.0 to ps.first(), (ps.size - 1).toDouble() to ps.last())
            for ((endPos, endPt) in ends) {
                var bestOther = -1
                var bestPos = 0.0
                var bestDist = Float.MAX_VALUE
                var bestSnapPt = endPt

                for (o in strokes.indices) {
                    if (o == s) continue
                    val po = strokes[o]
                    val dStart = hypot(endPt.x - po.first().x, endPt.y - po.first().y)
                    if (dStart <= snapEndDist && dStart < bestDist) {
                        bestDist = dStart
                        bestOther = o
                        bestPos = 0.0
                        bestSnapPt = po.first()
                    }
                    val dEnd = hypot(endPt.x - po.last().x, endPt.y - po.last().y)
                    if (dEnd <= snapEndDist && dEnd < bestDist) {
                        bestDist = dEnd
                        bestOther = o
                        bestPos = (po.size - 1).toDouble()
                        bestSnapPt = po.last()
                    }
                    for (k in 0 until po.size - 1) {
                        val (t, proj) = projectPointOnSeg(endPt, po[k], po[k + 1])
                        val dSeg = hypot(endPt.x - proj.x, endPt.y - proj.y)
                        if (dSeg <= snapSegDist && dSeg < bestDist) {
                            bestDist = dSeg
                            bestOther = o
                            bestPos = k + t.toDouble()
                            bestSnapPt = proj
                        }
                    }
                }

                if (bestOther >= 0) {
                    val existingNode = findNearbyStopNode(s, endPt.x, endPt.y, 16f * density)
                        ?: findNearbyStopNode(bestOther, bestSnapPt.x, bestSnapPt.y, 16f * density)
                    val nid = existingNode ?: nextNodeId++
                    stopsPerStroke[s].add(JunctionStop(endPos, nid, bestSnapPt))
                    stopsPerStroke[bestOther].add(JunctionStop(bestPos, nid, bestSnapPt))
                }
            }
        }

        // C) Constroi arestas entre paradas ordenadas de cada traço e procura menor ciclo simples
        val edges = mutableListOf<PolyEdge>()
        var nextEdgeId = 0
        for (s in strokes.indices) {
            val stops = stopsPerStroke[s].sortedBy { it.pos }
            if (stops.size < 2) continue
            val ps = strokes[s]
            for (k in 0 until stops.size - 1) {
                val a = stops[k]
                val b = stops[k + 1]
                if (b.pos - a.pos < 0.05) continue
                val segPts = mutableListOf<DrawPt>()
                segPts.add(a.pt)
                val firstIdx = kotlin.math.floor(a.pos).toInt() + 1
                val lastIdx = kotlin.math.ceil(b.pos).toInt() - 1
                for (idx in firstIdx..lastIdx) {
                    if (idx in ps.indices) segPts.add(ps[idx])
                }
                segPts.add(b.pt)

                if (a.nodeId == b.nodeId) {
                    if (segPts.size >= 4 && polygonAreaPx(segPts) >= minAreaPx) {
                        return segPts
                    }
                    continue
                }
                edges.add(PolyEdge(nextEdgeId++, a.nodeId, b.nodeId, segPts))
            }
        }

        if (edges.size < 2) return null

        val adj = HashMap<Int, MutableList<PolyEdge>>()
        for (e in edges) {
            adj.getOrPut(e.u) { mutableListOf() }.add(e)
            adj.getOrPut(e.v) { mutableListOf() }.add(e)
        }

        for (startEdge in edges.reversed()) {
            val queue = java.util.ArrayDeque<Int>()
            val parentNode = HashMap<Int, Int>()
            val parentEdge = HashMap<Int, PolyEdge>()
            val visited = HashSet<Int>()
            visited.add(startEdge.v)
            queue.add(startEdge.v)

            var reachedU = false
            while (queue.isNotEmpty() && !reachedU) {
                val cur = queue.removeFirst()
                for (nbEdge in adj[cur].orEmpty()) {
                    if (nbEdge.id == startEdge.id) continue
                    val nextNode = if (nbEdge.u == cur) nbEdge.v else nbEdge.u
                    if (visited.add(nextNode)) {
                        parentNode[nextNode] = cur
                        parentEdge[nextNode] = nbEdge
                        if (nextNode == startEdge.u) {
                            reachedU = true
                            break
                        }
                        queue.add(nextNode)
                    }
                }
            }

            if (reachedU) {
                // Reconstrói u -> ... -> v -> u
                val chainNodes = mutableListOf<Int>()
                val chainEdges = mutableListOf<PolyEdge>()
                var walk = startEdge.u
                while (walk != startEdge.v) {
                    val pEdge = parentEdge[walk] ?: break
                    val pNode = parentNode[walk] ?: break
                    chainNodes.add(walk)
                    chainEdges.add(pEdge)
                    walk = pNode
                }
                // Caminho atual vai de startEdge.u back-wards até startEdge.v; inverte para ir v -> u
                val polygon = mutableListOf<DrawPt>()
                polygon.addAll(startEdge.pts) // u -> v
                for (i in chainEdges.indices.reversed()) {
                    val ce = chainEdges[i]
                    val targetNode = chainNodes[i]
                    val forward = (ce.v == targetNode)
                    val directed = if (forward) ce.pts else ce.pts.asReversed()
                    for (pIdx in 1 until directed.size) {
                        polygon.add(directed[pIdx])
                    }
                }
                if (polygon.size >= 4 && polygonAreaPx(polygon) >= minAreaPx) {
                    return polygon
                }
            }
        }
        return null
    }
}
