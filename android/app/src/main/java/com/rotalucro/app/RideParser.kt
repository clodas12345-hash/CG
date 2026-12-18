package com.rotalucro.app

import android.view.accessibility.AccessibilityNodeInfo

object RideParser {

    private val DURATION_PATTERN = "(?:(\\d+)\\s*h(?:\\s*e?\\s*(\\d+)\\s*min(?:uto)?s?)?|(\\d+)\\s*min(?:uto)?s?)"

    // Uber: "6 min • 1.2 km" ou "1 h e 3 min • 28.5 km"
    private val UBER_PAIR_REGEX = Regex(
        "$DURATION_PATTERN\\s*[•·\\-]\\s*(\\d+(?:[.,]\\d+)?)\\s*(km|m)\\b",
        RegexOption.IGNORE_CASE
    )

    // 99 e Uber popup escuro: "10 min (1,7 km)", "13 min (9.2 km)", "9 minutos (4.4 km)"
    private val NINETY_NINE_POPUP_PAIR_REGEX = Regex(
        "$DURATION_PATTERN\\s*\\(\\s*(\\d+(?:[.,]\\d+)?)\\s*(km|m)\\s*\\)",
        RegexOption.IGNORE_CASE
    )

    // 99 lista Solicitações: "(8 min 1,9 km)" ou "(13 min 2,7 km)"
    private val NINETY_NINE_LIST_PAIR_REGEX = Regex(
        "\\(\\s*$DURATION_PATTERN\\s+(\\d+(?:[.,]\\d+)?)\\s*(km|m)\\s*\\)",
        RegexOption.IGNORE_CASE
    )

    private val PREFIX_PAIR_CLEAN_REGEX = Regex(
        "^\\s*(?:\\(\\s*$DURATION_PATTERN\\s+\\d+(?:[.,]\\d+)?\\s*(?:km|m)\\s*\\)|$DURATION_PATTERN\\s*(?:[•·\\-]|\\()\\s*\\d+(?:[.,]\\d+)?\\s*(?:km|m)\\s*\\)?)\\s*",
        RegexOption.IGNORE_CASE
    )

    private val FARE_REGEX = Regex("R\\$\\s*(\\d{1,3}(?:\\.\\d{3})*,\\d{2}|\\d{1,4}(?:[.,]\\d{1,2})?)")

    private fun normalizeSpaces(input: String): String {
        return input
            .replace('\u00A0', ' ')
            .replace('\u202F', ' ')
            .replace('\u2007', ' ')
            .replace('\u200B', ' ')
            .trim()
    }

    private fun parseFareValue(raw: String): Double? {
        val cleaned = raw.trim()
        val normalized = when {
            cleaned.contains(".") && cleaned.contains(",") ->
                cleaned.replace(".", "").replace(",", ".")
            cleaned.contains(",") ->
                cleaned.replace(",", ".")
            else -> cleaned
        }
        return normalized.toDoubleOrNull()
    }

    private val NOISE_CONTAINS = listOf(
        "tarifa base",
        "incluído",
        "incluido",
        "/km",
        "/hr",
        "/min",
        "/h ",
        "/h est",
        "est. de",
        "espera média",
        "espera media",
        "viagem longa",
        "mais de 45",
        "corridas",
        "cartão verif",
        "cartao verif",
        "perfil premium",
        "pgto. no app",
        "prioritário",
        "prioritario",
        "escolha uma",
        "solicitações",
        "solicitacoes",
        "km até o embarque",
        "km ate o embarque",
        "isso é tudo",
        "isso e tudo",
        "parada(s)",
        "parada",
        "tenho interesse",
        "selecionar",
        "corresponder",
        "escolher",
        "aceitar",
        "recusar",
        "ofertar",
        "confirmar",
        "verificado",
        "chegue antes",
        "brasil",
        "electric-pro",
        "▲ ir"
    )

    fun collectNodes(node: AccessibilityNodeInfo?, out: MutableList<String>, depth: Int = 0) {
        if (node == null || depth > 45 || out.size > 400) return
        val txt = node.text?.toString()?.let { normalizeSpaces(it) }
        val desc = node.contentDescription?.toString()?.let { normalizeSpaces(it) }
        if (!txt.isNullOrEmpty()) {
            txt.lineSequence().map { it.trim() }.filter { it.isNotEmpty() }.forEach { out.add(it) }
        }
        if (!desc.isNullOrEmpty() && desc != txt) {
            desc.lineSequence().map { it.trim() }.filter { it.isNotEmpty() }.forEach { out.add(it) }
        }
        val count = try { node.childCount } catch (_: Exception) { 0 }
        for (i in 0 until count) {
            val child = try { node.getChild(i) } catch (_: Exception) { null } ?: continue
            collectNodes(child, out, depth + 1)
        }
    }

