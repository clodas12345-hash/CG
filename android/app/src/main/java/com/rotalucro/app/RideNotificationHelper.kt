package com.rotalucro.app

import android.Manifest
import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.Color
import android.os.Build
import android.view.View
import android.widget.RemoteViews
import androidx.core.app.NotificationCompat
import androidx.core.app.NotificationManagerCompat
import androidx.core.content.ContextCompat

object RideNotificationHelper {

    private const val CHANNEL_ID_HEADS_UP = "rotalucro_ride_alerts_high"
    private const val CHANNEL_ID_SERVICE = "rotalucro_background_service"
    private const val BRAND_COLOR_BLUE = "#0284C7"
    private const val VERDICT_COLOR_GREEN = "#16A34A"
    private const val VERDICT_COLOR_YELLOW = "#D97706"
    private const val VERDICT_COLOR_RED = "#DC2626"
    const val KEEP_ALIVE_NOTIFICATION_ID = 9902
    const val OCR_CAPTURE_NOTIFICATION_ID = 9903

    @Volatile
    private var cachedLogoBitmap: Bitmap? = null

    private fun getLargeLogoBitmap(context: Context): Bitmap? {
        cachedLogoBitmap?.let { if (!it.isRecycled) return it }
        return try {
            val raw = BitmapFactory.decodeResource(context.resources, R.drawable.logo_push_colorido)
                ?: BitmapFactory.decodeResource(context.resources, R.drawable.logo_click_certo)
                ?: return null
            val targetSize = 192
            val scaled = Bitmap.createScaledBitmap(raw, targetSize, targetSize, true)
            if (scaled !== raw) raw.recycle()
            cachedLogoBitmap = scaled
            scaled
        } catch (_: Exception) {
            null
        }
    }

    private fun buildCollapsedRemoteViews(
        context: Context,
        title: String,
        body: String,
        largeLogo: Bitmap?
    ): RemoteViews {
        return RemoteViews(context.packageName, R.layout.notification_push_collapsed).apply {
            if (largeLogo != null) {
                setImageViewBitmap(R.id.notifLogo, largeLogo)
            } else {
                setImageViewResource(R.id.notifLogo, R.drawable.logo_push_colorido)
            }
            setTextViewText(R.id.notifTitle, title)
            setTextViewText(R.id.notifBody, body)
        }
    }

    private fun buildExpandedRemoteViews(
        context: Context,
        title: String,
        body: String,
        details: String?,
        largeLogo: Bitmap?
    ): RemoteViews {
        return RemoteViews(context.packageName, R.layout.notification_push_expanded).apply {
            if (largeLogo != null) {
                setImageViewBitmap(R.id.notifBigLogo, largeLogo)
            } else {
                setImageViewResource(R.id.notifBigLogo, R.drawable.logo_push_colorido)
            }
            setTextViewText(R.id.notifBigTitle, title)
            setTextViewText(R.id.notifBigBody, body)
            if (details.isNullOrBlank()) {
                setViewVisibility(R.id.notifBigDetails, View.GONE)
            } else {
                setViewVisibility(R.id.notifBigDetails, View.VISIBLE)
                setTextViewText(R.id.notifBigDetails, details)
            }
        }
    }

    private fun applyColorfulPushLogo(
        context: Context,
        builder: NotificationCompat.Builder,
        title: String,
        body: String,
        details: String?,
        accentColorHex: String
    ) {
        val largeLogo = getLargeLogoBitmap(context)
        builder
            .setSmallIcon(R.drawable.ic_notification_click_certo)
            .setColor(Color.parseColor(accentColorHex))
            .setContentTitle(title)
            .setContentText(body)
        if (largeLogo != null) {
            builder.setLargeIcon(largeLogo)
        }
        try {
            val collapsed = buildCollapsedRemoteViews(context, title, body, largeLogo)
            val expanded = buildExpandedRemoteViews(context, title, body, details, largeLogo)
            builder
                .setStyle(NotificationCompat.DecoratedCustomViewStyle())
                .setCustomContentView(collapsed)
                .setCustomBigContentView(expanded)
                .setCustomHeadsUpContentView(expanded)
        } catch (_: Exception) {
            if (!details.isNullOrBlank()) {
                builder.setStyle(NotificationCompat.BigTextStyle().bigText("$body\n$details"))
            }
        }
    }

    private fun createOpenAppPendingIntent(context: Context): PendingIntent {
        val openAppIntent = Intent(context, MainActivity::class.java).apply {
            flags = Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TOP
        }
        return PendingIntent.getActivity(
            context,
            0,
            openAppIntent,
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
        )
    }

