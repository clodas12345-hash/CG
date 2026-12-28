package com.rotalucro.app

import android.Manifest
import android.annotation.SuppressLint
import android.content.Context
import android.content.pm.PackageManager
import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.graphics.Typeface
import android.graphics.drawable.BitmapDrawable
import android.graphics.drawable.GradientDrawable
import android.location.Location
import android.location.LocationManager
import android.os.SystemClock
import android.util.AttributeSet
import android.view.Gravity
import android.view.MotionEvent
import android.view.ViewConfiguration
import android.widget.Button
import android.widget.FrameLayout
import android.widget.TextView
import kotlin.math.hypot
import androidx.core.content.ContextCompat
import org.osmdroid.config.Configuration
import org.osmdroid.tileprovider.tilesource.OnlineTileSourceBase
import org.osmdroid.util.BoundingBox
import org.osmdroid.util.GeoPoint
import org.osmdroid.util.MapTileIndex
import org.osmdroid.views.CustomZoomButtonsController
import org.osmdroid.views.MapView
import org.osmdroid.views.overlay.Marker
import org.osmdroid.views.overlay.Polygon
import java.io.File
import kotlin.math.PI
import kotlin.math.cos
import kotlin.math.sin
import kotlin.math.sqrt

internal fun createGoogleLightTileSource(): OnlineTileSourceBase =
    object : OnlineTileSourceBase(
        "GoogleMapsLightPtBr",
        0,
        20,
        256,
        ".png",
        arrayOf(
            "https://mt0.google.com/vt/lyrs=m&hl=pt-BR",
            "https://mt1.google.com/vt/lyrs=m&hl=pt-BR",
            "https://mt2.google.com/vt/lyrs=m&hl=pt-BR",
            "https://mt3.google.com/vt/lyrs=m&hl=pt-BR"
        )
    ) {
        override fun getTileURLString(pMapTileIndex: Long): String {
            val x = MapTileIndex.getX(pMapTileIndex)
            val y = MapTileIndex.getY(pMapTileIndex)
            val z = MapTileIndex.getZoom(pMapTileIndex)
            return "${getBaseUrl()}&x=$x&y=$y&z=$z"
        }
    }

/**
 * MapView com zoom por duplo clique travado.
 * Aproximar/afastar funciona apenas com dois dedos (pinça); duplo clique não faz nada.
 */
@SuppressLint("ViewConstructor")
internal class NoDoubleTapMapView(context: Context) : MapView(context) {
    private val vc = ViewConfiguration.get(context)
    private val doubleTapTimeoutMs = ViewConfiguration.getDoubleTapTimeout().toLong() + 60L
    private val doubleTapSlopPx = vc.scaledDoubleTapSlop.toFloat()
    private val touchSlopPx = vc.scaledTouchSlop.toFloat()

    private var downX = 0f
    private var downY = 0f
    private var downMoved = false
    private var lastTapUpTimeMs = 0L
    private var lastTapUpX = 0f
    private var lastTapUpY = 0f

    private var suppressingDoubleTap = false
    private var pendingDownEvent: MotionEvent? = null

    private fun clearPendingDown() {
        pendingDownEvent?.recycle()
        pendingDownEvent = null
    }