    private fun parseDurationFromGroups(hoursStr: String, minsAfterHourStr: String, onlyMinsStr: String): Int? {
        val onlyMins = onlyMinsStr.toIntOrNull()
        if (onlyMins != null) return onlyMins
        val hours = hoursStr.toIntOrNull() ?: return null
        val mins = minsAfterHourStr.toIntOrNull() ?: 0
        return hours * 60 + mins
    }

    private fun parseDistanceKm(raw: String, unit: String): Double? {
        val num = raw.replace(",", ".").toDoubleOrNull() ?: return null
        return if (unit.equals("m", ignoreCase = true)) num / 1000.0 else num
    }

    private fun isNoiseLine(line: String): Boolean {
        val lower = line.lowercase().trim()
        if (lower.isEmpty()) return true
        // Bolhas flutuantes de outros apps (ex: "Uber →", "»", "1")
        if (lower == "uber" || lower == "uber →" || lower == "→" || lower == "»" || lower == "1" || lower == "x") {
            return true
        }
        if (Regex("^\\d{1,2}:\\d{2}$").matches(lower)) return true
        if (Regex("^\\d+(?:[.,]\\d+)?\\s*m$").matches(lower)) return true
        return NOISE_CONTAINS.any { lower.contains(it) }
    }

    private fun extractMainFares(lines: List<String>): List<Double> {
        val candidates = mutableListOf<Double>()
        for (i in lines.indices) {
            val line = lines[i]
            val lower = line.lowercase()
            // Ignora linhas que são R$/km, R$/h, Tarifa base dinâmica ou bônus "+R$ X incluído"
            if (lower.contains("/km") ||
                lower.contains("/hr") ||
                lower.contains("/h") ||
                lower.contains("/min") ||
                lower.contains("tarifa base") ||
                lower.contains("est. de") ||
                lower.contains("incluído") ||
                lower.contains("incluido")
            ) {
                continue
            }

            // Trata casos onde "R$" e "29,23" vêm em TextViews separados
            if ((lower == "r$" || lower == "r$ ") && i + 1 < lines.size) {
                val nextLine = lines[i + 1].trim()
                val nextLower = nextLine.lowercase()
                if (!nextLower.contains("/km") && !nextLower.contains("/h") && !nextLower.contains("/min")) {
                    val numMatch = Regex("^(\\d{1,3}(?:\\.\\d{3})*,\\d{2}|\\d{1,4}(?:[.,]\\d{1,2})?)").find(nextLine)
                    if (numMatch != null) {
                        val value = parseFareValue(numMatch.groupValues[1])
                        if (value != null && value >= 2.0 && value <= 5000.0) {
                            candidates.add(value)
                        }
                    }
                }
            }

            FARE_REGEX.findAll(line).forEach { match ->
                val endIdx = match.range.last + 1
                val tail = line.substring(endIdx).lowercase().trimStart()
                if (tail.startsWith("/km") || tail.startsWith("/h") || tail.startsWith("/hr") || tail.startsWith("/min")) {
                    return@forEach
                }
                val value = parseFareValue(match.groupValues[1])
                if (value != null && value >= 2.0 && value <= 5000.0) {
                    candidates.add(value)
                }
            }
        }
        return candidates
    }

    private fun extractTimeDistancePairs(lines: List<String>): List<Pair<Int, Double>> {
        val pairs = mutableListOf<Pair<Int, Double>>()
        for (line in lines) {
            val lower = line.lowercase()
            if (lower.contains("viagem longa") ||
                lower.contains("mais de 45") ||
                lower.contains("espera média") ||
                lower.contains("espera media") ||
                lower.contains("/km") ||
                lower.contains("/h") ||
                lower.contains("chegue antes")
            ) {
                continue
            }
            for (regex in listOf(UBER_PAIR_REGEX, NINETY_NINE_POPUP_PAIR_REGEX, NINETY_NINE_LIST_PAIR_REGEX)) {
                regex.findAll(line).forEach { m ->
                    val mins = parseDurationFromGroups(m.groupValues[1], m.groupValues[2], m.groupValues[3])
                    val km = parseDistanceKm(m.groupValues[4], m.groupValues[5])
                    if (mins != null && km != null && km > 0.0 && mins > 0) {
                        pairs.add(mins to km)
                    }
                }
            }
        }
        return pairs
    }

