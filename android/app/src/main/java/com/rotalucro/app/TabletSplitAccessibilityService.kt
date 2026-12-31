package com.rotalucro.app

import android.Manifest
import android.accessibilityservice.AccessibilityService
import android.accessibilityservice.AccessibilityServiceInfo
import android.accessibilityservice.GestureDescription
import android.annotation.SuppressLint
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.graphics.Bitmap
import android.graphics.Path
import android.graphics.PixelFormat
import android.graphics.Rect
import android.location.Geocoder
import android.location.Location
import android.location.LocationManager
import android.os.Build
import android.os.Handler
import android.os.Looper
import android.os.PowerManager
import android.os.SystemClock
import android.provider.Settings
import android.view.Display
import android.view.Gravity
import android.view.MotionEvent
import android.view.View
import android.view.WindowManager
import android.view.accessibility.AccessibilityEvent
import android.view.accessibility.AccessibilityNodeInfo
import android.view.accessibility.AccessibilityWindowInfo
import androidx.core.content.ContextCompat
import java.util.Locale
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.Executors
import java.util.concurrent.atomic.AtomicBoolean
import java.util.concurrent.atomic.AtomicLong
import kotlin.math.roundToInt

class TabletSplitAccessibilityService : AccessibilityService() {

    companion object {
        @Volatile
        var isServiceRunning: Boolean = false

        @Volatile
        var lastSeenAppPackage: String = "Nenhum"

        @Volatile
        var lastScanStatus: String = "Aguardando abrir 99, Uber ou InDrive"

        @Volatile
        private var currentService: TabletSplitAccessibilityService? = null

        @Volatile
        private var last99WindowBounds: Rect? = null

        @Volatile
        private var settingsCacheDirty: Boolean = true

        @Volatile
        var isNativeScreenshotBlocked: Boolean = false
            private set

        @Volatile
        private var nativeScreenshotBlockedAtMs: Long = 0L

        @Volatile
        var lastNativeScreenshotError: String? = null
            private set

        fun isAutoOcrReady(): Boolean {
            if (ScreenCaptureOcrService.isCaptureActive) return true
            return isServiceRunning &&
                Build.VERSION.SDK_INT >= Build.VERSION_CODES.R &&
                !isNativeScreenshotBlocked
        }

        fun captureFrameViaAccessibility(onResult: (ScreenCaptureOcrService.CapturedFrame?) -> Unit): Boolean {
            val svc = currentService ?: return false
            return svc.captureNativeAccessibilityScreenshot(onResult)
        }

        fun getLast99WindowBounds(): Rect? {
            val svc = currentService ?: return null
            if (!isServiceRunning || svc.isSensitiveAppActive) return null
            return last99WindowBounds?.let { Rect(it) }
        }

        fun invalidateSettingsCache() {
            settingsCacheDirty = true
        }

        fun showTestPopup(settings: DriverSettings, onError: ((String) -> Unit)? = null): Boolean {
            val svc = currentService ?: return false
            if (!svc.isOverlayReady()) return false
            val dm = svc.resources.displayMetrics
            val sampleOffer = RideOffer(
                id = "test_overlay_svc",
                packageName = DriverSettings.PACKAGE_99,
                appName = "99",
                fareBRL = 24.50,
                pickupDistanceKm = 1.4,
                pickupTimeMin = 5,
                tripDistanceKm = 7.2,
                tripTimeMin = 17,
                originAddress = "Teste de pop-up flutuante",
                destinationAddress = "Toque em qualquer lugar para fechar",
                originRegion = "Centro",
                passengerRating = "4.95",
                timestamp = System.currentTimeMillis(),
                category = "Pop"
            )
            val sampleCalc = RideCalculator.calculate(sampleOffer, settings)
            svc.overlayManager.showSemaphorePopup(
                packageName = "test_overlay",
                windowBounds = Rect(0, 0, dm.widthPixels, dm.heightPixels),
                offer = sampleOffer,
                calc = sampleCalc,
                settings = settings,
                onError = onError
            )
            return true
        }

        fun isFloatingBarVisible(): Boolean = currentService?.floatingClicker?.isVisible == true

        fun isFloatingBarPlaying(): Boolean = currentService?.floatingClicker?.isPlaying == true

        fun toggleFloatingBar(): Boolean {
            val svc = currentService ?: return false
            if (svc.isSensitiveAppActive) return false
            val ctrl = svc.floatingClicker ?: return false
            if (ctrl.isVisible) {
                ctrl.hide(preserveSavedState = false)
                ClickCertoDiagLog.log("JANELA", "Barra flutuante ocultada pelo usuário")
            } else {
                ctrl.show()
            }
            KeepAliveAutomationService.sync(svc.applicationContext)
            return true
        }

        fun stopAndDisableClickerCompletely(): Boolean {
            val svc = currentService
            val ctx = svc ?: return false
            val currentSettings = RideStorage.loadSettings(ctx)
            if (currentSettings.clickerEnabled || currentSettings.floatingBarKeepOpen || currentSettings.floatingBarKeepPlaying) {
                RideStorage.saveSettings(
                    ctx,
                    currentSettings.copy(
                        clickerEnabled = false,
                        floatingBarKeepOpen = false,
                        floatingBarKeepPlaying = false
                    )
                )
                invalidateSettingsCache()
            }
            svc.floatingClicker?.hide(preserveSavedState = false)
            svc.cancelClickerLoop()
            svc.removeTouchWatcherImmediate()
            svc.lastTargetInForegroundForClicker = false
            KeepAliveAutomationService.sync(ctx.applicationContext)
            ClickCertoDiagLog.log("CLICADOR", "Clicador completamente pausado e desativado")
            lastScanStatus = "Clicador pausado e desativado"
            return true
        }

        fun disableServiceCompletely(): Boolean {
            val svc = currentService ?: return false
            KeepAliveAutomationService.setPausedByBankMode(svc.applicationContext, true)
            stopAndDisableClickerCompletely()
            KeepAliveAutomationService.stop(svc.applicationContext)
            svc.handleSensitiveAppEntered("Modo Banco manual", updateStatus = false)
            ClickCertoDiagLog.log("BANCO", "Serviço de Acessibilidade desativado via Modo Banco (disableSelf)")
            lastScanStatus = "Serviço desativado pelo Modo Banco"
            isServiceRunning = false
            return try {
                svc.disableSelf()
                true
            } catch (_: Throwable) {
                false
            }
        }

        fun reloadClickerSteps() {
            currentService?.floatingClicker?.reloadSteps()
            currentService?.syncClickerStateFromSettings()
        }

        fun syncClickerState() {
            currentService?.syncClickerStateFromSettings()
        }

        fun notifyInternalOverlayTouch() {
            currentService?.markInternalOverlayTouch()
        }

        fun syncRadarState() {
            val svc = currentService
            if (svc != null) {
                val speaker = if (svc.isVoiceReady()) svc.voiceSpeaker else null
                RadarMonitorController.syncState(svc.applicationContext, svc, speaker)
            }
        }
    }

    private val handler = Handler(Looper.getMainLooper())
    private val scanExecutor = Executors.newSingleThreadExecutor()
    private val ioExecutor = Executors.newSingleThreadExecutor()
    private val scanInProgress = AtomicBoolean(false)
    private val rescanRequested = AtomicBoolean(false)
    @Volatile
    private var pendingScanPriorityPkg: String? = null
    @Volatile
    private var pendingScanForce: Boolean = false
    @Volatile
    private var hasVisibleMonitoredInLastScan: Boolean = false
    private lateinit var overlayManager: FloatingOverlayManager
    private lateinit var voiceSpeaker: RideVoiceSpeaker
    private var floatingClicker: FloatingClickerController? = null
    private val ocrExtractor = TabletSplitOcrExtractor()
    private val ocrInProgress = AtomicBoolean(false)
    private val ocrStartedAtMs = AtomicLong(0L)
    private val lastOcrAttemptByRegionMs = ConcurrentHashMap<String, Long>()
    private val ocrActiveOfferApps = ConcurrentHashMap<String, Long>()
    private val estimatedA11yOfferApps = ConcurrentHashMap<String, String>()
    private val ocrNoMatchCountByApp = ConcurrentHashMap<String, Int>()
    private val activeOfferRideKey = ConcurrentHashMap<String, String>()
    private val appPaneBoundsByKey = ConcurrentHashMap<String, Rect>()

    private fun isOverlayReady(): Boolean = ::overlayManager.isInitialized

    private fun isVoiceReady(): Boolean = ::voiceSpeaker.isInitialized

    @Volatile
    private var cachedSettings: DriverSettings = DriverSettings()
    @Volatile
    private var lastSettingsLoadMs: Long = 0L

    private data class PendingOffer(
        val id: String,
        val timestampMs: Long,
        val savedCard: SavedRideCard,
        val rideIdentityKey: String = ""
    )

    @Volatile
    private var pausedUntilMs: Long = 0L
    @Volatile
    private var touchPausedUntilMs: Long = 0L
    @Volatile
    private var activeRideOrNavigationUntilMs: Long = 0L
    @Volatile
    private var last99OfferCuePauseMs: Long = 0L
    @Volatile
    private var was99OfferEvidenceVisible: Boolean = false
    @Volatile
    private var syntheticDownIgnoreUntilMs: Long = 0L
    @Volatile
    private var syntheticUpIgnoreUntilMs: Long = 0L
    @Volatile
    private var lastNonTargetInteractionMs: Long = 0L
    @Volatile
    private var lastInternalOverlayTouchMs: Long = 0L
    private val pendingTouchSeq = AtomicLong(0L)
    private var pendingTouchPauseRunnable: Runnable? = null
    @Volatile
    private var lastClickerActiveState: Boolean = false
    @Volatile
    private var isSensitiveAppActive: Boolean = false
    @Volatile
    private var clickerLoopScheduled: Boolean = false
    @Volatile
    private var last99InForeground: Boolean = false
    @Volatile
    private var lastTargetInForegroundForClicker: Boolean = false
    private var touchWatcherView: View? = null
    private var touchWatcherWm: WindowManager? = null
    private val lastOfferSignatures = ConcurrentHashMap<String, String>()
    private val lastRideIdentityKeys = ConcurrentHashMap<String, String>()
    private val lastOfferTimestamps = ConcurrentHashMap<String, Long>()
    private val recentOfferShownMs = ConcurrentHashMap<String, Long>()
    private val recentOfferSpokenMs = ConcurrentHashMap<String, Long>()
    private val dismissedOfferSignatures = ConcurrentHashMap<String, String>()
    private val dismissedOfferTimestamps = ConcurrentHashMap<String, Long>()
    private val lastSpokenSignatureByPkg = ConcurrentHashMap<String, String>()
    private val lastSpokenSignatureAtMs = ConcurrentHashMap<String, Long>()
    private val pendingOffers = ConcurrentHashMap<String, PendingOffer>()
    private val lastInTripCheckMs = ConcurrentHashMap<String, Long>()
    private val lastScanByPackageMs = ConcurrentHashMap<String, Long>()
    private val lastRefreshByPackageMs = ConcurrentHashMap<String, Long>()
    private val dismissRunnables = ConcurrentHashMap<String, Runnable>()
    private val finalizeIgnoredRunnables = ConcurrentHashMap<String, Runnable>()
    private val dismissLock = Any()
    private val activeOfferShownMs = ConcurrentHashMap<String, Long>()
    private val activeOfferLastSeenMs = ConcurrentHashMap<String, Long>()
    private val missedOfferScanCount = ConcurrentHashMap<String, Int>()
    private val perAppDiagStatus = ConcurrentHashMap<String, String>()
    @Volatile
    private var lastOfferErrorToastMs: Long = 0L
    private var alternateSwipe = false
    @Volatile
    private var lastFullWindowScanMs: Long = 0L
    @Volatile
    private var lastNeutralScanMs: Long = 0L
    @Volatile
    private var lastAutoAcceptMs: Long = 0L
    private val geocodeCache = object : LinkedHashMap<String, Pair<Double, Double>?>() {
        override fun removeEldestEntry(eldest: MutableMap.MutableEntry<String, Pair<Double, Double>?>?): Boolean = size > 120
    }
    @Volatile
    private var cachedLocation: Pair<Double, Double>? = null
    @Volatile
    private var cachedLocationMs: Long = 0L

    private val acceptClickRegex = Regex(
        "\\b(?:aceitar|aceita|aceito|escolher|tenho\\s+interesse|tem\\s+interesse|estou\\s+interessad[oa]|confirmar|confirma|corresponder|combinar|selecionar|pegar\\s+(?:corrida|viagem)|quero\\s+(?:ir|essa|corrida|viagem)|solicitar\\s+(?:corrida|viagem)|accept|confirm|interested)\\b|^pegar$",
        RegexOption.IGNORE_CASE
    )

    private val acceptPrimaryRegex = Regex(
        "\\b(?:aceitar|escolher|tenho\\s+interesse|confirmar|corresponder|pegar\\s+(?:corrida|viagem)|accept|confirm)\\b|^pegar$",
        RegexOption.IGNORE_CASE
    )

    private val acceptFalsePositiveRegex = Regex(
        "\\b(?:termos|pol[íi]tica|privacidade|n[ãa]o\\s+aceitar|recusar|rejeitar|ignorar|dispensar|pular|passar|fechar|cancelar|voltar|sair|cookie|ofere[çc]a|oferecer|ofertar|enviar\\s+oferta|outro\\s+valor|propor|negociar|cancelamento|avalia[çc][ãa]o)\\b",
        RegexOption.IGNORE_CASE
    )

    private val acceptAddressInfoRegex = Regex(
        "\\b(?:endere[çc]o|parada|embarque|destino)\\b",
        RegexOption.IGNORE_CASE
    )

    private val acceptVerbStartRegex = Regex(
        "^(?:aceitar|aceita|aceito|escolher|tenho\\s+interesse|confirmar|corresponder)\\b",
        RegexOption.IGNORE_CASE
    )

    private fun isBlockedAcceptLabel(rawLabel: String, normalized: String): Boolean {
        if (acceptFalsePositiveRegex.containsMatchIn(rawLabel) ||
            acceptFalsePositiveRegex.containsMatchIn(normalized)
        ) {
            return true
        }
        val hasAddrInfo = acceptAddressInfoRegex.containsMatchIn(rawLabel) ||
            acceptAddressInfoRegex.containsMatchIn(normalized)
        if (!hasAddrInfo) return false
        val startsWithAcceptVerb = acceptVerbStartRegex.containsMatchIn(normalized)
        return !(startsWithAcceptVerb && normalized.length <= 42)
    }

    private val rejectClickRegex = Regex(
        "\\b(?:recusar|ignorar|rejeitar|dispensar|pular|passar|fechar|descartar|decline|close|skip|reject|dismiss|pass|n[ãa]o\\s+aceitar|n[ãa]o\\s+obrigad[oa]|cancelar\\s+oferta)\\b|^\\s*[x×✕✖]\\s*$",
        RegexOption.IGNORE_CASE
    )

    private val inTripConfirmKeywords = listOf(
        "cancelar viagem",
        "cancelar corrida",
        "iniciar viagem",
        "iniciar corrida",
        "buscar passageiro",
        "embarcar passageiro",
        "em direção ao",
        "em direcao ao",
        "dirigir até",
        "dirigir ate",
        "iniciar navegação",
        "iniciar navegacao",
        "indo até",
        "indo ate",
        "a caminho",
        "aguardando passageiro",
        "tempo de espera",
        "corrida aceita",
        "viagem aceita",
        "ir para o embarque",
        "contatar passageiro",
        "cheguei no local",
        "cheguei ao local",
        "chegou ao local",
        "próxima parada",
        "proxima parada",
        "finalizar viagem",
        "concluir viagem"
    )

    private val lastDiagByAppMs = ConcurrentHashMap<String, Long>()
    private val burstScanFast = Runnable { scheduleBackgroundScan(force = true) }
    private val burstScanFollow = Runnable { scheduleBackgroundScan(force = true) }
    @Volatile
    private var foregroundWatchActive = false
    private val foregroundWatchRunnable = object : Runnable {
        override fun run() {
            if (!isServiceRunning) {
                foregroundWatchActive = false
                return
            }
            val hasOpenPopup = ::overlayManager.isInitialized && overlayManager.hasActiveOverlays()
            if (!hasVisibleMonitoredInLastScan && !hasOpenPopup) {
                foregroundWatchActive = false
                return
            }
            scheduleBackgroundScan(force = false)
            handler.postDelayed(this, 110L)
        }
    }

    private fun ensureForegroundWatchdog() {
        if (Looper.myLooper() != Looper.getMainLooper()) {
            handler.post { ensureForegroundWatchdog() }
            return
        }
        if (!foregroundWatchActive) {
            foregroundWatchActive = true
            handler.removeCallbacks(foregroundWatchRunnable)
            handler.postDelayed(foregroundWatchRunnable, 110L)
        }
    }

    private fun isMonitoredPackage(pkg: String): Boolean {
        return DriverSettings.isMonitoredPackage(pkg)
    }

    private fun appSlotKey(pkg: String): String {
        return DriverSettings.appSlotKey(pkg)
    }

    private fun updateCombinedDiagStatus(prefixError: String? = null) {
        if (prefixError != null) {
            lastScanStatus = prefixError
            return
        }
        if (lastScanStatus.startsWith("Sem permissão") ||
            lastScanStatus.startsWith("Falha ao abrir") ||
            lastScanStatus.startsWith("Falha pop-up:")
        ) {
            return
        }
        if (perAppDiagStatus.isEmpty()) return
        val order = listOf("99", "Uber", "InDrive")
        val parts = order.mapNotNull { name -> perAppDiagStatus[name] }
        if (parts.isNotEmpty()) {
            lastScanStatus = parts.joinToString(" | ")
        }
    }

    private fun isPackageEnabledForReading(pkg: String, settings: DriverSettings): Boolean {
        return when {
            DriverSettings.isUberPackage(pkg) -> settings.readUberEnabled
            DriverSettings.is99Package(pkg) -> settings.read99Enabled
            DriverSettings.isInDrivePackage(pkg) -> settings.readInDriveEnabled
            else -> false
        }
    }

    private fun getSettingsFast(forceRefresh: Boolean = false): DriverSettings {
        val now = SystemClock.elapsedRealtime()
        if (forceRefresh || settingsCacheDirty || lastSettingsLoadMs == 0L || (now - lastSettingsLoadMs) > 2000L) {
            cachedSettings = RideStorage.loadSettings(this)
            lastSettingsLoadMs = now
            settingsCacheDirty = false
        }
        return cachedSettings
    }

    private fun isClickerPausedNow(): Boolean {
        if (isSensitiveAppActive) return true
        val now = System.currentTimeMillis()
        return now < pausedUntilMs || now < touchPausedUntilMs || now < activeRideOrNavigationUntilMs
    }

    private fun isAnyClickerActive(settings: DriverSettings = getSettingsFast()): Boolean {
        return settings.clickerEnabled || floatingClicker?.isPlaying == true
    }

    private fun cancelPendingTouchPause() {
        pendingTouchSeq.incrementAndGet()
        pendingTouchPauseRunnable?.let { handler.removeCallbacks(it) }
        pendingTouchPauseRunnable = null
    }

    private fun markNonTargetInteraction() {
        lastNonTargetInteractionMs = SystemClock.elapsedRealtime()
        cancelPendingTouchPause()
    }

    private fun markInternalOverlayTouch() {
        lastInternalOverlayTouchMs = SystemClock.elapsedRealtime()
        cancelPendingTouchPause()
    }

    private fun resolveFocusedWindowPackage(): String? {
        val windowList = try { windows } catch (_: Exception) { emptyList() }
        var focusedOtherPkg: String? = null
        var activeAppPkg: String? = null
        for (window in windowList) {
            val winType = try { window.type } catch (_: Exception) { AccessibilityWindowInfo.TYPE_APPLICATION }
            val root = try { window.root } catch (_: Exception) { null } ?: continue
            val pkg = resolveWindowPackageName(window, root)
            if (pkg.isNullOrBlank() || pkg.contains("rotalucro", ignoreCase = true)) {
                continue
            }
            val isFocused = try { window.isFocused } catch (_: Exception) { false }
            val isActive = try { window.isActive } catch (_: Exception) { false }
            if (isFocused && winType == AccessibilityWindowInfo.TYPE_APPLICATION) {
                return pkg
            }
            if (isFocused && focusedOtherPkg == null) {
                focusedOtherPkg = pkg
            } else if (isActive && winType == AccessibilityWindowInfo.TYPE_APPLICATION && activeAppPkg == null) {
                activeAppPkg = pkg
            }
        }
        if (!focusedOtherPkg.isNullOrBlank()) return focusedOtherPkg
        if (!activeAppPkg.isNullOrBlank()) return activeAppPkg
        val activeRoot = try { rootInActiveWindow } catch (_: Exception) { null }
        val activePkg = resolveWindowPackageName(null, activeRoot)
        if (!activePkg.isNullOrBlank() && !activePkg.contains("rotalucro", ignoreCase = true)) {
            return activePkg
        }
        return null
    }

