package com.rotalucro.app.app99

import android.graphics.Rect
import com.rotalucro.app.DriverSettings

/**
 * Coordenador isolado da arquitetura 99.
 * Orquestra a análise de observações brutas de OCR, parsing de ofertas, máquina de estados
 * e entrega segura ao output sink de produção (pop-up e voz).
 */
class App99Coordinator(
    private val outputSink: App99Contracts.App99OutputSink?,
    private val diagnosticsListener: App99Contracts.App99DiagnosticsListener? = null
) {

    private val stateMachine = App99StateMachine()

    var isPipelineEnabled: Boolean = true

    fun setCooldowns(popupMs: Long, visibleMs: Long, dismissedMs: Long) {
        stateMachine.popupCooldownMs = popupMs
        stateMachine.visibleCooldownMs = visibleMs
        stateMachine.dismissedCooldownMs = dismissedMs
    }

    fun handleObservation(observation: App99Contracts.App99RawObservation) {
        if (!isPipelineEnabled) return
        if (!App99PackageDetector.isApp99Package(observation.packageName)) return

        val parsed = App99OfferParser.parseOffer(observation.packageName, observation.rawLines)
        if (parsed == null) {
            logDiag("PARSER", "99 OCR (${observation.source.label}): sem oferta válida (${observation.rawLines.size} linhas)")
            return
        }

        val appKey = DriverSettings.appSlotKey(observation.packageName)

        if (!parsed.isComplete) {
            logDiag("PARSER", "99 OCR (${observation.source.label}): Dados incompletos (falta embarque) — R$ ${parsed.fareBRL}")
            outputSink?.onApp99StatusChanged("99: DADOS INCOMPLETOS — AVALIAÇÃO INDISPONÍVEL")
            return
        }

        val rideOffer = parsed.toRideOffer(observation.source.label)
        val normalizedOrigin = rideOffer.originAddress.trim().lowercase(java.util.Locale.ROOT)
        val normalizedDest = rideOffer.destinationAddress.trim().lowercase(java.util.Locale.ROOT)
        val fareFormatted = String.format(java.util.Locale.US, "%.2f", rideOffer.fareBRL)
        val totalKmKey = String.format(java.util.Locale.US, "%.1f", rideOffer.pickupDistanceKm + rideOffer.tripDistanceKm)
        val totalMinKey = rideOffer.pickupTimeMin + rideOffer.tripTimeMin
        val signature = "${fareFormatted}_${totalKmKey}_${totalMinKey}_${normalizedOrigin}_$normalizedDest"
        val rideIdentityKey = "$appKey|$fareFormatted|${normalizedOrigin.take(36)}|${normalizedDest.take(36)}"

        val suppressResult = stateMachine.shouldSuppressOrDuplicate(
            appKey = appKey,
            signature = signature,
            rideIdentityKey = rideIdentityKey,
            hasRealAddresses = normalizedOrigin.isNotBlank() && !normalizedOrigin.startsWith("endereço de embarque")
        )

        when (suppressResult) {
            App99StateMachine.SuppressResult.ACCEPTED -> {
                logDiag("COORD", "99 Oferta aceita pelo pipeline isolado: R$ $fareFormatted (${rideOffer.category})")
                val candidate = App99Contracts.App99OfferCandidate(
                    offer = rideOffer,
                    source = observation.source,
                    windowBounds = observation.windowBounds,
                    signature = signature,
                    rideIdentityKey = rideIdentityKey,
                    rawLines = observation.rawLines
                )
                outputSink?.onApp99OfferDetected(candidate)
            }
            else -> {
                logDiag("COORD", "99 Oferta suprimida pela máquina de estados ($suppressResult): R$ $fareFormatted")
            }
        }
    }

    fun notifyUserDismissed(packageName: String, signature: String?) {
        val appKey = DriverSettings.appSlotKey(packageName)
        stateMachine.markDismissed(appKey, signature)
        outputSink?.onApp99OfferDismissed(appKey)
        logDiag("COORD", "Oferta dispensada pelo usuário em $packageName")
    }

    fun resetState(packageName: String) {
        val appKey = DriverSettings.appSlotKey(packageName)
        stateMachine.clearState(appKey)
        logDiag("COORD", "Estado reiniciado para $packageName")
    }

    private fun logDiag(tag: String, message: String) {
        diagnosticsListener?.onDiagnosticLog(tag, message)
    }
}
