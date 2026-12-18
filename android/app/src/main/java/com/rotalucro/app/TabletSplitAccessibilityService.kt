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

    private val handler = Handler(Looper.getMainLooper())
    private lateinit var overlayManager: FloatingOverlayManager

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
        RideNotificationHelper.ensureChannels(this)
        overlayManager = FloatingOverlayManager(this)
        serviceInfo = serviceInfo.apply {
            flags = flags or
                AccessibilityServiceInfo.FLAG_RETRIEVE_INTERACTIVE_WINDOWS or
                AccessibilityServiceInfo.FLAG_INCLUDE_NOT_IMPORTANT_VIEWS
        }
        handler.postDelayed(clickerRunnable, 2000L)
    }

    private fun processRootNode(pkg: String, root: android.view.accessibility.AccessibilityNodeInfo, bounds: Rect, settings: DriverSettings) {
        if (pkg !in monitoredPackages) return

        val lines = mutableListOf<String>()
        RideParser.collectNodes(root, lines)
        val offer = RideParser.parseRideOffer(pkg, lines) ?: return

        val now = System.currentTimeMillis()
        val signature = "${offer.fareBRL}_${offer.originAddress}_${offer.destinationAddress}"
        val lastSig = lastOfferSignatures[pkg]
        val lastTime = lastOfferTimestamps[pkg] ?: 0L
        if (lastSig == signature && (now - lastTime) < 12_000L) return
        lastOfferSignatures[pkg] = signature
        lastOfferTimestamps[pkg] = now

        val effectiveBounds = if (bounds.width() > 0 && bounds.height() > 0) {
            bounds
        } else {
            val dm = resources.displayMetrics
            Rect(0, 0, dm.widthPixels, dm.heightPixels)
        }

        val calc = RideCalculator.calculate(offer, settings)

        // Salva o cartão completo no histórico local do app
        RideStorage.saveCard(
            this,
            SavedRideCard(offer = offer, calc = calc, decision = "ACCEPTED")
        )

        // Exibe o pop-up flutuante dentro da janela correspondente (fecha com 1 toque)
        overlayManager.showSemaphorePopup(pkg, effectiveBounds, offer, calc)

        // Dispara notificação flutuante (heads-up) com os cálculos da corrida
        RideNotificationHelper.showFloatingRideNotification(this, offer, calc)

        // Pausa o clicador autônomo pelo tempo configurado (padrão 10 segundos)
        pausedUntilMs = now + (settings.pauseOnRideSec * 1000L)
    }

    override fun onAccessibilityEvent(event: AccessibilityEvent?) {
        val settings = RideStorage.loadSettings(this)
        val seenPackages = mutableSetOf<String>()

        // Inspeciona todas as janelas da tela dividida (Uber, 99 e InDrive) de forma independente
        val windowList = try { windows } catch (_: Exception) { emptyList() }
        for (window in windowList) {
            val root = window.root ?: continue
            val pkg = root.packageName?.toString() ?: continue
            if (pkg !in monitoredPackages) continue
            seenPackages.add(pkg)

            val bounds = Rect()
            window.getBoundsInScreen(bounds)
            processRootNode(pkg, root, bounds, settings)
        }

        // Fallback essencial para quando a 99/Uber exibe pop-up fora da lista `windows`
        val activeRoot = try { rootInActiveWindow } catch (_: Exception) { null }
        val activePkg = activeRoot?.packageName?.toString()
        if (activeRoot != null && activePkg != null && activePkg in monitoredPackages && activePkg !in seenPackages) {
            val bounds = Rect()
            activeRoot.getBoundsInScreen(bounds)
            processRootNode(activePkg, activeRoot, bounds, settings)
        }
    }

    private fun findWindowBounds(packageName: String): Rect? {
        val match99 = DriverSettings.is99Package(packageName)
        val windowList = try { windows } catch (_: Exception) { emptyList() }
        for (window in windowList) {
            val root = window.root ?: continue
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
        handler.removeCallbacksAndMessages(null)
        if (::overlayManager.isInitialized) {
            overlayManager.dismissAll()
        }
    }

    override fun onDestroy() {
        super.onDestroy()
        handler.removeCallbacksAndMessages(null)
        if (::overlayManager.isInitialized) {
            overlayManager.dismissAll()
        }
    }
}
