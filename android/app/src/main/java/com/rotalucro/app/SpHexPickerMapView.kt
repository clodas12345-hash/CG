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
import org.osmdroid.events.MapListener
import org.osmdroid.events.ScrollEvent
import org.osmdroid.events.ZoomEvent
import org.osmdroid.util.BoundingBox
import org.osmdroid.util.GeoPoint
import org.osmdroid.views.CustomZoomButtonsController
import org.osmdroid.views.MapView
import org.osmdroid.views.Projection
import org.osmdroid.views.overlay.Overlay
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
    private var hexOverlay: HexGridOverlay? = null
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

    private data class CachedSelectedHex(
        val tier: String,
        val tierIdx: Int,
        val q: Int,
        val r: Int,
        val cLat: Double,
        val cLng: Double,
        val spacingMeters: Double
    )

    private var cachedSelectedHexes: List<CachedSelectedHex> = emptyList()
    private var cachedSelectedCoordsByTier: Map<String, HashSet<Long>> = emptyMap()
    private var cachedPositiveCount: Int = 0
    private var lastBadgeText: String = ""
    private var lastPromptVisible: Boolean = false
    private var lastPromptText: String = ""

    private val spCenter = GeoPoint(RideStorage.SP_CENTER_LAT, RideStorage.SP_CENTER_LNG)
    private var desiredCenter: GeoPoint = spCenter
    private var desiredZoom: Double = 11.0

    companion object {
        private const val METERS_PER_DEG_LAT = 111_320.0
        private val METERS_PER_DEG_LNG =
            111_320.0 * cos(Math.toRadians(RideStorage.SP_CENTER_LAT)).coerceAtLeast(0.1)
        private val INV_SQRT3 = 1.0 / sqrt(3.0)
        private val SQRT3 = sqrt(3.0)
        private val UNIT_HEX_COS = DoubleArray(6) { i -> cos((60.0 * i - 30.0) * PI / 180.0) }
        private val UNIT_HEX_SIN = DoubleArray(6) { i -> sin((60.0 * i - 30.0) * PI / 180.0) }

        private fun packQR(q: Int, r: Int): Long =
            (q.toLong() shl 32) or (r.toLong() and 0xFFFFFFFFL)
    }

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
            cfg.tileDownloadThreads = 4.toShort()
            cfg.tileFileSystemThreads = 4.toShort()
            cfg.tileFileSystemCacheMaxBytes = 100L * 1024L * 1024L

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

            val gridOverlay = HexGridOverlay().also {
                it.applyTheme(riskTheme)
            }
            hexOverlay = gridOverlay
            mv.overlays.add(gridOverlay)

            mv.addMapListener(
                DelayedMapListener(
                    object : MapListener {
                        override fun onScroll(event: ScrollEvent?): Boolean {
                            updateHud()
                            drawOverlay?.invalidate()
                            return false
                        }

                        override fun onZoom(event: ZoomEvent?): Boolean {
                            updateHud()
                            drawOverlay?.invalidate()
                            return false
                        }
                    },
                    60L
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
        rebuildSelectedHexCache()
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
        hexOverlay?.applyTheme(riskTheme)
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

    private fun rebuildSelectedHexCache() {
        val list = ArrayList<CachedSelectedHex>(preferredKeys.size)
        val byTier = HashMap<String, HashSet<Long>>()
        var posCount = 0

        for (rawKey in preferredKeys) {
            val isExcl = RideStorage.isSpHexExclusion(rawKey)
            if (!isExcl) posCount++
            val parsed = RideStorage.parseSpHexKey(rawKey) ?: continue
            val tier = parsed.first
            val q = parsed.second
            val r = parsed.third
            byTier.getOrPut(tier) { HashSet() }.add(packQR(q, r))
            if (isExcl) continue
            val spacing = RideStorage.spacingForHexMode(tier)
            val (cLat, cLng) = RideStorage.hexCenterLatLng(
                q,
                r,
                RideStorage.SP_CENTER_LAT,
                RideStorage.SP_CENTER_LNG,
                spacing
            )
            val tIdx = RideStorage.HEX_TIERS_FINE_TO_COARSE.indexOf(tier)
            list.add(
                CachedSelectedHex(
                    tier = tier,
                    tierIdx = tIdx,
                    q = q,
                    r = r,
                    cLat = cLat,
                    cLng = cLng,
                    spacingMeters = spacing
                )
            )
        }
        // Macros abaixo (maior tierIdx), micros acima (menor tierIdx)
        list.sortByDescending { it.tierIdx }
        cachedSelectedHexes = list
        cachedSelectedCoordsByTier = byTier
        cachedPositiveCount = posCount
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
        rebuildSelectedHexCache()
        val snapshot = LinkedHashSet(preferredKeys)
        onPreferredKeysChanged?.invoke(snapshot)
        updateHud()
        mv.invalidate()
    }

    private fun isHexNearBounds(box: BoundingBox, cLat: Double, cLng: Double, spacingMeters: Double): Boolean {
        val padMeters = spacingMeters * 0.75
        val padLat = padMeters / METERS_PER_DEG_LAT
        val padLng = padMeters / METERS_PER_DEG_LNG
        return cLat >= box.latSouth - padLat &&
            cLat <= box.latNorth + padLat &&
            cLng >= box.lonWest - padLng &&
            cLng <= box.lonEast + padLng
    }

    private fun updateHud() {
        val mv = mapView ?: return
        val zoom = mv.zoomLevelDouble
        val activeTier = RideStorage.resolveActiveHexTier(gridMode, zoom)
        val minGridZoom = RideStorage.minZoomForHexTier(activeTier)
        val needsZoomPrompt = gridMode != "auto" && zoom < minGridZoom

        if (needsZoomPrompt != lastPromptVisible) {
            lastPromptVisible = needsZoomPrompt
            zoomPromptBtn?.visibility = if (needsZoomPrompt) VISIBLE else GONE
        }
        val promptText = "Aproximar p/ ver ${RideStorage.labelForHexTier(activeTier)}"
        if (promptText != lastPromptText) {
            lastPromptText = promptText
            zoomPromptBtn?.text = promptText
        }

        val prefix = if (gridMode == "auto") "Auto · " else ""
        val unitLabel = if (riskTheme) "risco" else "reg."
        val badgeText = "$prefix${RideStorage.labelForHexTier(activeTier)} · $cachedPositiveCount $unitLabel"
        if (badgeText != lastBadgeText) {
            lastBadgeText = badgeText
            badgeView?.text = badgeText
        }
    }

    private fun redraw() {
        val mv = mapView ?: return
        updateHud()
        mv.invalidate()
    }

    /**
     * Overlay único de alto desempenho que desenha todos os hexágonos direto no Canvas
     * em Paths agrupados (sem criar centenas de objetos Polygon do osmdroid).
     */
    private inner class HexGridOverlay : Overlay() {
        private val coarserFillPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            style = Paint.Style.FILL
        }
        private val coarserStrokePaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            style = Paint.Style.STROKE
            strokeWidth = 1.4f * density
            strokeJoin = Paint.Join.ROUND
        }
        private val sameFillPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            style = Paint.Style.FILL
        }
        private val finerFillPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            style = Paint.Style.FILL
        }
        private val sameStrokePaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            style = Paint.Style.STROKE
            strokeWidth = 1.8f * density
            strokeJoin = Paint.Join.ROUND
        }
        private val finerStrokePaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            style = Paint.Style.STROKE
            strokeWidth = 1.2f * density
            strokeJoin = Paint.Join.ROUND
        }
        private val gridFillPaint = Paint().apply {
            style = Paint.Style.FILL
            color = Color.parseColor("#0D64748B")
        }
        private val gridStrokePaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            style = Paint.Style.STROKE
            color = Color.parseColor("#66334155")
            strokeWidth = 0.85f * density
            strokeJoin = Paint.Join.ROUND
        }

        private val coarserPath = Path()
        private val samePath = Path()
        private val finerPath = Path()
        private val gridPath = Path()

        private val tmpGeo = GeoPoint(RideStorage.SP_CENTER_LAT, RideStorage.SP_CENTER_LNG)
        private val tmpOriginPt = Point()
        private val tmpRefLatPt = Point()
        private val tmpRefLngPt = Point()
        private val tmpCenterPt = Point()
        private val vertexDx = FloatArray(6)
        private val vertexDy = FloatArray(6)

        init {
            applyTheme(riskTheme)
        }

        fun applyTheme(isRisk: Boolean) {
            if (isRisk) {
                coarserFillPaint.color = Color.parseColor("#36F87171")
                coarserStrokePaint.color = Color.parseColor("#B8DC2626")
                sameFillPaint.color = Color.parseColor("#6BEF4444")
                finerFillPaint.color = Color.parseColor("#5CEF4444")
                sameStrokePaint.color = Color.parseColor("#991B1B")
                finerStrokePaint.color = Color.parseColor("#991B1B")
            } else {
                coarserFillPaint.color = Color.parseColor("#3634D399")
                coarserStrokePaint.color = Color.parseColor("#B8059669")
                sameFillPaint.color = Color.parseColor("#6B10B981")
                finerFillPaint.color = Color.parseColor("#5C10B981")
                sameStrokePaint.color = Color.parseColor("#047857")
                finerStrokePaint.color = Color.parseColor("#047857")
            }
        }

        private fun computeVertexOffsets(
            spacingMeters: Double,
            pxPerDegLatX: Double,
            pxPerDegLatY: Double,
            pxPerDegLngX: Double,
            pxPerDegLngY: Double
        ) {
            val radius = (spacingMeters * INV_SQRT3) * 0.985
            for (i in 0 until 6) {
                val dLat = (radius * UNIT_HEX_SIN[i]) / METERS_PER_DEG_LAT
                val dLng = (radius * UNIT_HEX_COS[i]) / METERS_PER_DEG_LNG
                vertexDx[i] = (dLng * pxPerDegLngX + dLat * pxPerDegLatX).toFloat()
                vertexDy[i] = (dLng * pxPerDegLngY + dLat * pxPerDegLatY).toFloat()
            }
        }

        private fun appendHex(path: Path, cx: Float, cy: Float) {
            path.moveTo(cx + vertexDx[0], cy + vertexDy[0])
            path.lineTo(cx + vertexDx[1], cy + vertexDy[1])
            path.lineTo(cx + vertexDx[2], cy + vertexDy[2])
            path.lineTo(cx + vertexDx[3], cy + vertexDy[3])
            path.lineTo(cx + vertexDx[4], cy + vertexDy[4])
            path.lineTo(cx + vertexDx[5], cy + vertexDy[5])
            path.close()
        }

        override fun onSingleTapConfirmed(e: MotionEvent, mapView: MapView): Boolean {
            if (pencilMode) return false
            val gp = mapView.projection.fromPixels(e.x.toInt(), e.y.toInt())
            handleMapTap(GeoPoint(gp.latitude, gp.longitude))
            return true
        }

        override fun draw(canvas: Canvas, pj: Projection) {
            val box = pj.boundingBox ?: return
            if (box.latNorth <= box.latSouth || box.lonEast <= box.lonWest) return
            if (abs(box.latNorth) <= 0.1 && abs(box.lonEast) <= 0.1) return

            val zoom = pj.zoomLevel
            val activeTier = RideStorage.resolveActiveHexTier(gridMode, zoom)
            val activeIdx = RideStorage.HEX_TIERS_FINE_TO_COARSE.indexOf(activeTier)
            val minGridZoom = RideStorage.minZoomForHexTier(activeTier)

            // Mede a escala exata tela/graus no centro visível (suporta zoom, DPI e rotação)
            val cLat0 = (box.latNorth + box.latSouth) * 0.5
            val cLng0 = (box.lonEast + box.lonWest) * 0.5
            val deltaDeg = 0.005
            tmpGeo.setCoords(cLat0, cLng0)
            pj.toPixels(tmpGeo, tmpOriginPt)
            tmpGeo.setCoords(cLat0 + deltaDeg, cLng0)
            pj.toPixels(tmpGeo, tmpRefLatPt)
            tmpGeo.setCoords(cLat0, cLng0 + deltaDeg)
            pj.toPixels(tmpGeo, tmpRefLngPt)

            val pxPerDegLatX = (tmpRefLatPt.x - tmpOriginPt.x) / deltaDeg
            val pxPerDegLatY = (tmpRefLatPt.y - tmpOriginPt.y) / deltaDeg
            val pxPerDegLngX = (tmpRefLngPt.x - tmpOriginPt.x) / deltaDeg
            val pxPerDegLngY = (tmpRefLngPt.y - tmpOriginPt.y) / deltaDeg

            // 1) Desenha TODOS os hexágonos selecionados visíveis (agrupados em 3 Paths)
            val selected = cachedSelectedHexes
            if (selected.isNotEmpty()) {
                coarserPath.rewind()
                samePath.rewind()
                finerPath.rewind()

                var cachedOffsetTier = ""
                var hasCoarser = false
                var hasSame = false
                var hasFiner = false
                var drawnSelected = 0

                for (item in selected) {
                    if (drawnSelected >= 4000) break
                    if (!isHexNearBounds(box, item.cLat, item.cLng, item.spacingMeters)) continue

                    if (item.tier != cachedOffsetTier) {
                        computeVertexOffsets(
                            item.spacingMeters,
                            pxPerDegLatX,
                            pxPerDegLatY,
                            pxPerDegLngX,
                            pxPerDegLngY
                        )
                        cachedOffsetTier = item.tier
                    }

                    tmpGeo.setCoords(item.cLat, item.cLng)
                    pj.toPixels(tmpGeo, tmpCenterPt)
                    val sx = tmpCenterPt.x.toFloat()
                    val sy = tmpCenterPt.y.toFloat()

                    when {
                        item.tierIdx > activeIdx -> {
                            appendHex(coarserPath, sx, sy)
                            hasCoarser = true
                        }
                        item.tierIdx == activeIdx -> {
                            appendHex(samePath, sx, sy)
                            hasSame = true
                        }
                        else -> {
                            appendHex(finerPath, sx, sy)
                            hasFiner = true
                        }
                    }
                    drawnSelected++
                }

                if (hasCoarser) {
                    canvas.drawPath(coarserPath, coarserFillPaint)
                    canvas.drawPath(coarserPath, coarserStrokePaint)
                }
                if (hasSame) {
                    canvas.drawPath(samePath, sameFillPaint)
                    canvas.drawPath(samePath, sameStrokePaint)
                }
                if (hasFiner) {
                    canvas.drawPath(finerPath, finerFillPaint)
                    canvas.drawPath(finerPath, finerStrokePaint)
                }
            }

            // 2) Desenha a grade vazia inteira na tela sem corte de 130 células
            if (zoom >= minGridZoom) {
                val spacing = RideStorage.spacingForHexMode(activeTier)
                val pxSpacing = pj.metersToPixels(spacing.toFloat())
                // Evita poluição visual quando o hexágono ficaria menor que ~10dp na tela
                if (pxSpacing >= 10f * density) {
                    val nw = RideStorage.latLngToHexAxial(box.latNorth, box.lonWest, RideStorage.SP_CENTER_LAT, RideStorage.SP_CENTER_LNG, spacing)
                    val se = RideStorage.latLngToHexAxial(box.latSouth, box.lonEast, RideStorage.SP_CENTER_LAT, RideStorage.SP_CENTER_LNG, spacing)
                    val ne = RideStorage.latLngToHexAxial(box.latNorth, box.lonEast, RideStorage.SP_CENTER_LAT, RideStorage.SP_CENTER_LNG, spacing)
                    val sw = RideStorage.latLngToHexAxial(box.latSouth, box.lonWest, RideStorage.SP_CENTER_LAT, RideStorage.SP_CENTER_LNG, spacing)

                    val minQ = minOf(nw.first, se.first, ne.first, sw.first) - 1
                    val maxQ = maxOf(nw.first, se.first, ne.first, sw.first) + 1
                    val minR = minOf(nw.second, se.second, ne.second, sw.second) - 1
                    val maxR = maxOf(nw.second, se.second, ne.second, sw.second) + 1

                    computeVertexOffsets(
                        spacing,
                        pxPerDegLatX,
                        pxPerDegLatY,
                        pxPerDegLngX,
                        pxPerDegLngY
                    )

                    val sizeMeters = spacing * INV_SQRT3
                    val activeSelectedSet = cachedSelectedCoordsByTier[activeTier]
                    val padMeters = spacing * 0.75
                    val padLat = padMeters / METERS_PER_DEG_LAT
                    val padLng = padMeters / METERS_PER_DEG_LNG
                    val southBound = box.latSouth - padLat
                    val northBound = box.latNorth + padLat
                    val westBound = box.lonWest - padLng
                    val eastBound = box.lonEast + padLng

                    gridPath.rewind()
                    var drawnGrid = 0
                    val maxCells = 1500
                    for (r in minR..maxR) {
                        if (drawnGrid >= maxCells) break
                        val yMeters = sizeMeters * (1.5 * r)
                        val cLat = RideStorage.SP_CENTER_LAT + (yMeters / METERS_PER_DEG_LAT)
                        if (cLat < southBound || cLat > northBound) continue
                        val qOffset = r * 0.5
                        for (q in minQ..maxQ) {
                            if (drawnGrid >= maxCells) break
                            if (activeSelectedSet != null && activeSelectedSet.contains(packQR(q, r))) continue
                            val xMeters = sizeMeters * (SQRT3 * (q + qOffset))
                            val cLng = RideStorage.SP_CENTER_LNG + (xMeters / METERS_PER_DEG_LNG)
                            if (cLng < westBound || cLng > eastBound) continue

                            tmpGeo.setCoords(cLat, cLng)
                            pj.toPixels(tmpGeo, tmpCenterPt)
                            appendHex(gridPath, tmpCenterPt.x.toFloat(), tmpCenterPt.y.toFloat())
                            drawnGrid++
                        }
                    }

                    if (drawnGrid > 0) {
                        gridStrokePaint.strokeWidth =
                            (if (activeTier == "e" || activeTier == "d") 1.0f else 0.85f) * density
                        canvas.drawPath(gridPath, gridFillPaint)
                        canvas.drawPath(gridPath, gridStrokePaint)
                    }
                }
            }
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
