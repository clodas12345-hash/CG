package com.rotalucro.app

import android.content.Context
import org.json.JSONArray
import org.json.JSONObject
import java.text.SimpleDateFormat
import java.util.Calendar
import java.util.Date
import java.util.Locale
import kotlin.math.abs
import kotlin.math.cos
import kotlin.math.roundToInt
import kotlin.math.sqrt

enum class RideVerdict {
    GREEN,
    YELLOW,
    RED
}

enum class ClickerMode {
    TAP,
    SWIPE_DOWN,
    ALTERNATE
}

enum class ClickerStepType {
    TAP,
    SWIPE
}

data class ClickerStep(
    val id: Int,
    val type: ClickerStepType,
    val startXRatio: Float,
    val startYRatio: Float,
    val endXRatio: Float = startXRatio,
    val endYRatio: Float = (startYRatio + 0.36f).coerceAtMost(0.88f),
    val delayMs: Long = 300L,
    val durationMs: Long = 450L
)

fun defaultClickerSteps(): List<ClickerStep> = listOf(
    ClickerStep(
        id = 1,
        type = ClickerStepType.SWIPE,
        startXRatio = 0.46f,
        startYRatio = 0.14f,
        endXRatio = 0.46f,
        endYRatio = 0.54f,
        delayMs = 300L,
        durationMs = 450L
    )
)

enum class PopupPosition {
    LEFT,
    CENTER,
    RIGHT
}

data class SpeedRadar(
    val id: String,
    val lat: Double,
    val lon: Double,
    val maxSpeedKmh: Int = 0,
    val bearingDeg: Float? = null,
    val source: String = "osm"
)

data class DriverSettings(
    val minPerKmGreen: Double = 2.0,
    val minPerKmYellow: Double = 1.5,
    val minPerHourGreen: Double = 45.0,
    val minPerHourYellow: Double = 32.0,
    val costPerKm: Double = 0.65,
    val fuelPricePerLiter: Double = 5.89,
    val consumptionKmPerLiter: Double = 11.5,
    val maintenancePerKm: Double = 0.14,
    val vehicleType: String = VEHICLE_COMBUSTION, // "combustion" | "hybrid" | "electric"
    val hybridConsumptionKmPerLiter: Double = 18.5,
    val hybridMaintenancePerKm: Double = 0.11,
    val hybridElectricSharePct: Int = 0, // 0 = HEV auto-recarregável, 1..100 = PHEV plug-in
    val electricityPricePerKwh: Double = 0.85,
    val electricEfficiencyKmPerKwh: Double = 6.8,
    val electricMaintenancePerKm: Double = 0.07,
    val clickerEnabled: Boolean = false,
    val clickerTargetPackage: String = PACKAGE_INDRIVE,
    val clickerMode: ClickerMode = ClickerMode.ALTERNATE,
    val intervalSec: Int = 3,
    val pauseOnRideSec: Int = 10,
    val clickerPauseOnTouchSec: Int = 10,
    val tapXRatio: Float = 0.50f,
    val tapYRatio: Float = 0.58f,
    val popupPosition: PopupPosition = PopupPosition.LEFT,
    val voiceReadEnabled: Boolean = true,
    val pushHeadsUpEnabled: Boolean = false,
    val readUberEnabled: Boolean = true,
    val read99Enabled: Boolean = true,
    val readInDriveEnabled: Boolean = true,
    val evaluateOn: String = "gross", // "gross" | "net"
    val clickerSteps: List<ClickerStep> = defaultClickerSteps(),
    val clickerTapDurationMs: Long = 1000L,
    val clickerSwipeDurationMs: Long = 1000L,
    val clickerStepDelayMs: Long = 1000L,
    val clickerLoopDelayMs: Long = 2000L,
    val clickerStopMode: String = "infinite", // "infinite" | "cycles"
    val clickerMaxCycles: Int = 50,
    val autoAcceptEnabled: Boolean = false,
    val autoAcceptMinPerKm: Double = 2.50,
    val autoAcceptMinPerHour: Double = 60.0,
    val autoAcceptMinFare: Double = 15.0,
    val autoAcceptMinRating: Double = 4.70,
    val autoAcceptRequireRegion: Boolean = true,
    val autoAcceptRegionMode: String = "either", // "origin" | "dest" | "either" | "both"
    val autoAcceptUber: Boolean = true,
    val autoAccept99: Boolean = true,
    val autoAcceptInDrive: Boolean = true,
    val autoAcceptScheduleEnabled: Boolean = false,
    val autoAcceptStartHour: Int = 18,
    val autoAcceptStartMinute: Int = 0,
    val autoAcceptEndHour: Int = 22,
    val autoAcceptEndMinute: Int = 0,
    val autoAcceptScheduleRegionOnly: Boolean = false,
    val preferredHexGridMode: String = "auto", // "auto" | "a" | "b" | "z" | "c" | "d" | "e"
    val preferredHexKeys: Set<String> = emptySet(),
    val riskAreaAlertEnabled: Boolean = true,
    val riskAlertMode: String = "either", // "either" | "origin" | "dest"
    val riskHexGridMode: String = "auto", // "auto" | "a" | "b" | "z" | "c" | "d" | "e"
    val riskHexKeys: Set<String> = emptySet(),
    val floatingBarKeepOpen: Boolean = false,
    val floatingBarKeepPlaying: Boolean = false,
    val voiceGender: String = "female", // "female" | "male"
    val voiceName: String = "",         // exact Android TTS Voice.name ("" = auto)
    val voiceStyle: String = "padrao",  // "padrao" | "animado" | "parceiro" | "executivo" | "curto" | "locutor"
    val voicePitchPct: Int = 100,       // 70..130 (100 = normal)
    val voiceVolumeBoost: Float = 1.5f,  // 1.5f = +50% volume
    val radarAlertEnabled: Boolean = false,
    val radarAlertDistanceMeters: Int = 400,
    val radarPopupEnabled: Boolean = true,
    val radarVoiceEnabled: Boolean = true,
    val radarOnlyAboveLimit: Boolean = false,
    val radarUpdateReminderEnabled: Boolean = true,
    val radarOverLimitBeepEnabled: Boolean = true,
    val radarBadgeXRatio: Float = 0.50f,
    val radarBadgeYRatio: Float = 0.08f,
    val rodizioAlertEnabled: Boolean = false,
    val rodizioPlateLastDigit: Int = 1,
    val rodizioVoiceIntervalMin: Int = 30, // 0=sempre, -1=1x/dia, 15/30/60/120 min
    val autoAcceptBlockStops: Boolean = false,
    val autoAcceptBlockCash: Boolean = false,
    val autoAcceptBlockOutOfSp: Boolean = false,
    val maxTripDistanceKm: Double = 0.0,
    val maxTripTimeMin: Int = 0,
    val autoAcceptBlockLongTrip: Boolean = false,
    val speedometerEnabled: Boolean = false,
    val speedometerXRatio: Float = 0.08f,
    val speedometerYRatio: Float = 0.22f,
    val popupNightMode: String = "auto", // "auto" | "on" | "off"
    val goingHomeEnabled: Boolean = false,
    val goingHomeAddress: String = "",
    val goingHomeLat: Double = 0.0,
    val goingHomeLng: Double = 0.0,
    val goingHomeVoiceEnabled: Boolean = true,
    val goingHomeAutoAccept: Boolean = false,
    val goingHomeMinApproachKm: Double = 1.0
) {
    fun hasAnyBackgroundAutomation(): Boolean =
        clickerEnabled || floatingBarKeepOpen || floatingBarKeepPlaying || autoAcceptEnabled || autoAcceptScheduleEnabled || radarAlertEnabled || speedometerEnabled || (goingHomeEnabled && goingHomeAutoAccept)

    companion object {
        const val VEHICLE_COMBUSTION = "combustion"
        const val VEHICLE_HYBRID = "hybrid"
        const val VEHICLE_ELECTRIC = "electric"

        const val PACKAGE_UBER = "com.ubercab.driver"
        const val PACKAGE_99 = "com.app99.driver"
        const val PACKAGE_99_LEGACY = "com.taxis99.driver"
        const val PACKAGE_99_DIDI = "com.didiglobal.driver"
        const val PACKAGE_INDRIVE = "sinet.startup.inDriver"

        val PACKAGES_99 = setOf(
            PACKAGE_99,
            PACKAGE_99_LEGACY,
            PACKAGE_99_DIDI,
            "com.app99",
            "com.taxis99",
            "com.app99.motorista",
            "com.taxis99.motorista",
            "com.ninetynine.driver",
            "com.nineninetaxis.driver",
            "com.didi.global.driver",
            "com.didi.brazil.driver",
            "com.didi.brazil.driver.app",
            "com.didi.driver",
            "com.didichuxing.driver",
            "com.nine9.driver",
            "com.sdu.didi.gsui",
            "com.xiaojukeji.didi.global.driver",
            "com.xiaojukeji.didi.brazil.driver"
        )

        private fun isIgnoredSystemOrSelfPackage(lowerPkg: String): Boolean {
            return lowerPkg.isBlank() ||
                lowerPkg.contains("rotalucro") ||
                lowerPkg.startsWith("com.android.") ||
                lowerPkg == "android" ||
                lowerPkg.startsWith("com.google.android.") ||
                lowerPkg.startsWith("com.samsung.android.")
        }

        fun isUberPackage(pkg: String): Boolean {
            val p = pkg.lowercase(Locale.ROOT).trim()
            if (isIgnoredSystemOrSelfPackage(p)) return false
            return p == PACKAGE_UBER || p.contains("ubercab")
        }

        fun is99Package(pkg: String): Boolean {
            val p = pkg.lowercase(Locale.ROOT).trim()
            if (isIgnoredSystemOrSelfPackage(p)) return false
            return p in PACKAGES_99 ||
                p.contains("taxis99") ||
                p.contains("app99") ||
                p.contains("didiglobal") ||
                p.contains("didichuxing") ||
                p.contains("sdu.didi") ||
                p.contains("xiaojukeji") ||
                p.contains("nine9") ||
                p.contains("ninenine") ||
                p.contains("ninetynine") ||
                p.contains("99motorista") ||
                p.contains("motorista99") ||
                p.contains("driver99") ||
                p.contains("99pop") ||
                (p.contains("didi") && (p.contains("driver") || p.contains("motorista") || p.contains("taxi") || p.contains("gsui") || p.contains("brazil"))) ||
                Regex("(?:^|[._\\-])99(?:$|[._\\-]|driver|motorista|taxi|app|pop)").containsMatchIn(p)
        }

        fun isInDrivePackage(pkg: String): Boolean {
            val p = pkg.lowercase(Locale.ROOT).trim()
            if (isIgnoredSystemOrSelfPackage(p)) return false
            return p == PACKAGE_INDRIVE.lowercase(Locale.ROOT) ||
                p.contains("indriver") ||
                p.contains("indrive")
        }

        fun isMonitoredPackage(pkg: String): Boolean {
            return isUberPackage(pkg) || is99Package(pkg) || isInDrivePackage(pkg)
        }

        private val BANKING_EXACT_OR_SUBSTRING_MARKERS = listOf(
            "com.nu.production", "nubank",
            "com.itau", "br.com.itau", "itaucard", "credicard",
            "com.bradesco", "br.com.bradesco", "br.com.next", "com.next",
            "santander", "br.com.bb.", "bb.android",
            "gabba.caixa", "br.gov.caixa", "com.caixa",
            "intermedium", "c6bank", "picpay",
            "mercadopago", "mercadolibre",
            "pagseguro", "pagbank", "uol.ps.myaccount",
            "br.com.neon", "com.neon",
            "btgpactual", "xpinc", "com.xpi", "ricoinvestimentos",
            "sicredi", "sicoob", "safra", "banrisul",
            "bancooriginal", "bancopan", "bmg", "willbank", "digio",
            "stone", "infinitepay", "recargapay", "celcoin", "sofisa", "daycoval",
            "walletnfcrel", "samsung.android.spay", "meugovbr",
            "paypal", "wise", "revolut", "nomad", "binance", "coinbase"
        )

        fun isBankingOrSensitivePackage(pkg: String?): Boolean {
            val p = pkg?.lowercase(Locale.ROOT)?.trim() ?: return false
            if (p.isEmpty() || p.contains("rotalucro") || isMonitoredPackage(p)) return false
            if (p == "android" || p == "com.android.systemui" || p.startsWith("com.android.launcher")) return false
            if (BANKING_EXACT_OR_SUBSTRING_MARKERS.any { p.contains(it) }) return true
            return p.contains("bank") ||
                p.contains("banco") ||
                p.contains("financ") ||
                p.contains("invest") ||
                p.contains("wallet") ||
                p.contains("carteira") ||
                p.contains(".pix")
        }

        fun appSlotKey(pkg: String): String = when {
            isUberPackage(pkg) -> PACKAGE_UBER
            is99Package(pkg) -> PACKAGE_99
            isInDrivePackage(pkg) -> PACKAGE_INDRIVE
            else -> pkg
        }

        fun appNameFromPackage(pkg: String): String = when {
            isUberPackage(pkg) -> "Uber"
            is99Package(pkg) -> "99"
            isInDrivePackage(pkg) -> "InDrive"
            else -> "Outro"
        }
    }
}

object ClickCertoDiagLog {
    private const val MAX_LINES = 400
    private val lock = Any()
    private val entries = ArrayDeque<String>(MAX_LINES + 2)
    private val throttles = HashMap<String, Long>()

    fun log(tag: String, message: String) {
        val nowMs = System.currentTimeMillis()
        val timeFmt = try {
            SimpleDateFormat("HH:mm:ss", Locale.getDefault()).format(Date(nowMs))
        } catch (_: Throwable) {
            "--:--:--"
        }
        val line = "$timeFmt [$tag] $message"
        try {
            android.util.Log.i("ClickCerto99", line)
        } catch (_: Throwable) {
        }
        synchronized(lock) {
            if (entries.size >= MAX_LINES) {
                entries.removeFirst()
            }
            entries.addLast(line)
        }
    }

    fun logThrottled(key: String, tag: String, message: String, minIntervalMs: Long = 2_500L) {
        val now = System.currentTimeMillis()
        synchronized(lock) {
            val prev = throttles[key] ?: 0L
            if ((now - prev) < minIntervalMs) return
            throttles[key] = now
        }
        log(tag, message)
    }

    fun snapshotText(): String {
        synchronized(lock) {
            if (entries.isEmpty()) {
                return "Nenhum evento registrado ainda nesta sessão.\nAbra a 99, Uber ou InDrive para acompanhar eventos, janelas e gestos."
            }
            return entries.joinToString("\n")
        }
    }

    fun clear() {
        synchronized(lock) {
            entries.clear()
            throttles.clear()
        }
    }
}

data class RideOffer(
    val id: String,
    val packageName: String,
    val appName: String,
    val fareBRL: Double,
    val pickupDistanceKm: Double,
    val pickupTimeMin: Int,
    val tripDistanceKm: Double,
    val tripTimeMin: Int,
    val originAddress: String,
    val destinationAddress: String,
    val originRegion: String,
    val passengerRating: String,
    val timestamp: Long,
    val category: String = "Padrão",
    val originLat: Double? = null,
    val originLng: Double? = null,
    val metricsEstimated: Boolean = false,
    val hasIntermediateStop: Boolean = false,
    val isCashPayment: Boolean = false,
    val hasToll: Boolean = false,
    val isIntermunicipal: Boolean = false,
    val intermunicipalCity: String = "",
    val stopAddresses: List<String> = emptyList(),
    val preferBottomPopup: Boolean = false
)

data class RideCalculation(
    val totalDistanceKm: Double,
    val totalTimeMin: Int,
    val grossPerKm: Double,
    val grossPerHour: Double,
    val grossPerMin: Double,
    val netProfitBRL: Double,
    val verdict: RideVerdict,
    val verdictLabel: String,
    val netPerKm: Double = 0.0,
    val netPerHour: Double = 0.0
)

data class SavedRideCard(
    val offer: RideOffer,
    val calc: RideCalculation,
    val decision: String, // "DETECTED", "ACCEPTED", "REJECTED"
    val autoAccepted: Boolean = false,
    val autoAcceptReason: String = ""
)

object RideCalculator {
    fun normalizeVehicleType(raw: String?): String = when (raw?.trim()?.lowercase(Locale.ROOT)) {
        DriverSettings.VEHICLE_HYBRID, "hibrido", "híbrido" -> DriverSettings.VEHICLE_HYBRID
        DriverSettings.VEHICLE_ELECTRIC, "eletrico", "elétrico", "bev", "ev" -> DriverSettings.VEHICLE_ELECTRIC
        else -> DriverSettings.VEHICLE_COMBUSTION
    }

    fun computeCostPerKm(
        fuelPricePerLiter: Double,
        consumptionKmPerLiter: Double,
        maintenancePerKm: Double
    ): Double {
        val safeCons = consumptionKmPerLiter.coerceAtLeast(0.1)
        val raw = (fuelPricePerLiter.coerceAtLeast(0.0) / safeCons) + maintenancePerKm.coerceAtLeast(0.0)
        return Math.round(raw * 100.0) / 100.0
    }

    fun vehicleEnergyCostPerKm(
        vehicleType: String,
        fuelPricePerLiter: Double,
        consumptionKmPerLiter: Double,
        hybridConsumptionKmPerLiter: Double = 18.5,
        hybridElectricSharePct: Int = 0,
        electricityPricePerKwh: Double = 0.85,
        electricEfficiencyKmPerKwh: Double = 6.8
    ): Double {
        val safeFuel = fuelPricePerLiter.coerceAtLeast(0.0)
        val safeKwhPrice = electricityPricePerKwh.coerceAtLeast(0.0)
        val safeElecEff = electricEfficiencyKmPerKwh.coerceAtLeast(0.5)
        return when (normalizeVehicleType(vehicleType)) {
            DriverSettings.VEHICLE_ELECTRIC -> safeKwhPrice / safeElecEff
            DriverSettings.VEHICLE_HYBRID -> {
                val safeHybridKmL = hybridConsumptionKmPerLiter.coerceAtLeast(0.5)
                val fuelPerKm = safeFuel / safeHybridKmL
                val elecPerKm = safeKwhPrice / safeElecEff
                val share = hybridElectricSharePct.coerceIn(0, 100) / 100.0
                (share * elecPerKm) + ((1.0 - share) * fuelPerKm)
            }
            else -> safeFuel / consumptionKmPerLiter.coerceAtLeast(0.5)
        }
    }