    private fun scheduleTargetScopedTouchVerification() {
        val settings = getSettingsFast()
        if (!isAnyClickerActive(settings) || isSensitiveAppActive) return
        val targetPkg = settings.clickerTargetPackage
        if (targetPkg.isNullOrBlank()) return

        val seq = pendingTouchSeq.incrementAndGet()
        pendingTouchPauseRunnable?.let { handler.removeCallbacks(it) }
        val runnable = Runnable {
            if (pendingTouchSeq.get() != seq) return@Runnable
            pendingTouchPauseRunnable = null
            val currentSettings = getSettingsFast()
            if (!isAnyClickerActive(currentSettings) || isSensitiveAppActive) return@Runnable
            val nowMono = SystemClock.elapsedRealtime()
            if (nowMono <= syntheticDownIgnoreUntilMs) return@Runnable
            if ((nowMono - lastInternalOverlayTouchMs) <= 280L) return@Runnable
            if ((nowMono - lastNonTargetInteractionMs) <= 260L) return@Runnable

            val focusedPkg = resolveFocusedWindowPackage()
            val curTargetPkg = currentSettings.clickerTargetPackage
            // Só congela/pausa o clicador se o toque ocorreu na tela do app alvo (ex.: 99);
            // toques na Uber, Waze ou outra janela dividida mantêm o clicador autônomo rodando.
            if (!focusedPkg.isNullOrBlank() &&
                !curTargetPkg.isNullOrBlank() &&
                isSameMonitoredApp(focusedPkg, curTargetPkg)
            ) {
                registerManualScreenTouch(curTargetPkg, reason = "toque_tela")
            }
        }
        pendingTouchPauseRunnable = runnable
        handler.postDelayed(runnable, 120L)
    }

    private fun registerManualScreenTouch(targetPkg: String? = null, reason: String = "toque") {
        val settings = getSettingsFast()
        if (!isAnyClickerActive(settings) || isSensitiveAppActive) return
        val resolvedTarget = targetPkg ?: settings.clickerTargetPackage
        if (!resolvedTarget.isNullOrBlank() && DriverSettings.is99Package(resolvedTarget)) {
            pauseClickerFor99Interaction(settings, reason = reason)
            return
        }
        val pauseSec = settings.clickerPauseOnTouchSec.coerceIn(0, 120)
        if (pauseSec <= 0) return
        val targetUntil = System.currentTimeMillis() + (pauseSec * 1000L)
        if (targetUntil > touchPausedUntilMs) {
            touchPausedUntilMs = targetUntil
        }
        val appLabel = DriverSettings.appNameFromPackage(resolvedTarget.orEmpty())
        ClickCertoDiagLog.logThrottled(
            key = "clicker_pause_touch_$appLabel",
            tag = "CLICADOR",
            message = "Clicador pausado por ${pauseSec}s ($appLabel · $reason)",
            minIntervalMs = 2_000L
        )
    }

    private fun pauseClickerFor99Interaction(settings: DriverSettings, reason: String) {
        if (!isAnyClickerActive(settings) || isSensitiveAppActive) return
        val pauseSec = maxOf(settings.clickerPauseOnTouchSec, 10).coerceIn(10, 120)
        val targetUntil = System.currentTimeMillis() + (pauseSec * 1000L)
        if (targetUntil > touchPausedUntilMs) {
            touchPausedUntilMs = targetUntil
        }
        ClickCertoDiagLog.logThrottled(
            key = "clicker_pause_99_interacao",
            tag = "CLICADOR",
            message = "Clicador pausado por ${pauseSec}s (99 · interação: $reason)",
            minIntervalMs = 2_000L
        )
    }

    private fun pauseClickerForRide(pkg: String, appName: String, settings: DriverSettings, reason: String) {
        if (isSensitiveAppActive) return
        val targetPkg = settings.clickerTargetPackage
        if (!targetPkg.isNullOrBlank() && !isSameMonitoredApp(pkg, targetPkg)) {
            // Oferta em outro app da tela dividida (ex.: Uber) não congela o clicador rodando na 99
            return
        }
        val now = System.currentTimeMillis()
        val baseSec = settings.pauseOnRideSec.coerceIn(5, 30)
        // Na 99 Motorista, garante pausa mínima de 10s igual ao toque manual na tela
        val pauseSec = if (appName == "99") maxOf(baseSec, 10) else baseSec
        val targetUntil = now + (pauseSec * 1000L)
        if (targetUntil > pausedUntilMs) {
            pausedUntilMs = targetUntil
        }
        ClickCertoDiagLog.logThrottled(
            key = "clicker_pause_${appName}",
            tag = "CLICADOR",
            message = "Clicador pausado por ${pauseSec}s ($appName · $reason)",
            minIntervalMs = 2_000L
        )
    }

    private fun pauseClickerFor99CueIfNew(settings: DriverSettings, reason: String, forceOnNewNotification: Boolean = false) {
        if (!isAnyClickerActive(settings) || isSensitiveAppActive) return
        val now = System.currentTimeMillis()
        if (!was99OfferEvidenceVisible || (forceOnNewNotification && (now - last99OfferCuePauseMs) >= 2_000L)) {
            last99OfferCuePauseMs = now
        }
        was99OfferEvidenceVisible = true
        // Mantém a pausa renovada enquanto o card da 99 estiver tocando/visível na tela (mín. 10s após encerrar).
        pauseClickerForRide(DriverSettings.PACKAGE_99, "99", settings, reason)
    }

    private fun is99IncomingRideCardEvidence(lines: List<String>): Boolean {
        if (lines.isEmpty()) return false
        var hasFare = false
        var hasActionOrHeaderCue = false
        var hasTimeDistPair = false
        var hasTimeCue = false
        var hasDistCue = false
        var hasPassengerOrCategory = false
        var hasNoiseBanner = false

        val fareRegex = Regex("""r\$\s*\d+([.,]\d{1,2})?""")
        val timeDistRegex = Regex("""\b\d+\s*(min|minutos?)\b.*\b\d+([.,]\d+)?\s*(km|m)\b|\b\d+([.,]\d+)?\s*(km|m)\b.*\b\d+\s*(min|minutos?)\b""")
        val timeOnlyRegex = Regex("""\b\d+\s*(min|minutos?)\b""")
        val distOnlyRegex = Regex("""\b\d+([.,]\d+)?\s*(km)\b""")

        for (raw in lines) {
            val s = raw.trim().lowercase(Locale.ROOT)
            if (s.isEmpty()) continue
            if (s.contains("99 abastece") || s.contains("99abastece") || s.contains("combustível") ||
                s.contains("combustivel") || s.contains("missão") || s.contains("missao") ||
                s.contains("ganhos de hoje") || s.contains("ganhos do dia")
            ) {
                hasNoiseBanner = true
            }
            if (fareRegex.containsMatchIn(s)) {
                hasFare = true
            }
            if (s.contains("aceitar") || s.contains("recusar") || s.contains("deslize para aceitar") ||
                s.contains("escolher") || s.contains("solicitaç") || s.contains("solicitac") ||
                s.contains("pedido de viagem") || s.contains("nova corrida") || s.contains("nova chamada") ||
                s.contains("não afeta a ta") || s.contains("nao afeta a ta") ||
                s.contains("tarifa base dinâmica") || s.contains("tarifa base dinamica") ||
                s.contains("oferecer") || s.contains("contraoferta")
            ) {
                hasActionOrHeaderCue = true
            }
            if (timeDistRegex.containsMatchIn(s)) {
                hasTimeDistPair = true
            }
            if (timeOnlyRegex.containsMatchIn(s)) {
                hasTimeCue = true
            }
            if (distOnlyRegex.containsMatchIn(s)) {
                hasDistCue = true
            }
            if (s.contains("corridas") || s.contains("★") || s.contains("pop ·") || s.contains("plus ·") ||
                s.contains("negocia") || s.contains("pgto. no app") || s.contains("pgto no app") ||
                s.contains("cpf verif") || s.contains("eletric") || s.contains("electric") ||
                s.contains("99moto") || s.contains("99pop") || s.contains("99plus") ||
                s.contains("prioritário") || s.contains("prioritario")
            ) {
                hasPassengerOrCategory = true
            }
        }

        if (!hasFare) return false
        if (hasActionOrHeaderCue) return true
        val hasTimeAndDist = hasTimeDistPair || (hasTimeCue && hasDistCue)
        return !hasNoiseBanner && hasTimeAndDist && hasPassengerOrCategory
    }

    private fun is99IncomingRideEvent(event: AccessibilityEvent, isNotification: Boolean): Boolean {
        val parts = mutableListOf<String>()
        event.contentDescription?.toString()?.takeIf { it.isNotBlank() }?.let { parts.add(it) }
        event.text?.forEach { item ->
            item?.toString()?.takeIf { it.isNotBlank() }?.let { parts.add(it) }
        }
        if (parts.isEmpty()) return false
        val joined = parts.joinToString(" ").lowercase(Locale.ROOT)
        if (joined.contains("abastece") || joined.contains("combustível") || joined.contains("combustivel") ||
            joined.contains("missão") || joined.contains("missao")
        ) {
            return false
        }
        val strongCue = joined.contains("nova corrida") ||
            joined.contains("nova chamada") ||
            joined.contains("nova solicitação") ||
            joined.contains("nova solicitacao") ||
            joined.contains("corrida disponível") ||
            joined.contains("corrida disponivel") ||
            joined.contains("pedido de viagem") ||
            joined.contains("aceitar por") ||
            joined.contains("deslize para aceitar") ||
            joined.contains("não afeta a ta") ||
            joined.contains("nao afeta a ta") ||
            joined.contains("tarifa base dinâmica") ||
            joined.contains("tarifa base dinamica") ||
            joined.contains("escolher uma") ||
            (joined.contains("r$") && (
                joined.contains("aceitar") ||
                    joined.contains("recusar") ||
                    joined.contains("escolher") ||
                    joined.contains("solicitaç") ||
                    joined.contains("solicitac") ||
                    joined.contains("negocia") ||
                    joined.contains("prioritário") ||
                    joined.contains("prioritario") ||
                    joined.contains("tarifa base") ||
                    joined.contains("dinheiro") ||
                    joined.contains("cartão verif") ||
                    joined.contains("cartao verif") ||
                    joined.contains("/km")
                ))
        if (isNotification) {
            return strongCue || joined.contains("chamada de corrida") || joined.contains("passageiro")
        }
        return strongCue
    }

    private fun cancelClickerLoop() {
        handler.removeCallbacks(clickerRunnable)
        clickerLoopScheduled = false
    }

    private fun ensureClickerLoopIfNeeded() {
        val settings = getSettingsFast()
        val shouldRun = isServiceRunning && !isSensitiveAppActive && isAnyClickerActive(settings)
        if (!shouldRun) {
            cancelClickerLoop()
            return
        }
        if (!clickerLoopScheduled) {
            clickerLoopScheduled = true
            handler.removeCallbacks(clickerRunnable)
            handler.postDelayed(clickerRunnable, 300L)
        }
    }

    private fun handleSensitiveAppEntered(reason: String, updateStatus: Boolean = true) {
        val alreadySensitive = isSensitiveAppActive
        isSensitiveAppActive = true
        foregroundWatchActive = false
        handler.removeCallbacks(foregroundWatchRunnable)
        handler.removeCallbacks(burstScanFast)
        handler.removeCallbacks(burstScanFollow)
        cancelClickerLoop()
        floatingClicker?.suspendForSensitiveApp()
        RadarMonitorController.setSensitivePaused(true)
        if (::overlayManager.isInitialized) {
            overlayManager.dismissAll()
        }
        removeTouchWatcherImmediate()
        synchronized(dismissLock) {
            dismissRunnables.values.forEach { handler.removeCallbacks(it) }
            dismissRunnables.clear()
        }
        pendingOffers.clear()
        lastOfferSignatures.clear()
        lastRideIdentityKeys.clear()
        activeOfferShownMs.clear()
        activeOfferLastSeenMs.clear()
        missedOfferScanCount.clear()
        ocrActiveOfferApps.clear()
        estimatedA11yOfferApps.clear()
        ocrNoMatchCountByApp.clear()
        activeOfferRideKey.clear()
        ocrExtractor.clearRegionCache()
        ScreenCaptureOcrService.setSensitivePaused(true)
        hasVisibleMonitoredInLastScan = false
        last99WindowBounds = null
        was99OfferEvidenceVisible = false
        lastTargetInForegroundForClicker = false
        if (last99InForeground) {
            last99InForeground = false
            ClickCertoDiagLog.log("99", "Usuário saiu da 99 -> proteção bancária ativada")
        }
        if (!alreadySensitive) {
            ClickCertoDiagLog.logThrottled(
                key = "bank_guard",
                tag = "BANCO",
                message = "App financeiro/sensível detectado ($reason): leitura, flutuante e gestos suspensos",
                minIntervalMs = 4000L
            )
        }
        if (updateStatus) {
            lastScanStatus = "Proteção bancária ativa: monitoramento e flutuantes suspensos"
        }
    }

    private fun checkClickerExecutionAllowed(targetPkg: String): Pair<Boolean, String?> {
        if (!isServiceRunning) return false to "Serviço inativo"
        if (isSensitiveAppActive) return false to "App bancário/sensível em tela"
        val bounds = findWindowBounds(targetPkg)
        if (bounds == null) {
            val expectedName = DriverSettings.appNameFromPackage(targetPkg)
            return false to "$expectedName fora do primeiro plano"
        }
        return true to null
    }

    private fun syncClickerStateFromSettings() {
        if (Looper.myLooper() != Looper.getMainLooper()) {
            handler.post { syncClickerStateFromSettings() }
            return
        }
        val settings = getSettingsFast(forceRefresh = true)
        val activeNow = isAnyClickerActive(settings) && !isSensitiveAppActive
        if (activeNow && !lastClickerActiveState) {
            // Ao ativar o clicador agora, começa sem herdar uma pausa de toque anterior
            touchPausedUntilMs = 0L
            lastTargetInForegroundForClicker = false
            ClickCertoDiagLog.log("CLICADOR", "Clicador ativado (alvo: ${DriverSettings.appNameFromPackage(settings.clickerTargetPackage)})")
        } else if (!activeNow && lastClickerActiveState) {
            ClickCertoDiagLog.log("CLICADOR", "Clicador pausado/desativado")
        }
        lastClickerActiveState = activeNow
        ensureTouchWatcherState(activeNow)
        ensureClickerLoopIfNeeded()
        KeepAliveAutomationService.sync(applicationContext)
    }

    @SuppressLint("ClickableViewAccessibility")
    private fun ensureTouchWatcherState(shouldWatch: Boolean) {
        if (Looper.myLooper() != Looper.getMainLooper()) {
            handler.post { ensureTouchWatcherState(shouldWatch) }
            return
        }
        if (!shouldWatch || !isServiceRunning) {
            removeTouchWatcherImmediate()
            return
        }
        if (touchWatcherView != null) return

        val view = View(this).apply {
            setBackgroundColor(android.graphics.Color.TRANSPARENT)
            setOnTouchListener { _, event ->
                val action = event.actionMasked
                if (action == MotionEvent.ACTION_OUTSIDE || action == MotionEvent.ACTION_DOWN) {
                    val nowMono = SystemClock.elapsedRealtime()
                    if (nowMono > syntheticDownIgnoreUntilMs && (nowMono - lastInternalOverlayTouchMs) > 280L) {
                        scheduleTargetScopedTouchVerification()
                    }
                }
                false
            }
        }
        val wm = getSystemService(Context.WINDOW_SERVICE) as? WindowManager ?: return
        val flags = WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE or
            WindowManager.LayoutParams.FLAG_NOT_TOUCH_MODAL or
            WindowManager.LayoutParams.FLAG_WATCH_OUTSIDE_TOUCH or
            WindowManager.LayoutParams.FLAG_LAYOUT_IN_SCREEN
        val winTypes = buildList {
            add(WindowManager.LayoutParams.TYPE_ACCESSIBILITY_OVERLAY)
            if (Settings.canDrawOverlays(this@TabletSplitAccessibilityService)) {
                add(WindowManager.LayoutParams.TYPE_APPLICATION_OVERLAY)
            }
        }
        for (winType in winTypes) {
            val params = WindowManager.LayoutParams(
                1,
                1,
                winType,
                flags,
                PixelFormat.TRANSLUCENT
            ).apply {
                gravity = Gravity.TOP or Gravity.START
                x = 0
                y = 0
            }
            try {
                wm.addView(view, params)
                touchWatcherView = view
                touchWatcherWm = wm
                return
            } catch (_: Throwable) {
                try {
                    wm.removeViewImmediate(view)
                } catch (_: Throwable) {
                }
            }
        }
    }

    private fun removeTouchWatcherImmediate() {
        cancelPendingTouchPause()
        val view = touchWatcherView ?: return
        val wm = touchWatcherWm
        touchWatcherView = null
        touchWatcherWm = null
        if (wm != null) {
            try {
                wm.removeViewImmediate(view)
            } catch (_: Throwable) {
                try {
                    wm.removeView(view)
                } catch (_: Throwable) {
                }
            }
        }
    }

    private fun dispatchServiceGesture(
        path: Path,
        durationMs: Long,
        allowDuringRidePause: Boolean = false
    ): Boolean {
        if (!isServiceRunning || isSensitiveAppActive) return false
        if (!allowDuringRidePause && isClickerPausedNow()) return false
        val pm = getSystemService(Context.POWER_SERVICE) as? PowerManager
        if (pm != null && !pm.isInteractive) return false
        val safeDuration = durationMs.coerceIn(20L, 10_000L)
        val nowMono = SystemClock.elapsedRealtime()
        syntheticDownIgnoreUntilMs = nowMono + 450L
        syntheticUpIgnoreUntilMs = nowMono + safeDuration + 700L
        return try {
            val gesture = GestureDescription.Builder()
                .addStroke(GestureDescription.StrokeDescription(path, 0L, safeDuration))
                .build()
            dispatchGesture(gesture, null, null)
        } catch (_: Exception) {
            false
        }
    }

    private val clickerRunnable = object : Runnable {
        override fun run() {
            clickerLoopScheduled = false
            val settings = getSettingsFast()
            val isBarPlaying = floatingClicker?.isPlaying == true
            val anyActive = settings.clickerEnabled || isBarPlaying
            if (!isServiceRunning || isSensitiveAppActive || !anyActive) {
                ensureTouchWatcherState(false)
                return
            }
            ensureTouchWatcherState(true)

            val paused = isClickerPausedNow()
            if (settings.clickerEnabled && !isBarPlaying && !paused) {
                val targetBounds = findWindowBounds(settings.clickerTargetPackage)
                if (targetBounds != null) {
                    lastTargetInForegroundForClicker = true
                    val appLabel = DriverSettings.appNameFromPackage(settings.clickerTargetPackage)
                    when (settings.clickerMode) {
                        ClickerMode.TAP -> {
                            dispatchTapInBounds(targetBounds, settings.tapXRatio, settings.tapYRatio)
                            ClickCertoDiagLog.logThrottled("fixed_exec", "GESTOS", "Clique automático enviado para $appLabel", 2500L)
                        }
                        ClickerMode.SWIPE_DOWN -> {
                            dispatchSwipeDownInBounds(targetBounds)
                            ClickCertoDiagLog.logThrottled("fixed_exec", "GESTOS", "Arraste automático enviado para $appLabel", 2500L)
                        }
                        ClickerMode.ALTERNATE -> {
                            if (alternateSwipe) {
                                dispatchSwipeDownInBounds(targetBounds)
                                ClickCertoDiagLog.logThrottled("fixed_exec", "GESTOS", "Arraste alternado enviado para $appLabel", 2500L)
                            } else {
                                dispatchTapInBounds(targetBounds, settings.tapXRatio, settings.tapYRatio)
                                ClickCertoDiagLog.logThrottled("fixed_exec", "GESTOS", "Clique alternado enviado para $appLabel", 2500L)
                            }
                            alternateSwipe = !alternateSwipe
                        }
                    }
                } else if (lastTargetInForegroundForClicker) {
                    // Saiu temporariamente do app alvo (ou fechou a UI do Click Certo): mantém ativo em 2º plano em espera,
                    // sem disparar gestos fora do app alvo, retomando automaticamente quando voltar.
                    lastTargetInForegroundForClicker = false
                    val appLabel = DriverSettings.appNameFromPackage(settings.clickerTargetPackage)
                    ClickCertoDiagLog.logThrottled(
                        key = "fixed_standby",
                        tag = "CLICADOR",
                        message = "$appLabel fora de foco -> clicador mantido ativo em 2º plano",
                        minIntervalMs = 5000L
                    )
                }
            }

            val waitingTarget = settings.clickerEnabled && !isBarPlaying && !lastTargetInForegroundForClicker
            val delayMs = if (paused || waitingTarget) 550L else (settings.intervalSec.coerceAtLeast(1)) * 1000L
            clickerLoopScheduled = true
            handler.postDelayed(this, delayMs)
        }
    }