    private fun extractRating(lines: List<String>): String {
        val starRegex = Regex("(?:★|⭐)\\s*([34][.,]\\d{1,2}|5[.,]0{1,2})")
        val reviewRegex = Regex("\\b([34][.,]\\d{1,2}|5[.,]0{1,2})\\s*(?:\\(\\d+\\)|·\\s*\\+?\\d+\\s*corridas)", RegexOption.IGNORE_CASE)

        for (line in lines) {
            starRegex.find(line)?.let { return it.groupValues[1].replace(",", ".") }
            reviewRegex.find(line)?.let { return it.groupValues[1].replace(",", ".") }
        }

        val fallback = Regex("\\b([34][.,]\\d{1,2}|5[.,]0{1,2})\\b")
        for (line in lines) {
            val lower = line.lowercase()
            if (lower.contains("/km") || lower.contains("r$") || lower.contains("km") || lower.contains("x")) {
                continue
            }
            fallback.find(line)?.let { return it.groupValues[1].replace(",", ".") }
        }
        return "—"
    }

    private fun extractCategory(packageName: String, lines: List<String>): String {
        val joined = lines.joinToString(" ").lowercase()
        // Ordem importa: checar nomes compostos antes dos simples ("Pop Express" antes de "Pop")
        return when {
            joined.contains("electric-pro") ||
                joined.contains("electric pro") ||
                joined.contains("eletric pro") ||
                joined.contains("eletric-pro") ||
                joined.contains("99 eletric") -> "99 Eletric Pro"
            joined.contains("pop express") || joined.contains("99pop express") -> "Pop Express"
            joined.contains("uber x") || joined.contains("uberx") -> "Uber X"
            joined.contains("comfort") -> "Comfort"
            joined.contains("black") -> "Black"
            joined.contains("green") -> "Green"
            joined.contains("plus") || joined.contains("99plus") -> "Plus"
            joined.contains("99pop") || Regex("\\bpop\\b").containsMatchIn(joined) -> "Pop"
            packageName == DriverSettings.PACKAGE_UBER -> "Uber X"
            DriverSettings.is99Package(packageName) -> "Pop"
            else -> "Padrão"
        }
    }

    private fun looksLikeStreetAddress(text: String): Boolean {
        val lower = text.lowercase()
        val prefixes = listOf(
            "rua ", "r. ", "av ", "av. ", "avenida ", "alameda ", "al. ",
            "praça ", "praca ", "viaduto ", "estrada ", "rodovia ", "travessa ", "largo "
        )
        return prefixes.any { lower.contains(it) }
    }

