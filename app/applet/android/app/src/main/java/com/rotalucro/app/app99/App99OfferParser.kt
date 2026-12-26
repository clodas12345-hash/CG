package com.rotalucro.app.app99

import com.rotalucro.app.RideOffer
import java.util.Locale
import kotlin.math.abs

/**
 * Parser estrito e definitivo para ofertas da 99 a partir de linhas OCR.
 * - Proibida a reutilização de distância ou duração (exige `distMatches.size == durMatches.size`).
 * - Associa marcadores contextuais de forma estrita e unívoca (consumo exato de todos os marcadores encontrados).
 * - Exige exatamente 1 par PICKUP e 1 par TRIP, rejeitando sobras de marcadores ou contagens incompatíveis.
 */
object App99OfferParser {

    data class App99Pair(
        val distanceKm: Double,
        val durationMin: Int,
        val lineIndex: Int,
        val lineText: String,
        var assignedMarkerLine: Int = -1,
        var role: PairRole = PairRole.UNKNOWN
    )

    enum class PairRole {
        UNKNOWN, PICKUP, TRIP
    }

    data class ContextMarker(
        val lineIndex: Int,
        val type: PairRole,
        var consumed: Boolean = false
    )

    data class App99ParsedOffer(
        val packageName: String,
        val fareBRL: Double,
        val pickupDistanceKm: Double,
        val pickupTimeMin: Int,
        val tripDistanceKm: Double,
        val tripTimeMin: Int,
        val originAddress: String?,
        val destinationAddress: String?,
        val passengerRating: String?,
        val category: String?,
        val rawLines: List<String>
    ) {
        val isComplete: Boolean
            get() = pickupDistanceKm > 0.0 && pickupTimeMin > 0 &&
                    tripDistanceKm > 0.0 && tripTimeMin > 0 &&
                    (abs(pickupDistanceKm - tripDistanceKm) > 0.001 || pickupTimeMin != tripTimeMin)

        fun toRideOffer(regionLabel: String): RideOffer {
            require(isComplete) {
                "Tentativa de converter App99ParsedOffer incompleta ou ambígua em RideOffer"
            }
            val orig = if (originAddress.isNullOrBlank()) "Endereço de embarque não capturado" else originAddress
            val dest = if (destinationAddress.isNullOrBlank()) "Endereço de destino não capturado" else destinationAddress
            val rat = if (passengerRating.isNullOrBlank()) "N/D" else passengerRating
            val cat = if (category.isNullOrBlank()) "N/D" else category

            return RideOffer(
                id = "ocr_99_${regionLabel.lowercase(Locale.ROOT)}_${System.currentTimeMillis()}",
                packageName = packageName,
                appName = "99",
                fareBRL = fareBRL,
                pickupDistanceKm = pickupDistanceKm,
                pickupTimeMin = pickupTimeMin,
                tripDistanceKm = tripDistanceKm,
                tripTimeMin = tripTimeMin,
                originAddress = orig,
                destinationAddress = dest,
                originRegion = "Centro",
                passengerRating = rat,
                timestamp = System.currentTimeMillis(),
                category = cat,
                originLat = null,
                originLng = null
            )
        }
    }

    private val FARE_REGEX = Regex("R\\$\\s*(\\d+(?:[.,]\\d+)?)", RegexOption.IGNORE_CASE)
    private val DISTANCE_REGEX = Regex("(\\d+(?:[.,]\\d+)?)\\s*(km|m)\\b", RegexOption.IGNORE_CASE)
    private val DURATION_REGEX = Regex("(?:(\\d+)\\s*h(?:oras?)?)?\\s*(\\d+)\\s*min(?:uto)?s?", RegexOption.IGNORE_CASE)

    private val IN_TRIP_MARKERS = listOf(
        "em viagem", "dirija-se", "chegando", "passageiro a bordo",
        "finalizar", "cancelar corrida", "rota em andamento", "navegando"
    )

    private val EARNINGS_HISTORY_MARKERS = listOf(
        "ganhos", "extrato", "historico", "histórico", "saldo", "seus ganhos"
    )

    private val PICKUP_CONTEXT_MARKERS = listOf("até você", "ate voce", "até o passageiro", "ate o passageiro", "embarque", "distância até", "distancia ate")
    private val TRIP_CONTEXT_MARKERS = listOf("viagem", "destino", "trajeto", "desembarque")