    override fun onServiceConnected() {
        super.onServiceConnected()
        isNativeScreenshotBlocked = false
        lastNativeScreenshotError = null
        overlayManager = FloatingOverlayManager(this)
        voiceSpeaker = RideVoiceSpeaker(this)
        floatingClicker = FloatingClickerController(
            context = this,
            onDispatchGesture = { path, durationMs ->
                dispatchServiceGesture(path, durationMs)
            },
            isPausedByRide = { isClickerPausedNow() },
            onPlayingStateChanged = { playing ->
                if (playing) {
                    touchPausedUntilMs = 0L
                }
                val activeNow = isAnyClickerActive() && !isSensitiveAppActive
                lastClickerActiveState = activeNow
                ensureTouchWatcherState(activeNow)
                ensureClickerLoopIfNeeded()
            },
            resolveTargetBounds = {
                val s = getSettingsFast()
                findWindowBounds(s.clickerTargetPackage)
            },
            isExecutionAllowed = {
                val s = getSettingsFast()
                checkClickerExecutionAllowed(s.clickerTargetPackage)
            },
            onAutoPausedByAppExit = { reason ->
                ClickCertoDiagLog.log("CLICADOR", "Barra flutuante pausada: $reason")
                lastScanStatus = "Clicador pausado: $reason"
            },
            onCloseAndDisableClicker = {
                stopAndDisableClickerCompletely()
            }
        )
        currentService = this
        cachedSettings = RideStorage.loadSettings(this)
        lastSettingsLoadMs = SystemClock.elapsedRealtime()
        settingsCacheDirty = false
        try {
            val info = (serviceInfo ?: AccessibilityServiceInfo()).apply {
                eventTypes = AccessibilityEvent.TYPE_WINDOW_STATE_CHANGED or
                    AccessibilityEvent.TYPE_WINDOW_CONTENT_CHANGED or
                    AccessibilityEvent.TYPE_WINDOWS_CHANGED or
                    AccessibilityEvent.TYPE_VIEW_CLICKED or
                    AccessibilityEvent.TYPE_VIEW_LONG_CLICKED or
                    AccessibilityEvent.TYPE_VIEW_SCROLLED or
                    AccessibilityEvent.TYPE_VIEW_TEXT_CHANGED or
                    AccessibilityEvent.TYPE_VIEW_FOCUSED or
                    AccessibilityEvent.TYPE_NOTIFICATION_STATE_CHANGED
                feedbackType = AccessibilityServiceInfo.FEEDBACK_GENERIC
                notificationTimeout = 0L
                // Mantém compatibilidade com clones/perfis da 99; filtra imediatamente em <0.1ms e nunca inspeciona apps bancários.
                packageNames = null
                flags = AccessibilityServiceInfo.FLAG_RETRIEVE_INTERACTIVE_WINDOWS or
                    AccessibilityServiceInfo.FLAG_INCLUDE_NOT_IMPORTANT_VIEWS or
                    AccessibilityServiceInfo.FLAG_REPORT_VIEW_IDS
            }
            serviceInfo = info
            lastScanStatus = "Leitor conectado (Uber / 99 / InDrive)"
            ClickCertoDiagLog.log(
                "SERVIÇO",
                "AccessibilityService conectado (evt=0x${info.eventTypes.toString(16)}, flags=0x${info.flags.toString(16)}, overlay=${Settings.canDrawOverlays(this)}, ler99=${cachedSettings.read99Enabled}, voz=${cachedSettings.voiceReadEnabled})"
            )
        } catch (e: Throwable) {
            lastScanStatus = "Erro ao configurar leitor: ${e.javaClass.simpleName}"
            ClickCertoDiagLog.log("SERVIÇO", "Falha ao configurar AccessibilityService: ${e.javaClass.simpleName}")
        }
        isServiceRunning = true
        val hadSavedAutoPlay = cachedSettings.clickerEnabled || cachedSettings.floatingBarKeepPlaying
        if (hadSavedAutoPlay) {
            cachedSettings = cachedSettings.copy(
                clickerEnabled = false,
                floatingBarKeepPlaying = false
            )
            RideStorage.saveSettings(this, cachedSettings)
            lastSettingsLoadMs = SystemClock.elapsedRealtime()
            settingsCacheDirty = false
            ClickCertoDiagLog.log(
                "CLICADOR",
                "Clicador automático pausado ao conectar Acessibilidade para evitar toques indesejados"
            )
        }
        syncClickerStateFromSettings()
        if (cachedSettings.floatingBarKeepOpen &&
            !isSensitiveAppActive &&
            Settings.canDrawOverlays(this)
        ) {
            floatingClicker?.show(autoStartIfSaved = false)
        }
        KeepAliveAutomationService.setPausedByBankMode(applicationContext, false)
        KeepAliveAutomationService.sync(applicationContext)
        RadarMonitorController.syncState(applicationContext, this, voiceSpeaker)
    }

    private fun processRootNode(
        pkg: String,
        root: AccessibilityNodeInfo,
        bounds: Rect,
        settings: DriverSettings,
        scannedNodeHashes: MutableSet<Int>,
        foundOfferPackages: MutableSet<String>,
        refreshKey: String = appSlotKey(pkg),
        forceRefreshNode: Boolean = false,
        windowId: Int = -1,
        windowType: Int = -1,
        windowIsActive: Boolean = false,
        windowIsFocused: Boolean = false,
        windowLayer: Int = -1
    ): Boolean {
        val readingEnabled = isPackageEnabledForReading(pkg, settings)
        val appName = DriverSettings.appNameFromPackage(pkg)
        if (!readingEnabled) {
            if (appName == "99" && isAnyClickerActive(settings)) {
                val isTinyShortcut = windowType == AccessibilityWindowInfo.TYPE_SYSTEM &&
                    bounds.width() in 1 until 260 &&
                    bounds.height() in 1 until 260
                if (isTinyShortcut) return false
                val cueLines = try { RideParser.extractOfferCardLines(root, pkg, bounds) } catch (_: Throwable) { emptyList() }
                if (cueLines.isNotEmpty()) {
                    if (is99IncomingRideCardEvidence(cueLines)) {
                        pauseClickerFor99CueIfNew(settings, reason = "cartaz_99")
                    } else {
                        was99OfferEvidenceVisible = false
                    }
                } else if (isSameMonitoredApp(pkg, settings.clickerTargetPackage)) {
                    val ocrBounds = if (bounds.width() < 260 || bounds.height() < 260) {
                        last99WindowBounds?.takeIf { it.width() >= 260 && it.height() >= 260 } ?: Rect()
                    } else {
                        bounds
                    }
                    maybeRunOcrFallback(
                        pkg = pkg,
                        bounds = ocrBounds,
                        settings = settings,
                        triggerReason = "pausa_99_clicador",
                        pauseOnlyFor99Clicker = true,
                        winType = windowType
                    )
                }
            }
            return false
        }
        val appKey = appSlotKey(pkg)
        val nodeIdentity = System.identityHashCode(root)
        if (!scannedNodeHashes.add(nodeIdentity)) return false
        lastSeenAppPackage = pkg
        var cardLines: List<String>
        var offer: RideOffer?
        try {
            cardLines = RideParser.extractOfferCardLines(root, pkg, bounds)
            offer = if (cardLines.isNotEmpty()) RideParser.parseRideOffer(pkg, cardLines) else null
            if (offer == null) {
                // Só força root.refresh() em mudança real de janela ou quando já há indício de cartaz (evita travar em mapa parado)
                val nowRefresh = SystemClock.elapsedRealtime()
                val lastRefresh = lastRefreshByPackageMs[refreshKey] ?: 0L
                val minRefreshInterval = if (cardLines.isNotEmpty()) 250L else 450L
                if (forceRefreshNode || (nowRefresh - lastRefresh) >= minRefreshInterval) {
                    lastRefreshByPackageMs[refreshKey] = nowRefresh
                    val refreshed = try { root.refresh() } catch (_: Exception) { false }
                    if (refreshed) {
                        cardLines = RideParser.extractOfferCardLines(root, pkg, bounds)
                        offer = if (cardLines.isNotEmpty()) RideParser.parseRideOffer(pkg, cardLines) else null
                    }
                }
            }
        } catch (t: Throwable) {
            perAppDiagStatus[appName] = "$appName: erro (${t.javaClass.simpleName})"
            updateCombinedDiagStatus()
            ClickCertoDiagLog.logThrottled(
                key = "tree_err_$appName",
                tag = "ERRO",
                message = "$appName erro ao ler árvore: ${t.javaClass.simpleName}: ${t.message?.take(60).orEmpty()}",
                minIntervalMs = 3_000L
            )
            maybeRunOcrFallback(pkg, bounds, settings, triggerReason = "excecao_arvore", winType = windowType)
            return false
        }
        if (cardLines.isEmpty()) {
            try { checkInTripTransition(appKey, root) } catch (_: Throwable) {}
            try {
                val allNodesTexts = ArrayList<String>(48)
                RideParser.collectNodes(root, allNodesTexts, maxNodes = 70)
                val joinedTree = allNodesTexts.joinToString(" ").lowercase()
                if (inTripConfirmKeywords.any { joinedTree.contains(it) } ||
                    joinedTree.contains("cheguei no embarque") ||
                    joinedTree.contains("cheguei ao local") ||
                    joinedTree.contains("chegou ao local") ||
                    joinedTree.contains("cheguei") ||
                    joinedTree.contains("aguardando passageiro") ||
                    joinedTree.contains("contatar passageiro") ||
                    joinedTree.contains("a caminho") ||
                    joinedTree.contains("cheguei no destino")
                ) {
                    activeRideOrNavigationUntilMs = System.currentTimeMillis() + 8_000L
                    pauseClickerForRide(pkg, appName, settings, "tela_em_viagem_ou_navegacao")
                }
            } catch (_: Throwable) {}
            if (appName == "99") {
                if (!ocrActiveOfferApps.containsKey(appKey)) {
                    was99OfferEvidenceVisible = false
                }
                ClickCertoDiagLog.logThrottled(
                    key = "99_tree_dump",
                    tag = "99_DUMP",
                    message = RideParser.build99TreeDiagnosticDump(
                        root = root,
                        windowId = windowId,
                        winType = windowType,
                        pkg = pkg,
                        bounds = bounds,
                        isActive = windowIsActive,
                        isFocused = windowIsFocused,
                        layer = windowLayer
                    ),
                    minIntervalMs = 5_000L
                )
            }
            ClickCertoDiagLog.logThrottled(
                key = "tree_empty_$appName",
                tag = "ÁRVORE",
                message = "$appName árvore consultada ($refreshKey): 0 linhas de cartaz",
                minIntervalMs = 3_500L
            )
            val isTinyFloatingShortcut = windowType == AccessibilityWindowInfo.TYPE_SYSTEM &&
                bounds.width() in 1 until 260 &&
                bounds.height() in 1 until 260
            if (isTinyFloatingShortcut) {
                return false
            }
            val ocrBounds = if (appName == "99" && (bounds.width() < 260 || bounds.height() < 260)) {
                last99WindowBounds?.takeIf { it.width() >= 260 && it.height() >= 260 } ?: Rect()
            } else {
                bounds
            }
            maybeRunOcrFallback(pkg, ocrBounds, settings, triggerReason = "arvore_vazia", winType = windowType)
            val nowMono = SystemClock.elapsedRealtime()
            val lastDiag = lastDiagByAppMs[appName] ?: 0L
            if ((nowMono - lastDiag) >= 2_500L) {
                lastDiagByAppMs[appName] = nowMono
                perAppDiagStatus[appName] = if (appName == "99" && !isAutoOcrReady()) {
                    "99: sem textos na árvore (ative Captura OCR no app)"
                } else {
                    "$appName: monitorando"
                }
                updateCombinedDiagStatus()
            }
            return false
        }

        if (offer == null) {
            try {
                val allNodesTexts = ArrayList<String>(48)
                RideParser.collectNodes(root, allNodesTexts, maxNodes = 70)
                val joinedTree = allNodesTexts.joinToString(" ").lowercase()
                if (inTripConfirmKeywords.any { joinedTree.contains(it) } ||
                    joinedTree.contains("cheguei no embarque") ||
                    joinedTree.contains("cheguei ao local") ||
                    joinedTree.contains("chegou ao local") ||
                    joinedTree.contains("cheguei") ||
                    joinedTree.contains("aguardando passageiro") ||
                    joinedTree.contains("contatar passageiro") ||
                    joinedTree.contains("a caminho") ||
                    joinedTree.contains("cheguei no destino")
                ) {
                    activeRideOrNavigationUntilMs = System.currentTimeMillis() + 8_000L
                    pauseClickerForRide(pkg, appName, settings, "tela_em_viagem_ou_navegacao")
                }
            } catch (_: Throwable) {}
            val hasFare = cardLines.any { it.contains("R$", ignoreCase = true) }
            val pairsCount = try { RideParser.extractTimeDistancePairsCount(cardLines) } catch (_: Throwable) { -1 }
            perAppDiagStatus[appName] = "$appName: cartaz (${cardLines.size} txt, R$=${if (hasFare) "sim" else "não"}, pares=$pairsCount)"
            updateCombinedDiagStatus()
            if (appName == "99") {
                if (is99IncomingRideCardEvidence(cardLines)) {
                    pauseClickerFor99CueIfNew(settings, reason = "cartaz_99")
                } else {
                    was99OfferEvidenceVisible = false
                }
            }
            ClickCertoDiagLog.logThrottled(
                key = "tree_no_offer_$appName",
                tag = "ÁRVORE",
                message = "$appName árvore consultada ($refreshKey): ${cardLines.size} linhas, R$=${if (hasFare) "sim" else "não"}, pares=$pairsCount (oferta não validada)",
                minIntervalMs = 3_000L
            )
            maybeRunOcrFallback(pkg, bounds, settings, triggerReason = "oferta_nao_validada", winType = windowType)
            return false
        }

        activeRideOrNavigationUntilMs = 0L

        // Não sobrescreve uma leitura OCR exata (com selos reais do mapa) por uma estimativa A11Y sem selos
        if (offer.metricsEstimated && ocrActiveOfferApps.containsKey(appKey)) {
            activeOfferLastSeenMs[appKey] = SystemClock.elapsedRealtime()
            missedOfferScanCount[appKey] = 0
            foundOfferPackages?.add(appKey)
            return true
        }

        // No inDrive, quando a Acessibilidade não conseguiu ler os dois selos do mapa (ex.: "11 min / 10,9 km"
        // e "45 min / 42,1 km") e caiu em estimativa baseada no R$/km arredondado, tenta o OCR ANTES de abrir
        // o pop-up (assim o pop-up não cobre os selos). Se o OCR falhar ou não encontrar selos, cai no fallback.
        if (offer.metricsEstimated && appName == "InDrive" && ScreenCaptureOcrService.isCaptureActive) {
            val hasOpenAppOverlay = ::overlayManager.isInitialized && appKey in overlayManager.getActivePackages()
            if (!hasOpenAppOverlay) {
                foundOfferPackages?.add(appKey)
                maybeRunOcrFallback(
                    pkg = pkg,
                    bounds = bounds,
                    settings = settings,
                    triggerReason = "indrive_estimativa_sem_selos",
                    fallbackEstimatedOffer = offer,
                    winType = windowType
                )
                return true
            }
        }

        // Acessibilidade leu a oferta com sucesso: assume controle normal sobre o overlay
        ocrActiveOfferApps.remove(appKey)
        ocrNoMatchCountByApp.remove(appKey)
        if (offer.metricsEstimated) {
            estimatedA11yOfferApps[appKey] = appKey
        } else {
            estimatedA11yOfferApps.remove(appKey)
        }
        val finalOffer = if (
            appName == "99" &&
            !offer.preferBottomPopup &&
            has99SolicitacoesWindowSignal(root, pkg)
        ) {
            offer.copy(preferBottomPopup = true)
        } else {
            offer
        }
        return handleDetectedOffer(
            pkg = pkg,
            appKey = appKey,
            appName = appName,
            offer = finalOffer,
            bounds = bounds,
            settings = settings,
            foundOfferPackages = foundOfferPackages,
            source = if (finalOffer.metricsEstimated) "A11Y-EST" else "A11Y",
            winType = windowType
        )
    }

    private fun has99SolicitacoesWindowSignal(root: AccessibilityNodeInfo?, pkg: String): Boolean {
        if (!DriverSettings.is99Package(pkg)) return false
        fun scanNodeTree(start: AccessibilityNodeInfo?, maxVisits: Int): Boolean {
            if (start == null) return false
            val queue = ArrayDeque<AccessibilityNodeInfo>()
            queue.add(start)
            var visited = 0
            while (queue.isNotEmpty() && visited < maxVisits) {
                val n = queue.removeFirst()
                visited++
                val t = try { n.text?.toString().orEmpty() } catch (_: Throwable) { "" }
                if (t.isNotEmpty() && RideParser.is99SolicitacoesListLayout(pkg, t)) return true
                val d = try { n.contentDescription?.toString().orEmpty() } catch (_: Throwable) { "" }
                if (d.isNotEmpty() && RideParser.is99SolicitacoesListLayout(pkg, d)) return true
                val count = try { n.childCount } catch (_: Throwable) { 0 }
                for (i in 0 until count) {
                    val child = try { n.getChild(i) } catch (_: Throwable) { null } ?: continue
                    queue.add(child)
                }
            }
            return false
        }
        if (scanNodeTree(root, 180)) return true
        val windowList = try { windows } catch (_: Throwable) { emptyList() }
        for (w in windowList) {
            val wr = try { w.root } catch (_: Throwable) { null } ?: continue
            val wPkg = resolveWindowPackageName(w, wr, pkg) ?: continue
            if (!isSameMonitoredApp(wPkg, pkg)) continue
            if (scanNodeTree(wr, 140)) return true
        }
        return false
    }