    fun computeVehicleCostPerKm(
        vehicleType: String,
        fuelPricePerLiter: Double,
        consumptionKmPerLiter: Double,
        maintenancePerKm: Double,
        hybridConsumptionKmPerLiter: Double = 18.5,
        hybridMaintenancePerKm: Double = 0.11,
        hybridElectricSharePct: Int = 0,
        electricityPricePerKwh: Double = 0.85,
        electricEfficiencyKmPerKwh: Double = 6.8,
        electricMaintenancePerKm: Double = 0.07
    ): Double {
        val energyKm = vehicleEnergyCostPerKm(
            vehicleType = vehicleType,
            fuelPricePerLiter = fuelPricePerLiter,
            consumptionKmPerLiter = consumptionKmPerLiter,
            hybridConsumptionKmPerLiter = hybridConsumptionKmPerLiter,
            hybridElectricSharePct = hybridElectricSharePct,
            electricityPricePerKwh = electricityPricePerKwh,
            electricEfficiencyKmPerKwh = electricEfficiencyKmPerKwh
        )
        val maint = when (normalizeVehicleType(vehicleType)) {
            DriverSettings.VEHICLE_ELECTRIC -> electricMaintenancePerKm.coerceAtLeast(0.0)
            DriverSettings.VEHICLE_HYBRID -> hybridMaintenancePerKm.coerceAtLeast(0.0)
            else -> maintenancePerKm.coerceAtLeast(0.0)
        }
        return Math.round((energyKm + maint) * 100.0) / 100.0
    }

    fun computeVehicleCostPerKm(settings: DriverSettings): Double = computeVehicleCostPerKm(
        vehicleType = settings.vehicleType,
        fuelPricePerLiter = settings.fuelPricePerLiter,
        consumptionKmPerLiter = settings.consumptionKmPerLiter,
        maintenancePerKm = settings.maintenancePerKm,
        hybridConsumptionKmPerLiter = settings.hybridConsumptionKmPerLiter,
        hybridMaintenancePerKm = settings.hybridMaintenancePerKm,
        hybridElectricSharePct = settings.hybridElectricSharePct,
        electricityPricePerKwh = settings.electricityPricePerKwh,
        electricEfficiencyKmPerKwh = settings.electricEfficiencyKmPerKwh,
        electricMaintenancePerKm = settings.electricMaintenancePerKm
    )

    fun calculate(offer: RideOffer, settings: DriverSettings): RideCalculation {
        val totalDist = (offer.pickupDistanceKm + offer.tripDistanceKm).coerceAtLeast(0.1)
        val totalMin = (offer.pickupTimeMin + offer.tripTimeMin).coerceAtLeast(1)
        val perKm = offer.fareBRL / totalDist
        val perHour = (offer.fareBRL / totalMin) * 60.0
        val perMin = offer.fareBRL / totalMin
        val netProfit = offer.fareBRL - (totalDist * settings.costPerKm)
        val netPerKm = netProfit / totalDist
        val netPerHour = (netProfit / totalMin) * 60.0

        val refPerKm = if (settings.evaluateOn == "net") netPerKm else perKm
        val refPerHour = if (settings.evaluateOn == "net") netPerHour else perHour

        val yellowKm = minOf(settings.minPerKmYellow, settings.minPerKmGreen)
        val yellowHour = minOf(settings.minPerHourYellow, settings.minPerHourGreen)

        val verdict = when {
            refPerKm >= settings.minPerKmGreen && refPerHour >= settings.minPerHourGreen -> RideVerdict.GREEN
            refPerKm < yellowKm || refPerHour < yellowHour -> RideVerdict.RED
            else -> RideVerdict.YELLOW
        }

        val label = when (verdict) {
            RideVerdict.GREEN -> "Ótima · Aceitar"
            RideVerdict.YELLOW -> "Avaliar · Média"
            RideVerdict.RED -> "Ruim · Recusar"
        }

        return RideCalculation(
            totalDistanceKm = totalDist,
            totalTimeMin = totalMin,
            grossPerKm = perKm,
            grossPerHour = perHour,
            grossPerMin = perMin,
            netProfitBRL = netProfit,
            verdict = verdict,
            verdictLabel = label,
            netPerKm = netPerKm,
            netPerHour = netPerHour
        )
    }

    fun formatBRL(value: Double): String {
        return String.format(Locale("pt", "BR"), "R$ %,.2f", value)
    }

    fun extractRegion(address: String): String {
        if (address.isBlank()) return "Centro"
        val cleaned = address
            .replace(Regex(",\\s*Brasil\\s*$", RegexOption.IGNORE_CASE), "")
            .replace(Regex("\\s*\\([^)]*\\)\\s*$"), " ")
            .replace(Regex("\\s*-\\s*[A-Z]{2}\\s*$"), "")
            .replace(Regex("[()]+"), " ")
            .replace(Regex("\\s+"), " ")
            .trim()
        val stateCodes = setOf(
            "ac", "al", "ap", "am", "ba", "ce", "df", "es", "go", "ma", "mt", "ms",
            "mg", "pa", "pb", "pr", "pe", "pi", "rj", "rn", "rs", "ro", "rr", "sc",
            "sp", "se", "to"
        )
        fun isValidRegionPart(part: String): Boolean {
            val t = part.trim()
            if (t.length < 3) return false
            if (t.all { it.isDigit() || it == '-' || it == ' ' }) return false
            return t.lowercase(Locale.ROOT) !in stateCodes
        }

        val dotSplit = cleaned.split("·", " - ")
        if (dotSplit.size > 1) {
            val candidate = dotSplit.last().split(",").first().trim()
            if (isValidRegionPart(candidate)) return candidate.take(24)
        }
        val parts = cleaned.split(",").map { it.trim() }.filter { isValidRegionPart(it) }
        // Ex.: "Rua Manuel Leiroz, Cangaiba, São Paulo" -> "Cangaiba"
        // Ex.: "Estrada de Mogi das Cruzes, 151, Ponte Rasa, São Paulo" -> "Ponte Rasa"
        if (parts.size >= 3) {
            return parts[parts.size - 2].take(24)
        }
        if (parts.size == 2) {
            val p1 = parts[1]
            val lowerP1 = p1.lowercase(Locale.ROOT)
            if (lowerP1 != "são paulo" && lowerP1 != "sao paulo" && lowerP1 != "rio de janeiro" && lowerP1 != "belo horizonte") {
                return p1.take(24)
            }
        }
        return parts.firstOrNull()?.take(24)?.ifBlank { "Centro" } ?: "Centro"
    }

    data class SuggestedGoals(
        val weeklyGoalBRL: Double,
        val weeklyHours: Double,
        val weeklyKm: Double,
        val greenPerKm: Double,
        val redPerKm: Double,
        val greenPerHour: Double,
        val redPerHour: Double
    )

    fun suggestGoals(
        weeklyGoalBRL: Double,
        daysPerWeek: Int,
        hoursPerDay: Double,
        kmPerDay: Double
    ): SuggestedGoals {
        val safeGoal = weeklyGoalBRL.coerceAtLeast(100.0)
        val safeDays = daysPerWeek.coerceIn(1, 7)
        val safeHoursDay = hoursPerDay.coerceIn(1.0, 20.0)
        val safeKmDay = kmPerDay.coerceIn(10.0, 800.0)

        val weeklyHours = safeDays * safeHoursDay
        val weeklyKm = safeDays * safeKmDay

        val rawKm = safeGoal / weeklyKm
        val greenKm = Math.round(rawKm * 100.0) / 100.0
        val redKm = minOf(greenKm, Math.round(rawKm * 0.80 * 100.0) / 100.0)

        val rawHour = safeGoal / weeklyHours
        val greenHour = Math.ceil(rawHour)
        val redHour = minOf(greenHour, Math.floor(rawHour * 0.80).coerceAtLeast(1.0))

        return SuggestedGoals(
            weeklyGoalBRL = safeGoal,
            weeklyHours = weeklyHours,
            weeklyKm = weeklyKm,
            greenPerKm = greenKm,
            redPerKm = redKm,
            greenPerHour = greenHour,
            redPerHour = redHour
        )
    }
}

object RideStorage {
    private const val PREFS_NAME = "rotalucro_prefs"
    private const val KEY_SETTINGS = "driver_settings"
    private const val KEY_CARDS = "saved_ride_cards"
    private const val KEY_HEATMAP_ARCHIVE = "heatmap_ride_archive"

    fun loadSettings(context: Context): DriverSettings {
        val prefs = context.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
        val raw = prefs.getString(KEY_SETTINGS, null) ?: return DriverSettings()
        return try {
            val json = JSONObject(raw)
            val clickerMode = try {
                ClickerMode.valueOf(json.optString("clickerMode", ClickerMode.ALTERNATE.name))
            } catch (_: Exception) {
                ClickerMode.ALTERNATE
            }
            val popupPos = try {
                PopupPosition.valueOf(json.optString("popupPosition", PopupPosition.LEFT.name))
            } catch (_: Exception) {
                PopupPosition.LEFT
            }
            val vehicleType = RideCalculator.normalizeVehicleType(
                json.optString("vehicleType", DriverSettings.VEHICLE_COMBUSTION)
            )
            val fuelPrice = json.optDouble("fuelPricePerLiter", 5.89).coerceAtLeast(0.0)
            val consumption = json.optDouble("consumptionKmPerLiter", 11.5).coerceAtLeast(0.5)
            val maintenance = json.optDouble("maintenancePerKm", 0.14).coerceAtLeast(0.0)
            val hybridConsumption = json.optDouble("hybridConsumptionKmPerLiter", 18.5).coerceAtLeast(0.5)
            val hybridMaintenance = json.optDouble("hybridMaintenancePerKm", 0.11).coerceAtLeast(0.0)
            val hybridElectricShare = json.optInt("hybridElectricSharePct", 0).coerceIn(0, 100)
            val electricityPrice = json.optDouble("electricityPricePerKwh", 0.85).coerceAtLeast(0.0)
            val electricEfficiency = json.optDouble("electricEfficiencyKmPerKwh", 6.8).coerceAtLeast(0.5)
            val electricMaintenance = json.optDouble("electricMaintenancePerKm", 0.07).coerceAtLeast(0.0)
            val computedCost = RideCalculator.computeVehicleCostPerKm(
                vehicleType = vehicleType,
                fuelPricePerLiter = fuelPrice,
                consumptionKmPerLiter = consumption,
                maintenancePerKm = maintenance,
                hybridConsumptionKmPerLiter = hybridConsumption,
                hybridMaintenancePerKm = hybridMaintenance,
                hybridElectricSharePct = hybridElectricShare,
                electricityPricePerKwh = electricityPrice,
                electricEfficiencyKmPerKwh = electricEfficiency,
                electricMaintenancePerKm = electricMaintenance
            )
            val storedCost = if (json.has("fuelPricePerLiter") || json.has("vehicleType") || json.has("electricityPricePerKwh")) {
                computedCost
            } else {
                json.optDouble("costPerKm", computedCost)
            }
            DriverSettings(
                minPerKmGreen = json.optDouble("minPerKmGreen", 2.0),
                minPerKmYellow = json.optDouble("minPerKmYellow", 1.5),
                minPerHourGreen = json.optDouble("minPerHourGreen", 45.0),
                minPerHourYellow = json.optDouble("minPerHourYellow", 32.0),
                costPerKm = storedCost,
                fuelPricePerLiter = fuelPrice,
                consumptionKmPerLiter = consumption,
                maintenancePerKm = maintenance,
                vehicleType = vehicleType,
                hybridConsumptionKmPerLiter = hybridConsumption,
                hybridMaintenancePerKm = hybridMaintenance,
                hybridElectricSharePct = hybridElectricShare,
                electricityPricePerKwh = electricityPrice,
                electricEfficiencyKmPerKwh = electricEfficiency,
                electricMaintenancePerKm = electricMaintenance,
                clickerEnabled = json.optBoolean("clickerEnabled", false),
                clickerTargetPackage = json.optString("clickerTargetPackage", DriverSettings.PACKAGE_INDRIVE),
                clickerMode = clickerMode,
                intervalSec = json.optInt("intervalSec", 3),
                pauseOnRideSec = json.optInt("pauseOnRideSec", 10),
                clickerPauseOnTouchSec = json.optInt("clickerPauseOnTouchSec", 10).coerceIn(0, 120),
                tapXRatio = json.optDouble("tapXRatio", 0.50).toFloat(),
                tapYRatio = json.optDouble("tapYRatio", 0.58).toFloat(),
                popupPosition = popupPos,
                voiceReadEnabled = json.optBoolean("voiceReadEnabled", true),
                pushHeadsUpEnabled = false,
                readUberEnabled = json.optBoolean("readUberEnabled", true),
                read99Enabled = json.optBoolean("read99Enabled", true),
                readInDriveEnabled = json.optBoolean("readInDriveEnabled", true),
                evaluateOn = json.optString("evaluateOn", "gross").let {
                    if (it == "net") "net" else "gross"
                },
                clickerSteps = parseClickerSteps(json.optJSONArray("clickerSteps")),
                clickerTapDurationMs = json.optLong("clickerTapDurationMs", 1000L).let { if (it < 1000L) 1000L else it }.coerceIn(1000L, 10_000L),
                clickerSwipeDurationMs = json.optLong("clickerSwipeDurationMs", 1000L).let { if (it < 1000L) 1000L else it }.coerceIn(1000L, 10_000L),
                clickerStepDelayMs = json.optLong("clickerStepDelayMs", 1000L).let { if (it < 1000L) 1000L else it }.coerceIn(1000L, 30_000L),
                clickerLoopDelayMs = json.optLong("clickerLoopDelayMs", 2000L).let { if (it < 1000L) 2000L else it }.coerceIn(1000L, 60_000L),
                clickerStopMode = if (json.optString("clickerStopMode", "infinite") == "cycles") "cycles" else "infinite",
                clickerMaxCycles = json.optInt("clickerMaxCycles", 50).coerceIn(1, 9999),
                autoAcceptEnabled = json.optBoolean("autoAcceptEnabled", false),
                autoAcceptMinPerKm = json.optDouble("autoAcceptMinPerKm", 2.50).coerceIn(0.5, 25.0),
                autoAcceptMinPerHour = json.optDouble("autoAcceptMinPerHour", 60.0).coerceIn(10.0, 500.0),
                autoAcceptMinFare = json.optDouble("autoAcceptMinFare", 15.0).coerceIn(3.0, 500.0),
                autoAcceptMinRating = json.optDouble("autoAcceptMinRating", 4.70).coerceIn(3.0, 5.0),
                autoAcceptRequireRegion = json.optBoolean("autoAcceptRequireRegion", true),
                autoAcceptRegionMode = json.optString("autoAcceptRegionMode", "either").let {
                    if (it in setOf("origin", "dest", "either", "both")) it else "either"
                },
                autoAcceptUber = json.optBoolean("autoAcceptUber", true),
                autoAccept99 = json.optBoolean("autoAccept99", true),
                autoAcceptInDrive = json.optBoolean("autoAcceptInDrive", true),
                autoAcceptScheduleEnabled = json.optBoolean("autoAcceptScheduleEnabled", false),
                autoAcceptStartHour = json.optInt("autoAcceptStartHour", 18).coerceIn(0, 23),
                autoAcceptStartMinute = json.optInt("autoAcceptStartMinute", 0).coerceIn(0, 59),
                autoAcceptEndHour = json.optInt("autoAcceptEndHour", 22).coerceIn(0, 23),
                autoAcceptEndMinute = json.optInt("autoAcceptEndMinute", 0).coerceIn(0, 59),
                autoAcceptScheduleRegionOnly = json.optBoolean("autoAcceptScheduleRegionOnly", false),
                preferredHexGridMode = json.optString("preferredHexGridMode", "auto").let {
                    if (it in setOf("auto", "a", "b", "z", "c", "d", "e")) it else "auto"
                },
                preferredHexKeys = sanitizeSpHexKeys(parseStringSet(json.optJSONArray("preferredHexKeys"))),
                riskAreaAlertEnabled = json.optBoolean("riskAreaAlertEnabled", true),
                riskAlertMode = json.optString("riskAlertMode", "either").let {
                    if (it in setOf("either", "origin", "dest")) it else "either"
                },
                riskHexGridMode = json.optString("riskHexGridMode", "auto").let {
                    if (it in setOf("auto", "a", "b", "z", "c", "d", "e")) it else "auto"
                },
                riskHexKeys = sanitizeSpHexKeys(parseStringSet(json.optJSONArray("riskHexKeys"))),
                floatingBarKeepOpen = json.optBoolean("floatingBarKeepOpen", false),
                floatingBarKeepPlaying = json.optBoolean("floatingBarKeepPlaying", false),
                voiceGender = json.optString("voiceGender", "female").let { if (it == "male") "male" else "female" },
                voiceName = json.optString("voiceName", "").trim(),
                voiceStyle = json.optString("voiceStyle", "padrao").let {
                    if (it in setOf("padrao", "animado", "parceiro", "executivo", "curto", "locutor")) it else "padrao"
                },
                voicePitchPct = json.optInt("voicePitchPct", 100).coerceIn(70, 130),
                voiceVolumeBoost = json.optDouble("voiceVolumeBoost", 1.5).toFloat().coerceIn(0.5f, 3.0f),
                radarAlertEnabled = json.optBoolean("radarAlertEnabled", false),
                radarAlertDistanceMeters = json.optInt("radarAlertDistanceMeters", 400).coerceIn(200, 1000),
                radarPopupEnabled = json.optBoolean("radarPopupEnabled", true),
                radarVoiceEnabled = json.optBoolean("radarVoiceEnabled", true),
                radarOnlyAboveLimit = json.optBoolean("radarOnlyAboveLimit", false),
                radarUpdateReminderEnabled = json.optBoolean("radarUpdateReminderEnabled", true),
                radarOverLimitBeepEnabled = json.optBoolean("radarOverLimitBeepEnabled", true),
                radarBadgeXRatio = json.optDouble("radarBadgeXRatio", 0.50).toFloat().coerceIn(0.02f, 0.95f),
                radarBadgeYRatio = json.optDouble("radarBadgeYRatio", 0.08).toFloat().coerceIn(0.02f, 0.90f),
                rodizioAlertEnabled = json.optBoolean("rodizioAlertEnabled", false),
                rodizioPlateLastDigit = json.optInt("rodizioPlateLastDigit", 1).coerceIn(0, 9),
                rodizioVoiceIntervalMin = json.optInt("rodizioVoiceIntervalMin", 30).let { v ->
                    if (v in setOf(-1, 0, 15, 30, 60, 120)) v else 30
                },
                autoAcceptBlockStops = json.optBoolean("autoAcceptBlockStops", false),
                autoAcceptBlockCash = json.optBoolean("autoAcceptBlockCash", false),
                autoAcceptBlockOutOfSp = json.optBoolean("autoAcceptBlockOutOfSp", false),
                maxTripDistanceKm = json.optDouble("maxTripDistanceKm", 0.0).coerceIn(0.0, 200.0),
                maxTripTimeMin = json.optInt("maxTripTimeMin", 0).coerceIn(0, 300),
                autoAcceptBlockLongTrip = json.optBoolean("autoAcceptBlockLongTrip", false),
                speedometerEnabled = json.optBoolean("speedometerEnabled", false),
                speedometerXRatio = json.optDouble("speedometerXRatio", 0.08).toFloat().coerceIn(0.01f, 0.98f),
                speedometerYRatio = json.optDouble("speedometerYRatio", 0.22).toFloat().coerceIn(0.02f, 0.95f),
                popupNightMode = json.optString("popupNightMode", "auto").let {
                    if (it in setOf("auto", "on", "off")) it else "auto"
                },
                goingHomeEnabled = json.optBoolean("goingHomeEnabled", false),
                goingHomeAddress = json.optString("goingHomeAddress", "").trim(),
                goingHomeLat = json.optDouble("goingHomeLat", 0.0).let { if (it.isFinite()) it else 0.0 },
                goingHomeLng = json.optDouble("goingHomeLng", 0.0).let { if (it.isFinite()) it else 0.0 },
                goingHomeVoiceEnabled = json.optBoolean("goingHomeVoiceEnabled", true),
                goingHomeAutoAccept = json.optBoolean("goingHomeAutoAccept", false),
                goingHomeMinApproachKm = json.optDouble("goingHomeMinApproachKm", 1.0).coerceIn(0.3, 15.0)
            )
        } catch (_: Exception) {
            DriverSettings()
        }
    }

