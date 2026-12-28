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
import java.util.Locale
import kotlin.math.hypot

class FloatingRadarOverlay(private val context: Context) {

    private val wm = context.getSystemService(Context.WINDOW_SERVICE) as WindowManager
    private val mainHandler = Handler(Looper.getMainLooper())
    private val density = context.resources.displayMetrics.density

    private var rootView: LinearLayout? = null
    private var rootParams: WindowManager.LayoutParams? = null
    private var tvLimitSign: TextView? = null
    private var tvDistance: TextView? = null
    private var tvCurrentSpeed: TextView? = null
    private var currentRadarId: String = ""
    private var isShowingReminder: Boolean = false

    private val autoHideRunnable = Runnable { hideImmediate() }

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

    @SuppressLint("ClickableViewAccessibility")
    fun showOrUpdate(
        radarId: String,
        distanceMeters: Int,
        maxSpeedKmh: Int,
        currentSpeedKmh: Int,
        onIgnoreRadar: ((String) -> Unit)? = null
    ) {
        val runTask = Runnable {
            val isAccessibilityCtx = context is AccessibilityService
            if (!isAccessibilityCtx && !Settings.canDrawOverlays(context)) {
                return@Runnable
            }
            mainHandler.removeCallbacks(autoHideRunnable)
            currentRadarId = radarId

            if (rootView != null && isShowingReminder) {
                hideImmediate()
            }

            val existing = rootView
            if (existing != null) {
                bindValues(distanceMeters, maxSpeedKmh, currentSpeedKmh)
                mainHandler.postDelayed(autoHideRunnable, 7_000L)
                return@Runnable
            }
            isShowingReminder = false

            val container = buildBadgeView {
                val idToIgnore = currentRadarId
                hideImmediate()
                if (idToIgnore.isNotBlank() && idToIgnore != "sample") {
                    onIgnoreRadar?.invoke(idToIgnore)
                }
            }
            bindValues(distanceMeters, maxSpeedKmh, currentSpeedKmh)

            val settings = RideStorage.loadSettings(context)
            val (screenW, screenH) = getScreenSize()
            val estW = (210 * density).toInt()
            val estH = (56 * density).toInt()
            val startX = (settings.radarBadgeXRatio.coerceIn(0.02f, 0.95f) * screenW - estW / 2f)
                .toInt()
                .coerceIn((8 * density).toInt(), (screenW - estW - (8 * density).toInt()).coerceAtLeast(0))
            val startY = (settings.radarBadgeYRatio.coerceIn(0.02f, 0.90f) * screenH)
                .toInt()
                .coerceIn((16 * density).toInt(), (screenH - estH - (16 * density).toInt()).coerceAtLeast(0))

            val flags = WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE or
                WindowManager.LayoutParams.FLAG_NOT_TOUCH_MODAL or
                WindowManager.LayoutParams.FLAG_LAYOUT_IN_SCREEN
            val winTypes = buildList {
                if (isAccessibilityCtx) add(WindowManager.LayoutParams.TYPE_ACCESSIBILITY_OVERLAY)
                if (Settings.canDrawOverlays(context)) add(WindowManager.LayoutParams.TYPE_APPLICATION_OVERLAY)
            }

            for (winType in winTypes) {
                val params = WindowManager.LayoutParams(
                    WindowManager.LayoutParams.WRAP_CONTENT,
                    WindowManager.LayoutParams.WRAP_CONTENT,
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
                    attachDragListener(container, params)
                    wm.addView(container, params)
                    rootView = container
                    rootParams = params
                    mainHandler.postDelayed(autoHideRunnable, 7_000L)
                    return@Runnable
                } catch (_: Throwable) {
                    try {
                        wm.removeViewImmediate(container)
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

    fun showUpdateReminder(
        subtitle: String,
        onUpdateNow: () -> Unit,
        onDismiss: () -> Unit
    ) {
        val runTask = Runnable {
            val isAccessibilityCtx = context is AccessibilityService
            if (!isAccessibilityCtx && !Settings.canDrawOverlays(context)) {
                return@Runnable
            }
            // Nunca sobrepõe um alerta real de radar ativo
            if (rootView != null && !isShowingReminder) {
                return@Runnable
            }
            if (rootView != null) {
                hideImmediate()
            }
            mainHandler.removeCallbacks(autoHideRunnable)
            isShowingReminder = true

            val container = LinearLayout(context).apply {
                orientation = LinearLayout.HORIZONTAL
                gravity = Gravity.CENTER_VERTICAL
                setPadding((10 * density).toInt(), (8 * density).toInt(), (8 * density).toInt(), (8 * density).toInt())
                elevation = 14f * density
                background = GradientDrawable().apply {
                    shape = GradientDrawable.RECTANGLE
                    cornerRadius = 16f * density
                    setColor(Color.parseColor("#F50F172A"))
                    setStroke((1.5f * density).toInt().coerceAtLeast(1), Color.parseColor("#38BDF8"))
                }
            }

            val textCol = LinearLayout(context).apply {
                orientation = LinearLayout.VERTICAL
                setPadding(0, 0, (8 * density).toInt(), 0)
            }
            textCol.addView(
                TextView(context).apply {
                    text = "Atualizar base de radares"
                    typeface = Typeface.create(Typeface.DEFAULT, Typeface.BOLD)
                    setTextSize(TypedValue.COMPLEX_UNIT_DIP, 12.5f)
                    setTextColor(Color.parseColor("#38BDF8"))
                }
            )
            textCol.addView(
                TextView(context).apply {
                    text = subtitle
                    maxLines = 2
                    setTextSize(TypedValue.COMPLEX_UNIT_DIP, 10.5f)
                    setTextColor(Color.parseColor("#E2E8F0"))
                    maxWidth = (185 * density).toInt()
                }
            )
            container.addView(textCol)

            val btnUpdate = TextView(context).apply {
                text = "Atualizar"
                gravity = Gravity.CENTER
                typeface = Typeface.create(Typeface.DEFAULT, Typeface.BOLD)
                setTextSize(TypedValue.COMPLEX_UNIT_DIP, 11.5f)
                setTextColor(Color.parseColor("#FFFFFF"))
                setPadding((10 * density).toInt(), (6 * density).toInt(), (10 * density).toInt(), (6 * density).toInt())
                background = GradientDrawable().apply {
                    shape = GradientDrawable.RECTANGLE
                    cornerRadius = 10f * density
                    setColor(Color.parseColor("#0284C7"))
                }
                setOnClickListener {
                    TabletSplitAccessibilityService.notifyInternalOverlayTouch()
                    hideImmediate()
                    onUpdateNow()
                }
            }
            container.addView(btnUpdate)

            val closeBtn = TextView(context).apply {
                text = "✕"
                gravity = Gravity.CENTER
                setTextColor(Color.parseColor("#94A3B8"))
                setTextSize(TypedValue.COMPLEX_UNIT_DIP, 13f)
                typeface = Typeface.create(Typeface.DEFAULT, Typeface.BOLD)
                val sz = (28 * density).toInt()
                layoutParams = LinearLayout.LayoutParams(sz, sz).apply {
                    marginStart = (4 * density).toInt()
                }
                setOnClickListener {
                    TabletSplitAccessibilityService.notifyInternalOverlayTouch()
                    hideImmediate()
                    onDismiss()
                }
            }
            container.addView(closeBtn)

            val settings = RideStorage.loadSettings(context)
            val (screenW, screenH) = getScreenSize()
            val estW = (300 * density).toInt()
            val estH = (64 * density).toInt()
            val startX = (settings.radarBadgeXRatio.coerceIn(0.02f, 0.95f) * screenW - estW / 2f)
                .toInt()
                .coerceIn((8 * density).toInt(), (screenW - estW - (8 * density).toInt()).coerceAtLeast(0))
            val startY = (settings.radarBadgeYRatio.coerceIn(0.02f, 0.90f) * screenH)
                .toInt()
                .coerceIn((16 * density).toInt(), (screenH - estH - (16 * density).toInt()).coerceAtLeast(0))

            val flags = WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE or
                WindowManager.LayoutParams.FLAG_NOT_TOUCH_MODAL or
                WindowManager.LayoutParams.FLAG_LAYOUT_IN_SCREEN
            val winTypes = buildList {
                if (isAccessibilityCtx) add(WindowManager.LayoutParams.TYPE_ACCESSIBILITY_OVERLAY)
                if (Settings.canDrawOverlays(context)) add(WindowManager.LayoutParams.TYPE_APPLICATION_OVERLAY)
            }

            for (winType in winTypes) {
                val params = WindowManager.LayoutParams(
                    WindowManager.LayoutParams.WRAP_CONTENT,
                    WindowManager.LayoutParams.WRAP_CONTENT,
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
                    attachDragListener(container, params)
                    wm.addView(container, params)
                    rootView = container
                    rootParams = params
                    mainHandler.postDelayed(autoHideRunnable, 16_000L)
                    return@Runnable
                } catch (_: Throwable) {
                    try {
                        wm.removeViewImmediate(container)
                    } catch (_: Throwable) {
                    }
                }
            }
            isShowingReminder = false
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

    fun hideRadarAlertOnly() {
        val runTask = Runnable {
            if (!isShowingReminder && rootView != null) {
                hideImmediate()
            }
        }
        if (Looper.myLooper() == Looper.getMainLooper()) {
            runTask.run()
        } else {
            mainHandler.post(runTask)
        }
    }

    private fun hideImmediate() {
        mainHandler.removeCallbacks(autoHideRunnable)
        val v = rootView ?: run {
            isShowingReminder = false
            return
        }
        rootView = null
        rootParams = null
        tvLimitSign = null
        tvDistance = null
        tvCurrentSpeed = null
        currentRadarId = ""
        isShowingReminder = false
        try {
            wm.removeViewImmediate(v)
        } catch (_: Throwable) {
            try {
                wm.removeView(v)
            } catch (_: Throwable) {
            }
        }
    }

    private fun bindValues(distanceMeters: Int, maxSpeedKmh: Int, currentSpeedKmh: Int) {
        val isOverLimit = maxSpeedKmh > 0 && currentSpeedKmh > maxSpeedKmh
        tvLimitSign?.apply {
            text = if (maxSpeedKmh > 0) maxSpeedKmh.toString() else "RAD"
            setTextSize(TypedValue.COMPLEX_UNIT_DIP, if (maxSpeedKmh >= 100) 15f else 17f)
        }
        tvDistance?.apply {
            text = if (distanceMeters < 1000) {
                "Radar · ${distanceMeters} m"
            } else {
                String.format(Locale("pt", "BR"), "Radar · %.1f km", distanceMeters / 1000f)
            }
            setTextColor(Color.parseColor(if (isOverLimit) "#FCA5A5" else "#FBBF24"))
        }
        tvCurrentSpeed?.apply {
            text = if (currentSpeedKmh > 0) "Você: $currentSpeedKmh km/h" else "Radar fixo à frente"
            setTextColor(Color.parseColor(if (isOverLimit) "#F87171" else "#E2E8F0"))
        }
        (rootView?.background as? GradientDrawable)?.setStroke(
            (1.5f * density).toInt().coerceAtLeast(1),
            Color.parseColor(if (isOverLimit) "#EF4444" else "#F59E0B")
        )
    }

    private fun buildBadgeView(onClose: () -> Unit): LinearLayout {
        val container = LinearLayout(context).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            setPadding((8 * density).toInt(), (6 * density).toInt(), (8 * density).toInt(), (6 * density).toInt())
            elevation = 14f * density
            background = GradientDrawable().apply {
                shape = GradientDrawable.RECTANGLE
                cornerRadius = 28f * density
                setColor(Color.parseColor("#F50F172A"))
                setStroke((1.5f * density).toInt().coerceAtLeast(1), Color.parseColor("#F59E0B"))
            }
        }

        val signSize = (42 * density).toInt()
        val signView = TextView(context).apply {
            gravity = Gravity.CENTER
            typeface = Typeface.create(Typeface.DEFAULT, Typeface.BOLD)
            setTextColor(Color.parseColor("#111827"))
            setTextSize(TypedValue.COMPLEX_UNIT_DIP, 17f)
            background = GradientDrawable().apply {
                shape = GradientDrawable.OVAL
                setColor(Color.WHITE)
                setStroke((4f * density).toInt().coerceAtLeast(2), Color.parseColor("#DC2626"))
            }
        }
        tvLimitSign = signView
        container.addView(signView, LinearLayout.LayoutParams(signSize, signSize))

        val textCol = LinearLayout(context).apply {
            orientation = LinearLayout.VERTICAL
            setPadding((10 * density).toInt(), 0, (6 * density).toInt(), 0)
        }
        val distView = TextView(context).apply {
            typeface = Typeface.create(Typeface.DEFAULT, Typeface.BOLD)
            setTextSize(TypedValue.COMPLEX_UNIT_DIP, 13f)
            setTextColor(Color.parseColor("#FBBF24"))
        }
        tvDistance = distView
        textCol.addView(distView)

        val speedView = TextView(context).apply {
            setTextSize(TypedValue.COMPLEX_UNIT_DIP, 11f)
            setTextColor(Color.parseColor("#E2E8F0"))
        }
        tvCurrentSpeed = speedView
        textCol.addView(speedView)

        container.addView(
            textCol,
            LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.WRAP_CONTENT,
                LinearLayout.LayoutParams.WRAP_CONTENT
            )
        )

        val closeBtn = TextView(context).apply {
            text = "✕"
            gravity = Gravity.CENTER
            setTextColor(Color.parseColor("#94A3B8"))
            setTextSize(TypedValue.COMPLEX_UNIT_DIP, 13f)
            typeface = Typeface.create(Typeface.DEFAULT, Typeface.BOLD)
            val sz = (28 * density).toInt()
            layoutParams = LinearLayout.LayoutParams(sz, sz)
            setOnClickListener {
                TabletSplitAccessibilityService.notifyInternalOverlayTouch()
                onClose()
            }
        }
        container.addView(closeBtn)

        return container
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
                    if (hypot(dx, dy) > 8f * density) {
                        dragged = true
                        val maxX = (screenW - v.width.coerceAtLeast(100)).coerceAtLeast(0)
                        val maxY = (screenH - v.height.coerceAtLeast(48)).coerceAtLeast(0)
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
                        val centerXRatio = ((params.x + (v.width / 2f)) / screenW.toFloat()).coerceIn(0.02f, 0.95f)
                        val topYRatio = (params.y / screenH.toFloat()).coerceIn(0.02f, 0.90f)
                        val cur = RideStorage.loadSettings(context)
                        RideStorage.saveSettings(
                            context,
                            cur.copy(radarBadgeXRatio = centerXRatio, radarBadgeYRatio = topYRatio)
                        )
                    }
                    true
                }
                else -> false
            }
        }
    }
}
