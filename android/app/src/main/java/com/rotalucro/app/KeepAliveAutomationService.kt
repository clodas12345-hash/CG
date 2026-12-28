package com.rotalucro.app

import android.app.AlarmManager
import android.app.Notification
import android.app.PendingIntent
import android.app.Service
import android.content.Context
import android.content.Intent
import android.content.pm.ServiceInfo
import android.os.Build
import android.os.IBinder
import android.os.SystemClock
import android.provider.Settings
import androidx.core.content.ContextCompat

/**
 * Serviço em primeiro plano (Foreground Service com stopWithTask="false") que mantém
 * o processo e a Acessibilidade do Click Certo ativos 100% do tempo em segundo plano
 * (inclusive ao fechar o app dos Recentes), respeitando apenas a pausa manual do Modo Banco.
 */
class KeepAliveAutomationService : Service() {

    @Volatile
    private var explicitStop: Boolean = false

    companion object {
        private const val ACTION_SYNC = "com.rotalucro.app.action.KEEP_ALIVE_SYNC"
        private const val ACTION_STOP = "com.rotalucro.app.action.KEEP_ALIVE_STOP"
        const val ACTION_RESTART_ALARM = "com.rotalucro.app.action.KEEP_ALIVE_RESTART"
        private const val PREFS_NAME = "click_certo_keep_alive"
        private const val KEY_PAUSED_BY_BANK_MODE = "paused_by_bank_mode"
        private const val RESTART_ALARM_REQ_CODE = 9944

        @Volatile
        var isForegroundRunning: Boolean = false
            private set

        fun isAccessibilityEnabledInSettings(context: Context): Boolean {
            return try {
                val enabled = Settings.Secure.getString(
                    context.contentResolver,
                    Settings.Secure.ENABLED_ACCESSIBILITY_SERVICES
                ) ?: return false
                enabled.contains(context.packageName, ignoreCase = true)
            } catch (_: Throwable) {
                false
            }
        }

        fun setPausedByBankMode(context: Context, paused: Boolean) {
            try {
                context.applicationContext
                    .getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
                    .edit()
                    .putBoolean(KEY_PAUSED_BY_BANK_MODE, paused)
                    .apply()
            } catch (_: Throwable) {
            }
        }

        fun isPausedByBankMode(context: Context): Boolean {
            return try {
                context.applicationContext
                    .getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
                    .getBoolean(KEY_PAUSED_BY_BANK_MODE, false)
            } catch (_: Throwable) {
                false
            }
        }

        fun shouldKeepAlive(context: Context): Boolean {
            val appCtx = context.applicationContext
            if (isPausedByBankMode(appCtx)) return false
            val settings = RideStorage.loadSettings(appCtx)
            return isAccessibilityEnabledInSettings(appCtx) ||
                settings.hasAnyBackgroundAutomation() ||
                TabletSplitAccessibilityService.isServiceRunning ||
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
            cancelRestartAlarm(appCtx)
            try {
                val intent = Intent(appCtx, KeepAliveAutomationService::class.java).apply {
                    action = ACTION_STOP
                }
                appCtx.stopService(intent)
            } catch (_: Throwable) {
            }
        }

        fun scheduleRestartIfNeeded(context: Context, delayMs: Long = 2_000L) {
            val appCtx = context.applicationContext
            if (!shouldKeepAlive(appCtx)) return
            try {
                val am = appCtx.getSystemService(Context.ALARM_SERVICE) as? AlarmManager ?: return
                val intent = Intent(appCtx, BootKeepAliveReceiver::class.java).apply {
                    action = ACTION_RESTART_ALARM
                }
                val pi = PendingIntent.getBroadcast(
                    appCtx,
                    RESTART_ALARM_REQ_CODE,
                    intent,
                    PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
                )
                val triggerAt = SystemClock.elapsedRealtime() + delayMs
                if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.M) {
                    am.setAndAllowWhileIdle(AlarmManager.ELAPSED_REALTIME_WAKEUP, triggerAt, pi)
                } else {
                    am.set(AlarmManager.ELAPSED_REALTIME_WAKEUP, triggerAt, pi)
                }
            } catch (_: Throwable) {
            }
        }

