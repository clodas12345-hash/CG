package com.rotalucro.app.app99

import com.rotalucro.app.RideOffer
import java.util.Locale
import kotlin.math.abs

/**
 * Parser definitivo e estrito para ofertas da 99 a partir de linhas OCR.
 * - Proibido o uso de regras artificiais baseadas em limiares numéricos (ex: < 5km ou < 12min).
 * - Exige marcadores contextuais explícitos (ex: "até você", "embarque", "destino", "viagem") para distinguir embarque e viagem.
 * - Rejeita ofertas ambíguas ou sem evidência segura dos dois trechos.
 * - Zero variáveis não declaradas, sem imports não utilizados.
 * - Não utiliza RideParser e não inventa dados ausentes.
 */
object App99OfferParser {

    data class App99Pair(
        val distanceKm: Double,
        val durationMin: Int,
        val lineText: String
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
        val rawLines: List<String>,
        val preferBottomPopup: Boolean = false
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
                originLng = null,
                preferBottomPopup = preferBottomPopup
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

        val pairs = mutableListOf<App99Pair>()

        for (line in cleaned) {
            val distMatches = DISTANCE_REGEX.findAll(line).toList()
            val durMatches = DURATION_REGEX.findAll(line).toList()

            if (distMatches.isNotEmpty() && durMatches.isNotEmpty()) {
                val dMatch = distMatches[0]
                val tMatch = durMatches[0]
                val rawDist = dMatch.groupValues[1].replace(",", ".").toDoubleOrNull() ?: continue
                val unit = dMatch.groupValues[2].lowercase(Locale.ROOT)
                val km = if (unit == "m") rawDist / 1000.0 else rawDist

                val hStr = tMatch.groupValues[1].toIntOrNull() ?: 0
                val mStr = tMatch.groupValues[2].toIntOrNull() ?: 0
                val mins = (hStr * 60) + mStr

                if (km in 0.05..200.0 && mins in 1..360) {
                    pairs.add(App99Pair(km, mins, line))
                }
            }
        }

        // Exige obrigatoriamente 2 pares distintos
        if (pairs.size < 2) {
            return null
        }

        val p0 = pairs[0]
        val p1 = pairs[1]

        if (abs(p0.distanceKm - p1.distanceKm) < 0.001 && p0.durationMin == p1.durationMin) {
            return null
        }

        // Identificação segura baseada exclusivamente em marcadores contextuais explícitos (sem suposições numéricas artificiais)
        val p0Lower = p0.lineText.lowercase(Locale.ROOT)
        val p1Lower = p1.lineText.lowercase(Locale.ROOT)

        val p0HasPickupMarker = PICKUP_CONTEXT_MARKERS.any { p0Lower.contains(it) }
        val p1HasPickupMarker = PICKUP_CONTEXT_MARKERS.any { p1Lower.contains(it) }
        val p0HasTripMarker = TRIP_CONTEXT_MARKERS.any { p0Lower.contains(it) }
        val p1HasTripMarker = TRIP_CONTEXT_MARKERS.any { p1Lower.contains(it) }

        val pickupPair: App99Pair
        val tripPair: App99Pair

        when {
            p0HasPickupMarker && !p1HasPickupMarker -> {
                pickupPair = p0
                tripPair = p1
            }
            p1HasPickupMarker && !p0HasPickupMarker -> {
                pickupPair = p1
                tripPair = p0
            }
            p0HasTripMarker && !p1HasTripMarker -> {
                tripPair = p0
                pickupPair = p1
            }
            p1HasTripMarker && !p0HasTripMarker -> {
                tripPair = p1
                pickupPair = p0
            }
            // Se falta evidência contextual segura para distinguir os dois trechos, rejeita a oferta por ambiguidade (sem regras artificiais)
            else -> {
                return null
            }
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

        val normalizedForList = java.text.Normalizer.normalize(joinedLower, java.text.Normalizer.Form.NFD)
            .replace(Regex("\\p{InCombiningDiacriticalMarks}+"), "")
            .lowercase(Locale.ROOT)
        val isSolicitacoesList = normalizedForList.contains("solicitacoes") ||
            normalizedForList.contains("solicitacoe") ||
            normalizedForList.contains("solicitaco") ||
            normalizedForList.contains("escolha uma") ||
            normalizedForList.contains("escolha um") ||
            normalizedForList.contains("tudo por enquanto") ||
            Regex("\\b(?:escolher|escolhe|escother|escolhcr)\\b").containsMatchIn(normalizedForList)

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
            rawLines = cleaned,
            preferBottomPopup = isSolicitacoesList
        )
    }

    private val RATE_PER_KM_REGEX = Regex("R\\$\\s*\\d+(?:[.,]\\d+)?\\s*/\\s*km", RegexOption.IGNORE_CASE)
    private val NON_FARE_MARKERS = listOf(
        "ganhos", "saldo", "acumulado", "recebido", "faturamento", "meta",
        "bônus", "bonus", "dinâmica", "dinamica", "extra", "gorjeta",
        "pedágio", "pedagio", "desconto", "cupom", "reembolso", "incentivo",
        "taxa de", "aceitar por", "ofereça", "ofereca", "abastece"
    )

    private fun extractFare(lines: List<String>): Double? {
        val rateLineIndices = lines.indices.filter { RATE_PER_KM_REGEX.containsMatchIn(lines[it]) }
        val candidates = mutableListOf<Pair<Int, Double>>()
        for (i in lines.indices) {
            val line = lines[i]
            val lower = line.lowercase(Locale.ROOT).trim()
            if (lower.startsWith("+") || NON_FARE_MARKERS.any { lower.contains(it) }) continue
            for (m in FARE_REGEX.findAll(line)) {
                val tail = line.substring(m.range.last + 1).lowercase(Locale.ROOT).trimStart()
                if (tail.startsWith("/km") || tail.startsWith("/h") || tail.startsWith("/min")) continue
                val before = line.substring(0, m.range.first).trimEnd()
                if (before.endsWith("+")) continue
                val num = m.groupValues[1].replace(",", ".").toDoubleOrNull()
                if (num != null && num in 3.0..500.0) {
                    candidates.add(i to num)
                }
            }
        }
        if (candidates.isEmpty()) return null
        if (rateLineIndices.isNotEmpty()) {
            val anchored = candidates.filter { (idx, _) ->
                rateLineIndices.any { rIdx -> idx == rIdx || idx in (rIdx - 2) until rIdx }
            }
            return anchored.firstOrNull()?.second
        }
        return candidates.first().second
    }
}
