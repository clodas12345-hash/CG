package com.rotalucro.app

import android.content.Context
import android.location.Location
import android.os.SystemClock
import org.json.JSONArray
import org.json.JSONObject
import java.io.BufferedReader
import java.io.File
import java.io.InputStreamReader
import java.net.HttpURLConnection
import java.net.URL
import java.net.URLEncoder
import java.util.Locale
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.Executors
import java.util.concurrent.atomic.AtomicBoolean
import kotlin.math.abs
import kotlin.math.floor
import kotlin.math.roundToInt
import kotlin.math.sin

object FixedRadarManager {

    private const val PREFS_NAME = "click_certo_radars"
    private const val KEY_LAST_SYNC_MS = "last_sync_ms"
    private const val KEY_LAST_SYNC_LAT = "last_sync_lat"
    private const val KEY_LAST_SYNC_LON = "last_sync_lon"
    private const val KEY_CUSTOM_RADARS = "custom_radars_json"
    private const val KEY_IGNORED_IDS = "ignored_radar_ids"
    private const val KEY_CONFIRMED_IDS = "confirmed_radar_ids"
    private const val KEY_CONFIRM_COUNTS_JSON = "radar_confirm_counts_json"
    private const val KEY_REJECT_COUNTS_JSON = "radar_reject_counts_json"
    private const val KEY_SPEED_OVERRIDES_JSON = "radar_speed_overrides_json"
    private const val KEY_FILTER_VERSION = "radar_filter_version"
    private const val KEY_LAST_REMINDER_SHOWN_MS = "last_reminder_shown_ms"
    private const val KEY_REMINDER_SNOOZED_UNTIL_MS = "reminder_snoozed_until_ms"
    private const val CACHE_FILE_NAME = "fixed_radars_cache.json"
    private const val CURRENT_FILTER_VERSION = 2

    private const val SYNC_RADIUS_METERS = 65_000
    private const val RESYNC_DISTANCE_METERS = 35_000f
    private const val RESYNC_MAX_AGE_MS = 7L * 24L * 60L * 60L * 1000L
    private const val RETRY_COOLDOWN_MS = 5L * 60L * 1000L
    private const val REMINDER_MIN_REPEAT_MS = 12L * 60L * 60L * 1000L
    private const val REJECT_ONCE_COOLDOWN_MS = 180_000L
    private const val MIN_TRIGGER_SPEED_MPS = 2.78f // ~10 km/h
    private const val MIN_ACTIVE_BEARING_SPEED_MPS = 2.0f // ~7 km/h
    private const val MAX_GPS_ACCURACY_NEW_M = 28f
    private const val MAX_GPS_ACCURACY_ACTIVE_M = 45f
    private const val MAX_AHEAD_ANGLE_NEW_DEG = 34f
    private const val MAX_AHEAD_ANGLE_ACTIVE_DEG = 60f
    private const val MAX_CROSS_TRACK_NEW_M = 24.0
    private const val MAX_CROSS_TRACK_ACTIVE_M = 40.0
    private const val MAX_ROAD_CROSS_TRACK_NEW_M = 17.0
    private const val MAX_ROAD_CROSS_TRACK_ACTIVE_M = 26.0
    private const val MAX_ROAD_BEARING_NEW_DEG = 40f
    private const val MAX_ROAD_BEARING_ACTIVE_DEG = 62f

    private val syncExecutor = Executors.newSingleThreadExecutor()
    private val syncInProgress = AtomicBoolean(false)
    private val loaded = AtomicBoolean(false)
    private val indexLock = Any()

    @Volatile
    private var lastAttemptMonoMs: Long = 0L

    @Volatile
    private var lastSyncError: String? = null

    @Volatile
    private var osmRadars: List<SpeedRadar> = emptyList()

    @Volatile
    private var customRadars: List<SpeedRadar> = emptyList()

    @Volatile
    private var ignoredIds: Set<String> = emptySet()

    @Volatile
    private var confirmedIds: Set<String> = emptySet()

    @Volatile
    private var activeFilterVersion: Int = 1

    @Volatile
    private var gridIndex: Map<Long, List<SpeedRadar>> = emptyMap()

    @Volatile
    var activeWazeSpeedLimitKmh: Int = 0

    @Volatile
    var activeWazeLaneType: String = "" // "local", "central", "expressa"

    fun updateWazeNavigationContext(speedLimitKmh: Int, laneType: String) {
        if (speedLimitKmh in 20..140) {
            activeWazeSpeedLimitKmh = speedLimitKmh
        } else if (speedLimitKmh == 0) {
            activeWazeSpeedLimitKmh = 0
        }
        val cleanLane = laneType.lowercase(Locale.ROOT).trim()
        if (cleanLane in listOf("local", "central", "expressa", "marginal")) {
            activeWazeLaneType = cleanLane
        } else if (cleanLane.isEmpty()) {
            activeWazeLaneType = ""
        }
    }

    @Volatile
    private var statusListener: (() -> Unit)? = null

    private data class TrackedApproach(
        val minDistMeters: Float,
        val lastDistMeters: Float,
        val peakMaxDistMeters: Float,
        val updatedMonoMs: Long
    )

    private val approachByRadarId = ConcurrentHashMap<String, TrackedApproach>()
    private val confirmCounts = ConcurrentHashMap<String, Int>()
    private val rejectCounts = ConcurrentHashMap<String, Int>()
    private val speedOverrides = ConcurrentHashMap<String, Int>()
    private val temporarySkipUntilMono = ConcurrentHashMap<String, Long>()

    data class RadarMatch(
        val radar: SpeedRadar,
        val distanceMeters: Int,
        val currentSpeedKmh: Int
    )

    fun setStatusListener(listener: (() -> Unit)?) {
        statusListener = listener
    }

