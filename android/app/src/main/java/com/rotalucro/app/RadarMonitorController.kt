package com.rotalucro.app

import android.Manifest
import android.annotation.SuppressLint
import android.content.Context
import android.content.pm.PackageManager
import android.location.Location
import android.location.LocationListener
import android.location.LocationManager
import android.media.AudioAttributes
import android.media.AudioFormat
import android.media.AudioTrack
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.os.SystemClock
import androidx.core.content.ContextCompat
import java.util.concurrent.Executors
import java.util.concurrent.atomic.AtomicBoolean
import kotlin.math.PI
import kotlin.math.roundToInt
import kotlin.math.sin

object RadarMonitorController {

    private const val OVER_LIMIT_BEEP_INTERVAL_MS = 1_600L

    private val mainHandler = Handler(Looper.getMainLooper())

    @Volatile
    private var isMonitoring: Boolean = false

    @Volatile
    private var sensitivePaused: Boolean = false

    @Volatile
    private var lastFixLocation: Location? = null

    @Volatile
    private var lastGpsFixMonoMs: Long = 0L

    @Volatile
    private var activeRadarId: String? = null

    @Volatile
    private var lastOverLimitBeepMonoMs: Long = 0L

    private var appContext: Context? = null
    private var overlay: FloatingRadarOverlay? = null
    private var voiceSpeakerRef: RideVoiceSpeaker? = null
    private var locationManager: LocationManager? = null

    private val locationListener = object : LocationListener {
        override fun onLocationChanged(location: Location) {
            handleLocationUpdate(location)
        }

        @Deprecated("Deprecated in Android API 29")
        override fun onStatusChanged(provider: String?, status: Int, extras: Bundle?) = Unit
        override fun onProviderEnabled(provider: String) = Unit
        override fun onProviderDisabled(provider: String) = Unit
    }

    fun getLastKnownLocation(context: Context): Location? {
        lastFixLocation?.let { return it }
        if (!hasLocationPermission(context)) return null
        return try {
            val lm = context.applicationContext.getSystemService(Context.LOCATION_SERVICE) as? LocationManager
                ?: return null
            @SuppressLint("MissingPermission")
            val gps = try { lm.getLastKnownLocation(LocationManager.GPS_PROVIDER) } catch (_: Throwable) { null }
            @SuppressLint("MissingPermission")
            val net = try { lm.getLastKnownLocation(LocationManager.NETWORK_PROVIDER) } catch (_: Throwable) { null }
            when {
                gps != null && net != null -> if (gps.time >= net.time) gps else net
                gps != null -> gps
                else -> net
            }
        } catch (_: Throwable) {
            null
        }
    }

    fun hasLocationPermission(context: Context): Boolean {
        val fine = ContextCompat.checkSelfPermission(context, Manifest.permission.ACCESS_FINE_LOCATION) ==
            PackageManager.PERMISSION_GRANTED
        val coarse = ContextCompat.checkSelfPermission(context, Manifest.permission.ACCESS_COARSE_LOCATION) ==
            PackageManager.PERMISSION_GRANTED
        return fine || coarse
    }

    fun syncState(
        context: Context,
        overlayContext: Context? = null,
        voiceSpeaker: RideVoiceSpeaker? = null
    ) {
        val task = Runnable {
            val ctx = context.applicationContext
            appContext = ctx
            if (voiceSpeaker != null) {
                voiceSpeakerRef = voiceSpeaker
            }
            if (overlayContext != null || overlay == null) {
                val targetUiCtx = overlayContext ?: ctx
                if (overlay != null && overlayContext != null) {
                    overlay?.hide()
                    overlay = FloatingRadarOverlay(targetUiCtx)
                } else if (overlay == null) {
                    overlay = FloatingRadarOverlay(targetUiCtx)
                }
            }
            val settings = RideStorage.loadSettings(ctx)
            val shouldRun = settings.radarAlertEnabled &&
                !sensitivePaused &&
                !KeepAliveAutomationService.isPausedByBankMode(ctx) &&
                hasLocationPermission(ctx)

            if (!shouldRun) {
                stopInternal(keepVoice = true)
                return@Runnable
            }
            FixedRadarManager.ensureLoaded(ctx)
            startLocationUpdates(ctx)
        }
        if (Looper.myLooper() == Looper.getMainLooper()) {
            task.run()
        } else {
            mainHandler.post(task)
        }
    }

    fun setSensitivePaused(paused: Boolean) {
        if (sensitivePaused == paused) return
        sensitivePaused = paused
        val ctx = appContext ?: return
        if (paused) {
            mainHandler.post { stopInternal(keepVoice = true) }
        } else {
            syncState(ctx)
        }
    }

    fun stop() {
        mainHandler.post { stopInternal(keepVoice = false) }
    }