    private fun parseStringSet(arr: JSONArray?): Set<String> {
        if (arr == null || arr.length() == 0) return emptySet()
        val out = LinkedHashSet<String>()
        val limit = minOf(arr.length(), 4000)
        for (i in 0 until limit) {
            val v = arr.optString(i, "").trim()
            if (v.isNotEmpty()) out.add(v)
        }
        return out
    }

    private fun parseClickerSteps(arr: JSONArray?): List<ClickerStep> {
        if (arr == null || arr.length() == 0) return defaultClickerSteps()
        val list = mutableListOf<ClickerStep>()
        for (i in 0 until arr.length()) {
            val obj = arr.optJSONObject(i) ?: continue
            val type = try {
                ClickerStepType.valueOf(obj.optString("type", ClickerStepType.SWIPE.name))
            } catch (_: Exception) {
                ClickerStepType.SWIPE
            }
            val startX = obj.optDouble("startXRatio", 0.46).toFloat().coerceIn(0.05f, 0.95f)
            val startY = obj.optDouble("startYRatio", 0.14).toFloat().coerceIn(0.08f, 0.90f)
            val endX = obj.optDouble("endXRatio", startX.toDouble()).toFloat().coerceIn(0.05f, 0.95f)
            val endY = obj.optDouble("endYRatio", 0.54).toFloat().coerceIn(0.08f, 0.92f)
            list.add(
                ClickerStep(
                    id = obj.optInt("id", i + 1),
                    type = type,
                    startXRatio = startX,
                    startYRatio = startY,
                    endXRatio = endX,
                    endYRatio = endY,
                    delayMs = obj.optLong("delayMs", 300L).coerceIn(50L, 10_000L),
                    durationMs = obj.optLong("durationMs", if (type == ClickerStepType.TAP) 60L else 450L).coerceIn(20L, 3000L)
                )
            )
        }
        return if (list.isEmpty()) defaultClickerSteps() else list
    }

    fun saveSettings(context: Context, settings: DriverSettings) {
        val json = JSONObject().apply {
            put("minPerKmGreen", settings.minPerKmGreen)
            put("minPerKmYellow", settings.minPerKmYellow)
            put("minPerHourGreen", settings.minPerHourGreen)
            put("minPerHourYellow", settings.minPerHourYellow)
            put("costPerKm", RideCalculator.computeVehicleCostPerKm(settings))
            put("fuelPricePerLiter", settings.fuelPricePerLiter)
            put("consumptionKmPerLiter", settings.consumptionKmPerLiter)
            put("maintenancePerKm", settings.maintenancePerKm)
            put("vehicleType", RideCalculator.normalizeVehicleType(settings.vehicleType))
            put("hybridConsumptionKmPerLiter", settings.hybridConsumptionKmPerLiter)
            put("hybridMaintenancePerKm", settings.hybridMaintenancePerKm)
            put("hybridElectricSharePct", settings.hybridElectricSharePct.coerceIn(0, 100))
            put("electricityPricePerKwh", settings.electricityPricePerKwh)
            put("electricEfficiencyKmPerKwh", settings.electricEfficiencyKmPerKwh)
            put("electricMaintenancePerKm", settings.electricMaintenancePerKm)
            put("clickerEnabled", settings.clickerEnabled)
            put("clickerTargetPackage", settings.clickerTargetPackage)
            put("clickerMode", settings.clickerMode.name)
            put("intervalSec", settings.intervalSec)
            put("pauseOnRideSec", settings.pauseOnRideSec)
            put("clickerPauseOnTouchSec", settings.clickerPauseOnTouchSec.coerceIn(0, 120))
            put("tapXRatio", settings.tapXRatio.toDouble())
            put("tapYRatio", settings.tapYRatio.toDouble())
            put("popupPosition", settings.popupPosition.name)
            put("voiceReadEnabled", settings.voiceReadEnabled)
            put("pushHeadsUpEnabled", settings.pushHeadsUpEnabled)
            put("readUberEnabled", settings.readUberEnabled)
            put("read99Enabled", settings.read99Enabled)
            put("readInDriveEnabled", settings.readInDriveEnabled)
            put("evaluateOn", if (settings.evaluateOn == "net") "net" else "gross")
            put("clickerTapDurationMs", settings.clickerTapDurationMs.coerceIn(1000L, 10_000L))
            put("clickerSwipeDurationMs", settings.clickerSwipeDurationMs.coerceIn(1000L, 10_000L))
            put("clickerStepDelayMs", settings.clickerStepDelayMs.coerceIn(1000L, 30_000L))
            put("clickerLoopDelayMs", settings.clickerLoopDelayMs.coerceIn(1000L, 60_000L))
            put("clickerStopMode", if (settings.clickerStopMode == "cycles") "cycles" else "infinite")
            put("clickerMaxCycles", settings.clickerMaxCycles.coerceIn(1, 9999))
            put("autoAcceptEnabled", settings.autoAcceptEnabled)
            put("autoAcceptMinPerKm", settings.autoAcceptMinPerKm)
            put("autoAcceptMinPerHour", settings.autoAcceptMinPerHour)
            put("autoAcceptMinFare", settings.autoAcceptMinFare)
            put("autoAcceptMinRating", settings.autoAcceptMinRating)
            put("autoAcceptRequireRegion", settings.autoAcceptRequireRegion)
            put("autoAcceptRegionMode", settings.autoAcceptRegionMode)
            put("autoAcceptUber", settings.autoAcceptUber)
            put("autoAccept99", settings.autoAccept99)
            put("autoAcceptInDrive", settings.autoAcceptInDrive)
            put("autoAcceptScheduleEnabled", settings.autoAcceptScheduleEnabled)
            put("autoAcceptStartHour", settings.autoAcceptStartHour.coerceIn(0, 23))
            put("autoAcceptStartMinute", settings.autoAcceptStartMinute.coerceIn(0, 59))
            put("autoAcceptEndHour", settings.autoAcceptEndHour.coerceIn(0, 23))
            put("autoAcceptEndMinute", settings.autoAcceptEndMinute.coerceIn(0, 59))
            put("autoAcceptScheduleRegionOnly", settings.autoAcceptScheduleRegionOnly)
            put("preferredHexGridMode", if (settings.preferredHexGridMode in setOf("auto", "a", "b", "z", "c", "d", "e")) settings.preferredHexGridMode else "auto")
            put("floatingBarKeepOpen", settings.floatingBarKeepOpen)
            put("floatingBarKeepPlaying", settings.floatingBarKeepPlaying)
            put("voiceGender", if (settings.voiceGender == "male") "male" else "female")
            put("voiceName", settings.voiceName.trim())
            put("voiceStyle", if (settings.voiceStyle in setOf("padrao", "animado", "parceiro", "executivo", "curto", "locutor")) settings.voiceStyle else "padrao")
            put("voicePitchPct", settings.voicePitchPct.coerceIn(70, 130))
            put("voiceVolumeBoost", settings.voiceVolumeBoost.toDouble())
            put("radarAlertEnabled", settings.radarAlertEnabled)
            put("radarAlertDistanceMeters", settings.radarAlertDistanceMeters.coerceIn(200, 1000))
            put("radarPopupEnabled", settings.radarPopupEnabled)
            put("radarVoiceEnabled", settings.radarVoiceEnabled)
            put("radarOnlyAboveLimit", settings.radarOnlyAboveLimit)
            put("radarUpdateReminderEnabled", settings.radarUpdateReminderEnabled)
            put("radarOverLimitBeepEnabled", settings.radarOverLimitBeepEnabled)
            put("radarBadgeXRatio", settings.radarBadgeXRatio.coerceIn(0.02f, 0.95f).toDouble())
            put("radarBadgeYRatio", settings.radarBadgeYRatio.coerceIn(0.02f, 0.90f).toDouble())
            put("rodizioAlertEnabled", settings.rodizioAlertEnabled)
            put("rodizioPlateLastDigit", settings.rodizioPlateLastDigit.coerceIn(0, 9))
            put("rodizioVoiceIntervalMin", settings.rodizioVoiceIntervalMin)
            put("autoAcceptBlockStops", settings.autoAcceptBlockStops)
            put("autoAcceptBlockCash", settings.autoAcceptBlockCash)
            put("autoAcceptBlockOutOfSp", settings.autoAcceptBlockOutOfSp)
            put("maxTripDistanceKm", settings.maxTripDistanceKm.coerceIn(0.0, 200.0))
            put("maxTripTimeMin", settings.maxTripTimeMin.coerceIn(0, 300))
            put("autoAcceptBlockLongTrip", settings.autoAcceptBlockLongTrip)
            put("speedometerEnabled", settings.speedometerEnabled)
            put("speedometerXRatio", settings.speedometerXRatio.coerceIn(0.01f, 0.98f).toDouble())
            put("speedometerYRatio", settings.speedometerYRatio.coerceIn(0.02f, 0.95f).toDouble())
            put("popupNightMode", if (settings.popupNightMode in setOf("auto", "on", "off")) settings.popupNightMode else "auto")
            put("goingHomeEnabled", settings.goingHomeEnabled)
            put("goingHomeAddress", settings.goingHomeAddress.trim())
            put("goingHomeLat", if (settings.goingHomeLat.isFinite()) settings.goingHomeLat else 0.0)
            put("goingHomeLng", if (settings.goingHomeLng.isFinite()) settings.goingHomeLng else 0.0)
            put("goingHomeVoiceEnabled", settings.goingHomeVoiceEnabled)
            put("goingHomeAutoAccept", settings.goingHomeAutoAccept)
            put("goingHomeMinApproachKm", settings.goingHomeMinApproachKm.coerceIn(0.3, 15.0))
            val hexArr = JSONArray()
            for (k in settings.preferredHexKeys.take(4000)) {
                hexArr.put(k)
            }
            put("preferredHexKeys", hexArr)
            put("riskAreaAlertEnabled", settings.riskAreaAlertEnabled)
            put("riskAlertMode", if (settings.riskAlertMode in setOf("either", "origin", "dest")) settings.riskAlertMode else "either")
            put("riskHexGridMode", if (settings.riskHexGridMode in setOf("auto", "a", "b", "z", "c", "d", "e")) settings.riskHexGridMode else "auto")
            val riskHexArr = JSONArray()
            for (k in settings.riskHexKeys.take(4000)) {
                riskHexArr.put(k)
            }
            put("riskHexKeys", riskHexArr)
            val stepsArr = JSONArray()
            for (step in settings.clickerSteps) {
                stepsArr.put(
                    JSONObject().apply {
                        put("id", step.id)
                        put("type", step.type.name)
                        put("startXRatio", step.startXRatio.toDouble())
                        put("startYRatio", step.startYRatio.toDouble())
                        put("endXRatio", step.endXRatio.toDouble())
                        put("endYRatio", step.endYRatio.toDouble())
                        put("delayMs", step.delayMs)
                        put("durationMs", step.durationMs)
                    }
                )
            }
            put("clickerSteps", stepsArr)
        }
        context.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
            .edit()
            .putString(KEY_SETTINGS, json.toString())
            .apply()
        TabletSplitAccessibilityService.invalidateSettingsCache()
    }

    fun formatTimeHHMM(hour: Int, minute: Int): String =
        String.format(Locale("pt", "BR"), "%02d:%02d", hour.coerceIn(0, 23), minute.coerceIn(0, 59))

    fun formatAutoAcceptScheduleWindow(settings: DriverSettings): String =
        "${formatTimeHHMM(settings.autoAcceptStartHour, settings.autoAcceptStartMinute)} às ${formatTimeHHMM(settings.autoAcceptEndHour, settings.autoAcceptEndMinute)}"

    fun isWithinAutoAcceptSchedule(
        settings: DriverSettings,
        nowCal: Calendar = Calendar.getInstance()
    ): Boolean {
        val nowMin = nowCal.get(Calendar.HOUR_OF_DAY) * 60 + nowCal.get(Calendar.MINUTE)
        val startMin = settings.autoAcceptStartHour.coerceIn(0, 23) * 60 + settings.autoAcceptStartMinute.coerceIn(0, 59)
        val endMin = settings.autoAcceptEndHour.coerceIn(0, 23) * 60 + settings.autoAcceptEndMinute.coerceIn(0, 59)
        return when {
            startMin == endMin -> true
            startMin < endMin -> nowMin in startMin..endMin
            else -> nowMin >= startMin || nowMin <= endMin
        }
    }

    fun isNightTimeNow(nowCal: Calendar = Calendar.getInstance()): Boolean {
        val hour = nowCal.get(Calendar.HOUR_OF_DAY)
        return hour >= 18 || hour < 6
    }

    fun shouldUseNightPopup(mode: String, nowCal: Calendar = Calendar.getInstance()): Boolean = when (mode) {
        "on" -> true
        "off" -> false
        else -> isNightTimeNow(nowCal)
    }

    fun hasValidGoingHomeCoords(settings: DriverSettings): Boolean =
        settings.goingHomeLat != 0.0 && settings.goingHomeLng != 0.0 &&
            settings.goingHomeLat in -90.0..90.0 && settings.goingHomeLng in -180.0..180.0

    fun haversineKm(lat1: Double, lng1: Double, lat2: Double, lng2: Double): Double {
        val r = 6371.0
        val dLat = Math.toRadians(lat2 - lat1)
        val dLng = Math.toRadians(lng2 - lng1)
        val a = Math.sin(dLat / 2.0) * Math.sin(dLat / 2.0) +
            Math.cos(Math.toRadians(lat1)) * Math.cos(Math.toRadians(lat2)) *
            Math.sin(dLng / 2.0) * Math.sin(dLng / 2.0)
        val c = 2.0 * Math.atan2(Math.sqrt(a), Math.sqrt(1.0 - a))
        return r * c
    }

    /**
     * Returns (isHeadingTowardHome, distanceFromDestToHomeKm).
     * True if destination lands within 3 km of home OR gets at least minApproachKm closer than start.
     */
    fun isHeadingTowardHome(
        startLat: Double?,
        startLng: Double?,
        destLat: Double,
        destLng: Double,
        homeLat: Double,
        homeLng: Double,
        minApproachKm: Double = 1.0
    ): Pair<Boolean, Double> {
        val destDist = haversineKm(destLat, destLng, homeLat, homeLng)
        if (destDist <= 3.0) return true to destDist
        if (startLat != null && startLng != null) {
            val startDist = haversineKm(startLat, startLng, homeLat, homeLng)
            val approach = startDist - destDist
            return (approach >= minApproachKm.coerceAtLeast(0.3)) to destDist
        }
        return (destDist <= 6.0) to destDist
    }

    private fun serializeCards(cards: List<SavedRideCard>): String {
        val arr = JSONArray()
        for (item in cards) {
            val obj = JSONObject().apply {
                put("id", item.offer.id)
                put("packageName", item.offer.packageName)
                put("appName", item.offer.appName)
                put("fareBRL", item.offer.fareBRL)
                put("pickupDistanceKm", item.offer.pickupDistanceKm)
                put("pickupTimeMin", item.offer.pickupTimeMin)
                put("tripDistanceKm", item.offer.tripDistanceKm)
                put("tripTimeMin", item.offer.tripTimeMin)
                put("originAddress", item.offer.originAddress)
                put("destinationAddress", item.offer.destinationAddress)
                put("originRegion", item.offer.originRegion)
                put("passengerRating", item.offer.passengerRating)
                put("category", item.offer.category)
                put("timestamp", item.offer.timestamp)
                put("decision", item.decision)
                put("autoAccepted", item.autoAccepted)
                if (item.autoAcceptReason.isNotBlank()) {
                    put("autoAcceptReason", item.autoAcceptReason)
                }
                if (item.offer.originLat != null && item.offer.originLng != null) {
                    put("originLat", item.offer.originLat)
                    put("originLng", item.offer.originLng)
                }
                if (item.offer.hasIntermediateStop) put("hasIntermediateStop", true)
                if (item.offer.isCashPayment) put("isCashPayment", true)
                if (item.offer.hasToll) put("hasToll", true)
                if (item.offer.isIntermunicipal) {
                    put("isIntermunicipal", true)
                    if (item.offer.intermunicipalCity.isNotBlank()) {
                        put("intermunicipalCity", item.offer.intermunicipalCity)
                    }
                }
                if (item.offer.stopAddresses.isNotEmpty()) {
                    val stopsArr = JSONArray()
                    item.offer.stopAddresses.take(4).forEach { s ->
                        val clean = s.trim()
                        if (clean.isNotEmpty()) stopsArr.put(clean)
                    }
                    if (stopsArr.length() > 0) put("stopAddresses", stopsArr)
                }
            }
            arr.put(obj)
        }
        return arr.toString()
    }

    private fun parseCardsJson(raw: String?, settings: DriverSettings): List<SavedRideCard> {
        if (raw.isNullOrBlank()) return emptyList()
        val result = mutableListOf<SavedRideCard>()
        try {
            val arr = JSONArray(raw)
            for (i in 0 until arr.length()) {
                val obj = arr.getJSONObject(i)
                val offer = RideOffer(
                    id = obj.optString("id"),
                    packageName = obj.optString("packageName"),
                    appName = obj.optString("appName"),
                    fareBRL = obj.optDouble("fareBRL", 0.0),
                    pickupDistanceKm = obj.optDouble("pickupDistanceKm", 0.0),
                    pickupTimeMin = obj.optInt("pickupTimeMin", 0),
                    tripDistanceKm = obj.optDouble("tripDistanceKm", 0.0),
                    tripTimeMin = obj.optInt("tripTimeMin", 0),
                    originAddress = obj.optString("originAddress", "Endereço não capturado"),
                    destinationAddress = obj.optString("destinationAddress", "Destino não capturado"),
                    originRegion = obj.optString("originRegion", "Centro"),
                    passengerRating = obj.optString("passengerRating", "—"),
                    timestamp = obj.optLong("timestamp", System.currentTimeMillis()),
                    category = obj.optString("category", "Padrão"),
                    originLat = if (obj.has("originLat") && !obj.isNull("originLat")) obj.optDouble("originLat") else null,
                    originLng = if (obj.has("originLng") && !obj.isNull("originLng")) obj.optDouble("originLng") else null,
                    hasIntermediateStop = obj.optBoolean("hasIntermediateStop", false),
                    isCashPayment = obj.optBoolean("isCashPayment", false),
                    hasToll = obj.optBoolean("hasToll", false),
                    isIntermunicipal = obj.optBoolean("isIntermunicipal", false),
                    intermunicipalCity = obj.optString("intermunicipalCity", ""),
                    stopAddresses = obj.optJSONArray("stopAddresses")?.let { sArr ->
                        val stops = mutableListOf<String>()
                        for (sIdx in 0 until sArr.length()) {
                            val s = sArr.optString(sIdx, "").trim()
                            if (s.isNotEmpty()) stops.add(s)
                        }
                        stops
                    } ?: emptyList()
                )
                val calc = RideCalculator.calculate(offer, settings)
                val decision = obj.optString("decision", "DETECTED")
                val autoAccepted = obj.optBoolean("autoAccepted", false)
                val autoAcceptReason = obj.optString("autoAcceptReason", "")
                result.add(SavedRideCard(offer, calc, decision, autoAccepted, autoAcceptReason))
            }
        } catch (_: Exception) {
            return emptyList()
        }
        return result
    }

