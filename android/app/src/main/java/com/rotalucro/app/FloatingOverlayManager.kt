package com.rotalucro.app

import android.annotation.SuppressLint
import android.content.Context
import android.graphics.Color
import android.graphics.PixelFormat
import android.graphics.Rect
import android.graphics.drawable.GradientDrawable
import android.os.Handler
import android.os.Looper
import android.provider.Settings
import android.view.Gravity
import android.view.LayoutInflater
import android.view.MotionEvent
import android.view.View
import android.view.WindowManager
import android.widget.LinearLayout
import android.widget.TextView
import java.util.Locale
import kotlin.math.abs

class FloatingOverlayManager(private val context: Context) {

    private val windowManager = context.getSystemService(Context.WINDOW_SERVICE) as WindowManager
    private val mainHandler = Handler(Looper.getMainLooper())
    private val activeOverlays = mutableMapOf<String, View>()
    @Volatile
    private var activePackageSnapshot: Set<String> = emptySet()

    fun hasActiveOverlays(): Boolean = activePackageSnapshot.isNotEmpty()

    fun getActivePackages(): Set<String> = activePackageSnapshot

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

    @SuppressLint("ClickableViewAccessibility")
    fun showSemaphorePopup(
        packageName: String,
        windowBounds: Rect,
        offer: RideOffer,
        calc: RideCalculation,
        settings: DriverSettings = DriverSettings(),
        onUserDismissed: ((String) -> Unit)? = null,
        onError: ((String) -> Unit)? = null
    ) {
        if (!Settings.canDrawOverlays(context)) {
            onError?.invoke("Sem permissão de Sobrepor Tela")
            return
        }

        val renderNow = Runnable {
            dismissPopupImmediate(packageName)

            val view = LayoutInflater.from(context).inflate(R.layout.overlay_semaphore_card, null)
            val density = context.resources.displayMetrics.density
            val ptBr = Locale("pt", "BR")

            val root = view.findViewById<LinearLayout>(R.id.overlayCardRoot)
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
            tvApp.text = if (categoryShort == "Padrão") offer.appName else "${offer.appName} $categoryShort"
            tvSummary.text = "${formatDurationCompact(calc.totalTimeMin)} · ${String.format(ptBr, "%.2f", calc.totalDistanceKm)}km"

            val dm = context.resources.displayMetrics
            val safeWidth = if (windowBounds.width() > 0) windowBounds.width() else dm.widthPixels
            val desiredWidth = (224 * density).toInt()
            val maxPaneWidth = (safeWidth - (16 * density).toInt()).coerceAtLeast((150 * density).toInt())
            val popupWidth = desiredWidth.coerceAtMost((safeWidth * 0.82f).toInt()).coerceAtMost(maxPaneWidth).coerceAtLeast((150 * density).toInt())
            val sideMargin = (12 * density).toInt()
            val rawTargetX = when (settings.popupPosition) {
                PopupPosition.LEFT -> windowBounds.left + sideMargin
                PopupPosition.CENTER -> windowBounds.left + ((safeWidth - popupWidth) / 2)
                PopupPosition.RIGHT -> windowBounds.left + (safeWidth - popupWidth - sideMargin).coerceAtLeast(0)
            }
            val maxX = (dm.widthPixels - popupWidth).coerceAtLeast(0)
            val targetX = rawTargetX.coerceIn(0, maxX)
            val maxY = (dm.heightPixels - (180 * density).toInt()).coerceAtLeast(0)
            val targetY = (windowBounds.top + (38 * density).toInt()).coerceIn(0, maxY)

            val params = WindowManager.LayoutParams(
                popupWidth,
                WindowManager.LayoutParams.WRAP_CONTENT,
                WindowManager.LayoutParams.TYPE_APPLICATION_OVERLAY,
                WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE or
                    WindowManager.LayoutParams.FLAG_LAYOUT_IN_SCREEN,
                PixelFormat.TRANSLUCENT
            ).apply {
                gravity = Gravity.TOP or Gravity.START
                x = targetX
                y = targetY
                windowAnimations = 0
            }

            // O pop-up fecha ao tocar no botão '✕' ou ao clicar diretamente no cartão
            val closeBtn = view.findViewById<View>(R.id.tvOverlayClose)
            closeBtn?.setOnClickListener {
                dismissPopupImmediate(packageName)
                onUserDismissed?.invoke(packageName)
            }
            view.setOnClickListener {
                dismissPopupImmediate(packageName)
                onUserDismissed?.invoke(packageName)
            }

            try {
                windowManager.addView(view, params)
                activeOverlays[packageName] = view
                activePackageSnapshot = activeOverlays.keys.toSet()
            } catch (e: Exception) {
                onError?.invoke("Falha ao abrir pop-up: ${e.javaClass.simpleName}")
            }
        }

        if (Looper.myLooper() == Looper.getMainLooper()) {
            renderNow.run()
        } else {
            mainHandler.postAtFrontOfQueue(renderNow)
        }
    }

    private fun dismissPopupImmediate(packageName: String) {
        val view = activeOverlays.remove(packageName) ?: return
        activePackageSnapshot = activeOverlays.keys.toSet()
        try {
            windowManager.removeView(view)
        } catch (_: Exception) {
        }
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
