package com.rotalucro.app

import android.app.Activity
import android.app.Notification
import android.app.Service
import android.content.Context
import android.content.Intent
import android.content.pm.ServiceInfo
import android.graphics.Bitmap
import android.graphics.PixelFormat
import android.hardware.display.DisplayManager
import android.hardware.display.VirtualDisplay
import android.media.ImageReader
import android.media.projection.MediaProjection
import android.media.projection.MediaProjectionManager
import android.os.Build
import android.os.Handler
import android.os.HandlerThread
import android.os.IBinder
import android.os.Looper
import android.os.PowerManager
import android.os.SystemClock
import android.util.DisplayMetrics
import android.view.WindowManager
import androidx.core.content.ContextCompat
import kotlin.math.roundToInt

/**
 * Serviço em primeiro plano responsável pela captura de tela sob demanda via MediaProjection
 * para o fallback OCR da 99.
 *
 * Requisitos Android 10-14 atendidos:
 * - Chama startForeground com FOREGROUND_SERVICE_TYPE_MEDIA_PROJECTION ANTES de getMediaProjection().
 * - Registra MediaProjection.Callback ANTES de createVirtualDisplay().
 * - Captura frames apenas sob demanda (sem loop contínuo, economizando bateria).
 * - Fecha todo Image em finally e recicla Bitmaps auxiliares com rowStride padding.
 * - Suspende captura imediatamente quando a tela está apagada ou app sensível está ativo.
 */
class ScreenCaptureOcrService : Service() {

    data class CapturedFrame(
        val bitmap: Bitmap,
        val screenWidth: Int,
        val screenHeight: Int
    )

    companion object {
        const val ACTION_START = "com.rotalucro.app.action.OCR_CAPTURE_START"
        const val ACTION_STOP = "com.rotalucro.app.action.OCR_CAPTURE_STOP"
        const val EXTRA_RESULT_CODE = "ocr_result_code"
        const val EXTRA_RESULT_DATA = "ocr_result_data"

        private const val MAX_CAPTURE_EDGE_PX = 1600
        private const val MIN_CAPTURE_INTERVAL_MS = 1_100L

        @Volatile
        var isCaptureActive: Boolean = false
            private set

        @Volatile
        var lastCaptureError: String? = null
            private set

        @Volatile
        var lastCaptureTimestampMs: Long = 0L
            private set

        @Volatile
        var lastFrameSize: String = "—"
            private set

        @Volatile
        var lastStartState: String = "Inativo (aguardando autorização)"
            private set

        @Volatile
        private var stateListener: ((active: Boolean, status: String) -> Unit)? = null

        private val mainUiHandler = Handler(Looper.getMainLooper())

        fun setStateListener(listener: ((active: Boolean, status: String) -> Unit)?) {
            stateListener = listener
        }

        private fun notifyStateChanged(active: Boolean, status: String) {
            lastStartState = status
            val cb = stateListener ?: return
            mainUiHandler.post { cb.invoke(active, status) }
        }

        @Volatile
        private var currentInstance: ScreenCaptureOcrService? = null

        @Volatile
        private var sensitivePaused: Boolean = false

        fun start(context: Context, resultCode: Int, data: Intent) {
            val appCtx = context.applicationContext
            val intent = Intent(appCtx, ScreenCaptureOcrService::class.java).apply {
                action = ACTION_START
                putExtra(EXTRA_RESULT_CODE, resultCode)
                putExtra(EXTRA_RESULT_DATA, data)
            }
            sensitivePaused = false
            lastCaptureError = null
            notifyStateChanged(false, "Iniciando captura MediaProjection...")
            ClickCertoDiagLog.log("OCR", "Solicitação de início do ScreenCaptureOcrService recebida (resultCode=$resultCode)")
            try {
                ContextCompat.startForegroundService(appCtx, intent)
            } catch (t: Throwable) {
                lastCaptureError = "Falha ao iniciar serviço OCR: ${t.javaClass.simpleName}: ${t.message?.take(60).orEmpty()}"
                notifyStateChanged(false, lastCaptureError!!)
                ClickCertoDiagLog.log("OCR", lastCaptureError!!)
            }
        }

        fun stop(context: Context) {
            val appCtx = context.applicationContext
            sensitivePaused = false
            try {
                val intent = Intent(appCtx, ScreenCaptureOcrService::class.java).apply {
                    action = ACTION_STOP
                }
                appCtx.startService(intent)
            } catch (_: Throwable) {
                try {
                    appCtx.stopService(Intent(appCtx, ScreenCaptureOcrService::class.java))
                } catch (_: Throwable) {
                }
            }
        }

        fun setSensitivePaused(paused: Boolean) {
            sensitivePaused = paused
        }

        /**
         * Solicita um único frame real da tela para OCR fallback.
         * Retorna true se a requisição foi aceita (callback será invocado),
         * ou false se inativo, pausado por segurança bancária ou em cooldown de bateria.
         */
        fun requestCaptureFrame(
            bypassCooldown: Boolean = false,
            onResult: (CapturedFrame?) -> Unit
        ): Boolean {
            if (sensitivePaused) {
                ClickCertoDiagLog.logThrottled(
                    key = "ocr_req_paused",
                    tag = "OCR",
                    message = "Captura OCR recusada: pausa de segurança ativa",
                    minIntervalMs = 5_000L
                )
                return false
            }
            val instance = currentInstance
            if (instance == null) {
                ClickCertoDiagLog.logThrottled(
                    key = "ocr_req_noinst",
                    tag = "OCR",
                    message = "Captura OCR recusada: ScreenCaptureOcrService não instanciado",
                    minIntervalMs = 5_000L
                )
                return false
            }
            if (!isCaptureActive) {
                val errDetail = lastCaptureError?.let { " ($it)" }.orEmpty()
                ClickCertoDiagLog.logThrottled(
                    key = "ocr_req_inactive",
                    tag = "OCR",
                    message = "Captura OCR recusada: captura inativa$errDetail",
                    minIntervalMs = 5_000L
                )
                return false
            }
            return instance.captureLatestFrameAsync(bypassCooldown = bypassCooldown, onResult = onResult)
        }
    }