    fun isSyncing(): Boolean = syncInProgress.get()

    fun ensureLoaded(context: Context) {
        if (loaded.get()) return
        synchronized(indexLock) {
            if (loaded.get()) return
            val appCtx = context.applicationContext
            osmRadars = loadOsmCache(appCtx)
            customRadars = loadCustomRadars(appCtx)
            ignoredIds = loadIgnoredIds(appCtx)
            confirmedIds = loadConfirmedIds(appCtx)
            confirmCounts.clear()
            confirmCounts.putAll(loadCountMap(appCtx, KEY_CONFIRM_COUNTS_JSON))
            for (legacyId in confirmedIds) {
                if ((confirmCounts[legacyId] ?: 0) <= 0) {
                    confirmCounts[legacyId] = 1
                }
            }
            rejectCounts.clear()
            rejectCounts.putAll(loadCountMap(appCtx, KEY_REJECT_COUNTS_JSON))
            speedOverrides.clear()
            speedOverrides.putAll(loadCountMap(appCtx, KEY_SPEED_OVERRIDES_JSON))
            activeFilterVersion = appCtx.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
                .getInt(KEY_FILTER_VERSION, 1)
            rebuildSpatialIndexLocked()
            loaded.set(true)
        }
    }

    fun syncFromOsmIfNeeded(
        context: Context,
        lat: Double,
        lon: Double,
        force: Boolean = false,
        onComplete: ((Boolean, String) -> Unit)? = null
    ) {
        val appCtx = context.applicationContext
        ensureLoaded(appCtx)
        val prefs = appCtx.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
        val lastSyncMs = prefs.getLong(KEY_LAST_SYNC_MS, 0L)
        val hasCenter = prefs.contains(KEY_LAST_SYNC_LAT) && prefs.contains(KEY_LAST_SYNC_LON)
        val nowWall = System.currentTimeMillis()
        val nowMono = SystemClock.elapsedRealtime()

        val filterOk = prefs.getInt(KEY_FILTER_VERSION, 1) >= CURRENT_FILTER_VERSION
        if (!force && filterOk && hasCenter && osmRadars.isNotEmpty()) {
            val prevLat = prefs.getFloat(KEY_LAST_SYNC_LAT, 0f).toDouble()
            val prevLon = prefs.getFloat(KEY_LAST_SYNC_LON, 0f).toDouble()
            val distRes = FloatArray(1)
            Location.distanceBetween(prevLat, prevLon, lat, lon, distRes)
            val ageMs = nowWall - lastSyncMs
            if (ageMs in 0L until RESYNC_MAX_AGE_MS && distRes[0] < RESYNC_DISTANCE_METERS) {
                onComplete?.invoke(true, buildStatusSummary(appCtx))
                return
            }
        }
        if (!force && lastAttemptMonoMs > 0L && (nowMono - lastAttemptMonoMs) < RETRY_COOLDOWN_MS) {
            onComplete?.invoke(false, buildStatusSummary(appCtx))
            return
        }
        if (!syncInProgress.compareAndSet(false, true)) {
            onComplete?.invoke(false, "Atualização de radares em andamento...")
            return
        }
        lastAttemptMonoMs = nowMono
        notifyListener()

        syncExecutor.execute {
            try {
                val downloaded = fetchRadarsFromOverpass(lat, lon)
                synchronized(indexLock) {
                    osmRadars = downloaded
                    activeFilterVersion = CURRENT_FILTER_VERSION
                    saveOsmCache(appCtx, downloaded)
                    prefs.edit()
                        .putLong(KEY_LAST_SYNC_MS, System.currentTimeMillis())
                        .putFloat(KEY_LAST_SYNC_LAT, lat.toFloat())
                        .putFloat(KEY_LAST_SYNC_LON, lon.toFloat())
                        .putLong(KEY_REMINDER_SNOOZED_UNTIL_MS, 0L)
                        .putInt(KEY_FILTER_VERSION, CURRENT_FILTER_VERSION)
                        .apply()
                    rebuildSpatialIndexLocked()
                    loaded.set(true)
                }
                lastSyncError = null
                ClickCertoDiagLog.log("RADAR", "Base regional atualizada: ${downloaded.size} radares fixos em 65 km")
                onComplete?.invoke(true, "${downloaded.size} radares fixos carregados")
            } catch (t: Throwable) {
                lastSyncError = t.javaClass.simpleName
                ClickCertoDiagLog.logThrottled(
                    key = "radar_sync_err",
                    tag = "RADAR",
                    message = "Falha ao atualizar radares OSM: ${t.javaClass.simpleName}: ${t.message?.take(60).orEmpty()}",
                    minIntervalMs = 8_000L
                )
                onComplete?.invoke(false, "Falha ao baixar radares (${t.javaClass.simpleName})")
            } finally {
                syncInProgress.set(false)
                notifyListener()
            }
        }
    }

    fun addCustomRadar(
        context: Context,
        lat: Double,
        lon: Double,
        maxSpeedKmh: Int,
        bearingDeg: Float? = null
    ): SpeedRadar {
        val appCtx = context.applicationContext
        ensureLoaded(appCtx)
        val item = SpeedRadar(
            id = "custom_${System.currentTimeMillis()}",
            lat = lat,
            lon = lon,
            maxSpeedKmh = maxSpeedKmh.coerceIn(0, 140),
            bearingDeg = bearingDeg?.let { normalizeDeg(it) },
            source = "custom"
        )
        synchronized(indexLock) {
            val next = (customRadars + item).takeLast(500)
            customRadars = next
            saveCustomRadars(appCtx, next)
            rebuildSpatialIndexLocked()
        }
        ClickCertoDiagLog.log("RADAR", "Radar manual adicionado (limite=${item.maxSpeedKmh} km/h)")
        notifyListener()
        return item
    }

