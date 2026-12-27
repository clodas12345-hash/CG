package com.rotalucro.app

import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent

/**
 * Reativa o serviço de proteção em segundo plano após reinicialização do aparelho,
 * atualização do APK ou alarme interno de recuperação.
 */
class BootKeepAliveReceiver : BroadcastReceiver() {

    override fun onReceive(context: Context, intent: Intent?) {
        val action = intent?.action ?: return
        val shouldCheck = action == Intent.ACTION_BOOT_COMPLETED ||
            action == Intent.ACTION_MY_PACKAGE_REPLACED ||
            action == KeepAliveAutomationService.ACTION_RESTART_ALARM

        if (!shouldCheck) return
        val appCtx = context.applicationContext
        try {
            if (KeepAliveAutomationService.shouldKeepAlive(appCtx)) {
                KeepAliveAutomationService.sync(appCtx)
                ClickCertoDiagLog.logThrottled(
                    key = "boot_keep_alive",
                    tag = "SERVIÇO",
                    message = "Proteção em 2º plano restaurada ($action)",
                    minIntervalMs = 5_000L
                )
            }
        } catch (_: Throwable) {
        }
    }
}