    private val captureLock = Any()
    private var handlerThread: HandlerThread? = null
    private var captureHandler: Handler? = null
    private var mediaProjection: MediaProjection? = null
    private var virtualDisplay: VirtualDisplay? = null
    private var imageReader: ImageReader? = null
    private var captureWidth: Int = 0
    private var captureHeight: Int = 0
    private var realScreenWidth: Int = 0
    private var realScreenHeight: Int = 0
    @Volatile
    private var lastFrameAttemptMs: Long = 0L

    private val projectionCallback = object : MediaProjection.Callback() {
        override fun onStop() {
            lastCaptureError = "MediaProjection encerrado pelo sistema (onStop)"
            ClickCertoDiagLog.log("OCR", lastCaptureError!!)
            releaseProjectionResources()
            notifyStateChanged(false, lastCaptureError!!)
            stopForegroundAndSelf()
        }
    }

    override fun onBind(intent: Intent?): IBinder? = null

    override fun onCreate() {
        super.onCreate()
        currentInstance = this
        ensureBackgroundThread()
    }

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        val action = intent?.action
        // Trata ACTION_STOP ANTES de promoteToForeground(mediaProjection) para evitar SecurityException no Android 14
        if (action == ACTION_STOP) {
            ClickCertoDiagLog.log("OCR", "Captura OCR encerrada pelo usuário")
            lastCaptureError = null
            releaseProjectionResources()
            notifyStateChanged(false, "Inativo (encerrado pelo usuário)")
            stopForegroundAndSelf()
            return START_NOT_STICKY
        }

        val notif = buildNotification("Fallback OCR pronto (Uber, 99 e InDrive, sem bancos).")
        if (!promoteToForeground(notif)) {
            lastCaptureError = "Falha ao promover serviço MediaProjection para foreground"
            ClickCertoDiagLog.log("OCR", lastCaptureError!!)
            notifyStateChanged(false, lastCaptureError!!)
            stopForegroundAndSelf()
            return START_NOT_STICKY
        }