    fun parseOffer(packageName: String, lines: List<String>): App99ParsedOffer? {
        if (lines.isEmpty()) return null
        val cleaned = lines.map { it.trim() }.filter { it.isNotEmpty() }
        if (cleaned.size < 2) return null

        val joinedLower = cleaned.joinToString(" ").lowercase(Locale.ROOT)
        if (IN_TRIP_MARKERS.any { joinedLower.contains(it) } || EARNINGS_HISTORY_MARKERS.any { joinedLower.contains(it) }) {
            return null
        }

        val fareBRL = extractFare(cleaned) ?: return null
        if (fareBRL !in 3.0..500.0) return null

        // Mapear todos os marcadores contextuais
        val markers = mutableListOf<ContextMarker>()
        for ((index, line) in cleaned.withIndex()) {
            val lineLower = line.lowercase(Locale.ROOT)
            val isPickup = PICKUP_CONTEXT_MARKERS.any { lineLower.contains(it) }
            val isTrip = TRIP_CONTEXT_MARKERS.any { lineLower.contains(it) }

            if (isPickup && !isTrip) {
                markers.add(ContextMarker(index, PairRole.PICKUP))
            } else if (isTrip && !isPickup) {
                markers.add(ContextMarker(index, PairRole.TRIP))
            }
        }

        // Extrair pares estritos: PROIBIDO reutilizar distância ou duração se as quantidades diferirem na linha
        val pairs = mutableListOf<App99Pair>()
        for ((index, line) in cleaned.withIndex()) {
            val distMatches = DISTANCE_REGEX.findAll(line).toList()
            val durMatches = DURATION_REGEX.findAll(line).toList()

            // Regra estrita: se houver discrepância entre quantidades de distância e duração na linha, rejeita a linha
            if (distMatches.size != durMatches.size) {
                continue
            }

            for (k in distMatches.indices) {
                val dMatch = distMatches[k]
                val tMatch = durMatches[k]

                val rawDist = dMatch.groupValues[1].replace(",", ".").toDoubleOrNull() ?: continue
                val unit = dMatch.groupValues[2].lowercase(Locale.ROOT)
                val km = if (unit == "m") rawDist / 1000.0 else rawDist

                val hStr = tMatch.groupValues[1].toIntOrNull() ?: 0
                val mStr = tMatch.groupValues[2].toIntOrNull() ?: 0
                val mins = (hStr * 60) + mStr

                if (km in 0.05..200.0 && mins in 1..360) {
                    pairs.add(App99Pair(km, mins, index, line))
                }
            }
        }

        // Exige exatamente 2 pares no total e exatamente 2 marcadores (consumo 1-para-1 exato)
        if (pairs.size != 2 || markers.size != 2) {
            return null
        }

        for (pair in pairs) {
            val candidateMarkers = markers.filter { !it.consumed && abs(it.lineIndex - pair.lineIndex) <= 2 }
            if (candidateMarkers.isEmpty()) return null
            val closestMarker = candidateMarkers.minByOrNull { abs(it.lineIndex - pair.lineIndex) } ?: return null

            closestMarker.consumed = true
            pair.assignedMarkerLine = closestMarker.lineIndex
            pair.role = closestMarker.type
        }

        // Garantir que todos os marcadores foram consumidos e não sobrou nenhum
        if (markers.any { !it.consumed }) {
            return null
        }

        val pickupPairs = pairs.filter { it.role == PairRole.PICKUP }
        val tripPairs = pairs.filter { it.role == PairRole.TRIP }

        if (pickupPairs.size != 1 || tripPairs.size != 1) {
            return null
        }

        val pickupPair = pickupPairs[0]
        val tripPair = tripPairs[0]

        if (abs(pickupPair.distanceKm - tripPair.distanceKm) < 0.001 && pickupPair.durationMin == tripPair.durationMin) {
            return null
        }

        val addresses = cleaned.filter { it.length >= 6 && !it.contains("R$") && !it.contains("km") && !it.contains("min") }
        val origin = addresses.getOrNull(0)
        val dest = addresses.getOrNull(1)
        val rating = cleaned.firstOrNull { it.matches(Regex("\\d[.,]\\d{1,2}")) }

        val category = when {
            joinedLower.contains("moto") -> "Moto"
            joinedLower.contains("comfort") -> "Comfort"
            joinedLower.contains("flash") -> "Flash"
            joinedLower.contains("pop") -> "Pop"
            else -> "N/D"
        }

        return App99ParsedOffer(
            packageName = packageName,
            fareBRL = fareBRL,
            pickupDistanceKm = pickupPair.distanceKm,
            pickupTimeMin = pickupPair.durationMin,
            tripDistanceKm = tripPair.distanceKm,
            tripTimeMin = tripPair.durationMin,
            originAddress = origin,
            destinationAddress = dest,
            passengerRating = rating,
            category = category,
            rawLines = cleaned
        )
    }

    private fun extractFare(lines: List<String>): Double? {
        for (line in lines) {
            val m = FARE_REGEX.find(line) ?: continue
            val num = m.groupValues[1].replace(",", ".").toDoubleOrNull()
            if (num != null && num > 0) return num
        }
        return null
    }
}
