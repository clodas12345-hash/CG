package com.rotalucro.app

import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.graphics.Rect
import com.google.mlkit.vision.common.InputImage
import com.google.mlkit.vision.text.Text
import com.google.mlkit.vision.text.TextRecognition
import com.google.mlkit.vision.text.TextRecognizer
import com.google.mlkit.vision.text.latin.TextRecognizerOptions
import java.util.Locale
import java.util.concurrent.ConcurrentHashMap
import kotlin.math.abs
import kotlin.math.roundToInt

/**
 * Extrator OCR baseado em Google ML Kit Text Recognition (Latin) para atuar exclusivamente
 * como alternativa (fallback) ao AccessibilityService quando a 99 não expõe textos na árvore.
 *
 * Responsabilidades:
 * - Validar Bitmap e recortar rigorosamente cada região da tela dividida (Esquerda, Centro, Direita ou Tela cheia).
 * - Mapear limites reais de tela para o Bitmap (suporta escala e rotação de tablet).
 * - Normalizar linhas OCR preservando ordem visual (topo→base, esquerda→direita).
 * - Reaproveitar RideParser.parseRideOffer + parser OCR resiliente (valor, embarque, viagem, tempo, origem e destino).
 * - Evitar duplicidade e mistura de dados entre regiões via deduplicação por região com cooldown.
 * - Calcular R$/km, R$/hora e lucro líquido usando exclusivamente RideCalculator.calculate.
 */
class TabletSplitOcrExtractor {

    enum class SplitRegion(val label: String) {
        LEFT("Esquerda"),
        CENTER("Centro"),
        RIGHT("Direita"),
        TOP("Superior"),
        BOTTOM("Inferior"),
        FULL("Tela cheia")
    }

    data class SplitPaneTarget(
        val region: SplitRegion,
        val bounds: Rect,
        val packageName: String
    )

    data class OcrRegionResult(
        val region: SplitRegion,
        val packageName: String,
        val offer: RideOffer,
        val calc: RideCalculation,
        val extractedLines: List<String>
    )

    private data class DedupEntry(
        val signature: String,
        val timestampMs: Long
    )

    private data class PositionedLine(
        val top: Int,
        val left: Int,
        val centerY: Int,
        val height: Int,
        val text: String,
        val centerX: Int = left,
        val width: Int = 0,
        val bottom: Int = top + height
    )

    private data class DistanceHit(
        val lineIndex: Int,
        val km: Double
    )

    private data class DurationHit(
        val lineIndex: Int,
        val minutes: Int
    )

    private val clientLock = Any()
    @Volatile
    private var recognizer: TextRecognizer? = null
    @Volatile
    private var isClosed: Boolean = false

    private val regionDedup = ConcurrentHashMap<String, DedupEntry>()
    private val recentSignatures = ConcurrentHashMap<String, Long>()

    private fun getRecognizer(): TextRecognizer? {
        if (isClosed) return null
        recognizer?.let { return it }
        return synchronized(clientLock) {
            if (isClosed) return@synchronized null
            recognizer ?: try {
                TextRecognition.getClient(TextRecognizerOptions.DEFAULT_OPTIONS).also {
                    recognizer = it
                }
            } catch (t: Throwable) {
                ClickCertoDiagLog.logThrottled(
                    key = "ocr_init_err",
                    tag = "OCR",
                    message = "Erro ao inicializar ML Kit OCR: ${t.javaClass.simpleName}: ${t.message?.take(60).orEmpty()}",
                    minIntervalMs = 5_000L
                )
                null
            }
        }
    }

    fun close() {
        synchronized(clientLock) {
            isClosed = true
            try {
                recognizer?.close()
            } catch (_: Throwable) {
            }
            recognizer = null
        }
        regionDedup.clear()
        recentSignatures.clear()
    }

    fun clearRegionCache(region: SplitRegion? = null) {
        if (region == null) {
            regionDedup.clear()
            recentSignatures.clear()
        } else {
            regionDedup.remove(region.name)
            val prefix = "${region.name}|"
            val it = recentSignatures.entries.iterator()
            while (it.hasNext()) {
                if (it.next().key.startsWith(prefix)) it.remove()
            }
        }
    }

    fun analyzeSplitRegion(
        fullScreenBitmap: Bitmap,
        paneBounds: Rect,
        region: SplitRegion,
        packageName: String,
        settings: DriverSettings,
        screenWidth: Int = fullScreenBitmap.width,
        screenHeight: Int = fullScreenBitmap.height,
        shouldAbort: () -> Boolean = { false },
        onOffer: (OcrRegionResult) -> Unit,
        onNoMatch: (region: SplitRegion, lineCount: Int) -> Unit = { _, _ -> },
        onError: (region: SplitRegion, errorMessage: String) -> Unit = { _, _ -> },
        onRawLines: ((region: SplitRegion, lines: List<String>, cropInfo: String) -> Unit)? = null,
        excludeScreenRects: List<Rect> = emptyList()
    ) {
        if (shouldAbort() || isClosed) {
            onNoMatch(region, 0)
            return
        }
        if (DriverSettings.isBankingOrSensitivePackage(packageName)) {
            onNoMatch(region, 0)
            return
        }
        if (fullScreenBitmap.isRecycled || fullScreenBitmap.width < MIN_REGION_PX || fullScreenBitmap.height < MIN_REGION_PX) {
            onError(region, "Bitmap inválido ou reciclado (${fullScreenBitmap.width}x${fullScreenBitmap.height})")
            return
        }

        val mappedBounds = mapScreenBoundsToBitmap(
            screenBounds = paneBounds,
            bitmapWidth = fullScreenBitmap.width,
            bitmapHeight = fullScreenBitmap.height,
            screenWidth = screenWidth,
            screenHeight = screenHeight
        )
        val cropInfo = "bmp=${fullScreenBitmap.width}x${fullScreenBitmap.height} tela=${screenWidth}x${screenHeight} crop=${mappedBounds.left},${mappedBounds.top}-${mappedBounds.right},${mappedBounds.bottom}"
        val rawCropped = cropBitmapSafely(fullScreenBitmap, mappedBounds)
        if (rawCropped == null) {
            onError(region, "Recorte inválido para região ${region.label} ($cropInfo)")
            return
        }
        val cropped = maskExcludedRects(
            cropped = rawCropped,
            cropBoundsInBitmap = mappedBounds,
            fullBitmapWidth = fullScreenBitmap.width,
            fullBitmapHeight = fullScreenBitmap.height,
            screenWidth = screenWidth,
            screenHeight = screenHeight,
            excludeScreenRects = excludeScreenRects,
            sourceBitmap = fullScreenBitmap
        )

        val client = getRecognizer()
        if (client == null) {
            recycleIfOwned(cropped, fullScreenBitmap)
            onError(region, "ML Kit TextRecognizer indisponível")
            return
        }

        val inputImage = try {
            InputImage.fromBitmap(cropped, 0)
        } catch (t: Throwable) {
            recycleIfOwned(cropped, fullScreenBitmap)
            onError(region, "Falha ao preparar InputImage: ${t.javaClass.simpleName}")
            return
        }

        try {
            client.process(inputImage)
                .addOnSuccessListener { visionText ->
                    try {
                        if (shouldAbort() || isClosed) {
                            onNoMatch(region, 0)
                            return@addOnSuccessListener
                        }
                        val lines = normalizeOcrLines(
                            visionText = visionText,
                            croppedHeight = cropped.height,
                            croppedWidth = cropped.width
                        )
                        val rawPreview = if (lines.isEmpty()) {
                            "(vazio)"
                        } else {
                            lines.take(12).joinToString(" | ") { it.take(40) }.take(280)
                        }
                        ClickCertoDiagLog.logThrottled(
                            key = "ocr_raw_${region.name}",
                            tag = "OCR_RAW",
                            message = "${region.label} ($cropInfo) linhas=${lines.size}: $rawPreview",
                            minIntervalMs = 4_000L
                        )
                        onRawLines?.invoke(region, lines, cropInfo)
                        if (lines.isEmpty()) {
                            onNoMatch(region, 0)
                            return@addOnSuccessListener
                        }

                        val offer = extractOfferFromOcrLines(packageName, lines, region)
                        if (offer == null) {
                            onNoMatch(region, lines.size)
                            return@addOnSuccessListener
                        }

                        val signature = buildRegionOfferSignature(region, packageName, offer)
                        val now = System.currentTimeMillis()
                        if (isDuplicateInRegion(region, signature, now)) {
                            ClickCertoDiagLog.logThrottled(
                                key = "ocr_dup_${region.name}",
                                tag = "OCR",
                                message = "Oferta duplicada ignorada (${region.label}): ${RideCalculator.formatBRL(offer.fareBRL)}",
                                minIntervalMs = 4_000L
                            )
                            onNoMatch(region, lines.size)
                            return@addOnSuccessListener
                        }
                        markOfferProcessed(region, signature, now)

                        val calc = RideCalculator.calculate(offer, settings)
                        ClickCertoDiagLog.log(
                            "OCR",
                            "Oferta 99 (${region.label}): ${RideCalculator.formatBRL(offer.fareBRL)} | " +
                                "Busca ${String.format(Locale.US, "%.1f", offer.pickupDistanceKm)}km/${offer.pickupTimeMin}m | " +
                                "Viagem ${String.format(Locale.US, "%.1f", offer.tripDistanceKm)}km/${offer.tripTimeMin}m | " +
                                "${RideCalculator.formatBRL(calc.grossPerKm)}/km | ${RideCalculator.formatBRL(calc.grossPerHour)}/h | " +
                                "Líq ${RideCalculator.formatBRL(calc.netProfitBRL)} -> ${calc.verdict.name}"
                        )
                        onOffer(
                            OcrRegionResult(
                                region = region,
                                packageName = packageName,
                                offer = offer,
                                calc = calc,
                                extractedLines = lines
                            )
                        )
                    } catch (t: Throwable) {
                        onError(region, "Erro ao processar texto OCR: ${t.javaClass.simpleName}: ${t.message?.take(60).orEmpty()}")
                    }
                }
                .addOnFailureListener { e ->
                    onError(region, "Falha ML Kit OCR: ${e.javaClass.simpleName}: ${e.message?.take(60).orEmpty()}")
                }
                .addOnCompleteListener {
                    recycleIfOwned(cropped, fullScreenBitmap)
                }
        } catch (t: Throwable) {
            recycleIfOwned(cropped, fullScreenBitmap)
            onError(region, "Exceção ao executar OCR: ${t.javaClass.simpleName}")
        }
    }