    private fun persistCards(context: Context, cards: List<SavedRideCard>) {
        context.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
            .edit()
            .putString(KEY_CARDS, serializeCards(cards))
            .apply()
    }

    private fun persistHeatmapArchive(context: Context, cards: List<SavedRideCard>) {
        context.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
            .edit()
            .putString(KEY_HEATMAP_ARCHIVE, serializeCards(cards.take(1000)))
            .apply()
    }

    private fun isPlaceholderAddr(addr: String): Boolean {
        val lower = addr.trim().lowercase(Locale.ROOT)
        return lower.length < 5 ||
            lower.startsWith("embarque detectado") ||
            lower.startsWith("destino detectado") ||
            lower.startsWith("endereço não") ||
            lower.startsWith("endereco nao") ||
            lower.startsWith("destino não") ||
            lower.startsWith("destino nao")
    }

    private fun isNearDuplicateCard(a: SavedRideCard, b: SavedRideCard): Boolean {
        if (DriverSettings.appSlotKey(a.offer.packageName) != DriverSettings.appSlotKey(b.offer.packageName)) {
            return false
        }
        if (abs(a.offer.timestamp - b.offer.timestamp) > 90_000L) return false
        if (abs(a.offer.fareBRL - b.offer.fareBRL) > 0.15) return false

        val aOrigin = a.offer.originAddress.trim().lowercase(Locale.ROOT)
        val bOrigin = b.offer.originAddress.trim().lowercase(Locale.ROOT)
        val aDest = a.offer.destinationAddress.trim().lowercase(Locale.ROOT)
        val bDest = b.offer.destinationAddress.trim().lowercase(Locale.ROOT)
        if (!isPlaceholderAddr(aOrigin) && !isPlaceholderAddr(bOrigin) && aOrigin == bOrigin) {
            if (isPlaceholderAddr(aDest) || isPlaceholderAddr(bDest) || aDest == bDest) return true
        }
        return abs(a.calc.totalDistanceKm - b.calc.totalDistanceKm) <= 0.25 &&
            abs(a.calc.totalTimeMin - b.calc.totalTimeMin) <= 1
    }

    private fun decisionPriority(decision: String): Int = when (decision) {
        "ACCEPTED" -> 3
        "REJECTED" -> 2
        else -> 1
    }

    private fun mergeDuplicateCard(existing: SavedRideCard, incoming: SavedRideCard): SavedRideCard {
        val bestDecision = if (decisionPriority(incoming.decision) >= decisionPriority(existing.decision)) {
            incoming.decision
        } else {
            existing.decision
        }
        val bestOrigin = if (!isPlaceholderAddr(incoming.offer.originAddress)) incoming.offer.originAddress else existing.offer.originAddress
        val bestDest = if (!isPlaceholderAddr(incoming.offer.destinationAddress)) incoming.offer.destinationAddress else existing.offer.destinationAddress
        val bestRegion = if (!isPlaceholderAddr(bestOrigin)) RideCalculator.extractRegion(bestOrigin) else existing.offer.originRegion
        val bestOffer = existing.offer.copy(
            id = existing.offer.id,
            timestamp = maxOf(existing.offer.timestamp, incoming.offer.timestamp),
            originAddress = bestOrigin,
            destinationAddress = bestDest,
            originRegion = bestRegion,
            originLat = incoming.offer.originLat ?: existing.offer.originLat,
            originLng = incoming.offer.originLng ?: existing.offer.originLng,
            passengerRating = if (incoming.offer.passengerRating != "—") incoming.offer.passengerRating else existing.offer.passengerRating,
            category = if (incoming.offer.category != "Padrão") incoming.offer.category else existing.offer.category,
            hasIntermediateStop = existing.offer.hasIntermediateStop || incoming.offer.hasIntermediateStop || incoming.offer.stopAddresses.isNotEmpty() || existing.offer.stopAddresses.isNotEmpty(),
            isCashPayment = existing.offer.isCashPayment || incoming.offer.isCashPayment,
            hasToll = existing.offer.hasToll || incoming.offer.hasToll,
            isIntermunicipal = existing.offer.isIntermunicipal || incoming.offer.isIntermunicipal,
            intermunicipalCity = incoming.offer.intermunicipalCity.ifBlank { existing.offer.intermunicipalCity },
            stopAddresses = if (incoming.offer.stopAddresses.size >= existing.offer.stopAddresses.size && incoming.offer.stopAddresses.isNotEmpty()) {
                incoming.offer.stopAddresses
            } else {
                existing.offer.stopAddresses
            }
        )
        val bestCalc = if (incoming.calc.totalDistanceKm > existing.calc.totalDistanceKm) incoming.calc else existing.calc
        val bestAutoAccepted = bestDecision == "ACCEPTED" && (existing.autoAccepted || incoming.autoAccepted)
        val bestAutoAcceptReason = if (bestAutoAccepted) {
            incoming.autoAcceptReason.ifBlank { existing.autoAcceptReason }
        } else {
            ""
        }
        return SavedRideCard(
            offer = bestOffer,
            calc = bestCalc,
            decision = bestDecision,
            autoAccepted = bestAutoAccepted,
            autoAcceptReason = bestAutoAcceptReason
        )
    }

    private fun upsertHeatmapArchive(context: Context, card: SavedRideCard) {
        val archive = loadHeatmapCards(context).toMutableList()
        val exactIdx = archive.indexOfFirst { it.offer.id == card.offer.id }
        if (exactIdx >= 0) {
            archive[exactIdx] = mergeDuplicateCard(archive[exactIdx], card)
        } else {
            val dupIdx = archive.indexOfFirst { isNearDuplicateCard(it, card) }
            if (dupIdx >= 0) {
                archive[dupIdx] = mergeDuplicateCard(archive[dupIdx], card)
            } else {
                archive.add(0, card)
            }
        }
        persistHeatmapArchive(context, archive)
    }

    private fun updateHeatmapArchiveDecision(
        context: Context,
        cardId: String,
        newDecision: String,
        autoAccepted: Boolean = false,
        autoAcceptReason: String = ""
    ) {
        val archive = loadHeatmapCards(context).toMutableList()
        val idx = archive.indexOfFirst { it.offer.id == cardId }
        if (idx < 0) return
        val current = archive[idx]
        val nextAuto = if (newDecision == "ACCEPTED") (autoAccepted || current.autoAccepted) else false
        val nextReason = if (nextAuto) autoAcceptReason.ifBlank { current.autoAcceptReason } else ""
        if (current.decision == newDecision &&
            current.autoAccepted == nextAuto &&
            current.autoAcceptReason == nextReason
        ) return
        archive[idx] = current.copy(
            decision = newDecision,
            autoAccepted = nextAuto,
            autoAcceptReason = nextReason
        )
        persistHeatmapArchive(context, archive)
    }

    fun saveCard(context: Context, card: SavedRideCard) {
        val existing = loadCards(context).toMutableList()
        val exactIdx = existing.indexOfFirst { it.offer.id == card.offer.id }
        if (exactIdx >= 0) {
            existing[exactIdx] = mergeDuplicateCard(existing[exactIdx], card)
        } else {
            val dupIdx = existing.indexOfFirst { isNearDuplicateCard(it, card) }
            if (dupIdx >= 0) {
                val merged = mergeDuplicateCard(existing[dupIdx], card)
                existing.removeAt(dupIdx)
                existing.add(0, merged)
            } else {
                existing.add(0, card)
            }
        }
        persistCards(context, existing.take(500))
        // Arquivo independente para que o mapa de calor fique salvo mesmo após excluir corridas
        upsertHeatmapArchive(context, card)
    }

    fun updateCardDecision(
        context: Context,
        cardId: String,
        newDecision: String,
        autoAccepted: Boolean = false,
        autoAcceptReason: String = ""
    ): Boolean {
        val existing = loadCards(context).toMutableList()
        val idx = existing.indexOfFirst { it.offer.id == cardId }
        if (idx < 0) return false
        val current = existing[idx]
        val nextAuto = if (newDecision == "ACCEPTED") (autoAccepted || current.autoAccepted) else false
        val nextReason = if (nextAuto) autoAcceptReason.ifBlank { current.autoAcceptReason } else ""
        if (current.decision != newDecision ||
            current.autoAccepted != nextAuto ||
            current.autoAcceptReason != nextReason
        ) {
            existing[idx] = current.copy(
                decision = newDecision,
                autoAccepted = nextAuto,
                autoAcceptReason = nextReason
            )
            persistCards(context, existing)
        }
        updateHeatmapArchiveDecision(context, cardId, newDecision, autoAccepted, autoAcceptReason)
        return true
    }

    fun deleteCard(context: Context, cardId: String) {
        // Garante que corridas antigas sejam migradas para o arquivo antes de excluir do histórico
        loadHeatmapCards(context)
        val existing = loadCards(context).toMutableList()
        existing.removeAll { it.offer.id == cardId }
        persistCards(context, existing)
    }

    fun clearAllCards(context: Context) {
        // Garante preservação do mapa de calor antes de limpar o histórico visível
        loadHeatmapCards(context)
        context.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
            .edit()
            .putString(KEY_CARDS, "[]")
            .apply()
    }

    fun matchesDecisionFilter(decision: String, filter: String): Boolean = when (filter) {
        "ACCEPTED" -> decision == "ACCEPTED"
        "REJECTED" -> decision == "REJECTED" || decision == "DETECTED"
        else -> true
    }

    fun clearFilteredCards(
        context: Context,
        appFilter: String,
        decisionFilter: String,
        periodFilter: String = "ALL",
        customDayKey: String? = null
    ): Int {
        // Garante preservação do mapa de calor antes de limpar itens filtrados
        loadHeatmapCards(context)
        val existing = loadCards(context)
        if (existing.isEmpty()) return 0
        val noPeriodFilter = periodFilter == "ALL" && customDayKey.isNullOrBlank()
        if (appFilter == "ALL" && decisionFilter == "ALL" && noPeriodFilter) {
            clearAllCards(context)
            return existing.size
        }
        val nowMs = System.currentTimeMillis()
        val kept = existing.filterNot { card ->
            val appMatch = appFilter == "ALL" || card.offer.appName.equals(appFilter, ignoreCase = true)
            val decMatch = matchesDecisionFilter(card.decision, decisionFilter)
            val dateMatch = matchesHistoryPeriod(card.offer.timestamp, periodFilter, customDayKey, nowMs)
            appMatch && decMatch && dateMatch
        }
        val removed = existing.size - kept.size
        if (removed > 0) {
            persistCards(context, kept)
        }
        return removed
    }

    fun loadCards(context: Context): List<SavedRideCard> {
        val prefs = context.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
        val settings = loadSettings(context)
        return parseCardsJson(prefs.getString(KEY_CARDS, null), settings)
    }

    fun loadHeatmapCards(context: Context): List<SavedRideCard> {
        val prefs = context.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
        val settings = loadSettings(context)
        val archive = parseCardsJson(prefs.getString(KEY_HEATMAP_ARCHIVE, null), settings).toMutableList()
        val history = parseCardsJson(prefs.getString(KEY_CARDS, null), settings)

        // Migra/mescla automaticamente corridas existentes do histórico para o arquivo permanente do mapa de calor
        val archiveIds = archive.mapTo(HashSet()) { it.offer.id }
        var changed = false
        for (card in history) {
            if (card.offer.id !in archiveIds) {
                archive.add(card)
                archiveIds.add(card.offer.id)
                changed = true
            }
        }
        if (changed) {
            archive.sortByDescending { it.offer.timestamp }
            persistHeatmapArchive(context, archive)
        }
        return archive
    }

    fun isRealisticRideCard(card: SavedRideCard): Boolean {
        val fare = card.offer.fareBRL
        val dist = card.calc.totalDistanceKm
        val mins = card.calc.totalTimeMin
        if (fare < 4.0 || fare > 1500.0) return false
        if (dist < 0.35 || mins < 2) return false
        if (card.calc.grossPerHour > 240.0 || card.calc.grossPerKm > 15.0) return false
        return true
    }

    fun dedupeCardsForStats(cards: List<SavedRideCard>): List<SavedRideCard> {
        if (cards.size <= 1) return cards
        val ordered = cards.sortedByDescending { it.offer.timestamp }
        val result = mutableListOf<SavedRideCard>()
        for (card in ordered) {
            val dupIdx = result.indexOfFirst { isNearDuplicateCard(it, card) }
            if (dupIdx >= 0) {
                result[dupIdx] = mergeDuplicateCard(result[dupIdx], card)
            } else {
                result.add(card)
            }
        }
        return result
    }

    fun computeWeightedPerHourAndKm(cards: List<SavedRideCard>): Pair<Double, Double> {
        if (cards.isEmpty()) return Pair(0.0, 0.0)
        val valid = cards.filter { isRealisticRideCard(it) }.ifEmpty { cards }
        val totalFare = valid.sumOf { it.offer.fareBRL }
        val totalMin = valid.sumOf { it.calc.totalTimeMin }
        val totalKm = valid.sumOf { it.calc.totalDistanceKm }
        val avgPerHour = if (totalMin > 0) (totalFare / totalMin) * 60.0 else 0.0
        val avgPerKm = if (totalKm > 0.0) totalFare / totalKm else 0.0
        return Pair(avgPerHour, avgPerKm)
    }

    fun dayKeyFromTimestamp(ts: Long): String {
        val cal = Calendar.getInstance().apply { timeInMillis = ts }
        return String.format(
            Locale.US,
            "%04d-%02d-%02d",
            cal.get(Calendar.YEAR),
            cal.get(Calendar.MONTH) + 1,
            cal.get(Calendar.DAY_OF_MONTH)
        )
    }

    fun todayDayKey(nowMs: Long = System.currentTimeMillis()): String = dayKeyFromTimestamp(nowMs)

    fun yesterdayDayKey(nowMs: Long = System.currentTimeMillis()): String {
        val cal = Calendar.getInstance().apply {
            timeInMillis = nowMs
            add(Calendar.DAY_OF_YEAR, -1)
        }
        return dayKeyFromTimestamp(cal.timeInMillis)
    }

    fun formatDayLabel(dayKey: String, nowMs: Long = System.currentTimeMillis()): String {
        val today = todayDayKey(nowMs)
        val yesterday = yesterdayDayKey(nowMs)
        val parts = dayKey.split("-")
        val shortDate = if (parts.size == 3) "${parts[2]}/${parts[1]}" else dayKey
        if (dayKey == today) return "Hoje ($shortDate)"
        if (dayKey == yesterday) return "Ontem ($shortDate)"
        return try {
            val parsed = SimpleDateFormat("yyyy-MM-dd", Locale.US).parse(dayKey)
            if (parsed != null) {
                val dow = SimpleDateFormat("EEE", Locale("pt", "BR")).format(parsed)
                    .replace(".", "")
                    .replaceFirstChar { it.uppercase() }
                "$dow ($shortDate)"
            } else {
                shortDate
            }
        } catch (_: Exception) {
            shortDate
        }
    }

    fun matchesHistoryPeriod(
        timestampMs: Long,
        period: String,
        customDayKey: String? = null,
        nowMs: Long = System.currentTimeMillis()
    ): Boolean {
        if (!customDayKey.isNullOrBlank() || period.equals("CUSTOM_DAY", ignoreCase = true)) {
            if (customDayKey.isNullOrBlank()) return true
            return dayKeyFromTimestamp(timestampMs) == customDayKey
        }
        return when (period.uppercase(Locale.ROOT)) {
            "TODAY" -> dayKeyFromTimestamp(timestampMs) == todayDayKey(nowMs)
            "YESTERDAY" -> dayKeyFromTimestamp(timestampMs) == yesterdayDayKey(nowMs)
            "7D", "WEEK" -> {
                val cutoff = Calendar.getInstance().apply {
                    timeInMillis = nowMs
                    add(Calendar.DAY_OF_YEAR, -6)
                    set(Calendar.HOUR_OF_DAY, 0)
                    set(Calendar.MINUTE, 0)
                    set(Calendar.SECOND, 0)
                    set(Calendar.MILLISECOND, 0)
                }.timeInMillis
                timestampMs >= cutoff
            }
            "30D", "MONTH" -> {
                val cutoff = Calendar.getInstance().apply {
                    timeInMillis = nowMs
                    add(Calendar.DAY_OF_YEAR, -29)
                    set(Calendar.HOUR_OF_DAY, 0)
                    set(Calendar.MINUTE, 0)
                    set(Calendar.SECOND, 0)
                    set(Calendar.MILLISECOND, 0)
                }.timeInMillis
                timestampMs >= cutoff
            }
            else -> true
        }
    }

    fun filterCardsByPeriod(
        cards: List<SavedRideCard>,
        period: String,
        nowMs: Long = System.currentTimeMillis(),
        customDayKey: String? = null
    ): List<SavedRideCard> {
        val clean = dedupeCardsForStats(cards)
        return clean.filter { matchesHistoryPeriod(it.offer.timestamp, period, customDayKey, nowMs) }
    }

    fun getAvailableDayKeysFromCards(
        cards: List<SavedRideCard>,
        acceptedOnly: Boolean = false
    ): List<String> {
        val clean = dedupeCardsForStats(cards)
        val filtered = if (acceptedOnly) clean.filter { it.decision == "ACCEPTED" } else clean
        return filtered
            .map { dayKeyFromTimestamp(it.offer.timestamp) }
            .distinct()
            .sortedDescending()
    }

