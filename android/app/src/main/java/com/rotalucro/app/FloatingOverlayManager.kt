package com.rotalucro.app

import android.accessibilityservice.AccessibilityService
import android.animation.AnimatorSet
import android.animation.ObjectAnimator
import android.animation.ValueAnimator
import android.annotation.SuppressLint
import android.content.Context
import android.graphics.Color
import android.graphics.PixelFormat
import android.graphics.Rect
import android.graphics.drawable.GradientDrawable
import android.hardware.display.DisplayManager
import android.os.Build
import android.os.Handler
import android.os.Looper
import android.os.SystemClock
import android.provider.Settings
import android.text.SpannableStringBuilder
import android.text.Spanned
import android.text.style.ForegroundColorSpan
import android.text.style.RelativeSizeSpan
import android.util.TypedValue
import android.view.Display
import android.view.Gravity
import android.view.LayoutInflater
import android.view.MotionEvent
import android.view.View
import android.view.WindowManager
import android.view.animation.AccelerateDecelerateInterpolator
import android.widget.LinearLayout
import android.widget.TextView
import java.util.Locale

class FloatingOverlayManager(private val context: Context) {

    private data class OverlayEntry(
        val view: View,
        val wm: WindowManager,
        val pulseAnimator: AnimatorSet? = null,
        @Volatile var screenRect: Rect = Rect()
    )

    private val defaultWindowManager = context.getSystemService(Context.WINDOW_SERVICE) as WindowManager
    private val mainHandler = Handler(Looper.getMainLooper())
    private val activeOverlays = mutableMapOf<String, OverlayEntry>()

    @Volatile
    private var activePackageSnapshot: Set<String> = emptySet()

    @Volatile
    private var activeOverlayRectsSnapshot: List<Rect> = emptyList()

    fun hasActiveOverlays(): Boolean = activePackageSnapshot.isNotEmpty()

    fun getActivePackages(): Set<String> = activePackageSnapshot

    fun getActiveOverlayScreenRects(): List<Rect> = activeOverlayRectsSnapshot.map { Rect(it) }

    private fun refreshOverlaySnapshots() {
        activePackageSnapshot = activeOverlays.keys.toSet()
        activeOverlayRectsSnapshot = activeOverlays.values
            .map { Rect(it.screenRect) }
            .filter { it.width() > 0 && it.height() > 0 }
    }

