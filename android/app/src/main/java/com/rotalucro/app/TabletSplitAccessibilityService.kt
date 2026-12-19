package com.rotalucro.app

import android.accessibilityservice.AccessibilityService
import android.accessibilityservice.AccessibilityServiceInfo
import android.accessibilityservice.GestureDescription
import android.graphics.Path
import android.graphics.Rect
import android.os.Handler
import android.os.Looper
import android.os.SystemClock
import android.view.accessibility.AccessibilityEvent
import android.view.accessibility.AccessibilityNodeInfo
import java.util.concurrent.Executors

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
    private val ioExecutor = Executors.newSingleThreadExecutor()
    private lateinit var overlayManager: FloatingOverlayManager
    private lateinit var voiceSpeaker: RideVoiceSpeaker

    private var cachedSettings: DriverSettings = DriverSettings()
    private var lastSettingsLoadMs: Long = 0L

    private data class PendingOffer(
        val id: String,
        val timestampMs: Long
    )

    private var pausedUntilMs: Long = 0L
    private val lastOfferSignatures = mutableMapOf<String, String>()
    private val lastOfferTimestamps = mutableMapOf<String, Long>()
    private val pendingOffers = mutableMapOf<String, PendingOffer>()
    private val lastInTripCheckMs = mutableMapOf<String, Long>()
    private val lastScanByPackageMs = mutableMapOf<String, Long>()
    private val dismissRunnables = mutableMapOf<String, Runnable>()
    private var alternateSwipe = false
    private var lastFullWindowScanMs: Long = 0L

    private val acceptClickRegex = Regex(
        "^\\s*(?:aceitar|corresponder|selecionar|confirmar|tenho interesse)" +
            "(?:\\s+(?:corrida|viagem|agora|oferta|pedido|\\(?\\d+\\s*s?\\)?))?\\s*$",
        RegexOption.IGNORE_CASE
    )

    private val rejectClickRegex = Regex(
        "^\\s*(?:recusar|ignorar|rejeitar|dispensar)" +
            "(?:\\s+(?:corrida|viagem|oferta|pedido))?\\s*$",
        RegexOption.IGNORE_CASE
    )

    private val inTripConfirmKeywords = listOf(
        "cancelar viagem",
        "cancelar corrida",
        "iniciar viagem",
        "iniciar corrida",
        "buscar passageiro",
        "embarcar passageiro",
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
        "cheguei ao local"
    )

    private val burstScan250 = Runnable { scanAllMonitoredWindows(force = true) }
    private val burstScan650 = Runnable { scanAllMonitoredWindows(force = true) }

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

    private fun isPackageEnabledForReading(pkg: String, settings: DriverSettings): Boolean {
        val lower = pkg.lowercase()
        return when {
            pkg == DriverSettings.PACKAGE_UBER || lower.contains("ubercab.driver") -> settings.readUberEnabled
            DriverSettings.is99Package(pkg) ||
                lower.contains("app99.driver") ||
                lower.contains("taxis99.driver") ||
                lower.contains("didiglobal.driver") -> settings.read99Enabled
            pkg == DriverSettings.PACKAGE_INDRIVE || lower.contains("indriver") -> settings.readInDriveEnabled
            else -> false
        }
    }

    private fun getSettingsFast(forceRefresh: Boolean = false): DriverSettings {
        val now = SystemClock.elapsedRealtime()
        if (forceRefresh || lastSettingsLoadMs == 0L || (now - lastSettingsLoadMs) > 2000L) {
            cachedSettings = RideStorage.loadSettings(this)
            lastSettingsLoadMs = now
        }
        return cachedSettings
    }

    private val clickerRunnable = object : Runnable {
        override fun run() {
            val settings = getSettingsFast()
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
        cachedSettings = RideStorage.loadSettings(this)
        lastSettingsLoadMs = SystemClock.elapsedRealtime()
        serviceInfo = serviceInfo.apply {
            notificationTimeout = 0
            packageNames = arrayOf(
                DriverSettings.PACKAGE_UBER,
                DriverSettings.PACKAGE_99,
                DriverSettings.PACKAGE_99_LEGACY,
                DriverSettings.PACKAGE_99_DIDI,
                DriverSettings.PACKAGE_INDRIVE
            )
            flags = AccessibilityServiceInfo.FLAG_RETRIEVE_INTERACTIVE_WINDOWS
        }
        handler.postDelayed(clickerRunnable, 2000L)
    }

    private fun processRootNode(
        pkg: String,
        root: AccessibilityNodeInfo,
        bounds: Rect,
        settings: DriverSettings,
        scannedReadablePackages: MutableSet<String>
    ): Boolean {
        if (!isPackageEnabledForReading(pkg, settings)) return false
        lastSeenAppPackage = pkg

        val cardLines = RideParser.extractOfferCardLines(root, pkg)
        if (cardLines.isEmpty()) {
            scannedReadablePackages.add(pkg)
            checkInTripTransition(pkg, root)
            lastScanStatus = "Monitorando ${DriverSettings.appNameFromPackage(pkg)} (aguardando cartaz de corrida)"
            return false
        }
        scannedReadablePackages.add(pkg)

        val offer = RideParser.parseRideOffer(pkg, cardLines)
        if (offer == null) {
            lastScanStatus = "Cartaz visto (${cardLines.size} textos), validando oferta"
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

        // 1) PRIORIDADE MÁXIMA: exibe o pop-up flutuante imediatamente (< 1ms na main thread)
        overlayManager.showSemaphorePopup(pkg, effectiveBounds, offer, calc, settings) { err ->
            lastScanStatus = err
        }

        // Reinicia o timer de fechamento automático (não deixa o timer antigo fechar o cartão novo)
        dismissRunnables.remove(pkg)?.let { handler.removeCallbacks(it) }
        val dismissTask = Runnable { overlayManager.dismissPopup(pkg) }
        dismissRunnables[pkg] = dismissTask
        handler.postDelayed(dismissTask, 18_000L)

        // Pausa o clicador autônomo pelo tempo configurado (padrão 10 segundos)
        pausedUntilMs = now + (settings.pauseOnRideSec * 1000L)

        // 2) Leitura em voz alta sem atrasar o pop-up
        if (settings.voiceReadEnabled && ::voiceSpeaker.isInitialized) {
            voiceSpeaker.speakRideVerdict(offer.fareBRL, calc.verdict)
        }

        // 3) Histórico (salva como DETECTED até o motorista aceitar!) e push heads-up em background
        pendingOffers[pkg] = PendingOffer(id = offer.id, timestampMs = now)
        val savedCard = SavedRideCard(offer = offer, calc = calc, decision = "DETECTED")
        val pushEnabled = settings.pushHeadsUpEnabled
        ioExecutor.execute {
            try {
                RideStorage.saveCard(applicationContext, savedCard)
            } catch (_: Exception) {
            }
            if (pushEnabled) {
                try {
                    RideNotificationHelper.showFloatingRideNotification(applicationContext, offer, calc)
                } catch (_: Exception) {
                }
            }
        }
        return true
    }

    private fun markPendingOfferDecision(pkg: String, decision: String, statusLabel: String) {
        val pending = pendingOffers.remove(pkg) ?: return
        val ageMs = System.currentTimeMillis() - pending.timestampMs
        if (ageMs > 30_000L) return

        dismissRunnables.remove(pkg)?.let { handler.removeCallbacks(it) }
        overlayManager.dismissPopup(pkg)
        lastScanStatus = statusLabel

        ioExecutor.execute {
            try {
                RideStorage.updateCardDecision(applicationContext, pending.id, decision)
            } catch (_: Exception) {
            }
        }
    }

    private fun collectClickLabels(node: AccessibilityNodeInfo?, out: MutableList<String>, depth: Int = 0) {
        if (node == null || depth > 2 || out.size >= 12) return
        node.text?.toString()?.trim()?.takeIf { it.isNotEmpty() }?.let { out.add(it) }
        node.contentDescription?.toString()?.trim()?.takeIf { it.isNotEmpty() }?.let { out.add(it) }
        val count = try { node.childCount } catch (_: Exception) { 0 }
        for (i in 0 until count) {
            val child = try { node.getChild(i) } catch (_: Exception) { null } ?: continue
            collectClickLabels(child, out, depth + 1)
        }
    }

    private fun handleViewClicked(pkg: String, event: AccessibilityEvent) {
        val pending = pendingOffers[pkg] ?: return
        if ((System.currentTimeMillis() - pending.timestampMs) > 30_000L) {
            pendingOffers.remove(pkg)
            return
        }

        val labels = mutableListOf<String>()
        event.text?.forEach { t ->
            t?.toString()?.trim()?.takeIf { it.isNotEmpty() }?.let { labels.add(it) }
        }
        event.contentDescription?.toString()?.trim()?.takeIf { it.isNotEmpty() }?.let { labels.add(it) }
        val src = try { event.source } catch (_: Exception) { null }
        collectClickLabels(src, labels)

        if (labels.any { acceptClickRegex.matches(it) }) {
            markPendingOfferDecision(pkg, "ACCEPTED", "Corrida aceita salva no Mapa de Calor")
        } else if (labels.any { rejectClickRegex.matches(it) }) {
            markPendingOfferDecision(pkg, "REJECTED", "Corrida recusada")
        }
    }

    private fun checkInTripTransition(pkg: String, root: AccessibilityNodeInfo) {
        val pending = pendingOffers[pkg] ?: return
        val ageMs = System.currentTimeMillis() - pending.timestampMs
        if (ageMs < 1_200L) return
        if (ageMs > 25_000L) {
            pendingOffers.remove(pkg)
            return
        }
        val nowMono = SystemClock.elapsedRealtime()
        val lastCheck = lastInTripCheckMs[pkg] ?: 0L
        if ((nowMono - lastCheck) < 500L) return
        lastInTripCheckMs[pkg] = nowMono

        val lines = ArrayList<String>(48)
        RideParser.collectNodes(root, lines)
        if (lines.isEmpty()) return
        val joined = lines.joinToString(" ").lowercase()
        if (inTripConfirmKeywords.any { joined.contains(it) }) {
            markPendingOfferDecision(pkg, "ACCEPTED", "Corrida aceita detectada (em rota)")
        }
    }

    private fun scanAllMonitoredWindows(force: Boolean) {
        val nowMono = SystemClock.elapsedRealtime()
        if (!force && (nowMono - lastFullWindowScanMs) < 160L) return
        lastFullWindowScanMs = nowMono

        val settings = getSettingsFast(forceRefresh = force)
        val scannedReadable = mutableSetOf<String>()

        val activeRoot = try { rootInActiveWindow } catch (_: Exception) { null }
        val activePkg = activeRoot?.packageName?.toString()
        if (activeRoot != null && activePkg != null && isPackageEnabledForReading(activePkg, settings)) {
            val bounds = Rect()
            activeRoot.getBoundsInScreen(bounds)
            if (processRootNode(activePkg, activeRoot, bounds, settings, scannedReadable)) {
                return
            }
        }

        val windowList = try { windows } catch (_: Exception) { emptyList() }
        for (window in windowList) {
            val root = try { window.root } catch (_: Exception) { null } ?: continue
            val pkg = root.packageName?.toString() ?: continue
            if (!isPackageEnabledForReading(pkg, settings) || pkg in scannedReadable) continue

            val bounds = Rect()
            window.getBoundsInScreen(bounds)
            processRootNode(pkg, root, bounds, settings, scannedReadable)
        }
    }

    private fun scheduleBurstFollowUp() {
        handler.removeCallbacks(burstScan250)
        handler.removeCallbacks(burstScan650)
        handler.postDelayed(burstScan250, 250L)
        handler.postDelayed(burstScan650, 650L)
    }

    override fun onAccessibilityEvent(event: AccessibilityEvent?) {
        isServiceRunning = true
        if (event == null) return

        val eventType = event.eventType
        val eventPkg = event.packageName?.toString()
        val isEventMonitored = eventPkg != null && isMonitoredPackage(eventPkg)

        // Detecta imediatamente quando o motorista clica em "Aceitar" ou "Recusar"
        if (eventType == AccessibilityEvent.TYPE_VIEW_CLICKED) {
            if (isEventMonitored && eventPkg != null) {
                handleViewClicked(eventPkg, event)
            }
            return
        }

        val isWindowChange = eventType == AccessibilityEvent.TYPE_WINDOW_STATE_CHANGED ||
            eventType == AccessibilityEvent.TYPE_WINDOWS_CHANGED

        // Ignora imediatamente eventos de apps não monitorados (teclado, relógio, launcher, sistema)
        if (!isEventMonitored && !isWindowChange) return

        val nowMono = SystemClock.elapsedRealtime()
        val settings = getSettingsFast(forceRefresh = isWindowChange)
        val isEventEnabledForRead = eventPkg != null && isPackageEnabledForReading(eventPkg, settings)
        val scannedReadable = mutableSetOf<String>()

        if (isEventEnabledForRead && eventPkg != null) {
            // Throttle leve apenas em rajadas de contentChanged da mesma janela (nunca atrasa o 1º evento!)
            val lastPkgScan = lastScanByPackageMs[eventPkg] ?: 0L
            if (!isWindowChange && (nowMono - lastPkgScan) < 140L) return
            lastScanByPackageMs[eventPkg] = nowMono

            // Caminho mais rápido: lê primeiro a janela ativa se for o próprio app habilitado
            val activeRoot = try { rootInActiveWindow } catch (_: Exception) { null }
            val activePkg = activeRoot?.packageName?.toString()
            if (activeRoot != null && activePkg != null && isPackageEnabledForReading(activePkg, settings)) {
                val bounds = Rect()
                activeRoot.getBoundsInScreen(bounds)
                if (processRootNode(activePkg, activeRoot, bounds, settings, scannedReadable)) {
                    return
                }
            }

            // Fallback imediato para nó do próprio evento (overlay separado da 99/Uber)
            if (eventPkg !in scannedReadable) {
                val src = try { event.source } catch (_: Exception) { null }
                if (src != null) {
                    var rootNode: AccessibilityNodeInfo = src
                    var steps = 0
                    while (steps < 12) {
                        val parent = try { rootNode.parent } catch (_: Exception) { null } ?: break
                        rootNode = parent
                        steps++
                    }
                    val bounds = Rect()
                    rootNode.getBoundsInScreen(bounds)
                    if (processRootNode(eventPkg, rootNode, bounds, settings, scannedReadable)) {
                        return
                    }
                }
            }

            if (isWindowChange) {
                scheduleBurstFollowUp()
            }
            if (eventPkg in scannedReadable && !isWindowChange) return
        }

        // Ignora contentChanged de apps desmarcados pelo motorista
        if (!isEventEnabledForRead && !isWindowChange) return

        // Varre todas as janelas visíveis (essencial para tela dividida e pop-up flutuante)
        if (!isWindowChange && (nowMono - lastFullWindowScanMs) < 180L) return
        lastFullWindowScanMs = nowMono

        val windowList = try { windows } catch (_: Exception) { emptyList() }
        for (window in windowList) {
            val root = try { window.root } catch (_: Exception) { null } ?: continue
            val pkg = root.packageName?.toString() ?: continue
            if (!isPackageEnabledForReading(pkg, settings) || pkg in scannedReadable) continue

            val bounds = Rect()
            window.getBoundsInScreen(bounds)
            processRootNode(pkg, root, bounds, settings, scannedReadable)
        }

        if (isWindowChange && isEventEnabledForRead) {
            scheduleBurstFollowUp()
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
        dismissRunnables.clear()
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
        dismissRunnables.clear()
        ioExecutor.shutdownNow()
        if (::overlayManager.isInitialized) {
            overlayManager.dismissAll()
        }
        if (::voiceSpeaker.isInitialized) {
            voiceSpeaker.shutdown()
        }
    }
}