    fun triggerSampleAlert(context: Context, voiceSpeaker: RideVoiceSpeaker?) {
        val appCtx = context.applicationContext
        val targetOverlay = overlay ?: FloatingRadarOverlay(appCtx)
        overlay = targetOverlay
        val settings = RideStorage.loadSettings(appCtx)
        targetOverlay.showOrUpdate(
            radarId = "sample",
            distanceMeters = settings.radarAlertDistanceMeters,
            maxSpeedKmh = 60,
            currentSpeedKmh = 72
        )
        if (settings.radarVoiceEnabled) {
            (voiceSpeaker ?: voiceSpeakerRef)?.speakRadarAlert(
                distanceMeters = settings.radarAlertDistanceMeters,
                maxSpeedKmh = 60,
                radarId = "sample",
                bypassCooldown = true
            )
        }
        if (settings.radarOverLimitBeepEnabled) {
            OverLimitBeepPlayer.playDoublePip()
        }
    }

    @SuppressLint("MissingPermission")
    private fun startLocationUpdates(ctx: Context) {
        if (isMonitoring) return
        val lm = (ctx.getSystemService(Context.LOCATION_SERVICE) as? LocationManager) ?: return
        locationManager = lm
        var registered = false
        try {
            if (lm.isProviderEnabled(LocationManager.GPS_PROVIDER)) {
                lm.requestLocationUpdates(LocationManager.GPS_PROVIDER, 1_200L, 0f, locationListener, Looper.getMainLooper())
                registered = true
            }
        } catch (_: Throwable) {
        }
        try {
            if (lm.isProviderEnabled(LocationManager.NETWORK_PROVIDER)) {
                lm.requestLocationUpdates(LocationManager.NETWORK_PROVIDER, 4_000L, 25f, locationListener, Looper.getMainLooper())
                registered = true
            }
        } catch (_: Throwable) {
        }
        if (registered) {
            isMonitoring = true
            getLastKnownLocation(ctx)?.let { lastKnown ->
                lastFixLocation = lastKnown
                FixedRadarManager.syncFromOsmIfNeeded(ctx, lastKnown.latitude, lastKnown.longitude, force = false)
            }
            ClickCertoDiagLog.logThrottled("radar_start", "RADAR", "Monitor de radares fixos ativo via GPS", 10_000L)
        }
    }

    private fun stopInternal(keepVoice: Boolean) {
        if (isMonitoring) {
            try {
                locationManager?.removeUpdates(locationListener)
            } catch (_: Throwable) {
            }
            isMonitoring = false
        }
        activeRadarId = null
        overlay?.hide()
        if (!keepVoice) {
            voiceSpeakerRef = null
            overlay = null
        }
    }

    private fun handleLocationUpdate(location: Location) {
        val ctx = appContext ?: return
        if (sensitivePaused || KeepAliveAutomationService.isPausedByBankMode(ctx)) {
            activeRadarId = null
            overlay?.hide()
            return
        }
        val settings = RideStorage.loadSettings(ctx)
        if (!settings.radarAlertEnabled) {
            stopInternal(keepVoice = true)
            return
        }
        val nowMono = SystemClock.elapsedRealtime()
        if (location.provider == LocationManager.GPS_PROVIDER) {
            lastGpsFixMonoMs = nowMono
        } else if (lastGpsFixMonoMs > 0L && (nowMono - lastGpsFixMonoMs) < 10_000L) {
            // Ignora saltos imprecisos de rede/Wi-Fi enquanto o GPS estiver ativo
            return
        }
        lastFixLocation = location
        FixedRadarManager.syncFromOsmIfNeeded(ctx, location.latitude, location.longitude, force = false)

        val currentActive = activeRadarId
        val match = FixedRadarManager.findNearestApproachingRadar(
            context = ctx,
            location = location,
            alertDistanceMeters = settings.radarAlertDistanceMeters,
            activeRadarId = currentActive
        )
        if (match == null) {
            activeRadarId = null
            overlay?.hideRadarAlertOnly()
            maybeShowFloatingUpdateReminder(ctx, settings, location)
            return
        }

        val limit = match.radar.maxSpeedKmh
        val alreadyShowingThisRadar = (currentActive == match.radar.id)
        val shouldSuppressForLowSpeed = !alreadyShowingThisRadar &&
            settings.radarOnlyAboveLimit &&
            limit > 0 &&
            match.currentSpeedKmh < (limit - 5)

        if (shouldSuppressForLowSpeed) {
            activeRadarId = null
            overlay?.hideRadarAlertOnly()
            return
        }

        activeRadarId = match.radar.id
        if (settings.radarPopupEnabled) {
            overlay?.showOrUpdate(
                radarId = match.radar.id,
                distanceMeters = match.distanceMeters,
                maxSpeedKmh = limit,
                currentSpeedKmh = match.currentSpeedKmh,
                isConfirmed = FixedRadarManager.isRadarConfirmed(match.radar.id),
                showVoteButtons = !FixedRadarManager.isRadarFullyConfirmed(match.radar.id),
                onConfirmRadar = { confirmedId ->
                    FixedRadarManager.confirmRadar(ctx, confirmedId)
                },
                onIgnoreRadar = { ignoredId ->
                    if (activeRadarId == ignoredId) activeRadarId = null
                    FixedRadarManager.ignoreRadar(ctx, ignoredId)
                },
                onSetRadarSpeed = { radarId, speedKmh ->
                    FixedRadarManager.updateRadarSpeedLimit(ctx, radarId, speedKmh)
                }
            )
        }
        if (settings.radarVoiceEnabled) {
            voiceSpeakerRef?.speakRadarAlert(
                distanceMeters = match.distanceMeters,
                maxSpeedKmh = limit,
                radarId = match.radar.id
            )
        }
        if (settings.radarOverLimitBeepEnabled && limit > 0 && match.currentSpeedKmh > limit) {
            if ((nowMono - lastOverLimitBeepMonoMs) >= OVER_LIMIT_BEEP_INTERVAL_MS) {
                lastOverLimitBeepMonoMs = nowMono
                OverLimitBeepPlayer.playDoublePip()
            }
        }
    }