    fun parseRideOffer(packageName: String, lines: List<String>): RideOffer? {
        if (lines.isEmpty()) return null

        val fareCandidates = extractMainFares(lines)
        if (fareCandidates.isEmpty()) return null

        // 1) Primeiro tenta pares estruturados exatos (Uber e 99)
        val structuredPairs = extractTimeDistancePairs(lines)

        // Verifica se há botão ou contexto típico de chamada ativa (Uber, 99 popup, 99 Solicitações, InDrive)
        val hasOfferKeyword = structuredPairs.isNotEmpty() || lines.any { line ->
            line.contains("Aceitar", ignoreCase = true) ||
                line.contains("Recusar", ignoreCase = true) ||
                line.contains("Selecionar", ignoreCase = true) ||
                line.contains("Corresponder", ignoreCase = true) ||
                line.contains("Ofertar", ignoreCase = true) ||
                line.contains("Confirmar", ignoreCase = true) ||
                line.contains("Tenho interesse", ignoreCase = true) ||
                line.contains("Escolher", ignoreCase = true) ||
                line.contains("Solicitações", ignoreCase = true) ||
                line.contains("Solicitacoes", ignoreCase = true) ||
                line.contains("Escolha uma", ignoreCase = true) ||
                line.contains("parada(s)", ignoreCase = true) ||
                line.contains("corridas", ignoreCase = true) ||
                line.contains("nova corrida", ignoreCase = true) ||
                line.contains("nova chamada", ignoreCase = true) ||
                line.contains("Viagem longa", ignoreCase = true) ||
                line.contains("espera média", ignoreCase = true) ||
                line.contains("espera media", ignoreCase = true) ||
                line.contains("até o embarque", ignoreCase = true) ||
                line.contains("ate o embarque", ignoreCase = true) ||
                line.contains("pgto", ignoreCase = true) ||
                line.contains("pix", ignoreCase = true) ||
                line.contains("dinheiro", ignoreCase = true) ||
                line.contains("cartão", ignoreCase = true) ||
                line.contains("cartao", ignoreCase = true) ||
                line.contains("min", ignoreCase = true)
        }
        if (!hasOfferKeyword) return null

        val fareBRL = if (structuredPairs.size >= 4) {
            fareCandidates.first()
        } else {
            fareCandidates.maxOrNull() ?: return null
        }
        if (fareBRL <= 0.0) return null

        val pickupKm: Double
        val tripKm: Double
        val pickupMin: Int
        val tripMin: Int

        if (structuredPairs.size >= 2) {
            pickupMin = structuredPairs[0].first
            pickupKm = structuredPairs[0].second
            tripMin = structuredPairs[1].first
            tripKm = structuredPairs[1].second
        } else {
            // Fallback seguro filtrando /km, /h, espera média, Viagem longa (45 min), Tarifa base e barra de status
            val safeText = lines.filter { line ->
                val lower = line.lowercase()
                !lower.contains("/km") &&
                    !lower.contains("/hr") &&
                    !lower.contains("/h") &&
                    !lower.contains("espera média") &&
                    !lower.contains("espera media") &&
                    !lower.contains("viagem longa") &&
                    !lower.contains("mais de 45") &&
                    !lower.contains("tarifa base") &&
                    !lower.contains("est. de") &&
                    !lower.contains("chegue antes") &&
                    !Regex("^\\d+(?:[.,]\\d+)?\\s*m$").matches(lower.trim())
            }.joinToString(" | ")

            val distancesKm = mutableListOf<Double>()
            Regex("(\\d+(?:[.,]\\d+)?)\\s*(km|m)\\b", RegexOption.IGNORE_CASE)
                .findAll(safeText)
                .forEach { match ->
                    val km = parseDistanceKm(match.groupValues[1], match.groupValues[2]) ?: return@forEach
                    if (km > 0.0) distancesKm.add(km)
                }

            val timesMin = mutableListOf<Int>()
            Regex(DURATION_PATTERN, RegexOption.IGNORE_CASE)
                .findAll(safeText)
                .forEach { m ->
                    val mins = parseDurationFromGroups(m.groupValues[1], m.groupValues[2], m.groupValues[3])
                    if (mins != null && mins > 0) timesMin.add(mins)
                }

            pickupKm = structuredPairs.getOrNull(0)?.second ?: distancesKm.getOrElse(0) { 0.8 }
            tripKm = distancesKm.getOrElse(1) { distancesKm.getOrElse(0) { 4.5 } }
            pickupMin = structuredPairs.getOrNull(0)?.first ?: timesMin.getOrElse(0) { 3 }
            tripMin = timesMin.getOrElse(1) { timesMin.getOrElse(0) { 12 } }
        }

        val rating = extractRating(lines)

        // Endereços limpos (evita linhas de nota, corridas, tarifa base, bônus incluído e cabeçalhos Waze)
        val addressCandidates = lines.mapNotNull { rawLine ->
            if (isNoiseLine(rawLine) || rawLine.contains("R$")) return@mapNotNull null
            val cleaned = rawLine.replace(PREFIX_PAIR_CLEAN_REGEX, "").trim()
            if (cleaned.length <= 8) return@mapNotNull null
            if (isNoiseLine(cleaned)) return@mapNotNull null
            if (looksLikeStreetAddress(cleaned) || cleaned.contains(",")) cleaned else null
        }

        val origin = addressCandidates.getOrElse(0) { "Embarque detectado na tela" }
        val dest = addressCandidates.getOrElse(1) { "Destino detectado na tela" }
        val region = RideCalculator.extractRegion(origin)
        val category = extractCategory(packageName, lines)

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
            timestamp = System.currentTimeMillis(),
            category = category
        )
    }
}

