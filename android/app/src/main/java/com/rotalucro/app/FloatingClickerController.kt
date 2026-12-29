package com.rotalucro.app

import android.annotation.SuppressLint
import android.content.Context
import android.content.Intent
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.graphics.Path
import android.graphics.PixelFormat
import android.graphics.Rect
import android.graphics.Typeface
import android.graphics.drawable.GradientDrawable
import android.os.Build
import android.os.Handler
import android.os.Looper
import android.provider.Settings
import android.view.Gravity
import android.view.MotionEvent
import android.view.View
import android.view.WindowManager
import android.widget.LinearLayout
import android.widget.TextView
import android.widget.Toast
import kotlin.math.atan2
import kotlin.math.cos
import kotlin.math.hypot
import kotlin.math.sin

/**
 * Barra flutuante e alvos numerados do auto clique (toques e arrastes),
 * inspirada no layout enviado pelo motorista:
 *  ▶ / ⏸  Iniciar / Pausar sequência automática
 *  ◎      Gravar toque ou arraste direto na tela
 *  +      Adicionar ponto de Clique
 *  ⤢      Adicionar Arraste (faixa verde 1 → 1)
 *  −      Remover último alvo
 *  💾     Salvar posições e parâmetros
 *  ⚙      Abrir configurações no app
 *  👁      Ocultar / mostrar alvos na tela
 *  ✕      Fechar barra flutuante e parar
 *  ⌃      Recolher / expandir a barra
 */