    private fun getScreenSize(): Pair<Int, Int> {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) {
            try {
                val bounds = defaultWindowManager.maximumWindowMetrics.bounds
                if (bounds.width() > 0 && bounds.height() > 0) {
                    return bounds.width() to bounds.height()
                }
            } catch (_: Throwable) {
            }
        }
        val dm = context.resources.displayMetrics
        return dm.widthPixels.coerceAtLeast(1) to dm.heightPixels.coerceAtLeast(1)
    }

    private fun createWindowManagerForDisplay(winType: Int): WindowManager? {
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.R) return null
        return try {
            val dm = context.getSystemService(Context.DISPLAY_SERVICE) as? DisplayManager ?: return null
            val display = dm.getDisplay(Display.DEFAULT_DISPLAY) ?: return null
            val displayCtx = context.createDisplayContext(display)
            val winCtx = displayCtx.createWindowContext(winType, null)
            winCtx.getSystemService(Context.WINDOW_SERVICE) as? WindowManager
        } catch (_: Throwable) {
            null
        }
    }

    private data class VerdictPalette(
        val headerHex: String,
        val bodyHex: String,
        val borderHex: String,
        val heroHex: String,
        val iconSymbol: String
    )

    private fun verdictPalette(verdict: RideVerdict, isNight: Boolean): VerdictPalette = if (isNight) {
        when (verdict) {
            RideVerdict.GREEN -> VerdictPalette(
                headerHex = "#065F46",
                bodyHex = "#E8031A0E",
                borderHex = "#047857",
                heroHex = "#34D399",
                iconSymbol = "✓"
            )
            RideVerdict.YELLOW -> VerdictPalette(
                headerHex = "#78350F",
                bodyHex = "#E81C0E03",
                borderHex = "#92400E",
                heroHex = "#D97706",
                iconSymbol = "!"
            )
            RideVerdict.RED -> VerdictPalette(
                headerHex = "#881337",
                bodyHex = "#E8240410",
                borderHex = "#9F1239",
                heroHex = "#FB7185",
                iconSymbol = "✕"
            )
        }
    } else {
        when (verdict) {
            RideVerdict.GREEN -> VerdictPalette(
                headerHex = "#10B981",
                bodyHex = "#FF052E16",
                borderHex = "#047857",
                heroHex = "#6EE7B7",
                iconSymbol = "✓"
            )
            RideVerdict.YELLOW -> VerdictPalette(
                headerHex = "#EA8C00",
                bodyHex = "#FF2D1705",
                borderHex = "#D97706",
                heroHex = "#FEF08A",
                iconSymbol = "!"
            )
            RideVerdict.RED -> VerdictPalette(
                headerHex = "#F40B47",
                bodyHex = "#FF3B0617",
                borderHex = "#BE123C",
                heroHex = "#FDA4AF",
                iconSymbol = "✕"
            )
        }
    }

    private fun makeCardBackground(palette: VerdictPalette, density: Float): GradientDrawable {
        return GradientDrawable().apply {
            shape = GradientDrawable.RECTANGLE
            cornerRadius = 14f * density
            setColor(Color.parseColor(palette.bodyHex))
            setStroke((1.5f * density).toInt().coerceAtLeast(2), Color.parseColor(palette.borderHex))
        }
    }

    private fun makeHeaderBackground(palette: VerdictPalette, density: Float): GradientDrawable {
        val r = 13f * density
        return GradientDrawable().apply {
            shape = GradientDrawable.RECTANGLE
            cornerRadii = floatArrayOf(r, r, r, r, 0f, 0f, 0f, 0f)
            setColor(Color.parseColor(palette.headerHex))
        }
    }

    private fun makeIconCircleDrawable(density: Float): GradientDrawable {
        return GradientDrawable().apply {
            shape = GradientDrawable.OVAL
            setColor(Color.TRANSPARENT)
            setStroke((1.8f * density).toInt().coerceAtLeast(2), Color.WHITE)
        }
    }

    private fun makeHourHighlightBackground(
        palette: VerdictPalette,
        density: Float,
        isNight: Boolean = false
    ): GradientDrawable {
        val base = Color.parseColor(palette.headerHex)
        val fill = Color.argb(if (isNight) 44 else 64, Color.red(base), Color.green(base), Color.blue(base))
        val hero = Color.parseColor(palette.heroHex)
        val stroke = if (isNight) Color.argb(180, Color.red(hero), Color.green(hero), Color.blue(hero)) else hero
        return GradientDrawable().apply {
            shape = GradientDrawable.RECTANGLE
            cornerRadius = 11f * density
            setColor(fill)
            setStroke((1.6f * density).toInt().coerceAtLeast(2), stroke)
        }
    }

    private fun startHourPulseAnimator(hourBox: View, hourValue: View): AnimatorSet {
        val scaleX = ObjectAnimator.ofFloat(hourBox, View.SCALE_X, 1.0f, 1.025f).apply {
            duration = 620L
            repeatCount = ValueAnimator.INFINITE
            repeatMode = ValueAnimator.REVERSE
            interpolator = AccelerateDecelerateInterpolator()
        }
        val scaleY = ObjectAnimator.ofFloat(hourBox, View.SCALE_Y, 1.0f, 1.025f).apply {
            duration = 620L
            repeatCount = ValueAnimator.INFINITE
            repeatMode = ValueAnimator.REVERSE
            interpolator = AccelerateDecelerateInterpolator()
        }
        val alpha = ObjectAnimator.ofFloat(hourValue, View.ALPHA, 1.0f, 0.80f).apply {
            duration = 620L
            repeatCount = ValueAnimator.INFINITE
            repeatMode = ValueAnimator.REVERSE
            interpolator = AccelerateDecelerateInterpolator()
        }
        return AnimatorSet().apply {
            playTogether(scaleX, scaleY, alpha)
            start()
        }
    }

    private fun nonBreaking(text: String): String = text.replace(' ', '\u00A0')

    private fun buildValueWithUnit(
        valueText: String,
        unitText: String,
        unitColor: Int,
        unitScale: Float
    ): SpannableStringBuilder {
        val safeVal = nonBreaking(valueText)
        return SpannableStringBuilder(safeVal).apply {
            val start = length
            append(unitText)
            setSpan(RelativeSizeSpan(unitScale), start, length, Spanned.SPAN_EXCLUSIVE_EXCLUSIVE)
            setSpan(ForegroundColorSpan(unitColor), start, length, Spanned.SPAN_EXCLUSIVE_EXCLUSIVE)
        }
    }

    private fun fitSingleLineDp(
        tv: TextView,
        maxWidthPx: Float,
        maxSizeDp: Float,
        minSizeDp: Float,
        density: Float,
        unitText: String? = null,
        unitScale: Float = 1f
    ) {
        if (maxWidthPx <= 0f) {
            tv.setTextSize(TypedValue.COMPLEX_UNIT_DIP, maxSizeDp)
            return
        }
        val paint = tv.paint
        val fullText = tv.text?.toString().orEmpty()
        val mainPart = if (!unitText.isNullOrEmpty() && fullText.endsWith(unitText)) {
            fullText.dropLast(unitText.length)
        } else {
            fullText
        }
        val suffixPart = if (!unitText.isNullOrEmpty() && fullText.endsWith(unitText)) unitText else ""
        val targetWidth = maxWidthPx * 0.96f
        var chosenDp = minSizeDp
        var sizeDp = maxSizeDp
        while (sizeDp >= minSizeDp) {
            paint.textSize = sizeDp * density
            val mainW = paint.measureText(mainPart)
            val suffixW = if (suffixPart.isNotEmpty()) {
                paint.textSize = sizeDp * unitScale * density
                paint.measureText(suffixPart)
            } else {
                0f
            }
            if (mainW + suffixW <= targetWidth) {
                chosenDp = sizeDp
                break
            }
            sizeDp -= 0.5f
        }
        tv.setTextSize(TypedValue.COMPLEX_UNIT_DIP, chosenDp)
    }

    @SuppressLint("ClickableViewAccessibility", "RtlHardcoded")
    fun showSemaphorePopup(
        packageName: String,
        windowBounds: Rect,
        offer: RideOffer,
        calc: RideCalculation,
        settings: DriverSettings = DriverSettings(),
        onUserDismissed: ((String) -> Unit)? = null,
        onError: ((String) -> Unit)? = null,
        onMarkRiskHere: ((String, (Boolean) -> Unit) -> Unit)? = null
    ) {
        val isAccessibilityCtx = context is AccessibilityService
        val canDrawAppOverlay = Settings.canDrawOverlays(context)
        if (!isAccessibilityCtx && !canDrawAppOverlay) {
            ClickCertoDiagLog.log("POPUP", "Falha: sem permissão de sobreposição ($packageName)")
            onError?.invoke("Sem permissão de Sobrepor Tela")
            return
        }

        val renderNow = Runnable {
            dismissPopupImmediate(packageName)

            val view = try {
                LayoutInflater.from(context).inflate(R.layout.overlay_semaphore_card, null)
            } catch (e: Throwable) {
                ClickCertoDiagLog.log("POPUP", "Falha ao inflar layout ($packageName): ${e.javaClass.simpleName}")
                onError?.invoke("Falha ao inflar pop-up: ${e.javaClass.simpleName}")
                return@Runnable
            }
            val isNight = RideStorage.shouldUseNightPopup(settings.popupNightMode)
            view.visibility = View.VISIBLE
            view.alpha = if (isNight) 0.88f else 1f

            val density = context.resources.displayMetrics.density.coerceAtLeast(1f)
            val palette = verdictPalette(calc.verdict, isNight)

            val root = view.findViewById<LinearLayout>(R.id.overlayCardRoot)
            val headerBar = view.findViewById<LinearLayout>(R.id.overlayHeaderBar)
            val tvIcon = view.findViewById<TextView>(R.id.tvOverlayVerdictIcon)
            val tvVerdictLabel = view.findViewById<TextView>(R.id.tvOverlayVerdictLabel)
            val tvApp = view.findViewById<TextView>(R.id.tvOverlayApp)
            val tvPerKm = view.findViewById<TextView>(R.id.tvOverlayPerKm)
            val perHourBox = view.findViewById<LinearLayout>(R.id.overlayPerHourBox)
            val tvPerHour = view.findViewById<TextView>(R.id.tvOverlayPerHour)
            val tvNetPerKm = view.findViewById<TextView>(R.id.tvOverlayNetPerKm)
            val tvNetPerHour = view.findViewById<TextView>(R.id.tvOverlayNetPerHour)
            val tvDistLabel = view.findViewById<TextView>(R.id.tvOverlayDistLabel)
            val tvTimeLabel = view.findViewById<TextView>(R.id.tvOverlayTimeLabel)
            val tvNetLabel = view.findViewById<TextView>(R.id.tvOverlayNetLabel)
            val tvTotalDist = view.findViewById<TextView>(R.id.tvOverlayTotalDist)
            val tvTotalTime = view.findViewById<TextView>(R.id.tvOverlayTotalTime)
            val tvNet = view.findViewById<TextView>(R.id.tvOverlayNet)
            val layoutFlags = view.findViewById<LinearLayout>(R.id.layoutOverlayFlags)
            val tvFlagStop = view.findViewById<TextView>(R.id.tvFlagStop)
            val tvFlagCash = view.findViewById<TextView>(R.id.tvFlagCash)
            val tvFlagToll = view.findViewById<TextView>(R.id.tvFlagToll)
            val tvFlagOutSp = view.findViewById<TextView>(R.id.tvFlagOutSp)
            val tvFlagLongTrip = view.findViewById<TextView>(R.id.tvFlagLongTrip)
            val tvFlagRodizio = view.findViewById<TextView>(R.id.tvFlagRodizio)
            val btnMarkRisk = view.findViewById<TextView>(R.id.btnOverlayMarkRiskHere)

            val isLongByDist = settings.maxTripDistanceKm > 0.0 && calc.totalDistanceKm > settings.maxTripDistanceKm
            val isLongByTime = settings.maxTripTimeMin > 0 && calc.totalTimeMin > settings.maxTripTimeMin
            val isLongTrip = isLongByDist || isLongByTime
            val rodizioStatus = SpRodizioHelper.getTimeStatus(settings)
            val showRodizioChip = rodizioStatus != RodizioStatus.NONE
            val hasAnyFlag = offer.hasIntermediateStop || offer.isCashPayment || offer.hasToll ||
                offer.isIntermunicipal || isLongTrip || showRodizioChip
            if (hasAnyFlag) {
                layoutFlags?.visibility = View.VISIBLE
                fun styleChip(tv: TextView?, show: Boolean, bgHex: String) {
                    if (tv == null) return
                    tv.visibility = if (show) View.VISIBLE else View.GONE
                    if (show) {
                        tv.background = GradientDrawable().apply {
                            shape = GradientDrawable.RECTANGLE
                            cornerRadius = 5f * density
                            setColor(Color.parseColor(bgHex))
                        }
                    }
                }
                styleChip(tvFlagStop, offer.hasIntermediateStop, "#D97706")
                styleChip(tvFlagCash, offer.isCashPayment, "#15803D")
                styleChip(tvFlagToll, offer.hasToll, "#0284C7")
                if (offer.isIntermunicipal && tvFlagOutSp != null) {
                    tvFlagOutSp.text = if (offer.intermunicipalCity.isNotBlank()) {
                        offer.intermunicipalCity.uppercase(Locale.ROOT).take(14)
                    } else {
                        "FORA SP"
                    }
                    styleChip(tvFlagOutSp, true, "#7E22CE")
                } else {
                    tvFlagOutSp?.visibility = View.GONE
                }
                if (isLongTrip && tvFlagLongTrip != null) {
                    tvFlagLongTrip.text = when {
                        isLongByDist && isLongByTime -> "LONGA"
                        isLongByDist -> ">${settings.maxTripDistanceKm.toInt()} KM"
                        else -> ">${settings.maxTripTimeMin} MIN"
                    }
                    styleChip(tvFlagLongTrip, true, "#C2410C")
                } else {
                    tvFlagLongTrip?.visibility = View.GONE
                }
                if (showRodizioChip && tvFlagRodizio != null) {
                    tvFlagRodizio.text = if (rodizioStatus == RodizioStatus.ACTIVE) "RODÍZIO" else "RODÍZIO LOGO"
                    styleChip(
                        tvFlagRodizio,
                        true,
                        if (rodizioStatus == RodizioStatus.ACTIVE) "#B91C1C" else "#C2410C"
                    )
                } else {
                    tvFlagRodizio?.visibility = View.GONE
                }
            } else {
                layoutFlags?.visibility = View.GONE
            }

            if (btnMarkRisk != null) {
                btnMarkRisk.visibility = if (onMarkRiskHere != null) View.VISIBLE else View.GONE
                btnMarkRisk.background = GradientDrawable().apply {
                    shape = GradientDrawable.RECTANGLE
                    cornerRadius = 7f * density
                    setColor(Color.parseColor(if (isNight) "#26EF4444" else "#33EF4444"))
                    setStroke((1f * density).toInt().coerceAtLeast(1), Color.parseColor(if (isNight) "#55EF4444" else "#80EF4444"))
                }
                if (isNight) {
                    btnMarkRisk.setTextColor(Color.parseColor("#E2B4B4"))
                }
                var saving = false
                var saved = false
                btnMarkRisk.setOnClickListener {
                    TabletSplitAccessibilityService.notifyInternalOverlayTouch()
                    if (saving || saved) return@setOnClickListener
                    saving = true
                    btnMarkRisk.text = "Salvando localização..."
                    onMarkRiskHere?.invoke(packageName) { ok ->
                        mainHandler.post {
                            saving = false
                            if (ok) {
                                saved = true
                                btnMarkRisk.text = "✓ Área de risco salva no mapa"
                                btnMarkRisk.setTextColor(Color.parseColor("#86EFAC"))
                                btnMarkRisk.background = GradientDrawable().apply {
                                    shape = GradientDrawable.RECTANGLE
                                    cornerRadius = 7f * density
                                    setColor(Color.parseColor("#3322C55E"))
                                    setStroke((1f * density).toInt().coerceAtLeast(1), Color.parseColor("#22C55E"))
                                }
                            } else {
                                btnMarkRisk.text = "⚠ Sem GPS — toque para tentar"
                                btnMarkRisk.setTextColor(Color.parseColor("#FDE047"))
                            }
                        }
                    }
                }
            }

            val strokePx = (1.5f * density).toInt().coerceAtLeast(2)
            root.visibility = View.VISIBLE
            root.setPadding(strokePx, strokePx, strokePx, strokePx)
            root.background = makeCardBackground(palette, density)
            headerBar.background = makeHeaderBackground(palette, density)
            perHourBox.background = makeHourHighlightBackground(palette, density, isNight)
            tvIcon.background = makeIconCircleDrawable(density)
            tvIcon.text = palette.iconSymbol
            tvVerdictLabel.text = calc.verdictLabel

            val categoryClean = offer.category.trim()
            tvApp.text = when {
                categoryClean.isBlank() || categoryClean.equals("Padrão", ignoreCase = true) -> offer.appName
                else -> "${offer.appName} · $categoryClean"
            }

            val heroColor = Color.parseColor(palette.heroHex)
            val primaryInk = if (isNight) Color.parseColor("#E2E8F0") else Color.WHITE
            tvPerKm.setTextColor(heroColor)
            tvPerHour.setTextColor(primaryInk)
            tvVerdictLabel.setTextColor(primaryInk)
            tvApp.setTextColor(if (isNight) Color.parseColor("#CBD5E1") else Color.WHITE)
            tvTotalDist.setTextColor(primaryInk)
            tvTotalTime.setTextColor(primaryInk)

            val perKmText = RideCalculator.formatBRL(calc.grossPerKm)
            val perHourText = RideCalculator.formatBRL(calc.grossPerHour)
            val netProfitText = RideCalculator.formatBRL(calc.netProfitBRL)
            tvPerKm.text = buildValueWithUnit(
                perKmText,
                "/km",
                Color.parseColor("#B8FFFFFF"),
                0.56f
            )
            tvPerHour.text = buildValueWithUnit(
                perHourText,
                "/h",
                Color.parseColor("#E6FFFFFF"),
                0.54f
            )
            tvNetPerKm.text = nonBreaking("Líq: ${RideCalculator.formatBRL(calc.netPerKm)}/km")
            tvNetPerHour.text = nonBreaking("Líq: ${RideCalculator.formatBRL(calc.netPerHour)}/h")

            tvTotalDist.text = nonBreaking(String.format(Locale.US, "%.1f km", calc.totalDistanceKm))
            tvTotalTime.text = nonBreaking("${calc.totalTimeMin} min")
            tvNet.text = nonBreaking(netProfitText)
            tvNet.setTextColor(
                if (calc.netProfitBRL >= 0) Color.WHITE else Color.parseColor("#FDA4AF")
            )

            val (screenW, screenH) = getScreenSize()
            val validBounds = windowBounds.width() >= (100 * density).toInt() &&
                windowBounds.height() >= (100 * density).toInt() &&
                windowBounds.left < screenW &&
                windowBounds.top < screenH
            val effLeft = if (validBounds) windowBounds.left.coerceAtLeast(0) else 0
            val effTop = if (validBounds) windowBounds.top.coerceAtLeast(0) else 0
            val safeWidth = if (validBounds) windowBounds.width().coerceAtMost(screenW - effLeft) else screenW
            val safeHeight = if (validBounds) windowBounds.height().coerceAtMost(screenH - effTop) else screenH
            val effBottom = (effTop + safeHeight).coerceAtMost(screenH)

            val isTabletDevice = context.resources.configuration.smallestScreenWidthDp >= 600
            val isHorizontalSplit = safeWidth < (screenW * 0.86f)
            val isVerticalSplit = safeHeight < (screenH * 0.86f)
            val isMultiWindowSplit = isHorizontalSplit || isVerticalSplit
            val dividerPad = if (isHorizontalSplit) (10 * density).toInt() else (8 * density).toInt()
            val vDividerPad = if (isVerticalSplit) (4 * density).toInt() else 0

            val desiredWidth = when {
                isTabletDevice && !isMultiWindowSplit ->
                    (safeWidth * 0.56f).toInt().coerceAtLeast((360 * density).toInt()).coerceAtMost((470 * density).toInt())
                isHorizontalSplit && safeWidth < (screenW * 0.42f) ->
                    (safeWidth * 0.88f).toInt().coerceAtLeast((260 * density).toInt()).coerceAtMost((350 * density).toInt())
                isHorizontalSplit ->
                    (safeWidth * 0.82f).toInt().coerceAtLeast((286 * density).toInt()).coerceAtMost((420 * density).toInt())
                else ->
                    (safeWidth * 0.90f).toInt().coerceAtLeast((296 * density).toInt()).coerceAtMost((420 * density).toInt())
            }
            val maxPaneWidth = (safeWidth - dividerPad * 2).coerceAtLeast((140 * density).toInt())
            val popupWidth = desiredWidth
                .coerceAtMost(maxPaneWidth)
                .coerceAtMost(safeWidth)
                .coerceAtLeast((140 * density).toInt().coerceAtMost(safeWidth))
                .coerceAtMost(screenW)

            // Calcula a largura real disponível de cada coluna (lista à esquerda | km + hora à direita)
            // e ajusta a fonte em DP (imune à escala de fonte do sistema).
            val bodyInnerWidth = (popupWidth - strokePx * 2 - (20 * density).toInt()).coerceAtLeast((120 * density).toInt())
            val mainRowAvailable = (bodyInnerWidth - (15 * density).toInt()).coerceAtLeast((105 * density).toInt())
            val mainWeightSum = 1.06f + 1.64f
            val leftListWidth = mainRowAvailable * (1.06f / mainWeightSum)
            val leftLabelWidth = (leftListWidth - (5 * density)) * 0.48f
            val leftValueWidth = (leftListWidth - (5 * density)) * 0.52f

            val rightAreaWidth = (mainRowAvailable * (1.64f / mainWeightSum) - (6 * density)).coerceAtLeast(80f)
            val rightWeightSum = 0.90f + 1.18f
            val perKmColWidth = rightAreaWidth * (0.90f / rightWeightSum)
            val rightBoxInnerWidth = (rightAreaWidth * (1.18f / rightWeightSum) - (16 * density)).coerceAtLeast(36f)

            val isNarrowPopup = popupWidth < (320 * density).toInt()
            val headerAvailableW = (popupWidth - (22 * density) - (21 * density) - (15 * density)).coerceAtLeast(80f * density)
            fitSingleLineDp(tvVerdictLabel, headerAvailableW * 0.56f, if (isNarrowPopup) 11.8f else 13.5f, 9f, density)
            fitSingleLineDp(tvApp, headerAvailableW * 0.42f, if (isNarrowPopup) 10.2f else 11.8f, 8f, density)

            tvDistLabel?.let { fitSingleLineDp(it, leftLabelWidth, if (isNarrowPopup) 8.6f else 9.8f, 7.2f, density) }
            tvTimeLabel?.let { fitSingleLineDp(it, leftLabelWidth, if (isNarrowPopup) 8.6f else 9.8f, 7.2f, density) }
            tvNetLabel?.let { fitSingleLineDp(it, leftLabelWidth, if (isNarrowPopup) 8.6f else 9.8f, 7.2f, density) }
            fitSingleLineDp(tvTotalDist, leftValueWidth, if (isNarrowPopup) 10.6f else 12.2f, 7.5f, density)
            fitSingleLineDp(tvTotalTime, leftValueWidth, if (isNarrowPopup) 10.6f else 12.2f, 7.5f, density)
            fitSingleLineDp(tvNet, leftValueWidth, if (isNarrowPopup) 10.4f else 12.0f, 7.2f, density)

            fitSingleLineDp(tvPerKm, perKmColWidth, if (isNarrowPopup) 13.8f else 16.5f, 8.2f, density, "/km", 0.56f)
            fitSingleLineDp(tvPerHour, rightBoxInnerWidth, if (isNarrowPopup) 16.2f else 20.5f, 9.6f, density, "/h", 0.54f)
            fitSingleLineDp(tvNetPerKm, perKmColWidth, if (isNarrowPopup) 8.6f else 10.2f, 7.0f, density)
            fitSingleLineDp(tvNetPerHour, rightBoxInnerWidth, if (isNarrowPopup) 9.0f else 10.8f, 7.0f, density)

            val sideMargin = if (isHorizontalSplit) dividerPad else (10 * density).toInt()
            // Sempre mantém o pop-up dentro da janela do próprio aplicativo (sem cruzar a barra divisória da tela dividida),
            // respeitando Esquerda, Centro ou Direita dentro dessa janela.
            val canPadHoriz = safeWidth >= (popupWidth + dividerPad * 2)
            val paneMinX = if (canPadHoriz) effLeft + dividerPad else effLeft
            val paneMaxX = if (canPadHoriz) {
                (effLeft + safeWidth - popupWidth - dividerPad).coerceAtLeast(paneMinX)
            } else {
                (effLeft + safeWidth - popupWidth).coerceAtLeast(paneMinX)
            }
            val rawTargetX = when (settings.popupPosition) {
                PopupPosition.LEFT -> effLeft + sideMargin
                PopupPosition.CENTER -> effLeft + ((safeWidth - popupWidth) / 2)
                PopupPosition.RIGHT -> effLeft + (safeWidth - popupWidth - sideMargin)
            }
            val maxX = (screenW - popupWidth).coerceAtLeast(0)
            val targetX = rawTargetX
                .coerceIn(paneMinX, paneMaxX)
                .coerceIn(0, maxX)
            val placeAtBottom = offer.preferBottomPopup
            val topOffset = if (isVerticalSplit) (2 * density).toInt() else (4 * density).toInt()
            val bottomOffset = if (isVerticalSplit) (8 * density).toInt() else (20 * density).toInt()
            val baseHeightDp = 136f +
                (if (hasAnyFlag) 24f else 0f) +
                (if (onMarkRiskHere != null) 28f else 0f)
            val estPopupHeight = (baseHeightDp * density).toInt().coerceAtMost((safeHeight - vDividerPad * 2).coerceAtLeast((116 * density).toInt()))
            val paneMinY = (effTop + vDividerPad).coerceAtMost(effBottom)
            val paneMaxY = (effBottom - estPopupHeight - vDividerPad).coerceAtLeast(paneMinY)
            val globalMaxY = (screenH - estPopupHeight).coerceAtLeast(0)
            var estTopY = if (placeAtBottom) {
                (effBottom - estPopupHeight - bottomOffset)
                    .coerceIn(paneMinY, paneMaxY)
                    .coerceIn(0, globalMaxY)
            } else {
                (effTop + topOffset)
                    .coerceIn(paneMinY, paneMaxY)
                    .coerceIn(0, globalMaxY)
            }
            // Se houver outro pop-up sobreposto na mesma janela, desloca sem sair dela.
            val stackStepPx = estPopupHeight
            val horizontalOverlap = activeOverlays.entries.any { (otherPkg, otherEntry) ->
                otherPkg != packageName &&
                    otherEntry.screenRect.width() > 0 &&
                    kotlin.math.abs(otherEntry.screenRect.left - targetX) < (popupWidth * 0.7f).toInt() &&
                    kotlin.math.abs(otherEntry.screenRect.top - estTopY) < (140 * density).toInt()
            }
            if (horizontalOverlap) {
                estTopY = if (placeAtBottom) {
                    (estTopY - stackStepPx)
                        .coerceIn(paneMinY, paneMaxY)
                        .coerceIn(0, globalMaxY)
                } else {
                    (estTopY + stackStepPx)
                        .coerceIn(paneMinY, paneMaxY)
                        .coerceIn(0, globalMaxY)
                }
            }
            val targetY = estTopY

            fun buildParams(winType: Int, flags: Int): WindowManager.LayoutParams = WindowManager.LayoutParams(
                popupWidth,
                WindowManager.LayoutParams.WRAP_CONTENT,
                winType,
                flags,
                PixelFormat.TRANSLUCENT
            ).apply {
                gravity = Gravity.TOP or Gravity.LEFT
                x = targetX
                y = targetY
                windowAnimations = 0
                if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.P) {
                    layoutInDisplayCutoutMode = WindowManager.LayoutParams.LAYOUT_IN_DISPLAY_CUTOUT_MODE_SHORT_EDGES
                }
            }

            // Fecha o pop-up ao tocar no próprio cartão OU em qualquer lugar da tela pela 1ª vez
            val shownAtMono = SystemClock.elapsedRealtime()
            view.setOnClickListener {
                TabletSplitAccessibilityService.notifyInternalOverlayTouch()
                if (dismissPopupImmediate(packageName)) {
                    onUserDismissed?.invoke(packageName)
                }
            }
            view.setOnTouchListener { _, event ->
                val action = event.actionMasked
                if (action == MotionEvent.ACTION_DOWN) {
                    TabletSplitAccessibilityService.notifyInternalOverlayTouch()
                }
                if (action == MotionEvent.ACTION_OUTSIDE || action == MotionEvent.ACTION_DOWN) {
                    if ((SystemClock.elapsedRealtime() - shownAtMono) >= 120L) {
                        if (dismissPopupImmediate(packageName)) {
                            onUserDismissed?.invoke(packageName)
                        }
                    }
                }
                false
            }

            val fullFlags = WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE or
                WindowManager.LayoutParams.FLAG_NOT_TOUCH_MODAL or
                WindowManager.LayoutParams.FLAG_WATCH_OUTSIDE_TOUCH or
                WindowManager.LayoutParams.FLAG_LAYOUT_IN_SCREEN
            val watchFlags = WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE or
                WindowManager.LayoutParams.FLAG_NOT_TOUCH_MODAL or
                WindowManager.LayoutParams.FLAG_WATCH_OUTSIDE_TOUCH
            val simpleFlags = WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE or
                WindowManager.LayoutParams.FLAG_NOT_TOUCH_MODAL

            val attempts = mutableListOf<Triple<WindowManager, Int, Int>>()
            if (isAccessibilityCtx) {
                attempts.add(Triple(defaultWindowManager, WindowManager.LayoutParams.TYPE_ACCESSIBILITY_OVERLAY, fullFlags))
                attempts.add(Triple(defaultWindowManager, WindowManager.LayoutParams.TYPE_ACCESSIBILITY_OVERLAY, watchFlags))
                attempts.add(Triple(defaultWindowManager, WindowManager.LayoutParams.TYPE_ACCESSIBILITY_OVERLAY, simpleFlags))
                createWindowManagerForDisplay(WindowManager.LayoutParams.TYPE_ACCESSIBILITY_OVERLAY)?.let { dispWm ->
                    attempts.add(Triple(dispWm, WindowManager.LayoutParams.TYPE_ACCESSIBILITY_OVERLAY, watchFlags))
                }
            }
            if (canDrawAppOverlay) {
                attempts.add(Triple(defaultWindowManager, WindowManager.LayoutParams.TYPE_APPLICATION_OVERLAY, fullFlags))
                attempts.add(Triple(defaultWindowManager, WindowManager.LayoutParams.TYPE_APPLICATION_OVERLAY, watchFlags))
                createWindowManagerForDisplay(WindowManager.LayoutParams.TYPE_APPLICATION_OVERLAY)?.let { dispWm ->
                    attempts.add(Triple(dispWm, WindowManager.LayoutParams.TYPE_APPLICATION_OVERLAY, watchFlags))
                }
            }

            var addedWm: WindowManager? = null
            var addedWinType: Int = -1
            var addedParams: WindowManager.LayoutParams? = null
            var lastErr: Throwable? = null
            for ((wm, winType, flags) in attempts) {
                try {
                    val candidateParams = buildParams(winType, flags)
                    wm.addView(view, candidateParams)
                    addedWm = wm
                    addedWinType = winType
                    addedParams = candidateParams
                    break
                } catch (e: Throwable) {
                    lastErr = e
                    try {
                        wm.removeViewImmediate(view)
                    } catch (_: Throwable) {
                    }
                }
            }

            if (addedWm != null && addedParams != null) {
                val typeLabel = when (addedWinType) {
                    WindowManager.LayoutParams.TYPE_ACCESSIBILITY_OVERLAY -> "ACCESSIBILITY_OVERLAY"
                    WindowManager.LayoutParams.TYPE_APPLICATION_OVERLAY -> "APPLICATION_OVERLAY"
                    else -> "type=$addedWinType"
                }
                val pulse = try {
                    startHourPulseAnimator(perHourBox, tvPerHour)
                } catch (_: Throwable) {
                    null
                }
                val padPx = (14 * density).toInt()
                val estRect = Rect(
                    (targetX - padPx).coerceAtLeast(0),
                    (estTopY - padPx).coerceAtLeast(0),
                    (targetX + popupWidth + padPx).coerceAtMost(screenW),
                    (estTopY + estPopupHeight + padPx).coerceAtMost(screenH)
                )
                val entry = OverlayEntry(view, addedWm, pulse, estRect)
                view.addOnLayoutChangeListener { v, _, _, _, _, _, _, _, _ ->
                    if (v.width > 0 && v.height > 0) {
                        if (placeAtBottom && v.isAttachedToWindow) {
                            val maxBottomAllowed = (effBottom - v.height - vDividerPad).coerceAtLeast(paneMinY)
                            var desiredY = (effBottom - v.height - bottomOffset)
                                .coerceIn(paneMinY, maxBottomAllowed)
                                .coerceIn(0, (screenH - v.height).coerceAtLeast(0))
                            if (horizontalOverlap) {
                                desiredY = (desiredY - v.height)
                                    .coerceIn(paneMinY, maxBottomAllowed)
                                    .coerceIn(0, (screenH - v.height).coerceAtLeast(0))
                            }
                            if (kotlin.math.abs(addedParams.y - desiredY) > 2) {
                                addedParams.y = desiredY
                                try {
                                    addedWm.updateViewLayout(v, addedParams)
                                } catch (_: Throwable) {
                                }
                            }
                        }
                        val loc = IntArray(2)
                        v.getLocationOnScreen(loc)
                        val measuredRect = Rect(
                            (loc[0] - padPx).coerceAtLeast(0),
                            (loc[1] - padPx).coerceAtLeast(0),
                            (loc[0] + v.width + padPx).coerceAtMost(screenW),
                            (loc[1] + v.height + padPx).coerceAtMost(screenH)
                        )
                        if (measuredRect != entry.screenRect) {
                            entry.screenRect = measuredRect
                            refreshOverlaySnapshots()
                        }
                    }
                }
                activeOverlays[packageName] = entry
                refreshOverlaySnapshots()
                ClickCertoDiagLog.log("POPUP", "Pop-up exibido ($packageName, pos=${settings.popupPosition.name}, wantBottom=${offer.preferBottomPopup}, posY=${if (placeAtBottom) "BOTTOM" else "TOP"}, $typeLabel, ${popupWidth}px em x=$targetX, y=$targetY, win=${effLeft},${effTop}-${effLeft + safeWidth},${effBottom}, scr=${screenW}x${screenH})")
            } else {
                val detail = lastErr?.let { "${it.javaClass.simpleName}: ${it.message?.take(60).orEmpty()}" } ?: "Sem janela disponível"
                ClickCertoDiagLog.log("POPUP", "Falha ao adicionar pop-up ($packageName): $detail")
                onError?.invoke("Falha pop-up: $detail")
            }
        }

        if (Looper.myLooper() == Looper.getMainLooper()) {
            renderNow.run()
        } else {
            mainHandler.postAtFrontOfQueue(renderNow)
        }
    }

    private fun dismissPopupImmediate(packageName: String): Boolean {
        val entry = activeOverlays.remove(packageName) ?: return false
        refreshOverlaySnapshots()
        try {
            entry.pulseAnimator?.cancel()
        } catch (_: Throwable) {
        }
        try {
            entry.view.visibility = View.GONE
        } catch (_: Throwable) {
        }
        try {
            entry.wm.removeViewImmediate(entry.view)
        } catch (_: Throwable) {
            try {
                entry.wm.removeView(entry.view)
            } catch (_: Throwable) {
            }
        }
        return true
    }

    fun dismissPopup(packageName: String) {
        if (Looper.myLooper() == Looper.getMainLooper()) {
            dismissPopupImmediate(packageName)
        } else {
            mainHandler.post {
                dismissPopupImmediate(packageName)
            }
        }
    }

    fun updateRiskWarning(packageName: String, warningText: String) {
        val task = Runnable {
            val entry = activeOverlays[packageName] ?: return@Runnable
            val banner = entry.view.findViewById<TextView>(R.id.tvOverlayRiskBanner) ?: return@Runnable
            if (warningText.isBlank()) {
                banner.visibility = View.GONE
            } else {
                banner.text = warningText
                banner.visibility = View.VISIBLE
            }
            entry.view.requestLayout()
        }
        if (Looper.myLooper() == Looper.getMainLooper()) {
            task.run()
        } else {
            mainHandler.post(task)
        }
    }

    fun updateGoingHomeBadge(packageName: String, distanceToHomeKm: Double?) {
        val task = Runnable {
            val entry = activeOverlays[packageName] ?: return@Runnable
            val layoutFlags = entry.view.findViewById<LinearLayout>(R.id.layoutOverlayFlags)
            val chip = entry.view.findViewById<TextView>(R.id.tvFlagGoingHome) ?: return@Runnable
            val density = context.resources.displayMetrics.density.coerceAtLeast(1f)
            val isNight = entry.view.alpha < 0.95f
            chip.text = if (distanceToHomeKm != null && distanceToHomeKm > 0.0) {
                String.format(Locale.US, "CASA · %.1f km", distanceToHomeKm)
            } else {
                "RUMO A CASA"
            }
            chip.background = GradientDrawable().apply {
                shape = GradientDrawable.RECTANGLE
                cornerRadius = 5f * density
                setColor(Color.parseColor(if (isNight) "#0F766E" else "#0D9488"))
            }
            chip.visibility = View.VISIBLE
            layoutFlags?.visibility = View.VISIBLE
            entry.view.requestLayout()
        }
        if (Looper.myLooper() == Looper.getMainLooper()) {
            task.run()
        } else {
            mainHandler.post(task)
        }
    }

    fun dismissAll() {
        val task = Runnable {
            activeOverlays.keys.toList().forEach { pkg ->
                dismissPopupImmediate(pkg)
            }
        }
        if (Looper.myLooper() == Looper.getMainLooper()) {
            task.run()
        } else {
            mainHandler.post(task)
        }
    }
}