    private fun maybeRunOcrFallback(
        pkg: String,
        bounds: Rect,
        settings: DriverSettings,
        triggerReason: String = "arvore_vazia",
        fallbackEstimatedOffer: RideOffer? = null,
        pauseOnlyFor99Clicker: Boolean = false,
        winType: Int = AccessibilityWindowInfo.TYPE_APPLICATION
    ) {
        val appName = DriverSettings.appNameFromPackage(pkg)
        val appKey = appSlotKey(pkg)
        val showFallbackEstimated = {
            val est = fallbackEstimatedOffer
            if (!pauseOnlyFor99Clicker && est != null && !isSensitiveAppActive && isServiceRunning) {
                handler.post {
                    if (!isSensitiveAppActive && isServiceRunning && !ocrActiveOfferApps.containsKey(appKey)) {
                        estimatedA11yOfferApps[appKey] = appKey
                        handleDetectedOffer(
                            pkg = pkg,
                            appKey = appKey,
                            appName = appName,
                            offer = est,
                            bounds = bounds,
                            settings = getSettingsFast(),
                            foundOfferPackages = null,
                            source = "A11Y-EST",
                            winType = winType
                        )
                    }
                }
            }
        }
        if (!isMonitoredPackage(pkg)) return
        val allowFor99PauseOnly = pauseOnlyFor99Clicker && appName == "99" && isAnyClickerActive(settings)
        if (!isPackageEnabledForReading(pkg, settings) && !allowFor99PauseOnly) {
            ClickCertoDiagLog.logThrottled(
                key = "ocr_skip_disabled_$appName",
                tag = "OCR",
                message = "$appName OCR pulado ($triggerReason): leitura desativada",
                minIntervalMs = 6_000L
            )
            return
        }
        if (!isServiceRunning || isSensitiveAppActive) {
            ClickCertoDiagLog.logThrottled(
                key = "ocr_skip_guard_$appName",
                tag = "OCR",
                message = "$appName OCR pulado ($triggerReason): serviceRunning=$isServiceRunning, pausaSeguranca=$isSensitiveAppActive",
                minIntervalMs = 6_000L
            )
            return
        }
        if (isNativeScreenshotBlocked && nativeScreenshotBlockedAtMs > 0L &&
            (SystemClock.elapsedRealtime() - nativeScreenshotBlockedAtMs) >= 30_000L
        ) {
            isNativeScreenshotBlocked = false
            nativeScreenshotBlockedAtMs = 0L
        }
        val canUseMediaProjection = ScreenCaptureOcrService.isCaptureActive
        val canUseNativeA11yShot = Build.VERSION.SDK_INT >= Build.VERSION_CODES.R &&
            isServiceRunning &&
            !isNativeScreenshotBlocked
        if (!canUseMediaProjection && !canUseNativeA11yShot) {
            val errDetail = (lastNativeScreenshotError ?: ScreenCaptureOcrService.lastCaptureError)
                ?.let { " | erro=$it" }
                .orEmpty()
            ClickCertoDiagLog.logThrottled(
                key = "ocr_skip_inactive_$appName",
                tag = "OCR",
                message = "$appName OCR pulado ($triggerReason): captura inativa$errDetail",
                minIntervalMs = 6_000L
            )
            showFallbackEstimated()
            return
        }

        val hasOpenAppOverlay = ::overlayManager.isInitialized && appKey in overlayManager.getActivePackages()
        val isOcrOverlayOpen = hasOpenAppOverlay && ocrActiveOfferApps.containsKey(appKey)
        val isEstimatedOverlayOpen = hasOpenAppOverlay && estimatedA11yOfferApps.containsKey(appKey)
        if (hasOpenAppOverlay && !isOcrOverlayOpen && !isEstimatedOverlayOpen) {
            ClickCertoDiagLog.logThrottled(
                key = "ocr_skip_a11y_popup_$appName",
                tag = "OCR",
                message = "$appName OCR pulado ($triggerReason): pop-up A11Y já aberto",
                minIntervalMs = 5_000L
            )
            return
        }

        val (fullW, fullH) = resolveFullDisplaySize()
        val effectiveBounds = resolveBestAppPaneBounds(pkg, bounds, winType)
            ?: Rect(0, 0, fullW, fullH)
        val region = TabletSplitOcrExtractor.resolveRegionForBounds(effectiveBounds, fullW, fullH)
        val minCooldownMs = if (hasOpenAppOverlay) 1_100L else 550L
        val nowMono = SystemClock.elapsedRealtime()
        val lastAttempt = lastOcrAttemptByRegionMs[region.name] ?: 0L
        if (lastAttempt > 0L && (nowMono - lastAttempt) < minCooldownMs) {
            ClickCertoDiagLog.logThrottled(
                key = "ocr_skip_cd_${appName}_${region.name}",
                tag = "OCR",
                message = "$appName OCR em cooldown (${region.label}): ${nowMono - lastAttempt}ms/${minCooldownMs}ms",
                minIntervalMs = 6_000L
            )
            showFallbackEstimated()
            return
        }
        if (ocrInProgress.get()) {
            val startedAt = ocrStartedAtMs.get()
            if (startedAt > 0L && (nowMono - startedAt) >= 8_000L) {
                ocrInProgress.set(false)
                ocrStartedAtMs.set(0L)
                ClickCertoDiagLog.logThrottled(
                    key = "ocr_watchdog_reset",
                    tag = "OCR",
                    message = "Watchdog: captura OCR anterior excedeu 8s e foi destravada automaticamente",
                    minIntervalMs = 8_000L
                )
            }
        }
        if (!ocrInProgress.compareAndSet(false, true)) {
            ClickCertoDiagLog.logThrottled(
                key = "ocr_skip_busy_${appName}_${region.name}",
                tag = "OCR",
                message = "$appName OCR pulado (${region.label}): leitura anterior ainda em andamento",
                minIntervalMs = 5_000L
            )
            showFallbackEstimated()
            return
        }
        ocrStartedAtMs.set(nowMono)
        lastOcrAttemptByRegionMs[region.name] = nowMono
        val overlayRectsAtStart = if (::overlayManager.isInitialized) {
            overlayManager.getActiveOverlayScreenRects()
        } else {
            emptyList()
        }

        val handleCapturedFrame: (ScreenCaptureOcrService.CapturedFrame?) -> Unit = handleCaptured@{ frame ->
            if (frame == null) {
                ClickCertoDiagLog.logThrottled(
                    key = "ocr_frame_null_${appName}_${region.name}",
                    tag = "OCR",
                    message = "$appName OCR (${region.label}): frame=null (nenhuma imagem nova recebida da tela)",
                    minIntervalMs = 4_000L
                )
                ocrInProgress.set(false)
                showFallbackEstimated()
                return@handleCaptured
            }
            if (!isServiceRunning || isSensitiveAppActive || !isMonitoredPackage(pkg)) {
                ClickCertoDiagLog.logThrottled(
                    key = "ocr_frame_aborted_${appName}_${region.name}",
                    tag = "OCR",
                    message = "$appName OCR (${region.label}): frame descartado por pausa de segurança ou serviço parado",
                    minIntervalMs = 4_000L
                )
                try {
                    if (!frame.bitmap.isRecycled) frame.bitmap.recycle()
                } catch (_: Throwable) {
                }
                ocrInProgress.set(false)
                return@handleCaptured
            }
            val safeReleaseFrame = {
                try {
                    if (!frame.bitmap.isRecycled) frame.bitmap.recycle()
                } catch (_: Throwable) {
                }
                ocrInProgress.set(false)
            }
            val currentOverlayRects = if (::overlayManager.isInitialized) {
                overlayManager.getActiveOverlayScreenRects()
            } else {
                emptyList()
            }
            val excludedOverlayRects = overlayRectsAtStart + currentOverlayRects
            var ocrSaw99SolicitacoesList = false
            ocrExtractor.analyzeSplitRegion(
                fullScreenBitmap = frame.bitmap,
                paneBounds = effectiveBounds,
                region = region,
                packageName = pkg,
                settings = settings,
                screenWidth = frame.screenWidth,
                screenHeight = frame.screenHeight,
                shouldAbort = { !isServiceRunning || isSensitiveAppActive },
                excludeScreenRects = excludedOverlayRects,
                onRawLines = { _, rawLines, _ ->
                    if (appName == "99" && !isSensitiveAppActive && isServiceRunning) {
                        if (RideParser.is99SolicitacoesListLayout(pkg, rawLines.joinToString(" "))) {
                            ocrSaw99SolicitacoesList = true
                        }
                        val has99CardEvidence = is99IncomingRideCardEvidence(rawLines)
                        handler.post {
                            if (!isSensitiveAppActive && isServiceRunning) {
                                if (has99CardEvidence) {
                                    pauseClickerFor99CueIfNew(getSettingsFast(), reason = "ocr_cartaz_99")
                                } else if (rawLines.size >= 2 && !ocrActiveOfferApps.containsKey(appKey)) {
                                    was99OfferEvidenceVisible = false
                                }
                            }
                        }
                    }
                },
                onOffer = { result ->
                    try {
                        if (!isSensitiveAppActive && isServiceRunning) {
                            handler.post {
                                if (!isSensitiveAppActive && isServiceRunning) {
                                    if (pauseOnlyFor99Clicker) {
                                        if (appName == "99") {
                                            pauseClickerFor99CueIfNew(getSettingsFast(), reason = "ocr_oferta_99")
                                        }
                                        return@post
                                    }
                                    ocrNoMatchCountByApp.remove(appKey)
                                    val baseOffer = if (fallbackEstimatedOffer != null && result.offer.metricsEstimated) {
                                        fallbackEstimatedOffer
                                    } else {
                                        result.offer
                                    }
                                    val chosenOffer = if (appName == "99" && ocrSaw99SolicitacoesList && !baseOffer.preferBottomPopup) {
                                        baseOffer.copy(preferBottomPopup = true)
                                    } else {
                                        baseOffer
                                    }
                                    val upgradingFromEstimated = !chosenOffer.metricsEstimated && estimatedA11yOfferApps.containsKey(appKey)
                                    val chosenSource = if (baseOffer === fallbackEstimatedOffer) "A11Y-EST" else "OCR-${result.region.label}"
                                    if (chosenOffer.metricsEstimated) {
                                        estimatedA11yOfferApps[appKey] = appKey
                                    } else {
                                        estimatedA11yOfferApps.remove(appKey)
                                    }
                                    handleDetectedOffer(
                                        pkg = result.packageName,
                                        appKey = appKey,
                                        appName = appName,
                                        offer = chosenOffer,
                                        bounds = effectiveBounds,
                                        settings = getSettingsFast(),
                                        foundOfferPackages = null,
                                        source = chosenSource,
                                        allowEstimatedUpgrade = upgradingFromEstimated,
                                        onShown = {
                                            if (baseOffer !== fallbackEstimatedOffer) {
                                                ocrActiveOfferApps[appKey] = SystemClock.elapsedRealtime()
                                            }
                                        }
                                    )
                                }
                            }
                        }
                    } finally {
                        safeReleaseFrame()
                    }
                },
                onNoMatch = { reg, lineCount ->
                    if (lineCount == 0) {
                        ClickCertoDiagLog.logThrottled(
                            key = "ocr_empty_${appName}_${reg.name}",
                            tag = "OCR",
                            message = "$appName OCR (${reg.label}): 0 linhas lidas pelo ML Kit (possível tela preta/FLAG_SECURE ou recorte vazio)",
                            minIntervalMs = 4_500L
                        )
                    } else {
                        ClickCertoDiagLog.logThrottled(
                            key = "ocr_nomatch_${appName}_${reg.name}",
                            tag = "OCR",
                            message = "$appName OCR (${reg.label}, $triggerReason): $lineCount linhas sem oferta válida",
                            minIntervalMs = 5_000L
                        )
                        if (lineCount >= 2 && ocrActiveOfferApps.containsKey(appKey)) {
                            val misses = (ocrNoMatchCountByApp[appKey] ?: 0) + 1
                            ocrNoMatchCountByApp[appKey] = misses
                            if (misses >= 2) {
                                ClickCertoDiagLog.log(
                                    "OCR",
                                    "$appName OCR (${reg.label}): oferta não visível em $misses leituras -> fechando pop-up OCR"
                                )
                                val prevRideKey = activeOfferRideKey.remove(appKey)
                                if (prevRideKey != null) recentOfferShownMs.remove(prevRideKey)
                                dismissOverlayTracking(appKey)
                                clearOfferState(appKey)
                            }
                        }
                    }
                    safeReleaseFrame()
                    showFallbackEstimated()
                },
                onError = { reg, errMsg ->
                    ClickCertoDiagLog.logThrottled(
                        key = "ocr_err_${appName}_${reg.name}",
                        tag = "OCR",
                        message = "$appName OCR erro (${reg.label}): $errMsg",
                        minIntervalMs = 4_000L
                    )
                    safeReleaseFrame()
                    showFallbackEstimated()
                }
            )
        }
        val accepted = if (canUseMediaProjection) {
            ScreenCaptureOcrService.requestCaptureFrame(onResult = handleCapturedFrame) ||
                (canUseNativeA11yShot && captureNativeAccessibilityScreenshot(handleCapturedFrame))
        } else {
            captureNativeAccessibilityScreenshot(handleCapturedFrame)
        }
        if (!accepted) {
            ClickCertoDiagLog.logThrottled(
                key = "ocr_not_accepted_${appName}_${region.name}",
                tag = "OCR",
                message = "$appName OCR (${region.label}, $triggerReason): solicitação de captura recusada",
                minIntervalMs = 5_000L
            )
            ocrInProgress.set(false)
            showFallbackEstimated()
        }
    }