    fun isRadarConfirmed(radarId: String): Boolean {
        if (radarId.isBlank() || radarId == "sample") return false
        return (confirmCounts[radarId] ?: 0) >= 1 || radarId in confirmedIds
    }

    fun isRadarFullyConfirmed(radarId: String): Boolean {
        if (radarId.isBlank() || radarId == "sample") return false
        return (confirmCounts[radarId] ?: 0) >= 2
    }

    fun confirmRadar(context: Context, radarId: String): Int {
        if (radarId.isBlank() || radarId == "sample") return 0
        val appCtx = context.applicationContext
        ensureLoaded(appCtx)
        var newCount = 1
        synchronized(indexLock) {
            newCount = ((confirmCounts[radarId] ?: 0) + 1).coerceAtMost(100)
            confirmCounts[radarId] = newCount
            rejectCounts.remove(radarId)
            temporarySkipUntilMono.remove(radarId)

            val nextConfirmed = (confirmedIds + radarId).toSet()
            confirmedIds = nextConfirmed
            val editor = appCtx.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
                .edit()
                .putStringSet(KEY_CONFIRMED_IDS, nextConfirmed)
                .putString(KEY_CONFIRM_COUNTS_JSON, encodeCountMap(confirmCounts))
                .putString(KEY_REJECT_COUNTS_JSON, encodeCountMap(rejectCounts))
            if (radarId in ignoredIds) {
                val nextIgnored = (ignoredIds - radarId).toSet()
                ignoredIds = nextIgnored
                editor.putStringSet(KEY_IGNORED_IDS, nextIgnored)
                rebuildSpatialIndexLocked()
            }
            editor.apply()
        }
        ClickCertoDiagLog.log("RADAR", "Radar confirmado (${newCount}x): $radarId")
        notifyListener()
        return newCount
    }

