package com.rotalucro.app

import android.accessibilityservice.AccessibilityService
import android.animation.AnimatorSet
import android.animation.ObjectAnimator
import android.animation.ValueAnimator
import android.annotation.SuppressLint
import android.content.Context
import android.graphics.Color
import android.graphics.PixelFormat
import android.graphics.Typeface
import android.graphics.drawable.GradientDrawable
import android.os.Build
import android.os.Handler
import android.os.Looper
import android.os.SystemClock
import android.provider.Settings
import android.util.TypedValue
import android.view.Gravity
import android.view.MotionEvent
import android.view.View
import android.view.ViewGroup
import android.view.WindowManager
import android.view.animation.AccelerateDecelerateInterpolator
import android.widget.FrameLayout
import android.widget.LinearLayout
import android.widget.TextView
import java.util.Locale
import kotlin.math.hypot

class FloatingRadarOverlay(private val context: Context) {

    private val wm = context.getSystemService(Context.WINDOW_SERVICE) as WindowManager
    private val mainHandler = Handler(Looper.getMainLooper())
    private val density = context.resources.displayMetrics.density

    private var rootView: ViewGroup? = null
    private var badgeCardView: LinearLayout? = null
    private var rootParams: WindowManager.LayoutParams? = null
    private var tvLimitSign: TextView? = null
    private var tvDistance: TextView? = null
    private var tvCurrentSpeed: TextView? = null
    private var btnConfirmView: TextView? = null
    private var overLimitAnimator: AnimatorSet? = null
    private var currentRadarId: String = ""
    private var currentConfirmed: Boolean = false
    private var confirmFeedbackUntilMono: Long = 0L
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
        isConfirmed: Boolean = false,
        onConfirmRadar: ((String) -> Unit)? = null,
        onIgnoreRadar: ((String) -> Unit)? = null
    ) {
        val runTask = Runnable {
            val isAccessibilityCtx = context is AccessibilityService
            if (!isAccessibilityCtx && !Settings.canDrawOverlays(context)) {
                return@Runnable
            }
            mainHandler.removeCallbacks(autoHideRunnable)
            if (currentRadarId != radarId) {
                confirmFeedbackUntilMono = 0L
                currentConfirmed = isConfirmed
            } else {
                currentConfirmed = currentConfirmed || isConfirmed
            }
            currentRadarId = radarId

            if (rootView != null && isShowingReminder) {
                hideImmediate()
            }

            val existing = rootView
            if (existing != null) {
                bindValues(distanceMeters, maxSpeedKmh, currentSpeedKmh)
                val timeoutMs = if (radarId == "sample") 7_000L else 120_000L
                mainHandler.postDelayed(autoHideRunnable, timeoutMs)
                return@Runnable
            }
            isShowingReminder = false

            val container = buildBadgeView(
                onConfirm = {
                    val idToConfirm = currentRadarId
                    currentConfirmed = true
                    confirmFeedbackUntilMono = SystemClock.elapsedRealtime() + 1_800L
                    bindValues(distanceMeters, maxSpeedKmh, currentSpeedKmh)
                    if (idToConfirm.isNotBlank() && idToConfirm != "sample") {
                        onConfirmRadar?.invoke(idToConfirm)
                    }
                },
                onReject = {
                    val idToIgnore = currentRadarId
                    hideImmediate()
                    if (idToIgnore.isNotBlank() && idToIgnore != "sample") {
                        onIgnoreRadar?.invoke(idToIgnore)
                    }
                }
            )
            bindValues(distanceMeters, maxSpeedKmh, currentSpeedKmh)

            val settings = RideStorage.loadSettings(context)
            val (screenW, screenH) = getScreenSize()
            val isWide = (screenW / density) >= 620f
            val estW = (if (isWide) 600 * density else (screenW * 0.94f)).toInt().coerceAtMost(screenW)
            val estH = (if (isWide) 178 * density else 164 * density).toInt()
            val startX = (settings.radarBadgeXRatio.coerceIn(0.02f, 0.95f) * screenW - estW / 2f)
                .toInt()
                .coerceIn((4 * density).toInt(), (screenW - estW - (4 * density).toInt()).coerceAtLeast(0))
            val startY = (settings.radarBadgeYRatio.coerceIn(0.02f, 0.90f) * screenH)
                .toInt()
                .coerceIn((12 * density).toInt(), (screenH - estH - (12 * density).toInt()).coerceAtLeast(0))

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
                    val timeoutMs = if (radarId == "sample") 7_000L else 120_000L
                    mainHandler.postDelayed(autoHideRunnable, timeoutMs)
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

            val (screenW, screenH) = getScreenSize()
            val screenDp = screenW / density
            val isWide = screenDp >= 640f

            val container = LinearLayout(context).apply {
                orientation = LinearLayout.HORIZONTAL
                gravity = Gravity.CENTER_VERTICAL
                val hPad = ((if (isWide) 24 else 16) * density).toInt()
                val vPad = ((if (isWide) 18 else 14) * density).toInt()
                setPadding(hPad, vPad, ((if (isWide) 20 else 14) * density).toInt(), vPad)
                elevation = 16f * density
                background = GradientDrawable().apply {
                    shape = GradientDrawable.RECTANGLE
                    cornerRadius = (if (isWide) 28f else 22f) * density
                    setColor(Color.parseColor("#F50F172A"))
                    setStroke(((if (isWide) 3.2f else 2.6f) * density).toInt().coerceAtLeast(3), Color.parseColor("#38BDF8"))
                }
            }

            val textCol = LinearLayout(context).apply {
                orientation = LinearLayout.VERTICAL
                setPadding(0, 0, ((if (isWide) 18 else 10) * density).toInt(), 0)
            }
            val maxSubW = if (isWide) {
                (390 * density).toInt()
            } else {
                ((screenDp - 168f).coerceAtLeast(140f) * density).toInt()
            }
            textCol.addView(
                TextView(context).apply {
                    text = "Atualizar base de radares"
                    typeface = Typeface.create(Typeface.DEFAULT, Typeface.BOLD)
                    setTextSize(TypedValue.COMPLEX_UNIT_DIP, if (isWide) 24f else 18.5f)
                    setTextColor(Color.parseColor("#38BDF8"))
                }
            )
            textCol.addView(
                TextView(context).apply {
                    text = subtitle
                    maxLines = 2
                    setTextSize(TypedValue.COMPLEX_UNIT_DIP, if (isWide) 20f else 15.5f)
                    setTextColor(Color.parseColor("#E2E8F0"))
                    maxWidth = maxSubW
                }
            )
            container.addView(textCol)

            val btnUpdate = TextView(context).apply {
                text = "Atualizar"
                gravity = Gravity.CENTER
                typeface = Typeface.create(Typeface.DEFAULT, Typeface.BOLD)
                setTextSize(TypedValue.COMPLEX_UNIT_DIP, if (isWide) 21f else 16.5f)
                setTextColor(Color.parseColor("#FFFFFF"))
                val btnHPad = ((if (isWide) 22 else 15) * density).toInt()
                val btnVPad = ((if (isWide) 14 else 11) * density).toInt()
                setPadding(btnHPad, btnVPad, btnHPad, btnVPad)
                background = GradientDrawable().apply {
                    shape = GradientDrawable.RECTANGLE
                    cornerRadius = (if (isWide) 16f else 13f) * density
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
                setTextSize(TypedValue.COMPLEX_UNIT_DIP, if (isWide) 24f else 19f)
                typeface = Typeface.create(Typeface.DEFAULT, Typeface.BOLD)
                val sz = ((if (isWide) 54 else 44) * density).toInt()
                layoutParams = LinearLayout.LayoutParams(sz, sz).apply {
                    marginStart = ((if (isWide) 10 else 6) * density).toInt()
                }
                setOnClickListener {
                    TabletSplitAccessibilityService.notifyInternalOverlayTouch()
                    hideImmediate()
                    onDismiss()
                }
            }
            container.addView(closeBtn)

            val settings = RideStorage.loadSettings(context)
            val estW = (if (isWide) 620 * density else (screenW * 0.94f)).toInt().coerceAtMost(screenW)
            val estH = (if (isWide) 140 * density else 120 * density).toInt()
            val startX = (settings.radarBadgeXRatio.coerceIn(0.02f, 0.95f) * screenW - estW / 2f)
                .toInt()
                .coerceIn((4 * density).toInt(), (screenW - estW - (4 * density).toInt()).coerceAtLeast(0))
            val startY = (settings.radarBadgeYRatio.coerceIn(0.02f, 0.90f) * screenH)
                .toInt()
                .coerceIn((12 * density).toInt(), (screenH - estH - (12 * density).toInt()).coerceAtLeast(0))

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
        stopOverLimitPulse()
        val v = rootView ?: run {
            isShowingReminder = false
            badgeCardView = null
            return
        }
        rootView = null
        badgeCardView = null
        rootParams = null
        tvLimitSign = null
        tvDistance = null
        tvCurrentSpeed = null
        btnConfirmView = null
        currentRadarId = ""
        currentConfirmed = false
        confirmFeedbackUntilMono = 0L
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

    private fun startOverLimitPulse(card: LinearLayout) {
        if (overLimitAnimator?.isStarted == true) return
        val scaleX = ObjectAnimator.ofFloat(card, View.SCALE_X, 1.0f, 1.08f).apply {
            duration = 320L
            repeatCount = ValueAnimator.INFINITE
            repeatMode = ValueAnimator.REVERSE
            interpolator = AccelerateDecelerateInterpolator()
        }
        val scaleY = ObjectAnimator.ofFloat(card, View.SCALE_Y, 1.0f, 1.08f).apply {
            duration = 320L
            repeatCount = ValueAnimator.INFINITE
            repeatMode = ValueAnimator.REVERSE
            interpolator = AccelerateDecelerateInterpolator()
        }
        val alpha = ObjectAnimator.ofFloat(card, View.ALPHA, 1.0f, 0.56f).apply {
            duration = 320L
            repeatCount = ValueAnimator.INFINITE
            repeatMode = ValueAnimator.REVERSE
            interpolator = AccelerateDecelerateInterpolator()
        }
        overLimitAnimator = AnimatorSet().apply {
            playTogether(scaleX, scaleY, alpha)
            start()
        }
    }

    private fun stopOverLimitPulse() {
        try {
            overLimitAnimator?.cancel()
        } catch (_: Throwable) {
        }
        overLimitAnimator = null
        badgeCardView?.apply {
            scaleX = 1.0f
            scaleY = 1.0f
            alpha = 1.0f
        }
    }

    private fun fitBadgeLineDp(tv: TextView, maxWidthPx: Float, maxSizeDp: Float, minSizeDp: Float) {
        val textStr = tv.text?.toString().orEmpty()
        if (maxWidthPx <= 0f || textStr.isEmpty()) {
            tv.setTextSize(TypedValue.COMPLEX_UNIT_DIP, maxSizeDp)
            return
        }
        val paint = tv.paint
        val targetW = maxWidthPx * 0.96f
        var chosen = minSizeDp
        var size = maxSizeDp
        while (size >= minSizeDp) {
            paint.textSize = size * density
            if (paint.measureText(textStr) <= targetW) {
                chosen = size
                break
            }
            size -= 0.5f
        }
        tv.setTextSize(TypedValue.COMPLEX_UNIT_DIP, chosen)
    }

    private fun bindValues(distanceMeters: Int, maxSpeedKmh: Int, currentSpeedKmh: Int) {
        val isOverLimit = maxSpeedKmh > 0 && currentSpeedKmh > maxSpeedKmh
        val screenDp = getScreenSize().first / density
        val isWide = screenDp >= 620f
        tvLimitSign?.apply {
            text = if (maxSpeedKmh > 0) maxSpeedKmh.toString() else "RAD"
            val signTextDp = when {
                isWide && maxSpeedKmh >= 100 -> 36f
                isWide -> 42f
                screenDp >= 440f && maxSpeedKmh >= 100 -> 31f
                screenDp >= 440f -> 36f
                maxSpeedKmh >= 100 -> 26f
                else -> 31f
            }
            setTextSize(TypedValue.COMPLEX_UNIT_DIP, signTextDp)
        }
        val outerPad = ((if (isWide) 18 else 14) * density).toInt()
        val cardPadH = ((if (isWide) 44 else 28) * density).toInt()
        val signSizePx = ((when {
            isWide -> 108
            screenDp >= 440f -> 96
            else -> 80
        }) * density).toInt()
        val textColPadH = ((if (isWide) 38 else 22) * density).toInt()
        val btnAreaPx = if (isWide) {
            (68 * 2 + 12) * density
        } else {
            (if (screenDp >= 440f) 58 else 52) * density
        }
        val maxTextW = (getScreenSize().first - outerPad * 2 - cardPadH - signSizePx - textColPadH - btnAreaPx - (10 * density))
            .coerceAtLeast(100f * density)

        tvDistance?.apply {
            text = if (distanceMeters < 1000) {
                "Radar · ${distanceMeters} m"
            } else {
                String.format(Locale("pt", "BR"), "Radar · %.1f km", distanceMeters / 1000f)
            }
            setTextColor(Color.parseColor(if (isOverLimit) "#FECACA" else "#FBBF24"))
            val idealDp = if (isWide) 30f else if (screenDp >= 440f) 25f else 20f
            fitBadgeLineDp(this, maxTextW, idealDp, 13f)
        }
        val showConfirmFeedback = confirmFeedbackUntilMono > SystemClock.elapsedRealtime()
        tvCurrentSpeed?.apply {
            text = when {
                showConfirmFeedback -> "Radar confirmado ✓"
                isOverLimit -> "ACIMA · $currentSpeedKmh km/h"
                currentSpeedKmh > 0 -> "Você: $currentSpeedKmh km/h"
                else -> "Radar fixo à frente"
            }
            setTextColor(
                Color.parseColor(
                    when {
                        showConfirmFeedback -> "#4ADE80"
                        isOverLimit -> "#FFFFFF"
                        else -> "#E2E8F0"
                    }
                )
            )
            val idealDp = if (isWide) 24f else if (screenDp >= 440f) 20f else 16.5f
            fitBadgeLineDp(this, maxTextW, idealDp, 11f)
        }
        (btnConfirmView?.background as? GradientDrawable)?.apply {
            setColor(Color.parseColor(if (currentConfirmed) "#16A34A" else "#2622C55E"))
            setStroke(
                (2.5f * density).toInt().coerceAtLeast(2),
                Color.parseColor(if (currentConfirmed) "#86EFAC" else "#22C55E")
            )
        }
        val card = badgeCardView
        (card?.background as? GradientDrawable)?.apply {
            setColor(Color.parseColor(if (isOverLimit) "#F57F1D1D" else "#F50F172A"))
            setStroke(
                ((if (isOverLimit) 4.2f else 3f) * density).toInt().coerceAtLeast(3),
                Color.parseColor(if (isOverLimit) "#FF3B30" else "#F59E0B")
            )
        }
        if (isOverLimit && card != null) {
            startOverLimitPulse(card)
        } else {
            stopOverLimitPulse()
        }
    }

    private fun buildBadgeView(
        onConfirm: () -> Unit,
        onReject: () -> Unit
    ): FrameLayout {
        val screenDp = getScreenSize().first / density
        val isWide = screenDp >= 620f
        val isMedium = screenDp >= 440f

        val outerPadding = ((if (isWide) 18 else 14) * density).toInt()
        val wrapper = FrameLayout(context).apply {
            clipChildren = false
            clipToPadding = false
            setPadding(outerPadding, outerPadding, outerPadding, outerPadding)
        }

        val container = LinearLayout(context).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            val padHStart = ((if (isWide) 24 else 15) * density).toInt()
            val padHEnd = ((if (isWide) 20 else 13) * density).toInt()
            val padV = ((if (isWide) 18 else 13) * density).toInt()
            setPadding(padHStart, padV, padHEnd, padV)
            elevation = 16f * density
            background = GradientDrawable().apply {
                shape = GradientDrawable.RECTANGLE
                cornerRadius = (if (isWide) 64f else 42f) * density
                setColor(Color.parseColor("#F50F172A"))
                setStroke((3f * density).toInt().coerceAtLeast(3), Color.parseColor("#F59E0B"))
            }
        }
        badgeCardView = container

        val signDp = when {
            isWide -> 108
            isMedium -> 96
            else -> 80
        }
        val signSize = (signDp * density).toInt()
        val signView = TextView(context).apply {
            gravity = Gravity.CENTER
            typeface = Typeface.create(Typeface.DEFAULT, Typeface.BOLD)
            setTextColor(Color.parseColor("#111827"))
            setTextSize(TypedValue.COMPLEX_UNIT_DIP, if (isWide) 42f else if (isMedium) 36f else 31f)
            background = GradientDrawable().apply {
                shape = GradientDrawable.OVAL
                setColor(Color.WHITE)
                setStroke(((if (isWide) 9f else 7f) * density).toInt().coerceAtLeast(4), Color.parseColor("#DC2626"))
            }
        }
        tvLimitSign = signView
        container.addView(signView, LinearLayout.LayoutParams(signSize, signSize))

        val textCol = LinearLayout(context).apply {
            orientation = LinearLayout.VERTICAL
            val padStart = ((if (isWide) 20 else 12) * density).toInt()
            val padEnd = ((if (isWide) 18 else 10) * density).toInt()
            setPadding(padStart, 0, padEnd, 0)
        }
        val distView = TextView(context).apply {
            typeface = Typeface.create(Typeface.DEFAULT, Typeface.BOLD)
            maxLines = 1
            setTextSize(TypedValue.COMPLEX_UNIT_DIP, if (isWide) 30f else if (isMedium) 25f else 20f)
            setTextColor(Color.parseColor("#FBBF24"))
        }
        tvDistance = distView
        textCol.addView(distView)

        val speedView = TextView(context).apply {
            maxLines = 1
            setTextSize(TypedValue.COMPLEX_UNIT_DIP, if (isWide) 24f else if (isMedium) 20f else 16.5f)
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

        val btnDp = if (isWide) 68 else if (isMedium) 58 else 52
        val btnSize = (btnDp * density).toInt()
        val emojiDp = if (isWide) 30f else if (isMedium) 26f else 23f
        val confirmBtn = TextView(context).apply {
            text = "👍"
            gravity = Gravity.CENTER
            setTextSize(TypedValue.COMPLEX_UNIT_DIP, emojiDp)
            background = GradientDrawable().apply {
                shape = GradientDrawable.OVAL
                setColor(Color.parseColor("#2622C55E"))
                setStroke((2.5f * density).toInt().coerceAtLeast(2), Color.parseColor("#22C55E"))
            }
            layoutParams = LinearLayout.LayoutParams(btnSize, btnSize).apply {
                if (isWide) {
                    marginEnd = (12 * density).toInt()
                } else {
                    bottomMargin = (8 * density).toInt()
                }
            }
            setOnClickListener {
                TabletSplitAccessibilityService.notifyInternalOverlayTouch()
                onConfirm()
            }
        }
        btnConfirmView = confirmBtn

        val rejectBtn = TextView(context).apply {
            text = "👎"
            gravity = Gravity.CENTER
            setTextSize(TypedValue.COMPLEX_UNIT_DIP, emojiDp)
            background = GradientDrawable().apply {
                shape = GradientDrawable.OVAL
                setColor(Color.parseColor("#26EF4444"))
                setStroke((2.5f * density).toInt().coerceAtLeast(2), Color.parseColor("#EF4444"))
            }
            layoutParams = LinearLayout.LayoutParams(btnSize, btnSize)
            setOnClickListener {
                TabletSplitAccessibilityService.notifyInternalOverlayTouch()
                onReject()
            }
        }

        if (isWide) {
            container.addView(confirmBtn)
            container.addView(rejectBtn)
        } else {
            val btnCol = LinearLayout(context).apply {
                orientation = LinearLayout.VERTICAL
                gravity = Gravity.CENTER_HORIZONTAL
            }
            btnCol.addView(confirmBtn)
            btnCol.addView(rejectBtn)
            container.addView(btnCol)
        }

        wrapper.addView(
            container,
            FrameLayout.LayoutParams(
                FrameLayout.LayoutParams.WRAP_CONTENT,
                FrameLayout.LayoutParams.WRAP_CONTENT
            )
        )
        return wrapper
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
