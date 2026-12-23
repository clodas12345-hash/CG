package com.rotalucro.app.app99

import android.os.SystemClock
import java.util.concurrent.ConcurrentHashMap

/**
 * Máquina de estados, deduplicação e cooldowns exclusivos para ofertas da 99.
 * Garante que a mesma oferta não seja disparada em looping, respeitando janelas de 10s a 30s.
 */
class App99StateMachine {

    private val lastOfferSignatures = ConcurrentHashMap<String, String>()
    private val lastRideIdentityKeys = ConcurrentHashMap<String, String>()
    private val lastOfferTimestamps = ConcurrentHashMap<String, Long>()
    private val recentOfferShownMs = ConcurrentHashMap<String, Long>()
    private val dismissedOfferSignatures = ConcurrentHashMap<String, String>()
    private val dismissedOfferTimestamps = ConcurrentHashMap<String, Long>()
    private val activeOfferRideKey = ConcurrentHashMap<String, String>()

    var popupCooldownMs: Long = 10_000L
    var visibleCooldownMs: Long = 10_000L
    var dismissedCooldownMs: Long = 12_000L

    fun shouldSuppressOrDuplicate(
        appKey: String,
        signature: String,
        rideIdentityKey: String,
        hasRealAddresses: Boolean
    ): SuppressResult {
        val now = System.currentTimeMillis()
        val nowMono = SystemClock.elapsedRealtime()

        // Limpeza de entradas antigas (>60s)
        cleanupOldEntries(now)

        val lastShownSame = recentOfferShownMs[rideIdentityKey] ?: 0L
        val effectivePopupCd = if (hasRealAddresses) popupCooldownMs else (popupCooldownMs / 2).coerceAtLeast(4_000L)
        val withinSameRideWindow = effectivePopupCd > 0L && lastShownSame > 0L && (now - lastShownSame) < effectivePopupCd

        val dismissedSig = dismissedOfferSignatures[appKey]
        val dismissedAt = dismissedOfferTimestamps[appKey] ?: 0L
        val recentlyDismissedSame = (dismissedSig == signature || dismissedSig == rideIdentityKey) &&
            (now - dismissedAt) < dismissedCooldownMs

        val lastSig = lastOfferSignatures[appKey]
        val lastRideKey = lastRideIdentityKeys[appKey]
        val isSameOfferStillVisible = (signature == lastSig || rideIdentityKey == lastRideKey) &&
            (now - (lastOfferTimestamps[appKey] ?: 0L)) < visibleCooldownMs

        when {
            withinSameRideWindow -> return SuppressResult.SUPPRESSED_WINDOW
            isSameOfferStillVisible -> return SuppressResult.SUPPRESSED_VISIBLE
            recentlyDismissedSame -> return SuppressResult.SUPPRESSED_DISMISSED
            else -> {
                lastOfferSignatures[appKey] = signature
                lastRideIdentityKeys[appKey] = rideIdentityKey
                lastOfferTimestamps[appKey] = now
                recentOfferShownMs[rideIdentityKey] = now
                dismissedOfferSignatures.remove(appKey)
                dismissedOfferTimestamps.remove(appKey)
                activeOfferRideKey[appKey] = rideIdentityKey
                return SuppressResult.ACCEPTED
            }
        }
    }

    fun markDismissed(appKey: String, signature: String?) {
        val now = System.currentTimeMillis()
        if (!signature.isNullOrBlank()) {
            dismissedOfferSignatures[appKey] = signature
        }
        dismissedOfferTimestamps[appKey] = now
        activeOfferRideKey.remove(appKey)
    }

    fun clearState(appKey: String) {
        lastOfferSignatures.remove(appKey)
        lastRideIdentityKeys.remove(appKey)
        lastOfferTimestamps.remove(appKey)
        dismissedOfferSignatures.remove(appKey)
        dismissedOfferTimestamps.remove(appKey)
        activeOfferRideKey.remove(appKey)
        recentOfferShownMs.clear()
    }

    private fun cleanupOldEntries(now: Long) {
        val itShown = recentOfferShownMs.entries.iterator()
        while (itShown.hasNext()) {
            if ((now - itShown.next().value) >= 60_000L) {
                itShown.remove()
            }
        }
    }

    enum class SuppressResult {
        ACCEPTED,
        SUPPRESSED_WINDOW,
        SUPPRESSED_VISIBLE,
        SUPPRESSED_DISMISSED
    }
}