    private fun captureNativeAccessibilityScreenshot(
        onResult: (ScreenCaptureOcrService.CapturedFrame?) -> Unit
    ): Boolean {
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.R || !isServiceRunning || isSensitiveAppActive) {
            return false
        }
        val pm = getSystemService(Context.POWER_SERVICE) as? PowerManager
        if (pm?.isInteractive == false) {
            return false
        }
        return try {
            takeScreenshot(
                Display.DEFAULT_DISPLAY,
                ioExecutor,
                object : TakeScreenshotCallback {
                    override fun onSuccess(screenshot: ScreenshotResult) {
                        isNativeScreenshotBlocked = false
                        lastNativeScreenshotError = null
                        val hwBuffer = screenshot.hardwareBuffer
                        val colorSpace = screenshot.colorSpace
                        var hwBitmap: Bitmap? = null
                        var softBitmap: Bitmap? = null
                        try {
                            hwBitmap = Bitmap.wrapHardwareBuffer(hwBuffer, colorSpace)
                            if (hwBitmap == null) {
                                onResult(null)
                                return
                            }
                            softBitmap = hwBitmap.copy(Bitmap.Config.ARGB_8888, false)
                        } catch (t: Throwable) {
                            lastNativeScreenshotError = "wrap/copy ${t.javaClass.simpleName}"
                            softBitmap = null
                        } finally {
                            try {
                                if (hwBitmap != null && !hwBitmap.isRecycled) hwBitmap.recycle()
                            } catch (_: Throwable) {
                            }
                            try {
                                hwBuffer.close()
                            } catch (_: Throwable) {
                            }
                        }

                        val readyBitmap = softBitmap
                        if (readyBitmap == null) {
                            onResult(null)
                            return
                        }

                        val screenW = readyBitmap.width.coerceAtLeast(1)
                        val screenH = readyBitmap.height.coerceAtLeast(1)
                        val maxEdge = maxOf(screenW, screenH)
                        val finalBitmap = if (maxEdge > 1600) {
                            val scale = 1600f / maxEdge.toFloat()
                            val targetW = (screenW * scale).roundToInt().coerceAtLeast(128)
                            val targetH = (screenH * scale).roundToInt().coerceAtLeast(128)
                            try {
                                val scaled = Bitmap.createScaledBitmap(readyBitmap, targetW, targetH, true)
                                if (scaled !== readyBitmap && !readyBitmap.isRecycled) {
                                    readyBitmap.recycle()
                                }
                                scaled
                            } catch (_: Throwable) {
                                readyBitmap
                            }
                        } else {
                            readyBitmap
                        }
                        ClickCertoDiagLog.logThrottled(
                            key = "ocr_native_ok",
                            tag = "OCR",
                            message = "Captura automática via Acessibilidade OK (${finalBitmap.width}x${finalBitmap.height})",
                            minIntervalMs = 20_000L
                        )
                        onResult(
                            ScreenCaptureOcrService.CapturedFrame(
                                bitmap = finalBitmap,
                                screenWidth = screenW,
                                screenHeight = screenH
                            )
                        )
                    }

                    override fun onFailure(errorCode: Int) {
                        if (errorCode == ERROR_TAKE_SCREENSHOT_NO_ACCESSIBILITY_ACCESS) {
                            isNativeScreenshotBlocked = true
                            nativeScreenshotBlockedAtMs = SystemClock.elapsedRealtime()
                            lastNativeScreenshotError = "Sem permissão canTakeScreenshot (desative e reative Acessibilidade)"
                            ClickCertoDiagLog.logThrottled(
                                key = "ocr_native_noaccess",
                                tag = "OCR",
                                message = "OCR nativo sem permissão (code=$errorCode): desative e reative a Acessibilidade ou ative OCR manual",
                                minIntervalMs = 10_000L
                            )
                        } else if (errorCode == ERROR_TAKE_SCREENSHOT_INTERVAL_TIME_SHORT) {
                            ClickCertoDiagLog.logThrottled(
                                key = "ocr_native_short",
                                tag = "OCR",
                                message = "OCR nativo em intervalo mínimo do Android (1s)",
                                minIntervalMs = 6_000L
                            )
                        } else {
                            lastNativeScreenshotError = "code=$errorCode"
                            ClickCertoDiagLog.logThrottled(
                                key = "ocr_native_fail_$errorCode",
                                tag = "OCR",
                                message = "OCR nativo falhou (code=$errorCode)",
                                minIntervalMs = 6_000L
                            )
                        }
                        onResult(null)
                    }
                }
            )
            true
        } catch (t: Throwable) {
            lastNativeScreenshotError = "${t.javaClass.simpleName}: ${t.message?.take(40).orEmpty()}"
            ClickCertoDiagLog.logThrottled(
                key = "ocr_native_exc",
                tag = "OCR",
                message = "Falha ao chamar takeScreenshot: ${t.javaClass.simpleName}",
                minIntervalMs = 8_000L
            )
            false
        }
    }

    private fun handleDetectedOffer(
        pkg: String,
        appKey: String,
        appName: String,
        offer: RideOffer,
        bounds: Rect,
        settings: DriverSettings,
        foundOfferPackages: MutableSet<String>?,
        source: String = "A11Y",
        allowEstimatedUpgrade: Boolean = false,
        winType: Int = AccessibilityWindowInfo.TYPE_APPLICATION,
        onShown: (() -> Unit)? = null
    ): Boolean {
        val now = System.currentTimeMillis()
        val sameRideCooldownMs = 30_000L
        val normalizedOrigin = offer.originAddress
            .trim()
            .lowercase(java.util.Locale.ROOT)
            .replace(Regex("\\s+"), " ")
        val normalizedDest = offer.destinationAddress
            .trim()
            .lowercase(java.util.Locale.ROOT)
            .replace(Regex("\\s+"), " ")
        val fareFormatted = String.format(java.util.Locale.US, "%.2f", offer.fareBRL)
        val totalKmKey = String.format(java.util.Locale.US, "%.1f", offer.pickupDistanceKm + offer.tripDistanceKm)
        val totalMinKey = offer.pickupTimeMin + offer.tripTimeMin
        val signature = "${fareFormatted}_${totalKmKey}_${totalMinKey}_${normalizedOrigin}_$normalizedDest"

        val hasRealOrigin = normalizedOrigin.isNotBlank() && !normalizedOrigin.startsWith("embarque detectado")
        val hasRealDest = normalizedDest.isNotBlank() && !normalizedDest.startsWith("destino detectado")
        val rideIdentityKey = if (hasRealOrigin || hasRealDest) {
            "$appKey|$fareFormatted|${normalizedOrigin.take(36)}|${normalizedDest.take(36)}"
        } else {
            "$appKey|$fareFormatted|$totalKmKey"
        }

        // Limpa apenas registros com mais de 60s para manter a memória enxuta sem perder a janela de 30s
        val itShown = recentOfferShownMs.entries.iterator()
        while (itShown.hasNext()) {
            if ((now - itShown.next().value) >= 60_000L) {
                itShown.remove()
            }
        }
        val itSpoken = recentOfferSpokenMs.entries.iterator()
        while (itSpoken.hasNext()) {
            if ((now - itSpoken.next().value) >= 60_000L) {
                itSpoken.remove()
            }
        }

        val lastShownSame = recentOfferShownMs[rideIdentityKey] ?: 0L
        val popupCooldownMs = if (appName == "99") {
            if (hasRealOrigin || hasRealDest) 10_000L else 5_000L
        } else {
            sameRideCooldownMs
        }
        val visibleCooldownMs = if (appName == "99") popupCooldownMs else sameRideCooldownMs
        val dismissedCooldownMs = if (appName == "99") 12_000L else sameRideCooldownMs
        val withinSameRideWindow = popupCooldownMs > 0L && lastShownSame > 0L && (now - lastShownSame) < popupCooldownMs
        val dismissedSig = dismissedOfferSignatures[appKey]
        val dismissedAt = dismissedOfferTimestamps[appKey] ?: 0L
        val recentlyDismissedSame = (dismissedSig == signature || dismissedSig == rideIdentityKey) &&
            (now - dismissedAt) < dismissedCooldownMs
        val lastSig = lastOfferSignatures[appKey]
        val lastRideKey = lastRideIdentityKeys[appKey]
        val isSameOfferStillVisible = (signature == lastSig || rideIdentityKey == lastRideKey) &&
            (now - (lastOfferTimestamps[appKey] ?: 0L)) < visibleCooldownMs
        val nowMono = SystemClock.elapsedRealtime()
        if (!allowEstimatedUpgrade && (withinSameRideWindow || isSameOfferStillVisible || recentlyDismissedSame)) {
            if (appName == "99") {
                if (!isSameOfferStillVisible) {
                    pauseClickerFor99CueIfNew(settings, reason = "reaparicao_99")
                }
                was99OfferEvidenceVisible = true
                ClickCertoDiagLog.logThrottled(
                    key = "offer_suppressed_99",
                    tag = "99",
                    message = "Oferta 99 repetida/suprimida [$source] (janela=$withinSameRideWindow, visivel=$isSameOfferStillVisible, fechada=$recentlyDismissedSame, cd=${popupCooldownMs}ms, key=$rideIdentityKey)",
                    minIntervalMs = 4_000L
                )
            }
            activeOfferLastSeenMs[appKey] = nowMono
            missedOfferScanCount[appKey] = 0
            foundOfferPackages?.add(appKey)
            return true
        }
        lastOfferSignatures[appKey] = signature
        lastRideIdentityKeys[appKey] = rideIdentityKey
        lastOfferTimestamps[appKey] = now
        recentOfferShownMs[rideIdentityKey] = now
        dismissedOfferSignatures.remove(appKey)
        dismissedOfferTimestamps.remove(appKey)
        activeOfferShownMs[appKey] = nowMono
        activeOfferLastSeenMs[appKey] = nowMono
        activeOfferRideKey[appKey] = rideIdentityKey
        missedOfferScanCount[appKey] = 0
        foundOfferPackages?.add(appKey)

        val effectiveBounds = resolveBestAppPaneBounds(pkg, bounds, winType) ?: run {
            val (fullW, fullH) = resolveFullDisplaySize()
            Rect(0, 0, fullW, fullH)
        }

        val calc = RideCalculator.calculate(offer, settings)

        // Pausa o clicador autônomo IMEDIATAMENTE antes de exibir o pop-up (mínimo 10s na 99 Motorista)
        if (appName == "99") {
            was99OfferEvidenceVisible = true
            last99OfferCuePauseMs = now
        }
        pauseClickerForRide(pkg, appName, settings, source)

        // 1) PRIORIDADE MÁXIMA: exibe o pop-up flutuante imediatamente na main thread livre
        if (::overlayManager.isInitialized) {
            overlayManager.showSemaphorePopup(
                packageName = appKey,
                windowBounds = effectiveBounds,
                offer = offer,
                calc = calc,
                settings = settings,
                onUserDismissed = { dismissedPkg ->
                    markOfferDismissedByUser(dismissedPkg)
                },
                onError = { err ->
                    lastScanStatus = err
                    ClickCertoDiagLog.log("POPUP", "Erro ao exibir pop-up ($appName): $err")
                    recentOfferShownMs.remove(rideIdentityKey)
                    clearOfferState(appKey)
                    clearOverlayTracking(appKey)
                    val errNow = SystemClock.elapsedRealtime()
                    if ((errNow - lastOfferErrorToastMs) >= 6_000L) {
                        lastOfferErrorToastMs = errNow
                        handler.post {
                            try {
                                android.widget.Toast.makeText(
                                    applicationContext,
                                    err,
                                    android.widget.Toast.LENGTH_LONG
                                ).show()
                            } catch (_: Throwable) {
                            }
                        }
                    }
                },
                onMarkRiskHere = { _, onResult ->
                    ioExecutor.execute {
                        val coords = getLastKnownLocationSafe()
                        if (coords != null) {
                            val isNew = RideStorage.addRiskAreaAtLatLng(applicationContext, coords.first, coords.second)
                            onResult(true)
                            handler.post {
                                try {
                                    android.widget.Toast.makeText(
                                        applicationContext,
                                        if (isNew) "Local salvo como Área de Risco no mapa!" else "Este ponto já estava marcado como Área de Risco.",
                                        android.widget.Toast.LENGTH_SHORT
                                    ).show()
                                } catch (_: Throwable) {
                                }
                            }
                        } else {
                            onResult(false)
                            handler.post {
                                try {
                                    android.widget.Toast.makeText(
                                        applicationContext,
                                        "Sem sinal de GPS para marcar a área de risco.",
                                        android.widget.Toast.LENGTH_SHORT
                                    ).show()
                                } catch (_: Throwable) {
                                }
                            }
                        }
                    }
                }
            )
            onShown?.invoke()
        } else {
            ClickCertoDiagLog.log("POPUP", "ERRO: overlayManager não inicializado para $appName")
        }

        val rodizioTimeStatus = SpRodizioHelper.getTimeStatus(settings)
        val rodizioRouteHit = rodizioTimeStatus != RodizioStatus.NONE &&
            (SpRodizioHelper.isAddressLikelyCentroExpandido(offer.originAddress) ||
                SpRodizioHelper.isAddressLikelyCentroExpandido(offer.destinationAddress))
        val rodizioVoiceWarning = when {
            rodizioTimeStatus == RodizioStatus.ACTIVE && rodizioRouteHit -> "atenção rodízio no centro expandido"
            rodizioTimeStatus == RodizioStatus.ACTIVE -> "atenção rodízio ativo agora"
            rodizioTimeStatus == RodizioStatus.UPCOMING && rodizioRouteHit -> "rodízio começa em breve no trajeto"
            else -> null
        }

        // 2) Dispara leitura em voz alta imediatamente após o pop-up (sem esperar logs/formatação)
        val lastSpokenSame = recentOfferSpokenMs[rideIdentityKey] ?: 0L
        val alreadySpokenSame = (lastSpokenSame > 0L && (now - lastSpokenSame) < sameRideCooldownMs) ||
            ((lastSpokenSignatureByPkg[appKey] == signature || lastSpokenSignatureByPkg[appKey] == rideIdentityKey) &&
                (now - (lastSpokenSignatureAtMs[appKey] ?: 0L)) < sameRideCooldownMs)
        when {
            !settings.voiceReadEnabled -> {
                ClickCertoDiagLog.log("VOZ", "Ignorado ($appName): leitura por voz desativada nas configurações")
            }
            !::voiceSpeaker.isInitialized -> {
                ClickCertoDiagLog.log("VOZ", "ERRO ($appName): voiceSpeaker não inicializado")
            }
            alreadySpokenSame -> {
                ClickCertoDiagLog.log("VOZ", "Ignorado ($appName): mesma corrida já falada há menos de 30s")
            }
            else -> {
                recentOfferSpokenMs[rideIdentityKey] = now
                lastSpokenSignatureByPkg[appKey] = rideIdentityKey
                lastSpokenSignatureAtMs[appKey] = now
                val isLongTripNow = (settings.maxTripDistanceKm > 0.0 && calc.totalDistanceKm > settings.maxTripDistanceKm) ||
                    (settings.maxTripTimeMin > 0 && calc.totalTimeMin > settings.maxTripTimeMin)
                voiceSpeaker.speakRideVerdict(
                    fareBRL = offer.fareBRL,
                    verdict = calc.verdict,
                    appName = offer.appName,
                    rideKey = rideIdentityKey,
                    hasIntermediateStop = offer.hasIntermediateStop,
                    isCashPayment = offer.isCashPayment,
                    hasToll = offer.hasToll,
                    rodizioWarning = rodizioVoiceWarning,
                    rodizioVoiceIntervalMin = settings.rodizioVoiceIntervalMin,
                    intermunicipalCity = if (offer.isIntermunicipal) offer.intermunicipalCity.ifBlank { "fora de São Paulo" } else null,
                    isLongTrip = isLongTripNow
                )
            }
        }

        // Diagnóstico e status atualizados após pop-up e voz já terem sido disparados
        perAppDiagStatus[appName] = "$appName [$source]: ${RideCalculator.formatBRL(offer.fareBRL)} (${offer.category})"
        updateCombinedDiagStatus()
        ClickCertoDiagLog.log(
            if (source.startsWith("OCR")) "OCR" else if (appName == "99") "99" else "OFERTA",
            "$appName oferta detectada [$source]: ${RideCalculator.formatBRL(offer.fareBRL)} (${offer.category}, ${calc.totalDistanceKm.let { String.format(Locale.US, "%.1f", it) }}km, ${RideCalculator.formatBRL(calc.grossPerKm)}/km, ${RideCalculator.formatBRL(calc.grossPerHour)}/h, Líq ${RideCalculator.formatBRL(calc.netProfitBRL)})"
        )

        // Reinicia o timer de fechamento automático (teto de segurança; normalmente fecha assim que a corrida sai da tela)
        synchronized(dismissLock) {
            dismissRunnables.remove(appKey)?.let { handler.removeCallbacks(it) }
            val dismissTask = Runnable { dismissOverlayTracking(appKey) }
            dismissRunnables[appKey] = dismissTask
            handler.postDelayed(dismissTask, 18_000L)
        }
        ensureForegroundWatchdog()

        // 3) Histórico (busca GPS em segundo plano para nunca atrasar o pop-up)
        val savedCard = SavedRideCard(offer = offer, calc = calc, decision = "DETECTED")
        cancelFinalizeIgnoredOffer(appKey)
        pendingOffers[appKey] = PendingOffer(
            id = offer.id,
            timestampMs = now,
            savedCard = savedCard,
            rideIdentityKey = rideIdentityKey
        )
        ioExecutor.execute {
            try {
                val coords = getLastKnownLocationSafe()
                val enrichedCard = if (coords != null) {
                    val enrichedOffer = offer.copy(originLat = coords.first, originLng = coords.second)
                    savedCard.copy(offer = enrichedOffer)
                } else {
                    savedCard
                }
                RideStorage.saveCard(applicationContext, enrichedCard)
            } catch (_: Exception) {
            }
        }

        // 4) Alerta de Área de Risco (verifica embarque e destino em segundo plano)
        checkAndAlertRiskArea(appKey, offer, settings, rideIdentityKey)

        // 4.5) Modo Volta pra Casa (sinaliza, fala e opcionalmente aceita corridas rumo a casa)
        checkAndAlertGoingHome(appKey, offer, calc, settings, rideIdentityKey)

        // 5) Aceite automático inteligente (opcional, desligado por padrão)
        maybeTriggerAutoAccept(appKey, offer, calc, settings)
        return true
    }

    private fun checkAndAlertGoingHome(
        appKey: String,
        offer: RideOffer,
        calc: RideCalculation,
        settings: DriverSettings,
        rideIdentityKey: String
    ) {
        if (!settings.goingHomeEnabled) return
        val homeAddr = settings.goingHomeAddress.trim()
        var homeLat = settings.goingHomeLat
        var homeLng = settings.goingHomeLng
        if (homeLat == 0.0 && homeLng == 0.0 && homeAddr.isBlank()) return

        val offerId = offer.id
        ioExecutor.execute {
            try {
                if (homeLat == 0.0 && homeLng == 0.0 && homeAddr.isNotBlank()) {
                    val resolvedHome = resolveAddressLatLng(homeAddr) ?: return@execute
                    homeLat = resolvedHome.first
                    homeLng = resolvedHome.second
                    val latest = RideStorage.loadSettings(applicationContext)
                    if (latest.goingHomeAddress.trim().equals(homeAddr, ignoreCase = true) &&
                        !RideStorage.hasValidGoingHomeCoords(latest)
                    ) {
                        RideStorage.saveSettings(
                            applicationContext,
                            latest.copy(goingHomeLat = homeLat, goingHomeLng = homeLng)
                        )
                    }
                }
                if (homeLat == 0.0 || homeLng == 0.0) return@execute

                val destPt = resolveAddressLatLng(offer.destinationAddress) ?: return@execute
                val startPt = resolveAddressLatLng(offer.originAddress)
                    ?: (if (offer.originLat != null && offer.originLng != null) offer.originLat to offer.originLng else null)
                    ?: getLastKnownLocationSafe()

                val (headingHome, destDistKm) = RideStorage.isHeadingTowardHome(
                    startLat = startPt?.first,
                    startLng = startPt?.second,
                    destLat = destPt.first,
                    destLng = destPt.second,
                    homeLat = homeLat,
                    homeLng = homeLng,
                    minApproachKm = settings.goingHomeMinApproachKm
                )
                if (!headingHome) return@execute

                if (::overlayManager.isInitialized) {
                    overlayManager.updateGoingHomeBadge(appKey, destDistKm)
                }
                if (settings.goingHomeVoiceEnabled && settings.voiceReadEnabled && ::voiceSpeaker.isInitialized) {
                    voiceSpeaker.speakGoingHomeAlert(destDistKm)
                }

                if (settings.goingHomeAutoAccept && isAppAllowedForAutoAccept(appKey, settings)) {
                    val blockedByStop = settings.autoAcceptBlockStops && offer.hasIntermediateStop
                    val blockedByCash = settings.autoAcceptBlockCash && offer.isCashPayment
                    val blockedByOutSp = settings.autoAcceptBlockOutOfSp && offer.isIntermunicipal
                    val isLongTripBlock = (settings.maxTripDistanceKm > 0.0 && calc.totalDistanceKm > settings.maxTripDistanceKm) ||
                        (settings.maxTripTimeMin > 0 && calc.totalTimeMin > settings.maxTripTimeMin)
                    val blockedByLong = settings.autoAcceptBlockLongTrip && isLongTripBlock
                    val now = System.currentTimeMillis()
                    if (!blockedByStop && !blockedByCash && !blockedByOutSp && !blockedByLong && (now - lastAutoAcceptMs) >= 3_000L) {
                        val reason = "Volta pra casa (${String.format(Locale.US, "%.1f", destDistKm)} km)"
                        handler.post {
                            val activePending = pendingOffers[appKey] ?: return@post
                            if (activePending.id != offerId) return@post
                            performAutoAcceptClick(
                                pkg = appKey,
                                offerId = offerId,
                                fareBRL = offer.fareBRL,
                                speak = settings.voiceReadEnabled,
                                reasonLabel = reason,
                                attempt = 0,
                                rideIdentityKey = rideIdentityKey
                            )
                        }
                    }
                }
            } catch (_: Exception) {
            }
        }
    }

    private fun checkAndAlertRiskArea(
        pkg: String,
        offer: RideOffer,
        settings: DriverSettings,
        rideIdentityKey: String
    ) {
        val riskKeysSnapshot = if (settings.riskAreaAlertEnabled) {
            HashSet(settings.riskHexKeys.filter { !RideStorage.isSpHexExclusion(it) })
        } else {
            emptySet()
        }
        val rodizioStatus = SpRodizioHelper.getTimeStatus(settings)
        val checkRodizioGeo = rodizioStatus != RodizioStatus.NONE
        if (riskKeysSnapshot.isEmpty() && !checkRodizioGeo) return

        val alertMode = settings.riskAlertMode
        val offerId = offer.id
        val checkOrigin = alertMode == "either" || alertMode == "origin" || checkRodizioGeo
        val checkDest = alertMode == "either" || alertMode == "dest" || checkRodizioGeo

        ioExecutor.execute {
            val originPt = if (checkOrigin) {
                resolveAddressLatLng(offer.originAddress)
                    ?: (if (offer.originLat != null && offer.originLng != null) offer.originLat to offer.originLng else null)
            } else null
            val destPt = if (checkDest) {
                resolveAddressLatLng(offer.destinationAddress)
            } else null

            val originInRisk = riskKeysSnapshot.isNotEmpty() && originPt != null &&
                RideStorage.isLatLngInPreferredHex(originPt.first, originPt.second, riskKeysSnapshot)
            val destInRisk = riskKeysSnapshot.isNotEmpty() && destPt != null &&
                RideStorage.isLatLngInPreferredHex(destPt.first, destPt.second, riskKeysSnapshot)

            val riskMatched = riskKeysSnapshot.isNotEmpty() && when (alertMode) {
                "origin" -> originInRisk
                "dest" -> destInRisk
                else -> originInRisk || destInRisk
            }
            if (riskMatched) {
                val whereLabel = when {
                    originInRisk && destInRisk -> "Embarque e Destino"
                    originInRisk -> "Embarque"
                    else -> "Destino"
                }
                val bannerText = "⚠ Área de risco ($whereLabel) · Analisar valor"
                ClickCertoDiagLog.log("RISCO", "${offer.appName}: $bannerText [$rideIdentityKey]")

                handler.post {
                    val activePending = pendingOffers[pkg]
                    if (activePending != null && activePending.id == offerId) {
                        if (::overlayManager.isInitialized) {
                            overlayManager.updateRiskWarning(pkg, bannerText)
                        }
                    }
                    if (settings.voiceReadEnabled && ::voiceSpeaker.isInitialized) {
                        voiceSpeaker.speakRiskAlert(rideKey = rideIdentityKey)
                    }
                    try {
                        android.widget.Toast.makeText(
                            applicationContext,
                            "Corrida em área de risco ($whereLabel) — Analisar valor",
                            android.widget.Toast.LENGTH_LONG
                        ).show()
                    } catch (_: Throwable) {
                    }
                }
                return@execute
            }

            if (checkRodizioGeo) {
                val inCentro = (originPt != null && SpRodizioHelper.isInCentroExpandido(originPt.first, originPt.second)) ||
                    (destPt != null && SpRodizioHelper.isInCentroExpandido(destPt.first, destPt.second))
                if (inCentro) {
                    val label = if (rodizioStatus == RodizioStatus.ACTIVE) {
                        "⚠ RODÍZIO ATIVO no Centro Expandido (final ${settings.rodizioPlateLastDigit})"
                    } else {
                        "⏰ Rodízio em breve no Centro Expandido (final ${settings.rodizioPlateLastDigit})"
                    }
                    ClickCertoDiagLog.log("RODIZIO", "${offer.appName}: $label [$rideIdentityKey]")
                    handler.post {
                        val activePending = pendingOffers[pkg]
                        if (activePending != null && activePending.id == offerId && ::overlayManager.isInitialized) {
                            overlayManager.updateRiskWarning(pkg, label)
                        }
                    }
                }
            }
        }
    }

    private fun isAppAllowedForAutoAccept(pkg: String, settings: DriverSettings): Boolean {
        return when {
            DriverSettings.isUberPackage(pkg) -> settings.autoAcceptUber
            DriverSettings.is99Package(pkg) -> settings.autoAccept99
            DriverSettings.isInDrivePackage(pkg) -> settings.autoAcceptInDrive
            else -> false
        }
    }

    private fun resolveAddressLatLng(rawAddress: String): Pair<Double, Double>? {
        val cleaned = rawAddress.trim()
        if (cleaned.length < 6) return null
        val lower = cleaned.lowercase(Locale.ROOT)
        if (lower.startsWith("embarque detectado") || lower.startsWith("destino detectado")) return null
        val key = lower.replace(Regex("\\s+"), " ")
        synchronized(geocodeCache) {
            if (geocodeCache.containsKey(key)) return geocodeCache[key]
        }
        val query = if (lower.contains("são paulo") || lower.contains("sao paulo") || lower.contains("brasil")) {
            cleaned
        } else {
            "$cleaned, São Paulo - SP, Brasil"
        }
        val result: Pair<Double, Double>? = try {
            @Suppress("DEPRECATION")
            val geocoder = Geocoder(applicationContext, Locale("pt", "BR"))
            val hits = geocoder.getFromLocationName(query, 1)
            val first = hits?.firstOrNull()
            if (first != null) first.latitude to first.longitude else null
        } catch (_: Throwable) {
            null
        }
        synchronized(geocodeCache) {
            geocodeCache[key] = result
        }
        return result
    }

    private fun maybeTriggerAutoAccept(
        pkg: String,
        offer: RideOffer,
        calc: RideCalculation,
        settings: DriverSettings
    ) {
        val scheduleEnabled = settings.autoAcceptScheduleEnabled
        val inScheduleWindow = scheduleEnabled && RideStorage.isWithinAutoAcceptSchedule(settings)
        val autoAcceptActiveNow = if (scheduleEnabled) inScheduleWindow else settings.autoAcceptEnabled
        if (!autoAcceptActiveNow) {
            if (scheduleEnabled) {
                lastScanStatus = "Aceite por horário aguardando (${RideStorage.formatAutoAcceptScheduleWindow(settings)})"
            }
            return
        }
        if (!isAppAllowedForAutoAccept(pkg, settings)) return

        val now = System.currentTimeMillis()
        if ((now - lastAutoAcceptMs) < 3_000L) return

        if (settings.autoAcceptBlockStops && offer.hasIntermediateStop) {
            lastScanStatus = "Aceite auto bloqueado: corrida com parada"
            ClickCertoDiagLog.log("AUTO", "${offer.appName}: bloqueado por parada intermediária")
            return
        }
        if (settings.autoAcceptBlockCash && offer.isCashPayment) {
            lastScanStatus = "Aceite auto bloqueado: pagamento em dinheiro"
            ClickCertoDiagLog.log("AUTO", "${offer.appName}: bloqueado por pagamento em dinheiro")
            return
        }
        if (settings.autoAcceptBlockOutOfSp && offer.isIntermunicipal) {
            lastScanStatus = "Aceite auto bloqueado: destino fora de SP"
            ClickCertoDiagLog.log("AUTO", "${offer.appName}: bloqueado por destino intermunicipal (${offer.intermunicipalCity})")
            return
        }
        val isLongTripBlock = (settings.maxTripDistanceKm > 0.0 && calc.totalDistanceKm > settings.maxTripDistanceKm) ||
            (settings.maxTripTimeMin > 0 && calc.totalTimeMin > settings.maxTripTimeMin)
        if (settings.autoAcceptBlockLongTrip && isLongTripBlock) {
            lastScanStatus = "Aceite auto bloqueado: corrida acima do limite"
            ClickCertoDiagLog.log("AUTO", "${offer.appName}: bloqueado por distância/tempo máximo")
            return
        }

        val regionOnlyReturnHome = scheduleEnabled && inScheduleWindow && settings.autoAcceptScheduleRegionOnly
        if (!regionOnlyReturnHome) {
            // Precisa ser corrida excelente (verde) e superar todas as metas configuradas
            if (calc.verdict != RideVerdict.GREEN) return
            if (calc.grossPerKm < settings.autoAcceptMinPerKm) return
            if (calc.grossPerHour < settings.autoAcceptMinPerHour) return
            if (offer.fareBRL < settings.autoAcceptMinFare) return

            val parsedRating = offer.passengerRating.replace(",", ".").toDoubleOrNull()
            if (parsedRating != null && parsedRating < settings.autoAcceptMinRating) return
        }

        val effectiveRequireRegion = settings.autoAcceptRequireRegion || regionOnlyReturnHome
        if (effectiveRequireRegion && settings.preferredHexKeys.none { !RideStorage.isSpHexExclusion(it) }) {
            lastScanStatus = "Aceite auto pausado: marque regiões preferidas no mapa"
            return
        }

        val offerId = offer.id
        val preferredKeysSnapshot = HashSet(settings.preferredHexKeys)
        val regionMode = settings.autoAcceptRegionMode
        val schedulePrefix = if (inScheduleWindow) "Horário (${RideStorage.formatAutoAcceptScheduleWindow(settings)}) · " else ""

        ioExecutor.execute {
            val (regionOk, reasonLabel) = if (!effectiveRequireRegion) {
                true to "${schedulePrefix}Sem restrição de região"
            } else {
                val needOrigin = regionMode in setOf("origin", "either", "both")
                val needDest = regionMode in setOf("dest", "either", "both")
                val driverPt = if (regionMode == "either" || needOrigin) getLastKnownLocationSafe() else null

                val originPt = if (needOrigin) {
                    resolveAddressLatLng(offer.originAddress)
                        ?: (if (offer.originLat != null && offer.originLng != null) offer.originLat to offer.originLng else null)
                        ?: driverPt
                } else null
                val destPt = if (needDest) {
                    resolveAddressLatLng(offer.destinationAddress)
                } else null

                val driverInHex = driverPt != null && RideStorage.isLatLngInPreferredHex(driverPt.first, driverPt.second, preferredKeysSnapshot)
                val originInHex = originPt != null && RideStorage.isLatLngInPreferredHex(originPt.first, originPt.second, preferredKeysSnapshot)
                val destInHex = destPt != null && RideStorage.isLatLngInPreferredHex(destPt.first, destPt.second, preferredKeysSnapshot)

                when (regionMode) {
                    "dest" -> destInHex to "${schedulePrefix}Indo para sua região"
                    "origin" -> originInHex to "${schedulePrefix}Embarque na região"
                    "both" -> (originInHex && destInHex) to "${schedulePrefix}Embarque e destino na região"
                    else -> {
                        val inside = driverInHex || originInHex
                        val headingIn = destInHex
                        (inside || headingIn) to (if (inside) "${schedulePrefix}Dentro da região" else "${schedulePrefix}Indo para sua região")
                    }
                }
            }

            if (!regionOk) {
                lastScanStatus = "Corrida boa, mas fora e sem destino p/ sua região"
                return@execute
            }

            handler.post {
                val activePending = pendingOffers[pkg] ?: return@post
                if (activePending.id != offerId) return@post
                performAutoAcceptClick(
                    pkg = pkg,
                    offerId = offerId,
                    fareBRL = offer.fareBRL,
                    speak = settings.voiceReadEnabled,
                    reasonLabel = reasonLabel,
                    attempt = 0,
                    rideIdentityKey = activePending.rideIdentityKey
                )
            }
        }
    }

    private fun isSameMonitoredApp(a: String?, b: String): Boolean {
        if (a.isNullOrBlank()) return false
        if (a == b) return true
        return DriverSettings.isMonitoredPackage(a) && DriverSettings.appSlotKey(a) == DriverSettings.appSlotKey(b)
    }

    private fun normalizeButtonText(raw: String): String {
        val decomposed = java.text.Normalizer.normalize(raw, java.text.Normalizer.Form.NFD)
        return decomposed
            .replace(Regex("\\p{InCombiningDiacriticalMarks}+"), "")
            .replace(Regex("\\s+"), " ")
            .trim()
            .lowercase(Locale.ROOT)
    }

    private data class AcceptNodeCandidate(
        val node: AccessibilityNodeInfo,
        val clickableTarget: AccessibilityNodeInfo?,
        val score: Int,
        val top: Int,
        val normalizedLabel: String
    )

    private fun collectAcceptCandidates(
        node: AccessibilityNodeInfo?,
        windowBounds: Rect,
        out: MutableList<AcceptNodeCandidate>,
        depth: Int = 0
    ) {
        if (node == null || depth > 42 || out.size >= 40) return
        val txt = node.text?.toString()?.trim().orEmpty()
        val desc = node.contentDescription?.toString()?.trim().orEmpty()
        val rawLabel = if (txt.isNotEmpty()) txt else desc
        if (rawLabel.length in 2..65) {
            val normalized = normalizeButtonText(rawLabel)
            val looksLikeStreet = normalized.startsWith("rua ") ||
                normalized.startsWith("av ") ||
                normalized.startsWith("av. ") ||
                normalized.startsWith("avenida ") ||
                normalized.startsWith("estrada ") ||
                normalized.startsWith("rodovia ") ||
                normalized.startsWith("alameda ") ||
                normalized.startsWith("travessa ")
            val blocked = looksLikeStreet || isBlockedAcceptLabel(rawLabel, normalized)
            if (!blocked && (acceptClickRegex.containsMatchIn(rawLabel) || acceptClickRegex.containsMatchIn(normalized))) {
                val rect = Rect()
                try {
                    node.getBoundsInScreen(rect)
                } catch (_: Exception) {
                }
                val visible = try { node.isVisibleToUser } catch (_: Exception) { true }
                val enabled = try { node.isEnabled } catch (_: Exception) { true }
                if (visible && enabled && rect.width() > 4 && rect.height() > 4) {
                    var clickableTarget: AccessibilityNodeInfo? = null
                    var cur: AccessibilityNodeInfo? = node
                    var up = 0
                    val maxContainerH = maxOf(rect.height() * 4, 240)
                    val maxWinFractionH = if (windowBounds.height() > 0) (windowBounds.height() * 0.25f).toInt() else Int.MAX_VALUE
                    while (cur != null && up <= 7) {
                        val cClickable = try { cur.isClickable } catch (_: Exception) { false }
                        val cEnabled = try { cur.isEnabled } catch (_: Exception) { true }
                        if (cClickable && cEnabled) {
                            if (up == 0) {
                                clickableTarget = cur
                                break
                            }
                            val cRect = Rect()
                            try {
                                cur.getBoundsInScreen(cRect)
                            } catch (_: Exception) {
                            }
                            // Evita clicar no card inteiro da 99 quando apenas um ancestral grande é clickable
                            if (cRect.height() <= 0 || (cRect.height() <= maxContainerH && cRect.height() <= maxWinFractionH)) {
                                clickableTarget = cur
                            }
                            break
                        }
                        cur = try { cur.parent } catch (_: Exception) { null }
                        up++
                    }

                    var score = 10
                    if (clickableTarget != null) score += 100
                    if (acceptPrimaryRegex.containsMatchIn(rawLabel) || acceptPrimaryRegex.containsMatchIn(normalized)) {
                        score += 50
                    }
                    if (normalized == "aceitar" || normalized == "tenho interesse" || normalized == "confirmar" || normalized == "corresponder" || normalized == "escolher") {
                        score += 30
                    }
                    if (normalized != "escolher" && windowBounds.height() > 0 && rect.centerY() >= windowBounds.top + (windowBounds.height() * 0.42f)) {
                        score += 20
                    }
                    out.add(
                        AcceptNodeCandidate(
                            node = node,
                            clickableTarget = clickableTarget,
                            score = score,
                            top = rect.top,
                            normalizedLabel = normalized
                        )
                    )
                }
            }
        }
        val count = try { node.childCount } catch (_: Exception) { 0 }
        for (i in count - 1 downTo 0) {
            val child = try { node.getChild(i) } catch (_: Exception) { null } ?: continue
            collectAcceptCandidates(child, windowBounds, out, depth + 1)
        }
    }

    private fun findBestAcceptActionNode(roots: List<AccessibilityNodeInfo>): AcceptNodeCandidate? {
        val candidates = mutableListOf<AcceptNodeCandidate>()
        for (root in roots) {
            val wBounds = Rect()
            try {
                root.getBoundsInScreen(wBounds)
            } catch (_: Exception) {
            }
            collectAcceptCandidates(root, wBounds, candidates)
        }
        // Na lista "< Solicitações" da 99 ("Escolher"), prioriza sempre o 1º cartão do TOPO da tela (menor rect.top)
        return candidates.maxWithOrNull(
            compareBy<AcceptNodeCandidate> { it.score }
                .thenBy { -it.top }
        )
    }

    private fun performAutoAcceptClick(
        pkg: String,
        offerId: String,
        fareBRL: Double,
        speak: Boolean,
        reasonLabel: String = "Região preferida",
        attempt: Int = 0,
        rideIdentityKey: String = ""
    ) {
        val now = System.currentTimeMillis()
        if ((now - lastAutoAcceptMs) < 3_000L) return

        val roots = mutableListOf<AccessibilityNodeInfo>()
        val seenRootHashes = mutableSetOf<Int>()
        try {
            rootInActiveWindow?.let {
                val rPkg = resolveWindowPackageName(null, it, pkg)
                if (isSameMonitoredApp(rPkg, pkg) && seenRootHashes.add(System.identityHashCode(it))) {
                    roots.add(it)
                }
            }
        } catch (_: Exception) {
        }
        try {
            windows?.forEach { w ->
                val r = try { w.root } catch (_: Exception) { null }
                val rPkg = if (r != null) resolveWindowPackageName(w, r, pkg) else null
                if (r != null && isSameMonitoredApp(rPkg, pkg) && seenRootHashes.add(System.identityHashCode(r))) {
                    roots.add(r)
                }
            }
        } catch (_: Exception) {
        }

        val bestCandidate = findBestAcceptActionNode(roots)
        if (bestCandidate == null) {
            if (attempt < 1) {
                handler.postDelayed({
                    val activePending = pendingOffers[pkg] ?: return@postDelayed
                    if (activePending.id != offerId) return@postDelayed
                    performAutoAcceptClick(pkg, offerId, fareBRL, speak, reasonLabel, attempt + 1, rideIdentityKey)
                }, 220L)
            } else {
                lastScanStatus = "Aceite auto: botão Aceitar/Confirmar não encontrado"
            }
            return
        }

        var clicked = false
        val actionTarget = bestCandidate.clickableTarget
        if (actionTarget != null) {
            val cEnabled = try { actionTarget.isEnabled } catch (_: Exception) { true }
            if (cEnabled) {
                clicked = try {
                    actionTarget.performAction(AccessibilityNodeInfo.ACTION_CLICK)
                } catch (_: Exception) {
                    false
                }
            }
        }

        if (!clicked) {
            val rect = Rect()
            val targetForBounds = bestCandidate.clickableTarget ?: bestCandidate.node
            try {
                targetForBounds.getBoundsInScreen(rect)
            } catch (_: Exception) {
            }
            if (rect.width() <= 4 || rect.height() <= 4) {
                try {
                    bestCandidate.node.getBoundsInScreen(rect)
                } catch (_: Exception) {
                }
            }
            if (rect.width() > 4 && rect.height() > 4) {
                val path = Path().apply {
                    moveTo(rect.exactCenterX(), rect.exactCenterY())
                }
                clicked = dispatchServiceGesture(path, 60L, allowDuringRidePause = true)
            }
        }

        if (clicked) {
            lastAutoAcceptMs = now
            val appName = DriverSettings.appNameFromPackage(pkg)
            ClickCertoDiagLog.log(
                "AUTO_ACEITE",
                "Corrida aceita automaticamente: $appName ${RideCalculator.formatBRL(fareBRL)} ($reasonLabel)"
            )
            markPendingOfferDecision(
                pkg,
                "ACCEPTED",
                "ACEITA AUTOMATICAMENTE (${RideCalculator.formatBRL(fareBRL)}) · $reasonLabel",
                autoAccepted = true,
                autoAcceptReason = reasonLabel
            )
            val alreadySpoken30s = rideIdentityKey.isNotBlank() &&
                (now - (recentOfferSpokenMs[rideIdentityKey] ?: 0L)) < 30_000L
            if (speak && ::voiceSpeaker.isInitialized && !alreadySpoken30s) {
                if (rideIdentityKey.isNotBlank()) recentOfferSpokenMs[rideIdentityKey] = now
                voiceSpeaker.speakRideVerdict(
                    fareBRL,
                    RideVerdict.GREEN,
                    DriverSettings.appNameFromPackage(pkg),
                    rideKey = rideIdentityKey
                )
            }
        }
    }

    private fun getLastKnownLocationSafe(): Pair<Double, Double>? {
        val nowMono = SystemClock.elapsedRealtime()
        if (cachedLocationMs > 0L && (nowMono - cachedLocationMs) < 15_000L) {
            return cachedLocation
        }
        return try {
            val hasFine = ContextCompat.checkSelfPermission(
                this,
                Manifest.permission.ACCESS_FINE_LOCATION
            ) == PackageManager.PERMISSION_GRANTED
            val hasCoarse = ContextCompat.checkSelfPermission(
                this,
                Manifest.permission.ACCESS_COARSE_LOCATION
            ) == PackageManager.PERMISSION_GRANTED
            if (!hasFine && !hasCoarse) {
                cachedLocationMs = nowMono
                return null
            }

            val lm = getSystemService(Context.LOCATION_SERVICE) as? LocationManager ?: return null
            var best: Location? = null
            val providers = listOf(
                LocationManager.GPS_PROVIDER,
                LocationManager.NETWORK_PROVIDER,
                LocationManager.PASSIVE_PROVIDER
            )
            for (p in providers) {
                val loc = try { lm.getLastKnownLocation(p) } catch (_: Exception) { null } ?: continue
                if (best == null || loc.time > best.time) {
                    best = loc
                }
            }
            cachedLocation = best?.let { it.latitude to it.longitude }
            cachedLocationMs = nowMono
            cachedLocation
        } catch (_: Throwable) {
            null
        }
    }

    private fun clearOverlayTracking(appKey: String) {
        synchronized(dismissLock) {
            dismissRunnables.remove(appKey)?.let { handler.removeCallbacks(it) }
        }
        activeOfferShownMs.remove(appKey)
        activeOfferLastSeenMs.remove(appKey)
        missedOfferScanCount.remove(appKey)
        ocrActiveOfferApps.remove(appKey)
        estimatedA11yOfferApps.remove(appKey)
        ocrNoMatchCountByApp.remove(appKey)
        activeOfferRideKey.remove(appKey)
    }

    private fun dismissOverlayTracking(appKey: String) {
        clearOverlayTracking(appKey)
        if (::overlayManager.isInitialized) {
            overlayManager.dismissPopup(appKey)
        }
    }

    private fun clearOfferState(appKey: String) {
        lastOfferSignatures.remove(appKey)
        lastRideIdentityKeys.remove(appKey)
        lastOfferTimestamps.remove(appKey)
        if (appKey == DriverSettings.PACKAGE_99) {
            was99OfferEvidenceVisible = false
        }
    }

    private fun reconcileActiveOverlays(
        visiblePackages: Set<String>,
        foundOfferPackages: Set<String>,
        nowMono: Long,
        hasWindowSnapshot: Boolean
    ) {
        val activePkgs = if (::overlayManager.isInitialized) overlayManager.getActivePackages() else emptySet()
        val trackedPkgs = activePkgs + lastOfferSignatures.keys.toSet()

        for (appKey in trackedPkgs) {
            if (appKey in foundOfferPackages) {
                activeOfferLastSeenMs[appKey] = nowMono
                missedOfferScanCount[appKey] = 0
                continue
            }

            val isOverlayOpen = appKey in activePkgs
            val shownAt = activeOfferShownMs[appKey] ?: nowMono
            val lastSeenAt = activeOfferLastSeenMs[appKey] ?: shownAt
            val sinceShown = nowMono - shownAt
            val sinceLastSeen = nowMono - lastSeenAt

            if (hasWindowSnapshot && appKey !in visiblePackages) {
                // O aplicativo de corrida saiu da tela (fechou, minimizou ou trocou de app)
                if (isOverlayOpen) {
                    if (sinceShown >= 350L && sinceLastSeen >= 300L) {
                        dismissOverlayTracking(appKey)
                        clearOfferState(appKey)
                        scheduleFinalizeIgnoredOffer(appKey)
                    }
                } else if (sinceLastSeen >= 900L) {
                    clearOverlayTracking(appKey)
                    clearOfferState(appKey)
                    scheduleFinalizeIgnoredOffer(appKey)
                }
                continue
            }

            // Se o pop-up veio do OCR fallback, mantém aberto enquanto o app 99 continuar visível
            // (fecha ao tocar, aceitar/recusar, sair da 99, abrir banco ou no teto de 18s)
            if (isOverlayOpen && ocrActiveOfferApps.containsKey(appKey) && appKey in visiblePackages) {
                continue
            }

            val missed = (missedOfferScanCount[appKey] ?: 0) + 1
            missedOfferScanCount[appKey] = missed
            // A corrida sumiu da tela (expirou, foi pega por outro ou voltou ao mapa).
            // Para a 99, exige estabilidade maior para evitar piscar/fechar em oscilações rápidas da árvore
            // e libera recentOfferShownMs caso tenha sido fechada automaticamente por flicker.
            val is99Slot = appKey == DriverSettings.PACKAGE_99
            val requiredMisses = if (is99Slot) 4 else 2
            val minShownMs = if (is99Slot) 900L else 350L
            val minSinceLastSeenMs = if (is99Slot) 750L else 250L
            if (isOverlayOpen) {
                if (sinceShown >= minShownMs && sinceLastSeen >= minSinceLastSeenMs && missed >= requiredMisses) {
                    if (is99Slot) {
                        val prevRideKey = activeOfferRideKey.remove(appKey)
                        if (prevRideKey != null) recentOfferShownMs.remove(prevRideKey)
                    }
                    dismissOverlayTracking(appKey)
                    clearOfferState(appKey)
                    scheduleFinalizeIgnoredOffer(appKey)
                }
            } else if (sinceLastSeen >= 280L && missed >= 2) {
                clearOverlayTracking(appKey)
                clearOfferState(appKey)
                scheduleFinalizeIgnoredOffer(appKey)
            }
        }
    }

    private fun cancelFinalizeIgnoredOffer(appKey: String) {
        synchronized(dismissLock) {
            finalizeIgnoredRunnables.remove(appKey)?.let { handler.removeCallbacks(it) }
        }
    }

    private fun scheduleFinalizeIgnoredOffer(appKey: String) {
        val pending = pendingOffers[appKey] ?: return
        val pendingId = pending.id
        synchronized(dismissLock) {
            finalizeIgnoredRunnables.remove(appKey)?.let { handler.removeCallbacks(it) }
            val task = Runnable {
                synchronized(dismissLock) {
                    finalizeIgnoredRunnables.remove(appKey)
                }
                val current = pendingOffers[appKey] ?: return@Runnable
                if (current.id != pendingId) return@Runnable
                if (activeOfferRideKey.containsKey(appKey)) return@Runnable
                // Marca como recusada/ignorada sem remover pendingOffers: se o app entrar
                // em rota logo em seguida, checkInTripTransition ainda promove para ACCEPTED.
                val fallbackCard = current.savedCard.copy(decision = "REJECTED")
                ioExecutor.execute {
                    try {
                        val updated = RideStorage.updateCardDecision(
                            applicationContext,
                            pendingId,
                            "REJECTED"
                        )
                        if (!updated) {
                            RideStorage.saveCard(applicationContext, fallbackCard)
                        }
                    } catch (_: Exception) {
                    }
                }
            }
            finalizeIgnoredRunnables[appKey] = task
            handler.postDelayed(task, 3_500L)
        }
    }

    private fun markOfferDismissedByUser(appKey: String) {
        val slotKey = appSlotKey(appKey)
        clearOverlayTracking(slotKey)
        val sig = lastRideIdentityKeys[slotKey] ?: lastOfferSignatures[slotKey]
        if (sig != null) {
            dismissedOfferSignatures[slotKey] = sig
            dismissedOfferTimestamps[slotKey] = System.currentTimeMillis()
        }
    }

    private fun markPendingOfferDecision(
        pkg: String,
        decision: String,
        statusLabel: String,
        autoAccepted: Boolean = false,
        autoAcceptReason: String = ""
    ) {
        val appKey = appSlotKey(pkg)
        cancelFinalizeIgnoredOffer(appKey)
        val pending = pendingOffers.remove(appKey) ?: return
        val ageMs = System.currentTimeMillis() - pending.timestampMs
        if (ageMs > 45_000L) return

        clearOverlayTracking(appKey)
        dismissedOfferSignatures.remove(appKey)
        dismissedOfferTimestamps.remove(appKey)
        clearOfferState(appKey)
        if (::overlayManager.isInitialized) {
            overlayManager.dismissPopup(appKey)
        }
        lastScanStatus = statusLabel

        val decidedCard = pending.savedCard.copy(
            decision = decision,
            autoAccepted = decision == "ACCEPTED" && autoAccepted,
            autoAcceptReason = if (decision == "ACCEPTED" && autoAccepted) autoAcceptReason else ""
        )
        ioExecutor.execute {
            try {
                // Garante gravação imediata no histórico mesmo se houver corrida de tempo
                val updated = RideStorage.updateCardDecision(
                    applicationContext,
                    pending.id,
                    decision,
                    autoAccepted = autoAccepted,
                    autoAcceptReason = autoAcceptReason
                )
                if (!updated) {
                    RideStorage.saveCard(applicationContext, decidedCard)
                }
            } catch (_: Exception) {
            }
        }
    }

    private fun collectClickLabels(node: AccessibilityNodeInfo?, out: MutableList<String>, depth: Int = 0) {
        if (node == null || depth > 4 || out.size >= 20) return
        node.text?.toString()?.trim()?.takeIf { it.isNotEmpty() }?.let { out.add(it) }
        node.contentDescription?.toString()?.trim()?.takeIf { it.isNotEmpty() }?.let { out.add(it) }
        val count = try { node.childCount } catch (_: Exception) { 0 }
        for (i in 0 until count) {
            val child = try { node.getChild(i) } catch (_: Exception) { null } ?: continue
            collectClickLabels(child, out, depth + 1)
        }
    }

    private fun handleViewClicked(pkg: String, event: AccessibilityEvent) {
        val appKey = appSlotKey(pkg)
        val pending = pendingOffers[appKey] ?: return
        if ((System.currentTimeMillis() - pending.timestampMs) > 45_000L) {
            pendingOffers.remove(appKey)
            return
        }

        val labels = mutableListOf<String>()
        event.text?.forEach { t ->
            t?.toString()?.trim()?.takeIf { it.isNotEmpty() }?.let { labels.add(it) }
        }
        event.contentDescription?.toString()?.trim()?.takeIf { it.isNotEmpty() }?.let { labels.add(it) }
        val src = try { event.source } catch (_: Exception) { null }
        collectClickLabels(src, labels)

        // Em Compose/99 o clique pode cair no filho interno; checa até 2 pais acima
        var parentNode = try { src?.parent } catch (_: Exception) { null }
        var up = 0
        while (parentNode != null && up < 2 && labels.size < 20) {
            parentNode.text?.toString()?.trim()?.takeIf { it.isNotEmpty() }?.let { labels.add(it) }
            parentNode.contentDescription?.toString()?.trim()?.takeIf { it.isNotEmpty() }?.let { labels.add(it) }
            parentNode = try { parentNode.parent } catch (_: Exception) { null }
            up++
        }

        val isAcceptClick = labels.any { raw ->
            raw.length <= 60 &&
                acceptClickRegex.containsMatchIn(raw) &&
                !isBlockedAcceptLabel(raw, normalizeButtonText(raw))
        }
        val isRejectClick = labels.any { raw ->
            raw.length <= 40 && rejectClickRegex.containsMatchIn(raw)
        }

        if (isAcceptClick) {
            markPendingOfferDecision(appKey, "ACCEPTED", "Corrida ACEITA salva no histórico e Mapa de Calor")
        } else if (isRejectClick) {
            markPendingOfferDecision(appKey, "REJECTED", "Corrida recusada")
        }
    }

    private fun checkInTripTransition(appKey: String, root: AccessibilityNodeInfo) {
        val pending = pendingOffers[appKey] ?: return
        val ageMs = System.currentTimeMillis() - pending.timestampMs
        if (ageMs < 900L) return
        if (ageMs > 40_000L) {
            pendingOffers.remove(appKey)
            return
        }
        val nowMono = SystemClock.elapsedRealtime()
        val lastCheck = lastInTripCheckMs[appKey] ?: 0L
        if ((nowMono - lastCheck) < 500L) return
        lastInTripCheckMs[appKey] = nowMono

        val lines = ArrayList<String>(48)
        RideParser.collectNodes(root, lines, maxNodes = 80)
        if (lines.isEmpty()) return
        val joined = lines.joinToString(" ").lowercase()
        if (inTripConfirmKeywords.any { joined.contains(it) }) {
            markPendingOfferDecision(appKey, "ACCEPTED", "Corrida aceita detectada (em rota)")
        }
    }

    private fun scheduleBackgroundScan(priorityPkg: String? = null, force: Boolean = false) {
        if (!isServiceRunning) return
        if (priorityPkg != null) {
            pendingScanPriorityPkg = priorityPkg
        }
        if (force) {
            pendingScanForce = true
        }
        if (!scanInProgress.compareAndSet(false, true)) {
            rescanRequested.set(true)
            return
        }
        try {
            scanExecutor.execute {
                try {
                    do {
                        rescanRequested.set(false)
                        val pPkg = pendingScanPriorityPkg
                        pendingScanPriorityPkg = null
                        val pForce = pendingScanForce
                        pendingScanForce = false
                        try {
                            executeWindowScan(priorityPkg = pPkg, force = pForce)
                        } catch (t: Throwable) {
                            ClickCertoDiagLog.logThrottled(
                                key = "scan_exec_err",
                                tag = "ERRO",
                                message = "Erro na varredura: ${t.javaClass.simpleName}: ${t.message?.take(60).orEmpty()}",
                                minIntervalMs = 3_000L
                            )
                        }
                    } while (isServiceRunning && rescanRequested.get())
                } finally {
                    scanInProgress.set(false)
                    if (isServiceRunning && rescanRequested.compareAndSet(true, false)) {
                        scheduleBackgroundScan(priorityPkg = pendingScanPriorityPkg, force = pendingScanForce)
                    }
                }
            }
        } catch (_: Throwable) {
            scanInProgress.set(false)
        }
    }

    private fun resolvePackageFromTree(
        node: AccessibilityNodeInfo?,
        depth: Int = 0,
        visited: IntArray = intArrayOf(0)
    ): String? {
        if (node == null || depth > 5 || visited[0] >= 42) return null
        visited[0]++
        val nodePkg = try { node.packageName?.toString()?.trim() } catch (_: Exception) { null }
        if (!nodePkg.isNullOrEmpty() && isMonitoredPackage(nodePkg)) {
            return nodePkg
        }
        val count = try { node.childCount } catch (_: Exception) { 0 }
        val limit = minOf(count, 10)
        // Verifica filhos do fim para o começo e também do início (overlays costumam ficar nas pontas)
        for (i in 0 until limit) {
            val child = try { node.getChild(i) } catch (_: Exception) { null } ?: continue
            resolvePackageFromTree(child, depth + 1, visited)?.let { return it }
        }
        if (count > limit) {
            for (i in (count - 1) downTo maxOf(limit, count - 6)) {
                val child = try { node.getChild(i) } catch (_: Exception) { null } ?: continue
                resolvePackageFromTree(child, depth + 1, visited)?.let { return it }
            }
        }
        return null
    }

    private fun resolveWindowPackageName(
        window: AccessibilityWindowInfo?,
        root: AccessibilityNodeInfo?,
        fallbackPkg: String? = null
    ): String? {
        val rawPkg = try { root?.packageName?.toString()?.trim() } catch (_: Exception) { null }
        if (!rawPkg.isNullOrEmpty() && DriverSettings.isBankingOrSensitivePackage(rawPkg)) {
            // Proteção estrita: nunca atravessa árvore nem lê metadados de aplicativos bancários
            return rawPkg
        }
        if (!rawPkg.isNullOrEmpty() && isMonitoredPackage(rawPkg)) {
            return rawPkg
        }
        // Só inspeciona subárvore para achar pacotes da 99/Uber/InDrive quando a raiz é neutra ("android") ou nula
        val shouldProbeTree = rawPkg.isNullOrEmpty() || rawPkg == "android"
        if (shouldProbeTree) {
            val treePkg = resolvePackageFromTree(root)
            if (!treePkg.isNullOrEmpty()) {
                return treePkg
            }
        }
        // Nunca reclassifica SystemUI (barra de status/navegação) ou o próprio Click Certo como app de corrida
        if (rawPkg == "com.android.systemui" ||
            (!rawPkg.isNullOrEmpty() && rawPkg.contains("rotalucro", ignoreCase = true))
        ) {
            return rawPkg
        }
        val title = try { window?.title?.toString()?.lowercase(Locale.ROOT).orEmpty() } catch (_: Exception) { "" }
        if (title.contains("99") || title.contains("didi")) {
            return DriverSettings.PACKAGE_99
        }
        if (title.contains("uber")) {
            return DriverSettings.PACKAGE_UBER
        }
        if (title.contains("indrive")) {
            return DriverSettings.PACKAGE_INDRIVE
        }
        if (!rawPkg.isNullOrEmpty() && rawPkg != "android") {
            return rawPkg
        }
        val winType = try { window?.type ?: -1 } catch (_: Exception) { -1 }
        if (fallbackPkg != null &&
            isMonitoredPackage(fallbackPkg) &&
            winType == AccessibilityWindowInfo.TYPE_SYSTEM
        ) {
            return fallbackPkg
        }
        return rawPkg
    }

    private fun executeWindowScan(priorityPkg: String?, force: Boolean) {
        val nowMono = SystemClock.elapsedRealtime()
        lastFullWindowScanMs = nowMono

        val windowList = try { windows } catch (_: Exception) { emptyList() }
        val activeRoot = try { rootInActiveWindow } catch (_: Exception) { null }

        // Rastreia janelas de navegação (Waze / Google Maps) para capturar velocidade e tipo de via (local/expressa)
        for (window in windowList) {
            val rawRoot = try { window.root } catch (_: Exception) { null } ?: continue
            val rawPkg = try { rawRoot.packageName?.toString()?.lowercase(Locale.ROOT).orEmpty() } catch (_: Exception) { "" }
            if (rawPkg.contains("waze") || rawPkg.contains("maps")) {
                scanNavigationNodeTree(rawRoot)
            }
        }

        // BLOQUEIO IMEDIATO PARA BANCOS: verifica packageName bruto antes de ler qualquer nó/texto/overlay
        for (window in windowList) {
            val rawRoot = try { window.root } catch (_: Exception) { null } ?: continue
            val rawPkg = try { rawRoot.packageName?.toString()?.trim() } catch (_: Exception) { null }
            if (!rawPkg.isNullOrEmpty() && DriverSettings.isBankingOrSensitivePackage(rawPkg)) {
                handleSensitiveAppEntered("janela ativa")
                return
            }
        }
        val activeRawPkg = try { activeRoot?.packageName?.toString()?.trim() } catch (_: Exception) { null }
        if (!activeRawPkg.isNullOrEmpty() && DriverSettings.isBankingOrSensitivePackage(activeRawPkg)) {
            handleSensitiveAppEntered("janela principal")
            return
        }

        val settings = getSettingsFast(forceRefresh = force)
        val scannedNodeHashes = mutableSetOf<Int>()
        val foundOfferPackages = mutableSetOf<String>()
        val visiblePackages = mutableSetOf<String>()
        var anyMonitoredVisible = false
        var any99Visible = false
        var best99Bounds: Rect? = null
        var best99Area: Long = 0L
        var best99IsFloating = true

        if (windowList.isEmpty() && activeRoot == null) {
            ClickCertoDiagLog.logThrottled(
                key = "scan_empty_wins",
                tag = "JANELA",
                message = "Varredura sem janelas (windows=0, activeRoot=null, priority=${priorityPkg ?: "null"})",
                minIntervalMs = 4_000L
            )
        } else if (priorityPkg == null || DriverSettings.is99Package(priorityPkg)) {
            val summary = windowList.take(6).mapNotNull { w ->
                val r = try { w.root } catch (_: Exception) { null } ?: return@mapNotNull null
                val raw = try { r.packageName?.toString()?.trim() } catch (_: Exception) { null }
                if (!raw.isNullOrEmpty() && DriverSettings.isBankingOrSensitivePackage(raw)) return@mapNotNull null
                val t = try { w.title?.toString()?.take(18) } catch (_: Exception) { null }
                if (t.isNullOrBlank()) (raw ?: "null") else "${raw ?: "null"}($t)"
            }.joinToString(",")
            ClickCertoDiagLog.logThrottled(
                key = "scan_summary",
                tag = "JANELA",
                message = "Varredura: windows=${windowList.size}, active=${activeRawPkg ?: "null"} [$summary]",
                minIntervalMs = 4_000L
            )
        }

        val (fullW, fullH) = resolveFullDisplaySize()

        // Varre apenas janelas relevantes (99, Uber, InDrive) e prioriza overlays/popups sobre o mapa
        val resolvedEntries = windowList.mapIndexedNotNull { idx, window ->
            val root = try { window.root } catch (_: Exception) { null } ?: return@mapIndexedNotNull null
            val pkg = resolveWindowPackageName(window, root, priorityPkg) ?: return@mapIndexedNotNull null
            if (!isMonitoredPackage(pkg)) return@mapIndexedNotNull null
            val winType = try { window.type } catch (_: Exception) { AccessibilityWindowInfo.TYPE_APPLICATION }
            val bounds = Rect()
            try {
                window.getBoundsInScreen(bounds)
            } catch (_: Exception) {
            }
            val isFloatingOverlay = winType == AccessibilityWindowInfo.TYPE_SYSTEM
            val isSplitPane = winType == AccessibilityWindowInfo.TYPE_APPLICATION &&
                fullW > 0 &&
                fullH > 0 &&
                bounds.width() >= 150 &&
                bounds.height() >= 150 &&
                (bounds.width() < (fullW * 0.88f).toInt() || bounds.height() < (fullH * 0.88f).toInt())
            val tier = when {
                isFloatingOverlay -> 0
                priorityPkg != null && isSameMonitoredApp(pkg, priorityPkg) -> 1
                else -> 2
            }
            Triple(Triple(tier, idx, pkg), Triple(window, root, bounds), Triple(isFloatingOverlay, isSplitPane, winType))
        }.sortedWith(compareBy<Triple<Triple<Int, Int, String>, Triple<AccessibilityWindowInfo, AccessibilityNodeInfo, Rect>, Triple<Boolean, Boolean, Int>>> { it.first.first }.thenBy { it.first.second })

        // Registra o painel real (TYPE_APPLICATION) de cada app antes de processar overlays TYPE_SYSTEM,
        // garantindo que pop-ups e OCR respeitem a divisão do tablet mesmo quando o overlay reportar tela cheia.
        val scanPaneMap = HashMap<String, Pair<Rect, Boolean>>()
        for (entry in resolvedEntries) {
            val pkg = entry.first.third
            val bounds = entry.second.third
            val isSplitPane = entry.third.second
            val winType = entry.third.third
            if (winType != AccessibilityWindowInfo.TYPE_APPLICATION) continue
            if (bounds.width() < 150 || bounds.height() < 150) continue
            val appKey = appSlotKey(pkg)
            val existing = scanPaneMap[appKey]
            val candidateArea = bounds.width().toLong() * bounds.height().toLong()
            val existingArea = existing?.first?.let { it.width().toLong() * it.height().toLong() } ?: 0L
            val shouldReplace = existing == null ||
                (isSplitPane && !existing.second) ||
                (isSplitPane == existing.second && candidateArea > existingArea)
            if (shouldReplace) {
                scanPaneMap[appKey] = Rect(bounds) to isSplitPane
            }
        }
        for ((appKey, pair) in scanPaneMap) {
            appPaneBoundsByKey[appKey] = pair.first
        }

        for (entry in resolvedEntries) {
            val idx = entry.first.second
            val pkg = entry.first.third
            val window = entry.second.first
            val root = entry.second.second
            val bounds = entry.second.third
            val isFloating = entry.third.first
            val isSplitPane = entry.third.second
            val winType = entry.third.third
            val winId = try { window.id } catch (_: Exception) { idx }
            val winActive = try { window.isActive } catch (_: Exception) { false }
            val winFocused = try { window.isFocused } catch (_: Exception) { false }
            val winLayer = try { window.layer } catch (_: Exception) { -1 }
            if (DriverSettings.is99Package(pkg) && isFloating && bounds.width() in 1 until 260 && bounds.height() in 1 until 260) {
                continue
            }
            anyMonitoredVisible = true
            if (DriverSettings.is99Package(pkg)) {
                any99Visible = true
                val wArea = bounds.width().toLong().coerceAtLeast(0L) * bounds.height().toLong().coerceAtLeast(0L)
                if (wArea > 0L && (best99Bounds == null || (!isFloating && best99IsFloating) || (isFloating == best99IsFloating && wArea > best99Area))) {
                    best99Bounds = Rect(bounds)
                    best99Area = wArea
                    best99IsFloating = isFloating
                }
                val rootCls = try { root.className?.toString()?.substringAfterLast(".").orEmpty().ifEmpty { "?" } } catch (_: Throwable) { "?" }
                val rootCh = try { root.childCount } catch (_: Throwable) { -1 }
                ClickCertoDiagLog.logThrottled(
                    key = "99_win_$winId",
                    tag = "99_WIN",
                    message = "id=$winId pkg=$pkg type=$winType active=$winActive focused=$winFocused layer=$winLayer " +
                        "bounds=${bounds.left},${bounds.top}-${bounds.right},${bounds.bottom} root=$rootCls(ch=$rootCh)",
                    minIntervalMs = 5_000L
                )
                if (isFloating) {
                    ClickCertoDiagLog.logThrottled("99_float_win", "JANELA", "Janela flutuante (overlay TYPE_SYSTEM) da 99 (${bounds.width()}x${bounds.height()}, tier=${entry.first.first})", 4000L)
                } else if (isSplitPane) {
                    ClickCertoDiagLog.logThrottled("99_split_win", "JANELA", "Painel 99 em tela dividida (${bounds.left},${bounds.top} ${bounds.width()}x${bounds.height()}, type=$winType, tier=${entry.first.first})", 4000L)
                }
            }
            val appKey = appSlotKey(pkg)
            visiblePackages.add(appKey)
            if (!isPackageEnabledForReading(pkg, settings) || appKey in foundOfferPackages) continue

            val forceWinRefresh = force && (priorityPkg == null || isSameMonitoredApp(pkg, priorityPkg))
            processRootNode(
                pkg = pkg,
                root = root,
                bounds = bounds,
                settings = settings,
                scannedNodeHashes = scannedNodeHashes,
                foundOfferPackages = foundOfferPackages,
                refreshKey = "$appKey#$winId",
                forceRefreshNode = forceWinRefresh,
                windowId = winId,
                windowType = winType,
                windowIsActive = winActive,
                windowIsFocused = winFocused,
                windowLayer = winLayer
            )
        }

        // Garante leitura também via rootInActiveWindow caso alguma janela não esteja em windows
        val activePkg = resolveWindowPackageName(null, activeRoot, priorityPkg)
        if (activePkg != null && isMonitoredPackage(activePkg)) {
            anyMonitoredVisible = true
            if (DriverSettings.is99Package(activePkg)) {
                any99Visible = true
            }
            val activeKey = appSlotKey(activePkg)
            visiblePackages.add(activeKey)
            if (activeRoot != null &&
                activeKey !in foundOfferPackages &&
                isPackageEnabledForReading(activePkg, settings)
            ) {
                val bounds = Rect()
                try {
                    activeRoot.getBoundsInScreen(bounds)
                } catch (_: Exception) {
                }
                if (DriverSettings.is99Package(activePkg) && best99Bounds == null && bounds.width() > 0 && bounds.height() > 0) {
                    best99Bounds = Rect(bounds)
                }
                val activeWinId = try { activeRoot.windowId } catch (_: Exception) { -1 }
                processRootNode(
                    pkg = activePkg,
                    root = activeRoot,
                    bounds = bounds,
                    settings = settings,
                    scannedNodeHashes = scannedNodeHashes,
                    foundOfferPackages = foundOfferPackages,
                    refreshKey = "$activeKey#active",
                    forceRefreshNode = force,
                    windowId = activeWinId,
                    windowType = AccessibilityWindowInfo.TYPE_APPLICATION,
                    windowIsActive = true,
                    windowIsFocused = true,
                    windowLayer = -1
                )
            }
        }

        appPaneBoundsByKey.keys.retainAll(visiblePackages)

        if (any99Visible) {
            if (best99Bounds != null) {
                last99WindowBounds = best99Bounds
            }
        } else {
            last99WindowBounds = null
            was99OfferEvidenceVisible = false
        }

        // Saiu do modo de proteção bancária ao não haver mais nenhum app financeiro em tela
        if (isSensitiveAppActive) {
            isSensitiveAppActive = false
            ScreenCaptureOcrService.setSensitivePaused(false)
            RadarMonitorController.setSensitivePaused(false)
            ClickCertoDiagLog.log("BANCO", "Saiu do app financeiro -> proteção restaurada")
            if (anyMonitoredVisible) {
                floatingClicker?.restoreAfterSensitiveAppIfVisible()
            }
            ensureClickerLoopIfNeeded()
        }

        if (any99Visible && !last99InForeground) {
            last99InForeground = true
            ClickCertoDiagLog.log("99", "99 reconhecida em primeiro plano")
        } else if (!any99Visible && last99InForeground) {
            last99InForeground = false
            ClickCertoDiagLog.log("99", "Usuário saiu da 99 -> leitura encerrada")
        }

        // Mantém clicador e aceite ativos em 2º plano em espera quando o app alvo sai momentaneamente de tela
        if (isAnyClickerActive(settings)) {
            val targetVisibleNow = findWindowBounds(settings.clickerTargetPackage) != null
            if (!targetVisibleNow && lastTargetInForegroundForClicker) {
                lastTargetInForegroundForClicker = false
                ClickCertoDiagLog.logThrottled(
                    key = "scan_standby",
                    tag = "CLICADOR",
                    message = "App alvo saiu de primeiro plano -> mantido ativo em 2º plano aguardando retorno",
                    minIntervalMs = 5000L
                )
            } else if (targetVisibleNow) {
                lastTargetInForegroundForClicker = true
            }
        }

        hasVisibleMonitoredInLastScan = anyMonitoredVisible
        if (anyMonitoredVisible || (::overlayManager.isInitialized && overlayManager.hasActiveOverlays())) {
            ensureForegroundWatchdog()
        }

        reconcileActiveOverlays(
            visiblePackages = visiblePackages,
            foundOfferPackages = foundOfferPackages,
            nowMono = nowMono,
            hasWindowSnapshot = windowList.isNotEmpty() || activeRoot != null
        )
    }

    private fun eventLooksLikeOfferCue(event: AccessibilityEvent): Boolean {
        val desc = event.contentDescription?.toString()?.lowercase(Locale.ROOT).orEmpty()
        if (desc.contains("r$") ||
            desc.contains("aceitar") ||
            desc.contains("escolher") ||
            desc.contains("tenho interesse") ||
            desc.contains("solicitaç") ||
            desc.contains("negocia")
        ) {
            return true
        }
        val texts = event.text ?: return false
        for (item in texts) {
            val s = item?.toString()?.lowercase(Locale.ROOT) ?: continue
            if (s.contains("r$") ||
                s.contains("aceitar") ||
                s.contains("escolher") ||
                s.contains("tenho interesse") ||
                s.contains("corresponder") ||
                s.contains("solicitaç") ||
                s.contains("pedido de viagem") ||
                s.contains("negocia") ||
                s.contains("não afeta") ||
                s.contains("nao afeta") ||
                s.contains("tarifa") ||
                s.contains("prioritário") ||
                s.contains("prioritario") ||
                s.contains("corridas") ||
                s.contains("pop ·") ||
                s.contains("plus ·")
            ) {
                return true
            }
        }
        return false
    }

    private fun scheduleBurstFollowUp() {
        handler.removeCallbacks(burstScanFast)
        handler.removeCallbacks(burstScanFollow)
        handler.postDelayed(burstScanFast, 50L)
        handler.postDelayed(burstScanFollow, 150L)
    }

    override fun onAccessibilityEvent(event: AccessibilityEvent?) {
        isServiceRunning = true
        if (event == null) return

        val eventType = event.eventType
        val rawEventPkg = event.packageName?.toString()

        // REGRA OBRIGATÓRIA DE PRIVACIDADE BANCÁRIA:
        // Verifica packageName ANTES de ler event.text, event.contentDescription ou event.source.
        // Notificações silenciosas em segundo plano apenas retornam sem desligar a leitura ativa de corridas.
        if (!rawEventPkg.isNullOrEmpty() && DriverSettings.isBankingOrSensitivePackage(rawEventPkg)) {
            if (eventType != AccessibilityEvent.TYPE_NOTIFICATION_STATE_CHANGED) {
                handleSensitiveAppEntered("evento")
            }
            return
        }

        // Tudo abaixo roda em < 0.1ms na thread principal; leitura pesada vai para scanExecutor!
        if (eventType == AccessibilityEvent.TYPE_WINDOWS_CHANGED) {
            if (hasVisibleMonitoredInLastScan ||
                isSensitiveAppActive ||
                isAnyClickerActive() ||
                floatingClicker?.isVisible == true ||
                getSettingsFast().hasAnyBackgroundAutomation()
            ) {
                scheduleBackgroundScan(priorityPkg = null, force = true)
            }
            return
        }

        // Resolve pacote pelo evento ou pelo nó fonte (diálogos/overlays da 99 podem vir com packageName nulo ou "android")
        val eventPkg = when {
            rawEventPkg != null && isMonitoredPackage(rawEventPkg) -> rawEventPkg
            rawEventPkg.isNullOrEmpty() || rawEventPkg == "android" -> {
                val srcPkg = try { event.source?.packageName?.toString() } catch (_: Exception) { null }
                if (!srcPkg.isNullOrEmpty() && DriverSettings.isBankingOrSensitivePackage(srcPkg)) {
                    handleSensitiveAppEntered("source")
                    return
                }
                if (srcPkg != null && isMonitoredPackage(srcPkg)) srcPkg else null
            }
            else -> null
        }

        if (eventPkg == null) {
            if (!rawEventPkg.isNullOrBlank() &&
                rawEventPkg != "android" &&
                rawEventPkg != "com.android.systemui" &&
                !rawEventPkg.contains("rotalucro", ignoreCase = true) &&
                (eventType == AccessibilityEvent.TYPE_VIEW_CLICKED ||
                    eventType == AccessibilityEvent.TYPE_VIEW_LONG_CLICKED ||
                    eventType == AccessibilityEvent.TYPE_VIEW_SCROLLED ||
                    eventType == AccessibilityEvent.TYPE_VIEW_TEXT_CHANGED ||
                    eventType == AccessibilityEvent.TYPE_VIEW_FOCUSED ||
                    eventType == AccessibilityEvent.TYPE_WINDOW_STATE_CHANGED)
            ) {
                markNonTargetInteraction()
            }
            if (rawEventPkg.isNullOrBlank() || rawEventPkg == "android") {
                val nowNeutral = SystemClock.elapsedRealtime()
                if (eventType == AccessibilityEvent.TYPE_WINDOW_STATE_CHANGED) {
                    ClickCertoDiagLog.logThrottled(
                        key = "evt_neutral_state",
                        tag = "EVENTO",
                        message = "Evento neutro (${rawEventPkg ?: "null"} / ${AccessibilityEvent.eventTypeToString(eventType)}) -> varrendo janelas",
                        minIntervalMs = 3_500L
                    )
                    lastNeutralScanMs = nowNeutral
                    scheduleBackgroundScan(priorityPkg = null, force = true)
                    scheduleBurstFollowUp()
                } else if (eventType == AccessibilityEvent.TYPE_WINDOW_CONTENT_CHANGED &&
                    (nowNeutral - lastNeutralScanMs) >= 400L
                ) {
                    lastNeutralScanMs = nowNeutral
                    scheduleBackgroundScan(priorityPkg = null, force = false)
                }
            } else if (eventType == AccessibilityEvent.TYPE_WINDOW_STATE_CHANGED) {
                val nonNeutralPkg = rawEventPkg
                if (nonNeutralPkg != "com.android.systemui" &&
                    !nonNeutralPkg.contains("rotalucro", ignoreCase = true) &&
                    !nonNeutralPkg.contains("launcher", ignoreCase = true)
                ) {
                    ClickCertoDiagLog.logThrottled(
                        key = "evt_unmatched_$nonNeutralPkg",
                        tag = "EVENTO",
                        message = "Pacote não monitorado em tela: $nonNeutralPkg",
                        minIntervalMs = 4_000L
                    )
                }
                if (nonNeutralPkg != "com.android.systemui" &&
                    (hasVisibleMonitoredInLastScan || last99InForeground || isAnyClickerActive())
                ) {
                    scheduleBackgroundScan(priorityPkg = null, force = true)
                }
            }
            return
        }

        if (DriverSettings.is99Package(eventPkg)) {
            ClickCertoDiagLog.logThrottled(
                key = "evt_99",
                tag = "EVENTO",
                message = "99 evento recebido ($eventPkg, raw=${rawEventPkg ?: "null"}, ${AccessibilityEvent.eventTypeToString(eventType)})",
                minIntervalMs = 2500L
            )
        }

        ensureForegroundWatchdog()

        val is99Pkg = DriverSettings.is99Package(eventPkg)

        // Detecta imediatamente quando o motorista clica em "Aceitar" ou "Recusar" (e só pausa o clicador se o clique foi no próprio app alvo)
        if (eventType == AccessibilityEvent.TYPE_VIEW_CLICKED) {
            val clickSettings = getSettingsFast()
            val targetPkg = clickSettings.clickerTargetPackage
            val isClickerTarget = !targetPkg.isNullOrBlank() && isSameMonitoredApp(eventPkg, targetPkg)
            if (isClickerTarget) {
                if (SystemClock.elapsedRealtime() > syntheticUpIgnoreUntilMs) {
                    if (is99Pkg) {
                        pauseClickerFor99Interaction(clickSettings, reason = "clique")
                    } else {
                        registerManualScreenTouch(targetPkg, reason = "clique")
                    }
                }
            } else {
                // Clique na Uber/outro app em tela dividida não pausa o clicador autônomo na 99
                markNonTargetInteraction()
            }
            handleViewClicked(eventPkg, event)
            return
        }

        // Qualquer interação direta dentro do app alvo do clicador (ex.: 99) pausa o clicador;
        // interações em outros apps (ex.: Uber) deixam o clicador da 99 rodando autonomamente.
        val isInteractionEvent = eventType == AccessibilityEvent.TYPE_VIEW_SCROLLED ||
            eventType == AccessibilityEvent.TYPE_VIEW_LONG_CLICKED ||
            eventType == AccessibilityEvent.TYPE_VIEW_TEXT_CHANGED ||
            eventType == AccessibilityEvent.TYPE_VIEW_FOCUSED
        if (isInteractionEvent) {
            val interactSettings = getSettingsFast()
            val targetPkg = interactSettings.clickerTargetPackage
            val isClickerTarget = !targetPkg.isNullOrBlank() && isSameMonitoredApp(eventPkg, targetPkg)
            if (isClickerTarget) {
                if (SystemClock.elapsedRealtime() > syntheticUpIgnoreUntilMs) {
                    val reason = when (eventType) {
                        AccessibilityEvent.TYPE_VIEW_SCROLLED -> "rolagem"
                        AccessibilityEvent.TYPE_VIEW_LONG_CLICKED -> "toque_longo"
                        AccessibilityEvent.TYPE_VIEW_TEXT_CHANGED -> "digitacao"
                        else -> "foco"
                    }
                    if (is99Pkg) {
                        pauseClickerFor99Interaction(interactSettings, reason = reason)
                    } else {
                        registerManualScreenTouch(targetPkg, reason = reason)
                    }
                }
            } else {
                markNonTargetInteraction()
            }
            return
        }

        val isWindowChange = eventType == AccessibilityEvent.TYPE_WINDOW_STATE_CHANGED ||
            eventType == AccessibilityEvent.TYPE_NOTIFICATION_STATE_CHANGED
        val hasOfferCue = !isWindowChange && eventLooksLikeOfferCue(event)
        val settings = getSettingsFast(forceRefresh = isWindowChange)
        val appKey = appSlotKey(eventPkg)
        val isClickerTarget = !settings.clickerTargetPackage.isNullOrBlank() &&
            isSameMonitoredApp(eventPkg, settings.clickerTargetPackage)
        if (!isClickerTarget && eventType == AccessibilityEvent.TYPE_WINDOW_STATE_CHANGED) {
            markNonTargetInteraction()
        }
        if (is99Pkg) {
            if (eventType == AccessibilityEvent.TYPE_WINDOW_STATE_CHANGED &&
                isClickerTarget &&
                SystemClock.elapsedRealtime() > syntheticUpIgnoreUntilMs
            ) {
                pauseClickerFor99Interaction(settings, reason = "tela_99")
            }
            if (is99IncomingRideEvent(event, isNotification = eventType == AccessibilityEvent.TYPE_NOTIFICATION_STATE_CHANGED)) {
                pauseClickerFor99CueIfNew(
                    settings = settings,
                    reason = if (eventType == AccessibilityEvent.TYPE_NOTIFICATION_STATE_CHANGED) "notificacao_99" else "evento_99",
                    forceOnNewNotification = eventType == AccessibilityEvent.TYPE_NOTIFICATION_STATE_CHANGED
                )
            }
        }
        if (!isPackageEnabledForReading(eventPkg, settings)) {
            lastSeenAppPackage = eventPkg
            val appName = DriverSettings.appNameFromPackage(eventPkg)
            perAppDiagStatus[appName] = "$appName: DESMARCADO na aba Ganhos"
            updateCombinedDiagStatus()
            if (appName == "99") {
                ClickCertoDiagLog.logThrottled(
                    key = "99_disabled_cfg",
                    tag = "99",
                    message = "Leitura da 99 bloqueada: opção desmarcada nas configurações (read99Enabled=false)",
                    minIntervalMs = 4_000L
                )
            }
            if (!isWindowChange) return
        }

        val nowMono = SystemClock.elapsedRealtime()
        val isOverlayOpenForEvent = ::overlayManager.isInitialized && appKey in overlayManager.getActivePackages()
        val minIntervalMs = when {
            isWindowChange || hasOfferCue -> 0L
            isOverlayOpenForEvent -> 90L
            else -> 20L
        }
        if (minIntervalMs > 0L) {
            val lastPkgScan = lastScanByPackageMs[appKey] ?: 0L
            if ((nowMono - lastPkgScan) < minIntervalMs) return
        }
        lastScanByPackageMs[appKey] = nowMono

        scheduleBackgroundScan(priorityPkg = eventPkg, force = isWindowChange || hasOfferCue)
        if (isWindowChange || hasOfferCue) {
            scheduleBurstFollowUp()
        }
    }

    private fun resolveFullDisplaySize(): Pair<Int, Int> {
        val dm = resources.displayMetrics
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) {
            try {
                val wm = getSystemService(Context.WINDOW_SERVICE) as android.view.WindowManager
                val maxBounds = wm.maximumWindowMetrics.bounds
                if (maxBounds.width() > 0 && maxBounds.height() > 0) {
                    return maxBounds.width() to maxBounds.height()
                }
            } catch (_: Throwable) {
            }
        }
        return dm.widthPixels to dm.heightPixels
    }

    private fun isNearFullScreenBounds(bounds: Rect, fullW: Int, fullH: Int): Boolean {
        if (fullW <= 0 || fullH <= 0) return false
        return bounds.width() >= (fullW * 0.88f).toInt() && bounds.height() >= (fullH * 0.88f).toInt()
    }

    private fun resolveBestAppPaneBounds(
        pkg: String,
        candidateBounds: Rect?,
        winType: Int = AccessibilityWindowInfo.TYPE_APPLICATION
    ): Rect? {
        val (fullW, fullH) = resolveFullDisplaySize()
        val appKey = appSlotKey(pkg)
        val paneBounds = appPaneBoundsByKey[appKey] ?: findWindowBounds(pkg)
        if (paneBounds != null && paneBounds.width() >= 150 && paneBounds.height() >= 150) {
            val density = resources.displayMetrics.density
            val paneIsSplit = !isNearFullScreenBounds(paneBounds, fullW, fullH)
            val candidateInvalid = candidateBounds == null || candidateBounds.width() < 150 || candidateBounds.height() < 150
            val candidateIsFullscreen = candidateBounds != null && isNearFullScreenBounds(candidateBounds, fullW, fullH)
            val candidateCrossesPane = candidateBounds != null && !paneBounds.contains(candidateBounds)
            val candidateIsSubWindow = candidateBounds != null &&
                paneBounds.height() > (candidateBounds.height() * 1.15f) &&
                (
                    candidateBounds.top > (paneBounds.top + (40 * density).toInt()) ||
                        candidateBounds.bottom < (paneBounds.bottom - (40 * density).toInt())
                    )
            if (candidateInvalid ||
                winType == AccessibilityWindowInfo.TYPE_SYSTEM ||
                candidateIsSubWindow ||
                (paneIsSplit && (candidateIsFullscreen || candidateCrossesPane))
            ) {
                return Rect(paneBounds)
            }
        }
        if (candidateBounds != null && candidateBounds.width() >= 150 && candidateBounds.height() >= 150) {
            return Rect(candidateBounds)
        }
        if (paneBounds != null && paneBounds.width() > 0 && paneBounds.height() > 0) {
            return Rect(paneBounds)
        }
        if (DriverSettings.is99Package(pkg)) {
            last99WindowBounds?.takeIf { it.width() >= 150 && it.height() >= 150 }?.let { return Rect(it) }
        }
        return null
    }

    private fun findWindowBounds(packageName: String): Rect? {
        val (fullW, fullH) = resolveFullDisplaySize()
        val windowList = try { windows } catch (_: Exception) { emptyList() }
        var bestSplitAppRect: Rect? = null
        var bestSplitAppArea = 0L
        var bestAppRect: Rect? = null
        var bestAppArea = 0L
        var bestOtherRect: Rect? = null
        var bestOtherArea = 0L

        for (window in windowList) {
            val root = try { window.root } catch (_: Exception) { null } ?: continue
            val pkg = resolveWindowPackageName(window, root, packageName) ?: continue
            if (!isSameMonitoredApp(pkg, packageName)) continue
            val winType = try { window.type } catch (_: Exception) { AccessibilityWindowInfo.TYPE_APPLICATION }
            val r = Rect()
            try {
                window.getBoundsInScreen(r)
            } catch (_: Exception) {
            }
            if (r.width() <= 0 || r.height() <= 0) continue
            val area = r.width().toLong() * r.height().toLong()
            if (winType == AccessibilityWindowInfo.TYPE_APPLICATION && r.width() >= 150 && r.height() >= 150) {
                if (!isNearFullScreenBounds(r, fullW, fullH) && area > bestSplitAppArea) {
                    bestSplitAppArea = area
                    bestSplitAppRect = Rect(r)
                }
                if (area > bestAppArea) {
                    bestAppArea = area
                    bestAppRect = Rect(r)
                }
            } else if (area > bestOtherArea) {
                bestOtherArea = area
                bestOtherRect = Rect(r)
            }
        }
        if (bestSplitAppRect != null) return bestSplitAppRect
        if (bestAppRect != null) return bestAppRect

        val cachedPane = appPaneBoundsByKey[appSlotKey(packageName)]
        if (cachedPane != null && cachedPane.width() >= 150 && cachedPane.height() >= 150 && !isNearFullScreenBounds(cachedPane, fullW, fullH)) {
            return Rect(cachedPane)
        }

        val activeRoot = try { rootInActiveWindow } catch (_: Exception) { null }
        val activePkg = resolveWindowPackageName(null, activeRoot, packageName)
        if (activeRoot != null && isSameMonitoredApp(activePkg, packageName)) {
            val r = Rect()
            try {
                activeRoot.getBoundsInScreen(r)
            } catch (_: Exception) {
            }
            if (r.width() > 0 && r.height() > 0) {
                if (cachedPane != null && !isNearFullScreenBounds(cachedPane, fullW, fullH) && isNearFullScreenBounds(r, fullW, fullH)) {
                    return Rect(cachedPane)
                }
                return r
            }
        }
        return bestOtherRect ?: cachedPane?.let { Rect(it) }
    }

    private fun dispatchTapInBounds(bounds: Rect, xRatio: Float, yRatio: Float) {
        val clickX = bounds.left + bounds.width() * xRatio.coerceIn(0.1f, 0.9f)
        val clickY = bounds.top + bounds.height() * yRatio.coerceIn(0.15f, 0.88f)
        val path = Path().apply { moveTo(clickX, clickY) }
        dispatchServiceGesture(path, 60L)
    }

    private fun dispatchSwipeDownInBounds(bounds: Rect) {
        val centerX = bounds.left + bounds.width() * 0.5f
        val startY = bounds.top + bounds.height() * 0.24f
        val endY = bounds.top + bounds.height() * 0.72f
        val path = Path().apply {
            moveTo(centerX, startY)
            lineTo(centerX, endY)
        }
        dispatchServiceGesture(path, 380L)
    }

    override fun onTaskRemoved(rootIntent: Intent?) {
        super.onTaskRemoved(rootIntent)
        if (KeepAliveAutomationService.shouldKeepAlive(applicationContext)) {
            KeepAliveAutomationService.sync(applicationContext)
            KeepAliveAutomationService.scheduleRestartIfNeeded(applicationContext, delayMs = 1_500L)
            ClickCertoDiagLog.logThrottled(
                key = "svc_task_removed",
                tag = "SERVIÇO",
                message = "App principal fechado dos recentes -> Acessibilidade mantida ativa em 2º plano",
                minIntervalMs = 3000L
            )
        }
    }

    override fun onUnbind(intent: Intent?): Boolean {
        ClickCertoDiagLog.log("SERVIÇO", "AccessibilityService desconectado (onUnbind)")
        isServiceRunning = false
        foregroundWatchActive = false
        clickerLoopScheduled = false
        last99InForeground = false
        last99WindowBounds = null
        was99OfferEvidenceVisible = false
        lastTargetInForegroundForClicker = false
        rescanRequested.set(false)
        handler.removeCallbacksAndMessages(null)
        removeTouchWatcherImmediate()
        synchronized(dismissLock) {
            dismissRunnables.clear()
        }
        activeOfferShownMs.clear()
        activeOfferLastSeenMs.clear()
        missedOfferScanCount.clear()
        ocrActiveOfferApps.clear()
        estimatedA11yOfferApps.clear()
        ocrNoMatchCountByApp.clear()
        activeOfferRideKey.clear()
        appPaneBoundsByKey.clear()
        floatingClicker?.hide(preserveSavedState = true)
        if (::overlayManager.isInitialized) {
            overlayManager.dismissAll()
        }
        currentService = null
        if (KeepAliveAutomationService.shouldKeepAlive(applicationContext)) {
            KeepAliveAutomationService.sync(applicationContext)
            KeepAliveAutomationService.scheduleRestartIfNeeded(applicationContext, delayMs = 2_000L)
            RadarMonitorController.syncState(applicationContext, applicationContext)
        } else {
            RadarMonitorController.stop()
        }
        return super.onUnbind(intent)
    }

    override fun onInterrupt() {
        ClickCertoDiagLog.log("SERVIÇO", "AccessibilityService interrompido (onInterrupt)")
        isServiceRunning = false
        foregroundWatchActive = false
        clickerLoopScheduled = false
        last99InForeground = false
        last99WindowBounds = null
        lastTargetInForegroundForClicker = false
        rescanRequested.set(false)
        handler.removeCallbacksAndMessages(null)
        removeTouchWatcherImmediate()
        synchronized(dismissLock) {
            dismissRunnables.clear()
        }
        activeOfferShownMs.clear()
        activeOfferLastSeenMs.clear()
        missedOfferScanCount.clear()
        ocrActiveOfferApps.clear()
        estimatedA11yOfferApps.clear()
        ocrNoMatchCountByApp.clear()
        activeOfferRideKey.clear()
        appPaneBoundsByKey.clear()
        floatingClicker?.hide(preserveSavedState = true)
        if (::overlayManager.isInitialized) {
            overlayManager.dismissAll()
        }
        if (::voiceSpeaker.isInitialized) {
            voiceSpeaker.shutdown()
        }
        if (KeepAliveAutomationService.shouldKeepAlive(applicationContext)) {
            RadarMonitorController.syncState(applicationContext, applicationContext)
        } else {
            RadarMonitorController.stop()
        }
    }

    override fun onDestroy() {
        isServiceRunning = false
        foregroundWatchActive = false
        last99WindowBounds = null
        rescanRequested.set(false)
        currentService = null
        floatingClicker?.hide(preserveSavedState = true)
        floatingClicker = null
        removeTouchWatcherImmediate()
        super.onDestroy()
        handler.removeCallbacksAndMessages(null)
        synchronized(dismissLock) {
            dismissRunnables.clear()
            finalizeIgnoredRunnables.clear()
        }
        activeOfferShownMs.clear()
        activeOfferLastSeenMs.clear()
        missedOfferScanCount.clear()
        scanExecutor.shutdownNow()
        ioExecutor.shutdownNow()
        if (::overlayManager.isInitialized) {
            overlayManager.dismissAll()
        }
        if (::voiceSpeaker.isInitialized) {
            voiceSpeaker.shutdown()
        }
        ocrActiveOfferApps.clear()
        estimatedA11yOfferApps.clear()
        ocrNoMatchCountByApp.clear()
        activeOfferRideKey.clear()
        appPaneBoundsByKey.clear()
        ocrExtractor.close()
        if (KeepAliveAutomationService.shouldKeepAlive(applicationContext)) {
            KeepAliveAutomationService.sync(applicationContext)
            KeepAliveAutomationService.scheduleRestartIfNeeded(applicationContext, delayMs = 2_000L)
            RadarMonitorController.syncState(applicationContext, applicationContext)
        } else {
            RadarMonitorController.stop()
        }
    }

    private fun scanNavigationNodeTree(node: AccessibilityNodeInfo?) {
        if (node == null) return
        val queue = ArrayDeque<AccessibilityNodeInfo>()
        queue.add(node)
        var visited = 0
        var detectedSpeed = 0
        var detectedLane = ""
        while (queue.isNotEmpty() && visited < 100) {
            visited++
            val cur = queue.removeFirst() ?: continue
            try {
                val text = cur.text?.toString()?.trim().orEmpty()
                val desc = cur.contentDescription?.toString()?.trim().orEmpty()
                val combined = "$text $desc".lowercase(Locale.ROOT)

                if (text.matches(Regex("^(30|40|50|60|70|80|90|100|110|120)$"))) {
                    val spd = text.toIntOrNull() ?: 0
                    if (spd in 20..140) {
                        detectedSpeed = spd
                    }
                }
                if (combined.contains("expressa") || combined.contains("marginal")) {
                    detectedLane = "expressa"
                } else if (combined.contains("local")) {
                    detectedLane = "local"
                } else if (combined.contains("central")) {
                    detectedLane = "central"
                }

                val childCount = cur.childCount
                for (i in 0 until minOf(childCount, 12)) {
                    val child = cur.getChild(i)
                    if (child != null) {
                        queue.add(child)
                    }
                }
            } catch (_: Throwable) {
            }
        }
        if (detectedSpeed > 0 || detectedLane.isNotEmpty()) {
            FixedRadarManager.updateWazeNavigationContext(detectedSpeed, detectedLane)
        }
    }
}

