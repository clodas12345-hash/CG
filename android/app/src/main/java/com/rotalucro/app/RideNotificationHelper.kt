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
import androidx.core.app.NotificationCompat
import androidx.core.app.NotificationManagerCompat
import androidx.core.content.ContextCompat

object RideNotificationHelper {

    private const val CHANNEL_ID_HEADS_UP = "rotalucro_ride_alerts_high"
    private const val CHANNEL_ID_SERVICE = "rotalucro_background_service"
    private const val BRAND_COLOR_BLUE = "#0284C7"
    const val KEEP_ALIVE_NOTIFICATION_ID = 9902
    const val OCR_CAPTURE_NOTIFICATION_ID = 9903

    @Volatile
    private var cachedLogoBitmap: Bitmap? = null

    private fun getLargeLogoBitmap(context: Context): Bitmap? {
        cachedLogoBitmap?.let { if (!it.isRecycled) return it }
        return try {
            val raw = BitmapFactory.decodeResource(context.resources, R.drawable.logo_click_certo)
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
        val largeLogo = getLargeLogoBitmap(context)
        val builder = NotificationCompat.Builder(context, CHANNEL_ID_SERVICE)
            .setSmallIcon(R.drawable.ic_notification_click_certo)
            .setColor(Color.parseColor(BRAND_COLOR_BLUE))
            .setContentTitle(title)
            .setContentText(content)
            .setOngoing(true)
            .setOnlyAlertOnce(true)
            .setSilent(true)
            .setPriority(NotificationCompat.PRIORITY_LOW)
            .setCategory(NotificationCompat.CATEGORY_SERVICE)
            .setVisibility(NotificationCompat.VISIBILITY_PUBLIC)
            .setContentIntent(pendingIntent)
        if (largeLogo != null) {
            builder.setLargeIcon(largeLogo)
        }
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
        val largeLogo = getLargeLogoBitmap(context)

        val title = "${offer.appName}: ${calc.verdictLabel} (${RideCalculator.formatBRL(offer.fareBRL)})"
        val body = "${RideCalculator.formatBRL(calc.grossPerKm)}/km · ${RideCalculator.formatBRL(calc.grossPerHour)}/h · ${offer.originRegion}"

        val builder = NotificationCompat.Builder(context, CHANNEL_ID_HEADS_UP)
            .setSmallIcon(R.drawable.ic_notification_click_certo)
            .setColor(Color.parseColor(BRAND_COLOR_BLUE))
            .setContentTitle(title)
            .setContentText(body)
            .setStyle(
                NotificationCompat.BigTextStyle().bigText(
                    "$body\nDe: ${offer.originAddress}\nPara: ${offer.destinationAddress}\nBusca: ${offer.pickupTimeMin}m · Viagem: ${offer.tripTimeMin}m"
                )
            )
            .setPriority(NotificationCompat.PRIORITY_HIGH)
            .setCategory(NotificationCompat.CATEGORY_MESSAGE)
            .setDefaults(NotificationCompat.DEFAULT_ALL)
            .setVisibility(NotificationCompat.VISIBILITY_PUBLIC)
            .setAutoCancel(true)
            .setContentIntent(pendingIntent)

        if (largeLogo != null) {
            builder.setLargeIcon(largeLogo)
        }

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
        val largeLogo = getLargeLogoBitmap(context)

        val builder = NotificationCompat.Builder(context, CHANNEL_ID_HEADS_UP)
            .setSmallIcon(R.drawable.ic_notification_click_certo)
            .setColor(Color.parseColor(BRAND_COLOR_BLUE))
            .setContentTitle("CLICK CERTO · Notificação Flutuante Ativa")
            .setContentText("Push e alertas flutuantes (heads-up) liberados para Uber, 99 e InDrive.")
            .setPriority(NotificationCompat.PRIORITY_HIGH)
            .setDefaults(NotificationCompat.DEFAULT_ALL)
            .setAutoCancel(true)
            .setContentIntent(pendingIntent)

        if (largeLogo != null) {
            builder.setLargeIcon(largeLogo)
        }

        NotificationManagerCompat.from(context).notify(9901, builder.build())
    }
}