    /**
     * Executa apenas o reconhecimento ML Kit sobre um Bitmap real para diagnóstico/teste manual,
     * registrando o texto bruto reconhecido sem passar pelo parser nem inventar valores.
     */
    fun analyzeRawPreview(
        fullScreenBitmap: Bitmap,
        paneBounds: Rect,
        region: SplitRegion,
        screenWidth: Int = fullScreenBitmap.width,
        screenHeight: Int = fullScreenBitmap.height,
        onComplete: (lines: List<String>, cropInfo: String, error: String?) -> Unit
    ) {
        if (isClosed) {
            onComplete(emptyList(), "—", "OCR fechado")
            return
        }
        if (fullScreenBitmap.isRecycled || fullScreenBitmap.width < MIN_REGION_PX || fullScreenBitmap.height < MIN_REGION_PX) {
            onComplete(emptyList(), "${fullScreenBitmap.width}x${fullScreenBitmap.height}", "Bitmap inválido ou reciclado")
            return
        }
        val mappedBounds = mapScreenBoundsToBitmap(
            screenBounds = paneBounds,
            bitmapWidth = fullScreenBitmap.width,
            bitmapHeight = fullScreenBitmap.height,
            screenWidth = screenWidth,
            screenHeight = screenHeight
        )
        val cropInfo = "bmp=${fullScreenBitmap.width}x${fullScreenBitmap.height} tela=${screenWidth}x${screenHeight} crop=${mappedBounds.left},${mappedBounds.top}-${mappedBounds.right},${mappedBounds.bottom}"
        val cropped = cropBitmapSafely(fullScreenBitmap, mappedBounds)
        if (cropped == null) {
            onComplete(emptyList(), cropInfo, "Recorte inválido")
            return
        }
        val client = getRecognizer()
        if (client == null) {
            recycleIfOwned(cropped, fullScreenBitmap)
            onComplete(emptyList(), cropInfo, "ML Kit TextRecognizer indisponível")
            return
        }
        val inputImage = try {
            InputImage.fromBitmap(cropped, 0)
        } catch (t: Throwable) {
            recycleIfOwned(cropped, fullScreenBitmap)
            onComplete(emptyList(), cropInfo, "Falha InputImage: ${t.javaClass.simpleName}")
            return
        }
        try {
            client.process(inputImage)
                .addOnSuccessListener { visionText ->
                    val lines = normalizeOcrLines(visionText)
                    val preview = if (lines.isEmpty()) "(vazio)" else lines.take(16).joinToString(" | ") { it.take(45) }.take(340)
                    ClickCertoDiagLog.log("OCR_RAW", "TESTE ${region.label} ($cropInfo) linhas=${lines.size}: $preview")
                    onComplete(lines, cropInfo, null)
                }
                .addOnFailureListener { e ->
                    onComplete(emptyList(), cropInfo, "Falha ML Kit: ${e.javaClass.simpleName}: ${e.message?.take(60).orEmpty()}")
                }
                .addOnCompleteListener {
                    recycleIfOwned(cropped, fullScreenBitmap)
                }
        } catch (t: Throwable) {
            recycleIfOwned(cropped, fullScreenBitmap)
            onComplete(emptyList(), cropInfo, "Exceção OCR: ${t.javaClass.simpleName}")
        }
    }

    /**
     * Processa múltiplas regiões (ex.: Esquerda, Centro e Direita no tablet) sequencialmente,
     * recortando cada uma isoladamente para nunca misturar textos entre janelas.
     */
    fun analyzeSplitRegions(
        fullScreenBitmap: Bitmap,
        targets: List<SplitPaneTarget>,
        settings: DriverSettings,
        screenWidth: Int = fullScreenBitmap.width,
        screenHeight: Int = fullScreenBitmap.height,
        shouldAbort: () -> Boolean = { false },
        onOffer: (OcrRegionResult) -> Unit,
        onError: (region: SplitRegion, errorMessage: String) -> Unit = { _, _ -> },
        onAllComplete: (matchedCount: Int) -> Unit = {}
    ) {
        if (targets.isEmpty() || shouldAbort() || isClosed) {
            onAllComplete(0)
            return
        }
        val safeTargets = targets.filter { !DriverSettings.isBankingOrSensitivePackage(it.packageName) }
        if (safeTargets.isEmpty()) {
            onAllComplete(0)
            return
        }

        fun processAt(index: Int, matchedSoFar: Int) {
            if (index >= safeTargets.size || shouldAbort() || isClosed || fullScreenBitmap.isRecycled) {
                onAllComplete(matchedSoFar)
                return
            }
            val target = safeTargets[index]
            analyzeSplitRegion(
                fullScreenBitmap = fullScreenBitmap,
                paneBounds = target.bounds,
                region = target.region,
                packageName = target.packageName,
                settings = settings,
                screenWidth = screenWidth,
                screenHeight = screenHeight,
                shouldAbort = shouldAbort,
                onOffer = { result ->
                    onOffer(result)
                    processAt(index + 1, matchedSoFar + 1)
                },
                onNoMatch = { _, _ ->
                    processAt(index + 1, matchedSoFar)
                },
                onError = { region, msg ->
                    onError(region, msg)
                    processAt(index + 1, matchedSoFar)
                }
            )
        }

        processAt(0, 0)
    }

    private fun buildRegionOfferSignature(region: SplitRegion, packageName: String, offer: RideOffer): String {
        val appSlot = DriverSettings.appSlotKey(packageName)
        val fareCents = (offer.fareBRL.coerceAtLeast(0.0) * 100.0).roundToInt()
        val totalKmTenths = ((offer.pickupDistanceKm + offer.tripDistanceKm).coerceAtLeast(0.0) * 10.0).roundToInt()
        val totalMin = (offer.pickupTimeMin + offer.tripTimeMin).coerceAtLeast(0)
        val originKey = offer.originAddress.trim().lowercase(Locale.ROOT)
            .takeUnless { it.startsWith("embarque detectado") }
            ?.replace(MULTI_SPACE_REGEX, " ")
            ?.take(28)
            .orEmpty()
        val destKey = offer.destinationAddress.trim().lowercase(Locale.ROOT)
            .takeUnless { it.startsWith("destino detectado") }
            ?.replace(MULTI_SPACE_REGEX, " ")
            ?.take(28)
            .orEmpty()
        return "${region.name}|$appSlot|$fareCents|$totalKmTenths|$totalMin|$originKey|$destKey"
    }