    fun ignoreRadar(context: Context, radarId: String): Int {
        if (radarId.isBlank() || radarId == "sample") return 0
        val appCtx = context.applicationContext
        ensureLoaded(appCtx)
        var newRejectCount = 1
        synchronized(indexLock) {
            newRejectCount = ((rejectCounts[radarId] ?: 0) + 1).coerceAtMost(100)
            confirmCounts.remove(radarId)

            val editor = appCtx.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE).edit()
            if (radarId in confirmedIds) {
                val nextConfirmed = (confirmedIds - radarId).toSet()
                confirmedIds = nextConfirmed
                editor.putStringSet(KEY_CONFIRMED_IDS, nextConfirmed)
            }

            if (newRejectCount >= 2) {
                rejectCounts.remove(radarId)
                temporarySkipUntilMono.remove(radarId)
                if (radarId.startsWith("custom_")) {
                    val nextCustom = customRadars.filterNot { it.id == radarId }
                    customRadars = nextCustom
                    saveCustomRadars(appCtx, nextCustom)
                } else {
                    val nextIgnored = (ignoredIds + radarId).toSet()
                    ignoredIds = nextIgnored
                    editor.putStringSet(KEY_IGNORED_IDS, nextIgnored)
                }
                approachByRadarId.remove(radarId)
                rebuildSpatialIndexLocked()
            } else {
                rejectCounts[radarId] = newRejectCount
                temporarySkipUntilMono[radarId] = SystemClock.elapsedRealtime() + REJECT_ONCE_COOLDOWN_MS
                approachByRadarId.remove(radarId)
            }

            editor.putString(KEY_CONFIRM_COUNTS_JSON, encodeCountMap(confirmCounts))
            editor.putString(KEY_REJECT_COUNTS_JSON, encodeCountMap(rejectCounts))
            editor.apply()
        }
        if (newRejectCount >= 2) {
            ClickCertoDiagLog.log("RADAR", "Radar negado 2x — ocultado permanentemente: $radarId")
        } else {
            ClickCertoDiagLog.log("RADAR", "Radar negado 1x — ocultado nesta passagem: $radarId")
        }
        notifyListener()
        return newRejectCount
    }

    fun updateRadarSpeedLimit(context: Context, radarId: String, maxSpeedKmh: Int) {
        if (radarId.isBlank() || radarId == "sample") return
        val cleanSpeed = maxSpeedKmh.coerceIn(20, 140)
        val appCtx = context.applicationContext
        ensureLoaded(appCtx)
        synchronized(indexLock) {
            speedOverrides[radarId] = cleanSpeed
            if ((confirmCounts[radarId] ?: 0) <= 0) {
                confirmCounts[radarId] = 1
            }
            val nextConfirmed = (confirmedIds + radarId).toSet()
            confirmedIds = nextConfirmed
            if (radarId.startsWith("custom_")) {
                val updatedCustom = customRadars.map { r ->
                    if (r.id == radarId) r.copy(maxSpeedKmh = cleanSpeed) else r
                }
                customRadars = updatedCustom
                saveCustomRadars(appCtx, updatedCustom)
            }
            appCtx.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
                .edit()
                .putString(KEY_SPEED_OVERRIDES_JSON, encodeCountMap(speedOverrides))
                .putStringSet(KEY_CONFIRMED_IDS, nextConfirmed)
                .putString(KEY_CONFIRM_COUNTS_JSON, encodeCountMap(confirmCounts))
                .apply()
            rebuildSpatialIndexLocked()
        }
        ClickCertoDiagLog.log("RADAR", "Velocidade do radar $radarId definida para ${cleanSpeed} km/h")
        notifyListener()
    }

    fun getIgnoredRadarCount(context: Context): Int {
        ensureLoaded(context.applicationContext)
        return (ignoredIds + rejectCounts.keys).size
    }

    fun restoreIgnoredRadars(context: Context): Int {
        val appCtx = context.applicationContext
        ensureLoaded(appCtx)
        var restored = 0
        synchronized(indexLock) {
            restored = (ignoredIds + rejectCounts.keys).size
            ignoredIds = emptySet()
            rejectCounts.clear()
            temporarySkipUntilMono.clear()
            appCtx.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
                .edit()
                .remove(KEY_IGNORED_IDS)
                .remove(KEY_REJECT_COUNTS_JSON)
                .apply()
            rebuildSpatialIndexLocked()
        }
        ClickCertoDiagLog.log("RADAR", "Radares negados restaurados: $restored")
        notifyListener()
        return restored
    }

    fun clearApproachTracking() {
        approachByRadarId.clear()
    }

    fun findNearestApproachingRadar(
        context: Context,
        location: Location,
        alertDistanceMeters: Int,
        activeRadarId: String? = null
    ): RadarMatch? {
        ensureLoaded(context.applicationContext)
        val index = gridIndex
        if (index.isEmpty()) return null

        val hasActive = !activeRadarId.isNullOrBlank()
        val maxAccuracy = if (hasActive) MAX_GPS_ACCURACY_ACTIVE_M else MAX_GPS_ACCURACY_NEW_M
        if (location.hasAccuracy() && location.accuracy > maxAccuracy) {
            return null
        }

        val hasSpeed = location.hasSpeed()
        val speedMps = if (hasSpeed) location.speed.coerceAtLeast(0f) else 0f
        val speedKmh = (speedMps * 3.6f).roundToInt().coerceAtLeast(0)
        val isMovingForNewAlert = hasSpeed && speedMps >= MIN_TRIGGER_SPEED_MPS && location.hasBearing()
        val hasReliableBearing = location.hasBearing() && (!hasSpeed || speedMps >= MIN_ACTIVE_BEARING_SPEED_MPS)
        val driverBearing = if (hasReliableBearing) normalizeDeg(location.bearing) else 0f

        // Se o carro está parado ou sem direção confiável e não há alerta ativo, não dispara radar
        if (!hasActive && !isMovingForNewAlert) {
            return null
        }

        val lat = location.latitude
        val lon = location.longitude
        val baseLatCell = floor(lat * 100.0).toInt()
        val baseLonCell = floor(lon * 100.0).toInt()

        val currentSpeedMaxDist = computeEffectiveAlertDistance(alertDistanceMeters, speedKmh).toFloat()
        val nowMono = SystemClock.elapsedRealtime()

        // Limpa rastros antigos para manter memória mínima
        if (approachByRadarId.size > 20) {
            val it = approachByRadarId.entries.iterator()
            while (it.hasNext()) {
                if ((nowMono - it.next().value.updatedMonoMs) >= 45_000L) {
                    it.remove()
                }
            }
        }

        val results = FloatArray(2)
        var bestMatch: RadarMatch? = null
        var bestScore = Double.MAX_VALUE
        val gpsAcc = if (location.hasAccuracy()) location.accuracy else 20f

        for (dLat in -2..2) {
            for (dLon in -2..2) {
                val cell = index[cellKey(baseLatCell + dLat, baseLonCell + dLon)] ?: continue
                for (radar in cell) {
                    val isAlreadyActive = hasActive && radar.id == activeRadarId
                    // Para iniciar um novo alerta (ou trocar de radar), exige movimento real com direção confiável
                    if (!isAlreadyActive && !isMovingForNewAlert) {
                        continue
                    }

                    val skipUntil = temporarySkipUntilMono[radar.id] ?: 0L
                    if (skipUntil > 0L) {
                        if (nowMono < skipUntil) continue
                        temporarySkipUntilMono.remove(radar.id)
                    }
                    Location.distanceBetween(lat, lon, radar.lat, radar.lon, results)
                    val dist = results[0]
                    val prev = approachByRadarId[radar.id]
                    val effectiveMaxDist = if (prev != null && isAlreadyActive) {
                        maxOf(currentSpeedMaxDist, prev.peakMaxDistMeters)
                    } else {
                        currentSpeedMaxDist
                    }

                    if (dist > effectiveMaxDist) {
                        if (prev != null && dist > effectiveMaxDist + 100f) {
                            approachByRadarId.remove(radar.id)
                        }
                        continue
                    }

                    val bearingToRadar = normalizeDeg(results[1])
                    val rBearing = radar.bearingDeg
                    var driverCrossTrackAbs = 0.0
                    var roadCrossTrackAbs: Double? = null
                    var useRoadAxis = false

                    if (hasReliableBearing) {
                        val aheadDiff = angleDiffDeg(driverBearing, bearingToRadar)
                        val maxAheadAngle = if (isAlreadyActive) MAX_AHEAD_ANGLE_ACTIVE_DEG else MAX_AHEAD_ANGLE_NEW_DEG
                        // Ignora radares atrás do carro ou após desviar da rota
                        if (dist > 25f && aheadDiff > maxAheadAngle) {
                            if (isAlreadyActive) approachByRadarId.remove(radar.id)
                            continue
                        }
                        driverCrossTrackAbs = abs(dist * sin(Math.toRadians(aheadDiff.toDouble())))

                        if (rBearing != null) {
                            val roadDiff = angleDiffDeg(driverBearing, rBearing)
                            val maxRoadBearingDiff = if (isAlreadyActive) MAX_ROAD_BEARING_ACTIVE_DEG else MAX_ROAD_BEARING_NEW_DEG
                            if (roadDiff > maxRoadBearingDiff) {
                                if (isAlreadyActive) approachByRadarId.remove(radar.id)
                                continue
                            }
                            // Distância perpendicular real até o eixo da pista do radar (imune a oscilação da bússola em 300-600m)
                            val bearingRadarToDriver = normalizeDeg(bearingToRadar + 180f)
                            val laneAxisDiff = angleDiffDeg(rBearing, bearingRadarToDriver)
                            val rct = abs(dist * sin(Math.toRadians(laneAxisDiff.toDouble())))
                            roadCrossTrackAbs = rct
                            useRoadAxis = roadDiff <= 26f

                            // Filtro estrito para pistas paralelas (Local / Central / Expressa) quando o trecho está alinhado e GPS preciso
                            if (dist > 35f && roadDiff <= 22f && gpsAcc <= 16f && dist <= 450f) {
                                var maxRoadCross = if (isAlreadyActive) MAX_ROAD_CROSS_TRACK_ACTIVE_M else MAX_ROAD_CROSS_TRACK_NEW_M
                                if (activeWazeLaneType.isNotEmpty()) {
                                    // Se o Waze indica pista expressa ou local, aperta a tolerância lateral para evitar cruzar pistas paralelas
                                    maxRoadCross = if (isAlreadyActive) 18.0 else 12.0
                                }
                                if (rct > maxRoadCross) {
                                    if (isAlreadyActive) approachByRadarId.remove(radar.id)
                                    continue
                                }
                            }
                        }

                        // Filtro lateral de segurança contra ruas paralelas/transversais
                        val baseCross = if (useRoadAxis && roadCrossTrackAbs != null) roadCrossTrackAbs else driverCrossTrackAbs
                        val maxCrossTrack = if (isAlreadyActive) MAX_CROSS_TRACK_ACTIVE_M else MAX_CROSS_TRACK_NEW_M
                        val dynamicCrossLimit = if (gpsAcc > 16f) maxCrossTrack + (gpsAcc - 16f) * 0.45 else maxCrossTrack
                        if (dist > 35f && baseCross > dynamicCrossLimit) {
                            if (isAlreadyActive) approachByRadarId.remove(radar.id)
                            continue
                        }
                    }

                    val nextMin = if (prev == null) dist else minOf(prev.minDistMeters, dist)
                    // Encerra assim que passar do ponto mais próximo e começar a se afastar
                    val movingAwayAfterPass = prev != null &&
                        dist > (prev.minDistMeters + 18f) &&
                        dist > (prev.lastDistMeters + 1.5f)
                    if (movingAwayAfterPass) {
                        continue
                    }
                    approachByRadarId[radar.id] = TrackedApproach(
                        minDistMeters = nextMin,
                        lastDistMeters = dist,
                        peakMaxDistMeters = effectiveMaxDist,
                        updatedMonoMs = nowMono
                    )

                    val effectiveCross = if (useRoadAxis && roadCrossTrackAbs != null) roadCrossTrackAbs else driverCrossTrackAbs
                    val lateralPenalty = if (useRoadAxis && roadCrossTrackAbs != null) {
                        effectiveCross * 9.5
                    } else {
                        effectiveCross * 4.5
                    }
                    val distScore = dist * 0.35
                    val effectiveSpeedLimit = speedOverrides[radar.id] ?: if (activeWazeSpeedLimitKmh > 0) activeWazeSpeedLimitKmh else radar.maxSpeedKmh
                    // Desempate seguro por velocidade apenas fora do eixo central da própria pista (nunca esconde radar real da sua faixa)
                    val speedLanePenalty = if (effectiveSpeedLimit > 0 && speedKmh >= 65 && effectiveCross > 6.5) {
                        val overLimit = speedKmh - effectiveSpeedLimit
                        when {
                            overLimit >= 32 -> 42.0
                            overLimit >= 20 -> 18.0
                            else -> 0.0
                        }
                    } else {
                        0.0
                    }
                    val hysteresisBonus = if (isAlreadyActive) -20.0 else 0.0
                    val totalScore = distScore + lateralPenalty + speedLanePenalty + hysteresisBonus

                    if (totalScore < bestScore) {
                        bestScore = totalScore
                        val resolvedRadar = if (activeWazeSpeedLimitKmh > 0 && radar.maxSpeedKmh <= 0) {
                            radar.copy(maxSpeedKmh = activeWazeSpeedLimitKmh)
                        } else {
                            radar
                        }
                        bestMatch = RadarMatch(
                            radar = resolvedRadar,
                            distanceMeters = dist.roundToInt().coerceAtLeast(10),
                            currentSpeedKmh = speedKmh
                        )
                    }
                }
            }
        }
        return bestMatch
    }

    fun computeEffectiveAlertDistance(baseDistanceMeters: Int, speedKmh: Int): Int {
        val base = baseDistanceMeters.coerceIn(200, 1000)
        val dynamicForSpeed = when {
            speedKmh >= 115 -> 1400
            speedKmh >= 100 -> 1150
            speedKmh >= 85 -> 900
            speedKmh >= 70 -> 700
            speedKmh >= 55 -> 550
            else -> base
        }
        return maxOf(base, dynamicForSpeed).coerceAtMost(1500)
    }

    fun getUpdateReminderMessage(context: Context, ignoreCooldown: Boolean = false): String? {
        val appCtx = context.applicationContext
        ensureLoaded(appCtx)
        val prefs = appCtx.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
        val nowWall = System.currentTimeMillis()
        val snoozedUntil = prefs.getLong(KEY_REMINDER_SNOOZED_UNTIL_MS, 0L)
        if (!ignoreCooldown && snoozedUntil > nowWall) {
            return null
        }
        val lastShown = prefs.getLong(KEY_LAST_REMINDER_SHOWN_MS, 0L)
        if (!ignoreCooldown && lastShown > 0L && (nowWall - lastShown) < REMINDER_MIN_REPEAT_MS) {
            return null
        }
        val lastSyncMs = prefs.getLong(KEY_LAST_SYNC_MS, 0L)
        if (osmRadars.isEmpty()) {
            return "Sua base local de radares fixos está vazia. Atualize agora com GPS e internet para receber os avisos na pista."
        }
        if (lastSyncMs <= 0L) {
            return "Atualize a base de radares fixos da sua região para garantir novos radares cadastrados."
        }
        val ageMs = nowWall - lastSyncMs
        if (ageMs >= RESYNC_MAX_AGE_MS) {
            val days = (ageMs / (24L * 60L * 60L * 1000L)).coerceAtLeast(7L)
            return "Sua base de radares está há $days dias sem atualizar. Recomendamos atualizar para incluir radares novos."
        }
        return null
    }

    fun markReminderShown(context: Context) {
        context.applicationContext
            .getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
            .edit()
            .putLong(KEY_LAST_REMINDER_SHOWN_MS, System.currentTimeMillis())
            .apply()
    }

    fun snoozeReminder(context: Context, hours: Int = 24) {
        val until = System.currentTimeMillis() + (hours.coerceIn(1, 336) * 3_600_000L)
        context.applicationContext
            .getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
            .edit()
            .putLong(KEY_REMINDER_SNOOZED_UNTIL_MS, until)
            .putLong(KEY_LAST_REMINDER_SHOWN_MS, System.currentTimeMillis())
            .apply()
    }

    fun buildStatusSummary(context: Context): String {
        val appCtx = context.applicationContext
        ensureLoaded(appCtx)
        if (syncInProgress.get()) {
            return "Atualizando radares fixos da região..."
        }
        val osmCount = osmRadars.size
        val customCount = customRadars.size
        val total = osmCount + customCount
        val prefs = appCtx.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
        val lastSyncMs = prefs.getLong(KEY_LAST_SYNC_MS, 0L)
        if (total == 0) {
            val err = lastSyncError
            return if (!err.isNullOrBlank()) {
                "Sem radares em cache (último erro: $err) — toque em Atualizar base"
            } else {
                "Base vazia — ative o GPS e toque em Atualizar base"
            }
        }
        val ageText = if (lastSyncMs > 0L) {
            val hours = ((System.currentTimeMillis() - lastSyncMs) / 3_600_000L).coerceAtLeast(0L)
            when {
                hours < 1L -> "atualizado agora"
                hours < 24L -> "atualizado há ${hours}h"
                else -> "atualizado há ${hours / 24L}d"
            }
        } else {
            "cache local"
        }
        val customPart = if (customCount > 0) " + $customCount manual(is)" else ""
        val ignoredCount = (ignoredIds + rejectCounts.keys).size
        val ignoredPart = if (ignoredCount > 0) " · $ignoredCount negado(s)" else ""
        return "Base ativa: $osmCount fixos$customPart ($ageText)$ignoredPart"
    }

    private fun fetchRadarsFromOverpass(lat: Double, lon: Double): List<SpeedRadar> {
        val query = String.format(
            Locale.US,
            "[out:json][timeout:20];(node[\"highway\"=\"speed_camera\"](around:%d,%.5f,%.5f);node[\"enforcement\"~\"maxspeed|average_speed\"](around:%d,%.5f,%.5f););out body;",
            SYNC_RADIUS_METERS,
            lat,
            lon,
            SYNC_RADIUS_METERS,
            lat,
            lon
        )
        val encoded = "data=" + URLEncoder.encode(query, "UTF-8")
        val endpoints = listOf(
            "https://overpass-api.de/api/interpreter",
            "https://overpass.kumi.systems/api/interpreter"
        )
        var lastException: Throwable? = null
        for (endpoint in endpoints) {
            var conn: HttpURLConnection? = null
            try {
                conn = (URL(endpoint).openConnection() as HttpURLConnection).apply {
                    requestMethod = "POST"
                    doOutput = true
                    connectTimeout = 12_000
                    readTimeout = 20_000
                    setRequestProperty("Content-Type", "application/x-www-form-urlencoded; charset=UTF-8")
                    setRequestProperty("User-Agent", "ClickCertoAndroid/1.0")
                }
                conn.outputStream.use { it.write(encoded.toByteArray(Charsets.UTF_8)) }
                val code = conn.responseCode
                if (code !in 200..299) {
                    throw IllegalStateException("HTTP $code")
                }
                val body = BufferedReader(InputStreamReader(conn.inputStream, Charsets.UTF_8)).use { it.readText() }
                return parseOverpassJson(body)
            } catch (t: Throwable) {
                lastException = t
            } finally {
                try {
                    conn?.disconnect()
                } catch (_: Throwable) {
                }
            }
        }
        throw lastException ?: IllegalStateException("Falha Overpass")
    }

    private fun parseOverpassJson(raw: String): List<SpeedRadar> {
        val root = JSONObject(raw)
        val elements = root.optJSONArray("elements") ?: return emptyList()
        val list = ArrayList<SpeedRadar>(elements.length())
        val seenIds = HashSet<Long>(elements.length())
        for (i in 0 until elements.length()) {
            val obj = elements.optJSONObject(i) ?: continue
            val id = obj.optLong("id", 0L)
            if (id <= 0L || !seenIds.add(id)) continue
            val lat = obj.optDouble("lat", Double.NaN)
            val lon = obj.optDouble("lon", Double.NaN)
            if (lat.isNaN() || lon.isNaN()) continue
            val tags = obj.optJSONObject("tags")
            val maxSpeed = extractMaxSpeedFromTags(tags)
            val radarId = "osm_$id"
            if (radarId !in confirmedIds && !speedOverrides.containsKey(radarId) && !isLikelyRealSpeedRadar(tags, maxSpeed)) {
                continue
            }
            val bearing = parseDirectionDeg(tags?.optString("direction"))
            list.add(
                SpeedRadar(
                    id = radarId,
                    lat = lat,
                    lon = lon,
                    maxSpeedKmh = maxSpeed,
                    bearingDeg = bearing,
                    source = "osm"
                )
            )
        }
        return list
    }

    private fun extractMaxSpeedFromTags(tags: JSONObject?): Int {
        if (tags == null) return 0
        val candidates = listOf(
            tags.optString("maxspeed"),
            tags.optString("maxspeed:forward"),
            tags.optString("maxspeed:backward"),
            tags.optString("radar:maxspeed"),
            tags.optString("enforcement:maxspeed")
        )
        for (raw in candidates) {
            val parsed = parseMaxSpeedKmh(raw)
            if (parsed > 0) return parsed
        }
        return 0
    }

    private fun isLikelyRealSpeedRadar(tags: JSONObject?, maxSpeed: Int): Boolean {
        if (tags == null) return false

        // Descarta radares desativados/removidos
        val opStatus = tags.optString("operational_status", "").trim().lowercase(Locale.ROOT)
        if (tags.optString("disused").equals("yes", true) ||
            tags.optString("abandoned").equals("yes", true) ||
            tags.optString("removed").equals("yes", true) ||
            tags.optString("speed_camera").equals("no", true) ||
            opStatus in setOf("out_of_order", "broken", "closed", "inactive")
        ) {
            return false
        }

        val enforcement = tags.optString("enforcement", "").trim().lowercase(Locale.ROOT)
        val hasSpeedEnforcement = enforcement.contains("maxspeed") ||
            enforcement.contains("average_speed") ||
            enforcement.contains("speed")

        // Se está marcado explicitamente como fiscalização de outra coisa (semáforo, faixa de ônibus, rodízio, pedágio...)
        if (enforcement.isNotEmpty() && !hasSpeedEnforcement) {
            return false
        }

        // Câmeras de vigilância / monitoramento (Smart Sampa, Detecta, CFTV, ALPR) marcadas erroneamente sem enforcement de velocidade
        val manMade = tags.optString("man_made", "").trim().lowercase(Locale.ROOT)
        val surveillance = tags.optString("surveillance", "").trim().lowercase(Locale.ROOT)
        val surveillanceType = tags.optString("surveillance:type", "").trim().lowercase(Locale.ROOT)
        val cameraType = tags.optString("camera:type", "").trim().lowercase(Locale.ROOT)
        val isSurveillanceTag = manMade == "surveillance" ||
            surveillance.isNotEmpty() ||
            surveillanceType.isNotEmpty() ||
            cameraType.isNotEmpty()
        if (isSurveillanceTag && !hasSpeedEnforcement) {
            return false
        }

        val textMeta = listOf(
            tags.optString("name", ""),
            tags.optString("description", ""),
            tags.optString("note", ""),
            tags.optString("fixme", ""),
            tags.optString("alt_name", "")
        ).joinToString(" ").trim().lowercase(Locale.ROOT)

        val negativeCameraMarkers = listOf(
            "smart sampa", "smartsampa", "detecta", "olho vivo", "muralha",
            "vigilância", "vigilancia", "segurança", "seguranca", "cftv", "cctv",
            "monitoramento", "sem radar", "não é radar", "nao e radar",
            "apenas semáforo", "apenas semaforo", "só semáforo", "so semaforo",
            "avanço de sinal", "avanco de sinal"
        )
        if (negativeCameraMarkers.any { textMeta.contains(it) }) {
            return false
        }

        if (maxSpeed <= 0 && !hasSpeedEnforcement) {
            val nonSpeedOnlyMarkers = listOf(
                "rodízio", "rodizio", "faixa exclusiva", "faixa de ônibus",
                "faixa de onibus", "corredor", "pedágio", "pedagio", "câmera", "camera"
            )
            if (nonSpeedOnlyMarkers.any { textMeta.contains(it) }) {
                return false
            }
        }

        val positiveRadarText = textMeta.contains("radar") ||
            textMeta.contains("lombada") ||
            textMeta.contains("velocidade")

        // Exige sinal positivo real de radar de velocidade (evita nós genéricos de câmera sem limite cadastrado)
        return maxSpeed in 20..140 || hasSpeedEnforcement || positiveRadarText
    }

    private fun parseMaxSpeedKmh(raw: String?): Int {
        if (raw.isNullOrBlank()) return 0
        val lower = raw.trim().lowercase(Locale.ROOT)
        val match = Regex("""(\d{2,3})""").find(lower) ?: return 0
        val num = match.groupValues[1].toIntOrNull() ?: return 0
        val kmh = if (lower.contains("mph")) (num * 1.60934).roundToInt() else num
        return if (kmh in 20..140) kmh else 0
    }

    private fun parseDirectionDeg(raw: String?): Float? {
        if (raw.isNullOrBlank()) return null
        val s = raw.trim().uppercase(Locale.ROOT)
        s.toFloatOrNull()?.let { return normalizeDeg(it) }
        return when (s) {
            "N", "NORTH" -> 0f
            "NNE" -> 22.5f
            "NE" -> 45f
            "ENE" -> 67.5f
            "E", "EAST" -> 90f
            "ESE" -> 112.5f
            "SE" -> 135f
            "SSE" -> 157.5f
            "S", "SOUTH" -> 180f
            "SSW" -> 202.5f
            "SW" -> 225f
            "WSW" -> 247.5f
            "W", "WEST" -> 270f
            "WNW" -> 292.5f
            "NW" -> 315f
            "NNW" -> 337.5f
            else -> null
        }
    }

    private fun rebuildSpatialIndexLocked() {
        val ignored = ignoredIds
        val confirmed = confirmedIds
        val strictLegacyStrip = activeFilterVersion < CURRENT_FILTER_VERSION
        val overrides = speedOverrides
        val map = HashMap<Long, MutableList<SpeedRadar>>()
        fun insertAll(list: List<SpeedRadar>) {
            for (raw in list) {
                if (raw.id in ignored) continue
                val overriddenSpeed = overrides[raw.id]
                val r = if (overriddenSpeed != null && overriddenSpeed > 0) {
                    raw.copy(maxSpeedKmh = overriddenSpeed)
                } else {
                    raw
                }
                // Cache antigo (antes do filtro v2): oculta câmeras genéricas sem limite de velocidade cadastrado
                if (strictLegacyStrip && r.source == "osm" && r.maxSpeedKmh <= 0 && r.id !in confirmed) {
                    continue
                }
                val key = cellKey(floor(r.lat * 100.0).toInt(), floor(r.lon * 100.0).toInt())
                map.getOrPut(key) { mutableListOf() }.add(r)
            }
        }
        insertAll(osmRadars)
        insertAll(customRadars)
        gridIndex = map
    }

    private fun cellKey(latCell: Int, lonCell: Int): Long {
        return (latCell.toLong() shl 32) xor (lonCell.toLong() and 0xFFFFFFFFL)
    }

    private fun normalizeDeg(deg: Float): Float {
        val m = deg % 360f
        return if (m < 0f) m + 360f else m
    }

    private fun angleDiffDeg(a: Float, b: Float): Float {
        var diff = abs(normalizeDeg(a) - normalizeDeg(b))
        if (diff > 180f) diff = 360f - diff
        return diff
    }

    private fun loadOsmCache(context: Context): List<SpeedRadar> {
        return try {
            val file = File(context.filesDir, CACHE_FILE_NAME)
            if (!file.exists()) return emptyList()
            parseCompactArray(file.readText(Charsets.UTF_8), defaultSource = "osm")
        } catch (_: Throwable) {
            emptyList()
        }
    }

    private fun saveOsmCache(context: Context, list: List<SpeedRadar>) {
        try {
            val file = File(context.filesDir, CACHE_FILE_NAME)
            file.writeText(encodeCompactArray(list), Charsets.UTF_8)
        } catch (_: Throwable) {
        }
    }

    private fun loadCustomRadars(context: Context): List<SpeedRadar> {
        return try {
            val raw = context.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
                .getString(KEY_CUSTOM_RADARS, null) ?: return emptyList()
            parseCompactArray(raw, defaultSource = "custom")
        } catch (_: Throwable) {
            emptyList()
        }
    }

    private fun saveCustomRadars(context: Context, list: List<SpeedRadar>) {
        try {
            context.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
                .edit()
                .putString(KEY_CUSTOM_RADARS, encodeCompactArray(list))
                .apply()
        } catch (_: Throwable) {
        }
    }

    private fun loadIgnoredIds(context: Context): Set<String> {
        return try {
            context.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
                .getStringSet(KEY_IGNORED_IDS, emptySet())
                ?.toSet()
                ?: emptySet()
        } catch (_: Throwable) {
            emptySet()
        }
    }

    private fun loadConfirmedIds(context: Context): Set<String> {
        return try {
            context.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
                .getStringSet(KEY_CONFIRMED_IDS, emptySet())
                ?.toSet()
                ?: emptySet()
        } catch (_: Throwable) {
            emptySet()
        }
    }

    private fun loadCountMap(context: Context, key: String): Map<String, Int> {
        return try {
            val raw = context.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
                .getString(key, null) ?: return emptyMap()
            val obj = JSONObject(raw)
            val out = HashMap<String, Int>(obj.length())
            val keys = obj.keys()
            while (keys.hasNext()) {
                val k = keys.next()
                val v = obj.optInt(k, 0)
                if (k.isNotBlank() && v > 0) out[k] = v
            }
            out
        } catch (_: Throwable) {
            emptyMap()
        }
    }

    private fun encodeCountMap(map: Map<String, Int>): String {
        val obj = JSONObject()
        for ((k, v) in map) {
            if (k.isNotBlank() && v > 0) {
                obj.put(k, v)
            }
        }
        return obj.toString()
    }

    private fun encodeCompactArray(list: List<SpeedRadar>): String {
        val arr = JSONArray()
        for (r in list) {
            arr.put(
                JSONObject().apply {
                    put("id", r.id)
                    put("lat", r.lat)
                    put("lon", r.lon)
                    if (r.maxSpeedKmh > 0) put("spd", r.maxSpeedKmh)
                    r.bearingDeg?.let { put("dir", it.toDouble()) }
                    if (r.source != "osm") put("src", r.source)
                }
            )
        }
        return arr.toString()
    }

    private fun parseCompactArray(raw: String, defaultSource: String): List<SpeedRadar> {
        val arr = JSONArray(raw)
        val out = ArrayList<SpeedRadar>(arr.length())
        for (i in 0 until arr.length()) {
            val obj = arr.optJSONObject(i) ?: continue
            val id = obj.optString("id", "").trim()
            if (id.isEmpty()) continue
            val lat = obj.optDouble("lat", Double.NaN)
            val lon = obj.optDouble("lon", Double.NaN)
            if (lat.isNaN() || lon.isNaN()) continue
            val spd = obj.optInt("spd", 0).coerceIn(0, 140)
            val dir = if (obj.has("dir")) obj.optDouble("dir").toFloat() else null
            val src = obj.optString("src", defaultSource)
            out.add(SpeedRadar(id = id, lat = lat, lon = lon, maxSpeedKmh = spd, bearingDeg = dir, source = src))
        }
        return out
    }

    private fun notifyListener() {
        statusListener?.invoke()
    }
}