    fun ensureChannels(context: Context) {
        val manager = context.getSystemService(Context.NOTIFICATION_SERVICE) as NotificationManager

        val rideChannel = NotificationChannel(
            CHANNEL_ID_HEADS_UP,
            "Alertas Flutuantes e Push de Corridas",
            NotificationManager.IMPORTANCE_HIGH
        ).apply {
            description = "Notificações flutuantes (heads-up) com R$/km, R$/hora e semáforo da corrida"
            enableVibration(true)
            enableLights(true)
            lightColor = Color.parseColor(BRAND_COLOR_BLUE)
            lockscreenVisibility = Notification.VISIBILITY_PUBLIC
        }

        val bgChannel = NotificationChannel(
            CHANNEL_ID_SERVICE,
            "Monitoramento em Segundo Plano",
            NotificationManager.IMPORTANCE_LOW
        ).apply {
            description = "Mantém o leitor multi-tela e o clicador ativos em segundo plano"
        }

        manager.createNotificationChannel(rideChannel)
        manager.createNotificationChannel(bgChannel)
    }

    fun buildKeepAliveNotification(
        context: Context,
        title: String,
        content: String
    ): Notification {
        ensureChannels(context)
        val pendingIntent = createOpenAppPendingIntent(context)
        val builder = NotificationCompat.Builder(context, CHANNEL_ID_SERVICE)
            .setOngoing(true)
            .setOnlyAlertOnce(true)
            .setSilent(true)
            .setPriority(NotificationCompat.PRIORITY_LOW)
            .setCategory(NotificationCompat.CATEGORY_SERVICE)
            .setVisibility(NotificationCompat.VISIBILITY_PUBLIC)
            .setForegroundServiceBehavior(NotificationCompat.FOREGROUND_SERVICE_IMMEDIATE)
            .setContentIntent(pendingIntent)
        applyColorfulPushLogo(
            context = context,
            builder = builder,
            title = title,
            body = content,
            details = null,
            accentColorHex = BRAND_COLOR_BLUE
        )
        return builder.build()
    }

    fun buildOcrCaptureNotification(
        context: Context,
        title: String,
        content: String
    ): Notification {
        return buildKeepAliveNotification(context, title, content)
    }

    fun showFloatingRideNotification(
        context: Context,
        offer: RideOffer,
        calc: RideCalculation
    ) {
        ensureChannels(context)

        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU &&
            ContextCompat.checkSelfPermission(context, Manifest.permission.POST_NOTIFICATIONS) !=
            PackageManager.PERMISSION_GRANTED
        ) {
            return
        }

        val pendingIntent = createOpenAppPendingIntent(context)
        val title = "${offer.appName}: ${calc.verdictLabel} (${RideCalculator.formatBRL(offer.fareBRL)})"
        val body = "${RideCalculator.formatBRL(calc.grossPerKm)}/km · ${RideCalculator.formatBRL(calc.grossPerHour)}/h · ${offer.originRegion}"
        val details = "De: ${offer.originAddress}\nPara: ${offer.destinationAddress}\nBusca: ${offer.pickupTimeMin}m · Viagem: ${offer.tripTimeMin}m"
        val accentHex = when (calc.verdict) {
            RideVerdict.GREEN -> VERDICT_COLOR_GREEN
            RideVerdict.YELLOW -> VERDICT_COLOR_YELLOW
            RideVerdict.RED -> VERDICT_COLOR_RED
        }

        val builder = NotificationCompat.Builder(context, CHANNEL_ID_HEADS_UP)
            .setPriority(NotificationCompat.PRIORITY_HIGH)
            .setCategory(NotificationCompat.CATEGORY_MESSAGE)
            .setDefaults(NotificationCompat.DEFAULT_ALL)
            .setVisibility(NotificationCompat.VISIBILITY_PUBLIC)
            .setAutoCancel(true)
            .setContentIntent(pendingIntent)

        applyColorfulPushLogo(
            context = context,
            builder = builder,
            title = title,
            body = body,
            details = details,
            accentColorHex = accentHex
        )

        NotificationManagerCompat.from(context)
            .notify((System.currentTimeMillis() % 10000).toInt(), builder.build())
    }

    fun showTestPushNotification(context: Context) {
        ensureChannels(context)
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU &&
            ContextCompat.checkSelfPermission(context, Manifest.permission.POST_NOTIFICATIONS) !=
            PackageManager.PERMISSION_GRANTED
        ) {
            return
        }

        val pendingIntent = createOpenAppPendingIntent(context)
        val title = "CLICK CERTO · Notificação Flutuante Ativa"
        val body = "Push e alertas flutuantes (heads-up) liberados para Uber, 99 e InDrive."

        val builder = NotificationCompat.Builder(context, CHANNEL_ID_HEADS_UP)
            .setPriority(NotificationCompat.PRIORITY_HIGH)
            .setDefaults(NotificationCompat.DEFAULT_ALL)
            .setVisibility(NotificationCompat.VISIBILITY_PUBLIC)
            .setAutoCancel(true)
            .setContentIntent(pendingIntent)

        applyColorfulPushLogo(
            context = context,
            builder = builder,
            title = title,
            body = body,
            details = null,
            accentColorHex = BRAND_COLOR_BLUE
        )

        NotificationManagerCompat.from(context).notify(9901, builder.build())
    }
}