    override fun dispatchTouchEvent(ev: MotionEvent): Boolean {
        when (ev.actionMasked) {
            MotionEvent.ACTION_DOWN -> {
                clearPendingDown()
                val dt = ev.eventTime - lastTapUpTimeMs
                val dist = hypot(ev.x - lastTapUpX, ev.y - lastTapUpY)
                if (lastTapUpTimeMs > 0L && dt in 0..doubleTapTimeoutMs && dist <= doubleTapSlopPx) {
                    suppressingDoubleTap = true
                    pendingDownEvent = MotionEvent.obtain(ev)
                    downX = ev.x
                    downY = ev.y
                    downMoved = false
                    return true
                }
                suppressingDoubleTap = false
                downX = ev.x
                downY = ev.y
                downMoved = false
            }

            MotionEvent.ACTION_POINTER_DOWN -> {
                if (suppressingDoubleTap) {
                    suppressingDoubleTap = false
                    pendingDownEvent?.let { saved ->
                        super.dispatchTouchEvent(saved)
                    }
                    clearPendingDown()
                }
                downMoved = true
            }

            MotionEvent.ACTION_MOVE -> {
                if (hypot(ev.x - downX, ev.y - downY) > touchSlopPx) {
                    downMoved = true
                    if (suppressingDoubleTap) {
                        suppressingDoubleTap = false
                        pendingDownEvent?.let { saved ->
                            super.dispatchTouchEvent(saved)
                        }
                        clearPendingDown()
                    }
                } else if (suppressingDoubleTap) {
                    return true
                }
            }

            MotionEvent.ACTION_UP -> {
                if (suppressingDoubleTap) {
                    suppressingDoubleTap = false
                    clearPendingDown()
                    lastTapUpTimeMs = 0L
                    return true
                }
                if (!downMoved && ev.pointerCount == 1) {
                    lastTapUpTimeMs = ev.eventTime
                    lastTapUpX = ev.x
                    lastTapUpY = ev.y
                } else {
                    lastTapUpTimeMs = 0L
                }
            }

            MotionEvent.ACTION_CANCEL -> {
                if (suppressingDoubleTap) {
                    suppressingDoubleTap = false
                    clearPendingDown()
                    return true
                }
            }
        }
        return super.dispatchTouchEvent(ev)
    }

    override fun onDetachedFromWindow() {
        clearPendingDown()
        super.onDetachedFromWindow()
    }
}