    private fun isDuplicateInRegion(region: SplitRegion, signature: String, nowMs: Long): Boolean {
        val it = recentSignatures.entries.iterator()
        while (it.hasNext()) {
            if ((nowMs - it.next().value) >= DEDUP_RETENTION_MS) {
                it.remove()
            }
        }
        val lastGlobal = recentSignatures[signature]
        if (lastGlobal != null && (nowMs - lastGlobal) < SAME_REGION_COOLDOWN_MS) {
            return true
        }
        val lastInRegion = regionDedup[region.name]
        return lastInRegion != null &&
            lastInRegion.signature == signature &&
            (nowMs - lastInRegion.timestampMs) < SAME_REGION_COOLDOWN_MS
    }

    private fun markOfferProcessed(region: SplitRegion, signature: String, nowMs: Long) {
        regionDedup[region.name] = DedupEntry(signature, nowMs)
        recentSignatures[signature] = nowMs
    }

    private fun recycleIfOwned(candidate: Bitmap, source: Bitmap) {
        if (candidate !== source && !candidate.isRecycled) {
            try {
                candidate.recycle()
            } catch (_: Throwable) {
            }
        }
    }

    companion object {
        private const val MIN_REGION_PX = 64
        private const val SAME_REGION_COOLDOWN_MS = 15_000L
        private const val DEDUP_RETENTION_MS = 60_000L

        private val INVISIBLE_BIDI_REGEX = Regex("[\\u00AD\\u034F\\u180E\\u200B-\\u200F\\u202A-\\u202E\\u2060\\u2066-\\u2069\\uFEFF]")
        private val MULTI_SPACE_REGEX = Regex("\\s{2,}")

        // Correções conservadoras de artefatos de OCR apenas antes de valores numéricos de moeda brasileira
        private val OCR_CURRENCY_GLITCH_REGEX = Regex("(?<![A-Za-zÀ-ÿ])R[S5§$]\\s*(?=\\d)", RegexOption.IGNORE_CASE)
        private val OCR_SPACED_COMMA_REGEX = Regex("(\\d)\\s*,\\s*(\\d{1,2})(?!\\d)")

        // Valor monetário BRL: suporta milhar ("1.234,50"), decimal ("24,50" / "24.50") e inteiro ("R$ 18")
        private val FARE_BRL_REGEX = Regex(
            "(?<![+\\-])R\\$\\s*(\\d{1,3}(?:\\.\\d{3})*,\\d{2}|\\d{1,4}(?:[.,]\\d{1,2})?)(?!\\s*/\\s*(?:km|h|hr|min))",
            RegexOption.IGNORE_CASE
        )
        private val BARE_BRL_AMOUNT_REGEX = Regex("^(\\d{1,3}(?:\\.\\d{3})*,\\d{2}|\\d{1,3}(?:[.,]\\d{2}))$")
        private val RATE_PER_KM_REGEX = Regex(
            "R\\$\\s*(\\d+(?:[.,]\\d+)?)\\s*/\\s*km",
            RegexOption.IGNORE_CASE
        )

        // Tempo: "1 h e 10 min", "1h05min", "1h 20", "12 min", "15 minutos"
        private val DURATION_REGEX = Regex(
            "(?:~\\s*)?(?:(\\d{1,2})\\s*h(?:oras?)?(?:\\s*e?\\s*(\\d{1,2})\\s*(?:min(?:uto)?s?|m)?)?|(\\d{1,3})\\s*min(?:uto)?s?)\\b",
            RegexOption.IGNORE_CASE
        )

        // Distância: "1,2 km", "5 km", "850 m" (evita "/km" e palavras como "10 min")
        private val DISTANCE_REGEX = Regex(
            "(?<![/\\w])(?:~\\s*)?(\\d+(?:[.,]\\d+)?)\\s*(km|m)\\b(?!in|ot|a|e|o|s)",
            RegexOption.IGNORE_CASE
        )

        private val PURE_DURATION_BADGE_REGEX = Regex(
            "^\\s*(?:~\\s*)?(?:\\d{1,2}\\s*h(?:oras?)?(?:\\s*e?\\s*\\d{1,2}\\s*(?:min(?:uto)?s?|m)?)?|\\d{1,3}\\s*min(?:uto)?s?)\\s*$",
            RegexOption.IGNORE_CASE
        )
        private val PURE_DISTANCE_BADGE_REGEX = Regex(
            "^\\s*(?:~\\s*)?\\d+(?:[.,]\\d+)?\\s*(?:km|m)\\s*$",
            RegexOption.IGNORE_CASE
        )

        private val STREET_ADDRESS_REGEX = Regex(
            "^(?:rua|r\\.|r|av\\.?|avenida|al\\.?|alameda|praça|praca|pç\\.?|pça\\.?|rod\\.?|rodovia|" +
                "est\\.?|estrada|trav\\.?|travessa|tv\\.?|viaduto|largo|cond\\.?|condomínio|condominio|" +
                "residencial|jardim|jd\\.?|vila|vl\\.?|parque|pq\\.?|terminal|aeroporto|shopping|hospital|" +
                "estação|estacao|metrô|metro|marginal)\\s+",
            RegexOption.IGNORE_CASE
        )

        private val RATING_REGEX = Regex("(?:★|⭐)?\\s*\\b([34][.,]\\d{1,2}|5[.,]0{1,2})\\b")

        private val EARNINGS_PILL_ARROW_REGEX = Regex(
            "^\\s*R\\$\\s*[\\d.,]+\\s*(?:[▾▼⌄↓]|\\s+[vV])\\s*$",
            RegexOption.IGNORE_CASE
        )

        private val TOP_PILL_OFFER_SAFE_MARKERS = listOf(
            "aceitar", "recusar", "escolher", "min", "km", "/km", "exclusivo",
            "uberx", "uber x", "negocia", "solicitações", "solicitacoes",
            "99pop", "99moto", "99plus", "99turbo", "99poupa", "dinheiro", "cartão", "cartao", "pix",
            "tarifa", "perfil premium", "taxa de parada"
        )

        private val IN_TRIP_BLOCK_MARKERS = listOf(
            "cancelar viagem",
            "cancelar corrida",
            "iniciar viagem",
            "iniciar corrida",
            "finalizar viagem",
            "concluir viagem",
            "aguardando passageiro",
            "cheguei ao local",
            "cheguei no local",
            // Navegação curva a curva (tela com valor acumulado do dia no topo)
            "vire à",
            "vire a ",
            "mantenha-se",
            "siga na ",
            "siga pela ",
            "continue na ",
            "continue pela ",
            "pegue a saída",
            "pegue a saida",
            "na rotatória",
            "na rotatoria",
            "faça o retorno",
            "faca o retorno",
            "destino à direita",
            "destino a direita",
            "destino à esquerda",
            "destino a esquerda",
            "chegando ao destino",
            "para avenida ",
            "para rua ",
            "para rodovia ",
            "para estrada ",
            "para marginal ",
            "para alameda ",
            "parking lot"
        )

        private val DAILY_EARNINGS_BLOCK_MARKERS = listOf(
            "ganhos de hoje",
            "ganhos do dia",
            "ganho do dia",
            "ganhos acumulados",
            "valor acumulado",
            "acumulado do dia",
            "total do dia",
            "faturamento do dia",
            "resumo de ganhos",
            "detalhes dos ganhos",
            "atividade de ganhos",
            "ganhos semanais",
            "ganhos da semana",
            "ganhos totais",
            "meus ganhos",
            "meta diária",
            "meta diaria",
            "meta semanal",
            "horas online",
            "tempo online",
            "corridas concluídas",
            "corridas concluidas",
            "valor recebido",
            "total recebido",
            "saldo disponível",
            "saldo disponivel",
            "última viagem",
            "ultima viagem",
            "valor da última corrida",
            "valor da ultima corrida",
            "ganhos desta semana",
            "ver central de ganhos",
            "central de ganhos",
            "taxa99",
            "/km (hoje)",
            "(solicitação) dia",
            "(solicitacao) dia",
            "recompensas",
            "por solicitação",
            "por solicitacao",
            "área de serviço",
            "area de servico",
            "garantidos",
            "finalize ",
            "começa amanhã",
            "comeca amanha",
            "começa hoje",
            "comeca hoje",
            "acelera 99",
            "escolha suas recompensas",
            "extra/corrida",
            "período de vigência",
            "periodo de vigencia",
            "campanhas",
            "a demanda em sua área",
            "a demanda em sua area",
            "ainda buscando solicitações",
            "ainda buscando solicitacoes",
            "mapa de chamadas",
            "solicitação(ões)",
            "solicitacao(oes)",
            "painel",
            "buscando",
            "conectar",
            "desconectar",
            "procurando viagens",
            "você está online",
            "voce esta online",
            "você está offline",
            "voce esta offline",
            "você está conectado",
            "voce esta conectado",
            "meu painel",
            "definir meu destino",
            "99 abastece",
            "solicitações (",
            "solicitacoes ("
        )

        private val EARNINGS_SKIP_MARKERS = listOf(
            "ganhos de hoje",
            "ganhos do dia",
            "ganho do dia",
            "ganhos semanais",
            "ganhos da semana",
            "ganhos totais",
            "meus ganhos",
            "resumo de ganhos",
            "detalhes dos ganhos",
            "ganhos acumulados",
            "valor acumulado",
            "acumulado do dia",
            "acumulado",
            "total do dia",
            "faturamento do dia",
            "valor recebido",
            "total recebido",
            "saldo atual",
            "saldo disponível",
            "saldo disponivel",
            "na carteira",
            "meta diária",
            "meta diaria",
            "meta semanal",
            "horas online",
            "tempo online",
            "última viagem",
            "ultima viagem",
            "tarifa base",
            "taxa de parada",
            "bônus",
            "bonus",
            "dinâmica",
            "dinamica",
            "gorjeta",
            "pedágio",
            "pedagio",
            "desconto",
            "cupom",
            "reembolso",
            "incentivo",
            "valor extra",
            "ganho extra",
            "tarifa dinâmica",
            "tarifa dinamica",
            "valor da última corrida",
            "valor da ultima corrida",
            "ganhos desta semana",
            "por solicitação",
            "por solicitacao",
            "garantidos",
            "/km (hoje)",
            "(solicitação) dia",
            "(solicitacao) dia",
            "extra/corrida",
            "est. de",
            "para retirada",
            "promoção",
            "promocao",
            "missão",
            "missao",
            "99 abastece",
            "99abastece",
            "combustível",
            "combustivel",
            "dinâmica incl",
            "dinamica incl"
        )

        private val OFFER_ACTION_MARKERS = listOf(
            "aceitar",
            "recusar",
            "escolher",
            "deslize",
            "deslizar",
            "arraste",
            "toque para aceitar",
            "solicitações",
            "solicitacoes",
            "negocia",
            "99pop",
            "99plus",
            "99moto",
            "99turbo",
            "99poupa",
            "99entrega",
            "perfil premium",
            "taxa de parada",
            "parada(s)",
            "tarifa base",
            "dinheiro",
            "cartão",
            "cartao",
            "pix",
            "pgto. no app",
            "pgto no app"
        )

        private val ADDRESS_NOISE_MARKERS = listOf(
            "aceitar", "recusar", "escolher", "deslize", "arraste", "fechar", "cancelar",
            "dinheiro", "cartão", "cartao", "pix", "pgto", "negocia", "corrida", "viagem",
            "ganhos", "saldo", "solicitações", "solicitacoes", "tarifa", "verificado",
            "cpf verif", "verif.", "ofereça", "ofereca", "não afeta", "nao afeta",
            "online", "offline", "radar"
        )

        private val OWN_OVERLAY_BLOCK_MARKERS = listOf(
            "ganho por km",
            "ganho por hora",
            "dist. total",
            "dist total",
            "tempo total",
            "lucro líq",
            "lucro liq",
            "ótima · aceitar",
            "otima · aceitar",
            "otima • aceitar",
            "avaliar · média",
            "avaliar · media",
            "ruim · recusar",
            "líq: r$",
            "liq: r$"
        )

        fun resolveRegionForBounds(bounds: Rect, screenWidth: Int): SplitRegion {
            return resolveRegionForBounds(bounds, screenWidth, 0)
        }

        fun resolveRegionForBounds(bounds: Rect, screenWidth: Int, screenHeight: Int): SplitRegion {
            if (screenWidth <= 0 || bounds.width() <= 0) return SplitRegion.FULL
            val fullWidth = bounds.width() >= (screenWidth * 0.78f).toInt()
            val hasHeight = screenHeight > 0 && bounds.height() > 0
            val fullHeight = !hasHeight || bounds.height() >= (screenHeight * 0.78f).toInt()

            if (fullWidth && fullHeight) return SplitRegion.FULL

            // Divisão vertical em 2 partes (superior / inferior — comum em celular ou tablet em retrato)
            if (fullWidth && !fullHeight) {
                val centerYRatio = bounds.exactCenterY() / screenHeight.toFloat()
                return if (centerYRatio < 0.50f) SplitRegion.TOP else SplitRegion.BOTTOM
            }

            // Divisão horizontal em 2 partes (lado a lado)
            val widthRatio = bounds.width().toFloat() / screenWidth.toFloat()
            val centerRatio = bounds.exactCenterX() / screenWidth.toFloat()
            if (widthRatio >= 0.40f) {
                return if (centerRatio < 0.50f) SplitRegion.LEFT else SplitRegion.RIGHT
            }

            // Divisão horizontal em 3 partes
            return when {
                centerRatio < 0.36f -> SplitRegion.LEFT
                centerRatio > 0.64f -> SplitRegion.RIGHT
                else -> SplitRegion.CENTER
            }
        }

        fun defaultHalfBounds(
            screenWidth: Int,
            screenHeight: Int,
            region: SplitRegion,
            vertical: Boolean
        ): Rect {
            val w = screenWidth.coerceAtLeast(1)
            val h = screenHeight.coerceAtLeast(1)
            return if (vertical) {
                val halfH = (h / 2).coerceAtLeast(1)
                when (region) {
                    SplitRegion.TOP, SplitRegion.LEFT -> Rect(0, 0, w, halfH)
                    SplitRegion.BOTTOM, SplitRegion.RIGHT -> Rect(0, halfH, w, h)
                    else -> Rect(0, 0, w, h)
                }
            } else {
                val halfW = (w / 2).coerceAtLeast(1)
                when (region) {
                    SplitRegion.LEFT, SplitRegion.TOP -> Rect(0, 0, halfW, h)
                    SplitRegion.RIGHT, SplitRegion.BOTTOM -> Rect(halfW, 0, w, h)
                    else -> Rect(0, 0, w, h)
                }
            }
        }

        fun defaultThirdBounds(screenWidth: Int, screenHeight: Int, region: SplitRegion): Rect {
            val w = screenWidth.coerceAtLeast(1)
            val h = screenHeight.coerceAtLeast(1)
            val third = w / 3
            return when (region) {
                SplitRegion.LEFT -> Rect(0, 0, third.coerceAtLeast(1), h)
                SplitRegion.CENTER -> Rect(third, 0, (third * 2).coerceAtLeast(third + 1), h)
                SplitRegion.RIGHT -> Rect(third * 2, 0, w, h)
                SplitRegion.TOP -> Rect(0, 0, w, (h / 2).coerceAtLeast(1))
                SplitRegion.BOTTOM -> Rect(0, (h / 2).coerceAtLeast(1), w, h)
                SplitRegion.FULL -> Rect(0, 0, w, h)
            }
        }

        fun mapScreenBoundsToBitmap(
            screenBounds: Rect,
            bitmapWidth: Int,
            bitmapHeight: Int,
            screenWidth: Int,
            screenHeight: Int
        ): Rect {
            if (bitmapWidth <= 0 || bitmapHeight <= 0) return Rect(0, 0, 0, 0)
            if (screenBounds.width() <= 0 || screenBounds.height() <= 0 || screenWidth <= 0 || screenHeight <= 0) {
                return Rect(0, 0, bitmapWidth, bitmapHeight)
            }
            val scaleX = bitmapWidth.toFloat() / screenWidth.toFloat()
            val scaleY = bitmapHeight.toFloat() / screenHeight.toFloat()
            val left = (screenBounds.left * scaleX).roundToInt().coerceIn(0, bitmapWidth - 1)
            val top = (screenBounds.top * scaleY).roundToInt().coerceIn(0, bitmapHeight - 1)
            val right = (screenBounds.right * scaleX).roundToInt().coerceIn(left + 1, bitmapWidth)
            val bottom = (screenBounds.bottom * scaleY).roundToInt().coerceIn(top + 1, bitmapHeight)
            return Rect(left, top, right, bottom)
        }

        fun cropBitmapSafely(source: Bitmap, rawBounds: Rect): Bitmap? {
            if (source.isRecycled || source.width < MIN_REGION_PX || source.height < MIN_REGION_PX) {
                return null
            }
            val left = rawBounds.left.coerceIn(0, source.width - 1)
            val top = rawBounds.top.coerceIn(0, source.height - 1)
            val right = rawBounds.right.coerceIn(left + 1, source.width)
            val bottom = rawBounds.bottom.coerceIn(top + 1, source.height)
            val cropW = right - left
            val cropH = bottom - top
            if (cropW < MIN_REGION_PX || cropH < MIN_REGION_PX) {
                return null
            }
            return try {
                Bitmap.createBitmap(source, left, top, cropW, cropH)
            } catch (t: Throwable) {
                ClickCertoDiagLog.logThrottled(
                    key = "ocr_crop_err",
                    tag = "OCR",
                    message = "Erro ao recortar Bitmap ($cropW x $cropH): ${t.javaClass.simpleName}",
                    minIntervalMs = 5_000L
                )
                null
            }
        }

        private fun maskExcludedRects(
            cropped: Bitmap,
            cropBoundsInBitmap: Rect,
            fullBitmapWidth: Int,
            fullBitmapHeight: Int,
            screenWidth: Int,
            screenHeight: Int,
            excludeScreenRects: List<Rect>,
            sourceBitmap: Bitmap
        ): Bitmap {
            if (excludeScreenRects.isEmpty() || cropped.isRecycled) return cropped
            val mappedExcludes = mutableListOf<Rect>()
            for (r in excludeScreenRects) {
                if (r.width() <= 0 || r.height() <= 0) continue
                val mapped = mapScreenBoundsToBitmap(r, fullBitmapWidth, fullBitmapHeight, screenWidth, screenHeight)
                val localLeft = (mapped.left - cropBoundsInBitmap.left).coerceIn(0, cropped.width)
                val localTop = (mapped.top - cropBoundsInBitmap.top).coerceIn(0, cropped.height)
                val localRight = (mapped.right - cropBoundsInBitmap.left).coerceIn(0, cropped.width)
                val localBottom = (mapped.bottom - cropBoundsInBitmap.top).coerceIn(0, cropped.height)
                if (localRight > localLeft && localBottom > localTop) {
                    mappedExcludes.add(Rect(localLeft, localTop, localRight, localBottom))
                }
            }
            if (mappedExcludes.isEmpty()) return cropped
            return try {
                val target = if (cropped.isMutable && cropped !== sourceBitmap) {
                    cropped
                } else {
                    val copy = cropped.copy(Bitmap.Config.ARGB_8888, true)
                    if (copy !== cropped && cropped !== sourceBitmap && !cropped.isRecycled) {
                        cropped.recycle()
                    }
                    copy
                }
                val canvas = Canvas(target)
                val paint = Paint().apply {
                    color = Color.BLACK
                    style = Paint.Style.FILL
                }
                for (ex in mappedExcludes) {
                    canvas.drawRect(ex, paint)
                }
                target
            } catch (_: Throwable) {
                cropped
            }
        }

        fun normalizeOcrTextLine(raw: String): String {
            var s = raw
                .replace('\u00A0', ' ')
                .replace('\u202F', ' ')
                .replace('\u2007', ' ')
                .replace(INVISIBLE_BIDI_REGEX, "")
                .replace('\t', ' ')
                .replace('\n', ' ')
                .trim()
            if (s.isEmpty()) return ""
            s = OCR_CURRENCY_GLITCH_REGEX.replace(s) { "R$ " }
            s = OCR_SPACED_COMMA_REGEX.replace(s, "$1,$2")
            s = MULTI_SPACE_REGEX.replace(s, " ").trim()
            return s
        }

        fun normalizeOcrLines(
            visionText: Text,
            croppedHeight: Int = 0,
            croppedWidth: Int = 0
        ): List<String> {
            val items = mutableListOf<PositionedLine>()
            val topBandBottom = if (croppedHeight >= 300) (croppedHeight * 0.14f) else 0f
            val maxPillWidth = if (croppedWidth >= 150) (croppedWidth * 0.55f) else Float.MAX_VALUE
            for (block in visionText.textBlocks) {
                for (line in block.lines) {
                    val cleaned = normalizeOcrTextLine(line.text)
                    if (cleaned.isEmpty()) continue
                    if (EARNINGS_PILL_ARROW_REGEX.matches(cleaned)) continue
                    val box = line.boundingBox
                    if (box != null) {
                        val cleanedLower = cleaned.lowercase(Locale.ROOT)
                        val isTopEarningsPill = topBandBottom > 0f &&
                            box.centerY() <= topBandBottom &&
                            box.width() <= maxPillWidth &&
                            cleaned.length <= 24 &&
                            (cleanedLower.contains("r$") || BARE_BRL_AMOUNT_REGEX.matches(cleaned)) &&
                            TOP_PILL_OFFER_SAFE_MARKERS.none { cleanedLower.contains(it) }
                        if (isTopEarningsPill) continue
                        val h = box.height().coerceAtLeast(1)
                        val w = box.width().coerceAtLeast(0)
                        items.add(
                            PositionedLine(
                                top = box.top,
                                left = box.left,
                                centerY = box.centerY(),
                                height = h,
                                text = cleaned,
                                centerX = box.centerX(),
                                width = w,
                                bottom = box.bottom
                            )
                        )
                    } else {
                        items.add(
                            PositionedLine(
                                top = items.size * 24,
                                left = 0,
                                centerY = items.size * 24,
                                height = 20,
                                text = cleaned,
                                centerX = 0,
                                width = 0,
                                bottom = items.size * 24 + 20
                            )
                        )
                    }
                }
            }
            if (items.isEmpty()) {
                return visionText.text
                    .lineSequence()
                    .map { normalizeOcrTextLine(it) }
                    .filter { it.isNotEmpty() }
                    .toList()
            }

            // Pareia selos empilhados no mapa (ex.: inDrive "45 min" acima de "42,1 km" lado a lado com "11 min" acima de "10,9 km")
            // ANTES da junção horizontal, para não misturar as linhas dos dois selos na mesma faixa Y.
            val consumedByBadge = mutableSetOf<Int>()
            val badgePairs = mutableListOf<Pair<Int, String>>()
            for (i in items.indices) {
                if (i in consumedByBadge) continue
                val a = items[i]
                if (a.width <= 0) continue
                val aIsDur = PURE_DURATION_BADGE_REGEX.matches(a.text)
                val aIsDist = !aIsDur && PURE_DISTANCE_BADGE_REGEX.matches(a.text)
                if (!aIsDur && !aIsDist) continue

                var bestIdx = -1
                var bestScore = Int.MAX_VALUE
                for (j in items.indices) {
                    if (j == i || j in consumedByBadge) continue
                    val b = items[j]
                    if (b.width <= 0) continue
                    val bIsDur = PURE_DURATION_BADGE_REGEX.matches(b.text)
                    val bIsDist = !bIsDur && PURE_DISTANCE_BADGE_REGEX.matches(b.text)
                    if (!((aIsDur && bIsDist) || (aIsDist && bIsDur))) continue

                    val topItem = if (a.centerY <= b.centerY) a else b
                    val botItem = if (a.centerY <= b.centerY) b else a
                    val maxH = maxOf(topItem.height, botItem.height).coerceAtLeast(12)
                    val maxW = maxOf(topItem.width, botItem.width).coerceAtLeast(24)
                    val vGap = botItem.top - topItem.bottom
                    val dx = abs(topItem.centerX - botItem.centerX)
                    if (vGap in -maxH..(maxH * 2) && dx <= (maxW * 0.75f + 24f).toInt()) {
                        val score = dx + maxOf(0, vGap) * 2
                        if (score < bestScore) {
                            bestScore = score
                            bestIdx = j
                        }
                    }
                }
                if (bestIdx >= 0) {
                    val b = items[bestIdx]
                    val durText = if (aIsDur) a.text else b.text
                    val distText = if (aIsDist) a.text else b.text
                    val sortY = minOf(a.centerY, b.centerY)
                    badgePairs.add(sortY to "$durText $distText")
                    consumedByBadge.add(i)
                    consumedByBadge.add(bestIdx)
                }
            }

            val remainingItems = items.filterIndexed { idx, _ -> idx !in consumedByBadge }
                .sortedWith(compareBy<PositionedLine> { it.centerY }.thenBy { it.left })

            // Agrupa linhas visualmente na mesma faixa horizontal (ex.: "R$" e "24,50" lado a lado)
            val rows = mutableListOf<MutableList<PositionedLine>>()
            for (item in remainingItems) {
                val lastRow = rows.lastOrNull()
                if (lastRow != null) {
                    val refY = lastRow.map { it.centerY }.average()
                    val avgH = lastRow.map { it.height }.average().coerceAtLeast(14.0)
                    val tolerance = maxOf(10.0, avgH * 0.55)
                    if (abs(item.centerY - refY) <= tolerance) {
                        lastRow.add(item)
                        continue
                    }
                }
                rows.add(mutableListOf(item))
            }

            val output = ArrayList<String>(remainingItems.size + rows.size + badgePairs.size)
            badgePairs.sortedBy { it.first }.forEach { output.add(it.second) }
            for (row in rows) {
                row.sortBy { it.left }
                if (row.size == 1) {
                    val single = row[0].text
                    if (output.lastOrNull() != single) output.add(single)
                } else {
                    val joinedRow = normalizeOcrTextLine(row.joinToString(" ") { it.text })
                    if (joinedRow.isNotEmpty() && output.lastOrNull() != joinedRow) {
                        output.add(joinedRow)
                    }
                    // Mantém também fragmentos individuais relevantes (ex.: coluna separada de endereço ou botão)
                    for (part in row) {
                        val t = part.text
                        if (t.length >= 2 && t != joinedRow && (
                                t.contains("R$", ignoreCase = true) ||
                                    t.contains("km", ignoreCase = true) ||
                                    t.contains("min", ignoreCase = true) ||
                                    STREET_ADDRESS_REGEX.containsMatchIn(t)
                                )
                        ) {
                            if (output.lastOrNull() != t) output.add(t)
                        }
                    }
                }
            }
            return output
        }

        /**
         * Extrai RideOffer a partir de linhas OCR de UMA única região.
         * 1) Prioriza RideParser.parseRideOffer (mesmas regras validadas da Acessibilidade).
         * 2) Se falhar por pequenas quebras do OCR, aplica extrator OCR dedicado sem misturar regiões
         *    nem inventar distâncias/tempos inexistentes.
         */
        fun extractOfferFromOcrLines(
            packageName: String,
            rawLines: List<String>,
            region: SplitRegion = SplitRegion.FULL
        ): RideOffer? {
            if (rawLines.isEmpty()) return null
            val cleanedLines = rawLines
                .map { normalizeOcrTextLine(it) }
                .filter { line ->
                    if (line.isEmpty() || EARNINGS_PILL_ARROW_REGEX.matches(line)) return@filter false
                    val lower = line.lowercase(Locale.ROOT)
                    OWN_OVERLAY_BLOCK_MARKERS.none { lower.contains(it) }
                }
            if (cleanedLines.size < 3) return null

            // Bloqueia telas em viagem/navegação ou de valor acumulado do dia/ganhos sem oferta real
            val joinedLower = cleanedLines.joinToString(" ").lowercase(Locale.ROOT)
            val hasNewOfferCta = joinedLower.contains("aceitar") ||
                joinedLower.contains("escolher") ||
                joinedLower.contains("deslize para aceitar") ||
                joinedLower.contains("toque para aceitar") ||
                joinedLower.contains("corresponder") ||
                joinedLower.contains("tenho interesse")
            val hasStrongOfferMetrics = RATE_PER_KM_REGEX.containsMatchIn(joinedLower) &&
                DISTANCE_REGEX.findAll(joinedLower).count() >= 2 &&
                DURATION_REGEX.findAll(joinedLower).count() >= 2
            val hasOfferEvidence = hasNewOfferCta || hasStrongOfferMetrics
            if (!hasOfferEvidence && (
                    IN_TRIP_BLOCK_MARKERS.any { joinedLower.contains(it) } ||
                        DAILY_EARNINGS_BLOCK_MARKERS.any { joinedLower.contains(it) }
                    )
            ) {
                return null
            }

            val scopedLines = if (DriverSettings.is99Package(packageName)) {
                isolate99NegociaCardLines(cleanedLines)
            } else {
                cleanedLines
            }
            val scopedJoined = scopedLines.joinToString(" ").lowercase(Locale.ROOT)

            // 1) Reutiliza integralmente o RideParser existente
            RideParser.parseRideOffer(packageName, scopedLines)?.let { parsed ->
                val forceBottom = DriverSettings.is99Package(packageName) && (
                    parsed.preferBottomPopup ||
                        RideParser.is99SolicitacoesListLayout(packageName, joinedLower) ||
                        RideParser.is99SolicitacoesListLayout(packageName, scopedJoined)
                    )
                return parsed.copy(
                    id = "ocr_${region.name.lowercase(Locale.ROOT)}_${packageName}_${System.currentTimeMillis() / 4000}",
                    preferBottomPopup = forceBottom
                )
            }

            // 2) Fallback OCR resiliente (exclusivo para 99 quando o ML Kit quebrar formatação de pares)
            if (!DriverSettings.is99Package(packageName)) return null
            return parse99OcrFallback(packageName, scopedLines, scopedJoined, region)
        }

        private fun isolate99NegociaCardLines(lines: List<String>): List<String> {
            if (lines.size < 6) return lines
            val joined = lines.joinToString(" ").lowercase(Locale.ROOT)
            if (!joined.contains("negocia") && !joined.contains("aceitar por r$")) return lines

            val firstMetricIdx = lines.indexOfFirst { l ->
                DISTANCE_REGEX.containsMatchIn(l) && DURATION_REGEX.containsMatchIn(l)
            }
            if (firstMetricIdx < 0) return lines

            val negociaIdx = lines.indexOfFirst { it.lowercase(Locale.ROOT).contains("negocia") }
            val fareIdx = (0..firstMetricIdx).firstOrNull { idx ->
                val lower = lines[idx].lowercase(Locale.ROOT)
                !lower.contains("/km") && FARE_BRL_REGEX.containsMatchIn(lines[idx])
            }
            val startIdx = when {
                negociaIdx in 0..firstMetricIdx -> negociaIdx
                fareIdx != null -> fareIdx
                else -> 0
            }.coerceIn(0, lines.lastIndex)

            val aceitarPorIdx = (firstMetricIdx + 1 until lines.size).firstOrNull { idx ->
                lines[idx].lowercase(Locale.ROOT).contains("aceitar por")
            }
            val endInclusive = (aceitarPorIdx ?: lines.lastIndex).coerceIn(startIdx, lines.lastIndex)
            if (startIdx == 0 && endInclusive == lines.lastIndex) return lines

            val candidate = lines.subList(startIdx, endInclusive + 1)
            val candidateJoined = candidate.joinToString(" ").lowercase(Locale.ROOT)
            val keepsMetrics = DISTANCE_REGEX.containsMatchIn(candidateJoined) &&
                DURATION_REGEX.containsMatchIn(candidateJoined) &&
                FARE_BRL_REGEX.containsMatchIn(candidate.joinToString(" "))
            return if (keepsMetrics && candidate.size >= 4) candidate else lines
        }

        private fun parse99OcrFallback(
            packageName: String,
            lines: List<String>,
            joinedLower: String,
            region: SplitRegion
        ): RideOffer? {
            if (DAILY_EARNINGS_BLOCK_MARKERS.any { joinedLower.contains(it) }) {
                val hasStrongMetrics = RATE_PER_KM_REGEX.containsMatchIn(joinedLower) &&
                    DISTANCE_REGEX.findAll(joinedLower).count() >= 2 &&
                    DURATION_REGEX.findAll(joinedLower).count() >= 2
                if (!hasStrongMetrics && !joinedLower.contains("aceitar") && !joinedLower.contains("escolher")) {
                    return null
                }
            }
            val hasOfferSignal = OFFER_ACTION_MARKERS.any { joinedLower.contains(it) } ||
                RATE_PER_KM_REGEX.containsMatchIn(joinedLower) ||
                lines.any { STREET_ADDRESS_REGEX.containsMatchIn(it) }
            if (!hasOfferSignal) return null

            // Corta antes de botões de contraproposta ("Ofereça sua tarifa" / "Aceitar por")
            val cutIdx = lines.indexOfFirst { l ->
                val ll = l.lowercase(Locale.ROOT)
                ll.contains("ofereça sua tarifa") || ll.contains("ofereca sua tarifa") || ll.contains("aceitar por")
            }
            val fareScope = if (cutIdx > 0) lines.subList(0, cutIdx) else lines

            val ratePerKm = RATE_PER_KM_REGEX.find(joinedLower)
                ?.groupValues?.getOrNull(1)
                ?.let { parseDecimalNumber(it) }
                ?.takeIf { it in 0.3..30.0 }

            val distanceHits = mutableListOf<DistanceHit>()
            val durationHits = mutableListOf<DurationHit>()
            for ((idx, line) in lines.withIndex()) {
                val lower = line.lowercase(Locale.ROOT)
                if (EARNINGS_SKIP_MARKERS.any { lower.contains(it) } ||
                    lower.contains("/km") ||
                    lower.contains("/h") ||
                    lower.contains("viagem longa") ||
                    lower.contains("mais de 45")
                ) {
                    continue
                }
                DISTANCE_REGEX.findAll(line).forEach { m ->
                    val km = parseDistanceKm(m.groupValues[1], m.groupValues[2]) ?: return@forEach
                    if (km in 0.05..250.0) {
                        val isDupNear = distanceHits.any { abs(it.km - km) < 0.01 && abs(it.lineIndex - idx) <= 1 }
                        if (!isDupNear) distanceHits.add(DistanceHit(idx, km))
                    }
                }
                DURATION_REGEX.findAll(line).forEach { m ->
                    val mins = parseDurationMinutes(m.groupValues[1], m.groupValues[2], m.groupValues[3])
                    if (mins != null && mins in 1..360) {
                        val isDupNear = durationHits.any { it.minutes == mins && abs(it.lineIndex - idx) <= 1 }
                        if (!isDupNear) durationHits.add(DurationHit(idx, mins))
                    }
                }
            }

            // Não inventa valores fictícios: exige ao menos uma distância/duração real (nunca apenas R$/km isolado em painel)
            if (distanceHits.isEmpty() && durationHits.isEmpty()) return null
            if (distanceHits.isEmpty() && ratePerKm == null) return null
            if (durationHits.isEmpty() && ratePerKm == null) return null

            val totalKmForCheck = if (distanceHits.size >= 2) distanceHits[0].km + distanceHits[1].km else null
            val firstMetricLineIdx = listOfNotNull(
                distanceHits.firstOrNull()?.lineIndex,
                durationHits.firstOrNull()?.lineIndex
            ).minOrNull()
            val fareBRL = extractMainFareBrl(
                lines = fareScope,
                ratePerKm = ratePerKm,
                totalKm = totalKmForCheck,
                firstMetricLineIdx = firstMetricLineIdx
            ) ?: return null
            if (fareBRL !in 3.0..500.0) return null

            val pickupKm: Double
            val tripKm: Double
            val pickupMin: Int
            val tripMin: Int

            when {
                distanceHits.size >= 2 && durationHits.size >= 2 -> {
                    pickupKm = distanceHits[0].km
                    tripKm = distanceHits[1].km
                    pickupMin = durationHits[0].minutes
                    tripMin = durationHits[1].minutes
                }
                distanceHits.size >= 2 && durationHits.size == 1 -> {
                    pickupKm = distanceHits[0].km
                    tripKm = distanceHits[1].km
                    val totalDur = durationHits[0].minutes
                    val totalDist = (pickupKm + tripKm).coerceAtLeast(0.1)
                    pickupMin = ((totalDur * pickupKm) / totalDist).roundToInt().coerceIn(1, (totalDur - 1).coerceAtLeast(1))
                    tripMin = (totalDur - pickupMin).coerceAtLeast(1)
                }
                distanceHits.size == 1 && durationHits.size >= 2 -> {
                    val onlyDist = distanceHits[0].km
                    val d0 = durationHits[0].minutes
                    val d1 = durationHits[1].minutes
                    val totalDur = (d0 + d1).coerceAtLeast(1)
                    pickupMin = d0
                    tripMin = d1
                    pickupKm = if (ratePerKm != null) {
                        val estTotal = (fareBRL / ratePerKm).coerceAtLeast(onlyDist)
                        if (onlyDist <= 3.5) onlyDist else (estTotal - onlyDist).coerceAtLeast(0.2)
                    } else {
                        ((onlyDist * d0) / totalDur).coerceAtLeast(0.1)
                    }
                    tripKm = if (ratePerKm != null) {
                        val estTotal = (fareBRL / ratePerKm).coerceAtLeast(onlyDist)
                        if (onlyDist <= 3.5) (estTotal - onlyDist).coerceAtLeast(0.4) else onlyDist
                    } else {
                        (onlyDist - pickupKm).coerceAtLeast(0.2)
                    }
                }
                ratePerKm != null -> {
                    val estTotalKm = (fareBRL / ratePerKm).coerceIn(0.6, 250.0)
                    val firstDist = distanceHits.firstOrNull()?.km
                    val firstMin = durationHits.firstOrNull()?.minutes
                    if (firstDist != null && firstDist < estTotalKm - 0.2) {
                        pickupKm = firstDist
                        tripKm = (estTotalKm - firstDist).coerceAtLeast(0.3)
                        pickupMin = firstMin ?: (pickupKm * 2.5).roundToInt().coerceIn(1, 35)
                        tripMin = (tripKm * 2.3).roundToInt().coerceIn(2, 240)
                    } else {
                        pickupKm = 0.0
                        tripKm = estTotalKm
                        pickupMin = 0
                        tripMin = firstMin ?: (tripKm * 2.3).roundToInt().coerceIn(2, 240)
                    }
                }
                else -> {
                    // Apenas 1 distância e 1 tempo sem R$/km: trata como total sem duplicar
                    pickupKm = 0.0
                    tripKm = distanceHits[0].km
                    pickupMin = 0
                    tripMin = durationHits[0].minutes
                }
            }

            if ((pickupKm + tripKm) <= 0.05 || (pickupMin + tripMin) <= 0) return null

            val addresses = extractAddresses(lines, distanceHits, durationHits)
            val origin = addresses.getOrNull(0) ?: "Embarque detectado na tela"
            val dest = addresses.firstOrNull { !it.equals(origin, ignoreCase = true) } ?: "Destino detectado na tela"
            val rating = extractRating(lines)
            val category = detect99Category(joinedLower)

            return RideOffer(
                id = "ocr_${region.name.lowercase(Locale.ROOT)}_${packageName}_${System.currentTimeMillis() / 4000}",
                packageName = packageName,
                appName = DriverSettings.appNameFromPackage(packageName),
                fareBRL = fareBRL,
                pickupDistanceKm = pickupKm,
                pickupTimeMin = pickupMin,
                tripDistanceKm = tripKm,
                tripTimeMin = tripMin,
                originAddress = origin,
                destinationAddress = dest,
                originRegion = RideCalculator.extractRegion(origin),
                passengerRating = rating,
                timestamp = System.currentTimeMillis(),
                category = category,
                preferBottomPopup = RideParser.is99SolicitacoesListLayout(packageName, joinedLower)
            )
        }

        private fun extractMainFareBrl(
            lines: List<String>,
            ratePerKm: Double? = null,
            totalKm: Double? = null,
            firstMetricLineIdx: Int? = null
        ): Double? {
            data class OcrFareCandidate(val lineIndex: Int, val value: Double)
            val candidates = mutableListOf<OcrFareCandidate>()
            val rateLineIndices = mutableListOf<Int>()

            for (i in lines.indices) {
                val line = lines[i]
                if (RATE_PER_KM_REGEX.containsMatchIn(line)) {
                    rateLineIndices.add(i)
                }
                if (EARNINGS_PILL_ARROW_REGEX.matches(line)) continue
                val lower = line.lowercase(Locale.ROOT)
                if (EARNINGS_SKIP_MARKERS.any { lower.contains(it) }) continue
                if (lower.trimStart().startsWith("+")) continue
                if (lower.contains("/h") || lower.contains("/min")) continue

                val hasPerKm = RATE_PER_KM_REGEX.containsMatchIn(line)
                if (hasPerKm) {
                    // Suporta "R$37,90 R$2,87/km" na mesma linha ignorando qualquer valor seguido de /km, /h ou /min
                    for (match in FARE_BRL_REGEX.findAll(line)) {
                        val tail = line.substring(match.range.last + 1).lowercase(Locale.ROOT).trimStart()
                        if (tail.startsWith("/km") || tail.startsWith("/h") || tail.startsWith("/min") || Regex("^\\d").containsMatchIn(tail)) {
                            continue
                        }
                        val before = line.substring(0, match.range.first).trimEnd()
                        if (before.endsWith("+")) continue
                        val value = parseDecimalNumber(match.groupValues[1])
                        if (value != null && value in 3.0..500.0) {
                            candidates.add(OcrFareCandidate(i, value))
                            break
                        }
                    }
                    continue
                }
                if (lower.contains("/km")) continue

                val direct = FARE_BRL_REGEX.find(line)
                if (direct != null) {
                    val value = parseDecimalNumber(direct.groupValues[1])
                    if (value != null && value in 3.0..500.0) {
                        val nextLower = lines.getOrNull(i + 1)?.lowercase(Locale.ROOT).orEmpty()
                        if (!nextLower.startsWith("/km") && !nextLower.startsWith("/h") && !nextLower.startsWith("/min")) {
                            candidates.add(OcrFareCandidate(i, value))
                        }
                    }
                    continue
                }

                // Caso OCR tenha quebrado "R$" e "24,50" em linhas consecutivas
                if (line.equals("R$", ignoreCase = true) && i + 1 < lines.size) {
                    val nextLine = lines[i + 1].trim()
                    val m = BARE_BRL_AMOUNT_REGEX.find(nextLine)
                    if (m != null) {
                        val value = parseDecimalNumber(m.groupValues[1])
                        if (value != null && value in 3.0..500.0) {
                            candidates.add(OcrFareCandidate(i, value))
                        }
                    }
                }
            }

            if (candidates.isEmpty()) return null

            if (rateLineIndices.isNotEmpty()) {
                val anchored = candidates.filter { cand ->
                    rateLineIndices.any { rIdx ->
                        cand.lineIndex == rIdx || cand.lineIndex in (rIdx - 2) until rIdx
                    }
                }
                if (anchored.isEmpty()) return null
                if (ratePerKm != null && totalKm != null && totalKm > 0.1) {
                    val expected = ratePerKm * totalKm
                    val verified = anchored.filter { abs(it.value - expected) <= maxOf(4.5, expected * 0.35) }
                    return verified.firstOrNull()?.value
                }
                return anchored.first().value
            }

            if (firstMetricLineIdx != null) {
                return candidates.firstOrNull {
                    it.lineIndex in maxOf(0, firstMetricLineIdx - 10) until firstMetricLineIdx
                }?.value
            }
            return candidates.first().value
        }

        private fun extractAddresses(
            lines: List<String>,
            distanceHits: List<DistanceHit> = emptyList(),
            durationHits: List<DurationHit> = emptyList()
        ): List<String> {
            val out = mutableListOf<String>()
            val seen = mutableSetOf<String>()

            fun isValidAddrLine(cleaned: String): Boolean {
                if (cleaned.length < 4 || cleaned.length > 140) return false
                val lower = cleaned.lowercase(Locale.ROOT)
                if (lower.contains("r$") || lower.contains("/km") || ADDRESS_NOISE_MARKERS.any { lower.contains(it) }) return false
                if (DISTANCE_REGEX.containsMatchIn(lower) && DURATION_REGEX.containsMatchIn(lower)) return false
                return true
            }

            fun collectAfterIndex(anchorIdx: Int, limitIdx: Int): String? {
                var first: String? = null
                var firstIdx = anchorIdx
                for (i in (anchorIdx + 1) until minOf(limitIdx, lines.size, anchorIdx + 5)) {
                    val cleaned = lines[i].trim().trim('•', '·', '-', '–', '—', '|', ' ', ',')
                    if (!isValidAddrLine(cleaned)) continue
                    val isStreet = STREET_ADDRESS_REGEX.containsMatchIn(cleaned)
                    val hasStructuredComma = cleaned.contains(",") && (cleaned.any { it.isDigit() } || cleaned.length >= 12)
                    if (isStreet || hasStructuredComma || cleaned.length >= 8) {
                        first = cleaned
                        firstIdx = i
                        break
                    }
                }
                var merged = first ?: return null
                // Junta 1 linha de continuação quebrada (ex: "Pico do Açai(Pico do Açai), Avenida" + "Tarumã, 859 - Vila Pierina")
                val nextIdx = firstIdx + 1
                if (nextIdx < minOf(limitIdx, lines.size)) {
                    val nextCleaned = lines[nextIdx].trim().trim('•', '·', '-', '–', '—', '|', ' ')
                    val nextLower = nextCleaned.lowercase(Locale.ROOT)
                    if (nextCleaned.length in 4..70 &&
                        isValidAddrLine(nextCleaned) &&
                        !STREET_ADDRESS_REGEX.containsMatchIn(nextCleaned) &&
                        !merged.lowercase(Locale.ROOT).contains(nextLower) &&
                        (merged.length + nextCleaned.length) <= 150
                    ) {
                        merged = "$merged $nextCleaned".replace(MULTI_SPACE_REGEX, " ").trim()
                    }
                }
                return merged
            }

            val anchorIndices = (distanceHits.map { it.lineIndex } + durationHits.map { it.lineIndex })
                .distinct()
                .sorted()
            if (anchorIndices.isNotEmpty()) {
                for (aPos in anchorIndices.indices) {
                    val startAnchor = anchorIndices[aPos]
                    val nextAnchor = anchorIndices.getOrNull(aPos + 1) ?: lines.size
                    val addr = collectAfterIndex(startAnchor, nextAnchor) ?: continue
                    val key = addr.lowercase(Locale.ROOT).replace(MULTI_SPACE_REGEX, " ")
                    if (seen.add(key)) {
                        out.add(addr)
                        if (out.size >= 2) return out
                    }
                }
            }

            for (i in lines.indices) {
                val cleaned = lines[i].trim().trim('•', '·', '-', '–', '—', '|', ' ', ',')
                if (cleaned.length < 6 || !isValidAddrLine(cleaned)) continue
                val isStreet = STREET_ADDRESS_REGEX.containsMatchIn(cleaned)
                val hasStructuredComma = cleaned.contains(",") && cleaned.any { it.isDigit() }
                if (!isStreet && !hasStructuredComma) continue
                val key = cleaned.lowercase(Locale.ROOT).replace(MULTI_SPACE_REGEX, " ")
                if (seen.add(key)) {
                    out.add(cleaned)
                    if (out.size >= 2) break
                }
            }
            return out
        }

        private fun extractRating(lines: List<String>): String {
            for (line in lines) {
                val lower = line.lowercase(Locale.ROOT)
                if (lower.contains("r$") || lower.contains("km") || lower.contains("/")) continue
                val m = RATING_REGEX.find(line) ?: continue
                val raw = m.groupValues[1].replace(",", ".")
                val d = raw.toDoubleOrNull() ?: continue
                if (d in 3.0..5.0) return String.format(Locale.US, "%.2f", d)
            }
            return "—"
        }

        private fun detect99Category(joinedLower: String): String = when {
            joinedLower.contains("negocia") -> "Negocia"
            joinedLower.contains("electric-pro") || joinedLower.contains("electric pro") || joinedLower.contains("eletric pro") -> "99 Eletric Pro"
            joinedLower.contains("pop express") || joinedLower.contains("99expresso") -> "Pop Express"
            joinedLower.contains("99turbo") || Regex("\\bturbo\\b").containsMatchIn(joinedLower) -> "99 Turbo"
            joinedLower.contains("99poupa") || Regex("\\bpoupa\\b").containsMatchIn(joinedLower) -> "99 Poupa"
            joinedLower.contains("99moto") || Regex("\\bmoto\\b").containsMatchIn(joinedLower) -> "99 Moto"
            joinedLower.contains("99entrega") || joinedLower.contains("entrega") -> "99 Entrega"
            joinedLower.contains("99táxi") || joinedLower.contains("99taxi") -> "99 Táxi"
            joinedLower.contains("comfort") || joinedLower.contains("conforto") -> "99 Comfort"
            joinedLower.contains("plus") || joinedLower.contains("99plus") -> "Plus"
            else -> "Pop"
        }

        private fun parseDecimalNumber(raw: String): Double? {
            val trimmed = raw.trim()
            val normalized = when {
                trimmed.contains(".") && trimmed.contains(",") ->
                    trimmed.replace(".", "").replace(",", ".")
                trimmed.contains(",") ->
                    trimmed.replace(",", ".")
                else -> trimmed
            }
            return normalized.toDoubleOrNull()
        }

        private fun parseDistanceKm(rawValue: String, rawUnit: String): Double? {
            val value = parseDecimalNumber(rawValue) ?: return null
            if (value <= 0.0) return null
            return if (rawUnit.equals("m", ignoreCase = true)) {
                value / 1000.0
            } else {
                value
            }
        }

        private fun parseDurationMinutes(hoursGroup: String, hoursMinGroup: String, minsOnlyGroup: String): Int? {
            return if (hoursGroup.isNotEmpty()) {
                val h = hoursGroup.toIntOrNull() ?: return null
                val m = if (hoursMinGroup.isNotEmpty()) hoursMinGroup.toIntOrNull() ?: 0 else 0
                (h * 60) + m
            } else {
                minsOnlyGroup.toIntOrNull()
            }
        }
    }
}
