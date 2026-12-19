package com.rotalucro.app

import android.accessibilityservice.AccessibilityService
import android.accessibilityservice.AccessibilityServiceInfo
import android.accessibilityservice.GestureDescription
import android.graphics.Path
import android.graphics.Rect
import android.os.Handler
import android.os.Looper
import android.view.accessibility.AccessibilityEvent

class TabletSplitAccessibilityService : AccessibilityService() {

    companion object {
        @Volatile
        var isServiceRunning: Boolean = false

        @Volatile
        var lastSeenAppPackage: String = "Nenhum"

        @Volatile
        var lastScanStatus: String = "Aguardando abrir 99, Uber ou InDrive"
    }

    private val handler = Handler(Looper.getMainLooper())
    private lateinit var overlayManager: FloatingOverlayManager
    private lateinit var voiceSpeaker: RideVoiceSpeaker

    private var pausedUntilMs: Long = 0L
    private var lastOfferSignatures = mutableMapOf<String, String>()
    private var lastOfferTimestamps = mutableMapOf<String, Long>()
    private var alternateSwipe = false

    private val monitoredPackages = setOf(
        DriverSettings.PACKAGE_UBER,
        DriverSettings.PACKAGE_99,
        DriverSettings.PACKAGE_99_LEGACY,
        DriverSettings.PACKAGE_99_DIDI,
        DriverSettings.PACKAGE_INDRIVE
    )

    private fun isMonitoredPackage(pkg: String): Boolean {
        if (pkg in monitoredPackages) return true
        val lower = pkg.lowercase()
        return lower.contains("app99.driver") ||
            lower.contains("taxis99.driver") ||
            lower.contains("didiglobal.driver") ||
            lower.contains("ubercab.driver") ||
            lower.contains("indriver")
    }

    private val clickerRunnable = object : Runnable {
        override fun run() {
            val settings = RideStorage.loadSettings(this@TabletSplitAccessibilityService)
            val now = System.currentTimeMillis()

            if (settings.clickerEnabled && now >= pausedUntilMs) {
                val targetBounds = findWindowBounds(settings.clickerTargetPackage)
                if (targetBounds != null) {
                    when (settings.clickerMode) {
                        ClickerMode.TAP -> dispatchTapInBounds(targetBounds, settings.tapXRatio, settings.tapYRatio)
                        ClickerMode.SWIPE_DOWN -> dispatchSwipeDownInBounds(targetBounds)
                        ClickerMode.ALTERNATE -> {
                            if (alternateSwipe) {
                                dispatchSwipeDownInBounds(targetBounds)
                            } else {
                                dispatchTapInBounds(targetBounds, settings.tapXRatio, settings.tapYRatio)
                            }
                            alternateSwipe = !alternateSwipe
                        }
                    }
                }
            }

            val delayMs = (settings.intervalSec.coerceAtLeast(1)) * 1000L
            handler.postDelayed(this, delayMs)
        }
    }

    override fun onServiceConnected() {
        super.onServiceConnected()
        isServiceRunning = true
        lastScanStatus = "Leitor conectado e pronto"
        RideNotificationHelper.ensureChannels(this)
        overlayManager = FloatingOverlayManager(this)
        voiceSpeaker = RideVoiceSpeaker(this)
        serviceInfo = serviceInfo.apply {
            flags = flags or
                AccessibilityServiceInfo.FLAG_RETRIEVE_INTERACTIVE_WINDOWS or
                AccessibilityServiceInfo.FLAG_INCLUDE_NOT_IMPORTANT_VIEWS
        }
        handler.postDelayed(clickerRunnable, 2000L)
    }

    private fun processRootNode(
        pkg: String,
        root: android.view.accessibility.AccessibilityNodeInfo,
        bounds: Rect,
        settings: DriverSettings
    ): Boolean {
        if (!isMonitoredPackage(pkg)) return false
        lastSeenAppPackage = pkg

        val lines = mutableListOf<String>()
        RideParser.collectNodes(root, lines)
        if (lines.isEmpty()) {
            lastScanStatus = "App aberto, mas 0 textos legíveis"
            return false
        }

        val offer = RideParser.parseRideOffer(pkg, lines)
        if (offer == null) {
            val hasRS = lines.any { it.contains("R$") }
            lastScanStatus = if (hasRS) {
                "R$ visto (${lines.size} textos), sem formato de oferta"
            } else {
                "Monitorando ${DriverSettings.appNameFromPackage(pkg)} (${lines.size} textos)"
            }
            return false
        }

        val now = System.currentTimeMillis()
        val signature = "${offer.fareBRL}_${offer.originAddress}_${offer.destinationAddress}"
        val lastSig = lastOfferSignatures[pkg]
        val lastTime = lastOfferTimestamps[pkg] ?: 0L
        if (lastSig == signature && (now - lastTime) < 12_000L) return true
        lastOfferSignatures[pkg] = signature
        lastOfferTimestamps[pkg] = now

        val effectiveBounds = if (bounds.width() > 0 && bounds.height() > 0) {
            bounds
        } else {
            val dm = resources.displayMetrics
            Rect(0, 0, dm.widthPixels, dm.heightPixels)
        }

        val calc = RideCalculator.calculate(offer, settings)
        lastScanStatus = "Oferta lida: ${RideCalculator.formatBRL(offer.fareBRL)} (${offer.category})"

        // Salva o cartão completo no histórico local do app
        RideStorage.saveCard(
            this,
            SavedRideCard(offer = offer, calc = calc, decision = "ACCEPTED")
        )

        // Exibe o pop-up flutuante estilo GigU dentro da janela correspondente
        overlayManager.showSemaphorePopup(pkg, effectiveBounds, offer, calc, settings) { err ->
            lastScanStatus = err
        }
        handler.postDelayed({ overlayManager.dismissPopup(pkg) }, 18_000L)

        // Dispara notificação flutuante (heads-up) caso ativada nas configurações
        if (settings.pushHeadsUpEnabled) {
            RideNotificationHelper.showFloatingRideNotification(this, offer, calc)
        }

        // Leitura em voz alta: "Aceitar / Analisar / Recusar corrida no valor de ..."
        if (settings.voiceReadEnabled && ::voiceSpeaker.isInitialized) {
            voiceSpeaker.speakRideVerdict(offer.fareBRL, calc.verdict)
        }

        // Pausa o clicador autônomo pelo tempo configurado (padrão 10 segundos)
        pausedUntilMs = now + (settings.pauseOnRideSec * 1000L)
        return true
    }

