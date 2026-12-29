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
    private val appWm = context.applicationContext.getSystemService(Context.WINDOW_SERVICE) as WindowManager
    private val mainHandler = Handler(Looper.getMainLooper())
    private val density = context.resources.displayMetrics.density

    private var activeWm: WindowManager? = null
    private var rootView: ViewGroup? = null
    private var badgeCardView: LinearLayout? = null
    private var rootParams: WindowManager.LayoutParams? = null
    private var tvLimitSign: TextView? = null
    private var tvDistance: TextView? = null
    private var tvCurrentSpeed: TextView? = null
    private var btnConfirmView: TextView? = null
    private var btnRowView: LinearLayout? = null
    private var speedPickerRowView: LinearLayout? = null
    private var overLimitAnimator: AnimatorSet? = null
    private var currentRadarId: String = ""
    private var currentConfirmed: Boolean = false
    private var currentShowVoteButtons: Boolean = true
    private var confirmFeedbackUntilMono: Long = 0L
    private var speedSavedFeedbackUntilMono: Long = 0L
    private var lastSavedSpeedKmh: Int = 0
    private var lastOnSetRadarSpeed: ((String, Int) -> Unit)? = null
    private var isShowingReminder: Boolean = false
    private var lastDistanceMeters: Int = 0
    private var lastMaxSpeedKmh: Int = 0
    private var lastCurrentSpeedKmh: Int = 0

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
        showVoteButtons: Boolean = true,
        onConfirmRadar: ((String) -> Unit)? = null,
        onIgnoreRadar: ((String) -> Unit)? = null,
        onSetRadarSpeed: ((String, Int) -> Unit)? = null
    ) {
        val runTask = Runnable {
            val isAccessibilityCtx = context is AccessibilityService
            if (!isAccessibilityCtx && !Settings.canDrawOverlays(context)) {
                ClickCertoDiagLog.logThrottled("radar_no_perm", "RADAR", "Pop-up do radar bloqueado: sem permissão de sobreposição", 10_000L)
                return@Runnable
            }
            mainHandler.removeCallbacks(autoHideRunnable)
            // Se o Android desanexou a janela do overlay em segundo plano, descarta o view antigo e recria
            val existingCheck = rootView
            if (existingCheck != null && (!existingCheck.isAttachedToWindow || existingCheck.windowToken == null)) {
                hideImmediate()
            }
            val isNewRadarEncounter = (currentRadarId != radarId) || rootView == null || isShowingReminder
            if (isNewRadarEncounter) {
                confirmFeedbackUntilMono = 0L
                speedSavedFeedbackUntilMono = 0L
                lastSavedSpeedKmh = 0
                currentConfirmed = isConfirmed
                currentShowVoteButtons = showVoteButtons
                speedPickerRowView?.visibility = View.GONE
            } else {
                currentConfirmed = currentConfirmed || isConfirmed
            }
            currentRadarId = radarId
            lastOnSetRadarSpeed = onSetRadarSpeed
            lastDistanceMeters = distanceMeters
            lastMaxSpeedKmh = if (maxSpeedKmh > 0) {
                maxSpeedKmh
            } else if (!isNewRadarEncounter && lastSavedSpeedKmh > 0) {
                lastSavedSpeedKmh
            } else {
                0
            }
            lastCurrentSpeedKmh = currentSpeedKmh

            if (rootView != null && isShowingReminder) {
                hideImmediate()
            }

            val existing = rootView
            if (existing != null) {
                existing.visibility = View.VISIBLE
                if (lastMaxSpeedKmh > 0) {
                    speedPickerRowView?.visibility = View.GONE
                }
                btnRowView?.visibility = if (currentShowVoteButtons) View.VISIBLE else View.GONE
                bindValues(lastDistanceMeters, lastMaxSpeedKmh, lastCurrentSpeedKmh)
                val timeoutMs = if (radarId == "sample") 7_000L else 25_000L
                mainHandler.postDelayed(autoHideRunnable, timeoutMs)
                return@Runnable
            }
            isShowingReminder = false

            val container = buildBadgeView(
                onConfirm = {
                    val idToConfirm = currentRadarId
                    currentConfirmed = true
                    confirmFeedbackUntilMono = SystemClock.elapsedRealtime() + 1_800L
                    bindValues(lastDistanceMeters, lastMaxSpeedKmh, lastCurrentSpeedKmh)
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
                },
                onSetSpeed = { chosenSpeed ->
                    val idToSet = currentRadarId
                    speedPickerRowView?.visibility = View.GONE
                    lastMaxSpeedKmh = chosenSpeed
                    lastSavedSpeedKmh = chosenSpeed
                    speedSavedFeedbackUntilMono = SystemClock.elapsedRealtime() + 2_000L
                    currentConfirmed = true
                    bindValues(lastDistanceMeters, lastMaxSpeedKmh, lastCurrentSpeedKmh)
                    if (idToSet.isNotBlank() && idToSet != "sample") {
                        lastOnSetRadarSpeed?.invoke(idToSet, chosenSpeed)
                    }
                }
            )
            btnRowView?.visibility = if (currentShowVoteButtons) View.VISIBLE else View.GONE
            bindValues(lastDistanceMeters, lastMaxSpeedKmh, lastCurrentSpeedKmh)

            val settings = RideStorage.loadSettings(context)
            val (screenW, screenH) = getScreenSize()
            val screenDp = screenW / density
            val isWide = screenDp >= 620f
            val isMedium = screenDp >= 440f
            val estW = (when {
                isWide -> 292 * density
                isMedium -> 242 * density
                else -> 211 * density
            }).toInt().coerceAtMost(screenW)
            val baseH = when {
                isWide -> 176f
                isMedium -> 166f
                else -> 158f
            }
            val estH = ((if (currentShowVoteButtons) baseH else (baseH - 58f)) * density).toInt()
            val startX = (settings.radarBadgeXRatio.coerceIn(0.02f, 0.95f) * screenW - estW / 2f)
                .toInt()
                .coerceIn((4 * density).toInt(), (screenW - estW - (4 * density).toInt()).coerceAtLeast(0))
            val startY = (settings.radarBadgeYRatio.coerceIn(0.02f, 0.90f) * screenH)
                .toInt()
                .coerceIn((12 * density).toInt(), (screenH - estH - (12 * density).toInt()).coerceAtLeast(0))

            val flags = WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE or
                WindowManager.LayoutParams.FLAG_NOT_TOUCH_MODAL or
                WindowManager.LayoutParams.FLAG_LAYOUT_IN_SCREEN
            val attempts = buildList<Pair<WindowManager, Int>> {
                if (isAccessibilityCtx) add(wm to WindowManager.LayoutParams.TYPE_ACCESSIBILITY_OVERLAY)
                if (Settings.canDrawOverlays(context)) add(appWm to WindowManager.LayoutParams.TYPE_APPLICATION_OVERLAY)
            }

            var lastErr: Throwable? = null
            for ((targetWm, winType) in attempts) {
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
                    targetWm.addView(container, params)
                    activeWm = targetWm
                    rootView = container
                    rootParams = params
                    val timeoutMs = if (radarId == "sample") 7_000L else 25_000L
                    mainHandler.postDelayed(autoHideRunnable, timeoutMs)
                    return@Runnable
                } catch (e: Throwable) {
                    lastErr = e
                    try {
                        targetWm.removeViewImmediate(container)
                    } catch (_: Throwable) {
                    }
                }
            }
            if (lastErr != null) {
                ClickCertoDiagLog.logThrottled(
                    "radar_add_fail",
                    "RADAR",
                    "Falha ao abrir pop-up do radar: ${lastErr.javaClass.simpleName}",
                    8_000L
                )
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
            val attempts = buildList<Pair<WindowManager, Int>> {
                if (isAccessibilityCtx) add(wm to WindowManager.LayoutParams.TYPE_ACCESSIBILITY_OVERLAY)
                if (Settings.canDrawOverlays(context)) add(appWm to WindowManager.LayoutParams.TYPE_APPLICATION_OVERLAY)
            }

            for ((targetWm, winType) in attempts) {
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
                    targetWm.addView(container, params)
                    activeWm = targetWm
                    rootView = container
                    rootParams = params
                    mainHandler.postDelayed(autoHideRunnable, 16_000L)
                    return@Runnable
                } catch (_: Throwable) {
                    try {
                        targetWm.removeViewImmediate(container)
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
            activeWm = null
            isShowingReminder = false
            badgeCardView = null
            return
        }
        val targetWm = activeWm ?: wm
        activeWm = null
        rootView = null
        badgeCardView = null
        rootParams = null
        tvLimitSign = null
        tvDistance = null
        tvCurrentSpeed = null
        btnConfirmView = null
        btnRowView = null
        speedPickerRowView = null
        currentRadarId = ""
        currentConfirmed = false
        currentShowVoteButtons = true
        confirmFeedbackUntilMono = 0L
        speedSavedFeedbackUntilMono = 0L
        lastSavedSpeedKmh = 0
        lastOnSetRadarSpeed = null
        isShowingReminder = false
        try {
            targetWm.removeViewImmediate(v)
        } catch (_: Throwable) {
            try {
                targetWm.removeView(v)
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
        val isMedium = screenDp >= 440f
        tvLimitSign?.apply {
            text = if (maxSpeedKmh > 0) maxSpeedKmh.toString() else "RAD"
            val signTextDp = when {
                isWide && maxSpeedKmh >= 100 -> 25f
                isWide -> 29f
                isMedium && maxSpeedKmh >= 100 -> 23f
                isMedium -> 27f
                maxSpeedKmh >= 100 -> 21f
                else -> 25f
            }
            setTextSize(TypedValue.COMPLEX_UNIT_DIP, signTextDp)
            val canPickSpeed = maxSpeedKmh <= 0 && currentRadarId.isNotBlank() && currentRadarId != "sample"
            isClickable = canPickSpeed
            (background as? GradientDrawable)?.setStroke(
                ((if (isWide) 7f else 6f) * density).toInt().coerceAtLeast(4),
                Color.parseColor(if (canPickSpeed) "#38BDF8" else "#DC2626")
            )
        }
        val maxTextW = (when {
            isWide -> 152f
            isMedium -> 118f
            else -> 96f
        }) * density

        tvDistance?.apply {
            text = if (distanceMeters < 1000) {
                "Radar · ${distanceMeters} m"
            } else {
                String.format(Locale("pt", "BR"), "Radar · %.1f km", distanceMeters / 1000f)
            }
            setTextColor(Color.parseColor(if (isOverLimit) "#FECACA" else "#FBBF24"))
            val idealDp = if (isWide) 23f else if (isMedium) 19f else 15.5f
            fitBadgeLineDp(this, maxTextW, idealDp, 11f)
        }
        val nowMono = SystemClock.elapsedRealtime()
        val showSpeedSavedFeedback = speedSavedFeedbackUntilMono > nowMono && lastSavedSpeedKmh > 0
        val showConfirmFeedback = confirmFeedbackUntilMono > nowMono
        tvCurrentSpeed?.apply {
            text = when {
                showSpeedSavedFeedback -> "Limite ${lastSavedSpeedKmh} km/h ✓"
                showConfirmFeedback -> "Radar confirmado ✓"
                isOverLimit -> "ACIMA · $currentSpeedKmh km/h"
                currentSpeedKmh > 0 -> "Você: $currentSpeedKmh km/h"
                maxSpeedKmh <= 0 && currentRadarId != "sample" -> "Toque em RAD p/ limite"
                else -> "Radar fixo à frente"
            }
            setTextColor(
                Color.parseColor(
                    when {
                        showSpeedSavedFeedback || showConfirmFeedback -> "#4ADE80"
                        isOverLimit -> "#FFFFFF"
                        maxSpeedKmh <= 0 && currentSpeedKmh <= 0 && currentRadarId != "sample" -> "#38BDF8"
                        else -> "#E2E8F0"
                    }
                )
            )
            val idealDp = if (isWide) 18f else if (isMedium) 15.5f else 13f
            fitBadgeLineDp(this, maxTextW, idealDp, 9.5f)
        }
        (btnConfirmView?.background as? GradientDrawable)?.apply {
            setColor(Color.parseColor(if (currentConfirmed) "#16A34A" else "#2622C55E"))
            setStroke(
                (2.2f * density).toInt().coerceAtLeast(2),
                Color.parseColor(if (currentConfirmed) "#86EFAC" else "#22C55E")
            )
        }
        val card = badgeCardView
        (card?.background as? GradientDrawable)?.apply {
            setColor(Color.parseColor(if (isOverLimit) "#F57F1D1D" else "#F50F172A"))
            setStroke(
                ((if (isOverLimit) 4f else 3f) * density).toInt().coerceAtLeast(3),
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
        onReject: () -> Unit,
        onSetSpeed: (Int) -> Unit
    ): FrameLayout {
        val screenDp = getScreenSize().first / density
        val isWide = screenDp >= 620f
        val isMedium = screenDp >= 440f

        val outerPadding = ((when {
            isWide -> 12
            isMedium -> 11
            else -> 10
        }) * density).toInt()
        val wrapper = FrameLayout(context).apply {
            clipChildren = false
            clipToPadding = false
            setPadding(outerPadding, outerPadding, outerPadding, outerPadding)
        }

        val container = LinearLayout(context).apply {
            orientation = LinearLayout.VERTICAL
            gravity = Gravity.CENTER_HORIZONTAL
            val padH = ((if (isWide) 14 else if (isMedium) 12 else 11) * density).toInt()
            val padV = ((if (isWide) 11 else 10) * density).toInt()
            setPadding(padH, padV, padH, padV)
            elevation = 16f * density
            background = GradientDrawable().apply {
                shape = GradientDrawable.RECTANGLE
                cornerRadius = (if (isWide) 30f else 24f) * density
                setColor(Color.parseColor("#F50F172A"))
                setStroke((3f * density).toInt().coerceAtLeast(3), Color.parseColor("#F59E0B"))
            }
        }
        badgeCardView = container

        val topRow = LinearLayout(context).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
        }

        val signDp = when {
            isWide -> 72
            isMedium -> 68
            else -> 64
        }
        val signSize = (signDp * density).toInt()
        val signView = TextView(context).apply {
            gravity = Gravity.CENTER
            typeface = Typeface.create(Typeface.DEFAULT, Typeface.BOLD)
            setTextColor(Color.parseColor("#111827"))
            setTextSize(TypedValue.COMPLEX_UNIT_DIP, if (isWide) 29f else if (isMedium) 27f else 25f)
            background = GradientDrawable().apply {
                shape = GradientDrawable.OVAL
                setColor(Color.WHITE)
                setStroke(((if (isWide) 7f else 6f) * density).toInt().coerceAtLeast(4), Color.parseColor("#DC2626"))
            }
            setOnClickListener {
                if (lastMaxSpeedKmh <= 0 && currentRadarId.isNotBlank() && currentRadarId != "sample") {
                    TabletSplitAccessibilityService.notifyInternalOverlayTouch()
                    speedPickerRowView?.let { picker ->
                        picker.visibility = if (picker.visibility == View.VISIBLE) View.GONE else View.VISIBLE
                    }
                }
            }
            isClickable = false
        }
        tvLimitSign = signView
        topRow.addView(signView, LinearLayout.LayoutParams(signSize, signSize))

        val maxTextWPx = ((when {
            isWide -> 152
            isMedium -> 118
            else -> 96
        }) * density).toInt()
        val textCol = LinearLayout(context).apply {
            orientation = LinearLayout.VERTICAL
            val padStart = ((if (isWide) 12 else if (isMedium) 10 else 9) * density).toInt()
            setPadding(padStart, 0, 0, 0)
        }
        val distView = TextView(context).apply {
            typeface = Typeface.create(Typeface.DEFAULT, Typeface.BOLD)
            maxLines = 1
            maxWidth = maxTextWPx
            setTextSize(TypedValue.COMPLEX_UNIT_DIP, if (isWide) 23f else if (isMedium) 19f else 15.5f)
            setTextColor(Color.parseColor("#FBBF24"))
        }
        tvDistance = distView
        textCol.addView(distView)

        val speedView = TextView(context).apply {
            maxLines = 1
            maxWidth = maxTextWPx
            setTextSize(TypedValue.COMPLEX_UNIT_DIP, if (isWide) 18f else if (isMedium) 15.5f else 13f)
            setTextColor(Color.parseColor("#E2E8F0"))
        }
        tvCurrentSpeed = speedView
        textCol.addView(speedView)

        topRow.addView(
            textCol,
            LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.WRAP_CONTENT,
                LinearLayout.LayoutParams.WRAP_CONTENT
            )
        )
        container.addView(
            topRow,
            LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.WRAP_CONTENT,
                LinearLayout.LayoutParams.WRAP_CONTENT
            )
        )

        val pickerContainer = LinearLayout(context).apply {
            orientation = LinearLayout.VERTICAL
            gravity = Gravity.CENTER_HORIZONTAL
            visibility = View.GONE
            layoutParams = LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.WRAP_CONTENT,
                LinearLayout.LayoutParams.WRAP_CONTENT
            ).apply {
                topMargin = (7 * density).toInt()
            }
        }
        val chipW = ((if (isWide) 52 else if (isMedium) 44 else 40) * density).toInt()
        val chipH = ((if (isWide) 36 else if (isMedium) 33 else 30) * density).toInt()
        val chipMargin = ((if (isWide) 3.5f else 2.5f) * density).toInt()
        val chipTextDp = if (isWide) 15f else if (isMedium) 13.5f else 12.5f
        val speedGroups = listOf(listOf(40, 50, 60, 70), listOf(80, 90, 100, 110))
        for ((rowIdx, group) in speedGroups.withIndex()) {
            val row = LinearLayout(context).apply {
                orientation = LinearLayout.HORIZONTAL
                gravity = Gravity.CENTER
                if (rowIdx > 0) {
                    layoutParams = LinearLayout.LayoutParams(
                        LinearLayout.LayoutParams.WRAP_CONTENT,
                        LinearLayout.LayoutParams.WRAP_CONTENT
                    ).apply {
                        topMargin = (4 * density).toInt()
                    }
                }
            }
            for (spd in group) {
                val chip = TextView(context).apply {
                    text = spd.toString()
                    gravity = Gravity.CENTER
                    typeface = Typeface.create(Typeface.DEFAULT, Typeface.BOLD)
                    setTextColor(Color.WHITE)
                    setTextSize(TypedValue.COMPLEX_UNIT_DIP, chipTextDp)
                    background = GradientDrawable().apply {
                        shape = GradientDrawable.RECTANGLE
                        cornerRadius = 8f * density
                        setColor(Color.parseColor("#1E293B"))
                        setStroke((1.5f * density).toInt().coerceAtLeast(1), Color.parseColor("#38BDF8"))
                    }
                    layoutParams = LinearLayout.LayoutParams(chipW, chipH).apply {
                        marginStart = chipMargin
                        marginEnd = chipMargin
                    }
                    setOnClickListener {
                        TabletSplitAccessibilityService.notifyInternalOverlayTouch()
                        onSetSpeed(spd)
                    }
                }
                row.addView(chip)
            }
            pickerContainer.addView(row)
        }
        speedPickerRowView = pickerContainer
        container.addView(pickerContainer)

        val btnDp = if (isWide) 50 else if (isMedium) 48 else 46
        val btnSize = (btnDp * density).toInt()
        val emojiDp = if (isWide) 23f else if (isMedium) 21f else 20f
        val confirmBtn = TextView(context).apply {
            text = "👍"
            gravity = Gravity.CENTER
            setTextSize(TypedValue.COMPLEX_UNIT_DIP, emojiDp)
            background = GradientDrawable().apply {
                shape = GradientDrawable.OVAL
                setColor(Color.parseColor("#2622C55E"))
                setStroke((2.2f * density).toInt().coerceAtLeast(2), Color.parseColor("#22C55E"))
            }
            layoutParams = LinearLayout.LayoutParams(btnSize, btnSize).apply {
                marginEnd = ((if (isWide) 18 else if (isMedium) 14 else 12) * density).toInt()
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
                setStroke((2.2f * density).toInt().coerceAtLeast(2), Color.parseColor("#EF4444"))
            }
            layoutParams = LinearLayout.LayoutParams(btnSize, btnSize)
            setOnClickListener {
                TabletSplitAccessibilityService.notifyInternalOverlayTouch()
                onReject()
            }
        }

        val btnRow = LinearLayout(context).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER
            layoutParams = LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.WRAP_CONTENT,
                LinearLayout.LayoutParams.WRAP_CONTENT
            ).apply {
                topMargin = (8 * density).toInt()
            }
        }
        btnRow.addView(confirmBtn)
        btnRow.addView(rejectBtn)
        btnRowView = btnRow
        container.addView(btnRow)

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
                            (activeWm ?: wm).updateViewLayout(v, params)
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
