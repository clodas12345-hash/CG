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
import kotlin.math.atan2
import kotlin.math.cos
import kotlin.math.roundToInt
import kotlin.math.sin

object RadarMonitorController {

    private const val OVER_LIMIT_BEEP_INTERVAL_MS = 1_600L
    private const val MAX_FIX_AGE_NANOS = 8_000_000_000L
    private const val STATIONARY_CLEAR_MS = 12_000L
    private const val STALE_ALERT_WATCHDOG_MS = 14_000L
    private const val MOVING_SPEED_KMH = 10
    private const val STOPPED_SPEED_KMH = 6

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
    private var lastMovingMonoMs: Long = 0L

    @Volatile
    private var activeRadarId: String? = null

    @Volatile
    private var pendingRadarId: String? = null

    @Volatile
    private var missedActiveRadarFixes: Int = 0

    @Volatile
    private var lastOverLimitBeepMonoMs: Long = 0L

    @Volatile
    private var hasSmoothedFix: Boolean = false
    private var smoothedLat: Double = 0.0
    private var smoothedLon: Double = 0.0
    private var smoothedBearingDeg: Float = 0f
    private var hasSmoothedBearing: Boolean = false
    private var smoothedFixMonoMs: Long = 0L

    private var appContext: Context? = null
    private var overlay: FloatingRadarOverlay? = null
    private var speedometerOverlay: FloatingSpeedometerOverlay? = null
    private var voiceSpeakerRef: RideVoiceSpeaker? = null
    private var locationManager: LocationManager? = null

    private val staleAlertWatchdog = Runnable {
        activeRadarId = null
        pendingRadarId = null
        missedActiveRadarFixes = 0
        FixedRadarManager.clearApproachTracking()
        overlay?.hideRadarAlertOnly()
    }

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
            if (overlayContext != null || speedometerOverlay == null) {
                val targetUiCtx = overlayContext ?: ctx
                if (speedometerOverlay != null && overlayContext != null) {
                    speedometerOverlay?.hide()
                    speedometerOverlay = FloatingSpeedometerOverlay(targetUiCtx)
                } else if (speedometerOverlay == null) {
                    speedometerOverlay = FloatingSpeedometerOverlay(targetUiCtx)
                }
            }
            val settings = RideStorage.loadSettings(ctx)
            val shouldRun = (settings.radarAlertEnabled || settings.speedometerEnabled) &&
                !sensitivePaused &&
                !KeepAliveAutomationService.isPausedByBankMode(ctx) &&
                hasLocationPermission(ctx)

            if (!shouldRun) {
                stopInternal(keepVoice = true)
                return@Runnable
            }
            if (settings.speedometerEnabled) {
                speedometerOverlay?.show()
            } else {
                speedometerOverlay?.hide()
            }
            if (settings.radarAlertEnabled) {
                FixedRadarManager.ensureLoaded(ctx)
            } else {
                clearActiveRadarAlert(clearTracking = true)
            }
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
                lm.requestLocationUpdates(LocationManager.GPS_PROVIDER, 1_000L, 0f, locationListener, Looper.getMainLooper())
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

    private fun clearActiveRadarAlert(clearTracking: Boolean = false) {
        mainHandler.removeCallbacks(staleAlertWatchdog)
        activeRadarId = null
        pendingRadarId = null
        missedActiveRadarFixes = 0
        if (clearTracking) {
            hasSmoothedFix = false
            hasSmoothedBearing = false
            FixedRadarManager.clearApproachTracking()
        }
        overlay?.hideRadarAlertOnly()
    }

    private fun stopInternal(keepVoice: Boolean) {
        mainHandler.removeCallbacks(staleAlertWatchdog)
        if (isMonitoring) {
            try {
                locationManager?.removeUpdates(locationListener)
            } catch (_: Throwable) {
            }
            isMonitoring = false
        }
        activeRadarId = null
        pendingRadarId = null
        missedActiveRadarFixes = 0
        lastMovingMonoMs = 0L
        hasSmoothedFix = false
        hasSmoothedBearing = false
        FixedRadarManager.clearApproachTracking()
        overlay?.hide()
        speedometerOverlay?.hide()
        if (!keepVoice) {
            voiceSpeakerRef = null
            overlay = null
            speedometerOverlay = null
        }
    }

