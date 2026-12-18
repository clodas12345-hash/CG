package com.rotalucro.app

import android.annotation.SuppressLint
import android.content.Context
import android.graphics.Color
import android.graphics.PixelFormat
import android.graphics.Rect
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

class FloatingOverlayManager(private val context: Context) {

    private val windowManager = context.getSystemService(Context.WINDOW_SERVICE) as WindowManager
    private val mainHandler = Handler(Looper.getMainLooper())
    private val activeOverlays = mutableMapOf<String, View>()

    @SuppressLint("ClickableViewAccessibility")
    fun showSemaphorePopup(
        packageName: String,
        windowBounds: Rect,
        offer: RideOffer,
        calc: RideCalculation
    ) {
        if (!Settings.canDrawOverlays(context)) return

        mainHandler.post {
            dismissPopup(packageName)

            val view = LayoutInflater.from(context).inflate(R.layout.overlay_semaphore_card, null)
            val headerLayout = view.findViewById<LinearLayout>(R.id.overlayHeader)
            val tvVerdict = view.findViewById<TextView>(R.id.tvOverlayVerdict)
            val tvApp = view.findViewById<TextView>(R.id.tvOverlayApp)
            val tvPerKm = view.findViewById<TextView>(R.id.tvOverlayPerKm)
            val tvPerHour = view.findViewById<TextView>(R.id.tvOverlayPerHour)
            val tvNet = view.findViewById<TextView>(R.id.tvOverlayNet)
            val tvFare = view.findViewById<TextView>(R.id.tvOverlayFare)

            tvVerdict.text = calc.verdictLabel
            tvApp.text = "${offer.appName} · ${offer.category} · ★ ${offer.passengerRating}"
            tvPerKm.text = "${RideCalculator.formatBRL(calc.grossPerKm)}/km"
            tvPerHour.text = "${RideCalculator.formatBRL(calc.grossPerHour)}/h"
            tvNet.text = "Líq: ${RideCalculator.formatBRL(calc.netProfitBRL)} · ${calc.totalDistanceKm.let { String.format("%.1f km", it) }} · ${calc.totalTimeMin}m"
            tvFare.text = RideCalculator.formatBRL(offer.fareBRL)

            val headerColor = when (calc.verdict) {
                RideVerdict.GREEN -> Color.parseColor("#16A34A")
                RideVerdict.YELLOW -> Color.parseColor("#D97706")
                RideVerdict.RED -> Color.parseColor("#DC2626")
            }
            headerLayout.setBackgroundColor(headerColor)

            // Um único toque em qualquer parte do pop-up fecha imediatamente,
            // liberando o clique direto no botão Aceitar/Recusar da corrida
            view.setOnTouchListener { _, event ->
                if (event.action == MotionEvent.ACTION_DOWN || event.action == MotionEvent.ACTION_UP) {
                    dismissPopup(packageName)
                }
                true
            }

            val popupWidth = (windowBounds.width() * 0.88f).toInt().coerceIn(420, 920)
            val params = WindowManager.LayoutParams(
                popupWidth,
                WindowManager.LayoutParams.WRAP_CONTENT,
                WindowManager.LayoutParams.TYPE_APPLICATION_OVERLAY,
                WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE or WindowManager.LayoutParams.FLAG_LAYOUT_IN_SCREEN,
                PixelFormat.TRANSLUCENT
            ).apply {
                gravity = Gravity.TOP or Gravity.START
                x = windowBounds.left + ((windowBounds.width() - popupWidth) / 2)
                y = windowBounds.top + 48
            }

            try {
                windowManager.addView(view, params)
                activeOverlays[packageName] = view
            } catch (_: Exception) {
                // Ignora caso permissão seja revogada em tempo de execução
            }
        }
    }

    fun dismissPopup(packageName: String) {
        mainHandler.post {
            val view = activeOverlays.remove(packageName) ?: return@post
            try {
                windowManager.removeView(view)
            } catch (_: Exception) {
            }
        }
    }

    fun dismissAll() {
        mainHandler.post {
            activeOverlays.keys.toList().forEach { pkg ->
                activeOverlays.remove(pkg)?.let { view ->
                    try {
                        windowManager.removeView(view)
                    } catch (_: Exception) {
                    }
                }
            }
        }
    }
}
