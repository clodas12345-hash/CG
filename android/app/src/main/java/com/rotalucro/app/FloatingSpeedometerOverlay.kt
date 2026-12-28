package com.rotalucro.app

import android.accessibilityservice.AccessibilityService
import android.annotation.SuppressLint
import android.content.Context
import android.graphics.Color
import android.graphics.PixelFormat
import android.graphics.Typeface
import android.graphics.drawable.GradientDrawable
import android.os.Build
import android.os.Handler
import android.os.Looper
import android.provider.Settings
import android.util.TypedValue
import android.view.Gravity
import android.view.MotionEvent
import android.view.View
import android.view.WindowManager
import android.widget.LinearLayout
import android.widget.TextView
import kotlin.math.hypot

class FloatingSpeedometerOverlay(private val context: Context) {

    private val wm = context.getSystemService(Context.WINDOW_SERVICE) as WindowManager
    private val mainHandler = Handler(Looper.getMainLooper())
    private val density = context.resources.displayMetrics.density

    private var rootView: LinearLayout? = null
    private var tvSpeed: TextView? = null
    private var tvUnit: TextView? = null

    private var lastSpeedKmh: Int? = null
    private var lastOverLimit: Boolean = false

    private val staleSignalRunnable = Runnable {
        lastSpeedKmh = null
        lastOverLimit = false
        bindSpeed(null, false)
    }