    private fun handleLocationUpdate(location: Location) {
        val ctx = appContext ?: return
        if (sensitivePaused || KeepAliveAutomationService.isPausedByBankMode(ctx)) {
            mainHandler.removeCallbacks(staleAlertWatchdog)
            activeRadarId = null
            pendingRadarId = null
            FixedRadarManager.clearApproachTracking()
            overlay?.hide()
            speedometerOverlay?.hide()
            return
        }
        val settings = RideStorage.loadSettings(ctx)
        if (!settings.radarAlertEnabled && !settings.speedometerEnabled) {
            stopInternal(keepVoice = true)
            return
        }
        val nowMono = SystemClock.elapsedRealtime()
        val isGps = location.provider == LocationManager.GPS_PROVIDER
        if (isGps) {
            lastGpsFixMonoMs = nowMono
            lastFixLocation = location
        } else if (lastGpsFixMonoMs <= 0L || (nowMono - lastGpsFixMonoMs) >= 10_000L) {
            lastFixLocation = location
        }
        // Usa localização de rede apenas para sincronizar a base regional de 65 km
        if (settings.radarAlertEnabled) {
            FixedRadarManager.syncFromOsmIfNeeded(ctx, location.latitude, location.longitude, force = false)
        }

        // Nunca usa rede/Wi-Fi (sem precisão/direção confiáveis) para velocímetro ou alerta de radar
        if (!isGps) {
            return
        }
        // Descarta leituras GPS antigas ou com baixa precisão
        if (location.elapsedRealtimeNanos > 0L) {
            val fixAgeNanos = SystemClock.elapsedRealtimeNanos() - location.elapsedRealtimeNanos
            if (fixAgeNanos > MAX_FIX_AGE_NANOS) {
                return
            }
        }
        if (location.hasAccuracy() && location.accuracy > 45f) {
            return
        }

        val speedKmh = if (location.hasSpeed()) (location.speed * 3.6f).roundToInt().coerceAtLeast(0) else 0
        if (!settings.speedometerEnabled) {
            speedometerOverlay?.hide()
        }
        if (!settings.radarAlertEnabled) {
            if (settings.speedometerEnabled) {
                speedometerOverlay?.updateSpeed(speedKmh, overLimit = false)
            }
            clearActiveRadarAlert(clearTracking = true)
            return
        }
        if (speedKmh >= MOVING_SPEED_KMH) {
            lastMovingMonoMs = nowMono
        }
        val isStationaryTooLong = lastMovingMonoMs <= 0L || (nowMono - lastMovingMonoMs) >= STATIONARY_CLEAR_MS
        if (speedKmh < STOPPED_SPEED_KMH && isStationaryTooLong) {
            if (settings.speedometerEnabled) {
                speedometerOverlay?.updateSpeed(speedKmh, overLimit = false)
            }
            clearActiveRadarAlert(clearTracking = true)
            maybeShowFloatingUpdateReminder(ctx, settings, location)
            return
        }

        val smoothedLocation = smoothGpsForRadar(location, nowMono, speedKmh)
        val currentActive = activeRadarId
        val match = FixedRadarManager.findNearestApproachingRadar(
            context = ctx,
            location = smoothedLocation,
            alertDistanceMeters = settings.radarAlertDistanceMeters,
            activeRadarId = currentActive
        )
        if (match == null) {
            if (settings.speedometerEnabled) {
                speedometerOverlay?.updateSpeed(speedKmh, overLimit = false)
            }
            if (currentActive != null && missedActiveRadarFixes < 2) {
                // Evita que 1 oscilação rápida de GPS/bússola apague o pop-up do radar
                missedActiveRadarFixes += 1
                return
            }
            clearActiveRadarAlert(clearTracking = false)
            maybeShowFloatingUpdateReminder(ctx, settings, location)
            return
        }
        missedActiveRadarFixes = 0

        val isNewRadar = (currentActive != match.radar.id)
        if (isNewRadar) {
            val highConfidenceFix = match.distanceMeters <= 220 ||
                (location.hasAccuracy() && location.accuracy <= 18f)
            // Em leitura precisa (<=18 m) ou próxima (<=220 m), abre o pop-up na hora;
            // leituras mais distantes/ruidosas ainda pedem 2 confirmações para evitar falso alarme.
            if (!highConfidenceFix && pendingRadarId != match.radar.id) {
                pendingRadarId = match.radar.id
                if (settings.speedometerEnabled) {
                    speedometerOverlay?.updateSpeed(speedKmh, overLimit = false)
                }
                return
            }
            pendingRadarId = null
        }

        val limit = match.radar.maxSpeedKmh
        val isOverActiveRadarLimit = limit > 0 && match.currentSpeedKmh > limit
        if (settings.speedometerEnabled) {
            speedometerOverlay?.updateSpeed(speedKmh, overLimit = isOverActiveRadarLimit)
        }
        val alreadyShowingThisRadar = (currentActive == match.radar.id)
        val shouldSuppressForLowSpeed = !alreadyShowingThisRadar &&
            settings.radarOnlyAboveLimit &&
            limit > 0 &&
            match.currentSpeedKmh < (limit - 5)

        if (shouldSuppressForLowSpeed) {
            clearActiveRadarAlert(clearTracking = false)
            return
        }

        activeRadarId = match.radar.id
        mainHandler.removeCallbacks(staleAlertWatchdog)
        mainHandler.postDelayed(staleAlertWatchdog, STALE_ALERT_WATCHDOG_MS)

        if (settings.radarPopupEnabled) {
            val targetOverlay = overlay ?: FloatingRadarOverlay(ctx).also { overlay = it }
            targetOverlay.showOrUpdate(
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
                    if (activeRadarId == ignoredId) {
                        clearActiveRadarAlert(clearTracking = false)
                    }
                    FixedRadarManager.ignoreRadar(ctx, ignoredId)
                },
                onSetRadarSpeed = { radarId, speedKmhSet ->
                    FixedRadarManager.updateRadarSpeedLimit(ctx, radarId, speedKmhSet)
                }
            )
        }
        val isMovingEnoughForAudio = speedKmh >= STOPPED_SPEED_KMH
        if (settings.radarVoiceEnabled && isMovingEnoughForAudio) {
            voiceSpeakerRef?.speakRadarAlert(
                distanceMeters = match.distanceMeters,
                maxSpeedKmh = limit,
                radarId = match.radar.id
            )
        }
        if (settings.radarOverLimitBeepEnabled && isMovingEnoughForAudio && isOverActiveRadarLimit) {
            if ((nowMono - lastOverLimitBeepMonoMs) >= OVER_LIMIT_BEEP_INTERVAL_MS) {
                lastOverLimitBeepMonoMs = nowMono
                OverLimitBeepPlayer.playDoublePip()
            }
        }
    }

    private fun smoothGpsForRadar(raw: Location, nowMono: Long, speedKmh: Int): Location {
        val acc = if (raw.hasAccuracy()) raw.accuracy else 20f
        val distArr = FloatArray(1)
        val staleOrJump = !hasSmoothedFix ||
            (nowMono - smoothedFixMonoMs) > 4_000L ||
            run {
                Location.distanceBetween(smoothedLat, smoothedLon, raw.latitude, raw.longitude, distArr)
                distArr[0] > 120f
            }
        if (staleOrJump) {
            hasSmoothedFix = true
            smoothedLat = raw.latitude
            smoothedLon = raw.longitude
            if (raw.hasBearing() && speedKmh >= 8) {
                smoothedBearingDeg = ((raw.bearing % 360f) + 360f) % 360f
                hasSmoothedBearing = true
            } else {
                hasSmoothedBearing = false
            }
            smoothedFixMonoMs = nowMono
            return raw
        }

        // Leituras mais precisas (<=5m) dominam a média; leituras ruidosas (>18m) são amortecidas para não pular de pista
        val alpha = when {
            acc <= 5f -> 0.85
            acc <= 10f -> 0.68
            acc <= 18f -> 0.45
            else -> 0.25
        }
        smoothedLat += (raw.latitude - smoothedLat) * alpha
        smoothedLon += (raw.longitude - smoothedLon) * alpha
        smoothedFixMonoMs = nowMono

        if (raw.hasBearing() && speedKmh >= 8) {
            val rawRad = Math.toRadians(raw.bearing.toDouble())
            if (!hasSmoothedBearing) {
                smoothedBearingDeg = ((raw.bearing % 360f) + 360f) % 360f
                hasSmoothedBearing = true
            } else {
                val bAlpha = alpha.coerceIn(0.30, 0.78)
                val prevRad = Math.toRadians(smoothedBearingDeg.toDouble())
                val sinMix = sin(prevRad) * (1.0 - bAlpha) + sin(rawRad) * bAlpha
                val cosMix = cos(prevRad) * (1.0 - bAlpha) + cos(rawRad) * bAlpha
                smoothedBearingDeg = ((Math.toDegrees(atan2(sinMix, cosMix)).toFloat() % 360f) + 360f) % 360f
            }
        }

        return Location(raw).apply {
            latitude = smoothedLat
            longitude = smoothedLon
            if (hasSmoothedBearing) {
                bearing = smoothedBearingDeg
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
            val amp = Short.MAX_VALUE * 0.42 * 1.15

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
