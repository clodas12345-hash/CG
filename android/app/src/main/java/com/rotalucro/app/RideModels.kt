package com.rotalucro.app

import android.content.Context
import org.json.JSONArray
import org.json.JSONObject
import java.util.Calendar
import java.util.Locale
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

data class DriverSettings(
    val minPerKmGreen: Double = 2.0,
    val minPerKmYellow: Double = 1.5,
    val minPerHourGreen: Double = 45.0,
    val minPerHourYellow: Double = 32.0,
    val costPerKm: Double = 0.65,
    val fuelPricePerLiter: Double = 5.89,
    val consumptionKmPerLiter: Double = 11.5,
    val maintenancePerKm: Double = 0.14,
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
    val preferredHexGridMode: String = "auto", // "auto" | "a" | "b" | "z" | "c" | "d" | "e"
    val preferredHexKeys: Set<String> = emptySet()
) {
    companion object {
        const val PACKAGE_UBER = "com.ubercab.driver"
        const val PACKAGE_99 = "com.app99.driver"
        const val PACKAGE_99_LEGACY = "com.taxis99.driver"
        const val PACKAGE_99_DIDI = "com.didiglobal.driver"
        const val PACKAGE_INDRIVE = "sinet.startup.inDriver"

        val PACKAGES_99 = setOf(PACKAGE_99, PACKAGE_99_LEGACY, PACKAGE_99_DIDI)

        fun is99Package(pkg: String): Boolean {
            val p = pkg.lowercase(Locale.ROOT)
            if (p.isBlank() || p.contains("rotalucro") || p.startsWith("com.android.") || p == "android") {
                return false
            }
            return p in PACKAGES_99 ||
                p.contains("taxis99") ||
                p.contains("app99") ||
                p.contains("didiglobal") ||
                p.contains("didichuxing") ||
                p.contains("xiaojukeji") ||
                p.contains("nine9") ||
                p.contains("ninenine") ||
                (p.contains("didi") && p.contains("driver")) ||
                Regex("(?:^|\\.)99(?:$|\\.|driver|motorista|taxi)").containsMatchIn(p)
        }

        fun appNameFromPackage(pkg: String): String = when {
            pkg == PACKAGE_UBER -> "Uber"
            is99Package(pkg) -> "99"
            pkg == PACKAGE_INDRIVE -> "InDrive"
            else -> "Outro"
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
    val originLng: Double? = null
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
    val decision: String // "DETECTED", "ACCEPTED", "REJECTED"
)

object RideCalculator {
    fun computeCostPerKm(
        fuelPricePerLiter: Double,
        consumptionKmPerLiter: Double,
        maintenancePerKm: Double
    ): Double {
        val safeCons = consumptionKmPerLiter.coerceAtLeast(0.1)
        val raw = (fuelPricePerLiter.coerceAtLeast(0.0) / safeCons) + maintenancePerKm.coerceAtLeast(0.0)
        return Math.round(raw * 100.0) / 100.0
    }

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
            val fuelPrice = json.optDouble("fuelPricePerLiter", 5.89)
            val consumption = json.optDouble("consumptionKmPerLiter", 11.5)
            val maintenance = json.optDouble("maintenancePerKm", 0.14)
            val computedCost = RideCalculator.computeCostPerKm(fuelPrice, consumption, maintenance)
            val storedCost = if (json.has("fuelPricePerLiter")) {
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
                preferredHexGridMode = json.optString("preferredHexGridMode", "auto").let {
                    if (it in setOf("auto", "a", "b", "z", "c", "d", "e")) it else "auto"
                },
                preferredHexKeys = sanitizeSpHexKeys(parseStringSet(json.optJSONArray("preferredHexKeys")))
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
            put("costPerKm", settings.costPerKm)
            put("fuelPricePerLiter", settings.fuelPricePerLiter)
            put("consumptionKmPerLiter", settings.consumptionKmPerLiter)
            put("maintenancePerKm", settings.maintenancePerKm)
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
            put("preferredHexGridMode", if (settings.preferredHexGridMode in setOf("auto", "a", "b", "z", "c", "d", "e")) settings.preferredHexGridMode else "auto")
            val hexArr = JSONArray()
            for (k in settings.preferredHexKeys.take(4000)) {
                hexArr.put(k)
            }
            put("preferredHexKeys", hexArr)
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
                if (item.offer.originLat != null && item.offer.originLng != null) {
                    put("originLat", item.offer.originLat)
                    put("originLng", item.offer.originLng)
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
                    originLng = if (obj.has("originLng") && !obj.isNull("originLng")) obj.optDouble("originLng") else null
                )
                val calc = RideCalculator.calculate(offer, settings)
                val decision = obj.optString("decision", "DETECTED")
                result.add(SavedRideCard(offer, calc, decision))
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

    private fun upsertHeatmapArchive(context: Context, card: SavedRideCard) {
        val archive = loadHeatmapCards(context).toMutableList()
        archive.removeAll { it.offer.id == card.offer.id }
        archive.add(0, card)
        persistHeatmapArchive(context, archive)
    }

    private fun updateHeatmapArchiveDecision(context: Context, cardId: String, newDecision: String) {
        val archive = loadHeatmapCards(context).toMutableList()
        val idx = archive.indexOfFirst { it.offer.id == cardId }
        if (idx < 0) return
        val current = archive[idx]
        if (current.decision == newDecision) return
        archive[idx] = current.copy(decision = newDecision)
        persistHeatmapArchive(context, archive)
    }

    fun saveCard(context: Context, card: SavedRideCard) {
        val existing = loadCards(context).toMutableList()
        existing.removeAll { it.offer.id == card.offer.id }
        existing.add(0, card)
        persistCards(context, existing.take(150))
        // Arquivo independente para que o mapa de calor fique salvo mesmo após excluir corridas
        upsertHeatmapArchive(context, card)
    }

    fun updateCardDecision(context: Context, cardId: String, newDecision: String): Boolean {
        val existing = loadCards(context).toMutableList()
        val idx = existing.indexOfFirst { it.offer.id == cardId }
        if (idx < 0) return false
        val current = existing[idx]
        if (current.decision != newDecision) {
            existing[idx] = current.copy(decision = newDecision)
            persistCards(context, existing)
        }
        updateHeatmapArchiveDecision(context, cardId, newDecision)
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

    fun clearFilteredCards(context: Context, appFilter: String, decisionFilter: String): Int {
        // Garante preservação do mapa de calor antes de limpar itens filtrados
        loadHeatmapCards(context)
        val existing = loadCards(context)
        if (existing.isEmpty()) return 0
        if (appFilter == "ALL" && decisionFilter == "ALL") {
            clearAllCards(context)
            return existing.size
        }
        val kept = existing.filterNot { card ->
            val appMatch = appFilter == "ALL" || card.offer.appName.equals(appFilter, ignoreCase = true)
            val decMatch = decisionFilter == "ALL" || card.decision == decisionFilter
            appMatch && decMatch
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

    fun buildHeatmapSummary(context: Context): List<String> =
        buildHeatmapSummaryFromCards(loadCards(context))

    fun buildHeatmapSummaryFromCards(cards: List<SavedRideCard>): List<String> {
        val invalidRegions = listOf(
            "embarque detectado",
            "destino detectado",
            "endereço não",
            "destino não",
            "origem não",
            "entrada manual",
            "simulação",
            "hoje",
            "amanhã",
            "amanha",
            "ontem"
        )

        // Somente corridas efetivamente ACEITAS entram no mapa de calor
        val acceptedCards = cards.filter { it.decision == "ACCEPTED" }
        if (acceptedCards.isEmpty()) return emptyList()

        // Agrupa de hora em hora (00h–01h, 01h–02h, ..., 23h–00h)
        val byHour = acceptedCards.groupBy { card ->
            Calendar.getInstance().apply { timeInMillis = card.offer.timestamp }.get(Calendar.HOUR_OF_DAY)
        }

        return byHour.entries
            .sortedBy { it.key }
            .map { (hour, list) ->
                val nextHour = (hour + 1) % 24
                val slotLabel = String.format(Locale("pt", "BR"), "%02dh–%02dh", hour, nextHour)
                val countLabel = if (list.size == 1) "1 aceita" else "${list.size} aceitas"
                val avgPerHour = list.map { it.calc.grossPerHour }.average()
                val avgPerKm = list.map { it.calc.grossPerKm }.average()
                val totalNet = list.sumOf { it.calc.netProfitBRL }

                val topRegions = list
                    .map { it.offer.originRegion.trim() }
                    .filter { r ->
                        val rl = r.lowercase(Locale.ROOT)
                        rl.length >= 3 && invalidRegions.none { rl.startsWith(it) }
                    }
                    .groupingBy { it }
                    .eachCount()
                    .entries
                    .sortedByDescending { it.value }
                    .take(3)
                    .joinToString(", ") { (name, cnt) -> "$name ($cnt)" }

                val baseLine = "$slotLabel · $countLabel · ${RideCalculator.formatBRL(avgPerHour)}/h · " +
                    "${RideCalculator.formatBRL(avgPerKm)}/km · Líq. ${RideCalculator.formatBRL(totalNet)}"
                if (topRegions.isNotEmpty()) {
                    "$baseLine\n  Regiões: $topRegions"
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

    val SP_REGION_PRESETS: List<SpRegionPreset> = listOf(
        // Centro
        SpRegionPreset("centro_se", "Centro Histórico / Sé", "Centro", -23.5505, -46.6333, "c", 13.0),
        SpRegionPreset("republica", "República / Sta. Cecília", "Centro", -23.5431, -46.6433, "c", 13.5),
        SpRegionPreset("higienopolis", "Higienópolis / Pacaembu", "Centro", -23.5453, -46.6606, "c", 13.5),
        SpRegionPreset("consolacao", "Consolação / Bela Vista", "Centro", -23.5569, -46.6531, "c", 13.5),
        SpRegionPreset("paulista", "Av. Paulista / Jardins", "Centro", -23.5614, -46.6559, "c", 13.5),
        SpRegionPreset("liberdade", "Liberdade / Aclimação", "Centro", -23.5665, -46.6345, "c", 13.5),
        SpRegionPreset("bras", "Brás / Pari", "Centro", -23.5427, -46.6152, "c", 13.5),
        SpRegionPreset("bom_retiro", "Bom Retiro / Luz", "Centro", -23.5284, -46.6368, "c", 13.5),
        SpRegionPreset("cambuci", "Cambuci", "Centro", -23.5653, -46.6194, "c", 13.5),
        // Zona Sul
        SpRegionPreset("vila_mariana", "Vila Mariana", "Zona Sul", -23.5892, -46.6347, "c", 13.5),
        SpRegionPreset("paraiso", "Paraíso", "Zona Sul", -23.5754, -46.6416, "c", 13.5),
        SpRegionPreset("moema", "Moema", "Zona Sul", -23.6012, -46.6657, "c", 13.5),
        SpRegionPreset("itaim_bibi", "Itaim Bibi", "Zona Sul", -23.5844, -46.6786, "c", 13.5),
        SpRegionPreset("vila_olimpia", "Vila Olímpia", "Zona Sul", -23.5955, -46.6852, "c", 13.5),
        SpRegionPreset("brooklin", "Brooklin", "Zona Sul", -23.6105, -46.6897, "c", 13.5),
        SpRegionPreset("campo_belo", "Campo Belo", "Zona Sul", -23.6213, -46.6697, "c", 13.5),
        SpRegionPreset("congonhas", "Aeroporto Congonhas", "Zona Sul", -23.6261, -46.6564, "c", 13.5),
        SpRegionPreset("saude", "Saúde / Pça. da Árvore", "Zona Sul", -23.6143, -46.6378, "c", 13.5),
        SpRegionPreset("ipiranga", "Ipiranga", "Zona Sul", -23.5868, -46.6095, "c", 13.5),
        SpRegionPreset("jabaquara", "Jabaquara", "Zona Sul", -23.6462, -46.6413, "d", 12.5),
        SpRegionPreset("morumbi", "Morumbi", "Zona Sul", -23.6001, -46.7165, "d", 12.5),
        SpRegionPreset("santo_amaro", "Santo Amaro / Chác. Sto. Antônio", "Zona Sul", -23.6487, -46.7062, "d", 12.5),
        SpRegionPreset("interlagos", "Interlagos / Socorro", "Zona Sul", -23.6869, -46.7009, "d", 12.5),
        SpRegionPreset("capao_redondo", "Capão Redondo / Campo Limpo", "Zona Sul", -23.6615, -46.7689, "d", 12.0),
        // Zona Oeste
        SpRegionPreset("pinheiros", "Pinheiros", "Zona Oeste", -23.5673, -46.6939, "c", 13.5),
        SpRegionPreset("vila_madalena", "Vila Madalena", "Zona Oeste", -23.5533, -46.6915, "c", 13.5),
        SpRegionPreset("perdizes", "Perdizes / Pompeia", "Zona Oeste", -23.5356, -46.6789, "c", 13.5),
        SpRegionPreset("barra_funda", "Barra Funda", "Zona Oeste", -23.5256, -46.6673, "c", 13.5),
        SpRegionPreset("lapa", "Lapa", "Zona Oeste", -23.5218, -46.7024, "c", 13.5),
        SpRegionPreset("vila_leopoldina", "Vila Leopoldina", "Zona Oeste", -23.5269, -46.7312, "c", 13.5),
        SpRegionPreset("butanta", "Butantã / USP", "Zona Oeste", -23.5718, -46.7192, "d", 12.5),
        SpRegionPreset("jaguare", "Jaguaré", "Zona Oeste", -23.5453, -46.7469, "c", 13.0),
        SpRegionPreset("pirituba", "Pirituba", "Zona Oeste", -23.4882, -46.7279, "d", 12.5),
        SpRegionPreset("jaragua", "Jaraguá / Perus", "Zona Oeste", -23.4508, -46.7468, "d", 12.0),
        // Zona Norte
        SpRegionPreset("serra_cantareira", "Serra da Cantareira (Toda)", "Zona Norte", -23.4375, -46.6365, "e", 10.0),
        SpRegionPreset("santana", "Santana", "Zona Norte", -23.5028, -46.6258, "c", 13.0),
        SpRegionPreset("tucuruvi", "Tucuruvi", "Zona Norte", -23.4796, -46.6031, "c", 13.0),
        SpRegionPreset("mandaqui", "Mandaqui / Horto Florestal", "Zona Norte", -23.4748, -46.6433, "d", 12.5),
        SpRegionPreset("tremembe", "Tremembé / Jaçanã", "Zona Norte", -23.4577, -46.5975, "d", 12.5),
        SpRegionPreset("casa_verde", "Casa Verde", "Zona Norte", -23.5078, -46.6556, "c", 13.0),
        SpRegionPreset("freguesia_o", "Freguesia do Ó", "Zona Norte", -23.4959, -46.6967, "c", 13.0),
        SpRegionPreset("brasilandia", "Brasilândia / Cachoeirinha", "Zona Norte", -23.4654, -46.6836, "d", 12.5),
        SpRegionPreset("vila_guilherme", "Vila Guilherme", "Zona Norte", -23.5131, -46.6079, "c", 13.0),
        SpRegionPreset("vila_maria", "Vila Maria", "Zona Norte", -23.5122, -46.5889, "c", 13.0),
        SpRegionPreset("tiete_anhembi", "Rod. Tietê / Anhembi", "Zona Norte", -23.5159, -46.6247, "c", 13.5),
        // Zona Leste
        SpRegionPreset("tatuape", "Tatuapé", "Zona Leste", -23.5401, -46.5766, "c", 13.0),
        SpRegionPreset("analia_franco", "Anália Franco", "Zona Leste", -23.5597, -46.5644, "c", 13.0),
        SpRegionPreset("mooca", "Mooca", "Zona Leste", -23.5553, -46.5961, "c", 13.5),
        SpRegionPreset("belem_bresser", "Belém / Bresser", "Zona Leste", -23.5419, -46.5939, "c", 13.5),
        SpRegionPreset("vila_prudente", "Vila Prudente", "Zona Leste", -23.5835, -46.5819, "c", 13.0),
        SpRegionPreset("penha", "Penha", "Zona Leste", -23.5249, -46.5442, "c", 13.0),
        SpRegionPreset("vila_matilde", "Vila Matilde", "Zona Leste", -23.5336, -46.5245, "c", 13.0),
        SpRegionPreset("aricanduva", "Aricanduva / Vila Formosa", "Zona Leste", -23.5681, -46.5356, "d", 12.5),
        SpRegionPreset("itaquera", "Itaquera", "Zona Leste", -23.5425, -46.4562, "d", 12.5),
        SpRegionPreset("sao_miguel", "São Miguel Paulista", "Zona Leste", -23.4926, -46.4408, "d", 12.0),
        SpRegionPreset("sao_mateus", "São Mateus", "Zona Leste", -23.6096, -46.4731, "d", 12.0),
        // Grande SP
        SpRegionPreset("gru_aeroporto", "Aeroporto de Guarulhos (GRU)", "Grande SP", -23.4356, -46.4731, "d", 12.0),
        SpRegionPreset("guarulhos_centro", "Guarulhos (Centro)", "Grande SP", -23.4543, -46.5333, "e", 10.5),
        SpRegionPreset("mairipora", "Mairiporã", "Grande SP", -23.3189, -46.5869, "e", 10.0),
        SpRegionPreset("osasco", "Osasco", "Grande SP", -23.5325, -46.7917, "e", 11.0),
        SpRegionPreset("barueri_alphaville", "Barueri / Alphaville", "Grande SP", -23.4995, -46.8511, "e", 10.5),
        SpRegionPreset("taboao_serra", "Taboão da Serra", "Grande SP", -23.6089, -46.7575, "d", 12.0),
        SpRegionPreset("sao_caetano", "São Caetano do Sul", "Grande SP", -23.6229, -46.5548, "d", 12.0),
        SpRegionPreset("santo_andre", "Santo André", "Grande SP", -23.6639, -46.5383, "e", 11.0),
        SpRegionPreset("sao_bernardo", "São Bernardo do Campo", "Grande SP", -23.6914, -46.5646, "e", 11.0),
        SpRegionPreset("diadema", "Diadema", "Grande SP", -23.6865, -46.6205, "d", 12.0)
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

    fun buildSummaryKpisFromCards(cards: List<SavedRideCard>): RideSummaryKpis {
        if (cards.isEmpty()) {
            return RideSummaryKpis(
                totalAnalyzed = 0,
                greenRatePct = 0,
                avgPerHourBRL = 0.0,
                avgPerKmBRL = 0.0
            )
        }
        val greenCount = cards.count { it.calc.verdict == RideVerdict.GREEN }
        val greenPct = ((greenCount * 100.0) / cards.size).roundToInt().coerceIn(0, 100)
        val avgHour = cards.map { it.calc.grossPerHour }.average()
        val avgKm = cards.map { it.calc.grossPerKm }.average()
        return RideSummaryKpis(
            totalAnalyzed = cards.size,
            greenRatePct = greenPct,
            avgPerHourBRL = avgHour,
            avgPerKmBRL = avgKm
        )
    }

    fun buildHeatmapHexZones(context: Context, filterHour: Int? = null): List<HeatmapHexZone> =
        buildHeatmapHexZonesFromCards(loadCards(context), filterHour)

    fun buildHeatmapHexZonesFromCards(cardsInput: List<SavedRideCard>, filterHour: Int? = null): List<HeatmapHexZone> {
        val allCards = cardsInput.filter { card ->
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
                val avgPerHour = accepted.map { it.calc.grossPerHour }.average()
                val avgPerKm = accepted.map { it.calc.grossPerKm }.average()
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
            val avgPerHour = accepted.map { it.calc.grossPerHour }.average()
            val avgPerKm = accepted.map { it.calc.grossPerKm }.average()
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
    val avgPerKmBRL: Double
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
