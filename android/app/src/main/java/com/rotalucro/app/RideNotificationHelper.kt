package com.rotalucro.app

import android.Manifest
import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.os.Build
import androidx.core.app.NotificationCompat
import androidx.core.app.NotificationManagerCompat
import androidx.core.content.ContextCompat

object RideNotificationHelper {

    private const val CHANNEL_ID_HEADS_UP = "rotalucro_ride_alerts_high"
    private const val CHANNEL_ID_SERVICE = "rotalucro_background_service"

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

        val openAppIntent = Intent(context, MainActivity::class.java).apply {
            flags = Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TOP
        }
        val pendingIntent = PendingIntent.getActivity(
            context,
            0,
            openAppIntent,
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
        )

        val title = "${offer.appName}: ${calc.verdictLabel} (${RideCalculator.formatBRL(offer.fareBRL)})"
        val body = "${RideCalculator.formatBRL(calc.grossPerKm)}/km · ${RideCalculator.formatBRL(calc.grossPerHour)}/h · ${offer.originRegion}"

        val notification = NotificationCompat.Builder(context, CHANNEL_ID_HEADS_UP)
            .setSmallIcon(android.R.drawable.ic_dialog_info)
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
            .build()

        NotificationManagerCompat.from(context)
            .notify((System.currentTimeMillis() % 10000).toInt(), notification)
    }

    fun showTestPushNotification(context: Context) {
        ensureChannels(context)
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU &&
            ContextCompat.checkSelfPermission(context, Manifest.permission.POST_NOTIFICATIONS) !=
            PackageManager.PERMISSION_GRANTED
        ) {
            return
        }

        val notification = NotificationCompat.Builder(context, CHANNEL_ID_HEADS_UP)
            .setSmallIcon(android.R.drawable.ic_dialog_info)
            .setContentTitle("Giro Certo · Notificação Flutuante Ativa")
            .setContentText("Push e alertas flutuantes (heads-up) liberados para Uber, 99 e InDrive.")
            .setPriority(NotificationCompat.PRIORITY_HIGH)
            .setDefaults(NotificationCompat.DEFAULT_ALL)
            .setAutoCancel(true)
            .build()

        NotificationManagerCompat.from(context).notify(9901, notification)
    }
}
