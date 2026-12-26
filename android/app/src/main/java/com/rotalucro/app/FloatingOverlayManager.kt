package com.rotalucro.app

import android.accessibilityservice.AccessibilityService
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
import android.view.Display
import android.view.Gravity
import android.view.LayoutInflater
import android.view.MotionEvent
import android.view.View
import android.view.WindowManager
import android.widget.LinearLayout
import android.widget.TextView
import java.util.Locale

class FloatingOverlayManager(private val context: Context) {

    private data class OverlayEntry(
        val view: View,
        val wm: WindowManager
    )

    private val defaultWindowManager = context.getSystemService(Context.WINDOW_SERVICE) as WindowManager
    private val mainHandler = Handler(Looper.getMainLooper())
    private val activeOverlays = mutableMapOf<String, OverlayEntry>()

    @Volatile
    private var activePackageSnapshot: Set<String> = emptySet()

    fun hasActiveOverlays(): Boolean = activePackageSnapshot.isNotEmpty()

    fun getActivePackages(): Set<String> = activePackageSnapshot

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

    private fun makeCardBackground(verdict: RideVerdict, density: Float): GradientDrawable {
        val fillColor = when (verdict) {
            RideVerdict.GREEN -> Color.parseColor("#F2098A3D")
            RideVerdict.YELLOW -> Color.parseColor("#F2A16207")
            RideVerdict.RED -> Color.parseColor("#F2991B1B")
        }
        val strokeColor = when (verdict) {
            RideVerdict.GREEN -> Color.parseColor("#4ADE80")
            RideVerdict.YELLOW -> Color.parseColor("#FACC15")
            RideVerdict.RED -> Color.parseColor("#F87171")
        }
        return GradientDrawable().apply {
            shape = GradientDrawable.RECTANGLE
            cornerRadius = 12f * density
            setColor(fillColor)
            setStroke((3.5f * density).toInt().coerceAtLeast(5), strokeColor)
        }
    }

    private fun makeBarDrawable(colorHex: String, density: Float): GradientDrawable {
        return GradientDrawable().apply {
            shape = GradientDrawable.RECTANGLE
            cornerRadius = 3f * density
            setColor(Color.parseColor(colorHex))
        }
    }

    private fun metricColor(value: Double, greenMin: Double, yellowMin: Double): String {
        return when {
            value >= greenMin -> "#22C55E"
            value >= yellowMin -> "#FACC15"
            else -> "#EF4444"
        }
    }

    private fun ratingColor(ratingRaw: String): String {
        val rating = ratingRaw.replace(",", ".").toDoubleOrNull() ?: return "#94A3B8"
        return when {
            rating >= 4.88 -> "#22C55E"
            rating >= 4.65 -> "#FACC15"
            else -> "#EF4444"
        }
    }

    private fun formatDurationCompact(totalMin: Int): String {
        val hours = totalMin / 60
        val mins = totalMin % 60
        return String.format(Locale("pt", "BR"), "%dh%02dm", hours, mins)
    }