class RealHexMapView @JvmOverloads constructor(
    context: Context,
    attrs: AttributeSet? = null,
    defStyleAttr: Int = 0
) : FrameLayout(context, attrs, defStyleAttr) {

    var onZoneSelected: ((HeatmapHexZone) -> Unit)? = null

    private val density = context.resources.displayMetrics.density
    private var mapView: MapView? = null
    private var badgeView: TextView? = null
    private var centerButton: Button? = null
    private var placeholderView: TextView? = null
    private var initialized = false
    private var initFailed = false

    private var zones: List<HeatmapHexZone> = emptyList()
    private var selectedRegion: String? = null
    private var hasAutoCentered = false
    private var lastRenderSignature: String = ""

    private val labelCache = mutableMapOf<String, BitmapDrawable>()
    private var driverDotCache: BitmapDrawable? = null
    private var cachedDriverPoint: GeoPoint? = null
    private var cachedDriverPointMs: Long = 0L

    private val spiralCoords = listOf(
        0 to 0,
        1 to 0, 1 to -1, 0 to -1, -1 to 0, -1 to 1, 0 to 1,
        2 to 0, 2 to -1, 2 to -2, 1 to -2, 0 to -2, -1 to -1,
        -2 to 0, -2 to 1, -2 to 2, -1 to 2, 0 to 2, 1 to 1
    )

    private val defaultCityCenter = GeoPoint(-23.5505, -46.6333)

    init {
        background = GradientDrawable().apply {
            shape = GradientDrawable.RECTANGLE
            cornerRadius = 12f * density
            setColor(Color.parseColor("#E2E8F0"))
            setStroke((1 * density).toInt().coerceAtLeast(1), Color.parseColor("#334155"))
        }

        // Placeholder leve — evita inicializar o osmdroid antes de abrir a aba Calor
        placeholderView = TextView(context).apply {
            text = "Carregando mapa real..."
            textSize = 12f
            gravity = Gravity.CENTER
            setTextColor(Color.parseColor("#334155"))
        }
        addView(
            placeholderView,
            LayoutParams(LayoutParams.MATCH_PARENT, LayoutParams.MATCH_PARENT)
        )
    }

    fun ensureInitialized() {
        if (initialized || initFailed) return
        try {
            configureOsmdroid(context)

            val brightTileSource = createGoogleLightTileSource()
            val initialCenter = getDriverLocationGeoPoint() ?: defaultCityCenter
            val mv = NoDoubleTapMapView(context).apply {
                setTileSource(brightTileSource)
                setUseDataConnection(true)
                setBackgroundColor(Color.parseColor("#F8FAFC"))
                setMultiTouchControls(true)
                isTilesScaledToDpi = true
                minZoomLevel = 9.0
                maxZoomLevel = 19.5
                zoomController.setVisibility(CustomZoomButtonsController.Visibility.SHOW_AND_FADEOUT)
                overlayManager.tilesOverlay.setColorFilter(null)
                overlayManager.tilesOverlay.setLoadingBackgroundColor(Color.parseColor("#F1F5F9"))
                overlayManager.tilesOverlay.setLoadingLineColor(Color.parseColor("#E2E8F0"))
                setExpectedCenter(initialCenter)
                controller.setZoom(14.5)
                controller.setCenter(initialCenter)
            }

            // Impede que o ScrollView pai roube o gesto de arrastar/pinça dentro do mapa
            @SuppressLint("ClickableViewAccessibility")
            val touchListener = OnTouchListener { v, event ->
                when (event.actionMasked) {
                    MotionEvent.ACTION_DOWN, MotionEvent.ACTION_MOVE, MotionEvent.ACTION_POINTER_DOWN -> {
                        v.parent?.requestDisallowInterceptTouchEvent(true)
                        parent?.requestDisallowInterceptTouchEvent(true)
                    }
                    MotionEvent.ACTION_UP, MotionEvent.ACTION_CANCEL -> {
                        v.parent?.requestDisallowInterceptTouchEvent(false)
                        parent?.requestDisallowInterceptTouchEvent(false)
                    }
                }
                false
            }
            mv.isClickable = true
            mv.isFocusable = true
            mv.setOnTouchListener(touchListener)

            removeAllViews()
            placeholderView = null
            mapView = mv
            addView(mv, LayoutParams(LayoutParams.MATCH_PARENT, LayoutParams.MATCH_PARENT))

            badgeView = TextView(context).apply {
                text = "Mapa real · Grade 500 m"
                textSize = 10.5f
                typeface = Typeface.create(Typeface.DEFAULT, Typeface.BOLD)
                setTextColor(Color.parseColor("#E2E8F0"))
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

            centerButton = Button(context).apply {
                text = "Centralizar"
                isAllCaps = false
                textSize = 11f
                typeface = Typeface.create(Typeface.DEFAULT, Typeface.BOLD)
                setTextColor(Color.WHITE)
                minimumWidth = 0
                minWidth = 0
                minimumHeight = 0
                minHeight = 0
                setPadding((10 * density).toInt(), (5 * density).toInt(), (10 * density).toInt(), (5 * density).toInt())
                background = GradientDrawable().apply {
                    shape = GradientDrawable.RECTANGLE
                    cornerRadius = 8f * density
                    setColor(Color.parseColor("#DD1E293B"))
                    setStroke((1 * density).toInt().coerceAtLeast(1), Color.parseColor("#475569"))
                }
                setOnClickListener {
                    centerOnDriverOrZones()
                }
            }
            addView(
                centerButton,
                LayoutParams(LayoutParams.WRAP_CONTENT, (32 * density).toInt()).apply {
                    gravity = Gravity.TOP or Gravity.END
                    setMargins(0, (10 * density).toInt(), (10 * density).toInt(), 0)
                }
            )

            val attribution = TextView(context).apply {
                text = "© Google Maps"
                textSize = 9f
                setTextColor(Color.parseColor("#1E293B"))
                setPadding((6 * density).toInt(), (2 * density).toInt(), (6 * density).toInt(), (2 * density).toInt())
                background = GradientDrawable().apply {
                    cornerRadius = 4f * density
                    setColor(Color.parseColor("#D9FFFFFF"))
                }
            }
            addView(
                attribution,
                LayoutParams(LayoutParams.WRAP_CONTENT, LayoutParams.WRAP_CONTENT).apply {
                    gravity = Gravity.BOTTOM or Gravity.START
                    setMargins((8 * density).toInt(), 0, 0, (6 * density).toInt())
                }
            )

            initialized = true
            mv.onResume()
            lastRenderSignature = ""
            redrawOverlays(force = true)
            if (!hasAutoCentered && zones.isNotEmpty()) {
                hasAutoCentered = true
                post { centerOnDriverOrZones() }
            }
        } catch (_: Throwable) {
            initFailed = true
            placeholderView?.text = "Mapa indisponível neste aparelho. Confira a conexão."
        }
    }

    private fun configureOsmdroid(ctx: Context) {
        val cfg = Configuration.getInstance()
        cfg.userAgentValue = "ClickCertoGKD/1.2 (${ctx.packageName}; Android)"
        val baseDir = File(ctx.cacheDir, "osmdroid").apply { mkdirs() }
        val tileDir = File(baseDir, "tiles").apply { mkdirs() }
        cfg.osmdroidBasePath = baseDir
        cfg.osmdroidTileCache = tileDir
        cfg.tileDownloadThreads = 4.toShort()
        cfg.tileFileSystemThreads = 4.toShort()
        cfg.tileFileSystemCacheMaxBytes = 100L * 1024L * 1024L
    }

    private fun getDriverLocationGeoPoint(): GeoPoint? {
        val nowMono = SystemClock.elapsedRealtime()
        if (cachedDriverPointMs > 0L && (nowMono - cachedDriverPointMs) < 15_000L) {
            return cachedDriverPoint
        }
        return try {
            val hasFine = ContextCompat.checkSelfPermission(
                context,
                Manifest.permission.ACCESS_FINE_LOCATION
            ) == PackageManager.PERMISSION_GRANTED
            val hasCoarse = ContextCompat.checkSelfPermission(
                context,
                Manifest.permission.ACCESS_COARSE_LOCATION
            ) == PackageManager.PERMISSION_GRANTED
            if (!hasFine && !hasCoarse) {
                cachedDriverPointMs = nowMono
                return null
            }

            val lm = context.getSystemService(Context.LOCATION_SERVICE) as? LocationManager ?: return null
            var best: Location? = null
            val providers = listOf(
                LocationManager.GPS_PROVIDER,
                LocationManager.NETWORK_PROVIDER,
                LocationManager.PASSIVE_PROVIDER
            )
            for (p in providers) {
                val loc = try { lm.getLastKnownLocation(p) } catch (_: Exception) { null } ?: continue
                if (best == null || loc.time > best.time) {
                    best = loc
                }
            }
            cachedDriverPoint = best?.let { GeoPoint(it.latitude, it.longitude) }
            cachedDriverPointMs = nowMono
            cachedDriverPoint
        } catch (_: Throwable) {
            null
        }
    }

    private fun fillColorForHeat(heat: Float): Int {
        val base = when {
            heat >= 0.82f -> Color.parseColor("#DC2626")
            heat >= 0.62f -> Color.parseColor("#EA580C")
            heat >= 0.42f -> Color.parseColor("#D97706")
            heat >= 0.22f -> Color.parseColor("#CA8A04")
            else -> Color.parseColor("#0F766E")
        }
        val alpha = (130 + (heat * 62)).toInt().coerceIn(125, 195)
        return Color.argb(alpha, Color.red(base), Color.green(base), Color.blue(base))
    }

    private fun strokeColorForHeat(heat: Float): Int {
        return when {
            heat >= 0.82f -> Color.parseColor("#991B1B")
            heat >= 0.62f -> Color.parseColor("#9A3412")
            heat >= 0.42f -> Color.parseColor("#92400E")
            heat >= 0.22f -> Color.parseColor("#854D0E")
            else -> Color.parseColor("#115E59")
        }
    }

    private fun buildHexGeoVertices(center: GeoPoint, spacingMeters: Double = RideStorage.HEX_SPACING_METERS): List<GeoPoint> {
        val metersPerDegLat = 111_320.0
        val metersPerDegLng = 111_320.0 * cos(Math.toRadians(center.latitude)).coerceAtLeast(0.1)
        val radiusMeters = spacingMeters / sqrt(3.0) * 0.96
        val points = ArrayList<GeoPoint>(6)
        for (i in 0 until 6) {
            val angleRad = (60.0 * i - 30.0) * PI / 180.0
            val dx = radiusMeters * cos(angleRad)
            val dy = radiusMeters * sin(angleRad)
            points.add(
                GeoPoint(
                    center.latitude + (dy / metersPerDegLat),
                    center.longitude + (dx / metersPerDegLng)
                )
            )
        }
        return points
    }

    private fun getHexLabelDrawable(zone: HeatmapHexZone): BitmapDrawable {
        val key = "${zone.region}_${zone.acceptRatePct}"
        labelCache[key]?.let { return it }

        val title = "${zone.acceptRatePct}%"
        val rawRegion = zone.region.trim()
        val shortRegion = if (rawRegion.length > 10) rawRegion.take(9).trimEnd() + "…" else rawRegion

        val titlePaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            color = Color.WHITE
            textSize = 11f * density
            textAlign = Paint.Align.CENTER
            typeface = Typeface.create(Typeface.DEFAULT, Typeface.BOLD)
            setShadowLayer(3f * density, 0f, 1f * density, Color.BLACK)
        }
        val subPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            color = Color.parseColor("#FEF3C7")
            textSize = 8.5f * density
            textAlign = Paint.Align.CENTER
            typeface = Typeface.create(Typeface.DEFAULT, Typeface.BOLD)
            setShadowLayer(3f * density, 0f, 1f * density, Color.BLACK)
        }

        val widthPx = maxOf(titlePaint.measureText(title), subPaint.measureText(shortRegion)).toInt() + (12 * density).toInt()
        val heightPx = (30 * density).toInt()
        val bmp = Bitmap.createBitmap(widthPx.coerceAtLeast(36), heightPx.coerceAtLeast(24), Bitmap.Config.ARGB_8888)
        val canvas = Canvas(bmp)
        canvas.drawText(title, widthPx / 2f, 12.5f * density, titlePaint)
        canvas.drawText(shortRegion, widthPx / 2f, 24f * density, subPaint)
        val drawable = BitmapDrawable(context.resources, bmp)
        if (labelCache.size > 60) labelCache.clear()
        labelCache[key] = drawable
        return drawable
    }

    private fun getDriverDotDrawable(): BitmapDrawable {
        driverDotCache?.let { return it }
        val sizePx = (20 * density).toInt().coerceAtLeast(18)
        val bmp = Bitmap.createBitmap(sizePx, sizePx, Bitmap.Config.ARGB_8888)
        val canvas = Canvas(bmp)
        val c = sizePx / 2f
        val halo = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            color = Color.parseColor("#553B82F6")
            style = Paint.Style.FILL
        }
        val border = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            color = Color.WHITE
            style = Paint.Style.FILL
        }
        val dot = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            color = Color.parseColor("#2563EB")
            style = Paint.Style.FILL
        }
        canvas.drawCircle(c, c, c, halo)
        canvas.drawCircle(c, c, c * 0.62f, border)
        canvas.drawCircle(c, c, c * 0.44f, dot)
        val drawable = BitmapDrawable(context.resources, bmp)
        driverDotCache = drawable
        return drawable
    }

    fun setZones(newZones: List<HeatmapHexZone>, keepSelection: Boolean = true) {
        zones = newZones
        if (!keepSelection || zones.none { it.region == selectedRegion }) {
            selectedRegion = zones.firstOrNull()?.region
        }
        if (initialized) {
            redrawOverlays(force = false)
            if (!hasAutoCentered) {
                hasAutoCentered = true
                post { centerOnDriverOrZones() }
            }
        }
    }

    fun getSelectedZone(): HeatmapHexZone? {
        val sel = selectedRegion ?: return null
        return zones.firstOrNull { it.region == sel }
    }

    private fun resolveZoneCenter(idx: Int, zone: HeatmapHexZone, anchor: GeoPoint): GeoPoint {
        if (zone.hasGps && zone.centerLat != null && zone.centerLng != null) {
            return GeoPoint(zone.centerLat, zone.centerLng)
        }
        val (q, r) = spiralCoords[idx % spiralCoords.size]
        val (lat, lng) = RideStorage.hexCenterLatLng500m(q, r, anchor.latitude, anchor.longitude)
        return GeoPoint(lat, lng)
    }

    private fun selectZoneDeferred(zone: HeatmapHexZone) {
        selectedRegion = zone.region
        onZoneSelected?.invoke(zone)
        // Adia o redraw para fora do evento de toque (evita ConcurrentModificationException no osmdroid)
        mapView?.post { redrawOverlays(force = true) }
    }

    private fun redrawOverlays(force: Boolean) {
        val mv = mapView ?: return
        val signature = buildString {
            append(selectedRegion.orEmpty())
            append("|")
            for (z in zones) {
                append(z.region).append(":").append(z.acceptedCount).append(":").append(z.acceptRatePct).append(",")
            }
        }
        if (!force && signature == lastRenderSignature) return
        lastRenderSignature = signature

        try {
            mv.overlays.clear()

            val driverPoint = getDriverLocationGeoPoint()
            val usingGps = zones.any { it.hasGps }
            badgeView?.text = when {
                zones.isEmpty() -> "Mapa real · Grade 500 m"
                usingGps -> "Mapa real · GPS 500 m"
                else -> "Mapa real · 500 m (sem GPS salvo)"
            }

            val anchor = driverPoint ?: defaultCityCenter
            val labelMarkers = ArrayList<Marker>(zones.size)

            zones.forEachIndexed { idx, zone ->
                val center = resolveZoneCenter(idx, zone, anchor)
                val isSelected = zone.region == selectedRegion

                val hexPolygon = Polygon(mv).apply {
                    points = buildHexGeoVertices(center, RideStorage.HEX_SPACING_METERS)
                    fillPaint.color = fillColorForHeat(zone.heatScore)
                    outlinePaint.color = if (isSelected) Color.parseColor("#0F172A") else strokeColorForHeat(zone.heatScore)
                    outlinePaint.strokeWidth = (if (isSelected) 3.4f else 1.8f) * density
                    setOnClickListener { _, _, _ ->
                        selectZoneDeferred(zone)
                        true
                    }
                }
                mv.overlays.add(hexPolygon)

                val labelMarker = Marker(mv).apply {
                    position = center
                    icon = getHexLabelDrawable(zone)
                    setAnchor(Marker.ANCHOR_CENTER, Marker.ANCHOR_CENTER)
                    infoWindow = null
                    setOnMarkerClickListener { _, _ ->
                        selectZoneDeferred(zone)
                        true
                    }
                }
                labelMarkers.add(labelMarker)
            }

            // Desenha o ponto azul do motorista ANTES dos rótulos para não cobrir o "%" dos hexágonos
            if (driverPoint != null) {
                val driverMarker = Marker(mv).apply {
                    position = driverPoint
                    icon = getDriverDotDrawable()
                    setAnchor(Marker.ANCHOR_CENTER, Marker.ANCHOR_CENTER)
                    infoWindow = null
                }
                mv.overlays.add(driverMarker)
            }

            for (m in labelMarkers) {
                mv.overlays.add(m)
            }

            mv.invalidate()
        } catch (_: Throwable) {
        }
    }

    fun centerOnDriverOrZones() {
        val mv = mapView ?: return
        if (mv.width <= 0 || mv.height <= 0) {
            mv.post {
                if (mv.width > 0 && mv.height > 0) {
                    centerOnDriverOrZones()
                }
            }
            return
        }
        try {
            val driverPoint = getDriverLocationGeoPoint()
            val anchor = driverPoint ?: defaultCityCenter
            val pts = zones.mapIndexed { idx, z -> resolveZoneCenter(idx, z, anchor) }

            if (pts.size >= 2) {
                var minLat = Double.MAX_VALUE
                var maxLat = -Double.MAX_VALUE
                var minLng = Double.MAX_VALUE
                var maxLng = -Double.MAX_VALUE
                for (p in pts) {
                    if (p.latitude < minLat) minLat = p.latitude
                    if (p.latitude > maxLat) maxLat = p.latitude
                    if (p.longitude < minLng) minLng = p.longitude
                    if (p.longitude > maxLng) maxLng = p.longitude
                }
                val padLat = 0.006
                val padLng = 0.006
                val box = BoundingBox(maxLat + padLat, maxLng + padLng, minLat - padLat, minLng - padLng)
                mv.zoomToBoundingBox(box, false, (36 * density).toInt())
            } else {
                val target = pts.firstOrNull() ?: anchor
                mv.controller.setZoom(if (pts.isNotEmpty()) 14.8 else 14.0)
                mv.controller.setCenter(target)
            }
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