    fun buildDayComparisonSummariesFromCards(
        cards: List<SavedRideCard>,
        nowMs: Long = System.currentTimeMillis()
    ): List<DayComparisonSummary> {
        val clean = dedupeCardsForStats(cards)
        if (clean.isEmpty()) return emptyList()
        val byDay = clean.groupBy { dayKeyFromTimestamp(it.offer.timestamp) }
        return byDay.entries
            .sortedByDescending { it.key }
            .map { (key, dayCards) ->
                val accepted = dayCards.filter { it.decision == "ACCEPTED" }
                val rejected = dayCards.filter { it.decision == "REJECTED" || it.decision == "DETECTED" }
                val greenCount = dayCards.count { it.calc.verdict == RideVerdict.GREEN }
                val greenPct = ((greenCount * 100.0) / dayCards.size.coerceAtLeast(1)).roundToInt().coerceIn(0, 100)
                val (avgHour, avgKm) = computeWeightedPerHourAndKm(dayCards)
                val (accHour, accKm) = computeWeightedPerHourAndKm(accepted)
                val accGross = accepted.sumOf { it.offer.fareBRL }
                val accNet = accepted.sumOf { it.calc.netProfitBRL }
                DayComparisonSummary(
                    dayKey = key,
                    label = formatDayLabel(key, nowMs),
                    analyzedCount = dayCards.size,
                    acceptedCount = accepted.size,
                    rejectedCount = rejected.size,
                    greenCount = greenCount,
                    greenRatePct = greenPct,
                    avgPerHourBRL = avgHour,
                    avgPerKmBRL = avgKm,
                    acceptedAvgPerHourBRL = accHour,
                    acceptedAvgPerKmBRL = accKm,
                    acceptedGrossBRL = accGross,
                    acceptedNetBRL = accNet
                )
            }
    }

    fun buildHourlyBreakdownForDayFromCards(
        cards: List<SavedRideCard>,
        dayKey: String,
        acceptedOnly: Boolean = true
    ): List<HourlyBreakdownEntry> {
        val clean = dedupeCardsForStats(cards)
            .filter { dayKeyFromTimestamp(it.offer.timestamp) == dayKey }
        if (clean.isEmpty()) return emptyList()

        val allByHour = clean.groupBy { card ->
            Calendar.getInstance().apply { timeInMillis = card.offer.timestamp }.get(Calendar.HOUR_OF_DAY)
        }

        val targetCards = if (acceptedOnly) clean.filter { it.decision == "ACCEPTED" } else clean
        if (targetCards.isEmpty()) return emptyList()

        val grouped = targetCards.groupBy { card ->
            Calendar.getInstance().apply { timeInMillis = card.offer.timestamp }.get(Calendar.HOUR_OF_DAY)
        }

        return grouped.entries
            .sortedByDescending { it.key }
            .map { (hour, list) ->
                val nextHour = (hour + 1) % 24
                val slotLabel = String.format(Locale("pt", "BR"), "%02dh–%02dh", hour, nextHour)
                val (avgPerHour, avgPerKm) = computeWeightedPerHourAndKm(list)
                val totalGross = list.sumOf { it.offer.fareBRL }
                val totalNet = list.sumOf { it.calc.netProfitBRL }
                val allInHour = allByHour[hour].orEmpty()
                val greenCount = allInHour.count { it.calc.verdict == RideVerdict.GREEN }
                val topRegions = list
                    .mapNotNull { resolveHeatmapRegion(it) }
                    .groupingBy { it }
                    .eachCount()
                    .entries
                    .sortedByDescending { it.value }
                    .take(3)
                    .map { "${it.key} (${it.value})" }
                HourlyBreakdownEntry(
                    dayKey = dayKey,
                    hour = hour,
                    slotLabel = slotLabel,
                    acceptedCount = list.count { it.decision == "ACCEPTED" },
                    analyzedCount = allInHour.size,
                    greenCount = greenCount,
                    avgPerHourBRL = avgPerHour,
                    avgPerKmBRL = avgPerKm,
                    totalGrossBRL = totalGross,
                    totalNetBRL = totalNet,
                    topRegions = topRegions
                )
            }
    }

    fun buildHeatmapSummary(context: Context): List<String> =
        buildHeatmapSummaryFromCards(loadCards(context))

    fun buildHeatmapSummaryFromCards(cards: List<SavedRideCard>): List<String> {
        val clean = dedupeCardsForStats(cards)
        val acceptedCards = clean.filter { it.decision == "ACCEPTED" }
        if (acceptedCards.isEmpty()) return emptyList()

        val targetDay = todayDayKey().let { today ->
            if (acceptedCards.any { dayKeyFromTimestamp(it.offer.timestamp) == today }) today
            else getAvailableDayKeysFromCards(acceptedCards, acceptedOnly = true).firstOrNull() ?: today
        }
        val entries = buildHourlyBreakdownForDayFromCards(clean, targetDay, acceptedOnly = true)
        return entries.map { entry ->
            val countLabel = if (entry.acceptedCount == 1) "1 aceita" else "${entry.acceptedCount} aceitas"
            val offersLabel = if (entry.analyzedCount > entry.acceptedCount) " de ${entry.analyzedCount} ofertas" else ""
            val baseLine = "${entry.slotLabel} · $countLabel$offersLabel · ${RideCalculator.formatBRL(entry.avgPerHourBRL)}/h · " +
                "${RideCalculator.formatBRL(entry.avgPerKmBRL)}/km · Líq. ${RideCalculator.formatBRL(entry.totalNetBRL)}"
            if (entry.topRegions.isNotEmpty()) {
                "$baseLine\n  Regiões: ${entry.topRegions.joinToString(", ")}"
            } else {
                baseLine
            }
        }
    }

    private val invalidHeatmapRegions = listOf(
        "embarque detectado",
        "destino detectado",
        "endereço não",
        "endereco nao",
        "destino não",
        "destino nao",
        "origem não",
        "origem nao",
        "entrada manual",
        "simulação",
        "simulacao",
        "hoje",
        "amanhã",
        "amanha",
        "ontem"
    )

    private fun resolveHeatmapRegion(card: SavedRideCard): String? {
        val fromAddress = RideCalculator.extractRegion(card.offer.originAddress).trim()
        val candidate = if (fromAddress.length >= 3 && invalidHeatmapRegions.none { fromAddress.lowercase(Locale.ROOT).startsWith(it) }) {
            fromAddress
        } else {
            card.offer.originRegion.trim()
        }
        val lower = candidate.lowercase(Locale.ROOT)
        if (lower.length < 3 || invalidHeatmapRegions.any { lower.startsWith(it) }) return null
        return candidate
    }

    fun getAcceptedHours(context: Context): List<Int> =
        getAcceptedHoursFromCards(loadCards(context))

    fun getAcceptedHoursFromCards(cards: List<SavedRideCard>): List<Int> {
        return cards
            .filter { it.decision == "ACCEPTED" }
            .map { Calendar.getInstance().apply { timeInMillis = it.offer.timestamp }.get(Calendar.HOUR_OF_DAY) }
            .distinct()
            .sorted()
    }

    const val HEX_SPACING_METERS = 500.0
    const val SP_CENTER_LAT = -23.5505
    const val SP_CENTER_LNG = -46.6333
    // Hexágono regular de EXATAMENTE 500 m²: lado s = sqrt(2*500 / (3*sqrt(3))) ≈ 13,87 m -> espaçamento ≈ 24,03 m
    val HEX_500M2_SPACING_METERS: Double = sqrt((2.0 * 500.0) / (3.0 * sqrt(3.0))) * sqrt(3.0)

    // Camadas do mais fino (micro 500 m²) até o mais amplo (macro 6 km / serra inteira)
    val HEX_TIERS_FINE_TO_COARSE: List<String> = listOf("a", "b", "z", "c", "d", "e")

    fun spacingForHexMode(mode: String): Double = when (mode) {
        "a" -> HEX_500M2_SPACING_METERS
        "b" -> 150.0
        "z" -> HEX_SPACING_METERS
        "c" -> 1000.0
        "d" -> 2500.0
        "e" -> 6000.0
        else -> HEX_SPACING_METERS
    }

    fun labelForHexTier(tier: String): String = when (tier) {
        "a" -> "500 m² exato"
        "b" -> "150 m (Quarteirão)"
        "z" -> "500 m (Bairro)"
        "c" -> "1 km (Setor)"
        "d" -> "2,5 km (Região)"
        "e" -> "6 km (Macro / Serra)"
        else -> "500 m"
    }

    fun resolveHexTierForZoom(zoom: Double): String = when {
        zoom < 10.3 -> "e"
        zoom < 11.7 -> "d"
        zoom < 13.0 -> "c"
        zoom < 14.3 -> "z"
        zoom < 16.2 -> "b"
        else -> "a"
    }

    fun resolveActiveHexTier(mode: String, zoom: Double): String =
        if (mode in HEX_TIERS_FINE_TO_COARSE) mode else resolveHexTierForZoom(zoom)

    fun minZoomForHexTier(tier: String): Double = when (tier) {
        "e" -> 8.5
        "d" -> 9.5
        "c" -> 11.0
        "z" -> 12.2
        "b" -> 13.6
        "a" -> 15.8
        else -> 12.2
    }

    fun idealZoomForHexTier(tier: String): Double = when (tier) {
        "e" -> 9.8
        "d" -> 11.0
        "c" -> 12.3
        "z" -> 13.6
        "b" -> 15.0
        "a" -> 17.2
        else -> 13.0
    }

    fun latLngToHexAxial(
        lat: Double,
        lng: Double,
        refLat: Double,
        refLng: Double,
        spacingMeters: Double
    ): Pair<Int, Int> {
        val metersPerDegLat = 111_320.0
        val metersPerDegLng = 111_320.0 * cos(Math.toRadians(refLat)).coerceAtLeast(0.1)
        val x = (lng - refLng) * metersPerDegLng
        val y = (lat - refLat) * metersPerDegLat
        val size = spacingMeters / sqrt(3.0)
        val fracQ = (sqrt(3.0) / 3.0 * x - 1.0 / 3.0 * y) / size
        val fracR = (2.0 / 3.0 * y) / size
        val fracS = -fracQ - fracR

        var q = fracQ.roundToInt()
        var r = fracR.roundToInt()
        val s = fracS.roundToInt()

        val qDiff = kotlin.math.abs(q - fracQ)
        val rDiff = kotlin.math.abs(r - fracR)
        val sDiff = kotlin.math.abs(s - fracS)
        if (qDiff > rDiff && qDiff > sDiff) {
            q = -r - s
        } else if (rDiff > sDiff) {
            r = -q - s
        }
        return q to r
    }

    fun hexCenterLatLng(
        q: Int,
        r: Int,
        refLat: Double,
        refLng: Double,
        spacingMeters: Double
    ): Pair<Double, Double> {
        val metersPerDegLat = 111_320.0
        val metersPerDegLng = 111_320.0 * cos(Math.toRadians(refLat)).coerceAtLeast(0.1)
        val size = spacingMeters / sqrt(3.0)
        val x = size * (sqrt(3.0) * q + sqrt(3.0) / 2.0 * r)
        val y = size * (1.5 * r)
        val lat = refLat + (y / metersPerDegLat)
        val lng = refLng + (x / metersPerDegLng)
        return lat to lng
    }

    fun latLngToHex500m(lat: Double, lng: Double, refLat: Double, refLng: Double): Pair<Int, Int> =
        latLngToHexAxial(lat, lng, refLat, refLng, HEX_SPACING_METERS)

    fun hexCenterLatLng500m(q: Int, r: Int, refLat: Double, refLng: Double): Pair<Double, Double> =
        hexCenterLatLng(q, r, refLat, refLng, HEX_SPACING_METERS)

    fun makeSpHexKey(mode: String, q: Int, r: Int): String {
        val safeTier = if (mode in HEX_TIERS_FINE_TO_COARSE) mode else "z"
        return "$safeTier:$q:$r"
    }

    fun makeSpHexExclusionKey(baseKey: String): String =
        if (baseKey.startsWith("!")) baseKey else "!$baseKey"

    fun parseSpHexKey(rawKey: String): Triple<String, Int, Int>? {
        val base = if (rawKey.startsWith("!")) rawKey.substring(1) else rawKey
        val parts = base.split(":")
        if (parts.size != 3) return null
        val mode = if (parts[0] in HEX_TIERS_FINE_TO_COARSE) parts[0] else return null
        val q = parts[1].toIntOrNull() ?: return null
        val r = parts[2].toIntOrNull() ?: return null
        return Triple(mode, q, r)
    }

    fun isSpHexExclusion(rawKey: String): Boolean = rawKey.startsWith("!")

    fun spBrushHexKeys(mode: String, centerQ: Int, centerR: Int, ringRadius: Int): List<String> {
        val out = mutableListOf<String>()
        for (dq in -ringRadius..ringRadius) {
            val rMin = maxOf(-ringRadius, -dq - ringRadius)
            val rMax = minOf(ringRadius, -dq + ringRadius)
            for (dr in rMin..rMax) {
                out.add(makeSpHexKey(mode, centerQ + dq, centerR + dr))
            }
        }
        return out
    }

    fun isLatLngInPreferredHex(
        lat: Double,
        lng: Double,
        preferredKeys: Set<String>,
        skipTierOrFiner: String? = null
    ): Boolean {
        if (preferredKeys.isEmpty()) return false
        val startIdx = if (skipTierOrFiner != null) {
            val found = HEX_TIERS_FINE_TO_COARSE.indexOf(skipTierOrFiner)
            if (found >= 0) found + 1 else 0
        } else 0
        for (i in startIdx until HEX_TIERS_FINE_TO_COARSE.size) {
            val tier = HEX_TIERS_FINE_TO_COARSE[i]
            val spacing = spacingForHexMode(tier)
            val (q, r) = latLngToHexAxial(lat, lng, SP_CENTER_LAT, SP_CENTER_LNG, spacing)
            val base = makeSpHexKey(tier, q, r)
            if (base in preferredKeys || "!$base" in preferredKeys) return true
        }
        return false
    }

    fun addRiskAreaAtLatLng(context: Context, lat: Double, lng: Double): Boolean {
        val current = loadSettings(context)
        val (q, r) = latLngToHexAxial(lat, lng, SP_CENTER_LAT, SP_CENTER_LNG, spacingForHexMode("z"))
        val newKey = makeSpHexKey("z", q, r)
        val alreadyExists = newKey in current.riskHexKeys
        val updatedKeys = LinkedHashSet(current.riskHexKeys).apply {
            remove("!$newKey")
            add(newKey)
        }
        saveSettings(
            context,
            current.copy(
                riskAreaAlertEnabled = true,
                riskHexKeys = updatedKeys
            )
        )
        ClickCertoDiagLog.log("RISCO", "Área de risco salva no GPS ($newKey) — total=${updatedKeys.size}")
        return !alreadyExists
    }

    private val HEX_AXIAL_DIRS = arrayOf(
        1 to 0,
        1 to -1,
        0 to -1,
        -1 to 0,
        -1 to 1,
        0 to 1
    )

    private fun hexAxialDistance(q1: Int, r1: Int, q2: Int, r2: Int): Int {
        val dq = q1 - q2
        val dr = r1 - r2
        return (kotlin.math.abs(dq) + kotlin.math.abs(dq + dr) + kotlin.math.abs(dr)) / 2
    }

    private fun maxBridgeStepsForTier(tier: String): Int = when (tier) {
        "a" -> 10
        "b" -> 8
        "z" -> 6
        "c" -> 5
        "d" -> 4
        "e" -> 3
        else -> 6
    }

    private fun isCoveredByCoarserGreen(
        q: Int,
        r: Int,
        tier: String,
        keySet: Set<String>
    ): Boolean {
        val idx = HEX_TIERS_FINE_TO_COARSE.indexOf(tier)
        if (idx < 0 || idx >= HEX_TIERS_FINE_TO_COARSE.size - 1) return false
        val (lat, lng) = hexCenterLatLng(q, r, SP_CENTER_LAT, SP_CENTER_LNG, spacingForHexMode(tier))
        for (i in (idx + 1) until HEX_TIERS_FINE_TO_COARSE.size) {
            val ct = HEX_TIERS_FINE_TO_COARSE[i]
            val (cq, cr) = latLngToHexAxial(lat, lng, SP_CENTER_LAT, SP_CENTER_LNG, spacingForHexMode(ct))
            if (makeSpHexKey(ct, cq, cr) in keySet) return true
        }
        return false
    }

    private fun buildHexComponents(cells: Set<Pair<Int, Int>>): List<List<Pair<Int, Int>>> {
        val visited = HashSet<Pair<Int, Int>>(cells.size * 2)
        val comps = mutableListOf<List<Pair<Int, Int>>>()
        val queue = java.util.ArrayDeque<Pair<Int, Int>>()
        for (start in cells) {
            if (!visited.add(start)) continue
            val comp = mutableListOf<Pair<Int, Int>>()
            queue.clear()
            queue.add(start)
            while (queue.isNotEmpty()) {
                val cur = queue.removeFirst()
                comp.add(cur)
                for (d in HEX_AXIAL_DIRS) {
                    val nb = (cur.first + d.first) to (cur.second + d.second)
                    if (nb in cells && visited.add(nb)) {
                        queue.add(nb)
                    }
                }
            }
            comps.add(comp)
        }
        return comps
    }