    @SuppressLint("ClickableViewAccessibility", "RtlHardcoded")
    fun showSemaphorePopup(
        packageName: String,
        windowBounds: Rect,
        offer: RideOffer,
        calc: RideCalculation,
        settings: DriverSettings = DriverSettings(),
        onUserDismissed: ((String) -> Unit)? = null,
        onError: ((String) -> Unit)? = null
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
            view.visibility = View.VISIBLE
            view.alpha = 1f

            val density = context.resources.displayMetrics.density.coerceAtLeast(1f)
            val ptBr = Locale("pt", "BR")

            val root = view.findViewById<LinearLayout>(R.id.overlayCardRoot)
            root.visibility = View.VISIBLE
            root.background = makeCardBackground(calc.verdict, density)

            val barPerKm = view.findViewById<View>(R.id.barPerKm)
            val barPerHour = view.findViewById<View>(R.id.barPerHour)
            val barPerMin = view.findViewById<View>(R.id.barPerMin)
            val barRating = view.findViewById<View>(R.id.barRating)

            val tvPerKm = view.findViewById<TextView>(R.id.tvOverlayPerKm)
            val tvPerHour = view.findViewById<TextView>(R.id.tvOverlayPerHour)
            val tvPerMin = view.findViewById<TextView>(R.id.tvOverlayPerMin)
            val tvNet = view.findViewById<TextView>(R.id.tvOverlayNet)
            val tvRating = view.findViewById<TextView>(R.id.tvOverlayRating)
            val tvFare = view.findViewById<TextView>(R.id.tvOverlayFare)
            val tvApp = view.findViewById<TextView>(R.id.tvOverlayApp)
            val tvSummary = view.findViewById<TextView>(R.id.tvOverlaySummary)

            val yellowKm = minOf(settings.minPerKmYellow, settings.minPerKmGreen)
            val yellowHour = minOf(settings.minPerHourYellow, settings.minPerHourGreen)

            barPerKm.background = makeBarDrawable(
                metricColor(calc.grossPerKm, settings.minPerKmGreen, yellowKm),
                density
            )
            barPerHour.background = makeBarDrawable(
                metricColor(calc.grossPerHour, settings.minPerHourGreen, yellowHour),
                density
            )
            barPerMin.background = makeBarDrawable(
                metricColor(calc.grossPerMin, settings.minPerHourGreen / 60.0, yellowHour / 60.0),
                density
            )
            barRating.background = makeBarDrawable(ratingColor(offer.passengerRating), density)

            tvPerKm.text = String.format(ptBr, "%.2f", calc.grossPerKm)
            tvPerHour.text = String.format(ptBr, "%.2f", calc.grossPerHour)
            tvPerMin.text = String.format(ptBr, "%.2f", calc.grossPerMin)
            tvNet.text = String.format(ptBr, "Líq %.2f", calc.netProfitBRL)
            tvNet.setTextColor(
                if (calc.netProfitBRL >= 0) Color.parseColor("#DCFCE7") else Color.parseColor("#FEE2E2")
            )

            val ratingLabel = if (offer.passengerRating == "—" || offer.passengerRating.isBlank()) {
                "— ★"
            } else {
                "${offer.passengerRating.replace(".", ",")} ★"
            }
            tvRating.text = ratingLabel
            tvFare.text = RideCalculator.formatBRL(offer.fareBRL)

            val categoryShort = offer.category.take(12)
            tvApp.text = when {
                categoryShort == "Padrão" -> offer.appName
                categoryShort.startsWith(offer.appName, ignoreCase = true) -> categoryShort
                else -> "${offer.appName} $categoryShort"
            }
            tvSummary.text = "${formatDurationCompact(calc.totalTimeMin)} · ${String.format(ptBr, "%.2f", calc.totalDistanceKm)}km"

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
            val isHorizontalSplit = safeWidth < (screenW * 0.78f)
            val isVerticalSplit = safeHeight < (screenH * 0.78f)
            val isMultiWindowSplit = isHorizontalSplit || isVerticalSplit

            val desiredWidth = when {
                isTabletDevice && !isMultiWindowSplit -> (260 * density).toInt()
                isHorizontalSplit && safeWidth < (screenW * 0.40f) -> (210 * density).toInt()
                else -> (224 * density).toInt()
            }
            val maxPaneWidth = (safeWidth - (16 * density).toInt()).coerceAtLeast((150 * density).toInt())
            val popupWidth = desiredWidth
                .coerceAtMost((safeWidth * 0.86f).toInt())
                .coerceAtMost(maxPaneWidth)
                .coerceAtLeast((150 * density).toInt())
                .coerceAtMost(screenW)
            val sideMargin = (12 * density).toInt()
            val rawTargetX = if (isHorizontalSplit) {
                // Em tela dividida lado a lado (2 ou 3 partes), centraliza o pop-up dentro da janela do app correspondente
                effLeft + ((safeWidth - popupWidth) / 2).coerceAtLeast(0)
            } else {
                when (settings.popupPosition) {
                    PopupPosition.LEFT -> effLeft + sideMargin
                    PopupPosition.CENTER -> effLeft + ((safeWidth - popupWidth) / 2)
                    PopupPosition.RIGHT -> effLeft + (safeWidth - popupWidth - sideMargin).coerceAtLeast(0)
                }
            }
            val maxX = (screenW - popupWidth).coerceAtLeast(0)
            val targetX = rawTargetX.coerceIn(0, maxX)
            val topOffset = if (isVerticalSplit) (18 * density).toInt() else (38 * density).toInt()
            val estPopupHeight = (180 * density).toInt()
            val paneMaxY = (effBottom - estPopupHeight).coerceAtLeast(effTop)
            val globalMaxY = (screenH - estPopupHeight).coerceAtLeast(0)
            val targetY = (effTop + topOffset)
                .coerceIn(effTop, paneMaxY)
                .coerceIn(0, globalMaxY)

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

            // Fecha o pop-up ao tocar no botão '✕', no próprio cartão OU em qualquer lugar da tela pela 1ª vez
            val shownAtMono = SystemClock.elapsedRealtime()
            val closeBtn = view.findViewById<View>(R.id.tvOverlayClose)
            closeBtn?.setOnClickListener {
                if (dismissPopupImmediate(packageName)) {
                    onUserDismissed?.invoke(packageName)
                }
            }
            view.setOnClickListener {
                if (dismissPopupImmediate(packageName)) {
                    onUserDismissed?.invoke(packageName)
                }
            }
            view.setOnTouchListener { _, event ->
                val action = event.actionMasked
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
            var lastErr: Throwable? = null
            for ((wm, winType, flags) in attempts) {
                try {
                    wm.addView(view, buildParams(winType, flags))
                    addedWm = wm
                    addedWinType = winType
                    break
                } catch (e: Throwable) {
                    lastErr = e
                    try {
                        wm.removeViewImmediate(view)
                    } catch (_: Throwable) {
                    }
                }
            }

            if (addedWm != null) {
                val typeLabel = when (addedWinType) {
                    WindowManager.LayoutParams.TYPE_ACCESSIBILITY_OVERLAY -> "ACCESSIBILITY_OVERLAY"
                    WindowManager.LayoutParams.TYPE_APPLICATION_OVERLAY -> "APPLICATION_OVERLAY"
                    else -> "type=$addedWinType"
                }
                activeOverlays[packageName] = OverlayEntry(view, addedWm)
                activePackageSnapshot = activeOverlays.keys.toSet()
                ClickCertoDiagLog.log("POPUP", "Pop-up exibido ($packageName, $typeLabel, ${popupWidth}px em x=$targetX, y=$targetY)")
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
        activePackageSnapshot = activeOverlays.keys.toSet()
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
