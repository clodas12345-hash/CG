package com.rotalucro.app.app99

import android.graphics.Rect
import com.rotalucro.app.DriverSettings

/**
 * Coordenador isolado da arquitetura 99.
 * Pronto para receber observações de acessibilidade ou OCR, processar pela máquina de estados
 * e entregar resultados validados ao sink de produção sem tocar em Uber ou InDrive.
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

        logDiag("COORD", "Observação recebida de ${observation.source.label} (${observation.rawLines.size} linhas)")
        // Etapas 2 e 3 injetarão o parser e extração de ofertas reais aqui.
    }

    fun notifyUserDismissed(packageName: String, signature: String?) {
        val appKey = DriverSettings.canonicalPackageName(packageName)
        stateMachine.markDismissed(appKey, signature)
        outputSink?.onApp99OfferDismissed(appKey)
        logDiag("COORD", "Oferta dispensada pelo usuário em $packageName")
    }

    fun resetState(packageName: String) {
        val appKey = DriverSettings.canonicalPackageName(packageName)
        stateMachine.clearState(appKey)
        logDiag("COORD", "Estado reiniciado para $packageName")
    }

    private fun logDiag(tag: String, message: String) {
        diagnosticsListener?.onDiagnosticLog(tag, message)
    }
}