        fun cancelRestartAlarm(context: Context) {
            val appCtx = context.applicationContext
            try {
                val am = appCtx.getSystemService(Context.ALARM_SERVICE) as? AlarmManager ?: return
                val intent = Intent(appCtx, BootKeepAliveReceiver::class.java).apply {
                    action = ACTION_RESTART_ALARM
                }
                val pi = PendingIntent.getBroadcast(
                    appCtx,
                    RESTART_ALARM_REQ_CODE,
                    intent,
                    PendingIntent.FLAG_NO_CREATE or PendingIntent.FLAG_IMMUTABLE
                ) ?: return
                am.cancel(pi)
                pi.cancel()
            } catch (_: Throwable) {
            }
        }
    }

    override fun onBind(intent: Intent?): IBinder? = null

    override fun onCreate() {
        super.onCreate()
        explicitStop = false
        promoteToForeground(buildNotificationFromCurrentState())
    }

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        val action = intent?.action
        val notif = buildNotificationFromCurrentState()
        // Android 8+ exige startForeground imediatamente após startForegroundService mesmo se for encerrar logo em seguida
        promoteToForeground(notif)

        if (action == ACTION_STOP || !shouldKeepAlive(applicationContext)) {
            explicitStop = true
            cancelRestartAlarm(applicationContext)
            stopForegroundAndSelf()
            return START_NOT_STICKY
        }

        explicitStop = false
        RadarMonitorController.syncState(applicationContext)
        return START_STICKY
    }

    override fun onTaskRemoved(rootIntent: Intent?) {
        super.onTaskRemoved(rootIntent)
        if (!explicitStop && shouldKeepAlive(applicationContext)) {
            promoteToForeground(buildNotificationFromCurrentState())
            scheduleRestartIfNeeded(applicationContext, delayMs = 1_500L)
            ClickCertoDiagLog.logThrottled(
                key = "fgs_task_removed",
                tag = "SERVIÇO",
                message = "Tela fechada dos recentes -> Acessibilidade e 2º plano mantidos ativos",
                minIntervalMs = 3000L
            )
        } else {
            stopForegroundAndSelf()
        }
    }

    override fun onDestroy() {
        isForegroundRunning = false
        if (!explicitStop && shouldKeepAlive(applicationContext)) {
            scheduleRestartIfNeeded(applicationContext, delayMs = 2_000L)
        }
        super.onDestroy()
    }

    private fun promoteToForeground(notification: Notification) {
        try {
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.UPSIDE_DOWN_CAKE) {
                val settings = RideStorage.loadSettings(applicationContext)
                val useLocationFgs = settings.radarAlertEnabled &&
                    RadarMonitorController.hasLocationPermission(applicationContext)
                val fgsTypes = if (useLocationFgs) {
                    ServiceInfo.FOREGROUND_SERVICE_TYPE_SPECIAL_USE or ServiceInfo.FOREGROUND_SERVICE_TYPE_LOCATION
                } else {
                    ServiceInfo.FOREGROUND_SERVICE_TYPE_SPECIAL_USE
                }
                try {
                    startForeground(
                        RideNotificationHelper.KEEP_ALIVE_NOTIFICATION_ID,
                        notification,
                        fgsTypes
                    )
                } catch (_: SecurityException) {
                    startForeground(
                        RideNotificationHelper.KEEP_ALIVE_NOTIFICATION_ID,
                        notification,
                        ServiceInfo.FOREGROUND_SERVICE_TYPE_SPECIAL_USE
                    )
                }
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
        if (!TabletSplitAccessibilityService.isServiceRunning) {
            RadarMonitorController.stop()
        }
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
        val accessActive = isAccessibilityEnabledInSettings(applicationContext) ||
            TabletSplitAccessibilityService.isServiceRunning

        val activeFeatures = buildList {
            if (accessActive) add("Acessibilidade")
            if (clickerActive) add("Clicador")
            if (autoAcceptActive) {
                add(if (settings.autoAcceptScheduleEnabled) "Aceite por horário" else "Aceite auto")
            }
            if (settings.radarAlertEnabled) add("Radares")
        }
        val title = if (activeFeatures.isEmpty()) {
            "CLICK CERTO · Segundo plano"
        } else {
            "CLICK CERTO · ${activeFeatures.joinToString(" + ")} ativa"
        }
        val targetApp = DriverSettings.appNameFromPackage(settings.clickerTargetPackage)
        val body = when {
            clickerActive && autoAcceptActive ->
                "Ativo 100% em 2º plano (alvo: $targetApp). Abra Uber, 99 ou InDrive normalmente."
            clickerActive ->
                "Acessibilidade e clicador ativos em 2º plano ($targetApp)."
            autoAcceptActive ->
                "Acessibilidade e aceite automático ativos em 2º plano."
            accessActive ->
                "Leitor protegido em 2º plano (Uber, 99 e InDrive). Não fecha ao sair do app."
            settings.radarAlertEnabled ->
                "Monitoramento de radares fixos ativo em 2º plano via GPS."
            else ->
                "Aguardando monitoramento."
        }
        return RideNotificationHelper.buildKeepAliveNotification(applicationContext, title, body)
    }
}