    /**
     * 1) Ativa todos os pontos/hexágonos vermelhos (!tier:q:r) como área verde ativa.
     * 2) Junta hexágonos não colados (mesma escala ou encostando na área macro próxima)
     *    e fecha lacunas internas cercadas por verde.
     */
    fun healAndJoinSpHexKeys(
        rawKeys: Set<String>,
        maxTotalKeys: Int = 4000
    ): LinkedHashSet<String> {
        val keySet = LinkedHashSet<String>()
        for (rk in rawKeys) {
            val parsed = parseSpHexKey(rk) ?: continue
            keySet.add(makeSpHexKey(parsed.first, parsed.second, parsed.third))
        }
        if (keySet.isEmpty()) return keySet

        for (tIdx in (HEX_TIERS_FINE_TO_COARSE.size - 1) downTo 0) {
            if (keySet.size >= maxTotalKeys) break
            val tier = HEX_TIERS_FINE_TO_COARSE[tIdx]
            val cells = LinkedHashSet<Pair<Int, Int>>()
            for (k in keySet) {
                val parsed = parseSpHexKey(k) ?: continue
                if (parsed.first == tier) cells.add(parsed.second to parsed.third)
            }
            if (cells.isEmpty()) continue

            // A) Juntar componentes separados na mesma escala dentro do alcance local
            val maxBridge = maxBridgeStepsForTier(tier)
            var comps = buildHexComponents(cells)
            while (comps.size > 1 && keySet.size < maxTotalKeys) {
                var bestA: Pair<Int, Int>? = null
                var bestB: Pair<Int, Int>? = null
                var bestDist = maxBridge + 1
                for (i in comps.indices) {
                    val c1 = comps[i]
                    for (j in (i + 1) until comps.size) {
                        val c2 = comps[j]
                        for (a in c1) {
                            for (b in c2) {
                                val d = hexAxialDistance(a.first, a.second, b.first, b.second)
                                if (d < bestDist) {
                                    bestDist = d
                                    bestA = a
                                    bestB = b
                                    if (d <= 2) break
                                }
                            }
                            if (bestDist <= 2) break
                        }
                    }
                }
                if (bestA == null || bestB == null || bestDist <= 1) break
                val aq = bestA.first
                val ar = bestA.second
                val bq = bestB.first
                val br = bestB.second
                val aS = -aq - ar
                val bS = -bq - br
                for (step in 1 until bestDist) {
                    val frac = step.toDouble() / bestDist.toDouble()
                    val fq = aq + (bq - aq) * frac + 1e-6
                    val fr = ar + (br - ar) * frac + 1e-6
                    val fs = aS + (bS - aS) * frac - 2e-6
                    var rq = fq.roundToInt()
                    var rr = fr.roundToInt()
                    val rs = fs.roundToInt()
                    val qd = kotlin.math.abs(rq - fq)
                    val rd = kotlin.math.abs(rr - fr)
                    val sd = kotlin.math.abs(rs - fs)
                    if (qd > rd && qd > sd) {
                        rq = -rr - rs
                    } else if (rd > sd) {
                        rr = -rq - rs
                    }
                    val cell = rq to rr
                    if (cells.add(cell)) {
                        if (!isCoveredByCoarserGreen(rq, rr, tier, keySet) && keySet.size < maxTotalKeys) {
                            keySet.add(makeSpHexKey(tier, rq, rr))
                        }
                    }
                }
                comps = buildHexComponents(cells)
            }

            // B) Colar grupos finos até a borda da área macro próxima (até 4 hexágonos)
            if (tIdx < HEX_TIERS_FINE_TO_COARSE.size - 1) {
                for (comp in buildHexComponents(cells)) {
                    if (keySet.size >= maxTotalKeys) break
                    val alreadyTouchesCoarser = comp.any { c ->
                        isCoveredByCoarserGreen(c.first, c.second, tier, keySet) ||
                            HEX_AXIAL_DIRS.any { d ->
                                isCoveredByCoarserGreen(c.first + d.first, c.second + d.second, tier, keySet)
                            }
                    }
                    if (alreadyTouchesCoarser) continue

                    val parent = HashMap<Pair<Int, Int>, Pair<Int, Int>?>()
                    val distMap = HashMap<Pair<Int, Int>, Int>()
                    val queue = java.util.ArrayDeque<Pair<Int, Int>>()
                    for (c in comp) {
                        parent[c] = null
                        distMap[c] = 0
                        queue.add(c)
                    }
                    var bridgeEnd: Pair<Int, Int>? = null
                    while (queue.isNotEmpty() && bridgeEnd == null) {
                        val cur = queue.removeFirst()
                        val dist = distMap[cur] ?: 0
                        if (dist >= 4) continue
                        for (d in HEX_AXIAL_DIRS) {
                            val nb = (cur.first + d.first) to (cur.second + d.second)
                            if (nb in parent) continue
                            parent[nb] = cur
                            distMap[nb] = dist + 1
                            if (isCoveredByCoarserGreen(nb.first, nb.second, tier, keySet)) {
                                bridgeEnd = cur
                                break
                            }
                            queue.add(nb)
                        }
                    }
                    var walk = bridgeEnd
                    while (walk != null && walk !in cells) {
                        cells.add(walk)
                        if (keySet.size < maxTotalKeys) {
                            keySet.add(makeSpHexKey(tier, walk.first, walk.second))
                        }
                        walk = parent[walk]
                    }
                }
            }

            // C) Preencher lacunas cercadas por >= 4 vizinhos verdes
            repeat(2) {
                if (keySet.size >= maxTotalKeys) return@repeat
                val candidates = LinkedHashSet<Pair<Int, Int>>()
                for (c in cells) {
                    for (d in HEX_AXIAL_DIRS) {
                        val nb = (c.first + d.first) to (c.second + d.second)
                        if (nb !in cells && !isCoveredByCoarserGreen(nb.first, nb.second, tier, keySet)) {
                            candidates.add(nb)
                        }
                    }
                }
                var added = false
                for (cand in candidates) {
                    var greenNeighbors = 0
                    for (d in HEX_AXIAL_DIRS) {
                        val nb = (cand.first + d.first) to (cand.second + d.second)
                        if (nb in cells || isCoveredByCoarserGreen(nb.first, nb.second, tier, keySet)) {
                            greenNeighbors++
                        }
                    }
                    if (greenNeighbors >= 4) {
                        cells.add(cand)
                        if (keySet.size < maxTotalKeys) {
                            keySet.add(makeSpHexKey(tier, cand.first, cand.second))
                        }
                        added = true
                    }
                }
                if (!added) return@repeat
            }
        }
        return keySet
    }

    fun sanitizeSpHexKeys(rawKeys: Set<String>): LinkedHashSet<String> {
        if (rawKeys.isEmpty()) return linkedSetOf()
        if (rawKeys.any { it.startsWith("!") }) {
            return healAndJoinSpHexKeys(rawKeys)
        }
        val clean = LinkedHashSet<String>()
        for (rk in rawKeys) {
            val parsed = parseSpHexKey(rk) ?: continue
            clean.add(makeSpHexKey(parsed.first, parsed.second, parsed.third))
        }
        return clean
    }

    /**
     * Desmarca um hexágono limpo sem criar recortes vermelhos:
     * se ele estiver coberto por um hexágono macro maior, subdivide apenas os blocos que cobrem o ponto
     * preservando o entorno verde e deixando somente o hexágono clicado em branco.
     */
    fun unmarkSpHexCleanly(
        keySet: LinkedHashSet<String>,
        tier: String,
        q: Int,
        r: Int,
        maxTotalKeys: Int = 4000
    ) {
        val myIdx = HEX_TIERS_FINE_TO_COARSE.indexOf(tier)
        if (myIdx < 0) return
        val spacing = spacingForHexMode(tier)
        val (tLat, tLng) = hexCenterLatLng(q, r, SP_CENTER_LAT, SP_CENTER_LNG, spacing)

        // Subdivide qualquer camada macro mais ampla que contenha (tLat, tLng)
        for (i in (HEX_TIERS_FINE_TO_COARSE.size - 1) downTo (myIdx + 1)) {
            val ct = HEX_TIERS_FINE_TO_COARSE[i]
            val ctSpacing = spacingForHexMode(ct)
            val (cq, cr) = latLngToHexAxial(tLat, tLng, SP_CENTER_LAT, SP_CENTER_LNG, ctSpacing)
            val coarseKey = makeSpHexKey(ct, cq, cr)
            if (!keySet.remove(coarseKey)) continue

            val subTier = HEX_TIERS_FINE_TO_COARSE[i - 1]
            val subSpacing = spacingForHexMode(subTier)
            val (centerSubQ, centerSubR) = latLngToHexAxial(tLat, tLng, SP_CENTER_LAT, SP_CENTER_LNG, subSpacing)
            val rad = kotlin.math.ceil(ctSpacing / subSpacing).toInt() + 2
            for (dq in -rad..rad) {
                for (dr in -rad..rad) {
                    val sq = centerSubQ + dq
                    val sr = centerSubR + dr
                    val (sLat, sLng) = hexCenterLatLng(sq, sr, SP_CENTER_LAT, SP_CENTER_LNG, subSpacing)
                    val owner = latLngToHexAxial(sLat, sLng, SP_CENTER_LAT, SP_CENTER_LNG, ctSpacing)
                    if (owner.first == cq && owner.second == cr) {
                        val subKey = makeSpHexKey(subTier, sq, sr)
                        if (keySet.size < maxTotalKeys) {
                            keySet.add(subKey)
                        }
                    }
                }
            }
        }

        // Remove o próprio hexágono e eventuais chaves mais finas dentro dele
        val targetKey = makeSpHexKey(tier, q, r)
        keySet.remove(targetKey)
        if (myIdx > 0) {
            val toRemove = mutableListOf<String>()
            for (existing in keySet) {
                val ep = parseSpHexKey(existing) ?: continue
                val epIdx = HEX_TIERS_FINE_TO_COARSE.indexOf(ep.first)
                if (epIdx in 0 until myIdx) {
                    val epSpacing = spacingForHexMode(ep.first)
                    val (eLat, eLng) = hexCenterLatLng(ep.second, ep.third, SP_CENTER_LAT, SP_CENTER_LNG, epSpacing)
                    val owner = latLngToHexAxial(eLat, eLng, SP_CENTER_LAT, SP_CENTER_LNG, spacing)
                    if (owner.first == q && owner.second == r) {
                        toRemove.add(existing)
                    }
                }
            }
            keySet.removeAll(toRemove.toSet())
        }
    }

    fun applySpHexBrush(
        currentKeys: Set<String>,
        tier: String,
        centerQ: Int,
        centerR: Int,
        brushRadius: Int,
        paintAdd: Boolean,
        maxTotalKeys: Int = 4000
    ): LinkedHashSet<String> {
        val nextSet = LinkedHashSet<String>()
        for (rk in currentKeys) {
            val parsed = parseSpHexKey(rk) ?: continue
            nextSet.add(makeSpHexKey(parsed.first, parsed.second, parsed.third))
        }
        val affected = spBrushHexKeys(tier, centerQ, centerR, brushRadius)

        if (paintAdd) {
            // Toque simples (1 hex) em um hexágono já verde desmarca a região limpa
            if (brushRadius == 0) {
                val targetKey = makeSpHexKey(tier, centerQ, centerR)
                val alreadyActive = targetKey in nextSet || isCoveredByCoarserGreen(centerQ, centerR, tier, nextSet)
                if (alreadyActive) {
                    unmarkSpHexCleanly(nextSet, tier, centerQ, centerR, maxTotalKeys)
                    return nextSet
                }
            }

            val spacing = spacingForHexMode(tier)
            for (key in affected) {
                val parsed = parseSpHexKey(key) ?: continue
                val (hcLat, hcLng) = hexCenterLatLng(parsed.second, parsed.third, SP_CENTER_LAT, SP_CENTER_LNG, spacing)
                if (!isLatLngInPreferredHex(hcLat, hcLng, nextSet, tier)) {
                    if (nextSet.size < maxTotalKeys) nextSet.add(key)
                }
            }
            return healAndJoinSpHexKeys(nextSet, maxTotalKeys)
        } else {
            for (key in affected) {
                val parsed = parseSpHexKey(key) ?: continue
                unmarkSpHexCleanly(nextSet, parsed.first, parsed.second, parsed.third, maxTotalKeys)
            }
            return nextSet
        }
    }

    private fun isPointInPolygonLatLng(
        lat: Double,
        lng: Double,
        polygon: List<Pair<Double, Double>>
    ): Boolean {
        if (polygon.size < 3) return false
        var inside = false
        var j = polygon.size - 1
        for (i in polygon.indices) {
            val yi = polygon[i].first
            val xi = polygon[i].second
            val yj = polygon[j].first
            val xj = polygon[j].second
            val intersects = ((yi > lat) != (yj > lat)) &&
                (lng < (xj - xi) * (lat - yi) / ((yj - yi).let { if (kotlin.math.abs(it) < 1e-12) 1e-12 else it }) + xi)
            if (intersects) inside = !inside
            j = i
        }
        return inside
    }

    /**
     * Preenche todos os hexágonos dentro e ao longo da borda de um polígono fechado desenhado à mão.
     */
    fun fillPolygonSpHexKeys(
        currentKeys: Set<String>,
        requestedTier: String,
        polygon: List<Pair<Double, Double>>,
        maxTotalKeys: Int = 4000
    ): LinkedHashSet<String> {
        val nextSet = sanitizeSpHexKeys(currentKeys)
        if (polygon.size < 3) return nextSet

        var minLat = polygon[0].first
        var maxLat = polygon[0].first
        var minLng = polygon[0].second
        var maxLng = polygon[0].second
        for (p in polygon) {
            if (p.first < minLat) minLat = p.first
            if (p.first > maxLat) maxLat = p.first
            if (p.second < minLng) minLng = p.second
            if (p.second > maxLng) maxLng = p.second
        }

        // Escolhe a camada pedida ou sobe automaticamente se o polígono for gigantesco para evitar excesso de células micro
        var effectiveTier = if (requestedTier in HEX_TIERS_FINE_TO_COARSE) requestedTier else "z"
        var startIdx = HEX_TIERS_FINE_TO_COARSE.indexOf(effectiveTier).coerceAtLeast(0)
        var spacing = spacingForHexMode(effectiveTier)
        var minQ = 0
        var maxQ = 0
        var minR = 0
        var maxR = 0

        for (tIdx in startIdx until HEX_TIERS_FINE_TO_COARSE.size) {
            effectiveTier = HEX_TIERS_FINE_TO_COARSE[tIdx]
            spacing = spacingForHexMode(effectiveTier)
            val nw = latLngToHexAxial(maxLat, minLng, SP_CENTER_LAT, SP_CENTER_LNG, spacing)
            val se = latLngToHexAxial(minLat, maxLng, SP_CENTER_LAT, SP_CENTER_LNG, spacing)
            val ne = latLngToHexAxial(maxLat, maxLng, SP_CENTER_LAT, SP_CENTER_LNG, spacing)
            val sw = latLngToHexAxial(minLat, minLng, SP_CENTER_LAT, SP_CENTER_LNG, spacing)
            minQ = minOf(nw.first, se.first, ne.first, sw.first) - 1
            maxQ = maxOf(nw.first, se.first, ne.first, sw.first) + 1
            minR = minOf(nw.second, se.second, ne.second, sw.second) - 1
            maxR = maxOf(nw.second, se.second, ne.second, sw.second) + 1
            val cellsCount = (maxQ - minQ + 1L) * (maxR - minR + 1L)
            if (cellsCount <= 2600L || tIdx == HEX_TIERS_FINE_TO_COARSE.lastIndex) {
                break
            }
        }

        val polyCells = LinkedHashSet<Pair<Int, Int>>()
        val metersPerDegLat = 111_320.0
        val metersPerDegLng = 111_320.0 * cos(Math.toRadians(SP_CENTER_LAT)).coerceAtLeast(0.1)

        // 1) Marca hexágonos interceptados pela borda do desenho
        for (i in polygon.indices) {
            val a = polygon[i]
            val b = polygon[(i + 1) % polygon.size]
            val dy = (b.first - a.first) * metersPerDegLat
            val dx = (b.second - a.second) * metersPerDegLng
            val distMeters = sqrt(dx * dx + dy * dy)
            val steps = kotlin.math.ceil(distMeters / (spacing * 0.35)).toInt().coerceIn(1, 320)
            for (s in 0..steps) {
                val t = s.toDouble() / steps.toDouble()
                val pLat = a.first + (b.first - a.first) * t
                val pLng = a.second + (b.second - a.second) * t
                polyCells.add(latLngToHexAxial(pLat, pLng, SP_CENTER_LAT, SP_CENTER_LNG, spacing))
            }
        }

        // 2) Preenche todos os hexágonos cujo centro cai dentro do polígono fechado
        val padLat = (spacing * 0.6) / metersPerDegLat
        val padLng = (spacing * 0.6) / metersPerDegLng
        var checked = 0
        for (r in minR..maxR) {
            if (checked > 3600) break
            for (q in minQ..maxQ) {
                checked++
                if (checked > 3600) break
                val cell = q to r
                if (cell in polyCells) continue
                val (cLat, cLng) = hexCenterLatLng(q, r, SP_CENTER_LAT, SP_CENTER_LNG, spacing)
                if (cLat < minLat - padLat || cLat > maxLat + padLat ||
                    cLng < minLng - padLng || cLng > maxLng + padLng
                ) {
                    continue
                }
                if (isPointInPolygonLatLng(cLat, cLng, polygon)) {
                    polyCells.add(cell)
                }
            }
        }

        for ((q, r) in polyCells) {
            if (nextSet.size >= maxTotalKeys) break
            val (hcLat, hcLng) = hexCenterLatLng(q, r, SP_CENTER_LAT, SP_CENTER_LNG, spacing)
            if (!isLatLngInPreferredHex(hcLat, hcLng, nextSet, effectiveTier)) {
                nextSet.add(makeSpHexKey(effectiveTier, q, r))
            }
        }

        return healAndJoinSpHexKeys(nextSet, maxTotalKeys)
    }

