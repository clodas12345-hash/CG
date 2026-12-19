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
import android.util.AttributeSet
import android.view.Gravity
import android.view.MotionEvent
import android.widget.Button
import android.widget.FrameLayout
import android.widget.TextView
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

class RealHexMapView @JvmOverloads constructor(
    context: Context,
    attrs: AttributeSet? = null,
    defStyleAttr: Int = 0
) : FrameLayout(context, attrs, defStyleAttr) {

    var onZoneSelected: ((HeatmapHexZone) -> Unit)? = null

    private val density = context.resources.displayMetrics.density
    private val mapView: MapView
    private val badgeView: TextView
    private val centerButton: Button

    private var zones: List<HeatmapHexZone> = emptyList()
    private var selectedRegion: String? = null
    private var hasAutoCentered = false

    private val spiralCoords = listOf(
        0 to 0,
        1 to 0, 1 to -1, 0 to -1, -1 to 0, -1 to 1, 0 to 1,
        2 to 0, 2 to -1, 2 to -2, 1 to -2, 0 to -2, -1 to -1,
        -2 to 0, -2 to 1, -2 to 2, -1 to 2, 0 to 2, 1 to 1
    )

    // Padrão São Paulo caso GPS ainda não esteja disponível
    private val defaultCityCenter = GeoPoint(-23.5505, -46.6333)

    init {
        configureOsmdroid(context)

        mapView = MapView(context).apply {
            setTileSource(createCartoDarkTileSource())
            setMultiTouchControls(true)
            minZoomLevel = 10.0
            maxZoomLevel = 19.0
            zoomController.setVisibility(CustomZoomButtonsController.Visibility.SHOW_AND_FADEOUT)
            controller.setZoom(14.5)
            controller.setCenter(getDriverLocationGeoPoint() ?: defaultCityCenter)
        }

        // Impede que o ScrollView pai roube o gesto de arrastar/pinça dentro do mapa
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
        mapView.setOnTouchListener(touchListener)

        addView(
            mapView,
            LayoutParams(LayoutParams.MATCH_PARENT, LayoutParams.MATCH_PARENT)
        )

        // Badge superior esquerdo indicando a grade de 500 m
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

        // Botão compacto superior direito para centralizar no motorista / hexágonos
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

        // Atribuição discreta OpenStreetMap / CARTO
        val attribution = TextView(context).apply {
            text = "© OpenStreetMap · CARTO"
            textSize = 9f
            setTextColor(Color.parseColor("#94A3B8"))
            setPadding((6 * density).toInt(), (2 * density).toInt(), (6 * density).toInt(), (2 * density).toInt())
            background = GradientDrawable().apply {
                cornerRadius = 4f * density
                setColor(Color.parseColor("#AA0B1220"))
            }
        }
        addView(
            attribution,
            LayoutParams(LayoutParams.WRAP_CONTENT, LayoutParams.WRAP_CONTENT).apply {
                gravity = Gravity.BOTTOM or Gravity.START
                setMargins((8 * density).toInt(), 0, 0, (6 * density).toInt())
            }
        )

        // Moldura escura arredondada no container
        background = GradientDrawable().apply {
            shape = GradientDrawable.RECTANGLE
            cornerRadius = 12f * density
            setColor(Color.parseColor("#0C1322"))
            setStroke((1 * density).toInt().coerceAtLeast(1), Color.parseColor("#1E293B"))
        }
        clipToOutline = true
    }

    private fun configureOsmdroid(ctx: Context) {
        val cfg = Configuration.getInstance()
        cfg.userAgentValue = ctx.packageName
        val baseDir = File(ctx.cacheDir, "osmdroid").apply { mkdirs() }
        val tileDir = File(baseDir, "tiles").apply { mkdirs() }
        cfg.osmdroidBasePath = baseDir
        cfg.osmdroidTileCache = tileDir
    }

    private fun createCartoDarkTileSource(): OnlineTileSourceBase {
        return object : OnlineTileSourceBase(
            "CartoDarkMatter",
            1,
            19,
            256,
            ".png",
            arrayOf(
                "https://a.basemaps.cartocdn.com/dark_all/",
                "https://b.basemaps.cartocdn.com/dark_all/",
                "https://c.basemaps.cartocdn.com/dark_all/",
                "https://d.basemaps.cartocdn.com/dark_all/"
            )
        ) {
            override fun getTileURLString(pMapTileIndex: Long): String {
                return baseUrl +
                    MapTileIndex.getZoom(pMapTileIndex) + "/" +
                    MapTileIndex.getX(pMapTileIndex) + "/" +
                    MapTileIndex.getY(pMapTileIndex) + mImageFilenameEnding
            }
        }
    }

    private fun getDriverLocationGeoPoint(): GeoPoint? {
        val hasFine = ContextCompat.checkSelfPermission(
            context,
            Manifest.permission.ACCESS_FINE_LOCATION
        ) == PackageManager.PERMISSION_GRANTED
        val hasCoarse = ContextCompat.checkSelfPermission(
            context,
            Manifest.permission.ACCESS_COARSE_LOCATION
        ) == PackageManager.PERMISSION_GRANTED
        if (!hasFine && !hasCoarse) return null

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
        return best?.let { GeoPoint(it.latitude, it.longitude) }
    }

    private fun fillColorForHeat(heat: Float): Int {
        val base = when {
            heat >= 0.82f -> Color.parseColor("#DC2626")
            heat >= 0.62f -> Color.parseColor("#EA580C")
            heat >= 0.42f -> Color.parseColor("#D97706")
            heat >= 0.22f -> Color.parseColor("#CA8A04")
            else -> Color.parseColor("#0F766E")
        }
        val alpha = (115 + (heat * 65)).toInt().coerceIn(110, 185)
        return Color.argb(alpha, Color.red(base), Color.green(base), Color.blue(base))
    }

    private fun strokeColorForHeat(heat: Float): Int {
        return when {
            heat >= 0.82f -> Color.parseColor("#FCA5A5")
            heat >= 0.62f -> Color.parseColor("#FDBA74")
            heat >= 0.42f -> Color.parseColor("#FCD34D")
            heat >= 0.22f -> Color.parseColor("#FEF08A")
            else -> Color.parseColor("#5EEAD4")
        }
    }

    private fun buildHexGeoVertices(center: GeoPoint, spacingMeters: Double = RideStorage.HEX_SPACING_METERS): List<GeoPoint> {
        val metersPerDegLat = 111_320.0
        val metersPerDegLng = 111_320.0 * cos(Math.toRadians(center.latitude)).coerceAtLeast(0.1)
        // Pointy-top hex com distância exata de 500 m entre centros vizinhos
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

    private fun createHexLabelDrawable(zone: HeatmapHexZone): BitmapDrawable {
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
        return BitmapDrawable(context.resources, bmp)
    }

    private fun createDriverDotDrawable(): BitmapDrawable {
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
        return BitmapDrawable(context.resources, bmp)
    }

    fun setZones(newZones: List<HeatmapHexZone>, keepSelection: Boolean = true) {
        zones = newZones
        if (!keepSelection || zones.none { it.region == selectedRegion }) {
            selectedRegion = zones.firstOrNull()?.region
        }
        redrawOverlays()
        if (!hasAutoCentered) {
            hasAutoCentered = true
            centerOnDriverOrZones()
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
        // Fallback para corridas antigas sem GPS salvo: projeta hexágonos de 500 m ao redor do motorista
        val (q, r) = spiralCoords[idx % spiralCoords.size]
        val (lat, lng) = RideStorage.hexCenterLatLng500m(q, r, anchor.latitude, anchor.longitude)
        return GeoPoint(lat, lng)
    }

    private fun redrawOverlays() {
        mapView.overlays.clear()

        val driverPoint = getDriverLocationGeoPoint()
        val usingGps = zones.any { it.hasGps }
        badgeView.text = when {
            zones.isEmpty() -> "Mapa real · Grade 500 m"
            usingGps -> "Mapa real · GPS 500 m"
            else -> "Mapa real · 500 m (sem GPS salvo)"
        }

        val anchor = driverPoint ?: defaultCityCenter
        val labelIconCache = mutableListOf<Marker>()

        zones.forEachIndexed { idx, zone ->
            val center = resolveZoneCenter(idx, zone, anchor)
            val isSelected = zone.region == selectedRegion

            val hexPolygon = Polygon(mapView).apply {
                points = buildHexGeoVertices(center, RideStorage.HEX_SPACING_METERS)
                fillPaint.color = fillColorForHeat(zone.heatScore)
                outlinePaint.color = if (isSelected) Color.WHITE else strokeColorForHeat(zone.heatScore)
                outlinePaint.strokeWidth = (if (isSelected) 3.2f else 1.6f) * density
                setOnClickListener { _, _, _ ->
                    selectedRegion = zone.region
                    onZoneSelected?.invoke(zone)
                    redrawOverlays()
                    true
                }
            }
            mapView.overlays.add(hexPolygon)

            val labelMarker = Marker(mapView).apply {
                position = center
                icon = createHexLabelDrawable(zone)
                setAnchor(Marker.ANCHOR_CENTER, Marker.ANCHOR_CENTER)
                infoWindow = null
                setOnMarkerClickListener { _, _ ->
                    selectedRegion = zone.region
                    onZoneSelected?.invoke(zone)
                    redrawOverlays()
                    true
                }
            }
            labelIconCache.add(labelMarker)
        }

        // Adiciona os rótulos por cima de todos os polígonos
        for (m in labelIconCache) {
            mapView.overlays.add(m)
        }

        // Ponto azul da localização real do motorista
        if (driverPoint != null) {
            val driverMarker = Marker(mapView).apply {
                position = driverPoint
                icon = createDriverDotDrawable()
                setAnchor(Marker.ANCHOR_CENTER, Marker.ANCHOR_CENTER)
                infoWindow = null
            }
            mapView.overlays.add(driverMarker)
        }

        mapView.invalidate()
    }

    fun centerOnDriverOrZones() {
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
            mapView.post {
                try {
                    mapView.zoomToBoundingBox(box, true, (36 * density).toInt())
                } catch (_: Exception) {
                    mapView.controller.setZoom(14.0)
                    mapView.controller.setCenter(pts.first())
                }
            }
        } else {
            val target = pts.firstOrNull() ?: anchor
            mapView.controller.setZoom(if (pts.isNotEmpty()) 14.8 else 14.0)
            mapView.controller.animateTo(target)
        }
    }

    fun onResume() {
        mapView.onResume()
    }

    fun onPause() {
        mapView.onPause()
    }
}