    private fun getScreenSize(): Pair<Int, Int> {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) {
            try {
                val b = wm.maximumWindowMetrics.bounds
                if (b.width() > 0 && b.height() > 0) return b.width() to b.height()
            } catch (_: Throwable) {
            }
        }
        val dm = context.resources.displayMetrics
        return dm.widthPixels.coerceAtLeast(1) to dm.heightPixels.coerceAtLeast(1)
    }

    fun show(initialSpeedKmh: Int? = null, overLimit: Boolean = false) {
        val runTask = Runnable {
            val isAccessibilityCtx = context is AccessibilityService
            if (!isAccessibilityCtx && !Settings.canDrawOverlays(context)) {
                return@Runnable
            }
            if (rootView != null) {
                bindSpeed(initialSpeedKmh ?: lastSpeedKmh, overLimit)
                return@Runnable
            }
            val (screenW, screenH) = getScreenSize()
            val screenDp = screenW / density
            val isWide = screenDp >= 620f
            val isMedium = screenDp >= 440f
            val bubbleDp = when {
                isWide -> 86
                isMedium -> 76
                else -> 68
            }
            val bubblePx = (bubbleDp * density).toInt()

            val bubble = buildBubbleView(bubblePx, isWide, isMedium)
            val settings = RideStorage.loadSettings(context)
            val startX = (settings.speedometerXRatio.coerceIn(0.01f, 0.98f) * screenW - bubblePx / 2f)
                .toInt()
                .coerceIn((4 * density).toInt(), (screenW - bubblePx - (4 * density).toInt()).coerceAtLeast(0))
            val startY = (settings.speedometerYRatio.coerceIn(0.02f, 0.95f) * screenH)
                .toInt()
                .coerceIn((12 * density).toInt(), (screenH - bubblePx - (12 * density).toInt()).coerceAtLeast(0))

            val flags = WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE or
                WindowManager.LayoutParams.FLAG_NOT_TOUCH_MODAL or
                WindowManager.LayoutParams.FLAG_LAYOUT_IN_SCREEN
            val winTypes = buildList {
                if (isAccessibilityCtx) add(WindowManager.LayoutParams.TYPE_ACCESSIBILITY_OVERLAY)
                if (Settings.canDrawOverlays(context)) add(WindowManager.LayoutParams.TYPE_APPLICATION_OVERLAY)
            }

            for (winType in winTypes) {
                val params = WindowManager.LayoutParams(
                    bubblePx,
                    bubblePx,
                    winType,
                    flags,
                    PixelFormat.TRANSLUCENT
                ).apply {
                    gravity = Gravity.TOP or Gravity.START
                    x = startX
                    y = startY
                    windowAnimations = 0
                    if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.P) {
                        layoutInDisplayCutoutMode = WindowManager.LayoutParams.LAYOUT_IN_DISPLAY_CUTOUT_MODE_SHORT_EDGES
                    }
                }
                try {
                    attachDragListener(bubble, params)
                    wm.addView(bubble, params)
                    rootView = bubble
                    bindSpeed(initialSpeedKmh, overLimit)
                    return@Runnable
                } catch (_: Throwable) {
                    try {
                        wm.removeViewImmediate(bubble)
                    } catch (_: Throwable) {
                    }
                }
            }
        }
        if (Looper.myLooper() == Looper.getMainLooper()) {
            runTask.run()
        } else {
            mainHandler.post(runTask)
        }
    }

    fun updateSpeed(speedKmh: Int, overLimit: Boolean = false) {
        val runTask = Runnable {
            val cleanSpeed = if (speedKmh <= 2) 0 else speedKmh.coerceAtMost(299)
            lastSpeedKmh = cleanSpeed
            lastOverLimit = overLimit
            mainHandler.removeCallbacks(staleSignalRunnable)
            mainHandler.postDelayed(staleSignalRunnable, STALE_SIGNAL_TIMEOUT_MS)
            if (rootView == null) {
                show(cleanSpeed, overLimit)
            } else {
                bindSpeed(cleanSpeed, overLimit)
            }
        }
        if (Looper.myLooper() == Looper.getMainLooper()) {
            runTask.run()
        } else {
            mainHandler.post(runTask)
        }
    }

    fun hide() {
        if (Looper.myLooper() == Looper.getMainLooper()) {
            hideImmediate()
        } else {
            mainHandler.post { hideImmediate() }
        }
    }

    private fun hideImmediate() {
        mainHandler.removeCallbacks(staleSignalRunnable)
        val v = rootView ?: return
        rootView = null
        tvSpeed = null
        tvUnit = null
        lastSpeedKmh = null
        lastOverLimit = false
        try {
            wm.removeViewImmediate(v)
        } catch (_: Throwable) {
            try {
                wm.removeView(v)
            } catch (_: Throwable) {
            }
        }
    }

    private fun buildBubbleView(bubblePx: Int, isWide: Boolean, isMedium: Boolean): LinearLayout {
        val container = LinearLayout(context).apply {
            orientation = LinearLayout.VERTICAL
            gravity = Gravity.CENTER
            elevation = 12f * density
            background = GradientDrawable().apply {
                shape = GradientDrawable.OVAL
                setColor(Color.parseColor("#E60F172A"))
                setStroke((2.5f * density).toInt().coerceAtLeast(2), Color.parseColor("#64748B"))
            }
            layoutParams = LinearLayout.LayoutParams(bubblePx, bubblePx)
        }

        val speedView = TextView(context).apply {
            text = "--"
            gravity = Gravity.CENTER
            includeFontPadding = false
            typeface = Typeface.create(Typeface.DEFAULT, Typeface.BOLD)
            setTextColor(Color.WHITE)
            setTextSize(TypedValue.COMPLEX_UNIT_DIP, if (isWide) 31f else if (isMedium) 27f else 24f)
        }
        tvSpeed = speedView
        container.addView(speedView)

        val unitView = TextView(context).apply {
            text = "km/h"
            gravity = Gravity.CENTER
            includeFontPadding = false
            typeface = Typeface.create(Typeface.DEFAULT, Typeface.BOLD)
            setTextColor(Color.parseColor("#94A3B8"))
            setTextSize(TypedValue.COMPLEX_UNIT_DIP, if (isWide) 11.5f else if (isMedium) 10.5f else 9.5f)
        }
        tvUnit = unitView
        container.addView(unitView)

        return container
    }

    private fun bindSpeed(speedKmh: Int?, overLimit: Boolean) {
        val screenDp = getScreenSize().first / density
        val isWide = screenDp >= 620f
        val isMedium = screenDp >= 440f

        tvSpeed?.apply {
            text = speedKmh?.toString() ?: "--"
            val baseDp = if (isWide) 31f else if (isMedium) 27f else 24f
            val finalDp = if (speedKmh != null && speedKmh >= 100) baseDp - 4f else baseDp
            setTextSize(TypedValue.COMPLEX_UNIT_DIP, finalDp)
            setTextColor(
                Color.parseColor(
                    when {
                        overLimit -> "#FECACA"
                        speedKmh == null || speedKmh == 0 -> "#CBD5E1"
                        else -> "#FFFFFF"
                    }
                )
            )
        }
        tvUnit?.setTextColor(
            Color.parseColor(if (overLimit) "#FCA5A5" else "#94A3B8")
        )
        (rootView?.background as? GradientDrawable)?.apply {
            val strokeColor = when {
                overLimit -> "#EF4444"
                speedKmh != null && speedKmh > 0 -> "#38BDF8"
                else -> "#64748B"
            }
            val bgColor = if (overLimit) "#EE7F1D1D" else "#E60F172A"
            setColor(Color.parseColor(bgColor))
            setStroke((2.5f * density).toInt().coerceAtLeast(2), Color.parseColor(strokeColor))
        }
    }

    @SuppressLint("ClickableViewAccessibility")
    private fun attachDragListener(view: View, params: WindowManager.LayoutParams) {
        var startX = 0
        var startY = 0
        var touchX = 0f
        var touchY = 0f
        var dragged = false

        view.setOnTouchListener { v, event ->
            val (screenW, screenH) = getScreenSize()
            when (event.actionMasked) {
                MotionEvent.ACTION_DOWN -> {
                    TabletSplitAccessibilityService.notifyInternalOverlayTouch()
                    startX = params.x
                    startY = params.y
                    touchX = event.rawX
                    touchY = event.rawY
                    dragged = false
                    true
                }
                MotionEvent.ACTION_MOVE -> {
                    val dx = event.rawX - touchX
                    val dy = event.rawY - touchY
                    if (hypot(dx, dy) > 6f * density) {
                        dragged = true
                        val maxX = (screenW - v.width.coerceAtLeast(60)).coerceAtLeast(0)
                        val maxY = (screenH - v.height.coerceAtLeast(60)).coerceAtLeast(0)
                        params.x = (startX + dx.toInt()).coerceIn(0, maxX)
                        params.y = (startY + dy.toInt()).coerceIn(0, maxY)
                        try {
                            wm.updateViewLayout(v, params)
                        } catch (_: Throwable) {
                        }
                    }
                    true
                }
                MotionEvent.ACTION_UP, MotionEvent.ACTION_CANCEL -> {
                    if (dragged) {
                        val centerXRatio = ((params.x + (v.width / 2f)) / screenW.toFloat()).coerceIn(0.01f, 0.98f)
                        val topYRatio = (params.y / screenH.toFloat()).coerceIn(0.02f, 0.95f)
                        val cur = RideStorage.loadSettings(context)
                        RideStorage.saveSettings(
                            context,
                            cur.copy(speedometerXRatio = centerXRatio, speedometerYRatio = topYRatio)
                        )
                    }
                    true
                }
                else -> false
            }
        }
    }

    companion object {
        private const val STALE_SIGNAL_TIMEOUT_MS = 10_000L
    }
}
