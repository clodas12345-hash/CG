package com.rotalucro.app

import android.content.Context
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.graphics.Path
import android.graphics.RadialGradient
import android.graphics.Shader
import android.graphics.Typeface
import android.util.AttributeSet
import android.view.MotionEvent
import android.view.View
import kotlin.math.PI
import kotlin.math.cos
import kotlin.math.hypot
import kotlin.math.min
import kotlin.math.sin
import kotlin.math.sqrt

class HexHeatmapView @JvmOverloads constructor(
    context: Context,
    attrs: AttributeSet? = null,
    defStyleAttr: Int = 0
) : View(context, attrs, defStyleAttr) {

    var onZoneSelected: ((HeatmapHexZone) -> Unit)? = null

    private var zones: List<HeatmapHexZone> = emptyList()
    private var selectedRegion: String? = null
    private val placedHexes = mutableListOf<PlacedHex>()

    private data class PlacedHex(
        val zone: HeatmapHexZone,
        val cx: Float,
        val cy: Float,
        val radius: Float
    )

    private val density = context.resources.displayMetrics.density
    private val hexPath = Path()

    private val bgPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        color = Color.parseColor("#0C1322")
        style = Paint.Style.FILL
    }

    private val gridLinePaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        color = Color.parseColor("#18233A")
        style = Paint.Style.STROKE
        strokeWidth = 1f * density
    }

    private val ambientHexFillPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        color = Color.parseColor("#141E33")
        style = Paint.Style.FILL
    }

    private val ambientHexStrokePaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        color = Color.parseColor("#22304C")
        style = Paint.Style.STROKE
        strokeWidth = 1.2f * density
    }

    private val hexGlowPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.FILL
    }

    private val hexFillPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.FILL
    }

    private val hexStrokePaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.STROKE
    }

    private val rateTextPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        color = Color.parseColor("#FFFFFF")
        textAlign = Paint.Align.CENTER
        typeface = Typeface.create(Typeface.DEFAULT, Typeface.BOLD)
    }

    private val nameTextPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        color = Color.parseColor("#F8FAFC")
        textAlign = Paint.Align.CENTER
        typeface = Typeface.create(Typeface.DEFAULT, Typeface.BOLD)
    }

    private val subTextPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        color = Color.parseColor("#FDE68A")
        textAlign = Paint.Align.CENTER
        typeface = Typeface.create(Typeface.DEFAULT, Typeface.NORMAL)
    }

    private val emptyTitlePaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        color = Color.parseColor("#CBD5E1")
        textAlign = Paint.Align.CENTER
        textSize = 13.5f * density
        typeface = Typeface.create(Typeface.DEFAULT, Typeface.BOLD)
    }

    private val emptySubPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        color = Color.parseColor("#64748B")
        textAlign = Paint.Align.CENTER
        textSize = 11.5f * density
    }

    private val badgeBgPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        color = Color.parseColor("#CC0B1220")
        style = Paint.Style.FILL
    }

    private val badgeStrokePaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        color = Color.parseColor("#334155")
        style = Paint.Style.STROKE
        strokeWidth = 1f * density
    }

    private val badgeTextPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        color = Color.parseColor("#E2E8F0")
        textSize = 10f * density
        typeface = Typeface.create(Typeface.DEFAULT, Typeface.BOLD)
    }

    private val scaleLinePaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        color = Color.parseColor("#CBD5E1")
        strokeWidth = 2f * density
        style = Paint.Style.STROKE
    }

    // Coordenadas axiais (q, r) em espiral saindo do centro — usado no fallback sem GPS
    private val spiralCoords = listOf(
        0 to 0,
        1 to 0, 1 to -1, 0 to -1, -1 to 0, -1 to 1, 0 to 1,
        2 to 0, 2 to -1, 2 to -2, 1 to -2, 0 to -2, -1 to -1,
        -2 to 0, -2 to 1, -2 to 2, -1 to 2, 0 to 2, 1 to 1
    )

    fun setZones(newZones: List<HeatmapHexZone>, keepSelection: Boolean = true) {
        zones = newZones.take(19)
        if (!keepSelection || zones.none { it.region == selectedRegion }) {
            selectedRegion = zones.firstOrNull()?.region
        }
        selectedRegion?.let { sel ->
            zones.firstOrNull { it.region == sel }?.let { onZoneSelected?.invoke(it) }
        }
        invalidate()
    }

    fun getSelectedZone(): HeatmapHexZone? {
        val sel = selectedRegion ?: return null
        return zones.firstOrNull { it.region == sel }
    }

    private fun buildHexPath(cx: Float, cy: Float, radius: Float) {
        hexPath.reset()
        for (i in 0 until 6) {
            // Hexágono pointy-top (estilo Uber)
            val angleRad = (60.0 * i - 30.0) * PI / 180.0
            val x = cx + (radius * cos(angleRad)).toFloat()
            val y = cy + (radius * sin(angleRad)).toFloat()
            if (i == 0) hexPath.moveTo(x, y) else hexPath.lineTo(x, y)
        }
        hexPath.close()
    }

    private fun axialToPixel(q: Int, r: Int, hexSize: Float, originX: Float, originY: Float): Pair<Float, Float> {
        val x = hexSize * (sqrt(3.0) * q + sqrt(3.0) / 2.0 * r).toFloat()
        val y = hexSize * (1.5f * r)
        return (originX + x) to (originY + y)
    }

    private fun fillColorForHeat(heat: Float): Int {
        return when {
            heat >= 0.82f -> Color.parseColor("#DC2626") // Vermelho intenso (pico Uber)
            heat >= 0.62f -> Color.parseColor("#EA580C") // Laranja quente
            heat >= 0.42f -> Color.parseColor("#D97706") // Âmbar forte
            heat >= 0.22f -> Color.parseColor("#CA8A04") // Ouro
            else -> Color.parseColor("#0F766E")          // Verde-azulado (índice inicial)
        }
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

    private fun shortenLabel(raw: String, maxChars: Int): String {
        val clean = raw.trim()
        if (clean.length <= maxChars) return clean
        val words = clean.split(" ").filter { it.isNotBlank() }
        if (words.size >= 2 && words[0].length <= 3) {
            val second = words[1]
            if (second.length <= maxChars) return second
        }
        return clean.take(maxChars - 1).trimEnd() + "…"
    }

    override fun onDraw(canvas: Canvas) {
        super.onDraw(canvas)
        val w = width.toFloat()
        val h = height.toFloat()
        if (w <= 0f || h <= 0f) return

        val corner = 14f * density
        canvas.drawRoundRect(0f, 0f, w, h, corner, corner, bgPaint)

        // Linhas sutis estilo mapa escuro
        val step = 34f * density
        var x = step
        while (x < w) {
            canvas.drawLine(x, 0f, x, h, gridLinePaint)
            x += step
        }
        var y = step
        while (y < h) {
            canvas.drawLine(0f, y, w, y, gridLinePaint)
            y += step
        }

        val cx0 = w / 2f
        val cy0 = h / 2f
        val count = zones.size
        val usingGps = zones.any { it.hasGps }

        // Resolve coordenadas axiais reais (500m GPS) ou espiral (fallback sem GPS)
        val coordList = if (usingGps) {
            zones.map { it.hexQ to it.hexR }
        } else {
            zones.indices.map { spiralCoords[it] }
        }

        val unitCoords = coordList.map { (q, r) ->
            val ux = (sqrt(3.0) * q + sqrt(3.0) / 2.0 * r).toFloat()
            val uy = 1.5f * r
            ux to uy
        }

        val minUx = unitCoords.minOfOrNull { it.first } ?: 0f
        val maxUx = unitCoords.maxOfOrNull { it.first } ?: 0f
        val minUy = unitCoords.minOfOrNull { it.second } ?: 0f
        val maxUy = unitCoords.maxOfOrNull { it.second } ?: 0f

        val spanX = (maxUx - minUx) + 2.6f
        val spanY = (maxUy - minUy) + 2.8f
        val fitRadius = min((w * 0.86f) / spanX, (h * 0.78f) / spanY)

        val hexRadius = when {
            count <= 1 -> min(min(w, h) * 0.22f, 56f * density)
            usingGps -> fitRadius.coerceIn(22f * density, 50f * density)
            count <= 7 -> min(min(w, h) * 0.88f / 5.4f, 48f * density)
            count <= 13 -> min(min(w, h) * 0.88f / 6.9f, 39f * density)
            else -> min(min(w, h) * 0.88f / 8.2f, 34f * density)
        }
        val spacedSize = hexRadius * 1.07f
        val centerOffsetX = cx0 - (((minUx + maxUx) / 2f) * spacedSize)
        val centerOffsetY = cy0 - (((minUy + maxUy) / 2f) * spacedSize)

        // Desenha colmeia ambiente discreta ao fundo (cara de mapa de calor Uber 500m)
        for ((q, r) in spiralCoords) {
            val (px, py) = axialToPixel(q, r, spacedSize, cx0, cy0)
            if (px < -hexRadius || px > w + hexRadius || py < -hexRadius || py > h + hexRadius) continue
            buildHexPath(px, py, hexRadius * 0.96f)
            canvas.drawPath(hexPath, ambientHexFillPaint)
            canvas.drawPath(hexPath, ambientHexStrokePaint)
        }

        placedHexes.clear()

        if (zones.isEmpty()) {
            canvas.drawText("Grade hexagonal de 500 m aguardando aceites", cx0, cy0 - 6f * density, emptyTitlePaint)
            canvas.drawText("Aceite corridas na Uber, 99 ou InDrive para acender as regiões", cx0, cy0 + 16f * density, emptySubPaint)
        } else {
            // Primeiro passa: halos de calor (brilho radial estilo surge)
            zones.forEachIndexed { idx, zone ->
                val (q, r) = coordList[idx]
                val (px, py) = axialToPixel(q, r, spacedSize, centerOffsetX, centerOffsetY)
                val baseColor = fillColorForHeat(zone.heatScore)
                val glowAlpha = (55 + (zone.heatScore * 95)).toInt().coerceIn(45, 150)
                val glowColor = Color.argb(glowAlpha, Color.red(baseColor), Color.green(baseColor), Color.blue(baseColor))
                val glowRadius = hexRadius * (1.28f + zone.heatScore * 0.25f)
                hexGlowPaint.shader = RadialGradient(
                    px, py, glowRadius,
                    intArrayOf(glowColor, Color.TRANSPARENT),
                    floatArrayOf(0.25f, 1f),
                    Shader.TileMode.CLAMP
                )
                canvas.drawCircle(px, py, glowRadius, hexGlowPaint)
            }
            hexGlowPaint.shader = null

            // Segunda passa: hexágonos ativos + textos
            zones.forEachIndexed { idx, zone ->
                val (q, r) = coordList[idx]
                val (px, py) = axialToPixel(q, r, spacedSize, centerOffsetX, centerOffsetY)
                val isSelected = zone.region == selectedRegion
                val drawRadius = if (isSelected) hexRadius * 1.00f else hexRadius * 0.94f

                placedHexes.add(PlacedHex(zone, px, py, drawRadius))

                val baseFill = fillColorForHeat(zone.heatScore)
                val fillAlpha = (185 + (zone.heatScore * 55)).toInt().coerceIn(175, 240)
                hexFillPaint.color = Color.argb(fillAlpha, Color.red(baseFill), Color.green(baseFill), Color.blue(baseFill))

                buildHexPath(px, py, drawRadius)
                canvas.drawPath(hexPath, hexFillPaint)

                hexStrokePaint.color = if (isSelected) Color.WHITE else strokeColorForHeat(zone.heatScore)
                hexStrokePaint.strokeWidth = (if (isSelected) 3.0f else 1.5f) * density
                canvas.drawPath(hexPath, hexStrokePaint)

                // Tipografia proporcional ao tamanho do hexágono
                rateTextPaint.textSize = (drawRadius * 0.34f).coerceIn(9.5f * density, 16f * density)
                nameTextPaint.textSize = (drawRadius * 0.24f).coerceIn(8f * density, 12f * density)
                subTextPaint.textSize = (drawRadius * 0.21f).coerceIn(7f * density, 10.5f * density)

                val maxLabelChars = if (drawRadius >= 42f * density) 11 else 8
                val regionLabel = shortenLabel(zone.region, maxLabelChars)
                val countText = if (zone.acceptedCount == 1) "1 aceita" else "${zone.acceptedCount} aceitas"

                canvas.drawText("${zone.acceptRatePct}%", px, py - drawRadius * 0.16f, rateTextPaint)
                canvas.drawText(regionLabel, px, py + drawRadius * 0.14f, nameTextPaint)
                canvas.drawText(countText, px, py + drawRadius * 0.40f, subTextPaint)
            }
        }

        // Badge superior esquerdo indicando a grade de 500 m
        val modeLabel = if (usingGps) "Grade GPS · 500 m" else "Hexágonos · 500 m"
        val badgePadH = 8f * density
        val badgeW = badgeTextPaint.measureText(modeLabel) + badgePadH * 2
        val badgeH = 22f * density
        val badgeLeft = 10f * density
        val badgeTop = 10f * density
        canvas.drawRoundRect(badgeLeft, badgeTop, badgeLeft + badgeW, badgeTop + badgeH, 6f * density, 6f * density, badgeBgPaint)
        canvas.drawRoundRect(badgeLeft, badgeTop, badgeLeft + badgeW, badgeTop + badgeH, 6f * density, 6f * density, badgeStrokePaint)
        canvas.drawText(modeLabel, badgeLeft + badgePadH, badgeTop + 14.5f * density, badgeTextPaint)

        // Barra de escala 500 m no canto inferior direito (distância exata entre centros vizinhos)
        val scalePx = (spacedSize * sqrt(3.0).toFloat()).coerceIn(36f * density, 96f * density)
        val sRight = w - 12f * density
        val sLeft = sRight - scalePx
        val sY = h - 14f * density
        canvas.drawLine(sLeft, sY, sRight, sY, scaleLinePaint)
        canvas.drawLine(sLeft, sY - 4f * density, sLeft, sY + 4f * density, scaleLinePaint)
        canvas.drawLine(sRight, sY - 4f * density, sRight, sY + 4f * density, scaleLinePaint)
        val scaleLabel = "500 m"
        val scaleTextW = badgeTextPaint.measureText(scaleLabel)
        canvas.drawText(scaleLabel, (sLeft + sRight - scaleTextW) / 2f, sY - 6f * density, badgeTextPaint)
    }

    override fun onTouchEvent(event: MotionEvent): Boolean {
        if (event.action == MotionEvent.ACTION_UP) {
            val hit = placedHexes.minByOrNull { hypot(event.x - it.cx, event.y - it.cy) }
            if (hit != null && hypot(event.x - hit.cx, event.y - hit.cy) <= hit.radius * 1.05f) {
                selectedRegion = hit.zone.region
                onZoneSelected?.invoke(hit.zone)
                invalidate()
                performClick()
                return true
            }
        }
        return true
    }

    override fun performClick(): Boolean {
        return super.performClick()
    }
}