    val SP_REGION_PRESETS: List<SpRegionPreset> = listOf(
        // Centro
        SpRegionPreset("centro_se", "Centro Histórico / Sé", "Centro", -23.5505, -46.6333, "c", 13.0),
        SpRegionPreset("republica", "República / Sta. Cecília", "Centro", -23.5431, -46.6433, "c", 13.5),
        SpRegionPreset("vila_buarque", "Vila Buarque / Mackenzie", "Centro", -23.5469, -46.6508, "c", 13.5),
        SpRegionPreset("higienopolis", "Higienópolis / Pacaembu", "Centro", -23.5453, -46.6606, "c", 13.5),
        SpRegionPreset("consolacao", "Consolação / Bela Vista", "Centro", -23.5569, -46.6531, "c", 13.5),
        SpRegionPreset("bexiga", "Bexiga / Morro dos Ingleses", "Centro", -23.5594, -46.6464, "c", 13.5),
        SpRegionPreset("paulista", "Av. Paulista / Jardins", "Centro", -23.5614, -46.6559, "c", 13.5),
        SpRegionPreset("liberdade", "Liberdade / Aclimação", "Centro", -23.5665, -46.6345, "c", 13.5),
        SpRegionPreset("glicerio", "Glicério / Lavapés", "Centro", -23.5586, -46.6257, "c", 13.5),
        SpRegionPreset("bras", "Brás / Pari", "Centro", -23.5427, -46.6152, "c", 13.5),
        SpRegionPreset("caninde", "Canindé", "Centro", -23.5269, -46.6208, "c", 13.5),
        SpRegionPreset("bom_retiro", "Bom Retiro / Luz", "Centro", -23.5284, -46.6368, "c", 13.5),
        SpRegionPreset("campos_eliseos", "Campos Elíseos / Sta. Ifigênia", "Centro", -23.5364, -46.6435, "c", 13.5),
        SpRegionPreset("cambuci", "Cambuci", "Centro", -23.5653, -46.6194, "c", 13.5),
        // Zona Sul
        SpRegionPreset("jardim_paulista", "Jardim Paulista / Jd. Europa", "Zona Sul", -23.5718, -46.6669, "c", 13.5),
        SpRegionPreset("ibirapuera", "Parque Ibirapuera / Indianópolis", "Zona Sul", -23.5882, -46.6579, "c", 13.5),
        SpRegionPreset("paraiso", "Paraíso", "Zona Sul", -23.5754, -46.6416, "c", 13.5),
        SpRegionPreset("vila_mariana", "Vila Mariana", "Zona Sul", -23.5892, -46.6347, "c", 13.5),
        SpRegionPreset("chacara_klabin", "Chácara Klabin / Vila Clementino", "Zona Sul", -23.5931, -46.6285, "c", 13.5),
        SpRegionPreset("moema", "Moema", "Zona Sul", -23.6012, -46.6657, "c", 13.5),
        SpRegionPreset("vila_nova_conceicao", "Vila Nova Conceição", "Zona Sul", -23.5919, -46.6725, "c", 13.5),
        SpRegionPreset("itaim_bibi", "Itaim Bibi", "Zona Sul", -23.5844, -46.6786, "c", 13.5),
        SpRegionPreset("vila_olimpia", "Vila Olímpia", "Zona Sul", -23.5955, -46.6852, "c", 13.5),
        SpRegionPreset("brooklin", "Brooklin", "Zona Sul", -23.6105, -46.6897, "c", 13.5),
        SpRegionPreset("campo_belo", "Campo Belo", "Zona Sul", -23.6213, -46.6697, "c", 13.5),
        SpRegionPreset("congonhas", "Aeroporto Congonhas", "Zona Sul", -23.6261, -46.6564, "c", 13.5),
        SpRegionPreset("mirandopolis", "Mirandópolis / Pça. da Árvore", "Zona Sul", -23.6105, -46.6391, "c", 13.5),
        SpRegionPreset("saude", "Saúde / Bosque da Saúde", "Zona Sul", -23.6184, -46.6335, "c", 13.5),
        SpRegionPreset("ipiranga", "Ipiranga", "Zona Sul", -23.5868, -46.6095, "c", 13.5),
        SpRegionPreset("cursino", "Cursino / Saúde Sul", "Zona Sul", -23.6295, -46.6152, "c", 13.0),
        SpRegionPreset("sacoma", "Sacomã / Anchieta", "Zona Sul", -23.6114, -46.5978, "c", 13.0),
        SpRegionPreset("vila_mascote", "Vila Mascote / Sta. Catarina", "Zona Sul", -23.6435, -46.6584, "c", 13.0),
        SpRegionPreset("jabaquara", "Jabaquara / Conceição", "Zona Sul", -23.6462, -46.6413, "d", 12.5),
        SpRegionPreset("cidade_ademar", "Cidade Ademar / Cupecê", "Zona Sul", -23.6716, -46.6568, "d", 12.5),
        SpRegionPreset("pedreira", "Pedreira / Balneário Mar Paulista", "Zona Sul", -23.6946, -46.6551, "d", 12.0),
        SpRegionPreset("morumbi", "Morumbi / Real Parque", "Zona Sul", -23.6001, -46.7165, "d", 12.5),
        SpRegionPreset("vila_andrade", "Vila Andrade / Panamby", "Zona Sul", -23.6275, -46.7318, "c", 13.0),
        SpRegionPreset("santo_amaro", "Santo Amaro / Chác. Sto. Antônio", "Zona Sul", -23.6487, -46.7062, "d", 12.5),
        SpRegionPreset("socorro", "Socorro / Largo Treze", "Zona Sul", -23.6665, -46.7067, "c", 13.0),
        SpRegionPreset("interlagos", "Interlagos / Autódromo", "Zona Sul", -23.6869, -46.7009, "d", 12.5),
        SpRegionPreset("cidade_dutra", "Cidade Dutra", "Zona Sul", -23.7116, -46.6974, "d", 12.0),
        SpRegionPreset("grajau", "Grajaú", "Zona Sul", -23.7483, -46.6836, "e", 11.0),
        SpRegionPreset("parelheiros", "Parelheiros", "Zona Sul", -23.8273, -46.7279, "e", 10.5),
        SpRegionPreset("campo_limpo", "Campo Limpo", "Zona Sul", -23.6462, -46.7623, "d", 12.5),
        SpRegionPreset("capao_redondo", "Capão Redondo", "Zona Sul", -23.6694, -46.7745, "d", 12.0),
        SpRegionPreset("jardim_angela", "Jardim Ângela / M'Boi Mirim", "Zona Sul", -23.6941, -46.7712, "d", 12.0),
        // Zona Oeste
        SpRegionPreset("pinheiros", "Pinheiros / Faria Lima", "Zona Oeste", -23.5673, -46.6939, "c", 13.5),
        SpRegionPreset("vila_madalena", "Vila Madalena / Sumarezinho", "Zona Oeste", -23.5533, -46.6915, "c", 13.5),
        SpRegionPreset("alto_pinheiros", "Alto de Pinheiros / Villa-Lobos", "Zona Oeste", -23.5508, -46.7138, "c", 13.0),
        SpRegionPreset("perdizes", "Perdizes / Sumaré", "Zona Oeste", -23.5356, -46.6789, "c", 13.5),
        SpRegionPreset("pompeia", "Pompeia / Bourbon", "Zona Oeste", -23.5295, -46.6845, "c", 13.5),
        SpRegionPreset("agua_branca", "Água Branca", "Zona Oeste", -23.5245, -46.6761, "c", 13.5),
        SpRegionPreset("barra_funda", "Barra Funda / Memorial", "Zona Oeste", -23.5256, -46.6673, "c", 13.5),
        SpRegionPreset("lapa", "Lapa / Alto da Lapa", "Zona Oeste", -23.5218, -46.7024, "c", 13.5),
        SpRegionPreset("vila_romana", "Vila Romana / City Lapa", "Zona Oeste", -23.5318, -46.7056, "c", 13.5),
        SpRegionPreset("vila_leopoldina", "Vila Leopoldina", "Zona Oeste", -23.5269, -46.7312, "c", 13.5),
        SpRegionPreset("vila_anastacio", "Vila Anastácio / Anastácio", "Zona Oeste", -23.5112, -46.7279, "c", 13.0),
        SpRegionPreset("butanta", "Butantã / USP", "Zona Oeste", -23.5718, -46.7192, "d", 12.5),
        SpRegionPreset("caxingui", "Caxingui / Previdência", "Zona Oeste", -23.5784, -46.7224, "c", 13.0),
        SpRegionPreset("vila_sonia", "Vila Sônia", "Zona Oeste", -23.5975, -46.7385, "c", 13.0),
        SpRegionPreset("bonfiglioli", "Jardim Bonfiglioli / Rio Pequeno", "Zona Oeste", -23.5746, -46.7495, "c", 13.0),
        SpRegionPreset("raposo_tavares", "Raposo Tavares (Km 14–18)", "Zona Oeste", -23.5887, -46.7745, "d", 12.0),
        SpRegionPreset("jaguare", "Jaguaré", "Zona Oeste", -23.5453, -46.7469, "c", 13.0),
        SpRegionPreset("pirituba", "Pirituba / São Domingos", "Zona Oeste", -23.4882, -46.7279, "d", 12.5),
        SpRegionPreset("jaragua", "Jaraguá / Perus", "Zona Oeste", -23.4508, -46.7468, "d", 12.0),
        // Zona Norte
        SpRegionPreset("serra_cantareira", "Serra da Cantareira (Toda)", "Zona Norte", -23.4375, -46.6365, "e", 10.0),
        SpRegionPreset("santana", "Santana", "Zona Norte", -23.5028, -46.6258, "c", 13.0),
        SpRegionPreset("agua_fria", "Água Fria / Jardim França", "Zona Norte", -23.4878, -46.6232, "c", 13.0),
        SpRegionPreset("parada_inglesa", "Parada Inglesa / Jd. São Paulo", "Zona Norte", -23.4871, -46.6095, "c", 13.0),
        SpRegionPreset("tucuruvi", "Tucuruvi / Vila Mazzei", "Zona Norte", -23.4796, -46.6031, "c", 13.0),
        SpRegionPreset("mandaqui", "Mandaqui / Horto Florestal", "Zona Norte", -23.4748, -46.6433, "d", 12.5),
        SpRegionPreset("lauzane", "Lauzane Paulista", "Zona Norte", -23.4792, -46.6524, "c", 13.0),
        SpRegionPreset("tremembe", "Tremembé / Jaçanã", "Zona Norte", -23.4577, -46.5975, "d", 12.5),
        SpRegionPreset("vila_gustavo", "Vila Gustavo / Vila Medeiros", "Zona Norte", -23.4856, -46.5887, "c", 13.0),
        SpRegionPreset("edu_chaves", "Parque Edu Chaves", "Zona Norte", -23.4922, -46.5724, "c", 13.0),
        SpRegionPreset("imirim", "Imirim / Parque Peruche", "Zona Norte", -23.4953, -46.6468, "c", 13.0),
        SpRegionPreset("casa_verde", "Casa Verde", "Zona Norte", -23.5078, -46.6556, "c", 13.0),
        SpRegionPreset("limao", "Limão", "Zona Norte", -23.5042, -46.6736, "c", 13.0),
        SpRegionPreset("freguesia_o", "Freguesia do Ó", "Zona Norte", -23.4959, -46.6967, "c", 13.0),
        SpRegionPreset("cachoeirinha", "Cachoeirinha / Vila Nova", "Zona Norte", -23.4694, -46.6689, "c", 13.0),
        SpRegionPreset("brasilandia", "Brasilândia", "Zona Norte", -23.4614, -46.6916, "d", 12.5),
        SpRegionPreset("vila_guilherme", "Vila Guilherme", "Zona Norte", -23.5131, -46.6079, "c", 13.0),
        SpRegionPreset("vila_maria", "Vila Maria", "Zona Norte", -23.5122, -46.5889, "c", 13.0),
        SpRegionPreset("tiete_anhembi", "Rod. Tietê / Anhembi / Expo Center Norte", "Zona Norte", -23.5159, -46.6247, "c", 13.5),
        // Zona Leste
        SpRegionPreset("mooca", "Mooca / Parque da Mooca", "Zona Leste", -23.5553, -46.5961, "c", 13.5),
        SpRegionPreset("belem_bresser", "Belém / Bresser", "Zona Leste", -23.5419, -46.5939, "c", 13.5),
        SpRegionPreset("agua_rasa", "Água Rasa", "Zona Leste", -23.5646, -46.5786, "c", 13.0),
        SpRegionPreset("tatuape", "Tatuapé", "Zona Leste", -23.5401, -46.5766, "c", 13.0),
        SpRegionPreset("carrao", "Carrão / Vila Carrão", "Zona Leste", -23.5446, -46.5442, "c", 13.0),
        SpRegionPreset("analia_franco", "Anália Franco", "Zona Leste", -23.5597, -46.5644, "c", 13.0),
        SpRegionPreset("vila_formosa", "Vila Formosa", "Zona Leste", -23.5681, -46.5484, "c", 13.0),
        SpRegionPreset("vila_prudente", "Vila Prudente / Alpina", "Zona Leste", -23.5835, -46.5819, "c", 13.0),
        SpRegionPreset("sao_lucas", "Parque São Lucas / Vila Ema", "Zona Leste", -23.5912, -46.5508, "c", 13.0),
        SpRegionPreset("sapopemba", "Sapopemba", "Zona Leste", -23.6032, -46.5122, "d", 12.5),
        SpRegionPreset("penha", "Penha / Cangaíba", "Zona Leste", -23.5249, -46.5442, "c", 13.0),
        SpRegionPreset("vila_matilde", "Vila Matilde / Patriarca", "Zona Leste", -23.5336, -46.5245, "c", 13.0),
        SpRegionPreset("guilhermina", "Guilhermina-Esperança / Vila Ré", "Zona Leste", -23.5292, -46.5082, "c", 13.0),
        SpRegionPreset("artur_alvim", "Artur Alvim", "Zona Leste", -23.5396, -46.4852, "c", 13.0),
        SpRegionPreset("aricanduva", "Aricanduva", "Zona Leste", -23.5665, -46.5142, "d", 12.5),
        SpRegionPreset("itaquera", "Itaquera / Arena Corinthians", "Zona Leste", -23.5425, -46.4562, "d", 12.5),
        SpRegionPreset("parque_carmo", "Parque do Carmo / Cidade Líder", "Zona Leste", -23.5734, -46.4848, "d", 12.5),
        SpRegionPreset("ermelino", "Ermelino Matarazzo / Ponte Rasa", "Zona Leste", -23.4956, -46.4892, "c", 13.0),
        SpRegionPreset("sao_miguel", "São Miguel Paulista", "Zona Leste", -23.4926, -46.4408, "d", 12.0),
        SpRegionPreset("itaim_paulista", "Itaim Paulista", "Zona Leste", -23.5015, -46.4018, "d", 12.0),
        SpRegionPreset("guaianases", "Guaianases", "Zona Leste", -23.5424, -46.4152, "d", 12.0),
        SpRegionPreset("sao_mateus", "São Mateus", "Zona Leste", -23.6096, -46.4731, "d", 12.0),
        SpRegionPreset("cidade_tiradentes", "Cidade Tiradentes", "Zona Leste", -23.5882, -46.4036, "d", 12.0),
        // Grande SP
        SpRegionPreset("gru_aeroporto", "Aeroporto de Guarulhos (GRU)", "Grande SP", -23.4356, -46.4731, "d", 12.0),
        SpRegionPreset("guarulhos_centro", "Guarulhos (Centro)", "Grande SP", -23.4543, -46.5333, "e", 10.5),
        SpRegionPreset("guarulhos_vila_galvao", "Guarulhos (Vila Galvão / Maia)", "Grande SP", -23.4568, -46.5542, "d", 12.0),
        SpRegionPreset("guarulhos_bonsucesso", "Guarulhos (Bonsucesso / Pimentas)", "Grande SP", -23.4184, -46.4012, "e", 11.0),
        SpRegionPreset("mairipora", "Mairiporã", "Grande SP", -23.3189, -46.5869, "e", 10.0),
        SpRegionPreset("caieiras", "Caieiras", "Grande SP", -23.3645, -46.7408, "e", 11.0),
        SpRegionPreset("franco_rocha", "Franco da Rocha", "Grande SP", -23.3282, -46.7274, "e", 11.0),
        SpRegionPreset("aruja", "Arujá", "Grande SP", -23.3965, -46.3214, "e", 11.0),
        SpRegionPreset("itaquaquecetuba", "Itaquaquecetuba", "Grande SP", -23.4862, -46.3484, "e", 11.0),
        SpRegionPreset("poa_ferraz", "Poá / Ferraz de Vasconcelos", "Grande SP", -23.5326, -46.3532, "d", 11.5),
        SpRegionPreset("suzano", "Suzano", "Grande SP", -23.5425, -46.3108, "e", 11.0),
        SpRegionPreset("mogi_cruzes", "Mogi das Cruzes", "Grande SP", -23.5228, -46.1883, "e", 10.5),
        SpRegionPreset("osasco", "Osasco", "Grande SP", -23.5325, -46.7917, "e", 11.0),
        SpRegionPreset("carapicuiba", "Carapicuíba", "Grande SP", -23.5228, -46.8358, "d", 12.0),
        SpRegionPreset("barueri_alphaville", "Barueri / Alphaville", "Grande SP", -23.4995, -46.8511, "e", 10.5),
        SpRegionPreset("santana_parnaiba", "Santana de Parnaíba", "Grande SP", -23.4439, -46.9178, "e", 10.5),
        SpRegionPreset("cotia_granja", "Cotia / Granja Viana", "Grande SP", -23.6022, -46.9194, "e", 10.5),
        SpRegionPreset("taboao_serra", "Taboão da Serra", "Grande SP", -23.6089, -46.7575, "d", 12.0),
        SpRegionPreset("embu_artes", "Embu das Artes", "Grande SP", -23.6489, -46.8522, "e", 11.0),
        SpRegionPreset("itapecerica", "Itapecerica da Serra", "Grande SP", -23.7172, -46.8492, "e", 11.0),
        SpRegionPreset("sao_caetano", "São Caetano do Sul", "Grande SP", -23.6229, -46.5548, "d", 12.0),
        SpRegionPreset("santo_andre", "Santo André", "Grande SP", -23.6639, -46.5383, "e", 11.0),
        SpRegionPreset("sao_bernardo", "São Bernardo do Campo", "Grande SP", -23.6914, -46.5646, "e", 11.0),
        SpRegionPreset("diadema", "Diadema", "Grande SP", -23.6865, -46.6205, "d", 12.0),
        SpRegionPreset("maua", "Mauá", "Grande SP", -23.6678, -46.4614, "e", 11.0)
    )

    fun isSpRegionPresetSelected(preset: SpRegionPreset, preferredKeys: Set<String>): Boolean {
        if (preferredKeys.isEmpty()) return false
        return isLatLngInPreferredHex(preset.lat, preset.lng, preferredKeys)
    }

    private fun unmarkSpPointCompletely(
        keySet: LinkedHashSet<String>,
        lat: Double,
        lng: Double,
        targetTier: String,
        maxTotalKeys: Int = 4000
    ) {
        val targetIdx = HEX_TIERS_FINE_TO_COARSE.indexOf(targetTier).coerceAtLeast(0)
        val (tq, tr) = latLngToHexAxial(lat, lng, SP_CENTER_LAT, SP_CENTER_LNG, spacingForHexMode(targetTier))
        unmarkSpHexCleanly(keySet, targetTier, tq, tr, maxTotalKeys)

        // Garante remoção de hexágonos mais finos (ex.: Bairro 500m / Micro) ou na borda que ainda cubram (lat, lng)
        for (i in 0 until HEX_TIERS_FINE_TO_COARSE.size) {
            val t = HEX_TIERS_FINE_TO_COARSE[i]
            val (cq, cr) = latLngToHexAxial(lat, lng, SP_CENTER_LAT, SP_CENTER_LNG, spacingForHexMode(t))
            val k = makeSpHexKey(t, cq, cr)
            val ex = "!$k"
            if (i <= targetIdx) {
                keySet.remove(k)
                keySet.remove(ex)
            } else if (k in keySet || ex in keySet) {
                unmarkSpHexCleanly(keySet, t, cq, cr, maxTotalKeys)
            }
        }
    }

    fun toggleSpRegionPreset(
        currentKeys: Set<String>,
        preset: SpRegionPreset,
        select: Boolean,
        maxTotalKeys: Int = 4000
    ): LinkedHashSet<String> {
        val nextSet = sanitizeSpHexKeys(currentKeys)
        val spacing = spacingForHexMode(preset.tier)
        val (q, r) = latLngToHexAxial(preset.lat, preset.lng, SP_CENTER_LAT, SP_CENTER_LNG, spacing)
        return if (select) {
            val key = makeSpHexKey(preset.tier, q, r)
            if (nextSet.size < maxTotalKeys) nextSet.add(key)
            healAndJoinSpHexKeys(nextSet, maxTotalKeys)
        } else {
            unmarkSpPointCompletely(nextSet, preset.lat, preset.lng, preset.tier, maxTotalKeys)
            nextSet
        }
    }

    fun applySpRegionPresetsBatch(
        currentKeys: Set<String>,
        presets: List<SpRegionPreset>,
        select: Boolean,
        maxTotalKeys: Int = 4000
    ): LinkedHashSet<String> {
        val nextSet = sanitizeSpHexKeys(currentKeys)
        if (presets.isEmpty()) return nextSet
        return if (select) {
            for (preset in presets) {
                val (q, r) = latLngToHexAxial(
                    preset.lat,
                    preset.lng,
                    SP_CENTER_LAT,
                    SP_CENTER_LNG,
                    spacingForHexMode(preset.tier)
                )
                if (nextSet.size < maxTotalKeys) {
                    nextSet.add(makeSpHexKey(preset.tier, q, r))
                }
            }
            healAndJoinSpHexKeys(nextSet, maxTotalKeys)
        } else {
            for (preset in presets) {
                unmarkSpPointCompletely(nextSet, preset.lat, preset.lng, preset.tier, maxTotalKeys)
            }
            nextSet
        }
    }

    fun buildSummaryKpis(context: Context): RideSummaryKpis =
        buildSummaryKpisFromCards(loadCards(context))