    private fun maybeShowFloatingUpdateReminder(
        ctx: Context,
        settings: DriverSettings,
        location: Location
    ) {
        if (!settings.radarUpdateReminderEnabled || FixedRadarManager.isSyncing()) {
            return
        }
        val reminderMsg = FixedRadarManager.getUpdateReminderMessage(ctx) ?: return
        FixedRadarManager.markReminderShown(ctx)
        val shortSubtitle = if (reminderMsg.contains("vazia", ignoreCase = true)) {
            "Base vazia. Toque para baixar radares da região."
        } else {
            "Base antiga. Toque para atualizar os radares."
        }
        overlay?.showUpdateReminder(
            subtitle = shortSubtitle,
            onUpdateNow = {
                FixedRadarManager.syncFromOsmIfNeeded(
                    context = ctx,
                    lat = location.latitude,
                    lon = location.longitude,
                    force = true
                )
            },
            onDismiss = {
                FixedRadarManager.snoozeReminder(ctx, hours = 24)
            }
        )
    }

    private object OverLimitBeepPlayer {
        private const val SAMPLE_RATE = 22_050
        private val executor = Executors.newSingleThreadExecutor()
        private val isPlaying = AtomicBoolean(false)

        private val doublePipPcm: ShortArray by lazy {
            val pip1Count = (SAMPLE_RATE * 0.075).roundToInt()
            val gapCount = (SAMPLE_RATE * 0.045).roundToInt()
            val pip2Count = (SAMPLE_RATE * 0.100).roundToInt()
            val fadeCount = (SAMPLE_RATE * 0.006).roundToInt().coerceAtLeast(1)
            val total = pip1Count + gapCount + pip2Count
            val out = ShortArray(total)
            val amp = Short.MAX_VALUE * 0.42

            fun fillTone(offset: Int, count: Int, freqHz: Double) {
                for (i in 0 until count) {
                    val env = when {
                        i < fadeCount -> i.toDouble() / fadeCount
                        i >= count - fadeCount -> (count - 1 - i).toDouble() / fadeCount
                        else -> 1.0
                    }.coerceIn(0.0, 1.0)
                    val s = sin(2.0 * PI * freqHz * i / SAMPLE_RATE) * amp * env
                    out[offset + i] = s.roundToInt().coerceIn(Short.MIN_VALUE.toInt(), Short.MAX_VALUE.toInt()).toShort()
                }
            }

            fillTone(0, pip1Count, 980.0)
            fillTone(pip1Count + gapCount, pip2Count, 1320.0)
            out
        }

        fun playDoublePip() {
            if (!isPlaying.compareAndSet(false, true)) return
            executor.execute {
                var track: AudioTrack? = null
                try {
                    val pcm = doublePipPcm
                    val attrs = AudioAttributes.Builder()
                        .setUsage(AudioAttributes.USAGE_ASSISTANCE_NAVIGATION_GUIDANCE)
                        .setContentType(AudioAttributes.CONTENT_TYPE_SONIFICATION)
                        .build()
                    val format = AudioFormat.Builder()
                        .setSampleRate(SAMPLE_RATE)
                        .setEncoding(AudioFormat.ENCODING_PCM_16BIT)
                        .setChannelMask(AudioFormat.CHANNEL_OUT_MONO)
                        .build()
                    track = AudioTrack.Builder()
                        .setAudioAttributes(attrs)
                        .setAudioFormat(format)
                        .setTransferMode(AudioTrack.MODE_STATIC)
                        .setBufferSizeInBytes(pcm.size * 2)
                        .build()
                    val written = track.write(pcm, 0, pcm.size)
                    if (written > 0) {
                        track.play()
                        Thread.sleep(260L)
                        try {
                            track.stop()
                        } catch (_: Throwable) {
                        }
                    }
                } catch (_: Throwable) {
                } finally {
                    try {
                        track?.release()
                    } catch (_: Throwable) {
                    }
                    isPlaying.set(false)
                }
            }
        }
    }
}
