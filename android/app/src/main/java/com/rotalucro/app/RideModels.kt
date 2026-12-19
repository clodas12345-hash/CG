package com.rotalucro.app

import android.content.Context
import org.json.JSONArray
import org.json.JSONObject
import java.util.Calendar
import java.util.Locale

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
    val clickerEnabled: Boolean = false,
    val clickerTargetPackage: String = PACKAGE_INDRIVE,
    val clickerMode: ClickerMode = ClickerMode.ALTERNATE,
    val intervalSec: Int = 3,
    val pauseOnRideSec: Int = 10,
    val tapXRatio: Float = 0.50f,
    val tapYRatio: Float = 0.58f,
    val popupPosition: PopupPosition = PopupPosition.LEFT,
    val voiceReadEnabled: Boolean = true,
    val pushHeadsUpEnabled: Boolean = true,
    val readUberEnabled: Boolean = true,
    val read99Enabled: Boolean = true,
    val readInDriveEnabled: Boolean = true
) {
    companion object {
        const val PACKAGE_UBER = "com.ubercab.driver"
        const val PACKAGE_99 = "com.app99.driver"
        const val PACKAGE_99_LEGACY = "com.taxis99.driver"
        const val PACKAGE_99_DIDI = "com.didiglobal.driver"
        const val PACKAGE_INDRIVE = "sinet.startup.inDriver"

        val PACKAGES_99 = setOf(PACKAGE_99, PACKAGE_99_LEGACY, PACKAGE_99_DIDI)

        fun is99Package(pkg: String): Boolean = pkg in PACKAGES_99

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
    val category: String = "Padrão"
)

data class RideCalculation(
    val totalDistanceKm: Double,
    val totalTimeMin: Int,
    val grossPerKm: Double,
    val grossPerHour: Double,
    val grossPerMin: Double,
    val netProfitBRL: Double,
    val verdict: RideVerdict,
    val verdictLabel: String
)

data class SavedRideCard(
    val offer: RideOffer,
    val calc: RideCalculation,
    val decision: String // "DETECTED", "ACCEPTED", "REJECTED"
)

object RideCalculator {
    fun calculate(offer: RideOffer, settings: DriverSettings): RideCalculation {
        val totalDist = (offer.pickupDistanceKm + offer.tripDistanceKm).coerceAtLeast(0.1)
        val totalMin = (offer.pickupTimeMin + offer.tripTimeMin).coerceAtLeast(1)
        val perKm = offer.fareBRL / totalDist
        val perHour = (offer.fareBRL / totalMin) * 60.0
        val perMin = offer.fareBRL / totalMin
        val netProfit = offer.fareBRL - (totalDist * settings.costPerKm)

        val yellowKm = minOf(settings.minPerKmYellow, settings.minPerKmGreen)
        val yellowHour = minOf(settings.minPerHourYellow, settings.minPerHourGreen)

        val verdict = when {
            perKm >= settings.minPerKmGreen && perHour >= settings.minPerHourGreen -> RideVerdict.GREEN
            perKm < yellowKm || perHour < yellowHour -> RideVerdict.RED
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
            verdictLabel = label
        )
    }

    fun formatBRL(value: Double): String {
        return String.format(Locale("pt", "BR"), "R$ %.2f", value)
    }

    fun extractRegion(address: String): String {
        if (address.isBlank()) return "Centro"
        val dotSplit = address.split("·", "-")
        if (dotSplit.size > 1) {
            val candidate = dotSplit.last().split(",").first().trim()
            if (candidate.length >= 3) return candidate
        }
        return address.split(",").first().trim().take(24).ifBlank { "Centro" }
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
            DriverSettings(
                minPerKmGreen = json.optDouble("minPerKmGreen", 2.0),
                minPerKmYellow = json.optDouble("minPerKmYellow", 1.5),
                minPerHourGreen = json.optDouble("minPerHourGreen", 45.0),
                minPerHourYellow = json.optDouble("minPerHourYellow", 32.0),
                costPerKm = json.optDouble("costPerKm", 0.65),
                clickerEnabled = json.optBoolean("clickerEnabled", false),
                clickerTargetPackage = json.optString("clickerTargetPackage", DriverSettings.PACKAGE_INDRIVE),
                clickerMode = clickerMode,
                intervalSec = json.optInt("intervalSec", 3),
                pauseOnRideSec = json.optInt("pauseOnRideSec", 10),
                tapXRatio = json.optDouble("tapXRatio", 0.50).toFloat(),
                tapYRatio = json.optDouble("tapYRatio", 0.58).toFloat(),
                popupPosition = popupPos,
                voiceReadEnabled = json.optBoolean("voiceReadEnabled", true),
                pushHeadsUpEnabled = json.optBoolean("pushHeadsUpEnabled", true),
                readUberEnabled = json.optBoolean("readUberEnabled", true),
                read99Enabled = json.optBoolean("read99Enabled", true),
                readInDriveEnabled = json.optBoolean("readInDriveEnabled", true)
            )
        } catch (_: Exception) {
            DriverSettings()
        }
    }

    fun saveSettings(context: Context, settings: DriverSettings) {
        val json = JSONObject().apply {
            put("minPerKmGreen", settings.minPerKmGreen)
            put("minPerKmYellow", settings.minPerKmYellow)
            put("minPerHourGreen", settings.minPerHourGreen)
            put("minPerHourYellow", settings.minPerHourYellow)
            put("costPerKm", settings.costPerKm)
            put("clickerEnabled", settings.clickerEnabled)
            put("clickerTargetPackage", settings.clickerTargetPackage)
            put("clickerMode", settings.clickerMode.name)
            put("intervalSec", settings.intervalSec)
            put("pauseOnRideSec", settings.pauseOnRideSec)
            put("tapXRatio", settings.tapXRatio.toDouble())
            put("tapYRatio", settings.tapYRatio.toDouble())
            put("popupPosition", settings.popupPosition.name)
            put("voiceReadEnabled", settings.voiceReadEnabled)
            put("pushHeadsUpEnabled", settings.pushHeadsUpEnabled)
            put("readUberEnabled", settings.readUberEnabled)
            put("read99Enabled", settings.read99Enabled)
            put("readInDriveEnabled", settings.readInDriveEnabled)
        }
        context.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
            .edit()
            .putString(KEY_SETTINGS, json.toString())
            .apply()
    }

    private fun persistCards(context: Context, cards: List<SavedRideCard>) {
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
            }
            arr.put(obj)
        }
        context.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
            .edit()
            .putString(KEY_CARDS, arr.toString())
            .apply()
    }

    fun saveCard(context: Context, card: SavedRideCard) {
        val existing = loadCards(context).toMutableList()
        existing.removeAll { it.offer.id == card.offer.id }
        existing.add(0, card)
        persistCards(context, existing.take(150))
    }

    fun updateCardDecision(context: Context, cardId: String, newDecision: String): Boolean {
        val existing = loadCards(context).toMutableList()
        val idx = existing.indexOfFirst { it.offer.id == cardId }
        if (idx < 0) return false
        val current = existing[idx]
        if (current.decision == newDecision) return true
        existing[idx] = current.copy(decision = newDecision)
        persistCards(context, existing)
        return true
    }

    fun deleteCard(context: Context, cardId: String) {
        val existing = loadCards(context).toMutableList()
        existing.removeAll { it.offer.id == cardId }
        persistCards(context, existing)
    }

    fun loadCards(context: Context): List<SavedRideCard> {
        val prefs = context.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
        val raw = prefs.getString(KEY_CARDS, null) ?: return emptyList()
        val settings = loadSettings(context)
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
                    category = obj.optString("category", "Padrão")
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

    fun buildHeatmapSummary(context: Context): List<String> {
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
        val acceptedCards = loadCards(context).filter { it.decision == "ACCEPTED" }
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
}