class FloatingClickerController(
    private val context: Context,
    private val onDispatchGesture: (Path, Long) -> Boolean,
    private val isPausedByRide: () -> Boolean,
    private val onPlayingStateChanged: ((Boolean) -> Unit)? = null,
    private val resolveTargetBounds: (() -> Rect?)? = null,
    private val isExecutionAllowed: (() -> Pair<Boolean, String?>)? = null,
    private val onAutoPausedByAppExit: ((String) -> Unit)? = null,
    private val onCloseAndDisableClicker: (() -> Unit)? = null
) {
    private val wm = context.getSystemService(Context.WINDOW_SERVICE) as WindowManager
    private val handler = Handler(Looper.getMainLooper())
    private val density = context.resources.displayMetrics.density

    private fun getScreenDimensions(): Pair<Int, Int> {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) {
            try {
                val bounds = wm.maximumWindowMetrics.bounds
                if (bounds.width() > 0 && bounds.height() > 0) {
                    return bounds.width() to bounds.height()
                }
            } catch (_: Throwable) {
            }
        }
        val dm = context.resources.displayMetrics
        return dm.widthPixels.coerceAtLeast(1) to dm.heightPixels.coerceAtLeast(1)
    }

    private var barView: DraggableBarLayout? = null
    private var barParams: WindowManager.LayoutParams? = null
    private var playButton: TextView? = null
    private var recordButton: TextView? = null
    private var eyeButton: TextView? = null
    private var collapseButton: TextView? = null
    private val collapsibleButtons = mutableListOf<View>()

    // Camada sempre não-tocável: desenha somente as faixas verdes e setas dos arrastes
    private var bandLayerView: SwipeBandCanvasView? = null

    // Janelas compactas individuais para cada círculo numerado (não bloqueiam o restante da tela)
    private data class HandleEntry(
        val view: TargetHandleView,
        val params: WindowManager.LayoutParams
    )
    private val handleEntries = mutableListOf<HandleEntry>()

    private var recordOverlayView: View? = null
    private var confirmOverlayView: View? = null
    private var radarPickerOverlayView: View? = null

    private val steps = mutableListOf<ClickerStep>()
    var isVisible: Boolean = false
        private set
    var isPlaying: Boolean = false
        private set
    private var targetsVisible: Boolean = true
    private var isCollapsed: Boolean = false
    private var isRecording: Boolean = false
    private var currentStepIndex: Int = 0
    private var completedCycles: Int = 0

    private val handleSizePx: Int
        get() = (46f * density).toInt()

    private var lastManualTouchMs: Long = 0L
    @Volatile
    private var wasTargetActiveInSession: Boolean = false
    @Volatile
    var isSuspendedForSensitiveApp: Boolean = false
        private set
    @Volatile
    private var wasPlayingBeforeSensitiveSuspend: Boolean = false

    private val sequenceRunnable = object : Runnable {
        override fun run() {
            if (!isPlaying || isSuspendedForSensitiveApp) return
            val settings = RideStorage.loadSettings(context)

            val allowedPair = isExecutionAllowed?.invoke()
            if (allowedPair != null && !allowedPair.first) {
                val reason = allowedPair.second ?: "App alvo não está em primeiro plano"
                if (reason.contains("banc", ignoreCase = true) || reason.contains("sens", ignoreCase = true)) {
                    ClickCertoDiagLog.log("CLICADOR", "Suspenso por proteção bancária: $reason")
                    suspendForSensitiveApp()
                    onAutoPausedByAppExit?.invoke(reason)
                    return
                }
                ClickCertoDiagLog.logThrottled("fc_wait", "CLICADOR", "Em espera ativa (2º plano): $reason", 5000L)
                handler.postDelayed(this, 550L)
                return
            }

            if (isPausedByRide()) {
                handler.postDelayed(this, 350L)
                return
            }
            if (steps.isEmpty()) {
                stopPlaying()
                return
            }
            if (settings.clickerStopMode == "cycles" && completedCycles >= settings.clickerMaxCycles) {
                stopPlaying()
                ClickCertoDiagLog.log("CLICADOR", "Ciclos concluídos (${settings.clickerMaxCycles})")
                Toast.makeText(context, "Ciclos concluídos (${settings.clickerMaxCycles})", Toast.LENGTH_SHORT).show()
                return
            }

            val step = steps[currentStepIndex % steps.size]
            val (screenW, screenH) = getScreenDimensions()
            val sx = step.startXRatio.coerceIn(0.05f, 0.95f) * screenW
            val sy = step.startYRatio.coerceIn(0.06f, 0.92f) * screenH
            val ex = step.endXRatio.coerceIn(0.05f, 0.95f) * screenW
            val ey = step.endYRatio.coerceIn(0.06f, 0.92f) * screenH

            val targetBounds = resolveTargetBounds?.invoke()
            if (targetBounds != null && targetBounds.width() > 40 && targetBounds.height() > 40) {
                val expanded = Rect(targetBounds).apply { inset(-8, -8) }
                if (!expanded.contains(sx.toInt(), sy.toInt())) {
                    ClickCertoDiagLog.logThrottled(
                        key = "fc_bounds",
                        tag = "CLICADOR",
                        message = "Alvo #${step.id} fora dos limites do app alvo (${sx.toInt()}x${sy.toInt()})",
                        minIntervalMs = 3000L
                    )
                    handler.postDelayed(this, 500L)
                    return
                }
            }
            wasTargetActiveInSession = true

            // Garante que os alvos não interceptam o gesto sintético
            updateHandlesTouchability()

            val path = Path().apply {
                moveTo(sx, sy)
                if (step.type == ClickerStepType.SWIPE) {
                    lineTo(ex, ey)
                }
            }
            val isSwipe = step.type == ClickerStepType.SWIPE
            val configuredMs = if (isSwipe) {
                settings.clickerSwipeDurationMs.coerceIn(260L, 10_000L)
            } else {
                settings.clickerTapDurationMs.coerceIn(1000L, 10_000L)
            }
            // No Android, toque parado >= 400ms vira LONG PRESS e não aciona onClick; usar 65ms no gesto e preservar a cadência no intervalo
            val dispatchDurationMs = if (isSwipe) configuredMs.coerceIn(260L, 2_500L) else 65L
            val pacingRemainderMs = (configuredMs - dispatchDurationMs).coerceAtLeast(0L)
            val dispatched = onDispatchGesture(path, dispatchDurationMs)
            ClickCertoDiagLog.logThrottled(
                key = "fc_exec",
                tag = "GESTOS",
                message = "Barra flutuante executou ${if (isSwipe) "ARRASTE" else "TOQUE"} (${dispatchDurationMs}ms, ok=$dispatched)",
                minIntervalMs = 1500L
            )

            currentStepIndex++
            val wrapped = currentStepIndex >= steps.size
            if (wrapped) {
                currentStepIndex = 0
                completedCycles++
            }
            // Usa exatamente os segundos configurados (salvos internamente em ms)
            val nextDelayMs = if (wrapped) {
                settings.clickerLoopDelayMs.coerceIn(1000L, 60_000L)
            } else {
                settings.clickerStepDelayMs.coerceIn(1000L, 30_000L)
            }
            handler.postDelayed(this, nextDelayMs + dispatchDurationMs + pacingRemainderMs)
        }
    }

    fun show(autoStartIfSaved: Boolean = false) {
        if (!Settings.canDrawOverlays(context)) {
            Toast.makeText(context, "Libere a permissão Sobrepor Tela primeiro", Toast.LENGTH_LONG).show()
            return
        }
        handler.post {
            isSuspendedForSensitiveApp = false
            loadStepsFromStorage()
            if (isVisible) {
                barView?.visibility = View.VISIBLE
                rebuildTargets()
                persistBarState(open = true, playing = isPlaying)
                ClickCertoDiagLog.log("JANELA", "Barra flutuante reexibida (${steps.size} passo(s))")
                if (autoStartIfSaved && !isPlaying) {
                    startPlayingInternal()
                }
                return@post
            }
            createBandLayer()
            rebuildHandleWindows()
            createFloatingBar()
            isVisible = true
            updateBarVisualState()
            persistBarState(open = true, playing = isPlaying)
            ClickCertoDiagLog.log("JANELA", "Barra flutuante identificada/criada (${steps.size} passo(s))")
            if (autoStartIfSaved && !isPlaying) {
                startPlayingInternal()
            }
        }
    }

    fun hide(preserveSavedState: Boolean = false) {
        handler.post {
            stopPlayingImmediate(persistStop = !preserveSavedState)
            stopRecordingOverlay()
            dismissConfirmOverlay()
            dismissRadarPickerOverlay()
            clearHandleWindows()
            bandLayerView?.let {
                try { wm.removeView(it) } catch (_: Exception) {}
            }
            bandLayerView = null
            barView?.let {
                try { wm.removeView(it) } catch (_: Exception) {}
            }
            barView = null
            barParams = null
            collapsibleButtons.clear()
            isVisible = false
            isPlaying = false
            if (!preserveSavedState) {
                wasPlayingBeforeSensitiveSuspend = false
                persistBarState(open = false, playing = false)
            }
        }
    }

    fun suspendForSensitiveApp() {
        handler.post {
            val wasPlaying = isPlaying
            if (wasPlaying) {
                wasPlayingBeforeSensitiveSuspend = true
            }
            stopPlayingImmediate(persistStop = false)
            stopRecordingOverlay()
            dismissConfirmOverlay()
            dismissRadarPickerOverlay()
            if (isVisible || wasPlaying) {
                isSuspendedForSensitiveApp = true
            }
            barView?.visibility = View.GONE
            bandLayerView?.visibility = View.GONE
            for (entry in handleEntries) {
                entry.view.visibility = View.GONE
            }
        }
    }

    fun restoreAfterSensitiveAppIfVisible() {
        handler.post {
            if (!isSuspendedForSensitiveApp) return@post
            isSuspendedForSensitiveApp = false
            if (isVisible) {
                barView?.visibility = View.VISIBLE
                rebuildTargets()
                updateBarVisualState()
                ClickCertoDiagLog.log("JANELA", "Barra flutuante restaurada fora do app bancário")
                if (wasPlayingBeforeSensitiveSuspend && !isPlaying) {
                    wasPlayingBeforeSensitiveSuspend = false
                    startPlayingInternal()
                }
            }
        }
    }

    fun pauseOnly() {
        handler.post {
            wasPlayingBeforeSensitiveSuspend = false
            stopPlayingImmediate(persistStop = true)
        }
    }

    fun togglePlay() {
        handler.post {
            if (isPlaying) {
                wasPlayingBeforeSensitiveSuspend = false
                ClickCertoDiagLog.log("CLICADOR", "Barra flutuante pausada pelo motorista")
                stopPlayingImmediate(persistStop = true)
                return@post
            }
            startPlayingInternal()
        }
    }

    private fun startPlayingInternal() {
        isSuspendedForSensitiveApp = false
        wasPlayingBeforeSensitiveSuspend = false
        if (!isVisible) {
            if (!Settings.canDrawOverlays(context)) {
                Toast.makeText(context, "Libere a permissão Sobrepor Tela primeiro", Toast.LENGTH_LONG).show()
                return
            }
            loadStepsFromStorage()
            createBandLayer()
            rebuildHandleWindows()
            createFloatingBar()
            isVisible = true
        } else {
            barView?.visibility = View.VISIBLE
            rebuildTargets()
        }
        if (steps.isEmpty()) {
            Toast.makeText(context, "Adicione ao menos 1 clique (+) ou arraste (⤢)", Toast.LENGTH_SHORT).show()
            return
        }
        stopRecordingOverlay()
        currentStepIndex = 0
        completedCycles = 0
        wasTargetActiveInSession = false
        isPlaying = true
        persistBarState(open = true, playing = true)
        ClickCertoDiagLog.log("CLICADOR", "Barra flutuante iniciada (${steps.size} passo(s))")
        onPlayingStateChanged?.invoke(true)
        updateHandlesTouchability()
        updateBarVisualState()
        handler.post(sequenceRunnable)
    }

    private fun stopPlaying() {
        handler.post {
            wasPlayingBeforeSensitiveSuspend = false
            stopPlayingImmediate(persistStop = true)
        }
    }

    private fun stopPlayingImmediate(persistStop: Boolean = false) {
        val wasPlaying = isPlaying
        isPlaying = false
        wasTargetActiveInSession = false
        handler.removeCallbacks(sequenceRunnable)
        if (persistStop) {
            persistBarState(open = isVisible, playing = false)
        }
        if (wasPlaying) {
            onPlayingStateChanged?.invoke(false)
        }
        updateHandlesTouchability()
        updateBarVisualState()
    }

    private fun persistBarState(open: Boolean, playing: Boolean) {
        val cur = RideStorage.loadSettings(context)
        if (cur.floatingBarKeepOpen != open || cur.floatingBarKeepPlaying != playing) {
            RideStorage.saveSettings(
                context,
                cur.copy(floatingBarKeepOpen = open, floatingBarKeepPlaying = playing)
            )
        }
        KeepAliveAutomationService.sync(context)
    }

    fun reloadSteps() {
        handler.post {
            loadStepsFromStorage()
            if (isVisible) {
                rebuildTargets()
            }
        }
    }

    private fun loadStepsFromStorage() {
        val settings = RideStorage.loadSettings(context)
        steps.clear()
        steps.addAll(settings.clickerSteps.ifEmpty { defaultClickerSteps() })
        reindexSteps()
    }

    private fun saveStepsToStorage(showToast: Boolean) {
        val current = RideStorage.loadSettings(context)
        RideStorage.saveSettings(context, current.copy(clickerSteps = steps.toList()))
        if (showToast) {
            Toast.makeText(context, "Posições salvas (${steps.size} passo${if (steps.size == 1) "" else "s"})", Toast.LENGTH_SHORT).show()
        }
    }

    private fun reindexSteps() {
        for (i in steps.indices) {
            steps[i] = steps[i].copy(id = i + 1)
        }
    }

    private fun addTapStep(xRatio: Float = 0.50f, yRatio: Float = 0.45f) {
        val s = RideStorage.loadSettings(context)
        val offset = ((steps.size % 5) * 0.05f)
        steps.add(
            ClickerStep(
                id = steps.size + 1,
                type = ClickerStepType.TAP,
                startXRatio = (xRatio + offset).coerceIn(0.10f, 0.85f),
                startYRatio = (yRatio + offset).coerceIn(0.14f, 0.84f),
                delayMs = s.clickerStepDelayMs,
                durationMs = s.clickerTapDurationMs
            )
        )
        targetsVisible = true
        rebuildTargets()
        updateBarVisualState()
    }

    private fun addSwipeStep(
        sx: Float = 0.46f,
        sy: Float = 0.16f,
        ex: Float = 0.46f,
        ey: Float = 0.56f
    ) {
        val s = RideStorage.loadSettings(context)
        val offset = ((steps.size % 4) * 0.04f)
        steps.add(
            ClickerStep(
                id = steps.size + 1,
                type = ClickerStepType.SWIPE,
                startXRatio = (sx + offset).coerceIn(0.10f, 0.85f),
                startYRatio = sy.coerceIn(0.10f, 0.82f),
                endXRatio = (ex + offset).coerceIn(0.10f, 0.85f),
                endYRatio = ey.coerceIn(0.12f, 0.88f),
                delayMs = s.clickerStepDelayMs,
                durationMs = s.clickerSwipeDurationMs
            )
        )
        targetsVisible = true
        rebuildTargets()
        updateBarVisualState()
    }

    private fun removeLastStep() {
        if (steps.isEmpty()) return
        steps.removeAt(steps.lastIndex)
        reindexSteps()
        rebuildTargets()
    }

    private fun dismissConfirmOverlay() {
        confirmOverlayView?.let {
            try { wm.removeView(it) } catch (_: Exception) {}
        }
        confirmOverlayView = null
    }

    private fun dismissRadarPickerOverlay() {
        radarPickerOverlayView?.let {
            try { wm.removeView(it) } catch (_: Exception) {}
        }
        radarPickerOverlayView = null
    }

    private fun openQuickAddRadarPicker() {
        TabletSplitAccessibilityService.notifyInternalOverlayTouch()
        if (!RadarMonitorController.hasLocationPermission(context)) {
            Toast.makeText(context, "Libere a permissão de Localização na aba Radar", Toast.LENGTH_LONG).show()
            val intent = Intent(context, MainActivity::class.java).apply {
                flags = Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TOP
                putExtra("open_tab", 5)
            }
            try { context.startActivity(intent) } catch (_: Exception) {}
            return
        }
        val loc = RadarMonitorController.getLastKnownLocation(context)
        if (loc == null) {
            Toast.makeText(context, "Sem posição GPS atual. Aguarde o sinal e tente novamente.", Toast.LENGTH_LONG).show()
            return
        }
        dismissRadarPickerOverlay()

        val backdrop = LinearLayout(context).apply {
            orientation = LinearLayout.VERTICAL
            gravity = Gravity.CENTER
            setBackgroundColor(Color.parseColor("#88000000"))
            setPadding((18 * density).toInt(), (18 * density).toInt(), (18 * density).toInt(), (18 * density).toInt())
            setOnClickListener { dismissRadarPickerOverlay() }
        }
        val card = LinearLayout(context).apply {
            orientation = LinearLayout.VERTICAL
            val pad = (16 * density).toInt()
            setPadding(pad, pad, pad, pad)
            background = GradientDrawable().apply {
                shape = GradientDrawable.RECTANGLE
                cornerRadius = 16f * density
                setColor(Color.parseColor("#0F172A"))
                setStroke((1.5f * density).toInt().coerceAtLeast(2), Color.parseColor("#EF4444"))
            }
            setOnClickListener { }
        }
        val tvTitle = TextView(context).apply {
            text = "Cadastrar novo radar aqui"
            setTextColor(Color.WHITE)
            textSize = 15f
            setTypeface(null, Typeface.BOLD)
            gravity = Gravity.CENTER_HORIZONTAL
        }
        val tvSub = TextView(context).apply {
            text = "Selecione o limite de velocidade"
            setTextColor(Color.parseColor("#94A3B8"))
            textSize = 12f
            gravity = Gravity.CENTER_HORIZONTAL
            setPadding(0, (3 * density).toInt(), 0, (12 * density).toInt())
        }
        card.addView(tvTitle)
        card.addView(tvSub)

        val speeds = intArrayOf(40, 50, 60, 70, 80, 90, 100, 110)
        for (rowIdx in 0..1) {
            val row = LinearLayout(context).apply {
                orientation = LinearLayout.HORIZONTAL
                layoutParams = LinearLayout.LayoutParams(
                    LinearLayout.LayoutParams.MATCH_PARENT,
                    LinearLayout.LayoutParams.WRAP_CONTENT
                ).apply {
                    bottomMargin = (8 * density).toInt()
                }
            }
            for (colIdx in 0..3) {
                val limit = speeds[rowIdx * 4 + colIdx]
                val btnSpeed = TextView(context).apply {
                    text = "$limit"
                    textSize = 16f
                    setTextColor(Color.WHITE)
                    setTypeface(null, Typeface.BOLD)
                    gravity = Gravity.CENTER
                    background = GradientDrawable().apply {
                        shape = GradientDrawable.RECTANGLE
                        cornerRadius = 12f * density
                        setColor(Color.parseColor("#1E293B"))
                        setStroke((1.5f * density).toInt().coerceAtLeast(2), Color.parseColor("#EF4444"))
                    }
                    layoutParams = LinearLayout.LayoutParams(0, (46 * density).toInt(), 1f).apply {
                        if (colIdx < 3) rightMargin = (7 * density).toInt()
                    }
                    setOnClickListener {
                        TabletSplitAccessibilityService.notifyInternalOverlayTouch()
                        val bearing = if (loc.hasBearing()) loc.bearing else null
                        FixedRadarManager.addCustomRadar(context, loc.latitude, loc.longitude, limit, bearing)
                        dismissRadarPickerOverlay()
                        ClickCertoDiagLog.log("RADAR", "Radar $limit km/h cadastrado via atalho flutuante")
                        Toast.makeText(context, "Radar de $limit km/h cadastrado aqui!", Toast.LENGTH_SHORT).show()
                    }
                }
                row.addView(btnSpeed)
            }
            card.addView(row)
        }

        val btnCancel = TextView(context).apply {
            text = "Cancelar"
            setTextColor(Color.parseColor("#E2E8F0"))
            textSize = 13f
            setTypeface(null, Typeface.BOLD)
            gravity = Gravity.CENTER
            setPadding(0, (10 * density).toInt(), 0, (10 * density).toInt())
            background = GradientDrawable().apply {
                shape = GradientDrawable.RECTANGLE
                cornerRadius = 10f * density
                setColor(Color.parseColor("#334155"))
            }
            layoutParams = LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT,
                LinearLayout.LayoutParams.WRAP_CONTENT
            ).apply {
                topMargin = (4 * density).toInt()
            }
            setOnClickListener { dismissRadarPickerOverlay() }
        }
        card.addView(btnCancel)

        backdrop.addView(
            card,
            LinearLayout.LayoutParams((300 * density).toInt(), LinearLayout.LayoutParams.WRAP_CONTENT)
        )
        val params = WindowManager.LayoutParams(
            WindowManager.LayoutParams.MATCH_PARENT,
            WindowManager.LayoutParams.MATCH_PARENT,
            WindowManager.LayoutParams.TYPE_APPLICATION_OVERLAY,
            WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE or WindowManager.LayoutParams.FLAG_LAYOUT_IN_SCREEN,
            PixelFormat.TRANSLUCENT
        ).apply {
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.P) {
                layoutInDisplayCutoutMode = WindowManager.LayoutParams.LAYOUT_IN_DISPLAY_CUTOUT_MODE_SHORT_EDGES
            }
        }
        try {
            wm.addView(backdrop, params)
            radarPickerOverlayView = backdrop
        } catch (_: Exception) {
            Toast.makeText(context, "Não foi possível abrir atalho de radar", Toast.LENGTH_SHORT).show()
        }
    }

    private inner class RadarShortcutView(ctx: Context) : View(ctx) {
        private val ringPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            style = Paint.Style.STROKE
            color = Color.parseColor("#EF4444")
        }
        private val bgPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            style = Paint.Style.FILL
            color = Color.parseColor("#1E293B")
        }
        private val plusPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            style = Paint.Style.STROKE
            color = Color.WHITE
            strokeCap = Paint.Cap.ROUND
        }
        private val wavePaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            style = Paint.Style.STROKE
            color = Color.parseColor("#FCA5A5")
            strokeCap = Paint.Cap.ROUND
        }

        override fun onDraw(canvas: Canvas) {
            super.onDraw(canvas)
            val cx = width / 2f
            val cy = height / 2f + 1.5f * density
            val r = 11.5f * density
            ringPaint.strokeWidth = 2.6f * density
            plusPaint.strokeWidth = 2.5f * density
            wavePaint.strokeWidth = 1.6f * density

            // Pequenas ondas de radar acima do círculo
            val w1 = android.graphics.RectF(cx - 8f * density, cy - r - 6.5f * density, cx + 8f * density, cy - r + 4.5f * density)
            canvas.drawArc(w1, 215f, 110f, false, wavePaint)

            // Círculo estilo placa de radar com "+"
            canvas.drawCircle(cx, cy, r, bgPaint)
            canvas.drawCircle(cx, cy, r, ringPaint)

            val arm = 4.6f * density
            canvas.drawLine(cx - arm, cy, cx + arm, cy, plusPaint)
            canvas.drawLine(cx, cy - arm, cx, cy + arm, plusPaint)
        }
    }

    private fun confirmRemoveLastStep() {
        if (steps.isEmpty()) {
            Toast.makeText(context, "Nenhum alvo para remover", Toast.LENGTH_SHORT).show()
            return
        }
        dismissConfirmOverlay()
        val lastNumber = steps.size
        val backdrop = LinearLayout(context).apply {
            orientation = LinearLayout.VERTICAL
            gravity = Gravity.CENTER
            setBackgroundColor(Color.parseColor("#88000000"))
            setPadding((20 * density).toInt(), (20 * density).toInt(), (20 * density).toInt(), (20 * density).toInt())
            setOnClickListener { dismissConfirmOverlay() }
        }
        val card = LinearLayout(context).apply {
            orientation = LinearLayout.VERTICAL
            val pad = (18 * density).toInt()
            setPadding(pad, pad, pad, pad)
            background = GradientDrawable().apply {
                shape = GradientDrawable.RECTANGLE
                cornerRadius = 16f * density
                setColor(Color.parseColor("#0F172A"))
                setStroke((1.5f * density).toInt().coerceAtLeast(2), Color.parseColor("#334155"))
            }
            setOnClickListener { }
        }
        val tvTitle = TextView(context).apply {
            text = "Remover alvo"
            setTextColor(Color.WHITE)
            textSize = 15f
            setTypeface(null, Typeface.BOLD)
        }
        val tvMsg = TextView(context).apply {
            text = "Deseja remover o último alvo (#$lastNumber)?"
            setTextColor(Color.parseColor("#CBD5E1"))
            textSize = 13f
            setPadding(0, (8 * density).toInt(), 0, (14 * density).toInt())
        }
        val btnRow = LinearLayout(context).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.END
        }
        val btnCancel = TextView(context).apply {
            text = "Cancelar"
            setTextColor(Color.parseColor("#E2E8F0"))
            textSize = 13f
            setTypeface(null, Typeface.BOLD)
            setPadding((14 * density).toInt(), (9 * density).toInt(), (14 * density).toInt(), (9 * density).toInt())
            background = GradientDrawable().apply {
                shape = GradientDrawable.RECTANGLE
                cornerRadius = 10f * density
                setColor(Color.parseColor("#1E293B"))
            }
            setOnClickListener { dismissConfirmOverlay() }
        }
        val spacer = View(context).apply {
            layoutParams = LinearLayout.LayoutParams((10 * density).toInt(), 1)
        }
        val btnConfirm = TextView(context).apply {
            text = "Remover"
            setTextColor(Color.WHITE)
            textSize = 13f
            setTypeface(null, Typeface.BOLD)
            setPadding((14 * density).toInt(), (9 * density).toInt(), (14 * density).toInt(), (9 * density).toInt())
            background = GradientDrawable().apply {
                shape = GradientDrawable.RECTANGLE
                cornerRadius = 10f * density
                setColor(Color.parseColor("#E11D48"))
            }
            setOnClickListener {
                dismissConfirmOverlay()
                removeLastStep()
            }
        }
        btnRow.addView(btnCancel)
        btnRow.addView(spacer)
        btnRow.addView(btnConfirm)
        card.addView(tvTitle)
        card.addView(tvMsg)
        card.addView(btnRow)
        backdrop.addView(
            card,
            LinearLayout.LayoutParams((290 * density).toInt(), LinearLayout.LayoutParams.WRAP_CONTENT)
        )
        val params = WindowManager.LayoutParams(
            WindowManager.LayoutParams.MATCH_PARENT,
            WindowManager.LayoutParams.MATCH_PARENT,
            WindowManager.LayoutParams.TYPE_APPLICATION_OVERLAY,
            WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE or WindowManager.LayoutParams.FLAG_LAYOUT_IN_SCREEN,
            PixelFormat.TRANSLUCENT
        ).apply {
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.P) {
                layoutInDisplayCutoutMode = WindowManager.LayoutParams.LAYOUT_IN_DISPLAY_CUTOUT_MODE_SHORT_EDGES
            }
        }
        try {
            wm.addView(backdrop, params)
            confirmOverlayView = backdrop
        } catch (_: Exception) {
            Toast.makeText(context, "Não foi possível abrir confirmação", Toast.LENGTH_SHORT).show()
        }
    }

    @SuppressLint("ClickableViewAccessibility")
    private fun startRecordingOverlay() {
        stopPlayingImmediate()
        if (isRecording) {
            stopRecordingOverlay()
            return
        }
        isRecording = true
        updateBarVisualState()
        Toast.makeText(context, "Toque ou arraste na tela para gravar o alvo", Toast.LENGTH_SHORT).show()

        var downX = 0f
        var downY = 0f
        val (screenW, screenH) = getScreenDimensions()
        val capture = View(context).apply {
            setBackgroundColor(Color.parseColor("#22059669"))
            setOnTouchListener { _, event ->
                when (event.actionMasked) {
                    MotionEvent.ACTION_DOWN -> {
                        downX = event.rawX
                        downY = event.rawY
                        true
                    }
                    MotionEvent.ACTION_UP -> {
                        val upX = event.rawX
                        val upY = event.rawY
                        val dist = hypot(upX - downX, upY - downY)
                        val sx = (downX / screenW).coerceIn(0.05f, 0.95f)
                        val sy = (downY / screenH).coerceIn(0.08f, 0.90f)
                        if (dist > 36 * density) {
                            val ex = (upX / screenW).coerceIn(0.05f, 0.95f)
                            val ey = (upY / screenH).coerceIn(0.08f, 0.90f)
                            addSwipeStep(sx, sy, ex, ey)
                            Toast.makeText(context, "Arraste gravado!", Toast.LENGTH_SHORT).show()
                        } else {
                            addTapStep(sx, sy)
                            Toast.makeText(context, "Clique gravado!", Toast.LENGTH_SHORT).show()
                        }
                        stopRecordingOverlay()
                        true
                    }
                    MotionEvent.ACTION_CANCEL -> {
                        stopRecordingOverlay()
                        true
                    }
                    else -> true
                }
            }
        }
        val params = WindowManager.LayoutParams(
            WindowManager.LayoutParams.MATCH_PARENT,
            WindowManager.LayoutParams.MATCH_PARENT,
            WindowManager.LayoutParams.TYPE_APPLICATION_OVERLAY,
            WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE or WindowManager.LayoutParams.FLAG_LAYOUT_IN_SCREEN,
            PixelFormat.TRANSLUCENT
        ).apply {
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.P) {
                layoutInDisplayCutoutMode = WindowManager.LayoutParams.LAYOUT_IN_DISPLAY_CUTOUT_MODE_SHORT_EDGES
            }
        }
        try {
            wm.addView(capture, params)
            recordOverlayView = capture
        } catch (_: Exception) {
            isRecording = false
            updateBarVisualState()
        }
    }

    private fun stopRecordingOverlay() {
        recordOverlayView?.let {
            try { wm.removeView(it) } catch (_: Exception) {}
        }
        recordOverlayView = null
        isRecording = false
        updateBarVisualState()
    }

    private fun createBandLayer() {
        val layer = SwipeBandCanvasView(context)
        val params = WindowManager.LayoutParams(
            WindowManager.LayoutParams.MATCH_PARENT,
            WindowManager.LayoutParams.MATCH_PARENT,
            WindowManager.LayoutParams.TYPE_APPLICATION_OVERLAY,
            WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE or
                WindowManager.LayoutParams.FLAG_NOT_TOUCHABLE or
                WindowManager.LayoutParams.FLAG_LAYOUT_IN_SCREEN,
            PixelFormat.TRANSLUCENT
        ).apply {
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.P) {
                layoutInDisplayCutoutMode = WindowManager.LayoutParams.LAYOUT_IN_DISPLAY_CUTOUT_MODE_SHORT_EDGES
            }
        }
        bandLayerView = layer
        try {
            wm.addView(layer, params)
        } catch (_: Exception) {
        }
    }

    private fun rebuildTargets() {
        bandLayerView?.visibility = if (targetsVisible) View.VISIBLE else View.GONE
        bandLayerView?.invalidate()
        rebuildHandleWindows()
        // Mantém a barra sempre acima dos círculos de alvo
        bringBarToFront()
    }

    private fun clearHandleWindows() {
        for (entry in handleEntries) {
            try { wm.removeView(entry.view) } catch (_: Exception) {}
        }
        handleEntries.clear()
    }

    private fun rebuildHandleWindows() {
        clearHandleWindows()
        if (!targetsVisible) return
        val (screenW, screenH) = getScreenDimensions()
        val size = handleSizePx
        val half = size / 2
        val baseFlags = WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE or
            WindowManager.LayoutParams.FLAG_LAYOUT_IN_SCREEN
        val flags = if (isPlaying) {
            baseFlags or WindowManager.LayoutParams.FLAG_NOT_TOUCHABLE
        } else {
            baseFlags
        }

        for (i in steps.indices) {
            val step = steps[i]
            if (step.type == ClickerStepType.SWIPE) {
                addSingleHandle(i, isEndHandle = true, label = step.id.toString(), xRatio = step.endXRatio, yRatio = step.endYRatio, dmWidth = screenW, dmHeight = screenH, size = size, half = half, flags = flags)
            }
            addSingleHandle(i, isEndHandle = false, label = step.id.toString(), xRatio = step.startXRatio, yRatio = step.startYRatio, dmWidth = screenW, dmHeight = screenH, size = size, half = half, flags = flags)
        }
    }

    private fun addSingleHandle(
        stepIndex: Int,
        isEndHandle: Boolean,
        label: String,
        xRatio: Float,
        yRatio: Float,
        dmWidth: Int,
        dmHeight: Int,
        size: Int,
        half: Int,
        flags: Int
    ) {
        val params = WindowManager.LayoutParams(
            size,
            size,
            WindowManager.LayoutParams.TYPE_APPLICATION_OVERLAY,
            flags,
            PixelFormat.TRANSLUCENT
        ).apply {
            gravity = Gravity.TOP or Gravity.START
            x = (xRatio * dmWidth - half).toInt().coerceIn(0, (dmWidth - size).coerceAtLeast(0))
            y = (yRatio * dmHeight - half).toInt().coerceIn(0, (dmHeight - size).coerceAtLeast(0))
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.P) {
                layoutInDisplayCutoutMode = WindowManager.LayoutParams.LAYOUT_IN_DISPLAY_CUTOUT_MODE_SHORT_EDGES
            }
        }

        val view = TargetHandleView(context, label, stepIndex, isEndHandle, params)
        try {
            wm.addView(view, params)
            handleEntries.add(HandleEntry(view, params))
        } catch (_: Exception) {
        }
    }

    private fun updateHandlesTouchability() {
        bandLayerView?.visibility = if (targetsVisible) View.VISIBLE else View.GONE
        bandLayerView?.invalidate()
        val baseFlags = WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE or
            WindowManager.LayoutParams.FLAG_LAYOUT_IN_SCREEN
        val nextFlags = if (isPlaying || !targetsVisible) {
            baseFlags or WindowManager.LayoutParams.FLAG_NOT_TOUCHABLE
        } else {
            baseFlags
        }
        for (entry in handleEntries) {
            entry.view.visibility = if (targetsVisible) View.VISIBLE else View.GONE
            if (entry.params.flags != nextFlags) {
                entry.params.flags = nextFlags
                try {
                    wm.updateViewLayout(entry.view, entry.params)
                } catch (_: Exception) {
                }
            }
        }
    }

    private fun bringBarToFront() {
        val bar = barView ?: return
        val params = barParams ?: return
        try {
            wm.removeView(bar)
            wm.addView(bar, params)
        } catch (_: Exception) {
        }
    }

    @SuppressLint("ClickableViewAccessibility")
    private fun createFloatingBar() {
        val (screenW, screenH) = getScreenDimensions()
        val params = WindowManager.LayoutParams(
            WindowManager.LayoutParams.WRAP_CONTENT,
            WindowManager.LayoutParams.WRAP_CONTENT,
            WindowManager.LayoutParams.TYPE_APPLICATION_OVERLAY,
            WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE or WindowManager.LayoutParams.FLAG_LAYOUT_IN_SCREEN,
            PixelFormat.TRANSLUCENT
        ).apply {
            gravity = Gravity.TOP or Gravity.START
            x = (screenW - (54 * density).toInt()).coerceAtLeast(0)
            y = (screenH * 0.22f).toInt()
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.P) {
                layoutInDisplayCutoutMode = WindowManager.LayoutParams.LAYOUT_IN_DISPLAY_CUTOUT_MODE_SHORT_EDGES
            }
        }

        val bar = DraggableBarLayout(context, params).apply {
            orientation = LinearLayout.VERTICAL
            gravity = Gravity.CENTER_HORIZONTAL
            setPadding((5 * density).toInt(), (8 * density).toInt(), (5 * density).toInt(), (8 * density).toInt())
            background = GradientDrawable().apply {
                shape = GradientDrawable.RECTANGLE
                cornerRadius = 22f * density
                setColor(Color.parseColor("#CC111827"))
                setStroke((1 * density).toInt().coerceAtLeast(1), Color.parseColor("#475569"))
            }
        }

        fun makeBtn(symbol: String, colorHex: String, sizeSp: Float = 18f, desc: String, onClick: () -> Unit): TextView {
            return TextView(context).apply {
                text = symbol
                textSize = sizeSp
                gravity = Gravity.CENTER
                contentDescription = desc
                typeface = Typeface.create(Typeface.DEFAULT, Typeface.BOLD)
                setTextColor(Color.parseColor(colorHex))
                val size = (38 * density).toInt()
                layoutParams = LinearLayout.LayoutParams(size, size).apply {
                    topMargin = (2 * density).toInt()
                }
                setOnClickListener { onClick() }
            }
        }

        val btnPlay = makeBtn("▶", "#22C55E", 20f, "Iniciar ou pausar") { togglePlay() }
        playButton = btnPlay
        bar.addView(btnPlay)

        val btnAddRadar = RadarShortcutView(context).apply {
            contentDescription = "Cadastrar novo radar"
            val size = (38 * density).toInt()
            layoutParams = LinearLayout.LayoutParams(size, size).apply {
                topMargin = (2 * density).toInt()
            }
            setOnClickListener { openQuickAddRadarPicker() }
        }
        bar.addView(btnAddRadar)

        val btnRecord = makeBtn("◎", "#FFFFFF", 19f, "Gravar alvo na tela") { startRecordingOverlay() }
        recordButton = btnRecord
        bar.addView(btnRecord)
        collapsibleButtons.add(btnRecord)

        val btnAddTap = makeBtn("+", "#FFFFFF", 22f, "Adicionar clique") { addTapStep() }
        bar.addView(btnAddTap)
        collapsibleButtons.add(btnAddTap)

        val btnAddSwipe = makeBtn("⤢", "#FFFFFF", 18f, "Adicionar arraste") { addSwipeStep() }
        bar.addView(btnAddSwipe)
        collapsibleButtons.add(btnAddSwipe)

        val btnRemove = makeBtn("−", "#FFFFFF", 22f, "Remover último alvo") { confirmRemoveLastStep() }
        bar.addView(btnRemove)
        collapsibleButtons.add(btnRemove)

        val btnSave = makeBtn("💾", "#FFFFFF", 16f, "Salvar posições") { saveStepsToStorage(showToast = true) }
        bar.addView(btnSave)
        collapsibleButtons.add(btnSave)

        val btnSettings = makeBtn("⚙", "#FFFFFF", 18f, "Configurar parâmetros") {
            val intent = Intent(context, MainActivity::class.java).apply {
                flags = Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TOP
                putExtra("open_tab", 2)
            }
            context.startActivity(intent)
        }
        bar.addView(btnSettings)
        collapsibleButtons.add(btnSettings)

        val btnEye = makeBtn("👁", "#FFFFFF", 16f, "Mostrar ou ocultar alvos") {
            targetsVisible = !targetsVisible
            rebuildTargets()
            updateBarVisualState()
        }
        eyeButton = btnEye
        bar.addView(btnEye)
        collapsibleButtons.add(btnEye)

        val btnClose = makeBtn("✕", "#CBD5E1", 17f, "Fechar barra e desativar clicador") {
            hide()
            onCloseAndDisableClicker?.invoke()
            ClickCertoDiagLog.log("CLICADOR", "Barra flutuante fechada pelo botão X")
        }
        bar.addView(btnClose)
        collapsibleButtons.add(btnClose)

        val btnCollapse = makeBtn("⌃", "#FFFFFF", 18f, "Recolher ou expandir barra") {
            isCollapsed = !isCollapsed
            collapsibleButtons.forEach { it.visibility = if (isCollapsed) View.GONE else View.VISIBLE }
            updateBarVisualState()
        }
        collapseButton = btnCollapse
        bar.addView(btnCollapse)

        barView = bar
        barParams = params
        try {
            wm.addView(bar, params)
        } catch (_: Exception) {
        }
    }

    private fun updateBarVisualState() {
        playButton?.text = if (isPlaying) "⏸" else "▶"
        playButton?.setTextColor(Color.parseColor(if (isPlaying) "#FBBF24" else "#22C55E"))
        recordButton?.setTextColor(Color.parseColor(if (isRecording) "#EF4444" else "#FFFFFF"))
        eyeButton?.setTextColor(Color.parseColor(if (targetsVisible) "#FFFFFF" else "#64748B"))
        collapseButton?.text = if (isCollapsed) "⌄" else "⌃"
    }

    /**
     * Barra vertical arrastável: cliques curtos acionam os botões e
     * arrastes (> 10dp) movem a barra para qualquer lado da tela.
     */
    private inner class DraggableBarLayout(
        ctx: Context,
        private val params: WindowManager.LayoutParams
    ) : LinearLayout(ctx) {
        private var dragStartX = 0
        private var dragStartY = 0
        private var touchStartX = 0f
        private var touchStartY = 0f
        private var isDragging = false

        override fun onInterceptTouchEvent(ev: MotionEvent): Boolean {
            when (ev.actionMasked) {
                MotionEvent.ACTION_DOWN -> {
                    TabletSplitAccessibilityService.notifyInternalOverlayTouch()
                    dragStartX = params.x
                    dragStartY = params.y
                    touchStartX = ev.rawX
                    touchStartY = ev.rawY
                    isDragging = false
                }
                MotionEvent.ACTION_MOVE -> {
                    val dx = ev.rawX - touchStartX
                    val dy = ev.rawY - touchStartY
                    if (hypot(dx, dy) > 10f * density) {
                        isDragging = true
                        return true
                    }
                }
            }
            return super.onInterceptTouchEvent(ev)
        }

        @SuppressLint("ClickableViewAccessibility")
        override fun onTouchEvent(event: MotionEvent): Boolean {
            val (screenW, screenH) = getScreenDimensions()
            when (event.actionMasked) {
                MotionEvent.ACTION_MOVE -> {
                    if (isDragging) {
                        val dx = (event.rawX - touchStartX).toInt()
                        val dy = (event.rawY - touchStartY).toInt()
                        params.x = (dragStartX + dx).coerceIn(0, (screenW - width).coerceAtLeast(0))
                        params.y = (dragStartY + dy).coerceIn(0, (screenH - height).coerceAtLeast(0))
                        try { wm.updateViewLayout(this, params) } catch (_: Exception) {}
                        return true
                    }
                }
                MotionEvent.ACTION_UP, MotionEvent.ACTION_CANCEL -> {
                    if (isDragging) {
                        isDragging = false
                        return true
                    }
                }
            }
            return super.onTouchEvent(event)
        }
    }

    /**
     * Camada transparente não-tocável com as faixas verdes semitransparentes
     * e setas indicando a direção do arraste (ex.: 1 → 1).
     */
    private inner class SwipeBandCanvasView(ctx: Context) : View(ctx) {
        private val bandPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            color = Color.parseColor("#554ADE80")
            style = Paint.Style.STROKE
            strokeCap = Paint.Cap.ROUND
        }
        private val arrowPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            color = Color.parseColor("#052E16")
            style = Paint.Style.FILL
        }

        override fun onDraw(canvas: Canvas) {
            super.onDraw(canvas)
            val w = width.toFloat().coerceAtLeast(1f)
            val h = height.toFloat().coerceAtLeast(1f)
            val radius = 21f * density
            bandPaint.strokeWidth = radius * 2.05f

            for (step in steps) {
                if (step.type != ClickerStepType.SWIPE) continue
                val sx = step.startXRatio * w
                val sy = step.startYRatio * h
                val ex = step.endXRatio * w
                val ey = step.endYRatio * h
                val dist = hypot(ex - sx, ey - sy)
                if (dist > radius * 1.2f) {
                    canvas.drawLine(sx, sy, ex, ey, bandPaint)
                    // Ambas as setas apontam na direção do arraste (início → fim), igual à foto
                    drawDirectionArrow(canvas, sx, sy, ex, ey, radius + 6f * density)
                    if (dist > radius * 3.1f) {
                        drawDirectionArrow(canvas, ex, ey, sx, sy, radius + 6f * density, flip = true)
                    }
                }
            }
        }

        private fun drawDirectionArrow(
            canvas: Canvas,
            fx: Float,
            fy: Float,
            tx: Float,
            ty: Float,
            offset: Float,
            flip: Boolean = false
        ) {
            val posAngle = atan2((ty - fy).toDouble(), (tx - fx).toDouble())
            val dirAngle = if (flip) posAngle + Math.PI else posAngle
            val ax = fx + (cos(posAngle) * offset).toFloat()
            val ay = fy + (sin(posAngle) * offset).toFloat()
            val size = 5.5f * density
            val p = Path().apply {
                moveTo(ax + (cos(dirAngle) * size).toFloat(), ay + (sin(dirAngle) * size).toFloat())
                lineTo(ax + (cos(dirAngle + 2.3) * size).toFloat(), ay + (sin(dirAngle + 2.3) * size).toFloat())
                lineTo(ax + (cos(dirAngle - 2.3) * size).toFloat(), ay + (sin(dirAngle - 2.3) * size).toFloat())
                close()
            }
            canvas.drawPath(p, arrowPaint)
        }
    }

    /**
     * Círculo verde numerado individual e arrastável (1, 2, 3...).
     * Como é uma janela compacta, o restante da tela continua 100% clicável.
     */
    private inner class TargetHandleView(
        ctx: Context,
        private val label: String,
        private val stepIndex: Int,
        private val isEndHandle: Boolean,
        private val params: WindowManager.LayoutParams
    ) : View(ctx) {
        private val circleFillPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            color = Color.parseColor("#9922C55E")
            style = Paint.Style.FILL
        }
        private val circleStrokePaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            color = Color.parseColor("#16A34A")
            style = Paint.Style.STROKE
            strokeWidth = 2.5f * density
        }
        private val crossPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            color = Color.parseColor("#15803D")
            style = Paint.Style.STROKE
            strokeWidth = 1.4f * density
        }
        private val numPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            color = Color.parseColor("#052E16")
            textAlign = Paint.Align.CENTER
            typeface = Typeface.create(Typeface.DEFAULT, Typeface.BOLD)
            textSize = 16f * density
        }

        private var dragStartX = 0
        private var dragStartY = 0
        private var touchStartX = 0f
        private var touchStartY = 0f

        override fun onDraw(canvas: Canvas) {
            super.onDraw(canvas)
            val cx = width / 2f
            val cy = height / 2f
            val r = (minOf(width, height) / 2f) - 2f * density
            canvas.drawCircle(cx, cy, r, circleFillPaint)
            canvas.drawCircle(cx, cy, r, circleStrokePaint)
            canvas.drawLine(cx - r, cy, cx + r, cy, crossPaint)
            canvas.drawLine(cx, cy - r, cx, cy + r, crossPaint)
            val yOffset = (numPaint.descent() + numPaint.ascent()) / 2f
            canvas.drawText(label, cx, cy - yOffset, numPaint)
        }

        @SuppressLint("ClickableViewAccessibility")
        override fun onTouchEvent(event: MotionEvent): Boolean {
            if (isPlaying || !targetsVisible) return false
            val (screenW, screenH) = getScreenDimensions()
            val size = handleSizePx
            val half = size / 2f
            when (event.actionMasked) {
                MotionEvent.ACTION_DOWN -> {
                    TabletSplitAccessibilityService.notifyInternalOverlayTouch()
                    dragStartX = params.x
                    dragStartY = params.y
                    touchStartX = event.rawX
                    touchStartY = event.rawY
                    return true
                }
                MotionEvent.ACTION_MOVE -> {
                    val dx = (event.rawX - touchStartX).toInt()
                    val dy = (event.rawY - touchStartY).toInt()
                    params.x = (dragStartX + dx).coerceIn(0, (screenW - size).coerceAtLeast(0))
                    params.y = (dragStartY + dy).coerceIn(0, (screenH - size).coerceAtLeast(0))
                    try { wm.updateViewLayout(this, params) } catch (_: Exception) {}

                    if (stepIndex in steps.indices) {
                        val nx = ((params.x + half) / screenW.toFloat()).coerceIn(0.05f, 0.95f)
                        val ny = ((params.y + half) / screenH.toFloat()).coerceIn(0.06f, 0.92f)
                        val cur = steps[stepIndex]
                        steps[stepIndex] = if (isEndHandle) {
                            cur.copy(endXRatio = nx, endYRatio = ny)
                        } else {
                            cur.copy(startXRatio = nx, startYRatio = ny)
                        }
                        bandLayerView?.invalidate()
                    }
                    return true
                }
                MotionEvent.ACTION_UP, MotionEvent.ACTION_CANCEL -> {
                    saveStepsToStorage(showToast = false)
                    return true
                }
            }
            return false
        }
    }
}
