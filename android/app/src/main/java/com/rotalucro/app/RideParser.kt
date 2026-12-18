package com.rotalucro.app

import android.view.accessibility.AccessibilityNodeInfo

object RideParser {

    fun collectNodes(node: AccessibilityNodeInfo?, out: MutableList<String>) {
        if (node == null) return
        val txt = node.text?.toString()?.trim()
        if (!txt.isNullOrEmpty()) {
            out.add(txt)
        }
        for (i in 0 until node.childCount) {
            collectNodes(node.getChild(i), out)
        }
    }

    fun parseRideOffer(packageName: String, lines: List<String>): RideOffer? {
        if (lines.isEmpty()) return null
        val joined = lines.joinToString(" | ")

        // Verifica se há botão ou contexto típico de chamada ativa
        val hasOfferKeyword = lines.any { line ->
            line.contains("Aceitar", ignoreCase = true) ||
                line.contains("Ofertar", ignoreCase = true) ||
                line.contains("Confirmar", ignoreCase = true) ||
                line.contains("min", ignoreCase = true)
        }
        if (!hasOfferKeyword) return null

        val fareMatch = Regex("R\\$\\s?(\\d+[.,]\\d{2})").find(joined) ?: return null
        val fareBRL = fareMatch.groupValues[1].replace(",", ".").toDoubleOrNull() ?: return null
        if (fareBRL <= 0.0) return null

        // Extrai distâncias em km (ou converte metros para km)
        val distancesKm = mutableListOf<Double>()
        Regex("(\\d+(?:[.,]\\d+)?)\\s*(km|m)\\b", RegexOption.IGNORE_CASE)
            .findAll(joined)
            .forEach { match ->
                val rawNum = match.groupValues[1].replace(",", ".").toDoubleOrNull() ?: return@forEach
                val unit = match.groupValues[2].lowercase()
                distancesKm.add(if (unit == "m") rawNum / 1000.0 else rawNum)
            }

        // Extrai tempos em minutos
        val timesMin = Regex("(\\d+)\\s*min\\b", RegexOption.IGNORE_CASE)
            .findAll(joined)
            .mapNotNull { it.groupValues[1].toIntOrNull() }
            .toList()

        val pickupKm = distancesKm.getOrElse(0) { 0.8 }
        val tripKm = distancesKm.getOrElse(1) { distancesKm.getOrElse(0) { 4.5 } }
        val pickupMin = timesMin.getOrElse(0) { 3 }
        val tripMin = timesMin.getOrElse(1) { timesMin.getOrElse(0) { 12 } }

        // Nota do passageiro (ex: 4.92 ou 4,88)
        val ratingMatch = Regex("\\b([34][.,]\\d{1,2}|5[.,]0{1,2})\\b").find(joined)
        val rating = ratingMatch?.groupValues?.get(1)?.replace(",", ".") ?: "—"

        // Heurística para endereços de embarque e destino
        val addressCandidates = lines.filter { line ->
            line.length > 8 &&
                !line.contains("R$") &&
                !line.contains("Aceitar", ignoreCase = true) &&
                !line.contains("Recusar", ignoreCase = true) &&
                (line.contains("Rua", ignoreCase = true) ||
                    line.contains("Av", ignoreCase = true) ||
                    line.contains("Alameda", ignoreCase = true) ||
                    line.contains("Praça", ignoreCase = true) ||
                    line.contains(",") ||
                    line.contains("·"))
        }

        val origin = addressCandidates.getOrElse(0) { "Embarque detectado na tela" }
        val dest = addressCandidates.getOrElse(1) { "Destino detectado na tela" }
        val region = RideCalculator.extractRegion(origin)

        return RideOffer(
            id = "${packageName}_${System.currentTimeMillis() / 4000}",
            packageName = packageName,
            appName = DriverSettings.appNameFromPackage(packageName),
            fareBRL = fareBRL,
            pickupDistanceKm = pickupKm,
            pickupTimeMin = pickupMin,
            tripDistanceKm = tripKm,
            tripTimeMin = tripMin,
            originAddress = origin,
            destinationAddress = dest,
            originRegion = region,
            passengerRating = rating,
            timestamp = System.currentTimeMillis()
        )
    }
}