    fun buildSummaryKpisFromCards(
        cards: List<SavedRideCard>,
        period: String = "ALL",
        nowMs: Long = System.currentTimeMillis()
    ): RideSummaryKpis {
        val scoped = filterCardsByPeriod(cards, period, nowMs)
        if (scoped.isEmpty()) {
            return RideSummaryKpis(
                totalAnalyzed = 0,
                acceptedCount = 0,
                greenRatePct = 0,
                avgPerHourBRL = 0.0,
                avgPerKmBRL = 0.0
            )
        }
        val greenCount = scoped.count { it.calc.verdict == RideVerdict.GREEN }
        val greenPct = ((greenCount * 100.0) / scoped.size).roundToInt().coerceIn(0, 100)
        val (avgHour, avgKm) = computeWeightedPerHourAndKm(scoped)
        return RideSummaryKpis(
            totalAnalyzed = scoped.size,
            acceptedCount = scoped.count { it.decision == "ACCEPTED" },
            greenRatePct = greenPct,
            avgPerHourBRL = avgHour,
            avgPerKmBRL = avgKm
        )
    }

    fun buildHeatmapHexZones(context: Context, filterHour: Int? = null): List<HeatmapHexZone> =
        buildHeatmapHexZonesFromCards(loadCards(context), filterHour)

    fun buildHeatmapHexZonesFromCards(cardsInput: List<SavedRideCard>, filterHour: Int? = null): List<HeatmapHexZone> {
        val allCards = dedupeCardsForStats(cardsInput).filter { card ->
            if (filterHour == null) true
            else Calendar.getInstance().apply { timeInMillis = card.offer.timestamp }.get(Calendar.HOUR_OF_DAY) == filterHour
        }
        if (allCards.isEmpty()) return emptyList()

        val acceptedWithGps = allCards.filter {
            it.decision == "ACCEPTED" && it.offer.originLat != null && it.offer.originLng != null
        }

        // Quando há coordenadas GPS, agrupa exatamente em hexágonos de 500 metros
        if (acceptedWithGps.isNotEmpty()) {
            val refLat = acceptedWithGps.first().offer.originLat!!
            val refLng = acceptedWithGps.first().offer.originLng!!
            val gpsGrouped = linkedMapOf<Pair<Int, Int>, MutableList<SavedRideCard>>()
            for (card in allCards) {
                val lat = card.offer.originLat ?: continue
                val lng = card.offer.originLng ?: continue
                val cell = latLngToHex500m(lat, lng, refLat, refLng)
                gpsGrouped.getOrPut(cell) { mutableListOf() }.add(card)
            }

            val rawGps = gpsGrouped.entries.mapNotNull { (cell, cards) ->
                val accepted = cards.filter { it.decision == "ACCEPTED" }
                if (accepted.isEmpty()) return@mapNotNull null

                val bestName = accepted
                    .mapNotNull { resolveHeatmapRegion(it) }
                    .groupingBy { it }
                    .eachCount()
                    .maxByOrNull { it.value }
                    ?.key ?: "Setor 500m"

                val totalOffers = cards.size
                val acceptedCount = accepted.size
                val acceptRatePct = ((acceptedCount * 100.0) / totalOffers.coerceAtLeast(1)).toInt().coerceIn(1, 100)
                val (avgPerHour, avgPerKm) = computeWeightedPerHourAndKm(accepted)
                val totalNet = accepted.sumOf { it.calc.netProfitBRL }
                val peakHour = accepted
                    .map { Calendar.getInstance().apply { timeInMillis = it.offer.timestamp }.get(Calendar.HOUR_OF_DAY) }
                    .groupingBy { it }
                    .eachCount()
                    .maxByOrNull { it.value }
                    ?.key ?: 0

                Pair(
                    Triple(cell.first, cell.second, bestName),
                    Pair(
                        listOf(acceptedCount, totalOffers, acceptRatePct, peakHour),
                        Triple(avgPerHour, avgPerKm, totalNet)
                    )
                )
            }

            if (rawGps.isNotEmpty()) {
                val maxAccepted = rawGps.maxOf { it.second.first[0] }.coerceAtLeast(1).toFloat()
                return rawGps
                    .map { (meta, stats) ->
                        val ints = stats.first
                        val doubles = stats.second
                        val rateNorm = ints[2] / 100f
                        val volNorm = ints[0] / maxAccepted
                        val heatScore = (rateNorm * 0.52f + volNorm * 0.48f).coerceIn(0.08f, 1.0f)
                        val (cLat, cLng) = hexCenterLatLng500m(meta.first, meta.second, refLat, refLng)
                        HeatmapHexZone(
                            region = meta.third,
                            acceptedCount = ints[0],
                            totalOffers = ints[1],
                            acceptRatePct = ints[2],
                            avgPerHour = doubles.first,
                            avgPerKm = doubles.second,
                            totalNetBRL = doubles.third,
                            peakHour = ints[3],
                            heatScore = heatScore,
                            hexQ = meta.first,
                            hexR = meta.second,
                            hasGps = true,
                            centerLat = cLat,
                            centerLng = cLng
                        )
                    }
                    .sortedWith(
                        compareByDescending<HeatmapHexZone> { it.heatScore }
                            .thenByDescending { it.acceptedCount }
                            .thenByDescending { it.acceptRatePct }
                    )
                    .take(40)
            }
        }

        // Fallback para corridas antigas sem GPS salvo (agrupadas por bairro)
        val grouped = linkedMapOf<String, MutableList<SavedRideCard>>()
        val displayNames = mutableMapOf<String, String>()
        for (card in allCards) {
            val region = resolveHeatmapRegion(card) ?: continue
            val key = region.lowercase(Locale.ROOT)
            displayNames.putIfAbsent(key, region)
            grouped.getOrPut(key) { mutableListOf() }.add(card)
        }

        val rawZones = grouped.entries.mapNotNull { (key, cards) ->
            val accepted = cards.filter { it.decision == "ACCEPTED" }
            if (accepted.isEmpty()) return@mapNotNull null

            val totalOffers = cards.size
            val acceptedCount = accepted.size
            val acceptRatePct = ((acceptedCount * 100.0) / totalOffers.coerceAtLeast(1)).toInt().coerceIn(1, 100)
            val (avgPerHour, avgPerKm) = computeWeightedPerHourAndKm(accepted)
            val totalNet = accepted.sumOf { it.calc.netProfitBRL }
            val peakHour = accepted
                .map { Calendar.getInstance().apply { timeInMillis = it.offer.timestamp }.get(Calendar.HOUR_OF_DAY) }
                .groupingBy { it }
                .eachCount()
                .maxByOrNull { it.value }
                ?.key ?: 0

            Triple(
                displayNames[key] ?: key,
                listOf(acceptedCount, totalOffers, acceptRatePct, peakHour),
                Triple(avgPerHour, avgPerKm, totalNet)
            )
        }

        if (rawZones.isEmpty()) return emptyList()
        val maxAccepted = rawZones.maxOf { it.second[0] }.coerceAtLeast(1).toFloat()

        return rawZones
            .map { (name, ints, doubles) ->
                val acceptedCount = ints[0]
                val totalOffers = ints[1]
                val acceptRatePct = ints[2]
                val peakHour = ints[3]
                val rateNorm = acceptRatePct / 100f
                val volNorm = acceptedCount / maxAccepted
                val heatScore = (rateNorm * 0.52f + volNorm * 0.48f).coerceIn(0.08f, 1.0f)
                HeatmapHexZone(
                    region = name,
                    acceptedCount = acceptedCount,
                    totalOffers = totalOffers,
                    acceptRatePct = acceptRatePct,
                    avgPerHour = doubles.first,
                    avgPerKm = doubles.second,
                    totalNetBRL = doubles.third,
                    peakHour = peakHour,
                    heatScore = heatScore,
                    hexQ = 0,
                    hexR = 0,
                    hasGps = false
                )
            }
            .sortedWith(
                compareByDescending<HeatmapHexZone> { it.heatScore }
                    .thenByDescending { it.acceptedCount }
                    .thenByDescending { it.acceptRatePct }
            )
            .take(19)
    }
}

data class RideSummaryKpis(
    val totalAnalyzed: Int,
    val greenRatePct: Int,
    val avgPerHourBRL: Double,
    val avgPerKmBRL: Double,
    val acceptedCount: Int = 0
)

data class DayComparisonSummary(
    val dayKey: String,
    val label: String,
    val analyzedCount: Int,
    val acceptedCount: Int,
    val rejectedCount: Int,
    val greenCount: Int,
    val greenRatePct: Int,
    val avgPerHourBRL: Double,
    val avgPerKmBRL: Double,
    val acceptedAvgPerHourBRL: Double,
    val acceptedAvgPerKmBRL: Double,
    val acceptedGrossBRL: Double,
    val acceptedNetBRL: Double
)

data class HourlyBreakdownEntry(
    val dayKey: String,
    val hour: Int,
    val slotLabel: String,
    val acceptedCount: Int,
    val analyzedCount: Int,
    val greenCount: Int,
    val avgPerHourBRL: Double,
    val avgPerKmBRL: Double,
    val totalGrossBRL: Double,
    val totalNetBRL: Double,
    val topRegions: List<String>
)

data class HeatmapHexZone(
    val region: String,
    val acceptedCount: Int,
    val totalOffers: Int,
    val acceptRatePct: Int,
    val avgPerHour: Double,
    val avgPerKm: Double,
    val totalNetBRL: Double,
    val peakHour: Int,
    val heatScore: Float,
    val hexQ: Int = 0,
    val hexR: Int = 0,
    val hasGps: Boolean = false,
    val centerLat: Double? = null,
    val centerLng: Double? = null
)

data class SpRegionPreset(
    val id: String,
    val name: String,
    val zone: String,
    val lat: Double,
    val lng: Double,
    val tier: String,
    val defaultZoom: Double
)

enum class RodizioStatus {
    NONE,
    UPCOMING,
    ACTIVE
}

object SpRodizioHelper {
    private val CENTRO_EXPANDIDO_KEYWORDS = listOf(
        "sé", "republica", "república", "centro", "consolação", "consolacao",
        "paulista", "bela vista", "liberdade", "jardins", "jardim paulista",
        "cerqueira césar", "cerqueira cesar", "pinheiros", "itaim bibi", "itaim",
        "vila mariana", "moema", "mooca", "brás", "bras", "bom retiro",
        "santa cecília", "santa cecilia", "higienópolis", "higienopolis",
        "perdizes", "vila madalena", "barra funda", "aclimação", "aclimacao",
        "cambuci", "ipiranga", "tatuapé", "tatuape", "campos elíseos",
        "campos eliseos", "paraíso", "paraiso", "vila olímpia", "vila olimpia",
        "brooklin", "pacaembu", "sumaré", "sumare", "pompéia", "pompeia",
        "luz", "anhangabaú", "anhangabau", "25 de março", "25 de marco",
        "augusta", "faria lima", "ibirapuera", "anália franco", "analia franco"
    )

    fun dayNameForPlateDigit(digit: Int): String = when (digit.coerceIn(0, 9)) {
        1, 2 -> "Segunda-feira"
        3, 4 -> "Terça-feira"
        5, 6 -> "Quarta-feira"
        7, 8 -> "Quinta-feira"
        else -> "Sexta-feira"
    }

    fun isPlateRestrictedToday(digit: Int, cal: Calendar = Calendar.getInstance()): Boolean {
        val d = digit.coerceIn(0, 9)
        return when (cal.get(Calendar.DAY_OF_WEEK)) {
            Calendar.MONDAY -> d == 1 || d == 2
            Calendar.TUESDAY -> d == 3 || d == 4
            Calendar.WEDNESDAY -> d == 5 || d == 6
            Calendar.THURSDAY -> d == 7 || d == 8
            Calendar.FRIDAY -> d == 9 || d == 0
            else -> false
        }
    }

    fun getTimeStatus(settings: DriverSettings, cal: Calendar = Calendar.getInstance()): RodizioStatus {
        if (!settings.rodizioAlertEnabled) return RodizioStatus.NONE
        if (!isPlateRestrictedToday(settings.rodizioPlateLastDigit, cal)) return RodizioStatus.NONE
        val minuteOfDay = cal.get(Calendar.HOUR_OF_DAY) * 60 + cal.get(Calendar.MINUTE)
        return when {
            minuteOfDay in 420..599 || minuteOfDay in 1020..1199 -> RodizioStatus.ACTIVE
            minuteOfDay in 390..419 || minuteOfDay in 990..1019 -> RodizioStatus.UPCOMING
            else -> RodizioStatus.NONE
        }
    }

    fun isInCentroExpandido(lat: Double, lng: Double): Boolean {
        // Polígono aproximado do Mini Anel Viário (Marginal Tietê / Pinheiros / Bandeirantes / Salim Farah Maluf)
        return lat in -23.622..-23.516 && lng in -46.705..-46.578
    }

    fun isAddressLikelyCentroExpandido(address: String): Boolean {
        val lower = address.lowercase(Locale.ROOT).trim()
        if (lower.length < 4) return false
        return CENTRO_EXPANDIDO_KEYWORDS.any { kw ->
            if (kw.length <= 4) Regex("\\b${Regex.escape(kw)}\\b").containsMatchIn(lower)
            else lower.contains(kw)
        }
    }

    fun buildStatusSummary(settings: DriverSettings, cal: Calendar = Calendar.getInstance()): String {
        val digit = settings.rodizioPlateLastDigit.coerceIn(0, 9)
        val dayLabel = dayNameForPlateDigit(digit)
        if (!settings.rodizioAlertEnabled) {
            return "Final $digit ($dayLabel) · Alerta desativado"
        }
        if (!isPlateRestrictedToday(digit, cal)) {
            return "Hoje NÃO é seu rodízio (final $digit: $dayLabel)"
        }
        return when (getTimeStatus(settings, cal)) {
            RodizioStatus.ACTIVE -> "⚠ RODÍZIO ATIVO AGORA (final $digit · 07h–10h / 17h–20h)"
            RodizioStatus.UPCOMING -> "⏰ Rodízio começa em breve (final $digit · 07h–10h / 17h–20h)"
            RodizioStatus.NONE -> "Hoje é seu rodízio (final $digit): evite 07h–10h e 17h–20h no Centro Expandido"
        }
    }
}

object SpIntermunicipalHelper {
    private val CITIES: List<Pair<String, List<String>>> = listOf(
        "Guarulhos" to listOf("guarulhos", "cumbica", "aeroporto de guarulhos", "aeroporto gru"),
        "Osasco" to listOf("osasco"),
        "Barueri" to listOf("barueri", "alphaville", "tamboré", "tambore"),
        "Santana de Parnaíba" to listOf("santana de parnaíba", "santana de parnaiba"),
        "Carapicuíba" to listOf("carapicuíba", "carapicuiba"),
        "Cotia" to listOf("cotia", "granja viana"),
        "Taboão da Serra" to listOf("taboão da serra", "taboao da serra"),
        "Embu das Artes" to listOf("embu das artes", "embu guaçu", "embu guacu"),
        "Itapecerica da Serra" to listOf("itapecerica da serra"),
        "Santo André" to listOf("santo andré", "santo andre"),
        "São Bernardo" to listOf("são bernardo do campo", "sao bernardo do campo", "são bernardo", "sao bernardo"),
        "São Caetano" to listOf("são caetano do sul", "sao caetano do sul", "são caetano", "sao caetano"),
        "Diadema" to listOf("diadema"),
        "Mauá" to listOf("mauá", "maua"),
        "Ribeirão Pires" to listOf("ribeirão pires", "ribeirao pires"),
        "Suzano" to listOf("suzano"),
        "Mogi das Cruzes" to listOf("mogi das cruzes"),
        "Itaquaquecetuba" to listOf("itaquaquecetuba"),
        "Poá" to listOf("poá", "poa"),
        "Ferraz de Vasconcelos" to listOf("ferraz de vasconcelos"),
        "Arujá" to listOf("arujá", "aruja"),
        "Caieiras" to listOf("caieiras"),
        "Franco da Rocha" to listOf("franco da rocha"),
        "Francisco Morato" to listOf("francisco morato"),
        "Mairiporã" to listOf("mairiporã", "mairipora"),
        "Cajamar" to listOf("cajamar"),
        "Jundiaí" to listOf("jundiaí", "jundiai"),
        "Campinas" to listOf("campinas", "viracopos"),
        "Sorocaba" to listOf("sorocaba"),
        "Atibaia" to listOf("atibaia"),
        "São José dos Campos" to listOf("são josé dos campos", "sao jose dos campos"),
        "Santos" to listOf("santos"),
        "São Vicente" to listOf("são vicente", "sao vicente"),
        "Praia Grande" to listOf("praia grande"),
        "Guarujá" to listOf("guarujá", "guaruja"),
        "Cubatão" to listOf("cubatão", "cubatao")
    )

    private val SP_CAPITAL_STREET_PREFIX = Regex("^(?:r\\.|rua|av\\.|avenida|al\\.|alameda|trav\\.|travessa|estr\\.|estrada|pça\\.|praça|praca)\\s+")

    fun detectCityOutsideSaoPaulo(destinationAddress: String): String? {
        val raw = destinationAddress.trim()
        if (raw.length < 4) return null
        val lower = raw.lowercase(Locale.ROOT)
        // Se contiver explícito "- são paulo" ou ", são paulo" no final, respeita capital salvo se aeroporto GRU/Cumbica
        val mentionsSpCapitalAsCity = lower.contains(", são paulo") ||
            lower.contains(", sao paulo") ||
            lower.contains("- são paulo") ||
            lower.contains("- sao paulo")

        for ((displayName, aliases) in CITIES) {
            for (alias in aliases) {
                val isSpecialPlace = alias.contains("aeroporto") || alias == "cumbica" || alias == "alphaville" || alias == "viracopos"
                if (mentionsSpCapitalAsCity && !isSpecialPlace) continue
                val esc = Regex.escape(alias)
                // Aceita cidade após vírgula/hífen/barra, como local especial (GRU/Alphaville), ou quando o endereço inteiro é a cidade
                val citySuffixMatch = Regex("(?:[,\\-–—/]|\\bem\\b|\\bpara\\b|\\baté\\b|\\bate\\b)\\s*$esc(?:\\s*[,\\-–—/]|\\s+sp\\b|\\s*$)").containsMatchIn(lower)
                val exactWholeMatch = lower == alias || lower == "$alias - sp" || lower == "$alias, sp" || lower == "$alias sp"
                val specialMatch = isSpecialPlace && lower.contains(alias)
                if (citySuffixMatch || exactWholeMatch || specialMatch) {
                    return displayName
                }
                // Evita falso positivo em nomes de rua da capital (ex: "Rua Osasco, Vila Anastácio")
                if (!SP_CAPITAL_STREET_PREFIX.containsMatchIn(lower) && Regex("\\b$esc\\b").containsMatchIn(lower) && !mentionsSpCapitalAsCity) {
                    if (lower.contains(" - sp") || lower.contains(", sp")) {
                        return displayName
                    }
                }
            }
        }
        return null
    }
}