    override fun onAccessibilityEvent(event: AccessibilityEvent?) {
        isServiceRunning = true
        val settings = RideStorage.loadSettings(this)
        val foundOfferPackages = mutableSetOf<String>()

        // 1) Inspeciona todas as janelas visíveis (Uber, 99 e InDrive)
        val windowList = try { windows } catch (_: Exception) { emptyList() }
        for (window in windowList) {
            val root = try { window.root } catch (_: Exception) { null } ?: continue
            val pkg = root.packageName?.toString() ?: continue
            if (!isMonitoredPackage(pkg)) continue

            val bounds = Rect()
            window.getBoundsInScreen(bounds)
            if (processRootNode(pkg, root, bounds, settings)) {
                foundOfferPackages.add(pkg)
            }
        }

        // 2) Fallback essencial: janela ativa (quando o pop-up da 99 não aparece na lista `windows`)
        val activeRoot = try { rootInActiveWindow } catch (_: Exception) { null }
        val activePkg = activeRoot?.packageName?.toString()
        if (activeRoot != null && activePkg != null && isMonitoredPackage(activePkg) && activePkg !in foundOfferPackages) {
            val bounds = Rect()
            activeRoot.getBoundsInScreen(bounds)
            if (processRootNode(activePkg, activeRoot, bounds, settings)) {
                foundOfferPackages.add(activePkg)
            }
        }

        // 3) Fallback extra: nó direto do evento (quando o pop-up dispara em overlay separado)
        val eventPkg = event?.packageName?.toString()
        if (eventPkg != null && isMonitoredPackage(eventPkg) && eventPkg !in foundOfferPackages) {
            val src = try { event?.source } catch (_: Exception) { null }
            if (src != null) {
                var rootNode: android.view.accessibility.AccessibilityNodeInfo = src
                var steps = 0
                while (steps < 12) {
                    val parent = try { rootNode.parent } catch (_: Exception) { null } ?: break
                    rootNode = parent
                    steps++
                }
                val bounds = Rect()
                rootNode.getBoundsInScreen(bounds)
                processRootNode(eventPkg, rootNode, bounds, settings)
            }
        }
    }

    private fun findWindowBounds(packageName: String): Rect? {
        val match99 = DriverSettings.is99Package(packageName)
        val windowList = try { windows } catch (_: Exception) { emptyList() }
        for (window in windowList) {
            val root = try { window.root } catch (_: Exception) { null } ?: continue
            val pkg = root.packageName?.toString() ?: continue
            if (pkg == packageName || (match99 && DriverSettings.is99Package(pkg))) {
                return Rect().also { window.getBoundsInScreen(it) }
            }
        }
        return null
    }

    private fun dispatchTapInBounds(bounds: Rect, xRatio: Float, yRatio: Float) {
        val clickX = bounds.left + bounds.width() * xRatio.coerceIn(0.1f, 0.9f)
        val clickY = bounds.top + bounds.height() * yRatio.coerceIn(0.15f, 0.88f)
        val path = Path().apply { moveTo(clickX, clickY) }
        val gesture = GestureDescription.Builder()
            .addStroke(GestureDescription.StrokeDescription(path, 0L, 60L))
            .build()
        dispatchGesture(gesture, null, null)
    }

    private fun dispatchSwipeDownInBounds(bounds: Rect) {
        val centerX = bounds.left + bounds.width() * 0.5f
        val startY = bounds.top + bounds.height() * 0.24f
        val endY = bounds.top + bounds.height() * 0.72f
        val path = Path().apply {
            moveTo(centerX, startY)
            lineTo(centerX, endY)
        }
        val gesture = GestureDescription.Builder()
            .addStroke(GestureDescription.StrokeDescription(path, 0L, 380L))
            .build()
        dispatchGesture(gesture, null, null)
    }

    override fun onInterrupt() {
        isServiceRunning = false
        handler.removeCallbacksAndMessages(null)
        if (::overlayManager.isInitialized) {
            overlayManager.dismissAll()
        }
        if (::voiceSpeaker.isInitialized) {
            voiceSpeaker.shutdown()
        }
    }

    override fun onDestroy() {
        isServiceRunning = false
        super.onDestroy()
        handler.removeCallbacksAndMessages(null)
        if (::overlayManager.isInitialized) {
            overlayManager.dismissAll()
        }
        if (::voiceSpeaker.isInitialized) {
            voiceSpeaker.shutdown()
        }
    }
}
