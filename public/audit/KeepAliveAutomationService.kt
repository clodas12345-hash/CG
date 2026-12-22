package com.rotalucro.app

import android.app.Notification
import android.app.Service
import android.content.Context
import android.content.Intent
import android.content.pm.ServiceInfo
import android.os.Build
import android.os.IBinder
import androidx.core.content.ContextCompat

/**
 * Serviço em primeiro plano (Foreground Service com stopWithTask="false") que mantém
 * o processo vivo quando o usuário fecha a tela principal do Click Certo dos Recentes,
 * exclusivamente enquanto o Clicador Automático ou o Aceite Automático estiverem ativos.
 */
class KeepAliveAutomationService : Service() {

    companion object {
        private const val ACTION_SYNC = "com.rotalucro.app.action.KEEP_ALIVE_SYNC"
        private const val ACTION_STOP = "com.rotalucro.app.action.KEEP_ALIVE_STOP"

        @Volatile
        var isForegroundRunning: Boolean = false
            private set

        fun shouldKeepAlive(context: Context): Boolean {
            val settings = RideStorage.loadSettings(context)
            return settings.hasAnyBackgroundAutomation() ||
                TabletSplitAccessibilityService.isFloatingBarVisible() ||
                TabletSplitAccessibilityService.isFloatingBarPlaying()
        }

        fun sync(context: Context) {
            val appCtx = context.applicationContext
            if (shouldKeepAlive(appCtx)) {
                try {
                    val intent = Intent(appCtx, KeepAliveAutomationService::class.java).apply {
                        action = ACTION_SYNC
                    }
                    ContextCompat.startForegroundService(appCtx, intent)
                } catch (t: Throwable) {
                    ClickCertoDiagLog.logThrottled(
                        key = "fgs_start_err",
                        tag = "SERVIÇO",
                        message = "Aviso ao manter 2º plano: ${t.javaClass.simpleName}",
                        minIntervalMs = 5000L
                    )
                }
            } else if (isForegroundRunning) {
                stop(appCtx)
            }
        }

        fun stop(context: Context) {
            val appCtx = context.applicationContext
            isForegroundRunning = false
            try {
                appCtx.stopService(Intent(appCtx, KeepAliveAutomationService::class.java))
            } catch (_: Throwable) {
            }
        }
    }

    override fun onBind(intent: Intent?): IBinder? = null

    override fun onCreate() {
        super.onCreate()
        promoteToForeground(buildNotificationFromCurrentState())
    }

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        val action = intent?.action
        val notif = buildNotificationFromCurrentState()
        // Android 8+ exige startForeground imediatamente após startForegroundService mesmo se for encerrar logo em seguida
        promoteToForeground(notif)

        if (action == ACTION_STOP || !shouldKeepAlive(applicationContext)) {
            stopForegroundAndSelf()
            return START_NOT_STICKY
        }

        return START_STICKY
    }

    override fun onTaskRemoved(rootIntent: Intent?) {
        super.onTaskRemoved(rootIntent)
        if (shouldKeepAlive(applicationContext)) {
            promoteToForeground(buildNotificationFromCurrentState())
            ClickCertoDiagLog.logThrottled(
                key = "fgs_task_removed",
                tag = "SERVIÇO",
                message = "Tela fechada dos recentes -> 2º plano mantido ativo (clicador/aceite)",
                minIntervalMs = 3000L
            )
        } else {
            stopForegroundAndSelf()
        }
    }

    override fun onDestroy() {
        isForegroundRunning = false
        super.onDestroy()
    }

    private fun promoteToForeground(notification: Notification) {
        try {
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.UPSIDE_DOWN_CAKE) {
                startForeground(
                    RideNotificationHelper.KEEP_ALIVE_NOTIFICATION_ID,
                    notification,
                    ServiceInfo.FOREGROUND_SERVICE_TYPE_SPECIAL_USE
                )
            } else {
                startForeground(RideNotificationHelper.KEEP_ALIVE_NOTIFICATION_ID, notification)
            }
            isForegroundRunning = true
        } catch (t: Throwable) {
            isForegroundRunning = false
            ClickCertoDiagLog.logThrottled(
                key = "fgs_promote_err",
                tag = "SERVIÇO",
                message = "Falha startForeground: ${t.javaClass.simpleName}",
                minIntervalMs = 5000L
            )
        }
    }

    private fun stopForegroundAndSelf() {
        isForegroundRunning = false
        try {
            stopForeground(STOP_FOREGROUND_REMOVE)
        } catch (_: Throwable) {
        }
        try {
            stopSelf()
        } catch (_: Throwable) {
        }
    }

    private fun buildNotificationFromCurrentState(): Notification {
        val settings = RideStorage.loadSettings(applicationContext)
        val clickerActive = settings.clickerEnabled ||
            settings.floatingBarKeepOpen ||
            settings.floatingBarKeepPlaying ||
            TabletSplitAccessibilityService.isFloatingBarVisible() ||
            TabletSplitAccessibilityService.isFloatingBarPlaying()
        val autoAcceptActive = settings.autoAcceptEnabled || settings.autoAcceptScheduleEnabled

        val activeFeatures = buildList {
            if (clickerActive) add("Clicador")
            if (autoAcceptActive) {
                add(if (settings.autoAcceptScheduleEnabled) "Aceite por horário" else "Aceite auto")
            }
        }
        val title = if (activeFeatures.isEmpty()) {
            "CLICK CERTO · Segundo plano"
        } else {
            "CLICK CERTO · ${activeFeatures.joinToString(" + ")} ativo"
        }
        val targetApp = DriverSettings.appNameFromPackage(settings.clickerTargetPackage)
        val body = when {
            clickerActive && autoAcceptActive ->
                "Ativo em 2º plano (alvo: $targetApp). Abra Uber, 99 ou InDrive normalmente."
            clickerActive ->
                "Clicador ativo em 2º plano ($targetApp). Não fecha ao sair do app."
            autoAcceptActive ->
                "Aceite automático ativo em 2º plano. Não fecha ao sair do app."
            else ->
                "Aguardando automação."
        }
        return RideNotificationHelper.buildKeepAliveNotification(applicationContext, title, body)
    }
}