        val resultCode = intent?.getIntExtra(EXTRA_RESULT_CODE, Activity.RESULT_CANCELED)
            ?: Activity.RESULT_CANCELED
        val resultData: Intent? = if (intent != null) {
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
                intent.getParcelableExtra(EXTRA_RESULT_DATA, Intent::class.java)
            } else {
                @Suppress("DEPRECATION")
                intent.getParcelableExtra(EXTRA_RESULT_DATA)
            }
        } else {
            null
        }

        if (resultCode != Activity.RESULT_OK || resultData == null) {
            lastCaptureError = "Permissão de captura de tela não concedida (resultCode=$resultCode, data=${resultData != null})"
            ClickCertoDiagLog.log("OCR", lastCaptureError!!)
            releaseProjectionResources()
            notifyStateChanged(false, lastCaptureError!!)
            stopForegroundAndSelf()
            return START_NOT_STICKY
        }

        val started = setupMediaProjection(resultCode, resultData)
        if (!started) {
            val err = lastCaptureError ?: "Falha desconhecida ao iniciar MediaProjection"
            releaseProjectionResources()
            notifyStateChanged(false, err)
            stopForegroundAndSelf()
            return START_NOT_STICKY
        }
        notifyStateChanged(true, "Ativo ($lastFrameSize)")
        return START_NOT_STICKY
    }

    private fun promoteToForeground(notification: Notification): Boolean {
        return try {
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
                startForeground(
                    RideNotificationHelper.OCR_CAPTURE_NOTIFICATION_ID,
                    notification,
                    ServiceInfo.FOREGROUND_SERVICE_TYPE_MEDIA_PROJECTION
                )
            } else {
                startForeground(RideNotificationHelper.OCR_CAPTURE_NOTIFICATION_ID, notification)
            }
            true
        } catch (t: Throwable) {
            ClickCertoDiagLog.log("OCR", "Erro startForeground(mediaProjection): ${t.javaClass.simpleName}: ${t.message?.take(60).orEmpty()}")
            false
        }
    }

    private fun ensureBackgroundThread(): Handler {
        val existing = captureHandler
        if (existing != null && handlerThread?.isAlive == true) {
            return existing
        }
        val thread = HandlerThread("ClickCertoOcrCapture").apply { start() }
        val h = Handler(thread.looper)
        handlerThread = thread
        captureHandler = h
        return h
    }

    private fun readRealDisplayMetrics(): Triple<Int, Int, Int> {
        val wm = getSystemService(Context.WINDOW_SERVICE) as WindowManager
        val densityDpi = resources.displayMetrics.densityDpi
        return if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) {
            val bounds = wm.currentWindowMetrics.bounds
            Triple(bounds.width().coerceAtLeast(1), bounds.height().coerceAtLeast(1), densityDpi)
        } else {
            val metrics = DisplayMetrics()
            @Suppress("DEPRECATION")
            wm.defaultDisplay.getRealMetrics(metrics)
            Triple(metrics.widthPixels.coerceAtLeast(1), metrics.heightPixels.coerceAtLeast(1), metrics.densityDpi)
        }
    }

    private fun setupMediaProjection(resultCode: Int, data: Intent): Boolean {
        synchronized(captureLock) {
            releaseProjectionResourcesLocked()
            val bgHandler = ensureBackgroundThread()
            val manager = getSystemService(Context.MEDIA_PROJECTION_SERVICE) as? MediaProjectionManager
            if (manager == null) {
                lastCaptureError = "MediaProjectionManager indisponível"
                ClickCertoDiagLog.log("OCR", lastCaptureError!!)
                return false
            }

            val projection = try {
                manager.getMediaProjection(resultCode, data)
            } catch (t: Throwable) {
                lastCaptureError = "Falha getMediaProjection: ${t.javaClass.simpleName}"
                ClickCertoDiagLog.log("OCR", lastCaptureError!!)
                null
            } ?: return false

            try {
                // Obrigatório no Android 14+: registrar Callback antes de createVirtualDisplay
                projection.registerCallback(projectionCallback, bgHandler)
            } catch (t: Throwable) {
                lastCaptureError = "Falha registerCallback: ${t.javaClass.simpleName}"
                ClickCertoDiagLog.log("OCR", lastCaptureError!!)
                try {
                    projection.stop()
                } catch (_: Throwable) {
                }
                return false
            }

            val (screenW, screenH, densityDpi) = readRealDisplayMetrics()
            realScreenWidth = screenW
            realScreenHeight = screenH

            val maxEdge = maxOf(screenW, screenH)
            val scale = if (maxEdge > MAX_CAPTURE_EDGE_PX) {
                MAX_CAPTURE_EDGE_PX.toFloat() / maxEdge.toFloat()
            } else {
                1f
            }
            captureWidth = (screenW * scale).roundToInt().coerceAtLeast(128)
            captureHeight = (screenH * scale).roundToInt().coerceAtLeast(128)

            val reader = try {
                ImageReader.newInstance(captureWidth, captureHeight, PixelFormat.RGBA_8888, 2)
            } catch (t: Throwable) {
                lastCaptureError = "Falha ImageReader: ${t.javaClass.simpleName}"
                ClickCertoDiagLog.log("OCR", lastCaptureError!!)
                try {
                    projection.unregisterCallback(projectionCallback)
                    projection.stop()
                } catch (_: Throwable) {
                }
                return false
            }

            val display = try {
                projection.createVirtualDisplay(
                    "ClickCertoOcrDisplay",
                    captureWidth,
                    captureHeight,
                    densityDpi,
                    DisplayManager.VIRTUAL_DISPLAY_FLAG_AUTO_MIRROR,
                    reader.surface,
                    null,
                    bgHandler
                )
            } catch (t: Throwable) {
                lastCaptureError = "Falha createVirtualDisplay: ${t.javaClass.simpleName}"
                ClickCertoDiagLog.log("OCR", lastCaptureError!!)
                try {
                    reader.close()
                } catch (_: Throwable) {
                }
                try {
                    projection.unregisterCallback(projectionCallback)
                    projection.stop()
                } catch (_: Throwable) {
                }
                return false
            }

            if (display == null) {
                lastCaptureError = "createVirtualDisplay retornou null"
                ClickCertoDiagLog.log("OCR", lastCaptureError!!)
                try {
                    reader.close()
                } catch (_: Throwable) {
                }
                try {
                    projection.unregisterCallback(projectionCallback)
                    projection.stop()
                } catch (_: Throwable) {
                }
                return false
            }

            mediaProjection = projection
            imageReader = reader
            virtualDisplay = display
            isCaptureActive = true
            lastCaptureError = null
            lastFrameSize = "${captureWidth}x${captureHeight} (tela ${screenW}x${screenH})"
            ClickCertoDiagLog.log("OCR", "MediaProjection iniciado: $lastFrameSize")
            return true
        }
    }

    private fun isScreenInteractive(): Boolean {
        return try {
            val pm = getSystemService(Context.POWER_SERVICE) as? PowerManager
            pm?.isInteractive ?: true
        } catch (_: Throwable) {
            true
        }
    }

    private fun captureLatestFrameAsync(
        bypassCooldown: Boolean = false,
        onResult: (CapturedFrame?) -> Unit
    ): Boolean {
        if (!isCaptureActive) {
            ClickCertoDiagLog.logThrottled("ocr_async_inactive", "OCR", "Captura OCR ignorada: captura inativa", 5_000L)
            return false
        }
        if (sensitivePaused) {
            ClickCertoDiagLog.logThrottled("ocr_async_paused", "OCR", "Captura OCR ignorada: pausa de segurança", 5_000L)
            return false
        }
        if (!isScreenInteractive()) {
            ClickCertoDiagLog.logThrottled("ocr_async_screenoff", "OCR", "Captura OCR ignorada: tela apagada/não interativa", 5_000L)
            return false
        }
        val nowMono = SystemClock.elapsedRealtime()
        val elapsed = nowMono - lastFrameAttemptMs
        if (!bypassCooldown && lastFrameAttemptMs > 0L && elapsed < MIN_CAPTURE_INTERVAL_MS) {
            ClickCertoDiagLog.logThrottled(
                key = "ocr_async_cooldown",
                tag = "OCR",
                message = "Captura OCR em cooldown (${elapsed}ms/${MIN_CAPTURE_INTERVAL_MS}ms)",
                minIntervalMs = 6_000L
            )
            return false
        }
        lastFrameAttemptMs = nowMono

        val h = synchronized(captureLock) { captureHandler }
        if (h == null) {
            ClickCertoDiagLog.logThrottled("ocr_async_nohandler", "OCR", "Captura OCR ignorada: thread de captura indisponível", 5_000L)
            return false
        }
        return h.post {
            val frame = acquireLatestBitmapSafely()
            onResult(frame)
        }
    }

    private fun acquireLatestBitmapSafely(): CapturedFrame? {
        if (sensitivePaused || !isCaptureActive || !isScreenInteractive()) {
            ClickCertoDiagLog.logThrottled(
                key = "ocr_acq_guard",
                tag = "OCR",
                message = "Frame OCR descartado antes da leitura (paused=$sensitivePaused, active=$isCaptureActive, screenOn=${isScreenInteractive()})",
                minIntervalMs = 5_000L
            )
            return null
        }
        val reader: ImageReader
        val currentScreenW: Int
        val currentScreenH: Int
        synchronized(captureLock) {
            val r = imageReader ?: run {
                ClickCertoDiagLog.logThrottled("ocr_acq_noreader", "OCR", "Frame OCR descartado: imageReader=null", 5_000L)
                return null
            }
            if (!isCaptureActive) return null
            // Atualiza dimensões se o tablet rotacionar durante o uso
            val (sw, sh, _) = try {
                readRealDisplayMetrics()
            } catch (_: Throwable) {
                Triple(realScreenWidth, realScreenHeight, 0)
            }
            if ((sw > sh) != (realScreenWidth > realScreenHeight)) {
                ClickCertoDiagLog.logThrottled("ocr_acq_rot", "OCR", "Rotação detectada (${realScreenWidth}x${realScreenHeight} -> ${sw}x${sh}), reconfigurando VirtualDisplay", 4_000L)
                reconfigureVirtualDisplayLocked(sw, sh)
                return null
            }
            reader = imageReader ?: r
            currentScreenW = realScreenWidth.coerceAtLeast(1)
            currentScreenH = realScreenHeight.coerceAtLeast(1)
        }

        val image = try {
            reader.acquireLatestImage()
        } catch (t: Throwable) {
            ClickCertoDiagLog.logThrottled(
                key = "ocr_acquire_err",
                tag = "OCR",
                message = "Erro acquireLatestImage: ${t.javaClass.simpleName}: ${t.message?.take(50).orEmpty()}",
                minIntervalMs = 5_000L
            )
            return null
        }
        if (image == null) {
            ClickCertoDiagLog.logThrottled(
                key = "ocr_acquire_null",
                tag = "OCR",
                message = "acquireLatestImage() retornou null (sem novo frame composto / tela estática)",
                minIntervalMs = 4_000L
            )
            return null
        }

        return try {
            val planes = image.planes
            if (planes.isEmpty()) {
                ClickCertoDiagLog.logThrottled("ocr_acq_noplanes", "OCR", "Frame OCR descartado: image.planes vazio", 5_000L)
                return null
            }
            val plane = planes[0]
            val buffer = plane.buffer ?: run {
                ClickCertoDiagLog.logThrottled("ocr_acq_nobuf", "OCR", "Frame OCR descartado: plane.buffer=null", 5_000L)
                return null
            }
            val pixelStride = plane.pixelStride
            val rowStride = plane.rowStride
            val imgWidth = image.width
            val imgHeight = image.height
            if (imgWidth <= 0 || imgHeight <= 0 || pixelStride <= 0) {
                ClickCertoDiagLog.logThrottled("ocr_acq_baddim", "OCR", "Frame OCR descartado: dimensões inválidas (${imgWidth}x${imgHeight}, stride=$pixelStride)", 5_000L)
                return null
            }

            val rowPadding = (rowStride - pixelStride * imgWidth).coerceAtLeast(0)
            val paddedWidth = imgWidth + (rowPadding / pixelStride)
            val tempBitmap = Bitmap.createBitmap(paddedWidth, imgHeight, Bitmap.Config.ARGB_8888)
            buffer.rewind()
            tempBitmap.copyPixelsFromBuffer(buffer)

            val finalBitmap = if (paddedWidth != imgWidth) {
                val cropped = Bitmap.createBitmap(tempBitmap, 0, 0, imgWidth, imgHeight)
                if (cropped !== tempBitmap) {
                    tempBitmap.recycle()
                }
                cropped
            } else {
                tempBitmap
            }

            lastCaptureTimestampMs = System.currentTimeMillis()
            lastFrameSize = "${finalBitmap.width}x${finalBitmap.height} (tela ${currentScreenW}x${currentScreenH})"
            CapturedFrame(
                bitmap = finalBitmap,
                screenWidth = currentScreenW,
                screenHeight = currentScreenH
            )
        } catch (t: Throwable) {
            lastCaptureError = "Erro ao converter frame OCR: ${t.javaClass.simpleName}"
            ClickCertoDiagLog.logThrottled(
                key = "ocr_bmp_err",
                tag = "OCR",
                message = lastCaptureError!!,
                minIntervalMs = 5_000L
            )
            null
        } finally {
            try {
                image.close()
            } catch (_: Throwable) {
            }
        }
    }

    private fun reconfigureVirtualDisplayLocked(newScreenW: Int, newScreenH: Int) {
        val display = virtualDisplay ?: return
        val maxEdge = maxOf(newScreenW, newScreenH)
        val scale = if (maxEdge > MAX_CAPTURE_EDGE_PX) {
            MAX_CAPTURE_EDGE_PX.toFloat() / maxEdge.toFloat()
        } else {
            1f
        }
        val newCapW = (newScreenW * scale).roundToInt().coerceAtLeast(128)
        val newCapH = (newScreenH * scale).roundToInt().coerceAtLeast(128)
        val densityDpi = resources.displayMetrics.densityDpi
        val oldReader = imageReader
        try {
            val newReader = ImageReader.newInstance(newCapW, newCapH, PixelFormat.RGBA_8888, 2)
            display.resize(newCapW, newCapH, densityDpi)
            display.surface = newReader.surface
            imageReader = newReader
            realScreenWidth = newScreenW
            realScreenHeight = newScreenH
            captureWidth = newCapW
            captureHeight = newCapH
            oldReader?.close()
            ClickCertoDiagLog.log("OCR", "MediaProjection rotacionado: ${newCapW}x${newCapH}")
        } catch (t: Throwable) {
            ClickCertoDiagLog.logThrottled(
                key = "ocr_rotate_err",
                tag = "OCR",
                message = "Erro ao redimensionar VirtualDisplay: ${t.javaClass.simpleName}",
                minIntervalMs = 5_000L
            )
        }
    }

    private fun releaseProjectionResources() {
        synchronized(captureLock) {
            releaseProjectionResourcesLocked()
        }
    }

    private fun releaseProjectionResourcesLocked() {
        isCaptureActive = false
        try {
            virtualDisplay?.release()
        } catch (_: Throwable) {
        }
        virtualDisplay = null

        try {
            imageReader?.close()
        } catch (_: Throwable) {
        }
        imageReader = null

        val proj = mediaProjection
        mediaProjection = null
        if (proj != null) {
            try {
                proj.unregisterCallback(projectionCallback)
            } catch (_: Throwable) {
            }
            try {
                proj.stop()
            } catch (_: Throwable) {
            }
        }
    }

    private fun stopForegroundAndSelf() {
        try {
            stopForeground(STOP_FOREGROUND_REMOVE)
        } catch (_: Throwable) {
        }
        try {
            stopSelf()
        } catch (_: Throwable) {
        }
    }

    private fun buildNotification(content: String): Notification {
        return RideNotificationHelper.buildOcrCaptureNotification(
            context = applicationContext,
            title = "CLICK CERTO · OCR ativo",
            content = content
        )
    }

    override fun onDestroy() {
        releaseProjectionResources()
        synchronized(captureLock) {
            captureHandler = null
            try {
                handlerThread?.quitSafely()
            } catch (_: Throwable) {
            }
            handlerThread = null
        }
        if (currentInstance === this) {
            currentInstance = null
        }
        super.onDestroy()
    }
}
